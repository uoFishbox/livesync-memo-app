package com.example.task_app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal class VaultSettings(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "vault-connection"))
    private val alias = "vault-connection"
    private val algorithm = "AES/GCM/NoPadding"

    @Synchronized
    fun read(): VaultConnection? {
        val bytes = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return null
        }
        val cipher = Cipher.getInstance(algorithm)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val json = JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
        val url = json.optString("url").toHttpUrlOrNull() ?: return null
        val database = json.optString("database")
        val username = json.optString("username")
        val password = json.optString("password")
        val format = json.optJSONObject("format") ?: return null
        if (!url.isHttps || database.isBlank() || username.isBlank() || password.isEmpty()) return null
        val directory = syncDirectory(json.optString("directory"))
        return VaultConnection(LiveSyncSetup(url, database, username, password, format), directory)
    }

    @Synchronized
    fun save(connection: VaultConnection) {
        val cipher = Cipher.getInstance(algorithm)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val json = JSONObject().put("url", connection.url.toString())
            .put("database", connection.database)
            .put("username", connection.setup.username).put("password", connection.setup.password)
            .put("format", connection.setup.format).put("directory", connection.directory)
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(cipher.doFinal(json.toString().encodeToByteArray()))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    @Synchronized
    fun clear() {
        file.delete()
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .takeIf { it.containsAlias(alias) }
                ?.deleteEntry(alias)
        } catch (_: Exception) {
            // The record is gone already, so a leftover key cannot reveal anything.
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
            }.generateKey()
    }
}

