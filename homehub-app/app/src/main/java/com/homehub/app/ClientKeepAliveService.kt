package com.homehub.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * ClientKeepAliveService — foreground service that keeps the client session alive
 * in the background and handles periodic keep-alive pings + background update checks.
 */
class ClientKeepAliveService : Service() {
    companion object {
        const val ACTION_START = "com.homehub.app.action.START_CLIENT_KEEPALIVE"
        const val ACTION_DISCONNECT = "com.homehub.app.action.DISCONNECT_CLIENT"

        private const val CHANNEL_ID = "homehub_client_keepalive"
        private const val NOTIFICATION_ID = 5210

        @Volatile var isRunning: Boolean = false
    }

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "GuturGu-ClientKeepAlive").apply { isDaemon = true }
    }
    private var pingFuture: ScheduledFuture<*>? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pingCount = 0
    private var consecutiveFailures = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            ClientSessionManager.clear(this)
            mainHandler.post { ClientSessionManager.onSessionExpired?.invoke() }
            stopSelf()
            return START_NOT_STICKY
        }

        if (!ClientSessionManager.isConnected && !ClientSessionManager.restoreFromPrefs(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true
        consecutiveFailures = 0
        pingCount = 0
        startAsForeground(buildNotification())

        pingFuture?.cancel(false)
        pingFuture = scheduler.scheduleAtFixedRate({
            performPingTick()
        }, 1L, 3L, TimeUnit.SECONDS)

        return START_STICKY
    }

    private fun performPingTick() {
        if (!ClientSessionManager.isConnected) {
            stopSelf()
            return
        }
        val ip = ClientSessionManager.hostIp
        val port = ClientSessionManager.hostPort
        if (ip.isNullOrBlank() || port <= 0) return

        val url = "http://$ip:$port/api/session/ping"
        val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val req = Request.Builder().url(url).post(body).build()

        try {
            ClientSessionManager.httpClient.newCall(req).execute().use { res ->
                when (res.code) {
                    200 -> {
                        consecutiveFailures = 0
                        val str = res.body?.string() ?: "{}"
                        try {
                            val json = JSONObject(str)
                            val prevMode = ClientSessionManager.sessionMode
                            ClientSessionManager.sessionMode = json.optString("mode", "indefinite")
                            val remMs = json.optLong("remainingMs", -1L)
                            ClientSessionManager.sessionRemainingMs = remMs
                            json.optJSONObject("permissions")?.let { perms ->
                                val v = perms.optBoolean("canView", ClientSessionManager.canView)
                                val s = perms.optBoolean("canStream", ClientSessionManager.canStream)
                                val d = perms.optBoolean("canDownload", ClientSessionManager.canDownload)
                                val u = perms.optBoolean("canUpload", ClientSessionManager.canUpload)
                                val del = perms.optBoolean("canDelete", ClientSessionManager.canDelete)
                                if (v != ClientSessionManager.canView ||
                                    s != ClientSessionManager.canStream ||
                                    d != ClientSessionManager.canDownload ||
                                    u != ClientSessionManager.canUpload ||
                                    del != ClientSessionManager.canDelete
                                ) {
                                    ClientSessionManager.savePermissions(
                                        this@ClientKeepAliveService,
                                        view = v, stream = s, download = d, upload = u, delete = del
                                    )
                                }
                            }
                            val shouldRefreshNotif = pingCount == 0 || prevMode != ClientSessionManager.sessionMode || !ClientSessionManager.sessionMode.equals("indefinite", ignoreCase = true)
                            mainHandler.post {
                                if (shouldRefreshNotif) updateNotification()
                                ClientSessionManager.onStatusUpdated?.invoke()
                            }
                        } catch (_: Exception) { }
                        pingCount++
                    }
                    401, 503 -> {
                        ClientSessionManager.clear(this@ClientKeepAliveService, markOffline = true)
                        mainHandler.post {
                            ClientSessionManager.onServerDisconnected?.invoke()
                            ClientSessionManager.onSessionExpired?.invoke()
                        }
                        stopSelf()
                    }
                    else -> {
                        consecutiveFailures = 0
                    }
                }
            }
        } catch (_: Exception) {
            consecutiveFailures++
            if (consecutiveFailures >= 3) {
                ClientSessionManager.markOfflineKeepCredentials(this@ClientKeepAliveService)
                mainHandler.post {
                    ClientSessionManager.onServerDisconnected?.invoke()
                }
                stopSelf()
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Client Connection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps your Gutur Gu connection active in background"
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val disconnectIntent = Intent(this, ClientKeepAliveService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val flag = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val disconnectPending = PendingIntent.getService(this, 610, disconnectIntent, flag)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("mode", "client")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(this, 611, openIntent, flag)

        val name = ClientSessionManager.serverName.ifBlank { "Host" }
        val rem = ClientSessionManager.formatRemaining()
        val timePart = if (rem != "∞" && rem.isNotBlank()) " • ⏱ $rem" else ""

        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Gutur Gu • Connected to $name")
            .setContentText("Active in background$timePart")
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", disconnectPending)
            .build()
    }

    private fun updateNotification() {
        if (!isRunning) return
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        isRunning = false
        pingFuture?.cancel(false)
        pingFuture = null
        scheduler.shutdownNow()
        super.onDestroy()
    }
}
