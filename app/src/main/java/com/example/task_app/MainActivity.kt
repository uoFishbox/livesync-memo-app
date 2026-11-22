package com.example.task_app

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.task_app.ui.theme.TaskappTheme

class MainActivity : ComponentActivity() {
    private val model: VaultViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        VaultSync.get(this).reminders.requestRefresh()
    }

    override fun onStop() {
        model.flushEdit()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val startedAt = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        val debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        var loggedReachable = false
        var loggedSynced = false
        val startupEditorFocus = StartupEditorFocus(pending = savedInstanceState == null)
        enableEdgeToEdge()
        setContent {
            TaskappTheme {
                val connection = model.connection
                val screenState = rememberSaveableStateHolder()
                when {
                    model.loading -> VaultLoadingScreen(model.error)
                    connection == null || model.endpointSettings -> VaultSettingsScreen(model)
                    else -> key(connection.scope, connection.directory) {
                        VaultScreen(model, connection, lifecycle, screenState, startupEditorFocus, onExit = ::finish) { status ->
                            if (debug && (status == RemoteSyncStatus.Listing || status == RemoteSyncStatus.Current)) {
                                val elapsed = SystemClock.elapsedRealtime() - startedAt
                                if (!loggedReachable) {
                                    Log.d("VaultStartup", "CouchDB reachable after $elapsed ms")
                                    loggedReachable = true
                                }
                                if (status == RemoteSyncStatus.Current && !loggedSynced) {
                                    Log.d("VaultStartup", "Notes current after $elapsed ms")
                                    loggedSynced = true
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class EditorNote(val note: Note? = null, val loading: Boolean = true)

@Composable
private fun VaultScreen(
    model: VaultViewModel,
    connection: VaultConnection,
    lifecycle: Lifecycle,
    screenState: SaveableStateHolder,
    startupEditorFocus: StartupEditorFocus,
    onExit: () -> Unit,
    onStatus: (RemoteSyncStatus) -> Unit,
) {

    val editorInput = remember(connection) { EditorInput() }
    var status by remember(connection) { mutableStateOf<RemoteSyncStatus>(RemoteSyncStatus.Checking) }
    LaunchedEffect(connection, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var flushed = false
            try {
                model.repository.observeRemote(connection) { next ->
                    status = next
                    onStatus(next)
                    when (next) {
                        is RemoteSyncStatus.Retrying -> flushed = false
                        RemoteSyncStatus.Current -> {
                            model.markRemoteCurrent()
                            if (!flushed) {
                                flushed = true
                                model.flush()
                            }
                        }
                        else -> Unit
                    }
                }
            } finally {
                status = RemoteSyncStatus.Checking
            }
        }
    }

    var overview by remember(connection, model) { mutableStateOf<VaultOverviewData?>(null) }

    LaunchedEffect(connection, lifecycle, model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.repository.observeOverview(connection).collect { overview = it }
        }
    }
    val hasRemoteCheck by remember(model) {
        derivedStateOf(structuralEqualityPolicy()) { model.lastRemoteCheckAt != null }
    }

    screenState.SaveableStateProvider("overview:${connection.scope}:${connection.directory}") {
        val uploadStatus by produceState<UploadSyncStatus>(UploadSyncStatus.Idle, connection, lifecycle, model) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.uploadStatus(connection).collect { value = it }
            }
        }
        val readLastRemoteCheckAt = remember(model) { { model.lastRemoteCheckAt } }
        VaultOverview(
            directory = connection.directory,
            status = status,
            uploadStatus = uploadStatus,
            readLastRemoteCheckAt = readLastRemoteCheckAt,
            overview = overview,
            loadingNotes = overview == null ||
                (overview?.hasNotes == false && !hasRemoteCheck && status !is RemoteSyncStatus.Retrying),
            busy = model.busy,
            error = model.error,
            editedPath = model.edit?.path,
            editor = { path, reset, newNote ->
                val editorNote = if (path == null) null else key(path) {
                    observeVaultNote(model, connection, path, lifecycle)
                }
                VaultEditor(
                    path = path,
                    reset = reset,
                    note = editorNote?.note,
                    loading = editorNote?.loading == true,
                    model = model,
                    newNote = newNote,
                    startupEditorFocus = startupEditorFocus,
                    editorInput = editorInput,
                )
            },
            onLeave = { onSaved, onFailure ->
                startupEditorFocus.cancel()
                model.leaveEditor(editorInput, onSaved, onFailure)
            },
            onDiscard = model::discardEdit,
            onExit = onExit,
            onCreate = { date ->
                startupEditorFocus.cancel()
                model.createDailyNote(date)
            },
            onCreateItem = { date, task ->
                startupEditorFocus.cancel()
                model.createDailyNoteWithItem(date, task)
            },
            onSettings = { model.showSettings(true) },
            onCompleteTask = model::completeTask,
        )
    }
}

@Composable
private fun observeVaultNote(
    model: VaultViewModel,
    connection: VaultConnection,
    path: String,
    lifecycle: Lifecycle,
): EditorNote {
    val state by produceState(EditorNote(), model, connection, path, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.repository.note(connection, path).collect { value = EditorNote(note = it, loading = false) }
        }
    }
    return state
}
