package com.homehub.app.feature.search

import android.content.Context
import com.homehub.app.MediaFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Zero-bloat on-device photo & document indexer (no heavy ML Kit libraries in APK).
 * Accurately groups real document files (PDF, DOC, XLS, PPT, TXT, etc.), scanned document folders,
 * and Screenshots by filename/folder heuristics.
 */
object SmartPhotoIndexer {

    private const val PREFS_NAME = "smart_photo_index_v3"
    private const val KEY_INDEX_MAP = "uri_tags_json"

    private val DOCUMENT_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "txt", "csv", "rtf", "odt", "ods", "odp", "epub"
    )

    private val DOCUMENT_KEYWORDS = listOf(
        "doc", "scan", "pdf", "receipt", "bill", "invoice", "aadhaar", "aadhar",
        "pan", "ticket", "certificate", "marksheet", "resume", "camscanner", "adobescan", "notes"
    )

    fun isDocumentFile(file: MediaFile): Boolean {
        val ext = file.extension.ifBlank { file.name.substringAfterLast('.', "") }
            .lowercase()
            .trimStart('.')
        return ext in DOCUMENT_EXTENSIONS || file.kind.equals("document", ignoreCase = true)
    }

    fun loadCachedTags(context: Context): MutableMap<String, List<String>> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_INDEX_MAP, null) ?: return mutableMapOf()
        val map = mutableMapOf<String, List<String>>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val arr = obj.optJSONArray(k) ?: continue
                val tags = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    tags.add(arr.optString(i))
                }
                map[k] = tags
            }
        }
        return map
    }

    private fun saveCachedTags(context: Context, map: Map<String, List<String>>) {
        val obj = JSONObject()
        map.forEach { (k, tags) ->
            val arr = JSONArray()
            tags.forEach { arr.put(it) }
            obj.put(k, arr)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INDEX_MAP, obj.toString())
            .apply()
    }

    suspend fun indexRecentPhotos(
        context: Context,
        photos: List<MediaFile>,
        onProgress: (Map<String, List<String>>) -> Unit
    ) {
        val cache = withContext(Dispatchers.IO) { loadCachedTags(context) }
        val toScan = photos.filter { !cache.containsKey(it.viewUrl) }
        if (toScan.isEmpty()) return

        withContext(Dispatchers.IO) {
            for (photo in toScan) {
                cache[photo.viewUrl] = heuristicTags(photo)
            }
            saveCachedTags(context, cache)
        }
        onProgress(cache.toMap())
    }

    private fun heuristicTags(file: MediaFile): List<String> {
        val name = file.name.lowercase()
        val cat = file.category.lowercase()
        val list = mutableListOf<String>()
        if (cat.contains("screenshot") || name.contains("screenshot")) list.add("Screenshots")
        if (isDocumentFile(file) || DOCUMENT_KEYWORDS.any { name.contains(it) || cat.contains(it) }) {
            list.add("Documents")
        }
        return list
    }
}
