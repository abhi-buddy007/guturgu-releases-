package com.homehub.app.feature.imagetools.domain.model

/**
 * Domain representation of a processed (and optionally saved) image.
 */
data class ImageResult(
    val bytes: ByteArray,
    val format: ImageFormat,
    val width: Int,
    val height: Int,
    val outputUriString: String? = null,
    val outputFileName: String? = null
) {
    val sizeBytes: Long
        get() = bytes.size.toLong()
}
