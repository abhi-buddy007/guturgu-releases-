package com.homehub.app.feature.quickshare

data class QuickShareDevice(
    val alias: String,
    val version: String,
    val deviceModel: String,
    val deviceType: String,
    val fingerprint: String,
    val ip: String,
    val port: Int,
    val protocol: String = "https",
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class LocalSendFileMeta(
    val id: String,
    val fileName: String,
    val size: Long,
    val fileType: String
)

data class IncomingUploadRequest(
    val sessionId: String,
    val senderAlias: String,
    val senderModel: String,
    val files: List<LocalSendFileMeta>,
    val onDecision: (accepted: Boolean) -> Unit
)

data class QuickShareTransferProgress(
    val active: Boolean = false,
    val isSending: Boolean = true,
    val peerName: String = "",
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val currentFileName: String = "",
    val statusText: String = "",
    val speedBytesPerSec: Long = 0L,
    val completed: Boolean = false,
    val error: String? = null
)
