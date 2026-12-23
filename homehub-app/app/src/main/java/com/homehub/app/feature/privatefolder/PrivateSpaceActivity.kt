package com.homehub.app.feature.privatefolder

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.animation.CycleInterpolator
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.IosDialogHelper
import com.homehub.app.MediaFile
import com.homehub.app.PhotoViewerActivity
import com.homehub.app.PlayerActivity
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import java.io.File

/**
 * Dedicated Private Space screen with:
 * - Sleek dark PIN Setup (Create -> Confirm) and Login screen
 * - Forgot PIN recovery via system device credential
 * - Simple, fast `.nomedia` hidden folder (`filesDir/private_vault/`)
 * - Instant thumbnail loading via `LruCache` and instant playback/viewing via `FileProvider`
 */
class PrivateSpaceActivity : BaseActivity() {

    private enum class PinState {
        CREATE_PIN,
        CONFIRM_PIN,
        ENTER_PIN
    }

    private lateinit var lockContainer: View
    private lateinit var contentContainer: View
    private lateinit var tvPinTitle: TextView
    private lateinit var tvPinSubtitle: TextView
    private lateinit var tvPinError: TextView
    private lateinit var tvForgotPin: TextView
    private lateinit var pinDotsRow: View
    private lateinit var pinDots: List<View>

    private lateinit var rvPrivateFiles: RecyclerView
    private lateinit var emptyPrivateView: View
    private lateinit var tvPrivateCount: TextView
    private lateinit var adapter: PrivateSpaceAdapter

    private var pinState: PinState = PinState.ENTER_PIN
    private var currentInput = StringBuilder()
    private var pendingFirstPin: String? = null
    private var privateFiles: List<MediaFile> = emptyList()
    private var activeProgressDialog: AlertDialog? = null
    private val pinEvalRunnable = Runnable { evaluateCompletedPin() }

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        importUrisWithProgress(uris)
    }

    private val deleteOriginalLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            Toast.makeText(this, "Original file(s) removed from Gallery", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Moved to Private Space (original kept in Gallery)", Toast.LENGTH_SHORT).show()
        }
    }

    private val confirmDeviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            PrivateFolderManager.clearPin(this)
            pendingFirstPin = null
            currentInput.clear()
            setPinState(PinState.CREATE_PIN)
            Toast.makeText(this, "Device verified! Create a new 4-digit PIN.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_private_space)

        val root = findViewById<View>(R.id.rootPrivateSpace)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bindViews()
        setupKeypad()
        setupPrivateGrid()

        val initialState = if (PrivateFolderManager.isPinSet(this)) {
            PinState.ENTER_PIN
        } else {
            PinState.CREATE_PIN
        }
        setPinState(initialState)
    }

    override fun onDestroy() {
        if (::pinDotsRow.isInitialized) pinDotsRow.removeCallbacks(pinEvalRunnable)
        runCatching { if (activeProgressDialog?.isShowing == true) activeProgressDialog?.dismiss() }
        activeProgressDialog = null
        if (::adapter.isInitialized) adapter.release()
        super.onDestroy()
    }

    private fun bindViews() {
        lockContainer = findViewById(R.id.lockContainer)
        contentContainer = findViewById(R.id.contentContainer)
        tvPinTitle = findViewById(R.id.tvPinTitle)
        tvPinSubtitle = findViewById(R.id.tvPinSubtitle)
        tvPinError = findViewById(R.id.tvPinError)
        tvForgotPin = findViewById(R.id.tvForgotPin)
        pinDotsRow = findViewById(R.id.pinDotsRow)
        pinDots = listOf(
            findViewById(R.id.pinDot1),
            findViewById(R.id.pinDot2),
            findViewById(R.id.pinDot3),
            findViewById(R.id.pinDot4)
        )

        findViewById<ImageButton>(R.id.btnLockBack).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btnPrivateBack).setOnClickListener { finish() }
        findViewById<View>(R.id.fabAddPrivate).setOnClickListener {
            pickFilesLauncher.launch(arrayOf("*/*"))
        }
        findViewById<ImageButton>(R.id.btnPrivateMore).setOnClickListener {
            showSpaceMenu()
        }

        tvForgotPin.setOnClickListener {
            handleForgotPin()
        }
    }

    private fun setupKeypad() {
        val digitIds = listOf(
            R.id.key0 to '0',
            R.id.key1 to '1',
            R.id.key2 to '2',
            R.id.key3 to '3',
            R.id.key4 to '4',
            R.id.key5 to '5',
            R.id.key6 to '6',
            R.id.key7 to '7',
            R.id.key8 to '8',
            R.id.key9 to '9'
        )
        digitIds.forEach { (id, ch) ->
            findViewById<Button>(id).setOnClickListener { onDigitPressed(ch) }
        }
        findViewById<Button>(R.id.keyBackspace).setOnClickListener {
            if (currentInput.isNotEmpty()) {
                currentInput.deleteCharAt(currentInput.length - 1)
                tvPinError.visibility = View.INVISIBLE
                updatePinDots()
            }
        }
        findViewById<Button>(R.id.keyResetStep).setOnClickListener {
            pinDotsRow.removeCallbacks(pinEvalRunnable)
            currentInput.clear()
            tvPinError.visibility = View.INVISIBLE
            if (pinState == PinState.CONFIRM_PIN) {
                pendingFirstPin = null
                setPinState(PinState.CREATE_PIN)
            } else {
                updatePinDots()
            }
        }
    }

    private fun setPinState(state: PinState) {
        pinState = state
        currentInput.clear()
        tvPinError.visibility = View.INVISIBLE
        updatePinDots()
        when (state) {
            PinState.CREATE_PIN -> {
                tvPinTitle.text = "Create a 4-digit PIN"
                tvPinSubtitle.text = "Protect your hidden photos, videos & files"
                tvForgotPin.visibility = View.GONE
            }
            PinState.CONFIRM_PIN -> {
                tvPinTitle.text = "Re-enter PIN to confirm"
                tvPinSubtitle.text = "Enter the same 4-digit PIN again"
                tvForgotPin.visibility = View.GONE
            }
            PinState.ENTER_PIN -> {
                tvPinTitle.text = "Enter your PIN"
                tvPinSubtitle.text = "Unlock Private Space"
                tvForgotPin.visibility = View.VISIBLE
            }
        }
    }

    private fun onDigitPressed(digit: Char) {
        if (currentInput.length >= 4) return
        currentInput.append(digit)
        tvPinError.visibility = View.INVISIBLE
        updatePinDots()
        if (currentInput.length == 4) {
            pinDotsRow.removeCallbacks(pinEvalRunnable)
            pinDotsRow.postDelayed(pinEvalRunnable, 120L)
        }
    }

    private fun updatePinDots() {
        val len = currentInput.length
        pinDots.forEachIndexed { idx, dot ->
            dot.setBackgroundResource(
                if (idx < len) R.drawable.pin_dot_filled else R.drawable.pin_dot_empty
            )
        }
    }

    private fun evaluateCompletedPin() {
        val entered = currentInput.toString()
        when (pinState) {
            PinState.CREATE_PIN -> {
                pendingFirstPin = entered
                setPinState(PinState.CONFIRM_PIN)
            }
            PinState.CONFIRM_PIN -> {
                if (entered == pendingFirstPin) {
                    PrivateFolderManager.setPin(this, entered)
                    pendingFirstPin = null
                    unlockPrivateSpace()
                } else {
                    pendingFirstPin = null
                    showPinError("PINs don't match. Create PIN again.")
                    setPinState(PinState.CREATE_PIN)
                    tvPinError.text = "PINs don't match. Try again."
                    tvPinError.visibility = View.VISIBLE
                }
            }
            PinState.ENTER_PIN -> {
                if (PrivateFolderManager.verifyPin(this, entered)) {
                    unlockPrivateSpace()
                } else {
                    showPinError("Incorrect PIN. Try again.")
                    currentInput.clear()
                    updatePinDots()
                }
            }
        }
    }

    private fun showPinError(msg: String) {
        tvPinError.text = msg
        tvPinError.visibility = View.VISIBLE
        pinDotsRow.animate()
            .translationX(16f)
            .setDuration(260L)
            .setInterpolator(CycleInterpolator(3f))
            .withEndAction { pinDotsRow.translationX = 0f }
            .start()
    }

    private fun handleForgotPin() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        @Suppress("DEPRECATION")
        val intent = km?.createConfirmDeviceCredentialIntent(
            "Reset Private Space PIN",
            "Verify your phone lock screen to reset Private Space PIN"
        )
        if (intent != null) {
            confirmDeviceCredentialLauncher.launch(intent)
        } else {
            IosDialogHelper.show(
                context = this,
                title = "Forgot PIN?",
                message = "No device lock screen (PIN/Fingerprint) is set on this phone to verify ownership.",
                positiveText = "OK"
            )
        }
    }

    private fun unlockPrivateSpace() {
        lockContainer.visibility = View.GONE
        contentContainer.visibility = View.VISIBLE
        loadPrivateFiles()
    }

    private fun setupPrivateGrid() {
        rvPrivateFiles = findViewById(R.id.rvPrivateFiles)
        emptyPrivateView = findViewById(R.id.emptyPrivateView)
        tvPrivateCount = findViewById(R.id.tvPrivateCount)

        adapter = PrivateSpaceAdapter(
            onItemClick = { file -> openPrivateFile(file) },
            onItemLongClick = { file -> showFileActions(file) }
        )

        rvPrivateFiles.layoutManager = GridLayoutManager(this, 3)
        rvPrivateFiles.adapter = adapter
    }

    private fun loadPrivateFiles() {
        Thread {
            val files = PrivateFolderManager.listMediaFiles(this)
            runOnUiThread {
                privateFiles = files
                adapter.submitList(files)
                tvPrivateCount.text = "${files.size} hidden item(s) • .nomedia protected"
                emptyPrivateView.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
                rvPrivateFiles.visibility = if (files.isEmpty()) View.GONE else View.VISIBLE
            }
        }.start()
    }

    private fun showProgressDialog(message: String): AlertDialog {
        val progressView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(48, 36, 48, 36)
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(ProgressBar(this@PrivateSpaceActivity))
            addView(TextView(this@PrivateSpaceActivity).apply {
                text = message
                setPadding(32, 0, 0, 0)
                textSize = 15f
            })
        }
        return AlertDialog.Builder(this)
            .setView(progressView)
            .setCancelable(false)
            .create()
            .also {
                activeProgressDialog = it
                if (!isFinishing && !isDestroyed) it.show()
            }
    }

    private fun safeDismissDialog(dialog: AlertDialog?) {
        if (isFinishing || isDestroyed) return
        runCatching { if (dialog?.isShowing == true) dialog.dismiss() }
        if (activeProgressDialog == dialog) activeProgressDialog = null
    }

    private fun importUrisWithProgress(uris: List<Uri>) {
        val dialog = showProgressDialog("Moving ${uris.size} file(s)...")
        Thread {
            var added = 0
            var deletedImmediately = 0
            var notDeleted = 0
            val pendingOsDelete = mutableListOf<Uri>()
            uris.forEach { uri ->
                if (PrivateFolderManager.copyUriToPrivate(this, uri) != null) {
                    added++
                    when (val res = PrivateFolderManager.tryDeleteSourceUri(this, uri)) {
                        is PrivateFolderManager.DeleteResult.Deleted -> deletedImmediately++
                        is PrivateFolderManager.DeleteResult.NeedsOsConfirm -> pendingOsDelete.add(res.mediaUri)
                        is PrivateFolderManager.DeleteResult.NotDeleted -> notDeleted++
                    }
                }
            }
            runOnUiThread {
                safeDismissDialog(dialog)
                if (isFinishing || isDestroyed) return@runOnUiThread
                loadPrivateFiles()
                if (pendingOsDelete.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    runCatching {
                        val pi = android.provider.MediaStore.createDeleteRequest(contentResolver, pendingOsDelete)
                        val req = androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()
                        deleteOriginalLauncher.launch(req)
                    }.onFailure {
                        Toast.makeText(this, "Copied $added item(s). Please delete original manually.", Toast.LENGTH_LONG).show()
                    }
                } else if (notDeleted > 0) {
                    Toast.makeText(this, "Added $added item(s). Original could not be auto-deleted by system.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Moved $deletedImmediately item(s) to Private Space", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun openPrivateFile(file: MediaFile) {
        val localFile = PrivateFolderManager.resolveLocalFile(file.viewUrl)
        if (localFile == null || !localFile.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            return
        }
        val authority = "${applicationContext.packageName}.provider"
        val contentUri = FileProvider.getUriForFile(this, authority, localFile)
        val uriStr = contentUri.toString()

        when (file.kind.lowercase()) {
            "image" -> {
                val photos = privateFiles.filter { it.kind.equals("image", ignoreCase = true) }
                val photoUris = ArrayList<String>(photos.size)
                val photoNames = ArrayList<String>(photos.size)
                var targetIdx = 0
                photos.forEachIndexed { _, item ->
                    val f = PrivateFolderManager.resolveLocalFile(item.viewUrl)
                    if (f != null && f.exists()) {
                        val u = FileProvider.getUriForFile(this, authority, f).toString()
                        if (item.viewUrl == file.viewUrl) targetIdx = photoUris.size
                        photoUris.add(u)
                        photoNames.add(item.name)
                    }
                }
                startActivity(Intent(this, PhotoViewerActivity::class.java).apply {
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_URLS, photoUris)
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_THUMBS, photoUris)
                    putStringArrayListExtra(PhotoViewerActivity.EXTRA_NAMES, photoNames)
                    putExtra(PhotoViewerActivity.EXTRA_INDEX, targetIdx)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            "video", "audio" -> {
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("EXTRA_VIDEO_URL", uriStr)
                    putExtra("EXTRA_VIDEO_TITLE", file.name)
                    putExtra("EXTRA_FILE_PATH", uriStr)
                    putExtra("EXTRA_VIDEO_SIZE", localFile.length())
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            else -> openExternalPrivateFile(localFile, contentUri, file.name)
        }
    }

    private fun openExternalPrivateFile(localFile: File, uri: Uri, displayName: String) {
        val ext = localFile.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, displayName)) }
            .onFailure { Toast.makeText(this, "No app found to open $displayName", Toast.LENGTH_SHORT).show() }
    }

    private fun showFileActions(file: MediaFile) {
        IosDialogHelper.showList(
            context = this,
            title = file.name,
            items = arrayOf("Export / Unhide to Gallery", "Delete Permanently")
        ) { which ->
            when (which) {
                0 -> exportSingleFile(file)
                1 -> {
                    IosDialogHelper.show(
                        context = this,
                        title = "Delete Permanently?",
                        message = "Remove ${file.name} from Private Space permanently?",
                        positiveText = "Delete",
                        negativeText = "Cancel",
                        isDestructive = true,
                        onPositive = {
                            Thread {
                                PrivateFolderManager.deletePrivateFile(file.viewUrl)
                                runOnUiThread {
                                    Toast.makeText(this, "Deleted ${file.name}", Toast.LENGTH_SHORT).show()
                                    loadPrivateFiles()
                                }
                            }.start()
                        }
                    )
                }
            }
        }
    }

    private fun exportSingleFile(file: MediaFile) {
        val dialog = showProgressDialog("Exporting ${file.name}...")
        Thread {
            val ok = PrivateFolderManager.exportToPublicGallery(this, file.viewUrl)
            runOnUiThread {
                safeDismissDialog(dialog)
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (ok) "Exported ${file.name} to Gallery/Downloads" else "Export failed",
                    Toast.LENGTH_SHORT
                ).show()
                loadPrivateFiles()
            }
        }.start()
    }

    private fun showSpaceMenu() {
        val options = arrayOf("Import Files", "Change PIN", "Export All to Gallery", "Lock Now")
        IosDialogHelper.showList(
            context = this,
            title = "Private Space",
            items = options
        ) { which ->
            when (which) {
                0 -> pickFilesLauncher.launch(arrayOf("*/*"))
                1 -> {
                    contentContainer.visibility = View.GONE
                    lockContainer.visibility = View.VISIBLE
                    pendingFirstPin = null
                    setPinState(PinState.CREATE_PIN)
                }
                2 -> {
                    if (privateFiles.isEmpty()) {
                        Toast.makeText(this, "No files to export", Toast.LENGTH_SHORT).show()
                        return@showList
                    }
                    val dialog = showProgressDialog("Exporting ${privateFiles.size} file(s)...")
                    Thread {
                        var count = 0
                        privateFiles.forEach { f ->
                            if (PrivateFolderManager.exportToPublicGallery(this, f.viewUrl)) count++
                        }
                        runOnUiThread {
                            safeDismissDialog(dialog)
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            Toast.makeText(this, "Exported $count item(s) to Gallery", Toast.LENGTH_SHORT).show()
                            loadPrivateFiles()
                        }
                    }.start()
                }
                3 -> {
                    contentContainer.visibility = View.GONE
                    lockContainer.visibility = View.VISIBLE
                    setPinState(PinState.ENTER_PIN)
                }
            }
        }
    }
}
