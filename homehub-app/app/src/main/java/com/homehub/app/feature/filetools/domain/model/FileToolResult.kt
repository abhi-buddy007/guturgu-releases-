package com.homehub.app.feature.filetools.domain.model

/**
 * Represents a single or multi-file output produced by an offline file tool.
 */
data class FileToolResult(
    val title: String,
    val outputFileNames: List<String>,
    val locationLabel: String,
    val totalBytes: Long
)
