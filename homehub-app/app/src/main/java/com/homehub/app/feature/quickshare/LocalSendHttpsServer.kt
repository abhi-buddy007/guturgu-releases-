package com.homehub.app.feature.quickshare

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket

/**
 * LocalSend v2.2 HTTPS Server on port 53317.
 * Handles /info, /register, /prepare-upload, /upload, and /cancel.
 */
class LocalSendHttpsServer(
    private val context: Context,
    private val port: Int = 53317,
    private val onPeerRegistered: (QuickShareDevice) -> Unit,
    private val onIncomingRequest: (IncomingUploadRequest) -> Unit,
    private val onReceiveProgress: (QuickShareTransferProgress) -> Unit,
    private val onPortBusy: (String) -> Unit
) {

    companion object {
        private const val TAG = "LocalSendHttpsServer"
    }

    private data class UploadSession(
        val sessionId: String,
        val senderAlias: String,
        val files: Map<String, LocalSendFileMeta>,
        val tokens: Map<String, String>,
        val totalBytes: Long,
        var receivedBytes: Long = 0L,
        var cancelled: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(false)
    private val sessions = ConcurrentHashMap<String, UploadSession>()

    private var serverSocket: SSLServerSocket? = null

    @Volatile
    private var alias: String = Build.MODEL

    @Volatile
    private var fingerprint: String = ""

    @Volatile
    private var receivingEnabled: Boolean = true

    fun updateState(newAlias: String, newFingerprint: String, isReceiving: Boolean) {
        alias = newAlias.ifBlank { Build.MODEL }
        fingerprint = newFingerprint
        receivingEnabled = isReceiving
    }

    fun start(initialAlias: String, initialFingerprint: String, isReceiving: Boolean) {
        updateState(initialAlias, initialFingerprint, isReceiving)
        if (running.getAndSet(true)) return

        executor.execute {
            try {
                val sslContext = TlsCertManager.getServerSslContext(context)
                val ss = sslContext.serverSocketFactory.createServerSocket(port) as SSLServerSocket
                serverSocket = ss
                while (running.get() && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        executor.execute { handleClient(client) }
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            } catch (e: BindException) {
                running.set(false)
                Log.e(TAG, "Port $port is busy", e)
                mainHandler.post {
                    onPortBusy("Port $port is already in use. Close any other sharing app and try again.")
                }
            } catch (e: Exception) {
                running.set(false)
                if (running.get()) Log.e(TAG, "HTTPS server error", e)
            }
        }
    }

    fun stop() {
        running.set(false)
        sessions.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 120_000
            val input = BufferedInputStream(s.getInputStream(), 65536)
            val output = BufferedOutputStream(s.getOutputStream(), 65536)

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullTarget = parts[1]
            val path = fullTarget.substringBefore("?")
            val query = parseQuery(fullTarget.substringAfter("?", ""))

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
            val remoteIp = s.inetAddress?.hostAddress.orEmpty()

            when {
                method == "GET" && path == "/api/localsend/v2/info" -> {
                    writeJson(output, 200, "OK", buildInfoJson().toString())
                }
                method == "POST" && path == "/api/localsend/v2/register" -> {
                    val body = readFixedBody(input, contentLength)
                    runCatching {
                        val json = JSONObject(body)
                        val fp = json.optString("fingerprint")
                        if (fp.isNotBlank() && fp != fingerprint) {
                            val dev = QuickShareDevice(
                                alias = json.optString("alias").ifBlank { remoteIp },
                                version = json.optString("version", "2.2"),
                                deviceModel = json.optString("deviceModel").ifBlank { "Device" },
                                deviceType = json.optString("deviceType", "mobile"),
                                fingerprint = fp,
                                ip = remoteIp,
                                port = json.optInt("port", port),
                                protocol = json.optString("protocol", "https")
                            )
                            mainHandler.post { onPeerRegistered(dev) }
                        }
                    }
                    writeJson(output, 200, "OK", buildInfoJson().toString())
                }
                method == "POST" && path == "/api/localsend/v2/prepare-upload" -> {
                    if (!receivingEnabled) {
                        writeJson(output, 403, "Forbidden", """{"message":"Receiving is turned off"}""")
                        return
                    }
                    val body = readFixedBody(input, contentLength)
                    handlePrepareUpload(output, body, remoteIp)
                }
                method == "POST" && path == "/api/localsend/v2/upload" -> {
                    handleUpload(input, output, query, contentLength)
                }
                method == "POST" && path == "/api/localsend/v2/cancel" -> {
                    val sessionId = query["sessionId"].orEmpty()
                    sessions[sessionId]?.cancelled = true
                    sessions.remove(sessionId)
                    mainHandler.post {
                        onReceiveProgress(QuickShareTransferProgress(active = false, statusText = "Cancelled"))
                    }
                    writeJson(output, 200, "OK", """{"ok":true}""")
                }
                else -> {
                    writeJson(output, 404, "Not Found", """{"message":"Not found"}""")
                }
            }
        }
    }

    private fun handlePrepareUpload(output: OutputStream, body: String, remoteIp: String) {
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (json == null) {
            writeJson(output, 400, "Bad Request", """{"message":"Invalid JSON"}""")
            return
        }
        val info = json.optJSONObject("info")
        val senderAlias = info?.optString("alias")?.takeIf { it.isNotBlank() } ?: remoteIp
        val senderModel = info?.optString("deviceModel")?.takeIf { it.isNotBlank() } ?: "Device"

        val filesObj = json.optJSONObject("files") ?: JSONObject()
        val fileMap = linkedMapOf<String, LocalSendFileMeta>()
        val tokenMap = linkedMapOf<String, String>()
        var total = 0L

        val keys = filesObj.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val f = filesObj.optJSONObject(id) ?: continue
            val name = sanitizeFilename(f.optString("fileName", "file_$id"))
            val size = f.optLong("size", 0L).coerceAtLeast(0L)
            val type = f.optString("fileType", "application/octet-stream")
            fileMap[id] = LocalSendFileMeta(id = id, fileName = name, size = size, fileType = type)
            tokenMap[id] = UUID.randomUUID().toString().replace("-", "")
            total += size
        }

        if (fileMap.isEmpty()) {
            writeJson(output, 400, "Bad Request", """{"message":"No files"}""")
            return
        }

        val sessionId = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        var accepted = false

        val req = IncomingUploadRequest(
            sessionId = sessionId,
            senderAlias = senderAlias,
            senderModel = senderModel,
            files = fileMap.values.toList(),
            onDecision = { decision ->
                accepted = decision
                latch.countDown()
            }
        )
        mainHandler.post { onIncomingRequest(req) }

        latch.await(45, TimeUnit.SECONDS)
        if (!accepted) {
            writeJson(output, 403, "Forbidden", """{"message":"Declined by user"}""")
            return
        }

        val session = UploadSession(
            sessionId = sessionId,
            senderAlias = senderAlias,
            files = fileMap,
            tokens = tokenMap,
            totalBytes = total
        )
        sessions[sessionId] = session

        mainHandler.post {
            onReceiveProgress(
                QuickShareTransferProgress(
                    active = true,
                    isSending = false,
                    peerName = senderAlias,
                    totalBytes = total,
                    transferredBytes = 0L,
                    statusText = "Receiving from $senderAlias..."
                )
            )
        }

        val tokensJson = JSONObject()
        tokenMap.forEach { (id, tok) -> tokensJson.put(id, tok) }
        val resp = JSONObject().apply {
            put("sessionId", sessionId)
            put("files", tokensJson)
        }
        writeJson(output, 200, "OK", resp.toString())
    }

    private fun handleUpload(
        input: InputStream,
        output: OutputStream,
        query: Map<String, String>,
        contentLength: Long
    ) {
        val sessionId = query["sessionId"].orEmpty()
        val fileId = query["fileId"].orEmpty()
        val token = query["token"].orEmpty()

        val session = sessions[sessionId]
        if (session == null || session.cancelled) {
            writeJson(output, 403, "Forbidden", """{"message":"Invalid or cancelled session"}""")
            return
        }
        val expectedToken = session.tokens[fileId]
        val meta = session.files[fileId]
        if (expectedToken == null || expectedToken != token || meta == null) {
            writeJson(output, 403, "Forbidden", """{"message":"Invalid token"}""")
            return
        }

        val cleanName = sanitizeFilename(meta.fileName)
        var lastUiUpdate = 0L

        saveToQuickShareDownloads(cleanName, meta.fileType) { outStream ->
            val buf = ByteArray(65536)
            var remaining = contentLength
            while (remaining > 0L) {
                if (session.cancelled) break
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val r = input.read(buf, 0, toRead)
                if (r <= 0) break
                outStream.write(buf, 0, r)
                remaining -= r
                session.receivedBytes += r

                val now = System.currentTimeMillis()
                if (now - lastUiUpdate >= 400L) {
                    lastUiUpdate = now
                    val progress = QuickShareTransferProgress(
                        active = true,
                        isSending = false,
                        peerName = session.senderAlias,
                        totalBytes = session.totalBytes,
                        transferredBytes = session.receivedBytes,
                        currentFileName = cleanName,
                        statusText = "Receiving $cleanName..."
                    )
                    mainHandler.post { onReceiveProgress(progress) }
                }
            }
        }

        if (session.cancelled) {
            writeJson(output, 499, "Cancelled", """{"message":"Cancelled"}""")
            return
        }

        val done = session.receivedBytes >= session.totalBytes
        mainHandler.post {
            onReceiveProgress(
                QuickShareTransferProgress(
                    active = !done,
                    isSending = false,
                    peerName = session.senderAlias,
                    totalBytes = session.totalBytes,
                    transferredBytes = session.receivedBytes,
                    currentFileName = cleanName,
                    statusText = if (done) "Saved to Downloads/GuturGu/QuickShare" else "Receiving...",
                    completed = done
                )
            )
        }
        if (done) sessions.remove(sessionId)
        writeJson(output, 200, "OK", """{"ok":true}""")
    }

    private fun saveToQuickShareDownloads(filename: String, mimeType: String, writer: (OutputStream) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GuturGu/QuickShare")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { out ->
                BufferedOutputStream(out, 65536).use { bos ->
                    writer(bos)
                    bos.flush()
                }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "GuturGu/QuickShare"
            )
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, filename)
            BufferedOutputStream(FileOutputStream(target), 65536).use { bos ->
                writer(bos)
                bos.flush()
            }
        }
    }

    private fun buildInfoJson(): JSONObject {
        return JSONObject().apply {
            put("app", "guturgu")
            put("alias", alias)
            put("version", "2.2")
            put("deviceModel", Build.MODEL.orEmpty().ifBlank { "Android" })
            put("deviceType", "mobile")
            put("fingerprint", fingerprint)
            put("download", false)
        }
    }

    private fun sanitizeFilename(raw: String): String {
        val noTraversal = raw.replace("..", "")
        val leaf = noTraversal.replace("\\", "/").substringAfterLast("/")
        val cleaned = leaf.replace(Regex("[^a-zA-Z0-9._\\- ()]"), "_").trim()
        return cleaned.ifBlank { "file_${System.currentTimeMillis()}" }
    }

    private fun readFixedBody(input: InputStream, length: Long): String {
        if (length <= 0 || length > 1024 * 1024) return ""
        val buf = ByteArray(length.toInt())
        var off = 0
        while (off < buf.size) {
            val r = input.read(buf, off, buf.size - off)
            if (r <= 0) break
            off += r
        }
        return String(buf, 0, off, Charsets.UTF_8)
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                URLDecoder.decode(pair.substring(0, idx), "UTF-8") to URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            } else null
        }.toMap()
    }

    private fun writeJson(output: OutputStream, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        output.write("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        output.write(bytes)
        output.flush()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString("ISO-8859-1")
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.ISO_8859_1)
            }
            baos.write(b)
            prev = b
        }
    }
}
