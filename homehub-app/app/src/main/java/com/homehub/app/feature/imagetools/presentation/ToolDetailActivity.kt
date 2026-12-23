package com.homehub.app.feature.imagetools.presentation

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.IosDialogHelper
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import com.homehub.app.core.util.Result
import com.homehub.app.feature.filetools.data.OfficeConverterHelper
import com.homehub.app.feature.imagetools.data.AutoBackgroundRemover
import com.homehub.app.feature.imagetools.data.ImageProcessorImpl
import com.homehub.app.feature.imagetools.data.local.FilePickerHelper
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ResizeOption
import com.homehub.app.feature.imagetools.presentation.ui.FormatSelectorView
import com.homehub.app.feature.imagetools.presentation.ui.PdfThumbAdapter
import com.homehub.app.feature.imagetools.presentation.ui.QualitySliderView
import com.homehub.app.feature.imagetools.presentation.ui.ToolActionType
import com.homehub.app.feature.imagetools.presentation.ui.ZoomableBeforeAfterView
import com.homehub.app.feature.imagetools.presentation.viewmodel.ImageToolsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Dynamic, focused detail screen for a single tool selected from the Tool Hub Dashboard.
 * Reuses [ImageToolsViewModel] and [ZoomableBeforeAfterView] without duplicating logic.
 */
class ToolDetailActivity : BaseActivity() {

    private lateinit var viewModel: ImageToolsViewModel
    private lateinit var filePickerHelper: FilePickerHelper
    private lateinit var previewProcessor: ImageProcessorImpl

    private lateinit var actionType: ToolActionType

    private lateinit var tvDetailTitle: TextView
    private lateinit var ivPreview: ImageView
    private lateinit var beforeAfterView: ZoomableBeforeAfterView
    private lateinit var seekBeforeAfter: SeekBar
    private lateinit var tvOrigSize: TextView
    private lateinit var tvEstSize: TextView
    private lateinit var tvPreviewPlaceholder: TextView
    private lateinit var tvImageInfo: TextView
    private lateinit var tvQuotaBadge: TextView
    private lateinit var tvQuotaSummary: TextView
    private lateinit var tvSelectionStatus: TextView
    private lateinit var tvProgressLabel: TextView
    private lateinit var formatSelectorView: FormatSelectorView
    private lateinit var qualitySliderView: QualitySliderView
    private lateinit var etCustomWidth: EditText
    private lateinit var etCustomHeight: EditText
    private lateinit var etTargetKb: EditText
    private lateinit var switchAspectLock: SwitchCompat
    private lateinit var progressConvert: ProgressBar
    private lateinit var btnAutoRemoveBg: Button
    private lateinit var btnOfflineBg: Button
    private lateinit var btnConvert: Button
    private lateinit var btnSelectImage: Button
    private lateinit var btnSelectBatchImages: Button
    private lateinit var pdfSelectionContainer: View
    private lateinit var tvPdfSelectedCount: TextView
    private lateinit var rvPdfThumbs: RecyclerView
    private lateinit var pdfThumbAdapter: PdfThumbAdapter

    private lateinit var resizeButtons: Map<ResizeOption, Button>
    private lateinit var brushButtons: Map<ZoomableBeforeAfterView.BrushMode, Button>
    private lateinit var cardBgModeInfo: View
    private lateinit var cardBgTouchUp: View
    private lateinit var officeFormatButtons: Map<OfficeConverterHelper.OutputFormat, Button>
    private lateinit var actionButtons: List<Button>

    private val previewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var previewJob: Job? = null
    private var beforePreviewBitmap: Bitmap? = null
    private var sourceWidth = 0
    private var sourceHeight = 0
    private var currentQuality = 85
    private var currentFormat = ImageFormat.WEBP
    private var isUpdatingDimensionFields = false

    private var pendingPickerLabel: String = "Selected"
    private var pendingToolAction: (() -> Unit)? = null
    private var pendingCustomFolderUri: Uri? = null
    private var lastBgRemovedOutput: AutoBackgroundRemover.BgRemoveOutput? = null

    private val pickSaveFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            pendingCustomFolderUri = treeUri
            val action = pendingToolAction
            pendingToolAction = null
            action?.invoke()
        } else {
            pendingToolAction = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.homehub.app.ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tool_detail)

        val rawAction = intent.getStringExtra(EXTRA_TOOL_ACTION)
        actionType = runCatching { ToolActionType.valueOf(rawAction ?: "") }
            .getOrDefault(ToolActionType.COMPRESS_IMAGE)

        viewModel = ViewModelProvider(this)[ImageToolsViewModel::class.java]
        filePickerHelper = FilePickerHelper(
            caller = this,
            onImageSelected = { uri ->
                if (uri != null) {
                    ivPreview.setImageURI(uri)
                    tvPreviewPlaceholder.visibility = View.GONE
                    viewModel.onImagePicked(uri)
                }
            },
            onMultipleImagesSelected = { uris ->
                if (uris.isNotEmpty()) {
                    ivPreview.setImageURI(uris.first())
                    tvPreviewPlaceholder.visibility = View.GONE
                    viewModel.onImagesPicked(uris)
                }
            },
            onSingleFileSelected = { uri ->
                if (uri != null) {
                    viewModel.onFilesPicked(listOf(uri), pendingPickerLabel)
                }
            },
            onMultipleFilesSelected = { uris ->
                if (uris.isNotEmpty()) {
                    viewModel.onFilesPicked(uris, pendingPickerLabel)
                }
            }
        )

        setupUi()
        applyActionConfiguration()
        observeState()

        val sharedUris = getSharedUrisExtra(intent)
        if (!sharedUris.isNullOrEmpty()) {
            val mime = intent.getStringExtra(EXTRA_SHARED_MIME)
            if (mime?.startsWith("image/") == true) {
                ivPreview.setImageURI(sharedUris.first())
                tvPreviewPlaceholder.visibility = View.GONE
            }
            viewModel.handleSharedUris(sharedUris, mime)
        } else if (isImageAction(actionType)) {
            viewModel.restoreCachedImageIfAny()
        }
    }

    private fun isImageAction(type: ToolActionType): Boolean {
        return type == ToolActionType.COMPRESS_IMAGE ||
            type == ToolActionType.RESIZE_IMAGE ||
            type == ToolActionType.CONVERT_FORMAT ||
            type == ToolActionType.REMOVE_BACKGROUND
    }

    override fun setupUi() {
        tvDetailTitle = findViewById(R.id.tvDetailTitle)
        ivPreview = findViewById(R.id.ivPreview)
        beforeAfterView = findViewById(R.id.beforeAfterView)
        seekBeforeAfter = findViewById(R.id.seekBeforeAfter)
        tvOrigSize = findViewById(R.id.tvOrigSize)
        tvEstSize = findViewById(R.id.tvEstSize)
        etCustomWidth = findViewById(R.id.etCustomWidth)
        etCustomHeight = findViewById(R.id.etCustomHeight)
        etTargetKb = findViewById(R.id.etTargetKb)
        switchAspectLock = findViewById(R.id.switchAspectLock)
        pdfSelectionContainer = findViewById(R.id.pdfSelectionContainer)
        tvPdfSelectedCount = findViewById(R.id.tvPdfSelectedCount)
        rvPdfThumbs = findViewById(R.id.rvPdfThumbs)
        previewProcessor = ImageProcessorImpl(applicationContext)
        pdfThumbAdapter = PdfThumbAdapter(this)
        rvPdfThumbs.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvPdfThumbs.adapter = pdfThumbAdapter

        findViewById<Button>(R.id.btnClearPdfImages).setOnClickListener {
            viewModel.clearSelectedImages()
            beforeAfterView.clearBitmaps()
            beforePreviewBitmap?.takeIf { !it.isRecycled }?.recycle()
            beforePreviewBitmap = null
            tvPreviewPlaceholder.visibility = View.VISIBLE
            tvOrigSize.text = "Original: —"
            tvEstSize.text = "New: —"
        }

        val toolsScroll: View = findViewById(R.id.toolsScrollView)
        ViewCompat.setOnApplyWindowInsetsListener(toolsScroll) { v, insets ->
            val imeOrNav = insets.getInsets(WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, imeOrNav.bottom)
            insets
        }

        seekBeforeAfter.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    beforeAfterView.setSplitFraction(progress / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        beforeAfterView.onSplitChanged = { frac ->
            seekBeforeAfter.progress = (frac * 100f).roundToInt().coerceIn(2, 98)
        }

        tvPreviewPlaceholder = findViewById(R.id.tvPreviewPlaceholder)
        tvImageInfo = findViewById(R.id.tvImageInfo)
        tvQuotaBadge = findViewById(R.id.tvQuotaBadge)
        tvQuotaSummary = findViewById(R.id.tvQuotaSummary)
        tvSelectionStatus = findViewById(R.id.tvSelectionStatus)
        tvProgressLabel = findViewById(R.id.tvProgressLabel)
        formatSelectorView = findViewById(R.id.formatSelectorView)
        qualitySliderView = findViewById(R.id.qualitySliderView)
        progressConvert = findViewById(R.id.progressConvert)
        cardBgModeInfo = findViewById(R.id.cardBgModeInfo)
        cardBgTouchUp = findViewById(R.id.cardBgTouchUp)
        btnAutoRemoveBg = findViewById(R.id.btnAutoRemoveBg)
        btnOfflineBg = findViewById(R.id.btnOfflineBg)
        btnConvert = findViewById(R.id.btnConvert)
        btnSelectImage = findViewById(R.id.btnSelectImage)
        btnSelectBatchImages = findViewById(R.id.btnSelectBatchImages)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        resizeButtons = mapOf(
            ResizeOption.ORIGINAL to findViewById(R.id.btnResizeOriginal),
            ResizeOption.SMALL to findViewById(R.id.btnResizeSmall),
            ResizeOption.MEDIUM to findViewById(R.id.btnResizeMedium),
            ResizeOption.LARGE to findViewById(R.id.btnResizeLarge)
        )
        officeFormatButtons = mapOf(
            OfficeConverterHelper.OutputFormat.PDF to findViewById(R.id.btnOfficePdf),
            OfficeConverterHelper.OutputFormat.TXT to findViewById(R.id.btnOfficeTxt),
            OfficeConverterHelper.OutputFormat.CSV to findViewById(R.id.btnOfficeCsv)
        )

        val btnPickImagesForPdf: Button = findViewById(R.id.btnPickImagesForPdf)
        val btnCreatePdf: Button = findViewById(R.id.btnCreatePdf)
        val btnPickPdf: Button = findViewById(R.id.btnPickPdf)
        val btnExportPdfImages: Button = findViewById(R.id.btnExportPdfImages)
        val btnPickFilesForZip: Button = findViewById(R.id.btnPickFilesForZip)
        val btnCreateZip: Button = findViewById(R.id.btnCreateZip)
        val btnPickZipFile: Button = findViewById(R.id.btnPickZipFile)
        val btnExtractZip: Button = findViewById(R.id.btnExtractZip)
        val btnPickOfficeFile: Button = findViewById(R.id.btnPickOfficeFile)
        val btnConvertOffice: Button = findViewById(R.id.btnConvertOffice)

        actionButtons = listOf(
            btnAutoRemoveBg, btnOfflineBg, btnConvert, btnSelectImage, btnSelectBatchImages,
            btnCreatePdf, btnExportPdfImages, btnCreateZip, btnExtractZip, btnConvertOffice
        )

        btnSelectImage.setOnClickListener { filePickerHelper.launchImagePicker() }
        tvPreviewPlaceholder.setOnClickListener { filePickerHelper.launchImagePicker() }
        beforeAfterView.setOnClickListener {
            if (tvPreviewPlaceholder.visibility == View.VISIBLE) {
                filePickerHelper.launchImagePicker()
            }
        }
        btnSelectBatchImages.setOnClickListener { filePickerHelper.launchMultipleImagePicker() }

        formatSelectorView.onFormatSelected = {
            currentFormat = it
            viewModel.onFormatSelected(it)
            scheduleLivePreviewEstimate()
        }
        qualitySliderView.setQuality(85)
        qualitySliderView.onQualityChanged = {
            currentQuality = it
            viewModel.onQualityChanged(it)
            scheduleLivePreviewEstimate()
        }
        resizeButtons.forEach { (option, button) ->
            button.setOnClickListener {
                viewModel.onResizeOptionSelected(option)
                applyPresetToCustomFields(option)
                scheduleLivePreviewEstimate()
            }
        }

        etCustomWidth.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isUpdatingDimensionFields) return
                val w = s?.toString()?.toIntOrNull()
                if (w != null && w <= 0) {
                    etCustomWidth.error = "Must be > 0"
                }
                if (w != null && w > 0 && switchAspectLock.isChecked && sourceWidth > 0 && sourceHeight > 0) {
                    val h = ((w.toDouble() * sourceHeight) / sourceWidth).roundToInt().coerceAtLeast(1)
                    isUpdatingDimensionFields = true
                    etCustomHeight.setText(h.toString())
                    isUpdatingDimensionFields = false
                }
                viewModel.setCustomDimensions(w, etCustomHeight.text?.toString()?.toIntOrNull())
                scheduleLivePreviewEstimate()
            }
        })

        etCustomHeight.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isUpdatingDimensionFields) return
                val h = s?.toString()?.toIntOrNull()
                if (h != null && h <= 0) {
                    etCustomHeight.error = "Must be > 0"
                }
                if (h != null && h > 0 && switchAspectLock.isChecked && sourceWidth > 0 && sourceHeight > 0) {
                    val w = ((h.toDouble() * sourceWidth) / sourceHeight).roundToInt().coerceAtLeast(1)
                    isUpdatingDimensionFields = true
                    etCustomWidth.setText(w.toString())
                    isUpdatingDimensionFields = false
                }
                viewModel.setCustomDimensions(etCustomWidth.text?.toString()?.toIntOrNull(), h)
                scheduleLivePreviewEstimate()
            }
        })

        etTargetKb.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val kb = s?.toString()?.toIntOrNull()
                if (kb != null && kb <= 0) etTargetKb.error = "Must be > 0"
                viewModel.setTargetMaxKb(kb)
                scheduleLivePreviewEstimate()
            }
        })

        officeFormatButtons.forEach { (format, button) ->
            button.setOnClickListener { viewModel.onOfficeFormatSelected(format) }
        }

        brushButtons = mapOf(
            ZoomableBeforeAfterView.BrushMode.NONE to findViewById(R.id.btnBrushZoom),
            ZoomableBeforeAfterView.BrushMode.ERASE to findViewById(R.id.btnBrushErase),
            ZoomableBeforeAfterView.BrushMode.RESTORE to findViewById(R.id.btnBrushRestore)
        )
        styleChipGroup(brushButtons, ZoomableBeforeAfterView.BrushMode.NONE)
        brushButtons.forEach { (mode, btn) ->
            btn.setOnClickListener {
                beforeAfterView.brushMode = mode
                styleChipGroup(brushButtons, mode)
            }
        }
        findViewById<Button>(R.id.btnBrushUndo).setOnClickListener {
            beforeAfterView.undoBrush()
        }
        findViewById<SeekBar>(R.id.seekBrushSize).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                beforeAfterView.brushSizeDp = (10 + progress).toFloat()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        btnAutoRemoveBg.setOnClickListener {
            lastBgRemovedOutput = null
            cardBgTouchUp.visibility = View.GONE
            beforeAfterView.brushMode = ZoomableBeforeAfterView.BrushMode.NONE
            styleChipGroup(brushButtons, ZoomableBeforeAfterView.BrushMode.NONE)
            viewModel.onRemoveBackgroundClicked(forceOffline = false)
        }

        btnOfflineBg.setOnClickListener {
            if (beforePreviewBitmap == null) {
                IosDialogHelper.show(this, "No Image Selected", "Please select an image first.")
                return@setOnClickListener
            }
            val options = arrayOf("Offline Auto AI (On-Device)", "Manual Erase / Restore Brush")
            IosDialogHelper.showList(
                context = this,
                title = "Offline Cutout Mode",
                items = options
            ) { which ->
                when (which) {
                    0 -> {
                        lastBgRemovedOutput = null
                        cardBgTouchUp.visibility = View.GONE
                        beforeAfterView.brushMode = ZoomableBeforeAfterView.BrushMode.NONE
                        styleChipGroup(brushButtons, ZoomableBeforeAfterView.BrushMode.NONE)
                        viewModel.onRemoveBackgroundClicked(forceOffline = true)
                    }
                    1 -> openManualBrushOnly()
                }
            }
        }

        btnConvert.setOnClickListener {
            if (actionType == ToolActionType.REMOVE_BACKGROUND) {
                val editedBmp = beforeAfterView.getAfterBitmap()
                if (editedBmp == null) {
                    IosDialogHelper.show(this, "Remove Background", "Run Auto AI or Manual Brush first.")
                    return@setOnClickListener
                }
                confirmAndRunTool("Pictures/GuturGu/", allowCustomFolder = true) {
                    previewScope.launch {
                        setBusy(true)
                        val pngBytes = withContext(Dispatchers.Default) {
                            val out = java.io.ByteArrayOutputStream()
                            editedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                            out.toByteArray()
                        }
                        viewModel.onSaveTransparentPng(
                            bytes = pngBytes,
                            width = editedBmp.width,
                            height = editedBmp.height
                        )
                    }
                }
            } else {
                confirmAndRunTool("Pictures/GuturGu/", allowCustomFolder = true) { viewModel.onConvertClicked() }
            }
        }

        btnPickImagesForPdf.setOnClickListener { filePickerHelper.launchMultipleImagePicker() }
        btnCreatePdf.setOnClickListener {
            confirmAndRunTool("Documents/GuturGu/", allowCustomFolder = true) {
                val uri = pendingCustomFolderUri
                pendingCustomFolderUri = null
                viewModel.onImagesToPdfClicked(uri)
            }
        }

        btnPickPdf.setOnClickListener {
            pendingPickerLabel = "PDF selected"
            filePickerHelper.launchSingleFilePicker(arrayOf("application/pdf"))
        }
        btnExportPdfImages.setOnClickListener {
            confirmAndRunTool("Pictures/GuturGu/", allowCustomFolder = true) {
                val uri = pendingCustomFolderUri
                pendingCustomFolderUri = null
                viewModel.onPdfToImagesClicked(uri)
            }
        }

        btnPickFilesForZip.setOnClickListener {
            pendingPickerLabel = "Files to ZIP"
            filePickerHelper.launchMultipleFilesPicker(arrayOf("*/*"))
        }
        btnCreateZip.setOnClickListener {
            confirmAndRunTool("Documents/GuturGu/", allowCustomFolder = false) { viewModel.onZipFilesClicked() }
        }

        btnPickZipFile.setOnClickListener {
            pendingPickerLabel = "ZIP selected"
            filePickerHelper.launchSingleFilePicker(
                arrayOf("application/zip", "application/x-zip-compressed", "*/*")
            )
        }
        btnExtractZip.setOnClickListener {
            confirmAndRunTool("Documents/GuturGu/", allowCustomFolder = false) { viewModel.onUnzipFileClicked() }
        }

        btnPickOfficeFile.setOnClickListener {
            pendingPickerLabel = "Office file"
            filePickerHelper.launchSingleFilePicker(
                arrayOf(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "*/*"
                )
            )
        }
        btnConvertOffice.setOnClickListener {
            confirmAndRunTool("Documents/GuturGu/", allowCustomFolder = false) { viewModel.onConvertOfficeClicked() }
        }
    }

    private fun applyActionConfiguration() {
        val sectionImages: View = findViewById(R.id.sectionImages)
        val sectionPdf: View = findViewById(R.id.sectionPdf)
        val sectionZip: View = findViewById(R.id.sectionZip)
        val sectionOffice: View = findViewById(R.id.sectionOffice)

        val cardFormatQuality: View = findViewById(R.id.cardFormatQuality)
        val cardResize: View = findViewById(R.id.cardResize)
        val targetKbRow: View = findViewById(R.id.targetKbRow)
        val tvFormatQualityHeading: TextView = findViewById(R.id.tvFormatQualityHeading)

        val cardImagesToPdf: View = findViewById(R.id.cardImagesToPdf)
        val cardPdfToImages: View = findViewById(R.id.cardPdfToImages)
        val cardCreateZip: View = findViewById(R.id.cardCreateZip)
        val cardExtractZip: View = findViewById(R.id.cardExtractZip)

        sectionImages.visibility = View.GONE
        sectionPdf.visibility = View.GONE
        sectionZip.visibility = View.GONE
        sectionOffice.visibility = View.GONE

        when (actionType) {
            ToolActionType.COMPRESS_IMAGE -> {
                tvDetailTitle.text = "Compress Image"
                sectionImages.visibility = View.VISIBLE
                cardFormatQuality.visibility = View.VISIBLE
                formatSelectorView.visibility = View.GONE
                qualitySliderView.visibility = View.VISIBLE
                targetKbRow.visibility = View.VISIBLE
                tvFormatQualityHeading.text = "Compression & Target Size"
                cardResize.visibility = View.GONE
            }
            ToolActionType.RESIZE_IMAGE -> {
                tvDetailTitle.text = "Resize Image"
                sectionImages.visibility = View.VISIBLE
                cardFormatQuality.visibility = View.GONE
                cardResize.visibility = View.VISIBLE
            }
            ToolActionType.CONVERT_FORMAT -> {
                tvDetailTitle.text = "Convert Format"
                sectionImages.visibility = View.VISIBLE
                cardFormatQuality.visibility = View.VISIBLE
                formatSelectorView.visibility = View.VISIBLE
                qualitySliderView.visibility = View.VISIBLE
                targetKbRow.visibility = View.GONE
                tvFormatQualityHeading.text = "Output Format & Quality"
                cardResize.visibility = View.GONE
            }
            ToolActionType.PHOTOS_TO_PDF -> {
                tvDetailTitle.text = "Photos to PDF"
                sectionPdf.visibility = View.VISIBLE
                cardImagesToPdf.visibility = View.VISIBLE
                cardPdfToImages.visibility = View.GONE
            }
            ToolActionType.PDF_TO_IMAGES -> {
                tvDetailTitle.text = "PDF to Images"
                sectionPdf.visibility = View.VISIBLE
                cardImagesToPdf.visibility = View.GONE
                cardPdfToImages.visibility = View.VISIBLE
            }
            ToolActionType.CREATE_ZIP -> {
                tvDetailTitle.text = "Create ZIP"
                sectionZip.visibility = View.VISIBLE
                cardCreateZip.visibility = View.VISIBLE
                cardExtractZip.visibility = View.GONE
            }
            ToolActionType.EXTRACT_ZIP -> {
                tvDetailTitle.text = "Extract ZIP"
                sectionZip.visibility = View.VISIBLE
                cardCreateZip.visibility = View.GONE
                cardExtractZip.visibility = View.VISIBLE
            }
            ToolActionType.CONVERT_OFFICE -> {
                tvDetailTitle.text = "Office Converter"
                sectionOffice.visibility = View.VISIBLE
            }
            ToolActionType.REMOVE_BACKGROUND -> {
                tvDetailTitle.text = "Remove Background"
                sectionImages.visibility = View.VISIBLE
                cardFormatQuality.visibility = View.GONE
                cardResize.visibility = View.GONE
                btnSelectBatchImages.visibility = View.GONE
                cardBgModeInfo.visibility = View.VISIBLE
                btnAutoRemoveBg.visibility = View.VISIBLE
                btnOfflineBg.visibility = View.VISIBLE
                btnConvert.visibility = View.GONE
                btnConvert.text = "Save Transparent PNG"
            }
        }
    }

    private fun confirmAndRunTool(
        defaultLocation: String,
        allowCustomFolder: Boolean,
        action: () -> Unit
    ) {
        val options = if (allowCustomFolder) {
            arrayOf("Save to $defaultLocation", "Choose Custom Folder...")
        } else {
            arrayOf("Save to $defaultLocation")
        }
        IosDialogHelper.showList(
            context = this,
            title = "Where to Save?",
            items = options
        ) { which ->
            when (options[which]) {
                "Save to $defaultLocation" -> {
                    pendingCustomFolderUri = null
                    action()
                }
                "Choose Custom Folder..." -> {
                    pendingToolAction = action
                    pickSaveFolderLauncher.launch(null)
                }
            }
        }
    }

    override fun observeState() {
        viewModel.selectedFormatLive.observe(this) { format ->
            formatSelectorView.setSelectedFormat(format)
            qualitySliderView.setVisibleForFormat(format != ImageFormat.PNG)
        }

        viewModel.selectedResizeLive.observe(this) { selected ->
            styleChipGroup(resizeButtons, selected)
        }

        viewModel.selectedOfficeFormatLive.observe(this) { selected ->
            styleChipGroup(officeFormatButtons, selected)
        }

        viewModel.quotaState.observe(this) { quota ->
            tvQuotaBadge.text = "${quota.remainingToday} left"
            tvQuotaSummary.text = "${quota.remainingToday} of ${quota.dailyLimit} free conversions left today"
        }

        viewModel.batchInfo.observe(this) { info ->
            tvImageInfo.text = info
            tvSelectionStatus.text = info
            tvSelectionStatus.visibility = View.VISIBLE
        }

        viewModel.progressLabel.observe(this) { label ->
            tvProgressLabel.text = label
        }

        viewModel.selectedImageUrisLive.observe(this) { uris ->
            if (uris.isEmpty()) {
                pdfSelectionContainer.visibility = View.GONE
                pdfThumbAdapter.submitUris(emptyList())
            } else {
                pdfSelectionContainer.visibility = View.VISIBLE
                tvPdfSelectedCount.text = if (uris.size == 1) "1 image selected" else "${uris.size} images selected"
                pdfThumbAdapter.submitUris(uris)
            }
        }

        viewModel.sourceState.observe(this) { result ->
            when (result) {
                is Result.Loading -> tvImageInfo.text = "Inspecting image..."
                is Result.Success -> {
                    val src = result.data
                    sourceWidth = src.width
                    sourceHeight = src.height
                    val sizeLabel = if (src.sizeBytes > 0L) {
                        Formatter.formatShortFileSize(this, src.sizeBytes)
                    } else {
                        "Unknown size"
                    }
                    tvOrigSize.text = "Original: $sizeLabel"
                    tvImageInfo.text = "${src.displayName} • ${src.width}x${src.height} • $sizeLabel"

                    isUpdatingDimensionFields = true
                    etCustomWidth.setText(src.width.toString())
                    etCustomHeight.setText(src.height.toString())
                    isUpdatingDimensionFields = false
                    viewModel.setCustomDimensions(null, null)

                    val pickedUri = viewModel.selectedImageUrisLive.value?.firstOrNull()
                    if (pickedUri != null) {
                        loadBeforeAfterPreview(pickedUri)
                    }
                }
                is Result.Error -> {
                    tvImageInfo.text = result.message
                }
            }
        }

        viewModel.convertState.observe(this) { result ->
            when (result) {
                is Result.Loading -> setBusy(true)
                is Result.Success -> {
                    setBusy(false)
                    val out = result.data
                    val sizeLabel = Formatter.formatShortFileSize(this, out.sizeBytes)
                    val fileName = out.outputFileName ?: "Converted_${System.currentTimeMillis()}.${out.format.name.lowercase()}"
                    val customUri = pendingCustomFolderUri
                    pendingCustomFolderUri = null
                    if (customUri != null) {
                        val savedCustom = runCatching {
                            val root = DocumentFile.fromTreeUri(this, customUri) ?: return@runCatching false
                            val mime = when (out.format) {
                                ImageFormat.PNG -> "image/png"
                                ImageFormat.WEBP -> "image/webp"
                                else -> "image/jpeg"
                            }
                            val doc = root.createFile(mime, fileName) ?: return@runCatching false
                            contentResolver.openOutputStream(doc.uri)?.use { it.write(out.bytes) } ?: return@runCatching false
                            true
                        }.getOrDefault(false)
                        if (savedCustom && !out.outputUriString.isNullOrBlank()) {
                            runCatching { contentResolver.delete(Uri.parse(out.outputUriString), null, null) }
                        }
                        val folderName = com.homehub.app.LocalMediaScanner.getFolderDisplayName(this, customUri)
                        IosDialogHelper.show(
                            context = this,
                            title = if (savedCustom) "Saved to Folder" else "Saved to Gallery",
                            message = "$fileName\n${out.width}x${out.height} • $sizeLabel\nLocation: ${if (savedCustom) folderName else "Pictures/GuturGu/"}"
                        )
                    } else {
                        IosDialogHelper.show(
                            context = this,
                            title = "Saved to Gallery",
                            message = "$fileName\n${out.width}x${out.height} • $sizeLabel\nLocation: Pictures/GuturGu/"
                        )
                    }
                }
                is Result.Error -> {
                    setBusy(false)
                    IosDialogHelper.show(this, "Conversion Failed", result.message)
                }
            }
        }

        viewModel.fileToolState.observe(this) { result ->
            when (result) {
                is Result.Loading -> setBusy(true)
                is Result.Success -> {
                    setBusy(false)
                    val out = result.data
                    val sizeLabel = Formatter.formatShortFileSize(this, out.totalBytes)
                    val previewList = out.outputFileNames.take(4).joinToString("\n")
                    val more = if (out.outputFileNames.size > 4) {
                        "\n+${out.outputFileNames.size - 4} more files"
                    } else ""
                    IosDialogHelper.show(
                        context = this,
                        title = out.title,
                        message = "$previewList$more\n\nTotal: $sizeLabel\nLocation: ${out.locationLabel}"
                    )
                }
                is Result.Error -> {
                    setBusy(false)
                    IosDialogHelper.show(this, "Operation Failed", result.message)
                }
            }
        }

        viewModel.bgRemoveState.observe(this) { result ->
            when (result) {
                is Result.Loading -> setBusy(true)
                is Result.Success -> {
                    setBusy(false)
                    val out = result.data
                    lastBgRemovedOutput = out
                    beforeAfterView.setBitmaps(out.originalBitmap, out.bitmap)
                    val pngSize = Formatter.formatShortFileSize(this, out.pngBytes.size.toLong())
                    tvEstSize.text = "PNG: $pngSize"
                    cardBgTouchUp.visibility = View.VISIBLE
                    btnConvert.visibility = View.VISIBLE
                    btnConvert.text = "Save Transparent PNG"
                }
                is Result.Error -> {
                    setBusy(false)
                    if (result.message == AutoBackgroundRemover.ERR_NO_INTERNET) {
                        val fallbackOptions = arrayOf("Use Offline AI (No Data)", "Open Manual Brush")
                        IosDialogHelper.showList(
                            context = this,
                            title = "Internet Required for HD AI",
                            items = fallbackOptions
                        ) { which ->
                            if (which == 0) {
                                viewModel.onRemoveBackgroundClicked(forceOffline = true)
                            } else {
                                openManualBrushOnly()
                            }
                        }
                    } else {
                        IosDialogHelper.show(this, "Background Removal", result.message)
                    }
                }
            }
        }
    }

    private fun openManualBrushOnly() {
        val base = beforePreviewBitmap?.takeIf { !it.isRecycled } ?: return
        val mutableCopy = base.copy(Bitmap.Config.ARGB_8888, true) ?: return
        val origCopy = base.copy(Bitmap.Config.ARGB_8888, false) ?: return
        beforeAfterView.setBitmaps(origCopy, mutableCopy)
        beforeAfterView.brushMode = ZoomableBeforeAfterView.BrushMode.ERASE
        styleChipGroup(brushButtons, ZoomableBeforeAfterView.BrushMode.ERASE)
        cardBgTouchUp.visibility = View.VISIBLE
        btnConvert.visibility = View.VISIBLE
        btnConvert.text = "Save Transparent PNG"
    }

    private fun applyPresetToCustomFields(option: ResizeOption) {
        if (sourceWidth <= 0 || sourceHeight <= 0) return
        val maxDim = option.maxDimension
        val (targetW, targetH) = if (maxDim == null || max(sourceWidth, sourceHeight) <= maxDim) {
            sourceWidth to sourceHeight
        } else if (sourceWidth >= sourceHeight) {
            maxDim to ((maxDim.toDouble() * sourceHeight) / sourceWidth).roundToInt().coerceAtLeast(1)
        } else {
            ((maxDim.toDouble() * sourceWidth) / sourceHeight).roundToInt().coerceAtLeast(1) to maxDim
        }
        isUpdatingDimensionFields = true
        etCustomWidth.setText(targetW.toString())
        etCustomHeight.setText(targetH.toString())
        isUpdatingDimensionFields = false
        viewModel.setCustomDimensions(null, null)
    }

    private fun loadBeforeAfterPreview(uri: Uri) {
        previewJob?.cancel()
        previewJob = previewScope.launch {
            val decoded = withContext(Dispatchers.Default) {
                previewProcessor.decodeScreenFitBitmap(uri, 720)
            }
            if (decoded != null && !isFinishing && !isDestroyed) {
                val old = beforePreviewBitmap
                beforePreviewBitmap = decoded
                beforeAfterView.setBitmaps(decoded, null)
                if (old != null && old !== decoded && !old.isRecycled) {
                    old.recycle()
                }
                tvPreviewPlaceholder.visibility = View.GONE
                scheduleLivePreviewEstimate()
            }
        }
    }

    private fun scheduleLivePreviewEstimate() {
        if (actionType == ToolActionType.REMOVE_BACKGROUND) return
        val base = beforePreviewBitmap?.takeIf { !it.isRecycled } ?: return
        val outW = etCustomWidth.text?.toString()?.toIntOrNull()?.takeIf { it > 0 } ?: sourceWidth.coerceAtLeast(base.width)
        val outH = etCustomHeight.text?.toString()?.toIntOrNull()?.takeIf { it > 0 } ?: sourceHeight.coerceAtLeast(base.height)
        val targetKb = etTargetKb.text?.toString()?.toIntOrNull()?.takeIf { it > 0 }
        val fmt = currentFormat
        val q = currentQuality

        previewJob?.cancel()
        previewJob = previewScope.launch {
            delay(100L)
            val result = withContext(Dispatchers.Default) {
                previewProcessor.generatePreviewAndEstimate(
                    beforePreview = base,
                    targetFormat = fmt,
                    quality = q,
                    targetOutWidth = outW,
                    targetOutHeight = outH,
                    targetMaxKb = targetKb
                )
            }
            if (result != null && !isFinishing && !isDestroyed) {
                val (afterBmp, estBytes) = result
                beforeAfterView.updateAfterBitmap(afterBmp)
                tvEstSize.text = "New: ~${Formatter.formatShortFileSize(this@ToolDetailActivity, estBytes)}"
            }
        }
    }

    override fun onDestroy() {
        previewScope.cancel()
        beforeAfterView.clearBitmaps()
        beforePreviewBitmap?.takeIf { !it.isRecycled }?.recycle()
        beforePreviewBitmap = null
        if (::pdfThumbAdapter.isInitialized) {
            pdfThumbAdapter.release()
        }
        super.onDestroy()
    }

    private fun setBusy(busy: Boolean) {
        progressConvert.visibility = if (busy) View.VISIBLE else View.GONE
        tvProgressLabel.visibility = if (busy) View.VISIBLE else View.GONE
        actionButtons.forEach { it.isEnabled = !busy }
        btnConvert.text = when {
            busy -> "Processing..."
            actionType == ToolActionType.REMOVE_BACKGROUND -> "Save Transparent PNG"
            else -> "Convert & Save"
        }
    }

    private fun <T> styleChipGroup(map: Map<T, Button>, selected: T) {
        val activeColor = com.homehub.app.ModeManager.resolveThemeColor(
            this,
            R.attr.modePrimary,
            ContextCompat.getColor(this, R.color.accent_blue)
        )
        val mutedColor = ContextCompat.getColor(this, R.color.text_muted)
        map.forEach { (item, button) ->
            val isSelected = item == selected
            button.setTextColor(if (isSelected) activeColor else mutedColor)
            button.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            button.alpha = if (isSelected) 1f else 0.72f
        }
    }

    @Suppress("DEPRECATION")
    private fun getSharedUrisExtra(intent: Intent): ArrayList<Uri>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(EXTRA_SHARED_URIS, Uri::class.java)
        } else {
            intent.getParcelableArrayListExtra(EXTRA_SHARED_URIS)
        }
    }

    companion object {
        const val EXTRA_TOOL_ACTION = "extra_tool_action"
        const val EXTRA_SHARED_URIS = "extra_shared_uris"
        const val EXTRA_SHARED_MIME = "extra_shared_mime"
    }
}
