package com.homehub.app.feature.filetools.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.homehub.app.core.util.Result
import com.homehub.app.feature.filetools.domain.model.FileToolResult
import com.homehub.app.feature.imagetools.data.local.MediaStoreSaver
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Native Android `PdfDocument` and `PdfRenderer` converter for Images <-> PDF.
 */
class PdfConverterHelper(
    private val context: Context,
    private val documentSaver: DocumentSaver = DocumentSaver(context),
    private val mediaStoreSaver: MediaStoreSaver = MediaStoreSaver(context)
) {

    fun imagesToPdf(
        uris: List<Uri>,
        customFolderUri: Uri? = null,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Result<FileToolResult> {
        if (uris.isEmpty()) {
            return Result.Error("Please select at least one image.")
        }

        val pdfDocument = PdfDocument()
        return try {
            uris.forEachIndexed { index, uri ->
                onProgress?.invoke(index + 1, uris.size)
                var bitmap = decodeBoundedBitmap(uri, MAX_PDF_IMAGE_DIMENSION)
                    ?: throw IllegalStateException("Failed to decode image ${index + 1}.")
                try {
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        bitmap.width,
                        bitmap.height,
                        index + 1
                    ).create()
                    val page = pdfDocument.startPage(pageInfo)
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                    pdfDocument.finishPage(page)
                } finally {
                    if (!bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                }
            }

            val out = ByteArrayOutputStream()
            pdfDocument.writeTo(out)
            val bytes = out.toByteArray()
            val fileName = "PDF_${System.currentTimeMillis()}.pdf"

            val saved = if (customFolderUri != null) {
                documentSaver.saveToTreeUri(customFolderUri, fileName, "application/pdf", bytes)
            } else {
                documentSaver.saveBytes(fileName, "application/pdf", bytes)
            }
            val location = if (customFolderUri != null) {
                com.homehub.app.LocalMediaScanner.getFolderDisplayName(context, customFolderUri)
            } else {
                "Documents/GuturGu/"
            }
            when (saved) {
                is Result.Success -> Result.Success(
                    FileToolResult(
                        title = "PDF Created (${uris.size} pages)",
                        outputFileNames = listOf(saved.data),
                        locationLabel = location,
                        totalBytes = bytes.size.toLong()
                    )
                )
                is Result.Error -> saved
                is Result.Loading -> Result.Error("Unexpected loading state.")
            }
        } catch (oom: OutOfMemoryError) {
            Result.Error("Images are too large to combine into PDF in memory.", oom)
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Failed to create PDF.", t)
        } finally {
            pdfDocument.close()
        }
    }

    fun pdfToImages(
        pdfUri: Uri,
        format: ImageFormat,
        quality: Int,
        customFolderUri: Uri? = null,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Result<FileToolResult> {
        var tempPdf: File? = null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null

        return try {
            tempPdf = File.createTempFile("pdf_render_", ".pdf", context.cacheDir)
            context.contentResolver.openInputStream(pdfUri)?.use { input ->
                FileOutputStream(tempPdf).use { output -> input.copyTo(output) }
            } ?: return Result.Error("Unable to open selected PDF.")

            pfd = ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)

            val pageCount = renderer.pageCount
            if (pageCount <= 0) {
                return Result.Error("Selected PDF has no pages.")
            }

            val savedNames = mutableListOf<String>()
            var totalBytes = 0L

            for (i in 0 until pageCount) {
                onProgress?.invoke(i + 1, pageCount)
                val page = renderer.openPage(i)
                var bitmap: Bitmap? = null
                try {
                    val (width, height) = computeRenderDimensions(page.width, page.height)

                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    val bytes = compressBitmap(bitmap, format, quality)
                        ?: return Result.Error("Failed to compress page ${i + 1}.")

                    if (customFolderUri != null) {
                        val pageName = "PDF_Page_${i + 1}_${System.currentTimeMillis()}.${format.extension}"
                        val mime = when (format) {
                            ImageFormat.PNG -> "image/png"
                            ImageFormat.WEBP -> "image/webp"
                            else -> "image/jpeg"
                        }
                        when (val saved = documentSaver.saveToTreeUri(customFolderUri, pageName, mime, bytes)) {
                            is Result.Success -> {
                                savedNames.add(saved.data)
                                totalBytes += bytes.size.toLong()
                            }
                            is Result.Error -> return saved
                            is Result.Loading -> Unit
                        }
                    } else {
                        val saved = mediaStoreSaver.save(
                            ImageResult(
                                bytes = bytes,
                                format = format,
                                width = width,
                                height = height
                            )
                        )
                        when (saved) {
                            is Result.Success -> {
                                savedNames.add(saved.data.outputFileName ?: "page_${i + 1}.${format.extension}")
                                totalBytes += bytes.size.toLong()
                            }
                            is Result.Error -> return saved
                            is Result.Loading -> Unit
                        }
                    }
                } finally {
                    page.close()
                    bitmap?.takeIf { !it.isRecycled }?.recycle()
                }
            }

            val location = if (customFolderUri != null) {
                com.homehub.app.LocalMediaScanner.getFolderDisplayName(context, customFolderUri)
            } else {
                "Pictures/GuturGu/"
            }
            Result.Success(
                FileToolResult(
                    title = "Exported ${savedNames.size} PDF pages",
                    outputFileNames = savedNames,
                    locationLabel = location,
                    totalBytes = totalBytes
                )
            )
        } catch (oom: OutOfMemoryError) {
            Result.Error("PDF page is too large to render in memory.", oom)
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Failed to convert PDF to images.", t)
        } finally {
            renderer?.close()
            pfd?.close()
            tempPdf?.delete()
        }
    }

    private fun decodeBoundedBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (true) {
            val w = bounds.outWidth / sampleSize
            val h = bounds.outHeight / sampleSize
            val mem = w.toLong() * h.toLong() * 4L
            if (mem <= MAX_BITMAP_MEMORY_BYTES && max(w, h) <= maxDim * 2) break
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        if (max(decoded.width, decoded.height) <= maxDim) return decoded

        val ratio = maxDim.toFloat() / max(decoded.width, decoded.height).toFloat()
        val targetW = (decoded.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (decoded.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun compressBitmap(bitmap: Bitmap, format: ImageFormat, quality: Int): ByteArray? {
        val compressFormat = when (format) {
            ImageFormat.JPG -> Bitmap.CompressFormat.JPEG
            ImageFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageFormat.WEBP -> webpCompressFormat()
        }
        val effectiveQuality = if (format == ImageFormat.PNG) 100 else quality.coerceIn(1, 100)
        val out = ByteArrayOutputStream()
        return if (bitmap.compress(compressFormat, effectiveQuality, out)) out.toByteArray() else null
    }

    @Suppress("DEPRECATION")
    private fun webpCompressFormat(): Bitmap.CompressFormat {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
    }

    companion object {
        private const val MAX_PDF_IMAGE_DIMENSION = 1600
        internal const val MAX_RENDER_DIMENSION = 1600
        internal const val MAX_BITMAP_MEMORY_BYTES = 16L * 1024L * 1024L

        internal fun computeRenderDimensions(
            pageWidth: Int,
            pageHeight: Int,
            maxDimension: Int = MAX_RENDER_DIMENSION,
            maxBitmapBytes: Long = MAX_BITMAP_MEMORY_BYTES
        ): Pair<Int, Int> {
            val safeW = pageWidth.coerceAtLeast(1)
            val safeH = pageHeight.coerceAtLeast(1)
            val scale = minOf(
                maxDimension.toFloat() / max(safeW, safeH),
                2.0f
            )
            var width = (safeW * scale).roundToInt().coerceAtLeast(1)
            var height = (safeH * scale).roundToInt().coerceAtLeast(1)
            val requiredBytes = width.toLong() * height.toLong() * 4L
            if (requiredBytes > maxBitmapBytes && maxBitmapBytes > 0L) {
                val memScale = sqrt(maxBitmapBytes.toDouble() / requiredBytes.toDouble())
                width = (width * memScale).roundToInt().coerceAtLeast(1)
                height = (height * memScale).roundToInt().coerceAtLeast(1)
            }
            return width to height
        }
    }
}
