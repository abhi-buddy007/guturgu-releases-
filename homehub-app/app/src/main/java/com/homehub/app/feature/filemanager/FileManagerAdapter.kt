package com.homehub.app.feature.filemanager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.R
import java.lang.ref.WeakReference
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class FmItem(
    val name: String,
    val uri: Uri,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val mimeType: String,
    val extension: String,
    val kind: String // "folder", "image", "video", "audio", "pdf", "doc", "archive", "apk", "file"
)

class FileManagerAdapter(
    private val onItemClick: (FmItem) -> Unit,
    private val onItemLongClick: (FmItem) -> Unit
) : RecyclerView.Adapter<FileManagerAdapter.Holder>() {

    companion object {
        private val FMT_DATE by lazy { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
        private val COLOR_FOLDER = Color.parseColor("#2563EB")
        private val COLOR_PDF = Color.parseColor("#DC2626")
        private val COLOR_DOC = Color.parseColor("#1D4ED8")
        private val COLOR_XLS = Color.parseColor("#15803D")
        private val COLOR_PPT = Color.parseColor("#EA580C")
        private val COLOR_ZIP = Color.parseColor("#D97706")
        private val COLOR_AUDIO = Color.parseColor("#7C3AED")
        private val COLOR_APK = Color.parseColor("#059669")
        private val COLOR_DEFAULT = Color.parseColor("#374151")
    }

    private var items: List<FmItem> = emptyList()
    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val thumbCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceIn(4096, 24576)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun submitList(newItems: List<FmItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun release() {
        executor.shutdownNow()
        thumbCache.evictAll()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_file_manager_row, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.tvName.text = item.name
        val dateStr = if (item.lastModified > 0L) FMT_DATE.format(Date(item.lastModified)) else ""

        if (item.isDirectory) {
            holder.tvMeta.text = if (dateStr.isNotEmpty()) "Folder  •  $dateStr" else "Folder"
            holder.tvChevron.visibility = View.VISIBLE
            holder.ivThumb.visibility = View.GONE
            holder.ivThumb.tag = null
            holder.tvBadge.visibility = View.VISIBLE
            holder.tvBadge.text = "📁"
            setBadgeColor(holder, COLOR_FOLDER)
        } else {
            holder.tvChevron.visibility = View.GONE
            val sizeStr = formatSize(item.sizeBytes)
            holder.tvMeta.text = if (dateStr.isNotEmpty()) "$sizeStr  •  $dateStr" else sizeStr

            if (item.kind == "image" || item.kind == "video") {
                val key = item.uri.toString()
                holder.ivThumb.tag = key
                val cached = thumbCache.get(key)
                if (cached != null && !cached.isRecycled) {
                    holder.tvBadge.visibility = View.GONE
                    holder.ivThumb.visibility = View.VISIBLE
                    holder.ivThumb.setImageBitmap(cached)
                } else {
                    holder.ivThumb.visibility = View.GONE
                    holder.ivThumb.setImageDrawable(null)
                    holder.tvBadge.visibility = View.VISIBLE
                    holder.tvBadge.text = if (item.kind == "video") "▶" else "IMG"
                    setBadgeColor(holder, COLOR_DEFAULT)

                    val ivRef = WeakReference(holder.ivThumb)
                    val badgeRef = WeakReference(holder.tvBadge)
                    val appCtx = holder.itemView.context.applicationContext
                    executor.execute {
                        val bmp = decodeThumb(appCtx, item.uri, item.kind == "video")
                        if (bmp != null) {
                            thumbCache.put(key, bmp)
                            mainHandler.post {
                                val iv = ivRef.get()
                                val badge = badgeRef.get()
                                if (iv != null && iv.tag == key) {
                                    badge?.visibility = View.GONE
                                    iv.visibility = View.VISIBLE
                                    iv.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            } else {
                holder.ivThumb.visibility = View.GONE
                holder.ivThumb.tag = null
                holder.tvBadge.visibility = View.VISIBLE
                val (color, label) = badgeStyle(item)
                holder.tvBadge.text = label
                setBadgeColor(holder, color)
            }
        }

        holder.itemView.setOnClickListener { onItemClick(item) }
        holder.itemView.setOnLongClickListener {
            onItemLongClick(item)
            true
        }
    }

    private fun setBadgeColor(holder: Holder, color: Int) {
        val bg = (holder.tvBadge.background as? GradientDrawable)
            ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * holder.itemView.resources.displayMetrics.density
            }.also { holder.tvBadge.background = it }
        bg.setColor(color)
    }

    private fun badgeStyle(item: FmItem): Pair<Int, String> {
        val ext = item.extension.lowercase()
        return when {
            ext == "pdf" -> COLOR_PDF to "PDF"
            ext in setOf("doc", "docx") -> COLOR_DOC to "DOC"
            ext in setOf("xls", "xlsx", "csv") -> COLOR_XLS to "XLS"
            ext in setOf("ppt", "pptx") -> COLOR_PPT to "PPT"
            ext in setOf("zip", "rar", "7z", "tar", "gz") -> COLOR_ZIP to "ZIP"
            item.kind == "audio" -> COLOR_AUDIO to "MP3"
            ext == "apk" -> COLOR_APK to "APK"
            else -> COLOR_DEFAULT to ext.uppercase().take(4).ifBlank { "FILE" }
        }
    }

    private fun decodeThumb(context: Context, uri: Uri, isVideo: Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                return context.contentResolver.loadThumbnail(uri, Size(160, 160), null)
            }
        }
        return if (isVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        } else {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while (bounds.outWidth / sample > 180 || bounds.outHeight / sample > 180) {
                    sample *= 2
                }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val idx = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
        val value = bytes / Math.pow(1024.0, idx.toDouble())
        return "${DecimalFormat("#.##").format(value)} ${units[idx]}"
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivFmThumb)
        val tvBadge: TextView = view.findViewById(R.id.tvFmBadge)
        val tvName: TextView = view.findViewById(R.id.tvFmItemName)
        val tvMeta: TextView = view.findViewById(R.id.tvFmItemMeta)
        val tvChevron: TextView = view.findViewById(R.id.tvFmChevron)
    }
}
