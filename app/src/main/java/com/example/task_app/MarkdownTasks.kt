package com.example.task_app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

// Keep in sync with the markers editor-list.mjs inserts from the toolbar.
internal const val TaskItemMarker = "- [ ] "
internal const val ListItemMarker = "- "

internal data class NoteTask(
    val sourceText: String,
    val title: String,
    val dueAt: LocalDateTime? = null,
)

private val timedTask = Regex("""((?:[01][0-9]|2[0-3]):[0-5][0-9])[ \t]+(.+)""")

internal fun String.toNoteTask(dailyDate: LocalDate?): NoteTask {
    val match = dailyDate?.let { timedTask.matchEntire(this) } ?: return NoteTask(this, this)
    val (time, title) = match.destructured
    return NoteTask(this, title, dailyDate.atTime(LocalTime.parse(time)))
}

internal class TaskLocation(val path: String, val index: Int, val sourceText: String)

internal data class MarkdownTaskLine(val number: Int, val text: String)

private val uncheckedItem = Regex("""-[ \t]+\[ \][ \t]+(.+)""")

internal fun extractTaskTitles(body: String): String {
    if ("[ ]" !in body) return ""
    return uncheckedTasks(body).joinToString("\n") { it.title }
}

internal fun completeMarkdownTask(body: String, index: Int, title: String): String? {
    val task = uncheckedTaskAt(body, index, title) ?: return null
    return body.replaceRange(task.checkOffset, task.checkOffset + 1, "x")
}

internal fun findMarkdownTaskLine(body: String, index: Int, sourceText: String): MarkdownTaskLine? {
    val task = uncheckedTaskAt(body, index, sourceText) ?: return null
    val number = lineBreak.findAll(body)
        .takeWhile { it.range.first < task.line.range.first }.count() + 1
    return MarkdownTaskLine(number, task.line.value)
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
