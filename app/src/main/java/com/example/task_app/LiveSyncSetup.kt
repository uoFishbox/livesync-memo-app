package com.example.task_app

import java.net.URLDecoder
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private const val URI_PREFIX = "obsidian://setuplivesync?settings="
private const val WINDOW_MS = 604_800_000L

internal class SetupException(message: String) : IllegalArgumentException(message)

internal class LiveSyncSetup(
    val url: HttpUrl,
    val database: String,
    val username: String,
    val password: String,
    val format: JSONObject = JSONObject(),
)

internal fun openSetupUri(
    uri: String,
    passphrase: String,
    clock: () -> Long = System::currentTimeMillis,
): LiveSyncSetup {
    return readCouchSettings(JSONObject(decryptSetupUri(uri, passphrase, clock)))
}

internal fun decryptSetupUri(uri: String, passphrase: String, clock: () -> Long): String {
    val input = uri.trim()
    if (!input.startsWith(URI_PREFIX) || input.length > 128 * 1024 || passphrase.isEmpty()) {
        throw SetupException("LiveSync の Setup URI とそのパスフレーズを入力してください。")
    }
    val encrypted = try {
        URLDecoder.decode(input.removePrefix(URI_PREFIX).replace("+", "%2B"), Charsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        throw SetupException("Setup URI の形式を確認してください。")
    }
    if (!encrypted.startsWith("%$")) {
        throw SetupException("現行の LiveSync で Setup URI を作成し直してください。")
    }
    val bytes = try {
        Base64.getDecoder().decode(encrypted.substring(2))
    } catch (_: IllegalArgumentException) {
        throw SetupException("Setup URI の形式を確認してください。")
    }
    if (bytes.size <= 92) throw SetupException("Setup URI の形式を確認してください。")

    // Commonlib binds ephemeral URIs to the current fixed UTC week.
    val now = clock()
    if (now >= 0) {
        val window = now / WINDOW_MS
        val key = MessageDigest.getInstance("SHA-256").digest(passphrase.encodeToByteArray())
        val context = """["livesync/setup-uri","tb1","ephemeral",$window]"""
        val effectivePassphrase = hmac(key, context.encodeToByteArray()).toHexString()
        decryptPayload(bytes, effectivePassphrase)?.let {
            val finished = clock()
            if (finished >= 0 && finished / WINDOW_MS == window) return it
            throw SetupException("Setup URI の有効期限を確認してください。")
        }
    }
    return decryptPayload(bytes, passphrase)
        ?: throw SetupException("Setup URI を開けません。パスフレーズと有効期限を確認してください。")
}

private fun decryptPayload(bytes: ByteArray, passphrase: String): String? {
    val spec = PBEKeySpec(passphrase.toCharArray(), bytes.copyOfRange(0, 32), 310_000, 256)
    return try {
        val master = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        // HKDF-SHA256 with empty info requires one expansion block.
        val key = hmac(hmac(bytes.copyOfRange(44, 76), master), byteArrayOf(1))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 32, 12))
        cipher.doFinal(bytes, 76, bytes.size - 76).decodeToString(throwOnInvalidSequence = true)
    } catch (_: GeneralSecurityException) {
        null
    } finally {
        spec.clearPassword()
    }
}

private fun hmac(key: ByteArray, input: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(input)
    }

internal fun readCouchSettings(settings: JSONObject): LiveSyncSetup {
    val unsupported = "HTTPS とユーザー名・パスワード認証を使う CouchDB の Setup URI が必要です。"
    val activeProfile = settings.optJSONObject("remoteConfigurations")
        ?.optJSONObject(settings.optString("activeConfigurationId"))
    val profile = activeProfile?.takeUnless { it.optBoolean("isEncrypted") }?.optString("uri").orEmpty()
    val couchUrl: HttpUrl?
    val database: String
    val username: String
    val password: String
    if (profile.isNotEmpty()) {
        if (!profile.startsWith("sls+https://")) throw SetupException(unsupported)
        couchUrl = profile.removePrefix("sls+").toHttpUrlOrNull()
        if (couchUrl?.queryParameter("useJWT") == "true" ||
            !couchUrl?.queryParameter("headers").isNullOrBlank()
        ) throw SetupException(unsupported)
        database = couchUrl?.queryParameter("db").orEmpty()
        username = decodeProfileCredential(couchUrl?.encodedUsername.orEmpty())
        password = decodeProfileCredential(couchUrl?.encodedPassword.orEmpty())
    } else {
        if (settings.optString("remoteType").isNotEmpty() || settings.optBoolean("useJWT") ||
            settings.optString("couchDB_CustomHeaders").isNotBlank()
        ) throw SetupException(unsupported)
        couchUrl = settings.optString("couchDB_URI").toHttpUrlOrNull()
        database = settings.optString("couchDB_DBNAME")
        username = settings.optString("couchDB_USER")
        password = settings.optString("couchDB_PASSWORD")
    }
    if (couchUrl == null || !couchUrl.isHttps || database.isBlank() ||
        username.isBlank() || ':' in username || password.isEmpty()
    ) throw SetupException(unsupported)

    val baseUrl = couchUrl.newBuilder().username("").password("").query(null).fragment(null).build()
    val format = JSONObject()
    if (settings.optBoolean("encrypt")) {
        val key = settings.optString("passphrase")
        if (key.isEmpty()) throw SetupException("Setup URI に Vault の暗号化設定がありません。")
        format.put("passphrase", key)
        if (settings.optBoolean("usePathObfuscation")) format.put("obfuscatePassphrase", key)
    }
    for (key in listOf(
        "idDerivationVersion", "idDerivationKey", "pathNormalizationVersion",
        "encryptInternalMetadata", "acceptUnencryptedContent", "useDynamicIterationCount",
        "customChunkSize", "minimumChunkSize", "hashAlg", "useEden", "maxChunksInEden",
        "maxTotalLengthInEden", "maxAgeInEden", "enableChunkSplitterV2", "enableCompression",
        "handleFilenameCaseSensitive", "chunkSplitterVersion", "E2EEAlgorithm",
    )) {
        if (!settings.isNull(key)) format.put(key, settings.get(key))
    }
    return LiveSyncSetup(baseUrl, database, username, password, format)
}

private fun decodeProfileCredential(value: String) = try {
    URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())
} catch (_: IllegalArgumentException) {
    throw SetupException("Setup URI の CouchDB 認証情報を読み込めません。")
}
