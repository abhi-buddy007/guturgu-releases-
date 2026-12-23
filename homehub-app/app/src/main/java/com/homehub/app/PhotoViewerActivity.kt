package com.homehub.app

import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.documentfile.provider.DocumentFile
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.core.util.Result
import com.homehub.app.feature.imagetools.data.local.MediaStoreSaver
import com.homehub.app.feature.imagetools.domain.model.ImageFormat
import com.homehub.app.feature.imagetools.domain.model.ImageResult
import com.homehub.app.feature.imagetools.presentation.ImageToolsActivity
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

class PhotoViewerActivity : AppCompatActivity() {

    private lateinit var viewerRoot: View
    private lateinit var vViewerBgGradient: View
    private lateinit var pager: RecyclerView
    private lateinit var topBar: LinearLayout
    private lateinit var bottomContainer: LinearLayout
    private lateinit var tvPhotoTitle: TextView
    private lateinit var tvPhotoCounter: TextView
    private lateinit var ivActionFavorite: ImageView

    private lateinit var pagerAdapter: PhotoPagerAdapter

    private val imageUrls = arrayListOf<String>()
    private val thumbUrls = arrayListOf<String>()
    private val names = arrayListOf<String>()
    private var selected = 0
    private var isUiVisible = true

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val favoritePrefs by lazy {
        getSharedPreferences("homehub_photo_favorites", Context.MODE_PRIVATE)
    }

    private val pickDownloadFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            downloadCurrentImageToSafFolder(treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_photo_viewer)

        val u = intent.getStringArrayListExtra(EXTRA_URLS)
            ?: intent.getStringArrayExtra(EXTRA_URLS)?.let { ArrayList(it.toList()) }
        val t = intent.getStringArrayListExtra(EXTRA_THUMBS)
            ?: intent.getStringArrayExtra(EXTRA_THUMBS)?.let { ArrayList(it.toList()) }
        val n = intent.getStringArrayListExtra(EXTRA_NAMES)
            ?: intent.getStringArrayExtra(EXTRA_NAMES)?.let { ArrayList(it.toList()) }
        if (u != null) imageUrls.addAll(u)
        if (t != null) thumbUrls.addAll(t)
        if (n != null) names.addAll(n)
        if (imageUrls.isEmpty()) {
            finish()
            return
        }

        selected = savedInstanceState?.getInt(STATE_SELECTED_INDEX)
            ?: intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(imageUrls.indices)
        isUiVisible = savedInstanceState?.getBoolean(STATE_UI_VISIBLE, true) ?: true

        bindViews()
        applyEdgeToEdgeInsets()
        setupPagers()
        setupActions()

        pager.scrollToPosition(selected)
        updateSelection(selected)
        applyUiVisibility(visible = isUiVisible, animate = false)
        pager.post {
            if (!isFinishing && !isDestroyed && isUiVisible) {
                applyUiVisibility(visible = true, animate = false)
            }
        }

        if (DeviceUtils.isTv(this)) {
            findViewById<View?>(R.id.btnActionMore)?.visibility = View.GONE
            findViewById<View?>(R.id.btnGoogleLens)?.visibility = View.GONE
            viewerRoot.isFocusable = true
            viewerRoot.isFocusableInTouchMode = true
            viewerRoot.requestFocus()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED_INDEX, selected)
        outState.putBoolean(STATE_UI_VISIBLE, isUiVisible)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, R.anim.gallery_zoom_out)
    }

    private fun bindViews() {
        viewerRoot = findViewById(R.id.viewerRoot)
        vViewerBgGradient = findViewById(R.id.vViewerBgGradient)
        pager = findViewById(R.id.photoPager)
        topBar = findViewById(R.id.topBar)
        bottomContainer = findViewById(R.id.bottomContainer)
        tvPhotoTitle = findViewById(R.id.tvPhotoTitle)
        tvPhotoCounter = findViewById(R.id.tvPhotoCounter)
        ivActionFavorite = findViewById(R.id.ivActionFavorite)
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTopPad = dp(8)
        val baseBottomPad = dp(4)
        ViewCompat.setOnApplyWindowInsetsListener(viewerRoot) { _, insets ->
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(dp(6), baseTopPad + bars.top, dp(8), dp(12))
            bottomContainer.setPadding(0, dp(12), 0, baseBottomPad + bars.bottom)
            insets
        }
    }

    private fun setupPagers() {
        pager.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        pagerAdapter = PhotoPagerAdapter(
            urls = imageUrls,
            thumbUrls = thumbUrls,
            uiFitProvider = { computeUiFitParams() },
            onSingleTap = { toggleUiVisibility() },
            onDragProgress = { progress ->
                val bgAlpha = ((1f - progress) * 255).toInt().coerceIn(0, 255)
                viewerRoot.setBackgroundColor(Color.argb(bgAlpha, 0, 0, 0))
                val uiAlpha = (1f - progress * 2.5f).coerceIn(0f, 1f)
                topBar.alpha = uiAlpha
                bottomContainer.alpha = uiAlpha
            },
            onSwipeDismiss = {
                finish()
            }
        )
        pager.adapter = pagerAdapter
        (pager as? PhotoViewSafeRecyclerView)?.apply {
            onDragProgress = { progress ->
                val bgAlpha = ((1f - progress) * 255).toInt().coerceIn(0, 255)
                viewerRoot.setBackgroundColor(Color.argb(bgAlpha, 0, 0, 0))
                val uiAlpha = (1f - progress * 2.5f).coerceIn(0f, 1f)
                topBar.alpha = uiAlpha
                bottomContainer.alpha = uiAlpha
            }
            onSwipeDismiss = {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, android.R.anim.fade_out)
            }
        }
        PagerSnapHelper().attachToRecyclerView(pager)

        pager.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val manager = recyclerView.layoutManager as LinearLayoutManager
                    val index = manager.findFirstCompletelyVisibleItemPosition().takeIf { it >= 0 }
                        ?: manager.findFirstVisibleItemPosition()
                    if (index >= 0) updateSelection(index)
                }
            }
        })
    }

    private fun setupActions() {
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnGoogleLens).setOnClickListener { openInGoogleLens() }
        findViewById<View>(R.id.btnActionShare).setOnClickListener { shareCurrentImage() }
        findViewById<View>(R.id.btnActionFavorite).setOnClickListener { toggleFavorite() }
        findViewById<View>(R.id.btnActionEdit).setOnClickListener { openCurrentInImageEditor() }
        findViewById<View>(R.id.btnActionDelete).setOnClickListener { confirmDeleteCurrent() }
        findViewById<View>(R.id.btnActionMore).setOnClickListener { showToolsMenu() }
    }

    private val dateTimeCache = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, String>>()
    private val metadataExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun updateSelection(index: Int) {
        if (imageUrls.isEmpty()) return
        selected = index.coerceIn(imageUrls.indices)
        val cached = dateTimeCache[selected]
        if (cached != null) {
            tvPhotoTitle.text = cached.first
            tvPhotoCounter.text = cached.second
        } else {
            val quick = parseDateTimeFromName(names.getOrNull(selected).orEmpty())
            if (quick != null) {
                dateTimeCache[selected] = quick
                tvPhotoTitle.text = quick.first
                tvPhotoCounter.text = quick.second
            } else {
                tvPhotoTitle.text = "Photo"
                tvPhotoCounter.text = "${selected + 1} of ${imageUrls.size}"
            }
            resolvePhotoDateTimeAsync(selected)
        }
        updateFavoriteIcon()

        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        PhotoBitmapLoader.preload(this, imageUrls.getOrNull(selected + 1), w, h)
        PhotoBitmapLoader.preload(this, imageUrls.getOrNull(selected - 1), w, h)
        PhotoBitmapLoader.preload(this, imageUrls.getOrNull(selected + 2), w, h)
    }

    private fun toggleUiVisibility() {
        isUiVisible = !isUiVisible
        applyUiVisibility(visible = isUiVisible, animate = true)
    }

    private fun computeUiFitParams(): Triple<Float, Float, Float> {
        // Pager is constrained between topBar & bottomContainer when UI is visible,
        // so images fill maximum space without boxed downscaling.
        return Triple(1.0f, 0f, 0f)
    }

    private fun applyUiVisibility(visible: Boolean, animate: Boolean) {
        val insetsController = WindowCompat.getInsetsController(window, viewerRoot)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }

        val targetBgGradAlpha = if (visible) 1f else 0f

        // Cancel any in-flight overlay animation; never relayout photoPager (zero jitter/lag).
        topBar.animate().cancel()
        bottomContainer.animate().cancel()
        vViewerBgGradient.animate().cancel()

        if (!animate) {
            topBar.visibility = if (visible) View.VISIBLE else View.GONE
            bottomContainer.visibility = if (visible) View.VISIBLE else View.GONE
            topBar.alpha = if (visible) 1f else 0f
            bottomContainer.alpha = if (visible) 1f else 0f
            vViewerBgGradient.alpha = targetBgGradAlpha
            return
        }

        val duration = 100L
        vViewerBgGradient.animate().alpha(targetBgGradAlpha).setDuration(duration).start()

        if (visible) {
            topBar.visibility = View.VISIBLE
            bottomContainer.visibility = View.VISIBLE
            topBar.animate().alpha(1f).setDuration(duration).start()
            bottomContainer.animate().alpha(1f).setDuration(duration).start()
        } else {
            topBar.animate()
                .alpha(0f)
                .setDuration(duration)
                .withEndAction { if (!isUiVisible) topBar.visibility = View.GONE }
                .start()
            bottomContainer.animate()
                .alpha(0f)
                .setDuration(duration)
                .withEndAction { if (!isUiVisible) bottomContainer.visibility = View.GONE }
                .start()
        }
    }

    private fun resolvePhotoDateTimeAsync(index: Int) {
        val url = imageUrls.getOrNull(index) ?: return
        val name = names.getOrNull(index).orEmpty()
        metadataExecutor.execute {
            val resolved = resolvePhotoDateTime(url, name)
            if (resolved != null) {
                dateTimeCache[index] = resolved
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && selected == index) {
                        tvPhotoTitle.text = resolved.first
                        tvPhotoCounter.text = resolved.second
                    }
                }
            }
        }
    }

    private fun resolvePhotoDateTime(url: String, name: String): Pair<String, String>? {
        // 1. Local content:// or file:// MediaStore / File / EXIF timestamp
        if (url.startsWith("content://") || url.startsWith("file://") || url.startsWith("/")) {
            val uri = if (url.startsWith("/")) Uri.fromFile(File(url)) else Uri.parse(url)
            var tsMillis = 0L
            if (uri.scheme == "content") {
                runCatching {
                    contentResolver.query(
                        uri,
                        arrayOf(
                            android.provider.MediaStore.MediaColumns.DATE_TAKEN,
                            android.provider.MediaStore.MediaColumns.DATE_MODIFIED
                        ),
                        null,
                        null,
                        null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            val taken = c.getLong(0)
                            val modifiedSec = c.getLong(1)
                            tsMillis = when {
                                taken > 0L -> taken
                                modifiedSec > 0L -> modifiedSec * 1000L
                                else -> 0L
                            }
                        }
                    }
                }
            } else if (uri.scheme == "file") {
                val f = uri.path?.let { File(it) }
                if (f != null && f.exists()) {
                    tsMillis = f.lastModified()
                }
            }
            if (tsMillis > 0L) {
                return formatDateTimePair(tsMillis)
            }
        }

        // 2. Filename pattern (e.g. Screenshot_20261204_170840.jpg / IMG_20261129_215524.jpg)
        parseDateTimeFromName(name)?.let { return it }

        // 3. HTTP Last-Modified header for remote/HomeHub server photos
        if (url.startsWith("http://") || url.startsWith("https://")) {
            runCatching {
                val req = okhttp3.Request.Builder().url(url).head().build()
                PhotoBitmapLoader.getClient(this).newCall(req).execute().use { resp ->
                    val lm = resp.header("Last-Modified")
                    if (!lm.isNullOrBlank()) {
                        val parsed = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                            .parse(lm)?.time
                        if (parsed != null && parsed > 0L) {
                            return formatDateTimePair(parsed)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun parseDateTimeFromName(name: String): Pair<String, String>? {
        val m = Regex("""(20\d{2})[-_]?(\d{2})[-_]?(\d{2})(?:[-_T ](\d{2})[:_]?(\d{2}))?""")
            .find(name) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = (m.groupValues[2].toIntOrNull() ?: return null) - 1
        val d = m.groupValues[3].toIntOrNull() ?: return null
        if (mo !in 0..11 || d !in 1..31) return null
        val cal = java.util.Calendar.getInstance().apply {
            set(y, mo, d, m.groupValues[4].toIntOrNull() ?: 0, m.groupValues[5].toIntOrNull() ?: 0, 0)
        }
        val dateStr = java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault()).format(cal.time)
        val timeStr = if (m.groupValues[4].isNotEmpty() && m.groupValues[5].isNotEmpty()) {
            java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(cal.time)
        } else {
            "${selected + 1} of ${imageUrls.size}"
        }
        return dateStr to timeStr
    }

    private fun formatDateTimePair(millis: Long): Pair<String, String> {
        val dt = java.util.Date(millis)
        val dateStr = java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault()).format(dt)
        val timeStr = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(dt)
        return dateStr to timeStr
    }

    private fun toggleFavorite() {
        val url = imageUrls.getOrNull(selected) ?: return
        val next = !favoritePrefs.getBoolean(url, false)
        favoritePrefs.edit().putBoolean(url, next).apply()
        updateFavoriteIcon()
    }

    private fun updateFavoriteIcon() {
        val url = imageUrls.getOrNull(selected) ?: return
        val isFav = favoritePrefs.getBoolean(url, false)
        ivActionFavorite.setImageResource(if (isFav) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
        ivActionFavorite.setColorFilter(if (isFav) Color.parseColor("#EF4444") else Color.WHITE)
    }

    private fun openInGoogleLens() {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected) ?: "photo_${selected + 1}.jpg"
        ioExecutor.execute {
            val file = cacheImageToFile(url, name)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    IosDialogHelper.show(
                        context = this,
                        title = "Google Lens",
                        message = "Could not prepare this photo for Google Lens."
                    )
                    return@runOnUiThread
                }
                val contentUri = FileProvider.getUriForFile(this, "$packageName.provider", file)
                val lensIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "image/*")
                    setPackage("com.google.ar.lens")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(lensIntent)
                } catch (_: android.content.ActivityNotFoundException) {
                    val googleAppIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(contentUri, "image/*")
                        setPackage("com.google.android.googlequicksearchbox")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        startActivity(googleAppIntent)
                    } catch (_: Exception) {
                        // Some Lens builds accept ACTION_SEND instead of ACTION_VIEW
                        val sendLens = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, contentUri)
                            setPackage("com.google.ar.lens")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        try {
                            startActivity(sendLens)
                        } catch (_: Exception) {
                            android.widget.Toast.makeText(
                                this,
                                "Google Lens app not found",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        }
    }

    private fun showToolsMenu() {
        val anchor = findViewById<View>(R.id.btnActionMore)
        val contentView = layoutInflater.inflate(R.layout.popup_viewer_more_menu, null)
        val popup = android.widget.PopupWindow(
            contentView,
            dp(210),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            elevation = dp(10).toFloat()
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }

        val toastAction: (Int, String) -> Unit = { id, label ->
            contentView.findViewById<View>(id).setOnClickListener {
                popup.dismiss()
                android.widget.Toast.makeText(this, "$label clicked", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        toastAction(R.id.menuMoveToAlbum, "Move to album")
        toastAction(R.id.menuCopyToAlbum, "Copy to album")
        toastAction(R.id.menuRename, "Rename")
        contentView.findViewById<View>(R.id.menuConvertToPdf).setOnClickListener {
            popup.dismiss()
            openCurrentInImageTools("image/*")
        }
        contentView.findViewById<View>(R.id.menuSetAsWallpaper).setOnClickListener {
            popup.dismiss()
            setCurrentAsWallpaper()
        }
        toastAction(R.id.menuSetAsAvatar, "Set as contact avatar")
        toastAction(R.id.menuSetAsPrivate, "Set as private")
        contentView.findViewById<View>(R.id.menuDetails).setOnClickListener {
            popup.dismiss()
            val name = names.getOrNull(selected)?.ifBlank { "Photo" } ?: "Photo"
            val dateInfo = "${tvPhotoTitle.text} • ${tvPhotoCounter.text}"
            IosDialogHelper.show(this, "Details", "$name\n$dateInfo")
        }

        contentView.measure(
            View.MeasureSpec.makeMeasureSpec(dp(210), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupW = contentView.measuredWidth
        val popupH = contentView.measuredHeight
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val x = (loc[0] + anchor.width - popupW - dp(8)).coerceAtLeast(dp(12))
        val y = (loc[1] - popupH - dp(8)).coerceAtLeast(dp(24))
        popup.showAtLocation(viewerRoot, android.view.Gravity.NO_GRAVITY, x, y)
    }

    private fun openCurrentInImageEditor() {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected) ?: "photo_${selected + 1}.jpg"
        ioExecutor.execute {
            val file = cacheImageToFile(url, name)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    IosDialogHelper.show(
                        context = this,
                        title = "Image Unavailable",
                        message = "Could not load this image for editing right now."
                    )
                    return@runOnUiThread
                }
                val contentUri = FileProvider.getUriForFile(this, "$packageName.provider", file)
                val intent = Intent(this, com.homehub.app.feature.imagetools.presentation.ImageEditorActivity::class.java).apply {
                    putExtra(com.homehub.app.feature.imagetools.presentation.ImageEditorActivity.EXTRA_IMAGE_URI, contentUri.toString())
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
            }
        }
    }

    private fun openCurrentInImageTools(mimeType: String) {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected) ?: "photo_${selected + 1}.jpg"
        ioExecutor.execute {
            val file = cacheImageToFile(url, name)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    IosDialogHelper.show(
                        context = this,
                        title = "Image Unavailable",
                        message = "Could not load this image for editing right now."
                    )
                    return@runOnUiThread
                }
                val contentUri = FileProvider.getUriForFile(this, "$packageName.provider", file)
                val intent = Intent(this, ImageToolsActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
            }
        }
    }

    private fun confirmAndDownloadCurrentImage() {
        val name = names.getOrNull(selected)?.ifBlank { "photo_${selected + 1}.jpg" } ?: "photo.jpg"
        val options = arrayOf(
            "Save to Pictures/GuturGu/",
            "Save to Downloads/GuturGu/",
            "Choose Custom Folder..."
        )
        IosDialogHelper.showList(
            context = this,
            title = "Download \"$name\"?",
            items = options
        ) { which ->
            when (which) {
                0 -> downloadCurrentImage()
                1 -> downloadCurrentImageToDownloads()
                2 -> pickDownloadFolderLauncher.launch(null)
            }
        }
    }

    private fun downloadCurrentImageToDownloads() {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected)?.ifBlank { "photo_${selected + 1}.jpg" } ?: "photo_${selected + 1}.jpg"
        val ext = name.substringAfterLast('.', "jpg").lowercase()
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        ioExecutor.execute {
            val bytes = fetchRawBytes(url)
            if (bytes == null || bytes.isEmpty()) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    IosDialogHelper.show(this, "Download Failed", "Could not download image.")
                }
                return@execute
            }
            val savedOk = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GuturGu")
                    }
                    val destUri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: return@runCatching false
                    contentResolver.openOutputStream(destUri)?.use { it.write(bytes) } ?: return@runCatching false
                    true
                } else {
                    @Suppress("DEPRECATION")
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "GuturGu")
                    if (!dir.exists()) dir.mkdirs()
                    File(dir, name).writeBytes(bytes)
                    true
                }
            }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (savedOk) {
                    IosDialogHelper.show(this, "Saved to Downloads", "$name\nLocation: Downloads/GuturGu/")
                } else {
                    IosDialogHelper.show(this, "Download Failed", "Could not save image to Downloads.")
                }
            }
        }
    }

    private fun downloadCurrentImageToSafFolder(treeUri: Uri) {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected)?.ifBlank { "photo_${selected + 1}.jpg" } ?: "photo_${selected + 1}.jpg"
        val ext = name.substringAfterLast('.', "jpg").lowercase()
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        ioExecutor.execute {
            val bytes = fetchRawBytes(url)
            if (bytes == null || bytes.isEmpty()) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    IosDialogHelper.show(this, "Download Failed", "Could not download image.")
                }
                return@execute
            }
            val savedOk = runCatching {
                val root = DocumentFile.fromTreeUri(this, treeUri) ?: return@runCatching false
                val doc = root.createFile(mime, name) ?: return@runCatching false
                contentResolver.openOutputStream(doc.uri)?.use { it.write(bytes) } ?: return@runCatching false
                true
            }.getOrDefault(false)
            val folderName = LocalMediaScanner.getFolderDisplayName(this, treeUri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (savedOk) {
                    IosDialogHelper.show(this, "Saved to Folder", "$name\nLocation: $folderName")
                } else {
                    IosDialogHelper.show(this, "Download Failed", "Could not save image to selected folder.")
                }
            }
        }
    }

    private fun downloadCurrentImage() {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected) ?: "photo_${selected + 1}.jpg"
        ioExecutor.execute {
            val bytes = fetchRawBytes(url)
            if (bytes == null || bytes.isEmpty()) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    IosDialogHelper.show(this, "Download Failed", "Could not download image.")
                }
                return@execute
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val ext = name.substringAfterLast('.', "").lowercase()
            val format = when (ext) {
                "png" -> ImageFormat.PNG
                "webp" -> ImageFormat.WEBP
                else -> ImageFormat.JPG
            }
            val saved = MediaStoreSaver(this).save(
                ImageResult(
                    bytes = bytes,
                    format = format,
                    width = bounds.outWidth.coerceAtLeast(1),
                    height = bounds.outHeight.coerceAtLeast(1)
                )
            )
            runOnUiThread {
                when (saved) {
                    is Result.Success -> IosDialogHelper.show(
                        this,
                        "Saved to Gallery",
                        "${saved.data.outputFileName ?: name}\nLocation: Pictures/GuturGu/"
                    )
                    is Result.Error -> IosDialogHelper.show(this, "Download Failed", saved.message)
                    is Result.Loading -> Unit
                }
            }
        }
    }

    private fun shareCurrentImage() {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected) ?: "photo_${selected + 1}.jpg"
        ioExecutor.execute {
            val file = cacheImageToFile(url, name)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    IosDialogHelper.show(this, "Share Failed", "Unable to prepare image for sharing.")
                    return@runOnUiThread
                }
                val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/*"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "Share Photo"))
            }
        }
    }

    private fun setCurrentAsWallpaper() {
        val url = imageUrls.getOrNull(selected) ?: return
        ioExecutor.execute {
            val bmp = PhotoBitmapLoader.fetchAndDecode(
                this,
                url,
                resources.displayMetrics.widthPixels,
                resources.displayMetrics.heightPixels
            )
            val success = if (bmp != null) {
                try {
                    WallpaperManager.getInstance(this).setBitmap(bmp)
                    true
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (success) {
                    IosDialogHelper.show(this, "Wallpaper Updated", "Home/lock screen wallpaper updated.")
                } else {
                    IosDialogHelper.show(this, "Wallpaper Failed", "Could not set wallpaper for this image.")
                }
            }
        }
    }

    private var pendingDeleteIndex = -1
    private val deleteRequestLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && pendingDeleteIndex in imageUrls.indices) {
            removePhotoAt(pendingDeleteIndex)
            android.widget.Toast.makeText(this, "Photo deleted from phone", android.widget.Toast.LENGTH_SHORT).show()
        }
        pendingDeleteIndex = -1
    }

    private fun removePhotoAt(index: Int) {
        if (index !in imageUrls.indices) return
        imageUrls.removeAt(index)
        if (index in thumbUrls.indices) thumbUrls.removeAt(index)
        if (index in names.indices) names.removeAt(index)
        if (imageUrls.isEmpty()) {
            finish()
        } else {
            val nextIdx = index.coerceIn(imageUrls.indices)
            pagerAdapter.notifyDataSetChanged()
            pager.scrollToPosition(nextIdx)
            updateSelection(nextIdx)
        }
    }

    private fun confirmDeleteCurrent() {
        val url = imageUrls.getOrNull(selected) ?: return
        val name = names.getOrNull(selected) ?: "this photo"
        if (url.startsWith("content://")) {
            val res = com.homehub.app.feature.guest.GuestMediaRepository.deleteLocalUris(this, listOf(Uri.parse(url)))
            if (res.pendingIntent != null) {
                pendingDeleteIndex = selected
                deleteRequestLauncher.launch(
                    androidx.activity.result.IntentSenderRequest.Builder(res.pendingIntent.intentSender).build()
                )
            } else if (res.deletedImmediately > 0) {
                removePhotoAt(selected)
                android.widget.Toast.makeText(this, "Photo deleted", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        IosDialogHelper.show(
            context = this,
            title = "Remove from Viewer",
            message = "Remove $name from the current preview list?",
            positiveText = "Remove",
            negativeText = "Cancel",
            isDestructive = true,
            onPositive = { removePhotoAt(selected) }
        )
    }

    private fun cacheImageToFile(url: String, fileName: String): File? {
        return try {
            val dir = File(cacheDir, "shared_photos").apply { mkdirs() }
            val safeName = File(fileName).name.ifBlank { "photo.jpg" }
            val outFile = File(dir, safeName)

            val bytes = fetchRawBytes(url)
            if (bytes != null && bytes.isNotEmpty()) {
                FileOutputStream(outFile).use { it.write(bytes) }
                return outFile
            }

            val memBmp = PhotoBitmapLoader.getFromMemory(url) ?: return null
            FileOutputStream(outFile).use { memBmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            outFile
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchRawBytes(url: String): ByteArray? {
        return try {
            if (url.startsWith("content://") || url.startsWith("file://")) {
                return contentResolver.openInputStream(Uri.parse(url))?.use { it.readBytes() }
            }
            val request = okhttp3.Request.Builder().url(url).build()
            PhotoBitmapLoader.getClient(this).newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.bytes()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (selected > 0) {
                    val prev = selected - 1
                    pager.smoothScrollToPosition(prev)
                    updateSelection(prev)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (selected < imageUrls.lastIndex) {
                    val next = selected + 1
                    pager.smoothScrollToPosition(next)
                    updateSelection(next)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                toggleUiVisibility()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (DeviceUtils.isTv(this)) {
                    if (!isUiVisible) applyUiVisibility(visible = true, animate = true)
                    findViewById<View?>(R.id.bottomActionBar)?.requestFocus()
                    true
                } else {
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (DeviceUtils.isTv(this)) {
                    viewerRoot.requestFocus()
                    true
                } else {
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_BACK -> {
                finish()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    companion object {
        const val EXTRA_URLS = "photo_urls"
        const val EXTRA_THUMBS = "photo_thumbs"
        const val EXTRA_NAMES = "photo_names"
        const val EXTRA_INDEX = "photo_index"
        private const val STATE_SELECTED_INDEX = "state_selected_index"
        private const val STATE_UI_VISIBLE = "state_ui_visible"
    }
}

object PhotoBitmapLoader {
    private val executor = Executors.newFixedThreadPool(4)
    private val videoFrameExecutor = Executors.newSingleThreadExecutor()
    private val maxCacheBytes: Int by lazy {
        val maxMem = Runtime.getRuntime().maxMemory().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        (maxMem / 10).coerceIn(8 * 1024 * 1024, 24 * 1024 * 1024)
    }
    private val memoryCache = object : android.util.LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private var okHttpClient: okhttp3.OkHttpClient? = null

    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            memoryCache.evictAll()
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            memoryCache.trimToSize(memoryCache.maxSize() / 2)
        }
    }

    fun getClient(context: Context): okhttp3.OkHttpClient {
        return okHttpClient ?: synchronized(this) {
            okHttpClient ?: okhttp3.OkHttpClient.Builder()
                .socketFactory(ClientSessionManager.wifiSocketFactory)
                .cache(okhttp3.Cache(File(context.cacheDir, "img_disk_cache"), 128 * 1024 * 1024))
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(8, 5, java.util.concurrent.TimeUnit.MINUTES))
                .addInterceptor { chain ->
                    val original = chain.request()
                    val activePin = ClientSessionManager.pin
                    val req = if (!activePin.isNullOrBlank() && original.header("X-Session-Pin") == null) {
                        original.newBuilder().addHeader("X-Session-Pin", activePin).build()
                    } else {
                        original
                    }
                    chain.proceed(req)
                }
                .build().also { okHttpClient = it }
        }
    }

    private fun keyFor(url: String, targetWidth: Int, targetHeight: Int): String =
        "$url@${targetWidth}x${targetHeight}"

    fun getFromMemory(url: String, targetWidth: Int = 0, targetHeight: Int = 0): Bitmap? {
        if (url.isBlank()) return null
        if (targetWidth > 0 && targetHeight > 0) {
            memoryCache.get(keyFor(url, targetWidth, targetHeight))?.let { return it }
        }
        return memoryCache.get(url)
    }

    fun preload(context: Context, url: String?, targetWidth: Int, targetHeight: Int) {
        if (url.isNullOrBlank()) return
        val cacheKey = keyFor(url, targetWidth, targetHeight)
        if (memoryCache.get(cacheKey) != null) return
        executor.execute {
            fetchAndDecode(context, url, targetWidth, targetHeight)
        }
    }

    fun load(
        view: ImageView,
        fullUrl: String,
        thumbUrl: String?,
        targetWidth: Int,
        targetHeight: Int,
        videoFallbackUrl: String? = null
    ) {
        view.tag = fullUrl
        val fullKey = keyFor(fullUrl, targetWidth, targetHeight)
        val thumbKey = if (!thumbUrl.isNullOrBlank()) keyFor(thumbUrl, 360, 360) else null

        memoryCache.get(fullKey)?.let {
            view.setImageBitmap(it)
            return
        }

        val cachedThumb = thumbKey?.let { memoryCache.get(it) }
        if (cachedThumb != null) {
            view.setImageBitmap(cachedThumb)
        } else {
            view.setImageDrawable(null)
        }

        executor.execute {
            if (view.tag != fullUrl) return@execute
            if (!thumbUrl.isNullOrBlank() && cachedThumb == null && memoryCache.get(fullKey) == null) {
                val thumbBmp = fetchAndDecode(view.context, thumbUrl, 360, 360)
                if (thumbBmp != null) {
                    view.post {
                        if (view.tag == fullUrl && memoryCache.get(fullKey) == null) {
                            view.setImageBitmap(thumbBmp)
                        }
                    }
                }
            }

            if (view.tag != fullUrl) return@execute
            val fullBmp = fetchAndDecode(view.context, fullUrl, targetWidth, targetHeight)
            if (fullBmp != null) {
                view.post {
                    if (view.tag == fullUrl) {
                        view.setImageBitmap(fullBmp)
                    }
                }
            } else if (!videoFallbackUrl.isNullOrBlank()) {
                videoFrameExecutor.execute {
                    if (view.tag != fullUrl) return@execute
                    val frameBmp = fetchVideoFrame(fullKey, videoFallbackUrl, targetWidth, targetHeight)
                    if (frameBmp != null) {
                        view.post {
                            if (view.tag == fullUrl) {
                                view.setImageBitmap(frameBmp)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun fetchVideoFrame(
        cacheKey: String,
        videoUrl: String,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap? {
        memoryCache.get(cacheKey)?.let { return it }
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            val headers = mutableMapOf<String, String>()
            val activePin = ClientSessionManager.pin
            if (!activePin.isNullOrBlank()) {
                headers["X-Session-Pin"] = activePin
            }
            retriever.setDataSource(videoUrl, headers)
            val raw = retriever.getFrameAtTime(2_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (raw != null) {
                val maxDim = maxOf(targetWidth, targetHeight).coerceAtLeast(240)
                val bmp = if (raw.width > maxDim || raw.height > maxDim) {
                    val scale = maxDim.toFloat() / maxOf(raw.width, raw.height)
                    val w = (raw.width * scale).toInt().coerceAtLeast(1)
                    val h = (raw.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(raw, w, h, true).also {
                        if (it != raw) raw.recycle()
                    }
                } else {
                    raw
                }
                memoryCache.put(cacheKey, bmp)
                bmp
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    fun fetchAndDecode(
        context: Context,
        url: String,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap? {
        if (url.isBlank()) return null
        val cacheKey = "$url@${targetWidth}x${targetHeight}"
        memoryCache.get(cacheKey)?.let { return it }

        try {
            if (url.startsWith("file://") || url.startsWith("content://")) {
                val uri = Uri.parse(url)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val opened = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                    true
                } ?: false
                if (!opened) return null
                var sample = 1
                val reqW = if (targetWidth > 0) targetWidth else 1080
                val reqH = if (targetHeight > 0) targetHeight else 1920
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    while ((bounds.outWidth / sample) > reqW * 1.5 || (bounds.outHeight / sample) > reqH * 1.5) {
                        sample *= 2
                    }
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample.coerceAtLeast(1)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                }
                if (bmp != null) memoryCache.put(cacheKey, bmp)
                return bmp
            }

            val client = getClient(context)
            val request = okhttp3.Request.Builder()
                .url(url)
                .header("Accept", "image/webp,image/jpeg,image/png,*/*")
                .build()
            val bytes = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null

                val contentType = response.header("Content-Type")?.lowercase() ?: ""
                if (contentType.startsWith("video/") || contentType.startsWith("audio/") || contentType.startsWith("application/")) {
                    return null
                }

                val contentLength = response.body?.contentLength() ?: 0L
                if (contentLength > 12 * 1024 * 1024L) {
                    return null
                }

                response.body?.bytes()
            } ?: return null
            if (bytes.isEmpty()) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)

            var sample = 1
            val reqW = if (targetWidth > 0) targetWidth else 1080
            val reqH = if (targetHeight > 0) targetHeight else 1920
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                while ((bounds.outWidth / sample) > reqW * 1.2 || (bounds.outHeight / sample) > reqH * 1.2) {
                    sample *= 2
                }
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sample.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
            if (bitmap != null) {
                memoryCache.put(cacheKey, bitmap)
            }
            return bitmap
        } catch (_: OutOfMemoryError) {
            memoryCache.evictAll()
            System.gc()
            return null
        } catch (_: Exception) {
            return null
        }
    }
}

class PhotoViewSafeRecyclerView @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null
) : RecyclerView(context, attrs) {

    var onDragProgress: ((Float) -> Unit)? = null
    var onSwipeDismiss: (() -> Unit)? = null

    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var isVerticalDismiss = false
    private var activeDismissView: View? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.pointerCount > 1) {
            isVerticalDismiss = false
            return false
        }
        val child = findChildViewUnder(ev.x, ev.y) as? com.github.chrisbanes.photoview.PhotoView
        if (child != null && child.scale > 1.05f) {
            isVerticalDismiss = false
            return false
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                isVerticalDismiss = false
                activeDismissView = child
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (child != null && kotlin.math.abs(dy) > touchSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.25f) {
                    isVerticalDismiss = true
                    activeDismissView = child
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isVerticalDismiss = false
                activeDismissView = null
            }
        }

        return try {
            super.onInterceptTouchEvent(ev)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (isVerticalDismiss) {
            val target = activeDismissView
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.y - downY
                    target?.translationY = dy
                    val progress = (kotlin.math.abs(dy) / (height.coerceAtLeast(1) * 0.35f)).coerceIn(0f, 1f)
                    onDragProgress?.invoke(progress)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = ev.y - downY
                    val threshold = height * 0.16f
                    if (kotlin.math.abs(dy) > threshold) {
                        val endY = if (dy >= 0f) height.toFloat() else -height.toFloat()
                        target?.animate()
                            ?.translationY(endY)
                            ?.alpha(0f)
                            ?.setDuration(180L)
                            ?.withEndAction { onSwipeDismiss?.invoke() }
                            ?.start() ?: onSwipeDismiss?.invoke()
                    } else {
                        target?.animate()?.translationY(0f)?.setDuration(180L)?.start()
                        onDragProgress?.invoke(0f)
                    }
                    isVerticalDismiss = false
                    activeDismissView = null
                    return true
                }
            }
        }
        return try {
            super.onTouchEvent(ev)
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}

private class PhotoPagerAdapter(
    private val urls: List<String>,
    private val thumbUrls: List<String>,
    private val uiFitProvider: () -> Triple<Float, Float, Float>,
    private val onSingleTap: () -> Unit,
    private val onDragProgress: (Float) -> Unit,
    private val onSwipeDismiss: () -> Unit
) : RecyclerView.Adapter<PhotoPagerAdapter.Holder>() {

    class Holder(val image: com.github.chrisbanes.photoview.PhotoView) : RecyclerView.ViewHolder(image)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(
            com.github.chrisbanes.photoview.PhotoView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -1)
                scaleType = ImageView.ScaleType.FIT_CENTER
                minimumScale = 1.0f
                mediumScale = 2.5f
                maximumScale = 5.0f
                setOnViewTapListener { _, _, _ -> onSingleTap() }
            }
        )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val fullUrl = urls[position]
        val thumbUrl = thumbUrls.getOrNull(position) ?: ""
        holder.image.setScale(1.0f, false)
        PhotoBitmapLoader.load(
            holder.image,
            fullUrl,
            thumbUrl,
            holder.image.resources.displayMetrics.widthPixels,
            holder.image.resources.displayMetrics.heightPixels
        )
    }

    override fun getItemCount() = urls.size
}

private class PhotoThumbAdapter(
    private val urls: List<String>,
    private var selected: Int,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<PhotoThumbAdapter.Holder>() {

    class Holder(val image: ImageView) : RecyclerView.ViewHolder(image)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val d = parent.context.resources.displayMetrics.density
        val sizePx = (48 * d).toInt()
        val gapPx = (2 * d).toInt()
        return Holder(
            ImageView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(sizePx, sizePx).apply {
                    marginStart = gapPx
                    marginEnd = gapPx
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
            }
        )
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val selectedItem = position == selected
        val d = holder.image.resources.displayMetrics.density
        val primaryColor = ModeManager.resolveThemeColor(
            holder.image.context,
            R.attr.modePrimary,
            ContextCompat.getColor(holder.image.context, R.color.accent_blue)
        )

        holder.image.alpha = if (selectedItem) 1f else 0.62f
        val pad = if (selectedItem) (2 * d).toInt() else 0
        holder.image.setPadding(pad, pad, pad, pad)
        holder.image.background = GradientDrawable().apply {
            setColor(Color.DKGRAY)
            cornerRadius = 8f * d
            if (selectedItem) {
                setStroke((2 * d).toInt(), primaryColor)
            }
        }
        holder.image.setOnClickListener { onClick(position) }
        PhotoBitmapLoader.load(holder.image, urls[position], null, 120, 120)
    }

    override fun getItemCount() = urls.size

    fun setSelected(position: Int) {
        val old = selected
        selected = position
        if (old in urls.indices) notifyItemChanged(old)
        if (selected in urls.indices) notifyItemChanged(selected)
    }
}
