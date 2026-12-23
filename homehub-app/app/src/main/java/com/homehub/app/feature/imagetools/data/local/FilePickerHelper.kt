package com.homehub.app.feature.imagetools.data.local

import android.net.Uri
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Registers system pickers for single/multiple images and documents/archives.
 *
 * Uses Photo Picker on Android 13+ (no storage permissions required) and
 * Storage Access Framework (`OpenDocument` / `OpenMultipleDocuments`) for PDF, ZIP, and Office files.
 */
class FilePickerHelper(
    caller: ActivityResultCaller,
    private val onImageSelected: (Uri?) -> Unit,
    private val onMultipleImagesSelected: (List<Uri>) -> Unit = {},
    private val onSingleFileSelected: (Uri?) -> Unit = {},
    private val onMultipleFilesSelected: (List<Uri>) -> Unit = {}
) {
    private val singleImageLauncher: ActivityResultLauncher<PickVisualMediaRequest> =
        caller.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            onImageSelected(uri)
        }

    private val multipleImagesLauncher: ActivityResultLauncher<PickVisualMediaRequest> =
        caller.registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
            onMultipleImagesSelected(uris)
        }

    private val singleFileLauncher: ActivityResultLauncher<Array<String>> =
        caller.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            onSingleFileSelected(uri)
        }

    private val multipleFilesLauncher: ActivityResultLauncher<Array<String>> =
        caller.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            onMultipleFilesSelected(uris)
        }

    fun launchImagePicker() {
        singleImageLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    fun launchMultipleImagePicker() {
        multipleImagesLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    fun launchSingleFilePicker(mimeTypes: Array<String>) {
        singleFileLauncher.launch(mimeTypes)
    }

    fun launchMultipleFilesPicker(mimeTypes: Array<String>) {
        multipleFilesLauncher.launch(mimeTypes)
    }
}
