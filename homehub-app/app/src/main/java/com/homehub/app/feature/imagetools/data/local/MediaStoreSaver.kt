package com.homehub.app.feature.imagetools.data.local

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import java.io.File
import java.io.FileOutputStream

/**
 * Saves processed images to `Pictures/GuturGu/` using [MediaStore] on API 29+
 * and legacy file storage (with app-scoped fallback if permission is absent) on API 23-28.
 */
class MediaStoreSaver(private val context: Context) {

    fun save(imageResult: ImageResult): Result<ImageResult> {
        val fileName = "IMG_${System.currentTimeMillis()}_${imageResult.format.name.lowercase()}.${imageResult.format.extension}"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(imageResult, fileName)
        } else {
            saveLegacy(imageResult, fileName)
        }
    }

    private fun saveViaMediaStore(imageResult: ImageResult, fileName: String): Result<ImageResult> {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, imageResult.format.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$APP_FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        var insertedUri: Uri? = null
        return try {
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return Result.Error("Failed to create MediaStore entry.")
            insertedUri = uri

            resolver.openOutputStream(uri)?.use { out ->
                out.write(imageResult.bytes)
                out.flush()
            } ?: return Result.Error("Failed to open output stream for MediaStore.")

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)

            Result.Success(
                imageResult.copy(
                    outputUriString = uri.toString(),
                    outputFileName = fileName
                )
            )
        } catch (t: Throwable) {
            insertedUri?.let { resolver.delete(it, null, null) }
            Result.Error("Failed to save image to gallery.", t)
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(imageResult: ImageResult, fileName: String): Result<ImageResult> {
        return try {
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                APP_FOLDER
            )
            val targetDir = if (publicDir.exists() || publicDir.mkdirs()) {
                publicDir
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), APP_FOLDER).apply {
                    mkdirs()
                }
            }

            val targetFile = File(targetDir, fileName)
            FileOutputStream(targetFile).use { out ->
                out.write(imageResult.bytes)
                out.flush()
            }

            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(imageResult.format.mimeType),
                null
            )

            Result.Success(
                imageResult.copy(
                    outputUriString = Uri.fromFile(targetFile).toString(),
                    outputFileName = fileName
                )
            )
        } catch (t: Throwable) {
            Result.Error("Failed to save image to storage.", t)
        }
    }

    companion object {
        private const val APP_FOLDER = "GuturGu"
    }
}
