package com.example.task_app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.task_app.ui.theme.TaskappTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun VaultTaskLayout(
    error: String?,
    tasks: Map<String, NoteTaskList>?,
    today: LocalDate,
    busy: Boolean,
    editedPath: String?,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    onOpenTask: (TaskLocation, onOpened: () -> Unit) -> Unit,
    requestedTask: TaskLocation?,
    onNoteRequestHandled: () -> Unit,
    content: @Composable (Modifier, openTasks: () -> Unit) -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var drawerWidthPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val closeTasks: () -> Unit = { scope.launch { drawer.close() } }
    LaunchedEffect(requestedTask, busy) {
        if (requestedTask != null && !busy) {
            onOpenTask(requestedTask, closeTasks)
            onNoteRequestHandled()
        }
    }
    ModalNavigationDrawer(
        drawerState = drawer,
        // A drag can interrupt opening and change the target before the sheet is offscreen.
        gesturesEnabled = drawer.isOpen || drawer.targetValue == DrawerValue.Open ||
            drawer.currentOffset > -drawerWidthPx,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.onSizeChanged { drawerWidthPx = it.width },
                drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                VaultTaskPanel(
                    error = error,
                    tasks = tasks,
                    today = today,
                    opened = drawer.targetValue == DrawerValue.Open,
                    busy = busy,
                    editedPath = editedPath,
                    onCompleteTask = onCompleteTask,
                    onOpenTask = { task -> onOpenTask(task, closeTasks) },
                    onClose = closeTasks,
                    reminderPermissions = { TaskReminderPermissions() },
                )
            }
        },
    ) {
        VaultLayout(error = error) { modifier ->
            content(modifier) { scope.launch { drawer.open() } }
        }
    }
    BackHandler(enabled = drawer.isOpen, onBack = closeTasks)
}

private data class TaskListNote(
    val path: String,
    val taskList: NoteTaskList,
    val visibleTasks: List<IndexedValue<NoteTask>>,
)

@Composable
private fun VaultTaskPanel(
    error: String?,
    tasks: Map<String, NoteTaskList>?,
    today: LocalDate,
    opened: Boolean,
    busy: Boolean,
    editedPath: String?,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    onOpenTask: (TaskLocation) -> Unit,
    onClose: () -> Unit,
    reminderPermissions: @Composable () -> Unit,
) {
    var scheduledOnly by rememberSaveable { mutableStateOf(false) }
    val total = remember(tasks) { tasks.orEmpty().values.sumOf { it.items.size } }
    val hasScheduledTasks = remember(tasks) {
        tasks.orEmpty().values.any { list -> list.items.any { it.dueAt != null } }
    }
    val notesByDate = remember(tasks, scheduledOnly) {
        tasks.orEmpty().mapNotNull { (path, noteTasks) ->
            val visibleTasks = noteTasks.items.withIndex().filter { (_, task) ->
                !scheduledOnly || task.dueAt != null
            }
            if (visibleTasks.isEmpty()) null else TaskListNote(path, noteTasks, visibleTasks)
        }.groupBy { it.path.dailyNoteDate() }
    }
    val dates = remember(notesByDate, today) {
        val datedNotes = notesByDate.keys.filterNotNull()
        if (datedNotes.isEmpty()) emptyList() else (datedNotes + today).distinct().sortedDescending()
    }
    val futureTaskCount = remember(notesByDate, dates, today) {
        dates.takeWhile { it > today }.sumOf { date ->
            notesByDate.getValue(date).sumOf { it.visibleTasks.size }
        }
    }
    val todayIndex = futureTaskCount + if (hasScheduledTasks && dates.isNotEmpty()) 1 else 0
    val rowsFromToday = remember(notesByDate, dates, today) {
        dates.dropWhile { it > today }.sumOf { date ->
            notesByDate[date].orEmpty().sumOf { it.visibleTasks.size }.coerceAtLeast(1)
        }
    }

    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val timeFormat = remember(locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale) }
    val compactDateFormat = remember(locale) {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "Md"), locale)
    }
    val fullDateFormat = remember(locale) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
    }
    val weekdayFormat = remember(locale) { DateTimeFormatter.ofPattern("EEE", locale) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.vault_tasks_title),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (tasks != null) {
                    Text(
                        stringResource(R.string.vault_tasks_count, total),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(
                    painterResource(R.drawable.ic_vault_close),
                    contentDescription = stringResource(R.string.vault_sync_details_close),
                )
            }
        }
        if (total > 0) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !scheduledOnly,
                    onClick = { scheduledOnly = false },
                    label = { Text(stringResource(R.string.vault_tasks_filter_all)) },
                )
                FilterChip(
                    selected = scheduledOnly,
                    onClick = { scheduledOnly = true },
                    label = { Text(stringResource(R.string.vault_tasks_filter_scheduled)) },
                )
            }
        }
        HorizontalDivider()

        if (error != null) {
            VaultError(error, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val anchorY = maxHeight / 2 - TimelineDateMarkerOffset
            // The list needs enough space on either side of today to reach the center.
            val topPadding = if (dates.isEmpty()) {
                12.dp
            } else {
                maxOf(12.dp, anchorY - TimelineRowMinHeight * futureTaskCount)
            }
            val todayOffset = (anchorY - topPadding).coerceAtLeast(0.dp)
            val offsetPx = with(LocalDensity.current) { -todayOffset.roundToPx() }
            val bottomPadding = if (dates.isEmpty()) {
                12.dp
            } else {
                val spaceBelowTodayRow = maxHeight - topPadding - todayOffset
                maxOf(12.dp, spaceBelowTodayRow - TimelineRowMinHeight * rowsFromToday)
            }
            val listState = key(opened, scheduledOnly, today) {
                rememberLazyListState(
                    initialFirstVisibleItemIndex = if (opened) todayIndex else 0,
                    initialFirstVisibleItemScrollOffset = if (opened) offsetPx else 0,
                )
            }
            var userScrolled by remember(listState) { mutableStateOf(false) }
            LaunchedEffect(listState) {
                if (opened) {
                    snapshotFlow { listState.isScrollInProgress }.first { it }
                    userScrolled = true
                }
            }
            LaunchedEffect(listState, todayIndex, offsetPx) {
                if (opened && !userScrolled && !listState.isScrollInProgress) {
                    listState.requestScrollToItem(todayIndex, scrollOffset = offsetPx)
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().drawWithCache {
                    val background = colors.surfaceContainerLow
                    val edge = background.copy(alpha = 0.8f)
                    val clear = background.copy(alpha = 0f)
                    val fadeFraction = (14.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(0.5f)
                    val fade = Brush.verticalGradient(
                        0f to edge,
                        fadeFraction to clear,
                        (1f - fadeFraction) to clear,
                        1f to edge,
                    )

                    onDrawWithContent {
                        if (dates.isNotEmpty()) {
                            val layout = listState.layoutInfo
                            val firstUndated = layout.visibleItemsInfo.firstOrNull {
                                it.contentType == "undated-note" || it.contentType == "undated-task"
                            }
                            val endY = firstUndated?.let {
                                (it.offset - layout.viewportStartOffset).toFloat().coerceIn(0f, size.height)
                            } ?: size.height
                            val startX = TimelineListSidePadding.roundToPx() + TimelineRailOffset.toPx()
                            val x = if (layoutDirection == LayoutDirection.Ltr) startX else size.width - startX
                            if (endY > 0f) {
                                drawLine(colors.outlineVariant, Offset(x, 0f), Offset(x, endY), strokeWidth = 1.dp.toPx())
                            }
                        }
                        drawContent()
                        drawRect(fade)
                    }
                },
                state = listState,
                contentPadding = PaddingValues(
                    start = TimelineListSidePadding,
                    end = TimelineListSidePadding,
                    top = topPadding,
                    bottom = bottomPadding,
                ),
            ) {
                when {
                    tasks == null && error == null -> item(key = "loading") {
                        VaultLoading(
                            stringResource(R.string.vault_tasks_loading),
                            Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        )
                    }
                    total == 0 && tasks != null -> item(key = "empty") {
                        TaskListMessage(stringResource(R.string.vault_tasks_empty))
                    }
                    scheduledOnly && !hasScheduledTasks && tasks != null -> item(key = "filter-empty") {
                        TaskListMessage(stringResource(R.string.vault_tasks_scheduled_empty))
                    }
                    else -> {
                        dates.forEach { date ->
                            val isToday = date == today
                            val notes = notesByDate[date].orEmpty()
                            if (isToday && hasScheduledTasks) {
                                item(key = "reminder-permissions") {
                                    Box(Modifier.padding(start = TimelineTaskStart)) { reminderPermissions() }
                                }
                            }
                            if (notes.isEmpty()) {
                                item(key = "today", contentType = "dated-task") {
                                    TaskTimelineRow(
                                        date, isToday, date.year != today.year,
                                        compactDateFormat, weekdayFormat, fullDateFormat,
                                    )
                                }
                            }
                            notes.forEachIndexed { noteIndex, note ->
                                note.visibleTasks.forEachIndexed { taskIndex, (originalIndex, task) ->
                                    val showDate = noteIndex == 0 && taskIndex == 0
                                    item(key = "task:${note.path}:$originalIndex", contentType = "dated-task") {
                                        TaskTimelineRow(
                                            date.takeIf { showDate },
                                            isToday = isToday && showDate,
                                            showYear = date.year != today.year,
                                            compactDateFormat,
                                            weekdayFormat,
                                            fullDateFormat,
                                        ) {
                                            VaultTaskRow(
                                                task = task,
                                                scheduledTime = task.dueAt?.format(timeFormat),
                                                onComplete = { onCompleteTask(note.path, note.taskList, originalIndex) },
                                                onOpenNote = {
                                                    onOpenTask(TaskLocation(note.path, originalIndex, task.sourceText))
                                                },
                                                canComplete = !busy && editedPath != note.path,
                                                canOpen = !busy,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        notesByDate[null].orEmpty().forEach { note ->
                            item(key = "note:${note.path}", contentType = "undated-note") {
                                TaskNoteHeading(note.path)
                            }
                            note.visibleTasks.forEach { (index, task) ->
                                item(key = "task:${note.path}:$index", contentType = "undated-task") {
                                    Box(Modifier.padding(bottom = 8.dp)) {
                                        VaultTaskRow(
                                            task = task,
                                            scheduledTime = null,
                                            onComplete = { onCompleteTask(note.path, note.taskList, index) },
                                            onOpenNote = {
                                                onOpenTask(TaskLocation(note.path, index, task.sourceText))
                                            },
                                            canComplete = !busy && editedPath != note.path,
                                            canOpen = !busy,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val TimelineRowMinHeight = 52.dp
private val TimelineDateMarkerOffset = 20.dp
private val TimelineListSidePadding = 12.dp
private val TimelineDateWidth = 60.dp
private val TimelineRailOffset = TimelineDateWidth + 6.dp
private val TimelineTaskStart = TimelineDateWidth + 16.dp

@Composable
private fun TaskTimelineRow(
    date: LocalDate?,
    isToday: Boolean,
    showYear: Boolean,
    compactDateFormat: DateTimeFormatter,
    weekdayFormat: DateTimeFormatter,
    fullDateFormat: DateTimeFormatter,
    content: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .drawBehind {
                if (date != null) {
                    val startX = TimelineRailOffset.toPx()
                    val x = if (layoutDirection == LayoutDirection.Ltr) startX else size.width - startX
                    drawCircle(
                        color = if (isToday) colors.onSurface else colors.outline,
                        radius = if (isToday) 4.dp.toPx() else 2.dp.toPx(),
                        center = Offset(x, TimelineDateMarkerOffset.toPx()),
                    )
                }
            }
            .heightIn(min = TimelineRowMinHeight)
            .padding(bottom = 8.dp),
    ) {
        Box(Modifier.width(TimelineDateWidth)) {
            if (date != null) {
                val fullDate = date.format(fullDateFormat)
                val label = if (isToday) "${stringResource(R.string.vault_calendar_today)}, $fullDate" else fullDate
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 4.dp)
                        .semantics(mergeDescendants = true) {
                            heading()
                            contentDescription = label
                        },
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        date.format(compactDateFormat),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                    )
                    Text(
                        date.format(weekdayFormat),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (showYear) {
                        Text(
                            date.year.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Box(Modifier.weight(1f).padding(start = TimelineTaskStart - TimelineDateWidth)) { content() }
    }
}

@Composable
private fun TaskListMessage(message: String) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TaskNoteHeading(path: String) {
    Text(
        path.noteTitle(),
        modifier = Modifier.fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 8.dp)
            .semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
    )
}

@Composable
internal fun VaultTaskRow(
    task: NoteTask,
    scheduledTime: String?,
    onComplete: () -> Unit,
    onOpenNote: () -> Unit,
    canComplete: Boolean,
    canOpen: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val completeLabel = stringResource(R.string.vault_task_complete, task.sourceText)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = false,
            onCheckedChange = { onComplete() },
            enabled = canComplete,
            modifier = Modifier.semantics { contentDescription = completeLabel },
        )
        Column(
            modifier = Modifier.weight(1f)
                .heightIn(min = 56.dp)
                .clickable(enabled = canOpen, role = Role.Button, onClick = onOpenNote)
                .padding(start = 4.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            Text(task.title, style = MaterialTheme.typography.bodyLarge)
            if (scheduledTime != null) {
                Text(
                    stringResource(R.string.vault_task_scheduled_time, scheduledTime),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TaskReminderPermissions() {
    val context = LocalContext.current
    val alarms = remember(context) { context.getSystemService(AlarmManager::class.java) }
    val notifications = remember(context) { context.getSystemService(NotificationManager::class.java) }
    var canSchedule by remember(context) { mutableStateOf(alarms.canScheduleTaskReminders()) }
    var canPost by remember(context) { mutableStateOf(notifications.canPostTaskReminders()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canPost = notifications.canPostTaskReminders()
        VaultSync.get(context).reminders.requestRefresh()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canSchedule = alarms.canScheduleTaskReminders()
        canPost = notifications.canPostTaskReminders()
    }
    if (canPost && canSchedule) return

    Column {
        Text(
            stringResource(R.string.vault_reminders_permissions),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!canPost) {
            TextButton(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !notifications.areNotificationsEnabled() && !requested
                ) {
                    requested = true
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    val action = if (notifications.areNotificationsEnabled()) {
                        Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    } else {
                        Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    }
                    context.startActivity(
                        Intent(action)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, TASK_REMINDER_CHANNEL),
                    )
                }
            }) {
                Text(stringResource(R.string.vault_reminders_allow_notifications))
            }
        }
        if (!canSchedule && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            TextButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null)),
                )
            }) {
                Text(stringResource(R.string.vault_reminders_allow_alarms))
            }
        }
    }
}

@Preview(name = "Light", widthDp = 320, heightDp = 900, locale = "ja")
@Preview(name = "Dark", widthDp = 320, heightDp = 900, locale = "ja", uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VaultTaskPanelPreview() {
    val day = LocalDate.of(2026, 11, 22)
    TaskappTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            VaultTaskPanel(
                error = null,
                today = day,
                opened = false,
                tasks = mapOf(
                    "Daily/2026-11-22.md" to NoteTaskList(
                        items = listOf("09:00 資料に目を通す", "来週の予定を確認する").map { it.toNoteTask(day) },
                        draftId = null,
                        remoteRevision = null,
                    ),
                    "Daily/2026-11-21.md" to NoteTaskList(
                        items = listOf("返信する".toNoteTask(day.minusDays(1))),
                        draftId = null,
                        remoteRevision = null,
                    ),
                    "Daily/2026-11-23.md" to NoteTaskList(
                        items = listOf("10:00 打ち合わせ".toNoteTask(day.plusDays(1))),
                        draftId = null,
                        remoteRevision = null,
                    ),
                    "Projects/読書メモ.md" to NoteTaskList(
                        items = listOf("参考文献をまとめる".toNoteTask(null)),
                        draftId = null,
                        remoteRevision = null,
                    ),
                ),
                busy = false,
                editedPath = null,
                onCompleteTask = { _, _, _ -> },
                onOpenTask = {},
                onClose = {},
                reminderPermissions = {},
            )
        }
    }
}

@Preview(name = "Opening with many future tasks", widthDp = 320, heightDp = 640, locale = "ja")
@Composable
private fun VaultTaskPanelManyFuturePreview() {
    val day = LocalDate.of(2026, 11, 22)
    val tasks = (0L..90L).associate { daysAhead ->
        val date = day.plusDays(daysAhead)
        val title = if (daysAhead == 0L) "資料に目を通す" else "打ち合わせ $daysAhead"
        "Daily/$date.md" to NoteTaskList(
            items = listOf(title.toNoteTask(date)),
            draftId = null,
            remoteRevision = null,
        )
    }
    TaskappTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            VaultTaskPanel(
                error = null,
                today = day,
                opened = true,
                tasks = tasks,
                busy = false,
                editedPath = null,
                onCompleteTask = { _, _, _ -> },
                onOpenTask = {},
                onClose = {},
                reminderPermissions = {},
            )
        }
    }
}
