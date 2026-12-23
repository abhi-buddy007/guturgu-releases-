package com.homehub.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.TypedValue

enum class AppMode(val key: String) {
    GUEST("GUEST"),
    HOST("HOST"),
    CLIENT("CLIENT");

    companion object {
        fun fromKey(raw: String?): AppMode {
            return entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: GUEST
        }
    }
}

/**
 * Central mode manager strictly separating Guest (Local), Host (SAF Server), and Client (Remote HTTP).
 */
object ModeManager {
    private const val PREFS_NAME = "homehub_prefs"
    private const val KEY_APP_MODE = "app_mode"

    fun hasSavedMode(context: Context): Boolean {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_MODE, null)
        return !raw.isNullOrBlank()
    }

    fun getMode(context: Context): AppMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_MODE, null)
        return AppMode.fromKey(raw)
    }

    fun setMode(context: Context, mode: AppMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_MODE, mode.key)
            .apply()
    }

    fun getThemeResId(mode: AppMode): Int = when (mode) {
        AppMode.GUEST -> R.style.Theme_HomeHub_Guest
        AppMode.HOST -> R.style.Theme_HomeHub_Host
        AppMode.CLIENT -> R.style.Theme_HomeHub_Client
    }

    fun applyModeTheme(activity: Activity, overrideMode: AppMode? = null) {
        val mode = overrideMode ?: getMode(activity)
        activity.setTheme(getThemeResId(mode))
    }

    fun resolveThemeColor(context: Context, attrRes: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) tv.data else fallback
    }

    fun stopAllNetworking(context: Context) {
        if (PhoneServerService.isRunning) {
            context.startService(Intent(context, PhoneServerService::class.java).apply {
                action = PhoneServerService.ACTION_STOP
            })
        }
        context.stopService(Intent(context, ClientKeepAliveService::class.java))
        if (ClientSessionManager.isConnected) {
            ClientSessionManager.clear(context)
        }
    }
}
