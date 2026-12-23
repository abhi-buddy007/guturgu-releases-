package com.homehub.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Foreground service for PC-to-phone downloads with full Pause, Resume, and Cancel. */
class DownloadService : Service() {
    companion object {
        const val ACTION_START = "com.homehub.app.action.START_DOWNLOAD"
        const val ACTION_PAUSE = "com.homehub.app.action.PAUSE_DOWNLOAD"
        const val ACTION_RESUME = "com.homehub.app.action.RESUME_DOWNLOAD"
        const val ACTION_CANCEL = "com.homehub.app.action.CANCEL_DOWNLOAD"

        const val EXTRA_ID = "download_id"
        const val EXTRA_NAME = "download_name"
        const val EXTRA_URL = "download_url"
        const val EXTRA_TOTAL_BYTES = "download_total_bytes"

        private const val CHANNEL_ID = "homehub_downloads"
        private const val NOTIFICATION_ID = 4108

        @Volatile var isActive: Boolean = false
        @Volatile var currentDownloadId: String? = null
        @Volatile var currentName: String? = null
        @Volatile var currentUrl: String? = null
        @Volatile var currentTotalBytes: Long = -1L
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
                val id = intent?.getStringExtra(EXTRA_ID) ?: currentDownloadId
                if (id == currentDownloadId) {
                    isPaused = true
                    activeCall?.cancel()
                }
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                val id = intent?.getStringExtra(EXTRA_ID) ?: currentDownloadId
                isCancelled = true
                isPaused = false
                isActive = false
                val call = activeCall
                activeCall = null
                call?.cancel()
                if (id != null) {
                    cancelRecordedDownload(id)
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
                val id = intent?.getStringExtra(EXTRA_ID) ?: currentDownloadId
                if (id != null) {
                    val entry = getEntry(id)
                    val url = intent?.getStringExtra(EXTRA_URL) ?: entry?.optString("url") ?: currentUrl
                    val name = intent?.getStringExtra(EXTRA_NAME) ?: entry?.optString("name") ?: currentName ?: "Download"
                    val total = entry?.optLong("totalBytes", -1L) ?: currentTotalBytes

                    if (!url.isNullOrBlank()) {
                        currentDownloadId = id
                        currentName = name
                        currentUrl = url
                        currentTotalBytes = total
                        isPaused = false
                        isCancelled = false
                        isActive = true

                        val partFile = getPartFile(name)
                        val existingBytes = if (partFile.exists()) partFile.length() else 0L

                        startAsForeground(buildNotification(name, calculatePercent(existingBytes, total), isPaused = false))
                        persist(id, name, "Downloading", existingBytes, total, System.currentTimeMillis(), 0L, url)
                        acquireWakeLock()
                        executor.execute { startDownload(id, name, url, total, startId) }
                    }
                }
                return START_NOT_STICKY
            }
            else -> { // ACTION_START
                val id = intent?.getStringExtra(EXTRA_ID) ?: "download-${System.currentTimeMillis()}"
                val name = intent?.getStringExtra(EXTRA_NAME) ?: "Downloaded File"
                val url = intent?.getStringExtra(EXTRA_URL) ?: ""
                val total = intent?.getLongExtra(EXTRA_TOTAL_BYTES, -1L) ?: -1L

                if (url.isBlank()) { stopSelf(startId); return START_NOT_STICKY }

                currentDownloadId = id
                currentName = name
                currentUrl = url
                currentTotalBytes = total
                isPaused = false
                isCancelled = false
                isActive = true

                startAsForeground(buildNotification(name, 0, isPaused = false))
                persist(id, name, "Downloading", 0L, total, System.currentTimeMillis(), 0L, url)
                acquireWakeLock()
                executor.execute { startDownload(id, name, url, total, startId) }
                return START_NOT_STICKY
            }
        }
    }

    private fun startDownload(id: String, name: String, url: String, expectedTotal: Long, startId: Int) {
        val partFile = getPartFile(name)
        val targetFile = getTargetFile(name)
        var downloaded = if (partFile.exists()) partFile.length() else 0L
        var totalBytes = expectedTotal
        var success = false
        var isPermissionDenied = false
        var finalStatus = "Failed"

        var smoothedSpeed = 0L
        var sampleBytes = 0L
        var sampleStart = System.nanoTime()
        var lastSaved = 0L

        try {
            val reqBuilder = Request.Builder().url(url)
            if (downloaded > 0L) {
                reqBuilder.header("Range", "bytes=$downloaded-")
            }

            val request = reqBuilder.build()
            val call = client.newCall(request)
            activeCall = call

            call.execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    if (response.code == 403) {
                        val rawBody = response.body?.string().orEmpty()
                        val friendlyMsg = try {
                            val json = JSONObject(rawBody)
                            json.optString("message").ifBlank {
                                json.optString("error").ifBlank { "The Host has set this folder to Read-Only. Downloading is restricted." }
                            }
                        } catch (_: Exception) {
                            "The Host has set this folder to Read-Only. Downloading is restricted."
                        }
                        isPermissionDenied = true
                        ClientSessionManager.onPermissionDenied?.invoke(friendlyMsg)
                        throw IOException(friendlyMsg)
                    }
                    throw IOException("Server response code ${response.code}")
                }

                val body = response.body ?: throw IOException("Empty response body")
                val isResumeAppend = downloaded > 0L && response.code == 206
                if (downloaded > 0L && response.code == 200) {
                    downloaded = 0L
                    totalBytes = body.contentLength().coerceAtLeast(0L)
                } else if (totalBytes <= 0L) {
                    val bodyLen = body.contentLength()
                    if (bodyLen > 0L) totalBytes = downloaded + bodyLen
                }

                FileOutputStream(partFile, isResumeAppend).use { fos ->
                    val stream = body.byteStream()
                    val buffer = ByteArray(256 * 1024)

                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        fos.write(buffer, 0, count)
                        downloaded += count
                        sampleBytes += count

                        val now = System.nanoTime()
                        val elapsed = now - sampleStart
                        if (elapsed >= 500_000_000L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            val instant = if (elapsed > 0) (sampleBytes * 1_000_000_000L / elapsed) else 0L
                            smoothedSpeed = if (smoothedSpeed == 0L) instant else ((smoothedSpeed * 0.70) + (instant * 0.30)).toLong()
                            sampleBytes = 0L
                            sampleStart = now

                            val nowMs = android.os.SystemClock.elapsedRealtime()
                            if (nowMs - lastSaved > 800L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastSaved = nowMs
                                persist(id, name, "Downloading", downloaded, totalBytes, System.currentTimeMillis(), smoothedSpeed, url)
                                updateNotification(name, downloaded, totalBytes, smoothedSpeed, isPaused = false)
                            }
                        }
                    }
                    fos.flush()
                }

                if (totalBytes <= 0L || downloaded >= totalBytes) {
                    success = true
                    finalStatus = "Completed"
                }
            }
        } catch (e: Exception) {
            when {
                isCancelled -> {
                    finalStatus = "Cancelled"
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

        if (success) {
            val savedOk = saveToPublicDownloads(partFile, name)
            val statusText = if (savedOk) "Completed" else "Failed: Could not save to Downloads"
            persist(id, name, statusText, downloaded, totalBytes, System.currentTimeMillis(), 0L, url)
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildNotification(name, if (savedOk) 100 else calculatePercent(downloaded, totalBytes), isPaused = false, completed = true, success = savedOk)
            )
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
        } else if (finalStatus == "Paused") {
            persist(id, name, "Paused", downloaded, totalBytes, System.currentTimeMillis(), 0L, url)
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildNotification(name, calculatePercent(downloaded, totalBytes), isPaused = true)
            )
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
        } else if (isPermissionDenied) {
            partFile.delete()
            removeEntry(id)
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
        } else if (finalStatus == "Cancelled") {
            partFile.delete()
            persist(id, name, "Cancelled", 0L, totalBytes, System.currentTimeMillis(), 0L, url)
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
        } else {
            persist(id, name, finalStatus, downloaded, totalBytes, System.currentTimeMillis(), 0L, url)
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                buildNotification(name, calculatePercent(downloaded, totalBytes), isPaused = false, completed = true, success = false)
            )
            releaseWakeLock()
            isActive = false
            stopSelfResult(startId)
        }
    }

    private fun saveToPublicDownloads(partFile: File, name: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val mimeType = getMimeType(name)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Gutur Gu")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
                try {
                    val out = contentResolver.openOutputStream(uri)
                    if (out == null) {
                        runCatching { contentResolver.delete(uri, null, null) }
                        return false
                    }
                    out.use { stream ->
                        partFile.inputStream().use { inp -> inp.copyTo(stream) }
                    }
                } catch (e: Exception) {
                    runCatching { contentResolver.delete(uri, null, null) }
                    throw e
                }
                partFile.delete()
                true
            } else {
                val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!publicDir.exists()) publicDir.mkdirs()
                val targetFile = File(publicDir, sanitizeFileName(name))
                val moved = partFile.renameTo(targetFile) || run {
                    partFile.inputStream().use { inp ->
                        FileOutputStream(targetFile).use { out -> inp.copyTo(out) }
                    }
                    partFile.delete()
                    targetFile.exists()
                }
                if (moved) {
                    MediaScannerConnection.scanFile(this, arrayOf(targetFile.absolutePath), null, null)
                }
                moved
            }
        } catch (_: Exception) {
            val targetFile = getTargetFile(name)
            val fallbackMoved = runCatching {
                partFile.renameTo(targetFile) || run {
                    partFile.inputStream().use { inp ->
                        FileOutputStream(targetFile).use { out -> inp.copyTo(out) }
                    }
                    partFile.delete()
                    targetFile.exists()
                }
            }.getOrDefault(false)
            if (fallbackMoved) {
                MediaScannerConnection.scanFile(this, arrayOf(targetFile.absolutePath), null, null)
            }
            fallbackMoved
        }
    }

    private fun getMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    private fun getDownloadsDir(): File {
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: cacheDir
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun sanitizeFileName(name: String): String {
        val base = File(name.replace('\\', '/')).name.replace("..", "_").trim()
        return base.ifBlank { "download_${System.currentTimeMillis()}" }
    }

    private fun getTargetFile(name: String): File = File(getDownloadsDir(), sanitizeFileName(name))
    private fun getPartFile(name: String): File = File(getDownloadsDir(), "${sanitizeFileName(name)}.part")

    private fun cancelRecordedDownload(id: String) {
        val entry = getEntry(id)
        val name = entry?.optString("name") ?: ""
        if (name.isNotBlank()) getPartFile(name).delete()
        persist(id, name, "Cancelled", 0L, entry?.optLong("totalBytes", 0L) ?: 0L, System.currentTimeMillis(), 0L, entry?.optString("url", "") ?: "")
    }

    private fun calculatePercent(bytes: Long, total: Long): Int {
        return if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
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
        UploadService.onTransferUpdated?.invoke()
    }

    private fun persist(
        id: String,
        name: String,
        status: String,
        bytes: Long,
        total: Long,
        started: Long,
        speed: Long,
        url: String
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
            put("direction", "download")
            put("status", status)
            put("bytes", bytes)
            put("totalBytes", total)
            put("startedAt", started)
            put("speedBytesPerSecond", speed)
            put("downloadManagerId", -1L)
            put("url", url)
        }
        val result = JSONArray().apply {
            put(updated)
            for (i in 0 until entries.length()) if (i < 99) put(entries.getJSONObject(i))
        }
        prefs.edit().putString("entries", result.toString()).apply()
        UploadService.onTransferUpdated?.invoke()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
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
            buildNotification(name, percent, isPaused = isPaused, speed = speed)
        )
    }

    private fun buildNotification(
        name: String,
        percent: Int,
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
            completed -> if (success) "Download complete" else "Download stopped"
            isPaused -> "Download paused"
            else -> "Downloading from HomeHub"
        }
        val content = when {
            completed -> name
            isPaused -> "$name · $progress% (Paused)"
            else -> "$name · $progress%$speedText"
        }

        builder.setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(!completed && !isPaused)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, false)

        if (!completed) {
            if (isPaused) {
                val resumeIntent = Intent(this, DownloadService::class.java).apply {
                    action = ACTION_RESUME
                    putExtra(EXTRA_ID, currentDownloadId)
                }
                val resumePending = PendingIntent.getService(
                    this, 201, resumeIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
                )
                builder.addAction(android.R.drawable.ic_media_play, "Resume", resumePending)
            } else {
                val pauseIntent = Intent(this, DownloadService::class.java).apply {
                    action = ACTION_PAUSE
                    putExtra(EXTRA_ID, currentDownloadId)
                }
                val pausePending = PendingIntent.getService(
                    this, 202, pauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
                )
                builder.addAction(android.R.drawable.ic_media_pause, "Pause", pausePending)
            }

            val cancelIntent = Intent(this, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_ID, currentDownloadId)
            }
            val cancelPending = PendingIntent.getService(
                this, 203, cancelIntent,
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
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GuturGu:Download")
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
