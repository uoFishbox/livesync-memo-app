package com.example.task_app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun VaultEditor(path: String, note: Note?, loading: Boolean, model: VaultViewModel) {
    val edit = model.edit
    var confirmDiscard by rememberSaveable(path) { mutableStateOf(false) }
    val goBack = {
        if (edit == null) model.open(null) else confirmDiscard = true
    }
    BackHandler {
        if (!model.busy) goBack()
    }

    val colors = MaterialTheme.colorScheme
    VaultLayout(
        title = stringResource(R.string.vault_edit_title),
        error = model.error,
        onBack = goBack,
        backEnabled = !model.busy,
        action = {
            if (edit != null) {
                Button(onClick = model::save, enabled = !model.busy, modifier = Modifier.padding(end = 12.dp)) {
                    Text(stringResource(if (model.busy) R.string.vault_saving else R.string.vault_save))
                }
            }
        },
    ) { modifier ->
        Column(
            modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorHeader(path, note, hasEdit = edit != null)
            when {
                note?.issue == CONFLICT && edit == null -> ConflictPanel(note, model, Modifier.weight(1f))
                note != null || edit != null -> {
                    OutlinedTextField(
                        value = edit?.body ?: note?.body.orEmpty(),
                        onValueChange = { model.edit(note, path, it) },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        label = { Text(stringResource(R.string.vault_markdown)) },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        shape = MaterialTheme.shapes.large,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.surface,
                            unfocusedContainerColor = colors.surface,
                            disabledContainerColor = colors.surface,
                            unfocusedBorderColor = colors.outlineVariant,
                        ),
                        enabled = !model.busy,
                    )
                    if (note?.issue == REJECTED || note?.issue == COUCH_CONFLICT) {
                        OutlinedButton(onClick = { model.retry(note) }, enabled = !model.busy) {
                            Text(stringResource(R.string.vault_retry))
                        }
                    }
                }
                loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    VaultLoading(stringResource(R.string.vault_loading_notes))
                }
                else -> Text(stringResource(R.string.vault_note_removed), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    if (confirmDiscard && edit != null) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.vault_discard_title)) },
            text = { Text(stringResource(R.string.vault_discard_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    model.open(null)
                }) {
                    Text(stringResource(R.string.vault_discard), color = colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.vault_cancel)) }
            },
        )
    }
}

@Composable
private fun EditorHeader(path: String, note: Note?, hasEdit: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            path.noteFolder().ifEmpty { stringResource(R.string.vault_root_folder) },
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            path.noteTitle(),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val statusLabel = when {
            hasEdit -> R.string.vault_edit_unsaved
            note != null -> noteStatusLabel(note.issue, note.draft != null)
            else -> null
        }
        if (statusLabel != null) {
            Text(
                stringResource(statusLabel),
                style = MaterialTheme.typography.labelLarge,
                color = if (!hasEdit && note?.issue != null) colors.error else colors.primary,
            )
        }
        when (note?.issue) {
            REJECTED -> VaultError(stringResource(R.string.vault_note_rejected_hint))
            COUCH_CONFLICT -> VaultError(stringResource(R.string.vault_note_couch_conflict_hint))
        }
    }
}

@Composable
private fun ConflictPanel(note: Note, model: VaultViewModel, modifier: Modifier) {
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(R.string.vault_note_conflict_hint), style = MaterialTheme.typography.bodyMedium)
        }
        item {
            Button(
                onClick = { model.resolve(note, true) },
                enabled = !model.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (note.remoteBody == null) R.string.vault_restore_draft else R.string.vault_keep_draft))
            }
            OutlinedButton(
                onClick = { model.resolve(note, false) },
                enabled = !model.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (note.remoteBody == null) R.string.vault_accept_deletion else R.string.vault_accept_remote,
                    ),
                )
            }
        }
        item { VersionText(stringResource(R.string.vault_base_version), note.baseBody) }
        item { VersionText(stringResource(R.string.vault_draft_version), note.draft) }
        item { VersionText(stringResource(R.string.vault_remote_version), note.remoteBody) }
    }
}

@Composable
private fun VersionText(label: String, body: String?) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            SelectionContainer {
                Text(
                    body ?: stringResource(R.string.vault_no_version),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
    }
}
