package com.homehub.app.feature.settings

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import com.homehub.app.AppMode
import com.homehub.app.IosDialogHelper
import com.homehub.app.ModeManager
import com.homehub.app.DeviceUtils
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import com.homehub.app.feature.profile.ProfileSettingsActivity

class SettingsActivity : BaseActivity() {

    companion object {
        const val EXTRA_SWITCH_MODE = "extra_switch_mode"
        const val EXTRA_RESET_GRID = "extra_reset_grid"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val handleBack: () -> Unit = {
            if (isTaskRoot) {
                com.homehub.app.ExitConfirmHelper.show(this) { finish() }
            } else {
                finish()
            }
        }
        findViewById<ImageButton>(R.id.btnSettingsBack).setOnClickListener { handleBack() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })

        val currentMode = ModeManager.getMode(this)
        val tvCurrent = findViewById<TextView>(R.id.tvCurrentModeLabel)
        tvCurrent.text = when (currentMode) {
            AppMode.GUEST -> "Current: Guest Mode (Offline)"
            AppMode.HOST -> "Current: Create Server (Wi-Fi Share)"
            AppMode.CLIENT -> "Current: Connect to Server"
        }

        val btnGuest = findViewById<Button>(R.id.btnModeGuest)
        val btnHost = findViewById<Button>(R.id.btnModeHost)
        val btnClient = findViewById<Button>(R.id.btnModeClient)

        if (com.homehub.app.DeviceUtils.isTv(this)) {
            btnGuest.visibility = android.view.View.GONE
            btnHost.visibility = android.view.View.GONE
            btnClient.requestFocus()
        }

        val activeTint = ColorStateList.valueOf(
            ModeManager.resolveThemeColor(this, R.attr.modePrimary, Color.parseColor("#7C3AED"))
        )
        val normalTint = ColorStateList.valueOf(Color.parseColor("#26282C"))
        btnGuest.backgroundTintList = if (currentMode == AppMode.GUEST) activeTint else normalTint
        btnHost.backgroundTintList = if (currentMode == AppMode.HOST) activeTint else normalTint
        btnClient.backgroundTintList = if (currentMode == AppMode.CLIENT) activeTint else normalTint

        btnGuest.setOnClickListener { returnModeSwitch(AppMode.GUEST.key) }
        btnHost.setOnClickListener { returnModeSwitch(AppMode.HOST.key) }
        btnClient.setOnClickListener { returnModeSwitch(AppMode.CLIENT.key) }

        val prefs = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
        val btnTheme = findViewById<Button>(R.id.btnSettingsTheme)
        fun updateThemeLabel(mode: Int) {
            btnTheme.text = when (mode) {
                AppCompatDelegate.MODE_NIGHT_YES -> "Theme: Dark"
                AppCompatDelegate.MODE_NIGHT_NO -> "Theme: Light"
                else -> "Theme: System Default"
            }
        }
        updateThemeLabel(prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_YES))

        btnTheme.setOnClickListener {
            val labels = arrayOf("System Default", "Dark", "Light")
            val modes = intArrayOf(
                AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                AppCompatDelegate.MODE_NIGHT_YES,
                AppCompatDelegate.MODE_NIGHT_NO
            )
            IosDialogHelper.showList(
                context = this,
                title = "Select Theme",
                items = labels
            ) { which ->
                val chosen = modes[which]
                prefs.edit().putInt("theme_mode", chosen).apply()
                AppCompatDelegate.setDefaultNightMode(chosen)
                updateThemeLabel(chosen)
            }
        }

        val btnUiLayout = findViewById<Button>(R.id.btnSettingsUiLayout)
        val isRealTvHardware = !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN) ||
            ((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
                android.content.res.Configuration.UI_MODE_TYPE_TELEVISION)
        if (isRealTvHardware) {
            btnUiLayout?.visibility = android.view.View.GONE
        }
        fun updateUiLayoutLabel(layout: String) {
            btnUiLayout?.text = when (layout) {
                com.homehub.app.DeviceUtils.UI_LAYOUT_TV -> "UI Layout: TV"
                com.homehub.app.DeviceUtils.UI_LAYOUT_PHONE -> "UI Layout: Phone"
                else -> "UI Layout: Auto"
            }
        }
        updateUiLayoutLabel(com.homehub.app.DeviceUtils.getUiLayoutMode(this))
        btnUiLayout?.setOnClickListener {
            val labels = arrayOf("Auto (Recommended)", "Phone Layout", "TV Layout")
            val values = arrayOf(
                com.homehub.app.DeviceUtils.UI_LAYOUT_AUTO,
                com.homehub.app.DeviceUtils.UI_LAYOUT_PHONE,
                com.homehub.app.DeviceUtils.UI_LAYOUT_TV
            )
            IosDialogHelper.showList(
                context = this,
                title = "UI Layout",
                items = labels,
                checkedIndex = values.indexOf(com.homehub.app.DeviceUtils.getUiLayoutMode(this))
            ) { which ->
                val chosen = values[which]
                com.homehub.app.DeviceUtils.setUiLayoutMode(this, chosen)
                updateUiLayoutLabel(chosen)
                startActivity(Intent(this, com.homehub.app.ModeSelectActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
            }
        }

        val switchTitleBelow = findViewById<androidx.appcompat.widget.SwitchCompat?>(R.id.switchPosterTitleBelow)
        switchTitleBelow?.isChecked = prefs.getBoolean("tv_poster_title_below", true)
        switchTitleBelow?.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("tv_poster_title_below", isChecked).apply()
        }

        val seekPosterSize = findViewById<android.widget.SeekBar?>(R.id.seekTvPosterSize)
        val tvPosterSizeVal = findViewById<android.widget.TextView?>(R.id.tvPosterSizeValue)
        val savedPosterSize = prefs.getInt("tv_poster_size", 7).coerceIn(1, 10)
        seekPosterSize?.progress = savedPosterSize - 1
        tvPosterSizeVal?.text = savedPosterSize.toString()
        seekPosterSize?.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val value = (progress + 1).coerceIn(1, 10)
                tvPosterSizeVal?.text = value.toString()
                if (fromUser) {
                    prefs.edit().putInt("tv_poster_size", value).apply()
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
        })

        val seekOverscan = findViewById<android.widget.SeekBar?>(R.id.seekTvOverscan)
        val tvOverscanVal = findViewById<android.widget.TextView?>(R.id.tvOverscanValue)
        val savedOverscan = DeviceUtils.getTvOverscan(this)
        seekOverscan?.progress = savedOverscan
        tvOverscanVal?.text = savedOverscan.toString()
        seekOverscan?.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val value = progress.coerceIn(0, 50)
                tvOverscanVal?.text = value.toString()
                if (fromUser) {
                    DeviceUtils.setTvOverscan(this@SettingsActivity, value)
                    DeviceUtils.applyTvOverscan(this@SettingsActivity)
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
        })

        findViewById<Button>(R.id.btnSettingsResetZoom).setOnClickListener {
            prefs.edit().putInt("gallery_grid_span_v3", 3).apply()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_RESET_GRID, true))
            Toast.makeText(this, "Gallery grid reset to 3 columns", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnSettingsProfile).setOnClickListener {
            startActivity(Intent(this, ProfileSettingsActivity::class.java))
        }

        val tvVersion = findViewById<TextView?>(R.id.tvSettingsVersion)
        val installedVersion = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "1.0"
        val channelLabel = if (installedVersion.contains("beta", ignoreCase = true)) "Beta" else "Stable"
        tvVersion?.text = "GuturGu • v$installedVersion ($channelLabel) • GPL-3.0"
        tvVersion?.setOnClickListener {
            com.homehub.app.IosDialogHelper.show(
                context = this,
                title = "Open Source License (GPL-3.0)",
                message = "Gutur Gu is open-source software licensed under the GNU General Public License v3.0 (GPL-3.0).\n\n" +
                    "• Source Code: github.com/abhi-buddy007/guturgu-releases-\n" +
                    "• AndroidX Media3 (ExoPlayer) — Apache 2.0\n" +
                    "• NextLib / FFmpeg Decoders — GPL-3.0\n" +
                    "• OkHttp, PhotoView, ZXing — Apache 2.0",
                positiveText = "Open GitHub",
                negativeText = "Close",
                onPositive = {
                    runCatching {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://github.com/abhi-buddy007/guturgu-releases-")
                            )
                        )
                    }
                }
            )
        }

        if (DeviceUtils.isTv(this)) {
            applyTvFocusRings(
                listOfNotNull(
                    findViewById(R.id.btnSettingsBack),
                    btnClient,
                    btnTheme,
                    btnUiLayout,
                    switchTitleBelow,
                    seekPosterSize,
                    seekOverscan,
                    findViewById(R.id.btnSettingsResetZoom),
                    findViewById(R.id.btnSettingsProfile)
                )
            )
            btnClient.post { btnClient.requestFocus() }
        }
    }

    private fun applyTvFocusRings(views: List<android.view.View>) {
        views.forEach { v ->
            v.isFocusable = true
            v.isFocusableInTouchMode = true
            if (v is Button) {
                v.backgroundTintList = null
            }
            v.setBackgroundResource(R.drawable.bg_tv_focus_pill)
            v.setOnFocusChangeListener { view, hasFocus ->
                view.animate().cancel()
                if (hasFocus) {
                    view.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120L).start()
                    view.alpha = 1f
                } else {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    view.alpha = 0.88f
                }
            }
        }
    }

    private fun returnModeSwitch(modeKey: String) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SWITCH_MODE, modeKey))
        finish()
    }
}
