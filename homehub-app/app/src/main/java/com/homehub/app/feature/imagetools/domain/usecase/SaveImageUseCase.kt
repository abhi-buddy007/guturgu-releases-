package com.homehub.app.feature.imagetools.domain.usecase

import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.domain.ImageRepository
import com.homehub.app.feature.imagetools.domain.model.ImageResult

/**
 * Saves a processed [ImageResult] to device storage (`Pictures/GuturGu/`).
 */
class SaveImageUseCase(
    private val imageRepository: ImageRepository
) {
    operator fun invoke(imageResult: ImageResult): Result<ImageResult> {
        if (imageResult.bytes.isEmpty()) {
            return Result.Error("Processed image data is empty.")
        }
        return imageRepository.saveImage(imageResult)
    }
}
