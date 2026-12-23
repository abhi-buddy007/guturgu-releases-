package com.homehub.app.feature.imagetools.domain.model

/**
 * Domain representation of a selected source image.
 */
data class ImageSource(
    val uriString: String,
    val displayName: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int
)
