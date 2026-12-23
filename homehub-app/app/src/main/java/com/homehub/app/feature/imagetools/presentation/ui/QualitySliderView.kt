package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.homehub.app.R

/**
 * Reusable quality slider (0-100, default 85) for lossy formats (JPG / WebP).
 */
class QualitySliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val labelView: TextView
    private val seekBar: SeekBar
    var onQualityChanged: ((Int) -> Unit)? = null

    init {
        orientation = VERTICAL
        labelView = TextView(context).apply {
            text = "Quality: 85%"
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_main))
        }
        seekBar = SeekBar(context).apply {
            max = 100
            progress = 85
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val effective = progress.coerceAtLeast(1)
                    labelView.text = "Quality: $effective%"
                    if (fromUser) {
                        onQualityChanged?.invoke(effective)
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        addView(labelView)
        addView(
            seekBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * resources.displayMetrics.density).toInt()
            }
        )
    }

    fun setQuality(quality: Int) {
        val clamped = quality.coerceIn(1, 100)
        seekBar.progress = clamped
        labelView.text = "Quality: $clamped%"
    }

    fun setVisibleForFormat(isLossy: Boolean) {
        visibility = if (isLossy) View.VISIBLE else View.GONE
    }
}
