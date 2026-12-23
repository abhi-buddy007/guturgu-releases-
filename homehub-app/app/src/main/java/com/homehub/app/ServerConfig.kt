package com.homehub.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object ServerConfig {
    private const val PREF_NAME = "homehub_prefs"
    private const val KEY_PROFILES = "server_profiles"
    private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
    private const val KEY_SERVER_IP = "server_ip"
    private const val DEFAULT_PC_IP = "192.168.10.38:5000"

    fun getAllProfiles(context: Context): List<ServerProfile> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PROFILES, null)
        val list = mutableListOf<ServerProfile>()
        if (!raw.isNullOrBlank()) {
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    list.add(ServerProfile.fromJson(array.getJSONObject(i)))
                }
            } catch (_: Exception) { }
        }

        if (list.isEmpty()) {
            val legacyIp = prefs.getString(KEY_SERVER_IP, DEFAULT_PC_IP) ?: DEFAULT_PC_IP
            list.add(
                ServerProfile(
                    id = "pc-default",
                    name = "PC HomeServer",
                    address = legacyIp,
                    isPhoneServer = false
                )
            )
            list.add(
                ServerProfile(
                    id = "phone-server",
                    name = "My Phone Server",
                    address = "127.0.0.1:8080",
                    isPhoneServer = true,
                    storageUri = null,
                    storageName = null
                )
            )
            saveAllProfiles(context, list)
        } else if (list.none { it.isPhoneServer }) {
            list.add(
                ServerProfile(
                    id = "phone-server",
                    name = "My Phone Server",
                    address = "127.0.0.1:8080",
                    isPhoneServer = true,
                    storageUri = null,
                    storageName = null
                )
            )
            saveAllProfiles(context, list)
        }
        return list
    }

    fun saveAllProfiles(context: Context, profiles: List<ServerProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(it.toJson()) }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILES, array.toString())
            .apply()
    }

    fun getActiveProfile(context: Context): ServerProfile {
        val profiles = getAllProfiles(context)
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val activeId = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)
        return profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull { !it.isPhoneServer } ?: profiles.first()
    }

    fun setActiveProfile(context: Context, profileId: String) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, profileId).apply()
        val active = getActiveProfile(context)
        prefs.edit().putString(KEY_SERVER_IP, active.address).apply()
    }

    fun getPhoneServerProfile(context: Context): ServerProfile {
        val profiles = getAllProfiles(context)
        return profiles.firstOrNull { it.isPhoneServer } ?: ServerProfile(
            id = "phone-server",
            name = "My Phone Server",
            address = "127.0.0.1:8080",
            isPhoneServer = true,
            storageUri = null,
            storageName = null
        ).also {
            val updated = profiles.toMutableList().apply { add(it) }
            saveAllProfiles(context, updated)
        }
    }

    fun saveProfile(context: Context, profile: ServerProfile) {
        val profiles = getAllProfiles(context).toMutableList()
        val index = profiles.indexOfFirst { it.id == profile.id }
        if (index >= 0) profiles[index] = profile else profiles.add(profile)
        saveAllProfiles(context, profiles)
        if (getActiveProfile(context).id == profile.id) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_SERVER_IP, profile.address).apply()
        }
    }

    fun deleteProfile(context: Context, profileId: String) {
        val profiles = getAllProfiles(context).toMutableList()
        profiles.removeAll { it.id == profileId && !it.isPhoneServer }
        saveAllProfiles(context, profiles)
        if (getActiveProfile(context).id == profileId) {
            setActiveProfile(context, profiles.first().id)
        }
    }

    fun getServerAddress(context: Context): String {
        if (PhoneServerService.isRunning) {
            return "127.0.0.1:8080"
        }
        return getActiveProfile(context).address
    }

    fun setServerAddress(context: Context, ip: String) {
        var clean = ip.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (!clean.contains(":")) {
            clean = "$clean:5000"
        }
        val active = getActiveProfile(context)
        active.address = clean
        saveProfile(context, active)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SERVER_IP, clean).apply()
    }

    fun getBaseUrl(context: Context): String {
        val addr = getServerAddress(context)
        return "http://$addr"
    }

    fun getFullUrl(context: Context, path: String): String {
        val base = getBaseUrl(context)
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return "$base$cleanPath"
    }
}
