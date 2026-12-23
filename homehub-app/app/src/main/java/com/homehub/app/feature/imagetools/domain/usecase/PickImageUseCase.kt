package com.homehub.app.feature.imagetools.domain.usecase

import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.domain.ImageRepository
import com.homehub.app.feature.imagetools.domain.model.ImageSource

/**
 * Inspects a picked image URI and returns its metadata and dimensions.
 */
class PickImageUseCase(
    private val imageRepository: ImageRepository
) {
    operator fun invoke(uriString: String): Result<ImageSource> {
        if (uriString.isBlank()) {
            return Result.Error("No image selected.")
        }
        return imageRepository.inspectImage(uriString)
    }
}
