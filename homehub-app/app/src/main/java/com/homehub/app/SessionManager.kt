package com.homehub.app

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * SessionManager — manages phone server session lifecycle.
 *
 * Three modes (inspired by Jellyfin's session handling):
 *  - TIMED       : wall-clock timer; auto-stops after chosen duration
 *  - INDEFINITE  : runs until manually stopped; no idle watcher; no countdown
 *  - IDLE_BASED  : auto-stops if no client ping for idleTimeoutMs
 *
 * Usage:
 *   SessionManager.start(mode, durationMs, idleTimeoutMs, onTick, onExpired)
 *   SessionManager.stop()
 *   SessionManager.extend(extraMs)
 *   SessionManager.recordClientActivity(clientIp)   ← called on each /api/session/ping
 *   SessionManager.requestExtension(clientIp)       ← called on /api/session/extend-request
 *   SessionManager.acceptExtension(extraMs)         ← called on /api/session/extend
 */
object SessionManager {

    const val MAX_CONNECTED_DEVICES = 10

    enum class Mode { TIMED, INDEFINITE, IDLE_BASED }

    // ── State ─────────────────────────────────────────────────────────────────
    @Volatile var mode: Mode = Mode.INDEFINITE
        private set
    @Volatile var isActive: Boolean = false
        private set
    @Volatile private var sessionPin: String = ""

    /** Remaining session time in ms. Only meaningful for TIMED mode. */
    @Volatile var remainingMs: Long = 0L
        private set

    /** Idle timeout in ms (IDLE_BASED mode). Default 10 minutes. */
    @Volatile var idleTimeoutMs: Long = 10 * 60 * 1000L

    // Active Host Profile & Granular Permissions
    @Volatile var activeProfileId: Long = 0L
    @Volatile var activeProfileName: String = "Quick Share"
    @Volatile var activeFolders: List<FolderPermission> = emptyList()
    @Volatile var canRead: Boolean = true
    @Volatile var canDownload: Boolean = true
    @Volatile var canWrite: Boolean = true
    @Volatile var canDelete: Boolean = false

    private val sessionStartMs = AtomicLong(0L)
    private val sessionDurationMs = AtomicLong(0L)
    private val lastClientActivityMs = AtomicLong(0L)

    // Rate-limit: map of clientIp → last extension-request timestamp
    private val extensionRequestTimestamps = ConcurrentHashMap<String, Long>()
    // Active clients: map of clientIp → last ping/activity timestamp
    private val activeClients = ConcurrentHashMap<String, Long>()
    private val authorizedIps = ConcurrentHashMap.newKeySet<String>()
    private val blockedIps = ConcurrentHashMap.newKeySet<String>()
    private val failedPinAttempts = ConcurrentHashMap<String, Pair<Int, Long>>()
    private val EXTENSION_RATE_LIMIT_MS = 5 * 60 * 1000L   // 5 minutes
    private val PIN_RATE_LIMIT_WINDOW_MS = 60_000L
    private val MAX_FAILED_PIN_ATTEMPTS = 5

    // ── Scheduler ─────────────────────────────────────────────────────────────
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "GuturGu-SessionTimer").apply { isDaemon = true }
    }
    private var tickFuture: ScheduledFuture<*>? = null

    // ── Callbacks ─────────────────────────────────────────────────────────────
    /** Called every 10 seconds with remaining ms (TIMED) or idle ms elapsed (IDLE). */
    @Volatile var onTick: ((remainingMs: Long) -> Unit)? = null
    /** Called when session expires. Must stop the server on this callback. */
    @Volatile var onExpired: (() -> Unit)? = null
    /** Called when a client requests an extension (host must decide). */
    @Volatile var onExtensionRequested: ((clientIp: String) -> Unit)? = null
    /** Called when session is extended or idle timer is reset (e.g. to refresh WakeLock). */
    @Volatile var onActivityRefreshed: (() -> Unit)? = null
    /** Called when an 11th device is rejected because MAX_CONNECTED_DEVICES is reached. */
    @Volatile var onConnectionRejectedLimit: ((clientIp: String) -> Unit)? = null

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    fun generateRandomPin(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // Removed O,0,I,1 to avoid confusion
        val random = java.security.SecureRandom()
        return (1..4).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    /**
     * Start a new session.
     * @param sessionMode  TIMED / INDEFINITE / IDLE_BASED
     * @param durationMs   Only used in TIMED mode (e.g. 30 * 60_000L for 30 min)
     * @param idleMs       Only used in IDLE_BASED mode (default 10 min)
     */
    fun start(
        sessionMode: Mode,
        durationMs: Long = 0L,
        idleMs: Long = 10 * 60 * 1000L,
        customPin: String = ""
    ) {
        stop()   // cancel any previous session first

        mode = sessionMode
        isActive = true
        val cleanedPin = customPin.trim().uppercase()
        sessionPin = if (cleanedPin.length >= 4) cleanedPin else generateRandomPin()
        idleTimeoutMs = idleMs
        lastClientActivityMs.set(System.currentTimeMillis())
        sessionStartMs.set(System.currentTimeMillis())
        sessionDurationMs.set(durationMs)
        extensionRequestTimestamps.clear()
        failedPinAttempts.clear()

        when (sessionMode) {
            Mode.INDEFINITE -> {
                // No timer — only manual stop. No tick needed.
                remainingMs = Long.MAX_VALUE
            }
            Mode.TIMED -> {
                remainingMs = durationMs
                tickFuture = scheduler.scheduleAtFixedRate(::timedTick, 10L, 10L, TimeUnit.SECONDS)
            }
            Mode.IDLE_BASED -> {
                remainingMs = idleMs
                tickFuture = scheduler.scheduleAtFixedRate(::idleTick, 10L, 10L, TimeUnit.SECONDS)
            }
        }
    }

    /** Stop session and cancel all timers. */
    fun stop() {
        isActive = false
        sessionPin = ""
        tickFuture?.cancel(false)
        tickFuture = null
        remainingMs = 0L
        extensionRequestTimestamps.clear()
        activeClients.clear()
        authorizedIps.clear()
    }

    /**
     * Extend the session by extraMs.
     * - TIMED: adds to remaining time
     * - IDLE_BASED: resets idle timer
     * - INDEFINITE: no-op
     */
    fun extend(extraMs: Long) {
        when (mode) {
            Mode.TIMED -> {
                remainingMs = (remainingMs + extraMs).coerceAtMost(24 * 60 * 60 * 1000L)
                sessionDurationMs.set(sessionDurationMs.get() + extraMs)
                onActivityRefreshed?.invoke()
            }
            Mode.IDLE_BASED -> {
                lastClientActivityMs.set(System.currentTimeMillis())
                remainingMs = idleTimeoutMs
                onActivityRefreshed?.invoke()
            }
            Mode.INDEFINITE -> { /* no-op */ }
        }
    }

    /** Atomically checks/acquires one of the MAX_CONNECTED_DEVICES slots without evicting active clients. */
    @Synchronized
    fun tryAcquireConnectionSlot(clientIp: String?): Boolean {
        val now = System.currentTimeMillis()
        val cutoff = now - 90_000L
        val it = activeClients.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.value < cutoff) {
                it.remove()
                authorizedIps.remove(entry.key)
            }
        }
        if (clientIp.isNullOrBlank() || clientIp == "127.0.0.1" || clientIp == "::1") {
            return true
        }
        if (activeClients.containsKey(clientIp)) {
            activeClients[clientIp] = now
            return true
        }
        if (activeClients.size >= MAX_CONNECTED_DEVICES) {
            onConnectionRejectedLimit?.invoke(clientIp)
            return false
        }
        activeClients[clientIp] = now
        return true
    }

    /** Record a client activity ping. Used by IDLE_BASED mode to reset idle countdown. */
    fun recordClientActivity(clientIp: String) {
        val now = System.currentTimeMillis()
        lastClientActivityMs.set(now)
        if (clientIp.isNotBlank() && clientIp != "127.0.0.1" && activeClients.containsKey(clientIp)) {
            activeClients[clientIp] = now
        }
        if (mode == Mode.IDLE_BASED) {
            remainingMs = idleTimeoutMs
            onActivityRefreshed?.invoke()
        }
    }

    /** Number of distinct client IPs active within the last 90 seconds. */
    fun getConnectedDeviceCount(): Int {
        val cutoff = System.currentTimeMillis() - 90_000L
        activeClients.entries.removeIf { it.value < cutoff }
        return activeClients.size
    }

    fun getConnectedDevices(): List<String> {
        val cutoff = System.currentTimeMillis() - 90_000L
        activeClients.entries.removeIf { it.value < cutoff }
        return activeClients.keys.sorted()
    }

    fun kickDevice(clientIp: String) {
        activeClients.remove(clientIp)
        authorizedIps.remove(clientIp)
        if (clientIp.isNotBlank() && clientIp != "127.0.0.1") {
            blockedIps.add(clientIp)
        }
    }

    fun authorizeClient(clientIp: String?) {
        if (!clientIp.isNullOrBlank()) {
            authorizedIps.add(clientIp)
        }
    }

    fun isClientAuthorized(clientIp: String?): Boolean = !clientIp.isNullOrBlank() && clientIp in authorizedIps

    fun isBlocked(clientIp: String?): Boolean = !clientIp.isNullOrBlank() && clientIp in blockedIps

    fun isVerifyRateLimited(clientIp: String?): Boolean {
        if (clientIp.isNullOrBlank()) return false
        val entry = failedPinAttempts[clientIp] ?: return false
        val now = System.currentTimeMillis()
        if (now - entry.second > PIN_RATE_LIMIT_WINDOW_MS) {
            failedPinAttempts.remove(clientIp)
            return false
        }
        return entry.first >= MAX_FAILED_PIN_ATTEMPTS
    }

    fun recordFailedPinAttempt(clientIp: String?) {
        if (clientIp.isNullOrBlank()) return
        val now = System.currentTimeMillis()
        val prev = failedPinAttempts[clientIp]
        val nextCount = if (prev == null || now - prev.second > PIN_RATE_LIMIT_WINDOW_MS) 1 else prev.first + 1
        failedPinAttempts[clientIp] = nextCount to now
    }

    fun clearFailedPinAttempts(clientIp: String?) {
        if (!clientIp.isNullOrBlank()) failedPinAttempts.remove(clientIp)
    }

    fun updateProfileState(
        profileId: Long,
        profileName: String,
        folders: List<FolderPermission>,
        read: Boolean,
        download: Boolean,
        write: Boolean,
        delete: Boolean
    ) {
        activeProfileId = profileId
        activeProfileName = profileName
        activeFolders = folders
        canRead = read
        canDownload = download
        canWrite = write
        canDelete = delete
    }

    fun getSummaryText(): String {
        val count = activeFolders.size.coerceAtLeast(1)
        val fLabel = if (count == 1) "1 Folder Shared" else "$count Folders Shared"
        val rw = when {
            canRead && canWrite && canDownload -> "Full Access"
            canRead && !canDownload && !canWrite -> "Read-Only (Stream)"
            canRead && canWrite -> "Stream + Upload"
            canRead -> "Stream Only"
            else -> "Restricted"
        }
        val del = if (canDelete) "Delete Allowed" else "Delete Blocked"
        return "$fLabel • $rw • $del"
    }

    /**
     * Client requests a session extension.
     * Rate limited: 1 request per 5 minutes per IP.
     * @return true if request was accepted (not rate-limited), false if throttled
     */
    fun requestExtension(clientIp: String): Boolean {
        val now = System.currentTimeMillis()
        val lastRequest = extensionRequestTimestamps[clientIp] ?: 0L
        if (now - lastRequest < EXTENSION_RATE_LIMIT_MS) {
            return false   // rate limited
        }
        extensionRequestTimestamps[clientIp] = now
        onExtensionRequested?.invoke(clientIp)
        return true
    }

    /** Get remaining extension rate-limit cooldown for an IP, in seconds. */
    fun extensionCooldownSec(clientIp: String): Long {
        val lastRequest = extensionRequestTimestamps[clientIp] ?: 0L
        val elapsed = System.currentTimeMillis() - lastRequest
        return ((EXTENSION_RATE_LIMIT_MS - elapsed) / 1000L).coerceAtLeast(0L)
    }

    fun getPin(): String = sessionPin

    fun getRemainingFormatted(): String {
        val ms = remainingMs
        if (ms <= 0L || ms == Long.MAX_VALUE) return if (mode == Mode.INDEFINITE) "∞" else "0:00"
        val totalSec = ms / 1000L
        val hours = totalSec / 3600
        val minutes = (totalSec % 3600) / 60
        val seconds = totalSec % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internal tick logic (runs on scheduler thread every 10s)
    // ─────────────────────────────────────────────────────────────────────────

    private fun timedTick() {
        if (!isActive) return
        remainingMs = (remainingMs - 10_000L).coerceAtLeast(0L)
        onTick?.invoke(remainingMs)
        if (remainingMs <= 0L) {
            isActive = false
            tickFuture?.cancel(false)
            onExpired?.invoke()
        }
    }

    private fun idleTick() {
        if (!isActive) return
        val idleSinceMs = System.currentTimeMillis() - lastClientActivityMs.get()
        remainingMs = (idleTimeoutMs - idleSinceMs).coerceAtLeast(0L)
        onTick?.invoke(remainingMs)
        if (idleSinceMs >= idleTimeoutMs) {
            isActive = false
            tickFuture?.cancel(false)
            onExpired?.invoke()
        }
    }
}
