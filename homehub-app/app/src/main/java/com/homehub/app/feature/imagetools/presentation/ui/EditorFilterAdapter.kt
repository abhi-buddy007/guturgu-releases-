package com.homehub.app.feature.imagetools.presentation.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.R

data class EditorFilterPreset(
    val name: String,
    val matrixFactory: () -> ColorMatrix
)

class EditorFilterAdapter(
    private val presets: List<EditorFilterPreset>,
    private val onSelect: (Int) -> Unit
) : RecyclerView.Adapter<EditorFilterAdapter.FilterVH>() {

    private var thumbBitmap: Bitmap? = null
    private var selectedIndex: Int = 0

    fun setThumbnailBitmap(bitmap: Bitmap?) {
        thumbBitmap = bitmap
        notifyDataSetChanged()
    }

    fun setSelectedIndex(index: Int) {
        if (selectedIndex == index) return
        val prev = selectedIndex
        selectedIndex = index
        notifyItemChanged(prev)
        notifyItemChanged(selectedIndex)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FilterVH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_editor_filter, parent, false)
        return FilterVH(view)
    }

    override fun getItemCount(): Int = presets.size

    override fun onBindViewHolder(holder: FilterVH, position: Int) {
        val preset = presets[position]
        val isSelected = position == selectedIndex
        holder.tvName.text = preset.name
        holder.tvName.setTextColor(if (isSelected) Color.parseColor("#8AB4F8") else Color.parseColor("#E3E3E3"))

        val border = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(
                if (isSelected) 5 else 2,
                if (isSelected) Color.parseColor("#8AB4F8") else Color.parseColor("#44FFFFFF")
            )
        }
        holder.thumbContainer.background = border

        thumbBitmap?.let { bmp ->
            holder.ivThumb.setImageBitmap(bmp)
        }
        holder.ivThumb.colorFilter = ColorMatrixColorFilter(preset.matrixFactory())
        holder.itemView.setOnClickListener { onSelect(position) }
    }

    class FilterVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val thumbContainer: FrameLayout = itemView.findViewById(R.id.filterThumbContainer)
        val ivThumb: ImageView = itemView.findViewById(R.id.ivFilterThumb)
        val tvName: TextView = itemView.findViewById(R.id.tvFilterName)

        init {
            ivThumb.clipToOutline = true
            ivThumb.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
    }

    companion object {
        fun defaultPresets(): List<EditorFilterPreset> = listOf(
            EditorFilterPreset("Original") { ColorMatrix() },
            EditorFilterPreset("B&W") {
                ColorMatrix().apply { setSaturation(0f) }
            },
            EditorFilterPreset("Warm") {
                ColorMatrix(
                    floatArrayOf(
                        1.12f, 0f, 0f, 0f, 10f,
                        0f, 1.03f, 0f, 0f, 4f,
                        0f, 0f, 0.88f, 0f, -8f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            },
            EditorFilterPreset("Cool") {
                ColorMatrix(
                    floatArrayOf(
                        0.90f, 0f, 0f, 0f, -6f,
                        0f, 1.02f, 0f, 0f, 2f,
                        0f, 0f, 1.15f, 0f, 12f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            },
            EditorFilterPreset("Vintage") {
                ColorMatrix(
                    floatArrayOf(
                        0.393f, 0.769f, 0.189f, 0f, 0f,
                        0.349f, 0.686f, 0.168f, 0f, 0f,
                        0.272f, 0.534f, 0.131f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            },
            EditorFilterPreset("Vivid") {
                ColorMatrix().apply {
                    setSaturation(1.45f)
                    postConcat(
                        ColorMatrix(
                            floatArrayOf(
                                1.08f, 0f, 0f, 0f, -8f,
                                0f, 1.08f, 0f, 0f, -8f,
                                0f, 0f, 1.08f, 0f, -8f,
                                0f, 0f, 0f, 1f, 0f
                            )
                        )
                    )
                }
            },
            EditorFilterPreset("Fade") {
                ColorMatrix(
                    floatArrayOf(
                        0.88f, 0f, 0f, 0f, 22f,
                        0f, 0.88f, 0f, 0f, 22f,
                        0f, 0f, 0.90f, 0f, 26f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
        )
    }
}
