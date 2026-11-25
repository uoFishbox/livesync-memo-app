package com.example.task_app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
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
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    private val model: VaultViewModel by viewModels()
    private var widgetNoteTarget by mutableStateOf<WidgetNoteTarget?>(null)
    private var addScheduleRequested by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetNoteTarget = intent.widgetNoteTarget()
        addScheduleRequested = intent.action == ACTION_ADD_WIDGET_EVENT
    }

    override fun onSaveInstanceState(outState: Bundle) {
        widgetNoteTarget?.let { outState.putAll(it.toBundle()) }
        outState.putBoolean(STATE_ADD_WIDGET_EVENT, addScheduleRequested)
        super.onSaveInstanceState(outState)
    }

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
        widgetNoteTarget = if (savedInstanceState == null) intent.widgetNoteTarget() else savedInstanceState.widgetNoteTarget()
        addScheduleRequested = savedInstanceState?.getBoolean(STATE_ADD_WIDGET_EVENT)
            ?: (intent.action == ACTION_ADD_WIDGET_EVENT)
        val editorFocus = EditorFocus(atStartup = false)
        enableEdgeToEdge()
        setContent {
            TaskappTheme {
                val connection = model.connection
                val target = widgetNoteTarget
                val loading = model.loading
                var requestedNoteLine by remember(target, connection) { mutableStateOf<NoteLineLocation?>(null) }
                val busy = model.busy
                LaunchedEffect(addScheduleRequested, connection, loading, busy) {
                    if (!addScheduleRequested || connection == null || loading || busy) return@LaunchedEffect
                    if (model.endpointSettings) model.showSettings(false)
                    model.openSnsComposer(LocalDate.now(), selectedPath = null, addingSchedule = true)
                    addScheduleRequested = false
                }
                LaunchedEffect(target, connection, loading) {
                    if (target == null || loading) return@LaunchedEffect
                    val exists = try {
                        connection != null && target.scope == connection.cursorScope &&
                            connection.includes(target.location.path) &&
                            model.repository.note(connection, target.location.path).first() != null
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("VaultWidget", "Could not open note", error)
                        false
                    }
                    if (exists) {
                        if (model.endpointSettings) model.showSettings(false)
                        requestedNoteLine = target.location
                    } else {
                        widgetNoteTarget = null
                        val message = when (target.location) {
                            is TaskLocation -> R.string.task_widget_note_unavailable
                            is EventLocation -> R.string.schedule_widget_note_unavailable
                        }
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                    }
                }
                val screenState = rememberSaveableStateHolder()
                when {
                    model.loading -> VaultLoadingScreen(model.error)
                    connection == null || model.endpointSettings -> VaultSettingsScreen(model)
                    else -> key(connection.scope, connection.directory) {
                        VaultScreen(
                            model, connection, lifecycle, screenState, editorFocus,
                            requestedNoteLine = requestedNoteLine,
                            onNoteRequestHandled = { if (widgetNoteTarget == target) widgetNoteTarget = null },
                            onExit = ::finish,
                        ) { status ->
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

private fun Intent.widgetNoteTarget(): WidgetNoteTarget? =
    if (action == ACTION_OPEN_WIDGET_NOTE) extras?.widgetNoteTarget() else null

private const val STATE_ADD_WIDGET_EVENT = "addWidgetEvent"

private data class EditorNote(val note: Note? = null, val loading: Boolean = true)

@Composable
private fun VaultScreen(
    model: VaultViewModel,
    connection: VaultConnection,
    lifecycle: Lifecycle,
    screenState: SaveableStateHolder,
    editorFocus: EditorFocus,
    requestedNoteLine: NoteLineLocation?,
    onNoteRequestHandled: () -> Unit,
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
        val snsState = rememberSaveableStateHolder()
        val uploadStatus by produceState<UploadSyncStatus>(UploadSyncStatus.Idle, connection, lifecycle, model) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.uploadStatus(connection).collect { value = it }
            }
        }
        val readLastRemoteCheckAt = remember(model) { { model.lastRemoteCheckAt } }
        val loadingNotes = overview == null ||
            (overview?.hasNotes == false && !hasRemoteCheck && status !is RemoteSyncStatus.Retrying)
        VaultOverview(
            directory = connection.directory,
            status = status,
            uploadStatus = uploadStatus,
            readLastRemoteCheckAt = readLastRemoteCheckAt,
            overview = overview,
            loadingNotes = loadingNotes,
            busy = model.busy,
            error = model.error,
            editedPath = model.edit?.path,
            editor = { path, reset, newNote, taskToReveal, toolbarSwipeModifier ->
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
                    taskToReveal = taskToReveal,
                    editorFocus = editorFocus,
                    editorInput = editorInput,
                    toolbarSwipeModifier = toolbarSwipeModifier,
                )
            },
            snsTimeline = { jumpDate, onJumpHandled, onOpenNote, modifier ->
                snsState.SaveableStateProvider("timeline") {
                    SnsTimeline(
                        repository = model.repository,
                        connection = connection,
                        lifecycle = lifecycle,
                        loadingNotes = loadingNotes,
                        jumpDate = jumpDate,
                        onJumpHandled = onJumpHandled,
                        onToggleTask = model::toggleSnsTask,
                        onEditPost = model::openSnsPostEditor,
                        onReplyToPost = model::openSnsReplyComposer,
                        onDeletePost = model::deleteSnsPost,
                        onOpenNote = onOpenNote,
                        modifier = modifier,
                    )
                }
            },
            onComposePost = model::openSnsComposer,
            onClearEditorFocus = {
                editorFocus.cancel()
                editorInput.clearFocus()
            },
            onLeave = { onSaved, onFailure ->
                editorFocus.cancel()
                model.leaveEditor(editorInput, onSaved, onFailure)
            },
            onDiscard = model::discardEdit,
            onExit = onExit,
            onCreate = { date ->
                editorFocus.cancel()
                model.createDailyNote(date)
            },
            onCreateItem = { date, task ->
                editorFocus.cancel()
                model.createDailyNoteWithItem(date, task, onCreated = editorFocus::request)
            },
            onSettings = { model.showSettings(true) },
            onCompleteTask = model::completeTask,
            dayTimelineEntries = { date ->
                key(date, connection) {
                    val entries by produceState<List<DayTimelineEntry>?>(null, model, lifecycle) {
                        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            model.repository.observeDayTimeline(connection, date).collect { value = it }
                        }
                    }
                    entries
                }
            },
            requestedNoteLine = requestedNoteLine,
            onNoteRequestHandled = onNoteRequestHandled,
        )
        model.snsComposer?.let { composer ->
            SnsComposerDialog(
                composer = composer,
                busy = model.busy,
                taskDates = overview?.taskDates.orEmpty(),
                eventDates = overview?.eventDates.orEmpty(),
                onDateSelected = { date ->
                    model.selectSnsComposerDate(date, overview?.dates?.get(date)?.firstOrNull()?.path)
                },
                onBodyChange = model::updateSnsComposer,
                onDismiss = model::dismissSnsComposer,
                onSubmit = model::submitSnsComposer,
            )
        }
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
