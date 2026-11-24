package com.example.task_app

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal class VaultSettings(context: Context) {
    private val record = EncryptedSettingsFile(context, "vault-connection")

    fun read(): VaultConnection? {
        val json = JSONObject(record.read() ?: return null)
        val url = json.optString("url").toHttpUrlOrNull() ?: return null
        val database = json.optString("database")
        val username = json.optString("username")
        val password = json.optString("password")
        val format = json.optJSONObject("format") ?: return null
        if (!url.isHttps || database.isBlank() || username.isBlank() || password.isEmpty()) return null
        val directory = syncDirectory(json.optString("directory"))
        return VaultConnection(LiveSyncSetup(url, database, username, password, format), directory)
    }

    fun save(connection: VaultConnection) {
        val json = JSONObject().put("url", connection.url.toString())
            .put("database", connection.database)
            .put("username", connection.setup.username).put("password", connection.setup.password)
            .put("format", connection.setup.format).put("directory", connection.directory)
        record.save(json.toString())
    }

    fun clear() = record.clear()
}
