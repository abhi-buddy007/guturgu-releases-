package com.homehub.app.feature.premium.domain.model

/**
 * Represents the current quota status for a [PremiumFeature].
 */
data class QuotaState(
    val feature: PremiumFeature,
    val usedToday: Int,
    val dailyLimit: Int,
    val isPro: Boolean
) {
    val remainingToday: Int
        get() = if (isPro) Int.MAX_VALUE else (dailyLimit - usedToday).coerceAtLeast(0)

    val canUse: Boolean
        get() = isPro || usedToday < dailyLimit
}
