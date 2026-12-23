package com.homehub.app

import android.content.ContentResolver
import android.net.Uri
import okhttp3.MediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException

/** Reads a picked document in small chunks, avoiding a second full-size cache copy. */
class ContentUriRequestBody(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val mediaType: MediaType?,
    private val length: Long,
    private val offset: Long = 0L,
    private val isAborted: () -> Boolean = { false }
) : RequestBody() {
    override fun contentType(): MediaType? = mediaType

    override fun contentLength(): Long = if (length > offset) length - offset else length

    override fun writeTo(sink: BufferedSink) {
        val input = resolver.openInputStream(uri) ?: throw IOException("Selected file could not be opened")
        input.use { stream ->
            if (offset > 0L) {
                var skipped = 0L
                while (skipped < offset) {
                    val s = stream.skip(offset - skipped)
                    if (s <= 0L) {
                        val b = ByteArray(minOf(64 * 1024, (offset - skipped).toInt()))
                        val r = stream.read(b)
                        if (r < 0) break
                        skipped += r
                    } else {
                        skipped += s
                    }
                }
            }
            val chunk = ByteArray(256 * 1024) // 256 KB buffer for high-throughput LAN streaming
            while (true) {
                if (isAborted()) throw IOException("Upload cancelled")
                val count = stream.read(chunk)
                if (count < 0) break
                if (isAborted()) throw IOException("Upload cancelled")
                if (count > 0) sink.write(chunk, 0, count)
            }
        }
    }
}
