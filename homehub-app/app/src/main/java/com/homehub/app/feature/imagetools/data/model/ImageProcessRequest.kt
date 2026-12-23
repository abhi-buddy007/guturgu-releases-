package com.homehub.app.feature.imagetools.data.model

import android.net.Uri
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ResizeOption

/**
 * Data-layer request describing an offline image conversion job.
 */
data class ImageProcessRequest(
    val sourceUri: Uri,
    val targetFormat: ImageFormat,
    val quality: Int,
    val resizeOption: ResizeOption,
    val customWidth: Int? = null,
    val customHeight: Int? = null,
    val targetMaxKb: Int? = null
)
