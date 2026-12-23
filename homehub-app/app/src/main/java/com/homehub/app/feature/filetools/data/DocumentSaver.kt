package com.homehub.app.feature.filetools.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.homehub.app.core.util.Result
import java.io.File
import java.io.FileOutputStream

/**
 * Saves non-image converted outputs (PDF, TXT, CSV, ZIP) to `Documents/GuturGu/`.
 */
class DocumentSaver(private val context: Context) {

    fun saveBytes(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subFolder: String = APP_FOLDER
    ): Result<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(fileName, mimeType, bytes, subFolder)
        } else {
            saveLegacy(fileName, mimeType, bytes, subFolder)
        }
    }

    fun saveFile(
        fileName: String,
        mimeType: String,
        sourceFile: File,
        subFolder: String = APP_FOLDER
    ): Result<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = MediaStore.Files.getContentUri("external")
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$subFolder")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            var insertedUri: Uri? = null
            try {
                val uri = resolver.insert(collection, values)
                    ?: return Result.Error("Failed to create document entry.")
                insertedUri = uri
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { inp -> inp.copyTo(out) }
                    out.flush()
                } ?: return Result.Error("Failed to open document output stream.")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.Success(fileName)
            } catch (t: Throwable) {
                insertedUri?.let { resolver.delete(it, null, null) }
                Result.Error(t.message ?: "Failed to save document.", t)
            }
        } else {
            @Suppress("DEPRECATION")
            val publicDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), subFolder)
            val targetDir = if (publicDir.exists() || publicDir.mkdirs()) publicDir else File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), subFolder).apply { mkdirs() }
            val safeName = File(fileName).name
            val targetFile = File(targetDir, safeName)
            try {
                sourceFile.inputStream().use { inp ->
                    FileOutputStream(targetFile).use { out -> inp.copyTo(out) }
                }
                MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), arrayOf(mimeType), null)
                Result.Success(safeName)
            } catch (t: Throwable) {
                Result.Error(t.message ?: "Failed to save document.", t)
            }
        }
    }

    fun saveToTreeUri(
        treeUri: Uri,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): Result<String> {
        return try {
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: return Result.Error("Unable to access selected folder.")
            val safeName = File(fileName).name
            val doc = root.createFile(mimeType, safeName)
                ?: return Result.Error("Failed to create file in selected folder.")
            context.contentResolver.openOutputStream(doc.uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return Result.Error("Failed to open output stream in selected folder.")
            Result.Success(safeName)
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Failed to save to selected folder.", t)
        }
    }

    fun resolveDisplayName(uri: Uri): String {
        var name = "file_${System.currentTimeMillis()}"
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        name = cursor.getString(idx)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return name
    }

    private fun saveViaMediaStore(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subFolder: String
    ): Result<String> {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOCUMENTS}/$subFolder"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        var insertedUri: Uri? = null
        return try {
            val uri = resolver.insert(collection, values)
                ?: return Result.Error("Failed to create document entry.")
            insertedUri = uri

            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return Result.Error("Failed to open document output stream.")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)

            Result.Success(fileName)
        } catch (t: Throwable) {
            insertedUri?.let { resolver.delete(it, null, null) }
            Result.Error(t.message ?: "Failed to save document.", t)
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        subFolder: String
    ): Result<String> {
        return try {
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                subFolder
            )
            val targetDir = if (publicDir.exists() || publicDir.mkdirs()) {
                publicDir
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), subFolder).apply {
                    mkdirs()
                }
            }

            val safeName = File(fileName).name
            val targetFile = File(targetDir, safeName)
            FileOutputStream(targetFile).use { out ->
                out.write(bytes)
                out.flush()
            }

            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            Result.Success(safeName)
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Failed to save document.", t)
        }
    }

    companion object {
        const val APP_FOLDER = "GuturGu"
    }
}
