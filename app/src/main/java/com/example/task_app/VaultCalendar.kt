package com.example.task_app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

private const val CalendarMonthCount = 9999 * 12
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
    val firstDayOffset = month.atDay(1).dayOfWeek.value % 7
    val monthLength = month.lengthOfMonth()
    val weekCount = (firstDayOffset + monthLength + 6) / 7
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (label in calendarWeekdayLabels) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        repeat(weekCount) { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(7) { weekday ->
                    val day = week * 7 + weekday - firstDayOffset + 1
                    val cell = Modifier.weight(1f)
                    if (day in 1..monthLength) {
                        val date = month.atDay(day)
                        CalendarDay(
                            date = date,
                            today = date == today,
                            hasNote = date in noteDates,
                            isSelected = date == selectedDate,
                            enabled = daysEnabled,
                            modifier = cell,
                            onClick = { onSelect(date) },
                        )
                    } else {
                        Box(cell)
                    }
                }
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
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val todayLabel = if (today) stringResource(R.string.vault_calendar_today) else null
    val dateLabel = calendarDateLabel(date)
    val todayBorder = if (today && !isSelected) Modifier.border(1.dp, colors.primary, shape) else Modifier
    // Notes are highlighted with a muted tint of primaryContainer so that the selected day and today
    // keep the visual emphasis, while days with notes stay noticeable at a glance.
    val noteContainerColor = lerp(colors.surface, colors.primaryContainer, NoteContainerFraction)
    val containerColor = when {
        isSelected -> colors.primary
        hasNote -> noteContainerColor
        else -> colors.surface
    }
    val contentColor = if (isSelected) colors.onPrimary else colors.onSurfaceVariant
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(containerColor)
            .then(todayBorder)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                selected = isSelected
                if (todayLabel != null) stateDescription = todayLabel
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = date.dayOfMonth.toString(),
            modifier = Modifier.clearAndSetSemantics { contentDescription = dateLabel },
            color = contentColor,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (hasNote || today || isSelected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
internal fun calendarDateLabel(date: LocalDate): String =
    stringResource(R.string.vault_calendar_date, date.year, date.monthValue, date.dayOfMonth)




