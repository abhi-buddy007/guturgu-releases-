package com.homehub.app.feature.premium.presentation.viewmodel

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.homehub.app.core.ui.BaseViewModel
import com.homehub.app.core.util.Result
import com.homehub.app.feature.premium.PremiumManager
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState

/**
 * ViewModel for observing and consuming daily feature quotas via [PremiumManager].
 */
class QuotaViewModel : BaseViewModel() {

    private val _quotaState = MutableLiveData<Result<QuotaState>>()
    val quotaState: LiveData<Result<QuotaState>> = _quotaState.asLiveData()

    fun loadQuota(feature: PremiumFeature) {
        _quotaState.postLoading()
        _quotaState.postValue(PremiumManager.checkQuota(feature))
    }

    fun consumeQuota(feature: PremiumFeature) {
        _quotaState.postLoading()
        _quotaState.postValue(PremiumManager.consumeQuota(feature))
    }
}
