package com.example.task_app

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.task_app.ui.theme.TaskappTheme
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

private const val HoursInDay = 24
private const val MinutesInHour = 60
private const val MinTimelineScale = 0.5f
private const val MaxTimelineScale = 4f
private val DefaultHourHeight = 26.dp
private val TickInset = DefaultHourHeight / 2
private val TimeLabelHeight = 20.dp
private val AllDayEventHeight = 36.dp
private val TimedEventHeight = 24.dp
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

private data class DayTimelineTask(
    val path: String,
    val list: NoteTaskList,
    val index: Int,
    val task: NoteTask,
) {
    val key: String get() = "$path:$index"
    val time: LocalTime? get() = task.dueAt?.toLocalTime()
}

@Composable
internal fun VaultDayTimeline(
    date: LocalDate,
    notes: List<NoteSummary>,
    tasks: Map<String, NoteTaskList>,
    loading: Boolean,
    busy: Boolean,
    editedPath: String?,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    onOpenTask: (TaskLocation) -> Unit,
) {
    val entries = remember(notes, tasks) {
        notes.flatMap { note ->
            val list = tasks[note.path] ?: return@flatMap emptyList()
            list.items.mapIndexed { index, task -> DayTimelineTask(note.path, list, index, task) }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(LocalDateTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val current = LocalDateTime.now()
                value = current
                val millisIntoMinute = current.toLocalTime().toNanoOfDay() / 1_000_000L % 60_000L
                delay((60_000L - millisIntoMinute).milliseconds)
            }
        }
    }
    DayTimeline(
        date = date,
        now = now,
        entries = entries,
        loading = loading,
    ) { entry, allDay, modifier ->
        TimelineEvent(
            entry = entry,
            allDay = allDay,
            canComplete = !busy && editedPath != entry.path,
            canOpen = !busy,
            onComplete = { onCompleteTask(entry.path, entry.list, entry.index) },
            onOpen = { onOpenTask(TaskLocation(entry.path, entry.index, entry.task.sourceText)) },
            modifier = modifier,
        )
    }
}

@Composable
private fun DayTimeline(
    date: LocalDate,
    now: LocalDateTime,
    entries: List<DayTimelineTask>,
    loading: Boolean,
    event: @Composable (DayTimelineTask, Boolean, Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant.copy(alpha = 0.65f)
    val gutter = 84.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val currentTime = now.toLocalTime().takeIf { now.toLocalDate() == date }
    val scaleState = rememberSaveable { mutableFloatStateOf(1f) }
    val (allDay, timed) = remember(entries) {
        val (allDay, timed) = entries.partition { it.time == null }
        allDay to timed.sortedBy { it.time }
    }

    Column(
        Modifier.fillMaxSize()
            .background(colors.surface)
            .padding(end = 8.dp)
            .drawBehind {
                val start = gutter.toPx()
                val gutterEdge = if (layoutDirection == LayoutDirection.Ltr) start else size.width - start
                val endEdge = if (layoutDirection == LayoutDirection.Ltr) size.width - 0.5f else 0.5f
                drawLine(gridColor, Offset(gutterEdge, 0f), Offset(gutterEdge, size.height))
                drawLine(gridColor, Offset(endEdge, 0f), Offset(endEdge, size.height))
            },
    ) {
        if (loading) {
            VaultLoading(
                stringResource(R.string.vault_tasks_loading),
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        } else {
            key(date) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.width(gutter).padding(end = 10.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            stringResource(R.string.vault_timeline_all_day),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(allDay, key = { it.key }) { entry ->
                            val width = if (allDay.size == 1) 1f else 0.85f
                            event(entry, true, Modifier.fillParentMaxWidth(width))
                        }
                    }
                }
                HorizontalDivider(color = gridColor)
                val firstHour = timed.firstOrNull()?.time?.hour ?: currentTime?.hour?.minus(1) ?: 9
                val hourHeight = DefaultHourHeight * scaleState.floatValue
                val initialScroll = with(LocalDensity.current) {
                    (hourHeight * firstHour.coerceAtLeast(0)).roundToPx()
                }
                val scroll = rememberLazyListState(initialFirstVisibleItemScrollOffset = initialScroll)
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().timelinePinchZoom(scroll, scaleState),
                    state = scroll,
                ) {
                    item {
                        TimelineGrid(gutter, gridColor, currentTime, timed, hourHeight, event)
                    }
                }
            }
        }
    }
}

private fun Modifier.timelinePinchZoom(
    scroll: LazyListState,
    scaleState: MutableFloatState,
): Modifier = pointerInput(scroll, scaleState) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinching = false
        var scrollOffset = 0f
        do {
            // Claim two-finger input before scrolling or task clicks can handle it.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!pinching && event.changes.count { it.pressed } >= 2) {
                pinching = true
                scrollOffset = scroll.firstVisibleItemScrollOffset.toFloat()
            }
            if (pinching) {
                val scale = scaleState.floatValue
                val nextScale = (scale * event.calculateZoom()).coerceIn(MinTimelineScale, MaxTimelineScale)
                if (nextScale != scale) {
                    val maxScroll = timelineGridHeight(DefaultHourHeight * nextScale).roundToPx() - size.height
                    scrollOffset = timelineZoomScrollOffset(
                        scrollOffset = scrollOffset,
                        focusY = event.calculateCentroid().y,
                        tickInset = TickInset.toPx(),
                        scaleRatio = nextScale / scale,
                        maxScroll = maxScroll.coerceAtLeast(0).toFloat(),
                    )
                    scaleState.floatValue = nextScale
                    scroll.requestScrollToItem(0, scrollOffset.roundToInt())
                }
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
private fun TimelineGrid(
    gutter: Dp,
    gridColor: Color,
    currentTime: LocalTime?,
    entries: List<DayTimelineTask>,
    hourHeight: Dp,
    event: @Composable (DayTimelineTask, Boolean, Modifier) -> Unit,
) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val markerY = currentTime?.let { timelineTimePosition(it, hourHeight) }
    val labelStep = if (hourHeight < TimeLabelHeight) 2 else 1
    Box(Modifier.fillMaxWidth().height(timelineGridHeight(hourHeight))) {
        repeat(HoursInDay) { hour ->
            val time = LocalTime.of(hour, 0)
            val y = timelineTimePosition(time, hourHeight)
            HorizontalDivider(
                Modifier.padding(start = gutter).offset(y = y),
                color = gridColor,
            )
            if (hour % labelStep == 0 &&
                (markerY == null || markerY <= y - TimeLabelHeight || markerY >= y + TimeLabelHeight)
            ) {
                Box(
                    Modifier.width(gutter).height(TimeLabelHeight)
                        .offset(y = y - TimeLabelHeight / 2).padding(end = 10.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Text(time.format(TimeFormat), style = MaterialTheme.typography.bodySmall, color = labelColor)
                }
            }
        }

        if (entries.isNotEmpty()) {
            TimelineTimedEvents(entries, hourHeight, event, Modifier.matchParentSize().padding(start = gutter))
        }

        if (currentTime != null && markerY != null) {
            val dark = isSystemInDarkTheme()
            val markerColor = if (dark) Color(0xFFFF9297) else Color(0xFFD4242F)
            val markerTextColor = if (dark) Color(0xFF3A0F12) else Color.White
            HorizontalDivider(
                Modifier.padding(start = gutter).offset(y = markerY),
                thickness = 2.dp,
                color = markerColor.copy(alpha = 0.25f),
            )
            Box(
                Modifier.align(Alignment.TopEnd).offset(y = markerY).size(width = 8.dp, height = 2.dp)
                    .background(markerColor),
            )
            Box(
                Modifier.width(gutter).height(TimeLabelHeight)
                    .offset(y = markerY - TimeLabelHeight / 2).padding(end = 6.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    currentTime.format(TimeFormat),
                    modifier = Modifier.background(markerColor, CircleShape).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = markerTextColor,
                )
            }
        }
    }
}

@Composable
private fun TimelineTimedEvents(
    entries: List<DayTimelineTask>,
    hourHeight: Dp,
    event: @Composable (DayTimelineTask, Boolean, Modifier) -> Unit,
    modifier: Modifier,
) {
    val placements = remember(entries, hourHeight) {
        val laneEnds = mutableListOf<Dp>()
        entries.map { entry ->
            val top = timelineTimePosition(checkNotNull(entry.time), hourHeight) - TimedEventHeight / 2
            val freeLane = laneEnds.indexOfFirst { it <= top }
            val end = top + TimedEventHeight + 2.dp
            val lane = if (freeLane < 0) {
                laneEnds.add(end)
                laneEnds.lastIndex
            } else {
                laneEnds[freeLane] = end
                freeLane
            }
            TimedTaskPlacement(entry, top, lane)
        }
    }
    val laneCount = placements.maxOf { it.lane } + 1
    val inset = 5.dp
    val gap = 4.dp

    BoxWithConstraints(modifier) {
        val laneWidth = if (laneCount == 1) {
            (maxWidth - inset * 2).coerceAtLeast(0.dp)
        } else {
            ((maxWidth - inset * 2 - gap) / 2).coerceAtLeast(132.dp)
        }
        val contentWidth = laneWidth * laneCount + gap * (laneCount - 1) + inset * 2
        val contentHeight = maxHeight
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            Box(Modifier.width(contentWidth).height(contentHeight)) {
                for ((entry, top, lane) in placements) {
                    key(entry.key) {
                        event(
                            entry,
                            false,
                            Modifier.offset(x = inset + (laneWidth + gap) * lane, y = top).width(laneWidth),
                        )
                    }
                }
            }
        }
    }
}

private data class TimedTaskPlacement(val entry: DayTimelineTask, val top: Dp, val lane: Int)

private fun timelineGridHeight(hourHeight: Dp): Dp =
    timelineTimePosition(LocalTime.of(23, 59), hourHeight) + TimedEventHeight / 2

internal fun timelineTimePosition(time: LocalTime, hourHeight: Dp): Dp =
    TickInset + hourHeight * ((time.hour * MinutesInHour + time.minute) / MinutesInHour.toFloat())

internal fun timelineZoomScrollOffset(
    scrollOffset: Float,
    focusY: Float,
    tickInset: Float,
    scaleRatio: Float,
    maxScroll: Float,
): Float {
    val timePosition = scrollOffset + focusY - tickInset
    return (timePosition * scaleRatio + tickInset - focusY).coerceIn(0f, maxScroll)
}

@Composable
private fun TimelineEvent(
    entry: DayTimelineTask,
    allDay: Boolean,
    canComplete: Boolean,
    canOpen: Boolean,
    onComplete: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val foreground = when {
        !allDay -> colors.onSecondaryContainer
        dark -> Color(0xFFFFDADB)
        else -> Color(0xFF6E3434)
    }
    val background = when {
        !allDay -> colors.secondaryContainer
        dark -> Color(0xFF4C2D31)
        else -> Color(0xFFF8E7E7)
    }
    val height = if (allDay) AllDayEventHeight else TimedEventHeight
    val completeLabel = stringResource(R.string.vault_task_complete, entry.task.sourceText)
    Row(
        modifier.height(height).clip(CircleShape).background(background),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = false,
            onCheckedChange = { onComplete() },
            enabled = canComplete,
            colors = CheckboxDefaults.colors(uncheckedColor = foreground),
            modifier = Modifier.width(if (allDay) AllDayEventHeight else 44.dp).height(height)
                .semantics { contentDescription = completeLabel },
        )
        Row(
            modifier = Modifier.weight(1f).height(height)
                .clickable(enabled = canOpen, role = Role.Button, onClick = onOpen)
                .padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!allDay) {
                Text(checkNotNull(entry.time).format(TimeFormat), style = MaterialTheme.typography.labelMedium, color = foreground)
            }
            Text(
                entry.task.title,
                style = if (allDay) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(name = "Light", widthDp = 393, heightDp = 720, locale = "ja")
@Preview(name = "Dark", widthDp = 393, heightDp = 720, locale = "ja", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VaultDayTimelinePreview() {
    val date = LocalDate.of(2026, 11, 23)
    val path = "Daily/$date.md"
    val list = NoteTaskList(
        items = listOf("勤労感謝の日", "09:30 資料を確認する", "13:15 打ち合わせ", "13:45 メールを送る")
            .map { it.toNoteTask(date) },
        draftId = null,
        remoteRevision = null,
    )
    val entries = list.items.mapIndexed { index, task -> DayTimelineTask(path, list, index, task) }
    TaskappTheme {
        DayTimeline(date, date.atTime(16, 12), entries, loading = false) { entry, allDay, modifier ->
            TimelineEvent(
                entry = entry,
                allDay = allDay,
                canComplete = true,
                canOpen = true,
                onComplete = {},
                onOpen = {},
                modifier = modifier,
            )
        }
    }
}
