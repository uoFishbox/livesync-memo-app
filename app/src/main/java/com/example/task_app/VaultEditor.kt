package com.example.task_app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
internal fun VaultEditor(
    path: String?,
    reset: Int,
    note: Note?,
    loading: Boolean,
    model: VaultViewModel,
    newNote: NewNoteActions?,
    taskToReveal: NoteLineLocation?,
    editorFocus: EditorFocus,
    editorInput: EditorInput,
    toolbarSwipeModifier: Modifier,
) {
    val edit = model.edit?.takeIf { it.path == path }
    val hasNote = note != null || edit != null
    val conflict = note?.takeIf { it.issue == CONFLICT && edit == null }
    val document = if (path != null && hasNote && conflict == null) EditorDocument(path, reset) else null
    val removed = path != null && !hasNote && !loading
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CodeMirrorEditor(
                document = document,
                note = note,
                editedBody = edit?.body,
                savedNote = model.savedNote,
                onEdit = model::edit,
                // Keep the last rendered note on screen while the next one loads.
                hidden = conflict != null || removed,
                // A day without a note keeps the toolbar, so its first item can create the note.
                noNote = path == null,
                insertionEnabled = !model.busy,
                newNote = newNote,
                taskToReveal = taskToReveal,
                editorFocus = editorFocus,
                editorInput = editorInput,
                toolbarSwipeModifier = toolbarSwipeModifier,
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
        // The note's sync state is not shown at all; only problems that need the user's attention
        // take room under the editor.
        if (path != null) {
            EditorProblems(note, saveError = model.saveError, modifier = Modifier.padding(top = 8.dp))
        }
        if (note?.issue == REJECTED || note?.issue == COUCH_CONFLICT) {
            OutlinedButton(
                onClick = { model.retry(note) },
                enabled = !model.busy && edit == null,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text(stringResource(R.string.vault_retry))
            }
        }
    }
}

/** Shows only what blocks editing (failed saves, rejected or conflicting notes) under the editor. */
@Composable
private fun EditorProblems(note: Note?, saveError: Int?, modifier: Modifier = Modifier) {
    val message = when {
        saveError != null -> saveError
        note?.issue == REJECTED -> R.string.vault_note_rejected_hint
        note?.issue == COUCH_CONFLICT -> R.string.vault_note_couch_conflict_hint
        else -> null
    }
    if (message != null) VaultError(stringResource(message), modifier)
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
