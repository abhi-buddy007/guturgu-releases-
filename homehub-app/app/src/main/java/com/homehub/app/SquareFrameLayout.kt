package com.homehub.app

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * 1:1 Square FrameLayout for edge-to-edge Google Photos grid thumbnails (both 1x1 and 2x2).
 */
class SquareFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }
}
