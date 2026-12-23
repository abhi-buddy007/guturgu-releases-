package com.homehub.app.feature.premium.domain.model

/**
 * Features subject to daily free-tier usage quotas.
 *
 * @property dailyFreeLimit Maximum number of free uses per calendar day.
 */
enum class PremiumFeature(val dailyFreeLimit: Int) {
    IMAGE_CONVERT(dailyFreeLimit = 1000),
    IMAGE_RESIZE(dailyFreeLimit = 5),
    IMAGE_COMPRESS(dailyFreeLimit = 5),
    BATCH_TRANSFER(dailyFreeLimit = 3)
}
