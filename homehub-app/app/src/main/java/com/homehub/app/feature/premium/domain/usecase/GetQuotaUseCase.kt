package com.homehub.app.feature.premium.domain.usecase

import com.homehub.app.core.util.Result
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState
import com.homehub.app.feature.premium.domain.repository.QuotaRepository

/**
 * Retrieves the current [QuotaState] for a given [PremiumFeature].
 */
class GetQuotaUseCase(
    private val quotaRepository: QuotaRepository
) {
    operator fun invoke(feature: PremiumFeature): Result<QuotaState> {
        return quotaRepository.getQuotaState(feature)
    }
}
