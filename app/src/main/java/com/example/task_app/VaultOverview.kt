package com.example.task_app

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.recalculateWindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.task_app.ui.theme.TaskappTheme
import java.time.LocalDate
import java.util.Date
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private val BusyIconColorDelay = 200.milliseconds

@Composable
internal fun VaultOverview(
    directory: String,
    status: RemoteSyncStatus,
    uploadStatus: UploadSyncStatus,
    readLastRemoteCheckAt: () -> Long?,
    overview: VaultOverviewData?,
    loadingNotes: Boolean,
    busy: Boolean,
    error: String?,
    editedPath: String?,
    editor: @Composable (
        path: String?,
        reset: Int,
        newNote: NewNoteActions?,
        taskToReveal: TaskLocation?,
        toolbarSwipeModifier: Modifier,
    ) -> Unit,
    snsTimeline: @Composable (LocalDate?, (LocalDate) -> Unit, (String) -> Unit, Modifier) -> Unit,
    onComposePost: (LocalDate, String?) -> Unit,
    onClearEditorFocus: () -> Unit,
    onLeave: (onSaved: () -> Unit, onFailure: () -> Unit) -> Unit,
    onDiscard: () -> Unit,
    onExit: () -> Unit,
    onCreate: (LocalDate) -> Unit,
    onCreateItem: (LocalDate, Boolean) -> Unit,
    onSettings: () -> Unit,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    currentDate: () -> LocalDate = LocalDate::now,
    requestedTask: TaskLocation? = null,
    onNoteRequestHandled: () -> Unit = {},
) {
    var busyIconColorDelayElapsed by remember(busy) { mutableStateOf(false) }
    if (busy) {
        LaunchedEffect(Unit) {
            delay(BusyIconColorDelay)
            busyIconColorDelayElapsed = true
        }
    }
    val keepEnabledIconColor = busy && !busyIconColorDelayElapsed

    val today = currentDate()
    var selectedDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    // Keep the note and SNS panel on their current day until the timeline closes.
    var timelineDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var calendarJumpRequest by remember { mutableIntStateOf(0) }
    var showDateJump by rememberSaveable { mutableStateOf(false) }
    val selectedDate = LocalDate.ofEpochDay(timelineDay ?: selectedDay)
    val editorDate = LocalDate.ofEpochDay(selectedDay)
    val notes = overview?.dates?.get(editorDate).orEmpty()
    var selectedPath by rememberSaveable { mutableStateOf<String?>(null) }
    val path = editedPath ?: selectedPath ?: notes.firstOrNull()?.path
    var taskToReveal by remember { mutableStateOf<TaskLocation?>(null) }
    LaunchedEffect(path) {
        if (taskToReveal?.path != path) taskToReveal = null
    }
    var afterDiscard by remember { mutableStateOf<(() -> Unit)?>(null) }
    var editorReset by remember { mutableIntStateOf(0) }
    var calendarMode by rememberSaveable { mutableStateOf(VaultCalendarMode.Compact) }
    var snsMode by rememberSaveable { mutableStateOf(true) }
    var returnToSns by rememberSaveable { mutableStateOf(false) }
    var snsJumpDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var openingTimeline by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun leaveNote(action: () -> Unit) {
        onLeave(action) { afterDiscard = action }
    }

    fun changesDayOrNote(day: Long): Boolean =
        day != selectedDay || (path != null && notes.none { it.path == path })

    fun applySelectedDay(day: Long, changesDayOrNote: Boolean) {
        if (changesDayOrNote) {
            selectedDay = day
            selectedPath = null
        }
        if (snsMode) snsJumpDay = day
    }

    fun applyTimelineSelection() {
        val day = timelineDay ?: return
        applySelectedDay(day, changesDayOrNote(day))
        timelineDay = null
    }

    fun selectDate(date: LocalDate, recenterCalendar: Boolean = false) {
        val day = date.toEpochDay()
        if (calendarMode == VaultCalendarMode.Timeline) {
            timelineDay = day
            if (recenterCalendar) calendarJumpRequest++
            return
        }

        val changesSelection = changesDayOrNote(day)
        val navigate: () -> Unit = {
            applySelectedDay(day, changesSelection)
            if (recenterCalendar) calendarJumpRequest++
        }
        if (changesSelection && !snsMode) leaveNote(navigate) else navigate()
    }

    fun goToToday() = selectDate(currentDate(), recenterCalendar = true)

    fun hideSns() {
        snsMode = false
        snsJumpDay = null
    }

    fun openNote(notePath: String) {
        selectedDay = notePath.dailyNoteDate()?.toEpochDay() ?: timelineDay ?: selectedDay
        timelineDay = null
        selectedPath = notePath
        if (calendarMode == VaultCalendarMode.Timeline) calendarMode = VaultCalendarMode.Month
        hideSns()
    }

    fun openTask(task: TaskLocation, onOpened: () -> Unit = {}) {
        leaveNote {
            openNote(task.path)
            returnToSns = false
            taskToReveal = task
            onOpened()
        }
    }

    fun showSns() {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        calendarMode = VaultCalendarMode.Compact
        returnToSns = false
        snsMode = true
        applyTimelineSelection()
    }

    fun createItem(task: Boolean) = onCreateItem(editorDate, task)

    fun changeCalendarMode(mode: VaultCalendarMode) {
        if (busy || openingTimeline || mode == calendarMode) return
        if (mode != VaultCalendarMode.Timeline) {
            applyTimelineSelection()
            calendarMode = mode
            return
        }
        val open = {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            calendarMode = VaultCalendarMode.Timeline
        }
        openingTimeline = true
        onLeave(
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

    BackHandler {
        when {
            calendarMode == VaultCalendarMode.Timeline -> changeCalendarMode(VaultCalendarMode.Month)
            snsMode -> hideSns()
            returnToSns -> leaveNote(::showSns)
            else -> leaveNote(onExit)
        }
    }

    VaultTaskLayout(
        error = error,
        tasks = overview?.tasks,
        today = today,
        busy = busy,
        editedPath = editedPath,
        onCompleteTask = onCompleteTask,
        requestedTask = requestedTask,
        onNoteRequestHandled = onNoteRequestHandled,
        onOpenTask = ::openTask,
    ) { modifier, openDrawer ->
        val openTasks = {
            onClearEditorFocus()
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            openDrawer()
        }
        val toolbar: @Composable (Modifier) -> Unit = { toolbarGesture ->
            // Keep the bottom bar slim: 40dp touch targets instead of the default 48dp.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
                val toolbarIconColors = IconButtonDefaults.iconButtonColors().let { colors ->
                    if (keepEnabledIconColor) colors.copy(disabledContentColor = colors.contentColor) else colors
                }
                Row(
                    modifier = toolbarGesture.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = openTasks, modifier = Modifier.size(40.dp)) {
                            Icon(
                                painterResource(R.drawable.ic_vault_tasks),
                                contentDescription = stringResource(R.string.vault_tasks),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        SyncSummary(
                            directory, status, uploadStatus, readLastRemoteCheckAt, overview, Modifier.weight(1f),
                        )
                    }
                    TodayButton(
                        daysFromToday = selectedDate.toEpochDay() - today.toEpochDay(),
                        enabled = !busy && !openingTimeline,
                        keepEnabledColors = keepEnabledIconColor,
                        onClick = ::goToToday,
                        onLongClick = { showDateJump = true },
                    )
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val snsModeLabel = stringResource(R.string.vault_sns_mode)
                        val switchColors = MaterialTheme.colorScheme
                        Switch(
                            checked = snsMode,
                            onCheckedChange = { open ->
                                if (open) {
                                    leaveNote(::showSns)
                                } else {
                                    hideSns()
                                }
                            },
                            enabled = !busy && !openingTimeline,
                            modifier = Modifier.semantics { contentDescription = snsModeLabel },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = switchColors.onSecondaryContainer,
                                checkedTrackColor = switchColors.secondaryContainer,
                                checkedIconColor = switchColors.secondaryContainer,
                            ),
                            thumbContent = {
                                Icon(
                                    painter = painterResource(
                                        if (snsMode) R.drawable.ic_vault_sns else R.drawable.ic_vault_note,
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                        IconButton(
                            onClick = { leaveNote(onSettings) },
                            enabled = !busy,
                            modifier = Modifier.size(40.dp),
                            colors = toolbarIconColors,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_vault_settings),
                                contentDescription = stringResource(R.string.vault_sync_settings),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
        }
        VaultCalendarTimelineLayout(
            modifier = modifier,
            mode = calendarMode,
            enabled = !busy && !openingTimeline,
            waitingForSave = openingTimeline,
            onModeChange = ::changeCalendarMode,
            editor = { toolbarSwipeModifier ->
                if (snsMode) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize()) {
                            if (error != null) {
                                VaultError(error, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                            snsTimeline(
                                snsJumpDay?.let(LocalDate::ofEpochDay),
                                { date -> if (snsJumpDay == date.toEpochDay()) snsJumpDay = null },
                                { notePath ->
                                    leaveNote {
                                        openNote(notePath)
                                        taskToReveal = null
                                        returnToSns = true
                                    }
                                },
                                Modifier.weight(1f).fillMaxWidth().openTasksOnSwipe(openTasks),
                            )
                        }
                        FloatingActionButton(
                            onClick = { onComposePost(editorDate, path) },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                            shape = CircleShape,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_vault_add),
                                contentDescription = stringResource(R.string.vault_sns_compose),
                            )
                        }
                    }
                } else {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val noteListMaxHeight = minOf(160.dp, maxHeight / 2)
                        Column(Modifier.fillMaxSize()) {
                            Box(
                                Modifier.weight(1f).fillMaxWidth()
                                    .recalculateWindowInsets()
                                    .imePadding()
                                    .openTasksOnSwipe(openTasks),
                            ) {
                                editor(
                                    path,
                                    editorReset,
                                    // A day without a note creates it from the editor area or the toolbar.
                                    if (path == null && !loadingNotes) {
                                        NewNoteActions(
                                            create = { onCreate(editorDate) },
                                            createItem = ::createItem,
                                        )
                                    } else {
                                        null
                                    },
                                    taskToReveal?.takeIf { it.path == path },
                                    toolbarSwipeModifier,
                                )
                            }
                            if (notes.size > 1) {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = noteListMaxHeight)
                                        .padding(horizontal = 16.dp),
                                ) {
                                    items(notes, key = { it.path }) { note ->
                                        NoteRow(note, selected = note.path == path, enabled = !busy) {
                                            if (note.path != path) leaveNote { selectedPath = note.path }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            calendar = { compact ->
                VaultCalendar(
                    taskDates = overview?.taskDates.orEmpty(),
                    selectedDate = selectedDate,
                    today = today,
                    busy = busy || openingTimeline,
                    keepEnabledIconColor = keepEnabledIconColor && !openingTimeline,
                    compact = compact,
                    active = compact == (calendarMode == VaultCalendarMode.Compact),
                    calendarJumpRequest = calendarJumpRequest,
                    onSelect = { date -> selectDate(date) },
                )
            },
            timeline = {
                VaultDayTimeline(
                    date = selectedDate,
                    notes = overview?.dates?.get(selectedDate).orEmpty(),
                    tasks = overview?.tasks.orEmpty(),
                    loading = loadingNotes,
                    busy = busy,
                    editedPath = editedPath,
                    onCompleteTask = onCompleteTask,
                    onOpenTask = { task -> openTask(task) },
                )
            },
            toolbar = toolbar,
        )
    }
    if (showDateJump) {
        RelativeDateJumpDialog(
            today = today,
            enabled = !busy && !openingTimeline,
            onDismiss = { showDateJump = false },
            onJump = { date ->
                showDateJump = false
                selectDate(date, recenterCalendar = true)
            },
        )
    }
    afterDiscard?.let { action ->
        AlertDialog(
            onDismissRequest = { afterDiscard = null },
            title = { Text(stringResource(R.string.vault_discard_title)) },
            text = { Text(stringResource(R.string.vault_discard_body)) },
            confirmButton = {
                TextButton(onClick = {
                    afterDiscard = null
                    onDiscard()
                    editorReset++
                    action()
                }) {
                    Text(stringResource(R.string.vault_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { afterDiscard = null }) { Text(stringResource(R.string.vault_cancel)) }
            },
        )
    }
}

@Composable
private fun Modifier.openTasksOnSwipe(onOpen: () -> Unit): Modifier {
    val currentOnOpen by rememberUpdatedState(onOpen)
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    // Observe before the embedded WebView consumes touch events. Claim only the drawer swipe.
    return pointerInput(direction) {
        val pass = PointerEventPass.Initial
        val openDistance = 48.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(pass = pass)
            if (down.type != PointerType.Touch) return@awaitEachGesture

            var horizontal = false
            while (true) {
                val change = awaitPointerEvent(pass).changes.singleOrNull() ?: break
                if (change.id != down.id || !change.pressed || change.isConsumed) break

                val delta = change.position - down.position
                val towardOpen = delta.x * direction
                if (!horizontal) {
                    if (change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                    if (delta.getDistance() < viewConfiguration.touchSlop) continue
                    if (towardOpen <= abs(delta.y)) break
                    horizontal = true
                }
                if (towardOpen >= openDistance && towardOpen > abs(delta.y)) {
                    change.consume()
                    currentOnOpen()
                    break
                }
            }
        }
    }
}

@Composable
private fun TodayButton(
    daysFromToday: Long,
    enabled: Boolean,
    keepEnabledColors: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val isToday = daysFromToday == 0L
    val relativeDate = when {
        isToday -> stringResource(R.string.vault_calendar_today)
        daysFromToday < 0 -> stringResource(R.string.vault_relative_days_ago, -daysFromToday)
        else -> stringResource(R.string.vault_relative_days_from_now, daysFromToday)
    }
    val actionLabel = stringResource(R.string.vault_calendar_go_to_today)
    DatePill(
        label = relativeDate,
        isToday = isToday,
        showEnabledColors = enabled || keepEnabledColors,
        rowModifier = Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = stringResource(R.string.vault_calendar_jump_by_days),
            onLongClick = onLongClick,
            onClick = onClick,
        ).semantics {
            contentDescription = actionLabel
            stateDescription = relativeDate
        },
        labelModifier = Modifier.clearAndSetSemantics {},
    )
}

@Composable
internal fun DatePill(
    label: String,
    isToday: Boolean,
    showEnabledColors: Boolean = true,
    rowModifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
) {
    val colors = ButtonDefaults.filledTonalButtonColors()
    Surface(
        shape = CircleShape,
        color = if (showEnabledColors) colors.containerColor else colors.disabledContainerColor,
        contentColor = if (showEnabledColors) colors.contentColor else colors.disabledContentColor,
    ) {
        Row(
            modifier = Modifier.width(96.dp).heightIn(min = 40.dp)
                .then(rowModifier)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (isToday) R.drawable.ic_vault_today_filled else R.drawable.ic_vault_today),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                label,
                modifier = labelModifier,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun RelativeDateJumpDialog(
    today: LocalDate,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onJump: (LocalDate) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    val days = input.toIntOrNull()?.takeIf { it > 0 }?.toLong()
    val earlier = days?.let(today::minusDays)?.takeIf { it in calendarDateRange }
    val later = days?.let(today::plusDays)?.takeIf { it in calendarDateRange }
    val invalid = input.isNotEmpty() && earlier == null && later == null
    val focusRequester = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vault_calendar_jump_by_days)) },
        text = {
            val windowInfo = LocalWindowInfo.current
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(windowInfo) {
                snapshotFlow { windowInfo.isWindowFocused }.first { it }
                if (focusRequester.requestFocus()) keyboard?.show()
            }
            OutlinedTextField(
                value = input,
                onValueChange = { value -> if (value.all(Char::isDigit)) input = value },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                label = { Text(stringResource(R.string.vault_calendar_jump_days)) },
                isError = invalid,
                supportingText = if (invalid) {
                    { Text(stringResource(R.string.vault_calendar_jump_invalid_days)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(enabled = enabled && earlier != null, onClick = { earlier?.let(onJump) }) {
                Text(stringResource(R.string.vault_calendar_jump_earlier))
            }
            TextButton(enabled = enabled && later != null, onClick = { later?.let(onJump) }) {
                Text(stringResource(R.string.vault_calendar_jump_later))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.vault_cancel)) }
        },
    )
}

@Composable
private fun SyncSummary(
    directory: String,
    status: RemoteSyncStatus,
    uploadStatus: UploadSyncStatus,
    readLastRemoteCheckAt: () -> Long?,
    overview: VaultOverviewData?,
    modifier: Modifier,
) {
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val receiveLabel = when (status) {
        RemoteSyncStatus.Checking -> stringResource(R.string.vault_receive_checking)
        RemoteSyncStatus.Listing -> stringResource(R.string.vault_receive_listing)
        is RemoteSyncStatus.Applying ->
            stringResource(R.string.vault_receive_applying, status.completed, status.total)
        RemoteSyncStatus.Current -> stringResource(R.string.vault_receive_current)
        is RemoteSyncStatus.Retrying -> stringResource(R.string.vault_receive_failed)
    }
    val pending = overview?.pending ?: 0
    val conflicts = overview?.conflicts ?: 0
    val rejected = overview?.rejected ?: 0
    val failedUpload = (uploadStatus as? UploadSyncStatus.Failed)?.takeIf { pending > 0 }
    val showUploadIssues = uploadStatus != UploadSyncStatus.Sending && (conflicts > 0 || rejected > 0)
    val uploadLabel = when {
        failedUpload != null -> stringResource(R.string.vault_upload_failed_summary)
        uploadStatus == UploadSyncStatus.Sending && pending > 0 ->
            stringResource(R.string.vault_upload_sending_count, pending)
        uploadStatus == UploadSyncStatus.Sending -> stringResource(R.string.vault_upload_sending)
        overview == null -> stringResource(R.string.vault_upload_checking)
        showUploadIssues -> stringResource(R.string.vault_upload_attention)
        pending > 0 -> stringResource(R.string.vault_upload_pending_count, pending)
        else -> stringResource(R.string.vault_upload_clear)
    }

    // Icon-only summary: one glyph per direction, plus a count only while something is left to do.
    val summaryLabel = stringResource(R.string.vault_sync_summary, receiveLabel, uploadLabel)
    Surface(
        onClick = { showDetails = true },
        modifier = modifier,
        color = Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 32.dp)
                .padding(horizontal = SyncMarkGap)
                .clearAndSetSemantics { contentDescription = summaryLabel },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SyncMarkGap),
        ) {
            ReceiveMark(status)
            when {
                failedUpload != null || showUploadIssues -> SyncMark(
                    icon = R.drawable.ic_vault_sync_alert,
                    tint = colors.error,
                    count = (conflicts + rejected).takeIf { it > 0 },
                )
                uploadStatus == UploadSyncStatus.Sending -> SyncMark(
                    icon = R.drawable.ic_vault_sync_send,
                    tint = colors.primary,
                    count = pending.takeIf { it > 0 },
                )
                pending > 0 -> SyncMark(
                    icon = R.drawable.ic_vault_sync_pending,
                    tint = colors.onSurfaceVariant,
                    count = pending,
                )
            }
        }
    }

    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(stringResource(R.string.vault_sync_details)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.vault_sync_folder), style = typography.labelMedium)
                        Text(directory.ifEmpty { stringResource(R.string.vault_all_folders) })
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(receiveLabel, style = typography.titleSmall)
                        when (status) {
                            RemoteSyncStatus.Checking, RemoteSyncStatus.Listing ->
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            is RemoteSyncStatus.Applying -> LinearProgressIndicator(
                                progress = { status.completed.toFloat() / status.total },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            is RemoteSyncStatus.Retrying -> Text(
                                stringResource(
                                    R.string.vault_receive_retry,
                                    stringResource(status.failure.label()),
                                    status.delaySeconds,
                                ),
                                style = typography.bodySmall,
                            )
                            RemoteSyncStatus.Current -> Unit
                        }
                        LastRemoteCheck(readLastRemoteCheckAt)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(uploadLabel, style = typography.titleSmall)
                        if (failedUpload != null) {
                            Text(
                                stringResource(
                                    if (failedUpload.retryable) R.string.vault_upload_retry
                                    else R.string.vault_upload_failed,
                                    stringResource(failedUpload.failure.label()),
                                ),
                                style = typography.bodySmall,
                            )
                        }
                        if (pending > 0 && (failedUpload != null || showUploadIssues)) {
                            Text(
                                stringResource(R.string.vault_upload_pending_count, pending),
                                style = typography.bodySmall,
                            )
                        }
                        if (conflicts > 0) {
                            Text(
                                stringResource(R.string.vault_upload_conflicts, conflicts),
                                style = typography.bodySmall,
                            )
                        }
                        if (rejected > 0) {
                            Text(
                                stringResource(R.string.vault_upload_rejected, rejected),
                                style = typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetails = false }) {
                    Text(stringResource(R.string.vault_sync_details_close))
                }
            },
        )
    }
}

// The bottom bar is tight: small glyphs with a tight gap instead of a sentence.
private val SyncMarkSize = 16.dp
private val SyncMarkGap = 6.dp

/** One status glyph of the icon-only summary, with an optional count of items still to handle. */
@Composable
private fun SyncMark(@DrawableRes icon: Int, tint: Color, count: Int? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(SyncMarkSize),
            tint = tint,
        )
        if (count != null) {
            Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

/** Receiving progress, or whether the last pull succeeded. */
@Composable
private fun ReceiveMark(status: RemoteSyncStatus) {
    val colors = MaterialTheme.colorScheme
    when (status) {
        RemoteSyncStatus.Checking, RemoteSyncStatus.Listing ->
            SyncMark(R.drawable.ic_vault_sync_receive, colors.onSurfaceVariant)
        is RemoteSyncStatus.Applying -> {
            val total = status.total
            if (total > 0) {
                CircularProgressIndicator(
                    progress = { status.completed.toFloat() / total },
                    modifier = Modifier.size(SyncMarkSize),
                    color = colors.primary,
                    strokeWidth = 2.dp,
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(SyncMarkSize),
                    color = colors.primary,
                    strokeWidth = 2.dp,
                )
            }
        }
        RemoteSyncStatus.Current -> SyncMark(R.drawable.ic_vault_sync_synced, colors.onSurfaceVariant)
        is RemoteSyncStatus.Retrying -> SyncMark(R.drawable.ic_vault_sync_alert, colors.error)
    }
}

@Composable
private fun LastRemoteCheck(readLastRemoteCheckAt: () -> Long?) {
    val lastRemoteCheckAt = readLastRemoteCheckAt()
    val context = LocalContext.current
    val label = if (lastRemoteCheckAt == null) {
        stringResource(R.string.vault_receive_never_checked)
    } else {
        val checked = Date(lastRemoteCheckAt)
        stringResource(
            R.string.vault_receive_last_check,
            DateFormat.getMediumDateFormat(context).format(checked),
            DateFormat.getTimeFormat(context).format(checked),
        )
    }
    Text(label, style = MaterialTheme.typography.bodySmall)
}

@StringRes
private fun SyncFailure.label(): Int = when (this) {
    SyncFailure.AUTHENTICATION -> R.string.vault_sync_auth_error
    SyncFailure.DATABASE -> R.string.vault_sync_database_error
    SyncFailure.SERVER -> R.string.vault_sync_server_error
    SyncFailure.CONNECTION -> R.string.vault_sync_connection_error
    SyncFailure.OTHER -> R.string.vault_sync_other_error
}

@Composable
private fun NoteRow(note: NoteSummary, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.secondaryContainer else colors.surface,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 68.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(38.dp).background(colors.surfaceContainer, RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_vault_note),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = colors.primary,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    note.path.noteTitle(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    note.path.noteFolder().ifEmpty { stringResource(R.string.vault_root_folder) },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusLabel = noteStatusLabel(note.issue, note.hasDraft)
                if (statusLabel != R.string.vault_note_synced) {
                    Text(
                        stringResource(statusLabel),
                        color = if (note.issue != null) colors.error else colors.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Icon(
                painterResource(R.drawable.ic_vault_chevron),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

internal fun String.noteTitle(): String {
    val fileName = substringAfterLast('/')
    return fileName.removeSuffix(".md").ifEmpty { fileName }
}

internal fun String.noteFolder(): String = substringBeforeLast('/', missingDelimiterValue = "")

@StringRes
internal fun noteStatusLabel(issue: String?, hasDraft: Boolean): Int = when {
    issue == CONFLICT -> R.string.vault_note_conflict
    issue == COUCH_CONFLICT -> R.string.vault_note_couch_conflict
    issue == REJECTED -> R.string.vault_note_rejected
    hasDraft -> R.string.vault_note_pending
    else -> R.string.vault_note_synced
}

@Preview(name = "Light", widthDp = 393, heightDp = 780)
@Composable
private fun VaultOverviewPreview() {
    VaultOverviewPreviewContent(darkTheme = false)
}

@Preview(name = "Dark", widthDp = 393, heightDp = 780)
@Composable
private fun VaultOverviewDarkPreview() {
    VaultOverviewPreviewContent(darkTheme = true)
}

@Composable
private fun VaultOverviewPreviewContent(darkTheme: Boolean) {
    TaskappTheme(darkTheme = darkTheme) {
        VaultOverview(
            directory = "Daily",
            status = RemoteSyncStatus.Applying(completed = 3, total = 8),
            uploadStatus = UploadSyncStatus.Idle,
            readLastRemoteCheckAt = { 1795219200000L },
            overview = listOf(
                NoteSummary("Daily/2026-11-21.md", taskTitles = "来週の予定を確認する"),
                NoteSummary("Daily/2026-11-20.md"),
                NoteSummary(
                    "Daily/2026-11-19.md",
                    hasDraft = true,
                    isPendingUpload = true,
                    taskTitles = "牛乳を買う\n歯医者の予約を入れる",
                ),
                NoteSummary("Daily/2026-11-18.md", issue = CONFLICT),
                NoteSummary("Daily/2026-11-17.md", taskTitles = "資料を送付する"),
            ).toVaultOverviewData(),
            loadingNotes = false,
            busy = false,
            error = null,
            editedPath = null,
            editor = { _, _, _, _, _ ->
                Surface(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(
                        "# 今日のノート\n- 来週の予定を確認する",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            },
            snsTimeline = { _, _, _, modifier -> Text(stringResource(R.string.vault_sns_empty), modifier) },
            onComposePost = { _, _ -> },
            onClearEditorFocus = {},
            onLeave = { action, _ -> action() },
            onDiscard = {},
            onExit = {},
            onCreate = {},
            onCreateItem = { _, _ -> },
            onSettings = {},
            onCompleteTask = { _, _, _ -> },
            currentDate = { LocalDate.of(2026, 11, 21) },
        )
    }
}
