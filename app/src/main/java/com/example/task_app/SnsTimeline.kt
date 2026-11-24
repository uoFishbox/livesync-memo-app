package com.example.task_app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import org.json.JSONObject

private const val POSTS_PER_PAGE = 20

private data class TimelineWindow(
    val limit: Int,
    val posts: List<String>,
    val dates: List<LocalDate>,
    val tasks: Map<String, SnsTaskEdit>,
    val postsByActionId: Map<String, SnsPost>,
    val hasMore: Boolean,
)

private data class TimelineJump(val date: LocalDate, val index: Int)

internal fun snsJumpIndex(dates: List<LocalDate>, target: LocalDate, hasMore: Boolean): Int? {
    val index = dates.indexOfFirst { it <= target }
    return when {
        index >= 0 -> index
        hasMore -> null
        else -> dates.lastIndex.takeIf { it >= 0 }
    }
}

@Composable
internal fun SnsTimeline(
    repository: NoteRepository,
    connection: VaultConnection,
    lifecycle: Lifecycle,
    loadingNotes: Boolean,
    jumpDate: LocalDate?,
    onJumpHandled: (LocalDate) -> Unit,
    onToggleTask: (SnsTaskEdit) -> Unit,
    onEditPost: (SnsPost) -> Unit,
    onReplyToPost: (SnsPost) -> Unit,
    onDeletePost: (SnsPost) -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    var limit by rememberSaveable { mutableIntStateOf(POSTS_PER_PAGE) }
    var scrollPosition by rememberSaveable { mutableIntStateOf(0) }
    var postToDelete by remember(connection) { mutableStateOf<SnsPost?>(null) }
    val timeline by produceState<TimelineWindow?>(null, repository, connection, lifecycle) {
        val zone = ZoneId.systemDefault()
        val cache = SnsPostCache()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var parsedNotes: List<DailyNoteBody>? = null
            var threads = emptyList<SnsThread>()
            repository.observeDailyNoteBodies(connection)
                .conflate()
                .combine(snapshotFlow { limit }) { notes, currentLimit ->
                    if (notes !== parsedNotes) {
                        threads = snsThreads(cache.posts(notes))
                        parsedNotes = notes
                    }
                    val visibleThreads = threads.take(currentLimit)
                    val tasks = mutableMapOf<String, SnsTaskEdit>()
                    val postsByActionId = mutableMapOf<String, SnsPost>()
                    fun render(post: SnsPost): String {
                        postsByActionId[post.actionId] = post
                        val preview = cache.render(post)
                        tasks.putAll(preview.tasks)
                        return preview.html
                    }
                    val html = visibleThreads.map { thread ->
                        buildString {
                            append("<section>").append(render(thread.post))
                            if (thread.replies.isNotEmpty()) {
                                append("<div class=\"post-replies\">")
                                for (reply in thread.replies) append(render(reply))
                                append("</div>")
                            }
                            append("</section>")
                        }
                    }
                    val dates = visibleThreads.map { it.latestActivityAt.atZoneSameInstant(zone).toLocalDate() }
                    TimelineWindow(currentLimit, html, dates, tasks, postsByActionId, threads.size > currentLimit)
                }
                .flowOn(Dispatchers.Default)
                .collect { value = it }
        }
    }

    val window = timeline
    val jump = if (window != null && jumpDate != null) {
        snsJumpIndex(window.dates, jumpDate, hasMore = window.hasMore)?.let { TimelineJump(jumpDate, it) }
    } else {
        null
    }
    val waitingForJump = jumpDate != null && jump == null
    val loadMore = {
        if (window != null && window.limit == limit && window.hasMore) {
            limit = if (waitingForJump) limit * 2 else limit + POSTS_PER_PAGE
        }
    }
    LaunchedEffect(window, jumpDate, loadingNotes) {
        if (window == null) return@LaunchedEffect
        if (jumpDate != null && waitingForJump && !window.hasMore && !loadingNotes) {
            onJumpHandled(jumpDate)
        } else if (waitingForJump || window.posts.isEmpty()) {
            loadMore()
        }
    }

    val loadingDescription = stringResource(R.string.vault_sns_loading)
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            window == null || (window.posts.isEmpty() && loadingNotes) -> {
                CircularProgressIndicator(
                    modifier = Modifier.semantics {
                        contentDescription = loadingDescription
                    },
                )
            }
            window.posts.isEmpty() -> Text(
                stringResource(R.string.vault_sns_empty),
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> TimelineWebView(
                window = window,
                dark = dark,
                scrollPosition = { scrollPosition },
                onScroll = { scrollPosition = it },
                onLoadMore = loadMore,
                jump = jump,
                onJumpHandled = onJumpHandled,
                onToggleTask = onToggleTask,
                onEditPost = onEditPost,
                onReplyToPost = onReplyToPost,
                onDeletePost = { postToDelete = it },
                onOpenNote = onOpenNote,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (waitingForJump && window?.posts?.isNotEmpty() == true) {
            LinearProgressIndicator(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().semantics {
                    contentDescription = loadingDescription
                },
            )
        }
    }
    postToDelete?.let { post ->
        AlertDialog(
            onDismissRequest = { postToDelete = null },
            title = { Text(stringResource(R.string.vault_sns_delete_title)) },
            confirmButton = {
                TextButton(onClick = {
                    postToDelete = null
                    onDeletePost(post)
                }) {
                    Text(stringResource(R.string.vault_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { postToDelete = null }) {
                    Text(stringResource(R.string.vault_cancel))
                }
            },
        )
    }
}

@Composable
private fun TimelineWebView(
    window: TimelineWindow,
    dark: Boolean,
    scrollPosition: () -> Int,
    onScroll: (Int) -> Unit,
    onLoadMore: () -> Unit,
    jump: TimelineJump?,
    onJumpHandled: (LocalDate) -> Unit,
    onToggleTask: (SnsTaskEdit) -> Unit,
    onEditPost: (SnsPost) -> Unit,
    onReplyToPost: (SnsPost) -> Unit,
    onDeletePost: (SnsPost) -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier,
) {
    var failed by remember { mutableStateOf(false) }
    val loadMore by rememberUpdatedState(onLoadMore)
    val jumpHandled by rememberUpdatedState(onJumpHandled)
    val toggleTask by rememberUpdatedState(onToggleTask)
    val editPost by rememberUpdatedState(onEditPost)
    val replyToPost by rememberUpdatedState(onReplyToPost)
    val deletePost by rememberUpdatedState(onDeletePost)
    val openNote by rememberUpdatedState(onOpenNote)
    if (failed) {
        Column(Modifier.padding(16.dp)) {
            VaultError(stringResource(R.string.vault_sns_load_error))
            TextButton(onClick = { failed = false }) {
                Text(stringResource(R.string.vault_editor_retry))
            }
        }
        return
    }

    key(dark) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                TimelineView(
                    context,
                    dark,
                    initialScroll = scrollPosition(),
                    onScroll = onScroll,
                    onLoadMore = { loadMore() },
                    onJumpHandled = { jumpHandled(it) },
                    onToggleTask = { toggleTask(it) },
                    onEditPost = { editPost(it) },
                    onReplyToPost = { replyToPost(it) },
                    onDeletePost = { deletePost(it) },
                    onOpenNote = { openNote(it) },
                    onFailure = { failed = true },
                )
            },
            update = { it.show(window, jump) },
            onRelease = { it.destroy() },
        )
    }
}

private class TimelineView(
    context: Context,
    dark: Boolean,
    initialScroll: Int,
    private val onScroll: (Int) -> Unit,
    private val onLoadMore: () -> Unit,
    private val onJumpHandled: (LocalDate) -> Unit,
    private val onToggleTask: (SnsTaskEdit) -> Unit,
    private val onEditPost: (SnsPost) -> Unit,
    private val onReplyToPost: (SnsPost) -> Unit,
    private val onDeletePost: (SnsPost) -> Unit,
    private val onOpenNote: (String) -> Unit,
    onFailure: () -> Unit,
) : WebView(context) {
    private var ready = false
    private var requested: TimelineWindow? = null
    private var requestedJump: TimelineJump? = null
    private var applied: TimelineWindow? = null
    private var sentPosts: List<String> = emptyList()
    private var scrollToRestore = initialScroll

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun configure(dark: Boolean, onFailure: () -> Unit) {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        // The page's CSP blocks scripts from Markdown. Only native code updates the DOM.
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                ready = true
                updatePosts()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (!request.isForMainFrame) return true
                if (url.scheme == SnsEditScheme) {
                    applied?.postsByActionId?.get(url.encodedSchemeSpecificPart)?.let(onEditPost)
                    return true
                }
                if (!request.hasGesture()) return true
                if (url.scheme == SnsNoteScheme) {
                    applied?.postsByActionId?.get(url.encodedSchemeSpecificPart)?.let { onOpenNote(it.source.note.path) }
                } else if (url.scheme == SnsReplyScheme) {
                    applied?.postsByActionId?.get(url.encodedSchemeSpecificPart)?.let(onReplyToPost)
                } else if (url.scheme == SnsCopyScheme) {
                    applied?.postsByActionId?.get(url.encodedSchemeSpecificPart)?.let { post ->
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                            ClipData.newPlainText(context.getString(R.string.app_name), post.markdown),
                        )
                    }
                } else if (url.scheme == SnsDeleteScheme) {
                    applied?.postsByActionId?.get(url.encodedSchemeSpecificPart)?.let(onDeletePost)
                } else if (url.scheme == SnsTaskScheme) {
                    applied?.tasks?.get(url.toString())?.let(onToggleTask)
                } else if ((url.scheme == "https" || url.scheme == "http") && url.host != null) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, url))
                    } catch (_: ActivityNotFoundException) {
                        // There is no app available to open the link.
                    }
                }
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                ready = false
                onFailure()
                return true
            }
        }
        loadDataWithBaseURL(null, timelinePage(dark), "text/html", "UTF-8", null)
    }

    init {
        configure(dark, onFailure)
    }

    fun show(window: TimelineWindow, jump: TimelineJump?) {
        if (window == requested && jump == requestedJump) return
        requested = window
        requestedJump = jump
        updatePosts()
    }

    private fun updatePosts() {
        val window = requested ?: return
        if (!ready) return
        var firstChange = 0
        val sharedSize = minOf(sentPosts.size, window.posts.size)
        while (firstChange < sharedSize && sentPosts[firstChange] == window.posts[firstChange]) {
            firstChange++
        }
        val html = JSONObject.quote(window.posts.subList(firstChange, window.posts.size).joinToString(""))
        sentPosts = window.posts
        val restoreScroll = scrollToRestore
        val jump = requestedJump
        val jumpIndex = jump?.index ?: -1
        evaluateJavascript(
            """
            (() => {
                const feed = document.querySelector('main');
                while (feed.childElementCount > $firstChange) feed.lastElementChild.remove();
                feed.insertAdjacentHTML('beforeend', $html);
                document.onclick = (event) => {
                    const target = event.target;
                    const selectedMenu = target.closest('.post-menu > summary')?.parentElement;
                    for (const menu of feed.querySelectorAll('.post-menu[open]')) {
                        if (menu !== selectedMenu) menu.open = false;
                    }
                    if (event.defaultPrevented || target.closest('a, input, .post-menu') ||
                        getSelection()?.isCollapsed === false) return;
                    const editUrl = target.closest('article')?.dataset.editUrl;
                    if (editUrl) location.href = editUrl;
                };
                feed.onkeydown = (event) => {
                    if (event.key !== 'Escape') return;
                    const menu = feed.querySelector('.post-menu[open]');
                    if (!menu) return;
                    menu.open = false;
                    menu.querySelector('summary').focus();
                    event.preventDefault();
                };
                const times = feed.querySelectorAll('time[data-epoch-second]');
                const refreshTimes = () => {
                    const now = Math.floor(Date.now() / 1000);
                    for (const time of times) {
                        const minutes = Math.floor((now - Number(time.dataset.epochSecond)) / 60);
                        let label;
                        if (minutes < 1) label = 'たった今';
                        else if (minutes < 60) label = minutes + '分前';
                        else if (minutes < 1440) label = Math.floor(minutes / 60) + '時間前';
                        else label = Math.floor(minutes / 1440) + '日前';
                        if (time.textContent !== label) time.textContent = label;
                    }
                };
                refreshTimes();
                clearInterval(window.snsTimeRefresh);
                window.snsTimeRefresh = setInterval(refreshTimes, 60_000);
                const target = feed.children[$jumpIndex];
                if (target || $restoreScroll > 0) {
                    // Measure the earlier cards before scrolling to a post or a saved offset.
                    document.documentElement.classList.add('restoring');
                    if (target) target.scrollIntoView({block: 'start'});
                    else scrollTo(0, $restoreScroll / devicePixelRatio);
                    requestAnimationFrame(() => requestAnimationFrame(() => {
                        document.documentElement.classList.remove('restoring');
                    }));
                }
                return document.documentElement.scrollHeight - scrollY <= innerHeight * 1.5;
            })()
            """.trimIndent(),
        ) { nearEnd ->
            if (requested === window && requestedJump == jump && ready && nearEnd != null && nearEnd != "null") {
                applied = window
                scrollToRestore = 0
                if (jump != null) {
                    requestedJump = null
                    onScroll(scrollY)
                    onJumpHandled(jump.date)
                }
                if (nearEnd == "true" && window.hasMore) onLoadMore()
            }
        }
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        if (applied != null && scrollToRestore == 0 && top != oldTop) onScroll(top)
        if (ready && applied === requested && applied?.hasMore == true &&
            computeVerticalScrollRange() - top <= height * 1.5
        ) {
            onLoadMore()
        }
    }
}

private fun timelinePage(dark: Boolean): String = """
    <!doctype html>
    <html lang="ja" class="${if (dark) "dark" else "light"}">
    <head>
      <meta charset="utf-8">
      <meta name="viewport" content="width=device-width, initial-scale=1">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src https:; form-action 'none'; base-uri 'none'">
      <meta name="referrer" content="no-referrer">
      <style>
        :root { color-scheme: light; --background: #fff; --foreground: #1a1a1a;
                --muted: #555; --border: #ddd; --code: #f5f5f5; }
        :root.dark { color-scheme: dark; --background: #1c1c1c; --foreground: #f0f0f0;
                     --muted: #bdbdbd; --border: #505050; --code: #2b2b2b; }
        body { margin: 0; padding: 0 16px 80px; color: var(--foreground);
               font: 16px/1.55 system-ui, sans-serif; overflow-wrap: anywhere; }
        article { background: var(--background); border: 1px solid var(--border);
                  border-radius: 14px; margin-block-end: 8px; padding: 12px;
                  content-visibility: auto; contain-intrinsic-size: auto 120px; }
        .restoring article { content-visibility: visible; }
        .post-header { display: flex; align-items: center; justify-content: space-between; }
        .post-header time { color: var(--muted); font-size: 13px; }
        .post-menu { position: relative; margin-inline-start: auto; }
        article:has(.post-menu[open]) { content-visibility: visible; position: relative; z-index: 1; }
        .post-menu > summary { display: grid; place-items: center; list-style: none;
                               width: 44px; height: 44px; border-radius: 50%; cursor: pointer; }
        .post-menu > summary::-webkit-details-marker { display: none; }
        .post-menu > summary:active, .post-menu-items a:active { background: var(--border); }
        .post-menu-items { position: absolute; inset-inline-end: 0; inset-block-start: 100%;
                           background: var(--background); border: 1px solid var(--border);
                           border-radius: 8px; overflow: hidden; white-space: nowrap; }
        .post-menu-items a { display: block; padding: 10px 16px; text-decoration: none; }
        .post-reply { display: inline-flex; align-items: center; justify-content: center;
                      width: 28px; height: 28px; border-radius: 50%;
                      -webkit-tap-highlight-color: transparent; }
        .post-reply svg { opacity: .55; }
        .post-reply:active { background: var(--border); }
        .post-reply:active svg { opacity: 1; }
        .post-replies { margin-inline-start: 12px; padding-inline-start: 12px;
                        border-inline-start: 2px solid var(--border); }
        .post-body > :first-child { margin-block-start: 0; }
        .post-body > :last-child { margin-block-end: 0; }
        p, ul, ol, pre, blockquote { margin-block: .5em; }
        ul, ol { padding-inline-start: 1.5em; }
        li > ul, li > ol { margin-block: 0; }
        li:has(> input[type=checkbox], > .task-checkbox) { list-style: none; }
        input[type=checkbox] { margin-inline: -1.2em .35em; }
        a.task-checkbox { display: inline-grid; place-items: center; position: relative;
                          inline-size: 1.5em; block-size: 1.5em; vertical-align: middle;
                          margin-inline: -1.5em 0; text-decoration: none; }
        .task-checkbox::before { content: ''; inline-size: .85em; block-size: .85em;
                                 border: 1px solid currentColor; border-radius: 3px; }
        .task-checkbox[aria-checked=true]::after { content: ''; position: absolute;
            inline-size: .25em; block-size: .5em; border: solid currentColor; border-width: 0 2px 2px 0;
            transform: translateY(-.06em) rotate(45deg); }
        blockquote { margin-inline: 0; padding-inline-start: .75em;
                     border-inline-start: 3px solid var(--border); color: var(--muted); }
        a { color: inherit; text-underline-offset: .15em; }
        pre { padding: .5em; overflow-x: auto; }
        pre, code { background: var(--code); border-radius: 4px; }
        :not(pre) > code { padding-inline: .25em; }
        img { display: block; max-width: 100%; height: auto; }
        table { display: block; max-width: 100%; overflow-x: auto; border-collapse: collapse; }
        th, td { border: 1px solid var(--border); padding: .25em .5em; }
        hr { border: 0; border-top: 1px solid var(--border); }
      </style>
    </head>
    <body><main></main></body>
    </html>
""".trimIndent()
