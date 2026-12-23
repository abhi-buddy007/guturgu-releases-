package com.homehub.app.feature.smartbuffer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import com.homehub.app.ClientSessionManager
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/**
 * Local LAN/Hotspot-only video cache downloader for 2.4GHz / weak Wi-Fi.
 * Streams video chunks directly to app-private disk (.nomedia) and plays locally via LibVLC.
 */
object SmartBufferManager {

    private const val PREFS_NAME = "homehub_prefs"
    private const val PREF_ENABLED = "smart_buffer_24ghz_enabled"
    private const val CACHE_FOLDER_NAME = "smart_buffer"
    private const val BUFFER_SIZE_BYTES = 128 * 1024 // 128 KB OOM-safe chunk buffer
    private const val FREE_SPACE_MARGIN_BYTES = 50L * 1024L * 1024L // 50 MB safety margin

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_ENABLED, enabled)
            .apply()
    }

    fun isLocalLanUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        return isPrivateLanHost(host)
    }

    internal fun isPrivateLanHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return false
        if (clean == "localhost" || clean == "127.0.0.1") return true
        val parts = clean.split(".")
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        val (a, b) = nums[0] to nums[1]
        return when {
            a == 192 && b == 168 -> true
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 127 -> true
            else -> false
        }
    }

    fun isWifiOrEthernetConnected(context: Context): Boolean {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(false)
    }

    fun getCacheDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.cacheDir
        val dir = File(base, CACHE_FOLDER_NAME)
        if (!dir.exists()) dir.mkdirs()
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) runCatching { noMedia.createNewFile() }
        return dir
    }

    fun cleanupStaleParts(context: Context) {
        runCatching {
            val dir = getCacheDir(context)
            dir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part")) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun deleteCacheFile(file: File?) {
        if (file == null) return
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    fun hasEnoughFreeSpace(dir: File, requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes >= requiredBytes + FREE_SPACE_MARGIN_BYTES
        }.getOrDefault(true)
    }

    fun targetFileFor(context: Context, videoUrl: String, title: String): File {
        val dir = getCacheDir(context)
        val ext = (Uri.parse(videoUrl).lastPathSegment?.substringAfterLast('.', "")
            ?.takeIf { it.length in 2..4 }
            ?: title.substringAfterLast('.', "").takeIf { it.length in 2..4 }
            ?: "mp4").lowercase(Locale.ROOT)
        val hash = sha256Short(videoUrl)
        return File(dir, "sb_${hash}.$ext")
    }

    sealed class DownloadResult {
        data class Success(val file: File) : DownloadResult()
        object Cancelled : DownloadResult()
        data class Error(val message: String) : DownloadResult()
    }

    fun downloadToCache(
        context: Context,
        videoUrl: String,
        title: String,
        knownSizeBytes: Long,
        isCancelled: () -> Boolean,
        onCallCreated: (Call) -> Unit,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): DownloadResult {
        if (!isLocalLanUrl(videoUrl)) {
            return DownloadResult.Error("Smart Buffer only works with local Wi-Fi / Hotspot servers.")
        }
        if (!isWifiOrEthernetConnected(context)) {
            return DownloadResult.Error("Smart Buffer requires Wi-Fi or Ethernet (mobile data is blocked).")
        }

        val dir = getCacheDir(context)
        val targetFile = targetFileFor(context, videoUrl, title)
        if (targetFile.exists() && targetFile.length() > 0L &&
            (knownSizeBytes <= 0L || targetFile.length() == knownSizeBytes)
        ) {
            return DownloadResult.Success(targetFile)
        }

        if (knownSizeBytes > 0L && !hasEnoughFreeSpace(dir, knownSizeBytes)) {
            return DownloadResult.Error("Not enough free storage to buffer this video locally.")
        }

        val partFile = File(dir, "${targetFile.name}.part")
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (knownSizeBytes > 0L && existingBytes >= knownSizeBytes) {
            runCatching { partFile.delete() }
            existingBytes = 0L
        }

        val reqBuilder = Request.Builder().url(videoUrl)
        val pin = ClientSessionManager.pin.orEmpty()
        if (pin.isNotBlank()) {
            reqBuilder.addHeader("X-Session-Pin", pin)
        }
        if (existingBytes > 0L) {
            reqBuilder.addHeader("Range", "bytes=$existingBytes-")
        }

        val call = ClientSessionManager.httpClient.newBuilder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
            .newCall(reqBuilder.build())
        onCallCreated(call)

        return try {
            call.execute().use { response ->
                if (isCancelled()) {
                    runCatching { partFile.delete() }
                    return DownloadResult.Cancelled
                }
                if (!response.isSuccessful) {
                    return DownloadResult.Error("Server returned HTTP ${response.code}")
                }
                val body = response.body ?: return DownloadResult.Error("Empty response from server.")
                val append = existingBytes > 0L && response.code == 206
                if (!append) existingBytes = 0L

                val bodyLen = body.contentLength()
                val totalBytes = when {
                    bodyLen > 0L -> existingBytes + bodyLen
                    knownSizeBytes > 0L -> knownSizeBytes
                    else -> -1L
                }

                if (totalBytes > 0L && !hasEnoughFreeSpace(dir, (totalBytes - existingBytes).coerceAtLeast(0L))) {
                    return DownloadResult.Error("Not enough free storage to buffer this video locally.")
                }

                var downloaded = existingBytes
                var lastReportMs = 0L
                val buf = ByteArray(BUFFER_SIZE_BYTES)
                body.byteStream().use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        while (true) {
                            if (isCancelled()) {
                                output.flush()
                                runCatching { partFile.delete() }
                                return DownloadResult.Cancelled
                            }
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read > 0) {
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 200L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                    lastReportMs = now
                                    onProgress(downloaded, totalBytes)
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (isCancelled()) {
                    runCatching { partFile.delete() }
                    return DownloadResult.Cancelled
                }
                if (!partFile.exists() || partFile.length() <= 0L) {
                    runCatching { partFile.delete() }
                    return DownloadResult.Error("Buffered file was empty.")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    runCatching { partFile.delete() }
                    return DownloadResult.Error("Could not finalize cached video file.")
                }
                DownloadResult.Success(targetFile)
            }
        } catch (e: IOException) {
            if (isCancelled()) {
                runCatching { partFile.delete() }
                DownloadResult.Cancelled
            } else {
                DownloadResult.Error(e.message ?: "Local network download interrupted.")
            }
        } catch (t: Throwable) {
            if (isCancelled()) {
                runCatching { partFile.delete() }
                DownloadResult.Cancelled
            } else {
                DownloadResult.Error(t.message ?: "Smart Buffer failed.")
            }
        }
    }

    fun formatMb(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        return String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
