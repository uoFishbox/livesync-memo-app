package com.example.task_app

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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


private const val TimeGridKey = "time-grid"
private const val MinutesInHour = 60
private const val MinTimelineScale = 0.5f
private const val MaxTimelineScale = 4f
private val DefaultHourHeight = 68.dp
private val TickInset = 24.dp
private val TimeLabelHeight = 20.dp
private val PointHeight = 28.dp
private val TimedTaskHeight = 42.dp
private val MinIntervalHeight = 54.dp
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val DayFormat = DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPANESE)

@Composable
internal fun VaultDayTimeline(
    date: LocalDate,
    entries: List<DayTimelineEntry>,
    loading: Boolean,
    busy: Boolean,
    editedPath: String?,
    onCompleteTask: (String, NoteTaskList, Int) -> Unit,
    onOpenItem: (NoteLineLocation) -> Unit,
) {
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
    DayTimeline(date, now, entries, loading) { entry, modifier ->
        val completion = entry.completion
        val path = entry.location.path
        TimelineItem(
            entry = entry,
            canComplete = !busy && editedPath != path,
            canOpen = !busy,
            onComplete = { if (completion != null) onCompleteTask(path, completion.list, completion.index) },
            onOpen = { onOpenItem(entry.location) },
            modifier = modifier,
        )
    }
}

@Composable
private fun DayTimeline(
    date: LocalDate,
    now: LocalDateTime,
    entries: List<DayTimelineEntry>,
    loading: Boolean,
    item: @Composable (DayTimelineEntry, Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant.copy(alpha = 0.65f)
    val gutter = 56.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val scaleState = rememberSaveable { mutableFloatStateOf(1f) }
    val (untimed, timed) = remember(entries) {
        val (untimed, timed) = entries.partition { it.start == null }
        untimed to timed.sortedBy { it.start }
    }
    val hours = remember(timed) { timelineHours(timed) }
    val currentTime = now.toLocalTime().takeIf { time ->
        now.toLocalDate() == date && hours != null && time.hour >= hours.first &&
            time.toSecondOfDay() / 60 <= hours.last * MinutesInHour
    }
    val shape = RoundedCornerShape(14.dp)

    Column(
        Modifier.fillMaxSize()
            .padding(horizontal = 6.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape)
            .padding(horizontal = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(date.format(DayFormat), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimelineLegend(stringResource(R.string.vault_timeline_event), timelineAccent(task = false))
                TimelineLegend(stringResource(R.string.vault_timeline_task), timelineAccent(task = true))
            }
        }

        if (loading) {
            VaultLoading(
                stringResource(R.string.vault_timeline_loading),
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        } else if (entries.isEmpty()) {
            Text(
                stringResource(R.string.vault_timeline_empty),
                Modifier.padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        } else {
            key(date) {
                val scroll = rememberLazyListState()
                val hourHeight = DefaultHourHeight * scaleState.floatValue
                val zoom = if (hours == null) Modifier else Modifier.timelinePinchZoom(scroll, scaleState, hours)
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().then(zoom),
                    state = scroll,
                ) {
                    if (untimed.isNotEmpty()) {
                        item(key = "untimed-heading") {
                            Text(
                                stringResource(R.string.vault_timeline_untimed),
                                Modifier.padding(bottom = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        items(untimed, key = { it.key }) { entry ->
                            item(entry, Modifier.fillMaxWidth().padding(bottom = 5.dp).height(TimedTaskHeight))
                        }
                    }
                    if (hours != null) {
                        item(key = TimeGridKey) {
                            TimelineGrid(gutter, gridColor, currentTime, timed, hours, hourHeight, item)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineLegend(label: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color, RoundedCornerShape(1.dp)))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun Modifier.timelinePinchZoom(
    scroll: LazyListState,
    scaleState: MutableFloatState,
    hours: IntRange,
): Modifier = pointerInput(scroll, scaleState, hours) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var gridIndex = -1
        var scrollOffset = 0f
        var minScroll = 0f
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (gridIndex < 0 && event.changes.count { it.pressed } >= 2) {
                val grid = scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == TimeGridKey }
                if (grid != null && event.calculateCentroid().y >= grid.offset) {
                    gridIndex = grid.index
                    scrollOffset = -grid.offset.toFloat()
                    minScroll = scrollOffset.coerceAtMost(0f)
                }
            }
            if (gridIndex >= 0) {
                val scale = scaleState.floatValue
                val nextScale = (scale * event.calculateZoom()).coerceIn(MinTimelineScale, MaxTimelineScale)
                if (nextScale != scale) {
                    val gridHeight = timelineGridHeight(hours, DefaultHourHeight * nextScale).roundToPx()
                    val maxScroll = gridHeight - size.height
                    scrollOffset = timelineZoomScrollOffset(
                        scrollOffset = scrollOffset,
                        focusY = event.calculateCentroid().y,
                        tickInset = TickInset.toPx(),
                        scaleRatio = nextScale / scale,
                        maxScroll = maxScroll.toFloat().coerceAtLeast(minScroll),
                        minScroll = minScroll,
                    )
                    scaleState.floatValue = nextScale
                    scroll.requestScrollToItem(gridIndex, scrollOffset.roundToInt())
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
    entries: List<DayTimelineEntry>,
    hours: IntRange,
    hourHeight: Dp,
    item: @Composable (DayTimelineEntry, Modifier) -> Unit,
) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val markerY = currentTime?.let { timelineTimePosition(it, hourHeight, hours.first) }
    Box(Modifier.fillMaxWidth().height(timelineGridHeight(hours, hourHeight))) {
        for (hour in hours) {
            val y = TickInset + hourHeight * (hour - hours.first)
            HorizontalDivider(Modifier.padding(start = gutter).offset(y = y), color = gridColor)
            if (markerY == null || markerY <= y - TimeLabelHeight || markerY >= y + TimeLabelHeight) {
                Box(
                    Modifier.width(gutter).height(TimeLabelHeight)
                        .offset(y = y - TimeLabelHeight / 2).padding(end = 9.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Text(
                        hour.toString().padStart(2, '0') + ":00",
                        style = MaterialTheme.typography.bodySmall,
                        color = labelColor,
                    )
                }
            }
        }

        TimelineTimedItems(
            entries, hours.first, hourHeight, item,
            Modifier.matchParentSize().padding(start = gutter),
        )

        if (currentTime != null && markerY != null) {
            val dark = isSystemInDarkTheme()
            val markerColor = if (dark) Color(0xFFFF9297) else Color(0xFFD4242F)
            HorizontalDivider(
                Modifier.padding(start = gutter).offset(y = markerY),
                thickness = 2.dp,
                color = markerColor.copy(alpha = 0.55f),
            )
            Box(
                Modifier.width(gutter).height(TimeLabelHeight)
                    .offset(y = markerY - TimeLabelHeight / 2).padding(end = 6.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    currentTime.format(TimeFormat),
                    modifier = Modifier.background(markerColor, CircleShape).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (dark) Color(0xFF3A0F12) else Color.White,
                )
            }
        }
    }
}

@Composable
private fun TimelineTimedItems(
    entries: List<DayTimelineEntry>,
    firstHour: Int,
    hourHeight: Dp,
    item: @Composable (DayTimelineEntry, Modifier) -> Unit,
    modifier: Modifier,
) {
    val placements = remember(entries, firstHour, hourHeight) {
        val laneEnds = mutableListOf<Dp>()
        entries.map { entry ->
            val time = checkNotNull(entry.start)
            val start = timelineTimePosition(time, hourHeight, firstHour)
            val end = entry.end
            val height = when {
                end != null -> (timelineTimePosition(end, hourHeight, firstHour) - start).coerceAtLeast(MinIntervalHeight)
                entry.completion != null -> TimedTaskHeight
                else -> PointHeight
            }
            val top = if (end == null) start - height / 2 else start
            val freeLane = laneEnds.indexOfFirst { it <= top }
            val lane = if (freeLane < 0) {
                laneEnds.add(top + height + 2.dp)
                laneEnds.lastIndex
            } else {
                laneEnds[freeLane] = top + height + 2.dp
                freeLane
            }
            TimedItemPlacement(entry, top, height, lane)
        }
    }
    val laneCount = placements.maxOf { it.lane } + 1
    val inset = 7.dp
    val gap = 4.dp

    BoxWithConstraints(modifier) {
        val available = (maxWidth - inset * 2).coerceAtLeast(0.dp)
        val laneWidth = if (laneCount == 1) available else ((available - gap) / 2).coerceAtLeast(132.dp)
        val contentWidth = laneWidth * laneCount + gap * (laneCount - 1) + inset * 2
        val contentHeight = maxHeight
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            Box(Modifier.width(contentWidth).height(contentHeight)) {
                for ((entry, top, height, lane) in placements) {
                    key(entry.key) {
                        item(
                            entry,
                            Modifier.offset(x = inset + (laneWidth + gap) * lane, y = top)
                                .width(laneWidth).height(height),
                        )
                    }
                }
            }
        }
    }
}

private data class TimedItemPlacement(val entry: DayTimelineEntry, val top: Dp, val height: Dp, val lane: Int)

internal fun timelineHours(entries: List<DayTimelineEntry>): IntRange? {
    val first = entries.minOfOrNull { checkNotNull(it.start).hour } ?: return null
    val lastMinute = entries.maxOf { (it.end ?: checkNotNull(it.start)).toSecondOfDay() / 60 }
    val last = (lastMinute + MinutesInHour - 1) / MinutesInHour
    return first..last
}

private fun timelineGridHeight(hours: IntRange, hourHeight: Dp): Dp =
    TickInset + hourHeight * (hours.last - hours.first) + MinIntervalHeight + 6.dp

internal fun timelineTimePosition(time: LocalTime, hourHeight: Dp, firstHour: Int = 0): Dp =
    TickInset + hourHeight * (time.hour - firstHour + time.minute / MinutesInHour.toFloat())

internal fun timelineZoomScrollOffset(
    scrollOffset: Float,
    focusY: Float,
    tickInset: Float,
    scaleRatio: Float,
    maxScroll: Float,
    minScroll: Float = 0f,
): Float {
    val timePosition = scrollOffset + focusY - tickInset
    return (timePosition * scaleRatio + tickInset - focusY).coerceIn(minScroll, maxScroll)
}


@Composable
private fun timelineAccent(task: Boolean): Color {
    val dark = isSystemInDarkTheme()
    return if (task) {
        if (dark) Color(0xFF71D6B3) else Color(0xFF23956F)
    } else {
        if (dark) Color(0xFF92C4FF) else Color(0xFF4080D1)
    }
}

@Composable
private fun TimelineItem(
    entry: DayTimelineEntry,
    canComplete: Boolean,
    canOpen: Boolean,
    onComplete: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val task = entry.location as? TaskLocation
    val start = entry.start
    val end = entry.end
    val accent = timelineAccent(task = task != null)

    if (task == null && start != null && end == null) {
        Row(
            modifier.clickable(enabled = canOpen, role = Role.Button, onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(Modifier.size(10.dp).background(accent, CircleShape))
            Text(
                "${start.format(TimeFormat)} ${entry.title}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }

    val shape = RoundedCornerShape(8.dp)
    val background = if (start == null) colors.surfaceContainer else accent.copy(alpha = 0.15f)
    Row(
        modifier.clip(shape).background(background).drawBehind {
            if (start != null) {
                val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - 4.dp.toPx()
                drawRect(accent, topLeft = Offset(x, 0f), size = size.copy(width = 4.dp.toPx()))
            }
        }.padding(start = if (start != null) 6.dp else 0.dp),
        verticalAlignment = if (end == null) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (task != null) {
            val completeLabel = stringResource(R.string.vault_task_complete, task.sourceText)
            Checkbox(
                checked = false,
                onCheckedChange = { onComplete() },
                enabled = canComplete,
                colors = CheckboxDefaults.colors(uncheckedColor = accent),
                modifier = Modifier.size(width = 40.dp, height = TimedTaskHeight)
                    .semantics { contentDescription = completeLabel },
            )
        }

        Box(
            Modifier.weight(1f).fillMaxSize().clickable(enabled = canOpen, role = Role.Button, onClick = onOpen)
                .padding(start = if (task == null) 8.dp else 0.dp, end = 8.dp, top = if (end == null) 0.dp else 7.dp),
            contentAlignment = if (end == null) Alignment.CenterStart else Alignment.TopStart,
        ) {
            Column {
                val title = if (start != null && end == null && start.minute != 0) {
                    "${start.format(TimeFormat)} ${entry.title}"
                } else {
                    entry.title
                }
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (start != null && end != null) {
                    Text(
                        "${start.format(TimeFormat)} – ${end.format(TimeFormat)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Preview(name = "Light", widthDp = 393, heightDp = 880, locale = "ja")
@Preview(name = "Dark", widthDp = 393, heightDp = 880, locale = "ja", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VaultDayTimelinePreview() {
    val date = LocalDate.of(2026, 11, 25)
    val body = """
        - [ ] 08:00 洗濯する
        08:45 電車出発
        09:00-10:30 講義
        - [ ] 11:00-12:00 講義内容を復習する
        13:00-14:30 ゼミ
        - [ ] 15:00-17:00 レポートを書く
        18:00 友人と待ち合わせ
        - [ ] メールを返信する
    """.trimIndent()
    val entries = DailyNoteBody("Daily/$date.md", body).toDayTimelineEntries(date)
    TaskappTheme {
        DayTimeline(date, date.atStartOfDay(), entries, loading = false) { entry, modifier ->
            TimelineItem(entry, canComplete = true, canOpen = true, onComplete = {}, onOpen = {}, modifier = modifier)
        }
    }
}
