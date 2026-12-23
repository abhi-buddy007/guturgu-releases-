package com.homehub.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MediaAdapter(
    private var items: List<MediaFile>,
    private val onItemClick: (MediaFile) -> Unit,
    private val onItemLongClick: (MediaFile) -> Unit,
    private val onSelectionChanged: ((Int) -> Unit)? = null,
    var preserveCallerOrder: Boolean = false
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_MEDIA = 1
        const val TYPE_FILE_ROW = 2

        private val FMT_MONTH_YEAR by lazy { SimpleDateFormat("MMM yyyy", Locale.getDefault()) }
        private val FMT_DAY_MONTH by lazy { SimpleDateFormat("d MMMM", Locale.getDefault()) }
        private val FMT_FULL_DATE by lazy { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }

        private val COLOR_PDF = android.graphics.Color.parseColor("#DC2626")
        private val COLOR_XLS = android.graphics.Color.parseColor("#15803D")
        private val COLOR_DOC = android.graphics.Color.parseColor("#2563EB")
        private val COLOR_PPT = android.graphics.Color.parseColor("#EA580C")
        private val COLOR_TXT = android.graphics.Color.parseColor("#475569")
        private val COLOR_MP3 = android.graphics.Color.parseColor("#7C3AED")
        private val COLOR_ZIP = android.graphics.Color.parseColor("#D97706")
        private val COLOR_APK = android.graphics.Color.parseColor("#059669")
        private val COLOR_DEFAULT = android.graphics.Color.parseColor("#374151")
    }

    var useFileListLayout: Boolean = false
    var onFolderMoreClick: ((MediaFile, View) -> Unit)? = null
    var gridSpanCount: Int = 4
        set(value) {
            if (field != value) {
                field = value
                recomputeFeaturedPositions()
            }
        }

    sealed class GalleryItem {
        data class Header(val title: String) : GalleryItem()
        data class Media(val file: MediaFile) : GalleryItem()
    }

    private var displayItems: List<GalleryItem> = buildGroupedItems(items)
    private var featuredPositions: Set<Int> = emptySet()

    init {
        recomputeFeaturedPositions()
    }

    fun getItemSpanSize(position: Int, totalSpanCount: Int): Int {
        if (isFullWidthItem(position)) return totalSpanCount
        return 1
    }

    fun getDateLabelForPosition(position: Int): String {
        if (displayItems.isEmpty()) return ""
        val idx = position.coerceIn(0, displayItems.lastIndex)
        val item = displayItems[idx]
        val ts = when (item) {
            is GalleryItem.Media -> item.file.modifiedTime
            is GalleryItem.Header -> {
                val nextMedia = displayItems.drop(idx + 1).firstOrNull { it is GalleryItem.Media } as? GalleryItem.Media
                nextMedia?.file?.modifiedTime ?: 0L
            }
        }
        if (ts <= 0L) {
            return if (item is GalleryItem.Header) item.title else ""
        }
        return FMT_MONTH_YEAR.format(Date(ts))
    }

    fun getYearMarkers(): List<Pair<Float, String>> {
        if (displayItems.isEmpty()) return emptyList()
        val cal = Calendar.getInstance()
        val seen = linkedSetOf<String>()
        val result = mutableListOf<Pair<Float, String>>()
        val total = displayItems.size.coerceAtLeast(1).toFloat()
        for (i in displayItems.indices) {
            val item = displayItems[i]
            if (item is GalleryItem.Media && item.file.modifiedTime > 0L) {
                cal.timeInMillis = item.file.modifiedTime
                val year = cal.get(Calendar.YEAR).toString()
                if (seen.add(year)) {
                    result.add((i / total) to year)
                }
            }
        }
        return if (result.size >= 2) result.take(10) else emptyList()
    }

    private fun recomputeFeaturedPositions() {
        // Uniform grid enabled: all photo/video tiles keep normal 1x1 size.
        featuredPositions = emptySet()
    }

    var isSelectionMode: Boolean = false
        private set
    private val selectedKeys = linkedSetOf<String>()

    fun enterSelectionMode(initialFile: MediaFile) {
        isSelectionMode = true
        selectedKeys.clear()
        selectedKeys.add(keyFor(initialFile))
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
    }

    fun exitSelectionMode() {
        isSelectionMode = false
        selectedKeys.clear()
        notifyDataSetChanged()
        onSelectionChanged?.invoke(0)
    }

    fun getSelectedFiles(): List<MediaFile> =
        displayItems.filterIsInstance<GalleryItem.Media>()
            .map { it.file }
            .filter { keyFor(it) in selectedKeys }

    fun isHeader(position: Int): Boolean =
        position in displayItems.indices && displayItems[position] is GalleryItem.Header

    fun isFullWidthItem(position: Int): Boolean =
        isHeader(position) || (useFileListLayout && position in displayItems.indices)

    private fun keyFor(file: MediaFile): String = file.viewUrl.ifBlank { file.name }

    class HeaderViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val tvDateHeader: TextView = view.findViewById(R.id.tvDateHeader)
        val ivDateSelectCheck: ImageView = view.findViewById(R.id.ivDateSelectCheck)
    }

    class MediaViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val cardIcon: TextView = view.findViewById(R.id.cardIcon)
        val cardCategoryBadge: TextView = view.findViewById(R.id.cardCategoryBadge)
        val cardTitle: TextView = view.findViewById(R.id.cardTitle)
        val cardSize: TextView = view.findViewById(R.id.cardSize)
        val cardActionHint: TextView = view.findViewById(R.id.cardActionHint)
        val cardPreview: ImageView = view.findViewById(R.id.cardPreview)
        val cardProgress: ProgressBar = view.findViewById(R.id.cardProgress)
        val cardProgressText: TextView = view.findViewById(R.id.cardProgressText)
        val ivPlayIcon: ImageView = view.findViewById(R.id.ivPlayIcon)
        val tvDuration: TextView = view.findViewById(R.id.tvDuration)
        val ivCloudIcon: ImageView = view.findViewById(R.id.ivCloudIcon)
        val tvSelectCheck: TextView = view.findViewById(R.id.tvSelectCheck)
        val vSelectionOverlay: View = view.findViewById(R.id.vSelectionOverlay)
        val ivSelectCheck: ImageView = view.findViewById(R.id.ivSelectCheck)
    }

    class FileRowViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
        val badgeContainer: View = view.findViewById(R.id.fileBadgeContainer)
        val ivBadgeIcon: ImageView = view.findViewById(R.id.ivFileBadgeIcon)
        val tvBadgeExt: TextView = view.findViewById(R.id.tvFileBadgeExt)
        val tvName: TextView = view.findViewById(R.id.tvFileRowName)
        val tvMeta: TextView = view.findViewById(R.id.tvFileRowMeta)
        val tvCheck: TextView = view.findViewById(R.id.tvFileRowCheck)
        val btnMore: ImageButton = view.findViewById(R.id.btnFileRowMore)
    }

    override fun getItemViewType(position: Int): Int {
        return when (displayItems[position]) {
            is GalleryItem.Header -> TYPE_HEADER
            is GalleryItem.Media -> if (useFileListLayout) TYPE_FILE_ROW else TYPE_MEDIA
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderViewHolder(inflater.inflate(R.layout.item_date_header, parent, false))
            TYPE_FILE_ROW -> FileRowViewHolder(inflater.inflate(R.layout.item_file_list_row, parent, false))
            else -> {
                val view = inflater.inflate(R.layout.item_media_card, parent, false)
                if (DeviceUtils.isTv(parent.context)) {
                    com.homehub.app.tv.TvUiHelper.attachCardFocusAnimation(view)
                }
                MediaViewHolder(view)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = displayItems[position]) {
            is GalleryItem.Header -> {
                val h = holder as HeaderViewHolder
                h.tvDateHeader.text = item.title
                if (isSelectionMode) {
                    h.ivDateSelectCheck.visibility = View.VISIBLE
                    val groupFiles = mediaFilesUnderHeader(position)
                    val allSelected = groupFiles.isNotEmpty() && groupFiles.all { keyFor(it) in selectedKeys }
                    if (allSelected) {
                        h.ivDateSelectCheck.setBackgroundResource(R.drawable.bg_selection_check_on)
                        h.ivDateSelectCheck.setImageResource(R.drawable.ic_check)
                        h.ivDateSelectCheck.setColorFilter(android.graphics.Color.WHITE)
                    } else {
                        h.ivDateSelectCheck.setBackgroundResource(R.drawable.bg_selection_check_off)
                        h.ivDateSelectCheck.setImageDrawable(null)
                    }
                    h.view.setOnClickListener {
                        toggleDateGroup(h.bindingAdapterPosition)
                    }
                } else {
                    h.ivDateSelectCheck.visibility = View.GONE
                    h.view.setOnClickListener(null)
                }
            }
            is GalleryItem.Media -> {
                if (holder is FileRowViewHolder) {
                    bindFileRow(holder, item.file)
                } else {
                    bindMedia(holder as MediaViewHolder, item.file, position in featuredPositions)
                }
            }
        }
    }

    private fun bindFileRow(holder: FileRowViewHolder, file: MediaFile) {
        val kind = file.kind.lowercase()
        if (kind == "folder") {
            holder.tvName.text = file.name
            holder.tvName.setTypeface(null, android.graphics.Typeface.BOLD)
            val dateText = if (file.modifiedTime > 0L) {
                FMT_DAY_MONTH.format(Date(file.modifiedTime))
            } else {
                ""
            }
            holder.tvMeta.text = if (dateText.isNotEmpty()) {
                "Modified $dateText"
            } else {
                file.formattedSize
            }
            holder.badgeContainer.background = null
            holder.ivBadgeIcon.visibility = View.VISIBLE
            holder.tvBadgeExt.visibility = View.GONE
            holder.ivBadgeIcon.setImageResource(R.drawable.ic_apple_folder)
            androidx.core.widget.ImageViewCompat.setImageTintList(
                holder.ivBadgeIcon,
                android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#9AA0A6"))
            )
            holder.tvCheck.visibility = View.GONE
            holder.btnMore.visibility = View.VISIBLE
            holder.btnMore.setOnClickListener { v ->
                onFolderMoreClick?.invoke(file, v)
            }
            holder.view.alpha = 1.0f
            holder.view.setOnClickListener { onItemClick(file) }
            holder.view.isLongClickable = true
            holder.view.setOnLongClickListener { v ->
                onFolderMoreClick?.invoke(file, v)
                true
            }
            return
        }

        holder.tvName.text = file.name
        holder.tvName.setTypeface(null, android.graphics.Typeface.NORMAL)
        holder.btnMore.visibility = View.GONE
        val dateText = if (file.modifiedTime > 0L) {
            FMT_DAY_MONTH.format(Date(file.modifiedTime))
        } else {
            ""
        }
        holder.tvMeta.text = if (dateText.isNotEmpty()) {
            "${file.formattedSize}  |  $dateText"
        } else {
            file.formattedSize
        }

        val ext = file.extension.ifBlank { file.name.substringAfterLast('.', "") }.lowercase()
        val (bgColor, label, iconRes) = when {
            ext == "pdf" -> Triple(COLOR_PDF, "PDF", 0)
            ext in setOf("xls", "xlsx", "csv") -> Triple(COLOR_XLS, "XLS", 0)
            ext in setOf("doc", "docx") -> Triple(COLOR_DOC, "DOC", 0)
            ext in setOf("ppt", "pptx") -> Triple(COLOR_PPT, "PPT", 0)
            ext in setOf("txt", "rtf", "log", "md") -> Triple(COLOR_TXT, "TXT", 0)
            kind == "audio" || ext in setOf("mp3", "wav", "aac", "flac", "ogg", "m4a", "opus") ->
                Triple(COLOR_MP3, "MP3", R.drawable.ic_audio)
            kind == "archive" || ext in setOf("zip", "rar", "7z", "tar", "gz") ->
                Triple(COLOR_ZIP, "ZIP", 0)
            kind == "apk" || ext == "apk" ->
                Triple(COLOR_APK, "APK", R.drawable.ic_apple_download)
            else -> Triple(COLOR_DEFAULT, ext.uppercase().take(4).ifBlank { "FILE" }, 0)
        }

        val bgDrawable = (holder.badgeContainer.background as? android.graphics.drawable.GradientDrawable)
            ?: android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 8f * holder.view.resources.displayMetrics.density
            }.also { holder.badgeContainer.background = it }
        bgDrawable.setColor(bgColor)

        val isThumbItem = kind in listOf("image", "video") && file.thumbUrl.isNotBlank() &&
            (file.thumbUrl.startsWith("content://") || file.thumbUrl.startsWith("file://"))
        if (isThumbItem) {
            holder.badgeContainer.clipToOutline = true
            holder.ivBadgeIcon.layoutParams = holder.ivBadgeIcon.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            holder.ivBadgeIcon.scaleType = ImageView.ScaleType.CENTER_CROP
            holder.ivBadgeIcon.visibility = View.VISIBLE
            holder.tvBadgeExt.visibility = View.GONE
            androidx.core.widget.ImageViewCompat.setImageTintList(holder.ivBadgeIcon, null)
            com.homehub.app.feature.guest.GuestThumbnailLoader.load(
                holder.ivBadgeIcon,
                android.net.Uri.parse(file.thumbUrl),
                kind == "video"
            )
        } else {
            val iconSizePx = (22 * holder.view.resources.displayMetrics.density).toInt()
            holder.ivBadgeIcon.layoutParams = holder.ivBadgeIcon.layoutParams.apply {
                width = iconSizePx
                height = iconSizePx
            }
            holder.ivBadgeIcon.scaleType = ImageView.ScaleType.FIT_CENTER
            if (iconRes != 0) {
                holder.ivBadgeIcon.visibility = View.VISIBLE
                holder.tvBadgeExt.visibility = View.GONE
                holder.ivBadgeIcon.setImageResource(iconRes)
                androidx.core.widget.ImageViewCompat.setImageTintList(
                    holder.ivBadgeIcon,
                    android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
                )
            } else {
                holder.ivBadgeIcon.visibility = View.GONE
                holder.tvBadgeExt.visibility = View.VISIBLE
                holder.tvBadgeExt.text = label
            }
        }

        val isSelected = isSelectionMode && keyFor(file) in selectedKeys
        holder.tvCheck.visibility = if (isSelected) View.VISIBLE else View.GONE
        holder.view.alpha = if (isSelectionMode && !isSelected) 0.72f else 1.0f

        holder.view.setOnClickListener {
            if (isSelectionMode) {
                toggleSelection(file, holder.bindingAdapterPosition)
            } else {
                onItemClick(file)
            }
        }
        holder.view.isLongClickable = true
        holder.view.setOnLongClickListener {
            onItemLongClick(file)
            true
        }
    }

    private fun mediaFilesUnderHeader(headerPos: Int): List<MediaFile> {
        if (headerPos !in displayItems.indices) return emptyList()
        val list = mutableListOf<MediaFile>()
        for (i in (headerPos + 1) until displayItems.size) {
            when (val it = displayItems[i]) {
                is GalleryItem.Header -> break
                is GalleryItem.Media -> list.add(it.file)
            }
        }
        return list
    }

    private fun toggleDateGroup(headerPos: Int) {
        val group = mediaFilesUnderHeader(headerPos)
        if (group.isEmpty()) return
        val allSelected = group.all { keyFor(it) in selectedKeys }
        if (allSelected) {
            group.forEach { selectedKeys.remove(keyFor(it)) }
        } else {
            group.forEach { selectedKeys.add(keyFor(it)) }
        }
        notifyDataSetChanged()
        onSelectionChanged?.invoke(selectedKeys.size)
        if (selectedKeys.isEmpty()) exitSelectionMode()
    }

    private fun toggleSelection(file: MediaFile, adapterPos: Int) {
        val key = keyFor(file)
        if (!selectedKeys.add(key)) selectedKeys.remove(key)
        if (adapterPos >= 0) {
            notifyItemChanged(adapterPos)
            // Also refresh preceding date header checkbox if present
            for (i in (adapterPos - 1) downTo 0) {
                if (displayItems[i] is GalleryItem.Header) {
                    notifyItemChanged(i)
                    break
                }
            }
        }
        onSelectionChanged?.invoke(selectedKeys.size)
        if (selectedKeys.isEmpty()) exitSelectionMode()
    }

    private fun bindMedia(holder: MediaViewHolder, file: MediaFile, isFeatured: Boolean = false) {
        holder.cardTitle.text = file.name
        holder.cardSize.text = file.formattedSize
        holder.cardCategoryBadge.text = file.extension.uppercase()
        holder.cardPreview.setImageDrawable(null)
        holder.cardPreview.setPadding(0, 0, 0, 0)
        holder.cardPreview.scaleType = ImageView.ScaleType.CENTER_CROP
        androidx.core.widget.ImageViewCompat.setImageTintList(holder.cardPreview, null)
        holder.cardPreview.visibility = View.GONE
        holder.cardIcon.visibility = View.GONE
        val kind = file.kind.lowercase()
        val hasThumb = kind in listOf("image", "video") && file.thumbUrl.isNotBlank() && file.thumbUrl != "null"
        if (hasThumb) {
            holder.cardPreview.visibility = View.VISIBLE
            holder.cardTitle.visibility = View.GONE
            if (file.thumbUrl.startsWith("content://") || file.thumbUrl.startsWith("file://")) {
                com.homehub.app.feature.guest.GuestThumbnailLoader.load(
                    holder.cardPreview,
                    android.net.Uri.parse(file.thumbUrl),
                    kind == "video"
                )
            } else {
                val thumb = ServerConfig.getFullUrl(holder.view.context, file.thumbUrl)
                val fallbackVideo = if (kind == "video") ServerConfig.getFullUrl(holder.view.context, file.viewUrl) else null
                PhotoBitmapLoader.load(holder.cardPreview, thumb, null, 240, 240, fallbackVideo)
            }
        } else {
            holder.cardPreview.tag = null
            holder.cardTitle.visibility = View.VISIBLE
            holder.cardPreview.visibility = View.VISIBLE
            val dp = holder.view.resources.displayMetrics.density
            val pad = (26 * dp).toInt()
            holder.cardPreview.setPadding(pad, pad, pad, pad)
            holder.cardPreview.scaleType = ImageView.ScaleType.CENTER_INSIDE
            val (iconRes, tintHex) = when (kind) {
                "audio" -> R.drawable.ic_audio to "#9D6BFF"
                "apk" -> R.drawable.ic_apple_download to "#4ADE80"
                "archive" -> R.drawable.ic_apple_folder to "#FBBF24"
                "document", "doc" -> R.drawable.ic_info to "#60A5FA"
                "folder" -> R.drawable.ic_apple_folder to "#F59E0B"
                else -> R.drawable.ic_info to "#9AA0A6"
            }
            holder.cardPreview.setImageResource(iconRes)
            androidx.core.widget.ImageViewCompat.setImageTintList(
                holder.cardPreview,
                android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor(tintHex))
            )
        }

        // Clean Google Photos style video overlays (scaled responsively to tile width)
        if (kind == "video") {
            holder.ivPlayIcon.visibility = View.VISIBLE
            val vidDur = if (file.resumeDurationMs > 0L) file.resumeDurationMs else PlaybackProgressStore.getDuration(file.viewUrl)
            val hasDuration = vidDur > 0L
            if (hasDuration) {
                holder.tvDuration.visibility = View.VISIBLE
                holder.tvDuration.text = formatDurationMs(vidDur)
            } else {
                holder.tvDuration.visibility = View.GONE
            }
            val applyOverlayScale: (Int) -> Unit = { widthPx ->
                val d = holder.itemView.resources.displayMetrics.density
                val tileDp = if (widthPx > 0) widthPx / d else 110f
                val (iconDp, padDp, textSp, marginDp, showDur) = when {
                    tileDp >= 110f -> arrayOf(18f, 4f, 11f, 5f, 1f)
                    tileDp >= 72f -> arrayOf(14f, 3f, 9f, 4f, 1f)
                    tileDp >= 50f -> arrayOf(11f, 2.5f, 7.5f, 3f, 1f)
                    else -> arrayOf(10f, 2f, 7f, 2.5f, 0f)
                }
                val iconPx = (iconDp * d).toInt().coerceAtLeast(1)
                val padPx = (padDp * d).toInt().coerceAtLeast(1)
                val marginPx = (marginDp * d).toInt().coerceAtLeast(1)
                (holder.ivPlayIcon.layoutParams)?.let { lp ->
                    if (lp.width != iconPx || lp.height != iconPx) {
                        lp.width = iconPx
                        lp.height = iconPx
                        holder.ivPlayIcon.layoutParams = lp
                    }
                }
                holder.ivPlayIcon.setPadding(padPx, padPx, padPx, padPx)
                holder.tvDuration.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSp)
                holder.tvDuration.visibility = if (hasDuration && showDur > 0.5f) View.VISIBLE else View.GONE
                (holder.ivPlayIcon.parent as? View)?.let { overlayRow ->
                    (overlayRow.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { mlp ->
                        if (mlp.topMargin != marginPx || mlp.marginEnd != marginPx) {
                            mlp.setMargins(marginPx, marginPx, marginPx, marginPx)
                            overlayRow.layoutParams = mlp
                        }
                    }
                }
            }
            val knownW = holder.itemView.layoutParams?.width?.takeIf { it > 0 } ?: holder.itemView.width
            if (knownW > 0) {
                applyOverlayScale(knownW)
            } else {
                holder.itemView.post {
                    val measuredW = holder.itemView.width
                    if (measuredW > 0) applyOverlayScale(measuredW)
                }
            }
        } else {
            holder.ivPlayIcon.visibility = View.GONE
            holder.tvDuration.visibility = View.GONE
        }
        holder.ivCloudIcon.visibility = if (!PhoneServerService.isRunning && ClientSessionManager.isConnected) {
            View.VISIBLE
        } else {
            View.GONE
        }

        when (kind) {
            "video" -> {
                holder.cardIcon.text = "🎬"
                holder.cardActionHint.text = "▶ Play"
            }
            "image" -> {
                holder.cardIcon.text = "📸"
                holder.cardActionHint.text = "👁 View"
            }
            "audio" -> {
                holder.cardIcon.text = "🎵"
                holder.cardActionHint.text = "▶ Play"
            }
            "apk" -> {
                holder.cardIcon.text = "📦"
                holder.cardActionHint.text = "⬇ Install"
            }
            "doc" -> {
                holder.cardIcon.text = "📄"
                holder.cardActionHint.text = "⬇ Download"
            }
            "folder" -> {
                holder.cardIcon.text = "📁"
                holder.cardTitle.text = "${file.name} (${file.formattedSize})"
                holder.cardActionHint.text = "Open"
            }
            else -> {
                holder.cardIcon.text = "📁"
                holder.cardActionHint.text = "⬇ Open"
            }
        }

        val isSelected = isSelectionMode && keyFor(file) in selectedKeys
        holder.tvSelectCheck.visibility = View.GONE
        if (isSelectionMode) {
            holder.ivSelectCheck.visibility = View.VISIBLE
            if (isSelected) {
                holder.vSelectionOverlay.visibility = View.VISIBLE
                holder.ivSelectCheck.setBackgroundResource(R.drawable.bg_selection_check_on)
                holder.ivSelectCheck.setImageResource(R.drawable.ic_check)
                holder.ivSelectCheck.setColorFilter(android.graphics.Color.WHITE)
            } else {
                holder.vSelectionOverlay.visibility = View.GONE
                holder.ivSelectCheck.setBackgroundResource(R.drawable.bg_selection_check_off)
                holder.ivSelectCheck.setImageDrawable(null)
            }
        } else {
            holder.vSelectionOverlay.visibility = View.GONE
            holder.ivSelectCheck.visibility = View.GONE
        }
        holder.view.alpha = 1.0f

        // Video card progress indicator (5% < pos < 90%)
        val posMs = if (file.resumePositionMs > 0L) file.resumePositionMs else PlaybackProgressStore.get(file.viewUrl)
        val durMs = if (file.resumeDurationMs > 0L) file.resumeDurationMs else PlaybackProgressStore.getDuration(file.viewUrl)
        if (file.kind.equals("video", ignoreCase = true) && posMs > 0L && durMs > 300_000L) {
            val pct = ((posMs * 100L) / durMs).toInt().coerceIn(0, 100)
            if (pct in 6..89) {
                holder.cardProgress.visibility = View.VISIBLE
                holder.cardProgress.progress = pct
                holder.cardProgressText.visibility = View.VISIBLE
                holder.cardProgressText.text = "${formatDurationMs(posMs)} watched"
            } else {
                holder.cardProgress.visibility = View.GONE
                holder.cardProgressText.visibility = View.GONE
            }
        } else {
            holder.cardProgress.visibility = View.GONE
            holder.cardProgressText.visibility = View.GONE
        }

        holder.view.setOnClickListener {
            if (isSelectionMode && file.kind != "folder") {
                toggleSelection(file, holder.bindingAdapterPosition)
            } else {
                onItemClick(file)
            }
        }

        holder.view.isLongClickable = true
        holder.view.setOnLongClickListener {
            onItemLongClick(file)
            true
        }
    }

    override fun getItemCount(): Int = displayItems.size

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is MediaViewHolder) {
            holder.cardPreview.tag = null
            holder.cardPreview.setImageDrawable(null)
        }
        super.onViewRecycled(holder)
    }

    fun updateList(newItems: List<MediaFile>) {
        items = newItems
        displayItems = buildGroupedItems(newItems)
        recomputeFeaturedPositions()
        notifyDataSetChanged()
    }

    private fun buildGroupedItems(raw: List<MediaFile>): List<GalleryItem> {
        if (raw.isEmpty()) return emptyList()
        if (preserveCallerOrder) {
            return raw.map { GalleryItem.Media(it) }
        }
        val folders = raw.filter { it.kind.equals("folder", ignoreCase = true) }
        val nonFolders = raw.filterNot { it.kind.equals("folder", ignoreCase = true) }

        val todayCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = todayCal.timeInMillis
        val yesterdayStart = todayStart - 86_400_000L
        val dateFmt = FMT_FULL_DATE

        val result = ArrayList<GalleryItem>(raw.size + 10)
        if (folders.isNotEmpty()) {
            result.add(GalleryItem.Header("Folders"))
            for (folder in folders) {
                result.add(GalleryItem.Media(folder))
            }
        }
        val sorted = nonFolders.sortedByDescending { it.modifiedTime }
        var lastHeader: String? = null
        for (file in sorted) {
            val header = when {
                file.modifiedTime <= 0L -> "Recent"
                file.modifiedTime >= todayStart -> "Today"
                file.modifiedTime >= yesterdayStart -> "Yesterday"
                else -> dateFmt.format(Date(file.modifiedTime))
            }
            if (header != lastHeader) {
                result.add(GalleryItem.Header(header))
                lastHeader = header
            }
            result.add(GalleryItem.Media(file))
        }
        return result
    }

    private fun formatDurationMs(ms: Long): String {
        val totalSecs = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSecs / 60L
        val secs = totalSecs % 60L
        return String.format(Locale.getDefault(), "%d:%02d", mins, secs)
    }
}
