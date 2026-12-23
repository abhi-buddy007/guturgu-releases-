package com.homehub.app.feature.imagetools.presentation.ui

import androidx.annotation.DrawableRes

/**
 * Actions available on the File & Image Tools dashboard.
 */
enum class ToolActionType {
    COMPRESS_IMAGE,
    RESIZE_IMAGE,
    CONVERT_FORMAT,
    REMOVE_BACKGROUND,
    PHOTOS_TO_PDF,
    PDF_TO_IMAGES,
    CREATE_ZIP,
    EXTRACT_ZIP,
    CONVERT_OFFICE
}

/**
 * Grid item model for the Tool Hub dashboard.
 */
sealed class ToolDashboardItem {
    data class SectionHeader(val title: String) : ToolDashboardItem()

    data class ToolCard(
        val actionType: ToolActionType,
        val title: String,
        val subtitle: String,
        @DrawableRes val iconRes: Int,
        val tintHex: String? = null
    ) : ToolDashboardItem()
}
