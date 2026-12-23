package com.homehub.app

data class MediaFile(
    val name: String,
    val category: String,
    val kind: String,
    val sizeBytes: Long,
    val formattedSize: String,
    val extension: String,
    val downloadUrl: String,
    val viewUrl: String,
    val streamUrl: String = "",
    val thumbUrl: String = "",
    val resumePositionMs: Long = 0L,
    val resumeDurationMs: Long = 0L,
    val modifiedTime: Long = 0L
)
