package com.homehub.app.feature.imagetools.presentation

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.homehub.app.IosDialogHelper
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import com.homehub.app.feature.imagetools.presentation.ui.ToolActionType
import com.homehub.app.feature.imagetools.presentation.ui.ToolDashboardAdapter
import com.homehub.app.feature.imagetools.presentation.ui.ToolDashboardItem
import com.homehub.app.feature.imagetools.presentation.viewmodel.ImageToolsViewModel

/**
 * Hub Dashboard for File & Image Tools.
 * Displays a clean 2-column grid of action cards and routes each card to [ToolDetailActivity].
 */
class ImageToolsActivity : BaseActivity() {

    private lateinit var viewModel: ImageToolsViewModel
    private lateinit var tvQuotaBadge: TextView
    private lateinit var rvToolsDashboard: RecyclerView
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingShareAction = com.homehub.app.PendingShareAction.NONE

    private val profileSetupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val action = pendingShareAction
        pendingShareAction = com.homehub.app.PendingShareAction.NONE
        if (result.resultCode == RESULT_OK) {
            if (action == com.homehub.app.PendingShareAction.QUICK_SHARE) {
                startActivity(Intent(this, com.homehub.app.feature.quickshare.QuickShareActivity::class.java))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.homehub.app.ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_image_tools)

        viewModel = ViewModelProvider(this)[ImageToolsViewModel::class.java]
        setupUi()
        observeState()
        handleIncomingShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::viewModel.isInitialized) {
            viewModel.refreshQuota()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun setupUi() {
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        tvQuotaBadge = findViewById(R.id.tvQuotaBadge)
        rvToolsDashboard = findViewById(R.id.rvToolsDashboard)

        val modeAccent = com.homehub.app.ModeManager.resolveThemeColor(
            this,
            R.attr.modePrimaryLight,
            ContextCompat.getColor(this, R.color.accent_blue)
        )

        val items = buildDashboardItems()
        val adapter = ToolDashboardAdapter(items, modeAccent) { card ->
            onDashboardCardClicked(card)
        }

        rvToolsDashboard.layoutManager = LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false)
        rvToolsDashboard.adapter = adapter

        setupStaticBottomNav()
    }

    private fun setupStaticBottomNav() {
        findViewById<View>(R.id.navMedia)?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("EXTRA_TARGET_TAB", "media")
            })
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        findViewById<View>(R.id.navFiles)?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("EXTRA_TARGET_TAB", "files")
            })
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        findViewById<View>(R.id.btnCenterServer)?.setOnClickListener { anchor ->
            showServerModeBubblePopup(anchor)
        }
        val navMedia = findViewById<View>(R.id.navMedia)
        val navFiles = findViewById<View>(R.id.navFiles)
        val navTools = findViewById<View>(R.id.navTools)
        val navShare = findViewById<View>(R.id.navShare)
        val ivNavShare = findViewById<android.widget.ImageView>(R.id.ivNavShare)
        val tvNavShare = findViewById<android.widget.TextView>(R.id.tvNavShare)
        val ivNavTools = findViewById<android.widget.ImageView>(R.id.ivNavTools)
        val tvNavTools = findViewById<android.widget.TextView>(R.id.tvNavTools)
        navMedia?.isSelected = false
        navFiles?.isSelected = false
        val currentMode = com.homehub.app.ModeManager.getMode(this)
        val activeTint = com.homehub.app.ModeManager.resolveThemeColor(this, R.attr.modePrimaryLight, android.graphics.Color.parseColor("#9D6BFF"))
        val inactiveTint = android.graphics.Color.parseColor("#9AA0A6")
        when (currentMode) {
            com.homehub.app.AppMode.HOST -> {
                // Balanced 5 tabs in Host mode: Gallery | Files | (Server) | Tools [selected] | Host
                navShare?.visibility = View.VISIBLE
                navShare?.isSelected = true
                ivNavShare?.setImageResource(R.drawable.ic_edit)
                ivNavShare?.imageTintList = android.content.res.ColorStateList.valueOf(activeTint)
                tvNavShare?.text = "Tools"
                tvNavShare?.setTextColor(android.graphics.Color.WHITE)

                navTools?.isSelected = false
                ivNavTools?.setImageResource(R.drawable.ic_apple_server)
                ivNavTools?.imageTintList = android.content.res.ColorStateList.valueOf(inactiveTint)
                tvNavTools?.text = "Host"
                tvNavTools?.setTextColor(android.graphics.Color.parseColor("#B0B4BE"))
                navTools?.setOnClickListener {
                    startActivity(Intent(this, com.homehub.app.MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra("EXTRA_TARGET_TAB", "server_status")
                    })
                    finish()
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
                navShare?.setOnClickListener(null)
            }
            com.homehub.app.AppMode.GUEST -> {
                navShare?.visibility = View.VISIBLE
                navShare?.isSelected = false
                ivNavShare?.setImageResource(R.drawable.ic_share_arrows)
                ivNavShare?.imageTintList = android.content.res.ColorStateList.valueOf(inactiveTint)
                tvNavShare?.text = "Share"
                tvNavShare?.setTextColor(android.graphics.Color.parseColor("#B0B4BE"))
                navShare?.setOnClickListener {
                    com.homehub.app.ShareSheetHelper.openQuickShare(this) {
                        pendingShareAction = com.homehub.app.PendingShareAction.QUICK_SHARE
                        profileSetupLauncher.launch(Intent(this, com.homehub.app.ProfileSetupActivity::class.java))
                    }
                }
                navTools?.isSelected = true
            }
            com.homehub.app.AppMode.CLIENT -> {
                navShare?.visibility = View.GONE
                navShare?.isSelected = false
                navTools?.isSelected = true
            }
        }
        val btnShareFab = findViewById<ImageButton>(R.id.btnUploadFab)
        com.homehub.app.ShareSheetHelper.styleTransferFab(btnShareFab)
        btnShareFab?.setOnClickListener {
            // Dummy '+' button in Tools (Share File moved to bottom nav tab in Guest mode)
        }
        val bottomPill = findViewById<View>(R.id.bottomNavPill) ?: return
        val baseMargin = (16 * resources.displayMetrics.density).toInt()
        val baseFabMargin = (86 * resources.displayMetrics.density).toInt()
        val baseNavClearancePx = (100 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(bottomPill) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val contentPadBottom = findViewById<View>(android.R.id.content)?.paddingBottom ?: 0
            val extraBottom = (sysBars.bottom - contentPadBottom).coerceAtLeast(0)
            (bottomPill.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != baseMargin + extraBottom) {
                    lp.bottomMargin = baseMargin + extraBottom
                    bottomPill.layoutParams = lp
                }
            }
            (btnShareFab?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != baseFabMargin + extraBottom) {
                    lp.bottomMargin = baseFabMargin + extraBottom
                    btnShareFab.layoutParams = lp
                }
            }
            val totalPad = baseNavClearancePx + extraBottom
            if (rvToolsDashboard.paddingBottom != totalPad) {
                rvToolsDashboard.clipToPadding = false
                rvToolsDashboard.setPadding(
                    rvToolsDashboard.paddingLeft,
                    rvToolsDashboard.paddingTop,
                    rvToolsDashboard.paddingRight,
                    totalPad
                )
            }
            insets
        }
        ViewCompat.requestApplyInsets(bottomPill)
    }

    override fun observeState() {
        viewModel.quotaState.observe(this) { quota ->
            tvQuotaBadge.text = "${quota.remainingToday} left"
        }
    }

    private fun buildDashboardItems(): List<ToolDashboardItem> {
        return listOf(
            ToolDashboardItem.SectionHeader("IMAGE TOOLS"),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.COMPRESS_IMAGE,
                title = "Compress Image",
                subtitle = "Reduce file size up to 90% without losing quality.",
                iconRes = R.drawable.ic_tool_compress,
                tintHex = "#38BDF8"
            ),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.RESIZE_IMAGE,
                title = "Resize Image",
                subtitle = "Change dimensions in pixels, inches, or cm.",
                iconRes = R.drawable.ic_tool_resize,
                tintHex = "#A855F7"
            ),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.CONVERT_FORMAT,
                title = "Convert Format",
                subtitle = "Convert to WebP, JPG, or PNG instantly.",
                iconRes = R.drawable.ic_tool_convert,
                tintHex = "#FB923C"
            ),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.REMOVE_BACKGROUND,
                title = "Remove Background",
                subtitle = "Auto-cutout subjects with AI magic.",
                iconRes = R.drawable.ic_tool_bg_remove,
                tintHex = "#EC4899"
            ),
            ToolDashboardItem.SectionHeader("DOCUMENTS & PDF"),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.PHOTOS_TO_PDF,
                title = "Photos to PDF",
                subtitle = "Merge multiple images into a single document.",
                iconRes = R.drawable.ic_tool_photos_pdf,
                tintHex = "#EF4444"
            ),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.PDF_TO_IMAGES,
                title = "PDF to Images",
                subtitle = "Extract high-quality photos from PDF pages.",
                iconRes = R.drawable.ic_tool_pdf_images,
                tintHex = "#FACC15"
            ),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.CREATE_ZIP,
                title = "Create ZIP",
                subtitle = "Save space by compressing files into one archive.",
                iconRes = R.drawable.ic_tool_zip_create,
                tintHex = "#22C55E"
            ),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.EXTRACT_ZIP,
                title = "Extract ZIP",
                subtitle = "Unzip and access your archived files.",
                iconRes = R.drawable.ic_tool_zip_extract,
                tintHex = "#22C55E"
            ),
            ToolDashboardItem.SectionHeader("OFFICE"),
            ToolDashboardItem.ToolCard(
                actionType = ToolActionType.CONVERT_OFFICE,
                title = "Office Converter",
                subtitle = "Convert DOCX, XLSX & PPTX to PDF, TXT, or CSV.",
                iconRes = R.drawable.ic_tool_office
            )
        )
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun onDashboardCardClicked(card: ToolDashboardItem.ToolCard) {
        val intent = Intent(this, ToolDetailActivity::class.java).apply {
            putExtra(ToolDetailActivity.EXTRA_TOOL_ACTION, card.actionType.name)
        }
        startActivity(intent)
    }

    private fun handleIncomingShareIntent(incomingIntent: Intent?) {
        if (incomingIntent == null) return
        val action = incomingIntent.action ?: return
        val uris: ArrayList<Uri> = when (action) {
            Intent.ACTION_SEND -> {
                val single = getParcelableExtraCompat(incomingIntent, Intent.EXTRA_STREAM) ?: return
                arrayListOf(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                getParcelableArrayListExtraCompat(incomingIntent, Intent.EXTRA_STREAM)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { ArrayList(it) } ?: return
            }
            else -> return
        }

        val mime = incomingIntent.type.orEmpty().lowercase()
        val targetAction = when {
            mime == "application/pdf" -> ToolActionType.PDF_TO_IMAGES
            mime.contains("zip") -> ToolActionType.EXTRACT_ZIP
            mime.contains("officedocument") -> ToolActionType.CONVERT_OFFICE
            else -> ToolActionType.COMPRESS_IMAGE
        }

        val detailIntent = Intent(this, ToolDetailActivity::class.java).apply {
            putExtra(ToolDetailActivity.EXTRA_TOOL_ACTION, targetAction.name)
            putParcelableArrayListExtra(ToolDetailActivity.EXTRA_SHARED_URIS, uris)
            putExtra(ToolDetailActivity.EXTRA_SHARED_MIME, incomingIntent.type)
        }
        startActivity(detailIntent)
    }

    @Suppress("DEPRECATION")
    private fun getParcelableExtraCompat(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    private fun showServerModeBubblePopup(anchor: View) {
        val popupView = layoutInflater.inflate(R.layout.popup_server_mode_bubble, null)
        val card = popupView.findViewById<View>(R.id.bubbleMenuCard)
        val option1 = popupView.findViewById<View>(R.id.bubbleOption1)
        val option2 = popupView.findViewById<View>(R.id.bubbleOption2)
        val iv1 = popupView.findViewById<android.widget.ImageView>(R.id.ivBubbleOption1)
        val tv1Title = popupView.findViewById<android.widget.TextView>(R.id.tvBubbleOption1Title)
        val tv1Sub = popupView.findViewById<android.widget.TextView>(R.id.tvBubbleOption1Sub)
        val iv2 = popupView.findViewById<android.widget.ImageView>(R.id.ivBubbleOption2)
        val tv2Title = popupView.findViewById<android.widget.TextView>(R.id.tvBubbleOption2Title)
        val tv2Sub = popupView.findViewById<android.widget.TextView>(R.id.tvBubbleOption2Sub)

        val currentMode = com.homehub.app.ModeManager.getMode(this)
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
                tv1Sub.text = "Share files on Wi-Fi"
                option1.setOnClickListener { switchMode(com.homehub.app.AppMode.HOST) }

                iv2.setImageResource(R.drawable.ic_cloud)
                tv2Title.text = "Connect to server"
                tv2Sub.text = "Browse shared media"
                option2.setOnClickListener { switchMode(com.homehub.app.AppMode.CLIENT) }
            }
            com.homehub.app.AppMode.HOST -> {
                iv1.setImageResource(R.drawable.ic_cloud)
                tv1Title.text = "Connect to server"
                tv1Sub.text = "Browse shared media"
                option1.setOnClickListener { switchMode(com.homehub.app.AppMode.CLIENT) }

                iv2.setImageResource(R.drawable.ic_apple_folder)
                tv2Title.text = "Switch to guest mode"
                tv2Sub.text = "Local offline gallery"
                option2.setOnClickListener { switchMode(com.homehub.app.AppMode.GUEST) }
            }
            com.homehub.app.AppMode.CLIENT -> {
                iv1.setImageResource(R.drawable.ic_apple_wifi)
                tv1Title.text = "Create a server"
                tv1Sub.text = "Share files on Wi-Fi"
                option1.setOnClickListener { switchMode(com.homehub.app.AppMode.HOST) }

                iv2.setImageResource(R.drawable.ic_apple_folder)
                tv2Title.text = "Switch to guest mode"
                tv2Sub.text = "Local offline gallery"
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

    @Suppress("DEPRECATION")
    private fun getParcelableArrayListExtraCompat(intent: Intent, key: String): ArrayList<Uri>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java)
        } else {
            intent.getParcelableArrayListExtra(key)
        }
    }
}
