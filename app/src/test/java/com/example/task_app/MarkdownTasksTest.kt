package com.example.task_app

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTasksTest {
    // A note created from the toolbar stays out of the task list until a title is typed.
    @Test
    fun theToolbarMarkersOfANewNoteHoldNoTitle() {
        assertEquals("", extractTaskTitles(TaskItemMarker))
        assertEquals("", extractTaskTitles(ListItemMarker))
        assertEquals(TaskItemMarker, "$ListItemMarker[ ] ")
    }

    @Test
    fun collectsUncheckedItemsInsideAndOutsideCodeBlocksInSourceOrder() {
        val body = listOf(
            "- [ ] first", "```markdown", "- [ ] example", "- [x] done", "```",
            "~~~", "  - [ ] nested", "~~~", "    - [ ] indented", "- [ ] first", "- [ ] ",
        ).joinToString("\r\n")
        assertEquals("first\nexample\nnested\nindented\nfirst", extractTaskTitles(body))
    }

    @Test
    fun completesOnlyTheSelectedDuplicateAndPreservesMarkdownFormatting() {
        val body = "- [ ] same\r\n```\r\n  -\t[ ] same  \r\n```\r\n"
        assertEquals(
            "- [ ] same\r\n```\r\n  -\t[x] same  \r\n```\r\n",
            completeMarkdownTask(body, 1, "same"),
        )
        assertEquals(null, completeMarkdownTask(body, 1, "changed"))
        assertEquals(null, completeMarkdownTask(body, 2, "same"))
    }

    @Test
    fun findsTheExactDuplicateTaskLineAcrossMixedLineEndings() {
        val body = "Title\r\n\r\n- [ ] same\n- [x] done\r  -\t[ ] same  \r\n- [ ] other"
        assertEquals(MarkdownSourceLine(5, "  -\t[ ] same  "), findMarkdownTaskLine(body, 1, "same"))
        assertEquals(MarkdownSourceLine(3, "- [ ] same"), findMarkdownTaskLine(body, 0, "same"))
        assertEquals(null, findMarkdownTaskLine(body, 2, "same"))
        assertEquals(null, findMarkdownTaskLine(body, -1, "same"))
    }

    @Test
    fun aggregatesTasksFromOrdinaryAndDailyNotes() {
        val notes = listOf(NoteSummary("folder/list.md", taskTitles = "a\nb"),
            NoteSummary("2026-02-01.md", taskTitles = "a"), NoteSummary("empty.md"))
        assertEquals(mapOf("folder/list.md" to listOf("a", "b"), "2026-02-01.md" to listOf("a")),
            notes.toVaultOverviewData().tasks.mapValues { (_, tasks) -> tasks.items.map { it.title } })
    }

    @Test
    fun assignsTheDailyNoteDateAndTimeToTimedItemsAndKeepsTheSourceTextForCompletion() {
        val path = "Daily/2024-02-29.md"
        val body = "- [ ] 00:00 start\r\n  - [ ] 23:59 finish  \r\n- [ ] untimed"
        val tasks = listOf(NoteSummary(path, taskTitles = extractTaskTitles(body)))
            .toVaultOverviewData().tasks.getValue(path).items

        assertEquals(
            listOf(
                NoteTask("00:00 start", "start", java.time.LocalDateTime.of(2024, 2, 29, 0, 0)),
                NoteTask("23:59 finish", "finish", java.time.LocalDateTime.of(2024, 2, 29, 23, 59)),
                NoteTask("untimed", "untimed"),
            ),
            tasks,
        )
        assertEquals(
            "- [ ] 00:00 start\r\n  - [x] 23:59 finish  \r\n- [ ] untimed",
            completeMarkdownTask(body, 1, tasks[1].sourceText),
        )
    }

    @Test
    fun treatsMalformedTimesAndItemsOutsideDailyNotesAsOrdinaryTasks() {
        val invalid = listOf("24:00 late", "09:60 invalid", "9:05 short", "09:05", "meet at 09:05")
        val notes = listOf(
            NoteSummary("Daily/2024-02-29.md", taskTitles = invalid.joinToString("\n")),
            NoteSummary("Daily/2023-02-29.md", taskTitles = "09:05 meet"),
            NoteSummary("list.md", taskTitles = "09:05 meet"),
        )

        val tasks = notes.toVaultOverviewData().tasks
        assertEquals(invalid.map { NoteTask(it, it) }, tasks.getValue("Daily/2024-02-29.md").items)
        for (path in listOf("Daily/2023-02-29.md", "list.md")) {
            assertEquals(listOf(NoteTask("09:05 meet", "09:05 meet")), tasks.getValue(path).items)
        }
    }
}
