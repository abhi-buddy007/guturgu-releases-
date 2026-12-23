package com.homehub.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ClientActivity : AppCompatActivity() {

    private lateinit var btnBack: Button
    private lateinit var btnWifiSettings: Button
    private lateinit var etPin: EditText
    private lateinit var btnConnect: Button
    private lateinit var btnScanQr: Button
    private lateinit var btnManual: Button
    private lateinit var statusLayout: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView

    private val httpClient get() = ClientSessionManager.httpClient
    private var invitationDialog: android.app.Dialog? = null
    private var isAutoConnecting: Boolean = false

    override fun onDestroy() {
        runCatching { invitationDialog?.dismiss() }
        invitationDialog = null
        super.onDestroy()
    }

    // TV-only live Wi-Fi device discovery state
    private data class TvDiscoveredDevice(
        val name: String,
        val ip: String,
        val port: Int,
        val savedPin: String? = null
    )
    private val tvDevices = mutableListOf<TvDiscoveredDevice>()
    private var tvDevicesRecycler: androidx.recyclerview.widget.RecyclerView? = null
    private var tvDevicesEmpty: View? = null
    private var tvSelectedDevice: TvDiscoveredDevice? = null
    @Volatile private var tvDiscoveryRunning = false
    private var tvAnnounceSocket: java.net.DatagramSocket? = null
    private var tvDiscoveryThread: Thread? = null

    private val qrScanLauncher = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
        if (result.contents != null) {
            handleScannedQr(result.contents)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this, AppMode.CLIENT)
        super.onCreate(savedInstanceState)
        ClientSessionManager.bindContext(this)
        setContentView(R.layout.activity_client)
        DeviceUtils.applySystemBarInsets(this)
        InAppUpdater.check(this, silent = true)

        btnBack = findViewById(R.id.btnClientBack)
        btnWifiSettings = findViewById(R.id.btnOpenWifiSettings)
        etPin = findViewById(R.id.etClientPin)
        etPin.inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        etPin.filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(4))
        btnConnect = findViewById(R.id.btnClientConnect)
        btnScanQr = findViewById(R.id.btnClientScanQr)
        btnManual = findViewById(R.id.btnClientManual)
        statusLayout = findViewById(R.id.clientStatusLayout)
        progressBar = findViewById(R.id.clientProgressBar)
        tvStatus = findViewById(R.id.tvClientStatus)

        if (DeviceUtils.isTv(this)) {
            val isRealTvHardware = !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
            if (isRealTvHardware) {
                btnScanQr.visibility = View.GONE
            }
            btnManual.visibility = View.GONE
            setupTvConnectUi()
        }

        val autoIp = intent.getStringExtra("AUTO_CONNECT_IP")
        val autoPort = intent.getIntExtra("AUTO_CONNECT_PORT", 8080)
        val autoPin = intent.getStringExtra("AUTO_CONNECT_PIN")
        if (!autoIp.isNullOrBlank() && !autoPin.isNullOrBlank()) {
            isAutoConnecting = true
            btnConnect.isEnabled = false
            etPin.setText(autoPin)
            showStatus("Connecting to $autoIp:$autoPort...", loading = true)
            verifyPinAndConnect(autoIp, autoPort, autoPin)
        } else {
            // Always start with a blank PIN field (never pre-fill old PIN)
            etPin.setText("")
        }

        if (intent.getBooleanExtra("WAIT_FOR_SERVER", false)) {
            showStatus("Waiting for Host server to come back online...", loading = true)
        }

        val handleBackAction: () -> Unit = {
            if (DeviceUtils.isTv(this)) {
                startActivity(Intent(this, com.homehub.app.tv.TvMainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                })
                finish()
            } else {
                finish()
            }
        }
        btnBack.setOnClickListener { handleBackAction() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
        findViewById<View?>(R.id.btnClientSettings)?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.feature.settings.SettingsActivity::class.java))
        }
        btnWifiSettings.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Could not open Wi-Fi settings. Please turn on Wi-Fi manually.", Toast.LENGTH_SHORT).show()
            }
        }
        btnConnect.setOnClickListener {
            onConnectClick(etPin.text.toString().trim().uppercase())
        }
        etPin.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val typed = s?.toString()?.trim()?.uppercase().orEmpty()
                if (typed.length == 4 && btnConnect.isEnabled && !isAutoConnecting) {
                    onConnectClick(typed)
                }
            }
        })
        btnScanQr.setOnClickListener {
            val options = com.journeyapps.barcodescanner.ScanOptions().apply {
                setPrompt("Scan the Gutur Gu Host QR code")
                setBeepEnabled(true)
                setOrientationLocked(false)
                setBarcodeImageEnabled(false)
            }
            qrScanLauncher.launch(options)
        }
        btnManual.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra("mode", "client")
            })
        }
    }

    private fun onConnectClick(rawPin: String) {
        val pin = rawPin.trim().uppercase()
        if (pin.length != 4) {
            showError("Enter a 4-character PIN")
            return
        }
        val target = tvSelectedDevice
        if (DeviceUtils.isTv(this) && target != null) {
            showStatus("Connecting to ${target.name} (${target.ip}:${target.port})...", loading = true)
            btnConnect.isEnabled = false
            verifyPinAndConnect(target.ip, target.port, pin)
            return
        }
        showStatus("Searching for server...", loading = true)
        btnConnect.isEnabled = false

        DiscoveryClient.discoverHost(3000L) { host ->
            if (isFinishing || isDestroyed) return@discoverHost
            if (host == null) {
                btnConnect.isEnabled = true
                showError("Server not found. Make sure you are on the same Wi-Fi or Hotspot.")
                return@discoverHost
            }
            showStatus("Verifying PIN (${host.ip}:${host.port})...", loading = true)
            verifyPinAndConnect(host.ip, host.port, pin)
        }
    }

    private fun handleScannedQr(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.startsWith("guturgu://connect")) {
            val uri = Uri.parse(trimmed)
            val ip = uri.getQueryParameter("ip").orEmpty()
            val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 8080
            val pin = uri.getQueryParameter("pin").orEmpty()
            if (ip.isNotBlank() && pin.length == 4) {
                etPin.setText(pin)
                showStatus("Verifying QR ($ip:$port)...", loading = true)
                verifyPinAndConnect(ip, port, pin)
                return
            }
        }
        // Fallback: http://ip:port QR
        val addr = trimmed.removePrefix("http://").removePrefix("https://").trimEnd('/').substringBefore('/')
        val hostPart = addr.substringBeforeLast(":")
        val portPart = if (addr.contains(":")) addr.substringAfterLast(":").toIntOrNull() else 8080
        if (hostPart.isNotBlank() && !hostPart.any { it.isWhitespace() } && hostPart.matches(Regex("[A-Za-z0-9.\\-]+")) && portPart != null && portPart in 1..65535) {
            val typedPin = etPin.text.toString().trim().uppercase()
            if (typedPin.length == 4) {
                showStatus("Verifying PIN ($hostPart:$portPart)...", loading = true)
                verifyPinAndConnect(hostPart, portPart, typedPin)
            } else {
                showError("Server found ($hostPart:$portPart). Enter 4-char PIN to connect.")
            }
        } else {
            showError("Invalid QR code")
        }
    }

    private fun verifyPinAndConnect(
        ip: String,
        port: Int,
        pin: String,
        onPopupSuccess: (() -> Unit)? = null,
        onPopupError: ((String) -> Unit)? = null
    ) {
        ClientSessionManager.bindProcessToWifiIfNeeded(this)
        val url = "http://$ip:$port/api/session/verify"
        val body = "{}".toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val req = Request.Builder()
            .url(url)
            .addHeader("X-Session-Pin", pin)
            .post(body)
            .build()

        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    isAutoConnecting = false
                    btnConnect.isEnabled = true
                    val msg = "Could not connect to Host ($ip:$port): ${e.message}"
                    showError(msg)
                    onPopupError?.invoke(msg)
                    if (!isFinishing && !isDestroyed) {
                        IosDialogHelper.show(
                            context = this@ClientActivity,
                            title = "Could Not Reach Server",
                            message = "Unable to connect to $ip:$port.\n\nPlease check:\n• Both devices are on the same Wi-Fi or Hotspot\n• PC Firewall allows port 8080 (TCP) & 8888 (UDP)\n• VPN is turned off on PC & Phone",
                            positiveText = "OK"
                        )
                    }
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val code = res.code
                    val respStr = res.body?.string() ?: ""
                    runOnUiThread {
                        isAutoConnecting = false
                        btnConnect.isEnabled = true
                        when (code) {
                            200 -> {
                                val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }
                                val hostIp = ip
                                val serverName = json.optString("serverName", "Host ($hostIp)")
                                val perms = json.optJSONObject("permissions")
                                val canView = perms?.optBoolean("canView", true) ?: true
                                val canStream = perms?.optBoolean("canStream", canView) ?: canView
                                val canDownload = perms?.optBoolean("canDownload", true) ?: true
                                val canUpload = perms?.optBoolean("canUpload", true) ?: true
                                val canDelete = perms?.optBoolean("canDelete", false) ?: false
                                ClientSessionManager.saveConnection(this@ClientActivity, hostIp, port, pin, serverName)
                                ClientSessionManager.savePermissions(this@ClientActivity, canView, canStream, canDownload, canUpload, canDelete)
                                ClientSessionManager.sessionMode = json.optString("mode", "indefinite")
                                ClientSessionManager.sessionRemainingMs = json.optLong("remainingMs", -1L)
                                ProfileDatabase(this@ClientActivity).saveClientProfile(
                                    ClientProfile(
                                        profileName = serverName,
                                        savedHostIp = hostIp,
                                        savedPort = port,
                                        savedPin = pin
                                    )
                                )

                                try {
                                    val svcIntent = Intent(this@ClientActivity, ClientKeepAliveService::class.java).apply {
                                        action = ClientKeepAliveService.ACTION_START
                                    }
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                        startForegroundService(svcIntent)
                                    } else {
                                        startService(svcIntent)
                                    }
                                } catch (_: Exception) { }

                                getSharedPreferences("client", MODE_PRIVATE).edit()
                                    .putString("hostIp", hostIp)
                                    .putInt("hostPort", port)
                                    .putString("pin", pin)
                                    .apply()
                                showStatus("Connected!", loading = false)
                                onPopupSuccess?.invoke()
                                openClientDashboard("$hostIp:$port", pin)
                            }
                            401, 403 -> {
                                val msg = "Wrong PIN, please try again"
                                showError(msg)
                                onPopupError?.invoke(msg)
                            }
                            503 -> {
                                val errObj = runCatching { JSONObject(respStr) }.getOrNull()
                                if (errObj?.optString("error") == "SERVER_LIMIT_REACHED") {
                                    IosDialogHelper.show(
                                        context = this@ClientActivity,
                                        title = "Server Full",
                                        message = "Maximum 10 devices can connect at the same time. Please wait for a device to disconnect and try again.",
                                        positiveText = "OK"
                                    )
                                    onPopupError?.invoke("Server Full (10/10)")
                                } else {
                                    val msg = "Host server is currently offline"
                                    showError(msg)
                                    onPopupError?.invoke(msg)
                                }
                            }
                            else -> {
                                val msg = "Connection error ($code)"
                                showError(msg)
                                onPopupError?.invoke(msg)
                            }
                        }
                    }
                }
            }
        })
    }

    private fun openClientDashboard(address: String, pin: String) {
        val profileId = "hotspot-${address.replace(":", "_")}"
        val profile = ServerProfile(
            id = profileId,
            name = "Host ($address)",
            address = address,
            isPhoneServer = false
        )
        ServerConfig.saveProfile(this, profile)
        ServerConfig.setActiveProfile(this, profileId)

        val targetCls = if (DeviceUtils.isTv(this)) {
            com.homehub.app.tv.TvMainActivity::class.java
        } else {
            MainActivity::class.java
        }
        startActivity(Intent(this, targetCls).apply {
            putExtra("mode", "client")
            putExtra("pin", pin)
            if (DeviceUtils.isTv(this@ClientActivity)) {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        })
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (DeviceUtils.isTv(this)) {
            startTvWifiDiscovery()
            if (tvDevicesRecycler != null) {
                return
            }
        }
        if (!ClientSessionManager.isConnected && !PhoneServerService.isRunning && !isAutoConnecting) {
            if (intent.getBooleanExtra("WAIT_FOR_SERVER", false)) {
                ServerInvitationWatcher.resetDismissed()
            }
            ServerInvitationWatcher.start(
                canShow = {
                    !isFinishing &&
                        !isDestroyed &&
                        !ClientSessionManager.isConnected &&
                        !PhoneServerService.isRunning &&
                        !isAutoConnecting &&
                        invitationDialog?.isShowing != true
                },
                onServerFound = { server ->
                    showStatus("${server.name} (${server.ip}) is online!", loading = false)
                    val dialog = ServerInvitationDialogHelper.show(
                        activity = this,
                        server = server,
                        onConnectWithPin = { pin, onSuccess, onError ->
                            verifyPinAndConnect(
                                ip = server.ip,
                                port = server.port,
                                pin = pin,
                                onPopupSuccess = {
                                    ServerInvitationWatcher.clearActivePrompt()
                                    onSuccess()
                                },
                                onPopupError = onError
                            )
                        },
                        onScanQr = {
                            val options = com.journeyapps.barcodescanner.ScanOptions().apply {
                                setPrompt("Scan the Gutur Gu Host QR code")
                                setBeepEnabled(true)
                                setOrientationLocked(false)
                                setBarcodeImageEnabled(false)
                            }
                            qrScanLauncher.launch(options)
                        },
                        onDismissed = { ServerInvitationWatcher.markDismissed(server.ip) }
                    )
                    dialog?.setOnDismissListener {
                        if (invitationDialog === dialog) invitationDialog = null
                    }
                    invitationDialog = dialog
                }
            )
        }
    }

    override fun onPause() {
        stopTvWifiDiscovery()
        ServerInvitationWatcher.stop()
        super.onPause()
    }

    private fun setupTvConnectUi() {
        tvDevicesRecycler = findViewById(R.id.tvDevicesRecycler)
        tvDevicesEmpty = findViewById(R.id.tvDevicesEmpty)
        val btnRescan = findViewById<Button?>(R.id.btnTvRescan)

        tvDevicesRecycler?.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        tvDevicesRecycler?.adapter = object : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): androidx.recyclerview.widget.RecyclerView.ViewHolder {
                val v = layoutInflater.inflate(R.layout.item_tv_server_card, parent, false)
                com.homehub.app.tv.TvUiHelper.attachCardFocusAnimation(v)
                return object : androidx.recyclerview.widget.RecyclerView.ViewHolder(v) {}
            }

            override fun getItemCount(): Int = tvDevices.size

            override fun onBindViewHolder(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder, position: Int) {
                val item = tvDevices[position]
                val root = holder.itemView
                root.findViewById<TextView>(R.id.tvServerName).text = item.name
                root.findViewById<TextView>(R.id.tvServerAddress).text = "${item.ip}:${item.port}"
                root.findViewById<TextView>(R.id.tvServerActionBadge).text = "OK • Enter PIN"

                root.setOnClickListener {
                    tvSelectedDevice = item
                    etPin.setText("")
                    showStatus("${item.name} selected — enter 4-char PIN", loading = false)
                    etPin.requestFocus()
                    etPin.post {
                        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                            as? android.view.inputmethod.InputMethodManager
                        imm?.showSoftInput(etPin, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
        }

        btnRescan?.setOnClickListener {
            tvDevices.clear()
            tvDevicesRecycler?.adapter?.notifyDataSetChanged()
            updateTvDeviceListVisibility()
            triggerActiveDiscoveryProbe()
        }

        etPin.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                onConnectClick(etPin.text.toString().trim().uppercase())
                true
            } else {
                false
            }
        }

        updateTvDeviceListVisibility()
    }

    private fun updateTvDeviceListVisibility() {
        val hasItems = tvDevices.isNotEmpty()
        tvDevicesRecycler?.visibility = if (hasItems) View.VISIBLE else View.GONE
        tvDevicesEmpty?.visibility = if (hasItems) View.GONE else View.VISIBLE
        if (hasItems && currentFocus == null) {
            tvDevicesRecycler?.post {
                tvDevicesRecycler?.layoutManager?.findViewByPosition(0)?.requestFocus()
            }
        }
    }

    private fun upsertTvDevice(name: String, ip: String, port: Int) {
        if (ip.isBlank()) return
        val savedProfiles = try {
            ProfileDatabase(this).getClientProfiles()
        } catch (_: Exception) {
            emptyList()
        }
        val matchedSavedPin = savedProfiles.firstOrNull { it.savedHostIp == ip }?.savedPin
            ?.takeIf { it.length == 4 }
            ?: getSharedPreferences("client", MODE_PRIVATE).let { p ->
                if (p.getString("hostIp", "") == ip) p.getString("pin", null)?.takeIf { it.length == 4 } else null
            }

        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val idx = tvDevices.indexOfFirst { it.ip == ip && it.port == port }
            val entry = TvDiscoveredDevice(
                name = name.ifBlank { "GuturGu Host ($ip)" },
                ip = ip,
                port = port,
                savedPin = matchedSavedPin
            )
            if (idx >= 0) {
                if (tvDevices[idx] != entry) {
                    tvDevices[idx] = entry
                    tvDevicesRecycler?.adapter?.notifyItemChanged(idx)
                }
            } else {
                tvDevices.add(entry)
                tvDevicesRecycler?.adapter?.notifyItemInserted(tvDevices.lastIndex)
                updateTvDeviceListVisibility()
                if (tvDevices.size == 1) {
                    tvDevicesRecycler?.post {
                        tvDevicesRecycler?.layoutManager?.findViewByPosition(0)?.requestFocus()
                    }
                }
            }
        }
    }

    private fun triggerActiveDiscoveryProbe() {
        DiscoveryClient.discoverHost(2500L) { host ->
            if (host != null && !isFinishing && !isDestroyed) {
                upsertTvDevice("GuturGu Host (${host.ip})", host.ip, host.port)
            }
        }
    }

    private var tvMulticastLock: android.net.wifi.WifiManager.MulticastLock? = null

    private fun startTvWifiDiscovery() {
        if (tvDiscoveryRunning) return
        tvDiscoveryRunning = true
        runCatching {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as? android.net.wifi.WifiManager
            tvMulticastLock = wm?.createMulticastLock("guturgu_tv_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        triggerActiveDiscoveryProbe()

        tvDiscoveryThread = Thread {
            var socket: java.net.DatagramSocket? = null
            try {
                socket = java.net.DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 2000
                    bind(java.net.InetSocketAddress(DiscoveryHost.ANNOUNCE_PORT))
                }
                tvAnnounceSocket = socket
                val buf = ByteArray(1024)
                while (tvDiscoveryRunning) {
                    try {
                        val packet = java.net.DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        if (msg.startsWith("GUTURGU_ONLINE|")) {
                            val parts = msg.split("|")
                            if (parts.size >= 4) {
                                val name = parts[1].trim()
                                val ip = parts[2].trim()
                                val port = parts[3].trim().toIntOrNull() ?: 8080
                                upsertTvDevice(name, ip, port)
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // continue listening
                    } catch (_: Exception) {
                        if (!tvDiscoveryRunning) break
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) { }
                tvAnnounceSocket = null
            }
        }.apply {
            name = "TvWifiDiscovery"
            isDaemon = true
            start()
        }
    }

    private fun stopTvWifiDiscovery() {
        tvDiscoveryRunning = false
        try { tvAnnounceSocket?.close() } catch (_: Exception) { }
        tvAnnounceSocket = null
        tvDiscoveryThread = null
        runCatching {
            if (tvMulticastLock?.isHeld == true) {
                tvMulticastLock?.release()
            }
        }
        tvMulticastLock = null
    }

    private fun showStatus(msg: String, loading: Boolean) {
        statusLayout.visibility = View.VISIBLE
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        tvStatus.setTextColor(getColor(R.color.text_main))
        tvStatus.text = msg
    }

    private fun showError(msg: String) {
        statusLayout.visibility = View.VISIBLE
        progressBar.visibility = View.GONE
        tvStatus.setTextColor(getColor(R.color.status_red))
        tvStatus.text = msg
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
