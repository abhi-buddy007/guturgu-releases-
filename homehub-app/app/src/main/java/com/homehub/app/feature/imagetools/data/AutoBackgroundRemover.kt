package com.homehub.app.feature.imagetools.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.homehub.app.core.util.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * Studio-grade background remover.
 * Primary engine: Free open-source RMBG / BiRefNet cloud API (not-lain/background-removal on
 * HuggingFace Spaces) when internet is available — zero API key, zero APK bloat.
 * Fallback engine: On-device ML Kit Subject Segmentation + floating island cleanup when offline.
 */
class AutoBackgroundRemover(private val context: Context) {

    data class BgRemoveOutput(
        val originalBitmap: Bitmap,
        val bitmap: Bitmap,
        val pngBytes: ByteArray
    )

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val segmenter: SubjectSegmenter by lazy {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        SubjectSegmentation.getClient(options)
    }

    suspend fun removeBackground(
        uri: Uri,
        forceOffline: Boolean = false,
        onStatus: ((String) -> Unit)? = null
    ): Result<BgRemoveOutput> = withContext(Dispatchers.Default) {
        cleanupLegacyDownloadedModels()

        var sourceBitmap: Bitmap? = null
        try {
            sourceBitmap = decodeBoundedBitmap(uri, MAX_INPUT_DIMENSION)
                ?: return@withContext Result.Error("Unable to decode selected image.")

            if (!forceOffline) {
                if (!isNetworkAvailable()) {
                    sourceBitmap.recycle()
                    return@withContext Result.Error(ERR_NO_INTERNET)
                }
                val cloudResult = tryGradioCloudRemoval(
                    baseUrl = HF_SPACE_BASE,
                    sourceBitmap = sourceBitmap,
                    extraParams = emptyList(),
                    isImageSliderResult = false,
                    onStatus = onStatus
                )
                if (cloudResult != null) {
                    val originalCopy = sourceBitmap
                    sourceBitmap = null
                    return@withContext Result.Success(
                        BgRemoveOutput(originalCopy, cloudResult.first, cloudResult.second)
                    )
                }
            }

            // Offline AI path (or fallback if cloud is temporarily busy)
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) {
                sourceBitmap.recycle()
                return@withContext Result.Error("Offline AI requires Android 7.0+. Use Manual Brush instead.")
            }

            onStatus?.invoke("Running offline AI cutout...")
            val width = sourceBitmap.width
            val height = sourceBitmap.height
            val totalPixels = width * height

            val mlkitRaw = runMlKitRaw(sourceBitmap)
            if (mlkitRaw == null) {
                sourceBitmap.recycle()
                return@withContext Result.Error("Auto-removal failed. Please try manual erasing.")
            }

            val alpha = thresholdMask(mlkitRaw, 0.52f, 0.70f)
            removeFloatingIslands(alpha, width, height)

            var foregroundCount = 0
            for (a in alpha) {
                if (a >= 128) foregroundCount++
            }
            if (foregroundCount < (totalPixels * 0.005f).toInt().coerceAtLeast(1)) {
                sourceBitmap.recycle()
                return@withContext Result.Error("Auto-removal failed. Please try manual erasing.")
            }

            onStatus?.invoke("Refining edges...")
            val srcPixels = IntArray(totalPixels)
            sourceBitmap.getPixels(srcPixels, 0, width, 0, 0, width, height)

            val outPixels = applyAlphaAndDecontaminate(srcPixels, alpha, width, height)
            val outputBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            outputBitmap.setPixels(outPixels, 0, width, 0, 0, width, height)

            val outStream = ByteArrayOutputStream()
            val compressed = outputBitmap.compress(Bitmap.CompressFormat.PNG, 100, outStream)
            if (!compressed) {
                outputBitmap.recycle()
                sourceBitmap.recycle()
                return@withContext Result.Error("Failed to encode transparent PNG.")
            }

            val originalCopy = sourceBitmap
            sourceBitmap = null
            Result.Success(BgRemoveOutput(originalCopy, outputBitmap, outStream.toByteArray()))
        } catch (oom: OutOfMemoryError) {
            sourceBitmap?.takeIf { !it.isRecycled }?.recycle()
            Result.Error("Image is too large to process in memory.", oom)
        } catch (t: Throwable) {
            sourceBitmap?.takeIf { !it.isRecycled }?.recycle()
            Result.Error("Auto-removal failed. Please try manual erasing.", t)
        }
    }

    private suspend fun tryGradioCloudRemoval(
        baseUrl: String,
        sourceBitmap: Bitmap,
        extraParams: List<Any>,
        isImageSliderResult: Boolean,
        onStatus: ((String) -> Unit)?
    ): Pair<Bitmap, ByteArray>? = withContext(Dispatchers.IO) {
        try {
            onStatus?.invoke("Uploading to AI server...")
            val uploadOut = ByteArrayOutputStream()
            sourceBitmap.compress(Bitmap.CompressFormat.JPEG, 94, uploadOut)
            val jpgBytes = uploadOut.toByteArray()

            // Step 1: Upload image to Gradio endpoint
            val multipartBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "files",
                    "image.jpg",
                    jpgBytes.toRequestBody("image/jpeg".toMediaType())
                )
                .build()

            val uploadReq = Request.Builder()
                .url("$baseUrl/gradio_api/upload")
                .post(multipartBody)
                .build()

            val uploadedPath = httpClient.newCall(uploadReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val bodyStr = resp.body?.string() ?: return@withContext null
                val arr = JSONArray(bodyStr)
                if (arr.length() == 0) return@withContext null
                arr.getString(0)
            }

            // Step 2: Queue /image prediction
            onStatus?.invoke("Removing background with BiRefNet AI...")
            val fileMeta = JSONObject().apply {
                put("path", uploadedPath)
                put("meta", JSONObject().put("_type", "gradio.FileData"))
            }
            val dataArray = JSONArray().put(fileMeta)
            for (extra in extraParams) {
                dataArray.put(extra)
            }
            val payload = JSONObject().apply {
                put("data", dataArray)
            }.toString()

            val callReq = Request.Builder()
                .url("$baseUrl/gradio_api/call/image")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            val eventId = httpClient.newCall(callReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val bodyStr = resp.body?.string() ?: return@withContext null
                JSONObject(bodyStr).optString("event_id").takeIf { it.isNotBlank() }
                    ?: return@withContext null
            }

            // Step 3: Read SSE stream for completion event
            val sseReq = Request.Builder()
                .url("$baseUrl/gradio_api/call/image/$eventId")
                .get()
                .build()

            val resultUrl = httpClient.newCall(sseReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val reader = resp.body?.charStream()?.buffered() ?: return@withContext null
                var currentEvent = ""
                var extractedUrl: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.startsWith("event:")) {
                        currentEvent = line.removePrefix("event:").trim()
                    } else if (line.startsWith("data:") && currentEvent == "complete") {
                        val jsonStr = line.removePrefix("data:").trim()
                        val dataArr = JSONArray(jsonStr)
                        if (dataArr.length() > 0) {
                            val resultObj = if (isImageSliderResult) {
                                dataArr.optJSONArray(0)?.optJSONObject(1)
                            } else {
                                dataArr.optJSONObject(0)
                            }
                            val directUrl = resultObj?.optString("url").orEmpty()
                            val pathOnly = resultObj?.optString("path").orEmpty()
                            extractedUrl = when {
                                directUrl.startsWith("http") -> directUrl
                                pathOnly.isNotBlank() -> "$baseUrl/gradio_api/file=$pathOnly"
                                else -> null
                            }
                        }
                        break
                    } else if (currentEvent == "error") {
                        break
                    }
                }
                extractedUrl
            } ?: return@withContext null

            // Step 4: Download transparent PNG result
            onStatus?.invoke("Downloading HD cutout...")
            val dlReq = Request.Builder().url(resultUrl).get().build()
            val pngBytes = httpClient.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body?.bytes()
            } ?: return@withContext null

            // Decode cloud PNG and extract ONLY its alpha mask onto our full-resolution sourceBitmap
            // so the subject retains 100% original HD sharpness when zoomed in!
            val decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
                ?: return@withContext null

            val alignedMask = if (decoded.width != sourceBitmap.width || decoded.height != sourceBitmap.height) {
                Bitmap.createScaledBitmap(decoded, sourceBitmap.width, sourceBitmap.height, true).also {
                    if (it !== decoded && !decoded.isRecycled) decoded.recycle()
                }
            } else {
                decoded
            }

            val w = sourceBitmap.width
            val h = sourceBitmap.height
            val total = w * h
            val maskPixels = IntArray(total)
            alignedMask.getPixels(maskPixels, 0, w, 0, 0, w, h)
            if (!alignedMask.isRecycled) alignedMask.recycle()

            val alpha = IntArray(total)
            for (i in 0 until total) {
                val a = Color.alpha(maskPixels[i])
                alpha[i] = when {
                    a <= 32 -> 0
                    a >= 225 -> 255
                    else -> a
                }
            }

            val srcPixels = IntArray(total)
            sourceBitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)
            val outPixels = applyAlphaAndDecontaminate(srcPixels, alpha, w, h)

            val hdBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            hdBitmap.setPixels(outPixels, 0, w, 0, 0, w, h)

            val finalStream = ByteArrayOutputStream()
            hdBitmap.compress(Bitmap.CompressFormat.PNG, 100, finalStream)
            hdBitmap to finalStream.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }

    private fun cleanupLegacyDownloadedModels() {
        runCatching {
            val modelsDir = File(context.filesDir, "models")
            if (modelsDir.exists()) {
                modelsDir.deleteRecursively()
            }
        }
    }

    private suspend fun runMlKitRaw(sourceBitmap: Bitmap): FloatArray? {
        return try {
            val inputImage = InputImage.fromBitmap(sourceBitmap, 0)
            val maskBuffer = awaitSegmentationMask(inputImage) ?: return null
            maskBuffer.rewind()
            val totalPixels = sourceBitmap.width * sourceBitmap.height
            if (maskBuffer.remaining() < totalPixels) return null
            val confidences = FloatArray(totalPixels)
            maskBuffer.get(confidences)
            confidences
        } catch (_: Throwable) {
            null
        }
    }

    private fun thresholdMask(mask: FloatArray, low: Float, high: Float): IntArray {
        val alpha = IntArray(mask.size)
        val range = (high - low).coerceAtLeast(1e-4f)
        for (i in mask.indices) {
            val c = mask[i]
            alpha[i] = when {
                c <= low -> 0
                c >= high -> 255
                else -> {
                    val t = (c - low) / range
                    ((t * t * (3f - 2f * t)) * 255f).toInt().coerceIn(0, 255)
                }
            }
        }
        return alpha
    }

    private fun removeFloatingIslands(alpha: IntArray, width: Int, height: Int) {
        val total = width * height
        val labels = IntArray(total)
        val queue = IntArray(total)
        val componentSizes = ArrayList<Int>()
        componentSizes.add(0)

        var nextLabel = 1
        var maxCompSize = 0

        for (i in 0 until total) {
            if (alpha[i] < 64 || labels[i] != 0) continue
            val label = nextLabel++
            var head = 0
            var tail = 0
            queue[tail++] = i
            labels[i] = label

            while (head < tail) {
                val curr = queue[head++]
                val cx = curr % width
                val cy = curr / width

                if (cx > 0) {
                    val n = curr - 1
                    if (alpha[n] >= 64 && labels[n] == 0) {
                        labels[n] = label
                        queue[tail++] = n
                    }
                }
                if (cx + 1 < width) {
                    val n = curr + 1
                    if (alpha[n] >= 64 && labels[n] == 0) {
                        labels[n] = label
                        queue[tail++] = n
                    }
                }
                if (cy > 0) {
                    val n = curr - width
                    if (alpha[n] >= 64 && labels[n] == 0) {
                        labels[n] = label
                        queue[tail++] = n
                    }
                }
                if (cy + 1 < height) {
                    val n = curr + width
                    if (alpha[n] >= 64 && labels[n] == 0) {
                        labels[n] = label
                        queue[tail++] = n
                    }
                }
            }

            componentSizes.add(tail)
            if (tail > maxCompSize) maxCompSize = tail
        }

        if (maxCompSize <= 0) return
        val minKeepSize = (maxCompSize * 0.03f).toInt().coerceAtLeast(1)
        for (i in 0 until total) {
            val lbl = labels[i]
            if (lbl > 0 && componentSizes[lbl] < minKeepSize) {
                alpha[i] = 0
            } else if (lbl == 0 && alpha[i] < 64) {
                val x = i % width
                val y = i / width
                val hasKeptNeighbor =
                    (x > 0 && labels[i - 1] > 0 && componentSizes[labels[i - 1]] >= minKeepSize) ||
                    (x + 1 < width && labels[i + 1] > 0 && componentSizes[labels[i + 1]] >= minKeepSize) ||
                    (y > 0 && labels[i - width] > 0 && componentSizes[labels[i - width]] >= minKeepSize) ||
                    (y + 1 < height && labels[i + width] > 0 && componentSizes[labels[i + width]] >= minKeepSize)
                if (!hasKeptNeighbor) alpha[i] = 0
            }
        }
    }

    private fun applyAlphaAndDecontaminate(
        srcPixels: IntArray,
        alpha: IntArray,
        width: Int,
        height: Int
    ): IntArray {
        val totalPixels = width * height
        val outPixels = IntArray(totalPixels)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                val a = alpha[idx]
                if (a == 0) {
                    outPixels[idx] = Color.TRANSPARENT
                    continue
                }
                val px = srcPixels[idx]
                if (a >= 210) {
                    outPixels[idx] = Color.argb(a, Color.red(px), Color.green(px), Color.blue(px))
                    continue
                }
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0
                val yStart = max(0, y - 1)
                val yEnd = min(height - 1, y + 1)
                val xStart = max(0, x - 1)
                val xEnd = min(width - 1, x + 1)
                for (ny in yStart..yEnd) {
                    val nRow = ny * width
                    for (nx in xStart..xEnd) {
                        val nIdx = nRow + nx
                        if (alpha[nIdx] >= 220) {
                            val nPx = srcPixels[nIdx]
                            sumR += Color.red(nPx)
                            sumG += Color.green(nPx)
                            sumB += Color.blue(nPx)
                            count++
                        }
                    }
                }
                if (count > 0) {
                    outPixels[idx] = Color.argb(a, sumR / count, sumG / count, sumB / count)
                } else {
                    outPixels[idx] = Color.argb(a, Color.red(px), Color.green(px), Color.blue(px))
                }
            }
        }
        return outPixels
    }

    private suspend fun awaitSegmentationMask(inputImage: InputImage): java.nio.FloatBuffer? {
        return suspendCancellableCoroutine { cont ->
            segmenter.process(inputImage)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.foregroundConfidenceMask)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        }
    }

    private fun decodeBoundedBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var inSampleSize = 1
        while (max(rawW / inSampleSize, rawH / inSampleSize) > maxDim) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val rotation = readExifRotation(uri)
        val rotated = if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it !== decoded && !decoded.isRecycled) decoded.recycle()
            }
        } else {
            decoded
        }

        val longest = max(rotated.width, rotated.height)
        if (longest <= maxDim) return rotated

        val scale = maxDim.toFloat() / longest.toFloat()
        val targetW = (rotated.width * scale).toInt().coerceAtLeast(1)
        val targetH = (rotated.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(rotated, targetW, targetH, true).also {
            if (it !== rotated && !rotated.isRecycled) rotated.recycle()
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun close() {
        runCatching { segmenter.close() }
    }

    companion object {
        private const val MAX_INPUT_DIMENSION = 2048
        private const val HF_SPACE_BASE = "https://not-lain-background-removal.hf.space"
        const val ERR_NO_INTERNET = "NO_INTERNET"
    }
}
