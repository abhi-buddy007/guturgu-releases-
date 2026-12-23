package com.homehub.app.feature.guest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fast asynchronous thumbnail loader using Coroutines (Dispatchers.IO),
 * ContentResolver.loadThumbnail / ThumbnailUtils, and an LruCache (1/8th heap).
 */
object GuestThumbnailLoader {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val activeJobs = mutableMapOf<Int, Job>()

    private val memoryCache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 8).coerceAtLeast(4096)
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    fun load(imageView: ImageView, uri: Uri, isVideo: Boolean) {
        val key = uri.toString()
        val viewId = System.identityHashCode(imageView)
        activeJobs.remove(viewId)?.cancel()
        imageView.tag = key

        val cached = memoryCache.get(key)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            return
        }

        imageView.setImageDrawable(null)
        val appContext = imageView.context.applicationContext
        val viewRef = java.lang.ref.WeakReference(imageView)
        val job = scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                decodeThumb(appContext, uri, isVideo)
            }
            if (bmp != null) {
                memoryCache.put(key, bmp)
                val target = viewRef.get()
                if (target != null && target.tag == key) {
                    target.setImageBitmap(bmp)
                }
            }
        }
        job.invokeOnCompletion { activeJobs.remove(viewId) }
        activeJobs[viewId] = job
    }

    fun cancelAll() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }

    private fun decodeThumb(context: Context, uri: Uri, isVideo: Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val bmp = context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
                if (bmp.width >= 300 || bmp.height >= 300 || isVideo) {
                    return bmp
                }
                bmp.recycle()
            }
        }
        if (isVideo) {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uri)
                val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                frame?.let {
                    ThumbnailUtils.extractThumbnail(it, 480, 480, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 480, 480)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            decoded?.let { ThumbnailUtils.extractThumbnail(it, 480, 480, ThumbnailUtils.OPTIONS_RECYCLE_INPUT) }
        }.getOrNull()
    }

    private fun calculateInSampleSize(w: Int, h: Int, reqW: Int, reqH: Int): Int {
        var inSample = 1
        if (h > reqH || w > reqW) {
            val halfH = h / 2
            val halfW = w / 2
            while ((halfH / inSample) >= reqH && (halfW / inSample) >= reqW) {
                inSample *= 2
            }
        }
        return inSample.coerceAtLeast(1)
    }
}
