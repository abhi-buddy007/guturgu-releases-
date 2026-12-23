package com.homehub.app.feature.imagetools.domain.model

/**
 * Target maximum dimension presets for aspect-preserving image resizing.
 */
enum class ResizeOption(val maxDimension: Int?) {
    ORIGINAL(null),
    SMALL(720),
    MEDIUM(1080),
    LARGE(1920)
}
