package com.example.task_app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.json.JSONObject

private const val ASSET_ROOT = "https://appassets.androidplatform.net/livesync/"
private const val INDEX = ASSET_ROOT + "index.html"

internal class LiveSyncRuntime(
    private val context: Context,
    private val connection: VaultConnection,
    private val http: CouchHttp,
) {
    private val main = Handler(Looper.getMainLooper())
    private val ready = CompletableDeferred<Unit>()
    private val commands = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val calls = ConcurrentHashMap<String, Call>()
    private var nextCommand = 0
    @Volatile private var closed = false
    private var web: WebView? = null

    suspend fun invoke(method: String, argument: JSONObject? = null): JSONObject {
        val answer = CompletableDeferred<JSONObject>()
        val id = withContext(Dispatchers.Main.immediate) {
            start()
            ready.await()
            val id = (++nextCommand).toString()
            commands[id] = answer
            web!!.evaluateJavascript(
                "LiveSyncAndroid.invoke(${JSONObject.quote(id)},${JSONObject.quote(method)},${argument ?: "null"})",
                null,
            )
            id
        }
        return try {
            answer.await().also { response ->
                if (response.optBoolean("error")) {
                    val status = response.optInt("status")
                    if (status > 0) throw VaultHttpException(status)
                    throw IOException("LiveSync could not complete the operation")
                }
            }
        } finally {
            commands.remove(id)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start() {
        if (closed) throw IOException("LiveSync runtime closed")
        if (web != null) return
        web = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            addJavascriptInterface(NativeBridge(), "NativeTransport")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val type = when (request.url.toString()) {
                        INDEX -> "text/html"
                        ASSET_ROOT + "runtime.js" -> "application/javascript"
                        else -> return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
                    }
                    val name = request.url.lastPathSegment
                    return WebResourceResponse(type, "UTF-8", context.assets.open("livesync/$name"))
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    val failure = IOException("LiveSync WebView process closed")
                    closed = true
                    ready.completeExceptionally(failure)
                    commands.values.forEach { it.completeExceptionally(failure) }
                    calls.values.forEach(Call::cancel)
                    calls.clear()
                    web = null
                    view.destroy()
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (url != INDEX) return
                    view.evaluateJavascript("typeof LiveSyncAndroid") { value ->
                        if (value == "\"object\"") ready.complete(Unit)
                        else ready.completeExceptionally(IOException("LiveSync runtime did not load"))
                    }
                }
            }
            loadUrl(INDEX)
        }
    }

    suspend fun close() = withContext(Dispatchers.Main.immediate) {
        closed = true
        ready.cancel()
        commands.values.forEach { it.cancel() }
        commands.clear()
        calls.values.forEach(Call::cancel)
        calls.clear()
        web?.apply {
            removeJavascriptInterface("NativeTransport")
            destroy()
        }
        web = null
    }

    private inner class NativeBridge {
        @JavascriptInterface
        fun complete(id: String, json: String) {
            commands[id]?.let { promise ->
                try {
                    promise.complete(JSONObject(json))
                } catch (error: Exception) {
                    promise.completeExceptionally(error)
                }
            }
        }

        @JavascriptInterface
        fun request(id: String, url: String, method: String, headers: String, body: String?) {
            if (closed) return
            val parsedUrl = url.toHttpUrlOrNull()
            if (parsedUrl == null || !connection.allows(parsedUrl) || method !in setOf("GET", "HEAD", "POST", "PUT")) {
                deliver(id, JSONObject().put("error", true))
                return
            }
            try {
                val supplied = JSONObject(headers)
                val call = http.newCall(connection, parsedUrl, method, body, supplied.optString("content-type"))
                calls[id] = call
                if (closed) {
                    calls.remove(id)
                    call.cancel()
                    return
                }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        deliver(id, JSONObject().put("error", true))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use {
                                val output = JSONObject().put("status", it.code).put("body", readCouchBody(it))
                                val headers = JSONObject()
                                it.header("Content-Type")?.let { value -> headers.put("Content-Type", value) }
                                output.put("headers", headers)
                            }
                        } catch (_: Exception) {
                            JSONObject().put("error", true)
                        }
                        deliver(id, result)
                    }
                })
            } catch (_: Exception) {
                deliver(id, JSONObject().put("error", true))
            }
        }

        @JavascriptInterface
        fun cancel(id: String) {
            calls.remove(id)?.cancel()
        }

        private fun deliver(id: String, reply: JSONObject) {
            calls.remove(id)
            main.post {
                if (!closed) {
                    web?.evaluateJavascript(
                        "LiveSyncAndroid.response(${JSONObject.quote(id)},$reply)",
                        null,
                    )
                }
            }
        }
    }
}
