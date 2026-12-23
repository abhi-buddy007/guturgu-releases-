package com.homehub.app.feature.filemanager

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.documentfile.provider.DocumentFile
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.IosDialogHelper
import com.homehub.app.ModeManager
import com.homehub.app.PhotoViewerActivity
import com.homehub.app.PlayerActivity
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import com.homehub.app.feature.host.HostSafRepository
import com.homehub.app.feature.privatefolder.PrivateSpaceActivity
import java.io.BufferedOutputStream
import java.util.concurrent.Executors

/**
 * Dedicated standalone File Manager screen:
 * - Clean Top Bar (Back, Title, Search, + New Folder — NO Server/Privacy/Settings icons)
 * - Compact Folder Header + Horizontal Scrollable Breadcrumbs
 * - Contextual Filter Chips filtering ONLY the current folder
 * - Immediate-child DocumentFile traversal on background thread (no full-phone recursion)
 * - Back-stack navigation + Create New Folder + Move File
 */
class FileManagerActivity : BaseActivity() {

    companion object {
        const val EXTRA_INITIAL_SUBFOLDER = "extra_initial_subfolder"
        private const val STATE_ROOT_URI = "state_root_uri"
        private const val STATE_PATH_SEGMENTS = "state_path_segments"
        private const val STATE_CHIP = "state_chip"
    }

    private lateinit var tvFmTitle: TextView
    private lateinit var etFmSearch: EditText
    private lateinit var tvCurrentFolder: TextView
    private lateinit var breadcrumbScroll: HorizontalScrollView
    private lateinit var breadcrumbContainer: LinearLayout
    private lateinit var chipContainer: LinearLayout
    private lateinit var rvFileManager: RecyclerView
    private lateinit var progressFm: ProgressBar
    private lateinit var emptyFmView: View
    private lateinit var tvEmptyFmTitle: TextView
    private lateinit var tvEmptyFmSub: TextView
    private lateinit var btnFmChooseFolder: Button

    private lateinit var adapter: FileManagerAdapter
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var rootTreeUri: Uri? = null
    private val pathSegments = ArrayList<String>()
    private var currentDirDoc: DocumentFile? = null
    private var currentFolderItems: List<FmItem> = emptyList()
    private var selectedChip: String = "ALL"
    private var searchQuery: String = ""
    private var pendingMoveItem: FmItem? = null

    private val pickRootLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        HostSafRepository.saveGuestTreeUri(this, uri)
        rootTreeUri = uri
        pathSegments.clear()
        selectedChip = "ALL"
        loadCurrentDirectory()
    }

    private val pickMoveDestLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { destUri: Uri? ->
        val item = pendingMoveItem
        pendingMoveItem = null
        if (destUri == null || item == null) return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(
                destUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val destDoc = DocumentFile.fromTreeUri(this, destUri) ?: return@registerForActivityResult
        moveItemToFolder(item, destDoc)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_file_manager)

        val rootView = findViewById<View>(R.id.rootFileManager)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bindViews()
        setupBackNavigation()

        if (savedInstanceState != null) {
            val savedRoot = savedInstanceState.getString(STATE_ROOT_URI)
            rootTreeUri = savedRoot?.let { runCatching { Uri.parse(it) }.getOrNull() }
            pathSegments.clear()
            savedInstanceState.getStringArrayList(STATE_PATH_SEGMENTS)?.let { pathSegments.addAll(it) }
            selectedChip = savedInstanceState.getString(STATE_CHIP, "ALL")
        } else {
            rootTreeUri = HostSafRepository.getGuestPersistedTreeUri(this)
            intent.getStringExtra(EXTRA_INITIAL_SUBFOLDER)?.takeIf { it.isNotBlank() }?.let { sub ->
                pathSegments.add(sub)
            }
        }

        loadCurrentDirectory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_ROOT_URI, rootTreeUri?.toString())
        outState.putStringArrayList(STATE_PATH_SEGMENTS, ArrayList(pathSegments))
        outState.putString(STATE_CHIP, selectedChip)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        if (::adapter.isInitialized) adapter.release()
        super.onDestroy()
    }

    private fun bindViews() {
        tvFmTitle = findViewById(R.id.tvFmTitle)
        etFmSearch = findViewById(R.id.etFmSearch)
        tvCurrentFolder = findViewById(R.id.tvCurrentFolder)
        breadcrumbScroll = findViewById(R.id.breadcrumbScroll)
        breadcrumbContainer = findViewById(R.id.breadcrumbContainer)
        chipContainer = findViewById(R.id.fmChipContainer)
        rvFileManager = findViewById(R.id.rvFileManager)
        progressFm = findViewById(R.id.progressFm)
        emptyFmView = findViewById(R.id.emptyFmView)
        tvEmptyFmTitle = findViewById(R.id.tvEmptyFmTitle)
        tvEmptyFmSub = findViewById(R.id.tvEmptyFmSub)
        btnFmChooseFolder = findViewById(R.id.btnFmChooseFolder)

        adapter = FileManagerAdapter(
            onItemClick = { item -> handleItemClick(item) },
            onItemLongClick = { item -> showItemActions(item) }
        )
        rvFileManager.layoutManager = LinearLayoutManager(this)
        rvFileManager.itemAnimator = null
        rvFileManager.adapter = adapter

        findViewById<ImageButton>(R.id.btnFmBack).setOnClickListener { handleBackAction() }
        findViewById<ImageButton>(R.id.btnFmNewFolder).setOnClickListener { promptNewFolder() }
        findViewById<View>(R.id.btnHeaderNewFolder).setOnClickListener { promptNewFolder() }
        findViewById<View>(R.id.btnHeaderChangeRoot).setOnClickListener { pickRootLauncher.launch(null) }
        btnFmChooseFolder.setOnClickListener { pickRootLauncher.launch(null) }

        findViewById<ImageButton>(R.id.btnFmSearch).setOnClickListener {
            if (etFmSearch.visibility == View.VISIBLE) {
                etFmSearch.setText("")
                etFmSearch.visibility = View.GONE
                tvFmTitle.visibility = View.VISIBLE
            } else {
                tvFmTitle.visibility = View.GONE
                etFmSearch.visibility = View.VISIBLE
                etFmSearch.requestFocus()
            }
        }
        etFmSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                renderFilteredItems()
            }
        })
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackAction()
            }
        })
    }

    private fun handleBackAction() {
        if (etFmSearch.visibility == View.VISIBLE) {
            etFmSearch.setText("")
            etFmSearch.visibility = View.GONE
            tvFmTitle.visibility = View.VISIBLE
            return
        }
        if (pathSegments.isNotEmpty()) {
            pathSegments.removeAt(pathSegments.lastIndex)
            selectedChip = "ALL"
            loadCurrentDirectory()
        } else {
            finish()
        }
    }

    private fun loadCurrentDirectory() {
        val tree = rootTreeUri
        if (tree == null) {
            currentDirDoc = null
            currentFolderItems = emptyList()
            tvCurrentFolder.text = "Folder: Not selected"
            renderBreadcrumbs()
            renderFilterChips()
            adapter.submitList(emptyList())
            progressFm.visibility = View.GONE
            rvFileManager.visibility = View.GONE
            emptyFmView.visibility = View.VISIBLE
            tvEmptyFmTitle.text = "Choose a Folder to Browse"
            tvEmptyFmSub.text = "Select Internal Storage, Downloads, or any folder to manage subfolders & files."
            btnFmChooseFolder.visibility = View.VISIBLE
            return
        }

        btnFmChooseFolder.visibility = View.GONE
        emptyFmView.visibility = View.GONE
        progressFm.visibility = View.VISIBLE

        val targetSegments = ArrayList(pathSegments)
        ioExecutor.execute {
            val rootDoc = DocumentFile.fromTreeUri(this, tree)
            var dir: DocumentFile? = rootDoc
            val validSegments = ArrayList<String>()
            for (seg in targetSegments) {
                val next = dir?.listFiles()?.firstOrNull { it.isDirectory && it.name == seg }
                if (next != null) {
                    dir = next
                    validSegments.add(seg)
                } else {
                    break
                }
            }

            val children = dir?.listFiles()
                ?.filter { !it.name.isNullOrBlank() && !it.name!!.startsWith(".") }
                ?.map { df ->
                    val name = df.name ?: "Unnamed"
                    val isDir = df.isDirectory
                    val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
                    val mime = if (isDir) "" else (df.type ?: "").lowercase()
                    FmItem(
                        name = name,
                        uri = df.uri,
                        isDirectory = isDir,
                        sizeBytes = if (isDir) 0L else df.length(),
                        lastModified = df.lastModified(),
                        mimeType = mime,
                        extension = ext,
                        kind = if (isDir) "folder" else classifyKind(ext, mime)
                    )
                }
                ?.sortedWith(compareBy<FmItem>({ !it.isDirectory }, { it.name.lowercase() }))
                ?: emptyList()

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progressFm.visibility = View.GONE
                if (validSegments.size != pathSegments.size) {
                    pathSegments.clear()
                    pathSegments.addAll(validSegments)
                }
                currentDirDoc = dir
                currentFolderItems = children
                val rootName = HostSafRepository.getFolderName(this, tree)
                val currentName = pathSegments.lastOrNull() ?: rootName
                tvCurrentFolder.text = "Folder: $currentName"
                renderBreadcrumbs()
                renderFilterChips()
                renderFilteredItems()
            }
        }
    }

    private fun renderBreadcrumbs() {
        breadcrumbContainer.removeAllViews()
        val tree = rootTreeUri ?: return
        val rootName = HostSafRepository.getFolderName(this, tree)
        val dp = resources.displayMetrics.density
        val textMain = ContextCompat.getColor(this, R.color.text_main)
        val textMuted = ContextCompat.getColor(this, R.color.text_muted)
        val accent = ModeManager.resolveThemeColor(this, R.attr.modePrimary, ContextCompat.getColor(this, R.color.accent_blue))

        val crumbs = listOf(rootName) + pathSegments
        crumbs.forEachIndexed { idx, label ->
            val isLast = idx == crumbs.lastIndex
            val tv = TextView(this).apply {
                text = label
                textSize = 13f
                setTypeface(null, if (isLast) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isLast) accent else textMain)
                setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                setOnClickListener {
                    if (!isLast) {
                        while (pathSegments.size > idx) {
                            pathSegments.removeAt(pathSegments.lastIndex)
                        }
                        selectedChip = "ALL"
                        loadCurrentDirectory()
                    }
                }
            }
            breadcrumbContainer.addView(tv)

            if (!isLast) {
                val sep = TextView(this).apply {
                    text = "›"
                    textSize = 14f
                    setTextColor(textMuted)
                }
                breadcrumbContainer.addView(sep)
            }
        }
        breadcrumbScroll.post { breadcrumbScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun renderFilterChips() {
        chipContainer.removeAllViews()
        val dp = resources.displayMetrics.density
        val padH = (12 * dp).toInt()
        val padV = (6 * dp).toInt()
        val marginEnd = (8 * dp).toInt()
        val accentColor = ModeManager.resolveThemeColor(this, R.attr.modePrimary, ContextCompat.getColor(this, R.color.accent_blue))
        val cardBg = ContextCompat.getColor(this, R.color.card_bg)
        val textMain = ContextCompat.getColor(this, R.color.text_main)
        val textMuted = ContextCompat.getColor(this, R.color.text_muted)

        val entries = listOf(
            "PRIVATE" to "🔒 Private",
            "ALL" to "All (${currentFolderItems.size})",
            "PDF" to "PDF",
            "DOC" to "DOC",
            "IMAGES" to "Images",
            "VIDEOS" to "Videos"
        )

        entries.forEach { (key, label) ->
            val isSelected = selectedChip == key
            val chip = TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setPadding(padH, padV, padH, padV)
                setTextColor(if (isSelected) Color.WHITE else textMain)
                background = GradientDrawable().apply {
                    cornerRadius = 18 * dp
                    setColor(if (isSelected) accentColor else cardBg)
                    if (!isSelected) setStroke((1 * dp).toInt().coerceAtLeast(1), (textMuted and 0x00FFFFFF) or 0x44000000)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener {
                    if (key == "PRIVATE") {
                        startActivity(Intent(this@FileManagerActivity, PrivateSpaceActivity::class.java))
                    } else if (selectedChip != key) {
                        selectedChip = key
                        renderFilterChips()
                        renderFilteredItems()
                    }
                }
            }
            chipContainer.addView(chip)
        }
    }

    private fun renderFilteredItems() {
        val filtered = currentFolderItems.filter { item ->
            val matchesSearch = searchQuery.isEmpty() || item.name.contains(searchQuery, ignoreCase = true)
            val matchesChip = when (selectedChip) {
                "ALL" -> true
                "PDF" -> !item.isDirectory && item.extension == "pdf"
                "DOC" -> !item.isDirectory && item.extension in setOf("doc", "docx", "txt", "rtf", "xls", "xlsx", "ppt", "pptx")
                "IMAGES" -> !item.isDirectory && item.kind == "image"
                "VIDEOS" -> !item.isDirectory && item.kind == "video"
                else -> true
            }
            matchesSearch && matchesChip
        }
        adapter.submitList(filtered)
        if (filtered.isEmpty()) {
            rvFileManager.visibility = View.GONE
            emptyFmView.visibility = View.VISIBLE
            tvEmptyFmTitle.text = if (searchQuery.isNotEmpty() || selectedChip != "ALL") "No Matching Items" else "Empty Folder"
            tvEmptyFmSub.text = "Tap + New to create a subfolder here."
        } else {
            emptyFmView.visibility = View.GONE
            rvFileManager.visibility = View.VISIBLE
        }
    }

    private fun handleItemClick(item: FmItem) {
        if (item.isDirectory) {
            pathSegments.add(item.name)
            selectedChip = "ALL"
            loadCurrentDirectory()
            return
        }
        val uriStr = item.uri.toString()
        when (item.kind) {
            "image" -> {
                val photos = currentFolderItems.filter { !it.isDirectory && it.kind == "image" }
                val idx = photos.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
                startActivity(Intent(this, PhotoViewerActivity::class.java).apply {
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_URLS, ArrayList(photos.map { it.uri.toString() }))
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_THUMBS, ArrayList(photos.map { it.uri.toString() }))
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_NAMES, ArrayList(photos.map { it.name }))
                    putExtra(PhotoViewerActivity.EXTRA_INDEX, idx)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            "video", "audio" -> {
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("EXTRA_VIDEO_URL", uriStr)
                    putExtra("EXTRA_VIDEO_TITLE", item.name)
                    putExtra("EXTRA_FILE_PATH", uriStr)
                    putExtra("EXTRA_VIDEO_SIZE", item.sizeBytes)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            else -> {
                val mime = item.mimeType.ifBlank {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.extension) ?: "*/*"
                }
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(item.uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { startActivity(Intent.createChooser(intent, item.name)) }
                    .onFailure { Toast.makeText(this, "No app found to open ${item.name}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun promptNewFolder() {
        val dir = currentDirDoc
        if (dir == null) {
            IosDialogHelper.show(
                context = this,
                title = "Select Root Folder First",
                message = "Choose a folder first before creating a subfolder.",
                positiveText = "Choose",
                negativeText = "Cancel",
                onPositive = { pickRootLauncher.launch(null) }
            )
            return
        }
        IosDialogHelper.showInput(
            context = this,
            title = "Create New Folder",
            message = "Create inside ${tvCurrentFolder.text.removePrefix("Folder: ")}",
            hint = "Folder name",
            positiveText = "Create"
        ) { rawName ->
            val clean = rawName.replace("/", "_").replace("\\", "_").trim()
            if (clean.isBlank()) {
                Toast.makeText(this, "Enter a folder name", Toast.LENGTH_SHORT).show()
                return@showInput
            }
            ioExecutor.execute {
                try {
                    val created = dir.createDirectory(clean)
                    runOnUiThread {
                        if (created != null) {
                            Toast.makeText(this, "Created '$clean'", Toast.LENGTH_SHORT).show()
                            loadCurrentDirectory()
                        } else {
                            IosDialogHelper.show(
                                context = this,
                                title = "Cannot Create Folder",
                                message = "This directory does not allow creating folders or '$clean' already exists.",
                                positiveText = "OK"
                            )
                        }
                    }
                } catch (sec: SecurityException) {
                    runOnUiThread {
                        IosDialogHelper.show(
                            context = this,
                            title = "Permission Denied",
                            message = "Android restricted creating folders here. Choose another writable folder.",
                            positiveText = "OK"
                        )
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        IosDialogHelper.show(
                            context = this,
                            title = "Error",
                            message = e.message ?: "Could not create folder.",
                            positiveText = "OK"
                        )
                    }
                }
            }
        }
    }

    private fun showItemActions(item: FmItem) {
        val options = if (item.isDirectory) {
            arrayOf("Open Folder", "Delete Folder")
        } else {
            arrayOf("Open", "Move to Folder...", "Delete")
        }
        IosDialogHelper.showList(
            context = this,
            title = item.name,
            items = options
        ) { idx ->
            if (item.isDirectory) {
                when (idx) {
                    0 -> handleItemClick(item)
                    1 -> confirmDeleteItem(item)
                }
            } else {
                when (idx) {
                    0 -> handleItemClick(item)
                    1 -> promptMoveItem(item)
                    2 -> confirmDeleteItem(item)
                }
            }
        }
    }

    private fun promptMoveItem(item: FmItem) {
        val subfolders = currentFolderItems.filter { it.isDirectory }
        if (subfolders.isEmpty()) {
            pendingMoveItem = item
            pickMoveDestLauncher.launch(null)
            return
        }
        val labels = (subfolders.map { "📁 ${it.name}" } + "Choose Another Folder...").toTypedArray()
        IosDialogHelper.showList(
            context = this,
            title = "Move '${item.name}' to",
            items = labels
        ) { which ->
            if (which < subfolders.size) {
                val targetSub = currentDirDoc?.findFile(subfolders[which].name)
                if (targetSub != null && targetSub.isDirectory) {
                    moveItemToFolder(item, targetSub)
                }
            } else {
                pendingMoveItem = item
                pickMoveDestLauncher.launch(null)
            }
        }
    }

    private fun moveItemToFolder(item: FmItem, destDir: DocumentFile) {
        progressFm.visibility = View.VISIBLE
        ioExecutor.execute {
            var ok = false
            try {
                val mime = item.mimeType.ifBlank { "application/octet-stream" }
                val destDoc = destDir.createFile(mime, item.name)
                if (destDoc != null) {
                    contentResolver.openInputStream(item.uri)?.use { inp ->
                        contentResolver.openOutputStream(destDoc.uri)?.use { out ->
                            BufferedOutputStream(out, 64 * 1024).use { bos ->
                                inp.copyTo(bos, bufferSize = 64 * 1024)
                                bos.flush()
                            }
                        }
                    }
                    if (destDoc.length() > 0L || item.sizeBytes == 0L) {
                        runCatching { DocumentsContract.deleteDocument(contentResolver, item.uri) }
                        ok = true
                    } else {
                        runCatching { destDoc.delete() }
                    }
                }
            } catch (_: Throwable) {
                ok = false
            }
            runOnUiThread {
                progressFm.visibility = View.GONE
                Toast.makeText(
                    this,
                    if (ok) "Moved '${item.name}'" else "Could not move '${item.name}'",
                    Toast.LENGTH_SHORT
                ).show()
                loadCurrentDirectory()
            }
        }
    }

    private fun confirmDeleteItem(item: FmItem) {
        IosDialogHelper.show(
            context = this,
            title = "Delete ${if (item.isDirectory) "Folder" else "File"}?",
            message = "Delete '${item.name}' permanently?",
            positiveText = "Delete",
            negativeText = "Cancel",
            isDestructive = true,
            onPositive = {
                ioExecutor.execute {
                    val deleted = runCatching {
                        DocumentsContract.deleteDocument(contentResolver, item.uri)
                    }.getOrDefault(false)
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (deleted) "Deleted '${item.name}'" else "Could not delete '${item.name}'",
                            Toast.LENGTH_SHORT
                        ).show()
                        loadCurrentDirectory()
                    }
                }
            }
        )
    }

    private fun classifyKind(ext: String, mime: String): String {
        return when {
            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif") -> "image"
            mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp") -> "video"
            mime.startsWith("audio/") || ext in setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus") -> "audio"
            ext == "pdf" -> "pdf"
            ext in setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf") -> "doc"
            ext in setOf("zip", "rar", "7z", "tar", "gz") -> "archive"
            ext == "apk" -> "apk"
            else -> "file"
        }
    }
}
