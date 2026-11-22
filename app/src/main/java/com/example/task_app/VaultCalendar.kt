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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.text.input.KeyboardType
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

private const val CalendarMaxYear = 9999
private const val CalendarMonthCount = CalendarMaxYear * 12
private const val DaysPerWeek = 7
private const val NoteContainerFraction = 0.45f

// Kept compact so the month grid stays short and leaves room for the editor above it.
private val CalendarDayMinHeight = 42.dp
private val CalendarWeekdayVerticalPadding = 6.dp
private val CalendarRowSpacing = 3.dp

// The task marker sits under the day number. Every cell reserves its space so the numbers of a row
// keep a shared baseline whether or not the day has tasks. It is a filled dot, so it stays a pixel
// smaller than the outlined marker it replaces.
private val CalendarTaskMarkerSize = 5.dp
private val CalendarTaskMarkerGap = 2.dp
private val calendarWeekdayLabels = (listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.take(6))
    .map { it.getDisplayName(TextStyle.SHORT, Locale.JAPANESE) }

@Composable
internal fun VaultCalendar(
    noteDates: Set<LocalDate>,
    taskDates: Set<LocalDate>,
    selectedDate: LocalDate,
    today: LocalDate,
    busy: Boolean,
    modifier: Modifier,
    onSelect: (LocalDate) -> Unit,
) {
    val pagerState = rememberPagerState(
        initialPage = calendarPageFor(selectedDate.year, selectedDate.monthValue),
    ) { CalendarMonthCount }
    Column(modifier) {
        CalendarMonthHeader(
            pagerState = pagerState,
            busy = busy,
            today = today,
            onGoToToday = { onSelect(today) },
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            userScrollEnabled = !busy,
        ) { monthPage ->
            CalendarMonth(
                month = calendarMonthAt(monthPage),
                today = today,
                noteDates = noteDates,
                taskDates = taskDates,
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
private fun CalendarMonthHeader(
    pagerState: PagerState,
    busy: Boolean,
    today: LocalDate,
    onGoToToday: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val month = calendarMonthAt(page)
    val canNavigate = !busy && !pagerState.isScrollInProgress
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }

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
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(
                        enabled = canNavigate,
                        onClickLabel = stringResource(R.string.vault_calendar_choose_month),
                        role = Role.Button,
                        onClick = { showMonthPicker = true },
                    )
                    .padding(horizontal = 8.dp)
                    .semantics { heading() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.vault_calendar_month, month.year, month.monthValue),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            IconButton(
                onClick = {
                    coroutineScope.launch {
                        pagerState.animateScrollToPage(calendarPageFor(today.year, today.monthValue))
                    }
                    onGoToToday()
                },
                enabled = canNavigate,
            ) {
                Icon(
                    painterResource(R.drawable.ic_vault_today),
                    contentDescription = stringResource(R.string.vault_calendar_go_to_today),
                )
            }
        }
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

    if (showMonthPicker) {
        CalendarMonthPicker(
            initialMonth = month,
            canNavigate = canNavigate,
            onDismiss = { showMonthPicker = false },
            onConfirm = { year, monthValue ->
                showMonthPicker = false
                coroutineScope.launch { pagerState.scrollToPage(calendarPageFor(year, monthValue)) }
            },
        )
    }
}

@Composable
private fun CalendarMonthPicker(
    initialMonth: YearMonth,
    canNavigate: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    var yearInput by rememberSaveable { mutableStateOf(initialMonth.year.toString()) }
    var month by rememberSaveable { mutableIntStateOf(initialMonth.monthValue) }
    var showYearList by rememberSaveable { mutableStateOf(false) }
    val year = yearInput.toIntOrNull()?.takeIf { it in 1..CalendarMaxYear }
    val dismiss: () -> Unit = {
        if (showYearList) showYearList = false else onDismiss()
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = {
            Text(
                stringResource(
                    if (showYearList) R.string.vault_calendar_choose_year else R.string.vault_calendar_choose_month,
                ),
            )
        },
        text = {
            if (showYearList) {
                CalendarYearGrid(year ?: initialMonth.year) { selectedYear ->
                    yearInput = selectedYear.toString()
                    showYearList = false
                }
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = yearInput,
                        onValueChange = { input ->
                            if (input.length <= 4 && input.all { it.isDigit() }) yearInput = input
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.vault_calendar_year)) },
                        trailingIcon = {
                            IconButton(onClick = { showYearList = true }) {
                                Icon(
                                    painterResource(R.drawable.ic_vault_chevron),
                                    contentDescription = stringResource(R.string.vault_calendar_choose_year),
                                    modifier = Modifier.rotate(90f),
                                )
                            }
                        },
                        isError = yearInput.isNotEmpty() && year == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    Column(
                        modifier = Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (firstMonth in 1..12 step 3) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (monthValue in firstMonth until firstMonth + 3) {
                                    CalendarPickerOption(
                                        label = stringResource(R.string.vault_calendar_month_number, monthValue),
                                        selected = month == monthValue,
                                        onSelect = { month = monthValue },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!showYearList) {
                Button(
                    enabled = canNavigate && year != null,
                    onClick = { year?.let { onConfirm(it, month) } },
                ) {
                    Text(stringResource(R.string.vault_calendar_go_to_month))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss) {
                Text(stringResource(if (showYearList) R.string.vault_back else R.string.vault_cancel))
            }
        },
    )
}

@Composable
private fun CalendarYearGrid(selectedYear: Int, onSelect: (Int) -> Unit) {
    val columns = 3
    val selectedRow = (selectedYear - 1) / columns
    val firstVisibleRow = (selectedRow - 2).coerceAtLeast(0)

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxWidth().heightIn(max = 256.dp).clipToBounds().selectableGroup(),
        state = rememberLazyGridState(initialFirstVisibleItemIndex = firstVisibleRow * columns),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(CalendarMaxYear) { index ->
            val year = index + 1
            CalendarPickerOption(
                label = stringResource(R.string.vault_calendar_year_number, year),
                selected = year == selectedYear,
                onSelect = { onSelect(year) },
            )
        }
    }
}

@Composable
private fun CalendarPickerOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val selectionBackground = if (selected) Modifier.background(colors.primary) else Modifier
    Box(
        modifier = modifier.heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .then(selectionBackground)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) colors.onPrimary else colors.onSurface,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }
}

private fun calendarPageFor(year: Int, month: Int): Int = (year - 1) * 12 + month - 1

private fun calendarMonthAt(page: Int): YearMonth =
    YearMonth.of(page / 12 + 1, page % 12 + 1)

@Composable
private fun CalendarMonth(
    month: YearMonth,
    today: LocalDate,
    noteDates: Set<LocalDate>,
    taskDates: Set<LocalDate>,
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
                    modifier = Modifier.padding(vertical = CalendarWeekdayVerticalPadding),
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
                    hasTasks = date in taskDates,
                    isSelected = date == selectedDate,
                    enabled = daysEnabled,
                    onClick = { onSelect(date) },
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val rowSpacing = CalendarRowSpacing.roundToPx()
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
    hasTasks: Boolean,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val todayLabel = if (today) stringResource(R.string.vault_calendar_today) else null
    val tasksLabel = if (hasTasks) stringResource(R.string.vault_calendar_has_tasks) else null
    val dateLabel = calendarDateLabel(date)
    val stateLabels = listOfNotNull(todayLabel, tasksLabel)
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
    // The marker under the day number is a filled dot in the same color as the day number, so it
    // follows the selected/today emphasis of the cell.
    val taskMarker = if (hasTasks) {
        Modifier.clip(CircleShape).background(contentColor)
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .heightIn(min = CalendarDayMinHeight)
            .clip(shape)
            .background(containerColor)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = dateLabel
                selected = isSelected
                if (stateLabels.isNotEmpty()) stateDescription = stateLabels.joinToString("、")
            }
            .then(todayBorder),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = date.dayOfMonth.toString(),
                modifier = Modifier.fillMaxWidth(),
                color = contentColor,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (today) FontWeight.ExtraBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Box(
                modifier = Modifier
                    .padding(top = CalendarTaskMarkerGap)
                    .size(CalendarTaskMarkerSize)
                    .then(taskMarker),
            )
        }
    }
}

@Composable
internal fun calendarDateLabel(date: LocalDate): String =
    stringResource(R.string.vault_calendar_date, date.year, date.monthValue, date.dayOfMonth)




