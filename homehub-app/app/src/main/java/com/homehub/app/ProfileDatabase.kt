package com.homehub.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class FolderPermission(
    val uri: String,
    val name: String,
    val canRead: Boolean = true,
    val canDownload: Boolean = false,
    val canWrite: Boolean = true,
    val canDelete: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("uri", uri)
        put("name", name)
        put("canRead", canRead)
        put("canDownload", canDownload)
        put("canWrite", canWrite)
        put("canDelete", canDelete)
    }

    companion object {
        fun fromJson(obj: JSONObject): FolderPermission = FolderPermission(
            uri = obj.optString("uri", ""),
            name = obj.optString("name", "Folder"),
            canRead = obj.optBoolean("canRead", true),
            canDownload = obj.optBoolean("canDownload", false),
            canWrite = obj.optBoolean("canWrite", true),
            canDelete = obj.optBoolean("canDelete", false)
        )
    }
}

data class HostProfile(
    val id: Long = 0L,
    val profileName: String,
    val folders: List<FolderPermission>,
    val pin: String = "",
    val canRead: Boolean = true,
    val canDownload: Boolean = false,
    val canWrite: Boolean = true,
    val canDelete: Boolean = false,
    val sessionMode: String = "indefinite",
    val durationMinutes: Int = 30
) {
    fun summaryText(): String {
        val fCount = folders.size
        val fLabel = if (fCount == 1) "1 Folder Shared" else "$fCount Folders Shared"
        val rw = when {
            canRead && canWrite && canDownload -> "Full Access"
            canRead && !canDownload && !canWrite -> "Read-Only (Stream)"
            canRead && canWrite -> "Stream + Upload"
            canRead -> "Stream Only"
            else -> "Restricted"
        }
        val del = if (canDelete) "Delete Allowed" else "Delete Blocked"
        return "$fLabel • $rw • $del"
    }
}

data class ClientProfile(
    val id: Long = 0L,
    val profileName: String,
    val savedHostIp: String,
    val savedPort: Int = 8080,
    val savedPin: String = ""
)

class ProfileDatabase(context: Context) : SQLiteOpenHelper(context, "guturgu_profiles.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS host_profiles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                profile_name TEXT NOT NULL,
                folders_json TEXT NOT NULL,
                pin TEXT NOT NULL DEFAULT '',
                can_read INTEGER NOT NULL DEFAULT 1,
                can_download INTEGER NOT NULL DEFAULT 0,
                can_write INTEGER NOT NULL DEFAULT 1,
                can_delete INTEGER NOT NULL DEFAULT 0,
                session_mode TEXT NOT NULL DEFAULT 'indefinite',
                duration_minutes INTEGER NOT NULL DEFAULT 30
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS client_profiles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                profile_name TEXT NOT NULL,
                saved_host_ip TEXT NOT NULL,
                saved_port INTEGER NOT NULL DEFAULT 8080,
                saved_pin TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        try {
            db.execSQL("ALTER TABLE host_profiles ADD COLUMN can_download INTEGER NOT NULL DEFAULT 0")
        } catch (_: Exception) { }
    }

    fun getHostProfiles(): List<HostProfile> {
        val list = mutableListOf<HostProfile>()
        readableDatabase.rawQuery("SELECT * FROM host_profiles ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) {
                val foldersRaw = c.getString(c.getColumnIndexOrThrow("folders_json"))
                val folders = mutableListOf<FolderPermission>()
                try {
                    val arr = JSONArray(foldersRaw)
                    for (i in 0 until arr.length()) {
                        folders.add(FolderPermission.fromJson(arr.getJSONObject(i)))
                    }
                } catch (_: Exception) { }
                list.add(
                    HostProfile(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        profileName = c.getString(c.getColumnIndexOrThrow("profile_name")),
                        folders = folders,
                        pin = c.getString(c.getColumnIndexOrThrow("pin")),
                        canRead = c.getInt(c.getColumnIndexOrThrow("can_read")) == 1,
                        canDownload = c.getColumnIndex("can_download").let { idx -> if (idx >= 0) c.getInt(idx) == 1 else false },
                        canWrite = c.getInt(c.getColumnIndexOrThrow("can_write")) == 1,
                        canDelete = c.getInt(c.getColumnIndexOrThrow("can_delete")) == 1,
                        sessionMode = c.getString(c.getColumnIndexOrThrow("session_mode")),
                        durationMinutes = c.getInt(c.getColumnIndexOrThrow("duration_minutes"))
                    )
                )
            }
        }
        return list
    }

    fun saveHostProfile(profile: HostProfile): Long {
        val arr = JSONArray()
        profile.folders.forEach { arr.put(it.toJson()) }
        val cv = ContentValues().apply {
            put("profile_name", profile.profileName)
            put("folders_json", arr.toString())
            put("pin", profile.pin)
            put("can_read", if (profile.canRead) 1 else 0)
            put("can_download", if (profile.canDownload) 1 else 0)
            put("can_write", if (profile.canWrite) 1 else 0)
            put("can_delete", if (profile.canDelete) 1 else 0)
            put("session_mode", profile.sessionMode)
            put("duration_minutes", profile.durationMinutes)
        }
        return if (profile.id > 0L) {
            writableDatabase.update("host_profiles", cv, "id = ?", arrayOf(profile.id.toString()))
            profile.id
        } else {
            writableDatabase.insert("host_profiles", null, cv)
        }
    }

    fun getHostProfileById(id: Long): HostProfile? = getHostProfiles().firstOrNull { it.id == id }

    fun deleteHostProfile(id: Long) {
        writableDatabase.delete("host_profiles", "id = ?", arrayOf(id.toString()))
    }

    fun getClientProfiles(): List<ClientProfile> {
        val list = mutableListOf<ClientProfile>()
        readableDatabase.rawQuery("SELECT * FROM client_profiles ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ClientProfile(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        profileName = c.getString(c.getColumnIndexOrThrow("profile_name")),
                        savedHostIp = c.getString(c.getColumnIndexOrThrow("saved_host_ip")),
                        savedPort = c.getInt(c.getColumnIndexOrThrow("saved_port")),
                        savedPin = c.getString(c.getColumnIndexOrThrow("saved_pin"))
                    )
                )
            }
        }
        return list
    }

    fun saveClientProfile(profile: ClientProfile): Long {
        val existing = getClientProfiles().firstOrNull {
            it.savedHostIp == profile.savedHostIp && it.savedPort == profile.savedPort
        }
        val targetId = if (profile.id > 0L) profile.id else (existing?.id ?: 0L)
        val cv = ContentValues().apply {
            put("profile_name", profile.profileName)
            put("saved_host_ip", profile.savedHostIp)
            put("saved_port", profile.savedPort)
            put("saved_pin", profile.savedPin)
        }
        return if (targetId > 0L) {
            writableDatabase.update("client_profiles", cv, "id = ?", arrayOf(targetId.toString()))
            targetId
        } else {
            writableDatabase.insert("client_profiles", null, cv)
        }
    }

    fun deleteClientProfile(id: Long) {
        writableDatabase.delete("client_profiles", "id = ?", arrayOf(id.toString()))
    }
}
