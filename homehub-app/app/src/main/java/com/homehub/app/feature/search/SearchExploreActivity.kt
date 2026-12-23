package com.homehub.app.feature.search

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.homehub.app.MediaAdapter
import com.homehub.app.MediaFile
import com.homehub.app.PhotoViewerActivity
import com.homehub.app.PlayerActivity
import com.homehub.app.R
import com.homehub.app.core.ui.BaseActivity
import com.homehub.app.feature.guest.GuestMediaRepository
import com.homehub.app.feature.guest.GuestThumbnailLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SearchExploreActivity : BaseActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var etSearchQuery: EditText
    private lateinit var btnClearSearchQuery: ImageButton
    private lateinit var searchExploreScroll: ScrollView
    private lateinit var searchResultsContainer: LinearLayout
    private lateinit var tvResultsTitle: TextView
    private lateinit var tvSearchEmpty: TextView
    private lateinit var rvSearchResults: RecyclerView
    private lateinit var tvFavFolderLabel: TextView
    private lateinit var tvVideosFolderLabel: TextView
    private lateinit var peopleSection: LinearLayout
    private lateinit var peopleStripContainer: LinearLayout
    private lateinit var albumsStripContainer: LinearLayout
    private lateinit var thingsStripContainer: LinearLayout
    private lateinit var tvIndexingStatus: TextView

    private lateinit var resultsAdapter: MediaAdapter
    private val allMedia = mutableListOf<MediaFile>()
    private val documentFiles = mutableListOf<MediaFile>()
    private var smartTagsMap: Map<String, List<String>> = emptyMap()
    private var currentActiveResults = listOf<MediaFile>()
    private var indexJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        com.homehub.app.ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search_explore)

        etSearchQuery = findViewById(R.id.etSearchQuery)
        btnClearSearchQuery = findViewById(R.id.btnClearSearchQuery)
        searchExploreScroll = findViewById(R.id.searchExploreScroll)
        searchResultsContainer = findViewById(R.id.searchResultsContainer)
        tvResultsTitle = findViewById(R.id.tvResultsTitle)
        tvSearchEmpty = findViewById(R.id.tvSearchEmpty)
        rvSearchResults = findViewById(R.id.rvSearchResults)
        tvFavFolderLabel = findViewById(R.id.tvFavFolderLabel)
        tvVideosFolderLabel = findViewById(R.id.tvVideosFolderLabel)
        peopleSection = findViewById(R.id.peopleSection)
        peopleStripContainer = findViewById(R.id.peopleStripContainer)
        albumsStripContainer = findViewById(R.id.albumsStripContainer)
        thingsStripContainer = findViewById(R.id.thingsStripContainer)
        tvIndexingStatus = findViewById(R.id.tvIndexingStatus)

        findViewById<ImageButton>(R.id.btnSearchBack).setOnClickListener {
            if (searchResultsContainer.visibility == View.VISIBLE && etSearchQuery.text.isNullOrBlank()) {
                showExploreView()
            } else {
                finish()
            }
        }
        findViewById<TextView>(R.id.tvBackToExplore).setOnClickListener {
            etSearchQuery.setText("")
            showExploreView()
        }
        btnClearSearchQuery.setOnClickListener {
            etSearchQuery.setText("")
            showExploreView()
        }

        val gridLm = GridLayoutManager(this, 3)
        gridLm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (::resultsAdapter.isInitialized && resultsAdapter.isFullWidthItem(position)) 3 else 1
        }
        rvSearchResults.layoutManager = gridLm
        rvSearchResults.setHasFixedSize(true)
        rvSearchResults.setItemViewCacheSize(20)
        resultsAdapter = MediaAdapter(
            items = emptyList(),
            onItemClick = { openMediaItem(it) },
            onItemLongClick = { openMediaItem(it) }
        )
        rvSearchResults.adapter = resultsAdapter

        findViewById<LinearLayout>(R.id.cardFavFolder).setOnClickListener {
            val favs = getFavoriteMedia()
            showResults("Favorites (${favs.size})", favs)
        }
        findViewById<LinearLayout>(R.id.cardVideosFolder).setOnClickListener {
            val vids = allMedia.filter { it.kind.equals("video", ignoreCase = true) }
            showResults("Videos (${vids.size})", vids)
        }
        findViewById<TextView>(R.id.tvSeeAllPeople).setOnClickListener {
            val people = getPhotosForSmartTag("People")
            showResults("People (${people.size})", people)
        }

        etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim().orEmpty()
                btnClearSearchQuery.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                if (q.isEmpty()) {
                    showExploreView()
                } else {
                    val matches = (allMedia + documentFiles).distinctBy { it.viewUrl }.filter { item ->
                        val tags = smartTagsMap[item.viewUrl].orEmpty()
                        item.name.contains(q, ignoreCase = true) ||
                            item.category.contains(q, ignoreCase = true) ||
                            tags.any { it.contains(q, ignoreCase = true) }
                    }
                    showResults("Search: \"$q\"", matches)
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        loadAllMediaAndSmartCategories()
    }

    override fun onResume() {
        super.onResume()
        updateQuickCardCounts()
    }

    override fun onDestroy() {
        indexJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun loadAllMediaAndSmartCategories() {
        smartTagsMap = SmartPhotoIndexer.loadCachedTags(this)
        scope.launch {
            val docs = GuestMediaRepository.queryAllFiles(applicationContext)
                .filter { SmartPhotoIndexer.isDocumentFile(it) }
            documentFiles.clear()
            documentFiles.addAll(docs)
            renderPeopleAndThings()
        }
        scope.launch {
            GuestMediaRepository.queryAllMedia(applicationContext) { batch, isFinal ->
                allMedia.clear()
                allMedia.addAll(batch)
                updateQuickCardCounts()
                renderAlbums()
                renderPeopleAndThings()

                if (isFinal && !com.homehub.app.DeviceUtils.isTv(this@SearchExploreActivity)) {
                    val photosOnly = allMedia.filter { it.kind.equals("image", ignoreCase = true) }
                    tvIndexingStatus.text = "Smart Indexing..."
                    indexJob?.cancel()
                    indexJob = scope.launch {
                        SmartPhotoIndexer.indexRecentPhotos(applicationContext, photosOnly) { updated ->
                            smartTagsMap = updated
                            renderPeopleAndThings()
                        }
                        tvIndexingStatus.text = "Ready"
                    }
                } else if (isFinal) {
                    tvIndexingStatus.text = "Ready"
                }
            }
        }
    }

    private fun updateQuickCardCounts() {
        val favCount = getFavoriteMedia().size
        val vidCount = allMedia.count { it.kind.equals("video", ignoreCase = true) }
        tvFavFolderLabel.text = if (favCount > 0) "Favorites ($favCount)" else "Favorites"
        tvVideosFolderLabel.text = if (vidCount > 0) "Videos ($vidCount)" else "Videos"
    }

    private fun getFavoriteMedia(): List<MediaFile> {
        val favPrefs = getSharedPreferences("homehub_photo_favorites", Context.MODE_PRIVATE)
        val favUrls = favPrefs.all.filterValues { it == true }.keys
        return allMedia.filter { it.viewUrl in favUrls }
    }

    private fun getPhotosForSmartTag(tag: String): List<MediaFile> {
        val taggedMedia = allMedia.filter { item ->
            val tags = smartTagsMap[item.viewUrl].orEmpty()
            tags.any { it.equals(tag, ignoreCase = true) }
        }
        if (tag.equals("Documents", ignoreCase = true)) {
            return (documentFiles + taggedMedia).distinctBy { it.viewUrl }
        }
        return taggedMedia
    }

    private fun renderAlbums() {
        albumsStripContainer.removeAllViews()
        val grouped = allMedia.groupBy { it.category.ifBlank { "Others" } }
            .entries
            .sortedByDescending { it.value.size }
            .take(15)

        grouped.forEach { (albumName, items) ->
            val cover = items.firstOrNull() ?: return@forEach
            val card = buildSquareCategoryCard(
                title = albumName,
                subtitle = "${items.size}",
                cover = cover
            ) {
                showResults("$albumName (${items.size})", items)
            }
            albumsStripContainer.addView(card)
        }
    }

    private fun renderPeopleAndThings() {
        peopleSection.visibility = View.GONE

        // Things (Documents, Screenshots, Pets, Jewelry, Food, Vehicles, Nature)
        thingsStripContainer.removeAllViews()
        val categories = listOf("Documents", "Screenshots", "Pets", "Jewelry", "Food", "Vehicles", "Nature")
        var addedAny = false
        categories.forEach { cat ->
            val items = getPhotosForSmartTag(cat)
            if (items.isNotEmpty()) {
                addedAny = true
                val card = buildSquareCategoryCard(
                    title = cat,
                    subtitle = "${items.size}",
                    cover = items.first()
                ) {
                    showResults("$cat (${items.size})", items)
                }
                thingsStripContainer.addView(card)
            }
        }
        if (!addedAny) {
            val emptyMessage = if (allMedia.isEmpty()) {
                "No local photos found to analyze."
            } else {
                "Analyzing your photos for Pets, Jewelry, Documents & more..."
            }
            val hint = TextView(this).apply {
                text = emptyMessage
                setTextColor(Color.parseColor("#A39FB5"))
                textSize = 13f
            }
            thingsStripContainer.addView(hint)
        }
    }

    private fun buildSquareCategoryCard(
        title: String,
        subtitle: String,
        cover: MediaFile,
        onClick: () -> Unit
    ): View {
        val dp = resources.displayMetrics.density
        val cardSize = (122 * dp).toInt()
        val marginEnd = (10 * dp).toInt()

        val card = CardView(this).apply {
            radius = 14 * dp
            cardElevation = 2 * dp
            setCardBackgroundColor(Color.parseColor("#16151E"))
            layoutParams = LinearLayout.LayoutParams(cardSize, cardSize).apply {
                this.marginEnd = marginEnd
            }
            setOnClickListener { onClick() }
        }

        val frame = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        val iv = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        if (cover.thumbUrl.isNotBlank()) {
            GuestThumbnailLoader.load(iv, Uri.parse(cover.thumbUrl), cover.kind.equals("video", ignoreCase = true))
        }

        val gradient = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, (56 * dp).toInt(), Gravity.BOTTOM)
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.parseColor("#CC0B0B10"), Color.TRANSPARENT)
            )
        }

        val label = TextView(this).apply {
            text = "$title  ·  $subtitle"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins((8 * dp).toInt(), 0, (8 * dp).toInt(), (8 * dp).toInt())
            }
        }

        frame.addView(iv)
        frame.addView(gradient)
        frame.addView(label)
        card.addView(frame)
        return card
    }

    private fun showExploreView() {
        searchResultsContainer.visibility = View.GONE
        searchExploreScroll.visibility = View.VISIBLE
    }

    private fun showResults(title: String, items: List<MediaFile>) {
        currentActiveResults = items
        tvResultsTitle.text = title
        searchExploreScroll.visibility = View.GONE
        searchResultsContainer.visibility = View.VISIBLE
        tvSearchEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        resultsAdapter.useFileListLayout = title.startsWith("Documents") && items.any { SmartPhotoIndexer.isDocumentFile(it) }
        resultsAdapter.updateList(items)
    }

    private fun openMediaItem(file: MediaFile) {
        if (file.kind.equals("video", ignoreCase = true)) {
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("EXTRA_VIDEO_URL", file.viewUrl)
                putExtra("EXTRA_VIDEO_TITLE", file.name)
                putExtra("EXTRA_FILE_PATH", file.viewUrl)
            })
        } else if (file.kind.equals("image", ignoreCase = true)) {
            val photos = currentActiveResults.filter { it.kind.equals("image", ignoreCase = true) }
            val index = photos.indexOfFirst { it.viewUrl == file.viewUrl }.coerceAtLeast(0)
            startActivity(Intent(this, PhotoViewerActivity::class.java).apply {
                putStringArrayListExtra(PhotoViewerActivity.EXTRA_URLS, ArrayList(photos.map { it.viewUrl }))
                putStringArrayListExtra(PhotoViewerActivity.EXTRA_THUMBS, ArrayList(photos.map { it.thumbUrl.ifBlank { it.viewUrl } }))
                putStringArrayListExtra(PhotoViewerActivity.EXTRA_NAMES, ArrayList(photos.map { it.name }))
                putExtra(PhotoViewerActivity.EXTRA_INDEX, index)
            })
            overridePendingTransition(R.anim.gallery_zoom_in, 0)
        } else {
            val uri = Uri.parse(file.viewUrl)
            val mime = contentResolver.getType(uri) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { startActivity(Intent.createChooser(intent, "Open ${file.name}")) }
        }
    }
}
