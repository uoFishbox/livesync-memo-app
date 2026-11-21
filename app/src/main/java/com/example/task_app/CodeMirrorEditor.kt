package com.example.task_app

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

private const val EDITOR_ORIGIN = "https://appassets.androidplatform.net/editor/"
private const val EDITOR_PAGE = EDITOR_ORIGIN + "index.html"
private const val EDITOR_BRIDGE = "NativeNoteEditor"

@Composable
internal fun CodeMirrorEditor(
    note: Note?,
    edit: NoteEdit?,
    onEdit: (Note?, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnEdit by rememberUpdatedState(onEdit)
    val dark = isSystemInDarkTheme()
    val background = MaterialTheme.colorScheme.surface.toArgb()
    var failed by remember { mutableStateOf(false) }
    if (failed) {
        VaultError(stringResource(R.string.vault_editor_load_error))
        return
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            NoteEditorWebView(context, dark, { source, body -> currentOnEdit(source, body) }) { failed = true }
                .apply { setBackgroundColor(background) }
        },
        onRelease = NoteEditorWebView::release,
        update = { it.show(note, edit) },
    )
}

@SuppressLint("SetJavaScriptEnabled")
private class NoteEditorWebView(
    context: Context,
    private val dark: Boolean,
    private val onEdit: (Note?, String) -> Unit,
    private val onFailure: () -> Unit,
) : WebView(context) {
    private var ready = false
    private var released = false
    private var requestedNote: Note? = null
    private var requestedEdit: NoteEdit? = null
    private var offered = false
    private var offeredNote: Note? = null
    private var displayedNote: Note? = null
    private var version = 0
    private val pendingNotes = mutableMapOf<Int, Note?>()
    private var savedBody: String? = null

    init {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(Bridge(), EDITOR_BRIDGE)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val (asset, type) = when (request.url.toString()) {
                    EDITOR_PAGE -> "editor/index.html" to "text/html"
                    EDITOR_ORIGIN + "editor.js" -> "editor/editor.js" to "application/javascript"
                    EDITOR_ORIGIN + "editor.css" -> "editor/editor.css" to "text/css"
                    else -> return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
                }
                return WebResourceResponse(type, "UTF-8", context.assets.open(asset))
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url != EDITOR_PAGE || released) return
                evaluateJavascript("typeof NoteEditor === 'object'") { loaded ->
                    if (released) return@evaluateJavascript
                    if (loaded != "true") {
                        onFailure()
                    } else {
                        ready = true
                        sendDocument()
                    }
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!released) onFailure()
                return true
            }
        }
        loadUrl(EDITOR_PAGE)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            // Keep swipes on CodeMirror in the WebView instead of the enclosing Compose list.
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        val handled = super.dispatchTouchEvent(event)
        if (!handled || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return handled
    }

    fun show(note: Note?, edit: NoteEdit?) {
        if (requestedEdit != null && edit == null) savedBody = requestedEdit?.body
        requestedNote = note
        requestedEdit = edit
        sendDocument()
    }

    private fun sendDocument() {
        if (!ready || released) return
        val note = requestedNote
        val edit = requestedEdit
        val saved = savedBody
        if (offered && (edit != null || (offeredNote == note && saved == null))) return
        offered = true
        offeredNote = note
        savedBody = null
        val id = ++version
        pendingNotes[id] = note
        val stored = note?.body.orEmpty()
        val body = edit?.body ?: stored
        evaluateJavascript(
            "NoteEditor.sync($id,${JSONObject.quote(body)},${JSONObject.quote(stored)}," +
                "${saved?.let(JSONObject::quote) ?: "null"},$dark)",
            null,
        )
    }

    fun release() {
        released = true
        removeJavascriptInterface(EDITOR_BRIDGE)
        destroy()
    }

    private inner class Bridge {
        // Acknowledgements and edits share the main queue, so each edit uses the note it displayed.
        @JavascriptInterface
        fun onSync(id: Int, applied: Boolean) {
            post {
                if (released) return@post
                val note = pendingNotes.remove(id)
                if (applied) displayedNote = note
            }
        }

        @JavascriptInterface
        fun onEdit(body: String) {
            post { if (!released) onEdit(displayedNote, body) }
        }
    }
}
