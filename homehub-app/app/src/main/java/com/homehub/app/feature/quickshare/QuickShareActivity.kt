package com.homehub.app.feature.quickshare

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.IosDialogHelper
import com.homehub.app.ModeManager
import com.homehub.app.ProfileSetupActivity
import com.homehub.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QuickShareActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "quickshare_ui_prefs"
        private const val KEY_ALIAS = "device_alias"
        private const val CHANNEL_ID = "quickshare_transfer_channel"
        private const val NOTIF_ID = 53317
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var etDeviceAlias: EditText
    private lateinit var tvFingerprint: TextView
    private lateinit var btnReceivingToggle: TextView
    private lateinit var cardTransferProgress: View
    private lateinit var tvTransferStatus: TextView
    private lateinit var pbTransfer: ProgressBar
    private lateinit var btnCancelTransfer: Button
    private lateinit var tvEmptyDevices: TextView
    private lateinit var rvNearbyDevices: RecyclerView

    private val discoveredDevices = mutableListOf<QuickShareDevice>()
    private lateinit var adapter: DeviceAdapter

    private var discovery: LocalSendDiscovery? = null
    private var httpsServer: LocalSendHttpsServer? = null
    private lateinit var client: LocalSendClient

    private var isReceivingOn = true
    private var certFingerprint = ""
    private var pendingTargetDevice: QuickShareDevice? = null

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        startQuickShareEngine()
    }

    private val transferListener: (QuickShareTransferProgress) -> Unit = { prog ->
        if (!isFinishing && !isDestroyed) {
            updateProgressUi(prog)
        }
    }

    private val pickFilesToSendLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = pendingTargetDevice
        pendingTargetDevice = null
        if (uris.isEmpty() || target == null) return@registerForActivityResult

        val alias = currentAlias()
        QuickShareTransferManager.startSend(
            context = applicationContext,
            target = target,
            uris = uris,
            senderAlias = alias,
            senderFingerprint = certFingerprint
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_share)

        client = LocalSendClient(this)
        ensureNotificationChannel()

        etDeviceAlias = findViewById(R.id.etDeviceAlias)
        tvFingerprint = findViewById(R.id.tvFingerprint)
        btnReceivingToggle = findViewById(R.id.btnReceivingToggle)
        cardTransferProgress = findViewById(R.id.cardTransferProgress)
        tvTransferStatus = findViewById(R.id.tvTransferStatus)
        pbTransfer = findViewById(R.id.pbTransfer)
        btnCancelTransfer = findViewById(R.id.btnCancelTransfer)
        tvEmptyDevices = findViewById(R.id.tvEmptyDevices)
        rvNearbyDevices = findViewById(R.id.rvNearbyDevices)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        setupStaticBottomNav()

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultAlias = ProfileSetupActivity.getUserName(this).ifBlank { Build.MODEL }
        val savedAlias = prefs.getString(KEY_ALIAS, defaultAlias).orEmpty().ifBlank { Build.MODEL }
        etDeviceAlias.setText(savedAlias)

        val tvHeaderAliasSub = findViewById<TextView>(R.id.tvHeaderAliasSub)
        val tvHeroDeviceName = findViewById<TextView>(R.id.tvHeroDeviceName)
        val tvHeroInitials = findViewById<TextView>(R.id.tvHeroInitials)
        val tvHeroStatus = findViewById<TextView>(R.id.tvHeroStatus)
        val radarOuter = findViewById<View>(R.id.radarRingOuter)
        val radarMid = findViewById<View>(R.id.radarRingMid)

        fun initialsOf(name: String): String {
            val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return when {
                parts.size >= 2 -> "${parts[0].first()}${parts[1].first()}".uppercase()
                parts.isNotEmpty() -> parts[0].take(2).uppercase()
                else -> "GG"
            }
        }

        fun updateHeroIdentity(alias: String) {
            tvHeaderAliasSub?.text = "Visible as \"$alias\""
            tvHeroDeviceName?.text = alias
            tvHeroInitials?.text = initialsOf(alias)
        }

        fun updateHeroStatus() {
            val count = discoveredDevices.size
            tvHeroStatus?.text = when {
                !isReceivingOn -> "Receiving paused"
                count == 1 -> "Visible nearby • 1 device around"
                count > 1 -> "Visible nearby • $count devices around"
                else -> "Visible nearby • Searching..."
            }
        }

        fun startRadarPulse(view: View?, startScale: Float, endScale: Float, durationMs: Long) {
            view ?: return
            view.animate().cancel()
            view.scaleX = startScale
            view.scaleY = startScale
            view.alpha = if (isReceivingOn) 0.5f else 0.18f
            if (!isReceivingOn) return
            view.animate()
                .scaleX(endScale)
                .scaleY(endScale)
                .alpha(0.12f)
                .setDuration(durationMs)
                .withEndAction {
                    if (!isFinishing && !isDestroyed && isReceivingOn) {
                        startRadarPulse(view, startScale, endScale, durationMs)
                    }
                }
                .start()
        }

        updateHeroIdentity(savedAlias)
        updateHeroStatus()
        startRadarPulse(radarOuter, 0.92f, 1.08f, 1800L)
        startRadarPulse(radarMid, 0.94f, 1.06f, 1400L)

        val openRenameDialog = {
            com.homehub.app.IosDialogHelper.showInput(
                context = this,
                title = "Device Name",
                message = "Choose how this device appears to nearby Gutur Gu users.",
                hint = "Enter device name",
                initialText = currentAlias(),
                positiveText = "Save",
                negativeText = "Cancel"
            ) { newName ->
                val clean = newName.trim()
                if (clean.isNotEmpty()) {
                    etDeviceAlias.setText(clean)
                    prefs.edit().putString(KEY_ALIAS, clean).apply()
                    updateHeroIdentity(clean)
                    syncIdentityToEngines()
                }
            }
        }
        findViewById<View>(R.id.headerIdentityRow)?.setOnClickListener { openRenameDialog() }
        findViewById<View>(R.id.radarContainer)?.setOnClickListener { openRenameDialog() }

        etDeviceAlias.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val clean = s?.toString()?.trim().orEmpty()
                if (clean.isNotEmpty()) {
                    prefs.edit().putString(KEY_ALIAS, clean).apply()
                    updateHeroIdentity(clean)
                    syncIdentityToEngines()
                }
            }
        })

        btnReceivingToggle.text = if (isReceivingOn) "Receive: ON" else "Receive: OFF"
        btnReceivingToggle.setOnClickListener {
            isReceivingOn = !isReceivingOn
            btnReceivingToggle.text = if (isReceivingOn) "Receive: ON" else "Receive: OFF"
            btnReceivingToggle.alpha = if (isReceivingOn) 1f else 0.65f
            updateHeroStatus()
            startRadarPulse(radarOuter, 0.92f, 1.08f, 1800L)
            startRadarPulse(radarMid, 0.94f, 1.06f, 1400L)
            syncIdentityToEngines()
        }

        findViewById<View>(R.id.btnHeroSend)?.setOnClickListener {
            when {
                discoveredDevices.isEmpty() -> {
                    discovery?.announceNow()
                    Toast.makeText(this, "No nearby devices found yet. Scanning...", Toast.LENGTH_SHORT).show()
                }
                discoveredDevices.size == 1 -> {
                    pendingTargetDevice = discoveredDevices.first()
                    pickFilesToSendLauncher.launch(arrayOf("*/*"))
                }
                else -> {
                    val labels = discoveredDevices.map { "${it.alias} (${it.ip})" }.toTypedArray()
                    com.homehub.app.IosDialogHelper.showList(
                        context = this,
                        title = "Send To",
                        items = labels
                    ) { idx ->
                        pendingTargetDevice = discoveredDevices.getOrNull(idx)
                        if (pendingTargetDevice != null) {
                            pickFilesToSendLauncher.launch(arrayOf("*/*"))
                        }
                    }
                }
            }
        }

        findViewById<Button>(R.id.btnRefreshScan).setOnClickListener {
            discovery?.announceNow()
            Toast.makeText(this, "Scanning nearby devices...", Toast.LENGTH_SHORT).show()
        }

        btnCancelTransfer.setOnClickListener {
            QuickShareTransferManager.forceCancel(this)
            cardTransferProgress.visibility = View.GONE
        }
        QuickShareTransferManager.addListener(transferListener)

        adapter = DeviceAdapter(discoveredDevices) { device ->
            pendingTargetDevice = device
            pickFilesToSendLauncher.launch(arrayOf("*/*"))
        }
        rvNearbyDevices.layoutManager = LinearLayoutManager(this)
        rvNearbyDevices.adapter = adapter

        applySafeInsets()
        requestNeededPermissionsAndStart()
    }

    private fun requestNeededPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            startQuickShareEngine()
        }
    }

    private fun startQuickShareEngine() {
        uiScope.launch {
            val fp = withContext(Dispatchers.IO) {
                TlsCertManager.ensureInitialized(applicationContext)
            }
            certFingerprint = fp
            tvFingerprint.text = "TLS SHA-256: ${fp.take(12)}..."

            val alias = currentAlias()
            if (httpsServer == null) {
                httpsServer = LocalSendHttpsServer(
                    context = applicationContext,
                    onPeerRegistered = { dev -> discovery?.registerExternalDevice(dev) },
                    onIncomingRequest = { req -> showAcceptDeclinePopup(req) },
                    onReceiveProgress = { prog -> updateProgressUi(prog) },
                    onPortBusy = { msg ->
                        IosDialogHelper.show(
                            context = this@QuickShareActivity,
                            title = "Quick Share Port Busy",
                            message = msg,
                            positiveText = "OK"
                        )
                    }
                ).also { it.start(alias, fp, isReceivingOn) }
            }

            if (discovery == null) {
                discovery = LocalSendDiscovery(applicationContext) { list ->
                    discoveredDevices.clear()
                    discoveredDevices.addAll(list)
                    adapter.notifyDataSetChanged()
                    tvEmptyDevices.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    findViewById<TextView>(R.id.tvHeroStatus)?.text = when {
                        !isReceivingOn -> "Receiving paused"
                        list.size == 1 -> "Visible nearby • 1 device around"
                        list.size > 1 -> "Visible nearby • ${list.size} devices around"
                        else -> "Visible nearby • Searching..."
                    }
                }.also { it.start(alias, fp, isReceivingOn) }
            }
        }
    }

    private fun showAcceptDeclinePopup(req: IncomingUploadRequest) {
        if (isFinishing || isDestroyed) {
            req.onDecision(false)
            return
        }
        val totalBytes = req.files.sumOf { it.size }
        val preview = req.files.take(3).joinToString(", ") { it.fileName }
        val more = if (req.files.size > 3) " +${req.files.size - 3} more" else ""
        val sizeStr = String.format("%.1f MB", totalBytes / (1024.0 * 1024.0))

        IosDialogHelper.show(
            context = this,
            title = "Incoming Files",
            message = "${req.senderAlias} (${req.senderModel}) wants to share ${req.files.size} file(s) ($sizeStr):\n$preview$more",
            positiveText = "Accept",
            negativeText = "Decline",
            cancelable = false,
            onPositive = { req.onDecision(true) },
            onNegative = { req.onDecision(false) }
        )
    }

    private fun updateProgressUi(prog: QuickShareTransferProgress) {
        if (prog.error != null) {
            cardTransferProgress.visibility = View.GONE
            clearProgressNotification()
            IosDialogHelper.show(
                context = this,
                title = "Quick Share",
                message = prog.error,
                positiveText = "OK"
            )
            return
        }

        if (prog.completed) {
            cardTransferProgress.visibility = View.VISIBLE
            pbTransfer.progress = 100
            tvTransferStatus.text = prog.statusText
            btnCancelTransfer.visibility = View.GONE
            clearProgressNotification()
            Toast.makeText(this, prog.statusText, Toast.LENGTH_SHORT).show()
            return
        }

        if (prog.active) {
            cardTransferProgress.visibility = View.VISIBLE
            btnCancelTransfer.visibility = if (prog.isSending) View.VISIBLE else View.GONE
            val total = prog.totalBytes.coerceAtLeast(1L)
            val pct = ((prog.transferredBytes * 100L) / total).toInt().coerceIn(0, 100)
            pbTransfer.isIndeterminate = prog.totalBytes <= 0L
            pbTransfer.progress = pct
            val summary = QuickShareTransferManager.formatProgressSummary(prog)
            tvTransferStatus.text = "${prog.statusText}\n$summary"
        } else {
            cardTransferProgress.visibility = View.GONE
        }
    }

    private fun syncIdentityToEngines() {
        val alias = currentAlias()
        if (certFingerprint.isNotEmpty()) {
            discovery?.updateIdentity(alias, certFingerprint, isReceivingOn)
            httpsServer?.updateState(alias, certFingerprint, isReceivingOn)
        }
    }

    private fun currentAlias(): String {
        return etDeviceAlias.text?.toString()?.trim().orEmpty().ifBlank { Build.MODEL }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "Quick Share Transfers", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
    }

    private fun showProgressNotification(text: String, pct: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share_radar)
            .setContentTitle("Gutur Gu Quick Share")
            .setContentText(text)
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        nm.notify(NOTIF_ID, notif)
    }

    private fun clearProgressNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID)
    }

    private fun applySafeInsets() {
        val root = findViewById<View>(R.id.quickShareRoot)
        val basePad = (24 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            root.setPadding(root.paddingLeft, sysBars.top, root.paddingRight, 0)
            rvNearbyDevices.setPadding(rvNearbyDevices.paddingLeft, rvNearbyDevices.paddingTop, rvNearbyDevices.paddingRight, basePad + sysBars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    override fun onDestroy() {
        QuickShareTransferManager.removeListener(transferListener)
        // Do NOT cancel active QuickShareTransferManager sends or clear its ongoing notification
        // so file transfers continue seamlessly when the user navigates back or switches tabs.
        discovery?.stop()
        httpsServer?.stop()
        uiScope.cancel()
        super.onDestroy()
    }

    private class DeviceAdapter(
        private val items: List<QuickShareDevice>,
        private val onClick: (QuickShareDevice) -> Unit
    ) : RecyclerView.Adapter<DeviceAdapter.Holder>() {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val tvAlias: TextView = view.findViewById(R.id.tvDeviceAlias)
            val tvMeta: TextView = view.findViewById(R.id.tvDeviceMeta)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_quick_share_device, parent, false)
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.tvAlias.text = item.alias
            holder.tvMeta.text = "${item.deviceModel} • ${item.ip}"
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size
    }

    private fun setupStaticBottomNav() {
        val navMedia = findViewById<View>(R.id.navMedia)
        val navFiles = findViewById<View>(R.id.navFiles)
        val navShare = findViewById<View>(R.id.navShare)
        val navTools = findViewById<View>(R.id.navTools)
        navMedia?.isSelected = false
        navFiles?.isSelected = false
        navTools?.isSelected = false
        navShare?.isSelected = true

        navMedia?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("EXTRA_TARGET_TAB", "media")
            })
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        navFiles?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("EXTRA_TARGET_TAB", "files")
            })
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        navTools?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.feature.imagetools.presentation.ImageToolsActivity::class.java))
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        findViewById<View>(R.id.btnCenterServer)?.setOnClickListener { anchor ->
            showServerModeBubblePopup(anchor)
        }

        val bottomPill = findViewById<View>(R.id.bottomNavPill) ?: return
        val baseMargin = (12 * resources.displayMetrics.density).toInt()
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(bottomPill) { view, insets ->
            val sysBars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val targetBottom = baseMargin + sysBars.bottom
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom
                    view.layoutParams = lp
                }
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(bottomPill)
    }

    private fun showServerModeBubblePopup(anchor: View) {
        val popupView = layoutInflater.inflate(R.layout.popup_server_mode_bubble, null)
        val card = popupView.findViewById<View>(R.id.bubbleMenuCard)
        val option1 = popupView.findViewById<View>(R.id.bubbleOption1)
        val option2 = popupView.findViewById<View>(R.id.bubbleOption2)
        val iv1 = popupView.findViewById<android.widget.ImageView>(R.id.ivBubbleOption1)
        val tv1Title = popupView.findViewById<TextView>(R.id.tvBubbleOption1Title)
        val iv2 = popupView.findViewById<android.widget.ImageView>(R.id.ivBubbleOption2)
        val tv2Title = popupView.findViewById<TextView>(R.id.tvBubbleOption2Title)

        val currentMode = ModeManager.getMode(this)
        val density = resources.displayMetrics.density
        val popupWidthPx = (196 * density).toInt()
        val popup = android.widget.PopupWindow(
            popupView,
            popupWidthPx,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            elevation = 16f * resources.displayMetrics.density
        }

        fun switchMode(targetMode: com.homehub.app.AppMode) {
            popup.dismiss()
            startActivity(Intent(this, com.homehub.app.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(com.homehub.app.feature.settings.SettingsActivity.EXTRA_SWITCH_MODE, targetMode.key)
            })
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

        when (currentMode) {
            com.homehub.app.AppMode.GUEST -> {
                iv1.setImageResource(R.drawable.ic_apple_wifi)
                tv1Title.text = "Create a server"
                option1.setOnClickListener { switchMode(com.homehub.app.AppMode.HOST) }

                iv2.setImageResource(R.drawable.ic_cloud)
                tv2Title.text = "Connect to server"
                option2.setOnClickListener { switchMode(com.homehub.app.AppMode.CLIENT) }
            }
            com.homehub.app.AppMode.HOST -> {
                iv1.setImageResource(R.drawable.ic_cloud)
                tv1Title.text = "Connect to server"
                option1.setOnClickListener { switchMode(com.homehub.app.AppMode.CLIENT) }

                iv2.setImageResource(R.drawable.ic_apple_folder)
                tv2Title.text = "Switch to guest mode"
                option2.setOnClickListener { switchMode(com.homehub.app.AppMode.GUEST) }
            }
            com.homehub.app.AppMode.CLIENT -> {
                iv1.setImageResource(R.drawable.ic_apple_wifi)
                tv1Title.text = "Create a server"
                option1.setOnClickListener { switchMode(com.homehub.app.AppMode.HOST) }

                iv2.setImageResource(R.drawable.ic_apple_folder)
                tv2Title.text = "Switch to guest mode"
                option2.setOnClickListener { switchMode(com.homehub.app.AppMode.GUEST) }
            }
        }

        popupView.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = popupWidthPx
        val popupHeight = popupView.measuredHeight
        val marginPx = (12 * density).toInt()
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val screenWidth = resources.displayMetrics.widthPixels
        val x = (loc[0] + (anchor.width / 2) - (popupWidth / 2))
            .coerceIn(marginPx, (screenWidth - popupWidth - marginPx).coerceAtLeast(marginPx))
        val y = (loc[1] - popupHeight - marginPx).coerceAtLeast(marginPx)

        card.alpha = 0f
        card.scaleX = 0.85f
        card.scaleY = 0.85f
        card.translationY = 12f * density
        card.pivotX = popupWidth / 2f
        card.pivotY = popupHeight.toFloat()

        popup.showAtLocation(anchor, android.view.Gravity.NO_GRAVITY, x, y)
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.05f))
            .start()
    }
}
