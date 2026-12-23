package com.homehub.app.feature.host

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.homehub.app.LocalMediaScanner
import com.homehub.app.MediaFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SAF repository exclusively for Host Mode (and optional "Browse via SAF" for restricted folders).
 */
object HostSafRepository {

    private const val PREFS_NAME = "homehub_prefs"
    private const val KEY_HOST_SAF_TREE_URI = "host_saf_tree_uri"
    private const val KEY_GUEST_SAF_TREE_URI = "guest_saf_tree_uri"

    fun getPersistedTreeUri(context: Context): Uri? =
        getPersistedUriForKey(context, KEY_HOST_SAF_TREE_URI)

    fun saveTreeUri(context: Context, uri: Uri?) {
        saveUriForKey(context, KEY_HOST_SAF_TREE_URI, uri)
    }

    fun getGuestPersistedTreeUri(context: Context): Uri? =
        getPersistedUriForKey(context, KEY_GUEST_SAF_TREE_URI)

    fun saveGuestTreeUri(context: Context, uri: Uri?) {
        saveUriForKey(context, KEY_GUEST_SAF_TREE_URI, uri)
    }

    private fun getPersistedUriForKey(context: Context, key: String): Uri? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return null
        val uri = Uri.parse(raw)
        val hasPerm = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        return if (hasPerm) uri else null
    }

    private fun saveUriForKey(context: Context, key: String, uri: Uri?) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        if (uri == null) editor.remove(key) else editor.putString(key, uri.toString())
        editor.apply()
    }

    fun getFolderName(context: Context, treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        return docId.substringAfter(':', docId).substringAfterLast('/').ifBlank { "Selected Folder" }
    }

    suspend fun scanFolder(context: Context, treeUri: Uri): List<MediaFile> = withContext(Dispatchers.IO) {
        LocalMediaScanner.scanSafFolder(context, treeUri)
    }
}
