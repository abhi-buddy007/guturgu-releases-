package com.homehub.app.feature.changelog

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.homehub.app.R

/**
 * Tracks `LAST_SEEN_VERSION_CODE` in [SharedPreferences] and displays [WhatsNewDialog]
 * once when an existing user updates to a newer version.
 */
object ChangelogManager {

    private const val PREFS_NAME = "homehub_changelog_prefs"
    private const val KEY_LAST_SEEN_VERSION_CODE = "LAST_SEEN_VERSION_CODE"

    fun checkAndShowIfUpdated(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return

        val (versionName, currentVersionCode) = readVersionInfo(activity)
        if (currentVersionCode <= 0L) return

        val prefs = activity.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSeenVersionCode = prefs.getLong(KEY_LAST_SEEN_VERSION_CODE, 0L)

        // Check if this is truly a fresh install vs an upgrade from an older version (pre-v1.0.56)
        val appPrefs = activity.applicationContext.getSharedPreferences("homehub_prefs", Context.MODE_PRIVATE)
        val isExistingUser = appPrefs.getBoolean("onboarding_done", false) || appPrefs.all.isNotEmpty()

        if (lastSeenVersionCode == 0L && !isExistingUser) {
            prefs.edit().putLong(KEY_LAST_SEEN_VERSION_CODE, currentVersionCode).apply()
            return
        }

        if (currentVersionCode > lastSeenVersionCode) {
            activity.window.decorView.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    WhatsNewDialog.show(
                        activity = activity,
                        versionName = versionName,
                        items = currentReleaseItems()
                    ) {
                        prefs.edit().putLong(KEY_LAST_SEEN_VERSION_CODE, currentVersionCode).apply()
                    }
                }
            }
        }
    }

    private fun currentReleaseItems(): List<ChangelogItem> = listOf(
        ChangelogItem(
            icon = R.drawable.ic_media_gallery,
            title = "Faster Photo Viewer & Image Editor",
            description = "Fixed photo loading & black screen issues, added native Crop, Adjust, Filters, Mark-up, and Vignette/Frames."
        ),
        ChangelogItem(
            icon = R.drawable.ic_shield_lock,
            title = "Dedicated Private Space",
            description = "PIN-protected hidden folder (.nomedia), instant thumbnails, move from gallery, and export back anytime."
        ),
        ChangelogItem(
            icon = R.drawable.ic_lock,
            title = "Upgraded Private Vault & Uninstall-Safe Backup",
            description = "Media thumbnail grid, Remove Original after hiding, Restore to Phone, and Link Vault Folder so encrypted files survive uninstall."
        ),
        ChangelogItem(
            icon = R.drawable.ic_apple_server,
            title = "3-Mode Welcome, Separate Folders & Smaller APK",
            description = "Create Server, Connect to Server, and Guest Mode with independent folders, save confirmations, and compact 50 MB size."
        )
    )

    @Suppress("DEPRECATION")
    private fun readVersionInfo(context: Context): Pair<String, Long> {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val code = PackageInfoCompat.getLongVersionCode(info)
            (info.versionName ?: "1.0") to code
        } catch (_: Throwable) {
            "1.0" to 0L
        }
    }
}
