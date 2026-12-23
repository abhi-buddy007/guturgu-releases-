package com.homehub.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.ArrayDeque

/**
 * Follows chained Matroska SeekHead elements (commonly emitted by mkvmerge v66+)
 * to locate Cues at the end of large MKV files when standard Media3 MatroskaExtractor
 * reports SeekMap.Unseekable.
 */
@UnstableApi
internal object MatroskaChainedCuesSeekHelper {
    private const val TAG = "GuturGuPlayer"

    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_CUE_POINT = 0xBBL
    private const val ID_CUE_TIME = 0xB3L
    private const val ID_CUE_TRACK_POSITIONS = 0xB7L
    private const val ID_CUE_CLUSTER_POSITION = 0xF1L
    private const val ID_CLUSTER = 0x1F43B675L

    private const val MAX_HEADER_SCAN_BYTES = 128 * 1024
    private const val MAX_ELEMENT_READ_BYTES = 4 * 1024 * 1024
    private const val MAX_SEEK_HEADS = 8

    private interface RandomAccessReader : Closeable {
        val length: Long
        fun readAt(offset: Long, size: Int): ByteArray?
    }

    private class ChannelReader(
        private val closeable: Closeable,
        private val channel: FileChannel
    ) : RandomAccessReader {
        override val length: Long = runCatching { channel.size() }.getOrDefault(-1L)
        override fun readAt(offset: Long, size: Int): ByteArray? {
            if (offset < 0L || size <= 0) return null
            if (length > 0L && offset >= length) return null
            val toRead = if (length > 0L) minOf(size.toLong(), length - offset).toInt() else size
            if (toRead <= 0) return null
            val buf = ByteBuffer.allocate(toRead)
            var pos = offset
            while (buf.hasRemaining()) {
                val n = channel.read(buf, pos)
                if (n <= 0) break
                pos += n
            }
            if (buf.position() == 0) return null
            return if (buf.position() == toRead) buf.array() else buf.array().copyOf(buf.position())
        }
        override fun close() {
            runCatching { channel.close() }
            runCatching { closeable.close() }
        }
    }

    private class HttpRangeReader(
        private val client: OkHttpClient,
        private val url: String,
        private val headers: Map<String, String>
    ) : RandomAccessReader {
        override var length: Long = -1L
            private set

        init {
            runCatching {
                val req = Request.Builder().url(url).head().apply {
                    headers.forEach { (k, v) -> header(k, v) }
                }.build()
                client.newCall(req).execute().use { resp ->
                    val cl = resp.header("Content-Length")?.toLongOrNull()
                    if (cl != null && cl > 0L) length = cl
                }
            }
        }

        override fun readAt(offset: Long, size: Int): ByteArray? {
            if (offset < 0L || size <= 0) return null
            if (length > 0L && offset >= length) return null
            val end = if (length > 0L) minOf(offset + size - 1L, length - 1L) else offset + size - 1L
            return runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Range", "bytes=$offset-$end")
                    .apply { headers.forEach { (k, v) -> header(k, v) } }
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code != 206 && !(offset == 0L && resp.code == 200)) return@use null
                    val cr = resp.header("Content-Range")
                    if (length <= 0L && cr != null) {
                        cr.substringAfterLast('/', "").toLongOrNull()?.let { if (it > 0L) length = it }
                    }
                    resp.body?.bytes()
                }
            }.getOrNull()
        }

        override fun close() = Unit
    }

    private fun openReader(
        context: Context,
        uri: Uri,
        httpClient: OkHttpClient,
        httpHeaders: Map<String, String>
    ): RandomAccessReader? {
        return when (uri.scheme?.lowercase()) {
            "file" -> {
                val path = uri.path ?: return null
                val raf = runCatching { RandomAccessFile(path, "r") }.getOrNull() ?: return null
                ChannelReader(raf, raf.channel)
            }
            "content" -> {
                val pfd: ParcelFileDescriptor = runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")
                }.getOrNull() ?: return null
                val fis = android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)
                ChannelReader(fis, fis.channel)
            }
            "http", "https" -> HttpRangeReader(httpClient, uri.toString(), httpHeaders)
            else -> null
        }
    }

    fun tryBuildSeekMap(
        context: Context,
        uri: Uri,
        fallbackDurationUs: Long,
        httpClient: OkHttpClient,
        httpHeaders: Map<String, String>
    ): SeekMap? {
        return runCatching {
            openReader(context, uri, httpClient, httpHeaders)?.use { reader ->
                val fileLen = reader.length
                if (fileLen <= 64L) return@use null

                val head = reader.readAt(0L, MAX_HEADER_SCAN_BYTES) ?: return@use null
                // Verify EBML header magic (0x1A45DFA3)
                if (head.size < 16 ||
                    (head[0].toInt() and 0xFF) != 0x1A ||
                    (head[1].toInt() and 0xFF) != 0x45 ||
                    (head[2].toInt() and 0xFF) != 0xDF ||
                    (head[3].toInt() and 0xFF) != 0xA3
                ) return@use null

                val ebmlHdr = readEbmlElementHeader(head, 0) ?: return@use null
                if (ebmlHdr.size < 0L) return@use null
                val ebmlEnd = ebmlHdr.dataOffset + ebmlHdr.size.toInt()
                val segHdr = readEbmlElementHeader(head, ebmlEnd) ?: return@use null
                if (segHdr.id != ID_SEGMENT) return@use null
                val segmentDataStart = segHdr.dataOffset.toLong()
                val segmentEnd = if (segHdr.size >= 0L) {
                    minOf(fileLen, segmentDataStart + segHdr.size)
                } else {
                    fileLen
                }

                var timecodeScaleNs = 1_000_000L
                val visitedSeekHeads = HashSet<Long>()
                val seekHeadQueue = ArrayDeque<Long>()
                var cuesOffset = -1L
                var infoOffset = -1L

                // Scan initial top-level elements already present in head buffer
                var cursor = segHdr.dataOffset
                while (cursor < head.size) {
                    val el = readEbmlElementHeader(head, cursor) ?: break
                    when (el.id) {
                        ID_SEEK_HEAD -> {
                            val absOff = cursor.toLong()
                            if (visitedSeekHeads.add(absOff)) seekHeadQueue.add(absOff)
                        }
                        ID_INFO -> {
                            infoOffset = cursor.toLong()
                            if (el.size > 0L && el.dataOffset + el.size <= head.size) {
                                parseTimecodeScale(head, el.dataOffset, el.size.toInt())?.let {
                                    timecodeScaleNs = it
                                }
                            }
                        }
                        ID_CUES -> {
                            cuesOffset = cursor.toLong()
                            break
                        }
                        ID_CLUSTER -> break
                    }
                    if (el.size < 0L) break
                    val next = el.dataOffset + el.size
                    if (next <= cursor || next > head.size) break
                    cursor = next.toInt()
                }

                // Follow chained SeekHeads (e.g. mkvmerge puts SeekHead #2 + Cues at end of file)
                var hops = 0
                while (cuesOffset < 0L && seekHeadQueue.isNotEmpty() && hops < MAX_SEEK_HEADS) {
                    hops++
                    val shOff = seekHeadQueue.removeFirst()
                    val shData = readFullElement(reader, shOff, ID_SEEK_HEAD) ?: continue
                    val shEntries = parseSeekHead(shData)
                    for ((seekId, relPos) in shEntries) {
                        val absPos = segmentDataStart + relPos
                        if (absPos <= 0L || absPos >= segmentEnd) continue
                        when (seekId) {
                            ID_CUES -> if (cuesOffset < 0L) cuesOffset = absPos
                            ID_SEEK_HEAD -> if (visitedSeekHeads.add(absPos)) seekHeadQueue.add(absPos)
                            ID_INFO -> if (infoOffset < 0L) infoOffset = absPos
                        }
                    }
                }

                if (cuesOffset < 0L) return@use null

                // Fetch TimecodeScale from Info if it wasn't inside the initial head scan
                if (infoOffset >= MAX_HEADER_SCAN_BYTES.toLong()) {
                    readFullElement(reader, infoOffset, ID_INFO)?.let { infoBytes ->
                        parseTimecodeScale(infoBytes, 0, infoBytes.size)?.let { timecodeScaleNs = it }
                    }
                }

                val cuesBytes = readFullElement(reader, cuesOffset, ID_CUES) ?: return@use null
                val points = parseCues(cuesBytes, timecodeScaleNs, segmentDataStart, segmentEnd)
                if (points.isEmpty()) return@use null

                val durationUs = if (fallbackDurationUs > 0L && fallbackDurationUs != C.TIME_UNSET) {
                    fallbackDurationUs
                } else {
                    points.last().first
                }
                val times = LongArray(points.size) { points[it].first }
                val offsets = LongArray(points.size) { points[it].second }
                Log.d(TAG, "Chained SeekHead resolved Cues: ${points.size} cue points (seekable=true)")
                MatroskaFallbackSeekMap(times, offsets, durationUs)
            }
        }.onFailure {
            Log.w(TAG, "Chained SeekHead probe failed: ${it.message}")
        }.getOrNull()
    }

    private fun readFullElement(reader: RandomAccessReader, offset: Long, expectedId: Long): ByteArray? {
        val hdrBuf = reader.readAt(offset, 16) ?: return null
        val hdr = readEbmlElementHeader(hdrBuf, 0) ?: return null
        if (hdr.id != expectedId || hdr.size <= 0L || hdr.size > MAX_ELEMENT_READ_BYTES) return null
        return reader.readAt(offset + hdr.dataOffset, hdr.size.toInt())
    }

    private fun parseSeekHead(data: ByteArray): List<Pair<Long, Long>> {
        val result = ArrayList<Pair<Long, Long>>()
        var pos = 0
        while (pos < data.size) {
            val el = readEbmlElementHeader(data, pos) ?: break
            if (el.size < 0L) break
            val end = (el.dataOffset + el.size).toInt().coerceAtMost(data.size)
            if (el.id == ID_SEEK) {
                var seekId = -1L
                var seekPos = -1L
                var inner = el.dataOffset
                while (inner < end) {
                    val sub = readEbmlElementHeader(data, inner) ?: break
                    if (sub.size < 0L) break
                    val subEnd = (sub.dataOffset + sub.size).toInt().coerceAtMost(end)
                    val subLen = subEnd - sub.dataOffset
                    when (sub.id) {
                        ID_SEEK_ID -> seekId = readUnsignedBigEndian(data, sub.dataOffset, subLen)
                        ID_SEEK_POSITION -> seekPos = readUnsignedBigEndian(data, sub.dataOffset, subLen)
                    }
                    if (subEnd <= inner) break
                    inner = subEnd
                }
                if (seekId >= 0L && seekPos >= 0L) result.add(seekId to seekPos)
            }
            if (end <= pos) break
            pos = end
        }
        return result
    }

    private fun parseTimecodeScale(data: ByteArray, start: Int, len: Int): Long? {
        val end = (start + len).coerceAtMost(data.size)
        var pos = start
        while (pos < end) {
            val el = readEbmlElementHeader(data, pos) ?: break
            if (el.size < 0L) break
            val elEnd = (el.dataOffset + el.size).toInt().coerceAtMost(end)
            if (el.id == ID_TIMECODE_SCALE) {
                val scale = readUnsignedBigEndian(data, el.dataOffset, elEnd - el.dataOffset)
                if (scale > 0L) return scale
            }
            if (elEnd <= pos) break
            pos = elEnd
        }
        return null
    }

    private fun parseCues(
        data: ByteArray,
        timecodeScaleNs: Long,
        segmentDataStart: Long,
        segmentEnd: Long
    ): List<Pair<Long, Long>> {
        val raw = ArrayList<Pair<Long, Long>>(256)
        var pos = 0
        while (pos < data.size) {
            val el = readEbmlElementHeader(data, pos) ?: break
            if (el.size < 0L) break
            val end = (el.dataOffset + el.size).toInt().coerceAtMost(data.size)
            if (el.id == ID_CUE_POINT) {
                var cueTime = -1L
                var clusterPos = -1L
                var inner = el.dataOffset
                while (inner < end) {
                    val sub = readEbmlElementHeader(data, inner) ?: break
                    if (sub.size < 0L) break
                    val subEnd = (sub.dataOffset + sub.size).toInt().coerceAtMost(end)
                    when (sub.id) {
                        ID_CUE_TIME -> cueTime = readUnsignedBigEndian(data, sub.dataOffset, subEnd - sub.dataOffset)
                        ID_CUE_TRACK_POSITIONS -> if (clusterPos < 0L) {
                            var tp = sub.dataOffset
                            while (tp < subEnd) {
                                val tpEl = readEbmlElementHeader(data, tp) ?: break
                                if (tpEl.size < 0L) break
                                val tpEnd = (tpEl.dataOffset + tpEl.size).toInt().coerceAtMost(subEnd)
                                if (tpEl.id == ID_CUE_CLUSTER_POSITION) {
                                    clusterPos = readUnsignedBigEndian(data, tpEl.dataOffset, tpEnd - tpEl.dataOffset)
                                    break
                                }
                                if (tpEnd <= tp) break
                                tp = tpEnd
                            }
                        }
                    }
                    if (subEnd <= inner) break
                    inner = subEnd
                }
                if (cueTime >= 0L && clusterPos >= 0L) {
                    val timeUs = (cueTime * timecodeScaleNs) / 1000L
                    val absOffset = segmentDataStart + clusterPos
                    if (absOffset in segmentDataStart until segmentEnd) {
                        raw.add(timeUs to absOffset)
                    }
                }
            }
            if (end <= pos) break
            pos = end
        }
        if (raw.isEmpty()) return raw
        raw.sortBy { it.first }
        val dedup = ArrayList<Pair<Long, Long>>(raw.size)
        var lastTime = -1L
        for (p in raw) {
            if (p.first != lastTime) {
                dedup.add(p)
                lastTime = p.first
            }
        }
        return dedup
    }

    private data class EbmlHeader(val id: Long, val size: Long, val dataOffset: Int)

    private fun readEbmlElementHeader(buf: ByteArray, offset: Int): EbmlHeader? {
        if (offset >= buf.size) return null
        val firstIdByte = buf[offset].toInt() and 0xFF
        val idLen = vintLength(firstIdByte) ?: return null
        if (idLen > 4 || offset + idLen > buf.size) return null
        var id = 0L
        for (i in 0 until idLen) {
            id = (id shl 8) or (buf[offset + i].toLong() and 0xFFL)
        }
        val sizeOffset = offset + idLen
        if (sizeOffset >= buf.size) return null
        val firstSizeByte = buf[sizeOffset].toInt() and 0xFF
        val sizeLen = vintLength(firstSizeByte) ?: return null
        if (sizeOffset + sizeLen > buf.size) return null
        val mask = (1 shl (8 - sizeLen)) - 1
        var size = (firstSizeByte and mask).toLong()
        var allOnes = (firstSizeByte and mask) == mask
        for (i in 1 until sizeLen) {
            val b = buf[sizeOffset + i].toInt() and 0xFF
            size = (size shl 8) or b.toLong()
            if (b != 0xFF) allOnes = false
        }
        return EbmlHeader(id, if (allOnes) -1L else size, sizeOffset + sizeLen)
    }

    private fun vintLength(firstByte: Int): Int? {
        if (firstByte == 0) return null
        var mask = 0x80
        for (len in 1..8) {
            if ((firstByte and mask) != 0) return len
            mask = mask ushr 1
        }
        return null
    }

    private fun readUnsignedBigEndian(buf: ByteArray, start: Int, len: Int): Long {
        if (len <= 0 || len > 8 || start + len > buf.size) return -1L
        var v = 0L
        for (i in 0 until len) {
            v = (v shl 8) or (buf[start + i].toLong() and 0xFFL)
        }
        return v
    }

    private class MatroskaFallbackSeekMap(
        private val timesUs: LongArray,
        private val offsets: LongArray,
        private val durationUs: Long
    ) : SeekMap {
        override fun isSeekable(): Boolean = true
        override fun getDurationUs(): Long = durationUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            if (timesUs.isEmpty()) return SeekMap.SeekPoints(SeekPoint.START)
            val target = timeUs.coerceAtLeast(0L)
            var lo = 0
            var hi = timesUs.size - 1
            var best = 0
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (timesUs[mid] <= target) {
                    best = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            val first = SeekPoint(timesUs[best], offsets[best])
            return if (best + 1 < timesUs.size && timesUs[best] < target) {
                SeekMap.SeekPoints(first, SeekPoint(timesUs[best + 1], offsets[best + 1]))
            } else {
                SeekMap.SeekPoints(first)
            }
        }
    }
}

@UnstableApi
internal class SeekableMatroskaExtractorWrapper(
    private val delegate: Extractor,
    private val context: Context,
    private val mediaUri: Uri,
    private val httpClient: OkHttpClient,
    private val httpHeaders: Map<String, String>
) : Extractor {
    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        delegate.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = output.track(id, type)
            override fun endTracks() = output.endTracks()
            override fun seekMap(seekMap: SeekMap) {
                if (seekMap.isSeekable) {
                    output.seekMap(seekMap)
                } else {
                    val upgraded = MatroskaChainedCuesSeekHelper.tryBuildSeekMap(
                        context = context,
                        uri = mediaUri,
                        fallbackDurationUs = seekMap.durationUs,
                        httpClient = httpClient,
                        httpHeaders = httpHeaders
                    )
                    output.seekMap(upgraded ?: seekMap)
                }
            }
        })
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int =
        delegate.read(input, seekPosition)

    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()
}
