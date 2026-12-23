package com.homehub.app.feature.premium.data.datasource

import android.content.Context
import android.content.SharedPreferences
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local [SharedPreferences]-backed data source for daily feature quota counters.
 */
class QuotaLocalDataSource(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPro(): Boolean = prefs.getBoolean(KEY_IS_PRO, false)

    fun setPro(isPro: Boolean) {
        prefs.edit().putBoolean(KEY_IS_PRO, isPro).apply()
    }

    fun getUsageCount(feature: PremiumFeature, date: Date = Date()): Int {
        return prefs.getInt(buildQuotaKey(feature, date), 0)
    }

    fun incrementUsage(feature: PremiumFeature, date: Date = Date()): Int {
        val key = buildQuotaKey(feature, date)
        val updated = prefs.getInt(key, 0) + 1
        prefs.edit().putInt(key, updated).apply()
        return updated
    }

    fun resetUsage(feature: PremiumFeature, date: Date = Date()) {
        prefs.edit().remove(buildQuotaKey(feature, date)).apply()
    }

    private fun buildQuotaKey(feature: PremiumFeature, date: Date): String {
        val dateStr = SimpleDateFormat(DATE_PATTERN, Locale.US).format(date)
        return "quota_${feature.name}_$dateStr"
    }

    companion object {
        private const val PREFS_NAME = "homehub_premium_prefs"
        private const val KEY_IS_PRO = "premium_is_pro"
        private const val DATE_PATTERN = "yyyy-MM-dd"
    }
}
