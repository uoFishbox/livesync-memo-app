package com.example.task_app

import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException

// Keep in sync with the markers editor-list.mjs inserts from the toolbar.
internal const val TaskItemMarker = "- [ ] "
internal const val ListItemMarker = "- "

internal data class NoteTask(
    val sourceText: String,
    val title: String,
    val dueAt: LocalDateTime? = null,
    val endTime: LocalTime? = null,
)

private const val ClockTime = "[0-9０-９]{2}[:：][0-9０-９]{2}"
private const val TimeSpace = """[\p{Zs}\t]"""
private val timedNoteItem =
    Regex("""^($ClockTime)(?:$TimeSpace*[-–—−－~〜～]$TimeSpace*($ClockTime))?(?=$TimeSpace|$)""")

internal data class TimedNoteItem(val title: String, val start: LocalTime, val end: LocalTime?)

internal fun parseTimedNoteItem(text: String): TimedNoteItem? {
    val match = timedNoteItem.find(text) ?: return null
    val title = text.substring(match.range.last + 1).trim()
    if (title.isEmpty()) return null
    val (startText, endText) = match.destructured
    val start = parseClockTime(startText) ?: return null
    val end = if (endText.isEmpty()) null else parseClockTime(endText) ?: return null
    if (end != null && end <= start) return null
    return TimedNoteItem(title, start, end)
}

private fun parseClockTime(text: String): LocalTime? = try {
    LocalTime.parse(Normalizer.normalize(text, Normalizer.Form.NFKC))
} catch (_: DateTimeParseException) {
    null
}

internal fun String.toNoteTask(dailyDate: LocalDate?): NoteTask {
    if (dailyDate == null) return NoteTask(this, this)
    val item = parseTimedNoteItem(this) ?: return NoteTask(this, this)
    return NoteTask(this, item.title, dailyDate.atTime(item.start), item.end)
}

internal sealed interface NoteLineLocation {
    val path: String
    fun findLine(body: String): MarkdownSourceLine?
}

internal class TaskLocation(
    override val path: String,
    val index: Int,
    val sourceText: String,
) : NoteLineLocation {
    override fun findLine(body: String) = findMarkdownTaskLine(body, index, sourceText)
}

internal data class MarkdownSourceLine(val number: Int, val text: String)

internal fun lineStartAfter(body: String, lineEnd: Int): Int =
    lineEnd + if (body[lineEnd] == '\r' && body.getOrNull(lineEnd + 1) == '\n') 2 else 1

private val uncheckedItem = Regex("""-[ \t]+\[ \][ \t]+(.+)""")

internal fun extractTaskTitles(body: String): String {
    if ("[ ]" !in body) return ""
    return uncheckedTasks(body).joinToString("\n") { it.title }
}

internal fun completeMarkdownTask(body: String, index: Int, title: String): String? {
    val task = uncheckedTaskAt(body, index, title) ?: return null
    return body.replaceRange(task.checkOffset, task.checkOffset + 1, "x")
}

internal fun findMarkdownTaskLine(body: String, index: Int, sourceText: String): MarkdownSourceLine? {
    val task = uncheckedTaskAt(body, index, sourceText) ?: return null
    val number = lineBreak.findAll(body)
        .takeWhile { it.range.first < task.line.range.first }.count() + 1
    return MarkdownSourceLine(number, task.line.value)
}

private fun uncheckedTaskAt(body: String, index: Int, sourceText: String): UncheckedTask? =
    uncheckedTasks(body).elementAtOrNull(index)?.takeIf { it.title == sourceText }

private val lineBreak = Regex("\\r\\n|[\\r\\n]")
private val nonEmptyLine = Regex("[^\\r\\n]+")
private data class UncheckedTask(val title: String, val checkOffset: Int, val line: MatchResult)

private fun uncheckedTasks(body: String): Sequence<UncheckedTask> =
    nonEmptyLine.findAll(body).mapNotNull { line ->
        val item = uncheckedItem.matchEntire(line.value.trim()) ?: return@mapNotNull null
        val checkOffset = line.range.first + line.value.indexOf("[ ]") + 1
        UncheckedTask(item.groupValues[1], checkOffset, line)
    }
