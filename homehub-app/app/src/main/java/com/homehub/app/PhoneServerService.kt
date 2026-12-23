package com.homehub.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
class PhoneServerService : Service() {
    companion object {
        const val ACTION_START = "com.homehub.app.action.START_PHONE_SERVER"
        const val ACTION_STOP = "com.homehub.app.action.STOP_PHONE_SERVER"
        const val ACTION_EXTEND = "com.homehub.app.action.EXTEND_SESSION"
        const val ACTION_REJECT_EXTEND = "com.homehub.app.action.REJECT_EXTEND"

        const val EXTRA_TREE_URI = "extra_tree_uri"
        const val EXTRA_PROFILE_ID = "extra_profile_id"
        const val EXTRA_SESSION_MODE = "extra_session_mode"   // "timed" | "indefinite" | "idle"
        const val EXTRA_SESSION_DURATION_MS = "extra_session_duration_ms"
        const val EXTRA_IDLE_TIMEOUT_MS = "extra_idle_timeout_ms"
        const val EXTRA_EXTEND_MS = "extra_extend_ms"

        private const val CHANNEL_ID = "homehub_phone_server"
        private const val NOTIFICATION_ID = 5109
        private const val EXTEND_NOTIF_ID = 5110

        @Volatile var isRunning: Boolean = false
        @Volatile var serverAddress: String = "127.0.0.1:8080"
        @Volatile var storageName: String = "Selected Folder"
        @Volatile var onServerStateChanged: (() -> Unit)? = null
        @Volatile var pendingExtensionClientIp: String? = null
    }

    private var server: PhoneHttpServer? = null
    private var discoveryHost: DiscoveryHost? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopServer()
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        createNotificationChannel()

        when (action) {
            ACTION_STOP -> {
                stopServer()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_EXTEND -> {
                val extraMs = intent?.getLongExtra(EXTRA_EXTEND_MS, 15 * 60_000L) ?: (15 * 60_000L)
                SessionManager.extend(extraMs)
                pendingExtensionClientIp = null
                cancelExtensionNotification()
                updateNotification()
                return START_NOT_STICKY
            }

            ACTION_REJECT_EXTEND -> {
                pendingExtensionClientIp = null
                cancelExtensionNotification()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val profileId = intent?.getLongExtra(EXTRA_PROFILE_ID, 0L) ?: 0L
                val db = ProfileDatabase(this)
                val hostProfile = if (profileId > 0L) {
                    db.getHostProfileById(profileId)
                } else {
                    db.getHostProfiles().firstOrNull()
                }

                val explicitTreeUri = intent?.getStringExtra(EXTRA_TREE_URI)
                val uriString = explicitTreeUri ?: hostProfile?.folders?.firstOrNull()?.uri
                val uri = if (!uriString.isNullOrBlank()) Uri.parse(uriString) else null
                if (uri == null) { stopSelf(); return START_NOT_STICKY }

                val modeStr = intent?.getStringExtra(EXTRA_SESSION_MODE)
                    ?: hostProfile?.sessionMode ?: "indefinite"
                val durationMs = intent?.getLongExtra(EXTRA_SESSION_DURATION_MS, 0L)
                    ?.let { if (it > 0L) it else (hostProfile?.durationMinutes?.toLong() ?: 30L) * 60_000L }
                    ?: 0L
                val idleMs = intent?.getLongExtra(EXTRA_IDLE_TIMEOUT_MS, 10 * 60_000L) ?: (10 * 60_000L)

                val sessionMode = when (modeStr) {
                    "timed" -> SessionManager.Mode.TIMED
                    "idle" -> SessionManager.Mode.IDLE_BASED
                    else -> SessionManager.Mode.INDEFINITE
                }

                startServer(uri, sessionMode, durationMs, idleMs, hostProfile, forceSingleTree = !explicitTreeUri.isNullOrBlank())
                return START_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    private fun startServer(
        uri: Uri,
        sessionMode: SessionManager.Mode,
        durationMs: Long,
        idleMs: Long,
        hostProfile: HostProfile? = null,
        forceSingleTree: Boolean = false
    ) {
        stopServer()

        val port = 8080
        val ip = PhoneHttpServer.getLocalIpAddress()
        serverAddress = "$ip:$port"

        val selectedName = LocalMediaScanner.getFolderDisplayName(this, uri)
        val profile = ServerConfig.getPhoneServerProfile(this)
        storageName = if (forceSingleTree) {
            selectedName
        } else {
            hostProfile?.folders?.joinToString(", ") { it.name }
                ?.ifBlank { null } ?: (profile.storageName ?: selectedName)
        }

        if (hostProfile != null) {
            val activeFolders = if (!forceSingleTree && hostProfile.folders.isNotEmpty()) {
                hostProfile.folders
            } else {
                listOf(FolderPermission(uri.toString(), selectedName, hostProfile.canRead, hostProfile.canDownload, hostProfile.canWrite, hostProfile.canDelete))
            }
            SessionManager.updateProfileState(
                profileId = hostProfile.id,
                profileName = hostProfile.profileName,
                folders = activeFolders,
                read = hostProfile.canRead,
                download = hostProfile.canDownload,
                write = hostProfile.canWrite,
                delete = hostProfile.canDelete
            )
        } else {
            val prefs = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
            val permRead = prefs.getBoolean("host_perm_read", true)
            val permDownload = prefs.getBoolean("host_perm_download", true)
            val permUpload = prefs.getBoolean("host_perm_upload", true)
            val permDelete = prefs.getBoolean("host_perm_delete", false)
            SessionManager.updateProfileState(
                profileId = 0L,
                profileName = "Quick Share",
                folders = listOf(FolderPermission(uri.toString(), storageName, permRead, permDownload, permUpload, permDelete)),
                read = permRead,
                download = permDownload,
                write = permUpload,
                delete = permDelete
            )
        }

        server = PhoneHttpServer(this, port, uri).apply { start() }
        discoveryHost = DiscoveryHost(port, this).apply { start() }
        isRunning = true

        VideoOptimizer.onStatusChanged = {
            mainHandler.post { updateNotification() }
        }

        // ── Session Manager ───────────────────────────────────────────────────
        SessionManager.start(sessionMode, durationMs, idleMs, customPin = hostProfile?.pin.orEmpty())

        SessionManager.onTick = { remainingMs ->
            mainHandler.post { updateNotification() }
        }

        SessionManager.onExpired = {
            mainHandler.post {
                stopServer()
                stopSelf()
            }
        }

        SessionManager.onExtensionRequested = { clientIp ->
            mainHandler.post {
                pendingExtensionClientIp = clientIp
                showExtensionRequestNotification(clientIp)
            }
        }

        var lastActivityRefreshMs = 0L
        SessionManager.onActivityRefreshed = {
            val now = System.currentTimeMillis()
            if (now - lastActivityRefreshMs >= 30_000L) {
                lastActivityRefreshMs = now
                mainHandler.post {
                    if (isRunning) {
                        if (SessionManager.mode == SessionManager.Mode.IDLE_BASED) {
                            acquireWakeLock(SessionManager.mode, SessionManager.remainingMs)
                        }
                        updateNotification()
                    }
                }
            }
        }

        // WakeLock — held only for session duration in TIMED mode; otherwise partial indefinite
        acquireWakeLock(sessionMode, durationMs)

        startAsForeground(buildNotification())
        onServerStateChanged?.invoke()
    }

    private fun stopServer() {
        SessionManager.stop()
        SessionManager.onTick = null
        SessionManager.onExpired = null
        SessionManager.onExtensionRequested = null
        SessionManager.onActivityRefreshed = null
        PlaybackProgressStore.clear()   // wipe in-memory playback progress on session end
        discoveryHost?.stop()
        discoveryHost = null
        HotspotManager.stop()
        server?.stop()
        server = null
        VideoOptimizer.onStatusChanged = null
        VideoOptimizer.stop()
        isRunning = false
        pendingExtensionClientIp = null
        releaseWakeLock()
        onServerStateChanged?.invoke()
    }

    // ── Notifications ─────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serverChan = NotificationChannel(
                CHANNEL_ID,
                "Phone Server",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Runs the local media server on this phone" }

            val extendChan = NotificationChannel(
                "homehub_extend_request",
                "Session Extension Requests",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Client requests to extend server session" }

            getSystemService(NotificationManager::class.java).also {
                it.createNotificationChannel(serverChan)
                it.createNotificationChannel(extendChan)
            }
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, PhoneServerService::class.java).apply { action = ACTION_STOP }
        val stopPending = pendingService(501, stopIntent)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("mode", "host")
        }
        val openPending = pendingActivity(502, openIntent)

        val builder = notifBuilder(CHANNEL_ID)

        val sessionInfo = when (SessionManager.mode) {
            SessionManager.Mode.TIMED ->
                " · ⏱ ${SessionManager.getRemainingFormatted()} left"
            SessionManager.Mode.IDLE_BASED ->
                " · 💤 Idle: ${SessionManager.getRemainingFormatted()} left"
            SessionManager.Mode.INDEFINITE ->
                " · ∞ Running"
        }

        val optStatus = VideoOptimizer.currentStatus
        val contentLine = if (!optStatus.isNullOrBlank()) {
            "http://$serverAddress · $optStatus"
        } else {
            "http://$serverAddress · $storageName$sessionInfo"
        }

        builder.setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Gutur Gu Phone Server Active")
            .setContentText(contentLine)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Server", stopPending)

        val optState = VideoOptimizer.currentProgressState
        if (optState != null) {
            builder.setProgress(100, optState.progressPercent.coerceAtLeast(0), optState.progressPercent < 0)
        } else {
            builder.setProgress(0, 0, false)
        }

        return builder.build()
    }

    private fun updateNotification() {
        if (!isRunning) return
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun showExtensionRequestNotification(clientIp: String) {
        val acceptIntent = Intent(this, PhoneServerService::class.java).apply {
            action = ACTION_EXTEND
            putExtra(EXTRA_EXTEND_MS, 15 * 60_000L)
        }
        val rejectIntent = Intent(this, PhoneServerService::class.java).apply {
            action = ACTION_REJECT_EXTEND
        }
        val acceptPending = pendingService(601, acceptIntent)
        val rejectPending = pendingService(602, rejectIntent)

        val notif = notifBuilder("homehub_extend_request")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("⏱ Session Extension Request")
            .setContentText("Client ($clientIp) ne +15 min extend maanga hai")
            .addAction(android.R.drawable.ic_menu_add, "✅ Accept +15 min", acceptPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "❌ Reject", rejectPending)
            .setAutoCancel(false)
            .build()

        getSystemService(NotificationManager::class.java)?.notify(EXTEND_NOTIF_ID, notif)
    }

    private fun cancelExtensionNotification() {
        getSystemService(NotificationManager::class.java)?.cancel(EXTEND_NOTIF_ID)
    }

    // ── WakeLock ──────────────────────────────────────────────────────────────

    /**
     * Acquire WakeLock appropriate for the session mode:
     * - TIMED       → hold exactly durationMs + 60s buffer
     * - IDLE_BASED  → hold for idleTimeoutMs + buffer (refreshed on activity)
     * - INDEFINITE  → hold for 2 hours; released on stop (no auto-expiry)
     *
     * No 24h hardcoded timeout in any mode.
     */
    private fun acquireWakeLock(mode: SessionManager.Mode, durationMs: Long) {
        try {
            if (wakeLock == null) {
                wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GuturGu:PhoneServer")
            }
            wakeLock?.let {
                if (it.isHeld) it.release()
                val holdMs = when (mode) {
                    SessionManager.Mode.TIMED ->
                        (durationMs + 60_000L).coerceAtLeast(60_000L)
                    SessionManager.Mode.IDLE_BASED ->
                        (SessionManager.idleTimeoutMs + 60_000L).coerceAtLeast(60_000L)
                    SessionManager.Mode.INDEFINITE ->
                        2 * 60 * 60 * 1000L   // 2 hours; re-acquired if still running
                }
                it.acquire(holdMs)
            }
        } catch (_: Exception) { }

        try {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(lockMode, "GuturGu:PhoneServerWifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) { }
    }

    private fun releaseWakeLock() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
        wifiLock = null
    }

    // ── Foreground ────────────────────────────────────────────────────────────

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ── Helper builders ───────────────────────────────────────────────────────

    private fun pendingService(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        )

    private fun pendingActivity(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        )

    private fun immutableFlag() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

    @Suppress("DEPRECATION")
    private fun notifBuilder(channelId: String) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, channelId)
        else
            Notification.Builder(this)

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }
}
