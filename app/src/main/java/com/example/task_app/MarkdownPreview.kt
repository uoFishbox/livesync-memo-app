package com.example.task_app

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.UUID
import okhttp3.HttpUrl
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.autolink.AutolinkType
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.CustomNode
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.renderer.html.HtmlWriter

private val previewExtensions = listOf(
    StrikethroughExtension.create(),
    TablesExtension.create(),
    TaskListItemsExtension.create(),
)
internal val markdownParser = Parser.builder()
    .extensions(previewExtensions)
    .includeSourceSpans(IncludeSourceSpans.BLOCKS)
    .build()
private val snsPostParser = Parser.builder()
    .extensions(previewExtensions + AutolinkExtension.builder()
        .linkTypes(AutolinkType.URL, AutolinkType.WWW)
        .build())
    .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
    .build()
private val previewRenderer = HtmlRenderer.builder()
    .extensions(previewExtensions)
    .escapeHtml(true)
    .sanitizeUrls(true)
    .softbreak("<br>\n")
    .nodeRendererFactory { context ->
        object : NodeRenderer {
            override fun getNodeTypes() = setOf(SnsTaskLink::class.java)

            override fun render(node: Node) {
                val task = node as SnsTaskLink
                val attributes = mapOf(
                    "class" to "task-checkbox",
                    "href" to task.url,
                    "role" to "checkbox",
                    "aria-checked" to task.checked.toString(),
                    "aria-label" to task.label,
                )
                context.writer.tag("a", attributes)
                context.writer.tag("/a")
                context.writer.text(" ")
            }
        }
    }
    .attributeProviderFactory {
        org.commonmark.renderer.html.AttributeProvider { _, tagName, attributes ->
            if (tagName == "img") attributes["loading"] = "lazy"
        }
    }
    .build()

private val postFenceRuns = Regex("`{3,}")
private val postFenceInfo = Regex("""wr[ \t]+(\S+)(?:[ \t]+.*)?""")

private val postFenceStart = Regex("""[ \t]*(`{3,}|~{3,})""")
private val postTildeRuns = Regex("~{3,}")
private val postsHeading = Regex(""" {0,3}##[ \t]+Posts(?:[ \t]+#+)?[ \t]*""")

internal fun appendSnsPost(body: String, markdown: String, publishedAt: OffsetDateTime): String? {
    require(markdown.isNotBlank())
    return appendSnsPost(body, markdown, publishedAt, markdownParser.parse(body))
}

private fun appendSnsPost(
    body: String,
    markdown: String,
    publishedAt: OffsetDateTime,
    document: Node,
): String? {
    val section = generateSequence(document.firstChild) { it.next }
        .filterIsInstance<Heading>()
        .firstOrNull { heading ->
            val span = heading.sourceSpans.singleOrNull()
            heading.level == 2 && span != null &&
                postsHeading.matches(body.substring(span.inputIndex, span.inputIndex + span.length))
        }
    val nextHeading = generateSequence(section?.next) { it.next }
        .filterIsInstance<Heading>()
        .firstOrNull { it.level <= 2 }
    val nextHeadingSpan = nextHeading?.sourceSpans?.firstOrNull()
    val insertion = nextHeadingSpan?.let { it.inputIndex - it.columnIndex } ?: body.length
    val beforePost = body.substring(0, insertion)
    val lastBlock = if (insertion == body.length) document.lastChild else nextHeading?.previous
    val openFence = (lastBlock as? FencedCodeBlock)?.takeIf { it.closingFenceLength == null }
    val fenceLength = postFenceRuns.findAll(markdown).maxOfOrNull { it.value.length + 1 } ?: 3
    val fence = "`".repeat(fenceLength)
    val lineBreak = when {
        "\r\n" in body -> "\r\n"
        '\n' in body -> "\n"
        '\r' in body -> "\r"
        else -> "\n"
    }
    val post = markdown.replace("\r\n", "\n").replace('\r', '\n').replace("\n", lineBreak)
    val updated = buildString {
        if (beforePost.isNotEmpty()) {
            append(beforePost)
            if (!beforePost.endsWith('\n') && !beforePost.endsWith('\r')) append(lineBreak)
            if (openFence != null) {
                append(openFence.fenceCharacter.repeat(openFence.openingFenceLength)).append(lineBreak)
            }
            if (openFence != null || !beforePost.endsWith(lineBreak + lineBreak)) append(lineBreak)
        }
        if (section == null) append("## Posts").append(lineBreak).append(lineBreak)
        append(fence).append("wr ").append(publishedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        append(lineBreak).append(post)
        if (!post.endsWith(lineBreak)) append(lineBreak)
        append(fence).append(lineBreak)
        if (insertion < body.length) append(lineBreak).append(body, insertion, body.length)
    }
    // An unclosed raw HTML block can swallow every following Markdown block.
    return updated.takeUnless {
        insertion == body.length && lastBlock is HtmlBlock && markdownParser.parse(it).lastChild !is FencedCodeBlock
    }
}

internal class SnsNoteSource(val note: DailyNoteBody) {
    val date = note.path.dailyNoteDate()
    val linkId by lazy(LazyThreadSafetyMode.NONE) {
        UUID.nameUUIDFromBytes("${note.path}\u0000${note.draftId}\u0000${note.remoteRevision}".toByteArray())
    }
    val lineEnds by lazy(LazyThreadSafetyMode.NONE) {
        Regex("\\r\\n|[\\r\\n]").findAll(note.body).map { it.range.first }.toList() + note.body.length
    }
}

private const val REPLY_HEADER_LINES = 2
private val replyHeader = Regex("""^replied: \[\[(\d{4}-\d{2}-\d{2})]]\nto: (\S+)\n""")

internal data class SnsReply(val date: LocalDate, val to: String) {
    val header: String get() = "replied: [[$date]]\nto: $to\n"
}

internal data class SnsPost(
    val publishedAt: OffsetDateTime,
    val timestamp: String,
    val markdown: String,
    val reply: SnsReply?,
    val source: SnsNoteSource,
    val firstContentLine: Int,
    val openingIndex: Int,
    val closingIndex: Int,
    val closingLine: Int,
    private val retainedListPrefixEnd: Int?,
) {
    val actionId: String
        get() = "${source.linkId}/$openingIndex"

    // CommonMark includes the line break before the closing fence in the literal.
    val editableMarkdown: String
        get() = markdown.removeSuffix("\n")

    fun appendReply(body: String, markdown: String, publishedAt: OffsetDateTime): String? {
        require(markdown.isNotBlank())
        if (reply != null) return null
        val document = parseSnsDocument(body) ?: return null
        val currentPosts = postsIn(source.note.copy(body = body), document)
        if (currentPosts.count { it.reply == null && it.timestamp == timestamp } != 1) return null
        val metadata = SnsReply(publishedAt.toLocalDate(), timestamp)
        return appendSnsPost(body, metadata.header + markdown, publishedAt, document)
    }

    fun applyDeletion(body: String): String? {
        if (body != source.note.body) return null
        val closingLineEnd = source.lineEnds[closingLine]
        retainedListPrefixEnd?.let { return body.removeRange(it, closingLineEnd) }
        val start = source.lineEnds.getOrNull(firstContentLine - 2)?.let { lineStartAfter(body, it) } ?: 0
        val end = if (closingLineEnd < body.length) lineStartAfter(body, closingLineEnd) else body.length
        return body.removeRange(start, end)
    }

    fun applyEdit(body: String, markdown: String): String? {
        if (body != source.note.body || markdown.isBlank()) return null
        val content = markdown.replace("\r\n", "\n").replace('\r', '\n') + "\n"
        if (content == this.markdown) return body

        val opening = postFenceStart.matchAt(body, openingIndex)?.groups?.get(1) ?: return null
        val closing = postFenceStart.matchAt(body, closingIndex)?.groups?.get(1) ?: return null
        val character = opening.value.first()
        val fenceRuns = if (character == '`') postFenceRuns else postTildeRuns
        val longestRun = fenceRuns.findAll(content).maxOfOrNull { it.value.length } ?: 0
        val openingFence = character.toString().repeat(maxOf(opening.value.length, longestRun + 1))
        val closingFence = character.toString().repeat(maxOf(closing.value.length, openingFence.length))

        val openingLineEnd = source.lineEnds[firstContentLine - 1]
        val contentStart = lineStartAfter(body, openingLineEnd)
        val closingLineStart = lineStartAfter(body, source.lineEnds[closingLine - 1])
        val lineBreak = body.substring(openingLineEnd, contentStart)
        val prefix = body.substring(closingLineStart, closingIndex) + body.substring(openingIndex, opening.range.first)
        val updated = buildString {
            append(body, 0, opening.range.first).append(openingFence)
            append(body, opening.range.last + 1, contentStart)
            val blockContent = reply?.header.orEmpty() + content
            for (line in blockContent.dropLast(1).split('\n')) {
                append(prefix).append(line).append(lineBreak)
            }
            append(body, closingLineStart, closing.range.first).append(closingFence)
            append(body, closing.range.last + 1, body.length)
        }

        // Confirm the fence still belongs to the same Markdown container after replacement.
        val updatedPost = postsIn(source.note.copy(body = updated)).firstOrNull { it.openingIndex == openingIndex }
        return updated.takeIf {
            updatedPost?.markdown == content && updatedPost.timestamp == timestamp && updatedPost.reply == reply
        }
    }
}

internal data class SnsTaskEdit(
    val path: String,
    val draftId: String?,
    val remoteRevision: String?,
    val offset: Int,
    val marker: Char,
) {
    fun applyTo(body: String): String? {
        if (body.getOrNull(offset - 1) != '[' || body.getOrNull(offset) != marker ||
            body.getOrNull(offset + 1) != ']'
        ) return null
        return body.replaceRange(offset, offset + 1, if (marker == 'x' || marker == 'X') " " else "x")
    }
}

internal const val SnsTaskScheme = "taskapp-task"
internal const val SnsEditScheme = "taskapp-post"
internal const val SnsNoteScheme = "taskapp-note"
internal const val SnsReplyScheme = "taskapp-reply"
internal const val SnsCopyScheme = "taskapp-copy"
internal const val SnsDeleteScheme = "taskapp-delete"

internal data class SnsPostPreview(
    val html: String,
    val tasks: Map<String, SnsTaskEdit>,
    val links: Set<HttpUrl>,
    val dueDate: LocalDate?,
    val hasPendingItem: Boolean,
)

private class SnsTaskLink(
    val url: String,
    val checked: Boolean,
    val label: String,
    val edit: SnsTaskEdit,
) : CustomNode()

private val snsTaskMarker = Regex("""[ \t]*\[([ xX\t])][ \t]+""")

internal fun renderSnsPost(post: SnsPost): SnsPostPreview {
    val document = snsPostParser.parse(post.markdown)
    var hasTask = false
    var hasOpenTask = false
    val tasks = mutableMapOf<String, SnsTaskEdit>()
    val links = linkedSetOf<HttpUrl>()
    document.accept(object : AbstractVisitor() {
        override fun visit(link: Link) {
            if (link.hasOnlyImages()) return
            link.trimSnsAutolinkPunctuation()
            snsPreviewLink(link.destination)?.let(links::add)
        }

        override fun visit(image: Image) = Unit

        override fun visit(listItem: ListItem) {
            val marker = listItem.firstChild as? TaskListItemMarker
            if (marker != null) {
                hasTask = true
                if (!marker.isChecked) hasOpenTask = true
                post.taskLink(marker)?.let { link ->
                    tasks[link.url] = link.edit
                    listItem.prependChild(link)
                    marker.unlink()
                }
            }
            visitChildren(listItem)
        }
    })
    val hasPendingItem = hasOpenTask || hasTimelineEvents(post.markdown, includeSnsPosts = false)
    val dueDate = post.source.date.takeIf { hasTask || hasPendingItem }
    return SnsPostPreview(previewRenderer.render(document), tasks, links, dueDate, hasPendingItem)
}

private fun Link.hasOnlyImages(): Boolean {
    var hasImage = false
    fun isImageContent(node: Node): Boolean = when (node) {
        is Image -> {
            hasImage = true
            true
        }
        is Text -> node.literal.isBlank()
        is HardLineBreak, is SoftLineBreak -> true
        else -> node.firstChild != null && generateSequence(node.firstChild) { it.next }.all(::isImageContent)
    }
    return generateSequence(firstChild) { it.next }.all(::isImageContent) && hasImage
}

private fun Link.trimSnsAutolinkPunctuation() {
    val text = firstChild as? Text ?: return
    // The autolink extension gives the generated link and its label the same source span.
    if (sourceSpans.isEmpty() || sourceSpans != text.sourceSpans) return
    val cleaned = text.literal.trimEnd { it in "。、，．；：！？）】」』〉》" }
    val punctuation = text.literal.substring(cleaned.length)
    if (punctuation.isEmpty() || !destination.endsWith(punctuation)) return
    destination = destination.removeSuffix(punctuation)
    text.literal = cleaned
    insertAfter(Text(punctuation))
}

private fun SnsPost.taskLink(marker: TaskListItemMarker): SnsTaskLink? {
    val span = marker.next?.sourceSpans?.firstOrNull() ?: return null
    val match = snsTaskMarker.matchAt(markdown, span.inputIndex) ?: return null
    val check = checkNotNull(match.groups[1])
    val checkIndex = check.range.first
    val lineEnd = markdown.indexOf('\n', checkIndex).takeIf { it >= 0 } ?: markdown.length
    val bodyStartLine = firstContentLine + if (reply == null) 0 else REPLY_HEADER_LINES
    val sourceEnd = source.lineEnds.getOrNull(bodyStartLine + span.lineIndex) ?: return null
    // Code-block extraction removes prefixes and normalizes line endings. The distance
    // from the marker to the end of its line still matches the source.
    val offset = sourceEnd - (lineEnd - checkIndex)
    val note = source.note
    if (!note.body.regionMatches(offset - 1, markdown, checkIndex - 1, lineEnd - checkIndex + 1)) {
        return null
    }

    val url = "$SnsTaskScheme:${source.linkId}/$offset"
    val label = markdown.substring(match.range.last + 1, lineEnd).trim()
    val edit = SnsTaskEdit(note.path, note.draftId, note.remoteRevision, offset, check.value.single())
    return SnsTaskLink(url, marker.isChecked, label, edit)
}

private const val CACHED_POSTS_PER_NOTE = 128

// The timeline uses one cache from its background collector.
internal class SnsPostCache {
    private class Entry(val note: DailyNoteBody, val posts: List<SnsPost>) {
        val rendered = mutableMapOf<SnsPost, SnsPostPreview>()
    }

    private var entries: Map<String, Entry> = emptyMap()

    fun posts(notes: List<DailyNoteBody>): List<SnsPost> {
        val retained = mutableMapOf<String, Entry>()
        val posts = dailyNotePosts(notes) { note ->
            val cached = entries[note.path]
            val entry = when {
                cached?.note == note -> cached
                cached?.note?.body == note.body -> {
                    val source = SnsNoteSource(note)
                    Entry(note, cached.posts.map { it.copy(source = source) })
                }
                else -> Entry(note, postsIn(note))
            }
            retained[note.path] = entry
            entry.posts
        }
        entries = retained
        return posts
    }

    fun partitionThreads(
        threads: List<SnsThread>,
        selectedDate: LocalDate,
    ): Pair<List<SnsThread>, List<SnsThread>> = threads.partition { (post, replies) ->
        post.source.date == selectedDate &&
            (render(post).hasPendingItem || replies.any { render(it).hasPendingItem })
    }

    fun render(post: SnsPost): SnsPostPreview {
        val note = post.source.note
        val rendered = entries[note.path]?.takeIf { it.note === note }?.rendered
        rendered?.get(post)?.let { return it }

        val preview = renderSnsPost(post)
        val card = preview.copy(html = buildString {
            val id = post.actionId
            append("<article data-edit-url=\"$SnsEditScheme:$id\"><header class=\"post-header\">")
            if (post.reply == null) {
                append("<a class=\"post-note\" href=\"$SnsNoteScheme:$id\">")
            }
            append("<time datetime=\"").append(post.publishedAt)
            append("\" data-epoch-second=\"").append(post.publishedAt.toEpochSecond())
            append("\"></time>")
            if (post.reply == null) append("</a>")
            preview.dueDate?.let { date ->
                append("<time class=\"post-due\" datetime=\"$date\">$date</time>")
            }
            append("</header>")
            append("<div class=\"post-body\">").append(preview.html).append("</div>")
            val writer = HtmlWriter(this)
            for (link in preview.links) {
                writer.tag("div", mapOf("class" to "post-link-slot", "data-preview-url" to link.toString()))
                writer.tag("/div")
            }
            append("<footer class=\"post-actions\">")
            if (post.reply == null) {
                append("<a class=\"post-reply\" href=\"$SnsReplyScheme:$id\" aria-label=\"返信\">")
                append(
                    """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24"
                        fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"
                        stroke-linejoin="round" aria-hidden="true" focusable="false">
                        <path d="M20 18v-2a4 4 0 0 0-4-4H4"/>
                        <path d="m9 17-5-5 5-5"/>
                    </svg>""",
                )
                append("</a>")
            }
            append(
                """<details class="post-menu">
                    <summary aria-label="投稿メニュー">
                        <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24"
                             fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"
                             stroke-linejoin="round" aria-hidden="true" focusable="false">
                            <circle cx="12" cy="12" r="1"/><circle cx="19" cy="12" r="1"/><circle cx="5" cy="12" r="1"/>
                        </svg>
                    </summary>
                    <div class="post-menu-items">
                        <a href="$SnsCopyScheme:$id">コピー</a>
                        <a href="$SnsDeleteScheme:$id">削除</a>
                    </div>
                </details></footer>""",
            )
            append("</article>\n")
        })
        if (rendered != null && rendered.size < CACHED_POSTS_PER_NOTE) {
            rendered[post] = card
        }
        return card
    }
}

internal fun dailyNotePosts(
    notes: List<DailyNoteBody>,
    postsInNote: (DailyNoteBody) -> List<SnsPost> = ::postsIn,
): List<SnsPost> =
    notes.asSequence()
        .filter { it.path.dailyNoteDate() != null }
        .flatMap { postsInNote(it).asReversed().asSequence() }
        .sortedByDescending { it.publishedAt.toInstant() }
        .toList()

internal data class SnsThread(val post: SnsPost, val replies: List<SnsPost>) {
    val latestActivityAt: OffsetDateTime = replies.lastOrNull()?.publishedAt
        ?.takeIf { it.isAfter(post.publishedAt) } ?: post.publishedAt
}

internal fun snsThreads(posts: List<SnsPost>): List<SnsThread> {
    val parentCounts = posts.asSequence().filter { it.reply == null }
        .groupingBy { it.source.note.path to it.timestamp }.eachCount()
    val repliesByParent = posts.filter { it.reply != null }
        .groupBy { it.source.note.path to checkNotNull(it.reply).to }

    return posts.mapNotNull { post ->
        val reply = post.reply
        val parentKey = post.source.note.path to (reply?.to ?: post.timestamp)
        val hasUniqueParent = parentCounts[parentKey] == 1
        if (reply != null && hasUniqueParent) return@mapNotNull null
        val replies = if (reply == null && hasUniqueParent) repliesByParent[parentKey] else null
        SnsThread(post, replies?.asReversed().orEmpty())
    }.sortedByDescending { it.latestActivityAt.toInstant() }
}

private fun parseSnsReply(match: MatchResult): SnsReply? {
    val (date, to) = match.destructured
    return try {
        OffsetDateTime.parse(to)
        SnsReply(LocalDate.parse(date), to)
    } catch (_: DateTimeParseException) {
        null
    }
}

internal data class SnsPostTime(val text: String, val dateTime: OffsetDateTime)

internal fun FencedCodeBlock.snsPostTime(): SnsPostTime? {
    if (closingFenceLength == null || literal.isBlank()) return null
    val timestamp = postFenceInfo.matchEntire(info)?.groupValues?.get(1) ?: return null
    return try {
        SnsPostTime(timestamp, OffsetDateTime.parse(timestamp))
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun parseSnsDocument(body: String): Node? =
    if ("```" in body || "~~~" in body) markdownParser.parse(body) else null

// A note's most recent post is also the latest activity across its threads, including orphan replies.
internal fun DailyNoteBody.latestSnsActivity(): Long? =
    postsIn(this).maxOfOrNull { it.publishedAt.toEpochSecond() }

private fun postsIn(note: DailyNoteBody): List<SnsPost> {
    val document = parseSnsDocument(note.body) ?: return emptyList()
    return postsIn(note, document)
}

private fun postsIn(note: DailyNoteBody, document: Node): List<SnsPost> = buildList {
    val source = SnsNoteSource(note)
    document.accept(object : AbstractVisitor() {
        override fun visit(block: FencedCodeBlock) {
            val (timestamp, publishedAt) = block.snsPostTime() ?: return
            val reply = replyHeader.find(block.literal)?.let(::parseSnsReply)
            val markdown = block.literal.removePrefix(reply?.header.orEmpty())
            if (markdown.isBlank()) return
            val opening = block.sourceSpans.firstOrNull() ?: return
            val closing = block.sourceSpans.last()
            // Keep a list marker on the opening line when the item has content after the post.
            val remainingItem = generateSequence<Node>(block) { it.parent }
                .filterIsInstance<ListItem>()
                .firstOrNull {
                    it.sourceSpans.firstOrNull()?.lineIndex == opening.lineIndex &&
                        (it.sourceSpans.lastOrNull()?.lineIndex ?: -1) > closing.lineIndex
                }
            val retainedListPrefixEnd = remainingItem?.firstChild?.sourceSpans?.firstOrNull()?.inputIndex
            add(SnsPost(
                publishedAt, timestamp, markdown, reply, source, opening.lineIndex + 1,
                opening.inputIndex, closing.inputIndex, closing.lineIndex, retainedListPrefixEnd,
            ))
        }
    })
}
