package com.homehub.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * CloudStream-style in-app updater that checks GitHub Releases (both Stable and Beta),
 * downloads the matching ABI APK directly inside the app with live progress,
 * and opens the Android package installer immediately upon completion.
 *
 * NOTE: Remove this class and REQUEST_INSTALL_PACKAGES before submitting to Google Play Store.
 */
object InAppUpdater {

    private const val RELEASES_API_URL =
        "https://api.github.com/repos/abhi-buddy007/guturgu-releases-/releases?per_page=10"
    /**
     * Optional backup update mirror (Vercel / Cloudflare R2 / custom HTTPS hosting).
     * Set to your deployed `version.json` URL (e.g. "https://guturgu.vercel.app/version.json").
     * Used automatically when GitHub Releases API is unreachable or rate-limited.
     */
    private const val FALLBACK_RELEASES_JSON_URL = "https://guturgu-updates.vercel.app/version.json"
    private const val ALLOWED_HOST_1 = "github.com"
    private const val ALLOWED_HOST_2 = "release-assets.githubusercontent.com"
    private const val ALLOWED_HOST_3 = "objects.githubusercontent.com"
    private val ALLOWED_MIRROR_SUFFIXES = listOf(".vercel.app", ".r2.dev")

    private fun isAllowedDownloadHost(host: String): Boolean {
        val h = host.lowercase()
        if (h == ALLOWED_HOST_1 || h == ALLOWED_HOST_2 || h == ALLOWED_HOST_3) return true
        return ALLOWED_MIRROR_SUFFIXES.any { h.endsWith(it) }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var checkedThisSession = false
    @Volatile private var checkInFlight = false
    @Volatile private var downloadCancelled = false

    private data class ReleaseInfo(
        val version: String,
        val isBeta: Boolean,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long
    )

    fun check(context: Context, silent: Boolean = true) {
        val appContext = context.applicationContext
        if (silent && (checkedThisSession || checkInFlight)) return
        checkInFlight = true
        val actRef = java.lang.ref.WeakReference(context as? Activity)

        val currentVersion = try {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "0"
        } catch (_: Exception) {
            "0"
        }

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val isCurrentBeta = currentVersion.contains("beta", ignoreCase = true)
                var latest: ReleaseInfo? = null
                var primaryOk = false
                try {
                    conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6_000
                        readTimeout = 8_000
                        useCaches = false
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("User-Agent", "GuturGu/$currentVersion")
                    }
                    if (conn.responseCode in 200..299) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val releases = JSONArray(body)
                        latest = pickNewestRelease(releases, isCurrentBeta)
                        primaryOk = true
                    }
                } catch (_: Exception) {
                    primaryOk = false
                } finally {
                    conn?.disconnect()
                    conn = null
                }

                // Always check Vercel mirror too: use it if GitHub failed OR if Vercel has a newer version
                if (FALLBACK_RELEASES_JSON_URL.isNotBlank()) {
                    val mirrorLatest = fetchFromFallbackMirror(isCurrentBeta, currentVersion)
                    if (mirrorLatest != null) {
                        primaryOk = true
                        if (latest == null || isNewer(mirrorLatest.version, latest.version)) {
                            latest = mirrorLatest
                        }
                    }
                }

                if (!primaryOk) {
                    if (!silent) postToast(appContext, "Couldn't check for updates")
                    return@Thread
                }
                checkedThisSession = true

                if (latest == null || !isNewer(latest.version, currentVersion)) {
                    if (!silent) {
                        postToast(appContext, "You're on the latest version (v$currentVersion)")
                    }
                    return@Thread
                }

                mainHandler.post {
                    val act = actRef.get()
                    if (act != null && !act.isFinishing && !act.isDestroyed) {
                        showUpdateDialog(act, currentVersion, latest)
                    }
                }
            } catch (_: Exception) {
                if (!silent) postToast(appContext, "Couldn't check for updates")
            } finally {
                checkInFlight = false
                conn?.disconnect()
            }
        }.start()
    }

    private fun fetchFromFallbackMirror(onlyBeta: Boolean, currentVersion: String): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(FALLBACK_RELEASES_JSON_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "GuturGu/$currentVersion")
            }
            if (conn.responseCode !in 200..299) return null
            val obj = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val channel = if (onlyBeta) obj.optJSONObject("beta") else obj.optJSONObject("stable")
            channel ?: return null
            val ver = channel.optString("version").trim()
            val abi = if (Build.SUPPORTED_ABIS.any { it.contains("arm64") }) "arm64-v8a" else "armeabi-v7a"
            val apkUrl = channel.optString(abi).ifBlank { channel.optString("apkUrl") }.trim()
            if (ver.isBlank() || !apkUrl.startsWith("https://")) return null
            val host = runCatching { URL(apkUrl).host.lowercase() }.getOrDefault("")
            if (!isAllowedDownloadHost(host)) return null
            ReleaseInfo(
                version = ver,
                isBeta = onlyBeta,
                notes = channel.optString("notes").trim(),
                apkUrl = apkUrl,
                apkName = "guturgu-v$ver-$abi.apk",
                apkSizeBytes = channel.optLong("sizeBytes", 0L)
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun pickNewestRelease(releases: JSONArray, onlyBeta: Boolean): ReleaseInfo? {
        var best: ReleaseInfo? = null
        val versionRegex = Regex("""(\d+\.\d+\.\d+(?:-beta)?)""", RegexOption.IGNORE_CASE)
        for (i in 0 until releases.length()) {
            val obj = releases.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            val tag = obj.optString("tag_name")
            val name = obj.optString("name")
            val assets = obj.optJSONArray("assets") ?: continue
            val pickedAsset = pickMatchingApkAsset(assets) ?: continue

            val ver = versionRegex.find(name)?.groupValues?.getOrNull(1)
                ?: versionRegex.find(tag)?.groupValues?.getOrNull(1)
                ?: versionRegex.find(pickedAsset.first)?.groupValues?.getOrNull(1)
                ?: continue
            val isBeta = obj.optBoolean("prerelease", false) ||
                tag.contains("beta", ignoreCase = true) ||
                ver.contains("beta", ignoreCase = true)
            // Strict channel separation: Beta only receives Beta updates, Stable only receives Stable updates.
            if (isBeta != onlyBeta) continue
            val notes = obj.optString("body")
                .replace(Regex("""^#+\s*""", RegexOption.MULTILINE), "")
                .replace("**", "")
                .replace("`", "")
                .trim()
                .ifBlank { "Bug fixes and performance improvements." }

            val candidate = ReleaseInfo(
                version = ver,
                isBeta = isBeta,
                notes = notes,
                apkUrl = pickedAsset.second,
                apkName = pickedAsset.first,
                apkSizeBytes = pickedAsset.third
            )
            if (best == null || isNewer(candidate.version, best.version)) {
                best = candidate
            }
        }
        return best
    }

    private fun pickMatchingApkAsset(assets: JSONArray): Triple<String, String, Long>? {
        val abis = Build.SUPPORTED_ABIS ?: emptyArray()
        val preferredAbi = when {
            abis.any { it.equals("arm64-v8a", ignoreCase = true) } -> "arm64-v8a"
            abis.any { it.equals("armeabi-v7a", ignoreCase = true) } -> "armeabi-v7a"
            abis.any { it.equals("x86_64", ignoreCase = true) } -> "x86_64"
            else -> "arm64-v8a"
        }

        var abiMatch: Triple<String, String, Long>? = null
        var fallback: Triple<String, String, Long>? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            val url = a.optString("browser_download_url")
            val size = a.optLong("size", 0L)
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (name.contains("tv", ignoreCase = true)) continue
            if (!url.startsWith("https://$ALLOWED_HOST_1/")) continue
            val entry = Triple(name, url, size)
            if (name.contains(preferredAbi, ignoreCase = true)) {
                abiMatch = entry
                break
            }
            if (fallback == null && !name.contains("x86", ignoreCase = true)) {
                fallback = entry
            }
        }
        return abiMatch ?: fallback
    }

    private fun isNewer(latest: String, current: String): Boolean {
        fun nums(v: String) = Regex("\\d+").findAll(v.substringBefore("-")).mapNotNull { it.value.toIntOrNull() }.toList()
        val a = nums(latest)
        val b = nums(current)
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        // Same numeric version: Stable > Beta
        val latestBeta = latest.contains("beta", ignoreCase = true)
        val currentBeta = current.contains("beta", ignoreCase = true)
        return currentBeta && !latestBeta
    }

    private fun showUpdateDialog(activity: Activity, currentVersion: String, release: ReleaseInfo) {
        val dm = activity.resources.displayMetrics
        val density = dm.density
        val accent = ModeManager.resolveThemeColor(activity, R.attr.modePrimaryLight, Color.parseColor("#9D6BFF"))
        val accentBg = ModeManager.resolveThemeColor(activity, R.attr.modePrimary, Color.parseColor("#7C4DFF"))

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * density).toInt()
            setPadding(pad, pad, pad, (14 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5181720"))
                cornerRadius = 18 * density
                setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
            }
        }

        val tagLabel = if (release.isBeta) "BETA" else "STABLE"
        val tvTitle = TextView(activity).apply {
            text = "Update Available  ($tagLabel)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvVersion = TextView(activity).apply {
            val sizeMb = if (release.apkSizeBytes > 0L) {
                "  •  %.1f MB".format(release.apkSizeBytes / 1048576.0)
            } else ""
            text = "v$currentVersion  →  v${release.version}$sizeMb"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, (4 * density).toInt(), 0, (10 * density).toInt())
        }
        val tvNotes = TextView(activity).apply {
            text = release.notes
            setTextColor(Color.parseColor("#CBD2DC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 8
            isVerticalScrollBarEnabled = true
            movementMethod = ScrollingMovementMethod()
            setLineSpacing(2 * density, 1.1f)
            setPadding(0, 0, 0, (14 * density).toInt())
        }

        val progressContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (4 * density).toInt(), 0, (12 * density).toInt())
        }
        val pb = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (8 * density).toInt()
            )
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2A2D38"))
        }
        val tvProgress = TextView(activity).apply {
            text = "Starting download..."
            setTextColor(Color.parseColor("#CBD2DC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        progressContainer.addView(pb)
        progressContainer.addView(tvProgress)

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val btnSecondary = Button(activity).apply {
            text = "Later"
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = true
            setTextColor(Color.parseColor("#B0B4BE"))
            background = activity.getDrawable(R.drawable.bg_tv_focus_pill)
            setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
        }
        val btnPrimary = Button(activity).apply {
            text = "Update"
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = true
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(accentBg)
                    cornerRadius = 12 * density
                    setStroke((2.5f * density).toInt(), Color.WHITE)
                })
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(accentBg)
                    cornerRadius = 12 * density
                })
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (40 * density).toInt()
            ).apply {
                marginStart = (10 * density).toInt()
            }
            layoutParams = lp
            setPadding((18 * density).toInt(), 0, (18 * density).toInt(), 0)
        }
        btnRow.addView(btnSecondary)
        btnRow.addView(btnPrimary)
        btnPrimary.post { btnPrimary.requestFocus() }

        root.addView(tvTitle)
        root.addView(tvVersion)
        root.addView(tvNotes)
        root.addView(progressContainer)
        root.addView(btnRow)

        dialog.setContentView(root)
        val widthPx = minOf(dm.widthPixels - (40 * density).toInt(), (310 * density).toInt())
            .coerceAtLeast((240 * density).toInt())
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            attributes?.windowAnimations = R.style.DialogScaleAnimation
        }

        var downloadedApk: File? = null

        btnSecondary.setOnClickListener {
            downloadCancelled = true
            dialog.dismiss()
        }

        btnPrimary.setOnClickListener {
            val readyApk = downloadedApk
            if (readyApk != null && readyApk.isFile) {
                launchInstaller(activity, readyApk)
                return@setOnClickListener
            }

            // Switch dialog into in-app download progress mode
            downloadCancelled = false
            dialog.setCancelable(false)
            tvTitle.text = "Downloading Update"
            tvNotes.visibility = View.GONE
            progressContainer.visibility = View.VISIBLE
            btnPrimary.visibility = View.GONE
            btnSecondary.text = "Cancel"

            startDownload(
                context = activity.applicationContext,
                url = release.apkUrl,
                expectedBytes = release.apkSizeBytes,
                onProgress = { pct, doneBytes, totalBytes ->
                    mainHandler.post {
                        if (activity.isFinishing || activity.isDestroyed) return@post
                        pb.isIndeterminate = totalBytes <= 0L
                        pb.progress = pct.coerceIn(0, 100)
                        val doneMb = doneBytes / 1048576.0
                        val totalMb = totalBytes / 1048576.0
                        val doneText = "%.1f".format(java.util.Locale.US, doneMb)
                        val totalText = "%.1f".format(java.util.Locale.US, totalMb)
                        tvProgress.text = if (totalBytes > 0L) {
                            "$pct%  •  $doneText / $totalText MB"
                        } else {
                            "$doneText MB downloaded"
                        }
                    }
                },
                onComplete = { apkFile ->
                    mainHandler.post {
                        if (activity.isFinishing || activity.isDestroyed) return@post
                        downloadedApk = apkFile
                        dialog.setCancelable(true)
                        tvTitle.text = "Ready to Install"
                        pb.progress = 100
                        tvProgress.text = "Download complete. Tap Install if installer doesn't open."
                        btnSecondary.text = "Close"
                        btnPrimary.text = "Install"
                        btnPrimary.visibility = View.VISIBLE
                        launchInstaller(activity, apkFile)
                    }
                },
                onError = { errMsg ->
                    mainHandler.post {
                        if (activity.isFinishing || activity.isDestroyed) return@post
                        if (downloadCancelled) return@post
                        dialog.setCancelable(true)
                        tvTitle.text = "Update Failed"
                        tvProgress.text = errMsg
                        btnSecondary.text = "Close"
                        btnPrimary.text = "Retry"
                        btnPrimary.visibility = View.VISIBLE
                    }
                }
            )
        }

        dialog.show()
    }

    private fun startDownload(
        context: Context,
        url: String,
        expectedBytes: Long,
        onProgress: (Int, Long, Long) -> Unit,
        onComplete: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        Thread {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val partFile = File(updatesDir, "guturgu_update.apk.part")
            val finalFile = File(updatesDir, "guturgu_update.apk")
            if (partFile.exists()) partFile.delete()
            if (finalFile.exists()) finalFile.delete()

            var conn: HttpURLConnection? = null
            try {
                var currentUrl = url
                var redirects = 0
                while (redirects < 6) {
                    val u = URL(currentUrl)
                    val host = u.host.lowercase()
                    if (!isAllowedDownloadHost(host)) {
                        onError("Blocked unexpected download host.")
                        return@Thread
                    }
                    conn = (u.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 10_000
                        readTimeout = 20_000
                        setRequestProperty("User-Agent", "GuturGu-Updater")
                    }
                    val code = conn.responseCode
                    if (code in 301..308) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (loc.isNullOrBlank()) {
                            onError("Invalid redirect during download.")
                            return@Thread
                        }
                        currentUrl = loc
                        redirects++
                        continue
                    }
                    break
                }

                val c = conn ?: throw IllegalStateException("No connection")
                if (c.responseCode !in 200..299) {
                    onError("Download failed (HTTP ${c.responseCode}).")
                    return@Thread
                }

                val total = c.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
                val buf = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastEmitMs = 0L

                c.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (!downloadCancelled) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 120L) {
                                lastEmitMs = now
                                val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                onProgress(pct, downloaded, total)
                            }
                        }
                    }
                }

                if (downloadCancelled) {
                    partFile.delete()
                    return@Thread
                }
                if (downloaded <= 0L || !partFile.renameTo(finalFile)) {
                    partFile.delete()
                    onError("Could not save downloaded APK.")
                    return@Thread
                }
                onProgress(100, downloaded, total.coerceAtLeast(downloaded))
                onComplete(finalFile)
            } catch (_: Exception) {
                partFile.delete()
                if (!downloadCancelled) onError("Download interrupted. Check your connection.")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun launchInstaller(activity: Activity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(
                activity,
                "Allow 'Install unknown apps' for Gutur Gu, then tap Install again.",
                Toast.LENGTH_LONG
            ).show()
            runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(permIntent)
            }
            return
        }

        runCatching {
            val apkUri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.provider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NEW_TASK
                )
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            }
            activity.startActivity(intent)
        }.onFailure {
            Toast.makeText(activity, "Could not open installer.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun postToast(context: Context, msg: String) {
        mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }
}
