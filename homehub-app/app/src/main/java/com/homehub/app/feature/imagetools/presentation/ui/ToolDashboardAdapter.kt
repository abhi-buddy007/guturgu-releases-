package com.homehub.app.feature.imagetools.presentation.ui

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.R

/**
 * 2-column Grid RecyclerView adapter for the File & Image Tools Dashboard.
 * Applies color-coded soft pastel gradient icon containers, glassmorphism card strokes,
 * and responsive press scale-down feedback.
 */
class ToolDashboardAdapter(
    private val items: List<ToolDashboardItem>,
    private val modeAccentColor: Int,
    private val onToolClick: (ToolDashboardItem.ToolCard) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    override fun getItemViewType(position: Int): Int {
        return when (items[position]) {
            is ToolDashboardItem.SectionHeader -> VIEW_TYPE_HEADER
            is ToolDashboardItem.ToolCard -> VIEW_TYPE_CARD
        }
    }

    override fun getItemCount(): Int = items.size

    fun isHeader(position: Int): Boolean = items.getOrNull(position) is ToolDashboardItem.SectionHeader

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_HEADER) {
            HeaderViewHolder(inflater.inflate(R.layout.item_tool_section_header, parent, false))
        } else {
            CardViewHolder(inflater.inflate(R.layout.item_tool_list, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is ToolDashboardItem.SectionHeader -> (holder as HeaderViewHolder).bind(item)
            is ToolDashboardItem.ToolCard -> (holder as CardViewHolder).bind(item, modeAccentColor, onToolClick)
        }
    }

    private class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvSectionTitle: TextView = itemView.findViewById(R.id.tvSectionTitle)
        fun bind(item: ToolDashboardItem.SectionHeader) {
            tvSectionTitle.text = item.title
        }
    }

    private class CardViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardInner: View = itemView.findViewById(R.id.cardInner)
        private val iconContainer: FrameLayout = itemView.findViewById(R.id.iconContainer)
        private val ivToolIcon: ImageView = itemView.findViewById(R.id.ivToolIcon)
        private val tvToolTitle: TextView = itemView.findViewById(R.id.tvToolTitle)
        private val tvToolSubtitle: TextView = itemView.findViewById(R.id.tvToolSubtitle)

        @SuppressLint("ClickableViewAccessibility")
        fun bind(
            card: ToolDashboardItem.ToolCard,
            modeAccentColor: Int,
            onToolClick: (ToolDashboardItem.ToolCard) -> Unit
        ) {
            val density = itemView.resources.displayMetrics.density
            val isNight = (itemView.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

            val accent = card.tintHex?.let {
                runCatching { Color.parseColor(it) }.getOrDefault(modeAccentColor)
            } ?: modeAccentColor

            // Soft pastel gradient icon background adapted for Dark & Light modes
            val topAlpha = if (isNight) 58 else 46
            val bottomAlpha = if (isNight) 28 else 20
            val r = Color.red(accent)
            val g = Color.green(accent)
            val b = Color.blue(accent)

            iconContainer.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(topAlpha, r, g, b), Color.argb(bottomAlpha, r, g, b))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
            }

            // Glassmorphism card gradient + 1dp semi-transparent stroke
            val cardTop = if (isNight) Color.parseColor("#1E1E24") else Color.parseColor("#FFFFFF")
            val cardBottom = if (isNight) Color.parseColor("#151519") else Color.parseColor("#F1F5F9")
            val strokeColor = if (isNight) Color.parseColor("#33FFFFFF") else Color.parseColor("#1A0F172A")
            cardInner.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(cardTop, cardBottom)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * density
                setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
            }

            ivToolIcon.setImageResource(card.iconRes)
            ivToolIcon.setColorFilter(accent)
            tvToolTitle.text = card.title
            tvToolSubtitle.text = card.subtitle

            itemView.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90L).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
                    }
                }
                false
            }
            itemView.setOnClickListener { onToolClick(card) }
        }
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_CARD = 1
    }
}
