package com.homehub.app.feature.imagetools.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.data.model.ImageProcessRequest
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * OOM-safe offline image processor using Android's native [BitmapFactory] and [ExifInterface].
 *
 * Enforces a ~16 MB decoded bitmap memory budget via two-pass decoding (`inJustDecodeBounds`),
 * power-of-2 `inSampleSize`, EXIF orientation correction, and immediate `recycle()` calls.
 */
class ImageProcessorImpl(private val context: Context) {

    fun process(request: ImageProcessRequest): Result<ImageResult> {
        var decodedBitmap: Bitmap? = null
        var orientedBitmap: Bitmap? = null
        var resizedBitmap: Bitmap? = null
        var outputBitmap: Bitmap? = null

        return try {
            val bounds = decodeBounds(request.sourceUri)
                ?: return Result.Error("Unable to read image dimensions. File may be corrupted.")

            val rawWidth = bounds.outWidth
            val rawHeight = bounds.outHeight
            if (rawWidth <= 0 || rawHeight <= 0) {
                return Result.Error("Invalid or corrupted image file.")
            }

            val customMax = if (request.customWidth != null && request.customHeight != null &&
                request.customWidth > 0 && request.customHeight > 0
            ) {
                max(request.customWidth, request.customHeight)
            } else {
                request.resizeOption.maxDimension
            }

            val sampleSize = calculateInSampleSize(
                rawWidth = rawWidth,
                rawHeight = rawHeight,
                targetMaxDimension = customMax
            )

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            decodedBitmap = context.contentResolver.openInputStream(request.sourceUri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return Result.Error("Failed to decode selected image.")

            val orientation = readExifOrientation(request.sourceUri)
            orientedBitmap = applyExifOrientation(decodedBitmap, orientation)
            if (orientedBitmap !== decodedBitmap) {
                decodedBitmap.recycle()
                decodedBitmap = null
            }

            val reqW = request.customWidth?.takeIf { it > 0 }
            val reqH = request.customHeight?.takeIf { it > 0 }
            val targetMax = request.resizeOption.maxDimension
            resizedBitmap = when {
                reqW != null && reqH != null -> {
                    val safeW = reqW.coerceIn(16, 8192)
                    val safeH = reqH.coerceIn(16, 8192)
                    if (orientedBitmap.width == safeW && orientedBitmap.height == safeH) {
                        orientedBitmap
                    } else {
                        Bitmap.createScaledBitmap(orientedBitmap, safeW, safeH, true)
                    }
                }
                targetMax != null && max(orientedBitmap.width, orientedBitmap.height) > targetMax -> {
                    scaleToFit(orientedBitmap, targetMax)
                }
                else -> orientedBitmap
            }
            if (resizedBitmap !== orientedBitmap) {
                orientedBitmap.recycle()
                orientedBitmap = null
            }

            outputBitmap = if (request.targetFormat == ImageFormat.JPG && resizedBitmap.hasAlpha()) {
                flattenAlphaToWhite(resizedBitmap)
            } else {
                resizedBitmap
            }
            if (outputBitmap !== resizedBitmap) {
                resizedBitmap.recycle()
                resizedBitmap = null
            }

            val maxKb = request.targetMaxKb?.takeIf { it > 0 }
            val compressedBytes = if (maxKb != null && request.targetFormat != ImageFormat.PNG) {
                compressToTargetKb(outputBitmap, request.targetFormat, request.quality, maxKb)
            } else {
                compressBitmap(
                    bitmap = outputBitmap,
                    format = request.targetFormat,
                    quality = request.quality
                )
            } ?: return Result.Error("Failed to compress image to ${request.targetFormat.name}.")

            Result.Success(
                ImageResult(
                    bytes = compressedBytes,
                    format = request.targetFormat,
                    width = outputBitmap.width,
                    height = outputBitmap.height
                )
            )
        } catch (oom: OutOfMemoryError) {
            Result.Error("Image is too large to process safely in memory.", oom)
        } catch (t: Throwable) {
            Result.Error(t.message ?: "Image processing failed.", t)
        } finally {
            outputBitmap?.takeIf { !it.isRecycled }?.recycle()
            resizedBitmap?.takeIf { !it.isRecycled && it !== outputBitmap }?.recycle()
            orientedBitmap?.takeIf { !it.isRecycled && it !== resizedBitmap && it !== outputBitmap }?.recycle()
            decodedBitmap?.takeIf { !it.isRecycled && it !== orientedBitmap && it !== resizedBitmap && it !== outputBitmap }?.recycle()
        }
    }

    fun decodeScreenFitBitmap(uri: Uri, maxDim: Int = 720): Bitmap? {
        return runCatching {
            val bounds = decodeBounds(uri) ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(
                    stream,
                    null,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                )
            } ?: return null
            val oriented = applyExifOrientation(decoded, readExifOrientation(uri))
            if (oriented !== decoded && !decoded.isRecycled) decoded.recycle()
            if (max(oriented.width, oriented.height) > maxDim) {
                val scaled = scaleToFit(oriented, maxDim)
                if (scaled !== oriented && !oriented.isRecycled) oriented.recycle()
                scaled
            } else {
                oriented
            }
        }.getOrNull()
    }

    fun generatePreviewAndEstimate(
        beforePreview: Bitmap,
        targetFormat: ImageFormat,
        quality: Int,
        targetOutWidth: Int,
        targetOutHeight: Int,
        targetMaxKb: Int?
    ): Pair<Bitmap, Long>? {
        if (beforePreview.isRecycled) return null
        var flattened: Bitmap? = null
        return try {
            val src = if (targetFormat == ImageFormat.JPG && beforePreview.hasAlpha()) {
                flattenAlphaToWhite(beforePreview).also { flattened = it }
            } else {
                beforePreview
            }
            val bytes = compressBitmap(src, targetFormat, quality) ?: return null
            val previewPixels = (src.width.toLong() * src.height.toLong()).coerceAtLeast(1L)
            val targetPixels = (targetOutWidth.toLong() * targetOutHeight.toLong()).coerceAtLeast(1L)
            val rawEstimated = ((bytes.size.toDouble() * targetPixels.toDouble()) / previewPixels.toDouble()).toLong()
                .coerceAtLeast(1024L)
            val finalEstimate = if (targetMaxKb != null && targetMaxKb > 0 && targetFormat != ImageFormat.PNG) {
                minOf(rawEstimated, targetMaxKb.toLong() * 1024L)
            } else {
                rawEstimated
            }
            val afterBmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            afterBmp to finalEstimate
        } catch (_: Throwable) {
            null
        } finally {
            flattened?.takeIf { !it.isRecycled && it !== beforePreview }?.recycle()
        }
    }

    private fun compressToTargetKb(
        bitmap: Bitmap,
        format: ImageFormat,
        initialQuality: Int,
        targetKb: Int
    ): ByteArray? {
        val targetBytes = targetKb.toLong() * 1024L
        var best = compressBitmap(bitmap, format, initialQuality) ?: return null
        if (best.size <= targetBytes) return best

        var low = 8
        var high = initialQuality.coerceIn(10, 98)
        var bestUnder: ByteArray? = null
        var smallest = best
        repeat(6) {
            if (low > high) return@repeat
            val mid = (low + high) / 2
            val attempt = compressBitmap(bitmap, format, mid) ?: return@repeat
            if (attempt.size < smallest.size) smallest = attempt
            if (attempt.size <= targetBytes) {
                bestUnder = attempt
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return bestUnder ?: smallest
    }

    fun decodeBounds(uri: Uri): BitmapFactory.Options? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
            options
        }
    }

    private fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        targetMaxDimension: Int?
    ): Int {
        var inSampleSize = 1
        while (true) {
            val sampledW = rawWidth / inSampleSize
            val sampledH = rawHeight / inSampleSize
            val memoryBytes = sampledW.toLong() * sampledH.toLong() * BYTES_PER_PIXEL
            val exceedsMemoryBudget = memoryBytes > MAX_BITMAP_MEMORY_BYTES
            val exceedsDoubleTarget = targetMaxDimension != null &&
                max(sampledW, sampledH) > targetMaxDimension * 2
            if (!exceedsMemoryBudget && !exceedsDoubleTarget) {
                break
            }
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun readExifOrientation(uri: Uri): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } else {
                val tempFile = File.createTempFile("exif_tmp_", ".img", context.cacheDir)
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                    }
                    ExifInterface(tempFile.absolutePath).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } finally {
                    tempFile.delete()
                }
            }
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleToFit(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val ratio = maxDimension.toFloat() / max(bitmap.width, bitmap.height).toFloat()
        val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun flattenAlphaToWhite(source: Bitmap): Bitmap {
        val flattened = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(flattened)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        return flattened
    }

    private fun compressBitmap(bitmap: Bitmap, format: ImageFormat, quality: Int): ByteArray? {
        val compressFormat = when (format) {
            ImageFormat.JPG -> Bitmap.CompressFormat.JPEG
            ImageFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageFormat.WEBP -> webpCompressFormat()
        }
        val effectiveQuality = if (format == ImageFormat.PNG) 100 else quality.coerceIn(0, 100)
        val out = ByteArrayOutputStream()
        val ok = bitmap.compress(compressFormat, effectiveQuality, out)
        return if (ok) out.toByteArray() else null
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
        private const val BYTES_PER_PIXEL = 4L
        private const val MAX_BITMAP_MEMORY_BYTES = 16L * 1024L * 1024L
    }
}
