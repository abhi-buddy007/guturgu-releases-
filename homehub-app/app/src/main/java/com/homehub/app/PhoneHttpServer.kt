package com.homehub.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.OptIn
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.util.UnstableApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
class PhoneHttpServer(
    private val context: Context,
    private val port: Int = 8080,
    private val treeUri: Uri
) {
    private var serverSocket: ServerSocket? = null
    @Volatile private var isRunning = false
    private val executor = Executors.newCachedThreadPool()
    private data class CachedDocFile(val uri: Uri, val length: Long, val lastModified: Long = 0L)
    private val fileCache = ConcurrentHashMap<String, CachedDocFile>()

    private fun isLoopbackIp(ip: String?): Boolean =
        ip == "127.0.0.1" || ip == "::1" || ip == "0:0:0:0:0:0:0:1"

    private fun isAuthorized(headers: Map<String, String>, remoteIp: String?): Boolean {
        if (!SessionManager.isActive) return false
        val activePin = SessionManager.getPin()
        if (activePin.isBlank() || isLoopbackIp(remoteIp)) return true
        val headerPin = headers["x-session-pin"]?.trim().orEmpty()
        if (headerPin == activePin) {
            SessionManager.authorizeClient(remoteIp)
            return true
        }
        return SessionManager.isClientAuthorized(remoteIp)
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        executor.execute { extractSelfApkForUpdates() }
        serverSocket = ServerSocket().apply {
            reuseAddress = true
            bind(java.net.InetSocketAddress(port))
        }
        executor.execute {
            while (isRunning) {
                try {
                    val client = serverSocket?.accept() ?: break
                    executor.execute { handleClient(client) }
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    fun stop() {
        isRunning = false
        try { serverSocket?.close() } catch (_: Exception) { }
        serverSocket = null
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 60000
                runCatching {
                    s.tcpNoDelay = true
                    s.sendBufferSize = 1024 * 1024
                    s.receiveBufferSize = 1024 * 1024
                }
                val rawInput = s.getInputStream()
                val input = BufferedInputStream(rawInput, 256 * 1024)
                val output = BufferedOutputStream(s.getOutputStream(), 256 * 1024)
                val remoteIp = s.inetAddress?.hostAddress
                if (SessionManager.isBlocked(remoteIp)) {
                    sendTextResponse(output, 403, "Disconnected by host")
                    return
                }

                val (reqLine, headers) = readHttpHeader(input)
                if (reqLine.isBlank()) return
                val parts = reqLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                var rawPath = parts[1]

                val queryParamIndex = rawPath.indexOf("?")
                val path = if (queryParamIndex >= 0) rawPath.substring(0, queryParamIndex) else rawPath
                val decodedPath = URLDecoder.decode(path, "UTF-8")
                if (path.contains("..") ||
                    path.contains("%2e%2e", ignoreCase = true) ||
                    decodedPath.contains("..") ||
                    decodedPath.contains("\\")
                ) {
                    sendTextResponse(output, 403, "Forbidden: Invalid path")
                    return
                }

                when {
                    decodedPath == "/api/info" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        val files = getActiveRoots().flatMap { root ->
                            root.listFiles().filter { it.isFile && !it.name.isNullOrBlank() && !it.name!!.startsWith(".") }
                        }
                        val totalBytes = files.sumOf { it.length() }
                        val json = JSONObject().apply {
                            put("server", "phone")
                            put("name", "Phone Server")
                            put("hostname", "phone.local")
                            put("hostnameUrl", "http://${getLocalIpAddress()}:$port")
                            put("totalFiles", files.size)
                            put("totalStorageUsed", formatBytes(totalBytes))
                        }
                        sendJsonResponse(output, 200, json)
                    }
                    decodedPath == "/api/files" -> {
                        val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
                        if (!isAuthorized(headers, clientIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        SessionManager.recordClientActivity(clientIp)
                        if (!SessionManager.canRead) {
                            sendJsonResponse(output, 403, JSONObject().apply { put("error", "read_disabled") })
                            return
                        }
                        val roots = getActiveRoots()
                        val files = roots.flatMap { root ->
                            root.listFiles().filter { it.isFile && !it.name.isNullOrBlank() && !it.name!!.startsWith(".") }
                        }
                        val array = JSONArray()
                        fileCache.clear()
                        files.sortedByDescending { it.lastModified() }.forEach { df ->
                            val name = df.name ?: "File"
                            val lastMod = df.lastModified()
                            val size = df.length()
                            fileCache[name] = CachedDocFile(df.uri, size, lastMod)
                            val kind = kindOf(name)
                            val smartType = when (kind) {
                                "image" -> "image"
                                "video" -> "video"
                                else -> "file"
                            }
                            val category = categoryOf(kind)
                            val optimized = if (kind == "video") {
                                VideoOptimizer.getOptimizedFile(
                                    context,
                                    VideoOptimizer.identityOf(df.uri, name, size, lastMod)
                                )
                            } else null
                            val servedSize = optimized?.length() ?: size
                            val encName = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                            val thumb = if (kind in listOf("image", "video")) "/thumb/$category/$encName" else ""
                            val item = JSONObject().apply {
                                put("name", name)
                                put("type", smartType)
                                put("category", category)
                                put("kind", kind)
                                put("sizeBytes", servedSize)
                                put("formattedSize", formatBytes(servedSize))
                                put("modifiedTime", df.lastModified())
                                put("extension", name.substringAfterLast('.', ""))
                                put("downloadUrl", "/files/$category/$encName?download=1")
                                put("viewUrl", "/files/$category/$encName")
                                put("streamUrl", "/files/$category/$encName")
                                put("thumbUrl", thumb)
                                val viewPath = "/files/$category/$encName"
                                put("resumePositionMs", PlaybackProgressStore.get(viewPath))
                                put("resumeDurationMs", PlaybackProgressStore.getDuration(viewPath))
                            }
                            array.put(item)
                        }
                        val res = JSONObject().apply { put("files", array) }
                        sendJsonResponse(output, 200, res)
                    }
                    decodedPath == "/api/optimize-status" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        val queryStr = if (queryParamIndex >= 0) rawPath.substring(queryParamIndex + 1) else ""
                        val params = queryStr.split("&").mapNotNull { pair ->
                            val eq = pair.indexOf('=')
                            if (eq > 0) pair.substring(0, eq) to pair.substring(eq + 1) else null
                        }.toMap()
                        val rawName = params["file"].orEmpty()
                        val fileName = URLDecoder.decode(rawName, "UTF-8")
                        val startIfNeeded = params["start"] == "1"
                        if (fileName.isBlank()) {
                            sendJsonResponse(output, 400, JSONObject().apply { put("error", "missing_file") })
                            return
                        }
                        val cached = fileCache[fileName] ?: run {
                            val roots = getActiveRoots()
                            var found: CachedDocFile? = null
                            for (r in roots) {
                                val df = r.listFiles().firstOrNull { it.isFile && it.name == fileName }
                                if (df != null) {
                                    found = CachedDocFile(df.uri, df.length(), df.lastModified())
                                    fileCache[fileName] = found
                                    break
                                }
                            }
                            found
                        }
                        if (cached == null) {
                            sendJsonResponse(output, 200, JSONObject().apply {
                                put("status", "not_needed")
                                put("percent", 100)
                            })
                            return
                        }
                        val (status, pct) = VideoOptimizer.getStatusForFile(
                            context = context,
                            identity = VideoOptimizer.identityOf(cached.uri, fileName, cached.length, cached.lastModified),
                            startIfNeeded = startIfNeeded
                        )
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("status", status)
                            put("percent", pct)
                        })
                    }
                    decodedPath == "/api/upload" -> {
                        if (method == "POST") {
                            if (!isAuthorized(headers, remoteIp)) {
                                sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                                return
                            }
                            if (!SessionManager.canWrite) {
                                sendJsonResponse(output, 403, JSONObject().apply {
                                    put("error", "permission_denied")
                                    put("message", "Host has disabled file uploads.")
                                })
                                return
                            }
                            val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
                            handleUpload(headers, input, output, clientIp)
                        } else if (method == "OPTIONS") {
                            sendCorsResponse(output)
                        } else {
                            sendJsonResponse(output, 405, JSONObject().apply { put("error", "Method Not Allowed") })
                        }
                    }
                    decodedPath == "/api/upload/cancel" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("success", true)
                            put("message", "Cancelled")
                        })
                    }
                    decodedPath == "/api/upload/status" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("status", "ready")
                            put("bytes", 0)
                        })
                    }
                    decodedPath == "/" || decodedPath == "/index.html" -> {
                        val queryPin = if (queryParamIndex >= 0) {
                            rawPath.substring(queryParamIndex + 1)
                                .split("&")
                                .firstOrNull { it.startsWith("pin=") }
                                ?.substringAfter("pin=")
                                ?.let { URLDecoder.decode(it, "UTF-8") }
                                ?.trim()
                                .orEmpty()
                        } else ""
                        if (!isAuthorized(headers, remoteIp)) {
                            val activePin = SessionManager.getPin()
                            if (queryPin.isNotEmpty() && !SessionManager.isVerifyRateLimited(remoteIp) && queryPin == activePin) {
                                SessionManager.clearFailedPinAttempts(remoteIp)
                                SessionManager.authorizeClient(remoteIp)
                                serveWebPage(output)
                            } else {
                                if (queryPin.isNotEmpty()) SessionManager.recordFailedPinAttempt(remoteIp)
                                servePinPromptPage(output, wrongPin = queryPin.isNotEmpty())
                            }
                        } else {
                            serveWebPage(output)
                        }
                    }
                    decodedPath == "/app.apk" || decodedPath == "/download/updates/HomeHub.apk" -> {
                        serveAppApk(output, method == "HEAD")
                    }
                    decodedPath == "/api/app/latest" -> {
                        serveAppUpdateInfo(output)
                    }
                    decodedPath == "/api/version" -> {
                        serveVersionInfo(output)
                    }
                    decodedPath.startsWith("/thumb/") -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        if (!SessionManager.canRead) {
                            sendJsonResponse(output, 403, JSONObject().apply {
                                put("error", "permission_denied")
                                put("message", "Host has disabled viewing files.")
                            })
                            return
                        }
                        serveThumbnail(decodedPath, output)
                    }
                    decodedPath.startsWith("/files/") -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        if (!SessionManager.canRead) {
                            sendJsonResponse(output, 403, JSONObject().apply {
                                put("error", "permission_denied")
                                put("message", "Host has disabled streaming and viewing files.")
                            })
                            return
                        }
                        val isDownload = queryParamIndex >= 0 && rawPath.substring(queryParamIndex).contains("download=1")
                        if (isDownload && !SessionManager.canDownload) {
                            sendJsonResponse(output, 403, JSONObject().apply {
                                put("error", "permission_denied")
                                put("message", "Host has disabled file downloads.")
                            })
                            return
                        }
                        val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
                        serveFile(decodedPath, headers, output, method == "HEAD", isDownload = isDownload, clientIp = clientIp)
                    }
                    decodedPath == "/api/delete" && method == "POST" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        if (!SessionManager.canDelete) {
                            sendJsonResponse(output, 403, JSONObject().apply {
                                put("error", "permission_denied")
                                put("message", "Host has disabled file deletion.")
                            })
                            return
                        }
                        val len = headers["content-length"]?.toIntOrNull() ?: 0
                        val rawBody = if (len in 1..16384) {
                            val buf = ByteArray(len)
                            var off = 0
                            while (off < len) {
                                val r = input.read(buf, off, len - off)
                                if (r <= 0) break
                                off += r
                            }
                            String(buf, 0, off, Charsets.UTF_8)
                        } else "{}"
                        val reqName = try { JSONObject(rawBody).optString("name", "") } catch (_: Exception) { "" }
                        val safeName = reqName.substringAfterLast("/").substringAfterLast("\\")
                        val deleted = if (safeName.isNotBlank() && !safeName.contains("..")) {
                            (findScopedFile(safeName)?.delete() == true).also { ok ->
                                if (ok) fileCache.remove(safeName)
                            }
                        } else false
                        sendJsonResponse(output, if (deleted) 200 else 404, JSONObject().apply { put("deleted", deleted) })
                    }

                    // ── Session endpoints (Feature 1) ───────────────────────
                    decodedPath == "/api/session/ping" && method == "POST" -> {
                        val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
                        if (!isAuthorized(headers, clientIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        SessionManager.recordClientActivity(clientIp)
                        val remaining = SessionManager.getRemainingFormatted()
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("ok", true)
                            put("mode", SessionManager.mode.name.lowercase())
                            put("profileName", SessionManager.activeProfileName)
                            put("remainingFormatted", remaining)
                            put("remainingMs", SessionManager.remainingMs.let {
                                if (it == Long.MAX_VALUE) -1L else it
                            })
                            put("permissions", JSONObject().apply {
                                put("canView", SessionManager.canRead)
                                put("canStream", SessionManager.canRead)
                                put("canDownload", SessionManager.canDownload)
                                put("canUpload", SessionManager.canWrite)
                                put("canDelete", SessionManager.canDelete)
                            })
                        })
                    }
                    decodedPath == "/api/session/extend-request" && method == "POST" -> {
                        val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
                        if (!isAuthorized(headers, clientIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        val accepted = SessionManager.requestExtension(clientIp)
                        if (accepted) {
                            sendJsonResponse(output, 200, JSONObject().apply {
                                put("ok", true)
                                put("message", "Request sent to host")
                            })
                        } else {
                            val cooldownSec = SessionManager.extensionCooldownSec(clientIp)
                            sendJsonResponse(output, 429, JSONObject().apply {
                                put("ok", false)
                                put("message", "Rate limited. Try again in ${cooldownSec}s")
                                put("cooldownSec", cooldownSec)
                            })
                        }
                    }
                    decodedPath == "/api/session/extend" && method == "POST" -> {
                        if (!isLoopbackIp(remoteIp)) {
                            sendJsonResponse(output, 403, JSONObject().apply { put("error", "host_only") })
                            return
                        }
                        // Host-only: apply extension after accepting client request
                        val body = readPostBodyString(headers, input)
                        val extraMs = try {
                            JSONObject(body).optLong("extraMs", 15 * 60_000L)
                        } catch (_: Exception) { 15 * 60_000L }
                        SessionManager.extend(extraMs)
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("ok", true)
                            put("remainingFormatted", SessionManager.getRemainingFormatted())
                        })
                    }
                    decodedPath == "/api/session/status" -> {
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("mode", SessionManager.mode.name.lowercase())
                            put("active", SessionManager.isActive)
                            put("profileName", SessionManager.activeProfileName)
                            put("remainingFormatted", SessionManager.getRemainingFormatted())
                            put("remainingMs", SessionManager.remainingMs.let {
                                if (it == Long.MAX_VALUE) -1L else it
                            })
                            put("permissions", JSONObject().apply {
                                put("canView", SessionManager.canRead)
                                put("canStream", SessionManager.canRead)
                                put("canDownload", SessionManager.canDownload)
                                put("canUpload", SessionManager.canWrite)
                                put("canDelete", SessionManager.canDelete)
                            })
                        })
                    }
                    decodedPath == "/api/session/verify" && method == "POST" -> {
                        if (SessionManager.isVerifyRateLimited(remoteIp)) {
                            sendJsonResponse(output, 429, JSONObject().apply {
                                put("error", "too_many_attempts")
                            })
                            return
                        }
                        val headerPin = headers["x-session-pin"]?.trim().orEmpty()
                        val activePin = SessionManager.getPin()
                        if (!SessionManager.isActive || activePin.isBlank()) {
                            sendJsonResponse(output, 503, JSONObject().apply {
                                put("error", "server_offline")
                            })
                        } else if (headerPin == activePin) {
                            val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
                            if (!SessionManager.tryAcquireConnectionSlot(clientIp)) {
                                sendJsonResponse(output, 503, JSONObject().apply {
                                    put("error", "SERVER_LIMIT_REACHED")
                                    put("message", "Maximum ${SessionManager.MAX_CONNECTED_DEVICES} devices can connect to this server at a time.")
                                })
                                return
                            }
                            SessionManager.clearFailedPinAttempts(clientIp)
                            SessionManager.authorizeClient(clientIp)
                            SessionManager.recordClientActivity(clientIp)
                            val hostIp = DiscoveryHost.getHostIp() ?: getLocalIpAddress()
                            val pInfo = try { context.packageManager.getPackageInfo(context.packageName, 0) } catch (_: Exception) { null }
                            val vName = pInfo?.versionName ?: "1.0-beta"
                            val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                                pInfo?.longVersionCode?.toInt() ?: 11
                            } else {
                                @Suppress("DEPRECATION") pInfo?.versionCode ?: 11
                            }
                            sendJsonResponse(output, 200, JSONObject().apply {
                                put("serverName", "Gutur Gu (${SessionManager.activeProfileName})")
                                put("profileName", SessionManager.activeProfileName)
                                put("permissions", JSONObject().apply {
                                    put("canView", SessionManager.canRead)
                                    put("canStream", SessionManager.canRead)
                                    put("canDownload", SessionManager.canDownload)
                                    put("canUpload", SessionManager.canWrite)
                                    put("canDelete", SessionManager.canDelete)
                                })
                                put("mode", SessionManager.mode.name)
                                put("remainingMs", SessionManager.remainingMs.let {
                                    if (it == Long.MAX_VALUE) -1L else it
                                })
                                put("remainingFormatted", SessionManager.getRemainingFormatted())
                                put("hostIp", hostIp)
                                put("serverVersionCode", vCode)
                                put("serverVersionName", vName)
                            })
                        } else {
                            SessionManager.recordFailedPinAttempt(remoteIp)
                            sendJsonResponse(output, 401, JSONObject().apply {
                                put("error", "invalid_pin")
                            })
                        }
                    }

                    // ── Playback progress endpoints ─────────────
                    decodedPath == "/api/playback/start" && method == "POST" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        val body = readPostBodyString(headers, input)
                        try {
                            val json = JSONObject(body)
                            val file = json.optString("file", "")
                            val posMs = json.optLong("positionMs", 0L)
                            if (file.isNotBlank() && posMs > 0L) {
                                PlaybackProgressStore.set(file, posMs)
                            }
                        } catch (_: Exception) { }
                        sendJsonResponse(output, 200, JSONObject().apply { put("ok", true) })
                    }
                    decodedPath == "/api/playback/progress" && method == "POST" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        val body = readPostBodyString(headers, input)
                        try {
                            val json = JSONObject(body)
                            val file = json.optString("file", "")
                            val posMs = json.optLong("positionMs", 0L)
                            val durMs = json.optLong("durationMs", 0L)
                            if (file.isNotBlank() && posMs >= 0L) {
                                PlaybackProgressStore.set(file, posMs, durMs)
                            }
                        } catch (_: Exception) { }
                        sendJsonResponse(output, 200, JSONObject().apply { put("ok", true) })
                    }
                    decodedPath == "/api/playback/stop" && method == "POST" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        val body = readPostBodyString(headers, input)
                        try {
                            val json = JSONObject(body)
                            val file = json.optString("file", "")
                            val posMs = json.optLong("positionMs", 0L)
                            val durMs = json.optLong("durationMs", 0L)
                            if (file.isNotBlank() && posMs >= 0L) {
                                PlaybackProgressStore.set(file, posMs, durMs)
                            }
                        } catch (_: Exception) { }
                        sendJsonResponse(output, 200, JSONObject().apply { put("ok", true) })
                    }
                    decodedPath == "/api/playback/position" -> {
                        if (!isAuthorized(headers, remoteIp)) {
                            sendJsonResponse(output, 401, JSONObject().apply { put("error", "unauthorized") })
                            return
                        }
                        // GET /api/playback/position?file=...
                        val query = if (queryParamIndex >= 0) rawPath.substring(queryParamIndex + 1) else ""
                        val fileParam = query.split("&")
                            .firstOrNull { it.startsWith("file=") }
                            ?.removePrefix("file=")
                            ?.let { URLDecoder.decode(it, "UTF-8") }
                            ?: ""
                        val posMs = if (fileParam.isNotBlank()) PlaybackProgressStore.get(fileParam) else 0L
                        sendJsonResponse(output, 200, JSONObject().apply {
                            put("positionMs", posMs)
                            put("file", fileParam)
                        })
                    }

                    else -> {
                        sendTextResponse(output, 404, "Not Found")
                    }
                }
            }
        } catch (_: SocketException) {
            // Client closed socket (e.g. video seek, page cancel) - perfectly normal
        } catch (_: IOException) {
            // Connection reset or broken pipe - ignore safely
        } catch (t: Throwable) {
            Log.e("PhoneHttpServer", "Error handling client request", t)
        }
    }

    private fun readHttpHeader(input: InputStream): Pair<String, Map<String, String>> {
        val headerBytes = ByteArrayOutputStream()
        var b1 = -1
        var b2 = -1
        var b3 = -1
        var b4 = -1
        while (true) {
            val b = input.read()
            if (b < 0) break
            headerBytes.write(b)
            b1 = b2
            b2 = b3
            b3 = b4
            b4 = b
            // Match \r\n\r\n (13, 10, 13, 10)
            if (b1 == 13 && b2 == 10 && b3 == 13 && b4 == 10) break
            // Match \n\n (10, 10)
            if (b3 == 10 && b4 == 10) break
            if (headerBytes.size() > 65536) break
        }
        val headerString = headerBytes.toString("UTF-8")
        val lines = headerString.split(Regex("\r?\n"))
        val reqLine = lines.firstOrNull()?.trim().orEmpty()
        val headers = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        return Pair(reqLine, headers)
    }

    private fun handleUpload(headers: Map<String, String>, input: InputStream, output: OutputStream, clientIp: String = "unknown") {
        try {
            val uploadOffset = headers["x-upload-offset"]?.toLongOrNull() ?: 0L
            if (uploadOffset > 0L) {
                sendJsonResponse(output, 409, JSONObject().apply {
                    put("error", "resume_mismatch")
                    put("bytes", 0L)
                })
                return
            }
            val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
            if (contentLength > 4L * 1024L * 1024L * 1024L) {
                sendJsonResponse(output, 413, JSONObject().apply { put("error", "Payload too large") })
                return
            }
            val contentType = headers["content-type"].orEmpty()
            val boundaryMatch = Regex("boundary=([^;\\s]+)").find(contentType)
            val boundary = boundaryMatch?.groupValues?.get(1)?.trim('"', '\'')
            if (boundary.isNullOrBlank()) {
                sendJsonResponse(output, 400, JSONObject().apply {
                    put("error", "Missing multipart boundary in request")
                })
                return
            }

            // Iterate multipart parts until we find a part with filename=
            var partHeaderText = ""
            var foundFilePart = false
            val boundaryBytes = ("--" + boundary).toByteArray(Charsets.ISO_8859_1)
            for (partIdx in 0 until 16) {
                val partHeaderBytes = ByteArrayOutputStream()
                var p1 = -1; var p2 = -1; var p3 = -1; var p4 = -1
                var eof = false
                while (true) {
                    val b = input.read()
                    if (b < 0) { eof = true; break }
                    partHeaderBytes.write(b)
                    p1 = p2; p2 = p3; p3 = p4; p4 = b
                    if (p1 == 13 && p2 == 10 && p3 == 13 && p4 == 10) break
                    if (p3 == 10 && p4 == 10) break
                    if (partHeaderBytes.size() > 32768) break
                }
                if (eof && partHeaderBytes.size() == 0) break
                partHeaderText = partHeaderBytes.toString("UTF-8")
                if (partHeaderText.contains("filename=", ignoreCase = true)) {
                    foundFilePart = true
                    break
                }
                // Skip non-file form field body until next --boundary
                if (eof) break
                val skipBuf = ByteArray(4096)
                var skipLen = 0
                while (true) {
                    val b = input.read()
                    if (b < 0) { eof = true; break }
                    if (skipLen < skipBuf.size) skipBuf[skipLen++] = b.toByte()
                    if (skipLen >= boundaryBytes.size) {
                        val tailStart = skipLen - boundaryBytes.size
                        var matched = true
                        for (i in boundaryBytes.indices) {
                            if (skipBuf[tailStart + i] != boundaryBytes[i]) { matched = false; break }
                        }
                        if (matched) break
                    }
                    if (skipLen >= skipBuf.size) {
                        System.arraycopy(skipBuf, skipBuf.size - boundaryBytes.size, skipBuf, 0, boundaryBytes.size)
                        skipLen = boundaryBytes.size
                    }
                }
                if (eof) break
            }
            if (!foundFilePart) {
                sendJsonResponse(output, 400, JSONObject().apply { put("error", "No file part found") })
                return
            }
            val filenameMatch = Regex("""filename=["']?([^"';\r\n]+)["']?""").find(partHeaderText)
            val rawName = filenameMatch?.groupValues?.get(1)?.trim().orEmpty()
                .ifBlank { "upload_${System.currentTimeMillis()}" }
            var filename: String = java.io.File(rawName).name.replace(":", "_").replace("/", "_")

            val root = DocumentFile.fromTreeUri(context, treeUri)
            if (root == null || !root.canWrite()) {
                sendJsonResponse(output, 500, JSONObject().apply {
                    put("error", "Storage folder not writable")
                })
                return
            }

            var finalName = filename
            if (root.findFile(finalName) != null) {
                val dot = filename.lastIndexOf('.')
                val base = if (dot > 0) filename.substring(0, dot) else filename
                val ext = if (dot > 0) filename.substring(dot) else ""
                var counter = 1
                while (root.findFile(finalName) != null && counter < 1000) {
                    finalName = "$base ($counter)$ext"
                    counter++
                }
            }
            filename = finalName
            val mime = getMimeType(filename)
            val targetDoc = root.createFile(mime, filename)

            if (targetDoc == null) {
                sendJsonResponse(output, 500, JSONObject().apply {
                    put("error", "Could not create uploaded file")
                })
                return
            }

            val destUri = targetDoc.uri
            val fileOut = context.contentResolver.openOutputStream(destUri, "w")
                ?: context.contentResolver.openOutputStream(destUri)
                ?: throw IOException("Cannot open upload destination")

            // Stream file content until delimiter: \r\n--<boundary>
            val delim = ("\r\n--" + boundary).toByteArray(Charsets.ISO_8859_1)
            val delimLen = delim.size
            val bufSize = 256 * 1024
            val buf = ByteArray(bufSize + delimLen)
            var bufLen = 0

            var completedBoundary = false
            try {
                fileOut.use { fos ->
                    while (true) {
                        val needed = bufSize - bufLen
                        val read = input.read(buf, bufLen, needed)
                        if (read < 0) {
                            break
                        }
                        val prevLen = bufLen
                        bufLen += read

                        val scanFrom = (prevLen - delimLen).coerceAtLeast(0)
                        val matchIdx = indexOfSubarray(buf, bufLen, delim, scanFrom)
                        if (matchIdx >= 0) {
                            if (matchIdx > 0) {
                                fos.write(buf, 0, matchIdx)
                            }
                            completedBoundary = true
                            break
                        }

                        if (bufLen > delimLen) {
                            val safeToWrite = bufLen - delimLen
                            fos.write(buf, 0, safeToWrite)
                            System.arraycopy(buf, safeToWrite, buf, 0, delimLen)
                            bufLen = delimLen
                        }
                    }
                    fos.flush()
                }
            } catch (e: Exception) {
                runCatching { targetDoc.delete() }
                throw e
            }

            if (!completedBoundary) {
                runCatching { targetDoc.delete() }
                sendJsonResponse(output, 400, JSONObject().apply {
                    put("error", "Incomplete upload")
                })
                return
            }

            TransferLogStore.record(
                context,
                TransferEvent(
                    type = "UPLOAD",
                    fileName = filename,
                    clientIp = clientIp,
                    timestamp = System.currentTimeMillis(),
                    fileSize = targetDoc.length()
                )
            )

            // Return success response compatible with UploadService and browsers
            if (headers["accept"]?.contains("text/html") == true && !headers.containsKey("x-requested-with")) {
                val safeHtmlName = android.text.TextUtils.htmlEncode(filename)
                val redirectHtml = "<html><head><meta http-equiv='refresh' content='2;url=/'></head><body style='background:#121212;color:#fff;text-align:center;padding:50px;font-family:sans-serif;'><h2>✅ File '$safeHtmlName' Uploaded!</h2><p>Returning to media list...</p><a href='/' style='color:#4dabf7;'>Click here</a></body></html>"
                val bytes = redirectHtml.toByteArray(Charsets.UTF_8)
                output.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                output.write(bytes)
                output.flush()
            } else {
                val res = JSONObject().apply {
                    put("success", true)
                    put("count", 1)
                    put("message", "File '$filename' phone server par add ho gayi!")
                }
                sendJsonResponse(output, 200, res)
            }
        } catch (e: Exception) {
            Log.e("PhoneHttpServer", "Upload failed", e)
            sendJsonResponse(output, 500, JSONObject().apply {
                put("error", "Upload failed")
            })
        }
    }

    private fun handleDirectUpload(
        headers: Map<String, String>,
        input: BufferedInputStream,
        output: OutputStream,
        clientIp: String
    ) {
        try {
            val contentType = headers["content-type"] ?: ""
            val boundaryMatch = Regex("""boundary=([^;\s]+)""").find(contentType)
            val boundary = boundaryMatch?.groupValues?.get(1)?.trim('"') ?: ""
            if (boundary.isEmpty()) {
                sendJsonResponse(output, 400, JSONObject().apply { put("error", "Invalid multipart boundary") })
                return
            }

            val boundaryBytes = ("--$boundary").toByteArray(Charsets.ISO_8859_1)
            val initBuf = ByteArray(16384)
            var initLen = 0
            while (initLen < initBuf.size) {
                val b = input.read()
                if (b < 0) break
                initBuf[initLen++] = b.toByte()
                if (indexOfSubarray(initBuf, initLen, boundaryBytes) >= 0) break
            }
            if (indexOfSubarray(initBuf, initLen, boundaryBytes) < 0) {
                sendJsonResponse(output, 400, JSONObject().apply { put("error", "Multipart boundary not found") })
                return
            }

            val cr = input.read()
            if (cr == '\r'.code) {
                input.mark(1)
                if (input.read() != '\n'.code) input.reset()
            }

            val partHeaderBytes = ByteArrayOutputStream()
            var p1 = 0; var p2 = 0; var p3 = 0; var p4 = 0
            while (true) {
                val b = input.read()
                if (b < 0) break
                partHeaderBytes.write(b)
                p1 = p2; p2 = p3; p3 = p4; p4 = b
                if (p1 == 13 && p2 == 10 && p3 == 13 && p4 == 10) break
                if (p3 == 10 && p4 == 10) break
                if (partHeaderBytes.size() > 32768) break
            }
            val partHeaderText = partHeaderBytes.toString("UTF-8")
            val filenameMatch = Regex("""filename=["']?([^"';\r\n]+)["']?""").find(partHeaderText)
            val rawName = filenameMatch?.groupValues?.get(1)?.trim().orEmpty()
                .ifBlank { "direct_${System.currentTimeMillis()}" }
            val filename = java.io.File(rawName).name.replace(":", "_").replace("/", "_")
            val mime = getMimeType(filename)

            val savedBytes: Long
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, filename)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/GuturGu")
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val destUri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Cannot create Downloads entry")
                val fos = resolver.openOutputStream(destUri) ?: throw IOException("Cannot open Downloads stream")
                val result = streamUntilBoundary(input, fos, boundary)
                if (!result.first) {
                    runCatching { resolver.delete(destUri, null, null) }
                    sendJsonResponse(output, 400, JSONObject().apply { put("error", "Incomplete upload") })
                    return
                }
                savedBytes = result.second
                values.clear()
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            } else {
                val dlDir = java.io.File(
                    android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                    "GuturGu"
                ).apply { mkdirs() }
                val destFile = java.io.File(dlDir, filename)
                val fos = java.io.FileOutputStream(destFile)
                val result = streamUntilBoundary(input, fos, boundary)
                if (!result.first) {
                    runCatching { destFile.delete() }
                    sendJsonResponse(output, 400, JSONObject().apply { put("error", "Incomplete upload") })
                    return
                }
                savedBytes = result.second
            }

            TransferLogStore.record(
                context,
                TransferEvent(
                    type = "UPLOAD",
                    fileName = filename,
                    clientIp = clientIp,
                    timestamp = System.currentTimeMillis(),
                    fileSize = savedBytes
                )
            )
            sendJsonResponse(output, 200, JSONObject().apply {
                put("success", true)
                put("fileName", filename)
                put("bytes", savedBytes)
                put("message", "Saved to Downloads/GuturGu")
            })
        } catch (e: Exception) {
            Log.e("PhoneHttpServer", "Direct upload failed", e)
            sendJsonResponse(output, 500, JSONObject().apply { put("error", "Direct upload failed") })
        }
    }

    private fun streamUntilBoundary(
        input: BufferedInputStream,
        fos: OutputStream,
        boundary: String
    ): Pair<Boolean, Long> {
        val delim = ("\r\n--" + boundary).toByteArray(Charsets.ISO_8859_1)
        val delimLen = delim.size
        val bufSize = 64 * 1024
        val buf = ByteArray(bufSize + delimLen)
        var bufLen = 0
        var totalBytes = 0L
        var completed = false

        fos.use { out ->
            while (true) {
                val needed = bufSize - bufLen
                val read = input.read(buf, bufLen, needed)
                if (read < 0) break
                val prevLen = bufLen
                bufLen += read
                val scanFrom = (prevLen - delimLen).coerceAtLeast(0)
                val matchIdx = indexOfSubarray(buf, bufLen, delim, scanFrom)
                if (matchIdx >= 0) {
                    if (matchIdx > 0) {
                        out.write(buf, 0, matchIdx)
                        totalBytes += matchIdx
                    }
                    completed = true
                    break
                }
                if (bufLen > delimLen) {
                    val safeToWrite = bufLen - delimLen
                    out.write(buf, 0, safeToWrite)
                    totalBytes += safeToWrite
                    System.arraycopy(buf, safeToWrite, buf, 0, delimLen)
                    bufLen = delimLen
                }
            }
            out.flush()
        }
        return completed to totalBytes
    }

    private fun indexOfSubarray(source: ByteArray, sourceLen: Int, target: ByteArray, fromIndex: Int = 0): Int {
        if (target.isEmpty() || sourceLen < target.size) return -1
        val max = sourceLen - target.size
        val start = fromIndex.coerceAtLeast(0)
        for (i in start..max) {
            var match = true
            for (j in target.indices) {
                if (source[i + j] != target[j]) {
                    match = false
                    break
                }
            }
            if (match) return i
        }
        return -1
    }

    private fun sendCorsResponse(output: OutputStream) {
        val header = "HTTP/1.1 200 OK\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Access-Control-Allow-Methods: GET, POST, OPTIONS, HEAD\r\n" +
                "Access-Control-Allow-Headers: *\r\n" +
                "Connection: close\r\n" +
                "Content-Length: 0\r\n\r\n"
        output.write(header.toByteArray())
        output.flush()
    }

    private fun getActiveRoots(): List<DocumentFile> {
        val folders = SessionManager.activeFolders
        val roots = if (folders.isNotEmpty()) {
            folders.mapNotNull { fp ->
                try { DocumentFile.fromTreeUri(context, Uri.parse(fp.uri)) } catch (_: Exception) { null }
            }
        } else {
            listOfNotNull(DocumentFile.fromTreeUri(context, treeUri))
        }
        return roots.filter { it.exists() }
    }

    private fun findScopedFile(filename: String): DocumentFile? {
        if (filename.isBlank() || filename.contains("..") || filename.contains("/") || filename.contains("\\")) return null
        for (root in getActiveRoots()) {
            val match = root.listFiles().firstOrNull { it.isFile && it.name == filename }
            if (match != null) return match
        }
        return null
    }

    private fun serveFile(decodedPath: String, headers: Map<String, String>, output: OutputStream, isHead: Boolean, isDownload: Boolean = false, clientIp: String = "unknown") {
        try {
            val filename = decodedPath.substringAfterLast("/")
            val cached = fileCache[filename] ?: findScopedFile(filename)?.let { df ->
                CachedDocFile(df.uri, df.length(), df.lastModified()).also { fileCache[filename] = it }
            }

            if (cached == null) {
                sendTextResponse(output, 404, "File not found")
                return
            }

            val optimizedFile = if (!isDownload && kindOf(filename) == "video") {
                VideoOptimizer.getOptimizedFile(
                    context,
                    VideoOptimizer.identityOf(cached.uri, filename, cached.length, cached.lastModified)
                )
            } else null
            val totalLength = optimizedFile?.length() ?: cached.length
            val targetUri = if (optimizedFile != null) Uri.fromFile(optimizedFile) else cached.uri
            val mimeType = if (isDownload) "application/octet-stream" else if (optimizedFile != null) "video/mp4" else getMimeType(filename)
            val rangeHeader = headers["range"]

            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                if (totalLength <= 0L) {
                    output.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */0\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }
                // Handle Range Request (206 Partial Content)
                val rangeSpec = rangeHeader.substring(6).trim()
                val dashIdx = rangeSpec.indexOf("-")
                var start = 0L
                var end = totalLength - 1L

                if (dashIdx >= 0) {
                    val startStr = rangeSpec.substring(0, dashIdx).trim()
                    val endStr = rangeSpec.substring(dashIdx + 1).trim()
                    if (startStr.isEmpty() && endStr.isNotEmpty()) {
                        val suffix = (endStr.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                        start = (totalLength - suffix).coerceAtLeast(0L)
                        end = totalLength - 1L
                    } else {
                        if (startStr.isNotEmpty()) start = startStr.toLongOrNull() ?: 0L
                        if (endStr.isNotEmpty()) end = (endStr.toLongOrNull() ?: (totalLength - 1L)).coerceAtMost(totalLength - 1L)
                    }
                }

                if (start > end || start >= totalLength) {
                    output.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalLength\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }

                val rangeLen = end - start + 1L
                val headerBuilder = StringBuilder()
                headerBuilder.append("HTTP/1.1 206 Partial Content\r\n")
                headerBuilder.append("Content-Type: $mimeType\r\n")
                headerBuilder.append("Content-Length: $rangeLen\r\n")
                headerBuilder.append("Content-Range: bytes $start-$end/$totalLength\r\n")
                headerBuilder.append("Accept-Ranges: bytes\r\n")
                val safeHeaderName = filename.replace("\"", "_").replace("\r", "").replace("\n", "")
                if (isDownload) {
                    headerBuilder.append("Content-Disposition: attachment; filename=\"$safeHeaderName\"\r\n")
                }
                headerBuilder.append("Access-Control-Allow-Origin: *\r\n")
                headerBuilder.append("Connection: close\r\n\r\n")
                output.write(headerBuilder.toString().toByteArray())
                output.flush()

                if (!isHead) {
                    streamFromUri(targetUri, start, rangeLen, output)
                }
            } else {
                val headerBuilder = StringBuilder()
                headerBuilder.append("HTTP/1.1 200 OK\r\n")
                headerBuilder.append("Content-Type: $mimeType\r\n")
                headerBuilder.append("Content-Length: $totalLength\r\n")
                headerBuilder.append("Accept-Ranges: bytes\r\n")
                val safeHeaderName = filename.replace("\"", "_").replace("\r", "").replace("\n", "")
                if (isDownload) {
                    headerBuilder.append("Content-Disposition: attachment; filename=\"$safeHeaderName\"\r\n")
                }
                headerBuilder.append("Access-Control-Allow-Origin: *\r\n")
                headerBuilder.append("Connection: close\r\n\r\n")
                output.write(headerBuilder.toString().toByteArray())
                output.flush()

                if (!isHead) {
                    streamFromUri(targetUri, 0L, totalLength, output)
                    if (isDownload) {
                        TransferLogStore.record(
                            context,
                            TransferEvent(
                                type = "DOWNLOAD",
                                fileName = filename,
                                clientIp = clientIp,
                                timestamp = System.currentTimeMillis(),
                                fileSize = totalLength
                            )
                        )
                    }
                }
            }
        } catch (_: SocketException) {
            // Client closed connection during stream (pause, seek, back)
        } catch (_: IOException) {
            // Socket broken
        } catch (t: Throwable) {
            Log.e("PhoneHttpServer", "Error serving file", t)
        }
    }

    private fun serveThumbnail(decodedPath: String, output: OutputStream) {
        val filename = decodedPath.substringAfterLast("/")
        val targetFile = findScopedFile(filename)

        if (targetFile == null) {
            sendTextResponse(output, 404, "File not found")
            return
        }

        val kind = kindOf(filename)
        var bitmap: Bitmap? = null

        try {
            if (kind == "video") {
                val retriever = MediaMetadataRetriever()
                try {
                    context.contentResolver.openFileDescriptor(targetFile.uri, "r")?.use { pfd ->
                        retriever.setDataSource(pfd.fileDescriptor)
                        val rawBmp = retriever.getFrameAtTime(1000000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.frameAtTime
                        if (rawBmp != null) {
                            bitmap = scaleBitmapDown(rawBmp, 320, 320)
                            if (bitmap != rawBmp) rawBmp.recycle()
                        }
                    }
                } finally {
                    try { retriever.release() } catch (_: Throwable) { }
                }
            } else if (kind == "image") {
                context.contentResolver.openFileDescriptor(targetFile.uri, "r")?.use { pfd ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, bounds)
                    var sample = 1
                    val maxDim = 320
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                            sample *= 2
                        }
                    }
                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sample.coerceAtLeast(1)
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    bitmap = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, decodeOpts)
                }
            }
        } catch (_: Throwable) { }

        val finalBmp = bitmap
        if (finalBmp == null) {
            sendTextResponse(output, 404, "Thumbnail not available")
            return
        }

        try {
            val baos = ByteArrayOutputStream()
            finalBmp.compress(Bitmap.CompressFormat.JPEG, 75, baos)
            val bytes = baos.toByteArray()
            finalBmp.recycle()

            val header = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: image/jpeg\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Cache-Control: max-age=86400, public\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Connection: close\r\n\r\n"
            output.write(header.toByteArray())
            output.write(bytes)
            output.flush()
        } catch (_: Throwable) { }
    }

    private fun scaleBitmapDown(src: Bitmap, maxW: Int, maxH: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxW && h <= maxH) return src
        val ratio = Math.min(maxW.toFloat() / w, maxH.toFloat() / h)
        val dstW = (w * ratio).toInt().coerceAtLeast(1)
        val dstH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    private fun skipFully(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val buf = ByteArray(32 * 1024)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val read = stream.read(buf, 0, remaining.coerceAtMost(buf.size.toLong()).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun streamFromUri(uri: Uri, startOffset: Long, length: Long, output: OutputStream) {
        try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            if (pfd != null) {
                pfd.use { descriptor ->
                    FileInputStream(descriptor.fileDescriptor).use { fis ->
                        if (startOffset > 0L) {
                            fis.channel.position(startOffset)
                        }
                        streamRange(fis, output, length)
                    }
                }
                return
            }
        } catch (_: Throwable) {
            // Fallback to ContentResolver InputStream below
        }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            if (startOffset > 0L) {
                skipFully(stream, startOffset)
            }
            streamRange(stream, output, length)
        }
    }

    private fun streamRange(stream: InputStream, output: OutputStream, totalToSend: Long) {
        val buffer = ByteArray(256 * 1024)
        var remaining = totalToSend
        try {
            while (remaining > 0L) {
                val toRead = remaining.coerceAtMost(buffer.size.toLong()).toInt()
                val count = stream.read(buffer, 0, toRead)
                if (count < 0) break
                output.write(buffer, 0, count)
                remaining -= count
            }
            output.flush()
        } catch (_: SocketException) {
            // Client closed stream (pause / seek / back) - normal behavior
        } catch (_: IOException) {
            // Socket broken or client aborted connection
        }
    }

    private fun sendJsonResponse(output: OutputStream, status: Int, json: JSONObject) {
        try {
            val bytes = json.toString().toByteArray(Charsets.UTF_8)
            val sb = StringBuilder()
            sb.append("HTTP/1.1 $status OK\r\n")
            sb.append("Content-Type: application/json; charset=utf-8\r\n")
            sb.append("Content-Length: ${bytes.size}\r\n")
            sb.append("Connection: close\r\n")
            sb.append("Access-Control-Allow-Origin: *\r\n\r\n")
            output.write(sb.toString().toByteArray())
            output.write(bytes)
            output.flush()
        } catch (_: Throwable) { }
    }

    private fun extractSelfApkForUpdates() {
        try {
            val updateDir = java.io.File(context.filesDir, "updates").apply { mkdirs() }
            val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
            val sourcePath = appInfo.publicSourceDir ?: appInfo.sourceDir
            val sourceApk = java.io.File(sourcePath)
            val targetApk = java.io.File(updateDir, "HomeHub.apk")
            val tempApk = java.io.File(updateDir, "HomeHub.apk.tmp")
            if (sourceApk.exists()) {
                sourceApk.copyTo(tempApk, overwrite = true)
                if (targetApk.exists()) targetApk.delete()
                if (!tempApk.renameTo(targetApk)) {
                    tempApk.copyTo(targetApk, overwrite = true)
                    tempApk.delete()
                }
            }

            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION") pInfo.versionCode.toLong()
            }
            val vName = pInfo.versionName ?: "1.0-beta"
            val versionJson = JSONObject().apply {
                put("versionCode", vCode)
                put("versionName", vName)
            }
            java.io.File(updateDir, "version.json").writeText(versionJson.toString())
        } catch (e: Exception) {
            Log.e("PhoneHttpServer", "Self APK extract error", e)
        }
    }

    private fun resolveServingApkFile(): java.io.File {
        val extracted = java.io.File(context.filesDir, "updates/HomeHub.apk")
        return if (extracted.exists() && extracted.length() > 0L) {
            extracted
        } else {
            java.io.File(context.applicationInfo.sourceDir)
        }
    }

    private fun resolveVersionPair(): Pair<Int, String> {
        val vFile = java.io.File(context.filesDir, "updates/version.json")
        if (vFile.exists()) {
            try {
                val obj = JSONObject(vFile.readText())
                val code = obj.optInt("versionCode", 0)
                val name = obj.optString("versionName", "")
                if (code > 0 && name.isNotBlank()) return code to name
            } catch (_: Exception) { }
        }
        val pInfo = try { context.packageManager.getPackageInfo(context.packageName, 0) } catch (_: Exception) { null }
        val vName = pInfo?.versionName ?: "1.0-beta"
        val vCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            pInfo?.longVersionCode?.toInt() ?: 12
        } else {
            @Suppress("DEPRECATION") pInfo?.versionCode ?: 12
        }
        return vCode to vName
    }

    private fun serveAppApk(output: OutputStream, isHead: Boolean) {
        val apkFile = resolveServingApkFile()
        if (!apkFile.exists()) {
            sendTextResponse(output, 404, "APK not available")
            return
        }
        val length = apkFile.length()
        val header = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/vnd.android.package-archive\r\n" +
                "Content-Length: $length\r\n" +
                "Content-Disposition: attachment; filename=\"GuturGu.apk\"\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.flush()
        if (!isHead) {
            apkFile.inputStream().use { stream ->
                val buf = ByteArray(256 * 1024)
                var read: Int
                while (stream.read(buf).also { read = it } != -1) {
                    output.write(buf, 0, read)
                }
                output.flush()
            }
        }
    }

    private fun serveAppUpdateInfo(output: OutputStream) {
        val (vCode, vName) = resolveVersionPair()
        val apkFile = resolveServingApkFile()
        val json = JSONObject().apply {
            put("hasUpdate", apkFile.exists())
            put("version", vName)
            put("versionCode", vCode)
            put("filename", "GuturGu-$vName.apk")
            put("sizeBytes", apkFile.length())
            put("formattedSize", formatBytes(apkFile.length()))
            put("downloadUrl", "/download/updates/HomeHub.apk")
        }
        sendJsonResponse(output, 200, json)
    }

    private fun serveVersionInfo(output: OutputStream) {
        val (vCode, vName) = resolveVersionPair()
        val apkFile = resolveServingApkFile()
        val json = JSONObject().apply {
            put("available", apkFile.exists())
            put("versionCode", vCode)
            put("versionName", vName)
            put("apkSize", apkFile.length())
            put("formattedSize", formatBytes(apkFile.length()))
            put("apkUrl", "/download/updates/HomeHub.apk")
            put("releaseNotes", "Latest Gutur Gu build from Host Phone")
        }
        sendJsonResponse(output, 200, json)
    }

    private fun serveWebPage(output: OutputStream) {
        val files = getActiveRoots().flatMap { root ->
            root.listFiles().filter { it.isFile && !it.name.isNullOrBlank() && !it.name!!.startsWith(".") }
        }
        val html = buildWebPageHtml(files)
        val bytes = html.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.write(bytes)
        output.flush()
    }

    private fun buildWebPageHtml(files: List<DocumentFile>): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width, initial-scale=1'>")
        sb.append("<title>Gutur Gu Server</title>")
        sb.append("<style>")
        sb.append("body { background: #121212; color: #fff; font-family: -apple-system, sans-serif; margin: 0; padding: 16px; }")
        sb.append(".header { display: flex; justify-content: space-between; align-items: center; border-bottom: 1px solid #2a2a2a; padding-bottom: 16px; margin-bottom: 16px; flex-wrap: wrap; gap: 10px; }")
        sb.append(".btn { background: #10B981; color: #fff; padding: 10px 18px; text-decoration: none; border-radius: 8px; font-weight: bold; font-size: 14px; }")
        sb.append(".card { background: #1E1E1E; border-radius: 10px; padding: 14px; margin-bottom: 10px; display: flex; justify-content: space-between; align-items: center; border: 1px solid #262626; }")
        sb.append(".name { font-size: 15px; font-weight: 500; word-break: break-all; }")
        sb.append(".meta { font-size: 12px; color: #888; margin-top: 4px; }")
        sb.append(".actions { display: flex; gap: 8px; flex-shrink: 0; }")
        sb.append(".action-btn { background: #3B82F6; color: #fff; padding: 7px 12px; border-radius: 6px; text-decoration: none; font-size: 13px; font-weight: bold; }")
        sb.append(".dl { background: #374151; }")
        sb.append("</style></head><body>")
        sb.append("<div class='header'><div><h2 style='margin:0 0 4px 0;'>🕊️ Gutur Gu Server</h2><div style='color:#888; font-size:13px;'>${files.size} files shared</div></div>")
        sb.append("<a class='btn' href='/app.apk'>⬇️ Download Gutur Gu App</a></div>")

        sb.append("<form action='/api/upload' method='post' enctype='multipart/form-data' style='margin:16px 0; background:#1e1e1e; padding:16px; border-radius:10px; display:flex; flex-wrap:wrap; gap:10px; align-items:center;'>")
        sb.append("<span style='font-size:14px; font-weight:bold;'>📤 Upload File:</span>")
        sb.append("<input type='file' name='files' multiple required style='color:#ccc; font-size:13px;'/>")
        sb.append("<button type='submit' class='btn' style='border:none; cursor:pointer;'>Upload File</button>")
        sb.append("</form>")

        if (files.isEmpty()) {
            sb.append("<div style='text-align:center; padding: 40px; color: #888;'>Shared folder is empty.</div>")
        } else {
            files.sortedByDescending { it.lastModified() }.forEach { f ->
                val fname = f.name ?: "File"
                val kind = kindOf(fname)
                val cat = categoryOf(kind)
                val enc = URLEncoder.encode(fname, "UTF-8").replace("+", "%20")
                val streamUrl = "/files/$cat/$enc"
                val dlUrl = "/files/$cat/$enc?download=1"

                sb.append("<div class='card'>")
                val safeName = android.text.TextUtils.htmlEncode(fname)
                sb.append("<div><div class='name'>$safeName</div><div class='meta'>${formatBytes(f.length())}</div></div>")
                sb.append("<div class='actions'>")
                if (kind == "video" || kind == "audio" || kind == "image") {
                    sb.append("<a class='action-btn' href='$streamUrl' target='_blank'>▶ Play</a>")
                }
                sb.append("<a class='action-btn dl' href='$dlUrl'>⬇ Download</a>")
                sb.append("</div></div>")
            }
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun servePinPromptPage(output: BufferedOutputStream, wrongPin: Boolean) {
        val msg = if (wrongPin) "<p style='color:#ff6b6b;'>Invalid or rate-limited PIN</p>" else ""
        val html = """
            <!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>
            <title>Gutur Gu — Enter PIN</title>
            <style>body{font-family:sans-serif;background:#111;color:#fff;display:flex;justify-content:center;align-items:center;height:100vh;margin:0}
            form{background:#1e1e24;padding:24px;border-radius:16px;text-align:center;width:280px}
            input{width:100%;padding:12px;font-size:18px;text-align:center;border-radius:8px;border:1px solid #444;background:#000;color:#fff;box-sizing:border-box;margin:12px 0}
            button{width:100%;padding:12px;border:0;border-radius:8px;background:#7c4dff;color:#fff;font-size:16px;font-weight:bold}</style>
            </head><body><form method='get' action='/'><h3>Gutur Gu</h3><p>Enter Session PIN</p>$msg
            <input name='pin' placeholder='4-digit PIN' autocomplete='off' required />
            <button type='submit'>Unlock</button></form></body></html>
        """.trimIndent()
        val bytes = html.toByteArray(Charsets.UTF_8)
        val hdr = "HTTP/1.1 401 Unauthorized\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray())
        output.write(bytes)
        output.flush()
    }

    /**
     * Reads the POST body as a UTF-8 string using Content-Length header.
     * Max 64 KB to prevent abuse. Returns empty string on failure.
     */
    private fun readPostBodyString(headers: Map<String, String>, input: InputStream): String {
        return try {
            val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
            if (contentLength <= 0L || contentLength > 65536L) return ""
            val buf = ByteArray(contentLength.toInt())
            var total = 0
            while (total < buf.size) {
                val read = input.read(buf, total, buf.size - total)
                if (read < 0) break
                total += read
            }
            String(buf, 0, total, Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }

    private fun sendTextResponse(output: OutputStream, status: Int, msg: String) {
        try {
            val bytes = msg.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder()
            sb.append("HTTP/1.1 $status $msg\r\n")
            sb.append("Content-Type: text/plain; charset=utf-8\r\n")
            sb.append("Connection: close\r\n")
            sb.append("Content-Length: ${bytes.size}\r\n\r\n")
            output.write(sb.toString().toByteArray())
            output.write(bytes)
            output.flush()
        } catch (_: Throwable) { }
    }

    private fun kindOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "mkv", "webm", "avi", "mov", "flv", "ts" -> "video"
            "jpg", "jpeg", "png", "webp", "gif", "bmp" -> "image"
            "mp3", "flac", "wav", "m4a", "ogg", "aac" -> "audio"
            "apk" -> "apk"
            "pdf", "txt", "docx", "xlsx", "epub" -> "doc"
            "zip", "rar", "7z", "tar", "gz" -> "archive"
            else -> "other"
        }
    }

    private fun categoryOf(kind: String): String {
        return when (kind) {
            "video" -> "Videos"
            "image" -> "Photos"
            "audio" -> "Music"
            "apk" -> "APKs"
            "doc" -> "Documents"
            "archive" -> "Archives"
            else -> "Others"
        }
    }

    private fun getMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "mkv" -> "video/x-matroska"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(java.util.Locale.getDefault(), "%.1f %s", value, units[unit])
    }

    companion object {
        data class NetworkAddress(val label: String, val ip: String)

        fun getAllNetworkAddresses(): List<NetworkAddress> {
            val list = mutableListOf<NetworkAddress>()
            try {
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                for (itf in interfaces) {
                    if (itf.isLoopback || !itf.isUp) continue
                    val name = itf.name.lowercase()
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("dummy")) continue
                    for (addr in Collections.list(itf.inetAddresses)) {
                        val ip = addr.hostAddress ?: continue
                        if (!addr.isLoopbackAddress && !ip.contains(":")) {
                            val label = when {
                                name == "wlan0" || ip.startsWith("192.168.10.") || ip.startsWith("192.168.1.") || ip.startsWith("192.168.0.") ->
                                    "Wi-Fi Router (PC aur Router Wi-Fi ke liye)"
                                name == "wlan1" || name == "ap0" || name == "softap0" || ip.startsWith("192.168.43.") || ip.startsWith("10.18.") ->
                                    "Personal Hotspot (Hotspot se jude phone ke liye)"
                                else -> "Network ($name)"
                            }
                            list.add(NetworkAddress(label, ip))
                        }
                    }
                }
            } catch (_: Exception) { }
            return list
        }

        fun getLocalIpAddress(): String {
            val list = getAllNetworkAddresses()
            // Prefer Wi-Fi first, then Hotspot, then first non-loopback
            return list.firstOrNull { it.label.contains("Wi-Fi") }?.ip
                ?: list.firstOrNull { it.label.contains("Hotspot") }?.ip
                ?: list.firstOrNull()?.ip
                ?: "127.0.0.1"
        }
    }
}

/**
 * PlaybackProgressStore — in-memory store for playback resume positions.
 * Inspired by Jellyfin's /Sessions/Playing/Progress pattern.
 *
 * Key   : file path string (e.g. "/files/Videos/movie.mp4")
 * Value : last reported positionMs
 *
 * Cleared when phone server session ends (called from PhoneServerService.stopServer via SessionManager.stop).
 * NO Room / SQLite / persistence — lives only during active server session.
 */
object PlaybackProgressStore {
    private val store = ConcurrentHashMap<String, Long>()
    private val durations = ConcurrentHashMap<String, Long>()

    fun set(file: String, positionMs: Long, durationMs: Long = 0L) {
        if (positionMs >= 0L) store[file] = positionMs
        if (durationMs > 0L) durations[file] = durationMs
    }

    fun get(file: String): Long = store[file] ?: 0L

    fun getDuration(file: String): Long = durations[file] ?: 0L

    fun remove(file: String) {
        store.remove(file)
        durations.remove(file)
    }

    /** Called when server session stops — wipes all progress. */
    fun clear() {
        store.clear()
        durations.clear()
    }
}
