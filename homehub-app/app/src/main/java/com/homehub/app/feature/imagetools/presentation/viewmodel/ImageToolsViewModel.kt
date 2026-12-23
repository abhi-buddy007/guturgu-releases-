package com.homehub.app.feature.imagetools.presentation.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.homehub.app.core.util.Result
import com.homehub.app.feature.filetools.data.ArchiveHelper
import com.homehub.app.feature.filetools.data.DocumentSaver
import com.homehub.app.feature.filetools.data.OfficeConverterHelper
import com.homehub.app.feature.filetools.data.PdfConverterHelper
import com.homehub.app.feature.filetools.domain.model.FileToolResult
import com.homehub.app.feature.imagetools.data.AutoBackgroundRemover
import com.homehub.app.feature.imagetools.data.ImageRepositoryImpl
import com.homehub.app.feature.imagetools.domain.ImageRepository
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import com.homehub.app.feature.imagetools.domain.model.ImageSource
import com.homehub.app.feature.imagetools.domain.model.ResizeOption
import com.homehub.app.feature.imagetools.domain.usecase.PickImageUseCase
import com.homehub.app.feature.imagetools.domain.usecase.ProcessImageUseCase
import com.homehub.app.feature.imagetools.domain.usecase.SaveImageUseCase
import com.homehub.app.feature.premium.PremiumManager
import com.homehub.app.feature.premium.domain.model.PremiumFeature
import com.homehub.app.feature.premium.domain.model.QuotaState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * ViewModel coordinating offline single/batch image conversion, Images <-> PDF,
 * ZIP/Unzip, Office (DOCX/XLSX/PPTX) conversion, and quota tracking.
 */
class ImageToolsViewModel(application: Application) : AndroidViewModel(application) {

    enum class ToolMode { IMAGES, PDF, ZIP, OFFICE }

    private val appContext = application.applicationContext
    private val repository: ImageRepository = ImageRepositoryImpl(appContext)
    private val pickImageUseCase = PickImageUseCase(repository)
    private val processImageUseCase = ProcessImageUseCase(repository)
    private val saveImageUseCase = SaveImageUseCase(repository)

    private val documentSaver = DocumentSaver(appContext)
    private val pdfConverterHelper = PdfConverterHelper(appContext, documentSaver)
    private val archiveHelper = ArchiveHelper(appContext, documentSaver)
    private val officeConverterHelper = OfficeConverterHelper(appContext, documentSaver)
    private val autoBackgroundRemover = AutoBackgroundRemover(appContext)

    private val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val activeJobToken = AtomicInteger(0)

    private var selectedImageUris: List<Uri> = emptyList()
    private var selectedFileUris: List<Uri> = emptyList()
    private var selectedFormat: ImageFormat = ImageFormat.WEBP
    private var selectedQuality: Int = DEFAULT_QUALITY
    private var selectedResizeOption: ResizeOption = ResizeOption.ORIGINAL
    private var customWidth: Int? = null
    private var customHeight: Int? = null
    private var targetMaxKb: Int? = null
    private var selectedOfficeFormat: OfficeConverterHelper.OutputFormat =
        OfficeConverterHelper.OutputFormat.PDF

    private val _selectedImageUrisLive = MutableLiveData<List<Uri>>(emptyList())
    val selectedImageUrisLive: LiveData<List<Uri>> = _selectedImageUrisLive

    private val _toolMode = MutableLiveData(ToolMode.IMAGES)
    val toolMode: LiveData<ToolMode> = _toolMode

    private val _sourceState = MutableLiveData<Result<ImageSource>>()
    val sourceState: LiveData<Result<ImageSource>> = _sourceState

    private val _batchInfo = MutableLiveData<String>()
    val batchInfo: LiveData<String> = _batchInfo

    private val _progressLabel = MutableLiveData<String>()
    val progressLabel: LiveData<String> = _progressLabel

    private val _convertState = MutableLiveData<Result<ImageResult>>()
    val convertState: LiveData<Result<ImageResult>> = _convertState

    private val _fileToolState = MutableLiveData<Result<FileToolResult>>()
    val fileToolState: LiveData<Result<FileToolResult>> = _fileToolState

    private val _bgRemoveState = MutableLiveData<Result<AutoBackgroundRemover.BgRemoveOutput>>()
    val bgRemoveState: LiveData<Result<AutoBackgroundRemover.BgRemoveOutput>> = _bgRemoveState

    private val _quotaState = MutableLiveData<QuotaState>()
    val quotaState: LiveData<QuotaState> = _quotaState

    private val _selectedFormatLive = MutableLiveData(selectedFormat)
    val selectedFormatLive: LiveData<ImageFormat> = _selectedFormatLive

    private val _selectedResizeLive = MutableLiveData(selectedResizeOption)
    val selectedResizeLive: LiveData<ResizeOption> = _selectedResizeLive

    private val _selectedOfficeFormatLive = MutableLiveData(selectedOfficeFormat)
    val selectedOfficeFormatLive: LiveData<OfficeConverterHelper.OutputFormat> =
        _selectedOfficeFormatLive

    init {
        PremiumManager.ensureInitialized(appContext)
        refreshQuota()
    }

    fun setToolMode(mode: ToolMode) {
        _toolMode.value = mode
    }

    fun onImagePicked(uri: Uri) {
        selectedImageUris = listOf(uri)
        cachedImageUris = selectedImageUris
        _selectedImageUrisLive.value = selectedImageUris
        _sourceState.postValue(Result.Loading)
        ioExecutor.execute {
            _sourceState.postValue(pickImageUseCase(uri.toString()))
        }
    }

    fun onImagesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        selectedImageUris = uris
        cachedImageUris = selectedImageUris
        _selectedImageUrisLive.value = selectedImageUris
        if (uris.size == 1) {
            onImagePicked(uris.first())
        } else {
            _batchInfo.value = "${uris.size} images selected for batch conversion / PDF"
        }
    }

    fun restoreCachedImageIfAny() {
        if (selectedImageUris.isEmpty() && cachedImageUris.isNotEmpty()) {
            onImagesPicked(cachedImageUris)
        }
    }

    fun clearSelectedImages() {
        selectedImageUris = emptyList()
        cachedImageUris = emptyList()
        _selectedImageUrisLive.value = emptyList()
        _batchInfo.value = "Selection cleared"
    }

    fun setCustomDimensions(width: Int?, height: Int?) {
        customWidth = width?.takeIf { it > 0 }
        customHeight = height?.takeIf { it > 0 }
    }

    fun setTargetMaxKb(kb: Int?) {
        targetMaxKb = kb?.takeIf { it > 0 }
    }

    fun onFilesPicked(uris: List<Uri>, labelPrefix: String) {
        if (uris.isEmpty()) return
        selectedFileUris = uris
        val names = uris.take(2).joinToString(", ") { documentSaver.resolveDisplayName(it) }
        val extra = if (uris.size > 2) " +${uris.size - 2} more" else ""
        _batchInfo.value = "$labelPrefix: $names$extra"
    }

    fun handleSharedUris(uris: List<Uri>, mimeType: String?) {
        if (uris.isEmpty()) return
        val firstName = documentSaver.resolveDisplayName(uris.first()).lowercase()
        val mime = mimeType.orEmpty().lowercase()

        when {
            mime.startsWith("image/") || firstName.endsWith(".jpg") || firstName.endsWith(".jpeg") ||
                firstName.endsWith(".png") || firstName.endsWith(".webp") -> {
                setToolMode(ToolMode.IMAGES)
                onImagesPicked(uris)
            }
            mime == "application/pdf" || firstName.endsWith(".pdf") -> {
                setToolMode(ToolMode.PDF)
                onFilesPicked(uris, "PDF ready")
            }
            mime == "application/zip" || firstName.endsWith(".zip") -> {
                setToolMode(ToolMode.ZIP)
                onFilesPicked(uris, "ZIP ready")
            }
            firstName.endsWith(".docx") || firstName.endsWith(".xlsx") || firstName.endsWith(".pptx") ||
                mime.contains("officedocument") -> {
                setToolMode(ToolMode.OFFICE)
                onFilesPicked(uris, "Office file ready")
            }
            else -> {
                setToolMode(ToolMode.ZIP)
                onFilesPicked(uris, "Files ready to ZIP")
            }
        }
    }

    fun onFormatSelected(format: ImageFormat) {
        selectedFormat = format
        _selectedFormatLive.value = format
    }

    fun onQualityChanged(quality: Int) {
        selectedQuality = quality.coerceIn(1, 100)
    }

    fun onResizeOptionSelected(option: ResizeOption) {
        selectedResizeOption = option
        _selectedResizeLive.value = option
    }

    fun onOfficeFormatSelected(format: OfficeConverterHelper.OutputFormat) {
        selectedOfficeFormat = format
        _selectedOfficeFormatLive.value = format
    }

    fun onConvertClicked() {
        val uris = selectedImageUris
        if (uris.isEmpty()) {
            _convertState.value = Result.Error("Please select one or more images first.")
            return
        }
        if (!PremiumManager.canUse(PremiumFeature.IMAGE_CONVERT)) {
            _convertState.value = Result.Error("Daily free conversion limit reached.")
            return
        }

        val token = activeJobToken.incrementAndGet()
        val formatSnapshot = selectedFormat
        val qualitySnapshot = selectedQuality
        val resizeSnapshot = selectedResizeOption
        val customWSnapshot = customWidth
        val customHSnapshot = customHeight
        val targetKbSnapshot = targetMaxKb

        if (uris.size == 1) {
            _convertState.value = Result.Loading
            _progressLabel.value = "Converting image..."
            ioExecutor.execute {
                if (activeJobToken.get() != token) return@execute
                val processed = processImageUseCase(
                    uriString = uris.first().toString(),
                    targetFormat = formatSnapshot,
                    quality = qualitySnapshot,
                    resizeOption = resizeSnapshot,
                    customWidth = customWSnapshot,
                    customHeight = customHSnapshot,
                    targetMaxKb = targetKbSnapshot
                )
                if (activeJobToken.get() != token) return@execute
                when (processed) {
                    is Result.Success -> {
                        when (val saved = saveImageUseCase(processed.data)) {
                            is Result.Success -> {
                                runCatching { PremiumManager.track(PremiumFeature.IMAGE_CONVERT) }
                                refreshQuota()
                                if (activeJobToken.get() == token) {
                                    _convertState.postValue(saved)
                                }
                            }
                            is Result.Error -> _convertState.postValue(saved)
                            is Result.Loading -> Unit
                        }
                    }
                    is Result.Error -> _convertState.postValue(processed)
                    is Result.Loading -> Unit
                }
            }
        } else {
            _fileToolState.value = Result.Loading
            ioExecutor.execute {
                val savedNames = mutableListOf<String>()
                var totalBytes = 0L
                for (i in uris.indices) {
                    if (activeJobToken.get() != token) return@execute
                    _progressLabel.postValue("Converting ${i + 1} / ${uris.size}...")
                    val processed = processImageUseCase(
                        uriString = uris[i].toString(),
                        targetFormat = formatSnapshot,
                        quality = qualitySnapshot,
                        resizeOption = resizeSnapshot,
                        customWidth = customWSnapshot,
                        customHeight = customHSnapshot,
                        targetMaxKb = targetKbSnapshot
                    )
                    when (processed) {
                        is Result.Success -> {
                            when (val saved = saveImageUseCase(processed.data)) {
                                is Result.Success -> {
                                    savedNames.add(saved.data.outputFileName ?: "image_${i + 1}")
                                    totalBytes += saved.data.sizeBytes
                                    runCatching { PremiumManager.track(PremiumFeature.IMAGE_CONVERT) }
                                }
                                is Result.Error -> {
                                    _fileToolState.postValue(saved)
                                    return@execute
                                }
                                is Result.Loading -> Unit
                            }
                        }
                        is Result.Error -> {
                            _fileToolState.postValue(processed)
                            return@execute
                        }
                        is Result.Loading -> Unit
                    }
                }
                refreshQuota()
                if (activeJobToken.get() == token) {
                    _fileToolState.postValue(
                        Result.Success(
                            FileToolResult(
                                title = "Batch Converted ${savedNames.size} Images",
                                outputFileNames = savedNames,
                                locationLabel = "Pictures/GuturGu/",
                                totalBytes = totalBytes
                            )
                        )
                    )
                }
            }
        }
    }

    fun onImagesToPdfClicked(customFolderUri: Uri? = null) {
        val uris = selectedImageUris
        if (uris.isEmpty()) {
            _fileToolState.value = Result.Error("Please select images first (using Select Images).")
            return
        }
        val token = activeJobToken.incrementAndGet()
        _fileToolState.value = Result.Loading
        ioExecutor.execute {
            val result = pdfConverterHelper.imagesToPdf(uris, customFolderUri) { current, total ->
                _progressLabel.postValue("Adding page $current / $total...")
            }
            if (activeJobToken.get() == token) {
                if (result is Result.Success) {
                    runCatching { PremiumManager.track(PremiumFeature.IMAGE_CONVERT) }
                    refreshQuota()
                }
                _fileToolState.postValue(result)
            }
        }
    }

    fun onPdfToImagesClicked(customFolderUri: Uri? = null) {
        val pdfUri = selectedFileUris.firstOrNull()
        if (pdfUri == null) {
            _fileToolState.value = Result.Error("Please select a PDF file first.")
            return
        }
        val token = activeJobToken.incrementAndGet()
        val formatSnapshot = selectedFormat
        val qualitySnapshot = selectedQuality
        _fileToolState.value = Result.Loading
        ioExecutor.execute {
            val result = pdfConverterHelper.pdfToImages(pdfUri, formatSnapshot, qualitySnapshot, customFolderUri) { page, total ->
                _progressLabel.postValue("Rendering page $page / $total...")
            }
            if (activeJobToken.get() == token) {
                if (result is Result.Success) {
                    runCatching { PremiumManager.track(PremiumFeature.IMAGE_CONVERT) }
                    refreshQuota()
                }
                _fileToolState.postValue(result)
            }
        }
    }

    fun onZipFilesClicked() {
        val uris = if (selectedFileUris.isNotEmpty()) selectedFileUris else selectedImageUris
        if (uris.isEmpty()) {
            _fileToolState.value = Result.Error("Please select files to compress into ZIP.")
            return
        }
        val token = activeJobToken.incrementAndGet()
        _fileToolState.value = Result.Loading
        _progressLabel.value = "Creating ZIP archive..."
        ioExecutor.execute {
            val result = archiveHelper.zipFiles(uris)
            if (activeJobToken.get() == token) {
                _fileToolState.postValue(result)
            }
        }
    }

    fun onUnzipFileClicked() {
        val zipUri = selectedFileUris.firstOrNull()
        if (zipUri == null) {
            _fileToolState.value = Result.Error("Please select a .zip file to extract.")
            return
        }
        val token = activeJobToken.incrementAndGet()
        _fileToolState.value = Result.Loading
        _progressLabel.value = "Extracting ZIP archive..."
        ioExecutor.execute {
            val result = archiveHelper.unzipFile(zipUri)
            if (activeJobToken.get() == token) {
                _fileToolState.postValue(result)
            }
        }
    }

    fun onConvertOfficeClicked() {
        val officeUri = selectedFileUris.firstOrNull()
        if (officeUri == null) {
            _fileToolState.value = Result.Error("Please select a .docx, .xlsx, or .pptx file first.")
            return
        }
        val token = activeJobToken.incrementAndGet()
        val outFormat = selectedOfficeFormat
        _fileToolState.value = Result.Loading
        _progressLabel.value = "Converting Office document..."
        ioExecutor.execute {
            val result = officeConverterHelper.convert(officeUri, outFormat)
            if (activeJobToken.get() == token) {
                if (result is Result.Success) {
                    runCatching { PremiumManager.track(PremiumFeature.IMAGE_CONVERT) }
                    refreshQuota()
                }
                _fileToolState.postValue(result)
            }
        }
    }

    fun refreshQuota() {
        when (val result = PremiumManager.checkQuota(PremiumFeature.IMAGE_CONVERT)) {
            is Result.Success -> _quotaState.postValue(result.data)
            else -> Unit
        }
    }

    /**
     * Background Removal: Cloud HD AI (uses internet) or Offline On-Device AI.
     */
    fun onRemoveBackgroundClicked(forceOffline: Boolean = false) {
        val uri = selectedImageUris.firstOrNull()
        if (uri == null) {
            _bgRemoveState.value = Result.Error("Please select an image first.")
            return
        }
        val token = activeJobToken.incrementAndGet()
        _progressLabel.value = if (forceOffline) {
            "Running offline AI cutout..."
        } else {
            "Connecting to HD Cloud AI..."
        }
        _bgRemoveState.value = Result.Loading
        vmScope.launch {
            val result = autoBackgroundRemover.removeBackground(uri, forceOffline) { status ->
                _progressLabel.postValue(status)
            }
            if (activeJobToken.get() == token) {
                _bgRemoveState.value = result
            }
        }
    }

    fun onSaveTransparentPng(bytes: ByteArray, width: Int, height: Int) {
        val token = activeJobToken.incrementAndGet()
        _progressLabel.value = "Saving transparent PNG..."
        _convertState.value = Result.Loading
        ioExecutor.execute {
            val saved = saveImageUseCase(
                ImageResult(
                    bytes = bytes,
                    format = ImageFormat.PNG,
                    width = width,
                    height = height
                )
            )
            if (activeJobToken.get() == token) {
                if (saved is Result.Success) {
                    runCatching { PremiumManager.track(PremiumFeature.IMAGE_CONVERT) }
                    refreshQuota()
                }
                _convertState.postValue(saved)
            }
        }
    }

    override fun onCleared() {
        activeJobToken.incrementAndGet()
        vmScope.cancel()
        autoBackgroundRemover.close()
        ioExecutor.shutdownNow()
        super.onCleared()
    }

    companion object {
        private const val DEFAULT_QUALITY = 85
        @Volatile
        private var cachedImageUris: List<Uri> = emptyList()
    }
}
