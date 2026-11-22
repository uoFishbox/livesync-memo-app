package com.example.task_app

import android.content.Context
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

internal class VaultConnection(val setup: LiveSyncSetup, val directory: String = "") {
    val url: HttpUrl get() = setup.url
    val database: String get() = setup.database
    val databaseUrl = url.newBuilder().addPathSegment(database).build()
    val scope: String get() = databaseUrl.toString()
    val directoryPrefix = if (directory.isEmpty()) "" else "$directory/"
    val cursorScope = if (directory.isEmpty()) scope else databaseUrl.newBuilder().fragment(directory).build().toString()

    fun includes(path: String): Boolean = path.startsWith(directoryPrefix)

    fun sameAs(other: VaultConnection): Boolean =
        scope == other.scope && setup.username == other.setup.username &&
            setup.password == other.setup.password && setup.format.toString() == other.setup.format.toString()

    fun allows(target: HttpUrl): Boolean =
        target.isHttps && target.host == url.host && target.port == url.port &&
            target.username.isEmpty() && target.password.isEmpty() &&
            (target.encodedPath == databaseUrl.encodedPath ||
                target.encodedPath.startsWith(databaseUrl.encodedPath + "/"))
}

internal fun syncDirectory(input: String): String {
    val path = input.trim()
    if (path.isEmpty()) return ""
    val directory = path.removeSuffix("/")
    if (directory.split('/').any { part ->
            part.isBlank() || part.startsWith('.') || part.any { it == '\\' || it == ':' || it.isISOControl() }
        }
    ) throw SetupException("Vault 内の相対フォルダ名を入力してください。例 Personal/Notes")
    return directory
}

internal data class RemoteRevision(val documentId: String, val revision: String)
internal data class RemoteNote(val body: String, val version: RemoteRevision) {
    val revision: String get() = version.revision
}

internal data class RemoteChange(val id: String, val revision: String, val deleted: Boolean)
internal data class RemoteChanges(val entries: List<RemoteChange>, val lastSeq: String, val pending: Long)

internal fun parseRemoteChanges(result: JSONObject): RemoteChanges {
    val rows = result.getJSONArray("results")
    val entries = List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        RemoteChange(
            id = row.getString("id"),
            revision = row.getJSONArray("changes").getJSONObject(0).getString("rev"),
            deleted = row.optBoolean("deleted"),
        )
    }
    return RemoteChanges(entries, result.get("last_seq").toString(), result.getLong("pending"))
}

internal class VaultHttpException(val status: Int) : IOException("HTTP $status")

private const val MAX_NOTE_BYTES = 256 * 1024
private const val MAX_COUCH_RESPONSE_BYTES = 8L * 1024 * 1024

internal fun String.fitsVaultLimit(): Boolean =
    length <= MAX_NOTE_BYTES && encodeToByteArray().size <= MAX_NOTE_BYTES

internal fun readCouchBody(response: Response): String {
    val source = response.body?.source() ?: return ""
    if (source.request(MAX_COUCH_RESPONSE_BYTES + 1)) throw IOException("CouchDB response too large")
    return source.readUtf8()
}

internal class CouchHttp {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    fun newCall(
        connection: VaultConnection,
        url: HttpUrl,
        method: String,
        body: String? = null,
        contentType: String = "",
    ): Call {
        require(connection.allows(url))
        val request = Request.Builder().url(url)
            .header("Authorization", Credentials.basic(connection.setup.username, connection.setup.password, Charsets.UTF_8))
            .header("Accept", "application/json")
            .method(method, body?.toRequestBody(contentType.ifBlank { "application/json" }.toMediaType()))
            .build()
        return http.newCall(request)
    }

    suspend fun get(connection: VaultConnection, url: HttpUrl): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val call = newCall(connection, url, "GET")
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val json = response.use {
                            if (!it.isSuccessful) throw VaultHttpException(it.code)
                            JSONObject(readCouchBody(it))
                        }
                        continuation.resume(json)
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            })
        }
}

internal class VaultClient(private val context: Context) {
    private val http by lazy { CouchHttp() }
    private val lock = Mutex()
    private var runtime: LiveSyncRuntime? = null
    private var active: VaultConnection? = null

    suspend fun connect(setup: LiveSyncSetup, directory: String): VaultConnection {
        val connection = VaultConnection(setup, directory)
        currentCursor(connection)
        call(connection, "open")
        return connection
    }

    suspend fun currentCursor(connection: VaultConnection): String {
        val info = http.get(connection, connection.databaseUrl)
        if (info.optString("db_name") != connection.database) throw IOException("Unexpected CouchDB database")
        return info.get("update_seq").toString()
    }

    suspend fun revisions(connection: VaultConnection): Map<String, RemoteRevision> {
        val argument = JSONObject().put("prefix", connection.directoryPrefix)
        val revisions = call(connection, "snapshot", argument).getJSONObject("value")
        return revisions.keys().asSequence().associateWith { revisions.getJSONObject(it).toRemoteRevision() }
    }

    suspend fun read(connection: VaultConnection, path: String): RemoteNote? {
        require(connection.includes(path))
        val note = call(connection, "read", JSONObject().put("path", path)).optJSONObject("value")
        return note?.toRemoteNote()
    }

    suspend fun readChanged(connection: VaultConnection, id: String): Pair<String, RemoteNote>? {
        val argument = JSONObject().put("id", id).put("prefix", connection.directoryPrefix)
        val note = call(connection, "readChanged", argument).optJSONObject("value") ?: return null
        return note.getString("path") to note.toRemoteNote()
    }

    suspend fun write(connection: VaultConnection, path: String, body: String, base: String?): RemoteRevision {
        require(connection.includes(path))
        val note = JSONObject().put("path", path).put("body", body).put("base", base ?: JSONObject.NULL)
        return call(connection, "write", note).getJSONObject("value").toRemoteRevision()
    }

    suspend fun changes(connection: VaultConnection, cursor: String, wait: Boolean): RemoteChanges {
        val url = connection.databaseUrl.newBuilder().addPathSegment("_changes")
            .addQueryParameter("feed", if (wait) "longpoll" else "normal")
            .addQueryParameter("limit", "32").addQueryParameter("since", cursor)
        if (wait) url.addQueryParameter("timeout", "15000")
        return parseRemoteChanges(http.get(connection, url.build()))
    }

    private fun JSONObject.toRemoteRevision() = RemoteRevision(getString("id"), getString("revision"))

    private fun JSONObject.toRemoteNote() = RemoteNote(getString("body"), toRemoteRevision())

    private suspend fun call(
        connection: VaultConnection,
        method: String,
        argument: JSONObject? = null,
    ): JSONObject = lock.withLock {
        try {
            withTimeout(65_000) {
                if (active?.sameAs(connection) != true) {
                    retire()
                    val fresh = LiveSyncRuntime(context, connection, http)
                    runtime = fresh
                    val options = JSONObject(connection.setup.format.toString())
                    options.put("url", connection.url.toString().trimEnd('/'))
                        .put("database", connection.databaseUrl.encodedPathSegments.last())
                    fresh.invoke("open", options)
                    active = connection
                }
                if (method == "open") JSONObject()
                else runtime!!.invoke(method, argument)
            }
        } catch (error: Exception) {
            if (error !is VaultHttpException || active?.sameAs(connection) != true) {
                withContext(NonCancellable) { retire() }
            }
            if (error is TimeoutCancellationException) throw IOException("LiveSync operation timed out", error)
            if (error is CancellationException) throw error
            throw error
        }
    }

    private suspend fun retire() {
        active = null
        runtime?.close()
        runtime = null
    }
}
