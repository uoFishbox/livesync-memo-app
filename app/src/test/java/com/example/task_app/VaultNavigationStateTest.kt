package com.example.task_app

import androidx.compose.runtime.saveable.SaverScope
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultNavigationStateTest {
    private val today = LocalDate.of(2026, 11, 24)
    private val tomorrow = today.plusDays(1)
    private val notePath = "2026-11-24.md"

    @Test
    fun changingDateFromEditorWaitsForSave() {
        val navigation = editorNavigation()
        val save = PendingSave()

        navigation.selectDate(tomorrow, currentNoteInDay = true, save::request)
        assertEquals(today, navigation.selection.editorDate)
        assertEquals(notePath, navigation.selection.notePath)

        save.succeed()
        assertEquals(tomorrow, navigation.selection.editorDate)
        assertNull(navigation.selection.notePath)
    }

    @Test
    fun failedSaveKeepsSelectionUntilDiscardIsConfirmed() {
        val navigation = editorNavigation()
        val save = PendingSave()

        navigation.selectDate(tomorrow, currentNoteInDay = true, save::request, recenterCalendar = true)
        save.fail()
        assertTrue(navigation.needsDiscardConfirmation)
        assertEquals(today, navigation.selection.editorDate)
        assertEquals(notePath, navigation.selection.notePath)
        assertEquals(0, navigation.editorReset)
        assertEquals(0, navigation.calendarJumpRequest)

        navigation.confirmDiscard { assertEquals(notePath, navigation.selection.notePath) }
        assertFalse(navigation.needsDiscardConfirmation)
        assertEquals(tomorrow, navigation.selection.editorDate)
        assertNull(navigation.selection.notePath)
        assertEquals(1, navigation.editorReset)
        assertEquals(1, navigation.calendarJumpRequest)
    }

    @Test
    fun cancellingDiscardKeepsCurrentNote() {
        val navigation = editorNavigation()
        val save = PendingSave()

        navigation.selectNote("alternate.md", notePath, save::request)
        save.fail()
        navigation.dismissDiscard()
        navigation.confirmDiscard { error("Discard was dismissed") }

        assertFalse(navigation.needsDiscardConfirmation)
        assertEquals(notePath, navigation.selection.notePath)
        assertEquals(0, navigation.editorReset)
    }

    @Test
    fun closingTimelineAppliesItsDateAndRequestsSnsJump() {
        val navigation = VaultNavigationState(VaultSelection(editorDate = today))
        val save = PendingSave()
        navigation.changeCalendarMode(VaultCalendarMode.Timeline, false, true, save::request) {}
        assertTrue(navigation.openingTimeline)
        assertEquals(VaultCalendarMode.Compact, navigation.selection.calendarMode)

        save.succeed()
        assertFalse(navigation.openingTimeline)
        navigation.selectDate(tomorrow, currentNoteInDay = true, noSaveExpected)
        assertEquals(tomorrow, navigation.selection.calendarDate)
        assertEquals(today, navigation.selection.editorDate)
        assertNull(navigation.selection.snsJumpDate)

        navigation.handleBack(false, true, noSaveExpected, {}, { error("Should stay in Vault") })
        assertEquals(VaultCalendarMode.Month, navigation.selection.calendarMode)
        assertEquals(tomorrow, navigation.selection.editorDate)
        assertNull(navigation.selection.timelineDate)
        assertEquals(tomorrow, navigation.selection.snsJumpDate)
    }

    @Test
    fun backFromSnsNoteReturnsToSnsAfterSaving() {
        val navigation = VaultNavigationState(VaultSelection(editorDate = today))
        val save = PendingSave()
        navigation.openSnsNote(notePath, save::request)
        save.succeed()
        assertFalse(navigation.selection.snsVisible)
        assertTrue(navigation.selection.returnToSns)

        navigation.handleBack(false, true, save::request, {}, { error("Should return to SNS") })
        assertFalse(navigation.selection.snsVisible)

        save.succeed()
        assertTrue(navigation.selection.snsVisible)
        assertFalse(navigation.selection.returnToSns)
    }

    @Test
    fun saverRestoresSelectionAndDropsPendingDiscard() {
        val selection = VaultSelection(
            editorDate = today,
            timelineDate = tomorrow,
            notePath = notePath,
            calendarMode = VaultCalendarMode.Timeline,
            snsVisible = false,
            returnToSns = true,
            snsJumpDate = today,
        )
        val navigation = VaultNavigationState(selection)
        val save = PendingSave()
        navigation.selectNote("alternate.md", notePath, save::request)
        save.fail()

        val scope = SaverScope { true }
        val saved = with(VaultNavigationSaver) { checkNotNull(scope.save(navigation)) }
        val restored = checkNotNull(VaultNavigationSaver.restore(saved))

        assertEquals(selection, restored.selection)
        assertFalse(restored.needsDiscardConfirmation)
    }

    private fun editorNavigation() = VaultNavigationState(
        VaultSelection(editorDate = today, notePath = notePath, snsVisible = false),
    )

    private val noSaveExpected: SaveBeforeNavigation = { _, _ -> error("Unexpected save request") }

    private class PendingSave {
        private lateinit var onSaved: () -> Unit
        private lateinit var onFailure: () -> Unit

        fun request(onSaved: () -> Unit, onFailure: () -> Unit) {
            this.onSaved = onSaved
            this.onFailure = onFailure
        }

        fun succeed() = onSaved()

        fun fail() = onFailure()
    }
}
