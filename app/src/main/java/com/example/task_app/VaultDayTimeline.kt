package com.example.task_app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private data class DayTimelineTask(
    val path: String,
    val list: NoteTaskList,
    val index: Int,
    val task: NoteTask,
)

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
        }.sortedWith(compareBy(nullsLast()) { entry: DayTimelineTask -> entry.task.dueAt })
    }
    val locale = LocalConfiguration.current.locales[0]
    val timeFormat = remember(locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale) }
    val listState = key(date) { rememberLazyListState() }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "title") {
            Text(
                stringResource(R.string.vault_timeline_title, calendarDateLabel(date)),
                modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            HorizontalDivider()
        }
        when {
            loading -> item(key = "loading") {
                VaultLoading(
                    stringResource(R.string.vault_tasks_loading),
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
            }
            entries.isEmpty() -> item(key = "empty") {
                Text(
                    stringResource(R.string.vault_timeline_empty),
                    modifier = Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> items(entries, key = { "${it.path}:${it.index}" }) { entry ->
                VaultTaskRow(
                    task = entry.task,
                    scheduledTime = entry.task.dueAt?.format(timeFormat),
                    onComplete = { onCompleteTask(entry.path, entry.list, entry.index) },
                    onOpenNote = { onOpenTask(TaskLocation(entry.path, entry.index, entry.task.sourceText)) },
                    canComplete = !busy && editedPath != entry.path,
                    canOpen = !busy,
                )
            }
        }
    }
}
