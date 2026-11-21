package com.example.task_app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.dp

@Composable
internal fun VaultEditor(path: String?, reset: Int, note: Note?, loading: Boolean, model: VaultViewModel) {
    val edit = model.edit?.takeIf { it.path == path }
    val hasNote = note != null || edit != null
    val conflict = note?.takeIf { it.issue == CONFLICT && edit == null }
    val document = if (path != null && hasNote && conflict == null) EditorDocument(path, reset) else null
    val removed = path != null && !hasNote && !loading
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasNote) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EditorStatus(note, hasEdit = edit != null, modifier = Modifier.weight(1f))
                if (edit != null) {
                    Button(onClick = model::save, enabled = !model.busy) {
                        Text(stringResource(if (model.busy) R.string.vault_saving else R.string.vault_save))
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CodeMirrorEditor(
                document = document,
                note = note,
                edit = edit,
                onEdit = model::edit,
                // Keep the last rendered note on screen while the next one loads.
                hidden = path == null || conflict != null || removed,
                modifier = Modifier.matchParentSize().clip(MaterialTheme.shapes.large),
            )
            when {
                path == null -> Unit
                removed -> Text(
                    stringResource(R.string.vault_note_removed), style = MaterialTheme.typography.bodyMedium,
                )
                conflict != null -> ConflictPanel(conflict, model, Modifier.fillMaxSize())
            }
        }
        if (note?.issue == REJECTED || note?.issue == COUCH_CONFLICT) {
            OutlinedButton(onClick = { model.retry(note) }, enabled = !model.busy && edit == null) {
                Text(stringResource(R.string.vault_retry))
            }
        }
    }
}

@Composable
private fun EditorStatus(note: Note?, hasEdit: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
