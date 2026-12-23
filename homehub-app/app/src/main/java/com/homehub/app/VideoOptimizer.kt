package com.homehub.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/**
 * Background hardware-accelerated 1080p video optimizer for Phone Server.
 * Converts >1080p (4K/8K) videos into 1080p H.264/AAC MP4 copies inside app-private storage
 * without modifying or deleting the user's original files.
 */
@UnstableApi
object VideoOptimizer {
    private const val TAG = "VideoOptimizer"
    private const val PREFS_NAME = "homehub_prefs"
    const val PREF_AUTO_OPTIMIZE_1080P = "auto_optimize_1080p"
    private const val OPT_DIR_NAME = "optimized_1080p"

    data class VideoIdentity(
        val uriString: String,
        val fileName: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long = 0L
    ) {
        val uri: Uri get() = Uri.parse(uriString)
    }

    fun identityOf(
        uri: Uri,
        fileName: String,
        sizeBytes: Long,
        lastModifiedMs: Long = 0L
    ): VideoIdentity = VideoIdentity(
        uriString = uri.toString(),
        fileName = fileName,
        sizeBytes = sizeBytes,
        lastModifiedMs = lastModifiedMs
    )

    data class VideoCandidate(
        val identity: VideoIdentity
    ) {
        val name: String get() = identity.fileName
        val uri: Uri get() = identity.uri
        val sizeBytes: Long get() = identity.sizeBytes
    }

    data class ProgressState(
        val activeFileName: String,
        val progressPercent: Int, // -1 = preparing/indeterminate, 0..100 = live %
        val pendingNames: List<String>,
        val completedCount: Int
    )

    enum class ProcessOutcome {
        SUCCESS,
        SKIPPED_LOW_RES,
        FAILED,
        CANCELLED
    }

    private val workerLock = Any()
    private val queue = LinkedBlockingQueue<VideoCandidate>()
    internal val queuedOrDoneKeys = ConcurrentHashMap.newKeySet<String>()
    private val shortSideCache = ConcurrentHashMap<String, Int>()
    private val inFlightProbes = ConcurrentHashMap<String, CopyOnWriteArrayList<(Pair<String, Int>) -> Unit>>()
    private val workerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HomeHub-VideoOptimizer").apply { isDaemon = true }
    }
    private val probeExecutor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "HomeHub-VideoProbe").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    internal var workerRunning = false
        private set

    @Volatile
    private var stopRequested = false

    @Volatile
    private var activeTransformer: Transformer? = null

    @Volatile
    private var activeLatch: CountDownLatch? = null

    @Volatile
    internal var activeTempFilePath: String? = null
        private set

    @Volatile
    var currentStatus: String? = null
        private set

    @Volatile
    var currentProgressState: ProgressState? = null
        private set

    @Volatile
    internal var completedCount = 0
        private set

    @Volatile
    var onStatusChanged: ((String?) -> Unit)? = null

    private val progressListeners = CopyOnWriteArraySet<(ProgressState?) -> Unit>()

    fun addProgressListener(listener: (ProgressState?) -> Unit) {
        progressListeners.add(listener)
        mainHandler.post { listener(currentProgressState) }
    }

    fun removeProgressListener(listener: (ProgressState?) -> Unit) {
        progressListeners.remove(listener)
    }

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_AUTO_OPTIMIZE_1080P, true)
    }

    fun getOptimizedFile(context: Context, identity: VideoIdentity): File? {
        if (!isEnabled(context) || identity.sizeBytes <= 0L) return null
        val outFile = targetFileFor(context, identity)
        return if (outFile.exists() && outFile.length() > 0L) outFile else null
    }

    /**
     * Synchronous status check for background server threads (never blocks main thread).
     * Returns (status, percent) where status is one of:
     * "ready", "not_needed", "optimizing", "queued", "needed", "pending".
     */
    fun getStatusForFile(
        context: Context,
        identity: VideoIdentity,
        startIfNeeded: Boolean
    ): Pair<String, Int> {
        if (!isEnabled(context) || identity.sizeBytes <= 0L) return "not_needed" to 100
        if (getOptimizedFile(context, identity) != null) return "ready" to 100

        val key = cacheKey(identity)
        val cachedShortSide = shortSideCache[key]
        if (cachedShortSide == null && Looper.myLooper() == Looper.getMainLooper()) {
            return getStatusForFileAsync(context, identity, startIfNeeded) { }
        }
        val shortSide = cachedShortSide ?: probeShortSide(context, identity.uri).also {
            if (it > 0) shortSideCache[key] = it
        }
        return resolveStatusFromShortSide(context, identity, key, shortSide, startIfNeeded)
    }

    /**
     * Non-blocking status check for UI callers. Probes metadata off the main thread,
     * deduplicates concurrent probes for the same video, and delivers on main thread
     * unless [isCancelled] returns true.
     */
    fun getStatusForFileAsync(
        context: Context,
        identity: VideoIdentity,
        startIfNeeded: Boolean,
        isCancelled: () -> Boolean = { false },
        onResult: (Pair<String, Int>) -> Unit
    ): Pair<String, Int> {
        if (!isEnabled(context) || identity.sizeBytes <= 0L) {
            val res = "not_needed" to 100
            deliverResult(isCancelled, onResult, res)
            return res
        }
        if (getOptimizedFile(context, identity) != null) {
            val res = "ready" to 100
            deliverResult(isCancelled, onResult, res)
            return res
        }

        val key = cacheKey(identity)
        val cachedShortSide = shortSideCache[key]
        if (cachedShortSide != null) {
            val res = resolveStatusFromShortSide(context, identity, key, cachedShortSide, startIfNeeded)
            deliverResult(isCancelled, onResult, res)
            return res
        }

        val active = currentProgressState
        if (active != null && active.activeFileName == identity.fileName) {
            val res = "optimizing" to active.progressPercent
            deliverResult(isCancelled, onResult, res)
            return res
        }
        if (queue.any { cacheKey(it.identity) == key }) {
            val res = "queued" to 0
            deliverResult(isCancelled, onResult, res)
            return res
        }

        val appCtx = context.applicationContext
        val wrappedCallback: (Pair<String, Int>) -> Unit = { res ->
            deliverResult(isCancelled, onResult, res)
        }
        val newList = CopyOnWriteArrayList<(Pair<String, Int>) -> Unit>().apply { add(wrappedCallback) }
        val existingList = inFlightProbes.putIfAbsent(key, newList)
        if (existingList != null) {
            existingList.add(wrappedCallback)
            return "pending" to -1
        }

        probeExecutor.execute {
            try {
                val shortSide = probeShortSide(appCtx, identity.uri)
                if (shortSide > 0) {
                    shortSideCache[key] = shortSide
                }
                val resolved = resolveStatusFromShortSide(appCtx, identity, key, shortSide, startIfNeeded)
                val callbacks = inFlightProbes.remove(key) ?: newList
                callbacks.forEach { cb -> cb(resolved) }
            } catch (_: Throwable) {
                val callbacks = inFlightProbes.remove(key) ?: newList
                callbacks.forEach { cb -> cb("not_needed" to 100) }
            }
        }
        return "pending" to -1
    }

    private fun resolveStatusFromShortSide(
        context: Context,
        identity: VideoIdentity,
        key: String,
        shortSide: Int,
        startIfNeeded: Boolean
    ): Pair<String, Int> {
        if (shortSide <= 0) return "not_needed" to 100
        if (shortSide <= 1080) return "not_needed" to 100

        val active = currentProgressState
        if (active != null && active.activeFileName == identity.fileName) {
            return "optimizing" to active.progressPercent
        }
        if (queue.any { cacheKey(it.identity) == key }) {
            return "queued" to 0
        }
        if (startIfNeeded) {
            enqueueVideos(context, listOf(VideoCandidate(identity)))
            return "optimizing" to -1
        }
        return "needed" to 0
    }

    private fun deliverResult(
        isCancelled: () -> Boolean,
        onResult: (Pair<String, Int>) -> Unit,
        result: Pair<String, Int>
    ) {
        if (isCancelled()) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!isCancelled()) onResult(result)
        } else {
            mainHandler.post {
                if (!isCancelled()) onResult(result)
            }
        }
    }

    fun scanFoldersAsync(context: Context, rootUris: List<Uri>) {
        if (!isEnabled(context) || rootUris.isEmpty()) return
        val appCtx = context.applicationContext
        workerExecutor.execute {
            if (stopRequested) return@execute
            val candidates = mutableListOf<VideoCandidate>()
            val videoExts = setOf("mp4", "mkv", "mov", "webm", "m4v", "3gp", "ts")
            for (treeUri in rootUris) {
                val root = runCatching { DocumentFile.fromTreeUri(appCtx, treeUri) }.getOrNull() ?: continue
                if (!root.exists()) continue
                for (df in root.listFiles()) {
                    if (!df.isFile) continue
                    val name = df.name ?: continue
                    if (name.startsWith(".")) continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in videoExts) {
                        candidates.add(
                            VideoCandidate(
                                identityOf(df.uri, name, df.length(), df.lastModified())
                            )
                        )
                    }
                }
            }
            if (candidates.isNotEmpty()) {
                enqueueVideos(appCtx, candidates)
            }
        }
    }

    fun enqueueVideos(context: Context, items: List<VideoCandidate>) {
        if (!isEnabled(context) || items.isEmpty()) return
        val appCtx = context.applicationContext
        synchronized(workerLock) {
            stopRequested = false
            var added = false
            for (item in items) {
                if (item.sizeBytes <= 0L) continue
                val key = cacheKey(item.identity)
                val target = File(getOptDir(appCtx), "$key.mp4")
                if (target.exists() && target.length() > 0L) {
                    queuedOrDoneKeys.add(key)
                    continue
                }
                if (queuedOrDoneKeys.add(key)) {
                    queue.offer(item)
                    added = true
                }
            }

            if (added && !workerRunning) {
                startWorkerLocked(appCtx)
            }
        }
    }

    fun stop() {
        val transformerToCancel: Transformer?
        val latchToRelease: CountDownLatch?
        synchronized(workerLock) {
            stopRequested = true
            queue.clear()
            queuedOrDoneKeys.clear()
            completedCount = 0
            transformerToCancel = activeTransformer
            activeTransformer = null
            latchToRelease = activeLatch
        }
        mainHandler.post {
            runCatching { transformerToCancel?.cancel() }
            latchToRelease?.countDown()
        }
        updateProgress(null)
        updateStatus(null)
    }

    private fun startWorkerLocked(appCtx: Context) {
        if (workerRunning) return
        workerRunning = true
        completedCount = 0
        workerExecutor.execute {
            try {
                cleanupTempFiles(appCtx)
                while (true) {
                    val item = synchronized(workerLock) {
                        if (stopRequested) {
                            workerRunning = false
                            return@synchronized null
                        }
                        val next = queue.poll()
                        if (next == null) {
                            workerRunning = false
                            return@synchronized null
                        }
                        next
                    } ?: break
                    processItem(appCtx, item)
                }
            } finally {
                synchronized(workerLock) {
                    workerRunning = false
                }
                updateProgress(null)
                updateStatus(null)
            }
        }
    }

    private fun processItem(appCtx: Context, item: VideoCandidate): ProcessOutcome {
        val key = cacheKey(item.identity)
        val outFile = File(getOptDir(appCtx), "$key.mp4")
        if (outFile.exists() && outFile.length() > 0L) return ProcessOutcome.SUCCESS

        val shortSide = probeShortSide(appCtx, item.uri)
        if (shortSide <= 0) {
            // Probe failure is distinct from a valid low-res video; allow retry.
            queuedOrDoneKeys.remove(key)
            return ProcessOutcome.FAILED
        }
        shortSideCache[key] = shortSide
        if (shortSide <= 1080) {
            // Valid 1080p or lower video; no conversion needed.
            return ProcessOutcome.SKIPPED_LOW_RES
        }

        val tmpFile = File(getOptDir(appCtx), "$key.tmp.mp4")
        activeTempFilePath = tmpFile.absolutePath
        try {
            if (tmpFile.exists()) tmpFile.delete()

            Log.i(TAG, "Starting 1080p optimization for ${item.name} (shortSide=$shortSide)")
            updateProgress(ProgressState(item.name, -1, queue.map { it.name }, completedCount))
            updateStatus("Optimizing 1080p: ${item.name}")

            val latch = CountDownLatch(1)
            activeLatch = latch
            var exportSucceeded = false
            val progressHolder = ProgressHolder()
            val progressPoller = object : Runnable {
                override fun run() {
                    val t = activeTransformer ?: return
                    if (stopRequested) return
                    val state = runCatching { t.getProgress(progressHolder) }.getOrDefault(Transformer.PROGRESS_STATE_UNAVAILABLE)
                    val pct = if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        progressHolder.progress.coerceIn(0, 100)
                    } else {
                        -1
                    }
                    val pending = queue.map { it.name }
                    updateProgress(ProgressState(item.name, pct, pending, completedCount))
                    val statusTxt = if (pct >= 0) {
                        "Optimizing 1080p ($pct%): ${item.name}"
                    } else {
                        "Optimizing 1080p: ${item.name}"
                    }
                    if (statusTxt != currentStatus) {
                        updateStatus(statusTxt)
                    }
                    mainHandler.postDelayed(this, 450L)
                }
            }

            mainHandler.post {
                if (stopRequested) {
                    latch.countDown()
                    return@post
                }
                try {
                    val transformer = Transformer.Builder(appCtx)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                exportSucceeded = true
                                activeTransformer = null
                                mainHandler.removeCallbacks(progressPoller)
                                latch.countDown()
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException
                            ) {
                                Log.w(TAG, "Optimization failed for ${item.name}: ${exportException.message}")
                                activeTransformer = null
                                mainHandler.removeCallbacks(progressPoller)
                                latch.countDown()
                            }
                        })
                        .build()

                    val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(item.uri))
                        .setEffects(Effects(emptyList(), listOf(Presentation.createForShortSide(1080))))
                        .build()

                    activeTransformer = transformer
                    transformer.start(editedMediaItem, tmpFile.absolutePath)
                    mainHandler.postDelayed(progressPoller, 450L)
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not start Transformer for ${item.name}", t)
                    activeTransformer = null
                    mainHandler.removeCallbacks(progressPoller)
                    latch.countDown()
                }
            }

            runCatching { latch.await() }
            mainHandler.post { mainHandler.removeCallbacks(progressPoller) }
            activeLatch = null

            if (stopRequested) {
                runCatching { if (tmpFile.exists()) tmpFile.delete() }
                queuedOrDoneKeys.remove(key)
                return ProcessOutcome.CANCELLED
            }

            if (exportSucceeded && tmpFile.exists() && tmpFile.length() > 0L) {
                if (outFile.exists()) outFile.delete()
                return finalizeTempFile(tmpFile, outFile, key)
            } else {
                runCatching { if (tmpFile.exists()) tmpFile.delete() }
                queuedOrDoneKeys.remove(key)
                return ProcessOutcome.FAILED
            }
        } finally {
            activeTempFilePath = null
        }
    }

    internal fun finalizeTempFile(
        tmpFile: File,
        outFile: File,
        key: String,
        onRename: (File, File) -> Boolean = { src, dst -> src.renameTo(dst) }
    ): ProcessOutcome {
        val renamed = onRename(tmpFile, outFile)
        return if (renamed && outFile.exists() && outFile.length() > 0L) {
            completedCount++
            Log.i(TAG, "1080p optimization finished: size=${outFile.length()}")
            ProcessOutcome.SUCCESS
        } else {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
            queuedOrDoneKeys.remove(key)
            Log.w(TAG, "Could not finalize optimized video")
            ProcessOutcome.FAILED
        }
    }

    /**
     * Returns positive short-side resolution in pixels, or -1 if metadata probing failed.
     */
    private fun probeShortSide(context: Context, uri: Uri): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (w > 0 && h > 0) minOf(w, h) else -1
        } catch (_: Throwable) {
            -1
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun updateProgress(state: ProgressState?) {
        currentProgressState = state
        mainHandler.post {
            progressListeners.forEach { it(state) }
        }
    }

    private fun updateStatus(status: String?) {
        currentStatus = status
        onStatusChanged?.invoke(status)
    }

    private fun getOptDir(context: Context): File {
        return File(context.filesDir, OPT_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    private fun targetFileFor(context: Context, identity: VideoIdentity): File {
        return File(getOptDir(context), "${cacheKey(identity)}.mp4")
    }

    internal fun cleanupTempFilesInDir(dir: File, activePath: String?) {
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".tmp.mp4") && file.absolutePath != activePath) {
                runCatching { file.delete() }
            }
        }
    }

    private fun cleanupTempFiles(context: Context) {
        cleanupTempFilesInDir(getOptDir(context), activeTempFilePath)
    }

    internal fun cacheKey(identity: VideoIdentity): String {
        val raw = "${identity.uriString}|${identity.fileName}|${identity.sizeBytes}|${identity.lastModifiedMs}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }
}
