package com.homehub.app

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date

class MainActivity : AppCompatActivity() {

    private data class TransferEntry(
        val id: String,
        val name: String,
        val direction: String,
        val status: String,
        val bytes: Long,
        val totalBytes: Long,
        val startedAt: Long,
        val speedBytesPerSecond: Long = 0L,
        val downloadManagerId: Long = -1L,
        val url: String? = null
    )

    private lateinit var statusPill: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var btnTheme: Button
    private lateinit var btnTransfersFab: Button
    private lateinit var btnTransferUpload: Button
    private lateinit var btnCloseTransfers: Button
    private lateinit var recyclerView: RecyclerView
    private lateinit var swipeRefreshLayout: androidx.swiperefreshlayout.widget.SwipeRefreshLayout
    private lateinit var btnTopRefresh: android.widget.ImageButton
    private lateinit var loadingLayout: LinearLayout
    private lateinit var loadingMsg: TextView
    private lateinit var hintText: TextView
    private lateinit var searchMedia: EditText

    private lateinit var tabAll: Button
    private lateinit var tabVideos: Button
    private lateinit var tabPhotos: Button
    private lateinit var tabMusic: Button
    private lateinit var tabApks: Button
    private lateinit var tabDocs: Button
    private lateinit var categoryTabs: HorizontalScrollView
    private lateinit var transferHistoryScroll: ScrollView
    private lateinit var transferHistoryList: LinearLayout
    private lateinit var transferHistoryEmpty: TextView

    // Host session card + Client timer chip
    private lateinit var sessionCard: androidx.cardview.widget.CardView
    private lateinit var sessionMiniBar: LinearLayout
    private lateinit var sessionMiniTimer: TextView
    private lateinit var sessionExpandedContent: LinearLayout
    private var isSessionCardCollapsed = false
    private lateinit var sessionModeLabel: TextView
    private lateinit var sessionTimerText: TextView
    private lateinit var sessionProgress: ProgressBar
    private lateinit var sessionInfoText: TextView
    private lateinit var btnExtendSession: Button
    private lateinit var btnStopSession: Button
    private lateinit var clientTimerChip: LinearLayout
    private lateinit var clientTimerText: TextView
    private lateinit var btnRequestExtend: Button
    private lateinit var tvHotspotInfo: TextView
    private lateinit var tvSessionPin: TextView
    private lateinit var tvHostIpHint: TextView
    private lateinit var tvSessionProfileBadge: TextView
    private lateinit var tvSessionServingAs: TextView
    private lateinit var tvSessionFolderSummary: TextView
    private lateinit var tvSessionAccessSummary: TextView
    private lateinit var btnEditActiveProfile: TextView
    private lateinit var ivHostQr: ImageView
    private lateinit var btnUploadFab: ImageButton
    private var lastPickedShareUris: List<Uri> = emptyList()
    private lateinit var fabMenuBackdrop: View
    private lateinit var fabSpeedDialContainer: LinearLayout
    private lateinit var fabActionScan: LinearLayout
    private lateinit var fabActionNewFolder: LinearLayout
    private lateinit var fabActionDownloadHistory: LinearLayout
    private lateinit var fabActionUpload: LinearLayout
    private lateinit var tvHeaderModeBadge: TextView
    private var isSpeedDialOpen: Boolean = false
    private var isSpeedDialAnimating: Boolean = false
    private var isBottomChromeHidden: Boolean = false
    private var topHintJob: kotlinx.coroutines.Job? = null
    private var isServerBubbleOpen: Boolean = false
    private var hasPlayedTopHintOnce: Boolean = false
    private lateinit var btnTopSearch: android.widget.ImageButton
    private var optProgressBanner: View? = null
    private var tvOptBannerTitle: TextView? = null
    private var tvOptBannerPct: TextView? = null
    private var tvOptBannerQueue: TextView? = null
    private var tvOptBannerFile: TextView? = null
    private var pbOptBanner: ProgressBar? = null
    private var optQueueDialog: android.app.AlertDialog? = null
    private var optDialogTitle: TextView? = null
    private var optDialogProgress: ProgressBar? = null
    private var optDialogBody: TextView? = null
    private val optProgressListener: (VideoOptimizer.ProgressState?) -> Unit = { state ->
        updateOptimizationBannerUi(state)
    }
    private lateinit var btnTopTools: LinearLayout
    private var activeMenuAvatarView: ImageView? = null
    private lateinit var searchBarRow: LinearLayout
    private lateinit var btnCloseSearch: Button
    private lateinit var bottomNavPill: LinearLayout
    private lateinit var bottomNavTabsContainer: LinearLayout
    private lateinit var navMedia: LinearLayout
    private lateinit var navFiles: LinearLayout
    private lateinit var navSettings: LinearLayout
    private lateinit var navProfile: LinearLayout
    private lateinit var ivNavMedia: ImageView
    private lateinit var ivNavFiles: ImageView
    private lateinit var ivNavSettings: ImageView
    private lateinit var ivNavProfile: ImageView
    private lateinit var tvNavMedia: TextView
    private lateinit var tvNavFiles: TextView
    private lateinit var tvNavSettings: TextView
    private lateinit var tvNavProfile: TextView
    private var lastContentTab = "media"
    private lateinit var filesActionBar: LinearLayout
    private lateinit var tvSelectedFolderName: TextView
    private lateinit var btnSelectFolder: Button
    private lateinit var btnNewFolder: Button
    private lateinit var btnHostFolderWifi: Button
    private var hostSafTreeUri: Uri? = null
    private var guestSafTreeUri: Uri? = null
    private val localMediaFiles = mutableListOf<MediaFile>()
    private val localMediaStoreFiles = mutableListOf<MediaFile>()
    private val hostSafFiles = mutableListOf<MediaFile>()
    private val guestSafFiles = mutableListOf<MediaFile>()
    private val guestSafSubfolders = mutableListOf<MediaFile>()
    private var isInlineFoldersVisible: Boolean = true
    private val inlineFolderPath = mutableListOf<String>()
    private val inlineFolderItems = mutableListOf<MediaFile>()
    private lateinit var inlineFolderBackBar: View
    private lateinit var tvInlineFolderPath: TextView
    private lateinit var topHeaderBar: View
    private lateinit var filesHeaderBar: View
    private lateinit var mosaicLayoutManager: GridLayoutManager
    private lateinit var filesLinearLayoutManager: androidx.recyclerview.widget.LinearLayoutManager
    private var isFilesHeaderHidden: Boolean = false
    private var filesHeaderAnimator: android.animation.ValueAnimator? = null
    private var lastBottomNavClickMs: Long = 0L
    private var isGuestSafBrowse = false
    private val workspaceFiles = mutableListOf<MediaFile>()
    private var currentWorkspaceDir: java.io.File? = null

    private fun getWorkspaceRoot(): java.io.File {
        val base = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
            ?: java.io.File(filesDir, "documents")
        return java.io.File(base, "MyFolders").apply { if (!exists()) mkdirs() }
    }

    private val importFilesToWorkspaceLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        val targetDir = currentWorkspaceDir ?: getWorkspaceRoot()
        mainScope.launch {
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                var count = 0
                for (uri in uris) {
                    val name = runCatching {
                        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "file_${System.currentTimeMillis()}"
                    val safeName = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    var dest = java.io.File(targetDir, safeName)
                    if (dest.exists()) {
                        val dot = safeName.lastIndexOf('.')
                        val base = if (dot > 0) safeName.substring(0, dot) else safeName
                        val ext = if (dot > 0) safeName.substring(dot) else ""
                        dest = java.io.File(targetDir, "${base}_${System.currentTimeMillis()}$ext")
                    }
                    runCatching {
                        contentResolver.openInputStream(uri)?.use { input ->
                            java.io.BufferedOutputStream(java.io.FileOutputStream(dest), 65536).use { out ->
                                input.copyTo(out)
                                out.flush()
                            }
                        }
                        count++
                    }
                }
                count
            }
            if (copied > 0) {
                IosDialogHelper.show(
                    context = this@MainActivity,
                    title = "Files Added",
                    message = "Added $copied file(s) to your workspace.",
                    positiveText = "OK"
                )
                loadWorkspaceFilesAsync()
            }
        }
    }

    private fun loadWorkspaceFilesAsync() {
        val dir = (currentWorkspaceDir ?: getWorkspaceRoot()).also { if (!it.exists()) it.mkdirs() }
        mainScope.launch {
            val items = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val raw = dir.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
                val dirs = raw.filter { it.isDirectory }.sortedBy { it.name.lowercase() }.map { sub ->
                    val childCount = sub.listFiles()?.count { !it.name.startsWith(".") } ?: 0
                    MediaFile(
                        name = sub.name,
                        category = dir.name,
                        kind = "folder",
                        sizeBytes = 0L,
                        formattedSize = "$childCount items",
                        extension = "",
                        downloadUrl = "",
                        viewUrl = "workspace://${sub.absolutePath}",
                        modifiedTime = sub.lastModified()
                    )
                }
                val files = raw.filter { it.isFile }.sortedByDescending { it.lastModified() }.map { f ->
                    val ext = f.extension.lowercase()
                    val kind = when (ext) {
                        "jpg", "jpeg", "png", "webp", "gif", "heic" -> "image"
                        "mp4", "mkv", "mov", "avi", "webm", "3gp" -> "video"
                        "mp3", "wav", "m4a", "aac", "ogg", "flac" -> "audio"
                        "pdf" -> "pdf"
                        "doc", "docx", "txt", "csv", "xls", "xlsx", "ppt", "pptx" -> "doc"
                        else -> "file"
                    }
                    val sizeBytes = f.length()
                    val formatted = android.text.format.Formatter.formatShortFileSize(applicationContext, sizeBytes)
                    val fileUriStr = Uri.fromFile(f).toString()
                    MediaFile(
                        name = f.name,
                        category = dir.name,
                        kind = kind,
                        sizeBytes = sizeBytes,
                        formattedSize = formatted,
                        extension = ext,
                        downloadUrl = "",
                        viewUrl = fileUriStr,
                        thumbUrl = if (kind in listOf("image", "video")) fileUriStr else "",
                        modifiedTime = f.lastModified()
                    )
                }
                dirs + files
            }
            workspaceFiles.clear()
            workspaceFiles.addAll(items)
            if (activeAppMode == AppMode.GUEST && currentFilter == "files") {
                applyFilter(animate = false, scrollToTop = false)
            }
        }
    }

    private fun showCreateWorkspaceFolderDialog() {
        IosDialogHelper.showInput(
            context = this,
            title = "Create Folder",
            hint = "Folder name",
            positiveText = "Create",
            negativeText = "Cancel"
        ) { rawName ->
            val name = rawName.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (name.isBlank()) {
                Toast.makeText(this, "Enter a folder name", Toast.LENGTH_SHORT).show()
                return@showInput
            }
            val parent = currentWorkspaceDir ?: getWorkspaceRoot()
            val newDir = java.io.File(parent, name)
            if (!newDir.exists() && newDir.mkdirs()) {
                loadWorkspaceFilesAsync()
            } else {
                Toast.makeText(this, "Folder already exists", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private var guestMediaSubFilter = "media"
    private var mediaFilterPopup: android.widget.PopupWindow? = null
    private var pendingDeleteFiles: List<MediaFile> = emptyList()
    private val localScanExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val mainScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
    )
    private var pendingNetworkAction: (() -> Unit)? = null
    private var appMode: String = "host"
    private var activeAppMode: AppMode = AppMode.GUEST
    private var isActivityForeground: Boolean = false
    private var invitationDialog: android.app.Dialog? = null
    private var isEmergencyDialogShowing: Boolean = false
    private lateinit var hostDashboardScroll: ScrollView
    private lateinit var hostDashQrContainer: LinearLayout
    private lateinit var tvHostDashStatus: TextView
    private lateinit var ivHostDashQr: ImageView
    private lateinit var tvHostDashAddress: TextView
    private lateinit var tvHostDashPinCode: TextView
    private lateinit var tvHostDashPinTimer: TextView
    private lateinit var btnHostDashToggle: Button
    private lateinit var btnHostDashAddFolder: Button
    private lateinit var hostDashFoldersList: LinearLayout
    private lateinit var switchHostPermRead: androidx.appcompat.widget.SwitchCompat
    private lateinit var switchHostPermDownload: androidx.appcompat.widget.SwitchCompat
    private lateinit var switchHostPermUpload: androidx.appcompat.widget.SwitchCompat
    private lateinit var switchHostPermDelete: androidx.appcompat.widget.SwitchCompat
    private lateinit var clientDisconnectedCard: LinearLayout
    private lateinit var btnClientOpenConnect: Button
    private val isGuestMode: Boolean
        get() = activeAppMode == AppMode.GUEST && !PhoneServerService.isRunning && !ClientSessionManager.isConnected
    private lateinit var reconnectBanner: TextView
    private lateinit var shimmerLayout: LinearLayout
    private lateinit var fileTypeTagsScroll: HorizontalScrollView
    private lateinit var fileTypeTagsContainer: LinearLayout
    private var selectedFileTypeTag: String = "ALL"
    private lateinit var selectionActionBar: LinearLayout
    private lateinit var selectionBottomBar: LinearLayout
    private lateinit var tvSelectionCount: TextView
    private lateinit var btnDownloadZip: Button
    private lateinit var btnCancelSelection: Button
    private lateinit var btnSortFiles: Button
    private lateinit var btnToggleFolders: Button
    private var shimmerAnimator: android.animation.ObjectAnimator? = null
    private var reconnectAttempts = 0
    private var currentSort = "date" // date | name | size_desc | size_asc
    private var isFoldersView = false
    private var selectedFolderCategory: String? = null
    private var timerRunnable: Runnable? = null
    private var sessionTotalMs = 0L
    private var lastQrContent: String = ""
    private var pendingHostStart: (() -> Unit)? = null

    private val httpClient get() = ClientSessionManager.httpClient

    private var activeFilesCall: Call? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val allFiles = mutableListOf<MediaFile>()
    private val transferHistory = mutableListOf<TransferEntry>()
    private val downloadSpeedSamples = mutableMapOf<Long, Pair<Long, Long>>()
    private val downloadSmoothedSpeeds = mutableMapOf<Long, Long>()
    private var currentFilter = "media"
    private var lastSessionMode: String = "indefinite"
    private var lastSessionRemaining: String = ""
    private lateinit var adapter: MediaAdapter
    private val downloadMonitor = object : Runnable {
        override fun run() = syncDownloadHistory()
    }
    private val sessionPingRunnable = object : Runnable {
        override fun run() {
            sendSessionPing()
            mainHandler.postDelayed(this, 5_000L)
        }
    }

    companion object {
        private val ACTIVE_TRANSFER_STATES = setOf("Queued", "Downloading", "Uploading")
        private const val MAX_TRANSFER_HISTORY = 100
    }

    private var pendingShareAction = PendingShareAction.NONE
    private var pendingServerStart: (() -> Unit)? = null

    private val profileSetupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val action = pendingShareAction
        val serverStart = pendingServerStart
        pendingShareAction = PendingShareAction.NONE
        pendingServerStart = null
        if (result.resultCode == RESULT_OK) {
            if (serverStart != null) {
                serverStart.invoke()
            } else if (action == PendingShareAction.QUICK_SHARE) {
                startActivity(Intent(this, com.homehub.app.feature.quickshare.QuickShareActivity::class.java))
            }
        }
    }

    private val pickProfileImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            saveProfilePictureFromUri(uri)
        }
    }

    private val profileSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        when (result.data?.getStringExtra(com.homehub.app.feature.profile.ProfileSettingsActivity.EXTRA_RESULT_ACTION)) {
            com.homehub.app.feature.profile.ProfileSettingsActivity.ACTION_OPEN_TRANSFERS -> {
                if (currentFilter == "transfers") showFilesScreen() else showTransfersScreen()
            }
            com.homehub.app.feature.profile.ProfileSettingsActivity.ACTION_OPEN_TRANSFER_LOG -> {
                showTransferLogSheet()
            }
            com.homehub.app.feature.profile.ProfileSettingsActivity.ACTION_OPEN_SERVER_CONFIG -> {
                showPhoneServerConfigDialog()
            }
            com.homehub.app.feature.profile.ProfileSettingsActivity.ACTION_CHANGE_AVATAR -> {
                pickProfileImageLauncher.launch("image/*")
            }
            com.homehub.app.feature.profile.ProfileSettingsActivity.ACTION_OPEN_PRIVATE -> {
                openPrivateFolderSection()
            }
            com.homehub.app.feature.profile.ProfileSettingsActivity.ACTION_DISCONNECT -> {
                stopService(Intent(this, ClientKeepAliveService::class.java))
                ClientSessionManager.clear(this)
                startActivity(Intent(this, ClientActivity::class.java))
                finish()
            }
        }
    }

    private var pendingGalleryMoveFiles: List<MediaFile> = emptyList()
    private val moveGalleryToFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { destTreeUri: Uri? ->
        val files = pendingGalleryMoveFiles
        pendingGalleryMoveFiles = emptyList()
        if (destTreeUri == null || files.isEmpty()) return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                destTreeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val destDoc = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, destTreeUri)
        if (destDoc == null || !destDoc.canWrite()) {
            Toast.makeText(this, "Selected folder is not writable", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        Toast.makeText(this, "Moving ${files.size} item(s)...", Toast.LENGTH_SHORT).show()
        localScanExecutor.execute {
            val movedList = mutableListOf<MediaFile>()
            files.forEach { f ->
                val srcUri = runCatching { Uri.parse(f.viewUrl) }.getOrNull() ?: return@forEach
                val mime = if (f.kind.equals("video", true)) "video/*" else "image/*"
                val created = runCatching { destDoc.createFile(mime, f.name) }.getOrNull() ?: return@forEach
                val copied = runCatching {
                    contentResolver.openInputStream(srcUri)?.use { inp ->
                        contentResolver.openOutputStream(created.uri)?.use { out ->
                            inp.copyTo(out, bufferSize = 64 * 1024)
                            out.flush()
                        }
                    }
                    created.length() > 0L
                }.getOrDefault(false)
                if (copied) movedList.add(f) else runCatching { created.delete() }
            }
            mainHandler.post {
                if (movedList.isNotEmpty()) {
                    if (isGuestMode) deleteLocalFiles(movedList)
                    else Toast.makeText(this, "Moved ${movedList.size} item(s)", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Could not move selected items", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // File Picker for Uploading to PC HomeServer
    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            uploadFileToServer(uri)
        }
    }

    private val pickMultipleUploadLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        uris.forEach { uri ->
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            uploadFileToServer(uri)
        }
    }

    // SAF Folder Picker for Files tab & Selective Wi-Fi Hosting
    private val selectSafFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) { }
            }
            val isHostPick = activeAppMode == AppMode.HOST
            if (isHostPick) {
                hostSafTreeUri = uri
                com.homehub.app.feature.host.HostSafRepository.saveTreeUri(this, uri)
            } else {
                guestSafTreeUri = uri
                com.homehub.app.feature.host.HostSafRepository.saveGuestTreeUri(this, uri)
                isGuestSafBrowse = true
            }
            updateSelectedFolderLabel()
            scanSafFolderAsync(uri, forHost = isHostPick)
            if (!isHostPick) {
                ensureAudioPermissionIfNeeded()
            }
        }
    }

    private var hasPromptedAudioPerm = false

    private val audioPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            loadLocalMediaAsync()
        }
    }

    private val mediaPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) {
            loadLocalMediaAsync()
        } else {
            Toast.makeText(this, "Media permission required to show local photos & videos", Toast.LENGTH_SHORT).show()
        }
    }

    private val networkPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        pendingNetworkAction?.invoke()
        pendingNetworkAction = null
    }

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && pendingDeleteFiles.isNotEmpty()) {
            removeDeletedFilesFromLists(pendingDeleteFiles)
            Toast.makeText(this, "Deleted ${pendingDeleteFiles.size} item(s)", Toast.LENGTH_SHORT).show()
        }
        pendingDeleteFiles = emptyList()
    }

    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val switchMode = result.data?.getStringExtra(com.homehub.app.feature.settings.SettingsActivity.EXTRA_SWITCH_MODE)
            when (switchMode) {
                AppMode.GUEST.key -> if (activeAppMode != AppMode.GUEST) switchToGuestMode()
                AppMode.HOST.key -> if (activeAppMode != AppMode.HOST) switchToHostMode()
                AppMode.CLIENT.key -> if (activeAppMode != AppMode.CLIENT) switchToClientMode()
            }
            if (result.data?.getBooleanExtra(com.homehub.app.feature.settings.SettingsActivity.EXTRA_RESET_GRID, false) == true) {
                setupResponsiveLayout()
            }
        }
    }

    private val serverSelectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            when (result.data?.getStringExtra(ServerSelectionActivity.EXTRA_SELECTED_MODE)) {
                AppMode.HOST.key -> {
                    if (activeAppMode != AppMode.HOST) {
                        switchToHostMode()
                    }
                }
                AppMode.CLIENT.key -> {
                    if (activeAppMode != AppMode.CLIENT) {
                        switchToClientMode()
                    } else if (!ClientSessionManager.isConnected) {
                        startActivity(Intent(this, ClientActivity::class.java))
                    }
                }
            }
        }
    }

    // Folder Picker for Phone Server shared storage
    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) { }
            val docFile = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, uri)
            val folderName = docFile?.name ?: "Selected Folder"

            val phoneProfile = ServerConfig.getPhoneServerProfile(this)
            phoneProfile.storageUri = uri.toString()
            phoneProfile.storageName = folderName
            ServerConfig.saveProfile(this, phoneProfile)

            // Keep ProfileDatabase & live SessionManager synced with the newly selected folder
            val db = ProfileDatabase(this)
            val existing = db.getHostProfiles().firstOrNull()
            val canRead = existing?.canRead ?: SessionManager.canRead
            val canDownload = existing?.canDownload ?: SessionManager.canDownload
            val canWrite = existing?.canWrite ?: SessionManager.canWrite
            val canDelete = existing?.canDelete ?: SessionManager.canDelete
            val updatedFolders = listOf(FolderPermission(uri.toString(), folderName, canRead, canDownload, canWrite, canDelete))
            val savedId = db.saveHostProfile(
                HostProfile(
                    id = existing?.id ?: 0L,
                    profileName = existing?.profileName ?: SessionManager.activeProfileName.ifBlank { "Home Server" },
                    folders = updatedFolders,
                    pin = existing?.pin.orEmpty(),
                    canRead = canRead,
                    canDownload = canDownload,
                    canWrite = canWrite,
                    canDelete = canDelete
                )
            )
            if (PhoneServerService.isRunning) {
                SessionManager.updateProfileState(
                    profileId = savedId,
                    profileName = existing?.profileName ?: SessionManager.activeProfileName,
                    folders = updatedFolders,
                    read = canRead,
                    download = canDownload,
                    write = canWrite,
                    delete = canDelete
                )
                refreshActiveSessionChips()
                loadFilesFromServer()
            }

            Toast.makeText(this, "Shared folder set: $folderName", Toast.LENGTH_SHORT).show()
            showPhoneServerConfigDialog()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* permission result handled */ }

    private val hotspotPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        val action = pendingHostStart
        pendingHostStart = null
        action?.invoke()
    }

    private val qrScanLauncher = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
        if (result.contents != null) {
            handleScannedServerQr(result.contents)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val savedMode = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
            .getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_YES)
        AppCompatDelegate.setDefaultNightMode(savedMode)
        val isTvDevice = DeviceUtils.isTv(this)
        val incomingMode = if (isTvDevice) "client" else intent.getStringExtra("mode")
        val preThemeMode = when {
            isTvDevice -> AppMode.CLIENT
            incomingMode.equals("host", ignoreCase = true) || (incomingMode == null && PhoneServerService.isRunning) -> AppMode.HOST
            incomingMode.equals("client", ignoreCase = true) -> AppMode.CLIENT
            incomingMode.equals("guest", ignoreCase = true) -> AppMode.GUEST
            else -> ModeManager.getMode(this)
        }
        ModeManager.applyModeTheme(this, preThemeMode)
        super.onCreate(savedInstanceState)
        ClientSessionManager.bindContext(this)
        Thread { com.homehub.app.feature.smartbuffer.SmartBufferManager.cleanupStaleParts(applicationContext) }.start()

        if (!isTvDevice && incomingMode == null && !PhoneServerService.isRunning) {
            startActivity(Intent(this, ModeSelectActivity::class.java))
            finish()
            return
        }
        appMode = if (isTvDevice) "client" else (incomingMode ?: if (PhoneServerService.isRunning) "host" else "guest")
        activeAppMode = when {
            isTvDevice -> AppMode.CLIENT
            appMode.equals("host", ignoreCase = true) -> AppMode.HOST
            appMode.equals("client", ignoreCase = true) -> AppMode.CLIENT
            else -> AppMode.GUEST
        }
        ModeManager.setMode(this, activeAppMode)

        setContentView(R.layout.activity_main)
        DeviceUtils.applySystemBarInsets(this)

        if (!isTvDevice && activeAppMode != AppMode.GUEST && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        initViews()
        setupResponsiveLayout()
        setupCategoryTabs()
        if (isTvDevice) {
            setupTvLeftRail()
        } else {
            loadTransferHistory()
            syncDownloadHistory()
        }

        statusPill.setOnClickListener { showPhoneServerConfigDialog() }
        btnTransfersFab.setOnClickListener {
            if (isGuestMode) {
                showGuestModePrompt()
            } else if (currentFilter == "transfers") {
                showFilesScreen()
            } else {
                showTransfersScreen()
            }
        }
        btnTransferUpload.setOnClickListener {
            if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canUpload) {
                showUploadDeniedPopup()
                return@setOnClickListener
            }
            pickFileLauncher.launch(arrayOf("*/*"))
        }
        btnCloseTransfers.setOnClickListener { showFilesScreen() }
        setupThemeToggle()
        setupHomeShortcuts()

        when (activeAppMode) {
            AppMode.GUEST -> {
                ModeManager.stopAllNetworking(this)
                currentFilter = "media"
                lastContentTab = "media"
                restorePersistedSafFolder()
                ensureLocalMediaLoaded()
            }
            AppMode.HOST -> {
                localMediaFiles.clear()
                restorePersistedSafFolder()
                currentFilter = if (PhoneServerService.isRunning) guestMediaSubFilter else "server_status"
                lastContentTab = currentFilter
                configureBottomNavForMode()
        startTopHintTypewriter()
                applyFilter()
            }
            AppMode.CLIENT -> {
                if (PhoneServerService.isRunning) {
                    startService(Intent(this, PhoneServerService::class.java).apply {
                        action = PhoneServerService.ACTION_STOP
                    })
                }
                localMediaFiles.clear()
                currentFilter = guestMediaSubFilter
                lastContentTab = guestMediaSubFilter
                configureBottomNavForMode()
        startTopHintTypewriter()
                if (ClientSessionManager.isConnected) {
                    loadFilesFromServer()
                } else {
                    applyFilter()
                }
            }
        }
        showModeSwitchOverlayIfRequested()

        InAppUpdater.check(this, silent = true)
        com.homehub.app.feature.changelog.ChangelogManager.checkAndShowIfUpdated(this)
    }

    private fun setupHomeShortcuts() {
        findViewById<View?>(R.id.shortcutMusic)?.setOnClickListener {
            startActivity(
                com.homehub.app.feature.shortcuts.FeaturePlaceholderActivity.createIntent(
                    context = this,
                    title = "Music",
                    iconRes = R.drawable.ic_audio,
                    subtitle = "Offline music player and playlists are coming soon."
                )
            )
        }
        findViewById<View?>(R.id.shortcutTransfer)?.setOnClickListener {
            showTransferLogSheet()
        }
        findViewById<View?>(R.id.shortcutImageTools)?.setOnClickListener {
            startActivity(
                Intent(this, com.homehub.app.feature.imagetools.presentation.ImageToolsActivity::class.java)
            )
        }
        findViewById<View?>(R.id.shortcutVault)?.setOnClickListener {
            openPrivateFolderSection()
        }
        findViewById<View?>(R.id.shortcutLocalNet)?.setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        PhotoBitmapLoader.trimMemory(level)
    }

    override fun onDestroy() {
        UploadService.onTransferUpdated = null
        PhoneServerService.onServerStateChanged = null
        SessionManager.onConnectionRejectedLimit = null
        ClientSessionManager.onStatusUpdated = null
        ClientSessionManager.onSessionExpired = null
        ClientSessionManager.onPermissionDenied = null
        mainHandler.removeCallbacks(downloadMonitor)
        mainHandler.removeCallbacks(sessionPingRunnable)
        timerRunnable?.let { mainHandler.removeCallbacks(it) }
        cancelBottomNavAnimations()
        stopTopHintTypewriter()
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        topHeaderAnimator?.cancel()
        topHeaderAnimator = null
        runCatching { optQueueDialog?.dismiss() }
        optQueueDialog = null
        runCatching { invitationDialog?.dismiss() }
        invitationDialog = null
        mediaFilterPopup?.dismiss()
        mediaFilterPopup = null
        com.homehub.app.feature.guest.GuestThumbnailLoader.cancelAll()
        (mainScope.coroutineContext[kotlinx.coroutines.Job])?.cancel()
        activeFilesCall?.cancel()
        ClientSessionManager.onServerDisconnected = null
        localScanExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onPause() {
        isActivityForeground = false
        stopTopHintTypewriter()
        VideoOptimizer.removeProgressListener(optProgressListener)
        ClientSessionManager.onStatusUpdated = null
        ClientSessionManager.onPermissionDenied = null
        ServerInvitationWatcher.stop()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val targetTab = intent.getStringExtra("EXTRA_TARGET_TAB")
        if (targetTab == "media" || targetTab == "files" || targetTab == "server_status") {
            lastContentTab = targetTab
            currentFilter = targetTab
            selectBottomNav(targetTab, animate = false)
            applyFilter(animate = false, scrollToTop = true)
        }
        val switchMode = intent.getStringExtra(com.homehub.app.feature.settings.SettingsActivity.EXTRA_SWITCH_MODE)
        when (switchMode) {
            AppMode.GUEST.key -> if (activeAppMode != AppMode.GUEST) switchToGuestMode()
            AppMode.HOST.key -> if (activeAppMode != AppMode.HOST) switchToHostMode()
            AppMode.CLIENT.key -> if (activeAppMode != AppMode.CLIENT) switchToClientMode()
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityForeground = true
        VideoOptimizer.addProgressListener(optProgressListener)
        if (DeviceUtils.isTv(this)) {
            updateTvRailState()
            updateTvContinueWatching(allFiles)
        }
        configureBottomNavForMode()
        startTopHintTypewriter()
        if (activeAppMode == AppMode.HOST) {
            refreshHostDashboard()
        }
        if (activeAppMode == AppMode.CLIENT && ClientSessionManager.isConnected) {
            DeviceUtils.warnIf24GhzWifiOnce(this)
        }
        startInvitationWatcherIfNeeded()
        ClientSessionManager.onStatusUpdated = {
            mainHandler.post {
                val rem = ClientSessionManager.formatRemaining()
                val mode = ClientSessionManager.sessionMode.lowercase()
                val showChip = !PhoneServerService.isRunning && mode != "indefinite" && rem != "∞" && rem.isNotBlank()
                if (::clientTimerChip.isInitialized) {
                    clientTimerChip.visibility = if (showChip) View.VISIBLE else View.GONE
                    clientTimerText.text = "⏱ $rem"
                }
            }
        }
        ClientSessionManager.onPermissionDenied = { message ->
            mainHandler.post {
                if (!isFinishing && !isDestroyed) {
                    IosDialogHelper.show(
                        context = this,
                        title = "🔒 Permission Denied",
                        message = message,
                        positiveText = "OK"
                    )
                }
            }
        }
        ClientSessionManager.onServerDisconnected = {
            mainHandler.post {
                if (isActivityForeground && activeAppMode == AppMode.CLIENT) {
                    handleServerDisconnected()
                }
            }
        }
        if (activeAppMode == AppMode.CLIENT && ClientSessionManager.disconnectedDueToOffline) {
            handleServerDisconnected()
        }
        ClientSessionManager.onSessionExpired = {
            mainHandler.post {
                if (activeAppMode == AppMode.CLIENT) {
                    handleServerDisconnected()
                }
            }
        }
        SessionManager.onConnectionRejectedLimit = { ip ->
            mainHandler.post {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this,
                        "Connection rejected ($ip): Max ${SessionManager.MAX_CONNECTED_DEVICES} devices limit reached",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        PhoneServerService.onServerStateChanged = {
            mainHandler.post {
                syncHostSessionCard()
                val active = ServerConfig.getActiveProfile(this)
                if (active.isPhoneServer) {
                    loadFilesFromServer()
                }
            }
        }
        if (::sessionCard.isInitialized) {
            syncHostSessionCard()
        }
        if (::adapter.isInitialized && allFiles.isNotEmpty() && currentFilter != "transfers") {
            // Instant UI refresh (e.g. card progress bars) WITHOUT re-fetching or showing spinner!
            adapter.notifyDataSetChanged()
        }
        UploadService.onTransferUpdated = {
            mainHandler.post {
                loadTransferHistory(recoverInterrupted = false)
                if (currentFilter == "transfers") renderTransferHistory()
            }
        }
        if (::transferHistoryScroll.isInitialized) {
            loadTransferHistory(recoverInterrupted = !UploadService.isActive)
            if (currentFilter == "transfers") renderTransferHistory()
        }
        if (transferHistory.any { it.status in ACTIVE_TRANSFER_STATES }) {
            mainHandler.removeCallbacks(downloadMonitor)
            mainHandler.post(downloadMonitor)
        }
    }

    private fun initViews() {
        statusPill = findViewById(R.id.statusPill)
        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        btnTheme = findViewById(R.id.btnTheme)
        btnTransfersFab = findViewById(R.id.btnTransfersFab)
        btnTransferUpload = findViewById(R.id.btnTransferUpload)
        btnCloseTransfers = findViewById(R.id.btnCloseTransfers)
        recyclerView = findViewById(R.id.recyclerView)
        recyclerView.setItemViewCacheSize(20)
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout)
        btnTopRefresh = findViewById(R.id.btnTopRefresh)
        swipeRefreshLayout.setColorSchemeColors(
            ModeManager.resolveThemeColor(this, R.attr.modePrimary, androidx.core.content.ContextCompat.getColor(this, R.color.accent_blue))
        )
        swipeRefreshLayout.setOnRefreshListener {
            refreshActiveContent()
        }
        btnTopRefresh.setOnClickListener {
            swipeRefreshLayout.isRefreshing = true
            refreshActiveContent()
        }
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val offset = rv.computeVerticalScrollOffset()
                if (PhoneServerService.isRunning && ::sessionCard.isInitialized) {
                    if (dy > 14 && offset > 20 && !isSessionCardCollapsed) {
                        setSessionCardCollapsed(true)
                    }
                }
                if (currentFilter == "files" && !DeviceUtils.isTv(this@MainActivity)) {
                    if (dy > 4 && offset > 16 && !isFilesHeaderHidden) {
                        setFilesHeaderHiddenForScroll(true)
                    } else if ((dy < -4 || !rv.canScrollVertically(-1)) && isFilesHeaderHidden) {
                        setFilesHeaderHiddenForScroll(false)
                    }
                }
            }
        })
        loadingLayout = findViewById(R.id.loadingLayout)
        loadingMsg = findViewById(R.id.loadingMsg)
        hintText = findViewById(R.id.hintText)
        searchMedia = findViewById(R.id.searchMedia)
        searchMedia.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = applyFilter()
            override fun afterTextChanged(s: Editable?) = Unit
        })

        tabAll = findViewById(R.id.tabAll)
        tabVideos = findViewById(R.id.tabVideos)
        tabPhotos = findViewById(R.id.tabPhotos)
        tabMusic = findViewById(R.id.tabMusic)
        tabApks = findViewById(R.id.tabApks)
        tabDocs = findViewById(R.id.tabDocs)
        categoryTabs = findViewById(R.id.categoryTabs)
        transferHistoryScroll = findViewById(R.id.transferHistoryScroll)
        transferHistoryList = findViewById(R.id.transferHistoryList)
        transferHistoryEmpty = findViewById(R.id.transferHistoryEmpty)

        sessionCard = findViewById(R.id.sessionCard)
        sessionMiniBar = findViewById(R.id.sessionMiniBar)
        sessionMiniTimer = findViewById(R.id.sessionMiniTimer)
        sessionExpandedContent = findViewById(R.id.sessionExpandedContent)
        sessionMiniBar.setOnClickListener {
            setSessionCardCollapsed(false)
        }
        sessionExpandedContent.setOnClickListener {
            setSessionCardCollapsed(true)
        }
        sessionModeLabel = findViewById(R.id.sessionModeLabel)
        sessionTimerText = findViewById(R.id.sessionTimerText)
        sessionProgress = findViewById(R.id.sessionProgress)
        sessionInfoText = findViewById(R.id.sessionInfoText)
        sessionInfoText.setOnClickListener {
            showConnectedDevicesDialog()
        }
        btnExtendSession = findViewById(R.id.btnExtendSession)
        btnStopSession = findViewById(R.id.btnStopSession)
        clientTimerChip = findViewById(R.id.clientTimerChip)
        clientTimerText = findViewById(R.id.clientTimerText)
        btnRequestExtend = findViewById(R.id.btnRequestExtend)
        tvHotspotInfo = findViewById(R.id.tvHotspotInfo)
        tvSessionPin = findViewById(R.id.tvSessionPin)
        tvHostIpHint = findViewById(R.id.tvHostIpHint)
        tvSessionProfileBadge = findViewById(R.id.tvSessionProfileBadge)
        tvSessionServingAs = findViewById(R.id.tvSessionServingAs)
        tvSessionFolderSummary = findViewById(R.id.tvSessionFolderSummary)
        tvSessionAccessSummary = findViewById(R.id.tvSessionAccessSummary)
        btnEditActiveProfile = findViewById(R.id.btnEditActiveProfile)
        btnEditActiveProfile.setOnClickListener {
            showUnifiedEditProfileSheet()
        }
        ivHostQr = findViewById(R.id.ivHostQr)

        btnUploadFab = findViewById(R.id.btnUploadFab)
        ShareSheetHelper.styleTransferFab(btnUploadFab)
        fabMenuBackdrop = findViewById(R.id.fabMenuBackdrop)
        fabSpeedDialContainer = findViewById(R.id.fabSpeedDialContainer)
        findViewById<View>(R.id.fabActionQuickShare)?.setOnClickListener {
            closeSpeedDialMenu()
            startActivity(Intent(this, com.homehub.app.feature.quickshare.QuickShareActivity::class.java))
        }
        fabActionScan = findViewById(R.id.fabActionScan)
        fabActionNewFolder = findViewById(R.id.fabActionNewFolder)
        fabActionDownloadHistory = findViewById(R.id.fabActionDownloadHistory)
        fabActionUpload = findViewById(R.id.fabActionUpload)
        tvHeaderModeBadge = findViewById(R.id.tvHeaderModeBadge)
        tvHeaderModeBadge.setOnClickListener {
            showServerModeBubblePopup(it)
        }
        fabMenuBackdrop.setOnClickListener { closeSpeedDialMenu() }
        fabActionDownloadHistory.setOnClickListener {
            closeSpeedDialMenu()
            showTransfersScreen()
        }
        fabActionUpload.setOnClickListener {
            closeSpeedDialMenu()
            if (activeAppMode == AppMode.CLIENT && ClientSessionManager.isConnected && !ClientSessionManager.canUpload) {
                showUploadDeniedPopup()
            } else {
                pickFileLauncher.launch(arrayOf("*/*"))
            }
        }
        fabActionNewFolder.setOnClickListener {
            closeSpeedDialMenu()
            if (activeAppMode == AppMode.HOST) {
                selectSafFolderLauncher.launch(null)
            } else {
                isFoldersView = !isFoldersView
                selectedFolderCategory = null
                if (::btnToggleFolders.isInitialized) btnToggleFolders.isSelected = isFoldersView
                applyFilter(animate = true)
            }
        }
        fabActionScan.setOnClickListener {
            closeSpeedDialMenu()
            startQrScanner()
        }
        btnTopSearch = findViewById(R.id.btnTopSearch)
        optProgressBanner = findViewById(R.id.optProgressBanner)
        tvOptBannerTitle = findViewById(R.id.tvOptBannerTitle)
        tvOptBannerPct = findViewById(R.id.tvOptBannerPct)
        tvOptBannerQueue = findViewById(R.id.tvOptBannerQueue)
        tvOptBannerFile = findViewById(R.id.tvOptBannerFile)
        pbOptBanner = findViewById(R.id.pbOptBanner)
        optProgressBanner?.setOnClickListener {
            showOptimizationQueueDialog()
        }
        btnTopTools = findViewById(R.id.btnTopTools)
        searchBarRow = findViewById(R.id.searchBarRow)
        btnCloseSearch = findViewById(R.id.btnCloseSearch)
        bottomNavPill = findViewById(R.id.bottomNavPill)
        bottomNavTabsContainer = findViewById(R.id.bottomNavTabsContainer)
        navMedia = findViewById(R.id.navMedia)
        navFiles = findViewById(R.id.navFiles)
        navSettings = findViewById(R.id.navSettings)
        navProfile = findViewById(R.id.navProfile)
        ivNavMedia = findViewById(R.id.ivNavMedia)
        ivNavFiles = findViewById(R.id.ivNavFiles)
        ivNavSettings = findViewById(R.id.ivNavSettings)
        ivNavProfile = findViewById(R.id.ivNavProfile)
        tvNavMedia = findViewById(R.id.tvNavMedia)
        tvNavFiles = findViewById(R.id.tvNavFiles)
        tvNavSettings = findViewById(R.id.tvNavSettings)
        tvNavProfile = findViewById(R.id.tvNavProfile)
        reconnectBanner = findViewById(R.id.reconnectBanner)
        shimmerLayout = findViewById(R.id.shimmerLayout)
        filesActionBar = findViewById(R.id.filesActionBar)
        tvSelectedFolderName = findViewById(R.id.tvSelectedFolderName)
        btnSelectFolder = findViewById(R.id.btnSelectFolder)
        btnNewFolder = findViewById(R.id.btnNewFolder)
        btnHostFolderWifi = findViewById(R.id.btnHostFolderWifi)
        inlineFolderBackBar = findViewById(R.id.inlineFolderBackBar)
        tvInlineFolderPath = findViewById(R.id.tvInlineFolderPath)
        topHeaderBar = findViewById(R.id.topHeaderBar)
        filesHeaderBar = findViewById(R.id.filesHeaderBar)
        findViewById<View>(R.id.btnFilesPrivacy).setOnClickListener {
            openPrivateFolderSection()
        }
        findViewById<View>(R.id.btnInlineFolderBack).setOnClickListener {
            navigateInlineFolderUp()
        }
        hostDashboardScroll = findViewById(R.id.hostDashboardScroll)
        hostDashQrContainer = findViewById(R.id.hostDashQrContainer)
        tvHostDashStatus = findViewById(R.id.tvHostDashStatus)
        ivHostDashQr = findViewById(R.id.ivHostDashQr)
        tvHostDashAddress = findViewById(R.id.tvHostDashAddress)
        tvHostDashPinCode = findViewById(R.id.tvHostDashPinCode)
        tvHostDashPinTimer = findViewById(R.id.tvHostDashPinTimer)
        btnHostDashToggle = findViewById(R.id.btnHostDashToggle)
        btnHostDashAddFolder = findViewById(R.id.btnHostDashAddFolder)
        hostDashFoldersList = findViewById(R.id.hostDashFoldersList)
        switchHostPermRead = findViewById(R.id.switchHostPermRead)
        switchHostPermDownload = findViewById(R.id.switchHostPermDownload)
        switchHostPermUpload = findViewById(R.id.switchHostPermUpload)
        switchHostPermDelete = findViewById(R.id.switchHostPermDelete)
        setupHostPermissionSwitches()
        clientDisconnectedCard = findViewById(R.id.clientDisconnectedCard)
        btnClientOpenConnect = findViewById(R.id.btnClientOpenConnect)
        btnHostDashToggle.setOnClickListener { toggleHostSelectedFolder(bypassGuestCheck = true) }
        btnHostDashAddFolder.setOnClickListener { selectSafFolderLauncher.launch(null) }
        btnClientOpenConnect.setOnClickListener { startActivity(Intent(this, ClientActivity::class.java)) }
        fileTypeTagsScroll = findViewById(R.id.fileTypeTagsScroll)
        fileTypeTagsContainer = findViewById(R.id.fileTypeTagsContainer)
        selectionActionBar = findViewById(R.id.selectionActionBar)
        selectionBottomBar = findViewById(R.id.selectionBottomBar)
        tvSelectionCount = findViewById(R.id.tvSelectionCount)
        btnDownloadZip = findViewById(R.id.btnDownloadZip)
        btnCancelSelection = findViewById(R.id.btnCancelSelection)
        btnSortFiles = findViewById(R.id.btnSortFiles)
        btnToggleFolders = findViewById(R.id.btnToggleFolders)

        btnSortFiles.setOnClickListener { showSortDialog() }
        btnToggleFolders.setOnClickListener {
            isFoldersView = !isFoldersView
            selectedFolderCategory = null
            btnToggleFolders.isSelected = isFoldersView
            applyFilter(animate = true)
        }
        btnCancelSelection.setOnClickListener {
            adapter.exitSelectionMode()
        }
        findViewById<View>(R.id.btnSelShare).setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            if (selected.size > 50) {
                Toast.makeText(this, "Please select 50 or fewer items to share at once.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val uris = ArrayList<Uri>()
            selected.forEach { f ->
                if (f.viewUrl.startsWith("content://") || f.viewUrl.startsWith("file://")) {
                    uris.add(Uri.parse(f.viewUrl))
                }
            }
            if (uris.isEmpty()) {
                Toast.makeText(this, "Download server files first to share.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val shareIntent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "*/*"
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            startActivity(Intent.createChooser(shareIntent, "Share ${uris.size} item(s)"))
        }
        findViewById<View>(R.id.btnSelPrivate).setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            moveSelectedToPrivate(selected)
        }
        findViewById<View>(R.id.btnSelDownload)?.setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            downloadSelectedClientFiles(selected)
        }
        findViewById<View>(R.id.btnSelCollage).setOnClickListener {
            Toast.makeText(this, "Collage coming soon", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btnSelDelete).setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            if (isGuestMode) {
                deleteLocalFiles(selected)
            } else {
                Toast.makeText(this, "Delete is available for local files in Gallery mode.", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnSelMore).setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isEmpty()) return@setOnClickListener
            if (activeAppMode == AppMode.CLIENT) {
                val singleVideo = selected.singleOrNull()?.takeIf { it.kind.equals("video", ignoreCase = true) }
                val menuItems = if (singleVideo != null) {
                    arrayOf("Download & Play (Cache)", "Download", "Download as ZIP", "Cancel Selection")
                } else {
                    arrayOf("Download", "Download as ZIP", "Cancel Selection")
                }
                IosDialogHelper.showList(
                    context = this,
                    title = "${selected.size} item(s) selected",
                    items = menuItems
                ) { idx ->
                    val shifted = if (singleVideo != null) idx - 1 else idx
                    when {
                        singleVideo != null && idx == 0 -> {
                            adapter.exitSelectionMode()
                            val fullUrl = resolvePlayableUrl(singleVideo.viewUrl)
                            startActivity(Intent(this, PlayerActivity::class.java).apply {
                                putExtra("EXTRA_VIDEO_URL", fullUrl)
                                putExtra("EXTRA_VIDEO_TITLE", singleVideo.name)
                                putExtra("EXTRA_FILE_PATH", singleVideo.viewUrl)
                                putExtra("EXTRA_VIDEO_SIZE", singleVideo.sizeBytes)
                                putExtra("EXTRA_SMART_BUFFER", true)
                            })
                        }
                        shifted == 0 -> downloadSelectedClientFiles(selected)
                        shifted == 1 -> {
                            if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canDownload) {
                                showDownloadDeniedPopup()
                            } else {
                                downloadSelectedAsZip(selected)
                            }
                        }
                        else -> adapter.exitSelectionMode()
                    }
                }
                return@setOnClickListener
            }
            IosDialogHelper.showList(
                context = this,
                title = "${selected.size} item(s) selected",
                items = arrayOf("Move to Folder", "Download as ZIP", "Cancel Selection")
            ) { idx ->
                when (idx) {
                    0 -> {
                        if (isGuestMode) {
                            pendingGalleryMoveFiles = selected
                            adapter.exitSelectionMode()
                            moveGalleryToFolderLauncher.launch(null)
                        } else {
                            Toast.makeText(this, "Move to Folder is available in Gallery mode.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canDownload) {
                            showDownloadDeniedPopup()
                        } else {
                            downloadSelectedAsZip(selected)
                        }
                    }
                    2 -> adapter.exitSelectionMode()
                }
            }
        }
        btnDownloadZip.setOnClickListener {
            val selected = adapter.getSelectedFiles()
            if (selected.isNotEmpty()) {
                if (isGuestMode) {
                    deleteLocalFiles(selected)
                } else if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canDownload) {
                    showDownloadDeniedPopup()
                } else {
                    downloadSelectedAsZip(selected)
                }
            }
        }

        findViewById<View?>(R.id.btnWorkspaceNewFolder)?.setOnClickListener { showCreateWorkspaceFolderDialog() }
        findViewById<View?>(R.id.btnEmptyNewFolder)?.setOnClickListener { showCreateWorkspaceFolderDialog() }
        findViewById<View?>(R.id.btnWorkspaceAddFiles)?.setOnClickListener { importFilesToWorkspaceLauncher.launch(arrayOf("*/*")) }
        findViewById<View?>(R.id.btnEmptyAddFiles)?.setOnClickListener { importFilesToWorkspaceLauncher.launch(arrayOf("*/*")) }

        btnUploadFab.setOnClickListener {
            if (activeAppMode == AppMode.CLIENT) {
                IosDialogHelper.showList(
                    context = this,
                    title = "Server Upload & Download",
                    items = arrayOf("Upload Photos / Videos", "Upload Files", "Downloads & Transfers")
                ) { which ->
                    when (which) {
                        0 -> {
                            if (ClientSessionManager.isConnected && !ClientSessionManager.canUpload) {
                                showUploadDeniedPopup()
                            } else {
                                pickMultipleUploadLauncher.launch(arrayOf("image/*", "video/*"))
                            }
                        }
                        1 -> {
                            if (ClientSessionManager.isConnected && !ClientSessionManager.canUpload) {
                                showUploadDeniedPopup()
                            } else {
                                pickMultipleUploadLauncher.launch(arrayOf("*/*"))
                            }
                        }
                        2 -> showTransfersScreen()
                    }
                }
            } else {
                // Dummy '+' button in Guest/Host (Share File moved to bottom nav tab in Guest mode)
            }
        }
        btnSelectFolder.setOnClickListener {
            selectSafFolderLauncher.launch(null)
        }
        btnNewFolder.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.feature.myfolders.MyFoldersActivity::class.java))
        }
        btnHostFolderWifi.setOnClickListener {
            toggleHostSelectedFolder()
        }
        btnCloseSearch.setOnClickListener {
            searchMedia.setText("")
            searchBarRow.visibility = View.GONE
            ImageViewCompat.setImageTintList(
                btnTopSearch,
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.settings_icon_tint))
            )
        }
        btnTopSearch.setOnClickListener { anchor ->
            showTopHamburgerMenu(anchor)
        }
        findViewById<View?>(R.id.btnTopPrivacy)?.setOnClickListener {
            openPrivateFolderSection()
        }
        findViewById<View?>(R.id.btnCenterServer)?.setOnClickListener { anchor ->
            showServerModeBubblePopup(anchor)
        }
        findViewById<android.widget.ImageButton?>(R.id.btnTopSearchIcon)?.setOnClickListener {
            startActivity(
                Intent(this, com.homehub.app.feature.search.SearchExploreActivity::class.java)
            )
        }
        btnTopTools.setOnClickListener {
            startActivity(
                Intent(
                    this,
                    com.homehub.app.feature.imagetools.presentation.ImageToolsActivity::class.java
                )
            )
        }

        setupBottomNavInsets()
        configureBottomNavForMode()
        startTopHintTypewriter()

        navMedia.setOnClickListener {
            if (currentFilter in listOf("media", "video", "image")) {
                guestMediaSubFilter = when (currentFilter) {
                    "media" -> "video"
                    "video" -> "image"
                    else -> "media"
                }
            }
            tvNavMedia.text = when (guestMediaSubFilter) {
                "image" -> "Photos"
                "video" -> "Videos"
                else -> "Gallery"
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastBottomNavClickMs < 250L) return@setOnClickListener
            lastBottomNavClickMs = now
            if (currentFilter == guestMediaSubFilter) {
                recyclerView.smoothScrollToPosition(0)
                return@setOnClickListener
            }
            lastContentTab = guestMediaSubFilter
            currentFilter = guestMediaSubFilter
            selectBottomNav("media", animate = true)
            applyFilter(animate = false, scrollToTop = true)
        }
        navMedia.setOnLongClickListener {
            showTelegramMediaFilterPopup(navMedia)
            true
        }
        findViewById<View?>(R.id.navShare)?.setOnClickListener {
            if (activeAppMode == AppMode.HOST) {
                startActivity(
                    Intent(
                        this,
                        com.homehub.app.feature.imagetools.presentation.ImageToolsActivity::class.java
                    )
                )
            } else {
                ShareSheetHelper.openQuickShare(this) {
                    pendingShareAction = PendingShareAction.QUICK_SHARE
                    profileSetupLauncher.launch(Intent(this, ProfileSetupActivity::class.java))
                }
            }
        }
        navFiles.setOnClickListener {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastBottomNavClickMs < 250L) return@setOnClickListener
            lastBottomNavClickMs = now
            if (currentFilter == "files") {
                recyclerView.smoothScrollToPosition(0)
                return@setOnClickListener
            }
            lastContentTab = "files"
            currentFilter = "files"
            selectBottomNav("files", animate = true)
            loadWorkspaceFilesAsync()
            applyFilter(animate = false, scrollToTop = true)
        }
        navSettings.setOnClickListener {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastBottomNavClickMs < 250L) return@setOnClickListener
            lastBottomNavClickMs = now
            if (activeAppMode == AppMode.HOST) {
                lastContentTab = "server_status"
                currentFilter = "server_status"
                selectBottomNav("server_status", animate = true)
                applyFilter(animate = false)
            } else {
                selectBottomNav("tools", animate = false)
                startActivity(
                    Intent(
                        this,
                        com.homehub.app.feature.imagetools.presentation.ImageToolsActivity::class.java
                    )
                )
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
        navProfile.setOnClickListener {
            selectBottomNav("settings", animate = true)
            openSettingsScreen()
        }

        ivHostQr.setOnClickListener {
            if (lastQrContent.isNotBlank()) {
                showServerQrDialog(lastQrContent, "Host PIN: ${SessionManager.getPin()}")
            }
        }

        btnExtendSession.setOnClickListener {
            val intent = Intent(this, PhoneServerService::class.java).apply {
                action = PhoneServerService.ACTION_EXTEND
                putExtra(PhoneServerService.EXTRA_EXTEND_MS, 15 * 60_000L)
            }
            startService(intent)
            sessionTotalMs += 15 * 60_000L
            Toast.makeText(this, "+15 min added", Toast.LENGTH_SHORT).show()
            syncHostSessionCard()
        }
        btnStopSession.setOnClickListener {
            val intent = Intent(this, PhoneServerService::class.java).apply {
                action = PhoneServerService.ACTION_STOP
            }
            startService(intent)
            hideSessionCard()
            Toast.makeText(this, "Phone Server stopped", Toast.LENGTH_SHORT).show()
        }
        btnRequestExtend.setOnClickListener {
            requestSessionExtension()
        }

        adapter = MediaAdapter(
            items = emptyList(),
            onItemClick = { file -> handleFileClick(file) },
            onItemLongClick = { file ->
                if (!DeviceUtils.isTv(this)) {
                    adapter.enterSelectionMode(file)
                }
            },
            onSelectionChanged = { count ->
                if (DeviceUtils.isTv(this)) return@MediaAdapter
                val topBar = findViewById<View>(R.id.topHeaderBar)
                if (count > 0) {
                    topBar?.visibility = View.GONE
                    if (::bottomNavPill.isInitialized) bottomNavPill.visibility = View.GONE
                    if (::btnUploadFab.isInitialized) btnUploadFab.visibility = View.GONE
                    if (selectionActionBar.visibility != View.VISIBLE) {
                        selectionActionBar.alpha = 0f
                        selectionActionBar.visibility = View.VISIBLE
                        selectionActionBar.animate().alpha(1f).setDuration(180).start()
                    }
                    if (selectionBottomBar.visibility != View.VISIBLE) {
                        selectionBottomBar.alpha = 0f
                        selectionBottomBar.translationY = 40f
                        selectionBottomBar.visibility = View.VISIBLE
                        selectionBottomBar.animate().alpha(1f).translationY(0f).setDuration(200).start()
                    }
                    tvSelectionCount.text = if (count == 1) "1 item selected" else "$count items selected"
                    val isClient = activeAppMode == AppMode.CLIENT
                    findViewById<View?>(R.id.btnSelDownload)?.visibility = if (isClient) View.VISIBLE else View.GONE
                    findViewById<View?>(R.id.btnSelCollage)?.visibility = if (isClient) View.GONE else View.VISIBLE
                    findViewById<View?>(R.id.btnSelDelete)?.visibility = if (isClient) View.GONE else View.VISIBLE
                } else {
                    selectionActionBar.visibility = View.GONE
                    selectionBottomBar.visibility = View.GONE
                    topBar?.visibility = View.VISIBLE
                    if (::bottomNavPill.isInitialized) bottomNavPill.visibility = View.VISIBLE
                    if (::btnUploadFab.isInitialized) btnUploadFab.visibility = View.VISIBLE
                }
            }
        )
        recyclerView.setItemViewCacheSize(24)
        recyclerView.recycledViewPool.setMaxRecycledViews(MediaAdapter.TYPE_MEDIA, 48)
        recyclerView.itemAnimator = null
        adapter.onFolderMoreClick = { folder, _ -> showInlineFolderMoreMenu(folder) }
        recyclerView.adapter = adapter
        if (!DeviceUtils.isTv(this)) {
            findViewById<GooglePhotosFastScroller>(R.id.googlePhotosFastScroller)?.attach(
                rv = recyclerView,
                swipe = swipeRefreshLayout,
                onDateForPos = { pos -> adapter.getDateLabelForPosition(pos) },
                onYearMarkers = { adapter.getYearMarkers() }
            )
        }
    }

    private fun setupResponsiveLayout() {
        val isTv = DeviceUtils.isTv(this)
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val savedPortraitSpan = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
            .getInt("gallery_grid_span_v3", 4)
            .coerceIn(1, 10)
        var currentSpanCount = when {
            isTv -> 4
            isLandscape -> 5
            else -> savedPortraitSpan
        }
        if (::adapter.isInitialized) adapter.gridSpanCount = currentSpanCount
        val gridLayoutManager = GridLayoutManager(this, currentSpanCount)
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (::adapter.isInitialized) adapter.getItemSpanSize(position, currentSpanCount) else 1
            }
        }
        mosaicLayoutManager = gridLayoutManager
        filesLinearLayoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        recyclerView.layoutManager = gridLayoutManager
        com.homehub.app.tv.TvUiHelper.configureMainGrid(this, recyclerView)

        if (!isTv && !isLandscape) {
            var accumScale = 1.0f
            val scaleDetector = android.view.ScaleGestureDetector(
                this,
                object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
                        accumScale = 1.0f
                        return currentFilter != "files" && !isFoldersView
                    }

                    override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                        accumScale *= detector.scaleFactor
                        val nextSpan = when {
                            accumScale > 1.18f && currentSpanCount > 1 -> currentSpanCount - 1
                            accumScale < 0.84f && currentSpanCount < 10 -> currentSpanCount + 1
                            else -> currentSpanCount
                        }
                        if (nextSpan != currentSpanCount && !recyclerView.isComputingLayout) {
                            accumScale = 1.0f
                            currentSpanCount = nextSpan
                            getSharedPreferences("homehub_prefs", MODE_PRIVATE)
                                .edit().putInt("gallery_grid_span_v3", nextSpan).apply()
                            recyclerView.stopScroll()
                            gridLayoutManager.spanCount = nextSpan
                            adapter.gridSpanCount = nextSpan
                            gridLayoutManager.requestLayout()
                            recyclerView.animate().cancel()
                            recyclerView.alpha = 0.88f
                            recyclerView.scaleX = 0.97f
                            recyclerView.scaleY = 0.97f
                            recyclerView.animate()
                                .alpha(1f)
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(160L)
                                .setInterpolator(DecelerateInterpolator())
                                .start()
                        }
                        return true
                    }
                }
            )
            recyclerView.setOnTouchListener { _, event ->
                if (currentFilter != "files" && !isFoldersView) {
                    scaleDetector.onTouchEvent(event)
                    event.pointerCount >= 2 && scaleDetector.isInProgress
                } else {
                    false
                }
            }
        }

        if (isTv) {
            bottomNavPill.visibility = View.GONE
            btnUploadFab.visibility = View.GONE
            categoryTabs.visibility = View.VISIBLE
        }

        hintText.text = if (isTv)
            "Press [OK] to Play  •  Long Press [OK] for VLC / Download"
        else
            "Tap to Play  •  Long Press for VLC / Download"
    }

    private fun setupThemeToggle() {
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        btnTheme.text = if (isNight) "☀" else "☾"
        btnTheme.contentDescription = if (isNight) "Switch to light mode" else "Switch to dark mode"
        btnTheme.setOnClickListener {
            val nextMode = if (isNight) AppCompatDelegate.MODE_NIGHT_NO else AppCompatDelegate.MODE_NIGHT_YES
            getSharedPreferences("homehub_prefs", MODE_PRIVATE).edit().putInt("theme_mode", nextMode).apply()
            AppCompatDelegate.setDefaultNightMode(nextMode)
        }
    }

    private fun setupBottomNavInsets() {
        val pillLp = bottomNavPill.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val basePillBottom = pillLp.bottomMargin
        val fabLp = btnUploadFab.layoutParams as? ViewGroup.MarginLayoutParams
        val baseFabBottom = fabLp?.bottomMargin ?: 0
        val optLp = optProgressBanner?.layoutParams as? ViewGroup.MarginLayoutParams
        val baseOptBottom = optLp?.bottomMargin ?: 0
        val selBaseHeight = (64 * resources.displayMetrics.density).toInt()
        val selBasePadBottom = if (::selectionBottomBar.isInitialized) selectionBottomBar.paddingBottom else 0
        val baseNavClearancePx = (92 * resources.displayMetrics.density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(bottomNavPill) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val contentPadBottom = findViewById<View>(android.R.id.content)?.paddingBottom ?: 0
            val extraBottom = (sysBars.bottom - contentPadBottom).coerceAtLeast(0)

            (bottomNavPill.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != basePillBottom + extraBottom) {
                    lp.bottomMargin = basePillBottom + extraBottom
                    bottomNavPill.layoutParams = lp
                }
            }
            (btnUploadFab.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != baseFabBottom + extraBottom) {
                    lp.bottomMargin = baseFabBottom + extraBottom
                    btnUploadFab.layoutParams = lp
                }
            }
            (optProgressBanner?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != baseOptBottom + extraBottom) {
                    lp.bottomMargin = baseOptBottom + extraBottom
                    optProgressBanner?.layoutParams = lp
                }
            }
            if (::selectionBottomBar.isInitialized) {
                val targetH = selBaseHeight + extraBottom
                val lp = selectionBottomBar.layoutParams
                if (lp != null && lp.height != targetH) {
                    lp.height = targetH
                    selectionBottomBar.layoutParams = lp
                }
                val targetPadBottom = selBasePadBottom + extraBottom
                if (selectionBottomBar.paddingBottom != targetPadBottom) {
                    selectionBottomBar.setPadding(
                        selectionBottomBar.paddingLeft,
                        selectionBottomBar.paddingTop,
                        selectionBottomBar.paddingRight,
                        targetPadBottom
                    )
                }
            }

            val totalBottomPad = baseNavClearancePx + extraBottom
            listOfNotNull(
                if (::recyclerView.isInitialized) recyclerView else null,
                if (::transferHistoryScroll.isInitialized) transferHistoryScroll else null,
                if (::hostDashboardScroll.isInitialized) hostDashboardScroll else null
            ).forEach { scrollView ->
                if (scrollView.paddingBottom != totalBottomPad) {
                    scrollView.setPadding(
                        scrollView.paddingLeft,
                        scrollView.paddingTop,
                        scrollView.paddingRight,
                        totalBottomPad
                    )
                }
            }
            insets
        }
        ViewCompat.requestApplyInsets(bottomNavPill)
    }

    private fun showTelegramMediaFilterPopup(anchor: View) {
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        topHeaderAnimator?.cancel()
        topHeaderAnimator = null
        runCatching { optQueueDialog?.dismiss() }
        optQueueDialog = null
        runCatching { invitationDialog?.dismiss() }
        invitationDialog = null
        mediaFilterPopup?.dismiss()
        val popupView = layoutInflater.inflate(R.layout.popup_media_filter, null)
        val card = popupView.findViewById<LinearLayout>(R.id.mediaFilterPopupCard)

        val optAll = popupView.findViewById<LinearLayout>(R.id.optMediaAll)
        val optPhotos = popupView.findViewById<LinearLayout>(R.id.optMediaPhotos)
        val optVideos = popupView.findViewById<LinearLayout>(R.id.optMediaVideos)

        val chkAll = popupView.findViewById<ImageView>(R.id.chkOptMediaAll)
        val chkPhotos = popupView.findViewById<ImageView>(R.id.chkOptMediaPhotos)
        val chkVideos = popupView.findViewById<ImageView>(R.id.chkOptMediaVideos)

        val ivAll = popupView.findViewById<ImageView>(R.id.ivOptMediaAll)
        val ivPhotos = popupView.findViewById<ImageView>(R.id.ivOptMediaPhotos)
        val ivVideos = popupView.findViewById<ImageView>(R.id.ivOptMediaVideos)

        val tvAll = popupView.findViewById<TextView>(R.id.tvOptMediaAll)
        val tvPhotos = popupView.findViewById<TextView>(R.id.tvOptMediaPhotos)
        val tvVideos = popupView.findViewById<TextView>(R.id.tvOptMediaVideos)

        val activeColor = ModeManager.resolveThemeColor(this, R.attr.modePrimaryLight, Color.parseColor("#9D6BFF"))
        val normalColor = Color.parseColor("#FFFFFF")
        val normalTint = Color.parseColor("#E8EAED")

        fun applyHighlight(key: String, chk: ImageView, iv: ImageView, tv: TextView) {
            val isActive = guestMediaSubFilter == key
            chk.visibility = if (isActive) View.VISIBLE else View.INVISIBLE
            tv.setTextColor(if (isActive) activeColor else normalColor)
            ImageViewCompat.setImageTintList(iv, ColorStateList.valueOf(if (isActive) activeColor else normalTint))
        }
        applyHighlight("media", chkAll, ivAll, tvAll)
        applyHighlight("image", chkPhotos, ivPhotos, tvPhotos)
        applyHighlight("video", chkVideos, ivVideos, tvVideos)

        popupView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupW = popupView.measuredWidth
        val popupH = popupView.measuredHeight

        val popup = android.widget.PopupWindow(
            popupView,
            popupW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 16f * resources.displayMetrics.density
        }
        mediaFilterPopup = popup

        fun choose(filterKey: String) {
            guestMediaSubFilter = filterKey
            tvNavMedia.text = when (filterKey) {
                "image" -> "Photos"
                "video" -> "Videos"
                else -> "Gallery"
            }
            lastContentTab = filterKey
            currentFilter = filterKey
            selectBottomNav("media", animate = true)
            applyFilter(animate = true, scrollToTop = true)
            popup.dismiss()
        }

        optAll.setOnClickListener { choose("media") }
        optPhotos.setOnClickListener { choose("image") }
        optVideos.setOnClickListener { choose("video") }
        popupView.findViewById<LinearLayout>(R.id.optMediaPrivateVault)?.setOnClickListener {
            popup.dismiss()
            openPrivateFolderSection()
        }

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val marginPx = (10 * resources.displayMetrics.density).toInt()
        val x = loc[0].coerceAtLeast(marginPx)
        val y = (loc[1] - popupH - marginPx).coerceAtLeast(marginPx)

        card.alpha = 0f
        card.scaleX = 0.84f
        card.scaleY = 0.84f
        card.translationY = 18f * resources.displayMetrics.density
        card.pivotX = (24f * resources.displayMetrics.density)
        card.pivotY = popupH.toFloat()

        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(200L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.05f))
            .start()
    }

    private fun configureBottomNavForMode() {
        if (::tvHeaderModeBadge.isInitialized) {
            tvHeaderModeBadge.text = when (activeAppMode) {
                AppMode.GUEST -> "Guest Mode ▾"
                AppMode.HOST -> "Create Server ▾"
                AppMode.CLIENT -> "Connect to Server ▾"
            }
        }
        if (!::bottomNavPill.isInitialized) return
        navMedia.visibility = View.VISIBLE
        navFiles.visibility = View.VISIBLE
        val navShareView = findViewById<View?>(R.id.navShare)
        val ivNavShareView = findViewById<ImageView?>(R.id.ivNavShare)
        val tvNavShareView = findViewById<TextView?>(R.id.tvNavShare)
        when (activeAppMode) {
            AppMode.GUEST -> {
                navShareView?.visibility = View.VISIBLE
                ivNavShareView?.setImageResource(R.drawable.ic_share_arrows)
                tvNavShareView?.text = "Share"
            }
            AppMode.HOST -> {
                navShareView?.visibility = View.VISIBLE
                ivNavShareView?.setImageResource(R.drawable.ic_edit)
                tvNavShareView?.text = "Tools"
            }
            AppMode.CLIENT -> {
                navShareView?.visibility = View.GONE
            }
        }
        navSettings.visibility = View.VISIBLE
        navProfile.visibility = View.GONE
        ivNavMedia.setImageResource(R.drawable.ic_media_gallery)
        tvNavMedia.text = when (guestMediaSubFilter) {
            "image" -> "Photos"
            "video" -> "Videos"
            else -> "Gallery"
        }
        ivNavFiles.setImageResource(R.drawable.ic_apple_folder)
        tvNavFiles.text = "Files"
        if (activeAppMode == AppMode.HOST) {
            ivNavSettings.setImageResource(R.drawable.ic_apple_server)
            tvNavSettings.text = "Host"
        } else {
            ivNavSettings.setImageResource(R.drawable.ic_edit)
            tvNavSettings.text = "Tools"
        }
        ivNavProfile.setImageResource(R.drawable.ic_settings)
        tvNavProfile.text = "Settings"
        selectBottomNav(lastContentTab, animate = false)
        if (isActivityForeground && !isServerBubbleOpen) {
            startTopHintTypewriter()
        }
    }

    private fun selectBottomNav(tabKey: String, animate: Boolean) {
        if (!::bottomNavPill.isInitialized) return
        val activeContainer = when (tabKey) {
            "files" -> navFiles
            "tools", "server_status" -> navSettings
            "settings", "guest_settings", "host_settings", "client_settings" -> navProfile
            else -> navMedia
        }
        TransitionManager.endTransitions(bottomNavPill)

        val tabs = listOf(
            Triple(navMedia, ivNavMedia, tvNavMedia),
            Triple(navFiles, ivNavFiles, tvNavFiles),
            Triple(navSettings, ivNavSettings, tvNavSettings)
        )
        val margin6dp = (6 * resources.displayMetrics.density).toInt()
        tabs.forEach { (container, icon, label) ->
            val isActive = container == activeContainer
            val isGalleryTab = container == navMedia
            container.isSelected = isActive
            val navActiveColor = ModeManager.resolveThemeColor(this, R.attr.modePrimaryLight, Color.parseColor("#9D6BFF"))
            icon.visibility = View.VISIBLE

            if (isGalleryTab) {
                icon.setImageResource(
                    if (isActive) R.drawable.ic_media_gallery else R.drawable.ic_gallery_bento_outline
                )
                val outlineColor = ContextCompat.getColor(this, R.color.text_main)
                ImageViewCompat.setImageTintList(
                    icon,
                    ColorStateList.valueOf(if (isActive) navActiveColor else outlineColor)
                )
            } else {
                ImageViewCompat.setImageTintList(
                    icon,
                    ColorStateList.valueOf(if (isActive) navActiveColor else Color.parseColor("#9AA0A6"))
                )
            }

            icon.animate().cancel()
            icon.scaleX = 1f
            icon.scaleY = 1f

            label.animate().cancel()
            label.visibility = View.VISIBLE
            label.alpha = 1f
            val activeTextColor = ContextCompat.getColor(this, R.color.text_main)
            label.setTextColor(if (isActive) activeTextColor else Color.parseColor("#8E95A2"))
            (label.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.marginStart != 0) {
                    lp.marginStart = 0
                    label.layoutParams = lp
                }
            }
        }
    }

    private fun updateOptimizationBannerUi(state: VideoOptimizer.ProgressState?) {
        if (isFinishing || isDestroyed) return
        if (state == null) {
            optProgressBanner?.visibility = View.GONE
            if (optQueueDialog?.isShowing == true) {
                optDialogTitle?.text = "Optimization Complete"
                optDialogProgress?.isIndeterminate = false
                optDialogProgress?.progress = 100
                optDialogBody?.text = "All high-resolution videos are ready for 1080p streaming."
            }
            return
        }
        optProgressBanner?.visibility = View.VISIBLE
        val pct = state.progressPercent
        tvOptBannerTitle?.text = if (pct >= 0) "⚡ Optimizing 1080p" else "⚡ Preparing 1080p…"
        tvOptBannerPct?.text = if (pct >= 0) "$pct%" else "…"
        val rem = state.pendingNames.size
        tvOptBannerQueue?.text = if (rem > 0) "$rem left ›" else "Queue ›"
        tvOptBannerFile?.text = state.activeFileName
        pbOptBanner?.isIndeterminate = pct < 0
        if (pct >= 0) {
            pbOptBanner?.progress = pct
        }

        if (optQueueDialog?.isShowing == true) {
            updateOptimizationDialogContent(state)
        }
    }

    private fun updateOptimizationDialogContent(state: VideoOptimizer.ProgressState) {
        val pct = state.progressPercent
        val pctLabel = if (pct >= 0) "$pct%" else "Preparing…"
        optDialogTitle?.text = "Converting to 1080p ($pctLabel)"
        optDialogProgress?.isIndeterminate = pct < 0
        if (pct >= 0) {
            optDialogProgress?.progress = pct
        }
        val sb = StringBuilder()
        sb.append("Active: ").append(state.activeFileName).append("\n")
        sb.append("Completed: ").append(state.completedCount).append(" video(s)\n")
        if (state.pendingNames.isNotEmpty()) {
            sb.append("\nUp Next (").append(state.pendingNames.size).append(" remaining):\n")
            state.pendingNames.take(8).forEachIndexed { idx, name ->
                sb.append(idx + 1).append(". ").append(name).append("\n")
            }
            if (state.pendingNames.size > 8) {
                sb.append("…and ").append(state.pendingNames.size - 8).append(" more")
            }
        } else {
            sb.append("\nNo other videos waiting in queue.")
        }
        optDialogBody?.text = sb.toString().trim()
    }

    private fun showOptimizationQueueDialog() {
        val state = VideoOptimizer.currentProgressState ?: return
        val pad = (18 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val titleTv = TextView(this).apply {
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_main))
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (6 * resources.displayMetrics.density).toInt()
            ).apply {
                topMargin = (10 * resources.displayMetrics.density).toInt()
                bottomMargin = (12 * resources.displayMetrics.density).toInt()
            }
        }
        val bodyTv = TextView(this).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            setLineSpacing(4f, 1.15f)
        }
        container.addView(titleTv)
        container.addView(progressBar)
        container.addView(bodyTv)

        optDialogTitle = titleTv
        optDialogProgress = progressBar
        optDialogBody = bodyTv
        updateOptimizationDialogContent(state)

        optQueueDialog?.dismiss()
        optQueueDialog = android.app.AlertDialog.Builder(this)
            .setTitle("1080p Video Optimizer")
            .setView(container)
            .setPositiveButton("OK", null)
            .setOnDismissListener {
                optDialogTitle = null
                optDialogProgress = null
                optDialogBody = null
                optQueueDialog = null
            }
            .show()
    }

    private fun cancelBottomNavAnimations() {
        if (::tvNavMedia.isInitialized) tvNavMedia.animate().cancel()
        if (::tvNavFiles.isInitialized) tvNavFiles.animate().cancel()
        if (::tvNavSettings.isInitialized) tvNavSettings.animate().cancel()
        if (::tvNavProfile.isInitialized) tvNavProfile.animate().cancel()
        if (::bottomNavPill.isInitialized) TransitionManager.endTransitions(bottomNavPill)
    }

    private fun showGuestModePrompt() {
        IosDialogHelper.show(
            context = this,
            title = "Guest Mode (Offline)",
            message = "You are in Guest Mode offline. Switch to Create Server or Connect to Server to share.",
            positiveText = "Switch Mode",
            negativeText = "Stay in Guest",
            onPositive = { showHostClientModeSheet() }
        )
    }

    private fun requestNetworkPermissionsThen(action: () -> Unit) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                android.Manifest.permission.NEARBY_WIFI_DEVICES,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            action()
        } else {
            pendingNetworkAction = action
            networkPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun switchToHostMode() {
        requestNetworkPermissionsThen {
            ModeManager.setMode(this, AppMode.HOST)
            appMode = "host"
            activeAppMode = AppMode.HOST
            intent.putExtra("mode", "host")
            intent.putExtra("EXTRA_SHOW_MODE_ANIM", true)
            recreate()
        }
    }

    private fun switchToClientMode() {
        requestNetworkPermissionsThen {
            if (PhoneServerService.isRunning) {
                startService(Intent(this, PhoneServerService::class.java).apply {
                    action = PhoneServerService.ACTION_STOP
                })
            }
            ModeManager.setMode(this, AppMode.CLIENT)
            appMode = "client"
            activeAppMode = AppMode.CLIENT
            localMediaFiles.clear()
            currentFilter = guestMediaSubFilter
            lastContentTab = guestMediaSubFilter
            configureBottomNavForMode()
        startTopHintTypewriter()
            applyFilter()
            startActivity(Intent(this, ClientActivity::class.java))
        }
    }

    private fun switchToGuestMode() {
        ModeManager.stopAllNetworking(this)
        ModeManager.setMode(this, AppMode.GUEST)
        appMode = "guest"
        activeAppMode = AppMode.GUEST
        intent.putExtra("mode", "guest")
        intent.putExtra("EXTRA_SHOW_MODE_ANIM", true)
        recreate()
    }

    private fun setupHostPermissionSwitches() {
        val prefs = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
        val modePrimary = ModeManager.resolveThemeColor(this, R.attr.modePrimary, Color.parseColor("#FF4500"))
        val modeSoftTrack = Color.argb(0x55, Color.red(modePrimary), Color.green(modePrimary), Color.blue(modePrimary))
        val thumbColors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(modePrimary, Color.parseColor("#9CA3AF"))
        )
        val trackColors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(modeSoftTrack, Color.parseColor("#374151"))
        )
        listOf(switchHostPermRead, switchHostPermDownload, switchHostPermUpload, switchHostPermDelete).forEach { sw ->
            sw.thumbTintList = thumbColors
            sw.trackTintList = trackColors
        }
        switchHostPermRead.isChecked = prefs.getBoolean("host_perm_read", true)
        switchHostPermDownload.isChecked = prefs.getBoolean("host_perm_download", true)
        switchHostPermUpload.isChecked = prefs.getBoolean("host_perm_upload", true)
        switchHostPermDelete.isChecked = prefs.getBoolean("host_perm_delete", false)

        val applyAndSave = {
            val r = switchHostPermRead.isChecked
            val d = switchHostPermDownload.isChecked
            val u = switchHostPermUpload.isChecked
            val del = switchHostPermDelete.isChecked
            prefs.edit()
                .putBoolean("host_perm_read", r)
                .putBoolean("host_perm_download", d)
                .putBoolean("host_perm_upload", u)
                .putBoolean("host_perm_delete", del)
                .apply()
            SessionManager.canRead = r
            SessionManager.canDownload = d
            SessionManager.canWrite = u
            SessionManager.canDelete = del
        }
        applyAndSave()
        switchHostPermRead.setOnCheckedChangeListener { _, _ -> applyAndSave() }
        switchHostPermDownload.setOnCheckedChangeListener { _, _ -> applyAndSave() }
        switchHostPermUpload.setOnCheckedChangeListener { _, _ -> applyAndSave() }
        switchHostPermDelete.setOnCheckedChangeListener { _, _ -> applyAndSave() }
    }

    private fun refreshHostDashboard() {
        if (!::hostDashboardScroll.isInitialized) return
        val running = PhoneServerService.isRunning
        tvHostDashStatus.text = if (running) "Online • Active" else "Offline"
        tvHostDashStatus.setTextColor(Color.parseColor(if (running) "#4ADE80" else "#F87171"))
        btnHostDashToggle.text = if (running) "Stop Server" else "Start Server"
        val modePrimary = ModeManager.resolveThemeColor(this, R.attr.modePrimary, Color.parseColor("#FF4500"))
        btnHostDashToggle.backgroundTintList = ColorStateList.valueOf(
            if (running) Color.parseColor("#DC2626") else modePrimary
        )
        if (running) {
            val ip = PhoneHttpServer.getLocalIpAddress()
            val pin = SessionManager.getPin()
            val url = "http://$ip:8080"
            tvHostDashAddress.text = url
            tvHostDashPinCode.text = pin
            tvHostDashPinTimer.text = "Clients can scan QR or enter URL + PIN • Serving Selected Folder Only"
            val qrData = "guturgu://connect?ip=$ip&port=8080&pin=$pin"
            val px = (176 * resources.displayMetrics.density).toInt()
            QrHelper.generateQrBitmap(qrData, px)?.let {
                ivHostDashQr.setImageBitmap(it)
            }
            hostDashQrContainer.visibility = View.VISIBLE
        } else {
            hostDashQrContainer.visibility = View.GONE
            tvHostDashPinTimer.text = "Select a shared folder below and tap Start Server to generate QR & PIN"
        }

        hostDashFoldersList.removeAllViews()
        val uri = hostSafTreeUri
        if (uri == null) {
            val emptyTv = TextView(this).apply {
                text = "No SAF folder selected yet. Tap + Add Folder."
                setTextColor(Color.parseColor("#9AA0A6"))
                textSize = 13f
            }
            hostDashFoldersList.addView(emptyTv)
        } else {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
            }
            val nameTv = TextView(this).apply {
                text = LocalMediaScanner.getFolderDisplayName(this@MainActivity, uri)
                setTextColor(Color.parseColor("#FFFFFF"))
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val density = resources.displayMetrics.density
            val removeBtn = TextView(this).apply {
                text = "Remove"
                setTextColor(Color.parseColor("#FCA5A5"))
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_action_btn_danger)
                setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    hostSafTreeUri = null
                    hostSafFiles.clear()
                    com.homehub.app.feature.host.HostSafRepository.saveTreeUri(this@MainActivity, null)
                    if (PhoneServerService.isRunning) {
                        startService(Intent(this@MainActivity, PhoneServerService::class.java).apply {
                            action = PhoneServerService.ACTION_STOP
                        })
                    }
                    refreshHostDashboard()
                    applyFilter()
                }
            }
            row.addView(nameTv)
            row.addView(removeBtn)
            hostDashFoldersList.addView(row)
        }
    }

    private fun showTopHamburgerMenu(anchor: View) {
        val density = resources.displayMetrics.density
        val isNight = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bgColor = if (isNight) android.graphics.Color.parseColor("#161822") else android.graphics.Color.parseColor("#FFFFFF")
        val strokeColor = if (isNight) android.graphics.Color.parseColor("#2A2E3F") else android.graphics.Color.parseColor("#E2E8F0")
        val textPrimary = if (isNight) android.graphics.Color.parseColor("#F8FAFC") else android.graphics.Color.parseColor("#0F172A")
        val textMuted = if (isNight) android.graphics.Color.parseColor("#94A3B8") else android.graphics.Color.parseColor("#64748B")
        val dividerColor = if (isNight) android.graphics.Color.parseColor("#262A3A") else android.graphics.Color.parseColor("#E5E7EB")

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padV = (8 * density).toInt()
            setPadding(0, padV, 0, padV)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 16f * density
                setStroke((1 * density).toInt(), strokeColor)
            }
            elevation = 14f * density
        }

        val popup = android.widget.PopupWindow(
            card,
            (220 * density).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            elevation = 14f * density
        }

        fun addMenuRow(label: String, subtitle: String? = null, iconRes: Int? = null, highlight: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding((16 * density).toInt(), (11 * density).toInt(), (16 * density).toInt(), (11 * density).toInt())
                val outValue = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
                setOnClickListener {
                    popup.dismiss()
                    onClick()
                }
            }
            if (iconRes != null) {
                val iv = ImageView(this).apply {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(if (highlight) textPrimary else textMuted)
                    layoutParams = LinearLayout.LayoutParams((19 * density).toInt(), (19 * density).toInt()).apply {
                        marginEnd = (12 * density).toInt()
                    }
                }
                row.addView(iv)
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = label
                setTextColor(if (highlight) textPrimary else textPrimary)
                textSize = 14f
                setTypeface(typeface, if (highlight) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            })
            if (!subtitle.isNullOrBlank()) {
                textCol.addView(TextView(this).apply {
                    text = subtitle
                    setTextColor(textMuted)
                    textSize = 11f
                })
            }
            row.addView(textCol)
            if (highlight) {
                row.addView(TextView(this).apply {
                    text = "›"
                    setTextColor(textMuted)
                    textSize = 18f
                })
            }
            card.addView(row)
        }

        // Dummy items at top (compact, professional placeholders)
        addMenuRow("Quick Actions", "Coming soon") {
            Toast.makeText(this, "Coming soon", Toast.LENGTH_SHORT).show()
        }
        addMenuRow("Recent Activity", "Coming soon") {
            Toast.makeText(this, "Coming soon", Toast.LENGTH_SHORT).show()
        }
        addMenuRow("Help & Info", "Coming soon") {
            Toast.makeText(this, "Coming soon", Toast.LENGTH_SHORT).show()
        }

        // Divider before Settings
        card.addView(View(this).apply {
            setBackgroundColor(dividerColor)
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                (1 * density).toInt()
            ).apply {
                topMargin = (6 * density).toInt()
                bottomMargin = (4 * density).toInt()
                marginStart = (14 * density).toInt()
                marginEnd = (14 * density).toInt()
            }
        })

        // Real Settings item at the bottom
        addMenuRow("Settings", iconRes = R.drawable.ic_settings, highlight = true) {
            openSettingsScreen()
        }

        card.alpha = 0f
        card.scaleX = 0.92f
        card.scaleY = 0.92f
        val xOff = anchor.width - (220 * density).toInt()
        popup.showAsDropDown(anchor, xOff, (6 * density).toInt())
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(150L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    private fun openSettingsScreen() {
        settingsLauncher.launch(Intent(this, com.homehub.app.feature.settings.SettingsActivity::class.java))
    }

    private fun showHostClientModeSheet() {
        val options = arrayOf(
            if (PhoneServerService.isRunning) "Stop Server" else "Switch to Create Server",
            "Switch to Connect to Server"
        )
        IosDialogHelper.showList(
            context = this,
            title = "Switch Mode",
            items = options
        ) { which ->
            when (which) {
                0 -> switchToHostMode()
                1 -> switchToClientMode()
            }
        }
    }

    private fun refreshActiveContent() {
        if (ClientSessionManager.isConnected) {
            loadFilesFromServer()
        } else {
            loadLocalMediaAsync()
            if (activeAppMode == AppMode.HOST) {
                hostSafTreeUri?.let { scanSafFolderAsync(it, forHost = true) }
            } else if (activeAppMode == AppMode.GUEST) {
                guestSafTreeUri?.let { scanSafFolderAsync(it, forHost = false) }
            }
            mainHandler.postDelayed({
                if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
            }, 400L)
        }
    }

    private fun restorePersistedSafFolder() {
        hostSafTreeUri = com.homehub.app.feature.host.HostSafRepository.getPersistedTreeUri(this)
        guestSafTreeUri = com.homehub.app.feature.host.HostSafRepository.getGuestPersistedTreeUri(this)
        updateSelectedFolderLabel()
        hostSafTreeUri?.let { scanSafFolderAsync(it, forHost = true) }
        guestSafTreeUri?.let { scanSafFolderAsync(it, forHost = false) }
        updateHostWifiButtonState()
    }

    private fun ensureLocalMediaLoaded() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                android.Manifest.permission.READ_MEDIA_IMAGES,
                android.Manifest.permission.READ_MEDIA_VIDEO
            )
        } else {
            arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val allGranted = perms.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            loadLocalMediaAsync()
        } else {
            mediaPermissionLauncher.launch(perms)
        }
    }

    private fun ensureAudioPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPromptedAudioPerm) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                hasPromptedAudioPerm = true
                audioPermissionLauncher.launch(android.Manifest.permission.READ_MEDIA_AUDIO)
            }
        }
    }

    private fun loadLocalMediaAsync() {
        showShimmerLoading(localMediaFiles.isEmpty())
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).let {
            mainScope.launch {
                com.homehub.app.feature.guest.GuestMediaRepository.queryAllMedia(applicationContext) { batch, isFinal ->
                    localMediaFiles.clear()
                    localMediaFiles.addAll(batch)
                    if (isFinal) {
                        if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
                        showShimmerLoading(false)
                    }
                    if (activeAppMode == AppMode.GUEST && currentFilter == "media") {
                        allFiles.clear()
                        allFiles.addAll(localMediaFiles)
                        applyFilter()
                    }
                }
            }
        }
    }

    private fun scanSafFolderAsync(treeUri: Uri, forHost: Boolean = activeAppMode == AppMode.HOST) {
        mainScope.launch {
            val scanned = com.homehub.app.feature.host.HostSafRepository.scanFolder(applicationContext, treeUri)
            val subfolders = if (!forHost) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(applicationContext, treeUri)
                    root?.listFiles()
                        ?.filter { it.isDirectory && !(it.name?.startsWith(".") ?: false) }
                        ?.sortedBy { it.name?.lowercase() ?: "" }
                        ?.map { dir ->
                            val childCount = runCatching { dir.listFiles().size }.getOrDefault(0)
                            MediaFile(
                                name = dir.name ?: "Folder",
                                category = "Folders",
                                kind = "folder",
                                sizeBytes = 0L,
                                formattedSize = "$childCount items",
                                extension = "",
                                downloadUrl = "",
                                viewUrl = dir.uri.toString(),
                                modifiedTime = dir.lastModified()
                            )
                        } ?: emptyList()
                }
            } else emptyList()
            if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
            if (forHost) {
                hostSafFiles.clear()
                hostSafFiles.addAll(scanned)
            } else {
                guestSafFiles.clear()
                guestSafFiles.addAll(scanned)
                guestSafSubfolders.clear()
                guestSafSubfolders.addAll(subfolders)
            }
            if (activeAppMode == AppMode.HOST || currentFilter in listOf("media", "image", "video", "files", "shared_items", "server_status")) {
                applyFilter()
                if (activeAppMode == AppMode.HOST) refreshHostDashboard()
            }
        }
    }

    private fun promptCreateNewGuestFolder() {
        val treeUri = guestSafTreeUri
        if (treeUri == null) {
            IosDialogHelper.show(
                context = this,
                title = "Select Folder First",
                message = "Choose a root folder first so we know where to create the new folder.",
                positiveText = "Select Folder",
                negativeText = "Cancel",
                onPositive = { selectSafFolderLauncher.launch(null) }
            )
            return
        }
        IosDialogHelper.showInput(
            context = this,
            title = "New Folder",
            message = "Enter a name for the new folder:",
            hint = "Folder name",
            positiveText = "Create",
            negativeText = "Cancel"
        ) { rawName ->
            val clean = rawName.trim().replace("/", "_").replace("\\", "_")
            if (clean.isEmpty()) {
                Toast.makeText(this, "Enter a valid folder name", Toast.LENGTH_SHORT).show()
                return@showInput
            }
            mainScope.launch {
                val created = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val targetDir = resolveInlineFolderDoc(treeUri)
                        targetDir?.createDirectory(clean) != null
                    }.getOrDefault(false)
                }
                if (created) {
                    Toast.makeText(this@MainActivity, "Folder \"$clean\" created", Toast.LENGTH_SHORT).show()
                    if (inlineFolderPath.isNotEmpty()) {
                        loadInlineSubfolderAsync()
                    } else {
                        scanSafFolderAsync(treeUri, forHost = false)
                    }
                } else {
                    Toast.makeText(this@MainActivity, "Could not create folder here", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun resolveInlineFolderDoc(treeUri: Uri): androidx.documentfile.provider.DocumentFile? {
        var dir = androidx.documentfile.provider.DocumentFile.fromTreeUri(applicationContext, treeUri) ?: return null
        for (segment in inlineFolderPath) {
            dir = dir.findFile(segment)?.takeIf { it.isDirectory } ?: return dir
        }
        return dir
    }

    private fun loadInlineSubfolderAsync() {
        val treeUri = guestSafTreeUri ?: return
        mainScope.launch {
            val children = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val dir = resolveInlineFolderDoc(treeUri) ?: return@withContext emptyList<MediaFile>()
                val list = dir.listFiles()
                val dirs = list.filter { it.isDirectory && !(it.name?.startsWith(".") ?: false) }
                    .sortedBy { it.name?.lowercase() ?: "" }
                    .map { sub ->
                        val childCount = runCatching { sub.listFiles().size }.getOrDefault(0)
                        MediaFile(
                            name = sub.name ?: "Folder",
                            category = dir.name ?: "Folder",
                            kind = "folder",
                            sizeBytes = 0L,
                            formattedSize = "$childCount items",
                            extension = "",
                            downloadUrl = "",
                            viewUrl = sub.uri.toString(),
                            modifiedTime = sub.lastModified()
                        )
                    }
                val files = list.filter { it.isFile && !(it.name?.startsWith(".") ?: false) }
                    .map { doc ->
                        val name = doc.name ?: "File"
                        val ext = name.substringAfterLast('.', "").lowercase()
                        val mime = doc.type ?: ""
                        val kind = when {
                            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> "image"
                            mime.startsWith("video/") || ext in setOf("mp4", "mkv", "avi", "mov", "webm") -> "video"
                            mime.startsWith("audio/") || ext in setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus") -> "audio"
                            ext in setOf("zip", "rar", "7z", "tar", "gz") -> "archive"
                            ext == "apk" -> "apk"
                            else -> "doc"
                        }
                        val sz = doc.length()
                        MediaFile(
                            name = name,
                            category = dir.name ?: "Folder",
                            kind = kind,
                            sizeBytes = sz,
                            formattedSize = android.text.format.Formatter.formatShortFileSize(applicationContext, sz),
                            extension = ext,
                            downloadUrl = doc.uri.toString(),
                            viewUrl = doc.uri.toString(),
                            thumbUrl = if (kind in listOf("image", "video")) doc.uri.toString() else "",
                            modifiedTime = doc.lastModified()
                        )
                    }
                dirs + files
            }
            inlineFolderItems.clear()
            inlineFolderItems.addAll(children)
            applyFilter(animate = false, scrollToTop = true)
        }
    }

    private fun navigateInlineFolderUp() {
        val root = getWorkspaceRoot()
        val cur = currentWorkspaceDir
        if (activeAppMode == AppMode.GUEST && currentFilter == "files" && cur != null && cur.absolutePath != root.absolutePath) {
            val parent = cur.parentFile
            currentWorkspaceDir = if (parent != null && parent.absolutePath.startsWith(root.absolutePath)) parent else root
            loadWorkspaceFilesAsync()
            return
        }
        if (inlineFolderPath.isNotEmpty()) {
            inlineFolderPath.removeAt(inlineFolderPath.lastIndex)
            if (inlineFolderPath.isNotEmpty()) {
                loadInlineSubfolderAsync()
            } else {
                inlineFolderItems.clear()
                applyFilter(animate = true, scrollToTop = true)
            }
        } else if (selectedFolderCategory != null) {
            selectedFolderCategory = null
            applyFilter(animate = true, scrollToTop = true)
        }
    }

    private fun showInlineFolderMoreMenu(folder: MediaFile) {
        if (folder.viewUrl.startsWith("workspace://")) {
            val targetDir = java.io.File(folder.viewUrl.removePrefix("workspace://"))
            val wsRoot = getWorkspaceRoot()
            IosDialogHelper.showList(
                context = this,
                title = folder.name,
                items = arrayOf("Rename Folder", "Delete Folder")
            ) { which ->
                when (which) {
                    0 -> IosDialogHelper.showInput(
                        context = this,
                        title = "Rename Folder",
                        message = "Enter new folder name:",
                        hint = "Folder name",
                        initialText = folder.name,
                        positiveText = "Rename",
                        negativeText = "Cancel"
                    ) { newName ->
                        val clean = newName.trim().replace("/", "_").replace("\\", "_")
                        if (clean.isEmpty() || clean == folder.name) return@showInput
                        mainScope.launch {
                            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    if (!targetDir.exists() || !targetDir.canonicalPath.startsWith(wsRoot.canonicalPath)) {
                                        return@runCatching false
                                    }
                                    val parent = targetDir.parentFile ?: return@runCatching false
                                    val dest = java.io.File(parent, clean)
                                    if (dest.exists()) return@runCatching false
                                    targetDir.renameTo(dest)
                                }.getOrDefault(false)
                            }
                            if (ok) {
                                Toast.makeText(this@MainActivity, "Renamed to \"$clean\"", Toast.LENGTH_SHORT).show()
                                loadWorkspaceFilesAsync()
                            } else {
                                Toast.makeText(this@MainActivity, "Could not rename folder (name may already exist)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    1 -> IosDialogHelper.show(
                        context = this,
                        title = "Delete \"${folder.name}\"?",
                        message = "This will permanently delete this folder and all files inside it.",
                        positiveText = "Delete",
                        negativeText = "Cancel",
                        isDestructive = true,
                        onPositive = {
                            mainScope.launch {
                                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        if (!targetDir.exists() || !targetDir.canonicalPath.startsWith(wsRoot.canonicalPath)) {
                                            return@runCatching false
                                        }
                                        targetDir.deleteRecursively()
                                    }.getOrDefault(false)
                                }
                                if (ok) {
                                    Toast.makeText(this@MainActivity, "Deleted \"${folder.name}\"", Toast.LENGTH_SHORT).show()
                                    loadWorkspaceFilesAsync()
                                } else {
                                    Toast.makeText(this@MainActivity, "Could not delete folder", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                }
            }
            return
        }
        val treeUri = guestSafTreeUri
        if (treeUri == null || folder.viewUrl.startsWith("folder://")) {
            IosDialogHelper.show(
                context = this,
                title = folder.name,
                message = "Select a SAF folder using \"Change\" above to rename or delete folders.",
                positiveText = "OK"
            )
            return
        }
        IosDialogHelper.showList(
            context = this,
            title = folder.name,
            items = arrayOf("Rename Folder", "Delete Folder")
        ) { which ->
            when (which) {
                0 -> IosDialogHelper.showInput(
                    context = this,
                    title = "Rename Folder",
                    message = "Enter new folder name:",
                    hint = "Folder name",
                    initialText = folder.name,
                    positiveText = "Rename",
                    negativeText = "Cancel"
                ) { newName ->
                    val clean = newName.trim().replace("/", "_").replace("\\", "_")
                    if (clean.isEmpty() || clean == folder.name) return@showInput
                    mainScope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                val parent = resolveInlineFolderDoc(treeUri)
                                parent?.findFile(folder.name)?.renameTo(clean) ?: false
                            }.getOrDefault(false)
                        }
                        if (ok) {
                            Toast.makeText(this@MainActivity, "Renamed to \"$clean\"", Toast.LENGTH_SHORT).show()
                            if (inlineFolderPath.isNotEmpty()) loadInlineSubfolderAsync()
                            else scanSafFolderAsync(treeUri, forHost = false)
                        } else {
                            Toast.makeText(this@MainActivity, "Could not rename folder", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                1 -> IosDialogHelper.show(
                    context = this,
                    title = "Delete \"${folder.name}\"?",
                    message = "This will delete the folder and its contents.",
                    positiveText = "Delete",
                    negativeText = "Cancel",
                    isDestructive = true,
                    onPositive = {
                        mainScope.launch {
                            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    val parent = resolveInlineFolderDoc(treeUri)
                                    parent?.findFile(folder.name)?.delete() ?: false
                                }.getOrDefault(false)
                            }
                            if (ok) {
                                Toast.makeText(this@MainActivity, "Deleted \"${folder.name}\"", Toast.LENGTH_SHORT).show()
                                if (inlineFolderPath.isNotEmpty()) loadInlineSubfolderAsync()
                                else scanSafFolderAsync(treeUri, forHost = false)
                            } else {
                                Toast.makeText(this@MainActivity, "Could not delete folder", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }
        }
    }

    private fun updateSelectedFolderLabel() {
        if (!::tvSelectedFolderName.isInitialized) return
        val tvTitle = findViewById<TextView>(R.id.tvSelectedFolderTitle)
        if (activeAppMode == AppMode.GUEST) {
            val uri = guestSafTreeUri
            if (uri != null) {
                val folderName = com.homehub.app.feature.host.HostSafRepository.getFolderName(this, uri)
                tvTitle?.text = "Showing files from '$folderName' folder"
                tvSelectedFolderName.text = "Tap 'Change' to select a different folder and see all file types."
                btnSelectFolder.text = "Change"
            } else {
                tvTitle?.text = "No folder selected"
                tvSelectedFolderName.text = "Tap 'Change' to select your phone's storage or 'Media' folder."
                btnSelectFolder.text = "Change"
            }
            tvSelectedFolderName.visibility = View.VISIBLE
            if (::btnNewFolder.isInitialized) btnNewFolder.visibility = View.VISIBLE
            btnHostFolderWifi.visibility = View.GONE
            return
        }
        tvSelectedFolderName.visibility = View.VISIBLE
        if (::btnNewFolder.isInitialized) btnNewFolder.visibility = View.GONE
        btnHostFolderWifi.visibility = View.VISIBLE
        btnSelectFolder.text = "Select Folder"
        val uri = hostSafTreeUri
        tvTitle?.text = "Host Shared Folder"
        tvSelectedFolderName.text = if (uri != null) {
            com.homehub.app.feature.host.HostSafRepository.getFolderName(this, uri)
        } else {
            "No folder selected"
        }
    }

    private fun updateHostWifiButtonState() {
        if (!::btnHostFolderWifi.isInitialized) return
        val running = PhoneServerService.isRunning
        btnHostFolderWifi.text = if (running) "Stop Hosting" else "Host via Wi-Fi"
        val modePrimary = ModeManager.resolveThemeColor(this, R.attr.modePrimary, Color.parseColor("#7C3AED"))
        btnHostFolderWifi.backgroundTintList = ColorStateList.valueOf(
            if (running) Color.parseColor("#DC2626") else modePrimary
        )
    }

    private fun toggleHostSelectedFolder(bypassGuestCheck: Boolean = false) {
        if (!bypassGuestCheck && isGuestMode) {
            showGuestModePrompt()
            return
        }
        if (PhoneServerService.isRunning) {
            startService(Intent(this, PhoneServerService::class.java).apply {
                action = PhoneServerService.ACTION_STOP
            })
            mainHandler.postDelayed({
                updateHostWifiButtonState()
                refreshHostDashboard()
            }, 250L)
            Toast.makeText(this, "Wi-Fi hosting stopped", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = hostSafTreeUri
        if (uri == null) {
            Toast.makeText(this, "Select a folder first to host via Wi-Fi", Toast.LENGTH_SHORT).show()
            currentFilter = "files"
            lastContentTab = "files"
            selectBottomNav("files", animate = true)
            applyFilter(scrollToTop = true)
            selectSafFolderLauncher.launch(null)
            return
        }
        if (!ProfileSetupActivity.hasProfile(this)) {
            pendingServerStart = { toggleHostSelectedFolder(bypassGuestCheck = true) }
            profileSetupLauncher.launch(Intent(this, ProfileSetupActivity::class.java))
            return
        }
        val intent = Intent(this, PhoneServerService::class.java).apply {
            action = PhoneServerService.ACTION_START
            putExtra(PhoneServerService.EXTRA_TREE_URI, uri.toString())
        }
        ContextCompat.startForegroundService(this, intent)
        mainHandler.postDelayed({
            updateHostWifiButtonState()
            refreshHostDashboard()
            val addr = PhoneServerService.serverAddress
            Toast.makeText(this, "Hosting ${LocalMediaScanner.getFolderDisplayName(this, uri)} at http://$addr", Toast.LENGTH_LONG).show()
        }, 400L)
    }

    private fun setupCategoryTabs() {
        val tabs = listOf(
            tabAll to "media",
            tabVideos to "video",
            tabPhotos to "image",
            tabMusic to "audio",
            tabApks to "apk",
            tabDocs to "files"
        )
        tabs.forEach { (btn, cat) ->
            btn.setOnClickListener {
                currentFilter = cat
                tabs.forEach { (b, _) -> b.isSelected = false }
                btn.isSelected = true
                selectBottomNav(cat, animate = true)
                applyFilter(scrollToTop = true)
            }
        }
        val makeVideosDefault = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
            .getBoolean(com.homehub.app.feature.profile.ProfileSettingsActivity.KEY_MAKE_VIDEOS_DEFAULT, false)
        if (makeVideosDefault) {
            currentFilter = "video"
            tabVideos.isSelected = true
            selectBottomNav("media", animate = false)
        } else {
            currentFilter = "media"
            tabAll.isSelected = true
            selectBottomNav("media", animate = false)
        }
    }

    private fun openProfileSettingsScreen() {
        val intent = Intent(this, com.homehub.app.feature.profile.ProfileSettingsActivity::class.java).apply {
            putExtra(
                com.homehub.app.feature.profile.ProfileSettingsActivity.EXTRA_STATUS_TEXT,
                statusText.text.toString()
            )
        }
        profileSettingsLauncher.launch(intent)
    }

    private fun showShimmerLoading(show: Boolean) {
        if (!::shimmerLayout.isInitialized) return
        if (show) {
            shimmerLayout.visibility = View.VISIBLE
            loadingLayout.visibility = View.GONE
            if (shimmerAnimator == null) {
                shimmerAnimator = android.animation.ObjectAnimator.ofFloat(shimmerLayout, "alpha", 0.35f, 0.85f).apply {
                    duration = 700L
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                }
            }
            shimmerAnimator?.start()
        } else {
            shimmerAnimator?.cancel()
            shimmerLayout.visibility = View.GONE
            loadingLayout.visibility = View.GONE
        }
    }

    private fun loadFilesFromServer() {
        val isHost = PhoneServerService.isRunning
        val targetAddr = if (isHost) "127.0.0.1:8080" else ServerConfig.getServerAddress(this)
        if (currentFilter != "transfers") {
            showShimmerLoading(true)
        }
        updateTopStatusPill(connected = false, label = "Connecting...")

        val url = if (isHost) "http://127.0.0.1:8080/api/files" else ServerConfig.getFullUrl(this, "/api/files")
        val request = try {
            val reqBuilder = Request.Builder().url(url)
            val hostPin = SessionManager.getPin()
            if (isHost && hostPin.isNotBlank()) {
                reqBuilder.header("X-Session-Pin", hostPin)
            }
            reqBuilder.build()
        } catch (_: IllegalArgumentException) {
            mainHandler.post {
                if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
                showShimmerLoading(false)
                updateTopStatusPill(connected = false, label = "Invalid Address")
            }
            return
        }

        activeFilesCall?.cancel()
        val call = httpClient.newCall(request)
        activeFilesCall = call

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                if (!isHost && ServerConfig.getServerAddress(this@MainActivity) != targetAddr) return

                mainHandler.post {
                    if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
                    showShimmerLoading(false)
                    if (ClientSessionManager.isConnected && !PhoneServerService.isRunning) {
                        if (reconnectAttempts < 3) {
                            reconnectAttempts++
                            reconnectBanner.visibility = View.VISIBLE
                            reconnectBanner.text = "🔄 Reconnecting... (Attempt $reconnectAttempts/3)"
                            updateTopStatusPill(connected = false, label = "Reconnecting...")
                            mainHandler.postDelayed({
                                if (!isFinishing && !isDestroyed) loadFilesFromServer()
                            }, 2000L)
                            return@post
                        } else {
                            reconnectAttempts = 0
                            reconnectBanner.visibility = View.GONE
                            stopService(Intent(this@MainActivity, ClientKeepAliveService::class.java))
                            ClientSessionManager.clear(this@MainActivity, markOffline = true)
                            handleServerDisconnected()
                            return@post
                        }
                    }
                    mainHandler.removeCallbacks(sessionPingRunnable)
                    lastSessionMode = "indefinite"
                    lastSessionRemaining = ""
                    clientTimerChip.visibility = View.GONE
                    updateTopStatusPill(connected = false, label = "Offline")
                    val activeProfile = ServerConfig.getActiveProfile(this@MainActivity)
                    if (!(activeProfile.isPhoneServer && !PhoneServerService.isRunning)) {
                        Toast.makeText(
                            this@MainActivity,
                            "Could not connect to server ($targetAddr). Please check the IP.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (call.isCanceled()) return
                    if (!isHost && ServerConfig.getServerAddress(this@MainActivity) != targetAddr) return

                    if (!res.isSuccessful) {
                        if ((res.code == 401 || res.code == 503) && !PhoneServerService.isRunning && ClientSessionManager.isConnected) {
                            mainHandler.post { handleClientSessionInvalidated(res.code) }
                            return
                        }
                        mainHandler.post {
                            if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
                            showShimmerLoading(false)
                            updateTopStatusPill(connected = false, label = "Error ${res.code}")
                        }
                        return
                    }
                    val bodyStr = res.body?.string() ?: ""
                    val parsed = parseFilesJson(bodyStr)
                    mainHandler.post {
                        if (::swipeRefreshLayout.isInitialized) swipeRefreshLayout.isRefreshing = false
                        reconnectAttempts = 0
                        reconnectBanner.visibility = View.GONE
                        showShimmerLoading(false)
                        updateTopStatusPill(
                            connected = true,
                            label = if (PhoneServerService.isRunning) "Hosting" else "Connected"
                        )
                        allFiles.clear()
                        allFiles.addAll(parsed)
                        applyFilter()

                        // Start 30s session keep-alive ping
                        mainHandler.removeCallbacks(sessionPingRunnable)
                        mainHandler.post(sessionPingRunnable)
                    }
                }
            }
        })
    }

    private fun parseFilesJson(jsonStr: String): List<MediaFile> {
        val list = mutableListOf<MediaFile>()
        try {
            val root = JSONObject(jsonStr)
            val filesArray = root.optJSONArray("files") ?: return list
            for (i in 0 until filesArray.length()) {
                val obj = filesArray.getJSONObject(i)
                list.add(
                    MediaFile(
                        name = obj.optString("name", "Unknown"),
                        category = obj.optString("category", "Others"),
                        kind = obj.optString("kind", "other"),
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        formattedSize = obj.optString("formattedSize", ""),
                        extension = obj.optString("extension", ""),
                        downloadUrl = obj.optString("downloadUrl", ""),
                        viewUrl = obj.optString("viewUrl", ""),
                        streamUrl = obj.optString("streamUrl", ""),
                        thumbUrl = obj.optString("thumbUrl", ""),
                        resumePositionMs = obj.optLong("resumePositionMs", 0L),
                        resumeDurationMs = obj.optLong("resumeDurationMs", 0L),
                        modifiedTime = obj.optLong("modifiedTime", obj.optLong("modifiedMs", obj.optLong("mtime", 0L)))
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun applyFilter(animate: Boolean = false, scrollToTop: Boolean = false) {
        if (scrollToTop) setBottomChromeHiddenForScroll(false)
        val showTransfers = currentFilter == "transfers"
        val showHostDashboard = activeAppMode == AppMode.HOST && currentFilter == "server_status" && !showTransfers
        val showClientDisconnected = activeAppMode == AppMode.CLIENT && !ClientSessionManager.isConnected && !showTransfers
        val clientBlockedView = activeAppMode == AppMode.CLIENT && ClientSessionManager.isConnected && !ClientSessionManager.canView
        if (::btnTopTools.isInitialized) {
            // Host mode Tools button moved to bottom navigation bar for a balanced 5-tab layout
            btnTopTools.visibility = View.GONE
        }

        findViewById<View>(R.id.homeShortcutsScroll)?.visibility = View.GONE
        updateDynamicTopBar()
        if (::hostDashboardScroll.isInitialized) {
            hostDashboardScroll.visibility = if (showHostDashboard) View.VISIBLE else View.GONE
            if (showHostDashboard) refreshHostDashboard()
        }
        if (::clientDisconnectedCard.isInitialized) {
            clientDisconnectedCard.visibility = if (showClientDisconnected) View.VISIBLE else View.GONE
        }

        transferHistoryScroll.visibility = if (showTransfers) View.VISIBLE else View.GONE
        val hideGrid = showTransfers || clientBlockedView || showHostDashboard || showClientDisconnected
        recyclerView.visibility = if (hideGrid) View.GONE else View.VISIBLE
        categoryTabs.visibility = if (!hideGrid && DeviceUtils.isTv(this)) View.VISIBLE else View.GONE
        if (clientBlockedView) {
            hintText.visibility = View.VISIBLE
            hintText.text = "Access Denied — Host has disabled View permission for this session."
        } else {
            hintText.visibility = View.GONE
        }
        if (::bottomNavPill.isInitialized) {
            bottomNavPill.visibility = if (showTransfers || DeviceUtils.isTv(this)) View.GONE else View.VISIBLE
        }
        if (::sessionCard.isInitialized) {
            val shouldShowSessionCard = PhoneServerService.isRunning && SessionManager.isActive && !showHostDashboard
            sessionCard.visibility = if (shouldShowSessionCard) View.VISIBLE else View.GONE
        }
        if (::btnUploadFab.isInitialized) {
            val hideFab = showTransfers || showHostDashboard || DeviceUtils.isTv(this)
            if (hideFab && isSpeedDialOpen) closeSpeedDialMenu()
            btnUploadFab.visibility = if (hideFab) View.GONE else View.VISIBLE
            btnUploadFab.alpha = 1.0f
        }
        com.homehub.app.tv.TvUiHelper.configureMainTvChrome(
            context = this,
            categoryTabs = categoryTabs,
            bottomNavPill = if (::bottomNavPill.isInitialized) bottomNavPill else null,
            btnUploadFab = if (::btnUploadFab.isInitialized) btnUploadFab else null,
            btnTransfersFab = if (::btnTransfersFab.isInitialized) btnTransfersFab else null,
            showTabs = !hideGrid
        )
        if (showHostDashboard || showClientDisconnected) {
            if (::filesActionBar.isInitialized) filesActionBar.visibility = View.GONE
            if (::fileTypeTagsScroll.isInitialized) fileTypeTagsScroll.visibility = View.GONE
            showShimmerLoading(false)
            return
        }
        if (showTransfers) {
            if (::fileTypeTagsScroll.isInitialized) fileTypeTagsScroll.visibility = View.GONE
            showShimmerLoading(false)
            mainHandler.removeCallbacks(downloadMonitor)
            syncDownloadHistory()
            renderTransferHistory()
            return
        }
        val showWorkspaceRow = activeAppMode == AppMode.GUEST && currentFilter == "files"
        findViewById<View?>(R.id.workspaceActionRow)?.visibility = if (showWorkspaceRow) View.VISIBLE else View.GONE
        if (::recyclerView.isInitialized) {
            val bottomPadDp = if (showWorkspaceRow) 144 else 84
            val bottomPadPx = (bottomPadDp * resources.displayMetrics.density).toInt()
            if (recyclerView.paddingBottom != bottomPadPx) {
                recyclerView.setPadding(recyclerView.paddingLeft, recyclerView.paddingTop, recyclerView.paddingRight, bottomPadPx)
            }
        }
        if (::btnUploadFab.isInitialized && !DeviceUtils.isTv(this)) {
            val isSel = ::selectionActionBar.isInitialized && selectionActionBar.visibility == View.VISIBLE
            btnUploadFab.visibility = if (showWorkspaceRow || isSel) View.GONE else View.VISIBLE
        }

        val showFilesBar = currentFilter == "files" && activeAppMode == AppMode.HOST && !isFoldersView
        if (::filesActionBar.isInitialized) {
            filesActionBar.visibility = if (showFilesBar) View.VISIBLE else View.GONE
            if (showFilesBar) {
                updateSelectedFolderLabel()
                updateHostWifiButtonState()
            }
        }
        val sourceList: List<MediaFile> = when (activeAppMode) {
            AppMode.GUEST -> if (currentFilter == "files") workspaceFiles else localMediaFiles
            AppMode.HOST -> hostSafFiles
            AppMode.CLIENT -> allFiles
        }
        val wsRoot = getWorkspaceRoot()
        val isInsideWorkspaceSub = currentFilter == "files" && activeAppMode == AppMode.GUEST &&
            currentWorkspaceDir != null && currentWorkspaceDir!!.absolutePath != wsRoot.absolutePath
        val showFileTags = (
            (currentFilter == "files" && activeAppMode == AppMode.GUEST && isInsideWorkspaceSub && workspaceFiles.isNotEmpty()) ||
                currentFilter == "shared_items" ||
                currentFilter == "remote_files"
            ) && !clientBlockedView && !isFoldersView
        if (::fileTypeTagsScroll.isInitialized) {
            if (showFileTags) {
                val filesTabItems = if (activeAppMode == AppMode.GUEST && currentFilter == "files") {
                    sourceList
                } else {
                    sourceList.filter { it.kind.lowercase() !in listOf("image", "video") }
                }
                refreshFileTypeTags(filesTabItems)
                fileTypeTagsScroll.visibility = View.VISIBLE
            } else {
                fileTypeTagsScroll.visibility = View.GONE
            }
        }
        val query = searchMedia.text.toString().trim()
        findViewById<TextView?>(R.id.tvWorkspaceAddFilesLabel)?.text =
            if (isInsideWorkspaceSub) "Add to ${currentWorkspaceDir?.name}" else "Add Files"
        val isInsideInlineSubfolder = currentFilter == "files" && activeAppMode == AppMode.GUEST && inlineFolderPath.isNotEmpty()
        val isInsideCategoryFolder = currentFilter == "files" && activeAppMode == AppMode.GUEST && selectedFolderCategory != null
        if (::inlineFolderBackBar.isInitialized) {
            if (isInsideWorkspaceSub || isInsideInlineSubfolder || isInsideCategoryFolder) {
                inlineFolderBackBar.visibility = View.VISIBLE
                tvInlineFolderPath.text = when {
                    isInsideWorkspaceSub -> "${currentWorkspaceDir?.name ?: "Folder"} • Adding files here"
                    isInsideInlineSubfolder -> inlineFolderPath.joinToString(" / ")
                    else -> selectedFolderCategory ?: "Folder"
                }
            } else {
                inlineFolderBackBar.visibility = View.GONE
            }
        }
        val displayList: List<MediaFile> = if (isInsideInlineSubfolder) {
            inlineFolderItems.filter { file ->
                val isDir = file.kind.equals("folder", ignoreCase = true)
                val matchesTag = isDir || selectedFileTypeTag == "ALL" || classifyFileTypeTag(file) == selectedFileTypeTag
                matchesTag && (query.isEmpty() || file.name.contains(query, ignoreCase = true))
            }
        } else if (isFoldersView && query.isEmpty()) {
            sourceList.groupBy { it.category.ifBlank { "Others" } }.map { (cat, list) ->
                MediaFile(
                    name = cat,
                    category = cat,
                    kind = "folder",
                    sizeBytes = list.sumOf { it.sizeBytes },
                    formattedSize = "${list.size} items",
                    extension = "",
                    downloadUrl = "",
                    viewUrl = "folder://$cat"
                )
            }.sortedBy { it.name.lowercase() }
        } else {
            val baseFiltered = sourceList.filter { file ->
                val matchesFolder = selectedFolderCategory == null || file.category.equals(selectedFolderCategory, ignoreCase = true)
                val matchesFilter = when (currentFilter) {
                    "all", "shared_items", "remote_files" ->
                        selectedFileTypeTag == "ALL" || classifyFileTypeTag(file) == selectedFileTypeTag || file.kind.lowercase() in listOf("image", "video", "audio")
                    "media" -> file.kind.equals("image", ignoreCase = true) || file.kind.equals("video", ignoreCase = true)
                    "files" -> if (activeAppMode == AppMode.GUEST) {
                        selectedFileTypeTag == "ALL" || classifyFileTypeTag(file) == selectedFileTypeTag
                    } else {
                        file.kind.lowercase() !in listOf("image", "video") && (selectedFileTypeTag == "ALL" || classifyFileTypeTag(file) == selectedFileTypeTag)
                    }
                    else -> file.kind.equals(currentFilter, ignoreCase = true)
                }
                matchesFolder && matchesFilter && (query.isEmpty() || file.name.contains(query, ignoreCase = true))
            }
            val sortedFiles = when (currentSort) {
                "name" -> baseFiltered.sortedBy { it.name.lowercase() }
                "size_desc" -> baseFiltered.sortedByDescending { it.sizeBytes }
                "size_asc" -> baseFiltered.sortedBy { it.sizeBytes }
                else -> baseFiltered
            }
            sortedFiles
        }
        if (DeviceUtils.isTv(this)) {
            updateTvContinueWatching(allFiles)
        }
        if (scrollToTop) {
            setBottomChromeHiddenForScroll(false)
            recyclerView.stopScroll()
        }
        val applyListAndLayout = {
            val isFilesList = (currentFilter == "files") && !isFoldersView
            if (::adapter.isInitialized) {
                adapter.useFileListLayout = isFilesList
                adapter.preserveCallerOrder = (currentSort != "date")
            }
            if (::filesLinearLayoutManager.isInitialized && ::mosaicLayoutManager.isInitialized) {
                val targetLm: RecyclerView.LayoutManager = if (isFilesList) filesLinearLayoutManager else mosaicLayoutManager
                if (recyclerView.layoutManager !== targetLm) {
                    recyclerView.layoutManager = targetLm
                }
            }
            adapter.updateList(displayList)
            if (DeviceUtils.isTv(this)) {
                updateTvContinueWatching(allFiles)
            }
            if (scrollToTop) {
                (recyclerView.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(0, 0)
                (recyclerView.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
            }
            if (DeviceUtils.isTv(this) && displayList.isNotEmpty()) {
                recyclerView.post {
                    recyclerView.layoutManager?.findViewByPosition(0)?.requestFocus()
                }
            }
        }
        if (animate) {
            animateRecyclerView { applyListAndLayout() }
        } else {
            applyListAndLayout()
        }
        val wsEmptyView = findViewById<View?>(R.id.workspaceEmptyState)
        if (activeAppMode == AppMode.GUEST && currentFilter == "files") {
            hintText.visibility = View.GONE
            wsEmptyView?.visibility = if (displayList.isEmpty()) View.VISIBLE else View.GONE
        } else {
            wsEmptyView?.visibility = View.GONE
            if (!clientBlockedView && displayList.isEmpty() &&
                (!::shimmerLayout.isInitialized || shimmerLayout.visibility != View.VISIBLE)
            ) {
                hintText.visibility = View.VISIBLE
                hintText.text = when {
                    activeAppMode == AppMode.HOST ->
                        if (hostSafTreeUri == null) {
                            "No folder selected. Open Files -> Select Folder or tap the status pill above to choose a folder to share."
                        } else {
                            "No items found in the selected shared folder."
                        }
                    else -> "No items found."
                }
            }
        }
    }

    private fun classifyFileTypeTag(file: MediaFile): String {
        val ext = file.extension.ifBlank { file.name.substringAfterLast('.', "") }
            .lowercase()
            .trimStart('.')
        return when {
            file.kind.equals("folder", ignoreCase = true) -> "Folders"
            file.kind.equals("image", ignoreCase = true) -> "Photos"
            file.kind.equals("video", ignoreCase = true) -> "Videos"
            ext == "pdf" -> "PDF"
            ext in setOf("doc", "docx", "rtf", "odt") -> "DOC"
            ext in setOf("xls", "xlsx", "csv") -> "XLS"
            ext in setOf("ppt", "pptx") -> "PPT"
            ext in setOf("txt", "log", "md") -> "TXT"
            ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2") || file.kind.equals("archive", ignoreCase = true) -> "ZIP"
            ext in setOf("apk", "xapk", "apks") || file.kind.equals("apk", ignoreCase = true) -> "APK"
            ext in setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus", "wma") ||
                file.kind.equals("audio", ignoreCase = true) -> "Audio"
            ext.isNotBlank() -> ext.uppercase().take(6)
            else -> "Other"
        }
    }

    private fun refreshFileTypeTags(filesTabItems: List<MediaFile>) {
        if (!::fileTypeTagsContainer.isInitialized) return
        val counts = linkedMapOf<String, Int>()
        filesTabItems.forEach { f ->
            val tag = classifyFileTypeTag(f)
            counts[tag] = (counts[tag] ?: 0) + 1
        }
        if (selectedFileTypeTag != "ALL" && !counts.containsKey(selectedFileTypeTag)) {
            selectedFileTypeTag = "ALL"
        }

        val priority = listOf("PDF", "DOC", "XLS", "PPT", "TXT", "ZIP", "APK", "Audio")
        val sortedTags = counts.keys.sortedWith(compareBy<String>(
            { val idx = priority.indexOf(it); if (idx >= 0) idx else priority.size },
            { it }
        ))

        val dp = resources.displayMetrics.density
        val padH = (12 * dp).toInt()
        val padV = (6 * dp).toInt()
        val marginEnd = (8 * dp).toInt()
        val accentColor = ModeManager.resolveThemeColor(
            this,
            R.attr.modePrimary,
            androidx.core.content.ContextCompat.getColor(this, R.color.accent_blue)
        )
        val cardBg = androidx.core.content.ContextCompat.getColor(this, R.color.card_bg)
        val textMain = androidx.core.content.ContextCompat.getColor(this, R.color.text_main)
        val textMuted = androidx.core.content.ContextCompat.getColor(this, R.color.text_muted)

        fileTypeTagsContainer.removeAllViews()

        val allEntries = listOf("ALL" to "All Files (${filesTabItems.size})") + sortedTags.map { it to "$it (${counts[it]})" }
        allEntries.forEach { (tagKey, label) ->
            val isSelected = selectedFileTypeTag == tagKey
            val chip = TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(padH, padV, padH, padV)
                setTextColor(if (isSelected) android.graphics.Color.WHITE else textMain)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 18 * dp
                    setColor(if (isSelected) accentColor else cardBg)
                    if (!isSelected) setStroke((1 * dp).toInt().coerceAtLeast(1), (textMuted and 0x00FFFFFF) or 0x44000000)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener {
                    if (selectedFileTypeTag != tagKey || selectedFolderCategory != null) {
                        selectedFolderCategory = null
                        selectedFileTypeTag = tagKey
                        applyFilter(animate = false)
                    }
                }
            }
            fileTypeTagsContainer.addView(chip)
        }
    }

    private fun animateRecyclerView(onMidpoint: () -> Unit) {
        recyclerView.animate().cancel()
        recyclerView.animate()
            .alpha(0f)
            .setDuration(130L)
            .withEndAction {
                onMidpoint()
                recyclerView.animate()
                    .alpha(1f)
                    .setDuration(150L)
                    .start()
            }
            .start()
    }

    private fun showProfileMenuSheet() {
        val view = layoutInflater.inflate(R.layout.dialog_profile_menu, null)
        val dialog = android.app.Dialog(this).apply {
            setContentView(view)
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }

        val ivMenuAvatar = view.findViewById<ImageView>(R.id.ivMenuProfileAvatar)
        activeMenuAvatarView = ivMenuAvatar
        loadProfilePictureInto(ivMenuAvatar)
        ivMenuAvatar.setOnClickListener {
            pickProfileImageLauncher.launch("image/*")
        }
        dialog.setOnDismissListener { activeMenuAvatarView = null }

        val title = view.findViewById<TextView>(R.id.profileTitle)
        val subtitle = view.findViewById<TextView>(R.id.profileSubtitle)
        val btnNotif = view.findViewById<Button>(R.id.menuNotifications)
        val btnThemeMenu = view.findViewById<Button>(R.id.menuThemeToggle)
        val btnTransferHistory = view.findViewById<Button>(R.id.menuTransferHistory)
        val btnImageTools = view.findViewById<Button>(R.id.menuImageTools)
        val btnPrivateVault = view.findViewById<Button>(R.id.menuPrivateVault)
        val btnSettings = view.findViewById<Button>(R.id.menuServerSettings)
        val btnCheckUpdates = view.findViewById<Button>(R.id.menuCheckUpdates)
        val btnDisconnect = view.findViewById<Button>(R.id.menuDisconnect)

        title.text = if (PhoneServerService.isRunning) "Host Mode Active" else "Gutur Gu Client"
        subtitle.text = statusText.text

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        btnThemeMenu.text = if (isNight) "☀  Switch to Light Mode" else "☾  Switch to Dark Mode"

        btnNotif.setOnClickListener {
            dialog.dismiss()
            if (currentFilter == "transfers") showFilesScreen() else showTransfersScreen()
        }
        btnThemeMenu.setOnClickListener {
            dialog.dismiss()
            val nextMode = if (isNight) AppCompatDelegate.MODE_NIGHT_NO else AppCompatDelegate.MODE_NIGHT_YES
            getSharedPreferences("homehub_prefs", MODE_PRIVATE).edit().putInt("theme_mode", nextMode).apply()
            AppCompatDelegate.setDefaultNightMode(nextMode)
        }
        btnTransferHistory.setOnClickListener {
            dialog.dismiss()
            showTransferLogSheet()
        }
        btnImageTools.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, com.homehub.app.feature.imagetools.presentation.ImageToolsActivity::class.java))
        }
        btnPrivateVault.setOnClickListener {
            dialog.dismiss()
            openPrivateFolderSection()
        }
        btnSettings.setOnClickListener {
            dialog.dismiss()
            showPhoneServerConfigDialog()
        }
        btnCheckUpdates.visibility = View.GONE
        if (ClientSessionManager.isConnected && !PhoneServerService.isRunning) {
            btnDisconnect.visibility = View.VISIBLE
            btnDisconnect.setOnClickListener {
                dialog.dismiss()
                stopService(Intent(this, ClientKeepAliveService::class.java))
                ClientSessionManager.clear(this)
                startActivity(Intent(this, ClientActivity::class.java))
                finish()
            }
        }
        dialog.show()
    }

    private fun showSortDialog() {
        val options = arrayOf("Newest First", "Name (A → Z)", "Size (Largest First)", "Size (Smallest First)")
        val keys = arrayOf("date", "name", "size_desc", "size_asc")
        val checked = keys.indexOf(currentSort).coerceAtLeast(0)
        IosDialogHelper.showList(
            context = this,
            title = "Sort Files",
            items = options,
            checkedIndex = checked
        ) { which ->
            currentSort = keys[which]
            applyFilter(animate = true)
        }
    }

    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Battery Optimization is already unrestricted", Toast.LENGTH_SHORT).show()
                return
            }
            try {
                startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Could not open Battery settings", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showTransfersScreen() {
        currentFilter = "transfers"
        listOf(tabAll, tabVideos, tabPhotos, tabMusic, tabApks, tabDocs).forEach { it.isSelected = false }
        applyFilter()
        mainHandler.removeCallbacks(downloadMonitor)
        mainHandler.post(downloadMonitor)
    }

    private fun showFilesScreen() {
        currentFilter = "media"
        listOf(tabAll, tabVideos, tabPhotos, tabMusic, tabApks, tabDocs).forEach { it.isSelected = false }
        tabAll.isSelected = true
        selectBottomNav("media", animate = false)
        applyFilter(scrollToTop = true)
    }

    private fun openPrivateFolderSection() {
        startActivity(Intent(this, com.homehub.app.feature.privatefolder.PrivateSpaceActivity::class.java))
    }

    private fun moveSelectedToPrivate(selected: List<MediaFile>) {
        val uris = selected.mapNotNull { runCatching { Uri.parse(it.viewUrl) }.getOrNull() }
        if (uris.isEmpty()) {
            adapter.exitSelectionMode()
            return
        }
        adapter.exitSelectionMode()
        Toast.makeText(this, "Moving ${uris.size} item(s) to Private...", Toast.LENGTH_SHORT).show()
        Thread {
            var copied = 0
            var deletedWorkspaceFiles = 0
            selected.forEach { item ->
                val uri = runCatching { Uri.parse(item.viewUrl) }.getOrNull() ?: return@forEach
                if (com.homehub.app.feature.privatefolder.PrivateFolderManager.copyUriToPrivate(this@MainActivity, uri) != null) {
                    copied++
                    if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                        if (runCatching { java.io.File(uri.path!!).delete() }.getOrDefault(false)) {
                            deletedWorkspaceFiles++
                        }
                    }
                }
            }
            runOnUiThread {
                if (copied > 0) {
                    if (deletedWorkspaceFiles > 0) {
                        loadWorkspaceFilesAsync()
                        Toast.makeText(this@MainActivity, "Moved $copied item(s) to Private", Toast.LENGTH_SHORT).show()
                    } else if (isGuestMode) {
                        deleteLocalFiles(selected)
                    } else {
                        Toast.makeText(this@MainActivity, "Added $copied item(s) to Private", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this@MainActivity, "Could not move selected items", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private var topHeaderAnimator: android.animation.ValueAnimator? = null

    private fun setBottomChromeHiddenForScroll(hidden: Boolean) {
        // Bottom Navigation Bar & FAB stay static/persistent across all screens.
        isBottomChromeHidden = false
        if (::bottomNavPill.isInitialized) {
            bottomNavPill.animate().cancel()
            bottomNavPill.translationY = 0f
            bottomNavPill.alpha = 1f
        }
        if (::btnUploadFab.isInitialized && btnUploadFab.visibility == View.VISIBLE) {
            btnUploadFab.animate().cancel()
            btnUploadFab.translationY = 0f
            btnUploadFab.alpha = 1f
        }
    }

    private fun updateDynamicTopBar() {
        if (!::topHeaderBar.isInitialized || !::filesHeaderBar.isInitialized) return
        if (DeviceUtils.isTv(this)) {
            topHeaderBar.visibility = View.VISIBLE
            filesHeaderBar.visibility = View.GONE
            return
        }
        filesHeaderAnimator?.cancel()
        isFilesHeaderHidden = false
        val density = resources.displayMetrics.density
        (filesHeaderBar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            if (lp.topMargin != 0) {
                lp.topMargin = 0
                filesHeaderBar.layoutParams = lp
            }
        }
        if (::filesActionBar.isInitialized) {
            (filesActionBar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val baseTop = (2 * density).toInt()
                if (lp.topMargin != baseTop) {
                    lp.topMargin = baseTop
                    filesActionBar.layoutParams = lp
                }
            }
            filesActionBar.animate().cancel()
            filesActionBar.alpha = 1f
        }
        if (::fileTypeTagsScroll.isInitialized) {
            (fileTypeTagsScroll.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.topMargin != 0) {
                    lp.topMargin = 0
                    fileTypeTagsScroll.layoutParams = lp
                }
            }
            fileTypeTagsScroll.animate().cancel()
            fileTypeTagsScroll.alpha = 1f
        }
        val showFilesHeader = (currentFilter == "files")
        if (showFilesHeader) {
            if (topHeaderBar.visibility == View.VISIBLE) {
                topHeaderBar.animate().cancel()
                topHeaderBar.visibility = View.GONE
                topHeaderBar.translationY = 0f
                topHeaderBar.alpha = 1f
            }
            filesHeaderBar.animate().cancel()
            filesHeaderBar.alpha = 1f
            filesHeaderBar.visibility = View.VISIBLE
        } else {
            filesHeaderBar.visibility = View.GONE
            topHeaderBar.animate().cancel()
            topHeaderBar.alpha = 1f
            topHeaderBar.translationY = 0f
            topHeaderBar.visibility = View.VISIBLE
        }
    }

    private fun setFilesHeaderHiddenForScroll(hidden: Boolean) {
        if (!::filesHeaderBar.isInitialized || filesHeaderBar.visibility != View.VISIBLE) return
        if (isFilesHeaderHidden == hidden) return
        isFilesHeaderHidden = hidden
        val density = resources.displayMetrics.density
        val headerLp = filesHeaderBar.layoutParams as? ViewGroup.MarginLayoutParams
        val actionLp = if (::filesActionBar.isInitialized && filesActionBar.visibility == View.VISIBLE) {
            filesActionBar.layoutParams as? ViewGroup.MarginLayoutParams
        } else null
        val tagsLp = if (::fileTypeTagsScroll.isInitialized && fileTypeTagsScroll.visibility == View.VISIBLE) {
            fileTypeTagsScroll.layoutParams as? ViewGroup.MarginLayoutParams
        } else null

        val headerH = if (filesHeaderBar.height > 0) filesHeaderBar.height else (54 * density).toInt()
        val actionH = if (actionLp != null) {
            (if (filesActionBar.height > 0) filesActionBar.height else (64 * density).toInt()) + actionLp.bottomMargin
        } else 0
        val tagsH = if (tagsLp != null) {
            if (fileTypeTagsScroll.height > 0) fileTypeTagsScroll.height else (42 * density).toInt()
        } else 0

        val hStart = headerLp?.topMargin ?: 0
        val hEnd = if (hidden) -headerH else 0
        val aBaseTop = (2 * density).toInt()
        val aStart = actionLp?.topMargin ?: aBaseTop
        val aEnd = if (hidden) -actionH else aBaseTop
        val tStart = tagsLp?.topMargin ?: 0
        val tEnd = if (hidden) -tagsH else 0

        filesHeaderAnimator?.cancel()
        filesHeaderAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                if (headerLp != null) {
                    headerLp.topMargin = (hStart + (hEnd - hStart) * f).toInt()
                    filesHeaderBar.layoutParams = headerLp
                }
                if (actionLp != null) {
                    actionLp.topMargin = (aStart + (aEnd - aStart) * f).toInt()
                    filesActionBar.layoutParams = actionLp
                }
                if (tagsLp != null) {
                    tagsLp.topMargin = (tStart + (tEnd - tStart) * f).toInt()
                    fileTypeTagsScroll.layoutParams = tagsLp
                }
            }
            start()
        }

        val targetAlpha = if (hidden) 0f else 1f
        filesHeaderBar.animate().cancel()
        filesHeaderBar.animate().alpha(targetAlpha).setDuration(190L).start()
        if (actionLp != null) {
            filesActionBar.animate().cancel()
            filesActionBar.animate().alpha(targetAlpha).setDuration(190L).start()
        }
        if (tagsLp != null) {
            fileTypeTagsScroll.animate().cancel()
            fileTypeTagsScroll.animate().alpha(targetAlpha).setDuration(190L).start()
        }
    }

    private fun maybeShowFilesTabOnboarding() = Unit

    private fun showModeSwitchOverlayIfRequested() {
        intent.removeExtra("EXTRA_SHOW_MODE_ANIM")
        findViewById<View>(R.id.modeSwitchOverlay)?.visibility = View.GONE
    }

    private fun unusedModeSwitchOverlayDisabled() {
        val showAnim = false
        if (!showAnim) return

        val overlay = findViewById<View>(R.id.modeSwitchOverlay) ?: return
        val card = findViewById<View>(R.id.modeSwitchCard) ?: return
        val ivIcon = findViewById<ImageView>(R.id.ivModeSwitchIcon)
        val tvTitle = findViewById<TextView>(R.id.tvModeSwitchTitle)
        val tvSub = findViewById<TextView>(R.id.tvModeSwitchSubtitle)

        when (activeAppMode) {
            AppMode.GUEST -> {
                ivIcon?.setImageResource(R.drawable.ic_media_gallery)
                tvTitle?.text = "Guest Mode Active"
                tvSub?.text = "Local Gallery, Files & Tools • Offline"
            }
            AppMode.HOST -> {
                ivIcon?.setImageResource(R.drawable.ic_apple_server)
                tvTitle?.text = "Create Server Active"
                tvSub?.text = "Share Selected Folder via Wi-Fi"
            }
            AppMode.CLIENT -> {
                ivIcon?.setImageResource(R.drawable.ic_cloud)
                tvTitle?.text = "Connect to Server Active"
                tvSub?.text = "Browsing & Streaming Remote Media"
            }
        }

        overlay.isClickable = false
        overlay.visibility = View.VISIBLE
        card.animate().cancel()
        card.alpha = 0f
        card.translationY = -24f * resources.displayMetrics.density
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(280L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.0f))
            .withEndAction {
                mainHandler.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        overlay.isClickable = false
                        card.animate()
                            .alpha(0f)
                            .translationY(-16f * resources.displayMetrics.density)
                            .setDuration(220L)
                            .withEndAction { overlay.visibility = View.GONE }
                            .start()
                    }
                }, 1100L)
            }
            .start()
    }

    private fun getHintTextsForMode(mode: AppMode): List<String> = when (mode) {
        AppMode.GUEST -> listOf("Create a server", "Connect to server")
        AppMode.HOST -> listOf("Connect to server", "Switch to guest mode")
        AppMode.CLIENT -> listOf("Create a server", "Switch to guest mode")
    }

    private fun stopTopHintTypewriter() {
        topHintJob?.cancel()
        topHintJob = null
    }

    private fun startTopHintTypewriter() {
        stopTopHintTypewriter()
    }

    private fun showServerModeBubblePopup(anchor: View) {
        isServerBubbleOpen = true
        stopTopHintTypewriter()
        val popupView = layoutInflater.inflate(R.layout.popup_server_mode_bubble, null)
        val card = popupView.findViewById<View>(R.id.bubbleMenuCard)
        val option1 = popupView.findViewById<View>(R.id.bubbleOption1)
        val option2 = popupView.findViewById<View>(R.id.bubbleOption2)
        val iv1 = popupView.findViewById<ImageView>(R.id.ivBubbleOption1)
        val tv1Title = popupView.findViewById<TextView>(R.id.tvBubbleOption1Title)
        val tv1Sub = popupView.findViewById<TextView>(R.id.tvBubbleOption1Sub)
        val iv2 = popupView.findViewById<ImageView>(R.id.ivBubbleOption2)
        val tv2Title = popupView.findViewById<TextView>(R.id.tvBubbleOption2Title)
        val tv2Sub = popupView.findViewById<TextView>(R.id.tvBubbleOption2Sub)

        val currentMode = ModeManager.getMode(this)
        val density = resources.displayMetrics.density
        val popupWidthPx = (196 * density).toInt()
        val popup = android.widget.PopupWindow(
            popupView,
            popupWidthPx,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = 16f * resources.displayMetrics.density
            setOnDismissListener {
                isServerBubbleOpen = false
                if (isActivityForeground) {
                    startTopHintTypewriter()
                }
            }
        }

        when (currentMode) {
            AppMode.GUEST -> {
                iv1.setImageResource(R.drawable.ic_apple_wifi)
                tv1Title.text = "Create a server"
                tv1Sub.text = "Share files on Wi-Fi"
                option1.setOnClickListener {
                    popup.dismiss()
                    switchToHostMode()
                }

                iv2.setImageResource(R.drawable.ic_cloud)
                tv2Title.text = "Connect to server"
                tv2Sub.text = "Browse shared media"
                option2.setOnClickListener {
                    popup.dismiss()
                    switchToClientMode()
                }
            }
            AppMode.HOST -> {
                iv1.setImageResource(R.drawable.ic_cloud)
                tv1Title.text = "Connect to server"
                tv1Sub.text = "Browse shared media"
                option1.setOnClickListener {
                    popup.dismiss()
                    switchToClientMode()
                }

                iv2.setImageResource(R.drawable.ic_apple_folder)
                tv2Title.text = "Switch to guest mode"
                tv2Sub.text = "Local offline gallery"
                option2.setOnClickListener {
                    popup.dismiss()
                    switchToGuestMode()
                }
            }
            AppMode.CLIENT -> {
                iv1.setImageResource(R.drawable.ic_apple_wifi)
                tv1Title.text = "Create a server"
                tv1Sub.text = "Share files on Wi-Fi"
                option1.setOnClickListener {
                    popup.dismiss()
                    switchToHostMode()
                }

                iv2.setImageResource(R.drawable.ic_apple_folder)
                tv2Title.text = "Switch to guest mode"
                tv2Sub.text = "Local offline gallery"
                option2.setOnClickListener {
                    popup.dismiss()
                    switchToGuestMode()
                }
            }
        }

        popupView.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupWidth = popupWidthPx
        val popupHeight = popupView.measuredHeight
        val marginPx = (12 * density).toInt()

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels

        val isTopAnchor = loc[1] < screenHeight / 2
        val x = if (isTopAnchor) {
            loc[0].coerceIn(marginPx, (screenWidth - popupWidth - marginPx).coerceAtLeast(marginPx))
        } else {
            val centeredX = loc[0] + (anchor.width / 2) - (popupWidth / 2)
            centeredX.coerceIn(marginPx, (screenWidth - popupWidth - marginPx).coerceAtLeast(marginPx))
        }
        val y = if (isTopAnchor) {
            loc[1] + anchor.height + (8 * density).toInt()
        } else {
            (loc[1] - popupHeight - marginPx).coerceAtLeast(marginPx)
        }

        card.alpha = 0f
        card.scaleX = 0.85f
        card.scaleY = 0.85f
        card.translationY = if (isTopAnchor) -10f * density else 12f * density
        card.pivotX = if (isTopAnchor) (anchor.width / 2f).coerceAtMost(popupWidth.toFloat()) else popupWidth / 2f
        card.pivotY = if (isTopAnchor) 0f else popupHeight.toFloat()

        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(190L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.05f))
            .start()
    }

    private fun openSpeedDialMenu() {
        if (isSpeedDialOpen || isSpeedDialAnimating || !::fabSpeedDialContainer.isInitialized) return
        setBottomChromeHiddenForScroll(false)
        isSpeedDialOpen = true
        isSpeedDialAnimating = true

        fabMenuBackdrop.animate().cancel()
        fabMenuBackdrop.visibility = View.VISIBLE
        fabMenuBackdrop.alpha = 0f
        fabMenuBackdrop.animate().alpha(1f).setDuration(200L).start()

        btnUploadFab.animate().cancel()
        btnUploadFab.animate()
            .rotation(45f)
            .setDuration(220L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.2f))
            .start()

        fabSpeedDialContainer.visibility = View.VISIBLE
        val showActions = activeAppMode != AppMode.GUEST
        fabActionUpload.visibility = if (showActions) View.VISIBLE else View.GONE
        fabActionDownloadHistory.visibility = View.VISIBLE
        fabActionNewFolder.visibility = if (showActions) View.VISIBLE else View.GONE
        fabActionScan.visibility = View.GONE

        val density = resources.displayMetrics.density
        val items = when (activeAppMode) {
            AppMode.GUEST -> listOf(fabActionDownloadHistory)
            AppMode.HOST, AppMode.CLIENT -> listOf(fabActionUpload, fabActionDownloadHistory, fabActionNewFolder)
        }
        items.forEachIndexed { index, item ->
            item.animate().cancel()
            item.translationY = 28f * density
            item.alpha = 0f
            item.scaleX = 0.8f
            item.scaleY = 0.8f
            val anim = item.animate()
                .translationY(0f)
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(index * 45L)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator())
            if (index == items.lastIndex) {
                anim.withEndAction { isSpeedDialAnimating = false }
            }
            anim.start()
        }
    }

    private fun closeSpeedDialMenu() {
        if (!isSpeedDialOpen || !::fabSpeedDialContainer.isInitialized) return
        isSpeedDialOpen = false
        isSpeedDialAnimating = true

        btnUploadFab.animate().cancel()
        btnUploadFab.animate()
            .rotation(0f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        fabMenuBackdrop.animate().cancel()
        fabMenuBackdrop.animate()
            .alpha(0f)
            .setDuration(180L)
            .withEndAction { fabMenuBackdrop.visibility = View.GONE }
            .start()

        val density = resources.displayMetrics.density
        val items = listOf(fabActionScan, fabActionNewFolder, fabActionDownloadHistory, fabActionUpload)
            .filter { it.visibility == View.VISIBLE }
        items.forEachIndexed { index, item ->
            item.animate().cancel()
            val anim = item.animate()
                .translationY(20f * density)
                .alpha(0f)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .setStartDelay(0L)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator())
            if (index == items.lastIndex) {
                anim.withEndAction {
                    fabSpeedDialContainer.visibility = View.GONE
                    isSpeedDialAnimating = false
                }
            }
            anim.start()
        }
    }

    @Deprecated("Use system back dispatcher")
    override fun onBackPressed() {
        val wsRoot = getWorkspaceRoot()
        val isInsideWorkspaceSub = activeAppMode == AppMode.GUEST &&
            currentFilter == "files" &&
            currentWorkspaceDir != null &&
            currentWorkspaceDir!!.absolutePath != wsRoot.absolutePath
        when {
            isSpeedDialOpen -> closeSpeedDialMenu()
            ::adapter.isInitialized && adapter.isSelectionMode -> adapter.exitSelectionMode()
            isInsideWorkspaceSub -> navigateInlineFolderUp()
            inlineFolderPath.isNotEmpty() -> navigateInlineFolderUp()
            selectedFolderCategory != null -> {
                selectedFolderCategory = null
                applyFilter(animate = true)
            }
            isFoldersView -> {
                isFoldersView = false
                if (::btnToggleFolders.isInitialized) btnToggleFolders.isSelected = false
                applyFilter(animate = true)
            }
            currentFilter == "transfers" -> showFilesScreen()
            currentFilter == "files" && !DeviceUtils.isTv(this) -> {
                lastContentTab = "media"
                currentFilter = "media"
                selectBottomNav("media", animate = true)
                applyFilter(animate = false, scrollToTop = true)
            }
            else -> ExitConfirmHelper.show(this) { super.onBackPressed() }
        }
    }

    private fun loadTransferHistory(recoverInterrupted: Boolean = true) {
        transferHistory.clear()
        val saved = getSharedPreferences("transfer_history", MODE_PRIVATE).getString("entries", "[]") ?: "[]"
        try {
            val array = JSONArray(saved)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val status = item.optString("status", "Completed")
                transferHistory.add(
                    TransferEntry(
                        id = item.optString("id"),
                        name = item.optString("name", "File"),
                        direction = item.optString("direction", "download"),
                        status = if (recoverInterrupted && (status == "Uploading" || status == "Downloading")) "Interrupted" else status,
                        bytes = item.optLong("bytes"),
                        totalBytes = item.optLong("totalBytes"),
                        startedAt = item.optLong("startedAt", System.currentTimeMillis()),
                        speedBytesPerSecond = item.optLong("speedBytesPerSecond"),
                        downloadManagerId = item.optLong("downloadManagerId", -1L),
                        url = item.optString("url").takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (_: Exception) {
            transferHistory.clear()
        }
        persistTransferHistory()
    }

    private fun persistTransferHistory() {
        val array = JSONArray()
        transferHistory.sortedByDescending { it.startedAt }.take(MAX_TRANSFER_HISTORY).forEach { entry ->
            array.put(JSONObject().apply {
                put("id", entry.id)
                put("name", entry.name)
                put("direction", entry.direction)
                put("status", entry.status)
                put("bytes", entry.bytes)
                put("totalBytes", entry.totalBytes)
                put("startedAt", entry.startedAt)
                put("speedBytesPerSecond", entry.speedBytesPerSecond)
                put("downloadManagerId", entry.downloadManagerId)
                entry.url?.let { put("url", it) }
            })
        }
        getSharedPreferences("transfer_history", MODE_PRIVATE).edit().putString("entries", array.toString()).apply()
    }

    private fun saveTransfer(entry: TransferEntry) {
        val index = transferHistory.indexOfFirst { it.id == entry.id }
        if (index >= 0) transferHistory[index] = entry else transferHistory.add(entry)
        transferHistory.sortByDescending { it.startedAt }
        while (transferHistory.size > MAX_TRANSFER_HISTORY) transferHistory.removeAt(transferHistory.lastIndex)
        persistTransferHistory()
        if (::transferHistoryScroll.isInitialized && currentFilter == "transfers") renderTransferHistory()
    }

    private fun syncDownloadHistory() {
        val manager = getSystemService(DOWNLOAD_SERVICE) as? DownloadManager ?: return
        var changed = false
        try {
            manager.query(DownloadManager.Query())?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val titleColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                val statusColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                val reasonColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                val bytesColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                while (cursor.moveToNext()) {
                    val downloadId = cursor.getLong(idColumn)
                    val bytes = cursor.getLong(bytesColumn).coerceAtLeast(0L)
                    val total = cursor.getLong(totalColumn).coerceAtLeast(0L)
                    val state = when (cursor.getInt(statusColumn)) {
                        DownloadManager.STATUS_PENDING -> "Queued"
                        DownloadManager.STATUS_RUNNING -> "Downloading"
                        DownloadManager.STATUS_PAUSED -> "Paused"
                        DownloadManager.STATUS_SUCCESSFUL -> "Completed"
                        DownloadManager.STATUS_FAILED -> "Failed"
                        else -> "Unknown"
                    }
                    val reason = cursor.getInt(reasonColumn)
                    val key = "download-$downloadId"
                    val old = transferHistory.firstOrNull { it.id == key }
                    val now = SystemClock.elapsedRealtime()
                    val sample = downloadSpeedSamples[downloadId]
                    val prevSpeed = downloadSmoothedSpeeds[downloadId] ?: 0L
                    val speed = if (sample != null && now > sample.second) {
                        val elapsedMs = now - sample.second
                        val byteDelta = bytes - sample.first
                        if (byteDelta > 0 && elapsedMs > 0) {
                            val instantSpeed = byteDelta * 1000L / elapsedMs
                            val smooth = if (prevSpeed == 0L) instantSpeed else ((prevSpeed * 0.70) + (instantSpeed * 0.30)).toLong()
                            downloadSmoothedSpeeds[downloadId] = smooth
                            downloadSpeedSamples[downloadId] = bytes to now
                            smooth
                        } else if (state == "Downloading") {
                            // DownloadManager hasn't flushed SQLite batch yet; smoothly retain 90% of last known speed
                            val smooth = (prevSpeed * 0.90).toLong()
                            downloadSmoothedSpeeds[downloadId] = smooth
                            smooth
                        } else {
                            downloadSmoothedSpeeds.remove(downloadId)
                            0L
                        }
                    } else {
                        if (sample == null) downloadSpeedSamples[downloadId] = bytes to now
                        0L
                    }
                    val updated = TransferEntry(
                        id = key,
                        name = cursor.getString(titleColumn)?.takeIf { it.isNotBlank() } ?: "Download",
                        direction = "download",
                        status = if (state == "Failed" && reason != 0) "$state ($reason)" else state,
                        bytes = bytes,
                        totalBytes = total,
                        startedAt = old?.startedAt ?: System.currentTimeMillis(),
                        speedBytesPerSecond = speed,
                        downloadManagerId = downloadId,
                        url = old?.url
                    )
                    if (old != updated) {
                        val index = transferHistory.indexOfFirst { it.id == key }
                        if (index >= 0) transferHistory[index] = updated else transferHistory.add(updated)
                        changed = true
                    }
                }
            }
        } catch (_: Exception) { }
        if (changed) {
            transferHistory.sortByDescending { it.startedAt }
            while (transferHistory.size > MAX_TRANSFER_HISTORY) transferHistory.removeAt(transferHistory.lastIndex)
            persistTransferHistory()
            if (::transferHistoryScroll.isInitialized && currentFilter == "transfers") renderTransferHistory()
        }
    }

    private fun renderTransferHistory() {
        if (!::transferHistoryList.isInitialized) return
        transferHistoryList.removeAllViews()
        transferHistoryEmpty.visibility = if (transferHistory.isEmpty()) View.VISIBLE else View.GONE
        transferHistory.sortedByDescending { it.startedAt }.forEach { entry ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = getDrawable(R.drawable.card_item_bg)
                val padding = (14 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding, padding, padding)
            }
            val margin = (8 * resources.displayMetrics.density).toInt()
            val cardParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = margin }
            val heading = TextView(this).apply {
                val icon = if (entry.direction == "upload") "⬆ Upload" else "⬇ Download"
                text = "$icon  ·  ${entry.status}"
                textSize = 14f
                val modeAccent = ModeManager.resolveThemeColor(this@MainActivity, R.attr.modePrimaryLight, ContextCompat.getColor(this@MainActivity, R.color.accent_blue))
                val color = when (entry.status) {
                    "Uploading", "Downloading" -> modeAccent
                    "Completed" -> ContextCompat.getColor(this@MainActivity, R.color.status_green)
                    "Paused", "Interrupted" -> Color.parseColor("#FFA726")
                    "Cancelled", "Failed" -> Color.parseColor("#EF5350")
                    else -> modeAccent
                }
                setTextColor(color)
            }
            val name = TextView(this).apply {
                text = entry.name
                textSize = 16f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_main))
                setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, 0)
            }
            val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                isIndeterminate = entry.totalBytes <= 0L && entry.status in ACTIVE_TRANSFER_STATES
                this.progress = when {
                    entry.status == "Completed" -> 1000
                    entry.totalBytes > 0L -> ((entry.bytes * 1000L) / entry.totalBytes).toInt().coerceIn(0, 1000)
                    else -> 0
                }
            }
            val barParams = LinearLayout.LayoutParams(-1, (6 * resources.displayMetrics.density).toInt()).apply {
                topMargin = (8 * resources.displayMetrics.density).toInt()
            }
            val detail = TextView(this).apply {
                val percent = if (entry.totalBytes > 0L) ((entry.bytes * 100L) / entry.totalBytes).toInt().coerceIn(0, 100) else 0
                text = if (entry.totalBytes > 0L) "$percent% · ${formatBytes(entry.bytes)} / ${formatBytes(entry.totalBytes)}" else formatBytes(entry.bytes)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                setPadding(0, (5 * resources.displayMetrics.density).toInt(), 0, 0)
            }
            val timestamp = SimpleDateFormat("dd MMM, HH:mm", java.util.Locale.getDefault()).format(Date(entry.startedAt))
            val speed = TextView(this).apply {
                val remaining = if (entry.totalBytes > entry.bytes && entry.speedBytesPerSecond > 0L) {
                    " · ${formatEta((entry.totalBytes - entry.bytes) / entry.speedBytesPerSecond)} left"
                } else ""
                text = when {
                    entry.status in ACTIVE_TRANSFER_STATES && entry.speedBytesPerSecond > 0L ->
                        "${formatSpeed(entry.speedBytesPerSecond)}$remaining · $timestamp"
                    entry.status == "Paused" -> "Paused · $timestamp"
                    entry.status == "Interrupted" -> "Interrupted · $timestamp"
                    entry.status == "Cancelled" -> "Cancelled · $timestamp"
                    entry.status == "Completed" && entry.direction == "download" -> "Saved to Downloads · $timestamp"
                    entry.status == "Completed" -> "Saved to PC server · $timestamp"
                    else -> timestamp
                }
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                setPadding(0, (3 * resources.displayMetrics.density).toInt(), 0, 0)
            }
            card.addView(heading)
            card.addView(name)
            card.addView(progress, barParams)
            card.addView(detail)
            card.addView(speed)

            // Action Buttons Row (Pause / Resume / Cancel / Open)
            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                val rowParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = (10 * resources.displayMetrics.density).toInt()
                }
                layoutParams = rowParams
            }

            when (entry.status) {
                "Uploading", "Downloading", "Queued" -> {
                    if (entry.direction == "upload") {
                        actionRow.addView(createActionButton("⏸ Pause") {
                            pauseTransfer(entry)
                        })
                    }
                    actionRow.addView(createActionButton("✕ Cancel", isCancel = true) {
                        cancelTransfer(entry)
                    })
                }
                "Paused", "Interrupted" -> {
                    if (entry.direction == "upload") {
                        actionRow.addView(createActionButton("▶ Resume") {
                            resumeTransfer(entry)
                        })
                    }
                    actionRow.addView(createActionButton("✕ Cancel", isCancel = true) {
                        cancelTransfer(entry)
                    })
                }
                "Completed" -> {
                    if (entry.direction == "download") {
                        actionRow.addView(createActionButton("📂 Open") {
                            openDownloadedFile(entry)
                        })
                    }
                    actionRow.addView(createActionButton("✕ Dismiss", isCancel = true) {
                        dismissTransfer(entry)
                    })
                }
                "Cancelled", "Failed" -> {
                    if (!entry.url.isNullOrBlank()) {
                        actionRow.addView(createActionButton("↻ Retry") {
                            retryTransfer(entry)
                        })
                    }
                    actionRow.addView(createActionButton("✕ Dismiss", isCancel = true) {
                        dismissTransfer(entry)
                    })
                }
            }

            if (actionRow.childCount > 0) {
                card.addView(actionRow)
            }

            transferHistoryList.addView(card, cardParams)
        }
    }

    private fun createActionButton(text: String, isCancel: Boolean = false, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            textSize = 12f
            isAllCaps = false
            val modeAccent = ModeManager.resolveThemeColor(this@MainActivity, R.attr.modePrimaryLight, ContextCompat.getColor(this@MainActivity, R.color.accent_blue))
            setTextColor(if (isCancel) Color.parseColor("#FF5252") else modeAccent)
            background = ContextCompat.getDrawable(this@MainActivity, if (isCancel) R.drawable.transfer_cancel_btn_bg else R.drawable.transfer_btn_bg)
            val hPad = (14 * resources.displayMetrics.density).toInt()
            val vPad = (6 * resources.displayMetrics.density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            minHeight = 0
            minimumHeight = 0
            val lp = LinearLayout.LayoutParams(-2, -2).apply {
                rightMargin = (8 * resources.displayMetrics.density).toInt()
            }
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun pauseTransfer(entry: TransferEntry) {
        if (entry.direction == "upload") {
            val intent = Intent(this, UploadService::class.java).apply {
                action = UploadService.ACTION_PAUSE
                putExtra(UploadService.EXTRA_ID, entry.id)
            }
            startService(intent)
            saveTransfer(entry.copy(status = "Paused", speedBytesPerSecond = 0L))
        }
    }

    private fun resumeTransfer(entry: TransferEntry) {
        if (entry.direction == "upload") {
            val intent = Intent(this, UploadService::class.java).apply {
                action = UploadService.ACTION_RESUME
                putExtra(UploadService.EXTRA_ID, entry.id)
                if (!entry.url.isNullOrBlank()) {
                    data = Uri.parse(entry.url)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            saveTransfer(entry.copy(status = "Uploading"))
            mainHandler.removeCallbacks(downloadMonitor)
            mainHandler.post(downloadMonitor)
        }
    }

    private fun retryTransfer(entry: TransferEntry) {
        if (entry.direction == "upload") {
            resumeTransfer(entry)
        } else if (!entry.url.isNullOrBlank()) {
            val file = MediaFile(
                name = entry.name,
                category = "Others",
                kind = "other",
                sizeBytes = entry.totalBytes,
                formattedSize = formatBytes(entry.totalBytes),
                extension = "",
                downloadUrl = entry.url.substringAfter(ServerConfig.getBaseUrl(this)),
                viewUrl = "",
                streamUrl = "",
                thumbUrl = ""
            )
            downloadFileNatively(file)
        }
    }

    private fun cancelTransfer(entry: TransferEntry) {
        if (entry.direction == "upload") {
            val intent = Intent(this, UploadService::class.java).apply {
                action = UploadService.ACTION_CANCEL
                putExtra(UploadService.EXTRA_ID, entry.id)
            }
            startService(intent)
        } else {
            val intent = Intent(this, DownloadService::class.java).apply {
                action = DownloadService.ACTION_CANCEL
                putExtra(DownloadService.EXTRA_ID, entry.id)
            }
            startService(intent)
            if (entry.downloadManagerId > 0L) {
                try {
                    val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                    dm.remove(entry.downloadManagerId)
                } catch (_: Exception) { }
            }
        }
        saveTransfer(entry.copy(status = "Cancelled", speedBytesPerSecond = 0L))
    }

    private fun dismissTransfer(entry: TransferEntry) {
        transferHistory.removeAll { it.id == entry.id }
        persistTransferHistory()
        renderTransferHistory()
    }

    private fun openDownloadedFile(entry: TransferEntry) {
        val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val guturGuDir = File(publicDir, "Gutur Gu")
        val appDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        val fileToOpen = listOf(
            File(guturGuDir, entry.name),
            File(publicDir, entry.name),
            if (appDir != null) File(appDir, entry.name) else null
        ).firstOrNull { it != null && it.exists() }

        if (fileToOpen == null) {
            Toast.makeText(this, "File not found: ${entry.name}", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this,
                "${applicationContext.packageName}.provider",
                fileToOpen
            )
            val extension = fileToOpen.extension.lowercase()
            val mimeType = when (extension) {
                "mp4", "mkv", "webm", "avi", "mov" -> "video/*"
                "jpg", "jpeg", "png", "webp", "gif" -> "image/*"
                "mp3", "flac", "wav", "m4a", "ogg" -> "audio/*"
                "apk" -> "application/vnd.android.package-archive"
                "pdf" -> "application/pdf"
                else -> "*/*"
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun resolvePlayableUrl(rawUrl: String): String {
        if (rawUrl.startsWith("content://") || rawUrl.startsWith("file://") ||
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://")
        ) {
            return rawUrl
        }
        if (activeAppMode == AppMode.CLIENT && ClientSessionManager.isConnected && !ClientSessionManager.hostIp.isNullOrBlank()) {
            val cleanPath = if (rawUrl.startsWith("/")) rawUrl else "/$rawUrl"
            return "http://${ClientSessionManager.hostIp}:${ClientSessionManager.hostPort}$cleanPath"
        }
        return ServerConfig.getFullUrl(this, rawUrl)
    }

    private fun openLocalContentExternally(file: MediaFile) {
        val rawUri = Uri.parse(file.viewUrl)
        val localUri = if (file.viewUrl.startsWith("file://")) {
            val f = java.io.File(rawUri.path ?: "")
            androidx.core.content.FileProvider.getUriForFile(this, "$packageName.provider", f)
        } else {
            rawUri
        }
        val ext = file.extension.ifBlank { file.name.substringAfterLast('.', "") }.lowercase()
        val mime = contentResolver.getType(localUri)
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (file.kind.lowercase()) {
                "image" -> "image/*"
                "video" -> "video/*"
                "audio" -> "audio/*"
                "apk" -> "application/vnd.android.package-archive"
                else -> "*/*"
            }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(localUri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(viewIntent, "Open ${file.name}"))
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open ${file.name}", Toast.LENGTH_SHORT).show()
        }
    }

    /** Single tap: instant direct play or photo view */
    private fun handleFileClick(file: MediaFile) {
        if (file.kind == "folder") {
            if (file.viewUrl.startsWith("workspace://")) {
                currentWorkspaceDir = java.io.File(file.viewUrl.removePrefix("workspace://"))
                loadWorkspaceFilesAsync()
                return
            }
            if (!file.viewUrl.startsWith("folder://")) {
                inlineFolderPath.add(file.name)
                loadInlineSubfolderAsync()
                return
            }
            selectedFolderCategory = file.name
            isFoldersView = false
            if (::btnToggleFolders.isInitialized) btnToggleFolders.isSelected = false
            applyFilter(animate = true)
            return
        }
        val fullUrl = resolvePlayableUrl(file.viewUrl)
        when (file.kind.lowercase()) {
            "video", "audio" -> {
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("EXTRA_VIDEO_URL", fullUrl)
                    putExtra("EXTRA_VIDEO_TITLE", file.name)
                    putExtra("EXTRA_FILE_PATH", file.viewUrl)
                    putExtra("EXTRA_VIDEO_SIZE", file.sizeBytes)
                    if (file.resumePositionMs > 0L) {
                        putExtra("EXTRA_RESUME_POSITION_MS", file.resumePositionMs)
                    }
                })
            }
            "image" -> {
                val activeSource = when (activeAppMode) {
                    AppMode.GUEST -> if (currentFilter == "files") workspaceFiles else localMediaFiles
                    AppMode.HOST -> hostSafFiles
                    AppMode.CLIENT -> allFiles
                }
                val photos = activeSource.filter { it.kind.equals("image", ignoreCase = true) }
                    .ifEmpty { listOf(file) }
                val index = photos.indexOfFirst { it.viewUrl == file.viewUrl && it.name == file.name }
                    .takeIf { it >= 0 }
                    ?: photos.indexOfFirst { it.name == file.name }.coerceAtLeast(0)
                startActivity(Intent(this, PhotoViewerActivity::class.java).apply {
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_URLS, ArrayList(photos.map {
                        resolvePlayableUrl(it.viewUrl)
                    }))
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_THUMBS, ArrayList(photos.map {
                        if (it.thumbUrl.isNotBlank()) resolvePlayableUrl(it.thumbUrl)
                        else resolvePlayableUrl(it.viewUrl)
                    }))
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_NAMES, ArrayList(photos.map { it.name }))
                    putExtra(PhotoViewerActivity.EXTRA_INDEX, index)
                })
                overridePendingTransition(R.anim.gallery_zoom_in, 0)
            }
            "apk" -> {
                if (file.viewUrl.startsWith("content://") || file.viewUrl.startsWith("file://")) openLocalContentExternally(file)
                else downloadFileNatively(file)
            }
            else -> {
                if (file.viewUrl.startsWith("content://") || file.viewUrl.startsWith("file://")) openLocalContentExternally(file)
                else downloadFileNatively(file)
            }
        }
    }

    private fun removeDeletedFilesFromLists(deleted: List<MediaFile>) {
        val urls = deleted.map { it.viewUrl }.toSet()
        localMediaFiles.removeAll { it.viewUrl in urls }
        localMediaStoreFiles.removeAll { it.viewUrl in urls }
        hostSafFiles.removeAll { it.viewUrl in urls }
        guestSafFiles.removeAll { it.viewUrl in urls }
        allFiles.removeAll { it.viewUrl in urls }
        if (::adapter.isInitialized) {
            if (adapter.isSelectionMode) adapter.exitSelectionMode()
        }
        applyFilter()
    }

    private fun deleteLocalFiles(files: List<MediaFile>) {
        if (currentFilter == "private" || files.all { it.category == "Private" }) {
            var deleted = 0
            files.forEach { file ->
                if (com.homehub.app.feature.privatefolder.PrivateFolderManager.deletePrivateFile(file.viewUrl)) {
                    deleted++
                }
            }
            applyFilter(animate = false)
            Toast.makeText(this, "Deleted $deleted private item(s)", Toast.LENGTH_SHORT).show()
            return
        }
        if (activeAppMode == AppMode.GUEST && currentFilter == "files") {
            val wsRoot = getWorkspaceRoot()
            var deleted = 0
            files.forEach { item ->
                val target = when {
                    item.viewUrl.startsWith("workspace://") -> java.io.File(item.viewUrl.removePrefix("workspace://"))
                    item.viewUrl.startsWith("file://") -> runCatching { Uri.parse(item.viewUrl).path?.let { java.io.File(it) } }.getOrNull()
                    else -> null
                }
                if (target != null && target.exists() && runCatching { target.canonicalPath.startsWith(wsRoot.canonicalPath) }.getOrDefault(false)) {
                    val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
                    if (ok) deleted++
                }
            }
            if (deleted > 0) {
                loadWorkspaceFilesAsync()
                Toast.makeText(this, "Deleted $deleted item(s)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Could not delete selected item(s)", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val uris = files.mapNotNull { runCatching { Uri.parse(it.viewUrl) }.getOrNull() }
        if (uris.isEmpty()) return
        val res = com.homehub.app.feature.guest.GuestMediaRepository.deleteLocalUris(this, uris)
        if (res.pendingIntent != null) {
            pendingDeleteFiles = files
            val req = androidx.activity.result.IntentSenderRequest.Builder(res.pendingIntent.intentSender).build()
            deleteRequestLauncher.launch(req)
        } else if (res.deletedImmediately > 0) {
            removeDeletedFilesFromLists(files)
            Toast.makeText(this, "Deleted ${res.deletedImmediately} item(s)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Could not delete selected file(s)", Toast.LENGTH_SHORT).show()
        }
    }

    /** Long press: VLC / Download / Select Multiple */
    private fun showLongPressOptions(file: MediaFile) {
        if (file.kind == "folder") return
        if (file.viewUrl.startsWith("content://") || file.viewUrl.startsWith("file://")) {
            val options = mutableListOf("Select Multiple")
            if (file.kind.lowercase() in listOf("video", "audio", "image")) {
                options.add("Open in Inbuilt Viewer")
            }
            if (activeAppMode == AppMode.HOST && file.kind.equals("video", ignoreCase = true)) {
                options.add("Download Video")
            }
            options.add("Open with External App")
            options.add("Delete from Phone")
            IosDialogHelper.showList(
                context = this,
                title = file.name,
                items = options.toTypedArray()
            ) { which ->
                when (options[which]) {
                    "Select Multiple" -> adapter.enterSelectionMode(file)
                    "Open in Inbuilt Viewer" -> handleFileClick(file)
                    "Download Video" -> saveLocalVideoToDownloads(file)
                    "Open with External App" -> openLocalContentExternally(file)
                    "Delete from Phone" -> {
                        IosDialogHelper.show(
                            context = this,
                            title = "Delete File",
                            message = "Permanently delete ${file.name} from phone storage?",
                            positiveText = "Delete",
                            negativeText = "Cancel",
                            isDestructive = true,
                            onPositive = { deleteLocalFiles(listOf(file)) }
                        )
                    }
                }
            }
            return
        }
        val fullUrl = resolvePlayableUrl(file.viewUrl)
        val isPlayable = file.kind.lowercase() in listOf("video", "audio")
        val isVideo = file.kind.equals("video", ignoreCase = true)

        val allowDownload = PhoneServerService.isRunning || !ClientSessionManager.isConnected || ClientSessionManager.canDownload
        val allowDelete = !PhoneServerService.isRunning && ClientSessionManager.isConnected && ClientSessionManager.canDelete
        val optionList = mutableListOf("Select Multiple")
        if (isPlayable) optionList.add("Play in VLC Player")
        val downloadLabel = if (isVideo) {
            if (allowDownload) "Download Video" else "Download Video (Restricted)"
        } else {
            if (allowDownload) "Download to Phone" else "Download to Phone (Restricted)"
        }
        optionList.add(downloadLabel)
        if (allowDelete) optionList.add("Delete from Host")

        IosDialogHelper.showList(
            context = this,
            title = file.name,
            items = optionList.toTypedArray()
        ) { which ->
            when (optionList[which]) {
                "Select Multiple" -> adapter.enterSelectionMode(file)
                "Play in VLC Player" -> launchInVlc(fullUrl, file.name)
                "Download Video", "Download to Phone" -> downloadFileNatively(file)
                "Download Video (Restricted)", "Download to Phone (Restricted)" -> showDownloadDeniedPopup()
                "Delete from Host" -> deleteRemoteFile(file)
            }
        }
    }

    private fun saveLocalVideoToDownloads(file: MediaFile) {
        if (!hasEnoughStorage(file.sizeBytes)) {
            Toast.makeText(this, "Low storage! (${formatBytes(file.sizeBytes)} free space required)", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Saving ${file.name} to Downloads/GuturGu/...", Toast.LENGTH_SHORT).show()
        localScanExecutor.execute {
            val srcUri = Uri.parse(file.viewUrl)
            val savedOk = runCatching {
                contentResolver.openInputStream(srcUri)?.use { input ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, file.name)
                            put(android.provider.MediaStore.Downloads.MIME_TYPE, "video/mp4")
                            put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/GuturGu")
                        }
                        val destUri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: return@runCatching false
                        contentResolver.openOutputStream(destUri)?.use { output -> input.copyTo(output) }
                            ?: return@runCatching false
                        true
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "GuturGu")
                        if (!dir.exists()) dir.mkdirs()
                        File(dir, file.name).outputStream().use { output -> input.copyTo(output) }
                        true
                    }
                } ?: false
            }.getOrDefault(false)
            runOnUiThread {
                if (savedOk) {
                    TransferLogStore.record(
                        this,
                        TransferEvent(
                            type = "DOWNLOAD",
                            fileName = file.name,
                            clientIp = "Local",
                            timestamp = System.currentTimeMillis(),
                            fileSize = file.sizeBytes
                        )
                    )
                    Toast.makeText(this, "Saved to Downloads/GuturGu/${file.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Could not save video to Downloads", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showDownloadDeniedPopup() {
        IosDialogHelper.show(
            context = this,
            title = "🔒 Permission Denied",
            message = "The Host has set this folder to Read-Only. You can view and stream files, but downloading is restricted.",
            positiveText = "OK"
        )
    }

    private fun showUploadDeniedPopup() {
        IosDialogHelper.show(
            context = this,
            title = "🚫 Upload Disabled",
            message = "You do not have write access to this server. Please contact the Host to enable upload permissions.",
            positiveText = "OK"
        )
    }

    private fun deleteRemoteFile(file: MediaFile) {
        val url = ServerConfig.getFullUrl(this, "/api/delete")
        val body = RequestBody.create(
            "application/json; charset=utf-8".toMediaTypeOrNull(),
            JSONObject().apply { put("name", file.name) }.toString()
        )
        val req = Request.Builder().url(url).post(body).build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { Toast.makeText(this@MainActivity, "Delete failed", Toast.LENGTH_SHORT).show() }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val errBody = if (!res.isSuccessful) res.body?.string().orEmpty() else ""
                    mainHandler.post {
                        if (res.isSuccessful) {
                            Toast.makeText(this@MainActivity, "Deleted ${file.name}", Toast.LENGTH_SHORT).show()
                            loadFilesFromServer()
                        } else {
                            val msg = try {
                                JSONObject(errBody).optString("message", "")
                            } catch (_: Exception) { "" }.ifBlank {
                                "Permission denied (${res.code})."
                            }
                            IosDialogHelper.show(
                                context = this@MainActivity,
                                title = "🔒 Permission Denied",
                                message = msg,
                                positiveText = "OK"
                            )
                        }
                    }
                }
            }
        })
    }

    private fun hasEnoughStorage(requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        return try {
            val stat = android.os.StatFs(Environment.getExternalStorageDirectory().path)
            val avail = stat.availableBytes
            avail > requiredBytes + (25L * 1024L * 1024L)
        } catch (_: Exception) {
            true
        }
    }

    private fun downloadSelectedClientFiles(files: List<MediaFile>) {
        if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canDownload) {
            showDownloadDeniedPopup()
            return
        }
        val downloadable = files.filter { it.kind != "folder" && it.downloadUrl.isNotBlank() }
        if (downloadable.isEmpty()) {
            Toast.makeText(this, "Select files to download", Toast.LENGTH_SHORT).show()
            return
        }
        adapter.exitSelectionMode()
        downloadable.forEach { file ->
            downloadFileNatively(file)
        }
    }

    /** High-Speed In-App Download via Foreground DownloadService */
    private fun downloadFileNatively(file: MediaFile) {
        if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canDownload) {
            showDownloadDeniedPopup()
            return
        }
        if (!hasEnoughStorage(file.sizeBytes)) {
            Toast.makeText(this, "Low storage! (${formatBytes(file.sizeBytes)} free space required)", Toast.LENGTH_LONG).show()
            return
        }
        val dlUrl = ServerConfig.getFullUrl(this, file.downloadUrl)
        try {
            val intent = Intent(this, DownloadService::class.java).apply {
                action = DownloadService.ACTION_START
                putExtra(DownloadService.EXTRA_ID, "download-${System.currentTimeMillis()}")
                putExtra(DownloadService.EXTRA_NAME, file.name)
                putExtra(DownloadService.EXTRA_URL, dlUrl)
                putExtra(DownloadService.EXTRA_TOTAL_BYTES, file.sizeBytes)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            Toast.makeText(this, "Downloading ${file.name}...", Toast.LENGTH_SHORT).show()
            showTransfersScreen()
        } catch (e: Exception) {
            Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun downloadSelectedAsZip(files: List<MediaFile>) {
        if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canDownload) {
            showDownloadDeniedPopup()
            return
        }
        val totalBytes = files.sumOf { it.sizeBytes }
        if (!hasEnoughStorage(totalBytes)) {
            Toast.makeText(this, "Low storage! (${formatBytes(totalBytes)} required)", Toast.LENGTH_LONG).show()
            return
        }
        adapter.exitSelectionMode()
        Toast.makeText(this, "📦 Creating ZIP of ${files.size} files...", Toast.LENGTH_SHORT).show()

        localScanExecutor.execute {
            val zipName = "GuturGu_${System.currentTimeMillis()}.zip"
            val tempZip = File(cacheDir, zipName)
            try {
                java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(tempZip))).use { zos ->
                    val buf = ByteArray(64 * 1024)
                    files.forEach { f ->
                        val url = ServerConfig.getFullUrl(this@MainActivity, f.downloadUrl.ifBlank { f.viewUrl })
                        val req = Request.Builder().url(url).build()
                        httpClient.newCall(req).execute().use { res ->
                            if (res.isSuccessful) {
                                res.body?.byteStream()?.use { input ->
                                    zos.putNextEntry(java.util.zip.ZipEntry(f.name))
                                    while (true) {
                                        val read = input.read(buf)
                                        if (read < 0) break
                                        zos.write(buf, 0, read)
                                    }
                                    zos.closeEntry()
                                }
                            }
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, zipName)
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/zip")
                        put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Gutur Gu")
                    }
                    val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            tempZip.inputStream().use { it.copyTo(out) }
                        }
                    }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Gutur Gu").apply { mkdirs() }
                    tempZip.copyTo(File(dir, zipName), overwrite = true)
                }
                tempZip.delete()
                mainHandler.post {
                    Toast.makeText(this@MainActivity, "✅ ZIP saved to Downloads/Gutur Gu/$zipName", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                tempZip.delete()
                mainHandler.post {
                    Toast.makeText(this@MainActivity, "ZIP failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Start a persistent foreground upload so Android can keep it alive off screen. */
    private fun uploadFileToServer(uri: Uri) {
        if (!PhoneServerService.isRunning && ClientSessionManager.isConnected && !ClientSessionManager.canUpload) {
            showUploadDeniedPopup()
            return
        }
        showTransfersScreen()
        val id = "upload-${UUID.randomUUID()}"
        var name = "Selected file"
        var size = -1L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameColumn >= 0) name = cursor.getString(nameColumn) ?: name
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn).coerceAtLeast(0L)
            }
        }
        val startedAt = System.currentTimeMillis()
        saveTransfer(TransferEntry(id, name, "upload", "Queued", 0L, size, startedAt, url = uri.toString()))
        val serviceIntent = Intent(this, UploadService::class.java).apply {
            data = uri
            putExtra(UploadService.EXTRA_ID, id)
            putExtra(UploadService.EXTRA_NAME, name)
            putExtra(UploadService.EXTRA_SIZE, size)
            putExtra(UploadService.EXTRA_STARTED, startedAt)
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        } catch (e: Exception) {
            saveTransfer(TransferEntry(id, name, "upload", "Failed: ${e.localizedMessage ?: "Could not start upload"}", 0L, size, startedAt, url = uri.toString()))
        }
        mainHandler.removeCallbacks(downloadMonitor)
        mainHandler.post(downloadMonitor)
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(java.util.Locale.getDefault(), "%.1f %s", value, units[unit])
    }

    private fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

    private fun formatEta(seconds: Long): String {
        if (seconds < 0) return "…"
        val minutes = seconds / 60
        return if (minutes > 0) "${minutes}m ${seconds % 60}s" else "${seconds}s"
    }

    private fun launchInVlc(videoUrl: String, title: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(videoUrl), "video/*")
                setPackage("org.videolan.vlc")
                putExtra("title", title)
            })
        } catch (e: Exception) {
            try {
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(videoUrl), "video/*")
                    }, "Play with"
                ))
            } catch (ex: Exception) {
                Toast.makeText(this, "VLC app not found", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sendSessionPing() {
        val url = ServerConfig.getFullUrl(this, "/api/session/ping")
        val body = RequestBody.create("application/json".toMediaTypeOrNull(), "{}")
        val req = Request.Builder().url(url).post(body).build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Silent — PC server or offline
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (res.code == 401 || res.code == 503) {
                        if (!PhoneServerService.isRunning && ClientSessionManager.isConnected) {
                            mainHandler.post { handleClientSessionInvalidated(res.code) }
                        }
                        return
                    }
                    if (!res.isSuccessful) return
                    val bodyStr = res.body?.string() ?: return
                    try {
                        val json = JSONObject(bodyStr)
                        val mode = json.optString("mode", "indefinite")
                        val remaining = json.optString("remainingFormatted", "∞")
                        val perms = json.optJSONObject("permissions")
                        val newView = perms?.optBoolean("canView", ClientSessionManager.canView) ?: ClientSessionManager.canView
                        val newStream = perms?.optBoolean("canStream", ClientSessionManager.canStream) ?: ClientSessionManager.canStream
                        val newDownload = perms?.optBoolean("canDownload", ClientSessionManager.canDownload) ?: ClientSessionManager.canDownload
                        val newUpload = perms?.optBoolean("canUpload", ClientSessionManager.canUpload) ?: ClientSessionManager.canUpload
                        val newDelete = perms?.optBoolean("canDelete", ClientSessionManager.canDelete) ?: ClientSessionManager.canDelete
                        val viewChanged = newView != ClientSessionManager.canView
                        val permsChanged = perms != null && (
                            viewChanged ||
                            newStream != ClientSessionManager.canStream ||
                            newDownload != ClientSessionManager.canDownload ||
                            newUpload != ClientSessionManager.canUpload ||
                            newDelete != ClientSessionManager.canDelete
                        )
                        if (permsChanged) {
                            ClientSessionManager.savePermissions(
                                this@MainActivity,
                                view = newView,
                                stream = newStream,
                                download = newDownload,
                                upload = newUpload,
                                delete = newDelete
                            )
                        }
                        mainHandler.post {
                            lastSessionMode = mode
                            lastSessionRemaining = remaining
                            val addr = ServerConfig.getServerAddress(this@MainActivity)
                            val showClientChip = !PhoneServerService.isRunning &&
                                    mode != "indefinite" && remaining != "∞" && remaining.isNotBlank()
                            if (showClientChip) {
                                clientTimerChip.visibility = View.VISIBLE
                                clientTimerText.text = "⏱ $remaining"
                            } else {
                                clientTimerChip.visibility = View.GONE
                            }
                            updateTopStatusPill(
                        connected = true,
                        label = if (PhoneServerService.isRunning) "Hosting" else "Connected"
                    )
                            if (permsChanged && !PhoneServerService.isRunning) {
                                if (::btnUploadFab.isInitialized) btnUploadFab.alpha = if (newUpload) 1.0f else 0.5f
                                if (::btnDownloadZip.isInitialized) btnDownloadZip.alpha = if (newDownload) 1.0f else 0.5f
                                if (::adapter.isInitialized) adapter.notifyDataSetChanged()
                                if (viewChanged) loadFilesFromServer()
                            }
                        }
                    } catch (_: Exception) { }
                }
            }
        })
    }

    private fun handleClientSessionInvalidated(httpCode: Int) {
        if (isFinishing || isDestroyed) return
        mainHandler.removeCallbacks(sessionPingRunnable)
        stopService(Intent(this, ClientKeepAliveService::class.java))
        ClientSessionManager.clear(this)
        val msg = if (httpCode == 401) {
            "Host started a new session (PIN changed). Please reconnect."
        } else {
            "Host ended the session."
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        startActivity(Intent(this, ClientActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    private fun requestSessionExtension() {
        val url = ServerConfig.getFullUrl(this, "/api/session/extend-request")
        val body = RequestBody.create("application/json".toMediaTypeOrNull(), "{}")
        val req = Request.Builder().url(url).post(body).build()
        httpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post {
                    Toast.makeText(this@MainActivity, "Extension request failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val bodyStr = res.body?.string() ?: ""
                    val msg = try {
                        JSONObject(bodyStr).optString("message", "")
                    } catch (_: Exception) { "" }
                    mainHandler.post {
                        if (res.isSuccessful) {
                            Toast.makeText(this@MainActivity, "✅ ${msg.ifBlank { "Extension request host ko bhej di gayi hai!" }}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this@MainActivity, "⏳ ${msg.ifBlank { "Please wait before requesting again." }}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        })
    }

    private fun startQrScanner() {
        val options = com.journeyapps.barcodescanner.ScanOptions().apply {
            setPrompt("Scan the Gutur Gu Server QR code")
            setBeepEnabled(true)
            setOrientationLocked(false)
            setBarcodeImageEnabled(false)
        }
        qrScanLauncher.launch(options)
    }

    private fun handleServerDisconnected() {
        if (isFinishing || isDestroyed) return
        activeFilesCall?.cancel()
        reconnectAttempts = 0
        if (::reconnectBanner.isInitialized) reconnectBanner.visibility = View.GONE
        if (::clientTimerChip.isInitialized) clientTimerChip.visibility = View.GONE
        showShimmerLoading(false)
        allFiles.clear()
        if (::adapter.isInitialized) adapter.updateList(emptyList())
        updateTopStatusPill(connected = false, label = "Offline")
        findViewById<TextView>(R.id.tvClientDisconnectedTitle)?.text = "Server Offline"
        findViewById<TextView>(R.id.tvClientDisconnectedSubtitle)?.text =
            "Server went offline. Shared files are no longer available."
        applyFilter()

        if (isEmergencyDialogShowing || !isActivityForeground) return
        isEmergencyDialogShowing = true
        IosDialogHelper.show(
            context = this,
            title = "Emergency: Server Disconnected",
            message = "The Host server has gone offline. Shared files are no longer available.\n\nWhat would you like to do?",
            positiveText = "Switch to Guest Mode",
            negativeText = "Wait for Server",
            isDestructive = true,
            cancelable = false,
            onPositive = {
                isEmergencyDialogShowing = false
                ClientSessionManager.disconnectedDueToOffline = false
                ServerInvitationWatcher.resetDismissed()
                switchToGuestMode()
            },
            onNegative = {
                isEmergencyDialogShowing = false
                ClientSessionManager.disconnectedDueToOffline = false
                startActivity(Intent(this, ClientActivity::class.java).apply {
                    putExtra("WAIT_FOR_SERVER", true)
                })
            }
        )
    }

    private fun startInvitationWatcherIfNeeded() {
        if (DeviceUtils.isTv(this) || !isActivityForeground || activeAppMode == AppMode.HOST || PhoneServerService.isRunning || ClientSessionManager.isConnected) {
            ServerInvitationWatcher.stop()
            return
        }
        ServerInvitationWatcher.start(
            canShow = {
                isActivityForeground &&
                    !isFinishing &&
                    !isDestroyed &&
                    activeAppMode != AppMode.HOST &&
                    !PhoneServerService.isRunning &&
                    !ClientSessionManager.isConnected &&
                    invitationDialog?.isShowing != true
            },
            onServerFound = { server ->
                showServerInvitationDialog(server)
            }
        )
    }

    private fun showServerInvitationDialog(server: ServerInvitationWatcher.DiscoveredServer) {
        if (!isActivityForeground || isFinishing || isDestroyed) return
        if (activeAppMode == AppMode.HOST || PhoneServerService.isRunning || ClientSessionManager.isConnected) return
        if (invitationDialog?.isShowing == true) return

        val dialog = ServerInvitationDialogHelper.show(
            activity = this,
            server = server,
            onConnectWithPin = { pin, onSuccess, onError ->
                connectToHostWithPin(
                    ip = server.ip,
                    port = server.port,
                    pin = pin,
                    onSuccess = {
                        ServerInvitationWatcher.clearActivePrompt()
                        onSuccess()
                        Toast.makeText(this, "Connected to ${server.name}", Toast.LENGTH_SHORT).show()
                    },
                    onError = onError
                )
            },
            onScanQr = { startQrScanner() },
            onDismissed = { ServerInvitationWatcher.markDismissed(server.ip) }
        ) ?: return

        dialog.setOnDismissListener {
            if (invitationDialog === dialog) invitationDialog = null
        }
        invitationDialog = dialog
    }

    private fun connectToHostWithPin(
        ip: String,
        port: Int,
        pin: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        mainScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                ClientSessionManager.bindProcessToWifiIfNeeded(this@MainActivity)
                @Suppress("DEPRECATION")
                val emptyBody = okhttp3.RequestBody.create("application/json; charset=utf-8".toMediaTypeOrNull(), "{}")
                val req = okhttp3.Request.Builder()
                    .url("http://$ip:$port/api/session/verify")
                    .addHeader("X-Session-Pin", pin)
                    .post(emptyBody)
                    .build()
                ClientSessionManager.httpClient.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val body = resp.body?.string().orEmpty()
                    if (code == 200) {
                        val json = try { org.json.JSONObject(body) } catch (_: Exception) { org.json.JSONObject() }
                        val perms = json.optJSONObject("permissions")
                        val canView = perms?.optBoolean("canView", true) ?: true
                        val canStream = perms?.optBoolean("canStream", canView) ?: canView
                        val canDownload = perms?.optBoolean("canDownload", true) ?: true
                        val canUpload = perms?.optBoolean("canUpload", true) ?: true
                        val canDelete = perms?.optBoolean("canDelete", false) ?: false
                        val serverName = json.optString("serverName", "Host ($ip)")

                        ClientSessionManager.saveConnection(this@MainActivity, ip, port, pin, serverName)
                        ClientSessionManager.savePermissions(
                            this@MainActivity,
                            canView,
                            canStream,
                            canDownload,
                            canUpload,
                            canDelete
                        )
                        ClientSessionManager.sessionMode = json.optString("mode", "indefinite")
                        val addr = "$ip:$port"
                        val profileId = "client-$ip"
                        val profile = ServerProfile(
                            id = profileId,
                            name = serverName,
                            address = addr,
                            isPhoneServer = false
                        )
                        ServerConfig.saveProfile(this@MainActivity, profile)
                        ServerConfig.setActiveProfile(this@MainActivity, profileId)

                        val svcIntent = Intent(this@MainActivity, ClientKeepAliveService::class.java).apply {
                            action = ClientKeepAliveService.ACTION_START
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(svcIntent)
                        } else {
                            startService(svcIntent)
                        }

                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            ClientSessionManager.disconnectedDueToOffline = false
                            ModeManager.setMode(this@MainActivity, AppMode.CLIENT)
                            appMode = "client"
                            activeAppMode = AppMode.CLIENT
                            intent.putExtra("mode", "client")
                            intent.putExtra("EXTRA_SHOW_MODE_ANIM", true)
                            ServerInvitationWatcher.stop()
                            onSuccess()
                            recreate()
                        }
                        return@launch
                    }
                    val errMsg = when (code) {
                        401, 403 -> "Invalid PIN. Please check Host screen or scan QR."
                        503 -> "Host server is offline."
                        else -> "Connection failed (HTTP $code)."
                    }
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onError(errMsg)
                    }
                }
            } catch (_: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onError("Could not reach server ($ip:$port). Check Wi-Fi / Hotspot.")
                }
            }
        }
    }

    private fun handleScannedServerQr(rawText: String) {
        val clean = rawText.trim()
        if (clean.startsWith("guturgu://connect")) {
            val uri = Uri.parse(clean)
            val ip = uri.getQueryParameter("ip").orEmpty()
            val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 8080
            val pin = uri.getQueryParameter("pin").orEmpty().trim().uppercase()
            if (ip.isNotBlank() && pin.length == 4) {
                Toast.makeText(this, "Connecting to $ip...", Toast.LENGTH_SHORT).show()
                connectToHostWithPin(
                    ip = ip,
                    port = port,
                    pin = pin,
                    onSuccess = {
                        Toast.makeText(this, "QR Scanned! Connected to $ip:$port", Toast.LENGTH_SHORT).show()
                    },
                    onError = { err ->
                        Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                    }
                )
                return
            }
        }
        val address = when {
            clean.startsWith("guturgu://connect") -> {
                val uri = Uri.parse(clean)
                val ip = uri.getQueryParameter("ip").orEmpty()
                val port = uri.getQueryParameter("port") ?: "8080"
                if (ip.isNotBlank()) "$ip:$port" else ""
            }
            clean.startsWith("http://") -> clean.removePrefix("http://").trimEnd('/').substringBefore('/')
            clean.startsWith("https://") -> clean.removePrefix("https://").trimEnd('/').substringBefore('/')
            else -> clean.substringBefore('/')
        }

        if (address.isBlank()) {
            Toast.makeText(this, "Invalid QR code", Toast.LENGTH_SHORT).show()
            return
        }

        val formattedAddr = if (address.contains(":")) address else "$address:8080"
        val hostPart = formattedAddr.substringBeforeLast(":")
        val portPart = formattedAddr.substringAfterLast(":", "").toIntOrNull()
        if (hostPart.isBlank() || hostPart.any { it.isWhitespace() } || !hostPart.matches(Regex("[A-Za-z0-9.\\-]+")) || portPart == null || portPart !in 1..65535) {
            Toast.makeText(this, "Invalid QR server address", Toast.LENGTH_SHORT).show()
            return
        }
        val profileId = "scanned-${System.currentTimeMillis()}"
        val newProfile = ServerProfile(
            id = profileId,
            name = "Scanned Server ($formattedAddr)",
            address = formattedAddr,
            isPhoneServer = false
        )
        ServerConfig.saveProfile(this, newProfile)
        ServerConfig.setActiveProfile(this, profileId)
        Toast.makeText(this, "QR Scanned! Connected to $formattedAddr", Toast.LENGTH_SHORT).show()
        loadFilesFromServer()
    }

    private fun showServerQrPicker(netAddresses: List<PhoneHttpServer.Companion.NetworkAddress>, currentIp: String) {
        if (netAddresses.isEmpty()) {
            showServerQrDialog("http://$currentIp", "Phone Server")
            return
        }
        if (netAddresses.size == 1) {
            val a = netAddresses[0]
            showServerQrDialog("http://${a.ip}:8080", a.label)
            return
        }

        val labels = netAddresses.map { "${it.label} (http://${it.ip}:8080)" }.toTypedArray()
        IosDialogHelper.showList(
            context = this,
            title = "Select Server Address",
            items = labels
        ) { which ->
            val a = netAddresses[which]
            showServerQrDialog("http://${a.ip}:8080", a.label)
        }
    }

    private fun showServerQrDialog(url: String, label: String) {
        val sizePx = (260 * resources.displayMetrics.density).toInt()
        val qrBitmap = QrHelper.generateQrBitmap(url, sizePx)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val imageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            if (qrBitmap != null) setImageBitmap(qrBitmap)
            setBackgroundColor(Color.WHITE)
            val p = (12 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }

        val caption = TextView(this).apply {
            text = "$label\n$url\n\nScan using another device's Gutur Gu app or any camera / Google Lens."
            textSize = 14f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (14 * resources.displayMetrics.density).toInt(), 0, 0)
        }

        layout.addView(imageView)
        layout.addView(caption)

        AlertDialog.Builder(this)
            .setTitle("📷 Server Connect QR Code")
            .setView(layout)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showPhoneServerConfigDialog() {
        val phoneProfile = ServerConfig.getPhoneServerProfile(this)
        val isRunning = PhoneServerService.isRunning
        val currentFolder = phoneProfile.storageName ?: "Not selected"
        val netAddresses = PhoneHttpServer.getAllNetworkAddresses()
        val defaultIp = PhoneHttpServer.getLocalIpAddress()
        val currentIp = if (isRunning) PhoneServerService.serverAddress else "$defaultIp:8080"
        val fullUrl = "http://$currentIp"

        val view = layoutInflater.inflate(R.layout.bottom_sheet_server_config, null)
        val dialog = android.app.Dialog(this).apply {
            setContentView(view)
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }

        val tvStatus = view.findViewById<TextView>(R.id.tvSheetServerStatus)
        val switchToggle = view.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switchServerToggle)
        val tvServerHint = view.findViewById<TextView>(R.id.tvServerHint)
        val cardConnectionDetails = view.findViewById<LinearLayout>(R.id.cardConnectionDetails)
        val tvUrl = view.findViewById<TextView>(R.id.tvSheetServerUrl)
        val btnCopyIp = view.findViewById<android.widget.ImageButton>(R.id.btnSheetCopyIp)
        val btnShowQr = view.findViewById<Button>(R.id.btnSheetShowQr)
        val tvFolder = view.findViewById<TextView>(R.id.tvSheetFolderName)
        val btnChangeFolder = view.findViewById<Button>(R.id.btnSheetChangeFolder)

        fun refreshProfileSummary() {
            val db = ProfileDatabase(this)
            val saved = db.getHostProfiles().firstOrNull()
            val profName = if (isRunning) SessionManager.activeProfileName else (saved?.profileName ?: "Quick Share")
            val fName = ServerConfig.getPhoneServerProfile(this).storageName ?: saved?.folders?.firstOrNull()?.name ?: "No folder"
            val summary = if (isRunning) SessionManager.getSummaryText() else (saved?.summaryText() ?: "1 Folder • Read Only")
            tvFolder.text = "Profile: $profName • $fName\n$summary"
        }

        tvStatus.text = if (isRunning) "Running" else "Stopped"
        tvStatus.setTextColor(androidx.core.content.ContextCompat.getColor(
            this, if (isRunning) R.color.status_green else R.color.text_muted
        ))
        switchToggle.isChecked = isRunning
        tvUrl.text = fullUrl
        refreshProfileSummary()

        if (isRunning) {
            cardConnectionDetails.alpha = 0f
            cardConnectionDetails.visibility = View.VISIBLE
            cardConnectionDetails.animate().alpha(1f).setDuration(200).start()
            tvServerHint.visibility = View.GONE
        } else {
            cardConnectionDetails.visibility = View.GONE
            tvServerHint.visibility = View.VISIBLE
        }

        btnCopyIp.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Server URL", fullUrl))
            Toast.makeText(this, "Copied: $fullUrl", Toast.LENGTH_SHORT).show()
        }

        btnShowQr.setOnClickListener {
            dialog.dismiss()
            showServerQrPicker(netAddresses, currentIp)
        }

        btnChangeFolder.setOnClickListener {
            showUnifiedEditProfileSheet {
                refreshProfileSummary()
            }
        }

        switchToggle.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                if (phoneProfile.storageUri.isNullOrBlank()) {
                    switchToggle.isChecked = false
                    dialog.dismiss()
                    IosDialogHelper.show(
                        context = this,
                        title = "Folder Required",
                        message = "Please choose a shared folder first. Only files in this folder will be visible.",
                        positiveText = "Choose Folder",
                        negativeText = "Cancel",
                        iconRes = R.drawable.ic_apple_folder,
                        onPositive = { pickFolderLauncher.launch(null) }
                    )
                } else {
                    dialog.dismiss()
                    showSessionModePicker(phoneProfile.storageUri!!, currentIp)
                }
            } else {
                dialog.dismiss()
                val intent = Intent(this, PhoneServerService::class.java).apply {
                    action = PhoneServerService.ACTION_STOP
                }
                startService(intent)
                Toast.makeText(this, "Phone Server stopped", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
    }

    private fun showUnifiedEditProfileSheet(onSaved: (() -> Unit)? = null) {
        val db = ProfileDatabase(this)
        val existing = db.getHostProfiles().firstOrNull()
        val phoneProfile = ServerConfig.getPhoneServerProfile(this)

        val view = layoutInflater.inflate(R.layout.bottom_sheet_edit_profile, null)
        val dialog = android.app.Dialog(this).apply {
            setContentView(view)
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }

        val etName = view.findViewById<EditText>(R.id.etEditProfileName)
        val tvFolderPath = view.findViewById<TextView>(R.id.tvEditProfileFolderPath)
        val btnSelectFolder = view.findViewById<Button>(R.id.btnEditProfileSelectFolder)
        val cbRead = view.findViewById<android.widget.CheckBox>(R.id.cbUnifiedRead)
        val cbDownload = view.findViewById<android.widget.CheckBox>(R.id.cbUnifiedDownload)
        val cbWrite = view.findViewById<android.widget.CheckBox>(R.id.cbUnifiedWrite)
        val cbDelete = view.findViewById<android.widget.CheckBox>(R.id.cbUnifiedDelete)
        val tvDeleteWarn = view.findViewById<TextView>(R.id.tvUnifiedDeleteWarn)
        val btnSave = view.findViewById<Button>(R.id.btnUnifiedSaveProfile)

        etName.setText(existing?.profileName ?: SessionManager.activeProfileName)
        val currentFolderName = phoneProfile.storageName ?: existing?.folders?.firstOrNull()?.name ?: "Not selected"
        tvFolderPath.text = currentFolderName
        cbRead.isChecked = if (PhoneServerService.isRunning) SessionManager.canRead else (existing?.canRead ?: true)
        cbDownload.isChecked = if (PhoneServerService.isRunning) SessionManager.canDownload else (existing?.canDownload ?: false)
        cbWrite.isChecked = if (PhoneServerService.isRunning) SessionManager.canWrite else (existing?.canWrite ?: true)
        cbDelete.isChecked = if (PhoneServerService.isRunning) SessionManager.canDelete else (existing?.canDelete ?: false)
        tvDeleteWarn.visibility = if (cbDelete.isChecked) View.VISIBLE else View.GONE

        cbDelete.setOnCheckedChangeListener { _, checked ->
            tvDeleteWarn.visibility = if (checked) View.VISIBLE else View.GONE
        }

        btnSelectFolder.setOnClickListener {
            dialog.dismiss()
            pickFolderLauncher.launch(null)
        }

        btnSave.setOnClickListener {
            val name = etName.text.toString().trim().ifBlank { "Home Server" }
            val latestPhone = ServerConfig.getPhoneServerProfile(this)
            val uriStr = latestPhone.storageUri ?: existing?.folders?.firstOrNull()?.uri.orEmpty()
            val fName = latestPhone.storageName ?: existing?.folders?.firstOrNull()?.name ?: "Shared Folder"
            val folders = if (uriStr.isNotBlank()) {
                listOf(FolderPermission(uriStr, fName, cbRead.isChecked, cbDownload.isChecked, cbWrite.isChecked, cbDelete.isChecked))
            } else {
                emptyList()
            }
            val savedId = db.saveHostProfile(
                HostProfile(
                    id = existing?.id ?: 0L,
                    profileName = name,
                    folders = folders,
                    pin = existing?.pin.orEmpty(),
                    canRead = cbRead.isChecked,
                    canDownload = cbDownload.isChecked,
                    canWrite = cbWrite.isChecked,
                    canDelete = cbDelete.isChecked
                )
            )
            if (PhoneServerService.isRunning) {
                SessionManager.updateProfileState(
                    profileId = savedId,
                    profileName = name,
                    folders = if (folders.isNotEmpty()) folders else SessionManager.activeFolders,
                    read = cbRead.isChecked,
                    download = cbDownload.isChecked,
                    write = cbWrite.isChecked,
                    delete = cbDelete.isChecked
                )
                refreshActiveSessionChips()
                loadFilesFromServer()
            }
            dialog.dismiss()
            onSaved?.invoke()
            Toast.makeText(this, "Profile saved", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun setSessionCardCollapsed(collapsed: Boolean) {
        if (!::sessionCard.isInitialized || !::sessionMiniBar.isInitialized || !::sessionExpandedContent.isInitialized) return
        if (isSessionCardCollapsed == collapsed) return
        isSessionCardCollapsed = collapsed
        val parentGroup = sessionCard.parent as? android.view.ViewGroup
        if (parentGroup != null) {
            android.transition.TransitionManager.beginDelayedTransition(
                parentGroup,
                android.transition.AutoTransition().apply { duration = 180L }
            )
        }
        sessionMiniBar.visibility = if (collapsed) View.VISIBLE else View.GONE
        sessionExpandedContent.visibility = if (collapsed) View.GONE else View.VISIBLE
    }

    private fun showConnectedDevicesDialog() {
        val devices = SessionManager.getConnectedDevices()
        if (devices.isEmpty()) {
            IosDialogHelper.show(
                context = this,
                title = "Connected Devices",
                message = "No devices are currently connected.",
                positiveText = "OK",
                iconRes = R.drawable.ic_apple_server
            )
            return
        }
        val labels = devices.map { "Kick $it" }.toTypedArray()
        IosDialogHelper.showList(
            context = this,
            title = "Connected Devices (${devices.size})",
            items = labels
        ) { which ->
            val ip = devices[which]
            IosDialogHelper.show(
                context = this,
                title = "Disconnect Device?",
                message = "Block $ip from accessing your shared folder during this session?",
                positiveText = "Kick",
                negativeText = "Cancel",
                isDestructive = true,
                onPositive = {
                    SessionManager.kickDevice(ip)
                    Toast.makeText(this, "Disconnected $ip", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun showTransferLogSheet() {
        val view = layoutInflater.inflate(R.layout.dialog_transfer_log, null)
        val dialog = android.app.Dialog(this).apply {
            setContentView(view)
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }

        val rv = view.findViewById<RecyclerView>(R.id.rvTransferLogs)
        val emptyView = view.findViewById<TextView>(R.id.tvTransferLogEmpty)
        val btnClear = view.findViewById<Button>(R.id.btnClearTransferLogs)
        rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)

        val timeFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())

        fun bindLogs() {
            val list = TransferLogStore.getEvents()
            if (list.isEmpty()) {
                emptyView.visibility = View.VISIBLE
                rv.visibility = View.GONE
            } else {
                emptyView.visibility = View.GONE
                rv.visibility = View.VISIBLE
                rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                        val row = layoutInflater.inflate(R.layout.item_transfer_log, parent, false)
                        return object : RecyclerView.ViewHolder(row) {}
                    }

                    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                        val ev = list[position]
                        val iv = holder.itemView.findViewById<ImageView>(R.id.ivLogTypeIcon)
                        val tvName = holder.itemView.findViewById<TextView>(R.id.tvLogFileName)
                        val tvMeta = holder.itemView.findViewById<TextView>(R.id.tvLogMeta)
                        val tvTime = holder.itemView.findViewById<TextView>(R.id.tvLogTime)
                        val isUpload = ev.type == "UPLOAD"
                        iv.setImageResource(if (isUpload) R.drawable.ic_apple_upload else R.drawable.ic_apple_download)
                        tvName.text = ev.fileName
                        val verb = if (isUpload) "Uploaded" else "Downloaded"
                        tvMeta.text = "$verb • ${TransferLogStore.maskIp(ev.clientIp)} • ${TransferLogStore.formatBytes(ev.fileSize)}"
                        tvTime.text = timeFmt.format(java.util.Date(ev.timestamp))
                    }

                    override fun getItemCount(): Int = list.size
                }
            }
        }

        bindLogs()
        btnClear.setOnClickListener {
            TransferLogStore.clear()
            bindLogs()
        }
        dialog.show()
    }

    private fun showSessionModePicker(treeUri: String, currentIp: String) {
        val view = layoutInflater.inflate(R.layout.dialog_session_mode, null)
        val dialog = android.app.Dialog(this).apply {
            setContentView(view)
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window?.setGravity(Gravity.BOTTOM)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
        }

        val rg = view.findViewById<android.widget.RadioGroup>(R.id.rgSessionMode)
        val timedScroll = view.findViewById<HorizontalScrollView>(R.id.timedChipsScroll)
        val idleScroll = view.findViewById<HorizontalScrollView>(R.id.idleChipsScroll)
        val btnStart = view.findViewById<Button>(R.id.btnStartSession)

        val chip15m = view.findViewById<Button>(R.id.chip15m)
        val chip30m = view.findViewById<Button>(R.id.chip30m)
        val chip1h = view.findViewById<Button>(R.id.chip1h)
        val chip2h = view.findViewById<Button>(R.id.chip2h)
        val chipCustom = view.findViewById<Button>(R.id.chipCustom)
        val timedChips = listOf(chip15m to 15L, chip30m to 30L, chip1h to 60L, chip2h to 120L, chipCustom to -1L)
        var selectedTimedMins = 15L
        chip15m.isSelected = true
        timedChips.forEach { (btn, mins) ->
            btn.setOnClickListener {
                timedChips.forEach { (b, _) -> b.isSelected = false }
                btn.isSelected = true
                selectedTimedMins = mins
            }
        }

        val chipIdle5m = view.findViewById<Button>(R.id.chipIdle5m)
        val chipIdle10m = view.findViewById<Button>(R.id.chipIdle10m)
        val chipIdle20m = view.findViewById<Button>(R.id.chipIdle20m)
        val chipIdle30m = view.findViewById<Button>(R.id.chipIdle30m)
        val idleChips = listOf(chipIdle5m to 5L, chipIdle10m to 10L, chipIdle20m to 20L, chipIdle30m to 30L)
        var selectedIdleMins = 10L
        chipIdle10m.isSelected = true
        idleChips.forEach { (btn, mins) ->
            btn.setOnClickListener {
                idleChips.forEach { (b, _) -> b.isSelected = false }
                btn.isSelected = true
                selectedIdleMins = mins
            }
        }

        rg.setOnCheckedChangeListener { _, checkedId ->
            timedScroll.visibility = if (checkedId == R.id.rbTimed) View.VISIBLE else View.GONE
            idleScroll.visibility = if (checkedId == R.id.rbIdle) View.VISIBLE else View.GONE
        }

        btnStart.setOnClickListener {
            when (rg.checkedRadioButtonId) {
                R.id.rbIndefinite -> {
                    dialog.dismiss()
                    startPhoneServer(treeUri, currentIp, "indefinite", 0L, 0L)
                }
                R.id.rbIdle -> {
                    dialog.dismiss()
                    startPhoneServer(treeUri, currentIp, "idle", 0L, selectedIdleMins * 60_000L)
                }
                else -> {
                    if (selectedTimedMins < 0L) {
                        dialog.dismiss()
                        val input = EditText(this).apply {
                            hint = "Duration in minutes (e.g. 45)"
                            inputType = android.text.InputType.TYPE_CLASS_NUMBER
                            val p = (16 * resources.displayMetrics.density).toInt()
                            setPadding(p, p, p, p)
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Custom Duration")
                            .setView(input)
                            .setPositiveButton("Start") { _, _ ->
                                val mins = input.text.toString().toLongOrNull() ?: 30L
                                startPhoneServer(treeUri, currentIp, "timed", mins.coerceAtLeast(1L) * 60_000L, 0L)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        dialog.dismiss()
                        startPhoneServer(treeUri, currentIp, "timed", selectedTimedMins * 60_000L, 0L)
                    }
                }
            }
        }

        dialog.show()
    }

    private fun startPhoneServer(treeUri: String, currentIp: String, mode: String, durationMs: Long, idleMs: Long) {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            android.Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            pendingHostStart = { startPhoneServer(treeUri, currentIp, mode, durationMs, idleMs) }
            hotspotPermissionLauncher.launch(perm)
            return
        }

        HotspotManager.start(
            context = this,
            onReady = { ssid, pass ->
                launchPhoneServerService(treeUri, currentIp, mode, durationMs, idleMs)
                Toast.makeText(this, "📡 Hotspot ON: $ssid (Pass: $pass)", Toast.LENGTH_LONG).show()
            },
            onFail = { reason ->
                IosDialogHelper.show(
                    context = this,
                    title = "Hotspot Notice",
                    message = "$reason\n\nIf you already turned on Hotspot manually, tap Start Anyway.",
                    positiveText = "Start Anyway",
                    negativeText = "Cancel",
                    iconRes = R.drawable.ic_apple_wifi,
                    onPositive = { launchPhoneServerService(treeUri, currentIp, mode, durationMs, idleMs) }
                )
            }
        )
    }

    private fun launchPhoneServerService(treeUri: String, currentIp: String, mode: String, durationMs: Long, idleMs: Long) {
        if (!ProfileSetupActivity.hasProfile(this)) {
            pendingServerStart = { launchPhoneServerService(treeUri, currentIp, mode, durationMs, idleMs) }
            profileSetupLauncher.launch(Intent(this, ProfileSetupActivity::class.java))
            return
        }
        val activeProfileId = ProfileDatabase(this).getHostProfiles().firstOrNull()?.id ?: 0L
        val intent = Intent(this, PhoneServerService::class.java).apply {
            action = PhoneServerService.ACTION_START
            if (activeProfileId > 0L) putExtra(PhoneServerService.EXTRA_PROFILE_ID, activeProfileId)
            putExtra(PhoneServerService.EXTRA_TREE_URI, treeUri)
            putExtra(PhoneServerService.EXTRA_SESSION_MODE, mode)
            putExtra(PhoneServerService.EXTRA_SESSION_DURATION_MS, durationMs)
            putExtra(PhoneServerService.EXTRA_IDLE_TIMEOUT_MS, if (idleMs > 0L) idleMs else 10 * 60_000L)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        val hostIp = DiscoveryHost.getHostIp() ?: PhoneHttpServer.getLocalIpAddress()
        val phoneProfile = ServerConfig.getPhoneServerProfile(this)
        phoneProfile.address = "$hostIp:8080"
        ServerConfig.saveProfile(this, phoneProfile)
        ServerConfig.setActiveProfile(this, phoneProfile.id)
        val modeLabel = when (mode) {
            "timed" -> "⏱ Timed (${durationMs / 60_000}min)"
            "idle" -> "💤 Idle (${(if (idleMs > 0L) idleMs else 10 * 60_000L) / 60_000}min timeout)"
            else -> "∞ Indefinite"
        }
        if (mode == "timed") {
            startSessionTimerUi(durationMs)
        } else if (mode == "idle") {
            startSessionTimerUi(if (idleMs > 0L) idleMs else 10 * 60_000L)
        } else {
            startSessionTimerUi(0L)
        }
        Toast.makeText(this, "Phone Server started — $modeLabel\nhttp://$hostIp:8080", Toast.LENGTH_LONG).show()
    }

    private fun updateTopStatusPill(connected: Boolean, label: String) {
        if (!::statusPill.isInitialized || !::statusDot.isInitialized || !::statusText.isInitialized) return
        statusPill.setBackgroundResource(if (connected) R.drawable.status_pill_connected_bg else R.drawable.status_pill_offline_bg)
        statusDot.setBackgroundResource(if (connected) R.drawable.dot_green else R.drawable.dot_red)
        statusText.setTextColor(android.graphics.Color.parseColor(if (connected) "#4ADE80" else "#F87171"))
        statusText.text = label
    }

    private fun refreshActiveSessionChips() {
        val folderNames = SessionManager.activeFolders.joinToString(", ") { it.name }.ifBlank { "Shared Folder" }
        if (::tvSessionServingAs.isInitialized) {
            tvSessionServingAs.text = "Serving as: ${SessionManager.activeProfileName}"
        }
        if (::tvSessionFolderSummary.isInitialized) {
            tvSessionFolderSummary.text = "📁 Folder: $folderNames"
        }
        if (::tvSessionAccessSummary.isInitialized) {
            tvSessionAccessSummary.text = "🔒 Access: ${SessionManager.getSummaryText()}"
        }
    }

    private fun saveProfilePictureFromUri(uri: Uri) {
        localScanExecutor.execute {
            try {
                val input = contentResolver.openInputStream(uri) ?: return@execute
                val raw = input.use { android.graphics.BitmapFactory.decodeStream(it) } ?: return@execute
                val size = minOf(raw.width, raw.height).coerceAtLeast(1)
                val x = (raw.width - size) / 2
                val y = (raw.height - size) / 2
                val squared = android.graphics.Bitmap.createBitmap(raw, x, y, size, size)
                val scaled = if (size > 512) android.graphics.Bitmap.createScaledBitmap(squared, 512, 512, true) else squared
                val outFile = File(filesDir, "profile.jpg")
                java.io.FileOutputStream(outFile).use { fos ->
                    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos)
                }
                if (scaled != squared) scaled.recycle()
                if (squared != raw) squared.recycle()
                raw.recycle()
                mainHandler.post {
                    activeMenuAvatarView?.let { loadProfilePictureInto(it) }
                    Toast.makeText(this, "Profile photo updated", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    Toast.makeText(this, "Could not load photo: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadProfilePictureInto(target: ImageView) {
        val file = File(filesDir, "profile.jpg")
        if (file.exists()) {
            val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
            if (bmp != null) {
                val rounded = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, bmp)
                rounded.isCircular = true
                target.setImageDrawable(rounded)
                return
            }
        }
        val fallback = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.new_logo)
        if (fallback != null) {
            val rounded = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, fallback)
            rounded.isCircular = true
            target.setImageDrawable(rounded)
        } else {
            target.setImageResource(R.drawable.new_logo)
        }
    }

    private fun syncHostSessionCard() {
        if (!PhoneServerService.isRunning || !SessionManager.isActive) {
            hideSessionCard()
            return
        }
        val rem = SessionManager.remainingMs
        val total = when (SessionManager.mode) {
            SessionManager.Mode.TIMED -> maxOf(sessionTotalMs, rem)
            SessionManager.Mode.IDLE_BASED -> SessionManager.idleTimeoutMs
            SessionManager.Mode.INDEFINITE -> 0L
        }
        startSessionTimerUi(total)
    }

    private fun startSessionTimerUi(totalMs: Long) {
        if (!::sessionCard.isInitialized) return
        sessionTotalMs = totalMs
        val onServerDashboard = activeAppMode == AppMode.HOST && currentFilter == "server_status"
        sessionCard.visibility = if (onServerDashboard) View.GONE else View.VISIBLE
        timerRunnable?.let { mainHandler.removeCallbacks(it) }

        val runnable = object : Runnable {
            override fun run() {
                if (!PhoneServerService.isRunning || !SessionManager.isActive) {
                    hideSessionCard()
                    return
                }
                val mode = SessionManager.mode
                val remMs = SessionManager.remainingMs
                val devices = SessionManager.getConnectedDeviceCount()
                sessionInfoText.text = "👥 $devices ${if (devices == 1) "device" else "devices"} connected"

                // Update Hotspot + PIN + QR Code info
                if (HotspotManager.isHotspotActive && HotspotManager.currentSsid.isNotBlank()) {
                    val passPart = if (HotspotManager.currentPassword.isNotBlank()) " • Pass: ${HotspotManager.currentPassword}" else ""
                    tvHotspotInfo.text = "📡 ${HotspotManager.currentSsid}$passPart"
                } else {
                    tvHotspotInfo.text = "📡 Manual Hotspot / Wi-Fi Active"
                }
                val pin = SessionManager.getPin()
                tvSessionPin.text = "PIN: ${pin.toCharArray().joinToString(" ")}"
                val hostIp = DiscoveryHost.getHostIp() ?: PhoneHttpServer.getLocalIpAddress()
                tvHostIpHint.text = "http://$hostIp:8080 • Tap QR to enlarge"
                refreshActiveSessionChips()
                val qrData = "guturgu://connect?ip=$hostIp&port=8080&pin=$pin"
                if (qrData != lastQrContent) {
                    lastQrContent = qrData
                    val px = (88 * resources.displayMetrics.density).toInt()
                    QrHelper.generateQrBitmap(qrData, px)?.let { ivHostQr.setImageBitmap(it) }
                }

                when (mode) {
                    SessionManager.Mode.INDEFINITE -> {
                        sessionModeLabel.text = "🟢 SESSION ACTIVE · INDEFINITE"
                        sessionTimerText.text = "∞"
                        if (::sessionMiniTimer.isInitialized) sessionMiniTimer.text = "∞"
                        sessionProgress.visibility = View.GONE
                        btnExtendSession.visibility = View.GONE
                    }
                    SessionManager.Mode.TIMED, SessionManager.Mode.IDLE_BASED -> {
                        sessionModeLabel.text = if (mode == SessionManager.Mode.IDLE_BASED) {
                            "🟢 SESSION ACTIVE · IDLE TIMER"
                        } else {
                            "🟢 SESSION ACTIVE"
                        }
                        sessionProgress.visibility = View.VISIBLE
                        btnExtendSession.visibility = View.VISIBLE
                        val totalSecs = (remMs / 1000L).coerceAtLeast(0L)
                        val hrs = totalSecs / 3600L
                        val mins = (totalSecs % 3600L) / 60L
                        val secs = totalSecs % 60L
                        val formatted = if (hrs > 0L) {
                            String.format(java.util.Locale.getDefault(), "%d:%02d:%02d", hrs, mins, secs)
                        } else {
                            String.format(java.util.Locale.getDefault(), "%02d:%02d", mins, secs)
                        }
                        sessionTimerText.text = formatted
                        if (::sessionMiniTimer.isInitialized) sessionMiniTimer.text = formatted
                        val denom = if (mode == SessionManager.Mode.IDLE_BASED) SessionManager.idleTimeoutMs else maxOf(sessionTotalMs, remMs, 1L)
                        sessionProgress.progress = ((remMs * 100L) / denom).toInt().coerceIn(0, 100)
                        if (remMs <= 0L) {
                            hideSessionCard()
                            return
                        }
                    }
                }
                mainHandler.postDelayed(this, 1000L)
            }
        }
        timerRunnable = runnable
        mainHandler.post(runnable)
    }

    private fun hideSessionCard() {
        timerRunnable?.let { mainHandler.removeCallbacks(it) }
        timerRunnable = null
        if (::sessionCard.isInitialized) {
            sessionCard.visibility = View.GONE
        }
    }

    private fun showAddServerDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        var dialogRef: AlertDialog? = null

        val scanBtn = Button(this).apply {
            text = "📷 Scan Server QR Code"
            setOnClickListener {
                dialogRef?.dismiss()
                startQrScanner()
            }
        }
        val orLabel = TextView(this).apply {
            text = "— YA HAATH SE IP DALEIN —"
            textSize = 12f
            gravity = Gravity.CENTER_HORIZONTAL
            val p = (10 * resources.displayMetrics.density).toInt()
            setPadding(0, p, 0, p)
        }

        val nameInput = EditText(this).apply {
            hint = "Server Name (e.g. Living Room PC)"
            setSingleLine(true)
        }
        val ipInput = EditText(this).apply {
            hint = "IP:Port (e.g. 192.168.10.50:5000)"
            setSingleLine(true)
        }

        if (!DeviceUtils.isTv(this)) {
            layout.addView(scanBtn)
            layout.addView(orLabel)
        }
        layout.addView(nameInput)
        layout.addView(ipInput)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Add New Server Profile")
            .setView(layout)
            .setPositiveButton("Add & Connect") { _, _ ->
                val name = nameInput.text.toString().trim().ifBlank { "Home Server" }
                var address = ipInput.text.toString().trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
                if (address.isEmpty()) {
                    Toast.makeText(this, "Enter a valid server IP or hostname", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (!address.contains(":")) address = "$address:5000"
                val hostPart = address.substringBeforeLast(":")
                val portPart = address.substringAfterLast(":", "").toIntOrNull()
                if (hostPart.isBlank() || hostPart.any { it.isWhitespace() } || !hostPart.matches(Regex("[A-Za-z0-9.\\-]+")) || portPart == null || portPart !in 1..65535) {
                    Toast.makeText(this, "Invalid server IP or port (e.g. 192.168.1.5:8080)", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val id = "server-${System.currentTimeMillis()}"
                val newProfile = ServerProfile(id, name, address, isPhoneServer = false)
                ServerConfig.saveProfile(this, newProfile)
                ServerConfig.setActiveProfile(this, id)
                loadFilesFromServer()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialogRef = dialog
        dialog.show()
    }

    private fun setupTvLeftRail() {
        val railMedia = findViewById<View?>(R.id.tvRailMedia) ?: return
        val railFiles = findViewById<View?>(R.id.tvRailFiles)
        val railSearch = findViewById<View?>(R.id.tvRailSearch)
        val railConnect = findViewById<View?>(R.id.tvRailConnect)
        val railSettings = findViewById<View?>(R.id.tvRailSettings)

        listOfNotNull(railMedia, railFiles, railSearch, railConnect, railSettings).forEach {
            com.homehub.app.tv.TvUiHelper.attachRailItemFocus(it)
        }

        railMedia.setOnClickListener {
            currentFilter = guestMediaSubFilter
            lastContentTab = guestMediaSubFilter
            updateTvRailState()
            applyFilter(animate = false, scrollToTop = true)
        }
        railFiles?.setOnClickListener {
            currentFilter = "files"
            lastContentTab = "files"
            updateTvRailState()
            applyFilter(animate = false, scrollToTop = true)
        }
        railSearch?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.feature.search.SearchExploreActivity::class.java))
        }
        railConnect?.setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }
        railSettings?.setOnClickListener {
            startActivity(Intent(this, com.homehub.app.feature.settings.SettingsActivity::class.java))
        }

        // Disable phone-only mode badge click on TV (no Host/Guest mode switching)
        tvHeaderModeBadge.isClickable = false
        tvHeaderModeBadge.isFocusable = false
        updateTvRailState()
    }

    private fun updateTvRailState() {
        val railMedia = findViewById<View?>(R.id.tvRailMedia) ?: return
        val railFiles = findViewById<View?>(R.id.tvRailFiles)
        val tvServerName = findViewById<TextView?>(R.id.tvRailServerName)

        val isFiles = currentFilter == "files"
        railMedia.isSelected = !isFiles
        railFiles?.isSelected = isFiles

        val serverLabel = if (ClientSessionManager.isConnected) {
            ClientSessionManager.serverName.ifBlank { ClientSessionManager.hostIp }
        } else {
            "Not Connected"
        }
        tvServerName?.text = serverLabel
        tvHeaderModeBadge.text = if (ClientSessionManager.isConnected) "● $serverLabel" else "Offline"
    }

    private fun updateTvContinueWatching(liveFiles: List<MediaFile>) {
        val section = findViewById<View?>(R.id.tvContinueWatchingSection) ?: return
        val rv = findViewById<RecyclerView?>(R.id.tvContinueWatchingRecycler) ?: return

        val showSection = ClientSessionManager.isConnected &&
            currentFilter in listOf("media", "all", "video")
        if (!showSection) {
            section.visibility = View.GONE
            return
        }

        val items = com.homehub.app.tv.TvContinueWatchingStore.matchLiveItems(this, liveFiles)
        if (items.isEmpty()) {
            section.visibility = View.GONE
            return
        }

        section.visibility = View.VISIBLE
        if (rv.layoutManager == null) {
            rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(
                this,
                androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL,
                false
            )
        }
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v = layoutInflater.inflate(R.layout.item_tv_continue_card, parent, false)
                com.homehub.app.tv.TvUiHelper.attachCardFocusAnimation(v)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val file = items[position]
                val root = holder.itemView
                val ivThumb = root.findViewById<ImageView>(R.id.ivContinueThumb)
                val tvTitle = root.findViewById<TextView>(R.id.tvContinueTitle)
                val tvRemaining = root.findViewById<TextView>(R.id.tvContinueRemaining)
                val pbProgress = root.findViewById<ProgressBar>(R.id.pbContinueProgress)

                tvTitle.text = file.name
                val dur = file.resumeDurationMs
                val pos = file.resumePositionMs
                if (dur > 0L) {
                    val pct = ((pos * 100L) / dur).toInt().coerceIn(2, 99)
                    pbProgress.progress = pct
                    val remMin = ((dur - pos) / 60_000L).coerceAtLeast(1L)
                    tvRemaining.text = "${remMin}m left"
                    tvRemaining.visibility = View.VISIBLE
                    pbProgress.visibility = View.VISIBLE
                } else {
                    tvRemaining.visibility = View.GONE
                    pbProgress.progress = 30
                }

                val thumb = if (file.thumbUrl.isNotBlank() && file.thumbUrl != "null") {
                    ServerConfig.getFullUrl(this@MainActivity, file.thumbUrl)
                } else ""
                val fallbackVideo = ServerConfig.getFullUrl(this@MainActivity, file.viewUrl)
                PhotoBitmapLoader.load(ivThumb, thumb, null, 480, 270, fallbackVideo)

                root.setOnClickListener {
                    val streamOrView = file.streamUrl.ifBlank { file.viewUrl }
                    val fullUrl = ServerConfig.getFullUrl(this@MainActivity, streamOrView)
                    startActivity(Intent(this@MainActivity, PlayerActivity::class.java).apply {
                        putExtra("EXTRA_VIDEO_URL", fullUrl)
                        putExtra("EXTRA_VIDEO_TITLE", file.name)
                        putExtra("EXTRA_FILE_PATH", file.viewUrl)
                        putExtra("EXTRA_VIDEO_SIZE", file.sizeBytes)
                        putExtra("EXTRA_RESUME_POSITION_MS", file.resumePositionMs)
                    })
                }
            }
        }
    }
}
