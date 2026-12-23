package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.homehub.app.R
import com.homehub.app.feature.imagetools.domain.model.ImageFormat

/**
 * Chip-style selector for choosing output [ImageFormat] (WebP / JPG / PNG).
 */
class FormatSelectorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private var selectedFormat: ImageFormat = ImageFormat.WEBP
    private val buttons = mutableMapOf<ImageFormat, Button>()
    var onFormatSelected: ((ImageFormat) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val entries = ImageFormat.values()
        entries.forEachIndexed { index, format ->
            val btn = Button(context).apply {
                text = format.name
                isAllCaps = false
                textSize = 13f
                setBackgroundResource(R.drawable.tab_item_bg)
                setOnClickListener {
                    setSelectedFormat(format)
                    onFormatSelected?.invoke(format)
                }
            }
            val lp = LayoutParams(0, dp(40), 1f).apply {
                if (index < entries.lastIndex) marginEnd = dp(8)
            }
            addView(btn, lp)
            buttons[format] = btn
        }
        updateVisualSelection()
    }

    fun setSelectedFormat(format: ImageFormat) {
        selectedFormat = format
        updateVisualSelection()
    }

    private fun updateVisualSelection() {
        val activeColor = com.homehub.app.ModeManager.resolveThemeColor(
            context,
            R.attr.modePrimary,
            ContextCompat.getColor(context, R.color.accent_blue)
        )
        val mutedColor = ContextCompat.getColor(context, R.color.text_muted)
        buttons.forEach { (format, button) ->
            val isSelected = format == selectedFormat
            button.setTextColor(if (isSelected) activeColor else mutedColor)
            button.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            button.alpha = if (isSelected) 1f else 0.72f
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
