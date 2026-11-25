package com.example.task_app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

private const val POSTS_PER_PAGE = 20
private const val MAX_ACTIVE_LINK_PREVIEWS = 4

private data class TimelineSection(val html: String, val links: Set<HttpUrl>)

private data class TimelineWindow(
    val selectedDate: LocalDate,
    val hasPriorityPosts: Boolean,
    val limit: Int,
    val posts: List<TimelineSection>,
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

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun SnsTimeline(
    repository: NoteRepository,
    connection: VaultConnection,
    lifecycle: Lifecycle,
    loadingNotes: Boolean,
    selectedDate: LocalDate,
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
    val currentSelectedDate by rememberUpdatedState(selectedDate)
    var limit by rememberSaveable { mutableIntStateOf(POSTS_PER_PAGE) }
    var scrollPosition by rememberSaveable { mutableIntStateOf(0) }
    var postToDelete by remember(connection) { mutableStateOf<SnsPost?>(null) }
    val timeline by produceState<TimelineWindow?>(null, repository, connection, lifecycle) {
        val zone = ZoneId.systemDefault()
        val cache = SnsPostCache()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var parsedNotes: List<DailyNoteBody>? = null
            var threads = emptyList<SnsThread>()
            var orderedDate: LocalDate? = null
            var orderedThreads = emptyList<SnsThread>()
            var priorityCount = 0
            snapshotFlow { currentSelectedDate to limit }
                .flatMapLatest { (date, currentLimit) ->
                    repository.observeSnsCandidates(connection, date, currentLimit)
                        .map { notes -> Triple(notes, date, currentLimit) }
                }
                .conflate()
                .map { (notes, date, currentLimit) ->
                    val notesChanged = notes != parsedNotes
                    if (notesChanged) {
                        threads = snsThreads(cache.posts(notes))
                        parsedNotes = notes
                    }
                    if (notesChanged || date != orderedDate) {
                        val (priority, other) = cache.partitionThreads(threads, date)
                        orderedThreads = priority + other
                        priorityCount = priority.size
                        orderedDate = date
                    }
                    val visibleThreads = orderedThreads.take(currentLimit)
                    val tasks = mutableMapOf<String, SnsTaskEdit>()
                    val postsByActionId = mutableMapOf<String, SnsPost>()
                    val posts = visibleThreads.mapIndexed { index, thread ->
                        val links = linkedSetOf<HttpUrl>()
                        fun render(post: SnsPost): String {
                            postsByActionId[post.actionId] = post
                            val preview = cache.render(post)
                            tasks.putAll(preview.tasks)
                            links.addAll(preview.links)
                            return preview.html
                        }
                        val html = buildString {
                            append(if (index < priorityCount) "<section data-priority>" else "<section>")
                            if (index == 0 && priorityCount > 0) {
                                append("<h2 class=\"priority-heading\" data-date=\"$date\">この日の予定</h2>")
                            }
                            append(render(thread.post))
                            if (thread.replies.isNotEmpty()) {
                                append("<div class=\"post-replies\">")
                                for (reply in thread.replies) append(render(reply))
                                append("</div>")
                            }
                            append("</section>")
                        }
                        TimelineSection(html, links)
                    }
                    val dates = visibleThreads.map { it.latestActivityAt.atZoneSameInstant(zone).toLocalDate() }
                    TimelineWindow(
                        selectedDate = date,
                        hasPriorityPosts = priorityCount > 0,
                        limit = currentLimit,
                        posts = posts,
                        dates = dates,
                        tasks = tasks,
                        postsByActionId = postsByActionId,
                        hasMore = orderedThreads.size > currentLimit,
                    )
                }
                .flowOn(Dispatchers.Default)
                .collect { value = it }
        }
    }

    val window = timeline
    val selectedWindow = window?.takeIf { it.selectedDate == selectedDate }
    val jump = if (selectedWindow != null && jumpDate != null) {
        val index = if (selectedWindow.hasPriorityPosts) {
            0
        } else {
            snsJumpIndex(selectedWindow.dates, jumpDate, hasMore = selectedWindow.hasMore)
        }
        index?.let { TimelineJump(jumpDate, it) }
    } else {
        null
    }
    val waitingForJump = jumpDate != null && jump == null
    val loadMore = {
        if (selectedWindow != null && selectedWindow.limit == limit && selectedWindow.hasMore) {
            limit = if (waitingForJump) limit * 2 else limit + POSTS_PER_PAGE
        }
    }
    LaunchedEffect(selectedWindow, jumpDate, loadingNotes) {
        if (selectedWindow == null) return@LaunchedEffect
        if (jumpDate != null && waitingForJump && !selectedWindow.hasMore && !loadingNotes) {
            onJumpHandled(jumpDate)
        } else if (waitingForJump || selectedWindow.posts.isEmpty()) {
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
    private var sentPosts: List<TimelineSection> = emptyList()
    private var scrollToRestore = initialScroll
    private val previewScope = CoroutineScope(Dispatchers.Main.immediate)
    private val loadingLinks = mutableSetOf<HttpUrl>()
    private val scanLinkPreviews = Runnable { loadVisibleLinkPreviews() }
    private var scanningLinks = false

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

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host != SNS_THUMBNAIL_HOST) return null
                val thumbnail = if (url.scheme == "https" && url.path == "/thumbnail") {
                    url.getQueryParameter("url")?.let(::snsPreviewLink)?.let(SnsLinkPreviews::thumbnail)
                } else {
                    null
                }
                return if (thumbnail != null) {
                    WebResourceResponse(
                        thumbnail.mimeType, null, 200, "OK", mapOf("X-Content-Type-Options" to "nosniff"),
                        thumbnail.bytes.inputStream(),
                    )
                } else {
                    WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
                }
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
        val updatedPosts = window.posts.subList(firstChange, window.posts.size)
        val html = JSONObject.quote(updatedPosts.joinToString("") { it.html })
        val cachedPreviews = JSONObject()
        val updatedLinks = updatedPosts.flatMapTo(mutableSetOf()) { it.links }
        for ((url, preview) in SnsLinkPreviews.cached(updatedLinks)) {
            cachedPreviews.put(url.toString(), preview?.toJson() ?: JSONObject.NULL)
        }
        sentPosts = window.posts
        val restoreScroll = scrollToRestore
        val jump = requestedJump
        val jumpIndex = jump?.index ?: -1
        evaluateJavascript(
            """
            (() => {
                window.snsRenderLinkPreview ??= (slot, data) => {
                    if (!data) {
                        slot.remove();
                        return;
                    }
                    const card = document.createElement('a');
                    card.className = 'post-link-card';
                    card.href = slot.dataset.previewUrl;
                    if (data.image) {
                        const image = document.createElement('img');
                        image.alt = '';
                        image.loading = 'lazy';
                        image.addEventListener('error', () => image.remove(), {once: true});
                        image.src = data.image;
                        card.append(image);
                    }
                    const body = document.createElement('span');
                    body.className = 'post-link-info';
                    for (const field of ['title', 'description', 'site']) {
                        if (!data[field]) continue;
                        const text = document.createElement('span');
                        text.className = 'post-link-' + field;
                        text.textContent = data[field];
                        body.append(text);
                    }
                    card.append(body);
                    slot.replaceWith(card);
                };
                const feed = document.querySelector('main');
                while (feed.childElementCount > $firstChange) feed.lastElementChild.remove();
                feed.insertAdjacentHTML('beforeend', $html);
                const previews = $cachedPreviews;
                if (Object.keys(previews).length > 0) {
                    for (let index = $firstChange; index < feed.childElementCount; index++) {
                        for (const slot of feed.children[index].querySelectorAll('.post-link-slot')) {
                            const data = previews[slot.dataset.previewUrl];
                            if (data !== undefined) window.snsRenderLinkPreview(slot, data);
                        }
                    }
                }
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
                const priorityDates = feed.querySelectorAll('section[data-priority] .post-header > time.post-due');
                const priorityHeading = feed.querySelector('section[data-priority] > .priority-heading');
                const refreshTimes = () => {
                    const now = new Date();
                    const epochSecond = Math.floor(now.getTime() / 1000);
                    for (const time of times) {
                        const minutes = Math.floor((epochSecond - Number(time.dataset.epochSecond)) / 60);
                        let label;
                        if (minutes < 1) label = 'たった今';
                        else if (minutes < 60) label = minutes + '分前';
                        else if (minutes < 1440) label = Math.floor(minutes / 60) + '時間前';
                        else label = Math.floor(minutes / 1440) + '日前';
                        if (time.textContent !== label) time.textContent = label;
                    }
                    const today = [
                        String(now.getFullYear()).padStart(4, '0'),
                        String(now.getMonth() + 1).padStart(2, '0'),
                        String(now.getDate()).padStart(2, '0'),
                    ].join('-');
                    for (const date of priorityDates) {
                        const label = date.dateTime === today ? '今日' : date.dateTime;
                        if (date.textContent !== label) date.textContent = label;
                    }
                    if (priorityHeading) {
                        const label = priorityHeading.dataset.date === today ? '今日の予定' : 'この日の予定';
                        if (priorityHeading.textContent !== label) priorityHeading.textContent = label;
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
                scheduleLinkPreviews()
            }
        }
    }

    private fun scheduleLinkPreviews() {
        if (!ready || windowVisibility != VISIBLE || scanningLinks ||
            loadingLinks.size >= MAX_ACTIVE_LINK_PREVIEWS
        ) return
        removeCallbacks(scanLinkPreviews)
        postDelayed(scanLinkPreviews, 120L)
    }

    private fun loadVisibleLinkPreviews() {
        if (!ready || windowVisibility != VISIBLE) return
        val available = MAX_ACTIVE_LINK_PREVIEWS - loadingLinks.size
        if (available <= 0) return
        scanningLinks = true
        val loading = JSONArray(loadingLinks.map { it.toString() })
        evaluateJavascript(
            """
            (() => {
                const loading = new Set($loading);
                const found = [];
                const minY = -innerHeight / 2;
                const maxY = innerHeight * 1.5;
                for (const section of document.querySelector('main').children) {
                    const sectionBounds = section.getBoundingClientRect();
                    if (sectionBounds.top > maxY) break;
                    if (sectionBounds.bottom < minY) continue;
                    for (const article of section.querySelectorAll('article')) {
                        const bounds = article.getBoundingClientRect();
                        if (bounds.top > maxY || bounds.bottom < minY) continue;
                        for (const slot of article.querySelectorAll('.post-link-slot')) {
                            const url = slot.dataset.previewUrl;
                            if (!loading.has(url)) {
                                loading.add(url);
                                found.push(url);
                                if (found.length === $available) return found;
                            }
                        }
                    }
                }
                return found;
            })()
            """.trimIndent(),
        ) { result ->
            scanningLinks = false
            if (!ready || windowVisibility != VISIBLE || result?.startsWith("[") != true) {
                return@evaluateJavascript
            }
            val candidates = JSONArray(result)
            for (index in 0 until candidates.length()) {
                val url = snsPreviewLink(candidates.getString(index)) ?: continue
                if (!loadingLinks.add(url)) continue
                previewScope.launch {
                    try {
                        val preview = SnsLinkPreviews.get(url)
                        if (ready) showLinkPreview(url, preview)
                    } finally {
                        loadingLinks.remove(url)
                        scheduleLinkPreviews()
                    }
                }
            }
        }
    }

    private fun showLinkPreview(url: HttpUrl, preview: SnsLinkPreview?) {
        val key = JSONObject.quote(url.toString())
        val data = preview?.toJson()
        evaluateJavascript(
            """
            (() => {
                const url = $key;
                const data = $data;
                for (const slot of document.querySelectorAll('.post-link-slot')) {
                    if (slot.dataset.previewUrl === url) window.snsRenderLinkPreview(slot, data);
                }
            })()
            """.trimIndent(),
            null,
        )
    }

    private fun SnsLinkPreview.toJson(): JSONObject {
        val thumbnail = image?.let {
            HttpUrl.Builder().scheme("https").host(SNS_THUMBNAIL_HOST)
                .addPathSegment("thumbnail").addQueryParameter("url", it.toString()).build()
        }
        return JSONObject().put("title", title).put("description", description)
            .put("site", siteName).put("image", thumbnail?.toString())
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) scheduleLinkPreviews()
    }

    override fun destroy() {
        ready = false
        removeCallbacks(scanLinkPreviews)
        previewScope.cancel()
        super.destroy()
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        if (top != oldTop) scheduleLinkPreviews()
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
        .priority-heading { margin: 0 0 8px; padding-block-start: 4px;
                            color: var(--muted); font-size: 14px; font-weight: 600; }
        main > section[data-priority] + section:not([data-priority]) {
            border-block-start: 1px solid var(--border); margin-block-start: 12px; padding-block-start: 12px;
        }
        .post-header { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 8px; }
        .post-header time[data-epoch-second] { color: var(--muted); font-size: 13px; }
        .post-header > .post-note { text-decoration: none; }
        .post-due { margin-inline-start: auto; padding: 1px 8px; border: 1px solid var(--border);
                    border-radius: 999px; background: var(--code); font-size: 13px; font-weight: 600; }
        .post-actions { display: flex; align-items: center; }
        .post-menu { position: relative; margin-inline-start: auto; }
        article:has(.post-menu[open]) { content-visibility: visible; position: relative; z-index: 1; }
        .post-menu > summary, .post-reply { display: grid; place-items: center; border-radius: 50%;
                                           width: 28px; height: 28px;
                                           -webkit-tap-highlight-color: transparent; }
        .post-menu > summary { list-style: none; cursor: pointer; }
        .post-menu > summary::-webkit-details-marker { display: none; }
        .post-menu > summary svg, .post-reply svg { opacity: .55; }
        .post-menu > summary:active, .post-reply:active,
        .post-menu-items a:active { background: var(--border); }
        .post-menu > summary:active svg, .post-reply:active svg { opacity: 1; }
        .post-menu-items { position: absolute; inset-inline-end: 0; inset-block-start: 100%;
                           background: var(--background); border: 1px solid var(--border);
                           border-radius: 8px; overflow: hidden; white-space: nowrap; }
        .post-menu-items a { display: block; padding: 10px 16px; text-decoration: none; }
        .post-replies { margin-inline-start: 12px; padding-inline-start: 12px;
                        border-inline-start: 2px solid var(--border); }
        .post-body > :first-child { margin-block-start: 0; }
        .post-body > :last-child { margin-block-end: 0; }
        .post-link-card { display: flex; align-items: stretch; overflow: hidden;
                          margin-block: 8px 0; min-height: 52px;
                          background: var(--code); border: 1px solid var(--border);
                          border-radius: 10px; text-decoration: none; }
        .post-link-card:active { background: var(--border); }
        .post-link-card > img { width: 27%; max-width: 96px; min-height: 76px;
                               height: auto; object-fit: cover; flex: none; }
        .post-link-info { display: grid; align-content: center; gap: 3px;
                          padding: 9px 10px; min-width: 0; }
        .post-link-title, .post-link-description { display: -webkit-box; overflow: hidden;
            -webkit-box-orient: vertical; -webkit-line-clamp: 2; line-height: 1.35; }
        .post-link-title { font-size: 14px; font-weight: 600; }
        .post-link-description, .post-link-site { font-size: 12px; color: var(--muted); }
        .post-link-site { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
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
