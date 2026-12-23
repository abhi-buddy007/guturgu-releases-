package com.homehub.app.feature.premium.domain.repository

import com.homehub.app.core.util.Result
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState

/**
 * Domain contract for reading and updating feature quota usage and Pro entitlement.
 */
interface QuotaRepository {
    fun isPro(): Boolean
    fun getQuotaState(feature: PremiumFeature): Result<QuotaState>
    fun incrementUsage(feature: PremiumFeature): Result<QuotaState>
    fun resetUsage(feature: PremiumFeature): Result<Unit>
}
