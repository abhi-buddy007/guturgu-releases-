package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.hypot

/**
 * Lightweight overlay view rendering native RadialGradient Vignette and Frame border
 * over [imageBounds] for real-time preview and final Save baking.
 */
class EditorEffectsOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val imageBounds = RectF()
    private var vignetteIntensity: Int = 0 // 0..100
    private var frameColor: Int? = null

    fun setImageBounds(bounds: RectF) {
        imageBounds.set(bounds)
        invalidate()
    }

    fun setEffects(vignette: Int, frameColor: Int?) {
        this.vignetteIntensity = vignette.coerceIn(0, 100)
        this.frameColor = frameColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageBounds.isEmpty) return
        renderEffects(canvas, imageBounds, vignetteIntensity, frameColor)
    }

    companion object {
        fun renderEffects(
            canvas: Canvas,
            bounds: RectF,
            vignetteIntensity: Int,
            frameColor: Int?
        ) {
            if (vignetteIntensity > 0) {
                val maxAlpha = (vignetteIntensity / 100f * 200f).toInt().coerceIn(0, 200)
                val cx = bounds.centerX()
                val cy = bounds.centerY()
                val radius = hypot(bounds.width() / 2f, bounds.height() / 2f).coerceAtLeast(1f)
                val gradient = RadialGradient(
                    cx,
                    cy,
                    radius,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb((maxAlpha * 0.35f).toInt(), 0, 0, 0),
                        Color.argb(maxAlpha, 0, 0, 0)
                    ),
                    floatArrayOf(0.42f, 0.78f, 1.0f),
                    Shader.TileMode.CLAMP
                )
                val vPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = gradient
                }
                canvas.drawRect(bounds, vPaint)
            }

            if (frameColor != null) {
                val strokeW = (minOf(bounds.width(), bounds.height()) * 0.035f).coerceAtLeast(6f)
                val fPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = frameColor
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                }
                val half = strokeW / 2f
                canvas.drawRect(
                    bounds.left + half,
                    bounds.top + half,
                    bounds.right - half,
                    bounds.bottom - half,
                    fPaint
                )
            }
        }
    }
}
