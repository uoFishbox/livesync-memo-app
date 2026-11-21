package com.example.task_app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun VaultEditor(path: String, note: Note?, loading: Boolean, model: VaultViewModel) {
    val edit = model.edit?.takeIf { it.path == path }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            loading && edit == null -> VaultLoading(
                stringResource(R.string.vault_loading_notes), Modifier.fillMaxWidth(),
            )
            note == null && edit == null -> Text(
                stringResource(R.string.vault_note_removed), style = MaterialTheme.typography.bodyMedium,
            )
            else -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EditorHeader(path, note, hasEdit = edit != null, modifier = Modifier.weight(1f))
                    if (edit != null) {
                        Button(onClick = model::save, enabled = !model.busy) {
                            Text(stringResource(if (model.busy) R.string.vault_saving else R.string.vault_save))
                        }
                    }
                }
                val bodyModifier = Modifier.fillMaxWidth().height(320.dp)
                if (note?.issue == CONFLICT && edit == null) {
                    ConflictPanel(note, model, bodyModifier)
                } else {
                    CodeMirrorEditor(
                        note = note,
                        edit = edit,
                        onEdit = { source, body -> model.edit(source, path, body) },
                        modifier = bodyModifier.clip(MaterialTheme.shapes.large),
                    )
                    if (note?.issue == REJECTED || note?.issue == COUCH_CONFLICT) {
                        OutlinedButton(onClick = { model.retry(note) }, enabled = !model.busy && edit == null) {
                            Text(stringResource(R.string.vault_retry))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorHeader(path: String, note: Note?, hasEdit: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
