package com.example.task_app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SnsComposerDialog(
    composer: SnsComposerState,
    busy: Boolean,
    taskDates: Set<LocalDate>,
    eventDates: Set<LocalDate>,
    onDateSelected: (LocalDate) -> Unit,
    onBodyChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (EditorInput) -> Unit,
) {
    var dismissing by remember { mutableStateOf(false) }
    var calendarMode by rememberSaveable { mutableStateOf(VaultCalendarMode.Compact) }
    var calendarJumpRequest by remember { mutableIntStateOf(0) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden) {
                dismissing = true
                false // The shared exit animation takes over from the released position.
            } else {
                true
            }
        },
    )
    val exitProgress = remember { Animatable(0f) }
    val scrim = BottomSheetDefaults.ScrimColor
    var exitStart by remember { mutableFloatStateOf(0f) }
    var exitDistance by remember { mutableIntStateOf(0) }
    // Changing the destination keeps the same editor session, including its cursor and undo history.
    val document = remember { EditorDocument(composer.path, reset = 0) }
    val editorInput = remember(document) { EditorInput() }
    val editorFocus = remember(document) { EditorFocus(atStartup = !composer.finished) }
    val canEdit = !busy && !dismissing && !composer.finished
    val submitLabel = when {
        composer.addingSchedule || composer.editing != null -> if (busy) R.string.vault_saving else R.string.vault_save
        composer.replyingTo != null -> if (busy) R.string.vault_sns_replying else R.string.vault_sns_reply
        else -> if (busy) R.string.vault_sns_publishing else R.string.vault_sns_publish
    }
    val placeholder = when {
        composer.addingSchedule -> R.string.vault_schedule_entry_placeholder
        composer.replyingTo != null -> R.string.vault_sns_reply_placeholder
        else -> R.string.vault_sns_post_placeholder
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.graphicsLayer {
            if (exitDistance > 0) {
                val exitPosition = exitStart + (exitDistance - exitStart) * exitProgress.value
                translationY = exitPosition - sheetState.requireOffset()
            }
        },
        scrimColor = scrim.copy(alpha = scrim.alpha * (1f - exitProgress.value)),
        sheetGesturesEnabled = canEdit && composer.body.isBlank(),
        dragHandle = null,
        shape = RectangleShape,
        containerColor = MaterialTheme.colorScheme.surface,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = canEdit,
            shouldDismissOnClickOutside = false,
        ),
    ) {
        val keyboard = LocalSoftwareKeyboardController.current

        val view = LocalView.current
        LaunchedEffect(document, dismissing, composer.finished) {
            if (dismissing || composer.finished) {
                // IME resizing must not change the slide distance mid-animation.
                exitStart = sheetState.requireOffset()
                exitDistance = view.rootView.height
                editorFocus.cancel()
                editorInput.clearFocus()
                keyboard?.hide()
                exitProgress.animateTo(1f, tween(220, easing = FastOutLinearInEasing))
                onDismiss()
            }
        }

        Column(
            Modifier.fillMaxSize().padding(top = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { dismissing = true },
                    enabled = canEdit,
                ) {
                    Text(stringResource(R.string.vault_cancel))
                }
                Button(
                    onClick = { onSubmit(editorInput) },
                    enabled = canEdit && !editorInput.uploadingImage &&
                        editorInput.readyDocument == document && composer.body.isNotBlank(),
                ) {
                    Text(stringResource(submitLabel))
                }
            }

            val today = LocalDate.now()
            val daysFromToday = ChronoUnit.DAYS.between(today, composer.date)
            val relativeDate = when {
                daysFromToday == -2L -> stringResource(R.string.vault_sns_destination_day_before_yesterday)
                daysFromToday == -1L -> stringResource(R.string.vault_sns_destination_yesterday)
                daysFromToday == 0L -> stringResource(R.string.vault_calendar_today)
                daysFromToday == 1L -> stringResource(R.string.vault_sns_destination_tomorrow)
                daysFromToday == 2L -> stringResource(R.string.vault_sns_destination_day_after_tomorrow)
                daysFromToday < 0 -> stringResource(R.string.vault_relative_days_ago, -daysFromToday)
                else -> stringResource(R.string.vault_relative_days_from_now, daysFromToday)
            }
            val bodyLabel = stringResource(R.string.vault_sns_post_body)
            val editor: @Composable (Modifier) -> Unit = { toolbarSwipeModifier ->
                Column(Modifier.fillMaxSize()) {
                    CodeMirrorEditor(
                        document = document,
                        note = null,
                        editedBody = composer.body,
                        savedNote = null,
                        onEdit = { _, _, body -> onBodyChange(body) },
                        editorFocus = editorFocus,
                        editorInput = editorInput,
                        taskToReveal = null,
                        toolbarSwipeModifier = toolbarSwipeModifier,
                        hidden = false,
                        insertionEnabled = canEdit,
                        showVerticalScrollBar = sheetState.currentValue == SheetValue.Expanded &&
                            sheetState.targetValue == SheetValue.Expanded && !dismissing && !composer.finished,
                        placeholder = stringResource(placeholder),
                        beforeToolbar = {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val actionLabel = stringResource(R.string.vault_calendar_go_to_today)
                                DatePill(
                                    label = relativeDate,
                                    isToday = daysFromToday == 0L,
                                    showEnabledColors = !composer.canSelectDate || canEdit,
                                    rowModifier = if (composer.canSelectDate) {
                                        Modifier.clickable(enabled = canEdit, role = Role.Button) {
                                            onDateSelected(LocalDate.now())
                                            calendarJumpRequest++
                                        }.semantics {
                                            contentDescription = actionLabel
                                            stateDescription = relativeDate
                                        }
                                    } else Modifier,
                                    labelModifier = if (composer.canSelectDate) {
                                        Modifier.clearAndSetSemantics {}
                                    } else Modifier,
                                )
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)
                            .semantics { contentDescription = bodyLabel },
                    )
                    composer.error?.let { VaultError(it, Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) }
                }
            }

            if (composer.canSelectDate) {
                VaultCalendarTimelineLayout(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    mode = calendarMode,
                    enabled = canEdit,
                    waitingForSave = false,
                    onModeChange = { calendarMode = it },
                    editor = editor,
                    calendar = { compact ->
                        VaultCalendar(
                            taskDates = taskDates,
                            eventDates = eventDates,
                            selectedDate = composer.date,
                            today = today,
                            busy = !canEdit,
                            keepEnabledIconColor = false,
                            compact = compact,
                            active = compact == (calendarMode == VaultCalendarMode.Compact),
                            calendarJumpRequest = calendarJumpRequest,
                            horizontalOverscrollEnabled = false,
                            onSelect = onDateSelected,
                        )
                    },
                )
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) { editor(Modifier) }
            }
        }
    }
}
