package com.homehub.app.feature.premium

import android.content.Context
import com.homehub.app.core.util.Result
import com.homehub.app.feature.premium.data.datasource.QuotaLocalDataSource
import com.homehub.app.feature.premium.data.repository.QuotaRepositoryImpl
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState
import com.homehub.app.feature.premium.domain.repository.QuotaRepository
import com.homehub.app.feature.premium.domain.usecase.GetQuotaUseCase
import com.homehub.app.feature.premium.domain.usecase.TrackQuotaUseCase

/**
 * Public facade for all premium entitlement and quota checks.
 *
 * Callers outside `feature.premium` should interact only through this facade,
 * never directly with repositories or data sources.
 */
object PremiumManager {

    @Volatile
    private var repository: QuotaRepository = DefaultStubQuotaRepository

    @Volatile
    private var initializedWithContext: Boolean = false

    /**
     * Initializes [PremiumManager] with a concrete [QuotaRepository] implementation.
     */
    fun initialize(quotaRepository: QuotaRepository) {
        repository = quotaRepository
        initializedWithContext = true
    }

    /**
     * Ensures [PremiumManager] is backed by persistent [SharedPreferences] storage.
     */
    fun ensureInitialized(context: Context) {
        if (!initializedWithContext) {
            synchronized(this) {
                if (!initializedWithContext) {
                    repository = QuotaRepositoryImpl(QuotaLocalDataSource(context.applicationContext))
                    initializedWithContext = true
                }
            }
        }
    }

    fun isPro(): Boolean = repository.isPro()

    fun canUse(feature: PremiumFeature): Boolean {
        return when (val result = checkQuota(feature)) {
            is Result.Success -> result.data.canUse
            else -> true
        }
    }

    fun track(feature: PremiumFeature): Result<QuotaState> = consumeQuota(feature)

    fun checkQuota(feature: PremiumFeature): Result<QuotaState> {
        return GetQuotaUseCase(repository).invoke(feature)
    }

    fun consumeQuota(feature: PremiumFeature): Result<QuotaState> {
        return TrackQuotaUseCase(repository).invoke(feature)
    }

    /**
     * Safe fallback used before a persistent repository is wired in.
     */
    private object DefaultStubQuotaRepository : QuotaRepository {
        override fun isPro(): Boolean = false

        override fun getQuotaState(feature: PremiumFeature): Result<QuotaState> {
            return Result.Success(
                QuotaState(
                    feature = feature,
                    usedToday = 0,
                    dailyLimit = feature.dailyFreeLimit,
                    isPro = false
                )
            )
        }

        override fun incrementUsage(feature: PremiumFeature): Result<QuotaState> {
            return getQuotaState(feature)
        }

        override fun resetUsage(feature: PremiumFeature): Result<Unit> = Result.Success(Unit)
    }
}
