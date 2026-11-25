package com.example.task_app


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberOverscrollEffect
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
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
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
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

private const val CalendarMaxYear = 9999
private const val CalendarMonthCount = CalendarMaxYear * 12
private const val DaysPerWeek = 7
internal val calendarDateRange = LocalDate.of(1, 1, 1)..LocalDate.of(CalendarMaxYear, 12, 31)
private val firstCalendarDay = calendarDateRange.start.toEpochDay()
private val lastCalendarDay = calendarDateRange.endInclusive.toEpochDay()

// Kept compact so the month grid stays short and leaves room for the editor above it.
private val CalendarDayMinHeight = 46.dp
private val CalendarWeekdayVerticalPadding = 6.dp

// The weekday labels stay quieter than the day numbers, so the month reads at a glance without the
// header competing with the dates.
private const val CalendarWeekdayLabelAlpha = 0.7f

// The selected day is a filled circle around the number instead of a tinted cell.
private val CalendarDayNumberSize = 32.dp

// Every day reserves the same marker height so the day numbers share a baseline.
private val CalendarDayMarkerSize = 5.dp
private val CalendarDayMarkerTopGap = 2.dp
private val CalendarDayMarkerSpacing = 3.dp

// Keep the markers away from the bottom of the week row.
private val CalendarDayBottomInset = 4.dp
private val calendarWeekdayLabels = (listOf(DayOfWeek.SUNDAY) + DayOfWeek.entries.take(6))
    .map { it.getDisplayName(TextStyle.SHORT, Locale.JAPANESE) }

@Composable
internal fun VaultCalendar(
    taskDates: Set<LocalDate>,
    eventDates: Set<LocalDate>,
    selectedDate: LocalDate,
    today: LocalDate,
    busy: Boolean,
    keepEnabledIconColor: Boolean,
    compact: Boolean,
    active: Boolean,
    calendarJumpRequest: Int,
    horizontalOverscrollEnabled: Boolean = true,
    onSelect: (LocalDate) -> Unit,
) {
    val interactive = !busy && active
    val horizontalOverscrollEffect = if (horizontalOverscrollEnabled) rememberOverscrollEffect() else null
    if (compact) {
        val selectedIndex = (selectedDate.toEpochDay() - firstCalendarDay).toInt()
        val stripState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
        LaunchedEffect(selectedDate, active, calendarJumpRequest) {
            if (active) stripState.animateScrollToItem(selectedIndex) else stripState.scrollToItem(selectedIndex)
        }
        val visibleMonth by remember(stripState, selectedDate) {
            derivedStateOf {
                val layout = stripState.layoutInfo
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                val centerItem = layout.visibleItemsInfo.firstOrNull { item ->
                    center >= item.offset && center < item.offset + item.size
                }
                val centerDay = centerItem?.let { firstCalendarDay + it.index - DaysPerWeek / 2 }
                    ?: selectedDate.toEpochDay()
                YearMonth.from(LocalDate.ofEpochDay(centerDay.coerceIn(firstCalendarDay, lastCalendarDay)))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text(
                text = stringResource(R.string.vault_calendar_month, visibleMonth.year, visibleMonth.monthValue),
                modifier = Modifier.padding(bottom = 2.dp).semantics { heading() },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyRow(
                state = stripState,
                modifier = Modifier.fillMaxWidth(),
                userScrollEnabled = interactive,
                overscrollEffect = horizontalOverscrollEffect,
            ) {
                // Three empty slots at either end allow even the first and last dates to be centered.
                items((lastCalendarDay - firstCalendarDay).toInt() + DaysPerWeek) { index ->
                    val epochDay = firstCalendarDay + index - DaysPerWeek / 2
                    Box(Modifier.fillParentMaxWidth(1f / DaysPerWeek)) {
                        if (epochDay in firstCalendarDay..lastCalendarDay) {
                            val date = LocalDate.ofEpochDay(epochDay)
                            CalendarDay(
                                date = date,
                                today = today,
                                hasTasks = date in taskDates,
                                hasEvents = date in eventDates,
                                isSelected = date == selectedDate,
                                enabled = interactive,
                                showWeekday = true,
                                onClick = { onSelect(date) },
                            )
                        }
                    }
                }
            }
        }
    } else {
        val selectedMonthPage = calendarPageFor(selectedDate.year, selectedDate.monthValue)
        val pagerState = rememberPagerState(initialPage = selectedMonthPage) { CalendarMonthCount }
        val inactiveMonthPage = selectedMonthPage.takeUnless { active }
        LaunchedEffect(inactiveMonthPage, calendarJumpRequest) {
            if (inactiveMonthPage != null || calendarJumpRequest != 0) {
                pagerState.scrollToPage(selectedMonthPage)
            }
        }
        Column {
            CalendarMonthHeader(
                pagerState = pagerState,
                busy = !interactive,
                keepEnabledIconColor = keepEnabledIconColor && active,
            )
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                userScrollEnabled = interactive,
                overscrollEffect = horizontalOverscrollEffect,
            ) { monthPage ->
                CalendarMonth(
                    month = calendarMonthAt(monthPage),
                    today = today,
                    taskDates = taskDates,
                    eventDates = eventDates,
                    selectedDate = selectedDate,
                    daysEnabled = interactive,
                ) { date ->
                    if (!pagerState.isScrollInProgress && pagerState.settledPage == monthPage) {
                        onSelect(date)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthHeader(
    pagerState: PagerState,
    busy: Boolean,
    keepEnabledIconColor: Boolean,
) {
    val coroutineScope = rememberCoroutineScope()
    val page = pagerState.currentPage
    val month = calendarMonthAt(page)
    val scrolling = pagerState.isScrollInProgress
    val canNavigate = !busy && !scrolling
    val iconColors = IconButtonDefaults.iconButtonColors()
    val navigationIconColors = if (keepEnabledIconColor && !scrolling) {
        iconColors.copy(disabledContentColor = iconColors.contentColor)
    } else {
        iconColors
    }
    val hasPreviousMonth = page > 0
    val hasNextMonth = page < pagerState.pageCount - 1
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { coroutineScope.launch { pagerState.animateScrollToPage(page - 1) } },
            enabled = canNavigate && hasPreviousMonth,
            colors = if (hasPreviousMonth) navigationIconColors else iconColors,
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
        }
        IconButton(
            onClick = { coroutineScope.launch { pagerState.animateScrollToPage(page + 1) } },
            enabled = canNavigate && hasNextMonth,
            colors = if (hasNextMonth) navigationIconColors else iconColors,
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
    taskDates: Set<LocalDate>,
    eventDates: Set<LocalDate>,
    selectedDate: LocalDate,
    daysEnabled: Boolean,
    onSelect: (LocalDate) -> Unit,
) {
    val firstDayOffset = month.atDay(1).dayOfWeek.value % DaysPerWeek
    val dayCount = month.lengthOfMonth()
    val weekCount = (firstDayOffset + dayCount + DaysPerWeek - 1) / DaysPerWeek
    val weekdayColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = CalendarWeekdayLabelAlpha)
    val weekdayStyle = MaterialTheme.typography.labelMedium

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            for (label in calendarWeekdayLabels) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f).padding(vertical = CalendarWeekdayVerticalPadding),
                    style = weekdayStyle,
                    color = weekdayColor,
                    textAlign = TextAlign.Center,
                )
            }
        }
        for (week in 0 until weekCount) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (column in 0 until DaysPerWeek) {
                    val day = week * DaysPerWeek + column - firstDayOffset + 1
                    Box(Modifier.weight(1f).heightIn(min = CalendarDayMinHeight)) {
                        if (day in 1..dayCount) {
                            val date = month.atDay(day)
                            CalendarDay(
                                date = date,
                                today = today,
                                hasTasks = date in taskDates,
                                hasEvents = date in eventDates,
                                isSelected = date == selectedDate,
                                enabled = daysEnabled,
                                onClick = { onSelect(date) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDay(
    date: LocalDate,
    today: LocalDate,
    hasTasks: Boolean,
    hasEvents: Boolean,
    isSelected: Boolean,
    enabled: Boolean,
    showWeekday: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    // Suppresses the ripple as well as the state layer it leaves behind, so a tap shows nothing but
    // the selected circle moving to the tapped day.
    val interactionSource = remember { MutableInteractionSource() }
    val isToday = date == today
    val todayLabel = if (isToday) stringResource(R.string.vault_calendar_today) else null
    val tasksLabel = if (hasTasks) stringResource(R.string.vault_calendar_has_tasks) else null
    val eventsLabel = if (hasEvents) stringResource(R.string.vault_calendar_has_events) else null
    val dateLabel = calendarDateLabel(date)
    val stateLabels = listOfNotNull(todayLabel, tasksLabel, eventsLabel)
    // Only the selected day is filled, and it is a circle around the number rather than the whole
    // cell, so the ruled grid lines stay visible while a day is highlighted.
    val selection = if (isSelected) {
        Modifier.clip(CircleShape).background(colors.primary)
    } else {
        Modifier
    }
    val contentColor = when {
        isSelected -> colors.onPrimary
        isToday -> colors.primary
        else -> colors.onSurface
    }
    val markerColor = if (isSelected) colors.primary else contentColor
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = CalendarDayMinHeight)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(bottom = CalendarDayBottomInset)
            .clearAndSetSemantics {
                contentDescription = dateLabel
                selected = isSelected
                if (stateLabels.isNotEmpty()) stateDescription = stateLabels.joinToString("、")
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (showWeekday) {
            Text(
                text = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.JAPANESE),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant.copy(alpha = CalendarWeekdayLabelAlpha),
            )
        }
        Box(
            modifier = Modifier.size(CalendarDayNumberSize).then(selection),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                color = if (!isSelected && date.isBefore(today)) {
                    contentColor.copy(alpha = contentColor.alpha * 0.6f)
                } else {
                    contentColor
                },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
        }
        Row(
            modifier = Modifier
                .padding(top = CalendarDayMarkerTopGap)
                .height(CalendarDayMarkerSize),
            horizontalArrangement = Arrangement.spacedBy(CalendarDayMarkerSpacing),
        ) {
            if (hasTasks) {
                Box(
                    Modifier.size(CalendarDayMarkerSize).border(1.dp, markerColor, CircleShape),
                )
            }
            if (hasEvents) {
                Box(
                    Modifier.size(CalendarDayMarkerSize).background(markerColor, CircleShape),
                )
            }
        }
    }
}

@Composable
internal fun calendarDateLabel(date: LocalDate): String =
    stringResource(R.string.vault_calendar_date, date.year, date.monthValue, date.dayOfMonth)




