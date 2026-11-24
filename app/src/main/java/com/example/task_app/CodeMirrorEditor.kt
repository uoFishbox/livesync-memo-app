package com.example.task_app

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private const val EDITOR_HOST = "appassets.androidplatform.net"
private const val EDITOR_ORIGIN = "https://$EDITOR_HOST/editor/"
private const val EDITOR_PAGE = EDITOR_ORIGIN + "index.html"
private const val EDITOR_BRIDGE = "NativeNoteEditor"
private const val EDITOR_READY_TIMEOUT_MS = 10_000L
private const val EDITOR_FOCUS_TIMEOUT_MS = 500L

/** Toolbar under the editor: a trimmed touch target, a smaller glyph, and a tight gap. */
private val EDITOR_COMMAND_SIZE = 38.dp
private val EDITOR_COMMAND_ICON_SIZE = 20.dp
private val EDITOR_COMMAND_GAP = 2.dp

internal data class EditorDocument(val path: String, val reset: Int)

internal class EditorInput {
    private var editor: NoteEditorWebView? = null
    var uploadingImage by mutableStateOf(false)
    var readyDocument by mutableStateOf<EditorDocument?>(null)
        private set

    fun onDocumentReady(document: EditorDocument?) {
        readyDocument = document
    }

    fun attach(view: NoteEditorWebView) {
        editor = view
    }

    fun detach(view: NoteEditorWebView) {
        if (editor === view) {
            editor = null
            readyDocument = null
        }
    }

    fun clearFocus() {
        editor?.blurEditor()
    }

    suspend fun captureLatest(): Boolean = editor?.captureLatest() ?: true

    suspend fun captureLatestBody(): String? = editor?.captureLatestBody()

    suspend fun insertText(document: EditorDocument, text: String): Boolean =
        editor?.insertText(document, text) == true

    fun resume() {
        editor?.resumeInput()
    }
}

/** Shares a one-shot keyboard request across editor instances. */
internal class EditorFocus(atStartup: Boolean) {
    // A request without a path applies to the first document opened at startup.
    private class Request(val path: String? = null)

    private var pending by mutableStateOf(if (atStartup) Request() else null)

    fun request(path: String) {
        pending = Request(path)
    }

    fun isPendingFor(path: String): Boolean =
        pending?.let { it.path == null || it.path == path } == true

    fun cancel() {
        pending = null
    }
}

/**
 * What a day without a note offers: the editor area creates the note, and the toolbar creates it
 * with the tapped item already in it.
 */
internal class NewNoteActions(
    val create: () -> Unit,
    val createItem: (task: Boolean) -> Unit,
)

@Composable
internal fun CodeMirrorEditor(
    document: EditorDocument?,
    note: Note?,
    editedBody: String?,
    savedNote: Note?,
    onEdit: (Note?, String, String) -> Unit,
    editorFocus: EditorFocus,
    editorInput: EditorInput,
    taskToReveal: TaskLocation?,
    modifier: Modifier = Modifier,
    toolbarSwipeModifier: Modifier,
    // Replaces the editor and its toolbar, e.g. for a conflicting or a removed note.
    hidden: Boolean,
    // The selected day has no note yet: the editor area stays empty and its buttons create one.
    noNote: Boolean = false,
    insertionEnabled: Boolean = true,
    // Set once the note may be created; null while the day's notes are still unknown.
    newNote: NewNoteActions? = null,
    placeholder: String? = null,
    showVerticalScrollBar: Boolean = true,
    beforeToolbar: (@Composable () -> Unit)? = null,
) {
    val currentOnEdit by rememberUpdatedState(onEdit)
    val dark = isSystemInDarkTheme()
    val background = MaterialTheme.colorScheme.surface.toArgb()
    var failed by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<NoteEditorWebView?>(null) }
    if (failed) {
        Column(modifier) {
            VaultError(stringResource(R.string.vault_editor_load_error))
            TextButton(onClick = { failed = false }) {
                Text(stringResource(R.string.vault_editor_retry))
            }
        }
        return
    }

    Column(modifier) {
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { context ->
                NoteEditorWebView(
                    context = context,
                    dark = dark,
                    editorFocus = editorFocus,
                    placeholder = placeholder,
                    onEdit = { source, path, body -> currentOnEdit(source, path, body) },
                    onDocumentReady = editorInput::onDocumentReady,
                    onFailure = {
                        editorInput.onDocumentReady(null)
                        failed = true
                    },
                ).apply {
                    setBackgroundColor(background)
                    editorInput.attach(this)
                    editor = this
                }
            },
            onRelease = {
                editorInput.detach(it)
                if (editor === it) editor = null
                it.release()
            },
            update = {
                it.showVerticalScrollBar(showVerticalScrollBar)
                it.show(document, note, editedBody, savedNote, hidden, noNote, taskToReveal)
            },
        )
        if (!hidden) {
            val ready = document != null && editorInput.readyDocument == document
            // Without a note only the task and list buttons work; the rest stays greyed out.
            val itemEnabled = if (noNote) newNote != null else ready
            val defaultColors = IconButtonDefaults.iconButtonColors()
            // Otherwise keep the toolbar steady while Room loads or the WebView switches notes.
            val colors = if (noNote) {
                defaultColors
            } else {
                defaultColors.copy(disabledContentColor = defaultColors.contentColor)
            }
            // A day without a note creates it from the empty editor area, just above the toolbar.
            if (newNote != null) {
                TextButton(onClick = newNote.create) {
                    Text(stringResource(R.string.vault_calendar_create))
                }
            }
            beforeToolbar?.invoke()
            HorizontalDivider()
            // Keep Material's layout minimum aligned with the toolbar buttons.
            CompositionLocalProvider(
                LocalMinimumInteractiveComponentSize provides EDITOR_COMMAND_SIZE,
            ) {
                FlowRow(
                    toolbarSwipeModifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(EDITOR_COMMAND_GAP),
                ) {
                    EditorCommand(
                        icon = R.drawable.ic_vault_editor_add_task,
                        label = R.string.vault_editor_toggle_task,
                        enabled = itemEnabled,
                        colors = colors,
                        onClick = {
                            if (newNote != null) newNote.createItem(true) else editor?.toggleItem(document, task = true)
                        },
                    )
                    EditorCommand(
                        icon = R.drawable.ic_vault_editor_add_list,
                        label = R.string.vault_editor_toggle_list,
                        enabled = itemEnabled,
                        colors = colors,
                        onClick = {
                            if (newNote != null) newNote.createItem(false) else editor?.toggleItem(document, task = false)
                        },
                    )
                    EditorCommand(
                        icon = R.drawable.ic_vault_editor_indent,
                        label = R.string.vault_editor_indent,
                        enabled = ready,
                        colors = colors,
                        onClick = { editor?.changeIndent(document, increase = true) },
                    )
                    EditorCommand(
                        icon = R.drawable.ic_vault_editor_outdent,
                        label = R.string.vault_editor_outdent,
                        enabled = ready,
                        colors = colors,
                        onClick = { editor?.changeIndent(document, increase = false) },
                    )
                    EditorCommand(
                        icon = R.drawable.ic_vault_editor_at_sign,
                        label = R.string.vault_editor_insert_time,
                        enabled = ready,
                        colors = colors,
                        onClick = { editor?.insertTimeTrigger(document) },
                    )
                    key(document) {
                        InsertLocationButton(document, editorInput, insertionEnabled, defaultColors)
                    }
                    GyazoPhotoButton(document, editorInput, insertionEnabled, defaultColors)
                    Row(horizontalArrangement = Arrangement.spacedBy(EDITOR_COMMAND_GAP)) {
                        EditorCommand(
                            icon = R.drawable.ic_vault_editor_undo,
                            label = R.string.vault_editor_undo,
                            enabled = ready && editor?.canUndo == true,
                            colors = defaultColors,
                            onClick = { editor?.changeHistory(document, redo = false) },
                        )
                        EditorCommand(
                            icon = R.drawable.ic_vault_editor_redo,
                            label = R.string.vault_editor_redo,
                            enabled = ready && editor?.canRedo == true,
                            colors = defaultColors,
                            onClick = { editor?.changeHistory(document, redo = true) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorCommand(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    enabled: Boolean,
    colors: IconButtonColors,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val viewConfiguration = LocalViewConfiguration.current
    // Compose normally expands touch hit testing for small buttons.
    val buttonViewConfiguration = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            override val minimumTouchTargetSize = DpSize(EDITOR_COMMAND_SIZE, EDITOR_COMMAND_SIZE)
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides buttonViewConfiguration) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(EDITOR_COMMAND_SIZE),
            enabled = enabled,
            colors = colors,
        ) {
            val description = stringResource(label)
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(EDITOR_COMMAND_ICON_SIZE)
                        .semantics { contentDescription = description },
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = description,
                    modifier = Modifier.size(EDITOR_COMMAND_ICON_SIZE),
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal class NoteEditorWebView(
    context: Context,
    private val dark: Boolean,
    private val editorFocus: EditorFocus,
    private val placeholder: String?,
    private val onEdit: (Note?, String, String) -> Unit,
    private val onDocumentReady: (EditorDocument?) -> Unit,
    private val onFailure: () -> Unit,
) : WebView(context) {
    private data class Snapshot(
        val id: Int,
        val session: Int,
        val document: EditorDocument,
        val note: Note?,
        val saved: Note?,
        val body: String,
    )

    private class Capture(val token: Int, val session: Int) {
        val result = CompletableDeferred<Boolean>()
    }

    private class FocusAttempt(val snapshot: Snapshot) {
        val deadline = SystemClock.uptimeMillis() + EDITOR_FOCUS_TIMEOUT_MS
    }

    private data class History(val canUndo: Boolean = false, val canRedo: Boolean = false)

    private enum class PageState { Loading, Ready, Failed }

    private var pageState = PageState.Loading
    private var released = false
    private val readyTimeout = Runnable {
        if (pageState == PageState.Loading) fail()
    }
    private val syncTimeout = Runnable { fail() }
    private var capture by mutableStateOf<Capture?>(null)
    private var history by mutableStateOf(History())
    val canUndo: Boolean get() = capture == null && history.canUndo
    val canRedo: Boolean get() = capture == null && history.canRedo
    private var captureToken = 0
    private var requestedDocument: EditorDocument? = null
    private var requestedNote: Note? = null
    private var requestedEditedBody: String? = null
    private var requestedTask: TaskLocation? = null
    private var revealedTask: TaskLocation? = null
    private var offered: Snapshot? = null
    private var displayed: Snapshot? = null
    private var version = 0
    private val pending = mutableMapOf<Int, Snapshot>()
    private var lastSave: Note? = null
    private var saved: Note? = null
    private var hidden = false
    private var focusAttempt: FocusAttempt? = null

    init {
        visibility = INVISIBLE
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(Bridge(), EDITOR_BRIDGE)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                val (asset, type) = when (url.toString()) {
                    EDITOR_PAGE -> "editor/index.html" to "text/html"
                    EDITOR_ORIGIN + "editor.js" -> "editor/editor.js" to "application/javascript"
                    EDITOR_ORIGIN + "editor.css" -> "editor/editor.css" to "text/css"
                    else -> {
                        // The editor's CSP permits only images to load from external origins.
                        if (!request.isForMainFrame && request.method == "GET" &&
                            url.scheme == "https" && url.host != EDITOR_HOST
                        ) return null
                        return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
                    }
                }
                return WebResourceResponse(type, "UTF-8", context.assets.open(asset))
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                fail()
                return true
            }
        }
        // A script that fails to initialize may never call onReady.
        postDelayed(readyTimeout, EDITOR_READY_TIMEOUT_MS)
        loadUrl(EDITOR_PAGE)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            val snapshot = displayed ?: return false
            if (!isCurrentEditor(snapshot)) return false
            // Keep swipes on CodeMirror in the WebView instead of the enclosing Compose list.
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        val handled = super.dispatchTouchEvent(event)
        if (!handled || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return handled
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            post { focusEditor() }
        } else {
            focusAttempt = null
        }
    }

    fun show(
        document: EditorDocument?,
        note: Note?,
        editedBody: String?,
        savedNote: Note?,
        hidden: Boolean,
        noNote: Boolean,
        taskToReveal: TaskLocation?,
    ) {
        // The note of the previous day never stays behind while the selected day has none.
        this.hidden = hidden || noNote
        if (this.hidden || requestedDocument != document) focusAttempt = null
        if (requestedDocument != document) {
            if (hasFocus()) clearFocus()
            onDocumentReady(null)
            history = History()
            offered = null
            saved = null
            revealedTask = null
        } else if (savedNote != lastSave && savedNote?.path == document?.path) {
            saved = savedNote
            // The next change can arrive while Room or the WebView is still acknowledging the save.
            displayed = displayed?.let { if (it.document == document) it.copy(note = savedNote) else it }
        }
        lastSave = savedNote
        requestedDocument = document
        requestedNote = note
        requestedEditedBody = editedBody
        requestedTask = taskToReveal
        updateVisibility()
        sendDocument()
        revealTask()
        focusEditor()
    }

    fun showVerticalScrollBar(visible: Boolean) {
        if (isVerticalScrollBarEnabled == visible) return
        isVerticalScrollBarEnabled = visible
        if (pageState == PageState.Ready) updatePageScrollBar()
    }

    private fun updatePageScrollBar() {
        evaluateJavascript("document.documentElement.classList.toggle('hide-scrollbar', ${!isVerticalScrollBarEnabled})", null)
    }

    private fun sendDocument() {
        if (released || pageState != PageState.Ready || capture != null) return
        val document = requestedDocument ?: return
        val note = requestedNote
        val editedBody = requestedEditedBody
        val saved = this.saved
        val previous = offered
        if (previous != null && (editedBody != null || (previous.note == note && saved == null))) return
        val id = ++version
        val session = previous?.session ?: id
        val stored = note?.body.orEmpty()
        val edited = editedBody?.takeUnless { it == stored }
        val snapshot = Snapshot(id, session, document, note, saved, edited ?: stored)
        offered = snapshot
        this.saved = null
        if (pending.isEmpty()) postDelayed(syncTimeout, EDITOR_READY_TIMEOUT_MS)
        pending[id] = snapshot
        evaluateJavascript(
            "NoteEditor.sync($id,$session,${JSONObject.quote(stored)},${edited?.let(JSONObject::quote) ?: "null"}," +
                "${saved?.body?.let(JSONObject::quote) ?: "null"},$dark," +
                "${placeholder?.let(JSONObject::quote) ?: "null"})",
            null,
        )
    }

    suspend fun captureLatest(): Boolean {
        val snapshot = displayed ?: return true
        if (released || pageState != PageState.Ready || hidden || snapshot.document != requestedDocument) {
            return true
        }

        val request = Capture(++captureToken, snapshot.session)
        capture = request
        focusAttempt = null
        evaluateJavascript("NoteEditor.capture(${request.session},${request.token})", null)
        val result = withTimeoutOrNull(EDITOR_READY_TIMEOUT_MS) { request.result.await() }
        if (result == null) fail()
        return result == true
    }

    suspend fun captureLatestBody(): String? {
        val snapshot = displayed?.takeIf(::isCurrentEditor) ?: return null
        if (!captureLatest()) return null
        return displayed?.takeIf { it.session == snapshot.session }?.body
    }

    fun resumeInput() {
        val request = capture ?: return
        capture = null
        if (released || pageState != PageState.Ready) return
        if (hasFocus()) clearFocus()
        evaluateJavascript("NoteEditor.resume(${request.session})", null)
        sendDocument()
        revealTask()
    }

    fun blurEditor() {
        focusAttempt = null
        if (!released && pageState == PageState.Ready) {
            evaluateJavascript("NoteEditor.blur()", null)
        }
        if (hasFocus()) clearFocus()
    }

    private fun focusEditor() {
        val snapshot = displayed ?: return
        if (focusAttempt != null || !editorFocus.isPendingFor(snapshot.document.path) ||
            !isCurrentEditor(snapshot) || !hasWindowFocus()
        ) return

        val attempt = FocusAttempt(snapshot)
        focusAttempt = attempt
        advanceFocus(attempt)
    }

    private fun advanceFocus(attempt: FocusAttempt, domFocused: Boolean = false) {
        if (focusAttempt !== attempt) return
        if (!editorFocus.isPendingFor(attempt.snapshot.document.path) ||
            !isCurrentEditor(attempt.snapshot) || !hasWindowFocus()
        ) {
            focusAttempt = null
            return
        }

        if (domFocused) {
            if (!hasFocus()) {
                focusAttempt = null
                return
            }
            val keyboard = context.getSystemService(InputMethodManager::class.java)
            // Chromium establishes the input connection separately from the JavaScript callback.
            if (keyboard != null && keyboard.isActive(this) && keyboard.isAcceptingText &&
                keyboard.showSoftInput(this, 0)
            ) {
                editorFocus.cancel()
                focusAttempt = null
                return
            }
        } else if (requestFocus()) {
            evaluateJavascript("NoteEditor.focus(${attempt.snapshot.session})") { result ->
                if (result == "true") {
                    advanceFocus(attempt, domFocused = true)
                } else {
                    retryFocus(attempt, domFocused = false)
                }
            }
            return
        }
        retryFocus(attempt, domFocused)
    }

    private fun retryFocus(attempt: FocusAttempt, domFocused: Boolean) {
        if (focusAttempt !== attempt) return
        if (SystemClock.uptimeMillis() < attempt.deadline) {
            postOnAnimation { advanceFocus(attempt, domFocused) }
        } else {
            focusAttempt = null
        }
    }

    private fun isCurrentEditor(snapshot: Snapshot): Boolean =
        !released && !hidden && isShown && pageState == PageState.Ready && capture == null &&
            snapshot.document == requestedDocument && snapshot.session == offered?.session &&
            snapshot.session == displayed?.session

    private fun revealTask() {
        val task = requestedTask ?: return
        val snapshot = displayed ?: return
        if (task === revealedTask || task.path != snapshot.document.path ||
            pending.isNotEmpty() || !isCurrentEditor(snapshot)
        ) return

        val line = findMarkdownTaskLine(snapshot.body, task.index, task.sourceText)
        val number = line?.number ?: 0
        val text = JSONObject.quote(line?.text.orEmpty())
        revealedTask = task
        evaluateJavascript("NoteEditor.revealTask(${snapshot.session},$number,$text)", null)
    }

    fun toggleItem(document: EditorDocument?, task: Boolean) =
        runEditCommand(document) { session -> "NoteEditor.toggleItem($session,$task)" }

    fun changeIndent(document: EditorDocument?, increase: Boolean) =
        runEditCommand(document) { session -> "NoteEditor.changeIndent($session,$increase)" }

    fun insertTimeTrigger(document: EditorDocument?) =
        runEditCommand(document) { session -> "NoteEditor.insertTimeTrigger($session)" }

    fun changeHistory(document: EditorDocument?, redo: Boolean) {
        val snapshot = displayed ?: return
        if (snapshot.document != document || !isCurrentEditor(snapshot)) return
        evaluateJavascript("NoteEditor.changeHistory(${snapshot.session},$redo)", null)
    }

    suspend fun insertText(document: EditorDocument, text: String): Boolean {
        val snapshot = displayed ?: return false
        if (snapshot.document != document || !isCurrentEditor(snapshot)) return false
        return withTimeoutOrNull(EDITOR_READY_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                evaluateJavascript(
                    "NoteEditor.insertText(${snapshot.session},${JSONObject.quote(text)})",
                ) { result -> continuation.resume(result == "true") }
            }
        } == true
    }

    private fun runEditCommand(document: EditorDocument?, script: (Int) -> String) {
        val snapshot = displayed ?: return
        if (snapshot.document != document || !isCurrentEditor(snapshot)) return

        requestFocus()
        evaluateJavascript(script(snapshot.session)) {
            if (isCurrentEditor(snapshot) && hasFocus() && hasWindowFocus()) {
                context.getSystemService(InputMethodManager::class.java)
                    ?.showSoftInput(this, 0)
            }
        }
    }

    private fun updateVisibility() {
        // The last rendered note stays on screen while the next one loads, so the editor area never blanks out.
        val show = !hidden && (displayed != null || requestedDocument != null)
        if (!show && hasFocus()) clearFocus()
        visibility = if (show) VISIBLE else INVISIBLE
    }

    private fun fail() {
        if (released || pageState == PageState.Failed) return
        pageState = PageState.Failed
        stopCallbacks()
        onFailure()
    }

    fun release() {
        released = true
        stopCallbacks()
        destroy()
    }

    private fun stopCallbacks() {
        removeCallbacks(readyTimeout)
        removeCallbacks(syncTimeout)
        pending.clear()
        focusAttempt = null
        capture?.result?.complete(false)
        capture = null
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            post {
                if (released || pageState != PageState.Loading) return@post
                pageState = PageState.Ready
                if (!isVerticalScrollBarEnabled) updatePageScrollBar()
                removeCallbacks(readyTimeout)
                sendDocument()
            }
        }

        // Acknowledgements and edits share the main queue, so each edit uses the note it displayed.
        @JavascriptInterface
        fun onSync(id: Int, applied: Boolean, usedSavedBody: Boolean) {
            post {
                if (released || pageState != PageState.Ready) return@post
                val snapshot = pending.remove(id) ?: return@post
                if (pending.isEmpty()) removeCallbacks(syncTimeout)
                if (applied) {
                    displayed = if (usedSavedBody && snapshot.saved != null) {
                        snapshot.copy(note = snapshot.saved, body = snapshot.saved.body)
                    } else {
                        snapshot
                    }
                    if (snapshot.document == requestedDocument && snapshot.session == offered?.session) {
                        onDocumentReady(snapshot.document)
                    }
                    updateVisibility()
                    focusEditor()
                }
                revealTask()
            }
        }

        @JavascriptInterface
        fun onCapture(token: Int, id: Int, body: String, changed: Boolean) {
            post {
                val request = capture?.takeIf { it.token == token } ?: return@post
                val snapshot = displayed?.takeIf {
                    it.id == id && it.session == request.session && it.document == requestedDocument
                }
                if (snapshot != null) {
                    displayed = snapshot.copy(body = body)
                    if (changed) onEdit(snapshot.note, snapshot.document.path, body)
                }
                request.result.complete(snapshot != null)
            }
        }

        @JavascriptInterface
        fun onHistoryChanged(session: Int, canUndo: Boolean, canRedo: Boolean) {
            post {
                if (released || pageState != PageState.Ready) return@post
                val snapshot = displayed ?: return@post
                if (snapshot.session == session && snapshot.document == requestedDocument &&
                    session == offered?.session
                ) {
                    history = History(canUndo, canRedo)
                }
            }
        }

        @JavascriptInterface
        fun onEdit(id: Int, body: String) {
            post {
                if (released || pageState != PageState.Ready) return@post
                val snapshot = displayed ?: return@post
                if (snapshot.id == id && snapshot.document == requestedDocument &&
                    snapshot.session == offered?.session
                ) {
                    displayed = snapshot.copy(body = body)
                    onEdit(snapshot.note, snapshot.document.path, body)
                }
            }
        }
    }
}
