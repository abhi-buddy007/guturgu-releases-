package com.homehub.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.OpenableColumns
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Keeps phone-to-PC uploads alive with full Pause, Resume, and Cancel support. */
class UploadService : Service() {
    companion object {
        const val ACTION_START = "com.homehub.app.action.START_UPLOAD"
        const val ACTION_PAUSE = "com.homehub.app.action.PAUSE_UPLOAD"
        const val ACTION_RESUME = "com.homehub.app.action.RESUME_UPLOAD"
        const val ACTION_CANCEL = "com.homehub.app.action.CANCEL_UPLOAD"

        const val EXTRA_ID = "upload_id"
        const val EXTRA_NAME = "upload_name"
        const val EXTRA_SIZE = "upload_size"
        const val EXTRA_STARTED = "upload_started"
        const val EXTRA_OFFSET = "upload_offset"

        private const val CHANNEL_ID = "homehub_uploads"
        private const val NOTIFICATION_ID = 4107

        @Volatile var isActive: Boolean = false
        @Volatile var onTransferUpdated: (() -> Unit)? = null

        @Volatile var currentUploadId: String? = null
        @Volatile var currentUri: Uri? = null
        @Volatile var currentName: String? = null
        @Volatile var currentSize: Long = -1L
        @Volatile var currentStarted: Long = 0L
        @Volatile var currentOffset: Long = 0L
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var wakeLock: PowerManager.WakeLock? = null
    private var activeCall: Call? = null
    @Volatile private var isPaused = false
    @Volatile private var isCancelled = false

    private val client by lazy {
        ClientSessionManager.httpClient.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.MINUTES)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        createNotificationChannel()

        when (action) {
            ACTION_PAUSE -> {
                val id = intent?.getStringExtra(EXTRA_ID) ?: currentUploadId
                if (id == currentUploadId) {
                    isPaused = true
                    activeCall?.cancel()
                }
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                val id = intent?.getStringExtra(EXTRA_ID) ?: currentUploadId
                isCancelled = true
                isPaused = false
                isActive = false
                val call = activeCall
                activeCall = null
                call?.cancel()
                if (id != null) {
                    cancelRecordedUpload(id)
                }
                val nameToNotify = currentName ?: "Upload"
                if (id != null) {
                    notifyServerCancel(nameToNotify, id)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                releaseWakeLock()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                val id = intent?.getStringExtra(EXTRA_ID) ?: currentUploadId
                if (id != null) {
                    val entry = getEntry(id)
                    val uri = intent?.data ?: currentUri
                    if (uri != null) {
                        currentUri = uri
                        currentUploadId = id
                        currentName = entry?.optString("name") ?: currentName ?: "Upload"
                        currentSize = entry?.optLong("totalBytes", -1L) ?: currentSize
                        currentOffset = entry?.optLong("bytes", 0L) ?: 0L
                        currentStarted = entry?.optLong("startedAt", System.currentTimeMillis()) ?: currentStarted
                        isPaused = false
                        isCancelled = false
                        isActive = true
                        startAsForeground(buildNotification(currentName ?: "Upload", 0, isIndeterminate = false, isPaused = false))
                        persist(id, currentName ?: "Upload", "Uploading", currentOffset, currentSize, currentStarted, 0L, uri.toString())
                        executor.execute { startUpload(uri, id, currentName ?: "Upload", currentSize, currentStarted, currentOffset, startId) }
                    }
                }
                return START_NOT_STICKY
            }
            else -> { // ACTION_START
                val uri = intent?.data
                if (uri == null) { stopSelf(startId); return START_NOT_STICKY }
                val id = intent.getStringExtra(EXTRA_ID) ?: "upload-${System.currentTimeMillis()}"
                val name = intent.getStringExtra(EXTRA_NAME) ?: "Phone upload"
                val size = intent.getLongExtra(EXTRA_SIZE, -1L)
                val started = intent.getLongExtra(EXTRA_STARTED, System.currentTimeMillis())
                val offset = intent.getLongExtra(EXTRA_OFFSET, 0L)

                currentUri = uri
                currentUploadId = id
                currentName = name
                currentSize = size
                currentStarted = started
                currentOffset = offset
                isPaused = false
                isCancelled = false
                isActive = true

                startAsForeground(buildNotification(name, 0, isIndeterminate = false, isPaused = false))
                persist(id, name, "Uploading", offset, size, started, 0L, uri.toString())
                acquireWakeLock()
                executor.execute { startUpload(uri, id, name, size, started, offset, startId) }
                return START_NOT_STICKY
            }
        }
    }

    private fun queryServerPartOffset(id: String, totalSize: Long): Long {
        return try {
            val statusUrl = ServerConfig.getFullUrl(this, "/api/upload/status?id=${java.net.URLEncoder.encode(id, "UTF-8")}")
            val req = Request.Builder().url(statusUrl).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return 0L
                val obj = JSONObject(resp.body?.string().orEmpty())
                val exists = obj.optBoolean("exists", false)
                val bytes = obj.optLong("bytes", 0L)
                if (exists && bytes > 0L && (totalSize <= 0L || bytes < totalSize)) bytes else 0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun startUpload(uri: Uri, id: String, name: String, size: Long, started: Long, offset: Long, startId: Int) {
        if (isCancelled) return
        val effectiveOffset = if (offset > 0L) queryServerPartOffset(id, size) else 0L
        var uploaded = effectiveOffset
        var lastSaved = 0L
        var success = false
        var isPermissionDenied = false
        var finalStatus = "Failed: Upload did not finish"

        try {
            val actualName = queryName(uri) ?: name
            val mediaType = contentResolver.getType(uri)?.toMediaTypeOrNull()
                ?: "application/octet-stream".toMediaTypeOrNull()

            val content = ContentUriRequestBody(contentResolver, uri, mediaType, size, effectiveOffset) {
                isCancelled || isPaused
            }
            val multipartBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("files", actualName, content)
                .addFormDataPart("offset", effectiveOffset.toString())
                .addFormDataPart("total_bytes", size.toString())

            val tracked = ProgressRequestBody(multipartBuilder.build()) { sent, total, speed ->
                uploaded = effectiveOffset + sent
                if (size > 0L) uploaded = uploaded.coerceAtMost(size)
                currentOffset = uploaded

                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastSaved > 800L || (size > 0L && uploaded >= size)) {
                    lastSaved = now
                    persist(id, actualName, "Uploading", uploaded, size, started, speed, uri.toString())
                    updateNotification(actualName, uploaded, size, speed, isPaused = false)
                }
            }

            val serverUrl = ServerConfig.getFullUrl(this, "/api/upload")
            val request = Request.Builder()
                .url(serverUrl)
                .addHeader("X-Upload-Id", id)
                .addHeader("X-Upload-Offset", effectiveOffset.toString())
                .addHeader("X-Upload-Total-Bytes", size.toString())
                .post(tracked)
                .build()
            val call = client.newCall(request)
            activeCall = call

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val rawBody = response.body?.string().orEmpty()
                    if (response.code == 409 && effectiveOffset > 0L) {
                        // Server has no matching partial file; restart cleanly from byte 0
                        activeCall = null
                        persist(id, actualName, "Uploading", 0L, size, started, 0L, uri.toString())
                        startUpload(uri, id, name, size, started, 0L, startId)
                        return
                    }
                    if (response.code == 403) {
                        val friendlyMsg = try {
                            val json = JSONObject(rawBody)
                            json.optString("message").ifBlank {
                                json.optString("error").ifBlank { "You do not have permission to upload to this server." }
                            }
                        } catch (_: Exception) {
                            "You do not have permission to upload to this server."
                        }
                        isPermissionDenied = true
                        ClientSessionManager.onPermissionDenied?.invoke(friendlyMsg)
                        throw IOException(friendlyMsg)
                    }
                    val body = rawBody.take(180)
                    throw IOException("Server ${response.code}${if (body.isNotBlank()) ": $body" else ""}")
                }
                success = true
                finalStatus = "Completed"
            }
        } catch (e: Exception) {
            when {
                isCancelled -> {
                    finalStatus = "Cancelled"
                    notifyServerCancel(name, id)
                }
                isPaused -> {
                    finalStatus = "Paused"
                }
                else -> {
                    finalStatus = "Failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
                }
            }
        } finally {
            activeCall = null
        }

        if (isPermissionDenied) {
            removeEntry(id)
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
            return
        }

        val finalBytes = if (success && size > 0L) size else uploaded
        persist(id, name, finalStatus, finalBytes, size, started, 0L, uri.toString())

        if (finalStatus == "Paused") {
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildNotification(name, calculatePercent(finalBytes, size), isIndeterminate = false, isPaused = true)
            )
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
            return
        } else if (finalStatus == "Cancelled") {
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
            return
        } else {
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildNotification(name, calculatePercent(finalBytes, size), isIndeterminate = false, isPaused = false, completed = true, success = success)
            )
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
        }
    }

    private fun calculatePercent(bytes: Long, total: Long): Int {
        return if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
    }

    private fun notifyServerCancel(filename: String, uploadId: String? = currentUploadId) {
        executor.execute {
            try {
                val json = JSONObject().apply {
                    put("filename", filename)
                    if (!uploadId.isNullOrBlank()) put("id", uploadId)
                }
                val body = json.toString().toRequestBody("application/json".toMediaTypeOrNull())
                val query = if (!uploadId.isNullOrBlank()) "?id=${java.net.URLEncoder.encode(uploadId, "UTF-8")}" else ""
                val cancelUrl = ServerConfig.getFullUrl(this, "/api/upload/cancel$query")
                val req = Request.Builder().url(cancelUrl).post(body).build()
                client.newCall(req).execute().close()
            } catch (_: Exception) { }
        }
    }

    private fun cancelRecordedUpload(id: String) {
        val entry = getEntry(id)
        val name = entry?.optString("name") ?: ""
        persist(id, name, "Cancelled", entry?.optLong("bytes", 0L) ?: 0L, entry?.optLong("totalBytes", 0L) ?: 0L, entry?.optLong("startedAt", System.currentTimeMillis()) ?: 0L, 0L, entry?.optString("url", "") ?: "")
        notifyServerCancel(name, id)
    }

    private fun queryName(uri: Uri): String? = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (cursor.moveToFirst() && column >= 0) cursor.getString(column) else null
    }

    private fun getEntry(id: String): JSONObject? {
        val prefs = getSharedPreferences("transfer_history", MODE_PRIVATE)
        val saved = prefs.getString("entries", "[]") ?: "[]"
        return try {
            val array = JSONArray(saved)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                if (o.optString("id") == id) return o
            }
            null
        } catch (_: Exception) { null }
    }

    private fun removeEntry(id: String) {
        val prefs = getSharedPreferences("transfer_history", MODE_PRIVATE)
        val saved = prefs.getString("entries", "[]") ?: "[]"
        val entries = JSONArray()
        try {
            val old = JSONArray(saved)
            for (i in 0 until old.length()) {
                if (old.getJSONObject(i).optString("id") != id) entries.put(old.getJSONObject(i))
            }
        } catch (_: Exception) { }
        prefs.edit().putString("entries", entries.toString()).apply()
        onTransferUpdated?.invoke()
    }

    private fun persist(
        id: String,
        name: String,
        status: String,
        bytes: Long,
        total: Long,
        started: Long,
        speed: Long,
        uriString: String
    ) {
        val prefs = getSharedPreferences("transfer_history", MODE_PRIVATE)
        val saved = prefs.getString("entries", "[]") ?: "[]"
        val entries = JSONArray()
        try {
            val old = JSONArray(saved)
            for (i in 0 until old.length()) if (old.getJSONObject(i).optString("id") != id) entries.put(old.getJSONObject(i))
        } catch (_: Exception) { }
        val updated = JSONObject().apply {
            put("id", id)
            put("name", name)
            put("direction", "upload")
            put("status", status)
            put("bytes", bytes)
            put("totalBytes", total)
            put("startedAt", started)
            put("speedBytesPerSecond", speed)
            put("downloadManagerId", -1L)
            put("url", uriString)
        }
        val result = JSONArray().apply {
            put(updated)
            for (i in 0 until entries.length()) if (i < 99) put(entries.getJSONObject(i))
        }
        prefs.edit().putString("entries", result.toString()).apply()
        onTransferUpdated?.invoke()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Uploads", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateNotification(name: String, bytes: Long, total: Long, speed: Long, isPaused: Boolean) {
        val percent = calculatePercent(bytes, total)
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            buildNotification(name, percent, isIndeterminate = false, isPaused = isPaused, speed = speed)
        )
    }

    private fun buildNotification(
        name: String,
        percent: Int,
        isIndeterminate: Boolean,
        isPaused: Boolean,
        completed: Boolean = false,
        success: Boolean = true,
        speed: Long = 0L
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)

        val progress = if (completed) 100 else percent.coerceIn(0, 100)
        val speedText = if (speed > 0) " (${(speed / (1024 * 1024.0)).format(1)} MB/s)" else ""

        val title = when {
            completed -> if (success) "Upload complete" else "Upload stopped"
            isPaused -> "Upload paused"
            else -> "Uploading to HomeHub"
        }
        val content = when {
            completed -> name
            isPaused -> "$name · $progress% (Paused)"
            else -> "$name · $progress%$speedText"
        }

        builder.setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(!completed && !isPaused)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, isIndeterminate && !completed)

        // Add Pause / Resume and Cancel Action buttons right inside the notification
        if (!completed) {
            if (isPaused) {
                val resumeIntent = Intent(this, UploadService::class.java).apply {
                    action = ACTION_RESUME
                    putExtra(EXTRA_ID, currentUploadId)
                    data = currentUri
                }
                val resumePending = PendingIntent.getService(
                    this, 101, resumeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
                )
                builder.addAction(android.R.drawable.ic_media_play, "Resume", resumePending)
            } else {
                val pauseIntent = Intent(this, UploadService::class.java).apply {
                    action = ACTION_PAUSE
                    putExtra(EXTRA_ID, currentUploadId)
                }
                val pausePending = PendingIntent.getService(
                    this, 102, pauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
                )
                builder.addAction(android.R.drawable.ic_media_pause, "Pause", pausePending)
            }

            val cancelIntent = Intent(this, UploadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_ID, currentUploadId)
            }
            val cancelPending = PendingIntent.getService(
                this, 103, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
        }

        return builder.build()
    }

    private fun Double.format(digits: Int) = String.format(java.util.Locale.getDefault(), "%.${digits}f", this)

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GuturGu:Upload")
            }
            wakeLock?.let { if (!it.isHeld) it.acquire(6 * 60 * 60 * 1000L) }
        } catch (_: Exception) { }
    }

    private fun releaseWakeLock() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) { }
    }

    override fun onDestroy() {
        isActive = false
        releaseWakeLock()
        executor.shutdownNow()
        super.onDestroy()
    }
}
