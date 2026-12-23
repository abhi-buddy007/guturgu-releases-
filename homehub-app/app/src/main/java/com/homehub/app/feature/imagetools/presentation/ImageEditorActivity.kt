package com.homehub.app.feature.imagetools.presentation

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.R
import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.data.local.MediaStoreSaver
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import com.homehub.app.feature.imagetools.presentation.ui.CropOverlayView
import com.homehub.app.feature.imagetools.presentation.ui.DrawingView
import com.homehub.app.feature.imagetools.presentation.ui.EditorEffectsOverlayView
import com.homehub.app.feature.imagetools.presentation.ui.EditorFilterAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Google Photos-style Image Editor (Phase 1: Crop, Aspect, Rotate, Flip, Straighten, Undo/Redo, Reset, Save).
 * Uses native Android Canvas/Matrix/Bitmap with downscaled preview and full-res save on Dispatchers.Default.
 */
class ImageEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IMAGE_URI = "extra_image_uri"
        const val EXTRA_SAVED_URI = "extra_saved_uri"
        private const val PREVIEW_MAX_DIM = 1920
        private const val SAVE_MAX_DIM = 4096
    }

    private data class EditState(
        val rotationDeg: Int = 0,
        val flipH: Boolean = false,
        val straightenDeg: Float = 0f,
        val cropNorm: RectF = RectF(0f, 0f, 1f, 1f),
        val brightness: Int = 0,
        val contrast: Int = 0,
        val saturation: Int = 100,
        val filterIndex: Int = 0,
        val vignetteIntensity: Int = 0,
        val frameIndex: Int = 0
    ) {
        fun copyState(): EditState = EditState(
            rotationDeg, flipH, straightenDeg, RectF(cropNorm),
            brightness, contrast, saturation, filterIndex,
            vignetteIntensity, frameIndex
        )
    }

    private enum class EditorTab { CROP, ADJUST, MARKUP, TOOLS, FILTER }

    private lateinit var ivPreview: ImageView
    private lateinit var effectsOverlay: EditorEffectsOverlayView
    private lateinit var drawingView: DrawingView
    private lateinit var cropOverlay: CropOverlayView
    private lateinit var progressSaving: ProgressBar
    private lateinit var btnUndo: ImageButton
    private lateinit var btnRedo: ImageButton
    private lateinit var btnReset: TextView
    private lateinit var btnSave: TextView
    private lateinit var straightenBar: LinearLayout
    private lateinit var secondaryToolBar: LinearLayout
    private lateinit var adjustPanel: LinearLayout
    private lateinit var filterPanel: LinearLayout
    private lateinit var markupPanel: LinearLayout
    private lateinit var toolsPanel: LinearLayout
    private lateinit var tvStraightenAngle: TextView
    private lateinit var seekStraighten: SeekBar
    private lateinit var ivToolStraighten: ImageView
    private lateinit var tvToolStraighten: TextView
    private lateinit var seekBrightness: SeekBar
    private lateinit var seekContrast: SeekBar
    private lateinit var seekSaturation: SeekBar
    private lateinit var tvBrightnessVal: TextView
    private lateinit var tvContrastVal: TextView
    private lateinit var tvSaturationVal: TextView
    private lateinit var rvFilters: RecyclerView
    private lateinit var btnMarkupPen: TextView
    private lateinit var btnMarkupHighlighter: TextView
    private lateinit var btnMarkupText: TextView
    private lateinit var btnMarkupEraser: TextView
    private lateinit var markupColorsRow: LinearLayout
    private lateinit var seekMarkupSize: SeekBar
    private lateinit var seekVignette: SeekBar
    private lateinit var tvVignetteVal: TextView
    private lateinit var framesRow: LinearLayout
    private lateinit var ivTabCrop: ImageView
    private lateinit var tvTabCrop: TextView
    private lateinit var ivTabAdjust: ImageView
    private lateinit var tvTabAdjust: TextView
    private lateinit var ivTabMarkup: ImageView
    private lateinit var tvTabMarkup: TextView
    private lateinit var ivTabTools: ImageView
    private lateinit var tvTabTools: TextView
    private lateinit var ivTabFilter: ImageView
    private lateinit var tvTabFilter: TextView

    private val filterPresets = EditorFilterAdapter.defaultPresets()
    private lateinit var filterAdapter: EditorFilterAdapter
    private var activeTab = EditorTab.CROP

    private val frameOptions: List<Pair<String, Int?>> = listOf(
        "None" to null,
        "White" to Color.WHITE,
        "Black" to Color.BLACK,
        "Gold" to Color.parseColor("#D4AF37"),
        "Blue" to Color.parseColor("#8AB4F8"),
        "Coral" to Color.parseColor("#FF6B6B")
    )
    private val undoActionType = ArrayDeque<String>()
    private val redoActionType = ArrayDeque<String>()

    private var sourceUri: Uri? = null
    private var basePreviewBitmap: Bitmap? = null
    private var displayedPreviewBitmap: Bitmap? = null

    private var currentState = EditState()
    private val undoStack = ArrayDeque<EditState>()
    private val redoStack = ArrayDeque<EditState>()
    private var isSaving = false
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContentView(R.layout.activity_image_editor)

        val rootEditor = findViewById<View>(R.id.rootEditor)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootEditor) { _, insets ->
            val topBars = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            rootEditor.setPadding(
                maxOf(topBars.left, navBars.left),
                topBars.top,
                maxOf(topBars.right, navBars.right),
                navBars.bottom
            )
            insets
        }

        bindViews()
        setupListeners()

        val uriString = intent.getStringExtra(EXTRA_IMAGE_URI)
        sourceUri = when {
            !uriString.isNullOrBlank() -> Uri.parse(uriString)
            intent.data != null -> intent.data
            else -> null
        }

        val uri = sourceUri
        if (uri == null) {
            Toast.makeText(this, "No image to edit", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        loadPreview(uri)
    }

    private fun bindViews() {
        ivPreview = findViewById(R.id.ivEditorPreview)
        effectsOverlay = findViewById(R.id.effectsOverlay)
        drawingView = findViewById(R.id.drawingView)
        cropOverlay = findViewById(R.id.cropOverlay)
        progressSaving = findViewById(R.id.progressSaving)
        btnUndo = findViewById(R.id.btnUndo)
        btnRedo = findViewById(R.id.btnRedo)
        btnReset = findViewById(R.id.btnReset)
        btnSave = findViewById(R.id.btnSave)
        straightenBar = findViewById(R.id.straightenBar)
        secondaryToolBar = findViewById(R.id.secondaryToolBar)
        adjustPanel = findViewById(R.id.adjustPanel)
        filterPanel = findViewById(R.id.filterPanel)
        markupPanel = findViewById(R.id.markupPanel)
        toolsPanel = findViewById(R.id.toolsPanel)
        tvStraightenAngle = findViewById(R.id.tvStraightenAngle)
        seekStraighten = findViewById(R.id.seekStraighten)
        ivToolStraighten = findViewById(R.id.ivToolStraighten)
        tvToolStraighten = findViewById(R.id.tvToolStraighten)
        seekBrightness = findViewById(R.id.seekBrightness)
        seekContrast = findViewById(R.id.seekContrast)
        seekSaturation = findViewById(R.id.seekSaturation)
        tvBrightnessVal = findViewById(R.id.tvBrightnessVal)
        tvContrastVal = findViewById(R.id.tvContrastVal)
        tvSaturationVal = findViewById(R.id.tvSaturationVal)
        rvFilters = findViewById(R.id.rvFilters)
        btnMarkupPen = findViewById(R.id.btnMarkupPen)
        btnMarkupHighlighter = findViewById(R.id.btnMarkupHighlighter)
        btnMarkupText = findViewById(R.id.btnMarkupText)
        btnMarkupEraser = findViewById(R.id.btnMarkupEraser)
        markupColorsRow = findViewById(R.id.markupColorsRow)
        seekMarkupSize = findViewById(R.id.seekMarkupSize)
        seekVignette = findViewById(R.id.seekVignette)
        tvVignetteVal = findViewById(R.id.tvVignetteVal)
        framesRow = findViewById(R.id.framesRow)
        ivTabCrop = findViewById(R.id.ivTabCrop)
        tvTabCrop = findViewById(R.id.tvTabCrop)
        ivTabAdjust = findViewById(R.id.ivTabAdjust)
        tvTabAdjust = findViewById(R.id.tvTabAdjust)
        ivTabMarkup = findViewById(R.id.ivTabMarkup)
        tvTabMarkup = findViewById(R.id.tvTabMarkup)
        ivTabTools = findViewById(R.id.ivTabTools)
        tvTabTools = findViewById(R.id.tvTabTools)
        ivTabFilter = findViewById(R.id.ivTabFilter)
        tvTabFilter = findViewById(R.id.tvTabFilter)

        setupMarkupControls()
        setupToolsControls()

        filterAdapter = EditorFilterAdapter(filterPresets) { idx ->
            if (currentState.filterIndex != idx) {
                pushUndo(currentState)
                currentState = currentState.copy(filterIndex = idx)
                filterAdapter.setSelectedIndex(idx)
                applyPreviewColorFilter()
            }
        }
        rvFilters.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvFilters.adapter = filterAdapter

        updateUndoRedoUi()
        switchEditorTab(EditorTab.CROP)
    }

    private fun setupListeners() {
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        btnUndo.setOnClickListener { performUndo() }
        btnRedo.setOnClickListener { performRedo() }
        btnReset.setOnClickListener { performReset() }
        btnSave.setOnClickListener { saveEditedImage() }

        cropOverlay.onCropChanged = { newNorm ->
            if (newNorm != currentState.cropNorm) {
                pushUndo(currentState)
                currentState = currentState.copy(cropNorm = RectF(newNorm))
                updateUndoRedoUi()
            }
        }

        findViewById<View>(R.id.btnToolAspect).setOnClickListener { showAspectDialog() }
        findViewById<View>(R.id.btnToolRotate).setOnClickListener {
            pushUndo(currentState)
            currentState = currentState.copy(
                rotationDeg = (currentState.rotationDeg + 90) % 360,
                cropNorm = RectF(0f, 0f, 1f, 1f)
            )
            renderTransformedPreview()
        }
        findViewById<View>(R.id.btnToolFlip).setOnClickListener {
            pushUndo(currentState)
            currentState = currentState.copy(flipH = !currentState.flipH)
            renderTransformedPreview()
        }
        findViewById<View>(R.id.btnToolStraighten).setOnClickListener {
            val showing = straightenBar.visibility == View.VISIBLE
            straightenBar.visibility = if (showing) View.GONE else View.VISIBLE
            val tint = if (showing) Color.WHITE else Color.parseColor("#8AB4F8")
            ivToolStraighten.setColorFilter(tint)
            tvToolStraighten.setTextColor(if (showing) Color.parseColor("#E3E3E3") else tint)
        }

        var stateBeforeDrag: EditState? = null
        seekStraighten.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val angle = (progress - 45).toFloat()
                tvStraightenAngle.text = "${angle.roundToInt()}°"
                currentState = currentState.copy(straightenDeg = angle)
                renderTransformedPreview(updateHistory = false)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                stateBeforeDrag = currentState.copyState()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val prev = stateBeforeDrag
                if (prev != null && prev.straightenDeg != currentState.straightenDeg) {
                    pushUndo(prev)
                }
                stateBeforeDrag = null
            }
        })

        // Adjust sliders
        fun attachAdjustSlider(
            seekBar: SeekBar,
            onUpdate: (Int) -> Unit
        ) {
            var before: EditState? = null
            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    onUpdate(progress)
                    applyPreviewColorFilter()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    before = currentState.copyState()
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    val prev = before
                    if (prev != null && prev != currentState) {
                        pushUndo(prev)
                    }
                    before = null
                }
            })
        }

        attachAdjustSlider(seekBrightness) { p ->
            val v = p - 100
            currentState = currentState.copy(brightness = v)
            tvBrightnessVal.text = if (v > 0) "+$v" else "$v"
        }
        attachAdjustSlider(seekContrast) { p ->
            val v = p - 100
            currentState = currentState.copy(contrast = v)
            tvContrastVal.text = if (v > 0) "+$v" else "$v"
        }
        attachAdjustSlider(seekSaturation) { p ->
            currentState = currentState.copy(saturation = p)
            tvSaturationVal.text = "$p"
        }

        // Primary bottom tabs
        findViewById<View>(R.id.tabCrop).setOnClickListener { switchEditorTab(EditorTab.CROP) }
        findViewById<View>(R.id.tabAdjust).setOnClickListener { switchEditorTab(EditorTab.ADJUST) }
        findViewById<View>(R.id.tabMarkup).setOnClickListener { switchEditorTab(EditorTab.MARKUP) }
        findViewById<View>(R.id.tabTools).setOnClickListener { switchEditorTab(EditorTab.TOOLS) }
        findViewById<View>(R.id.tabFilter).setOnClickListener { switchEditorTab(EditorTab.FILTER) }
    }

    private fun setupMarkupControls() {
        val updateToolUi: (DrawingView.MarkupTool) -> Unit = { tool ->
            drawingView.activeTool = tool
            val active = Color.parseColor("#8AB4F8")
            val normal = Color.parseColor("#E3E3E3")
            btnMarkupPen.setTextColor(if (tool == DrawingView.MarkupTool.PEN) active else normal)
            btnMarkupHighlighter.setTextColor(if (tool == DrawingView.MarkupTool.HIGHLIGHTER) active else normal)
            btnMarkupText.setTextColor(if (tool == DrawingView.MarkupTool.TEXT) active else normal)
            btnMarkupEraser.setTextColor(if (tool == DrawingView.MarkupTool.ERASER) active else normal)
        }
        btnMarkupPen.setOnClickListener { updateToolUi(DrawingView.MarkupTool.PEN) }
        btnMarkupHighlighter.setOnClickListener { updateToolUi(DrawingView.MarkupTool.HIGHLIGHTER) }
        btnMarkupText.setOnClickListener { updateToolUi(DrawingView.MarkupTool.TEXT) }
        btnMarkupEraser.setOnClickListener { updateToolUi(DrawingView.MarkupTool.ERASER) }

        val colors = listOf(
            Color.RED, Color.WHITE, Color.BLACK,
            Color.parseColor("#8AB4F8"), Color.YELLOW, Color.GREEN, Color.parseColor("#FF9F0A")
        )
        val density = resources.displayMetrics.density
        val circleSize = (28 * density).toInt()
        val margin = (6 * density).toInt()
        val colorViews = mutableListOf<View>()

        fun refreshColorRings(selected: Int) {
            colorViews.forEachIndexed { idx, v ->
                val c = colors[idx]
                v.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(if (c == selected) 5 else 2, if (c == selected) Color.parseColor("#8AB4F8") else Color.parseColor("#55FFFFFF"))
                }
            }
        }

        colors.forEach { color ->
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(circleSize, circleSize).apply {
                    marginStart = margin
                    marginEnd = margin
                }
                setOnClickListener {
                    drawingView.activeColor = color
                    refreshColorRings(color)
                }
            }
            colorViews.add(v)
            markupColorsRow.addView(v)
        }
        refreshColorRings(drawingView.activeColor)

        seekMarkupSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                drawingView.strokeSizePx = (progress + 4).toFloat()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        drawingView.onTextTapListener = { normX, normY ->
            val input = EditText(this).apply {
                hint = "Enter text"
                setTextColor(Color.WHITE)
                setHintTextColor(Color.GRAY)
            }
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Add Text")
                .setView(input)
                .setPositiveButton("Add") { _, _ ->
                    val txt = input.text.toString().trim()
                    if (txt.isNotEmpty()) {
                        drawingView.addTextEntry(txt, normX, normY)
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        drawingView.onMarkupChanged = {
            undoActionType.addLast("MARKUP")
            if (undoActionType.size > 40) undoActionType.removeFirst()
            redoActionType.clear()
            updateUndoRedoUi()
        }
    }

    private fun setupToolsControls() {
        var beforeVignette: EditState? = null
        seekVignette.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                tvVignetteVal.text = "$progress%"
                currentState = currentState.copy(vignetteIntensity = progress)
                applyEffectsOverlay()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                beforeVignette = currentState.copyState()
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val prev = beforeVignette
                if (prev != null && prev.vignetteIntensity != currentState.vignetteIntensity) {
                    pushUndo(prev)
                }
                beforeVignette = null
            }
        })

        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (6 * density).toInt()
        frameOptions.forEachIndexed { idx, (label, _) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * density).toInt() }
                setOnClickListener {
                    if (currentState.frameIndex != idx) {
                        pushUndo(currentState)
                        currentState = currentState.copy(frameIndex = idx)
                        refreshFrameChips()
                        applyEffectsOverlay()
                    }
                }
            }
            framesRow.addView(chip)
        }
        refreshFrameChips()
    }

    private fun refreshFrameChips() {
        for (i in 0 until framesRow.childCount) {
            val chip = framesRow.getChildAt(i) as? TextView ?: continue
            val selected = i == currentState.frameIndex
            chip.setTextColor(if (selected) Color.parseColor("#041E49") else Color.parseColor("#E3E3E3"))
            chip.background = GradientDrawable().apply {
                cornerRadius = 16f * resources.displayMetrics.density
                setColor(if (selected) Color.parseColor("#8AB4F8") else Color.parseColor("#2A2A32"))
            }
        }
    }

    private fun applyEffectsOverlay() {
        val frameColor = frameOptions.getOrNull(currentState.frameIndex)?.second
        effectsOverlay.setEffects(currentState.vignetteIntensity, frameColor)
    }

    private fun loadPreview(uri: Uri) {
        progressSaving.visibility = View.VISIBLE
        activityScope.launch {
            val bmp = withContext(Dispatchers.Default) {
                decodeSampledBitmap(uri, PREVIEW_MAX_DIM)
            }
            progressSaving.visibility = View.GONE
            if (bmp == null) {
                Toast.makeText(this@ImageEditorActivity, "Failed to load image", Toast.LENGTH_SHORT).show()
                finish()
                return@launch
            }
            basePreviewBitmap = bmp
            val thumb = Bitmap.createScaledBitmap(bmp, 120, 120, true)
            filterAdapter.setThumbnailBitmap(thumb)
            renderTransformedPreview(updateHistory = false)
        }
    }

    private fun renderTransformedPreview(updateHistory: Boolean = true) {
        val base = basePreviewBitmap ?: return
        val stateSnapshot = currentState.copyState()
        activityScope.launch {
            val transformed = withContext(Dispatchers.Default) {
                applyTransformMatrix(base, stateSnapshot)
            }
            if (displayedPreviewBitmap != null && displayedPreviewBitmap != base && displayedPreviewBitmap != transformed) {
                displayedPreviewBitmap?.recycle()
            }
            displayedPreviewBitmap = transformed
            ivPreview.setImageBitmap(transformed)
            ivPreview.post {
                val bounds = computeDisplayedImageBounds(ivPreview, transformed)
                cropOverlay.setImageBounds(bounds, stateSnapshot.cropNorm)
                drawingView.setImageBounds(bounds)
                effectsOverlay.setImageBounds(bounds)
            }
            if (updateHistory) {
                updateUndoRedoUi()
            }
        }
    }

    private fun computeDisplayedImageBounds(imageView: ImageView, bitmap: Bitmap): RectF {
        val vw = (imageView.width - imageView.paddingLeft - imageView.paddingRight).toFloat()
        val vh = (imageView.height - imageView.paddingTop - imageView.paddingBottom).toFloat()
        if (vw <= 0f || vh <= 0f || bitmap.width <= 0 || bitmap.height <= 0) {
            return RectF()
        }
        val mapped = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        imageView.imageMatrix.mapRect(mapped)
        mapped.offset(imageView.paddingLeft.toFloat(), imageView.paddingTop.toFloat())
        mapped.left = mapped.left.coerceIn(0f, imageView.width.toFloat())
        mapped.top = mapped.top.coerceIn(0f, imageView.height.toFloat())
        mapped.right = mapped.right.coerceIn(mapped.left, imageView.width.toFloat())
        mapped.bottom = mapped.bottom.coerceIn(mapped.top, imageView.height.toFloat())
        return mapped
    }

    private fun applyTransformMatrix(source: Bitmap, state: EditState): Bitmap {
        if (state.rotationDeg == 0 && !state.flipH && state.straightenDeg == 0f) {
            return source
        }
        val matrix = Matrix().apply {
            if (state.flipH) {
                postScale(-1f, 1f)
            }
            val totalAngle = state.rotationDeg.toFloat() + state.straightenDeg
            if (totalAngle != 0f) {
                postRotate(totalAngle)
            }
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun pushUndo(previous: EditState) {
        undoStack.addLast(previous.copyState())
        if (undoStack.size > 20) undoStack.removeFirst()
        redoStack.clear()
        undoActionType.addLast("STATE")
        if (undoActionType.size > 40) undoActionType.removeFirst()
        redoActionType.clear()
        updateUndoRedoUi()
    }

    private fun performUndo() {
        val action = undoActionType.removeLastOrNull() ?: return
        if (action == "MARKUP") {
            if (drawingView.undoLast()) {
                redoActionType.addLast("MARKUP")
            }
            updateUndoRedoUi()
            return
        }
        if (undoStack.isEmpty()) return
        redoStack.addLast(currentState.copyState())
        redoActionType.addLast("STATE")
        currentState = undoStack.removeLast()
        syncControls()
        applyPreviewColorFilter()
        applyEffectsOverlay()
        renderTransformedPreview()
    }

    private fun performRedo() {
        val action = redoActionType.removeLastOrNull() ?: return
        if (action == "MARKUP") {
            if (drawingView.redoLast()) {
                undoActionType.addLast("MARKUP")
            }
            updateUndoRedoUi()
            return
        }
        if (redoStack.isEmpty()) return
        undoStack.addLast(currentState.copyState())
        undoActionType.addLast("STATE")
        currentState = redoStack.removeLast()
        syncControls()
        applyPreviewColorFilter()
        applyEffectsOverlay()
        renderTransformedPreview()
    }

    private fun performReset() {
        if (currentState == EditState() && !drawingView.hasEntries()) return
        pushUndo(currentState)
        currentState = EditState()
        drawingView.clearAll()
        cropOverlay.setAspectRatio(null)
        syncControls()
        applyPreviewColorFilter()
        applyEffectsOverlay()
        renderTransformedPreview()
    }

    private fun syncControls() {
        val deg = currentState.straightenDeg.roundToInt()
        tvStraightenAngle.text = "${deg}°"
        seekStraighten.progress = (deg + 45).coerceIn(0, 90)

        seekBrightness.progress = (currentState.brightness + 100).coerceIn(0, 200)
        tvBrightnessVal.text = if (currentState.brightness > 0) "+${currentState.brightness}" else "${currentState.brightness}"

        seekContrast.progress = (currentState.contrast + 100).coerceIn(0, 200)
        tvContrastVal.text = if (currentState.contrast > 0) "+${currentState.contrast}" else "${currentState.contrast}"

        seekSaturation.progress = currentState.saturation.coerceIn(0, 200)
        tvSaturationVal.text = "${currentState.saturation}"

        seekVignette.progress = currentState.vignetteIntensity.coerceIn(0, 100)
        tvVignetteVal.text = "${currentState.vignetteIntensity}%"

        filterAdapter.setSelectedIndex(currentState.filterIndex)
        refreshFrameChips()
    }

    private fun switchEditorTab(tab: EditorTab) {
        activeTab = tab
        cropOverlay.visibility = if (tab == EditorTab.CROP) View.VISIBLE else View.GONE
        secondaryToolBar.visibility = if (tab == EditorTab.CROP) View.VISIBLE else View.GONE
        if (tab != EditorTab.CROP) straightenBar.visibility = View.GONE
        adjustPanel.visibility = if (tab == EditorTab.ADJUST) View.VISIBLE else View.GONE
        markupPanel.visibility = if (tab == EditorTab.MARKUP) View.VISIBLE else View.GONE
        toolsPanel.visibility = if (tab == EditorTab.TOOLS) View.VISIBLE else View.GONE
        filterPanel.visibility = if (tab == EditorTab.FILTER) View.VISIBLE else View.GONE
        drawingView.isDrawingEnabled = (tab == EditorTab.MARKUP)

        val activeColor = Color.parseColor("#8AB4F8")
        val inactiveColor = Color.parseColor("#B0B0B5")
        ivTabCrop.setColorFilter(if (tab == EditorTab.CROP) activeColor else inactiveColor)
        tvTabCrop.setTextColor(if (tab == EditorTab.CROP) activeColor else inactiveColor)
        ivTabAdjust.setColorFilter(if (tab == EditorTab.ADJUST) activeColor else inactiveColor)
        tvTabAdjust.setTextColor(if (tab == EditorTab.ADJUST) activeColor else inactiveColor)
        ivTabMarkup.setColorFilter(if (tab == EditorTab.MARKUP) activeColor else inactiveColor)
        tvTabMarkup.setTextColor(if (tab == EditorTab.MARKUP) activeColor else inactiveColor)
        ivTabTools.setColorFilter(if (tab == EditorTab.TOOLS) activeColor else inactiveColor)
        tvTabTools.setTextColor(if (tab == EditorTab.TOOLS) activeColor else inactiveColor)
        ivTabFilter.setColorFilter(if (tab == EditorTab.FILTER) activeColor else inactiveColor)
        tvTabFilter.setTextColor(if (tab == EditorTab.FILTER) activeColor else inactiveColor)
    }

    private fun hasColorEdits(state: EditState): Boolean {
        return state.brightness != 0 || state.contrast != 0 || state.saturation != 100 || state.filterIndex != 0
    }

    private fun buildCombinedColorMatrix(state: EditState): ColorMatrix {
        val finalMatrix = ColorMatrix()
        val preset = filterPresets.getOrNull(state.filterIndex)
        if (preset != null) {
            finalMatrix.set(preset.matrixFactory())
        }

        if (state.saturation != 100) {
            val satMatrix = ColorMatrix().apply { setSaturation(state.saturation / 100f) }
            finalMatrix.postConcat(satMatrix)
        }

        if (state.contrast != 0 || state.brightness != 0) {
            val c = ((100f + state.contrast) / 100f).coerceAtLeast(0.05f)
            val translate = 128f * (1f - c) + state.brightness * 2.55f
            val bcMatrix = ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, translate,
                    0f, c, 0f, 0f, translate,
                    0f, 0f, c, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            finalMatrix.postConcat(bcMatrix)
        }
        return finalMatrix
    }

    private fun applyPreviewColorFilter() {
        if (!hasColorEdits(currentState)) {
            ivPreview.colorFilter = null
        } else {
            ivPreview.colorFilter = ColorMatrixColorFilter(buildCombinedColorMatrix(currentState))
        }
    }

    private fun updateUndoRedoUi() {
        val canUndo = undoActionType.isNotEmpty()
        val canRedo = redoActionType.isNotEmpty()
        btnUndo.isEnabled = canUndo
        btnUndo.alpha = if (canUndo) 1f else 0.35f
        btnRedo.isEnabled = canRedo
        btnRedo.alpha = if (canRedo) 1f else 0.35f
    }

    private fun showAspectDialog() {
        val labels = arrayOf("Free", "1:1 (Square)", "4:3", "3:4", "16:9", "9:16")
        val ratios = arrayOf<Float?>(null, 1f, 4f / 3f, 3f / 4f, 16f / 9f, 9f / 16f)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Aspect Ratio")
            .setItems(labels) { _, which ->
                cropOverlay.setAspectRatio(ratios[which])
            }
            .show()
    }

    private fun saveEditedImage() {
        if (isSaving) return
        val uri = sourceUri ?: return
        isSaving = true
        progressSaving.visibility = View.VISIBLE
        btnSave.isEnabled = false
        val stateSnapshot = currentState.copyState()
        stateSnapshot.cropNorm.set(cropOverlay.getNormalizedCropRect())

        activityScope.launch {
            val saveResult = withContext(Dispatchers.IO) {
                try {
                    val am = getSystemService(android.app.ActivityManager::class.java)
                    val maxDim = if (am?.isLowRamDevice == true) 2048 else SAVE_MAX_DIM
                    val fullRes = decodeSampledBitmap(uri, maxDim)
                        ?: return@withContext Result.Error("Failed to decode original image")
                    val transformed = applyTransformMatrix(fullRes, stateSnapshot)
                    if (transformed != fullRes) {
                        fullRes.recycle()
                    }
                    val norm = stateSnapshot.cropNorm
                    val cropX = (norm.left * transformed.width).roundToInt().coerceIn(0, transformed.width - 1)
                    val cropY = (norm.top * transformed.height).roundToInt().coerceIn(0, transformed.height - 1)
                    val cropW = ((norm.width()) * transformed.width).roundToInt().coerceIn(1, transformed.width - cropX)
                    val cropH = ((norm.height()) * transformed.height).roundToInt().coerceIn(1, transformed.height - cropY)

                    val croppedBitmap = if (cropX == 0 && cropY == 0 && cropW == transformed.width && cropH == transformed.height) {
                        transformed
                    } else {
                        Bitmap.createBitmap(transformed, cropX, cropY, cropW, cropH).also {
                            transformed.recycle()
                        }
                    }

                    val frameColor = frameOptions.getOrNull(stateSnapshot.frameIndex)?.second
                    val needsCanvasPass = hasColorEdits(stateSnapshot) ||
                        drawingView.hasEntries() ||
                        stateSnapshot.vignetteIntensity > 0 ||
                        frameColor != null

                    val finalBitmap = if (needsCanvasPass) {
                        val outBmp = Bitmap.createBitmap(croppedBitmap.width, croppedBitmap.height, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(outBmp)
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            if (hasColorEdits(stateSnapshot)) {
                                colorFilter = ColorMatrixColorFilter(buildCombinedColorMatrix(stateSnapshot))
                            }
                        }
                        canvas.drawBitmap(croppedBitmap, 0f, 0f, paint)
                        croppedBitmap.recycle()

                        // Step 4: Bake Mark-up paths & text
                        drawingView.renderOntoBitmapCanvas(canvas, outBmp.width, outBmp.height)

                        // Step 5: Bake Vignette & Frame
                        EditorEffectsOverlayView.renderEffects(
                            canvas,
                            RectF(0f, 0f, outBmp.width.toFloat(), outBmp.height.toFloat()),
                            stateSnapshot.vignetteIntensity,
                            frameColor
                        )
                        outBmp
                    } else {
                        croppedBitmap
                    }

                    val outStream = ByteArrayOutputStream()
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, 95, outStream)
                    val bytes = outStream.toByteArray()
                    val w = finalBitmap.width
                    val h = finalBitmap.height
                    finalBitmap.recycle()

                    MediaStoreSaver(applicationContext).save(
                        ImageResult(
                            bytes = bytes,
                            format = ImageFormat.JPG,
                            width = w,
                            height = h
                        )
                    )
                } catch (_: OutOfMemoryError) {
                    System.gc()
                    Result.Error("Image is too large for device memory")
                } catch (e: Exception) {
                    Result.Error(e.message ?: "Failed to save image")
                }
            }

            isSaving = false
            progressSaving.visibility = View.GONE
            btnSave.isEnabled = true

            when (saveResult) {
                is Result.Success -> {
                    Toast.makeText(this@ImageEditorActivity, "Saved to Pictures/GuturGu", Toast.LENGTH_SHORT).show()
                    val resultIntent = Intent().apply {
                        putExtra(EXTRA_SAVED_URI, saveResult.data.outputUriString)
                    }
                    setResult(RESULT_OK, resultIntent)
                    finish()
                }
                is Result.Error -> {
                    Toast.makeText(this@ImageEditorActivity, "Save failed: ${saveResult.message}", Toast.LENGTH_LONG).show()
                }
                else -> Unit
            }
        }
    }

    private fun decodeSampledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

            var inSample = 1
            val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
            while (maxSide / inSample > maxDim) {
                inSample *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = inSample }
            val raw = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val exifRotation = readExifRotation(uri)
            if (exifRotation == 0) return raw
            val matrix = Matrix().apply { postRotate(exifRotation.toFloat()) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                if (it != raw) raw.recycle()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activityScope.cancel()
        if (displayedPreviewBitmap != null && displayedPreviewBitmap != basePreviewBitmap) {
            displayedPreviewBitmap?.recycle()
        }
        basePreviewBitmap?.recycle()
        displayedPreviewBitmap = null
        basePreviewBitmap = null
    }
}
