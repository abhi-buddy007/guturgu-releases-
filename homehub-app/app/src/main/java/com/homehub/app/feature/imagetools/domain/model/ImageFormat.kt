package com.homehub.app.feature.imagetools.domain.model

/**
 * Supported output image formats for offline conversion.
 */
enum class ImageFormat(val mimeType: String, val extension: String) {
    WEBP("image/webp", "webp"),
    JPG("image/jpeg", "jpg"),
    PNG("image/png", "png")
}
