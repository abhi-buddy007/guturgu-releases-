package com.homehub.app.feature.imagetools.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.data.local.MediaStoreSaver
import com.homehub.app.feature.imagetools.data.model.ImageProcessRequest
import com.homehub.app.feature.imagetools.domain.ImageRepository
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import com.homehub.app.feature.imagetools.domain.model.ImageSource
import com.homehub.app.feature.imagetools.domain.model.ResizeOption

/**
 * [ImageRepository] implementation backed by [ImageProcessorImpl] and [MediaStoreSaver].
 */
class ImageRepositoryImpl(
    private val context: Context,
    private val processor: ImageProcessorImpl = ImageProcessorImpl(context),
    private val mediaStoreSaver: MediaStoreSaver = MediaStoreSaver(context)
) : ImageRepository {

    override fun inspectImage(uriString: String): Result<ImageSource> {
        return try {
            val uri = Uri.parse(uriString)
            val bounds = processor.decodeBounds(uri)
                ?: return Result.Error("Unable to open selected image.")

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return Result.Error("Selected file is not a valid image.")
            }

            var displayName = "selected_image"
            var sizeBytes = 0L
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }

            Result.Success(
                ImageSource(
                    uriString = uriString,
                    displayName = displayName,
                    sizeBytes = sizeBytes,
                    width = bounds.outWidth,
                    height = bounds.outHeight
                )
            )
        } catch (t: Throwable) {
            Result.Error("Failed to inspect selected image.", t)
        }
    }

    override fun processImage(
        uriString: String,
        targetFormat: ImageFormat,
        quality: Int,
        resizeOption: ResizeOption,
        customWidth: Int?,
        customHeight: Int?,
        targetMaxKb: Int?
    ): Result<ImageResult> {
        val request = ImageProcessRequest(
            sourceUri = Uri.parse(uriString),
            targetFormat = targetFormat,
            quality = quality,
            resizeOption = resizeOption,
            customWidth = customWidth,
            customHeight = customHeight,
            targetMaxKb = targetMaxKb
        )
        return processor.process(request)
    }

    override fun saveImage(imageResult: ImageResult): Result<ImageResult> {
        return mediaStoreSaver.save(imageResult)
    }
}
