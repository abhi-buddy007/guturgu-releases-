package com.homehub.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.concurrent.Executors

/**
 * Play-Store-compliant local MediaStore + SAF scanner with LruCache + ThumbnailUtils thumbnails.
 * Runs all queries and decoding on a background executor so the main thread is never blocked.
 */
object LocalMediaScanner {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbExecutor = Executors.newFixedThreadPool(3)

    private val thumbCache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 8).coerceIn(4096, 24576)
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    fun scanMediaStore(context: Context): List<MediaFile> {
        val result = mutableListOf<MediaFile>()
        val cr = context.contentResolver

        // 1. Photos
        val imageProj = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )
        runCatching {
            cr.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                imageProj,
                null,
                null,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val modCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val bucketCol = c.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: "Photo"
                    val size = c.getLong(sizeCol).coerceAtLeast(0L)
                    val modMs = c.getLong(modCol).coerceAtLeast(0L) * 1000L
                    val bucket = if (bucketCol >= 0) (c.getString(bucketCol) ?: "Photos") else "Photos"
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id).toString()
                    result.add(
                        MediaFile(
                            name = name,
                            category = bucket,
                            kind = "image",
                            sizeBytes = size,
                            formattedSize = formatBytes(size),
                            extension = name.substringAfterLast('.', "jpg"),
                            downloadUrl = uri,
                            viewUrl = uri,
                            thumbUrl = uri,
                            modifiedTime = modMs
                        )
                    )
                }
            }
        }

        // 2. Videos
        val videoProj = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME
        )
        runCatching {
            cr.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                videoProj,
                null,
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val modCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val bucketCol = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: "Video"
                    val size = c.getLong(sizeCol).coerceAtLeast(0L)
                    val modMs = c.getLong(modCol).coerceAtLeast(0L) * 1000L
                    val bucket = if (bucketCol >= 0) (c.getString(bucketCol) ?: "Videos") else "Videos"
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                    result.add(
                        MediaFile(
                            name = name,
                            category = bucket,
                            kind = "video",
                            sizeBytes = size,
                            formattedSize = formatBytes(size),
                            extension = name.substringAfterLast('.', "mp4"),
                            downloadUrl = uri,
                            viewUrl = uri,
                            thumbUrl = uri,
                            modifiedTime = modMs
                        )
                    )
                }
            }
        }

        return result.sortedByDescending { it.modifiedTime }
    }

    internal const val MAX_SCAN_RESULTS = 3000

    fun scanSafFolder(context: Context, treeUri: Uri, maxDepth: Int = 4): List<MediaFile> {
        val result = mutableListOf<MediaFile>()
        val cr = context.contentResolver
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return result
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        fun scanDir(docId: String, depth: Int) {
            if (depth > maxDepth || result.size >= MAX_SCAN_RESULTS) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            runCatching {
                cr.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val subDirs = mutableListOf<String>()
                    while (c.moveToNext()) {
                        if (result.size >= MAX_SCAN_RESULTS) return@use
                        val childId = c.getString(idCol) ?: continue
                        val name = c.getString(nameCol) ?: "File"
                        if (name.startsWith(".")) continue
                        val mime = c.getString(mimeCol) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < maxDepth && !name.equals("Android", ignoreCase = true)) {
                                subDirs.add(childId)
                            }
                            continue
                        }
                        val size = if (sizeCol >= 0) c.getLong(sizeCol).coerceAtLeast(0L) else 0L
                        val modMs = if (modCol >= 0) c.getLong(modCol).coerceAtLeast(0L) else 0L
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId).toString()
                        val kind = classifyKind(name, mime)
                        val ext = name.substringAfterLast('.', "").lowercase()
                        result.add(
                            MediaFile(
                                name = name,
                                category = classifyCategory(kind),
                                kind = kind,
                                sizeBytes = size,
                                formattedSize = formatBytes(size),
                                extension = ext,
                                downloadUrl = docUri,
                                viewUrl = docUri,
                                thumbUrl = if (kind in listOf("image", "video")) docUri else "",
                                modifiedTime = modMs
                            )
                        )
                        if (result.size >= MAX_SCAN_RESULTS) return@use
                    }
                    for (subId in subDirs) {
                        if (result.size >= MAX_SCAN_RESULTS) break
                        scanDir(subId, depth + 1)
                    }
                }
            }
        }

        scanDir(rootDocId, 0)
        return result.sortedByDescending { it.modifiedTime }
    }

    fun getFolderDisplayName(context: Context, treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        return docId.substringAfter(':', docId).substringAfterLast('/').ifBlank { "Selected Folder" }
    }

    fun loadThumbnailAsync(imageView: ImageView, uri: Uri, isVideo: Boolean) {
        val key = uri.toString()
        imageView.tag = key
        val cached = thumbCache.get(key)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            return
        }
        imageView.setImageDrawable(null)
        val appContext = imageView.context.applicationContext
        thumbExecutor.execute {
            val bmp = decodeThumbnail(appContext, uri, isVideo)
            if (bmp != null) {
                thumbCache.put(key, bmp)
                mainHandler.post {
                    if (imageView.tag == key) {
                        imageView.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun decodeThumbnail(context: Context, uri: Uri, isVideo: Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                return context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
            }
        }
        if (isVideo) {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uri)
                val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                frame?.let { ThumbnailUtils.extractThumbnail(it, 240, 240, ThumbnailUtils.OPTIONS_RECYCLE_INPUT) }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 240, 240)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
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

    private fun classifyKind(name: String, mime: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> "image"
            mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp") -> "video"
            mime.startsWith("audio/") || ext in setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus") -> "audio"
            ext == "apk" || mime == "application/vnd.android.package-archive" -> "apk"
            ext in setOf("zip", "rar", "7z", "tar", "gz") || mime.contains("zip") || mime.contains("rar") -> "archive"
            ext in setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "csv") ||
                mime.startsWith("text/") || mime == "application/pdf" -> "document"
            else -> "other"
        }
    }

    private fun classifyCategory(kind: String): String = when (kind) {
        "document" -> "Documents"
        "audio" -> "Audio"
        "archive" -> "Archives"
        "apk" -> "Apps"
        else -> "Others"
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }
}
