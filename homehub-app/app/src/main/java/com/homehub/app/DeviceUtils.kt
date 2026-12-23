package com.homehub.app

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * DeviceUtils — single helper used across all Activities to detect TV / non-touch devices.
 * Avoids duplicating this check in 4+ files.
 */
object DeviceUtils {

    const val PREF_UI_LAYOUT = "ui_layout_mode"
    const val UI_LAYOUT_AUTO = "auto"
    const val UI_LAYOUT_PHONE = "phone"
    const val UI_LAYOUT_TV = "tv"
    const val PREF_TV_OVERSCAN = "tv_overscan_level"

    fun getTvOverscan(context: Context): Int {
        val prefs = context.getSharedPreferences("homehub_prefs", Context.MODE_PRIVATE)
        return prefs.getInt(PREF_TV_OVERSCAN, 0).coerceIn(0, 50)
    }

    fun setTvOverscan(context: Context, level: Int) {
        val prefs = context.getSharedPreferences("homehub_prefs", Context.MODE_PRIVATE)
        prefs.edit().putInt(PREF_TV_OVERSCAN, level.coerceIn(0, 50)).apply()
    }

    /**
     * Applies TV Overscan safe-area bounds padding to the Activity root content view.
     */
    fun applyTvOverscan(activity: android.app.Activity) {
        val content = activity.findViewById<android.view.View>(android.R.id.content) ?: return
        val level = if (isTv(activity)) getTvOverscan(activity) else 0
        val density = activity.resources.displayMetrics.density
        val padH = (level * 1.4f * density).toInt()
        val padV = (level * 1.0f * density).toInt()
        content.setPadding(padH, padV, padH, padV)
    }

    fun getUiLayoutMode(context: Context): String {
        val prefs = context.getSharedPreferences("homehub_prefs", Context.MODE_PRIVATE)
        return prefs.getString(PREF_UI_LAYOUT, UI_LAYOUT_AUTO) ?: UI_LAYOUT_AUTO
    }

    fun setUiLayoutMode(context: Context, mode: String) {
        val prefs = context.getSharedPreferences("homehub_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString(PREF_UI_LAYOUT, mode).apply()
    }

    /**
     * Returns true if the device is an Android TV or any non-touchscreen large-screen device
     * (Fire TV, Android TV Box, etc.), honoring any manual UI Layout override in Settings.
     */
    fun isTv(context: Context): Boolean {
        return when (getUiLayoutMode(context)) {
            UI_LAYOUT_TV -> true
            UI_LAYOUT_PHONE -> false
            else -> {
                val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
                if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return true
                if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return true
                !context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
            }
        }
    }

    /**
     * Automatically adapts any Activity to Android 15+ edge-to-edge, notch/cutout,
     * status bar, and 3-button / gesture navigation bar insets.
     */
    fun applySystemBarInsets(activity: android.app.Activity) {
        val content = activity.findViewById<android.view.View>(android.R.id.content) ?: return
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val level = if (isTv(activity)) getTvOverscan(activity) else 0
            val density = activity.resources.displayMetrics.density
            val padH = (level * 1.4f * density).toInt()
            val padV = (level * 1.0f * density).toInt()
            v.setPadding(bars.left + padH, bars.top + padV, bars.right + padH, bars.bottom + padV)
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(content)
    }

    @Volatile
    private var warned24GhzThisSession = false

    @Suppress("DEPRECATION")
    fun getWifiFrequencyMhz(context: Context): Int {
        return runCatching {
            val appCtx = context.applicationContext
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return -1
            val active = cm.activeNetwork ?: return -1
            val caps = cm.getNetworkCapabilities(active) ?: return -1
            if (!caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) return -1

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val info = caps.transportInfo as? android.net.wifi.WifiInfo
                if (info != null && info.frequency > 0) return info.frequency
            }
            val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            wm?.connectionInfo?.frequency ?: -1
        }.getOrDefault(-1)
    }

    fun isOn24GhzWifi(context: Context): Boolean {
        val freq = getWifiFrequencyMhz(context)
        return freq in 2400..2500
    }

    fun warnIf24GhzWifiOnce(activity: android.app.Activity) {
        if (warned24GhzThisSession || activity.isFinishing || activity.isDestroyed) return
        if (!isOn24GhzWifi(activity)) return
        warned24GhzThisSession = true
        IosDialogHelper.show(
            context = activity,
            title = "2.4 GHz Wi-Fi Detected",
            message = "You are currently connected to 2.4 GHz Wi-Fi. Video streaming, download, and upload speeds may be slow.\n\nFor fast and smooth streaming & transfers, please switch to a 5 GHz Wi-Fi network.",
            positiveText = "Wi-Fi Settings",
            negativeText = "Continue",
            onPositive = {
                runCatching {
                    activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
                }
            }
        )
    }
}
