package com.homehub.app

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Rational
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

class PlayerActivity : AppCompatActivity() {

    private lateinit var exoPlayerView: PlayerView
    private var exoPlayer: ExoPlayer? = null
    private var pendingSeekMs: Long = -1L
    private var forceSoftwareVideoDecoder: Boolean = false
    private var softwareFallbackTried: Boolean = false
    private lateinit var vlcOverlay: FrameLayout

    // Top Controls
    private lateinit var btnBack: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var btnSubtitles: ImageView
    private lateinit var btnAudioTrack: ImageView
    private lateinit var btnPip: ImageView
    private lateinit var btnQuality: TextView

    // Center Controls
    private lateinit var btnRewind: ImageButton
    private lateinit var btnCenterPlay: ImageButton
    private lateinit var btnForward: ImageButton

    // Bottom Controls
    private lateinit var tvCurrentTime: TextView
    private lateinit var vlcSeekBar: SeekBar
    private lateinit var tvDuration: TextView
    private lateinit var btnLock: ImageView
    private lateinit var btnAspect: ImageView
    private lateinit var btnOpenVlc: TextView
    private lateinit var btnRotate: ImageView
    private lateinit var btnMore: ImageView

    // VLC Gesture Indicators & Lock
    private lateinit var brightnessIndicator: LinearLayout
    private lateinit var brightnessBar: ProgressBar
    private lateinit var tvBrightnessPct: TextView
    private lateinit var volumeIndicator: LinearLayout
    private lateinit var ivVolumeIcon: ImageView
    private lateinit var volumeBar: ProgressBar
    private lateinit var tvVolumePct: TextView
    private lateinit var tvSeekIndicator: TextView
    private lateinit var btnUnlockFloating: ImageButton
    private var bufferingOverlay: View? = null
    private var tvBufferingLabel: TextView? = null

    // Full-screen resume overlay
    private lateinit var resumeOverlay: LinearLayout
    private lateinit var resumeTime: TextView
    private lateinit var btnResume: Button
    private lateinit var btnStartOver: Button

    private var videoUrl: String = ""
    private var videoTitle: String = ""
    private var filePath: String = ""
    private var currentQualityIndex = 0
    private var currentAspectIndex = 0 // 0: Fit, 1: Zoom/Crop, 2: Stretch/Fill

    private var localContentPfd: android.os.ParcelFileDescriptor? = null

    private val hideHandler = Handler(Looper.getMainLooper())
    private val progressHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideControls() }
    private val hideIndicatorsRunnable = Runnable { fadeOutIndicators() }
    private val hideSeekRunnable = Runnable { fadeOutSeekIndicator() }
    private val hideUnlockRunnable = Runnable { btnUnlockFloating.visibility = View.GONE }

    private var isLocked = false
    private var isUserSeeking = false
    private var isPlaybackEnded = false
    private var lastSeekTargetMs = -1L
    private var lastSeekSetAtMs = 0L
    private lateinit var gestureDetector: GestureDetector

    // Jellyfin-inspired playback progress / resume state (uses shared singleton OkHttpClient)
    private val playbackHttpClient get() = ClientSessionManager.httpClient
    private var positionCall: Call? = null
    private var savedResumePosMs: Long = -1L
    private var videoSizeBytes: Long = 0L
    private var resumePromptShown = false
    private var playbackStartedReported = false
    private var progressTickCount = 0

    private var optLoadingOverlay: View? = null
    private var tvOptLoadingTitle: TextView? = null
    private var tvOptLoadingSub: TextView? = null
    private var pbOptLoading: ProgressBar? = null
    private var tvOptLoadingPct: TextView? = null
    private var btnPlayOriginal: Button? = null
    @Volatile
    private var optCancelledOrStarted = false

    private var currentSpeedIndex = 0
    private val playbackSpeeds = floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
    private val playbackSpeedLabels = arrayOf("1X", "1.25X", "1.5X", "2X", "0.75X")
    private var btnSpeed: TextView? = null
    private var isLongPress2xActive = false

    private var baseVideoUrl: String = ""
    private var activeQualityParam: String = ""
    private var streamOffsetMs: Long = 0L
    private var knownDurationMs: Long = 0L
    private var initialFastSwitchDone: Boolean = false
    private var lastAutoSwitchAtMs: Long = 0L
    private var autoBufferingWatchdogRunnable: Runnable? = null
    private var isHlsStream: Boolean = false
    private var hlsUnavailableForSession: Boolean = false
    private var droppedFramesNoticeShown: Boolean = false
    private var totalDroppedFrames: Int = 0
    private val isTranscodedStream: Boolean get() = activeQualityParam.isNotEmpty() && !isHlsStream
    private val serverSupportsTranscode: Boolean
        get() = baseVideoUrl.startsWith("http", ignoreCase = true) && baseVideoUrl.contains("/stream/")
    private val QUALITIES = arrayOf("Auto (Original)", "1080p", "720p", "540p", "480p", "360p")

    private var smartBufferOverlay: View? = null
    private var tvSmartBufferTitle: TextView? = null
    private var tvSmartBufferStats: TextView? = null
    private var pbSmartBuffer: ProgressBar? = null
    private var btnSmartBufferCancel: Button? = null
    @Volatile private var smartBufferCancelled: Boolean = false
    private var smartBufferCall: Call? = null
    private var smartBufferCachedFile: java.io.File? = null
    private var keepSmartBufferOffline: Boolean = false
    private var forceSmartBuffer: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ModeManager.applyModeTheme(this)
        super.onCreate(savedInstanceState)

        // Immersive sticky fullscreen (no status bar, no nav bar)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )

        setContentView(R.layout.activity_player)

        videoUrl = intent.getStringExtra("EXTRA_VIDEO_URL") ?: ""
        baseVideoUrl = videoUrl
        videoTitle = intent.getStringExtra("EXTRA_VIDEO_TITLE") ?: "Video"
        videoSizeBytes = intent.getLongExtra("EXTRA_VIDEO_SIZE", 0L)
        forceSmartBuffer = intent.getBooleanExtra("EXTRA_SMART_BUFFER", false)
        val extraResume = intent.getLongExtra("EXTRA_RESUME_POSITION_MS", 0L)
        if (extraResume > 0L) savedResumePosMs = extraResume
        filePath = intent.getStringExtra("EXTRA_FILE_PATH")
            ?: (try { Uri.parse(videoUrl).path } catch (_: Exception) { null } ?: videoUrl)

        initViews()
        btnQuality.text = "Auto"
        setupListeners()
        startPlaybackWithSmartOptimize()
    }

    private fun initViews() {
        exoPlayerView = findViewById(R.id.exoPlayerView)
        vlcOverlay = findViewById(R.id.vlcOverlay)

        btnBack = findViewById(R.id.btnBack)
        tvTitle = findViewById(R.id.playerVideoTitle)
        btnSubtitles = findViewById(R.id.btnSubtitles)
        btnAudioTrack = findViewById(R.id.btnAudioTrack)
        btnPip = findViewById(R.id.btnPip)
        btnQuality = findViewById(R.id.btnQuality)

        btnRewind = findViewById(R.id.btnRewind)
        btnCenterPlay = findViewById(R.id.btnCenterPlay)
        btnForward = findViewById(R.id.btnForward)

        tvCurrentTime = findViewById(R.id.tvCurrentTime)
        vlcSeekBar = findViewById(R.id.vlcSeekBar)
        tvDuration = findViewById(R.id.tvDuration)
        btnLock = findViewById(R.id.btnLock)
        btnAspect = findViewById(R.id.btnAspect)
        btnOpenVlc = findViewById(R.id.btnOpenVlc)
        btnRotate = findViewById(R.id.btnRotate)
        btnMore = findViewById(R.id.btnMore)
        btnSpeed = findViewById(R.id.btnSpeed)

        brightnessIndicator = findViewById(R.id.brightnessIndicator)
        brightnessBar = findViewById(R.id.brightnessBar)
        tvBrightnessPct = findViewById(R.id.tvBrightnessPct)
        volumeIndicator = findViewById(R.id.volumeIndicator)
        ivVolumeIcon = findViewById(R.id.ivVolumeIcon)
        volumeBar = findViewById(R.id.volumeBar)
        tvVolumePct = findViewById(R.id.tvVolumePct)
        tvSeekIndicator = findViewById(R.id.tvSeekIndicator)
        btnUnlockFloating = findViewById(R.id.btnUnlockFloating)
        bufferingOverlay = findViewById(R.id.bufferingOverlay)
        tvBufferingLabel = findViewById(R.id.tvBufferingLabel)
        smartBufferOverlay = findViewById(R.id.smartBufferOverlay)
        tvSmartBufferTitle = findViewById(R.id.tvSmartBufferTitle)
        tvSmartBufferStats = findViewById(R.id.tvSmartBufferStats)
        pbSmartBuffer = findViewById(R.id.pbSmartBuffer)
        btnSmartBufferCancel = findViewById(R.id.btnSmartBufferCancel)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            btnPip.visibility = View.GONE
        }
        com.homehub.app.tv.TvUiHelper.configurePlayerForTv(
            context = this,
            playerView = exoPlayerView,
            btnLock = btnLock,
            btnRotate = btnRotate,
            btnPip = btnPip,
            focusableControls = listOf(
                btnBack, btnSubtitles, btnAudioTrack,
                btnRewind, btnCenterPlay, btnForward,
                vlcSeekBar, btnAspect, btnOpenVlc
            )
        )

        resumeOverlay = findViewById(R.id.resumeOverlay)
        resumeTime = findViewById(R.id.resumeTime)
        btnResume = findViewById(R.id.btnResume)
        btnStartOver = findViewById(R.id.btnStartOver)

        optLoadingOverlay = findViewById(R.id.optLoadingOverlay)
        tvOptLoadingTitle = findViewById(R.id.tvOptLoadingTitle)
        tvOptLoadingSub = findViewById(R.id.tvOptLoadingSub)
        pbOptLoading = findViewById(R.id.pbOptLoading)
        tvOptLoadingPct = findViewById(R.id.tvOptLoadingPct)
        btnPlayOriginal = findViewById(R.id.btnPlayOriginal)
        btnPlayOriginal?.setOnClickListener {
            launchPlaybackFromOptimizeOverlay()
        }

        tvTitle.text = videoTitle
    }

    private fun applyPlaybackSpeed(speed: Float) {
        exoPlayer?.setPlaybackSpeed(speed)
    }

    private fun setupListeners() {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        var downX = 0f
        var downY = 0f
        var gestureMode = 0 // 0=none, 1=brightness, 2=volume, 3=seek
        var startBrightness = 0.5f
        var startVolume = 0
        var pendingSeekDeltaMs = 0L

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (isLocked) {
                    toggleUnlockButton()
                } else {
                    toggleControls()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (isLocked) return true
                val width = exoPlayerView.width
                if (width > 0) {
                    if (e.x < width / 2f) {
                        seekRelative(-10_000, showControlsAfterSeek = false, showCenterFeedback = false)
                        showSeekIndicator("⏪ -10s", autoHide = true, tapX = e.x, tapY = e.y)
                    } else {
                        seekRelative(10_000, showControlsAfterSeek = false, showCenterFeedback = false)
                        showSeekIndicator("+10s ⏩", autoHide = true, tapX = e.x, tapY = e.y)
                    }
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (isLocked || gestureMode != 0 || !isPlayerReady() || !isPlayerPlaying()) return
                val view = exoPlayerView
                val width = view.width
                if (width > 0 && e.x >= width / 2f) {
                    isLongPress2xActive = true
                    applyPlaybackSpeed(2.0f)
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    showSeekIndicator("2X Speed ⏩", autoHide = false)
                }
            }
        })

        val videoTouchListener = View.OnTouchListener { v, event ->
            gestureDetector.onTouchEvent(event)
            if (isLocked) {
                return@OnTouchListener true
            }
            val width = v.width.toFloat().coerceAtLeast(1f)
            val height = v.height.toFloat().coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    gestureMode = 0
                    pendingSeekDeltaMs = 0L
                    isLongPress2xActive = false
                    startBrightness = getCurrentBrightness()
                    startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isLongPress2xActive) {
                        return@OnTouchListener true
                    }
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (gestureMode == 0 && (kotlin.math.abs(dx) > 24f || kotlin.math.abs(dy) > 24f)) {
                        gestureMode = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) 3
                        else if (downX < width / 2f) 1 else 2
                    }
                    val sensitivityFactor = 1.6f
                    when (gestureMode) {
                        1 -> {
                            val delta = (-dy / height) * sensitivityFactor
                            val next = (startBrightness + delta).coerceIn(0.01f, 1.0f)
                            setBrightness(next)
                            showBrightnessIndicator(next)
                        }
                        2 -> {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val deltaVol = ((-dy / height) * maxVol * sensitivityFactor).toInt()
                            val nextVol = (startVolume + deltaVol).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                            showVolumeIndicator(nextVol.toFloat() / maxVol.toFloat())
                        }
                        3 -> {
                            pendingSeekDeltaMs = ((dx / width) * 60_000f).toLong()
                            val secs = pendingSeekDeltaMs / 1000L
                            val label = if (secs >= 0) "+${secs}s" else "${secs}s"
                            showSeekIndicator(label, autoHide = false)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isLongPress2xActive) {
                        isLongPress2xActive = false
                        applyPlaybackSpeed(playbackSpeeds[currentSpeedIndex])
                        fadeOutSeekIndicator()
                    }
                    when (gestureMode) {
                        1, 2 -> hideIndicatorsDelayed()
                        3 -> {
                            if (kotlin.math.abs(pendingSeekDeltaMs) >= 1000L) {
                                seekRelative(pendingSeekDeltaMs, showControlsAfterSeek = false, showCenterFeedback = false)
                            }
                            hideSeekIndicatorDelayed()
                        }
                    }
                    gestureMode = 0
                }
            }
            true
        }

        exoPlayerView.setOnTouchListener(videoTouchListener)

        vlcOverlay.setOnClickListener { hideControls() }

        btnBack.setOnClickListener { finish() }

        btnSubtitles.setOnClickListener {
            showVlcTrackDialog(isAudio = false, title = "Subtitles")
        }

        btnAudioTrack.setOnClickListener {
            showVlcTrackDialog(isAudio = true, title = "Audio Track")
        }

        btnPip.setOnClickListener {
            enterPipMode()
        }

        btnLock.setOnClickListener {
            lockControls()
        }

        btnUnlockFloating.setOnClickListener {
            unlockControls()
        }

        btnRotate.setOnClickListener {
            toggleOrientation()
            resetAutoHide()
        }

        btnRewind.setOnClickListener {
            seekRelative(-10_000, showCenterFeedback = false)
            resetAutoHide()
        }

        btnCenterPlay.setOnClickListener {
            togglePlayPause()
            resetAutoHide()
        }

        btnForward.setOnClickListener {
            seekRelative(10_000, showCenterFeedback = false)
            resetAutoHide()
        }

        btnQuality.setOnClickListener {
            showQualityDialog()
        }

        btnOpenVlc.setOnClickListener {
            launchInVlc()
        }

        btnMore.setOnClickListener {
            showQualityDialog()
        }

        btnAspect.setOnClickListener {
            toggleAspectRatio()
            resetAutoHide()
        }

        btnSpeed?.setOnClickListener {
            currentSpeedIndex = (currentSpeedIndex + 1) % playbackSpeeds.size
            val speed = playbackSpeeds[currentSpeedIndex]
            val label = playbackSpeedLabels[currentSpeedIndex]
            btnSpeed?.text = label
            applyPlaybackSpeed(speed)
            resetAutoHide()
        }

        vlcSeekBar.max = 1000
        vlcSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && isPlayerReady()) {
                    val duration = getPlayerDurationMs()
                    if (duration > 0) {
                        val targetMs = (progress.toLong() * duration) / 1000L
                        tvCurrentTime.text = formatTime(targetMs)
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
                hideHandler.removeCallbacks(hideRunnable)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (isPlayerReady() && seekBar != null) {
                    val duration = getPlayerDurationMs()
                    if (duration > 0) {
                        val targetPosition = ((seekBar.progress.toLong() * duration) / 1000L).coerceIn(0L, duration)
                        seekPlayerTo(targetPosition)
                        tvCurrentTime.text = formatTime(targetPosition)
                    }
                }
                isUserSeeking = false
                resetAutoHide()
            }
        })
    }

    private fun isPlayerReady(): Boolean = exoPlayer != null

    private fun getPlayerDurationMs(): Long {
        if ((isTranscodedStream || isHlsStream) && knownDurationMs > 0L) return knownDurationMs
        val raw = (exoPlayer?.duration ?: 0L).coerceAtLeast(0L)
        if (raw > 0L && !isTranscodedStream && !isHlsStream) knownDurationMs = raw
        return raw
    }

    private fun getPlayerPositionMs(): Long {
        val raw = (exoPlayer?.currentPosition ?: 0L).coerceAtLeast(0L)
        return if (isTranscodedStream) streamOffsetMs + raw else raw
    }

    private fun isPlayerPlaying(): Boolean = exoPlayer?.isPlaying == true

    private fun setBufferingVisible(visible: Boolean, label: String = "Loading...") {
        bufferingOverlay?.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            tvBufferingLabel?.text = label
        }
    }

    private fun seekPlayerTo(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        lastSeekTargetMs = safePos
        lastSeekSetAtMs = android.os.SystemClock.elapsedRealtime()
        android.util.Log.d("GuturGuPlayer", "seekPlayerTo($safePos)")
        if (videoUrl.startsWith("http", ignoreCase = true)) {
            setBufferingVisible(true, "Loading...")
        }
        if (isTranscodedStream && baseVideoUrl.startsWith("http", ignoreCase = true)) {
            restartTranscodedStreamAt(activeQualityParam, safePos)
            return
        }
        isPlaybackEnded = false
        val player = exoPlayer
        if (player == null || player.playbackState != Player.STATE_READY) {
            // Defer seek until ExoPlayer reaches STATE_READY to avoid "restart from 0"
            pendingSeekMs = safePos
            return
        }
        pendingSeekMs = -1L
        player.seekTo(safePos)
    }

    private fun playPlayer() {
        val player = exoPlayer ?: return
        if (isPlaybackEnded || player.playbackState == Player.STATE_ENDED) {
            isPlaybackEnded = false
            player.seekTo(0L)
            vlcSeekBar.progress = 0
            tvCurrentTime.text = formatTime(0L)
        }
        player.play()
    }

    private fun pausePlayer() {
        exoPlayer?.pause()
    }

    fun seekForward10Seconds(showControlsAfterSeek: Boolean = true, showCenterFeedback: Boolean = true) {
        seekRelative(10_000L, showControlsAfterSeek, showCenterFeedback)
    }

    fun seekBackward10Seconds(showControlsAfterSeek: Boolean = true, showCenterFeedback: Boolean = true) {
        seekRelative(-10_000L, showControlsAfterSeek, showCenterFeedback)
    }

    private fun seekRelative(
        deltaMs: Long,
        showControlsAfterSeek: Boolean = true,
        showCenterFeedback: Boolean = true
    ) {
        if (!isPlayerReady()) return
        val duration = getPlayerDurationMs()
        val now = android.os.SystemClock.elapsedRealtime()
        val curPos = if (now - lastSeekSetAtMs < 1500L && lastSeekTargetMs >= 0L) {
            lastSeekTargetMs
        } else {
            getPlayerPositionMs()
        }
        val target = if (duration > 0) {
            (curPos + deltaMs).coerceIn(0L, duration)
        } else {
            (curPos + deltaMs).coerceAtLeast(0L)
        }
        seekPlayerTo(target)
        if (duration > 0) {
            vlcSeekBar.progress = ((target * 1000L) / duration).coerceIn(0L, 1000L).toInt()
        }
        tvCurrentTime.text = formatTime(target)
        if (showCenterFeedback) {
            showSeekFeedback(
                label = if (deltaMs >= 0) "+10s ⏩" else "⏪ -10s",
                isForward = deltaMs >= 0
            )
        }
        if (showControlsAfterSeek) {
            showControls()
        }
    }

    private fun showSeekFeedback(label: String, isForward: Boolean? = null) {
        val parent = tvSeekIndicator.parent as? View
        val offsetX = if (parent != null && parent.width > 0) {
            parent.width * 0.28f
        } else {
            220f * resources.displayMetrics.density
        }
        tvSeekIndicator.translationX = when (isForward) {
            true -> offsetX
            false -> -offsetX
            null -> 0f
        }
        tvSeekIndicator.translationY = 0f
        tvSeekIndicator.text = label
        tvSeekIndicator.visibility = View.VISIBLE
        tvSeekIndicator.alpha = 1f
        tvSeekIndicator.animate().cancel()
        tvSeekIndicator.animate().alpha(0f).setStartDelay(550).setDuration(250).withEndAction {
            tvSeekIndicator.visibility = View.GONE
        }.start()
    }

    private fun syncDuration() {
        if (!isPlayerReady()) return
        val duration = getPlayerDurationMs()
        if (duration > 0) {
            tvDuration.text = formatTime(duration)
        }
    }

    private fun launchPlaybackFromOptimizeOverlay() {
        if (optCancelledOrStarted) return
        optCancelledOrStarted = true
        optLoadingOverlay?.visibility = View.GONE
        initializePlayer()
    }

    private fun supportsHardware4kPlayback(): Boolean {
        return try {
            val codecs = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
            var hevc4k = false
            var avc4k = false
            for (info in codecs) {
                if (info.isEncoder) continue
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isSoftwareOnly) continue
                val lowerName = info.name.lowercase()
                if (lowerName.startsWith("omx.google.") || lowerName.startsWith("c2.android.")) continue
                for (type in info.supportedTypes) {
                    val mime = type.lowercase()
                    if (mime != "video/hevc" && mime != "video/avc") continue
                    val videoCaps = runCatching { info.getCapabilitiesForType(type).videoCapabilities }.getOrNull() ?: continue
                    if (videoCaps.isSizeSupported(3840, 2160)) {
                        if (mime == "video/hevc") hevc4k = true
                        if (mime == "video/avc") avc4k = true
                    }
                }
            }
            hevc4k && avc4k
        } catch (_: Throwable) {
            false
        }
    }

    private fun is4kNamedVideo(): Boolean {
        val text = "$videoTitle ${Uri.decode(videoUrl)}".lowercase()
        return text.contains("2160p") ||
            text.contains("3840x2160") ||
            text.contains("uhd") ||
            Regex("""\b4k\b""").containsMatchIn(text)
    }

    private fun show4kNotSupportedAndBlock() {
        if (droppedFramesNoticeShown || isFinishing || isDestroyed) return
        droppedFramesNoticeShown = true
        runCatching {
            exoPlayer?.playWhenReady = false
            exoPlayer?.stop()
        }
        setBufferingVisible(false)
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val maxQuickOptimizeBytes = 500L * 1024L * 1024L // Exact 500 MB threshold
            val extraSize = intent.getLongExtra("EXTRA_VIDEO_SIZE", 0L)
            val sizeBytes = if (extraSize > 0L) {
                extraSize
            } else {
                runCatching {
                    val u = Uri.parse(videoUrl)
                    if (u.scheme == "file" && u.path != null) {
                        java.io.File(u.path!!).takeIf { it.exists() }?.length() ?: 0L
                    } else 0L
                }.getOrDefault(0L)
            }
            val isLocalFile = videoUrl.startsWith("file://", ignoreCase = true) ||
                videoUrl.startsWith("content://", ignoreCase = true)
            val formattedSize = if (sizeBytes > 0L) {
                android.text.format.Formatter.formatShortFileSize(this@PlayerActivity, sizeBytes)
            } else ""

            val isHttpStream = videoUrl.startsWith("http://", ignoreCase = true) ||
                videoUrl.startsWith("https://", ignoreCase = true)
            val canOptimize = isLocalFile || isHttpStream

            if (sizeBytes in 1L..maxQuickOptimizeBytes && canOptimize) {
                IosDialogHelper.show(
                    context = this@PlayerActivity,
                    title = "4K Not Supported",
                    message = "This device does not support 4K video playback.\n\nThis file is under 500 MB ($formattedSize). Would you like to optimize it to 1080p?",
                    positiveText = "Optimize to 1080p",
                    negativeText = "Cancel",
                    iconRes = R.drawable.ic_apple_play,
                    cancelable = false,
                    onPositive = {
                        optCancelledOrStarted = false
                        optLoadingOverlay?.visibility = View.VISIBLE
                        tvOptLoadingTitle?.text = "Optimizing 4K → 1080p"
                        tvOptLoadingSub?.text = videoTitle
                        pbOptLoading?.isIndeterminate = true
                        tvOptLoadingPct?.text = "Preparing…"
                        if (isLocalFile) {
                            val id = com.homehub.app.VideoOptimizer.identityOf(
                                Uri.parse(videoUrl),
                                videoTitle,
                                sizeBytes,
                                0L
                            )
                            com.homehub.app.VideoOptimizer.enqueueVideos(
                                this@PlayerActivity,
                                listOf(com.homehub.app.VideoOptimizer.VideoCandidate(id))
                            )
                            pollLocalOptimizeProgress(id)
                        } else {
                            val u = Uri.parse(videoUrl)
                            val portPart = if (u.port > 0) ":${u.port}" else ""
                            val baseUrl = "${u.scheme}://${u.host}$portPart"
                            val rawFile = videoTitle.ifBlank { Uri.decode(u.lastPathSegment.orEmpty()) }
                            val encFile = Uri.encode(rawFile)
                            pollOptimizeStatus(baseUrl, encFile, videoTitle, isFirstCheck = true)
                        }
                    },
                    onNegative = { finish() }
                )
            } else {
                IosDialogHelper.show(
                    context = this@PlayerActivity,
                    title = "4K Not Supported",
                    message = "This device does not support 4K video playback.\n\nPlease use a 1080p or 720p copy instead.",
                    positiveText = "OK",
                    iconRes = R.drawable.ic_apple_play,
                    cancelable = false,
                    onPositive = { finish() }
                )
            }
        }
    }

    private fun startPlaybackWithSmartOptimize() {
        optLoadingOverlay?.visibility = View.GONE
        // Block 4K playback BEFORE starting on devices without hardware 4K decoding
        // when the server cannot live-transcode (Phone-as-Server / local file / TV).
        if (!forceSmartBuffer && is4kNamedVideo() && !supportsHardware4kPlayback() && !serverSupportsTranscode) {
            show4kNotSupportedAndBlock()
            return
        }
        if (!videoUrl.startsWith("http://", ignoreCase = true) && !videoUrl.startsWith("https://", ignoreCase = true)) {
            initializePlayer()
            return
        }
        // Only show blocking full-download overlay when user explicitly chose "Download & Play (Cache)".
        if (forceSmartBuffer) {
            startSmartBufferDownloadAndPlay()
            return
        }
        // Always Direct Play using hardware decoding — never auto-trigger 4K -> 1080p transcoding.
        ClientSessionManager.bindProcessToWifiIfNeeded(this)
        initializePlayer()
    }

    private val optimizePollClient by lazy {
        playbackHttpClient.newBuilder()
            .connectTimeout(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(2000, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
    }
    private var activeOptimizeCall: Call? = null

    private fun pollLocalOptimizeProgress(identity: com.homehub.app.VideoOptimizer.VideoIdentity) {
        if (optCancelledOrStarted || isFinishing || isDestroyed) return
        val optimizedFile = com.homehub.app.VideoOptimizer.getOptimizedFile(this, identity)
        if (optimizedFile != null && optimizedFile.exists() && optimizedFile.length() > 0L) {
            videoUrl = Uri.fromFile(optimizedFile).toString()
            baseVideoUrl = videoUrl
            launchPlaybackFromOptimizeOverlay()
            return
        }
        val state = com.homehub.app.VideoOptimizer.currentProgressState
        if (state != null && state.activeFileName == identity.fileName) {
            val pct = state.progressPercent
            optLoadingOverlay?.visibility = View.VISIBLE
            tvOptLoadingTitle?.text = "Optimizing 4K → 1080p"
            tvOptLoadingSub?.text = identity.fileName
            pbOptLoading?.isIndeterminate = pct < 0
            if (pct >= 0) {
                pbOptLoading?.progress = pct.coerceIn(0, 100)
                tvOptLoadingPct?.text = "$pct%"
            } else {
                tvOptLoadingPct?.text = "Preparing…"
            }
        } else if (state != null && state.pendingNames.contains(identity.fileName)) {
            optLoadingOverlay?.visibility = View.VISIBLE
            tvOptLoadingTitle?.text = "Queued for 1080p"
            tvOptLoadingSub?.text = identity.fileName
            pbOptLoading?.isIndeterminate = true
            tvOptLoadingPct?.text = "Waiting…"
        }
        hideHandler.postDelayed({ pollLocalOptimizeProgress(identity) }, 600L)
    }

    private fun pollOptimizeStatus(baseUrl: String, encFile: String, displayName: String, isFirstCheck: Boolean) {
        if (optCancelledOrStarted || isFinishing || isDestroyed) return
        val startParam = if (isFirstCheck) "&start=1" else ""
        val url = "$baseUrl/api/optimize-status?file=$encFile$startParam"
        val pin = ClientSessionManager.pin.orEmpty()
        val reqBuilder = Request.Builder().url(url).get()
        if (pin.isNotBlank()) reqBuilder.header("X-Session-Pin", pin)
        val req = reqBuilder.build()
        activeOptimizeCall?.cancel()
        val call = optimizePollClient.newCall(req)
        activeOptimizeCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread { launchPlaybackFromOptimizeOverlay() }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        runOnUiThread { launchPlaybackFromOptimizeOverlay() }
                        return
                    }
                    val bodyStr = res.body?.string().orEmpty()
                    val json = runCatching { JSONObject(bodyStr) }.getOrNull()
                    val status = json?.optString("status", "not_needed") ?: "not_needed"
                    val pct = json?.optInt("percent", -1) ?: -1
                    runOnUiThread {
                        if (optCancelledOrStarted || isFinishing || isDestroyed) return@runOnUiThread
                        when (status) {
                            "ready", "not_needed" -> launchPlaybackFromOptimizeOverlay()
                            "optimizing", "queued" -> {
                                optLoadingOverlay?.visibility = View.VISIBLE
                                tvOptLoadingTitle?.text = if (status == "queued") "Queued for 1080p" else "Optimizing 4K → 1080p"
                                tvOptLoadingSub?.text = displayName
                                pbOptLoading?.isIndeterminate = pct < 0
                                if (pct >= 0) {
                                    pbOptLoading?.progress = pct.coerceIn(0, 100)
                                    tvOptLoadingPct?.text = "$pct%"
                                } else {
                                    tvOptLoadingPct?.text = "Preparing…"
                                }
                                hideHandler.postDelayed({
                                    pollOptimizeStatus(baseUrl, encFile, displayName, isFirstCheck = false)
                                }, 700L)
                            }
                            else -> launchPlaybackFromOptimizeOverlay()
                        }
                    }
                }
            }
        })
    }

    private fun initializePlayer() {
        if (videoUrl.isBlank()) {
            Toast.makeText(this, "Video URL is empty", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        ClientSessionManager.bindProcessToWifiIfNeeded(this)
        fetchSavedPlaybackPosition()
        initializeExoPlayer()
    }

    private fun initializeExoPlayer() {
        if (exoPlayer != null) return
        exoPlayerView.visibility = View.VISIBLE
        exoPlayerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT

        val targetBufBytes = if (DeviceUtils.isTv(this)) 24 * 1024 * 1024 else 32 * 1024 * 1024
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000,
                50_000,
                1_500,
                3_000
            )
            .setTargetBufferBytes(targetBufBytes)
            .setBackBuffer(15_000, true)
            .build()

        val pin = ClientSessionManager.pin.orEmpty()
        val authHeaders = if (pin.isNotBlank()) mapOf("X-Session-Pin" to pin) else emptyMap()
        val baseExtractorsFactory = androidx.media3.extractor.DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
        val extractorsFactory = androidx.media3.extractor.ExtractorsFactory {
            val baseList = baseExtractorsFactory.createExtractors()
            Array(baseList.size) { idx ->
                val ext = baseList[idx]
                if (ext.underlyingImplementation is androidx.media3.extractor.mkv.MatroskaExtractor) {
                    SeekableMatroskaExtractorWrapper(
                        delegate = ext,
                        context = this,
                        mediaUri = Uri.parse(videoUrl),
                        httpClient = playbackHttpClient,
                        httpHeaders = authHeaders
                    )
                } else {
                    ext
                }
            }
        }

        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(15_000)
        if (authHeaders.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(authHeaders)
        }
        val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(this, httpFactory)

        val renderersFactory = io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                if (forceSoftwareVideoDecoder) {
                    androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                } else {
                    androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                }
            )

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
            )
            .setLoadControl(loadControl)
            .build().apply {
                setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
            }
        exoPlayer = player
        exoPlayerView.player = player

        if (DeviceUtils.isTv(this)) {
            exoPlayerView.requestFocus()
        }

        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                syncDuration()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePlayPauseIcon(isPlaying)
                if (isPlaying) {
                    syncDuration()
                    if (!playbackStartedReported) {
                        playbackStartedReported = true
                        reportPlaybackStart()
                        maybeShowResumeDialog()
                    } else {
                        reportPlaybackProgress(isPaused = false)
                    }
                } else if (playbackStartedReported && player.playbackState != Player.STATE_ENDED) {
                    reportPlaybackProgress(isPaused = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_BUFFERING) {
                    setBufferingVisible(true, "Buffering...")
                    scheduleSilentAutoQualityDowngrade()
                } else if (playbackState == Player.STATE_READY) {
                    cancelAutoQualityWatchdog()
                    setBufferingVisible(false)
                    isPlaybackEnded = false
                    syncDuration()
                    if (pendingSeekMs > 0L) {
                        val target = pendingSeekMs
                        pendingSeekMs = -1L
                        player.seekTo(target)
                    }
                    android.util.Log.d(
                        "GuturGuPlayer",
                        "Exo READY seekable=${player.isCurrentMediaItemSeekable} duration=${player.duration} pos=${player.currentPosition}"
                    )
                } else if (playbackState == Player.STATE_ENDED) {
                    cancelAutoQualityWatchdog()
                    setBufferingVisible(false)
                    isPlaybackEnded = true
                    updatePlayPauseIcon(false)
                    reportPlaybackStop(forceWatchedReset = true)
                    showControls()
                }
            }

            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                android.util.Log.d(
                    "GuturGuPlayer",
                    "ExoVideoSize: ${videoSize.width}x${videoSize.height} unappliedRot=${videoSize.unappliedRotationDegrees} pixelRatio=${videoSize.pixelWidthHeightRatio}"
                )
                val isActual4k = videoSize.width >= 3000 || videoSize.height >= 1600
                if (isActual4k && activeQualityParam.isEmpty() && !supportsHardware4kPlayback()) {
                    if (serverSupportsTranscode) {
                        if (!droppedFramesNoticeShown) {
                            droppedFramesNoticeShown = true
                            exoPlayer?.playWhenReady = false
                            exoPlayer?.pause()
                            runOnUiThread {
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                IosDialogHelper.show(
                                    context = this@PlayerActivity,
                                    title = "4K Not Supported",
                                    message = "This device does not support 4K playback.\n\nSwitch to 1080p HLS for smooth playback?",
                                    positiveText = "Switch to 1080p",
                                    negativeText = "Close",
                                    iconRes = R.drawable.ic_apple_play,
                                    cancelable = false,
                                    onPositive = {
                                        currentQualityIndex = 1
                                        applyQuality(1)
                                    },
                                    onNegative = { finish() }
                                )
                            }
                        }
                    } else {
                        show4kNotSupportedAndBlock()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== exoPlayer) return
                if (isHlsStream) {
                    val resumeAt = getPlayerPositionMs().coerceAtLeast(0L)
                    android.util.Log.w("GuturGuPlayer", "HLS playback failed (${error.errorCodeName}), falling back to legacy stream at $resumeAt")
                    hlsUnavailableForSession = true
                    isHlsStream = false
                    restartTranscodedStreamAt(activeQualityParam, resumeAt)
                    return
                }
                val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK
                if (isDecoderError && !softwareFallbackTried) {
                    val resumeAt = getPlayerPositionMs().coerceAtLeast(0L)
                    android.util.Log.w("GuturGuPlayer", "Hardware decoder failed (${error.errorCodeName}); retrying with NextLib FFmpeg decoder at $resumeAt")
                    softwareFallbackTried = true
                    forceSoftwareVideoDecoder = true
                    val oldPlayer = exoPlayer
                    exoPlayer = null
                    runCatching { oldPlayer?.release() }
                    runCatching { exoPlayerView.player = null }
                    pendingSeekMs = resumeAt
                    exoPlayerView.post {
                        if (!isFinishing && !isDestroyed) {
                            initializeExoPlayer()
                        }
                    }
                    return
                }
                android.util.Log.e("GuturGuPlayer", "ExoPlayer error: ${error.errorCodeName}", error)
                setBufferingVisible(false)
                if (isFinishing || isDestroyed) return
                IosDialogHelper.show(
                    context = this@PlayerActivity,
                    title = "Playback Notice",
                    message = "This device could not decode or stream this video directly (${error.errorCodeName}).\n\nTry 5 GHz Wi-Fi / LAN, a 1080p MP4 copy, or open it in an external player.",
                    positiveText = "External Player",
                    negativeText = "Close",
                    iconRes = R.drawable.ic_apple_play,
                    cancelable = false,
                    onPositive = { launchInVlc() },
                    onNegative = { finish() }
                )
            }
        })

        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onDroppedVideoFrames(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                if (droppedFramesNoticeShown || isFinishing || isDestroyed) return
                if (activeQualityParam.isNotEmpty() || !baseVideoUrl.startsWith("http", ignoreCase = true)) return
                totalDroppedFrames += droppedFrames
                if (droppedFrames < 30 && totalDroppedFrames < 90) return
                droppedFramesNoticeShown = true
                val canSwitchToHls = buildHlsUrl(baseVideoUrl, "1080p") != null
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (canSwitchToHls) {
                        IosDialogHelper.show(
                            context = this@PlayerActivity,
                            title = "Smooth Playback",
                            message = "This device is dropping frames on this high-resolution video.\n\nSwitch to 1080p HLS for smooth playback?",
                            positiveText = "Switch to 1080p",
                            negativeText = "Keep Original",
                            iconRes = R.drawable.ic_apple_play,
                            onPositive = {
                                currentQualityIndex = 1
                                applyQuality(1)
                            }
                        )
                    } else {
                        exoPlayer?.playWhenReady = false
                        exoPlayer?.pause()
                        IosDialogHelper.show(
                            context = this@PlayerActivity,
                            title = "4K Not Supported",
                            message = "This device does not support 4K playback for this video.\n\nPlease use a 1080p or 720p copy instead.",
                            positiveText = "OK",
                            iconRes = R.drawable.ic_apple_play,
                            cancelable = false,
                            onPositive = { finish() }
                        )
                    }
                }
            }
        })

        player.setMediaItem(MediaItem.fromUri(Uri.parse(videoUrl)))
        player.prepare()
        player.playWhenReady = true

        startProgressLoop()
        showControls()
    }

    private fun startProgressLoop() {
        progressHandler.removeCallbacksAndMessages(null)
        progressHandler.post(object : Runnable {
            override fun run() {
                if (isPlayerReady() && !isUserSeeking) {
                    syncDuration()
                    val duration = getPlayerDurationMs()
                    val pos = getPlayerPositionMs()
                    val justSeeked = android.os.SystemClock.elapsedRealtime() - lastSeekSetAtMs < 1200L
                    if (!justSeeked && duration > 0 && pos >= 0) {
                        val progress = ((pos * 1000L) / duration).coerceIn(0L, 1000L).toInt()
                        vlcSeekBar.progress = progress
                        tvCurrentTime.text = formatTime(pos)
                        val rawBuffered = (exoPlayer?.bufferedPosition ?: 0L).coerceAtLeast(0L)
                        val bufferedPos = if (isTranscodedStream) streamOffsetMs + rawBuffered else rawBuffered
                        vlcSeekBar.secondaryProgress = ((bufferedPos * 1000L) / duration).coerceIn(0L, 1000L).toInt()
                    }
                    if (isPlayerPlaying()) {
                        progressTickCount++
                        if (progressTickCount >= 20) {
                            progressTickCount = 0
                            reportPlaybackProgress(isPaused = false)
                        }
                    }
                }
                progressHandler.postDelayed(this, 500)
            }
        })
    }

    private fun togglePlayPause() {
        if (!isPlayerReady()) return
        if (isPlayerPlaying()) {
            pausePlayer()
            updatePlayPauseIcon(false)
        } else {
            playPlayer()
            updatePlayPauseIcon(true)
        }
    }

    private fun updatePlayPauseIcon(isPlaying: Boolean) {
        if (isPlaying) {
            btnCenterPlay.setImageResource(R.drawable.ic_pause)
        } else {
            btnCenterPlay.setImageResource(R.drawable.ic_play)
        }
    }

    private fun toggleAspectRatio() {
        if (!isPlayerReady()) return
        currentAspectIndex = (currentAspectIndex + 1) % 3
        when (currentAspectIndex) {
            0 -> {
                exoPlayerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                Toast.makeText(this, "Fit to Screen", Toast.LENGTH_SHORT).show()
            }
            1 -> {
                exoPlayerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                Toast.makeText(this, "Zoom / Crop", Toast.LENGTH_SHORT).show()
            }
            2 -> {
                exoPlayerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                Toast.makeText(this, "16:9 Stretch", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleControls() {
        if (vlcOverlay.visibility == View.VISIBLE) {
            hideControls()
        } else {
            showControls()
        }
    }

    private fun showControls() {
        vlcOverlay.visibility = View.VISIBLE
        resetAutoHide()
    }

    private fun hideControls() {
        vlcOverlay.visibility = View.GONE
        hideHandler.removeCallbacks(hideRunnable)
    }

    private fun resetAutoHide() {
        hideHandler.removeCallbacks(hideRunnable)
        hideHandler.postDelayed(hideRunnable, 3500)
    }

    private fun startSmartBufferDownloadAndPlay() {
        smartBufferCancelled = false
        val targetUrl = baseVideoUrl.ifBlank { videoUrl }
        smartBufferOverlay?.visibility = View.VISIBLE
        tvSmartBufferTitle?.text = "Buffering locally..."
        tvSmartBufferStats?.text = "Preparing local LAN cache..."
        pbSmartBuffer?.progress = 0
        btnSmartBufferCancel?.requestFocus()
        btnSmartBufferCancel?.setOnClickListener {
            smartBufferCancelled = true
            runCatching { smartBufferCall?.cancel() }
            smartBufferCall = null
            smartBufferOverlay?.visibility = View.GONE
            initializePlayer()
        }

        Thread {
            val result = com.homehub.app.feature.smartbuffer.SmartBufferManager.downloadToCache(
                context = this@PlayerActivity,
                videoUrl = targetUrl,
                title = videoTitle,
                knownSizeBytes = videoSizeBytes,
                isCancelled = { smartBufferCancelled || isFinishing || isDestroyed },
                onCallCreated = { call -> smartBufferCall = call },
                onProgress = { downloaded, total ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed || smartBufferCancelled) return@runOnUiThread
                        val mbDone = com.homehub.app.feature.smartbuffer.SmartBufferManager.formatMb(downloaded)
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            val mbTotal = com.homehub.app.feature.smartbuffer.SmartBufferManager.formatMb(total)
                            pbSmartBuffer?.isIndeterminate = false
                            pbSmartBuffer?.progress = pct
                            tvSmartBufferStats?.text = "$pct% ($mbDone / $mbTotal)"
                        } else {
                            pbSmartBuffer?.isIndeterminate = true
                            tvSmartBufferStats?.text = "$mbDone downloaded"
                        }
                    }
                }
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                smartBufferCall = null
                smartBufferOverlay?.visibility = View.GONE
                when (result) {
                    is com.homehub.app.feature.smartbuffer.SmartBufferManager.DownloadResult.Success -> {
                        smartBufferCachedFile = result.file
                        val localUri = Uri.fromFile(result.file).toString()
                        videoUrl = localUri
                        baseVideoUrl = localUri
                        activeQualityParam = ""
                        streamOffsetMs = 0L
                        initializeExoPlayer()
                    }
                    is com.homehub.app.feature.smartbuffer.SmartBufferManager.DownloadResult.Cancelled -> {
                        // Already fell back or exiting
                    }
                    is com.homehub.app.feature.smartbuffer.SmartBufferManager.DownloadResult.Error -> {
                        IosDialogHelper.show(
                            context = this@PlayerActivity,
                            title = "Smart Buffer",
                            message = result.message,
                            positiveText = "Stream Directly",
                            negativeText = "Close",
                            onPositive = { initializePlayer() },
                            onNegative = { finish() }
                        )
                    }
                }
            }
        }.start()
    }

    private fun showQualityDialog() {
        hideHandler.removeCallbacks(hideRunnable)
        IosDialogHelper.showList(
            context = this,
            title = "Video Quality",
            items = QUALITIES,
            checkedIndex = currentQualityIndex,
            onCancel = { resetAutoHide() }
        ) { which ->
            currentQualityIndex = which
            applyQuality(which)
            hideControls()
        }
    }

    private fun cancelAutoQualityWatchdog() {
        autoBufferingWatchdogRunnable?.let { hideHandler.removeCallbacks(it) }
        autoBufferingWatchdogRunnable = null
    }

    private fun scheduleSilentAutoQualityDowngrade() {
        if (!serverSupportsTranscode) return
        if (knownDurationMs <= 0L) return
        cancelAutoQualityWatchdog()
        val runnable = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            val p = exoPlayer ?: return@Runnable
            if (p.playbackState != Player.STATE_BUFFERING) return@Runnable
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastAutoSwitchAtMs < 10_000L) return@Runnable
            val nextQuality = when (activeQualityParam) {
                "" -> "720p"
                "1080p" -> "720p"
                "720p", "540p" -> "480p"
                "480p" -> "360p"
                else -> return@Runnable
            }
            lastAutoSwitchAtMs = now
            restartTranscodedStreamAt(nextQuality, getPlayerPositionMs())
        }
        autoBufferingWatchdogRunnable = runnable
        hideHandler.postDelayed(runnable, 4_500L)
    }

    private fun buildHlsUrl(streamUrl: String, qualityParam: String): String? {
        if (qualityParam.isEmpty() || !streamUrl.startsWith("http", ignoreCase = true)) return null
        val noQuery = streamUrl.substringBefore("?")
        val idx = noQuery.indexOf("/stream/")
        if (idx < 0) return null
        val origin = noQuery.substring(0, idx)
        val rel = noQuery.substring(idx + "/stream/".length).trimEnd('/')
        if (rel.isEmpty()) return null
        return "$origin/hls/$rel/playlist.m3u8?quality=$qualityParam"
    }

    private fun restartTranscodedStreamAt(qualityParam: String, posMs: Long) {
        if (qualityParam.isNotEmpty() && !serverSupportsTranscode) return
        if (knownDurationMs <= 0L) {
            val d = getPlayerDurationMs()
            if (d > 0L) knownDurationMs = d
        }
        activeQualityParam = qualityParam
        totalDroppedFrames = 0
        btnQuality.text = if (qualityParam.isEmpty()) "Auto" else qualityParam
        cancelAutoQualityWatchdog()
        lastAutoSwitchAtMs = android.os.SystemClock.elapsedRealtime()

        val exo = exoPlayer
        val hlsUrl = if (qualityParam.isNotEmpty() && !hlsUnavailableForSession && exo != null) {
            buildHlsUrl(baseVideoUrl, qualityParam)
        } else {
            null
        }
        if (hlsUrl != null && exo != null) {
            isHlsStream = true
            streamOffsetMs = 0L
            videoUrl = hlsUrl
            setBufferingVisible(true, "Loading...")
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(hlsUrl))
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .build()
            exo.setMediaItem(mediaItem)
            exo.prepare()
            if (posMs > 0L) {
                exo.seekTo(posMs)
            }
            exo.playWhenReady = true
            return
        }

        isHlsStream = false
        streamOffsetMs = if (qualityParam.isEmpty()) 0L else posMs.coerceAtLeast(0L)
        val sep = if (baseVideoUrl.contains("?")) "&" else "?"
        val sec = (posMs / 1000L).coerceAtLeast(0L)
        val newUrl = when {
            qualityParam.isEmpty() -> baseVideoUrl
            sec > 0L -> "${baseVideoUrl}${sep}quality=$qualityParam&t=$sec"
            else -> "${baseVideoUrl}${sep}quality=$qualityParam"
        }
        videoUrl = newUrl
        setBufferingVisible(true, "Loading...")
        if (exo != null) {
            exo.setMediaItem(MediaItem.fromUri(Uri.parse(newUrl)))
            exo.prepare()
            if (qualityParam.isEmpty() && posMs > 0L) {
                pendingSeekMs = posMs
            }
            exo.playWhenReady = true
        }
    }

    private fun applyQuality(index: Int) {
        val qualityParam = when (index) {
            1 -> "1080p"
            2 -> "720p"
            3 -> "480p"
            4 -> "480p"
            5 -> "360p"
            else -> ""
        }
        if (qualityParam.isNotEmpty() && !serverSupportsTranscode) {
            currentQualityIndex = 0
            btnQuality.text = "Auto"
            IosDialogHelper.show(
                context = this,
                title = "Original Quality Only",
                message = "Live quality switching is only available on PC Server.\n\nPhone-as-Server streams the original file.",
                positiveText = "OK",
                iconRes = R.drawable.ic_apple_play
            )
            return
        }
        if (baseVideoUrl.startsWith("http", ignoreCase = true)) {
            restartTranscodedStreamAt(qualityParam, getPlayerPositionMs())
        }
    }

    private fun launchInVlc() {
        pausePlayer()
        val externalUrl = videoUrl
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(externalUrl), "video/*")
                putExtra("title", videoTitle)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(viewIntent, "Open with External Player"))
        } catch (_: Exception) {
            Toast.makeText(this, "No external video player found", Toast.LENGTH_SHORT).show()
            playPlayer()
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSecs = (ms / 1000).coerceAtLeast(0)
        val hours = totalSecs / 3600
        val minutes = (totalSecs % 3600) / 60
        val seconds = totalSecs % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val controlsVisible = vlcOverlay.visibility == View.VISIBLE
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    android.util.Log.d("GuturGuPlayer", "dispatchKeyEvent: MEDIA_FAST_FORWARD")
                    seekForward10Seconds()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    android.util.Log.d("GuturGuPlayer", "dispatchKeyEvent: MEDIA_REWIND")
                    seekBackward10Seconds()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!controlsVisible || vlcSeekBar.hasFocus() || exoPlayerView.hasFocus()) {
                        android.util.Log.d("GuturGuPlayer", "dispatchKeyEvent: DPAD_RIGHT seek +10s")
                        seekForward10Seconds(showControlsAfterSeek = controlsVisible, showCenterFeedback = true)
                        if (controlsVisible) resetAutoHide()
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!controlsVisible || vlcSeekBar.hasFocus() || exoPlayerView.hasFocus()) {
                        android.util.Log.d("GuturGuPlayer", "dispatchKeyEvent: DPAD_LEFT seek -10s")
                        seekBackward10Seconds(showControlsAfterSeek = controlsVisible, showCenterFeedback = true)
                        if (controlsVisible) resetAutoHide()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val controlsVisible = vlcOverlay.visibility == View.VISIBLE
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (!controlsVisible) {
                    showControls()
                    if (DeviceUtils.isTv(this)) btnCenterPlay.requestFocus()
                    true
                } else {
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBackward10Seconds()
                true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekForward10Seconds()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!controlsVisible || vlcSeekBar.hasFocus() || exoPlayerView.hasFocus()) {
                    seekBackward10Seconds(showControlsAfterSeek = controlsVisible, showCenterFeedback = true)
                    if (controlsVisible) resetAutoHide()
                    true
                } else {
                    resetAutoHide()
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!controlsVisible || vlcSeekBar.hasFocus() || exoPlayerView.hasFocus()) {
                    seekForward10Seconds(showControlsAfterSeek = controlsVisible, showCenterFeedback = true)
                    if (controlsVisible) resetAutoHide()
                    true
                } else {
                    resetAutoHide()
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!controlsVisible) {
                    showControls()
                    if (DeviceUtils.isTv(this)) btnCenterPlay.requestFocus()
                    true
                } else {
                    resetAutoHide()
                    super.onKeyDown(keyCode, event)
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayPause()
                true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (controlsVisible && DeviceUtils.isTv(this)) {
                    vlcOverlay.visibility = View.GONE
                    exoPlayerView.requestFocus()
                } else {
                    finish()
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
        }
    }

    private fun getCurrentBrightness(): Float {
        val windowVal = window.attributes.screenBrightness
        if (windowVal >= 0f) return windowVal.coerceIn(0.01f, 1.0f)
        return try {
            val sysVal = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            (sysVal / 255f).coerceIn(0.01f, 1.0f)
        } catch (_: Exception) {
            0.5f
        }
    }

    private fun setBrightness(level: Float) {
        val clamped = level.coerceIn(0.01f, 1.0f)
        window.attributes = window.attributes.apply { screenBrightness = clamped }
    }

    private fun showBrightnessIndicator(level: Float) {
        hideHandler.removeCallbacks(hideIndicatorsRunnable)
        val pct = (level * 100f).toInt().coerceIn(1, 100)
        volumeIndicator.animate().cancel()
        volumeIndicator.visibility = View.GONE
        brightnessIndicator.animate().cancel()
        if (brightnessIndicator.visibility != View.VISIBLE) {
            brightnessIndicator.alpha = 0f
            brightnessIndicator.visibility = View.VISIBLE
            brightnessIndicator.animate().alpha(1f).setDuration(100).start()
        } else {
            brightnessIndicator.alpha = 1f
        }
        brightnessBar.progress = pct
        tvBrightnessPct.text = "$pct%"
    }

    private fun showVolumeIndicator(ratio: Float) {
        hideHandler.removeCallbacks(hideIndicatorsRunnable)
        val pct = (ratio * 100f).toInt().coerceIn(0, 100)
        brightnessIndicator.animate().cancel()
        brightnessIndicator.visibility = View.GONE
        volumeIndicator.animate().cancel()
        if (volumeIndicator.visibility != View.VISIBLE) {
            volumeIndicator.alpha = 0f
            volumeIndicator.visibility = View.VISIBLE
            volumeIndicator.animate().alpha(1f).setDuration(100).start()
        } else {
            volumeIndicator.alpha = 1f
        }
        volumeBar.progress = pct
        tvVolumePct.text = "$pct%"
        ivVolumeIcon.setImageResource(if (pct == 0) R.drawable.ic_volume_mute else R.drawable.ic_volume)
    }

    private fun hideIndicatorsDelayed() {
        hideHandler.removeCallbacks(hideIndicatorsRunnable)
        hideHandler.postDelayed(hideIndicatorsRunnable, 800)
    }

    private fun fadeOutIndicators() {
        if (brightnessIndicator.visibility == View.VISIBLE) {
            brightnessIndicator.animate().alpha(0f).setDuration(300).withEndAction {
                brightnessIndicator.visibility = View.GONE
            }.start()
        }
        if (volumeIndicator.visibility == View.VISIBLE) {
            volumeIndicator.animate().alpha(0f).setDuration(300).withEndAction {
                volumeIndicator.visibility = View.GONE
            }.start()
        }
    }

    private fun showSeekIndicator(
        text: String,
        autoHide: Boolean = true,
        tapX: Float? = null,
        tapY: Float? = null
    ) {
        hideHandler.removeCallbacks(hideSeekRunnable)
        tvSeekIndicator.animate().cancel()
        val parent = tvSeekIndicator.parent as? View
        if (tapX != null && tapY != null && parent != null && parent.width > 0 && parent.height > 0) {
            val marginX = 120f
            val marginY = 100f
            val safeX = tapX.coerceIn(marginX, (parent.width - marginX).coerceAtLeast(marginX))
            val safeY = tapY.coerceIn(marginY, (parent.height - marginY).coerceAtLeast(marginY))
            tvSeekIndicator.translationX = safeX - (parent.width / 2f)
            tvSeekIndicator.translationY = safeY - (parent.height / 2f)
        } else {
            tvSeekIndicator.translationX = 0f
            tvSeekIndicator.translationY = 0f
        }
        tvSeekIndicator.alpha = 1f
        tvSeekIndicator.text = text
        tvSeekIndicator.visibility = View.VISIBLE
        if (autoHide) {
            hideSeekIndicatorDelayed()
        }
    }

    private fun hideSeekIndicatorDelayed() {
        hideHandler.removeCallbacks(hideSeekRunnable)
        hideHandler.postDelayed(hideSeekRunnable, 800)
    }

    private fun fadeOutSeekIndicator() {
        if (tvSeekIndicator.visibility == View.VISIBLE) {
            tvSeekIndicator.animate().alpha(0f).setDuration(200).withEndAction {
                tvSeekIndicator.visibility = View.GONE
            }.start()
        }
    }

    private fun lockControls() {
        isLocked = true
        hideControls()
        toggleUnlockButton(forceShow = true)
    }

    private fun unlockControls() {
        isLocked = false
        hideHandler.removeCallbacks(hideUnlockRunnable)
        btnUnlockFloating.visibility = View.GONE
        showControls()
    }

    private fun toggleUnlockButton(forceShow: Boolean = false) {
        hideHandler.removeCallbacks(hideUnlockRunnable)
        if (forceShow || btnUnlockFloating.visibility != View.VISIBLE) {
            btnUnlockFloating.visibility = View.VISIBLE
            hideHandler.postDelayed(hideUnlockRunnable, 2500)
        } else {
            btnUnlockFloating.visibility = View.GONE
        }
    }

    private fun toggleOrientation() {
        val current = resources.configuration.orientation
        requestedOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            hideControls()
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            hideControls()
            brightnessIndicator.visibility = View.GONE
            volumeIndicator.visibility = View.GONE
            tvSeekIndicator.visibility = View.GONE
            btnUnlockFloating.visibility = View.GONE
        }
    }

    private fun showVlcTrackDialog(isAudio: Boolean, title: String) {
        val player = exoPlayer ?: return
        hideHandler.removeCallbacks(hideRunnable)
        val trackType = if (isAudio) androidx.media3.common.C.TRACK_TYPE_AUDIO else androidx.media3.common.C.TRACK_TYPE_TEXT
        val groups = player.currentTracks.groups.filter { it.type == trackType && it.length > 0 }
        if (groups.isEmpty()) {
            Toast.makeText(this, "No $title tracks available", Toast.LENGTH_SHORT).show()
            resetAutoHide()
            return
        }
        val items = mutableListOf<Pair<String, Pair<androidx.media3.common.TrackGroup, Int>>>()
        var checkedIndex = 0
        groups.forEach { g ->
            for (i in 0 until g.length) {
                val fmt = g.getTrackFormat(i)
                val lang = fmt.language?.uppercase().orEmpty()
                val lbl = fmt.label ?: if (lang.isNotBlank()) "$title ($lang)" else "Track ${items.size + 1}"
                if (g.isTrackSelected(i)) checkedIndex = items.size
                items.add(lbl to (g.mediaTrackGroup to i))
            }
        }
        IosDialogHelper.showList(
            context = this,
            title = title,
            items = items.map { it.first }.toTypedArray(),
            checkedIndex = checkedIndex,
            onCancel = { resetAutoHide() }
        ) { which ->
            val (group, trackIdx) = items[which].second
            val override = androidx.media3.common.TrackSelectionOverride(group, listOf(trackIdx))
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(trackType)
                .addOverride(override)
                .build()
            resetAutoHide()
        }
    }

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) return
        pausePlayer()
    }

    override fun onDestroy() {
        optCancelledOrStarted = true
        smartBufferCancelled = true
        runCatching { smartBufferCall?.cancel() }
        smartBufferCall = null
        if (!keepSmartBufferOffline) {
            com.homehub.app.feature.smartbuffer.SmartBufferManager.deleteCacheFile(smartBufferCachedFile)
        }
        smartBufferCachedFile = null
        super.onDestroy()
        activeOptimizeCall?.cancel()
        activeOptimizeCall = null
        positionCall?.cancel()
        reportPlaybackStop(forceWatchedReset = false)
        hideHandler.removeCallbacksAndMessages(null)
        progressHandler.removeCallbacksAndMessages(null)
        exoPlayerView.handler?.removeCallbacksAndMessages(null)
        exoPlayerView.player = null
        exoPlayer?.release()
        exoPlayer = null
        runCatching { localContentPfd?.close() }
        localContentPfd = null
        val tempPath = intent.getStringExtra("EXTRA_DELETE_TEMP_PATH")
        if (!tempPath.isNullOrBlank()) {
            runCatching { java.io.File(tempPath).delete() }
        }
    }

    // ── Jellyfin-inspired Playback Progress & Resume ──────────────────────────

    private fun isRemoteStream(): Boolean =
        videoUrl.startsWith("http://", ignoreCase = true) || videoUrl.startsWith("https://", ignoreCase = true)

    private fun fetchSavedPlaybackPosition() {
        if (filePath.isBlank() || !isRemoteStream()) return
        val encoded = URLEncoder.encode(filePath, "UTF-8")
        val url = ServerConfig.getFullUrl(this, "/api/playback/position?file=$encoded")
        val req = try { Request.Builder().url(url).get().build() } catch (_: IllegalArgumentException) { return }
        activeOptimizeCall?.cancel()
        activeOptimizeCall = null
        positionCall?.cancel()
        val call = playbackHttpClient.newCall(req)
        positionCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Silent — PC server or offline
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) return
                    val bodyStr = res.body?.string() ?: return
                    try {
                        val posMs = JSONObject(bodyStr).optLong("positionMs", 0L)
                        if (posMs > 0L) {
                            runOnUiThread {
                                savedResumePosMs = posMs
                                maybeShowResumeDialog()
                            }
                        }
                    } catch (_: Exception) { }
                }
            }
        })
    }

    private fun maybeShowResumeDialog() {
        if (resumePromptShown || isFinishing || isDestroyed) return
        if (!isPlayerReady()) return
        val posMs = savedResumePosMs
        val duration = getPlayerDurationMs()
        if (posMs <= 0L || duration <= 300_000L) return // Jellyfin min duration: 300s

        val pct = (posMs.toDouble() / duration.toDouble()) * 100.0
        if (pct <= 5.0 || pct >= 90.0) return // Jellyfin thresholds: >5% and <90%

        resumePromptShown = true
        pausePlayer()
        showResumeOverlay(posMs)
    }

    private fun showResumeOverlay(positionMs: Long) {
        val timeStr = formatTime(positionMs)
        resumeTime.text = "from $timeStr"
        btnResume.text = "▶ Resume from $timeStr"
        resumeOverlay.visibility = View.VISIBLE
        btnResume.requestFocus()

        btnResume.setOnClickListener {
            resumeOverlay.visibility = View.GONE
            if (isPlayerReady()) {
                playPlayer()
                seekPlayerTo(positionMs)
            }
        }
        btnStartOver.setOnClickListener {
            resumeOverlay.visibility = View.GONE
            if (isPlayerReady()) {
                playPlayer()
                seekPlayerTo(0L)
            }
        }
    }

    private fun reportPlaybackStart() {
        if (filePath.isBlank()) return
        val url = ServerConfig.getFullUrl(this, "/api/playback/start")
        val json = JSONObject().apply {
            put("file", filePath)
            put("positionMs", getPlayerPositionMs())
        }
        postPlaybackJson(url, json)
    }

    private fun reportPlaybackProgress(isPaused: Boolean) {
        if (filePath.isBlank() || !isPlayerReady()) return
        val url = ServerConfig.getFullUrl(this, "/api/playback/progress")
        val pos = getPlayerPositionMs()
        val dur = getPlayerDurationMs()
        com.homehub.app.tv.TvContinueWatchingStore.saveProgress(this, videoTitle, videoSizeBytes, pos, dur)
        val json = JSONObject().apply {
            put("file", filePath)
            put("positionMs", pos)
            put("durationMs", dur)
            put("isPaused", isPaused)
        }
        postPlaybackJson(url, json)
    }

    private fun reportPlaybackStop(forceWatchedReset: Boolean) {
        if (filePath.isBlank() || !isPlayerReady()) return
        val duration = getPlayerDurationMs()
        val pos = getPlayerPositionMs()
        val isWatched = forceWatchedReset || (duration > 0L && pos >= (duration * 0.90).toLong())
        if (isWatched) {
            com.homehub.app.tv.TvContinueWatchingStore.removeEntry(this, videoTitle)
        } else {
            com.homehub.app.tv.TvContinueWatchingStore.saveProgress(this, videoTitle, videoSizeBytes, pos, duration.coerceAtLeast(0L))
        }
        val finalPos = if (isWatched) 0L else pos
        val url = ServerConfig.getFullUrl(this, "/api/playback/stop")
        val json = JSONObject().apply {
            put("file", filePath)
            put("positionMs", finalPos)
            put("durationMs", duration.coerceAtLeast(0L))
        }
        postPlaybackJson(url, json)
    }

    private fun postPlaybackJson(url: String, json: JSONObject) {
        if (!isRemoteStream()) return
        val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val req = try { Request.Builder().url(url).post(body).build() } catch (_: IllegalArgumentException) { return }
        playbackHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { /* silent */ }
            override fun onResponse(call: Call, response: Response) { response.close() }
        })
    }
}
