package com.example.task_app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AllEntriesWidgetTest {
    private val today = LocalDate.of(2026, 11, 25)

    @Test
    fun interleavesTasksAndEventsAcrossNotesInChronologicalOrder() {
        val tomorrow = today.plusDays(1)
        val taskBody = "- [ ] 10:00-11:00 買い物\n- [ ] 時刻なし"
        val eventBody = "- 08:30 朝会\n- 12:00-13:00 昼休み"
        val notes = listOf(
            WidgetNoteEntries("Daily/$tomorrow.md", "16:30 明日のタスク", null),
            WidgetNoteEntries("Daily/$today.md", extractTaskTitles(taskBody), taskBody, "draft-1", "remote-1"),
            WidgetNoteEntries("Personal/$today.md", "", eventBody),
        )

        val rows = allEntriesWidgetRows(notes, today)

        assertEquals(listOf(today, today, today, today, tomorrow), rows.map { it.date })
        assertEquals(listOf("朝会", "買い物", "昼休み", "時刻なし", "明日のタスク"), rows.map { it.entry?.title })
        assertEquals(listOf(true, false, false, false, true), rows.map { it.showDate })
        val task = requireNotNull(rows[1].entry)
        assertEquals("11:00", task.end.toString())
        assertEquals(MarkdownSourceLine(1, taskBody.lineSequence().first()), task.location.findLine(taskBody))
        val completion = requireNotNull(task.completion)
        assertEquals("draft-1", completion.list.draftId)
        assertEquals("remote-1", completion.list.remoteRevision)
        assertEquals("10:00-11:00 買い物", completion.list.items[completion.index].sourceText)
        assertEquals(1, rows[3].entry?.completion?.index)
        val event = requireNotNull(rows[2].entry)
        assertNull(event.completion)
        assertEquals("Personal/$today.md", event.location.path)
        assertEquals(MarkdownSourceLine(2, eventBody.lineSequence().last()), event.location.findLine(eventBody))
    }

    @Test
    fun keepsPastAndUndatedOpenTasksAndSkipsPastEventsAndCompletedTasks() {
        val yesterday = today.minusDays(1)
        val pastBody = "08:00 過去の予定\n- [x] 完了済み\n- [ ] 10:00 昨日のタスク"
        val notes = listOf(
            WidgetNoteEntries("Daily/$yesterday.md", extractTaskTitles(pastBody), pastBody),
            WidgetNoteEntries("Inbox.md", "日付のないタスク", null),
        )

        val rows = allEntriesWidgetRows(notes, today)

        assertEquals(listOf(yesterday, today, null), rows.map { it.date })
        assertEquals(listOf("昨日のタスク", null, "日付のないタスク"), rows.map { it.entry?.title })
        assertNull(rows[1].entry)
        val task = requireNotNull(rows[0].entry)
        assertEquals(MarkdownSourceLine(3, "- [ ] 10:00 昨日のタスク"), task.location.findLine(pastBody))
    }

    @Test
    fun elapsedTimeIncludesTimeBeforeDeviceRestart() {
        assertEquals(-285_000L, widgetLastSyncBase(lastSync = 700_000L, now = 1_000_000L, elapsed = 15_000L))
    }

    @Test
    fun futureWallClockTimestampStartsAtZeroElapsedTime() {
        assertEquals(15_000L, widgetLastSyncBase(lastSync = 1_100_000L, now = 1_000_000L, elapsed = 15_000L))
    }

    @Test
    fun showsTodayWhenThereAreNoEntries() {
        assertEquals(listOf(AllEntriesWidgetRow(today)), allEntriesWidgetRows(emptyList(), today))
    }
}
