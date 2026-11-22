package com.example.task_app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.launch

private const val CalendarMonthCount = 9999 * 12
private const val DaysPerWeek = 7
private const val NoteContainerFraction = 0.45f
private val calendarWeekdayLabels = (listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.take(6))
    .map { it.getDisplayName(TextStyle.SHORT, Locale.JAPANESE) }

@Composable
internal fun VaultCalendar(
    noteDates: Set<LocalDate>,
    selectedDate: LocalDate,
    today: LocalDate,
    busy: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = (selectedDate.year - 1) * 12 + selectedDate.monthValue - 1,
    ) { CalendarMonthCount }
    Column {
        CalendarMonthHeader(pagerState, busy)
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(),
            userScrollEnabled = !busy,
        ) { monthPage ->
            CalendarMonth(
                month = calendarMonthAt(monthPage),
                today = today,
                noteDates = noteDates,
                selectedDate = selectedDate,
                daysEnabled = !busy,
            ) { date ->
                if (!pagerState.isScrollInProgress && pagerState.settledPage == monthPage) {
                    onSelect(date)
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthHeader(pagerState: PagerState, busy: Boolean) {
    val coroutineScope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val month = calendarMonthAt(page)
    val canNavigate = !busy && !pagerState.isScrollInProgress

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { coroutineScope.launch { pagerState.animateScrollToPage(page - 1) } },
            enabled = canNavigate && page > 0,
        ) {
            Icon(
                painterResource(R.drawable.ic_vault_chevron),
                contentDescription = stringResource(R.string.vault_calendar_previous_month),
                modifier = Modifier.rotate(180f),
            )
        }
        Text(
            text = stringResource(R.string.vault_calendar_month, month.year, month.monthValue),
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        IconButton(
            onClick = { coroutineScope.launch { pagerState.animateScrollToPage(page + 1) } },
            enabled = canNavigate && page < pagerState.pageCount - 1,
        ) {
            Icon(
                painterResource(R.drawable.ic_vault_chevron),
                contentDescription = stringResource(R.string.vault_calendar_next_month),
            )
        }
    }
}

private fun calendarMonthAt(page: Int): YearMonth =
    YearMonth.of(page / 12 + 1, page % 12 + 1)

@Composable
private fun CalendarMonth(
    month: YearMonth,
    today: LocalDate,
    noteDates: Set<LocalDate>,
    selectedDate: LocalDate,
    daysEnabled: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    val firstDayOffset = month.atDay(1).dayOfWeek.value % DaysPerWeek
    val weekdayColor = MaterialTheme.colorScheme.onSurfaceVariant
    val weekdayStyle = MaterialTheme.typography.labelMedium

    Layout(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        content = {
            for (label in calendarWeekdayLabels) {
                Text(
                    text = label,
                    modifier = Modifier.padding(vertical = 8.dp),
                    style = weekdayStyle,
                    color = weekdayColor,
                    textAlign = TextAlign.Center,
                )
            }
            for (day in 1..month.lengthOfMonth()) {
                val date = month.atDay(day)
                CalendarDay(
                    date = date,
                    today = date == today,
                    hasNote = date in noteDates,
                    isSelected = date == selectedDate,
                    enabled = daysEnabled,
                    onClick = { onSelect(date) },
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val rowSpacing = 4.dp.roundToPx()
        val columnSpacing = minOf(rowSpacing, width / (DaysPerWeek - 1))
        val cellsWidth = width - columnSpacing * (DaysPerWeek - 1)
        val columnWidth = (cellsWidth.toFloat() / DaysPerWeek).roundToInt()
        val remainder = cellsWidth - columnWidth * DaysPerWeek
        val columnWidths = IntArray(DaysPerWeek)
        val columnOffsets = IntArray(DaysPerWeek)
        for (column in 0 until DaysPerWeek) {
            // Distribute rounding pixels as equal-weight Row children do.
            columnWidths[column] = columnWidth + if (column < abs(remainder)) remainder.sign else 0
            if (column > 0) {
                columnOffsets[column] =
                    columnOffsets[column - 1] + columnWidths[column - 1] + columnSpacing
            }
        }

        // The weekday header occupies the first row. The first date can start later in its week.
        fun slotFor(index: Int) = if (index < DaysPerWeek) index else index + firstDayOffset

        val rowOffsets = IntArray(slotFor(measurables.lastIndex) / DaysPerWeek + 1)
        var currentRow = 0
        var rowHeight = 0
        var remainingHeight = constraints.maxHeight
        val placeables = measurables.mapIndexed { index, measurable ->
            val slot = slotFor(index)
            val row = slot / DaysPerWeek
            if (row != currentRow) {
                rowOffsets[row] = (rowOffsets[currentRow] + rowHeight + rowSpacing)
                    .coerceAtMost(constraints.maxHeight)
                if (constraints.hasBoundedHeight) {
                    remainingHeight = constraints.maxHeight - rowOffsets[row]
                }
                currentRow = row
                rowHeight = 0
            }
            val cellWidth = columnWidths[slot % DaysPerWeek]
            val placeable = measurable.measure(
                Constraints(
                    minWidth = cellWidth,
                    maxWidth = cellWidth,
                    maxHeight = remainingHeight,
                ),
            )
            rowHeight = maxOf(rowHeight, placeable.height)
            placeable
        }
        val height = constraints.constrainHeight(rowOffsets[currentRow] + rowHeight)
        layout(width, height) {
            placeables.forEachIndexed { index, placeable ->
                val slot = slotFor(index)
                placeable.placeRelative(columnOffsets[slot % DaysPerWeek], rowOffsets[slot / DaysPerWeek])
            }
        }
    }
}

@Composable
private fun CalendarDay(
    date: LocalDate,
    today: Boolean,
    hasNote: Boolean,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val todayLabel = if (today) stringResource(R.string.vault_calendar_today) else null
    val dateLabel = calendarDateLabel(date)
    val todayBorder = when {
        today && isSelected -> Modifier
            .padding(3.dp)
            .border(2.dp, colors.onPrimary, MaterialTheme.shapes.small)
        today -> Modifier.border(2.dp, colors.primary, shape)
        else -> Modifier
    }
    // Notes are highlighted with a muted tint of primaryContainer so that the selected day and today
    // keep the visual emphasis, while days with notes stay noticeable at a glance.
    val noteContainerColor = lerp(colors.surface, colors.primaryContainer, NoteContainerFraction)
    val containerColor = when {
        isSelected -> colors.primary
        hasNote -> noteContainerColor
        else -> colors.surface
    }
    val contentColor = when {
        isSelected -> colors.onPrimary
        today -> colors.primary
        else -> colors.onSurfaceVariant
    }
    Text(
        text = date.dayOfMonth.toString(),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(containerColor)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = dateLabel
                selected = isSelected
                if (todayLabel != null) stateDescription = todayLabel
            }
            .then(todayBorder)
            .wrapContentHeight(Alignment.CenterVertically),
        color = contentColor,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = if (today) FontWeight.ExtraBold else FontWeight.Normal,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun calendarDateLabel(date: LocalDate): String =
    stringResource(R.string.vault_calendar_date, date.year, date.monthValue, date.dayOfMonth)




