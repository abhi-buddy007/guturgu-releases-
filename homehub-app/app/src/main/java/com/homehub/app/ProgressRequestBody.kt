package com.homehub.app

import okhttp3.MediaType
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer

/** Reports the bytes OkHttp has written without buffering the upload in memory. */
class ProgressRequestBody(
    private val delegate: RequestBody,
    private val onProgress: (written: Long, total: Long, bytesPerSecond: Long) -> Unit
) : RequestBody() {
    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var written = 0L
        var sampleBytes = 0L
        var sampleStartedAt = System.nanoTime()
        var smoothedSpeed = 0L

        val countingSink = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                super.write(source, byteCount)
                written += byteCount
                sampleBytes += byteCount
                val now = System.nanoTime()
                val elapsedNanos = now - sampleStartedAt
                // Sample every 500ms and apply EMA smoothing (70% previous, 30% instant) to eliminate TCP window burst jitter
                if (elapsedNanos >= 500_000_000L || (total > 0 && written >= total)) {
                    val instantSpeed = if (elapsedNanos > 0) (sampleBytes * 1_000_000_000L / elapsedNanos) else 0L
                    smoothedSpeed = if (smoothedSpeed == 0L) {
                        instantSpeed
                    } else {
                        ((smoothedSpeed * 0.70) + (instantSpeed * 0.30)).toLong()
                    }
                    onProgress(written, total, smoothedSpeed)
                    sampleBytes = 0L
                    sampleStartedAt = now
                }
            }
        }.buffer()

        delegate.writeTo(countingSink)
        countingSink.flush()
        onProgress(written, total, 0L)
    }
}
