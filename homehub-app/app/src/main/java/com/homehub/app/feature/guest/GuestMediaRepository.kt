package com.homehub.app.feature.guest

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.homehub.app.MediaFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-device MediaStore repository for Guest Mode (Images, Videos, and Files).
 * Uses Dispatchers.IO and cursor .use { } to avoid main-thread blocking and cursor leaks.
 */
object GuestMediaRepository {

    suspend fun queryAllMedia(
        context: Context,
        onBatch: (items: List<MediaFile>, isFinal: Boolean) -> Unit
    ) {
        val combined = withContext(Dispatchers.IO) {
            val cr = context.contentResolver
            val list = ArrayList<MediaFile>(512)

            // 1. Photos
            val imgProj = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME
            )
            runCatching {
                cr.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    imgProj,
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
                        list.add(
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
            val vidProj = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DURATION
            )
            runCatching {
                cr.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    vidProj,
                    null,
                    null,
                    "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
                )?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    val modCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                    val bucketCol = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val durCol = c.getColumnIndex(MediaStore.Video.Media.DURATION)
                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val name = c.getString(nameCol) ?: "Video"
                        val size = c.getLong(sizeCol).coerceAtLeast(0L)
                        val modMs = c.getLong(modCol).coerceAtLeast(0L) * 1000L
                        val bucket = if (bucketCol >= 0) (c.getString(bucketCol) ?: "Videos") else "Videos"
                        val durMs = if (durCol >= 0) c.getLong(durCol).coerceAtLeast(0L) else 0L
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                        list.add(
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
                                resumeDurationMs = durMs,
                                modifiedTime = modMs
                            )
                        )
                    }
                }
            }

            list.sortedByDescending { it.modifiedTime }
        }

        if (combined.size > 150) {
            onBatch(combined.take(150), false)
        }
        onBatch(combined, true)
    }

    suspend fun queryAllFiles(context: Context): List<MediaFile> = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val seen = HashSet<String>(512)
        val result = ArrayList<MediaFile>(256)

        fun queryUri(targetUri: android.net.Uri) {
            val proj = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.DATA
            )
            runCatching {
                cr.query(
                    targetUri,
                    proj,
                    "${MediaStore.Files.FileColumns.SIZE} > 0",
                    null,
                    "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
                )?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val mimeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                    val sizeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                    val modCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    val dataCol = c.getColumnIndex(MediaStore.Files.FileColumns.DATA)

                    while (c.moveToNext()) {
                        val id = c.getLong(idCol)
                        val dataPath = if (dataCol >= 0) (c.getString(dataCol) ?: "") else ""
                        if (dataPath.contains("/private_vault/", ignoreCase = true) ||
                            dataPath.contains("/private_folder/", ignoreCase = true)) {
                            continue
                        }
                        val name = c.getString(nameCol)?.takeIf { it.isNotBlank() }
                            ?: dataPath.substringAfterLast('/').takeIf { it.isNotBlank() }
                            ?: continue
                        if (name.startsWith(".")) continue
                        val mime = (c.getString(mimeCol) ?: "").lowercase()
                        if (mime.startsWith("image/") || mime.startsWith("video/")) continue

                        val ext = name.substringAfterLast('.', "").ifBlank {
                            dataPath.substringAfterLast('.', "")
                        }.lowercase()
                        if (ext in IMAGE_OR_VIDEO_EXTS) continue

                        val size = c.getLong(sizeCol).coerceAtLeast(0L)
                        val dedupKey = "${name.lowercase()}_$size"
                        if (!seen.add(dedupKey)) continue

                        val modMs = c.getLong(modCol).coerceAtLeast(0L) * 1000L
                        val kind = classifyFileKind(ext, mime)
                        val category = classifyFileCategory(kind)
                        val contentUri = ContentUris.withAppendedId(targetUri, id).toString()

                        result.add(
                            MediaFile(
                                name = name,
                                category = category,
                                kind = kind,
                                sizeBytes = size,
                                formattedSize = formatBytes(size),
                                extension = ext,
                                downloadUrl = contentUri,
                                viewUrl = contentUri,
                                thumbUrl = "",
                                modifiedTime = modMs
                            )
                        )
                    }
                }
            }
        }

        queryUri(MediaStore.Files.getContentUri("external"))
        queryUri(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            queryUri(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
        }
        result.sortedByDescending { it.modifiedTime }
    }

    fun mergeFiles(mediaStoreFiles: List<MediaFile>, safFiles: List<MediaFile>): List<MediaFile> {
        if (safFiles.isEmpty()) return mediaStoreFiles
        val seen = HashSet<String>(mediaStoreFiles.size + safFiles.size)
        val merged = ArrayList<MediaFile>(mediaStoreFiles.size + safFiles.size)
        mediaStoreFiles.forEach {
            seen.add("${it.name.lowercase()}_${it.sizeBytes}")
            merged.add(it)
        }
        safFiles.forEach {
            if (it.kind.lowercase() !in listOf("image", "video")) {
                val key = "${it.name.lowercase()}_${it.sizeBytes}"
                if (seen.add(key)) merged.add(it)
            }
        }
        return merged.sortedByDescending { it.modifiedTime }
    }

    private fun classifyFileKind(ext: String, mime: String): String {
        return when {
            ext == "apk" || mime == "application/vnd.android.package-archive" -> "apk"
            mime.startsWith("audio/") || ext in setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus") -> "audio"
            ext in setOf("zip", "rar", "7z", "tar", "gz") || mime.contains("zip") || mime.contains("rar") -> "archive"
            ext in setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "csv") ||
                mime.startsWith("text/") || mime == "application/pdf" || mime.contains("word") || mime.contains("excel") || mime.contains("powerpoint") -> "document"
            else -> "other"
        }
    }

    private fun classifyFileCategory(kind: String): String = when (kind) {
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

    data class DeleteResult(
        val deletedImmediately: Int,
        val pendingIntent: android.app.PendingIntent?
    )

    fun deleteLocalUris(context: Context, uris: List<android.net.Uri>): DeleteResult {
        if (uris.isEmpty()) return DeleteResult(0, null)
        val cr = context.contentResolver
        var deleted = 0
        val mediaStoreUris = mutableListOf<android.net.Uri>()

        for (uri in uris) {
            val s = uri.toString()
            if (s.contains("/tree/") || uri.authority == "com.android.externalstorage.documents") {
                val ok = runCatching { android.provider.DocumentsContract.deleteDocument(cr, uri) }.getOrDefault(false)
                if (ok) deleted++
            } else if (uri.scheme == "content") {
                mediaStoreUris.add(uri)
            } else if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                if (runCatching { java.io.File(uri.path!!).delete() }.getOrDefault(false)) deleted++
            }
        }

        if (mediaStoreUris.isNotEmpty()) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val pi = android.provider.MediaStore.createDeleteRequest(cr, mediaStoreUris)
                return DeleteResult(deleted, pi)
            } else {
                for (mUri in mediaStoreUris) {
                    try {
                        if (cr.delete(mUri, null, null) > 0) deleted++
                    } catch (sec: SecurityException) {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                            sec is android.app.RecoverableSecurityException
                        ) {
                            return DeleteResult(deleted, sec.userAction.actionIntent)
                        }
                    }
                }
            }
        }
        return DeleteResult(deleted, null)
    }

    private val IMAGE_OR_VIDEO_EXTS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "heic", "bmp",
        "mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v"
    )
}
