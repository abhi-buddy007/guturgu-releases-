package com.homehub.app

import org.json.JSONObject

data class ServerProfile(
    val id: String,
    var name: String,
    var address: String,
    var isPhoneServer: Boolean = false,
    var storageUri: String? = null,
    var storageName: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("address", address)
        put("isPhoneServer", isPhoneServer)
        storageUri?.let { put("storageUri", it) }
        storageName?.let { put("storageName", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): ServerProfile = ServerProfile(
            id = json.optString("id", "profile-${System.currentTimeMillis()}"),
            name = json.optString("name", "Server"),
            address = json.optString("address", "192.168.10.38:5000"),
            isPhoneServer = json.optBoolean("isPhoneServer", false),
            storageUri = json.optString("storageUri").takeIf { it.isNotBlank() },
            storageName = json.optString("storageName").takeIf { it.isNotBlank() }
        )
    }
}
