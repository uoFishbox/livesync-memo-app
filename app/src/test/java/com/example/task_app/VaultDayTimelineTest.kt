package com.example.task_app

import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultDayTimelineTest {
    private val date = LocalDate.of(2026, 11, 25)
    private val path = "Daily/$date.md"

    @Test
    fun readsTasksAndEventsFromTheSameDailyNote() {
        val body = listOf(
            "- [ ] 08:00 洗濯する",
            "08:45 電車出発",
            "09:00-10:30 講義",
            "- [ ] 11:00-12:00 講義内容を復習する",
            "- [x] 12:00 完了済み",
            "- [ ] メールを返信する",
        ).joinToString("\r\n")
        val entries = DailyNoteBody(path, body, draftId = "draft", remoteRevision = "rev")
            .toDayTimelineEntries(date)
        val byTitle = entries.associateBy { it.title }

        assertEquals(5, entries.size)
        assertEquals(LocalTime.of(8, 0), byTitle.getValue("洗濯する").start)
        assertEquals(LocalTime.of(8, 45), byTitle.getValue("電車出発").start)
        assertNull(byTitle.getValue("電車出発").completion)
        assertEquals(LocalTime.of(9, 0), byTitle.getValue("講義").start)
        assertEquals(LocalTime.of(10, 30), byTitle.getValue("講義").end)
        assertNull(byTitle.getValue("メールを返信する").start)

        val intervalTask = byTitle.getValue("講義内容を復習する")
        assertEquals(LocalTime.of(11, 0), intervalTask.start)
        assertEquals(LocalTime.NOON, intervalTask.end)
        val task = checkNotNull(intervalTask.completion)
        assertEquals("draft", task.list.draftId)
        assertEquals("rev", task.list.remoteRevision)
        assertEquals(1, task.index)
        assertEquals(
            body.replace("- [ ] 11:00", "- [x] 11:00"),
            completeMarkdownTask(body, task.index, task.list.items[task.index].sourceText),
        )
    }

    @Test
    fun calendarMarksTaskAndEventDatesIndependently() {
        val eventOnly = date.minusDays(1)
        val taskOnly = date.minusDays(2)
        val empty = date.minusDays(3)
        val notes = listOf(
            NoteSummary(path, taskTitles = "08:00 洗濯する"),
            NoteSummary("Other/$date.md", hasEvents = hasTimelineEvents("09:00 講義")),
            NoteSummary("Daily/$eventOnly.md", hasEvents = hasTimelineEvents("- ０９：００ 会議")),
            NoteSummary(
                "Daily/$taskOnly.md",
                taskTitles = "08:00 準備",
                hasEvents = hasTimelineEvents("- [ ] 08:00 準備"),
            ),
            NoteSummary("Daily/$empty.md", hasEvents = hasTimelineEvents("```text\n09:00 code\n```")),
        )

        val overview = notes.toVaultOverviewData()
        assertEquals(setOf(date, taskOnly), overview.taskDates)
        assertEquals(setOf(date, eventOnly), overview.eventDates)
    }

    @Test
    fun anEventRevealsItsOwnSourceLineAndRejectsAChangedLine() {
        val body = "09:00 会議\r\n\r\n09:00 会議  \n"
        val events = DailyNoteBody(path, body).toDayTimelineEntries(date)
        assertEquals(MarkdownSourceLine(1, "09:00 会議"), events[0].location.findLine(body))
        assertEquals(MarkdownSourceLine(3, "09:00 会議  "), events[1].location.findLine(body))
        assertNull(events[1].location.findLine(body.replace("会議  ", "外出")))
    }

    @Test
    fun readsTheEditorsListItemsAndJapaneseTimeNotation() {
        val body = "- 08:45 電車出発\r\n  - ０９：００ ～ １０：３０　講義Ａ\r\n- [x] 12:00 完了済み"
        val events = DailyNoteBody(path, body).toDayTimelineEntries(date)

        assertEquals(listOf("電車出発", "講義Ａ"), events.map { it.title })
        assertEquals(LocalTime.of(8, 45), events[0].start)
        assertEquals(LocalTime.of(9, 0), events[1].start)
        assertEquals(LocalTime.of(10, 30), events[1].end)
        assertEquals(MarkdownSourceLine(2, "  - ０９：００ ～ １０：３０　講義Ａ"), events[1].location.findLine(body))
        assertNull(events[1].completion)
    }

    @Test
    fun readsEventsFromASavedSnsPostAndKeepsTheirNoteLineNumbers() {
        val post = listOf(
            "- 08:45 電車出発",
            "```text",
            "09:00 投稿内のコード例",
            "```",
            "",
            "13:00 – 14:30 ゼミ",
            "- [ ] 15:00 返信",
        ).joinToString("\n")
        val timestamp = OffsetDateTime.parse("2026-11-25T07:30:00+09:00")
        val body = checkNotNull(appendSnsPost("07:00 朝食\r\n", post, timestamp))
        val entries = DailyNoteBody(path, body).toDayTimelineEntries(date)
        val events = entries.filter { it.completion == null }

        assertEquals(listOf("朝食", "電車出発", "ゼミ"), events.map { it.title })
        assertEquals(LocalTime.of(14, 30), events.last().end)
        val sourceLine = body.lines().indexOf("13:00 – 14:30 ゼミ") + 1
        assertEquals(MarkdownSourceLine(sourceLine, "13:00 – 14:30 ゼミ"), events.last().location.findLine(body))
        assertEquals(listOf("返信"), entries.filter { it.completion != null }.map { it.title })
    }

    @Test
    fun keepsOriginalLinesForQuotedPostsAndMixedLineEndings() {
        val body = "07:00 朝食\r\n\r> ~~~wr 2026-11-25T07:30:00+09:00\n" +
            "> - 08:45 電車出発  \r\n> ~~~\r12:00 昼食"
        val events = DailyNoteBody(path, body).toTimelineEvents()

        assertEquals(listOf("朝食", "電車出発", "昼食"), events.map { it.title })
        assertEquals(
            listOf(
                MarkdownSourceLine(1, "07:00 朝食"),
                MarkdownSourceLine(4, "> - 08:45 電車出発  "),
                MarkdownSourceLine(6, "12:00 昼食"),
            ),
            events.map { it.location.findLine(body) },
        )
    }

    @Test
    fun ignoresLiteralBlocksAndInvalidEvents() {
        val body = listOf(
            "09:00-08:00 reversed", "09:00-09:00 zero", "09:00-25:00 invalid",
            "24:00 invalid", "9:00 short", "09:00   ", "09:00 - 10:30", "normal 09:00 text",
            "```markdown", "10:00 code", "```",
            "<!--", "11:00 comment", "-->",
            "12:00 real event",
        ).joinToString("\n")
        val entries = DailyNoteBody(path, body).toDayTimelineEntries(date)
        assertEquals(listOf("real event"), entries.map { it.title })
    }

    @Test
    fun displayedHoursCoverBothEndsOfIntervalsIncludingLateEvents() {
        val body = "08:45 電車出発\n09:00-23:59 作業"
        val entries = DailyNoteBody(path, body).toDayTimelineEntries(date)

        assertEquals(8..24, timelineHours(entries))
        val eight = timelineTimePosition(LocalTime.of(8, 0), 60.dp, firstHour = 8)
        val eightFortyFive = timelineTimePosition(LocalTime.of(8, 45), 60.dp, firstHour = 8)
        assertEquals(45f, (eightFortyFive - eight).value, 0.001f)
    }

    @Test
    fun halfHourIsCenteredBetweenAdjacentHourTicks() {
        val nine = timelineTimePosition(LocalTime.of(9, 0), 26.dp).value
        val halfPastNine = timelineTimePosition(LocalTime.of(9, 30), 26.dp).value
        val ten = timelineTimePosition(LocalTime.of(10, 0), 26.dp).value

        assertEquals(26f, ten - nine, 0.001f)
        assertEquals((nine + ten) / 2, halfPastNine, 0.001f)
    }

    @Test
    fun adjacentMinutesUseTheSameSpacingAcrossAnHourBoundary() {
        val before = timelineTimePosition(LocalTime.of(9, 59), 26.dp).value
        val at = timelineTimePosition(LocalTime.of(10, 0), 26.dp).value
        val after = timelineTimePosition(LocalTime.of(10, 1), 26.dp).value

        assertEquals(26f / 60, at - before, 0.001f)
        assertEquals(at - before, after - at, 0.001f)
    }

    @Test
    fun timePositionsScaleFromTheMidnightTick() {
        val midnight = LocalTime.MIDNIGHT
        val time = LocalTime.of(9, 30)
        val normal = timelineTimePosition(time, 26.dp) - timelineTimePosition(midnight, 26.dp)
        val zoomed = timelineTimePosition(time, 52.dp) - timelineTimePosition(midnight, 52.dp)

        assertEquals(normal.value * 2f, zoomed.value, 0.001f)
    }

    @Test
    fun pinchKeepsTheTimeUnderItsCenter() {
        val offset = timelineZoomScrollOffset(100f, 50f, 13f, 2f, 500f)

        assertEquals(237f, offset, 0.001f)
        assertEquals(100f, timelineZoomScrollOffset(offset, 50f, 13f, 0.5f, 500f), 0.001f)
    }

    @Test
    fun pinchKeepsItsAnchorWhenUntimedTasksAreVisibleAboveTheGrid() {
        val offset = timelineZoomScrollOffset(-80f, 120f, 24f, 2f, 100f, minScroll = -80f)

        assertEquals(-64f, offset, 0.001f)
        assertEquals(-80f, timelineZoomScrollOffset(offset, 120f, 24f, 0.5f, 100f, minScroll = -80f), 0.001f)
    }

    @Test
    fun pinchClampsTheScrollOffsetAtBothEnds() {
        assertEquals(0f, timelineZoomScrollOffset(0f, 50f, 13f, 0.5f, 100f), 0.001f)
        assertEquals(100f, timelineZoomScrollOffset(90f, 50f, 13f, 2f, 100f), 0.001f)
    }
}
