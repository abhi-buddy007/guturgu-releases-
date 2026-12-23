package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Native Google Photos-style crop overlay with 3x3 rule-of-thirds grid,
 * dark outer scrim, corner brackets, and aspect ratio constraints.
 */
class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private enum class DragHandle {
        NONE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, LEFT, TOP, RIGHT, BOTTOM, MOVE
    }

    private val density = resources.displayMetrics.density
    private val touchSlopPx = max(50f, 28f * density)
    private val minCropPx = 48f * density
    private val cornerArmPx = 20f * density
    private val edgeBarHalfPx = 12f * density

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
    }

    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.SQUARE
    }

    private val scrimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }

    private val imageBounds = RectF()
    private val cropRect = RectF()
    private var aspectRatio: Float? = null

    private var activeHandle = DragHandle.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    var onCropChanged: ((RectF) -> Unit)? = null

    fun setImageBounds(bounds: RectF, preserveNormalized: RectF? = null) {
        imageBounds.set(bounds)
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) {
            cropRect.setEmpty()
            invalidate()
            return
        }
        if (preserveNormalized != null) {
            setNormalizedCropRect(preserveNormalized)
        } else {
            cropRect.set(imageBounds)
            invalidate()
        }
    }

    fun setAspectRatio(ratio: Float?) {
        aspectRatio = ratio
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) return
        if (ratio != null) {
            applyAspectRatioCentered(ratio)
        }
        invalidate()
        onCropChanged?.invoke(getNormalizedCropRect())
    }

    fun resetCrop() {
        aspectRatio = null
        if (!imageBounds.isEmpty) {
            cropRect.set(imageBounds)
        }
        invalidate()
    }

    fun getNormalizedCropRect(): RectF {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f || cropRect.isEmpty) {
            return RectF(0f, 0f, 1f, 1f)
        }
        return RectF(
            ((cropRect.left - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f),
            ((cropRect.top - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f),
            ((cropRect.right - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f),
            ((cropRect.bottom - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f)
        )
    }

    fun setNormalizedCropRect(norm: RectF) {
        if (imageBounds.width() <= 0f || imageBounds.height() <= 0f) return
        val l = imageBounds.left + norm.left.coerceIn(0f, 1f) * imageBounds.width()
        val t = imageBounds.top + norm.top.coerceIn(0f, 1f) * imageBounds.height()
        val r = imageBounds.left + norm.right.coerceIn(0f, 1f) * imageBounds.width()
        val b = imageBounds.top + norm.bottom.coerceIn(0f, 1f) * imageBounds.height()
        cropRect.set(min(l, r), min(t, b), max(l, r), max(t, b))
        invalidate()
    }

    private fun applyAspectRatioCentered(ratio: Float) {
        val cx = cropRect.centerX()
        val cy = cropRect.centerY()
        var w = cropRect.width().coerceAtLeast(minCropPx)
        var h = w / ratio
        if (h > imageBounds.height()) {
            h = imageBounds.height()
            w = h * ratio
        }
        if (w > imageBounds.width()) {
            w = imageBounds.width()
            h = w / ratio
        }
        val left = (cx - w / 2f).coerceIn(imageBounds.left, imageBounds.right - w)
        val top = (cy - h / 2f).coerceIn(imageBounds.top, imageBounds.bottom - h)
        cropRect.set(left, top, left + w, top + h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cropRect.isEmpty) return

        // Dark outer scrim using EVEN_ODD path
        scrimPath.reset()
        scrimPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        scrimPath.addRect(cropRect, Path.Direction.CW)
        canvas.drawPath(scrimPath, scrimPaint)

        // 3x3 Rule-of-Thirds Grid
        val wThird = cropRect.width() / 3f
        val hThird = cropRect.height() / 3f
        for (i in 1..2) {
            val x = cropRect.left + wThird * i
            canvas.drawLine(x, cropRect.top, x, cropRect.bottom, gridPaint)
            val y = cropRect.top + hThird * i
            canvas.drawLine(cropRect.left, y, cropRect.right, y, gridPaint)
        }

        // White crop border
        canvas.drawRect(cropRect, borderPaint)

        // Thick L-shaped corner brackets
        val arm = min(cornerArmPx, min(cropRect.width(), cropRect.height()) * 0.4f)
        // Top-left
        canvas.drawLine(cropRect.left, cropRect.top, cropRect.left + arm, cropRect.top, cornerPaint)
        canvas.drawLine(cropRect.left, cropRect.top, cropRect.left, cropRect.top + arm, cornerPaint)
        // Top-right
        canvas.drawLine(cropRect.right - arm, cropRect.top, cropRect.right, cropRect.top, cornerPaint)
        canvas.drawLine(cropRect.right, cropRect.top, cropRect.right, cropRect.top + arm, cornerPaint)
        // Bottom-left
        canvas.drawLine(cropRect.left, cropRect.bottom - arm, cropRect.left, cropRect.bottom, cornerPaint)
        canvas.drawLine(cropRect.left, cropRect.bottom, cropRect.left + arm, cropRect.bottom, cornerPaint)
        // Bottom-right
        canvas.drawLine(cropRect.right - arm, cropRect.bottom, cropRect.right, cropRect.bottom, cornerPaint)
        canvas.drawLine(cropRect.right, cropRect.bottom - arm, cropRect.right, cropRect.bottom, cornerPaint)

        // Edge midpoint bars
        val midX = cropRect.centerX()
        val midY = cropRect.centerY()
        val bar = min(edgeBarHalfPx, min(cropRect.width(), cropRect.height()) * 0.18f)
        canvas.drawLine(midX - bar, cropRect.top, midX + bar, cropRect.top, cornerPaint)
        canvas.drawLine(midX - bar, cropRect.bottom, midX + bar, cropRect.bottom, cornerPaint)
        canvas.drawLine(cropRect.left, midY - bar, cropRect.left, midY + bar, cornerPaint)
        canvas.drawLine(cropRect.right, midY - bar, cropRect.right, midY + bar, cornerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (cropRect.isEmpty) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeHandle = detectHandle(event.x, event.y)
                if (activeHandle == DragHandle.NONE) return false
                lastTouchX = event.x
                lastTouchY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeHandle == DragHandle.NONE) return false
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                lastTouchX = event.x
                lastTouchY = event.y
                updateCropRect(dx, dy)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activeHandle != DragHandle.NONE) {
                    activeHandle = DragHandle.NONE
                    onCropChanged?.invoke(getNormalizedCropRect())
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun detectHandle(x: Float, y: Float): DragHandle {
        val nearLeft = abs(x - cropRect.left) <= touchSlopPx
        val nearRight = abs(x - cropRect.right) <= touchSlopPx
        val nearTop = abs(y - cropRect.top) <= touchSlopPx
        val nearBottom = abs(y - cropRect.bottom) <= touchSlopPx

        return when {
            nearLeft && nearTop -> DragHandle.TOP_LEFT
            nearRight && nearTop -> DragHandle.TOP_RIGHT
            nearLeft && nearBottom -> DragHandle.BOTTOM_LEFT
            nearRight && nearBottom -> DragHandle.BOTTOM_RIGHT
            nearLeft && y in cropRect.top..cropRect.bottom -> DragHandle.LEFT
            nearRight && y in cropRect.top..cropRect.bottom -> DragHandle.RIGHT
            nearTop && x in cropRect.left..cropRect.right -> DragHandle.TOP
            nearBottom && x in cropRect.left..cropRect.right -> DragHandle.BOTTOM
            cropRect.contains(x, y) -> DragHandle.MOVE
            else -> DragHandle.NONE
        }
    }

    private fun updateCropRect(dx: Float, dy: Float) {
        if (activeHandle == DragHandle.MOVE) {
            val clampedDx = dx.coerceIn(imageBounds.left - cropRect.left, imageBounds.right - cropRect.right)
            val clampedDy = dy.coerceIn(imageBounds.top - cropRect.top, imageBounds.bottom - cropRect.bottom)
            cropRect.offset(clampedDx, clampedDy)
            return
        }

        var l = cropRect.left
        var t = cropRect.top
        var r = cropRect.right
        var b = cropRect.bottom

        when (activeHandle) {
            DragHandle.TOP_LEFT -> {
                l = (l + dx).coerceIn(imageBounds.left, r - minCropPx)
                t = (t + dy).coerceIn(imageBounds.top, b - minCropPx)
            }
            DragHandle.TOP_RIGHT -> {
                r = (r + dx).coerceIn(l + minCropPx, imageBounds.right)
                t = (t + dy).coerceIn(imageBounds.top, b - minCropPx)
            }
            DragHandle.BOTTOM_LEFT -> {
                l = (l + dx).coerceIn(imageBounds.left, r - minCropPx)
                b = (b + dy).coerceIn(t + minCropPx, imageBounds.bottom)
            }
            DragHandle.BOTTOM_RIGHT -> {
                r = (r + dx).coerceIn(l + minCropPx, imageBounds.right)
                b = (b + dy).coerceIn(t + minCropPx, imageBounds.bottom)
            }
            DragHandle.LEFT -> l = (l + dx).coerceIn(imageBounds.left, r - minCropPx)
            DragHandle.RIGHT -> r = (r + dx).coerceIn(l + minCropPx, imageBounds.right)
            DragHandle.TOP -> t = (t + dy).coerceIn(imageBounds.top, b - minCropPx)
            DragHandle.BOTTOM -> b = (b + dy).coerceIn(t + minCropPx, imageBounds.bottom)
            else -> Unit
        }

        val ratio = aspectRatio
        if (ratio != null) {
            when (activeHandle) {
                DragHandle.TOP_LEFT -> {
                    if (abs(dx) >= abs(dy)) {
                        val h = ((r - l) / ratio).coerceAtLeast(minCropPx)
                        t = (b - h).coerceAtLeast(imageBounds.top)
                        l = r - (b - t) * ratio
                    } else {
                        val w = ((b - t) * ratio).coerceAtLeast(minCropPx)
                        l = (r - w).coerceAtLeast(imageBounds.left)
                        t = b - (r - l) / ratio
                    }
                }
                DragHandle.BOTTOM_LEFT -> {
                    if (abs(dx) >= abs(dy)) {
                        val h = ((r - l) / ratio).coerceAtLeast(minCropPx)
                        b = (t + h).coerceAtMost(imageBounds.bottom)
                        l = r - (b - t) * ratio
                    } else {
                        val w = ((b - t) * ratio).coerceAtLeast(minCropPx)
                        l = (r - w).coerceAtLeast(imageBounds.left)
                        b = t + (r - l) / ratio
                    }
                }
                DragHandle.LEFT -> {
                    val h = ((r - l) / ratio).coerceAtLeast(minCropPx)
                    b = (t + h).coerceAtMost(imageBounds.bottom)
                    l = r - (b - t) * ratio
                }
                DragHandle.TOP_RIGHT -> {
                    if (abs(dx) >= abs(dy)) {
                        val h = ((r - l) / ratio).coerceAtLeast(minCropPx)
                        t = (b - h).coerceAtLeast(imageBounds.top)
                        r = l + (b - t) * ratio
                    } else {
                        val w = ((b - t) * ratio).coerceAtLeast(minCropPx)
                        r = (l + w).coerceAtMost(imageBounds.right)
                        t = b - (r - l) / ratio
                    }
                }
                DragHandle.BOTTOM_RIGHT -> {
                    if (abs(dx) >= abs(dy)) {
                        val h = ((r - l) / ratio).coerceAtLeast(minCropPx)
                        b = (t + h).coerceAtMost(imageBounds.bottom)
                        r = l + (b - t) * ratio
                    } else {
                        val w = ((b - t) * ratio).coerceAtLeast(minCropPx)
                        r = (l + w).coerceAtMost(imageBounds.right)
                        b = t + (r - l) / ratio
                    }
                }
                DragHandle.RIGHT -> {
                    val h = ((r - l) / ratio).coerceAtLeast(minCropPx)
                    b = (t + h).coerceAtMost(imageBounds.bottom)
                    r = l + (b - t) * ratio
                }
                DragHandle.TOP -> {
                    val h = b - t
                    val w = (h * ratio).coerceAtLeast(minCropPx)
                    val cx = (l + r) / 2f
                    l = (cx - w / 2f).coerceAtLeast(imageBounds.left)
                    r = (l + w).coerceAtMost(imageBounds.right)
                    t = b - (r - l) / ratio
                }
                DragHandle.BOTTOM -> {
                    val h = b - t
                    val w = (h * ratio).coerceAtLeast(minCropPx)
                    val cx = (l + r) / 2f
                    l = (cx - w / 2f).coerceAtLeast(imageBounds.left)
                    r = (l + w).coerceAtMost(imageBounds.right)
                    b = t + (r - l) / ratio
                }
                else -> Unit
            }
        }

        cropRect.set(
            l.coerceIn(imageBounds.left, imageBounds.right - minCropPx),
            t.coerceIn(imageBounds.top, imageBounds.bottom - minCropPx),
            r.coerceIn(imageBounds.left + minCropPx, imageBounds.right),
            b.coerceIn(imageBounds.top + minCropPx, imageBounds.bottom)
        )
    }
}
