package com.homehub.app.feature.changelog

import androidx.annotation.DrawableRes

/**
 * Single feature/fix entry displayed inside [WhatsNewDialog].
 */
data class ChangelogItem(
    @DrawableRes val icon: Int,
    val title: String,
    val description: String
)
