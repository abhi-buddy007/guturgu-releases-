package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Transparent overlay view for Pen, Highlighter, Eraser, and Text mark-up.
 * Stores strokes/text in normalized (0f..1f) coordinates relative to [imageBounds]
 * so they map cleanly onto the final cropped high-res bitmap on Save.
 */
class DrawingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class MarkupTool { PEN, HIGHLIGHTER, TEXT, ERASER }

    data class NormPoint(val x: Float, val y: Float)

    data class StrokeItem(
        val points: MutableList<NormPoint>,
        val color: Int,
        val strokeWidthNorm: Float,
        val alpha: Int,
        val isEraser: Boolean
    )

    data class TextItem(
        val text: String,
        val normX: Float,
        val normY: Float,
        val color: Int,
        val textSizeNorm: Float
    )

    sealed class MarkupEntry {
        data class Stroke(val data: StrokeItem) : MarkupEntry()
        data class Text(val data: TextItem) : MarkupEntry()
    }

    var isDrawingEnabled: Boolean = false
    var activeTool: MarkupTool = MarkupTool.PEN
    var activeColor: Int = Color.RED
    var strokeSizePx: Float = 14f

    var onTextTapListener: ((normX: Float, normY: Float) -> Unit)? = null
    var onMarkupChanged: (() -> Unit)? = null

    private val imageBounds = RectF()
    private val entries = mutableListOf<MarkupEntry>()
    private val redoEntries = mutableListOf<MarkupEntry>()
    private var currentStroke: StrokeItem? = null

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isFakeBoldText = true
    }

    private val clearXfer = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val tempPath = Path()

    fun setImageBounds(bounds: RectF) {
        imageBounds.set(bounds)
        invalidate()
    }

    fun hasEntries(): Boolean = entries.isNotEmpty()

    fun addTextEntry(text: String, normX: Float, normY: Float) {
        if (text.isBlank()) return
        val baseSize = (strokeSizePx.coerceIn(12f, 60f) * 2.2f)
        val refDim = minOf(imageBounds.width(), imageBounds.height()).coerceAtLeast(1f)
        entries.add(
            MarkupEntry.Text(
                TextItem(
                    text = text,
                    normX = normX.coerceIn(0f, 1f),
                    normY = normY.coerceIn(0f, 1f),
                    color = activeColor,
                    textSizeNorm = baseSize / refDim
                )
            )
        )
        redoEntries.clear()
        invalidate()
        onMarkupChanged?.invoke()
    }

    fun undoLast(): Boolean {
        if (entries.isEmpty()) return false
        redoEntries.add(entries.removeAt(entries.lastIndex))
        invalidate()
        return true
    }

    fun redoLast(): Boolean {
        if (redoEntries.isEmpty()) return false
        entries.add(redoEntries.removeAt(redoEntries.lastIndex))
        invalidate()
        return true
    }

    fun clearAll() {
        entries.clear()
        redoEntries.clear()
        currentStroke = null
        invalidate()
    }

    fun canUndo(): Boolean = entries.isNotEmpty()
    fun canRedo(): Boolean = redoEntries.isNotEmpty()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isDrawingEnabled || imageBounds.width() <= 0f || imageBounds.height() <= 0f) {
            return false
        }

        val normX = ((event.x - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f)
        val normY = ((event.y - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f)

        if (activeTool == MarkupTool.TEXT) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                onTextTapListener?.invoke(normX, normY)
                return true
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val refDim = minOf(imageBounds.width(), imageBounds.height()).coerceAtLeast(1f)
                val widthPx = when (activeTool) {
                    MarkupTool.HIGHLIGHTER -> (strokeSizePx * 2.4f).coerceAtLeast(20f)
                    MarkupTool.ERASER -> (strokeSizePx * 2.2f).coerceAtLeast(22f)
                    else -> strokeSizePx.coerceAtLeast(4f)
                }
                val alpha = if (activeTool == MarkupTool.HIGHLIGHTER) 100 else 255
                val stroke = StrokeItem(
                    points = mutableListOf(NormPoint(normX, normY)),
                    color = activeColor,
                    strokeWidthNorm = widthPx / refDim,
                    alpha = alpha,
                    isEraser = activeTool == MarkupTool.ERASER
                )
                currentStroke = stroke
                entries.add(MarkupEntry.Stroke(stroke))
                redoEntries.clear()
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                currentStroke?.points?.add(NormPoint(normX, normY))
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                currentStroke?.let {
                    if (it.points.size == 1) {
                        it.points.add(NormPoint(normX + 0.0005f, normY + 0.0005f))
                    }
                    onMarkupChanged?.invoke()
                }
                currentStroke = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty() || imageBounds.isEmpty) return

        val savedLayer = canvas.saveLayer(imageBounds, null)
        renderEntries(canvas, imageBounds.left, imageBounds.top, imageBounds.width(), imageBounds.height())
        canvas.restoreToCount(savedLayer)
    }

    /**
     * Renders all mark-up paths & text onto a target [Canvas] of [targetW] x [targetH]
     * (used during final high-res Save).
     */
    fun renderOntoBitmapCanvas(canvas: Canvas, targetW: Int, targetH: Int) {
        if (entries.isEmpty()) return
        val bounds = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        val savedLayer = canvas.saveLayer(bounds, null)
        renderEntries(canvas, 0f, 0f, targetW.toFloat(), targetH.toFloat())
        canvas.restoreToCount(savedLayer)
    }

    private fun renderEntries(
        canvas: Canvas,
        offsetX: Float,
        offsetY: Float,
        w: Float,
        h: Float
    ) {
        val refDim = minOf(w, h).coerceAtLeast(1f)
        for (entry in entries) {
            when (entry) {
                is MarkupEntry.Stroke -> {
                    val pts = entry.data.points
                    if (pts.isEmpty()) continue
                    drawPaint.xfermode = if (entry.data.isEraser) clearXfer else null
                    drawPaint.color = entry.data.color
                    drawPaint.alpha = if (entry.data.isEraser) 255 else entry.data.alpha
                    drawPaint.strokeWidth = (entry.data.strokeWidthNorm * refDim).coerceAtLeast(2f)

                    tempPath.reset()
                    val firstX = offsetX + pts[0].x * w
                    val firstY = offsetY + pts[0].y * h
                    tempPath.moveTo(firstX, firstY)
                    for (i in 1 until pts.size) {
                        val prevX = offsetX + pts[i - 1].x * w
                        val prevY = offsetY + pts[i - 1].y * h
                        val curX = offsetX + pts[i].x * w
                        val curY = offsetY + pts[i].y * h
                        tempPath.quadTo(prevX, prevY, (prevX + curX) / 2f, (prevY + curY) / 2f)
                    }
                    if (pts.size > 1) {
                        val last = pts.last()
                        tempPath.lineTo(offsetX + last.x * w, offsetY + last.y * h)
                    }
                    canvas.drawPath(tempPath, drawPaint)
                }

                is MarkupEntry.Text -> {
                    val item = entry.data
                    textPaint.color = item.color
                    textPaint.textSize = (item.textSizeNorm * refDim).coerceAtLeast(16f)
                    textPaint.setShadowLayer(4f, 1f, 1f, Color.argb(160, 0, 0, 0))
                    canvas.drawText(
                        item.text,
                        offsetX + item.normX * w,
                        offsetY + item.normY * h,
                        textPaint
                    )
                }
            }
        }
        drawPaint.xfermode = null
    }
}
