package com.example.task_app

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.task_app.ui.theme.TaskappTheme
import java.util.Date

@Composable
internal fun VaultOverview(
    directory: String,
    status: RemoteSyncStatus,
    uploadStatus: UploadSyncStatus,
    lastRemoteCheckAt: Long?,
    notes: List<Note>?,
    error: String?,
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val search = query.trim()
    val shownNotes = remember(notes, search) {
        if (search.isEmpty()) notes else notes?.filter { it.path.contains(search, ignoreCase = true) }
    }
    val awaitingFirstReceive = notes.isNullOrEmpty() && lastRemoteCheckAt == null
    val colors = MaterialTheme.colorScheme
    VaultLayout(
        title = stringResource(R.string.vault_title),
        error = error,
        action = {
            IconButton(onClick = onSettings, modifier = Modifier.padding(end = 8.dp)) {
                Icon(
                    painterResource(R.drawable.ic_vault_settings),
                    contentDescription = stringResource(R.string.vault_sync_settings),
                    tint = colors.primary,
                )
            }
        },
    ) { modifier ->
        LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                SyncSummary(directory, status, uploadStatus, lastRemoteCheckAt, notes)
            }
            item {
                NoteSearch(query, onQueryChange = { query = it })
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            if (search.isEmpty()) R.string.vault_notes_heading else R.string.vault_search_results,
                        ),
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (shownNotes != null) {
                        Text(
                            stringResource(R.string.vault_note_count, shownNotes.size),
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            when {
                shownNotes == null || (awaitingFirstReceive && status !is RemoteSyncStatus.Retrying) -> item {
                    VaultLoading(
                        stringResource(R.string.vault_loading_notes),
                        Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    )
                }
                shownNotes.isEmpty() && !awaitingFirstReceive -> item { EmptyNotes(search.isNotEmpty()) }
                else -> items(shownNotes, key = { it.path }) { note ->
                    NoteRow(note, onClick = { onOpen(note.path) })
                }
            }
        }
    }
}

@Composable
private fun SyncSummary(
    directory: String,
    status: RemoteSyncStatus,
    uploadStatus: UploadSyncStatus,
    lastRemoteCheckAt: Long?,
    notes: List<Note>?,
) {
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
    val (pending, conflicts, rejected) = remember(notes) {
        Triple(
            notes.orEmpty().count { it.draftId != null && it.issue == null },
            notes.orEmpty().count { it.issue == CONFLICT || it.issue == COUCH_CONFLICT },
            notes.orEmpty().count { it.issue == REJECTED },
        )
    }
    val uploadLabel = when {
        uploadStatus == UploadSyncStatus.Sending && pending > 0 ->
            stringResource(R.string.vault_upload_sending_count, pending)
        uploadStatus == UploadSyncStatus.Sending -> stringResource(R.string.vault_upload_sending)
        notes == null -> stringResource(R.string.vault_upload_checking)
        pending > 0 -> stringResource(R.string.vault_upload_pending_count, pending)
        conflicts > 0 || rejected > 0 -> stringResource(R.string.vault_upload_attention)
        else -> stringResource(R.string.vault_upload_clear)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.vault_sync_folder), style = typography.labelMedium)
                Text(
                    directory.ifEmpty { stringResource(R.string.vault_all_folders) },
                    style = typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(receiveLabel, style = typography.titleSmall)
                when (status) {
                    RemoteSyncStatus.Checking, RemoteSyncStatus.Listing ->
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    is RemoteSyncStatus.Applying ->
                        LinearProgressIndicator(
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
                val context = LocalContext.current
                val checkLabel = if (lastRemoteCheckAt == null) {
                    stringResource(R.string.vault_receive_never_checked)
                } else {
                    val checked = Date(lastRemoteCheckAt)
                    stringResource(
                        R.string.vault_receive_last_check,
                        DateFormat.getMediumDateFormat(context).format(checked),
                        DateFormat.getTimeFormat(context).format(checked),
                    )
                }
                Text(checkLabel, style = typography.bodySmall)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(uploadLabel, style = typography.titleSmall)
                if (uploadStatus is UploadSyncStatus.Failed && pending > 0) {
                    Text(
                        stringResource(
                            if (uploadStatus.retryable) R.string.vault_upload_retry
                            else R.string.vault_upload_failed,
                            stringResource(uploadStatus.failure.label()),
                        ),
                        style = typography.bodySmall,
                    )
                }
                val issues = listOfNotNull(
                    if (conflicts > 0) stringResource(R.string.vault_upload_conflicts, conflicts) else null,
                    if (rejected > 0) stringResource(R.string.vault_upload_rejected, rejected) else null,
                )
                if (issues.isNotEmpty()) {
                    Text(issues.joinToString(" · "), style = typography.bodySmall)
                }
            }
        }
    }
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
private fun NoteSearch(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        label = { Text(stringResource(R.string.vault_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        leadingIcon = { Icon(painterResource(R.drawable.ic_vault_search), contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        painterResource(R.drawable.ic_vault_close),
                        contentDescription = stringResource(R.string.vault_clear_search),
                    )
                }
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
            unfocusedBorderColor = colors.outlineVariant,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    )
}

@Composable
private fun NoteRow(note: Note, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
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
                val statusLabel = note.statusLabel()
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

@Composable
private fun EmptyNotes(searching: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(if (searching) R.drawable.ic_vault_search else R.drawable.ic_vault_note),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.size(32.dp),
        )
        Text(
            stringResource(if (searching) R.string.vault_no_results else R.string.vault_no_notes),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        if (searching) {
            Text(
                stringResource(R.string.vault_no_results_hint),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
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
internal fun Note.statusLabel(): Int = when {
    issue == CONFLICT -> R.string.vault_note_conflict
    issue == COUCH_CONFLICT -> R.string.vault_note_couch_conflict
    issue == REJECTED -> R.string.vault_note_rejected
    draft != null -> R.string.vault_note_pending
    else -> R.string.vault_note_synced
}

@Preview(showBackground = true, widthDp = 393, heightDp = 780)
@Composable
private fun VaultOverviewPreview() {
    TaskappTheme {
        VaultOverview(
            directory = "Daily",
            status = RemoteSyncStatus.Applying(completed = 3, total = 8),
            uploadStatus = UploadSyncStatus.Idle,
            lastRemoteCheckAt = 1795219200000L,
            notes = listOf(
                Note("preview", "Daily/2026-11-21.md"),
                Note("preview", "Daily/2026-11-20.md"),
                Note("preview", "Daily/2026-11-19.md", draft = "Sample draft", draftId = "demo"),
                Note("preview", "Daily/2026-11-18.md", issue = CONFLICT),
                Note("preview", "Daily/2026-11-17.md"),
            ),
            error = null,
            onOpen = {},
            onSettings = {},
        )
    }
}
