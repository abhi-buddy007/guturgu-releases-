package com.homehub.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat

class ModeSelectActivity : AppCompatActivity() {

    companion object {
        const val KEY_APP_MODE = "app_mode"
        const val MODE_HOST = "HOST"
        const val MODE_CLIENT = "CLIENT"
        const val MODE_GUEST = "GUEST"
    }

    private var pendingAction: (() -> Unit)? = null

    private val networkPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        pendingAction?.invoke()
        pendingAction = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
        val savedTheme = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_YES)
        AppCompatDelegate.setDefaultNightMode(savedTheme)
        super.onCreate(savedInstanceState)

        // If PhoneServerService is already running on this phone, jump straight to Host dashboard
        if (PhoneServerService.isRunning) {
            ModeManager.setMode(this, AppMode.HOST)
            openHostMode()
            return
        }

        // If client session was saved, auto-restore and jump straight to Client dashboard
        if (ClientSessionManager.restoreFromPrefs(this)) {
            ModeManager.setMode(this, AppMode.CLIENT)
            try {
                val svcIntent = Intent(this, ClientKeepAliveService::class.java).apply {
                    action = ClientKeepAliveService.ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svcIntent)
                } else {
                    startService(svcIntent)
                }
            } catch (_: Exception) { }
            val targetCls = if (DeviceUtils.isTv(this)) {
                com.homehub.app.tv.TvMainActivity::class.java
            } else {
                MainActivity::class.java
            }
            startActivity(Intent(this, targetCls).apply {
                putExtra("mode", "client")
            })
            finish()
            return
        }

        // Direct bypass to Local Gallery/File Manager if user selected Guest Mode previously
        if (ModeManager.hasSavedMode(this) && ModeManager.getMode(this) == AppMode.GUEST) {
            openGuestMode()
            return
        }

        if (DeviceUtils.isTv(this)) {
            ModeManager.setMode(this, AppMode.CLIENT)
            startActivity(Intent(this, ClientActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_mode_select)
        DeviceUtils.applySystemBarInsets(this)

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                ExitConfirmHelper.show(this@ModeSelectActivity) { finish() }
            }
        })

        if (!prefs.getBoolean("onboarding_done", false)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }

        val cardHost = findViewById<android.view.View>(R.id.cardHostMode)
        val btnHost = findViewById<android.view.View>(R.id.btnHostMode)
        val cardClient = findViewById<android.view.View>(R.id.cardClientMode)
        val btnClient = findViewById<android.view.View>(R.id.btnClientMode)
        val cardGuest = findViewById<android.view.View>(R.id.cardGuestMode)
        val btnGuest = findViewById<android.view.View>(R.id.btnGuestMode)

        val onHostClick = {
            ModeManager.setMode(this, AppMode.HOST)
            requestNetworkPermissionsThen { openHostMode() }
        }
        val onClientClick = {
            ModeManager.setMode(this, AppMode.CLIENT)
            requestNetworkPermissionsThen { openClientMode() }
        }
        val onGuestClick = {
            ModeManager.setMode(this, AppMode.GUEST)
            ModeManager.stopAllNetworking(this)
            openGuestMode()
        }

        cardHost.setOnClickListener { onHostClick() }
        btnHost.setOnClickListener { onHostClick() }
        cardClient.setOnClickListener { onClientClick() }
        btnClient.setOnClickListener { onClientClick() }
        cardGuest.setOnClickListener { onGuestClick() }
        btnGuest.setOnClickListener { onGuestClick() }

        playEntranceAnimations(
            findViewById(R.id.welcomeHeroSection),
            cardHost,
            cardClient,
            cardGuest,
            findViewById(R.id.welcomeFooterPill)
        )

        com.homehub.app.feature.changelog.ChangelogManager.checkAndShowIfUpdated(this)
    }

    private fun playEntranceAnimations(vararg views: android.view.View?) {
        val interpolator = android.view.animation.DecelerateInterpolator(1.6f)
        views.forEachIndexed { index, view ->
            view ?: return@forEachIndexed
            view.alpha = 0f
            view.translationY = 28f
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(360L)
                .setStartDelay(index * 65L)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun requestNetworkPermissionsThen(action: () -> Unit) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            action()
        } else {
            pendingAction = action
            networkPermLauncher.launch(missing.toTypedArray())
        }
    }

    private fun openHostMode() {
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("mode", "host")
        })
        finish()
    }

    private fun openClientMode() {
        startActivity(Intent(this, ClientActivity::class.java))
    }

    private fun openGuestMode() {
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("mode", "guest")
        })
        finish()
    }
}
