package com.homehub.app.tv

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.AppMode
import com.homehub.app.ClientActivity
import com.homehub.app.ClientSessionManager
import com.homehub.app.MediaFile
import com.homehub.app.ModeManager
import com.homehub.app.PhotoBitmapLoader
import com.homehub.app.PhotoViewerActivity
import com.homehub.app.PlayerActivity
import com.homehub.app.DeviceUtils
import com.homehub.app.R
import com.homehub.app.ServerConfig
import com.homehub.app.feature.search.SearchExploreActivity
import com.homehub.app.feature.settings.SettingsActivity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/**
 * Clean, spacious Landscape-only Android TV / Fire TV Home Screen.
 * Optimized for 1920x1080 (540dp height) TVs so ALL videos are front and center.
 */
class TvMainActivity : AppCompatActivity() {

    private lateinit var navVideo: View
    private lateinit var navPhoto: View
    private lateinit var navSearch: View
    private lateinit var navServer: View
    private lateinit var navSettings: View

    private lateinit var ivNavVideo: ImageView
    private lateinit var ivNavPhoto: ImageView
    private lateinit var ivNavSearch: ImageView
    private lateinit var ivNavServer: ImageView
    private lateinit var ivNavSettings: ImageView

    private lateinit var tvLabelVideo: TextView
    private lateinit var tvLabelPhoto: TextView
    private lateinit var tvLabelSearch: TextView
    private lateinit var tvLabelServer: TextView
    private lateinit var tvLabelSettings: TextView

    private lateinit var tvGridHeader: TextView
    private lateinit var tvItemCountBadge: TextView
    private lateinit var tvBtnSearch: android.widget.ImageButton
    private lateinit var tvServerStatusPill: TextView
    private lateinit var tvChipAll: Button
    private lateinit var tvChipRecent: Button
    private lateinit var tvChipLarge: Button

    private lateinit var tvContinueContainer: View
    private lateinit var tvContinueRecycler: RecyclerView
    private lateinit var tvGridRecycler: RecyclerView
    private lateinit var tvLoadingProgress: ProgressBar
    private lateinit var tvEmptyState: View
    private lateinit var tvEmptyText: TextView
    private lateinit var tvBtnConnectNow: Button

    private val mainHandler = Handler(Looper.getMainLooper())
    private val allFiles = mutableListOf<MediaFile>()
    private var activeTab = "video" // "video" | "photo"
    private var activeChip = "all"  // "all" | "recent" | "large"
    private var activeCall: Call? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        ModeManager.applyModeTheme(this, AppMode.CLIENT)
        super.onCreate(savedInstanceState)
        ClientSessionManager.bindContext(this)

        setContentView(R.layout.activity_main_tv)
        DeviceUtils.applyTvOverscan(this)
        bindViews()
        setupSidebar()
        setupChipsAndHeader()
        setupLists()
        com.homehub.app.InAppUpdater.check(this, silent = true)

        if (!ClientSessionManager.isConnected && !ClientSessionManager.restoreFromPrefs(this)) {
            showDisconnectedState()
        } else {
            loadFilesFromServer()
        }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                com.homehub.app.ExitConfirmHelper.show(this@TvMainActivity) { finish() }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        DeviceUtils.applyTvOverscan(this)
        updateServerBadge()
        if (ClientSessionManager.isConnected || ClientSessionManager.restoreFromPrefs(this)) {
            if (allFiles.isNotEmpty()) {
                renderActiveTab()
            } else {
                loadFilesFromServer()
            }
        }
    }

    override fun onDestroy() {
        activeCall?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun bindViews() {
        navVideo = findViewById(R.id.tvNavVideo)
        navPhoto = findViewById(R.id.tvNavPhoto)
        navSearch = findViewById(R.id.tvNavSearch)
        navServer = findViewById(R.id.tvNavServer)
        navSettings = findViewById(R.id.tvNavSettings)

        ivNavVideo = findViewById(R.id.ivNavVideo)
        ivNavPhoto = findViewById(R.id.ivNavPhoto)
        ivNavSearch = findViewById(R.id.ivNavSearch)
        ivNavServer = findViewById(R.id.ivNavServer)
        ivNavSettings = findViewById(R.id.ivNavSettings)

        tvLabelVideo = findViewById(R.id.tvLabelVideo)
        tvLabelPhoto = findViewById(R.id.tvLabelPhoto)
        tvLabelSearch = findViewById(R.id.tvLabelSearch)
        tvLabelServer = findViewById(R.id.tvLabelServer)
        tvLabelSettings = findViewById(R.id.tvLabelSettings)

        tvGridHeader = findViewById(R.id.tvGridHeader)
        tvItemCountBadge = findViewById(R.id.tvItemCountBadge)
        tvBtnSearch = findViewById(R.id.tvBtnSearch)
        tvServerStatusPill = findViewById(R.id.tvServerStatusPill)
        tvChipAll = findViewById(R.id.tvChipAll)
        tvChipRecent = findViewById(R.id.tvChipRecent)
        tvChipLarge = findViewById(R.id.tvChipLarge)

        tvContinueContainer = findViewById(R.id.tvContinueContainer)
        tvContinueRecycler = findViewById(R.id.tvContinueRecycler)
        tvGridRecycler = findViewById(R.id.tvGridRecycler)
        tvLoadingProgress = findViewById(R.id.tvLoadingProgress)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        tvEmptyText = findViewById(R.id.tvEmptyText)
        tvBtnConnectNow = findViewById(R.id.tvBtnConnectNow)
    }

    private fun setupSidebar() {
        val items = listOf(
            Triple(navVideo, ivNavVideo, tvLabelVideo),
            Triple(navPhoto, ivNavPhoto, tvLabelPhoto),
            Triple(navSearch, ivNavSearch, tvLabelSearch),
            Triple(navServer, ivNavServer, tvLabelServer),
            Triple(navSettings, ivNavSettings, tvLabelSettings)
        )

        items.forEach { (container, icon, label) ->
            container.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                if (hasFocus) {
                    v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(140).start()
                    icon.setColorFilter(Color.WHITE)
                    label.setTextColor(Color.WHITE)
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(140).start()
                    val c = if (v.isSelected) Color.WHITE else Color.parseColor("#94A3B8")
                    icon.setColorFilter(c)
                    label.setTextColor(c)
                }
            }
        }

        navVideo.setOnClickListener {
            activeTab = "video"
            updateSidebarSelection()
            renderActiveTab()
        }
        navPhoto.setOnClickListener {
            activeTab = "photo"
            updateSidebarSelection()
            renderActiveTab()
        }
        navSearch.setOnClickListener {
            startActivity(Intent(this, SearchExploreActivity::class.java))
        }
        navServer.setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }
        navSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        updateSidebarSelection()
    }

    private fun getTvPosterSize(): Int {
        val prefs = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
        return prefs.getInt("tv_poster_size", 7).coerceIn(1, 10)
    }

    private fun isPosterTitleBelow(): Boolean {
        val prefs = getSharedPreferences("homehub_prefs", MODE_PRIVATE)
        return prefs.getBoolean("tv_poster_title_below", true)
    }

    private fun getTvPosterSpan(): Int {
        return when (getTvPosterSize()) {
            in 9..10 -> 3
            in 6..8 -> 4
            in 3..5 -> 5
            else -> 6
        }
    }

    private fun detectQualityBadge(file: MediaFile, isVideo: Boolean): String {
        val ext = file.extension.uppercase().trimStart('.').ifBlank { if (isVideo) "VID" else "IMG" }
        if (!isVideo) return ext
        val lower = file.name.lowercase()
        val quality = when {
            lower.contains("2160p") || lower.contains("4k") || lower.contains("uhd") -> "4K"
            lower.contains("1080p") || lower.contains("fhd") -> "1080p"
            lower.contains("720p") -> "720p"
            lower.contains("480p") -> "480p"
            lower.contains("camhd") || lower.contains("hdcam") || Regex("""\bcam\b""").containsMatchIn(lower) -> "CamHD"
            lower.contains("web-dl") || lower.contains("webrip") || lower.contains("webdl") -> "Web"
            else -> ""
        }
        return if (quality.isNotEmpty() && ext.isNotEmpty() && !quality.equals(ext, ignoreCase = true)) {
            "$quality • $ext"
        } else {
            quality.ifBlank { ext }
        }
    }

    private fun getTvPosterHeightDp(): Int {
        return when (getTvPosterSize()) {
            10 -> 286
            9 -> 262
            8 -> 240
            7 -> 222
            6 -> 206
            5 -> 188
            4 -> 174
            3 -> 162
            2 -> 148
            else -> 136
        }
    }

    private fun updateSidebarSelection() {
        navVideo.isSelected = activeTab == "video"
        navPhoto.isSelected = activeTab == "photo"
        navSearch.isSelected = false
        navServer.isSelected = false
        navSettings.isSelected = false

        val vColor = if (navVideo.isSelected || navVideo.hasFocus()) Color.WHITE else Color.parseColor("#94A3B8")
        val pColor = if (navPhoto.isSelected || navPhoto.hasFocus()) Color.WHITE else Color.parseColor("#94A3B8")
        ivNavVideo.setColorFilter(vColor)
        tvLabelVideo.setTextColor(vColor)
        ivNavPhoto.setColorFilter(pColor)
        tvLabelPhoto.setTextColor(pColor)
    }

    private fun setupChipsAndHeader() {
        listOf(tvChipAll, tvChipRecent, tvChipLarge, tvBtnSearch, tvServerStatusPill, tvBtnConnectNow).forEach { v ->
            v.setOnFocusChangeListener { view, hasFocus ->
                view.animate().cancel()
                if (hasFocus) {
                    view.animate().scaleX(1.06f).scaleY(1.06f).setDuration(130).start()
                } else {
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(130).start()
                }
            }
        }

        tvBtnSearch.setOnClickListener {
            startActivity(Intent(this, SearchExploreActivity::class.java))
        }

        listOf(
            tvChipAll to "all",
            tvChipRecent to "recent",
            tvChipLarge to "large"
        ).forEach { (chip, key) ->
            chip.setOnClickListener {
                activeChip = key
                updateChipSelection()
                renderActiveTab()
            }
        }

        tvServerStatusPill.setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }
        tvBtnConnectNow.setOnClickListener {
            startActivity(Intent(this, ClientActivity::class.java))
        }

        updateChipSelection()
        updateServerBadge()
    }

    private fun updateChipSelection() {
        tvChipAll.isSelected = activeChip == "all"
        tvChipRecent.isSelected = activeChip == "recent"
        tvChipLarge.isSelected = activeChip == "large"
    }

    private fun updateServerBadge() {
        if (ClientSessionManager.isConnected) {
            val name = ClientSessionManager.serverName.ifBlank { ClientSessionManager.hostIp }
            tvServerStatusPill.text = "● $name"
            tvServerStatusPill.setTextColor(Color.parseColor("#00E5FF"))
        } else {
            tvServerStatusPill.text = "○ Offline"
            tvServerStatusPill.setTextColor(Color.parseColor("#F87171"))
        }
    }

    private fun setupLists() {
        tvContinueRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        tvContinueRecycler.clipChildren = false
        tvContinueRecycler.clipToPadding = false
        tvContinueRecycler.setItemViewCacheSize(8)

        val glm = GridLayoutManager(this, getTvPosterSpan())
        tvGridRecycler.layoutManager = glm
        tvGridRecycler.clipChildren = false
        tvGridRecycler.clipToPadding = false
        tvGridRecycler.setItemViewCacheSize(20)
    }

    private fun loadFilesFromServer() {
        tvLoadingProgress.visibility = View.VISIBLE
        tvEmptyState.visibility = View.GONE

        val url = ServerConfig.getFullUrl(this, "/api/files")
        val req = Request.Builder().url(url).build()
        activeCall?.cancel()
        val call = ClientSessionManager.httpClient.newCall(req)
        activeCall = call

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                mainHandler.post {
                    tvLoadingProgress.visibility = View.GONE
                    showDisconnectedState("Server (${ServerConfig.getServerAddress(this@TvMainActivity)}) se connect nahi hua")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (call.isCanceled()) return
                val body = response.body?.string().orEmpty()
                val code = response.code
                response.close()
                if (code !in 200..299) {
                    mainHandler.post {
                        tvLoadingProgress.visibility = View.GONE
                        if (code == 401 || code == 503) {
                            ClientSessionManager.clear(this@TvMainActivity, markOffline = true)
                            showDisconnectedState("Session expired — dubara Server connect karein")
                        } else {
                            showDisconnectedState("Server error ($code)")
                        }
                    }
                    return
                }
                val parsed = parseFilesJson(body)
                mainHandler.post {
                    tvLoadingProgress.visibility = View.GONE
                    allFiles.clear()
                    allFiles.addAll(parsed)
                    renderActiveTab()
                }
            }
        })
    }

    private fun parseFilesJson(jsonStr: String): List<MediaFile> {
        val list = mutableListOf<MediaFile>()
        try {
            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("files") ?: return list
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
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
        } catch (_: Exception) { }
        return list
    }

    private fun renderActiveTab() {
        tvEmptyState.visibility = View.GONE
        updateServerBadge()
        val isVideo = activeTab == "video"

        val continueItems = if (isVideo) TvContinueWatchingStore.matchLiveItems(this, allFiles) else emptyList()
        val showContinue = isVideo && continueItems.isNotEmpty()
        // Keep fixed top container GONE; Continue Watching now scrolls smoothly inside tvGridRecycler!
        tvContinueContainer.visibility = View.GONE

        tvChipAll.nextFocusDownId = R.id.tvGridRecycler
        tvChipRecent.nextFocusDownId = R.id.tvGridRecycler
        tvChipLarge.nextFocusDownId = R.id.tvGridRecycler
        tvServerStatusPill.nextFocusDownId = R.id.tvGridRecycler
        tvGridRecycler.nextFocusUpId = R.id.tvServerStatusPill

        val baseList = allFiles.filter { if (isVideo) isVideoFile(it) else isPhotoFile(it) }
        val filtered = when (activeChip) {
            "recent" -> baseList.sortedByDescending { it.modifiedTime }
            "large" -> baseList.sortedByDescending { it.sizeBytes }
            else -> baseList
        }

        tvGridHeader.text = if (isVideo) "All Videos" else "All Photos"
        tvItemCountBadge.text = "${filtered.size} ${if (isVideo) "videos" else "photos"}"

        val spanCount = getTvPosterSpan()
        val glm = (tvGridRecycler.layoutManager as? GridLayoutManager) ?: GridLayoutManager(this, spanCount).also {
            tvGridRecycler.layoutManager = it
        }
        glm.spanCount = spanCount
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (showContinue && position == 0) spanCount else 1
            }
        }
        tvGridRecycler.adapter = GridMediaAdapter(
            items = filtered,
            isVideo = isVideo,
            continueItems = if (showContinue) continueItems else emptyList()
        )

        if (filtered.isEmpty() && continueItems.isEmpty()) {
            tvEmptyState.visibility = View.VISIBLE
            tvEmptyText.text = if (isVideo) "No videos found on the server" else "No photos found on the server"
            tvBtnConnectNow.visibility = View.GONE
        } else {
            tvGridRecycler.post {
                tvGridRecycler.layoutManager?.findViewByPosition(0)?.requestFocus()
            }
        }
    }

    private fun showDisconnectedState(message: String = "Server not connected") {
        updateServerBadge()
        tvContinueContainer.visibility = View.GONE
        tvEmptyState.visibility = View.VISIBLE
        tvEmptyText.text = message
        tvBtnConnectNow.visibility = View.VISIBLE
        tvBtnConnectNow.requestFocus()
    }

    private fun isVideoFile(file: MediaFile): Boolean {
        if (file.kind.equals("video", ignoreCase = true) || file.category.equals("video", ignoreCase = true)) return true
        val ext = file.extension.lowercase().trimStart('.')
        return ext in setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "flv", "3gp")
    }

    private fun isPhotoFile(file: MediaFile): Boolean {
        if (file.kind.equals("image", ignoreCase = true) || file.category.equals("image", ignoreCase = true)) return true
        val ext = file.extension.lowercase().trimStart('.')
        return ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
    }

    private fun openVideo(file: MediaFile) {
        val streamOrView = file.streamUrl.ifBlank { file.viewUrl }
        val fullUrl = ServerConfig.getFullUrl(this, streamOrView)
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

    private fun openPhoto(photos: List<MediaFile>, index: Int) {
        val urls = ArrayList(photos.map { ServerConfig.getFullUrl(this, it.viewUrl) })
        val thumbs = ArrayList(photos.map {
            if (it.thumbUrl.isNotBlank() && it.thumbUrl != "null") ServerConfig.getFullUrl(this, it.thumbUrl) else ""
        })
        val names = ArrayList(photos.map { it.name })
        startActivity(Intent(this, PhotoViewerActivity::class.java).apply {
            putStringArrayListExtra(PhotoViewerActivity.EXTRA_URLS, urls)
            putStringArrayListExtra(PhotoViewerActivity.EXTRA_THUMBS, thumbs)
            putStringArrayListExtra(PhotoViewerActivity.EXTRA_NAMES, names)
            putExtra(PhotoViewerActivity.EXTRA_INDEX, index)
        })
    }

    private inner class ContinueAdapter(
        private val items: List<MediaFile>
    ) : RecyclerView.Adapter<ContinueAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val frame: View = view.findViewById(R.id.tvContinueCardFrame)
            val thumb: ImageView = view.findViewById(R.id.ivContinueThumb)
            val playIcon: ImageView = view.findViewById(R.id.ivContinuePlay)
            val progress: ProgressBar = view.findViewById(R.id.pbContinueProgress)
            val title: TextView = view.findViewById(R.id.tvContinueTitle)
            val sub: TextView = view.findViewById(R.id.tvContinueSub)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_continue_tv, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val file = items[position]
            holder.title.text = file.name
            val dur = file.resumeDurationMs
            val pos = file.resumePositionMs
            if (dur > 0L) {
                holder.progress.progress = ((pos * 100L) / dur).toInt().coerceIn(2, 99)
                val remMin = ((dur - pos) / 60_000L).coerceAtLeast(1L)
                holder.sub.text = "${remMin}m left"
            } else {
                holder.progress.progress = 35
                holder.sub.text = file.formattedSize
            }

            val thumbUrl = if (file.thumbUrl.isNotBlank() && file.thumbUrl != "null") {
                ServerConfig.getFullUrl(this@TvMainActivity, file.thumbUrl)
            } else ""
            val fallbackVideo = ServerConfig.getFullUrl(this@TvMainActivity, file.viewUrl)
            PhotoBitmapLoader.load(holder.thumb, thumbUrl, null, 360, 202, fallbackVideo)

            holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                holder.playIcon.animate().cancel()
                v.isSelected = hasFocus
                holder.frame.isSelected = hasFocus
                val card = v.findViewById<androidx.cardview.widget.CardView>(R.id.tvContinueCardView)
                val elevPx = if (hasFocus) 16f * resources.displayMetrics.density else 4f * resources.displayMetrics.density
                card?.cardElevation = elevPx
                if (hasFocus) {
                    v.animate().scaleX(1.07f).scaleY(1.07f).translationZ(24f).setDuration(150).start()
                    holder.playIcon.animate().scaleX(1.16f).scaleY(1.16f).alpha(1.0f).setDuration(150).start()
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).translationZ(0f).setDuration(150).start()
                    holder.playIcon.animate().scaleX(1.0f).scaleY(1.0f).alpha(0.88f).setDuration(150).start()
                }
            }
            holder.itemView.setOnClickListener { openVideo(file) }
        }
    }

    private inner class GridMediaAdapter(
        private val items: List<MediaFile>,
        private val isVideo: Boolean,
        private val continueItems: List<MediaFile> = emptyList()
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val hasContinue = continueItems.isNotEmpty()

        inner class ContinueSectionVH(view: View) : RecyclerView.ViewHolder(view) {
            val row: RecyclerView = view.findViewById(R.id.tvContinueRowRecycler)
            val header: TextView = view.findViewById(R.id.tvSectionAllHeader)
        }

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val focusRing: View = view.findViewById(R.id.tvVideoFocusRing)
            val card: androidx.cardview.widget.CardView = view.findViewById(R.id.tvVideoCardView)
            val frame: View = view.findViewById(R.id.tvVideoCardFrame)
            val thumb: ImageView = view.findViewById(R.id.ivVideoThumb)
            val gradient: View = view.findViewById(R.id.tvVideoGradient)
            val overlayInfo: View = view.findViewById(R.id.tvVideoOverlayInfo)
            val playIcon: ImageView = view.findViewById(R.id.ivVideoPlay)
            val badge: TextView = view.findViewById(R.id.tvVideoBadge)
            val title: TextView = view.findViewById(R.id.tvVideoTitle)
            val titleBelow: TextView = view.findViewById(R.id.tvVideoTitleBelow)
            val meta: TextView = view.findViewById(R.id.tvVideoMeta)
        }

        override fun getItemViewType(position: Int): Int {
            return if (hasContinue && position == 0) 0 else 1
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inf = LayoutInflater.from(parent.context)
            return if (viewType == 0) {
                ContinueSectionVH(inf.inflate(R.layout.item_tv_continue_section, parent, false))
            } else {
                VH(inf.inflate(R.layout.item_video_tv, parent, false))
            }
        }

        override fun getItemCount(): Int = items.size + (if (hasContinue) 1 else 0)

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is ContinueSectionVH) {
                if (holder.row.layoutManager == null) {
                    holder.row.layoutManager = LinearLayoutManager(this@TvMainActivity, LinearLayoutManager.HORIZONTAL, false)
                    holder.row.clipChildren = false
                    holder.row.clipToPadding = false
                }
                holder.row.adapter = ContinueAdapter(continueItems)
                holder.header.text = if (isVideo) "All Videos" else "All Photos"
                return
            }

            val mediaHolder = holder as VH
            val mediaPos = if (hasContinue) position - 1 else position
            val file = items[mediaPos]
            val ext = file.extension.uppercase().trimStart('.').ifBlank { if (isVideo) "VID" else "IMG" }
            val titleBelowEnabled = isPosterTitleBelow()
            val posterHeightPx = (getTvPosterHeightDp() * resources.displayMetrics.density).toInt()
            mediaHolder.card.layoutParams?.let { lp ->
                if (lp.height != posterHeightPx) {
                    lp.height = posterHeightPx
                    mediaHolder.card.layoutParams = lp
                }
            }
            mediaHolder.title.text = file.name
            mediaHolder.titleBelow.text = file.name
            mediaHolder.meta.text = file.formattedSize.ifBlank { ext }
            mediaHolder.badge.text = detectQualityBadge(file, isVideo)
            mediaHolder.titleBelow.visibility = if (titleBelowEnabled) View.VISIBLE else View.GONE
            mediaHolder.overlayInfo.visibility = if (titleBelowEnabled) View.GONE else View.VISIBLE
            mediaHolder.gradient.visibility = if (titleBelowEnabled) View.GONE else View.VISIBLE
            mediaHolder.playIcon.visibility = if (isVideo) View.VISIBLE else View.GONE

            val thumbUrl = if (file.thumbUrl.isNotBlank() && file.thumbUrl != "null") {
                ServerConfig.getFullUrl(this@TvMainActivity, file.thumbUrl)
            } else ""
            val fallbackVideo = if (isVideo) ServerConfig.getFullUrl(this@TvMainActivity, file.viewUrl) else null
            PhotoBitmapLoader.load(mediaHolder.thumb, thumbUrl, null, 420, 620, fallbackVideo)

            mediaHolder.itemView.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                mediaHolder.playIcon.animate().cancel()
                mediaHolder.focusRing.isSelected = hasFocus
                mediaHolder.frame.isSelected = hasFocus
                val elevPx = if (hasFocus) 16f * resources.displayMetrics.density else 4f * resources.displayMetrics.density
                mediaHolder.card.cardElevation = elevPx
                if (hasFocus) {
                    v.animate().scaleX(1.06f).scaleY(1.06f).translationZ(24f).setDuration(150).start()
                    if (isVideo) {
                        mediaHolder.playIcon.animate().scaleX(1.16f).scaleY(1.16f).alpha(1.0f).setDuration(150).start()
                    }
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).translationZ(0f).setDuration(150).start()
                    if (isVideo) {
                        mediaHolder.playIcon.animate().scaleX(1.0f).scaleY(1.0f).alpha(0.85f).setDuration(150).start()
                    }
                }
            }
            mediaHolder.itemView.setOnClickListener {
                if (isVideo) openVideo(file) else openPhoto(items, mediaPos)
            }
        }
    }
}
