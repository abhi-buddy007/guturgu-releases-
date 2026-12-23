package com.homehub.app.feature.imagetools.domain.usecase

import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.domain.ImageRepository
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import com.homehub.app.feature.imagetools.domain.model.ResizeOption

/**
 * Processes (decodes OOM-safely, resizes, and compresses) an image offline.
 */
class ProcessImageUseCase(
    private val imageRepository: ImageRepository
) {
    operator fun invoke(
        uriString: String,
        targetFormat: ImageFormat,
        quality: Int,
        resizeOption: ResizeOption,
        customWidth: Int? = null,
        customHeight: Int? = null,
        targetMaxKb: Int? = null
    ): Result<ImageResult> {
        if (uriString.isBlank()) {
            return Result.Error("Please select an image first.")
        }
        val clampedQuality = quality.coerceIn(0, 100)
        return imageRepository.processImage(
            uriString,
            targetFormat,
            clampedQuality,
            resizeOption,
            customWidth,
            customHeight,
            targetMaxKb
        )
    }
}
