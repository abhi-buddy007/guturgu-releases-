package com.homehub.app.feature.premium.presentation.ui

import android.content.Context
import com.homehub.app.IosDialogHelper
import com.homehub.app.feature.premium.domain.model.PremiumFeature

/**
 * Placeholder paywall dialog using [IosDialogHelper] for consistent UI styling.
 */
object PaywallDialog {

    fun show(
        context: Context,
        feature: PremiumFeature,
        onDismiss: (() -> Unit)? = null
    ) {
        IosDialogHelper.show(
            context = context,
            title = "Daily Free Limit Reached",
            message = "You have used all ${feature.dailyFreeLimit} free runs for ${feature.name.lowercase().replace('_', ' ')} today. Pro upgrades will be available in a future update.",
            positiveText = "OK",
            onPositive = onDismiss
        )
    }
}
