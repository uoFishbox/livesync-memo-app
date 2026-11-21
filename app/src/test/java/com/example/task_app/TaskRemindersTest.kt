package com.example.task_app

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskRemindersTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val path = "Daily/2026-11-23.md"

    private fun tasks(body: String) =
        listOf(NoteSummary(path, taskTitles = extractTaskTitles(body))).toVaultOverviewData().tasks

    @Test
    fun schedulesThirtyMinutesBeforeTheTaskAcrossMidnight() {
        val plan = planTaskReminders(
            tasks("- [ ] 00:10 midnight task\n- [ ] 08:00 later task\n- [ ] no time"),
            Instant.parse("2026-11-22T14:00:00Z"),
            tokyo,
            scheduledAt = null,
        )

        assertEquals(Instant.parse("2026-11-22T14:40:00Z"), plan.next)
        assertEquals(emptyList<TaskReminder>(), plan.ready)
    }

    @Test
    fun deliversTasksFromTheLatestSavedNoteAndSchedulesTheNextAlarm() {
        val trigger = Instant.parse("2026-11-22T14:40:00Z")
        val plan = planTaskReminders(
            tasks("- [x] 00:10 completed\n- [ ] 00:10 first\n- [ ] 00:10 second\n- [ ] 00:45 moved"),
            trigger,
            tokyo,
            scheduledAt = trigger,
        )

        assertEquals(listOf("first", "second"), plan.ready.map { it.title })
        assertEquals(Instant.parse("2026-11-22T15:15:00Z"), plan.next)
    }

    @Test
    fun skipsMissedRemindersForNewAndAlreadyDueTasks() {
        val trigger = Instant.parse("2026-11-22T14:40:00Z")
        val reminders = tasks("- [ ] 00:10 midnight task")
        val new = planTaskReminders(reminders, trigger.plusSeconds(60), tokyo, scheduledAt = null)
        val expired = planTaskReminders(reminders, trigger.plusSeconds(1800), tokyo, scheduledAt = trigger)

        assertEquals(TaskReminderPlan(null, emptyList()), new)
        assertEquals(TaskReminderPlan(null, emptyList()), expired)
    }
}
