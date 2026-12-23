package com.homehub.app.feature.privatefolder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.MediaFile
import com.homehub.app.R
import java.io.File
import java.util.concurrent.Executors

/**
 * Fast Private Space grid adapter:
 * - Decodes image thumbnails directly from `File` using `BitmapFactory.Options` (`inSampleSize`).
 * - Decodes video thumbnails directly from `File` using `ThumbnailUtils.createVideoThumbnail()`.
 * - Caches bitmaps in `LruCache` on background threads (never queries MediaStore).
 */
class PrivateSpaceAdapter(
    private val onItemClick: (MediaFile) -> Unit,
    private val onItemLongClick: (MediaFile) -> Unit
) : RecyclerView.Adapter<PrivateSpaceAdapter.Holder>() {

    private var items: List<MediaFile> = emptyList()
    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val thumbCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceIn(4096, 24576)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun submitList(newItems: List<MediaFile>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun release() {
        executor.shutdownNow()
        thumbCache.evictAll()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_private_space_grid, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.tvName.text = item.name
        holder.tvVideoBadge.visibility = if (item.kind == "video") View.VISIBLE else View.GONE
        holder.tvExt.text = if (item.kind == "video") "▶ VIDEO" else item.extension.uppercase()

        val key = item.viewUrl
        holder.ivThumb.tag = key
        holder.ivThumb.setImageDrawable(null)

        if (item.kind == "image" || item.kind == "video") {
            val cached = thumbCache.get(key)
            if (cached != null && !cached.isRecycled) {
                holder.filePlaceholder.visibility = View.GONE
                holder.ivThumb.visibility = View.VISIBLE
                holder.ivThumb.setImageBitmap(cached)
            } else {
                holder.filePlaceholder.visibility = View.VISIBLE
                holder.ivThumb.visibility = View.INVISIBLE
                executor.execute {
                    val file = PrivateFolderManager.resolveLocalFile(key)
                    val bmp = if (file != null && file.exists()) {
                        decodeThumbnail(file, item.kind)
                    } else null
                    if (bmp != null) {
                        thumbCache.put(key, bmp)
                        mainHandler.post {
                            if (holder.ivThumb.tag == key) {
                                holder.filePlaceholder.visibility = View.GONE
                                holder.ivThumb.visibility = View.VISIBLE
                                holder.ivThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
        } else {
            holder.ivThumb.visibility = View.GONE
            holder.filePlaceholder.visibility = View.VISIBLE
        }

        holder.itemView.setOnClickListener { onItemClick(item) }
        holder.itemView.setOnLongClickListener {
            onItemLongClick(item)
            true
        }
    }

    private fun decodeThumbnail(file: File, kind: String): Bitmap? {
        return try {
            if (kind == "video") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ThumbnailUtils.createVideoThumbnail(file, Size(256, 256), null)
                } else {
                    @Suppress("DEPRECATION")
                    ThumbnailUtils.createVideoThumbnail(file.absolutePath, MediaStore.Video.Thumbnails.MINI_KIND)
                }
            } else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                var sample = 1
                while (opts.outWidth / sample > 320 || opts.outHeight / sample > 320) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivPrivateThumb)
        val filePlaceholder: View = view.findViewById(R.id.filePlaceholder)
        val tvExt: TextView = view.findViewById(R.id.tvPrivateExt)
        val tvVideoBadge: TextView = view.findViewById(R.id.tvVideoBadge)
        val tvName: TextView = view.findViewById(R.id.tvPrivateName)
    }
}
