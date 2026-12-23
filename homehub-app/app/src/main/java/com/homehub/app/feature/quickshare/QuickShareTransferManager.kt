package com.homehub.app.feature.quickshare

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.homehub.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Process-lifetime manager for Quick Share transfers.
 * Keeps sends running smoothly in the background when the user presses Back or switches tabs,
 * displays live progress + speed in a persistent notification with a forceful Cancel button,
 * and broadcasts updates to QuickShareActivity whenever it is visible.
 */
object QuickShareTransferManager {

    const val CHANNEL_ID = "guturgu_quick_share"
    const val NOTIF_ID = 4201
    const val ACTION_CANCEL_TRANSFER = "com.homehub.app.action.CANCEL_QUICK_SHARE"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(QuickShareTransferProgress) -> Unit>()

    @Volatile private var appCtx: Context? = null
    @Volatile private var client: LocalSendClient? = null
    @Volatile private var activeJob: Job? = null
    @Volatile var currentProgress: QuickShareTransferProgress? = null
        private set

    fun addListener(listener: (QuickShareTransferProgress) -> Unit) {
        listeners.add(listener)
        currentProgress?.let { prog ->
            mainHandler.post { listener(prog) }
        }
    }

    fun removeListener(listener: (QuickShareTransferProgress) -> Unit) {
        listeners.remove(listener)
    }

    fun startSend(
        context: Context,
        target: QuickShareDevice,
        uris: List<Uri>,
        senderAlias: String,
        senderFingerprint: String
    ) {
        val ctx = context.applicationContext
        appCtx = ctx
        ensureChannel(ctx)
        val localClient = client ?: LocalSendClient(ctx).also { client = it }

        activeJob?.cancel()
        activeJob = scope.launch {
            localClient.sendFiles(
                target = target,
                uris = uris,
                senderAlias = senderAlias,
                senderFingerprint = senderFingerprint,
                onProgress = { prog ->
                    publishProgress(ctx, prog)
                }
            )
        }
    }

    fun forceCancel(context: Context? = null) {
        val ctx = context?.applicationContext ?: appCtx
        client?.cancelSend()
        activeJob?.cancel()
        activeJob = null
        val cancelled = QuickShareTransferProgress(
            active = false,
            isSending = currentProgress?.isSending ?: true,
            peerName = currentProgress?.peerName.orEmpty(),
            statusText = "Cancelled"
        )
        currentProgress = cancelled
        if (ctx != null) clearNotification(ctx)
        mainHandler.post {
            listeners.forEach { it(cancelled) }
        }
    }

    private fun publishProgress(ctx: Context, prog: QuickShareTransferProgress) {
        currentProgress = prog
        if (prog.active) {
            showNotification(ctx, prog)
        } else {
            clearNotification(ctx)
        }
        mainHandler.post {
            listeners.forEach { it(prog) }
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return when {
            bytesPerSec >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1048576.0)
            bytesPerSec >= 1024L ->
                String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    fun formatProgressSummary(prog: QuickShareTransferProgress): String {
        val pct = if (prog.totalBytes > 0L) {
            ((prog.transferredBytes * 100L) / prog.totalBytes).toInt().coerceIn(0, 100)
        } else 0
        val doneMb = String.format(Locale.US, "%.1f", prog.transferredBytes / 1048576.0)
        val totalMb = String.format(Locale.US, "%.1f", prog.totalBytes / 1048576.0)
        val speed = formatSpeed(prog.speedBytesPerSec)
        val base = if (prog.totalBytes > 0L) "$pct% • $doneMb / $totalMb MB" else "$doneMb MB"
        return if (speed.isNotEmpty()) "$base • $speed" else base
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Quick Share Transfers",
                    NotificationManager.IMPORTANCE_LOW
                )
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun showNotification(ctx: Context, prog: QuickShareTransferProgress) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pct = if (prog.totalBytes > 0L) {
            ((prog.transferredBytes * 100L) / prog.totalBytes).toInt().coerceIn(0, 100)
        } else 0

        val openIntent = Intent(ctx, QuickShareActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            ctx,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(ctx, QuickShareCancelReceiver::class.java).apply {
            action = ACTION_CANCEL_TRANSFER
        }
        val cancelPi = PendingIntent.getBroadcast(
            ctx,
            11,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (prog.isSending) {
            if (prog.peerName.isNotBlank()) "Sending to ${prog.peerName}" else "Sending files..."
        } else {
            if (prog.peerName.isNotBlank()) "Receiving from ${prog.peerName}" else "Receiving files..."
        }
        val summary = formatProgressSummary(prog)
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_share_arrows)
            .setContentTitle(title)
            .setContentText(summary)
            .setContentIntent(contentPi)
            .setProgress(100, pct, prog.totalBytes <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Cancel", cancelPi)
            .build()
        nm.notify(NOTIF_ID, notif)
    }

    private fun clearNotification(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID)
    }
}

class QuickShareCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == QuickShareTransferManager.ACTION_CANCEL_TRANSFER) {
            QuickShareTransferManager.forceCancel(context)
        }
    }
}
