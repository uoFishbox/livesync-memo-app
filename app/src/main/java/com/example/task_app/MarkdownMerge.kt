package com.example.task_app

import com.github.difflib.DiffUtils

private data class Edit(val start: Int, val end: Int, val lines: List<String>) {
    fun overlaps(other: Edit): Boolean = when {
        start == end -> start in other.start..other.end
        other.start == other.end -> other.start in start..end
        else -> start < other.end && other.start < end
    }
}

internal fun mergeMarkdown(base: String, draft: String, remote: String): String? {
    if (draft == remote || base == remote) return draft
    if (base == draft) return remote

    val original = base.split('\n')
    val localLines = draft.split('\n')
    val remoteLines = remote.split('\n')
    // Treat unusually large diffs as manual conflicts to bound CPU and memory.
    if (maxOf(original.size, localLines.size, remoteLines.size) > 2000) return null

    fun edits(lines: List<String>) = DiffUtils.diff(original, lines).deltas.map { delta ->
        val start = delta.source.position
        Edit(start, start + delta.source.lines.size, delta.target.lines)
    }

    val local = edits(localLines)
    val incoming = edits(remoteLines)
    if (local.any { a -> incoming.any { b -> a != b && a.overlaps(b) } }) return null
    val result = original.toMutableList()
    for (edit in (local + incoming).distinct().sortedByDescending { it.start }) {
        result.subList(edit.start, edit.end).clear()
        result.addAll(edit.start, edit.lines)
    }
    return result.joinToString("\n")
}
