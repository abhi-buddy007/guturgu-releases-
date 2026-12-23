package com.homehub.app.feature.imagetools.presentation.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.R
import java.util.concurrent.Executors

/**
 * Lightweight thumbnail strip adapter for PDF tab selected images.
 */
class PdfThumbAdapter(private val context: Context) :
    RecyclerView.Adapter<PdfThumbAdapter.Holder>() {

    private val uris = mutableListOf<Uri>()
    private val cache = mutableMapOf<String, Bitmap>()
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivPdfThumb)
    }

    fun submitUris(newUris: List<Uri>) {
        uris.clear()
        uris.addAll(newUris)
        notifyDataSetChanged()
    }

    fun release() {
        executor.shutdownNow()
        cache.values.forEach { if (!it.isRecycled) it.recycle() }
        cache.clear()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_pdf_thumb, parent, false)
        return Holder(v)
    }

    override fun getItemCount(): Int = uris.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val uri = uris[position]
        val key = uri.toString()
        holder.ivThumb.tag = key
        val cached = cache[key]
        if (cached != null && !cached.isRecycled) {
            holder.ivThumb.setImageBitmap(cached)
            return
        }
        holder.ivThumb.setImageDrawable(null)
        executor.execute {
            val bmp = decodeThumb(uri)
            if (bmp != null) {
                mainHandler.post {
                    cache[key] = bmp
                    if (holder.ivThumb.tag == key) {
                        holder.ivThumb.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun decodeThumb(uri: Uri): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 240 && bounds.outHeight / sample > 240) {
                sample *= 2
            }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(
                    it,
                    null,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        }.getOrNull()
    }
}
