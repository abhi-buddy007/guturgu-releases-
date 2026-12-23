package com.homehub.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * HotspotManager — starts/stops Android LocalOnlyHotspot (API 26+) so the host phone
 * can share files completely offline without any Wi-Fi router.
 */
object HotspotManager {
    private var reservation: Any? = null // WifiManager.LocalOnlyHotspotReservation on API 26+

    @Volatile var isHotspotActive: Boolean = false
        private set
    @Volatile var currentSsid: String = ""
        private set
    @Volatile var currentPassword: String = ""
        private set

    @SuppressLint("MissingPermission")
    fun start(
        context: Context,
        onReady: (ssid: String, password: String) -> Unit,
        onFail: (reason: String) -> Unit
    ) {
        if (isHotspotActive && currentSsid.isNotBlank()) {
            onReady(currentSsid, currentPassword)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val wifiManager = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            try {
                wifiManager.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                        reservation = res
                        isHotspotActive = true
                        var ssid = "GuturGu"
                        var pass = ""
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val softAp = res.softApConfiguration
                            ssid = softAp.ssid ?: ssid
                            pass = softAp.passphrase ?: ""
                        } else {
                            @Suppress("DEPRECATION")
                            val config = res.wifiConfiguration
                            @Suppress("DEPRECATION")
                            ssid = config?.SSID ?: ssid
                            @Suppress("DEPRECATION")
                            pass = config?.preSharedKey ?: ""
                        }
                        currentSsid = ssid
                        currentPassword = pass
                        onReady(ssid, pass)
                    }

                    override fun onStopped() {
                        isHotspotActive = false
                        currentSsid = ""
                        currentPassword = ""
                        reservation = null
                    }

                    override fun onFailed(reason: Int) {
                        isHotspotActive = false
                        onFail("Hotspot failed to start (code $reason). Please turn on Hotspot manually.")
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (e: SecurityException) {
                onFail("Hotspot permission not granted: ${e.message}")
            } catch (e: Exception) {
                onFail("Hotspot start error: ${e.message}")
            }
        } else {
            onFail("Android 8.0+ is required for auto-hotspot. Please turn on Hotspot manually.")
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                (reservation as? WifiManager.LocalOnlyHotspotReservation)?.close()
            } catch (_: Exception) { }
        }
        reservation = null
        isHotspotActive = false
        currentSsid = ""
        currentPassword = ""
    }
}
