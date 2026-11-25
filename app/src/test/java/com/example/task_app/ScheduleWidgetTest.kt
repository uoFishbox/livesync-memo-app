package com.example.task_app

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleWidgetTest {
    private val today = LocalDate.of(2026, 11, 25)

    @Test
    fun keepsTodayAndShowsUpcomingEventsInChronologicalOrder() {
        val yesterday = today.minusDays(1)
        val tomorrow = today.plusDays(1)
        val nextMonth = today.plusWeeks(1)
        val notes = listOf(
            DailyNoteBody("Daily/$nextMonth.md", "16:30-17:30 予定3"),
            DailyNoteBody("Personal/$tomorrow.md", "- 12:00-13:00 予定2"),
            DailyNoteBody("Daily/$today.md", "- [ ] 09:00 タスク"),
            DailyNoteBody("Daily/$tomorrow.md", "08:30 予定1"),
            DailyNoteBody("Daily/$yesterday.md", "10:00 過去の予定"),
            DailyNoteBody("Daily/${today.plusDays(2)}.md", "予定時刻のないメモ"),
        )

        val rows = scheduleWidgetRows(notes, today)

        assertEquals(listOf(today, tomorrow, tomorrow, nextMonth), rows.map { it.date })
        assertEquals(listOf(null, "予定1", "予定2", "予定3"), rows.map { it.event?.title })
        assertEquals(listOf(true, true, false, true), rows.map { it.showDate })
        assertNull(rows.first().event)
        assertEquals("Personal/$tomorrow.md", rows[2].event?.location?.path)
    }
}
