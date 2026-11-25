package com.example.task_app

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.recalculateWindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.task_app.ui.theme.TaskappTheme
import java.time.LocalDate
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
        taskToReveal: NoteLineLocation?,
        toolbarSwipeModifier: Modifier,
    ) -> Unit,
    snsTimeline: @Composable (
        selectedDate: LocalDate,
        jumpDate: LocalDate?,
        onJumpHandled: (LocalDate) -> Unit,
        onOpenNote: (String) -> Unit,
        modifier: Modifier,
    ) -> Unit,
    onComposePost: (LocalDate, String?) -> Unit,
    onClearEditorFocus: () -> Unit,
    onLeave: SaveBeforeNavigation,
    onDiscard: () -> Unit,
    onExit: () -> Unit,
    onCreate: (LocalDate) -> Unit,
    onCreateItem: (LocalDate, Boolean) -> Unit,
    onSettings: () -> Unit,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    dayTimelineEntries: @Composable (LocalDate) -> List<DayTimelineEntry>?,
    currentDate: () -> LocalDate = LocalDate::now,
    requestedNoteLine: NoteLineLocation? = null,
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
    val navigation = rememberSaveable(saver = VaultNavigationSaver) {
        VaultNavigationState(VaultSelection(editorDate = today))
    }
    val selection = navigation.selection
    val editorDate = selection.editorDate
    val selectedDate = selection.calendarDate
    val calendarMode = selection.calendarMode
    val snsMode = selection.snsVisible
    val openingTimeline = navigation.openingTimeline
    val notes = overview?.dates?.get(editorDate).orEmpty()
    val path = editedPath ?: selection.notePath ?: notes.firstOrNull()?.path
    val currentNoteInDay = path == null || notes.any { it.path == path }
    LaunchedEffect(path) { navigation.clearTaskRevealForOtherNote(path) }

    var showDateJump by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun hideKeyboard() {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
    }

    fun createItem(task: Boolean) = onCreateItem(editorDate, task)

    BackHandler {
        navigation.handleBack(busy, currentNoteInDay, onLeave, ::hideKeyboard, onExit)
    }

    // The compose button floats over the SNS timeline, and over the day timeline once the
    // calendar has moved up so that the timeline is the panel at the bottom of the screen.
    val snsComposeButton: @Composable () -> Unit = {
        Box(Modifier.padding(16.dp)) {
            FloatingActionButton(
                onClick = { onComposePost(editorDate, path) },
                shape = CircleShape,
            ) {
                Icon(
                    painterResource(R.drawable.ic_vault_add),
                    contentDescription = stringResource(R.string.vault_sns_compose),
                )
            }
        }
    }

    VaultTaskLayout(
        error = error,
        tasks = overview?.tasks,
        today = today,
        busy = busy,
        editedPath = editedPath,
        onCompleteTask = onCompleteTask,
        requestedNoteLine = requestedNoteLine,
        onNoteRequestHandled = onNoteRequestHandled,
        onOpenTask = { task, onOpened -> navigation.openNoteLine(task, onLeave, onOpened) },
    ) { modifier, openDrawer ->
        val openTasks = {
            onClearEditorFocus()
            hideKeyboard()
            openDrawer()
        }
        val toolbar: @Composable (Modifier) -> Unit = { toolbarGesture ->
            VaultBottomBar(
                directory = directory,
                status = status,
                uploadStatus = uploadStatus,
                readLastRemoteCheckAt = readLastRemoteCheckAt,
                overview = overview,
                daysFromToday = selectedDate.toEpochDay() - today.toEpochDay(),
                snsMode = snsMode,
                enabled = !busy && !openingTimeline,
                settingsEnabled = !busy,
                keepEnabledIconColor = keepEnabledIconColor,
                onToday = {
                    navigation.selectDate(currentDate(), currentNoteInDay, onLeave, recenterCalendar = true)
                },
                onDateJump = { showDateJump = true },
                onSnsModeChange = { open ->
                    navigation.setSnsVisible(open, currentNoteInDay, onLeave, ::hideKeyboard)
                },
                onSettings = { navigation.leaveNote(onLeave, onSettings) },
                modifier = toolbarGesture,
            )
        }
        VaultCalendarTimelineLayout(
            modifier = modifier,
            mode = calendarMode,
            enabled = !busy && !openingTimeline,
            waitingForSave = openingTimeline,
            onModeChange = { mode ->
                navigation.changeCalendarMode(mode, busy, currentNoteInDay, onLeave, ::hideKeyboard)
            },
            editor = { toolbarSwipeModifier ->
                if (snsMode) {
                    Column(Modifier.fillMaxSize()) {
                        if (error != null) {
                            VaultError(error, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                        snsTimeline(
                            editorDate,
                            selection.snsJumpDate,
                            navigation::acknowledgeSnsJump,
                            { notePath -> navigation.openSnsNote(notePath, onLeave) },
                            Modifier.weight(1f).fillMaxWidth().openTasksOnSwipe(openTasks),
                        )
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
                                    navigation.editorReset,
                                    // A day without a note creates it from the editor area or the toolbar.
                                    if (path == null && !loadingNotes) {
                                        NewNoteActions(
                                            create = { onCreate(editorDate) },
                                            createItem = ::createItem,
                                        )
                                    } else {
                                        null
                                    },
                                    navigation.taskToReveal?.takeIf { it.path == path },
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
                                            navigation.selectNote(note.path, path, onLeave)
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
                    eventDates = overview?.eventDates.orEmpty(),
                    selectedDate = selectedDate,
                    today = today,
                    busy = busy || openingTimeline,
                    keepEnabledIconColor = keepEnabledIconColor && !openingTimeline,
                    compact = compact,
                    active = compact == (calendarMode == VaultCalendarMode.Compact),
                    calendarJumpRequest = navigation.calendarJumpRequest,
                    onSelect = { date -> navigation.selectDate(date, currentNoteInDay, onLeave) },
                )
            },
            timeline = {
                val entries = dayTimelineEntries(selectedDate)
                VaultDayTimeline(
                    date = selectedDate,
                    entries = entries.orEmpty(),
                    loading = loadingNotes || entries == null,
                    busy = busy,
                    editedPath = editedPath,
                    onCompleteTask = onCompleteTask,
                    onOpenItem = { line -> navigation.openNoteLine(line, onLeave) {} },
                )
            },
            toolbar = toolbar,
            floatingAction = if (snsMode) snsComposeButton else null,
        )
    }
    if (showDateJump) {
        RelativeDateJumpDialog(
            today = today,
            enabled = !busy && !openingTimeline,
            onDismiss = { showDateJump = false },
            onJump = { date ->
                showDateJump = false
                navigation.selectDate(date, currentNoteInDay, onLeave, recenterCalendar = true)
            },
        )
    }
    if (navigation.needsDiscardConfirmation) {
        AlertDialog(
            onDismissRequest = navigation::dismissDiscard,
            title = { Text(stringResource(R.string.vault_discard_title)) },
            text = { Text(stringResource(R.string.vault_discard_body)) },
            confirmButton = {
                TextButton(onClick = { navigation.confirmDiscard(onDiscard) }) {
                    Text(stringResource(R.string.vault_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = navigation::dismissDiscard) { Text(stringResource(R.string.vault_cancel)) }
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
                NoteSummary("Daily/2026-11-21.md", taskTitles = "来週の予定を確認する", hasEvents = true),
                NoteSummary("Daily/2026-11-20.md", hasEvents = true),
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
            snsTimeline = { _, _, _, _, modifier -> Text(stringResource(R.string.vault_sns_empty), modifier) },
            onComposePost = { _, _ -> },
            onClearEditorFocus = {},
            onLeave = { action, _ -> action() },
            onDiscard = {},
            onExit = {},
            onCreate = {},
            onCreateItem = { _, _ -> },
            onSettings = {},
            onCompleteTask = { _, _, _ -> },
            dayTimelineEntries = { emptyList() },
            currentDate = { LocalDate.of(2026, 11, 21) },
        )
    }
}
