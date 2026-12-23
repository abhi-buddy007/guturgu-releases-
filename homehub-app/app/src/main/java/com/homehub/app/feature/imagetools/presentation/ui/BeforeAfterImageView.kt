package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import com.homehub.app.R
import kotlin.math.min

/**
 * Lightweight native Before/After split-comparison image view with a checkerboard background,
 * draggable vertical divider, and safe bitmap lifecycle management.
 */
class BeforeAfterImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var beforeBitmap: Bitmap? = null
    private var afterBitmap: Bitmap? = null
    private var splitFraction: Float = 0.5f

    var onSplitChanged: ((Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val accentColor: Int = resolveAccentColor()

    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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
        beforeBitmap = before
        afterBitmap = after
        if (oldBefore != null && oldBefore !== before && oldBefore !== after && !oldBefore.isRecycled) {
            oldBefore.recycle()
        }
        if (oldAfter != null && oldAfter !== after && oldAfter !== before && !oldAfter.isRecycled) {
            oldAfter.recycle()
        }
        invalidate()
    }

    fun updateAfterBitmap(after: Bitmap?) {
        val oldAfter = afterBitmap
        afterBitmap = after
        if (oldAfter != null && oldAfter !== after && oldAfter !== beforeBitmap && !oldAfter.isRecycled) {
            oldAfter.recycle()
        }
        invalidate()
    }

    fun setSplitFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0.02f, 0.98f)
        if (clamped != splitFraction) {
            splitFraction = clamped
            invalidate()
        }
    }

    fun clearBitmaps() {
        val b = beforeBitmap
        val a = afterBitmap
        beforeBitmap = null
        afterBitmap = null
        if (b != null && !b.isRecycled) b.recycle()
        if (a != null && a !== b && !a.isRecycled) a.recycle()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        clearBitmaps()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (beforeBitmap == null) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val next = (event.x / width.coerceAtLeast(1).toFloat()).coerceIn(0.02f, 0.98f)
                splitFraction = next
                onSplitChanged?.invoke(next)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), checkerPaint)

        val before = beforeBitmap?.takeIf { !it.isRecycled } ?: return
        val after = afterBitmap?.takeIf { !it.isRecycled } ?: before

        computeFitRect(before.width, before.height, destRect)
        val splitX = width * splitFraction

        // Left side: Before (Original)
        canvas.save()
        canvas.clipRect(0f, 0f, splitX, height.toFloat())
        canvas.drawBitmap(before, null, destRect, bitmapPaint)
        canvas.restore()

        // Right side: After (Processed preview)
        canvas.save()
        canvas.clipRect(splitX, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(after, null, destRect, bitmapPaint)
        canvas.restore()

        // Vertical divider + center circular handle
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
}
