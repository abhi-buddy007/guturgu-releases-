package com.homehub.app.feature.myfolders

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MyFoldersAdapter(
    private val onItemClick: (File) -> Unit,
    private val onMoreClick: (File) -> Unit
) : RecyclerView.Adapter<MyFoldersAdapter.RowVH>() {

    companion object {
        private val FMT_DATE = SimpleDateFormat("d MMMM", Locale.getDefault())
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp")
        private val VIDEO_EXTS = setOf("mp4", "mkv", "avi", "mov", "webm", "3gp")
        private val AUDIO_EXTS = setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus")
    }

    private var items: List<File> = emptyList()
    private val thumbExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun submitList(newItems: List<File>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun release() {
        thumbExecutor.shutdownNow()
        thumbCache.evictAll()
    }

    class RowVH(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivMfThumb)
        val tvExtBadge: TextView = view.findViewById(R.id.tvMfExtBadge)
        val tvName: TextView = view.findViewById(R.id.tvMfName)
        val tvMeta: TextView = view.findViewById(R.id.tvMfMeta)
        val btnMore: ImageButton = view.findViewById(R.id.btnMfMore)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowVH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_my_folder_row, parent, false)
        return RowVH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: RowVH, position: Int) {
        val file = items[position]
        val context = holder.itemView.context
        val dateStr = FMT_DATE.format(Date(file.lastModified().coerceAtLeast(0L)))

        holder.ivThumb.tag = null
        holder.ivThumb.setImageDrawable(null)
        holder.ivThumb.setPadding(0, 0, 0, 0)
        ImageViewCompat.setImageTintList(holder.ivThumb, null)

        if (file.isDirectory) {
            val childCount = file.listFiles()?.count { !it.name.startsWith(".") } ?: 0
            holder.tvName.text = file.name
            holder.tvName.setTypeface(null, Typeface.BOLD)
            holder.tvMeta.text = "Modified $dateStr  •  $childCount items"
            holder.tvExtBadge.visibility = View.GONE
            holder.ivThumb.visibility = View.VISIBLE
            holder.ivThumb.background = null
            val pad = (6 * context.resources.displayMetrics.density).toInt()
            holder.ivThumb.setPadding(pad, pad, pad, pad)
            holder.ivThumb.scaleType = ImageView.ScaleType.CENTER_INSIDE
            holder.ivThumb.setImageResource(R.drawable.ic_apple_folder)
            ImageViewCompat.setImageTintList(
                holder.ivThumb,
                ColorStateList.valueOf(Color.parseColor("#9AA0A6"))
            )
        } else {
            val ext = file.extension.lowercase()
            holder.tvName.text = file.name
            holder.tvName.setTypeface(null, Typeface.NORMAL)
            holder.tvMeta.text = "${Formatter.formatShortFileSize(context, file.length())}  |  $dateStr"

            when {
                ext in IMAGE_EXTS || ext in VIDEO_EXTS -> {
                    holder.tvExtBadge.visibility = View.GONE
                    holder.ivThumb.visibility = View.VISIBLE
                    holder.ivThumb.scaleType = ImageView.ScaleType.CENTER_CROP
                    holder.ivThumb.background = GradientDrawable().apply {
                        cornerRadius = 8f * context.resources.displayMetrics.density
                        setColor(Color.parseColor("#1F2937"))
                    }
                    holder.ivThumb.clipToOutline = true
                    loadThumbnailAsync(holder.ivThumb, file, isVideo = ext in VIDEO_EXTS)
                }
                else -> {
                    holder.ivThumb.visibility = View.GONE
                    holder.tvExtBadge.visibility = View.VISIBLE
                    val badgeColor = when {
                        ext == "pdf" -> "#DC2626"
                        ext in setOf("doc", "docx") -> "#2563EB"
                        ext in setOf("xls", "xlsx", "csv") -> "#15803D"
                        ext in setOf("ppt", "pptx") -> "#EA580C"
                        ext in AUDIO_EXTS -> "#9D6BFF"
                        ext in setOf("zip", "rar", "7z") -> "#D97706"
                        ext == "apk" -> "#16A34A"
                        else -> "#374151"
                    }
                    holder.tvExtBadge.text = ext.uppercase().take(4).ifBlank { "FILE" }
                    holder.tvExtBadge.background = GradientDrawable().apply {
                        cornerRadius = 8f * context.resources.displayMetrics.density
                        setColor(Color.parseColor(badgeColor))
                    }
                }
            }
        }

        holder.itemView.setOnClickListener { onItemClick(file) }
        holder.btnMore.setOnClickListener { onMoreClick(file) }
    }

    private fun loadThumbnailAsync(imageView: ImageView, file: File, isVideo: Boolean) {
        val key = "${file.absolutePath}:${file.lastModified()}"
        thumbCache.get(key)?.let { cached ->
            imageView.setImageBitmap(cached)
            return
        }
        imageView.tag = key
        thumbExecutor.execute {
            val bmp = runCatching {
                if (isVideo) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ThumbnailUtils.createVideoThumbnail(file, Size(200, 200), null)
                    } else {
                        @Suppress("DEPRECATION")
                        ThumbnailUtils.createVideoThumbnail(file.absolutePath, MediaStore.Images.Thumbnails.MINI_KIND)
                    }
                } else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 240 || opts.outHeight / sample > 240) {
                        sample *= 2
                    }
                    val dec = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeFile(file.absolutePath, dec)
                }
            }.getOrNull() ?: return@execute

            thumbCache.put(key, bmp)
            mainHandler.post {
                if (imageView.tag == key) {
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }
}
