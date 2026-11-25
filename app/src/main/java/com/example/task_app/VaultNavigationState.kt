package com.example.task_app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import java.time.LocalDate

internal typealias SaveBeforeNavigation = (onSaved: () -> Unit, onFailure: () -> Unit) -> Unit

internal data class VaultSelection(
    val editorDate: LocalDate,
    val timelineDate: LocalDate? = null,
    val notePath: String? = null,
    val calendarMode: VaultCalendarMode = VaultCalendarMode.Compact,
    val snsVisible: Boolean = true,
    val returnToSns: Boolean = false,
    val snsJumpDate: LocalDate? = null,
) {
    val calendarDate: LocalDate get() = timelineDate ?: editorDate
}

internal class VaultNavigationState(initialSelection: VaultSelection) {
    var selection by mutableStateOf(initialSelection)
        private set
    var calendarJumpRequest by mutableIntStateOf(0)
        private set
    var editorReset by mutableIntStateOf(0)
        private set
    var taskToReveal by mutableStateOf<NoteLineLocation?>(null)
        private set
    var openingTimeline by mutableStateOf(false)
        private set
    private var afterDiscard by mutableStateOf<(() -> Unit)?>(null)
    val needsDiscardConfirmation: Boolean get() = afterDiscard != null

    fun leaveNote(save: SaveBeforeNavigation, action: () -> Unit) {
        save(action) { afterDiscard = action }
    }

    fun dismissDiscard() {
        afterDiscard = null
    }

    fun confirmDiscard(discard: () -> Unit) {
        val action = afterDiscard ?: return
        afterDiscard = null
        discard()
        editorReset++
        action()
    }

    fun selectDate(
        date: LocalDate,
        currentNoteInDay: Boolean,
        save: SaveBeforeNavigation,
        recenterCalendar: Boolean = false,
    ) {
        // Keep the editor and SNS on their current day until the timeline closes.
        if (selection.calendarMode == VaultCalendarMode.Timeline) {
            selection = selection.copy(timelineDate = date)
            if (recenterCalendar) calendarJumpRequest++
            return
        }

        val changesSelection = date != selection.editorDate || !currentNoteInDay
        val navigate = {
            applySelectedDate(date, changesSelection)
            if (recenterCalendar) calendarJumpRequest++
        }
        if (changesSelection && !selection.snsVisible) leaveNote(save, navigate) else navigate()
    }

    private fun applySelectedDate(date: LocalDate, changesSelection: Boolean) {
        if (changesSelection) selection = selection.copy(editorDate = date, notePath = null)
        if (selection.snsVisible) selection = selection.copy(snsJumpDate = date)
    }

    private fun applyTimelineSelection(currentNoteInDay: Boolean) {
        val date = selection.timelineDate ?: return
        applySelectedDate(date, date != selection.editorDate || !currentNoteInDay)
        selection = selection.copy(timelineDate = null)
    }

    fun changeCalendarMode(
        mode: VaultCalendarMode,
        busy: Boolean,
        currentNoteInDay: Boolean,
        save: SaveBeforeNavigation,
        hideKeyboard: () -> Unit,
    ) {
        if (busy || openingTimeline || mode == selection.calendarMode) return
        if (mode != VaultCalendarMode.Timeline) {
            applyTimelineSelection(currentNoteInDay)
            selection = selection.copy(calendarMode = mode)
            return
        }

        val open = {
            hideKeyboard()
            selection = selection.copy(calendarMode = VaultCalendarMode.Timeline)
        }
        openingTimeline = true
        save(
            {
                openingTimeline = false
                open()
            },
            {
                openingTimeline = false
                afterDiscard = open
            },
        )
    }

    fun setSnsVisible(
        visible: Boolean,
        currentNoteInDay: Boolean,
        save: SaveBeforeNavigation,
        hideKeyboard: () -> Unit,
    ) {
        if (visible) {
            leaveNote(save) {
                hideKeyboard()
                selection = selection.copy(snsVisible = true, returnToSns = false)
                applyTimelineSelection(currentNoteInDay)
            }
        } else {
            selection = selection.copy(snsVisible = false, snsJumpDate = null)
        }
    }

    fun handleBack(
        busy: Boolean,
        currentNoteInDay: Boolean,
        save: SaveBeforeNavigation,
        hideKeyboard: () -> Unit,
        exit: () -> Unit,
    ) {
        when {
            selection.calendarMode == VaultCalendarMode.Timeline ->
                changeCalendarMode(VaultCalendarMode.Month, busy, currentNoteInDay, save, hideKeyboard)
            selection.snsVisible -> setSnsVisible(false, currentNoteInDay, save, hideKeyboard)
            selection.returnToSns -> setSnsVisible(true, currentNoteInDay, save, hideKeyboard)
            else -> leaveNote(save, exit)
        }
    }

    fun selectNote(path: String, currentPath: String?, save: SaveBeforeNavigation) {
        if (path != currentPath) leaveNote(save) { selection = selection.copy(notePath = path) }
    }

    fun openSnsNote(path: String, save: SaveBeforeNavigation) = leaveNote(save) {
        openNote(path, returnToSns = true)
        taskToReveal = null
    }

    fun openNoteLine(line: NoteLineLocation, save: SaveBeforeNavigation, onOpened: () -> Unit) = leaveNote(save) {
        openNote(line.path, returnToSns = false)
        taskToReveal = line
        onOpened()
    }

    private fun openNote(path: String, returnToSns: Boolean) {
        selection = selection.copy(
            editorDate = path.dailyNoteDate() ?: selection.calendarDate,
            timelineDate = null,
            notePath = path,
            calendarMode = if (selection.calendarMode == VaultCalendarMode.Timeline) {
                VaultCalendarMode.Month
            } else {
                selection.calendarMode
            },
            snsVisible = false,
            returnToSns = returnToSns,
            snsJumpDate = null,
        )
    }

    fun clearTaskRevealForOtherNote(path: String?) {
        if (taskToReveal?.path != path) taskToReveal = null
    }

    fun acknowledgeSnsJump(date: LocalDate) {
        if (selection.snsJumpDate == date) selection = selection.copy(snsJumpDate = null)
    }
}

internal val VaultNavigationSaver = listSaver<VaultNavigationState, Any?>(
    save = {
        val selection = it.selection
        listOf(
            selection.editorDate.toEpochDay(),
            selection.timelineDate?.toEpochDay(),
            selection.notePath,
            selection.calendarMode.name,
            selection.snsVisible,
            selection.returnToSns,
            selection.snsJumpDate?.toEpochDay(),
        )
    },
    restore = {
        VaultNavigationState(
            VaultSelection(
                editorDate = LocalDate.ofEpochDay(it[0] as Long),
                timelineDate = (it[1] as Long?)?.let(LocalDate::ofEpochDay),
                notePath = it[2] as String?,
                calendarMode = VaultCalendarMode.valueOf(it[3] as String),
                snsVisible = it[4] as Boolean,
                returnToSns = it[5] as Boolean,
                snsJumpDate = (it[6] as Long?)?.let(LocalDate::ofEpochDay),
            ),
        )
    },
)
