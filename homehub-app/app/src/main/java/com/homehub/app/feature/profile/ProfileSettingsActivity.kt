package com.homehub.app.feature.profile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import com.homehub.app.ClientActivity
import com.homehub.app.ClientSessionManager
import com.homehub.app.IosDialogHelper
import com.homehub.app.PhoneServerService
import com.homehub.app.ProfilesActivity
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import com.homehub.app.feature.imagetools.presentation.ImageToolsActivity
import com.homehub.app.feature.shortcuts.FeaturePlaceholderActivity

/**
 * Profile & Settings screen with quick 3x3 utility grid, persistent preferences,
 * and clean links to Private Folder, Image Tools, Server Profiles, and Updates.
 */
class ProfileSettingsActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile_settings)
        setupUi()
    }

    override fun setupUi() {
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        val tvProfileName = findViewById<TextView>(R.id.tvProfileName)
        val tvProfileStatus = findViewById<TextView>(R.id.tvProfileStatus)
        val ivProfileAvatar = findViewById<ImageView>(R.id.ivProfileAvatar)

        tvProfileName.text = if (PhoneServerService.isRunning) "Share Mode Active" else "Gutur Gu"
        tvProfileStatus.text = intent.getStringExtra(EXTRA_STATUS_TEXT)
            ?: if (PhoneServerService.isRunning) "Hosting on local Wi-Fi / Hotspot" else "Offline & Local Cloud"

        val prefs = getSharedPreferences("homehub_prefs", Context.MODE_PRIVATE)
        val profilePicUri = prefs.getString("profile_pic_uri", null)
        if (!profilePicUri.isNullOrBlank()) {
            runCatching { ivProfileAvatar.setImageURI(android.net.Uri.parse(profilePicUri)) }
        }

        findViewById<View>(R.id.cardProfileHeader).setOnClickListener {
            startActivity(Intent(this, com.homehub.app.ProfileSetupActivity::class.java))
        }

        // 3x3 Grid Actions
        findViewById<View>(R.id.gridDownloads).setOnClickListener {
            returnActionToMain(ACTION_OPEN_TRANSFERS)
        }
        findViewById<View>(R.id.gridFileTransfer).setOnClickListener {
            returnActionToMain(ACTION_OPEN_SERVER_CONFIG)
        }
        findViewById<View>(R.id.gridPrivateFolder).setOnClickListener {
            returnActionToMain(ACTION_OPEN_PRIVATE)
        }
        findViewById<View>(R.id.gridTransferHistory).setOnClickListener {
            returnActionToMain(ACTION_OPEN_TRANSFER_LOG)
        }
        findViewById<View>(R.id.gridImageTools).setOnClickListener {
            startActivity(Intent(this, ImageToolsActivity::class.java))
        }
        findViewById<View>(R.id.gridLocalNetwork).setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }
        findViewById<View>(R.id.gridMusicPlayer).setOnClickListener {
            startActivity(
                FeaturePlaceholderActivity.createIntent(
                    context = this,
                    title = "Music Player",
                    iconRes = R.drawable.ic_audio,
                    subtitle = "Offline music player and playlists are coming soon."
                )
            )
        }
        findViewById<View>(R.id.gridQrConnect).setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }
        findViewById<View>(R.id.gridCheckUpdates).visibility = View.GONE
        findViewById<View>(R.id.rowPlayProtectSettings)?.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.gms"))
            intent.putExtra("PlayProtect", true)
            runCatching { startActivity(intent) }.onFailure {
                android.widget.Toast.makeText(this, "Open Google Play Store > Profile > Play Protect > Settings", android.widget.Toast.LENGTH_LONG).show()
            }
        }

        // Highlight card
        findViewById<View>(R.id.cardHighlightTools).setOnClickListener {
            startActivity(Intent(this, ImageToolsActivity::class.java))
        }

        // Make Videos Default switch (persisted in SharedPreferences)
        val switchVideosDefault = findViewById<SwitchCompat>(R.id.switchMakeVideosDefault)
        switchVideosDefault.isChecked = prefs.getBoolean(KEY_MAKE_VIDEOS_DEFAULT, false)
        switchVideosDefault.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(KEY_MAKE_VIDEOS_DEFAULT, isChecked).apply()
        }

        // App Theme picker
        findViewById<View>(R.id.rowAppTheme).setOnClickListener {
            val themes = arrayOf("Follow System", "Light Mode", "Dark Mode")
            val currentMode = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_YES)
            val checkedIndex = when (currentMode) {
                AppCompatDelegate.MODE_NIGHT_NO -> 1
                AppCompatDelegate.MODE_NIGHT_YES -> 2
                else -> 0
            }
            IosDialogHelper.showList(
                context = this,
                title = "App Theme",
                items = themes,
                checkedIndex = checkedIndex
            ) { which ->
                val nextMode = when (which) {
                    1 -> AppCompatDelegate.MODE_NIGHT_NO
                    2 -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
                prefs.edit().putInt("theme_mode", nextMode).apply()
                AppCompatDelegate.setDefaultNightMode(nextMode)
            }
        }

        // Server Settings & Host Config
        findViewById<View>(R.id.rowServerSettings).setOnClickListener {
            returnActionToMain(ACTION_OPEN_SERVER_CONFIG)
        }

        // Manage Server Profiles
        findViewById<View>(R.id.cardManageAccount).setOnClickListener {
            startActivity(Intent(this, ProfilesActivity::class.java))
        }

        // Legal & Privacy
        findViewById<View>(R.id.rowLegal).setOnClickListener {
            IosDialogHelper.show(
                context = this,
                title = "Legal & Privacy",
                message = "Gutur Gu turns one device into a local server over Wi-Fi or Hotspot so other devices can easily view and stream its videos, photos, and files without using internet data. Nothing is ever uploaded to external servers."
            )
        }

        // Help & App Info
        findViewById<View>(R.id.rowHelp).setOnClickListener {
            val versionName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName
            }.getOrNull() ?: "1.0"
            IosDialogHelper.show(
                context = this,
                title = "Gutur Gu v$versionName",
                message = "Host Mode shares your selected folder on local Wi-Fi/Hotspot.\nClient Mode scans QR or connects by PIN.\nPrivate Vault encrypts files locally using Android Keystore AES-256-GCM."
            )
        }

        // Disconnect row (only when connected as Client)
        val rowDisconnect = findViewById<View>(R.id.rowDisconnect)
        if (ClientSessionManager.isConnected && !PhoneServerService.isRunning) {
            rowDisconnect.visibility = View.VISIBLE
            rowDisconnect.setOnClickListener {
                returnActionToMain(ACTION_DISCONNECT)
            }
        }
    }

    private fun returnActionToMain(action: String) {
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(EXTRA_RESULT_ACTION, action)
        )
        finish()
    }

    companion object {
        const val KEY_MAKE_VIDEOS_DEFAULT = "make_videos_default"
        const val EXTRA_STATUS_TEXT = "extra_status_text"
        const val EXTRA_RESULT_ACTION = "extra_result_action"
        const val ACTION_OPEN_TRANSFERS = "open_transfers"
        const val ACTION_OPEN_TRANSFER_LOG = "open_transfer_log"
        const val ACTION_OPEN_SERVER_CONFIG = "open_server_config"
        const val ACTION_CHANGE_AVATAR = "change_avatar"
        const val ACTION_OPEN_PRIVATE = "open_private"
        const val ACTION_DISCONNECT = "disconnect"
    }
}
