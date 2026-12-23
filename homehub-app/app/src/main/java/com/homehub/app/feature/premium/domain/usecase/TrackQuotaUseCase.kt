package com.homehub.app.feature.premium.domain.usecase

import com.homehub.app.core.util.Result
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState
import com.homehub.app.feature.premium.domain.repository.QuotaRepository

/**
 * Checks availability and records a single usage of a [PremiumFeature].
 *
 * Returns [Result.Error] if the daily free quota is exhausted for non-Pro users.
 */
class TrackQuotaUseCase(
    private val quotaRepository: QuotaRepository
) {
    operator fun invoke(feature: PremiumFeature): Result<QuotaState> {
        return when (val current = quotaRepository.getQuotaState(feature)) {
            is Result.Success -> {
                if (!current.data.canUse) {
                    Result.Error("Daily free limit reached for ${feature.name}")
                } else if (current.data.isPro) {
                    current
                } else {
                    quotaRepository.incrementUsage(feature)
                }
            }
            is Result.Error -> current
            is Result.Loading -> current
        }
    }
}
