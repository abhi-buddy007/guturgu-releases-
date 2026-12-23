package com.homehub.app.feature.premium.data.billing

import com.homehub.app.core.util.Result

/**
 * Placeholder purchase handler for future Play Billing integration.
 *
 * Keeps the app free-now without pulling in billing library dependencies.
 */
class StubPurchaseHandler {

    fun isProActive(): Boolean = false

    fun startPurchaseFlow(onResult: (Result<Boolean>) -> Unit) {
        onResult(Result.Error("Pro upgrade is not enabled yet."))
    }

    fun restorePurchases(onResult: (Result<Boolean>) -> Unit) {
        onResult(Result.Success(false))
    }
}
