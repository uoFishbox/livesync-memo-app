package com.example.task_app

import java.time.LocalDate
import java.time.LocalTime
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HtmlBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node

internal data class DayTimelineEntry(
    val location: NoteLineLocation,
    val title: String,
    val start: LocalTime?,
    val end: LocalTime? = null,
    val completion: TimelineTaskCompletion? = null,
) {
    val key: String get() = when (location) {
        is TaskLocation -> "${location.path}:task:${location.index}"
        is EventLocation -> "${location.path}:event:${location.line.number}"
    }
}

internal data class TimelineTaskCompletion(val list: NoteTaskList, val index: Int)

internal class EventLocation(override val path: String, val line: MarkdownSourceLine) : NoteLineLocation {
    override fun findLine(body: String): MarkdownSourceLine? =
        line.takeIf { (number, text) -> body.lineSequence().elementAtOrNull(number - 1) == text }
}

internal fun DailyNoteBody.toDayTimelineEntries(date: LocalDate): List<DayTimelineEntry> {
    val titles = extractTaskTitles(body)
    val tasks = NoteTaskList(
        if (titles.isEmpty()) emptyList() else titles.lineSequence().map { it.toNoteTask(date) }.toList(),
        draftId,
        remoteRevision,
    )
    return tasks.items.mapIndexed { index, task ->
        DayTimelineEntry(
            location = TaskLocation(path, index, task.sourceText),
            title = task.title,
            start = task.dueAt?.toLocalTime(),
            end = task.endTime,
            completion = TimelineTaskCompletion(tasks, index),
        )
    } + toTimelineEvents()
}

internal fun hasTimelineEvents(body: String, includeSnsPosts: Boolean = true): Boolean =
    timedEventLines(body, includeSnsPosts).isNotEmpty()

private val eventListMarker = Regex("""^[-+*][ \t]+""")

internal fun DailyNoteBody.toTimelineEvents(): List<DayTimelineEntry> {
    val events = timedEventLines(body, includeSnsPosts = true)
    if (events.isEmpty()) return emptyList()

    val lineBreaks = charArrayOf('\r', '\n')
    var lineIndex = 0
    var lineStart = 0
    var lineEnd = body.indexOfAny(lineBreaks)
    return events.entries.sortedBy { it.key }.map { (index, item) ->
        while (lineIndex < index) {
            lineStart = lineStartAfter(body, lineEnd)
            lineEnd = body.indexOfAny(lineBreaks, lineStart)
            lineIndex++
        }
        val text = body.substring(lineStart, if (lineEnd < 0) body.length else lineEnd)
        DayTimelineEntry(
            location = EventLocation(path, MarkdownSourceLine(index + 1, text)),
            title = item.title,
            start = item.start,
            end = item.end,
        )
    }
}

private fun timedEventLines(markdown: String, includeSnsPosts: Boolean): Map<Int, TimedNoteItem> {
    val events = mutableMapOf<Int, TimedNoteItem>()
    markdown.lineSequence().forEachIndexed { index, line ->
        val text = eventListMarker.replaceFirst(line.trimStart(), "")
        parseTimedNoteItem(text)?.let { events[index] = it }
    }
    if (events.isEmpty() && (!includeSnsPosts || "wr" !in markdown)) return events

    markdownParser.parse(markdown).accept(
        object : AbstractVisitor() {
            override fun visit(block: FencedCodeBlock) {
                exclude(block)
                if (!includeSnsPosts || block.snsPostTime() == null) return
                val start = (block.sourceSpans.firstOrNull()?.lineIndex ?: return) + 1
                // A post is Markdown stored in a fence. Its own code blocks still contain literal text.
                for ((index, item) in timedEventLines(block.literal, includeSnsPosts = false)) {
                    events[start + index] = item
                }
            }

            override fun visit(block: IndentedCodeBlock) = exclude(block)
            override fun visit(block: HtmlBlock) = exclude(block)

            private fun exclude(block: Node) {
                block.sourceSpans.forEach { events.remove(it.lineIndex) }
            }
        },
    )
    return events
}
