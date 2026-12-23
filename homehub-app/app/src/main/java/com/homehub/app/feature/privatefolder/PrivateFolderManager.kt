package com.homehub.app.feature.privatefolder

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.homehub.app.MediaFile
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.DecimalFormat

/**
 * Simple, fast Hidden Folder manager:
 * - Stores raw files inside `context.filesDir/private_vault/` with `.nomedia`
 *   so Android MediaStore ignores them in Gallery & normal Files tabs.
 * - No file encryption overhead -> instant thumbnail decoding and instant playback.
 */
object PrivateFolderManager {

    private const val FOLDER_NAME = "private_vault"
    private const val PREFS_NAME = "guturgu_private_space_prefs"
    private const val KEY_PIN_HASH = "private_pin_sha256"

    private fun getPrivateDir(context: Context): File {
        val dir = File(context.filesDir, FOLDER_NAME)
        if (!dir.exists()) dir.mkdirs()
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) runCatching { nomedia.createNewFile() }
        return dir
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isPinSet(context: Context): Boolean {
        return !getPrefs(context).getString(KEY_PIN_HASH, null).isNullOrBlank()
    }

    fun setPin(context: Context, pin: String) {
        getPrefs(context)
            .edit()
            .putString(KEY_PIN_HASH, sha256(pin.trim()))
            .apply()
    }

    fun clearPin(context: Context) {
        getPrefs(context)
            .edit()
            .remove(KEY_PIN_HASH)
            .apply()
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val stored = getPrefs(context).getString(KEY_PIN_HASH, null) ?: return false
        return stored == sha256(pin.trim())
    }

    fun listMediaFiles(context: Context): List<MediaFile> {
        val dir = getPrivateDir(context)
        val files = dir.listFiles()?.filter {
            it.isFile && !it.name.startsWith(".") && !it.name.endsWith(".enc")
        } ?: emptyList()

        return files.sortedByDescending { it.lastModified() }.map { file ->
            val ext = file.extension.lowercase()
            val kind = classifyKind(ext)
            val fileUri = Uri.fromFile(file).toString()
            MediaFile(
                name = file.name,
                sizeBytes = file.length(),
                formattedSize = formatSize(file.length()),
                kind = kind,
                extension = ext.ifBlank { "FILE" },
                viewUrl = fileUri,
                downloadUrl = fileUri,
                streamUrl = fileUri,
                thumbUrl = fileUri,
                category = "Private",
                modifiedTime = file.lastModified()
            )
        }
    }

    fun copyUriToPrivate(context: Context, uri: Uri): File? {
        val dir = getPrivateDir(context)
        val rawName = resolveDisplayName(context, uri)
        val expectedSize = resolveFileSize(context, uri)
        val safeBase = File(rawName).name.ifBlank { "file_${System.currentTimeMillis()}" }
        var target = File(dir, safeBase)
        if (target.exists()) {
            val dot = safeBase.lastIndexOf('.')
            val prefix = if (dot > 0) safeBase.substring(0, dot) else safeBase
            val suffix = if (dot > 0) safeBase.substring(dot) else ""
            target = File(dir, "${prefix}_${System.currentTimeMillis()}$suffix")
        }

        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                BufferedOutputStream(FileOutputStream(target), 64 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            } ?: return null
            val verified = target.exists() && target.length() > 0L && (expectedSize <= 0L || target.length() == expectedSize)
            if (!verified) {
                target.delete()
                return null
            }
            target
        } catch (_: Throwable) {
            target.delete()
            null
        }
    }

    sealed class DeleteResult {
        object Deleted : DeleteResult()
        data class NeedsOsConfirm(val mediaUri: Uri) : DeleteResult()
        object NotDeleted : DeleteResult()
    }

    /**
     * Attempts to delete [uri] immediately after verified copy.
     * Falls back to resolving the underlying MediaStore URI for `MediaStore.createDeleteRequest` (Android 11+).
     */
    fun tryDeleteSourceUri(context: Context, uri: Uri): DeleteResult {
        val cr = context.contentResolver
        try {
            if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                if (runCatching { android.provider.DocumentsContract.deleteDocument(cr, uri) }.getOrDefault(false)) {
                    return DeleteResult.Deleted
                }
            }
        } catch (_: Throwable) { }

        try {
            if (cr.delete(uri, null, null) > 0) {
                return DeleteResult.Deleted
            }
        } catch (_: SecurityException) {
            // Fall through to MediaStore.createDeleteRequest resolution
        } catch (_: Throwable) { }

        val mediaUri = resolveMediaStoreUri(context, uri)
        return if (mediaUri != null) {
            DeleteResult.NeedsOsConfirm(mediaUri)
        } else {
            DeleteResult.NotDeleted
        }
    }

    private fun resolveMediaStoreUri(context: Context, uri: Uri): Uri? {
        if (uri.authority == MediaStore.AUTHORITY && uri.path?.contains("/picker") != true) {
            return uri
        }
        if (uri.authority == "com.android.providers.media.documents" &&
            android.provider.DocumentsContract.isDocumentUri(context, uri)
        ) {
            val docId = runCatching { android.provider.DocumentsContract.getDocumentId(uri) }.getOrNull()
            if (docId != null) {
                val parts = docId.split(":")
                if (parts.size == 2) {
                    val id = parts[1].toLongOrNull()
                    val base = when (parts[0]) {
                        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> null
                    }
                    if (base != null && id != null) {
                        return android.content.ContentUris.withAppendedId(base, id)
                    }
                }
            }
        }
        // Fallback: lookup by DISPLAY_NAME + SIZE in MediaStore (handles Photo Picker & OEM Gallery URIs)
        val name = resolveDisplayName(context, uri)
        val size = resolveFileSize(context, uri)
        if (name.isNotBlank() && size > 0L) {
            val queries = listOf(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            )
            for (collection in queries) {
                runCatching {
                    context.contentResolver.query(
                        collection,
                        arrayOf(MediaStore.MediaColumns._ID),
                        "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.SIZE}=?",
                        arrayOf(name, size.toString()),
                        null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            val id = c.getLong(0)
                            return android.content.ContentUris.withAppendedId(collection, id)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun resolveFileSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).takeIf { f -> f.exists() }?.length() } ?: -1L
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else -1L
                } else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    fun exportToPublicGallery(context: Context, fileUrlOrPath: String): Boolean {
        val srcFile = resolveLocalFile(fileUrlOrPath) ?: return false
        if (!srcFile.exists()) return false
        val ext = srcFile.extension.lowercase()
        val mime = when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
        val (collection, relPath) = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to (Environment.DIRECTORY_PICTURES + "/GuturGu")
            mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to (Environment.DIRECTORY_MOVIES + "/GuturGu")
            mime.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to (Environment.DIRECTORY_MUSIC + "/GuturGu")
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to (Environment.DIRECTORY_DOWNLOADS + "/GuturGu")
            else -> MediaStore.Files.getContentUri("external") to (Environment.DIRECTORY_DOWNLOADS + "/GuturGu")
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, srcFile.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val destUri = resolver.insert(collection, values) ?: return false
        return try {
            val out = resolver.openOutputStream(destUri)
            if (out == null) {
                runCatching { resolver.delete(destUri, null, null) }
                return false
            }
            out.use { stream ->
                FileInputStream(srcFile).use { input ->
                    input.copyTo(stream, bufferSize = 64 * 1024)
                    stream.flush()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            }
            srcFile.delete()
            true
        } catch (_: Throwable) {
            runCatching { resolver.delete(destUri, null, null) }
            false
        }
    }

    fun deletePrivateFile(fileUrlOrName: String): Boolean {
        return runCatching {
            val file = resolveLocalFile(fileUrlOrName) ?: return false
            file.exists() && file.delete()
        }.getOrDefault(false)
    }

    fun resolveLocalFile(fileUrlOrName: String): File? {
        return if (fileUrlOrName.startsWith("file://")) {
            File(Uri.parse(fileUrlOrName).path ?: return null)
        } else {
            File(fileUrlOrName)
        }
    }

    private fun classifyKind(ext: String): String {
        return when (ext) {
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif" -> "image"
            "mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp" -> "video"
            "mp3", "wav", "aac", "flac", "ogg", "m4a" -> "audio"
            else -> "file"
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file") {
            val fileName = uri.path?.let { File(it).name }.orEmpty()
            if (fileName.isNotBlank()) return fileName
        }
        var name = ""
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) name = c.getString(idx).orEmpty()
                }
            }
        }
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        }
        return name.ifBlank { "private_${System.currentTimeMillis()}" }
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val idx = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
        val value = bytes / Math.pow(1024.0, idx.toDouble())
        return "${DecimalFormat("#.##").format(value)} ${units[idx]}"
    }
}
