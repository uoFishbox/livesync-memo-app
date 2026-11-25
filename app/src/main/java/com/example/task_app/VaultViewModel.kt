package com.example.task_app

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val AUTOSAVE_DELAY_MS = 500L
private const val AUTOSAVE_MAX_DELAY_MS = 2_000L

internal data class NoteEdit(val path: String, val body: String, val source: Note?)

internal data class SnsComposerState(
    val date: LocalDate,
    val path: String,
    val body: String = "",
    val error: String? = null,
    val editing: SnsPost? = null,
    val replyingTo: SnsPost? = null,
    val finished: Boolean = false,
    val addingSchedule: Boolean = false,
) {
    val canSelectDate: Boolean get() = editing == null && replyingTo == null
}

internal class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val sync = VaultSync.get(application)
    val repository = sync.repository
    private val localSave = Mutex()
    private val uploadRequests = Channel<Unit>(Channel.CONFLATED)
    private var saveTimer: Job? = null
    private var editStartedAt: Long? = null

    var connection by mutableStateOf<VaultConnection?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var endpointSettings by mutableStateOf(false)
        private set
    var edit by mutableStateOf<NoteEdit?>(null)
        private set
    var savedNote by mutableStateOf<Note?>(null)
        private set
    var snsComposer by mutableStateOf<SnsComposerState?>(null)
        private set
    var saveError by mutableStateOf<Int?>(null)
        private set
    private var lastSaveSource: Note? = null
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var lastRemoteCheckAt by mutableStateOf<Long?>(null)
        private set

    init {
        viewModelScope.launch {
            uploadRequests.receiveAsFlow().collect {
                try {
                    sync.flush()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    // The sync card reports failures and the Room draft remains queued.
                }
            }
        }
        viewModelScope.launch {
            try {
                connection = withContext(Dispatchers.IO) { sync.settings.read() }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = "接続設定を読み込めませんでした。"
            } finally {
                loading = false
            }
            if (connection != null) {
                scheduleUpload()
                scheduleRefresh()
            }
        }
    }

    fun showSettings(show: Boolean) {
        endpointSettings = show
        error = null
    }

    fun connect(uri: String, passphrase: String, directoryInput: String) {
        perform("CouchDB に接続できませんでした。HTTPS 接続と LiveSync の暗号化設定を確認してください。") {
            val directory = syncDirectory(directoryInput)
            val setup = withContext(Dispatchers.Default) { openSetupUri(uri, passphrase) }
            select(sync.client.connect(setup, directory))
        }
    }

    fun changeDirectory(input: String) {
        val current = connection ?: return
        perform("同期フォルダを保存できませんでした。") {
            select(VaultConnection(current.setup, syncDirectory(input)))
        }
    }

    fun clearLocalNotes() {
        val current = connection ?: return
        perform(getApplication<Application>().getString(R.string.vault_delete_local_data_error)) {
            discardEdit()
            repository.clearLocal(current)
            savedNote = null
            lastSaveSource = null
            // A fresh connection instance restarts the observer, which lists the Vault again.
            connection = VaultConnection(current.setup, current.directory)
        }
    }

    fun resetSyncSettings() {
        perform(getApplication<Application>().getString(R.string.vault_reset_sync_settings_error)) {
            discardEdit()
            sync.clearConnection()
            savedNote = null
            lastSaveSource = null
            lastRemoteCheckAt = null
            endpointSettings = false
            connection = null
        }
    }

    private suspend fun select(selected: VaultConnection) {
        sync.saveConnection(selected)
        lastRemoteCheckAt = null
        connection = selected
        endpointSettings = false
        savedNote = null
        upload()
        scheduleRefresh()
    }

    fun discardEdit() {
        saveTimer?.cancel()
        editStartedAt = null
        edit = null
        saveError = null
    }

    fun createDailyNote(date: LocalDate) = createDailyNote(date, body = "")

    /** Creates the note with the tapped item already in it, so the title can be typed at once. */
    fun createDailyNoteWithItem(date: LocalDate, task: Boolean, onCreated: (String) -> Unit) =
        createDailyNote(date, body = if (task) TaskItemMarker else ListItemMarker, onCreated = onCreated)

    private fun createDailyNote(date: LocalDate, body: String, onCreated: ((String) -> Unit)? = null) {
        val connection = connection ?: return
        val path = connection.dailyNotePath(date)
        perform(getApplication<Application>().getString(R.string.vault_calendar_create_error)) {
            if (repository.createDailyNote(connection, path, body)) {
                onCreated?.invoke(path)
                upload()
            }
        }
    }

    fun openSnsComposer(date: LocalDate, selectedPath: String?) =
        openSnsComposer(date, selectedPath, addingSchedule = false)

    fun openSnsComposer(date: LocalDate, selectedPath: String?, addingSchedule: Boolean) {
        val connection = connection ?: return
        if (busy || snsComposer != null) return
        snsComposer = SnsComposerState(
            date, connection.snsDestinationPath(date, selectedPath), addingSchedule = addingSchedule,
        )
    }

    fun selectSnsComposerDate(date: LocalDate, selectedPath: String?) {
        val connection = connection ?: return
        val composer = snsComposer ?: return
        if (busy || composer.finished || !composer.canSelectDate || date == composer.date) return
        snsComposer = composer.copy(
            date = date,
            path = connection.snsDestinationPath(date, selectedPath),
            error = null,
        )
    }

    private fun VaultConnection.snsDestinationPath(date: LocalDate, selectedPath: String?): String =
        selectedPath?.takeIf { it.dailyNoteDate() == date && includes(it) } ?: dailyNotePath(date)

    fun openSnsPostEditor(post: SnsPost) {
        val connection = connection ?: return
        val path = post.source.note.path
        if (busy || snsComposer != null || !connection.includes(path)) return
        val date = path.dailyNoteDate() ?: return
        snsComposer = SnsComposerState(date, path, body = post.editableMarkdown, editing = post)
    }

    fun openSnsReplyComposer(post: SnsPost) {
        val connection = connection ?: return
        val path = post.source.note.path
        if (busy || snsComposer != null || post.reply != null || !connection.includes(path)) return
        val date = path.dailyNoteDate() ?: return
        snsComposer = SnsComposerState(date, path, replyingTo = post)
    }

    fun deleteSnsPost(post: SnsPost) {
        val connection = connection ?: return
        val path = post.source.note.path
        if (!connection.includes(path)) return
        val application = getApplication<Application>()
        perform(application.getString(R.string.vault_sns_delete_error)) {
            val result = localSave.withLock {
                if (edit?.path == path) SnsPostSaveResult.Changed else repository.deleteSnsPost(connection, post)
            }
            when (result) {
                SnsPostSaveResult.Saved -> upload()
                SnsPostSaveResult.Changed -> error = application.getString(R.string.vault_sns_edit_changed)
                SnsPostSaveResult.TooLarge -> error = application.getString(R.string.vault_note_size_error)
            }
        }
    }

    fun updateSnsComposer(body: String) {
        if (!busy) snsComposer = snsComposer?.copy(body = body, error = null)
    }

    fun dismissSnsComposer() {
        if (!busy || snsComposer?.finished == true) snsComposer = null
    }

    fun submitSnsComposer(editorInput: EditorInput) {
        val connection = connection ?: return
        val composer = snsComposer ?: return
        val application = getApplication<Application>()
        perform(
            message = application.getString(R.string.vault_sns_post_error),
            onFailure = { message -> snsComposer = snsComposer?.copy(error = message) },
        ) {
            try {
                val body = checkNotNull(editorInput.captureLatestBody())
                val draft = composer.copy(body = body, error = null)
                snsComposer = draft
                if (body.isBlank()) return@perform
                if (draft.addingSchedule && !hasTimelineEvents(body, includeSnsPosts = false)) {
                    snsComposer = draft.copy(error = application.getString(R.string.vault_schedule_entry_invalid))
                    return@perform
                }
                val result = localSave.withLock {
                    val post = draft.editing
                    val parent = draft.replyingTo
                    when {
                        (post != null || parent != null) && edit?.path == draft.path -> SnsPostSaveResult.Changed
                        post != null -> repository.editSnsPost(connection, post, body)
                        parent != null -> repository.replyToSnsPost(connection, parent, body)
                        repository.publishSnsPost(connection, draft.path, body) -> SnsPostSaveResult.Saved
                        else -> SnsPostSaveResult.TooLarge
                    }
                }
                when (result) {
                    SnsPostSaveResult.Saved -> {
                        snsComposer = draft.copy(finished = true)
                        upload()
                    }
                    SnsPostSaveResult.Changed -> {
                        val error = if (draft.replyingTo != null) R.string.vault_sns_reply_changed
                            else R.string.vault_sns_edit_changed
                        snsComposer = draft.copy(error = application.getString(error))
                    }
                    SnsPostSaveResult.TooLarge -> {
                        snsComposer = draft.copy(error = application.getString(R.string.vault_note_size_error))
                    }
                }
            } finally {
                editorInput.resume()
            }
        }
    }

    fun edit(note: Note?, path: String, body: String) {
        val current = edit
        if (current != null && (current.path != path || current.body == body)) return
        val source = savedNote?.takeIf { it.path == path && note == lastSaveSource } ?: note
        edit = current?.copy(body = body) ?: NoteEdit(path, body, source)
        saveError = null

        val now = SystemClock.elapsedRealtime()
        val startedAt = editStartedAt ?: now.also { editStartedAt = it }
        val wait = minOf(AUTOSAVE_DELAY_MS, (startedAt + AUTOSAVE_MAX_DELAY_MS - now).coerceAtLeast(0L))
        saveTimer?.cancel()
        saveTimer = viewModelScope.launch {
            delay(wait.coerceAtLeast(1L).milliseconds)
            saveTimer = null
            persistEdit()
        }
    }

    fun flushEdit() {
        if (edit == null) return
        viewModelScope.launch { persistAllEdits() }
    }

    fun leaveEditor(editorInput: EditorInput, onSaved: () -> Unit, onFailure: () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                if (editorInput.captureLatest() && persistAllEdits()) onSaved() else onFailure()
            } finally {
                editorInput.resume()
                busy = false
            }
        }
    }

    private suspend fun persistAllEdits(): Boolean {
        while (edit != null) {
            saveTimer?.cancel()
            saveTimer = null
            if (!persistEdit()) return false
        }
        return true
    }

    private suspend fun persistEdit(): Boolean = localSave.withLock {
        val draft = edit ?: return@withLock true
        val connection = connection ?: return@withLock false
        editStartedAt = null
        if (!draft.body.fitsVaultLimit()) {
            saveError = R.string.vault_note_size_error
            return@withLock false
        }

        val saved = try {
            repository.save(connection, draft.path, draft.body, draft.source)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            saveError = R.string.vault_autosave_error
            return@withLock false
        }

        if (saved != null) {
            lastSaveSource = draft.source
            savedNote = saved
        }
        val latest = edit
        edit = if (latest === draft || latest?.body == draft.body) {
            null
        } else {
            latest?.copy(source = saved ?: draft.source)
        }
        saveError = null
        if (saved != null) upload()
        true
    }

    fun completeTask(path: String, tasks: NoteTaskList, index: Int) =
        updateTask(path, R.string.vault_task_complete_error) { connection ->
            val task = tasks.items.getOrNull(index) ?: return@updateTask false
            repository.completeTask(connection, TaskLocation(path, index, task.sourceText), tasks.draftId, tasks.remoteRevision)
        }

    fun toggleSnsTask(task: SnsTaskEdit) =
        updateTask(task.path, R.string.vault_sns_task_error) { connection ->
            repository.toggleSnsTask(connection, task)
        }

    private fun updateTask(path: String, errorMessage: Int, change: suspend (VaultConnection) -> Boolean) {
        val connection = connection ?: return
        val application = getApplication<Application>()
        perform(application.getString(errorMessage)) {
            val saved = localSave.withLock { edit?.path != path && change(connection) }
            if (saved) {
                upload()
            } else {
                error = application.getString(R.string.vault_task_changed)
            }
        }
    }

    fun resolve(note: Note, keepDraft: Boolean) {
        if (connection == null) return
        perform("競合の解決を保存できませんでした。") {
            if (!repository.resolve(note, keepDraft)) {
                error = "サーバー上の版が変わりました。最新の内容を確認してください。"
            } else if (keepDraft) {
                upload()
            }
        }
    }

    fun retry(note: Note) {
        if (connection == null) return
        perform("再送を予約できませんでした。") {
            if (repository.retry(note)) upload()
        }
    }

    fun uploadStatus(connection: VaultConnection): Flow<UploadSyncStatus> = sync.uploadStatus(connection)

    fun markRemoteCurrent() {
        lastRemoteCheckAt = System.currentTimeMillis()
    }

    fun flush() {
        uploadRequests.trySend(Unit)
    }

    private suspend fun upload() {
        scheduleUpload()
        flush()
    }

    private suspend fun scheduleRefresh() {
        try {
            sync.scheduleRefresh()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            Log.w("VaultSync", "Could not schedule periodic note refresh", failure)
        }
    }

    private suspend fun scheduleUpload() {
        try {
            sync.scheduleUpload()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            Log.w("VaultSync", "Could not schedule background upload", failure)
        }
    }

    private fun perform(
        message: String,
        onFailure: (String?) -> Unit = { error = it },
        action: suspend () -> Unit,
    ) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                action()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                onFailure(
                    when (failure) {
                        is SetupException -> failure.message
                        is VaultHttpException -> when (failure.status) {
                            401, 403 -> "CouchDB の認証に失敗しました。対象のアカウントとデータベースを確認してください。"
                            404 -> "Setup URI の CouchDB データベースが見つかりません。"
                            else -> message
                        }
                        else -> message
                    },
                )
            } finally {
                busy = false
            }
        }
    }
}
