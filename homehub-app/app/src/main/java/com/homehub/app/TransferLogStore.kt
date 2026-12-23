package com.homehub.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

data class TransferEvent(
    val type: String, // "UPLOAD" or "DOWNLOAD"
    val fileName: String,
    val clientIp: String,
    val timestamp: Long,
    val fileSize: Long
)

object TransferLogStore {
    private const val CHANNEL_ID = "guturgu_transfer_privacy"
    private const val MAX_EVENTS = 100
    private val events = CopyOnWriteArrayList<TransferEvent>()
    @Volatile var onLogUpdated: (() -> Unit)? = null

    fun record(context: Context, event: TransferEvent) {
        events.add(0, event)
        while (events.size > MAX_EVENTS) {
            events.removeAt(events.size - 1)
        }
        onLogUpdated?.invoke()
        showPrivacyNotification(context.applicationContext, event)
    }

    fun getEvents(): List<TransferEvent> = events.toList()

    fun clear() {
        events.clear()
        onLogUpdated?.invoke()
    }

    fun maskIp(ip: String): String {
        val parts = ip.split(".")
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.x.x" else ip
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.getDefault(), "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.getDefault(), "%.1f MB", mb)
        return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
    }

    private fun showPrivacyNotification(context: Context, event: TransferEvent) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Transfer Activity",
                    NotificationManager.IMPORTANCE_LOW
                )
                nm.createNotificationChannel(ch)
            }
            val verb = if (event.type == "UPLOAD") "Uploaded" else "Downloaded"
            val summary = "$verb: 1 File (${formatBytes(event.fileSize)}) from ${maskIp(event.clientIp)}"
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                android.app.Notification.Builder(context)
            }
            val notif = builder
                .setSmallIcon(R.drawable.ic_apple_server)
                .setContentTitle("Gutur Gu Transfer")
                .setContentText(summary)
                .setAutoCancel(true)
                .build()
            nm.notify((System.currentTimeMillis() % 10000).toInt() + 7000, notif)
        } catch (_: Exception) {
        }
    }
}
