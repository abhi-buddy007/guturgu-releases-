package com.homehub.app.feature.imagetools.domain

import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import com.homehub.app.feature.imagetools.domain.model.ImageSource
import com.homehub.app.feature.imagetools.domain.model.ResizeOption

/**
 * Domain contract for reading, processing, and saving images offline.
 */
interface ImageRepository {
    fun inspectImage(uriString: String): Result<ImageSource>

    fun processImage(
        uriString: String,
        targetFormat: ImageFormat,
        quality: Int,
        resizeOption: ResizeOption,
        customWidth: Int? = null,
        customHeight: Int? = null,
        targetMaxKb: Int? = null
    ): Result<ImageResult>

    fun saveImage(imageResult: ImageResult): Result<ImageResult>
}
