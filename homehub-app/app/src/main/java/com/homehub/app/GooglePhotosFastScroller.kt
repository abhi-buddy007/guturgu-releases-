package com.homehub.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * Google Photos style right-edge fast scrubber with circular drag thumb,
 * floating "MMM yyyy" date pill, and year markers.
 */
class GooglePhotosFastScroller @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var recyclerView: RecyclerView? = null
    private var swipeRefresh: SwipeRefreshLayout? = null
    private var dateProvider: ((Int) -> String)? = null
    private var yearMarkersProvider: (() -> List<Pair<Float, String>>)? = null

    private val density = resources.displayMetrics.density
    private val thumbRadius = 19f * density
    private val thumbRightMargin = 8f * density
    private val touchSlopWidth = 52f * density
    private val topPadding = 16f * density
    private val bottomPadding = 92f * density

    private var thumbCenterY = topPadding + thumbRadius
    private var isDragging = false
    private var currentDateLabel = ""
    private var yearMarkers: List<Pair<Float, String>> = emptyList()

    private val hideRunnable = Runnable {
        if (!isDragging) {
            animate().alpha(0f).setDuration(260L).start()
        }
    }

    private val thumbBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E622242C")
        style = Paint.Style.FILL
    }
    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val bubbleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EA1E2028")
        style = Paint.Style.FILL
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val yearBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC1B1D24")
        style = Paint.Style.FILL
    }
    private val yearTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E5E7EB")
        textSize = 11f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val tmpRect = RectF()
    private val tmpPath = Path()

    init {
        alpha = 0f
    }

    fun attach(
        rv: RecyclerView,
        swipe: SwipeRefreshLayout? = null,
        onDateForPos: (Int) -> String,
        onYearMarkers: () -> List<Pair<Float, String>>
    ) {
        recyclerView = rv
        swipeRefresh = swipe
        dateProvider = onDateForPos
        yearMarkersProvider = onYearMarkers

        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (!isDragging && dy != 0) {
                    syncThumbFromRecyclerView()
                    showTemporarily()
                }
            }
        })
    }

    private fun showTemporarily() {
        val rv = recyclerView ?: return
        if (rv.computeVerticalScrollRange() <= rv.height * 1.4f) return
        animate().cancel()
        if (alpha < 1f) {
            animate().alpha(1f).setDuration(140L).start()
        }
        removeCallbacks(hideRunnable)
        postDelayed(hideRunnable, 1600L)
    }

    private fun trackTop(): Float = topPadding + thumbRadius
    private fun trackBottom(): Float = (height - bottomPadding - thumbRadius).coerceAtLeast(trackTop() + 1f)

    private fun syncThumbFromRecyclerView() {
        val rv = recyclerView ?: return
        val range = rv.computeVerticalScrollRange()
        val extent = rv.computeVerticalScrollExtent()
        val offset = rv.computeVerticalScrollOffset()
        val maxScroll = (range - extent).coerceAtLeast(1)
        val frac = (offset.toFloat() / maxScroll.toFloat()).coerceIn(0f, 1f)
        thumbCenterY = trackTop() + frac * (trackBottom() - trackTop())
        updateCurrentDateFromFirstVisible()
        invalidate()
    }

    private fun updateCurrentDateFromFirstVisible() {
        val rv = recyclerView ?: return
        val firstPos = when (val lm = rv.layoutManager) {
            is GridLayoutManager -> lm.findFirstVisibleItemPosition()
            else -> RecyclerView.NO_POSITION
        }
        if (firstPos >= 0) {
            currentDateLabel = dateProvider?.invoke(firstPos).orEmpty()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val rv = recyclerView ?: return false
        val totalCount = rv.adapter?.itemCount ?: 0
        if (totalCount == 0 || rv.computeVerticalScrollRange() <= rv.height * 1.2f) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val nearRightEdge = event.x >= width - touchSlopWidth
                val nearThumb = kotlin.math.abs(event.y - thumbCenterY) <= thumbRadius * 2.2f
                if (alpha > 0.05f && nearRightEdge && nearThumb) {
                    isDragging = true
                    swipeRefresh?.isEnabled = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    removeCallbacks(hideRunnable)
                    animate().cancel()
                    alpha = 1f
                    yearMarkers = yearMarkersProvider?.invoke().orEmpty()
                    scrubToY(event.y)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    scrubToY(event.y)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    swipeRefresh?.isEnabled = true
                    parent?.requestDisallowInterceptTouchEvent(false)
                    postDelayed(hideRunnable, 1400L)
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun scrubToY(y: Float) {
        val tTop = trackTop()
        val tBottom = trackBottom()
        thumbCenterY = y.coerceIn(tTop, tBottom)
        val frac = ((thumbCenterY - tTop) / (tBottom - tTop)).coerceIn(0f, 1f)
        val rv = recyclerView ?: return
        val count = rv.adapter?.itemCount ?: return
        if (count <= 0) return
        val targetPos = (frac * (count - 1)).toInt().coerceIn(0, count - 1)
        when (val lm = rv.layoutManager) {
            is GridLayoutManager -> lm.scrollToPositionWithOffset(targetPos, 0)
        }
        currentDateLabel = dateProvider?.invoke(targetPos).orEmpty()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cx = width - thumbRightMargin - thumbRadius
        val cy = thumbCenterY.coerceIn(trackTop(), trackBottom())

        // Draw year markers along the track while dragging
        if (isDragging && yearMarkers.isNotEmpty()) {
            val tTop = trackTop()
            val tSpan = trackBottom() - tTop
            for ((frac, yr) in yearMarkers) {
                val my = tTop + frac * tSpan
                if (kotlin.math.abs(my - cy) < thumbRadius * 1.4f) continue
                val tw = yearTextPaint.measureText(yr)
                val pillW = tw + 16f * density
                val pillH = 20f * density
                val right = cx - thumbRadius - 10f * density
                tmpRect.set(right - pillW, my - pillH / 2f, right, my + pillH / 2f)
                canvas.drawRoundRect(tmpRect, pillH / 2f, pillH / 2f, yearBgPaint)
                val fm = yearTextPaint.fontMetrics
                val ty = my - (fm.ascent + fm.descent) / 2f
                canvas.drawText(yr, tmpRect.left + 8f * density, ty, yearTextPaint)
            }
        }

        // Draw floating Date Pill Bubble while dragging
        if (isDragging && currentDateLabel.isNotBlank()) {
            val tw = bubbleTextPaint.measureText(currentDateLabel)
            val pillW = tw + 26f * density
            val pillH = 34f * density
            val right = cx - thumbRadius - 12f * density
            tmpRect.set(right - pillW, cy - pillH / 2f, right, cy + pillH / 2f)
            canvas.drawRoundRect(tmpRect, pillH / 2f, pillH / 2f, bubbleBgPaint)
            canvas.drawRoundRect(tmpRect, pillH / 2f, pillH / 2f, thumbStrokePaint)
            val fm = bubbleTextPaint.fontMetrics
            val ty = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(currentDateLabel, tmpRect.left + 13f * density, ty, bubbleTextPaint)
        }

        // Draw circular thumb with ▲▼ arrows
        canvas.drawCircle(cx, cy, thumbRadius, thumbBgPaint)
        canvas.drawCircle(cx, cy, thumbRadius, thumbStrokePaint)

        val aw = 4.5f * density
        val ah = 4f * density
        val gap = 2.5f * density
        // Up triangle
        tmpPath.reset()
        tmpPath.moveTo(cx, cy - gap - ah)
        tmpPath.lineTo(cx - aw, cy - gap)
        tmpPath.lineTo(cx + aw, cy - gap)
        tmpPath.close()
        canvas.drawPath(tmpPath, arrowPaint)
        // Down triangle
        tmpPath.reset()
        tmpPath.moveTo(cx, cy + gap + ah)
        tmpPath.lineTo(cx - aw, cy + gap)
        tmpPath.lineTo(cx + aw, cy + gap)
        tmpPath.close()
        canvas.drawPath(tmpPath, arrowPaint)
    }
}
