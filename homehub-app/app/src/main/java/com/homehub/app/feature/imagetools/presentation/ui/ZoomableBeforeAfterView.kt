package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.homehub.app.R
import kotlin.math.abs
import kotlin.math.min

/**
 * Native Before/After split-comparison image view with pinch-to-zoom, single-finger pan,
 * double-tap zoom reset, checkerboard background, priority-isolated draggable divider,
 * and optional Erase / Restore touch-up brush for background removal refinement.
 */
class ZoomableBeforeAfterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class BrushMode {
        NONE,
        ERASE,
        RESTORE
    }

    private enum class TouchMode {
        NONE,
        SLIDER_DRAG,
        PAN_OR_ZOOM,
        BRUSH_DRAW
    }

    private var beforeBitmap: Bitmap? = null
    private var afterBitmap: Bitmap? = null
    private var splitFraction: Float = 0.5f

    var brushMode: BrushMode = BrushMode.NONE
        set(value) {
            field = value
            if (value != BrushMode.NONE && splitFraction > 0.05f) {
                splitFraction = 0.02f
                onSplitChanged?.invoke(splitFraction)
            }
            invalidate()
        }

    var brushSizeDp: Float = 26f
    var onSplitChanged: ((Float) -> Unit)? = null
    var onCutoutEdited: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val sliderHitRadiusPx = 50f * density
    private val accentColor: Int = resolveAccentColor()

    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val restorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val brushCursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2.2f * density
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(6f * density, 0f, 2f * density, Color.argb(110, 0, 0, 0))
    }
    private val handleIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 15, 23, 42)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val destRect = RectF()
    private val badgeRect = RectF()

    private val zoomMatrix = Matrix()
    private val inverseZoomMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val touchPoint = FloatArray(2)
    private var currentScale = 1f
    private var touchMode = TouchMode.NONE

    private var lastBrushX = -1f
    private var lastBrushY = -1f
    private var isBrushStrokeActive = false
    private val undoStack = ArrayDeque<Bitmap>()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (touchMode == TouchMode.SLIDER_DRAG || beforeBitmap == null) return false
                val nextScale = (currentScale * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
                val factor = nextScale / currentScale
                if (factor != 1f) {
                    zoomMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
                    currentScale = nextScale
                    clampTranslation()
                    invalidate()
                }
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (touchMode == TouchMode.SLIDER_DRAG || brushMode != BrushMode.NONE || beforeBitmap == null) {
                    return false
                }
                resetZoom()
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (touchMode != TouchMode.PAN_OR_ZOOM) return false
                if (currentScale <= 1.01f || scaleDetector.isInProgress) return false
                zoomMatrix.postTranslate(-distanceX, -distanceY)
                clampTranslation()
                invalidate()
                return true
            }
        }
    )

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        buildCheckerShader()
    }

    private fun resolveAccentColor(): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(R.attr.modePrimaryLight, tv, true)) {
            tv.data
        } else {
            Color.parseColor("#38BDF8")
        }
    }

    private fun buildCheckerShader() {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val c1 = if (isNight) Color.parseColor("#182032") else Color.parseColor("#E2E8F0")
        val c2 = if (isNight) Color.parseColor("#1F2A40") else Color.parseColor("#F8FAFC")
        val cell = (10f * density).toInt().coerceAtLeast(8)
        val tile = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val p = Paint()
        p.color = c1
        c.drawRect(0f, 0f, (cell * 2).toFloat(), (cell * 2).toFloat(), p)
        p.color = c2
        c.drawRect(cell.toFloat(), 0f, (cell * 2).toFloat(), cell.toFloat(), p)
        c.drawRect(0f, cell.toFloat(), cell.toFloat(), (cell * 2).toFloat(), p)
        checkerPaint.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    fun setBitmaps(before: Bitmap?, after: Bitmap?) {
        val oldBefore = beforeBitmap
        val oldAfter = afterBitmap
        val isNewSource = oldBefore !== before
        beforeBitmap = before
        afterBitmap = after?.let { ensureMutable(it) }
        if (oldBefore != null && oldBefore !== before && oldBefore !== after && !oldBefore.isRecycled) {
            oldBefore.recycle()
        }
        if (oldAfter != null && oldAfter !== after && oldAfter !== afterBitmap && oldAfter !== before && !oldAfter.isRecycled) {
            oldAfter.recycle()
        }
        clearUndoStack()
        refreshRestoreShader()
        if (isNewSource) {
            zoomMatrix.reset()
            currentScale = 1f
        }
        invalidate()
    }

    fun updateAfterBitmap(after: Bitmap?) {
        val oldAfter = afterBitmap
        afterBitmap = after?.let { ensureMutable(it) }
        if (oldAfter != null && oldAfter !== after && oldAfter !== afterBitmap && oldAfter !== beforeBitmap && !oldAfter.isRecycled) {
            oldAfter.recycle()
        }
        clearUndoStack()
        refreshRestoreShader()
        invalidate()
    }

    private fun ensureMutable(bmp: Bitmap): Bitmap {
        if (bmp.isMutable && bmp.config == Bitmap.Config.ARGB_8888) return bmp
        return bmp.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun refreshRestoreShader() {
        val src = beforeBitmap?.takeIf { !it.isRecycled }
        restorePaint.shader = if (src != null) {
            BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        } else {
            null
        }
    }

    fun canUndoBrush(): Boolean = undoStack.isNotEmpty()

    fun undoBrush(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        val old = afterBitmap
        afterBitmap = prev
        if (old != null && old !== prev && old !== beforeBitmap && !old.isRecycled) {
            old.recycle()
        }
        invalidate()
        onCutoutEdited?.invoke()
        return true
    }

    fun getAfterBitmap(): Bitmap? = afterBitmap?.takeIf { !it.isRecycled }

    fun setSplitFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0.02f, 0.98f)
        if (clamped != splitFraction) {
            splitFraction = clamped
            invalidate()
        }
    }

    fun resetZoom() {
        zoomMatrix.reset()
        currentScale = 1f
        invalidate()
    }

    private fun clearUndoStack() {
        while (undoStack.isNotEmpty()) {
            val b = undoStack.removeFirst()
            if (!b.isRecycled && b !== afterBitmap && b !== beforeBitmap) {
                b.recycle()
            }
        }
    }

    fun clearBitmaps() {
        clearUndoStack()
        val b = beforeBitmap
        val a = afterBitmap
        beforeBitmap = null
        afterBitmap = null
        restorePaint.shader = null
        if (b != null && !b.isRecycled) b.recycle()
        if (a != null && a !== b && !a.isRecycled) a.recycle()
        zoomMatrix.reset()
        currentScale = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        clearBitmaps()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (beforeBitmap == null) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (brushMode != BrushMode.NONE && afterBitmap != null) {
                    touchMode = TouchMode.BRUSH_DRAW
                    parent?.requestDisallowInterceptTouchEvent(true)
                    pushUndoSnapshot()
                    isBrushStrokeActive = true
                    lastBrushX = event.x
                    lastBrushY = event.y
                    applyBrushAtScreenPoint(event.x, event.y)
                    return true
                }
                val splitX = width * splitFraction
                if (abs(event.x - splitX) <= sliderHitRadiusPx) {
                    touchMode = TouchMode.SLIDER_DRAG
                    parent?.requestDisallowInterceptTouchEvent(true)
                    updateSplitFromTouch(event.x)
                    return true
                }
                touchMode = TouchMode.PAN_OR_ZOOM
                if (currentScale > 1.01f) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (touchMode != TouchMode.SLIDER_DRAG) {
                    touchMode = TouchMode.PAN_OR_ZOOM
                    isBrushStrokeActive = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (touchMode == TouchMode.SLIDER_DRAG) {
                    updateSplitFromTouch(event.x)
                    return true
                }
                if (touchMode == TouchMode.BRUSH_DRAW && event.pointerCount == 1) {
                    lastBrushX = event.x
                    lastBrushY = event.y
                    applyBrushAtScreenPoint(event.x, event.y)
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasBrush = touchMode == TouchMode.BRUSH_DRAW
                val wasSlider = touchMode == TouchMode.SLIDER_DRAG
                isBrushStrokeActive = false
                if (!wasSlider && !wasBrush) {
                    scaleDetector.onTouchEvent(event)
                    gestureDetector.onTouchEvent(event)
                }
                if (wasBrush) {
                    onCutoutEdited?.invoke()
                }
                touchMode = TouchMode.NONE
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }

        if (touchMode != TouchMode.SLIDER_DRAG && touchMode != TouchMode.BRUSH_DRAW) {
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            return true
        }

        return super.onTouchEvent(event)
    }

    private fun pushUndoSnapshot() {
        val current = afterBitmap?.takeIf { !it.isRecycled } ?: return
        val copy = current.copy(Bitmap.Config.ARGB_8888, true) ?: return
        undoStack.addLast(copy)
        while (undoStack.size > MAX_UNDO_STEPS) {
            val oldest = undoStack.removeFirst()
            if (!oldest.isRecycled) oldest.recycle()
        }
    }

    private fun applyBrushAtScreenPoint(screenX: Float, screenY: Float) {
        val target = afterBitmap?.takeIf { !it.isRecycled && it.isMutable } ?: return
        val before = beforeBitmap?.takeIf { !it.isRecycled } ?: return
        if (width <= 0 || height <= 0) return

        computeFitRect(before.width, before.height, destRect)
        if (!zoomMatrix.invert(inverseZoomMatrix)) return

        touchPoint[0] = screenX
        touchPoint[1] = screenY
        inverseZoomMatrix.mapPoints(touchPoint)

        val viewX = touchPoint[0]
        val viewY = touchPoint[1]
        if (destRect.width() <= 0f || destRect.height() <= 0f) return

        val bmpX = ((viewX - destRect.left) / destRect.width()) * target.width
        val bmpY = ((viewY - destRect.top) / destRect.height()) * target.height
        val radiusInBmp = ((brushSizeDp * density) / currentScale) * (target.width / destRect.width())

        val paint = if (brushMode == BrushMode.ERASE) erasePaint else restorePaint
        val c = Canvas(target)
        c.drawCircle(bmpX, bmpY, radiusInBmp.coerceAtLeast(2f), paint)
        invalidate()
    }

    private fun updateSplitFromTouch(x: Float) {
        val next = (x / width.coerceAtLeast(1).toFloat()).coerceIn(0.02f, 0.98f)
        splitFraction = next
        onSplitChanged?.invoke(next)
        invalidate()
    }

    private fun clampTranslation() {
        val before = beforeBitmap?.takeIf { !it.isRecycled } ?: return
        if (width <= 0 || height <= 0) return

        computeFitRect(before.width, before.height, destRect)
        zoomMatrix.getValues(matrixValues)

        val scale = matrixValues[Matrix.MSCALE_X].coerceAtLeast(MIN_SCALE)
        var transX = matrixValues[Matrix.MTRANS_X]
        var transY = matrixValues[Matrix.MTRANS_Y]

        val vw = width.toFloat()
        val vh = height.toFloat()
        val mappedW = destRect.width() * scale
        val mappedH = destRect.height() * scale

        transX = if (mappedW <= vw) {
            (vw - mappedW) / 2f - destRect.left * scale
        } else {
            val minX = vw - destRect.right * scale
            val maxX = -destRect.left * scale
            transX.coerceIn(minX, maxX)
        }

        transY = if (mappedH <= vh) {
            (vh - mappedH) / 2f - destRect.top * scale
        } else {
            val minY = vh - destRect.bottom * scale
            val maxY = -destRect.top * scale
            transY.coerceIn(minY, maxY)
        }

        matrixValues[Matrix.MTRANS_X] = transX
        matrixValues[Matrix.MTRANS_Y] = transY
        zoomMatrix.setValues(matrixValues)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), checkerPaint)

        val before = beforeBitmap?.takeIf { !it.isRecycled } ?: return
        val after = afterBitmap?.takeIf { !it.isRecycled } ?: before

        computeFitRect(before.width, before.height, destRect)
        val splitX = width * splitFraction

        // Left side: Before (Original) with shared zoom/pan matrix
        canvas.save()
        canvas.clipRect(0f, 0f, splitX, height.toFloat())
        canvas.concat(zoomMatrix)
        canvas.drawBitmap(before, null, destRect, bitmapPaint)
        canvas.restore()

        // Right side: After (Processed preview) with shared zoom/pan matrix
        canvas.save()
        canvas.clipRect(splitX, 0f, width.toFloat(), height.toFloat())
        canvas.concat(zoomMatrix)
        canvas.drawBitmap(after, null, destRect, bitmapPaint)
        canvas.restore()

        if (isBrushStrokeActive && lastBrushX >= 0f && lastBrushY >= 0f) {
            canvas.drawCircle(lastBrushX, lastBrushY, brushSizeDp * density, brushCursorPaint)
        }

        // Vertical divider + center circular handle (in screen coordinates)
        canvas.drawLine(splitX, 0f, splitX, height.toFloat(), linePaint)
        val cy = height / 2f
        val radius = 17f * density
        canvas.drawCircle(splitX, cy, radius, handleFillPaint)
        val textY = cy - (handleIconPaint.descent() + handleIconPaint.ascent()) / 2f
        canvas.drawText("↔", splitX, textY, handleIconPaint)

        // Before / After corner labels
        val pad = 10f * density
        drawCornerBadge(canvas, "Before", pad, pad)
        val afterW = badgeTextPaint.measureText("After") + 16f * density
        drawCornerBadge(canvas, "After", width - afterW - pad, pad)
    }

    private fun drawCornerBadge(canvas: Canvas, text: String, left: Float, top: Float) {
        val h = 22f * density
        val w = badgeTextPaint.measureText(text) + 16f * density
        badgeRect.set(left, top, left + w, top + h)
        canvas.drawRoundRect(badgeRect, 8f * density, 8f * density, badgeBgPaint)
        val baseline = top + h / 2f - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(text, left + 8f * density, baseline, badgeTextPaint)
    }

    private fun computeFitRect(bmpW: Int, bmpH: Int, out: RectF) {
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val scale = min(vw / bmpW.coerceAtLeast(1), vh / bmpH.coerceAtLeast(1))
        val dw = bmpW * scale
        val dh = bmpH * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        out.set(left, top, left + dw, top + dh)
    }

    companion object {
        private const val MIN_SCALE = 1f
        private const val MAX_SCALE = 5f
        private const val MAX_UNDO_STEPS = 8
    }
}
