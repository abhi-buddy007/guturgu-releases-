package com.homehub.app.feature.premium.data.repository

import com.homehub.app.core.util.Result
import com.homehub.app.feature.premium.data.billing.StubPurchaseHandler
import com.homehub.app.feature.premium.data.datasource.QuotaLocalDataSource
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState
import com.homehub.app.feature.premium.domain.repository.QuotaRepository

/**
 * [QuotaRepository] implementation backed by [QuotaLocalDataSource] and [StubPurchaseHandler].
 */
class QuotaRepositoryImpl(
    private val localDataSource: QuotaLocalDataSource,
    private val purchaseHandler: StubPurchaseHandler = StubPurchaseHandler()
) : QuotaRepository {

    override fun isPro(): Boolean {
        return localDataSource.isPro() || purchaseHandler.isProActive()
    }

    override fun getQuotaState(feature: PremiumFeature): Result<QuotaState> {
        return try {
            val used = localDataSource.getUsageCount(feature)
            Result.Success(
                QuotaState(
                    feature = feature,
                    usedToday = used,
                    dailyLimit = feature.dailyFreeLimit,
                    isPro = isPro()
                )
            )
        } catch (t: Throwable) {
            Result.Error("Failed to read quota state", t)
        }
    }

    override fun incrementUsage(feature: PremiumFeature): Result<QuotaState> {
        return try {
            val updated = localDataSource.incrementUsage(feature)
            Result.Success(
                QuotaState(
                    feature = feature,
                    usedToday = updated,
                    dailyLimit = feature.dailyFreeLimit,
                    isPro = isPro()
                )
            )
        } catch (t: Throwable) {
            Result.Error("Failed to update quota usage", t)
        }
    }

    override fun resetUsage(feature: PremiumFeature): Result<Unit> {
        return try {
            localDataSource.resetUsage(feature)
            Result.Success(Unit)
        } catch (t: Throwable) {
            Result.Error("Failed to reset quota usage", t)
        }
    }
}
