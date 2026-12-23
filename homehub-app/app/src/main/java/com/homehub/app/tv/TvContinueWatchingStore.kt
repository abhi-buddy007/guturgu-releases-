package com.homehub.app.tv

import android.content.Context
import com.homehub.app.MediaFile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Session-independent Continue Watching store for TV mode.
 * Stores stable file identity (name + sizeBytes + positionMs + durationMs) instead of IP/token URLs,
 * and matches against the currently connected server's live MediaFile list.
 */
object TvContinueWatchingStore {

    private const val PREF_NAME = "tv_continue_watching"
    private const val KEY_ITEMS = "items_json"
    private const val MAX_ITEMS = 15
    private const val MIN_RESUME_MS = 5_000L

    data class Entry(
        val name: String,
        val sizeBytes: Long,
        val positionMs: Long,
        val durationMs: Long,
        val updatedAt: Long
    )

    fun saveProgress(
        context: Context,
        fileName: String,
        sizeBytes: Long,
        positionMs: Long,
        durationMs: Long
    ) {
        val cleanName = fileName.trim()
        if (cleanName.isBlank()) return

        val entries = loadEntries(context).toMutableList()
        val existingIdx = entries.indexOfFirst {
            it.name == cleanName && (sizeBytes <= 0L || it.sizeBytes <= 0L || it.sizeBytes == sizeBytes)
        }

        // Remove if video is basically finished (>= 95% watched)
        if (durationMs > 0L && positionMs >= (durationMs * 95L) / 100L) {
            if (existingIdx >= 0) {
                entries.removeAt(existingIdx)
                saveEntries(context, entries)
            }
            return
        }

        if (positionMs < MIN_RESUME_MS) {
            return
        }

        val updated = Entry(
            name = cleanName,
            sizeBytes = if (sizeBytes > 0L) sizeBytes else entries.getOrNull(existingIdx)?.sizeBytes ?: 0L,
            positionMs = positionMs,
            durationMs = durationMs.coerceAtLeast(0L),
            updatedAt = System.currentTimeMillis()
        )

        if (existingIdx >= 0) {
            entries[existingIdx] = updated
        } else {
            entries.add(0, updated)
        }

        val sorted = entries.sortedByDescending { it.updatedAt }.take(MAX_ITEMS)
        saveEntries(context, sorted)
    }

    fun removeEntry(context: Context, fileName: String) {
        val entries = loadEntries(context).filterNot { it.name == fileName }
        saveEntries(context, entries)
    }

    fun matchLiveItems(context: Context, liveFiles: List<MediaFile>): List<MediaFile> {
        if (liveFiles.isEmpty()) return emptyList()

        val videoFiles = liveFiles.filter { isVideo(it) }
        if (videoFiles.isEmpty()) return emptyList()

        val savedEntries = loadEntries(context)
        val result = mutableListOf<MediaFile>()
        val usedNames = HashSet<String>()

        // 1. Match locally saved entries (ordered by most recently watched) against current live server files
        for (entry in savedEntries) {
            val match = videoFiles.firstOrNull { file ->
                file.name == entry.name &&
                    (entry.sizeBytes <= 0L || file.sizeBytes <= 0L || file.sizeBytes == entry.sizeBytes)
            } ?: continue

            val pos = maxOf(entry.positionMs, match.resumePositionMs)
            val dur = if (match.resumeDurationMs > 0L) match.resumeDurationMs else entry.durationMs
            if (pos >= MIN_RESUME_MS && (dur <= 0L || pos < (dur * 95L) / 100L)) {
                result.add(match.copy(resumePositionMs = pos, resumeDurationMs = dur))
                usedNames.add(match.name)
            }
        }

        // 2. Also include any live files where the server itself reports an active resume position
        for (file in videoFiles) {
            if (file.name in usedNames) continue
            val pos = file.resumePositionMs
            val dur = file.resumeDurationMs
            if (pos >= MIN_RESUME_MS && (dur <= 0L || pos < (dur * 95L) / 100L)) {
                result.add(file)
                usedNames.add(file.name)
            }
        }

        return result.take(MAX_ITEMS)
    }

    private fun isVideo(file: MediaFile): Boolean {
        if (file.category.equals("video", ignoreCase = true) ||
            file.kind.equals("video", ignoreCase = true)
        ) return true
        val ext = file.extension.lowercase().trimStart('.')
        return ext in setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "flv", "3gp")
    }

    private fun loadEntries(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<Entry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "")
                if (name.isBlank()) continue
                list.add(
                    Entry(
                        name = name,
                        sizeBytes = obj.optLong("sizeBytes", 0L),
                        positionMs = obj.optLong("positionMs", 0L),
                        durationMs = obj.optLong("durationMs", 0L),
                        updatedAt = obj.optLong("updatedAt", 0L)
                    )
                )
            }
            list.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveEntries(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("name", e.name)
                    put("sizeBytes", e.sizeBytes)
                    put("positionMs", e.positionMs)
                    put("durationMs", e.durationMs)
                    put("updatedAt", e.updatedAt)
                }
            )
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }
}
