package com.homehub.app.feature.myfolders

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.IosDialogHelper
import com.homehub.app.ModeManager
import com.homehub.app.PhotoViewerActivity
import com.homehub.app.PlayerActivity
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Dedicated "My Folders" App Workspace:
 * - Stores ONLY user-created folders inside app-specific external Documents/MyFolders.
 * - Never scans or displays system directories.
 * - Uses standard Android SAF File Picker (OpenMultipleDocuments) to import any file type.
 */
class MyFoldersActivity : BaseActivity() {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var tvTitle: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var rvMyFolders: RecyclerView
    private lateinit var emptyView: View
    private lateinit var tvEmptyMsg: TextView
    private lateinit var btnPrimaryAction: Button
    private lateinit var adapter: MyFoldersAdapter

    private lateinit var workspaceRoot: File
    private var currentFolder: File? = null

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        val destDir = currentFolder ?: return@registerForActivityResult
        importFilesToFolder(uris, destDir)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_my_folders)

        val rootView = findViewById<View>(R.id.rootMyFolders)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val baseDir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
        workspaceRoot = File(baseDir, "MyFolders").apply { mkdirs() }

        tvTitle = findViewById(R.id.tvMyFoldersTitle)
        progressBar = findViewById(R.id.progressMyFolders)
        rvMyFolders = findViewById(R.id.rvMyFolders)
        emptyView = findViewById(R.id.emptyMyFoldersView)
        tvEmptyMsg = findViewById(R.id.tvEmptyMyFoldersMsg)
        btnPrimaryAction = findViewById(R.id.btnMyFoldersPrimaryAction)

        adapter = MyFoldersAdapter(
            onItemClick = { file -> handleItemClick(file) },
            onMoreClick = { file -> showMoreOptions(file) }
        )
        rvMyFolders.layoutManager = LinearLayoutManager(this)
        rvMyFolders.itemAnimator = null
        rvMyFolders.adapter = adapter

        findViewById<ImageButton>(R.id.btnMyFoldersBack).setOnClickListener {
            handleBackNavigation()
        }

        btnPrimaryAction.setOnClickListener {
            val activeFolder = currentFolder
            if (activeFolder == null) {
                promptCreateFolder()
            } else {
                pickFilesLauncher.launch(arrayOf("*/*"))
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        })

        refreshList()
    }

    override fun onDestroy() {
        ioScope.cancel()
        if (::adapter.isInitialized) adapter.release()
        super.onDestroy()
    }

    private fun handleBackNavigation() {
        if (currentFolder != null) {
            currentFolder = null
            refreshList()
        } else {
            finish()
        }
    }

    private fun refreshList() {
        val activeFolder = currentFolder
        if (activeFolder == null) {
            tvTitle.text = "My Folders"
            btnPrimaryAction.text = "+ Create New Folder"
            val folders = (workspaceRoot.listFiles() ?: emptyArray())
                .filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase() }
            adapter.submitList(folders)
            emptyView.visibility = if (folders.isEmpty()) View.VISIBLE else View.GONE
            tvEmptyMsg.text = "No folders yet. Create one to organize your files."
        } else {
            tvTitle.text = activeFolder.name
            btnPrimaryAction.text = "+ Add Files"
            val files = (activeFolder.listFiles() ?: emptyArray())
                .filter { !it.name.startsWith(".") }
                .sortedWith(compareBy<File>({ !it.isDirectory }, { -it.lastModified() }))
            adapter.submitList(files)
            emptyView.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
            tvEmptyMsg.text = "This folder is empty.\nTap \"+ Add Files\" to import photos, videos, or documents."
        }
    }

    private fun promptCreateFolder() {
        IosDialogHelper.showInput(
            context = this,
            title = "Create New Folder",
            message = "Enter a name for your custom folder:",
            hint = "e.g., My Trip Photos",
            positiveText = "Create",
            negativeText = "Cancel"
        ) { rawName ->
            val clean = rawName.trim().replace("/", "_").replace("\\", "_")
            if (clean.isEmpty()) {
                Toast.makeText(this, "Enter a valid folder name", Toast.LENGTH_SHORT).show()
                return@showInput
            }
            val newDir = File(workspaceRoot, clean)
            if (newDir.exists()) {
                Toast.makeText(this, "Folder \"$clean\" already exists", Toast.LENGTH_SHORT).show()
                return@showInput
            }
            if (newDir.mkdirs()) {
                Toast.makeText(this, "Folder \"$clean\" created", Toast.LENGTH_SHORT).show()
                refreshList()
            } else {
                Toast.makeText(this, "Could not create folder", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun importFilesToFolder(uris: List<Uri>, destDir: File) {
        progressBar.visibility = View.VISIBLE
        btnPrimaryAction.isEnabled = false
        ioScope.launch {
            val importedCount = withContext(Dispatchers.IO) {
                var count = 0
                for (uri in uris) {
                    runCatching {
                        val fileName = queryDisplayName(uri) ?: "file_${System.currentTimeMillis()}"
                        val targetFile = uniqueDestFile(destDir, fileName)
                        contentResolver.openInputStream(uri)?.use { input ->
                            BufferedOutputStream(FileOutputStream(targetFile), 16 * 1024).use { output ->
                                input.copyTo(output, bufferSize = 16 * 1024)
                            }
                        }
                        if (targetFile.exists() && targetFile.length() > 0L) {
                            count++
                        }
                    }
                }
                count
            }
            progressBar.visibility = View.GONE
            btnPrimaryAction.isEnabled = true
            Toast.makeText(
                this@MyFoldersActivity,
                if (importedCount > 0) "Added $importedCount file(s)" else "Could not import selected files",
                Toast.LENGTH_SHORT
            ).show()
            refreshList()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)?.takeIf { it.isNotBlank() }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun uniqueDestFile(dir: File, rawName: String): File {
        val clean = rawName.replace("/", "_").replace("\\", "_")
        var candidate = File(dir, clean)
        if (!candidate.exists()) return candidate
        val dotIdx = clean.lastIndexOf('.')
        val base = if (dotIdx > 0) clean.substring(0, dotIdx) else clean
        val ext = if (dotIdx > 0) clean.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter$ext")
            counter++
        }
        return candidate
    }

    private fun handleItemClick(file: File) {
        if (file.isDirectory) {
            currentFolder = file
            refreshList()
            return
        }
        val uri = runCatching {
            FileProvider.getUriForFile(this, "${packageName}.provider", file)
        }.getOrElse {
            Toast.makeText(this, "Could not open file", Toast.LENGTH_SHORT).show()
            return
        }
        val ext = file.extension.lowercase()
        when {
            ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp") -> {
                startActivity(Intent(this, PhotoViewerActivity::class.java).apply {
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_URLS, arrayListOf(uri.toString()))
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_THUMBS, arrayListOf(uri.toString()))
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_NAMES, arrayListOf(file.name))
                    putExtra(PhotoViewerActivity.EXTRA_INDEX, 0)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            ext in setOf("mp4", "mkv", "avi", "mov", "webm", "3gp", "mp3", "wav", "aac", "flac", "ogg", "m4a", "opus") -> {
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("EXTRA_VIDEO_URL", uri.toString())
                    putExtra("EXTRA_VIDEO_TITLE", file.name)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            else -> {
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                }.onFailure {
                    Toast.makeText(this, "No app available to open this file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showMoreOptions(file: File) {
        val options = if (file.isDirectory) {
            arrayOf("Rename Folder", "Delete Folder")
        } else {
            arrayOf("Rename File", "Delete File")
        }
        IosDialogHelper.showList(
            context = this,
            title = file.name,
            items = options
        ) { which ->
            when (which) {
                0 -> IosDialogHelper.showInput(
                    context = this,
                    title = if (file.isDirectory) "Rename Folder" else "Rename File",
                    message = "Enter new name:",
                    hint = "Name",
                    initialText = file.name,
                    positiveText = "Rename",
                    negativeText = "Cancel"
                ) { newName ->
                    val clean = newName.trim().replace("/", "_").replace("\\", "_")
                    if (clean.isEmpty() || clean == file.name) return@showInput
                    val dest = File(file.parentFile, clean)
                    if (dest.exists()) {
                        Toast.makeText(this, "\"$clean\" already exists", Toast.LENGTH_SHORT).show()
                    } else if (file.renameTo(dest)) {
                        refreshList()
                    } else {
                        Toast.makeText(this, "Could not rename", Toast.LENGTH_SHORT).show()
                    }
                }
                1 -> IosDialogHelper.show(
                    context = this,
                    title = "Delete \"${file.name}\"?",
                    message = if (file.isDirectory) {
                        "This will delete the folder and all files inside it."
                    } else {
                        "This will remove the file from this folder."
                    },
                    positiveText = "Delete",
                    negativeText = "Cancel",
                    isDestructive = true,
                    onPositive = {
                        val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
                        if (ok) refreshList()
                        else Toast.makeText(this, "Could not delete", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}
