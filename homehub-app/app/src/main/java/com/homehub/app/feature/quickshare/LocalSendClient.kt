package com.homehub.app.feature.quickshare

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID

class LocalSendClient(context: Context) {

    private val appContext = context.applicationContext
    private val client = TlsCertManager.createTrustAllOkHttpClient()

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeSessionId: String? = null

    @Volatile
    private var activeTargetBaseUrl: String? = null

    @Volatile
    private var cancelled = false

    suspend fun sendFiles(
        target: QuickShareDevice,
        uris: List<Uri>,
        senderAlias: String,
        senderFingerprint: String,
        onProgress: (QuickShareTransferProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        cancelled = false
        val baseUrl = "${target.protocol}://${target.ip}:${target.port}"
        activeTargetBaseUrl = baseUrl

        val files = uris.mapIndexed { idx, uri ->
            resolveFileMeta(uri, "file_$idx")
        }
        val totalBytes = files.sumOf { it.first.size }

        onProgress(
            QuickShareTransferProgress(
                active = true,
                isSending = true,
                peerName = target.alias,
                totalBytes = totalBytes,
                transferredBytes = 0L,
                statusText = "Waiting for ${target.alias} to accept..."
            )
        )

        // 1. prepare-upload
        val filesJson = JSONObject()
        files.forEach { (meta, _) ->
            filesJson.put(meta.id, JSONObject().apply {
                put("id", meta.id)
                put("fileName", meta.fileName)
                put("size", meta.size)
                put("fileType", meta.fileType)
            })
        }
        val prepareBody = JSONObject().apply {
            put("info", JSONObject().apply {
                put("alias", senderAlias)
                put("version", "2.2")
                put("deviceModel", Build.MODEL.orEmpty().ifBlank { "Android" })
                put("deviceType", "mobile")
                put("fingerprint", senderFingerprint)
                put("port", 53317)
                put("protocol", "https")
                put("download", false)
            })
            put("files", filesJson)
        }.toString()

        val prepareReq = Request.Builder()
            .url("$baseUrl/api/localsend/v2/prepare-upload")
            .post(prepareBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val prepareCall = client.newCall(prepareReq)
        activeCall = prepareCall
        val prepareResp = try {
            prepareCall.execute()
        } catch (e: Exception) {
            activeCall = null
            if (cancelled) {
                onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, statusText = "Cancelled"))
            } else {
                onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, error = "Connection failed"))
            }
            return@withContext
        }
        val prepareRespText = prepareResp.use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                activeCall = null
                val msg = if (resp.code == 403) "${target.alias} declined the transfer." else "Prepare failed (${resp.code})"
                onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, error = msg))
                return@withContext
            }
            text
        }

        val respJson = JSONObject(prepareRespText)
        val sessionId = respJson.getString("sessionId")
        val tokensObj = respJson.getJSONObject("files")
        activeSessionId = sessionId

        var totalSent = 0L
        var lastUiUpdate = System.currentTimeMillis()
        var lastSentSample = 0L
        var smoothedSpeed = 0L

        try {
            // 2. stream each file
            for ((meta, uri) in files) {
                if (cancelled) {
                    onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, statusText = "Cancelled"))
                    return@withContext
                }
                val token = tokensObj.getString(meta.id)
                val uploadUrl = "$baseUrl/api/localsend/v2/upload?sessionId=${enc(sessionId)}&fileId=${enc(meta.id)}&token=${enc(token)}"

                val streamBody = object : RequestBody() {
                    override fun contentType() = meta.fileType.toMediaType()
                    override fun contentLength() = if (meta.size > 0) meta.size else -1L
                    override fun writeTo(sink: BufferedSink) {
                        val buf = ByteArray(65536)
                        appContext.contentResolver.openInputStream(uri)?.use { input ->
                            while (!cancelled) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                if (cancelled) break
                                sink.write(buf, 0, r)
                                totalSent += r
                                val now = System.currentTimeMillis()
                                val dt = now - lastUiUpdate
                                if (dt >= 350L) {
                                    val deltaBytes = (totalSent - lastSentSample).coerceAtLeast(0L)
                                    val instSpeed = (deltaBytes * 1000L) / dt.coerceAtLeast(1L)
                                    smoothedSpeed = if (smoothedSpeed == 0L) instSpeed else ((smoothedSpeed * 6L + instSpeed * 4L) / 10L)
                                    lastUiUpdate = now
                                    lastSentSample = totalSent
                                    onProgress(
                                        QuickShareTransferProgress(
                                            active = true,
                                            isSending = true,
                                            peerName = target.alias,
                                            totalBytes = totalBytes,
                                            transferredBytes = totalSent,
                                            currentFileName = meta.fileName,
                                            statusText = "Sending ${meta.fileName}...",
                                            speedBytesPerSec = smoothedSpeed
                                        )
                                    )
                                }
                            }
                        } ?: throw IllegalStateException("Could not open ${meta.fileName}")
                    }
                }

                val uploadReq = Request.Builder().url(uploadUrl).post(streamBody).build()
                val call = client.newCall(uploadReq)
                activeCall = call
                val upResp = try {
                    call.execute()
                } catch (e: Exception) {
                    if (cancelled) {
                        onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, statusText = "Cancelled"))
                    } else {
                        onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, error = "Upload interrupted"))
                    }
                    return@withContext
                }
                upResp.use { resp ->
                    if (cancelled) {
                        onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, statusText = "Cancelled"))
                        return@withContext
                    }
                    if (!resp.isSuccessful) {
                        onProgress(QuickShareTransferProgress(active = false, isSending = true, peerName = target.alias, error = "Upload failed (${resp.code})"))
                        return@withContext
                    }
                }
            }

            onProgress(
                QuickShareTransferProgress(
                    active = false,
                    isSending = true,
                    peerName = target.alias,
                    totalBytes = totalBytes,
                    transferredBytes = totalBytes,
                    statusText = "Sent ${files.size} file(s) to ${target.alias}",
                    speedBytesPerSec = smoothedSpeed,
                    completed = true
                )
            )
        } finally {
            activeSessionId = null
            activeCall = null
            activeTargetBaseUrl = null
        }
    }

    fun cancelSend() {
        cancelled = true
        runCatching { activeCall?.cancel() }
        val base = activeTargetBaseUrl
        val sid = activeSessionId
        if (!base.isNullOrBlank() && !sid.isNullOrBlank()) {
            Thread {
                runCatching {
                    val req = Request.Builder()
                        .url("$base/api/localsend/v2/cancel?sessionId=${enc(sid)}")
                        .post("".toRequestBody(null))
                        .build()
                    client.newCall(req).execute().close()
                }
            }.start()
        }
    }

    private fun resolveFileMeta(uri: Uri, fallbackName: String): Pair<LocalSendFileMeta, Uri> {
        var name = uri.lastPathSegment ?: fallbackName
        var size = 0L
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) c.getString(ni)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si).coerceAtLeast(0L)
                }
            }
        }
        val mime = appContext.contentResolver.getType(uri) ?: "application/octet-stream"
        val id = UUID.randomUUID().toString()
        return LocalSendFileMeta(id = id, fileName = name, size = size, fileType = mime) to uri
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
