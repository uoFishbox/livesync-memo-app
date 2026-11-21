package com.example.task_app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class NoteEdit(
    val path: String,
    val body: String,
    val baseBody: String?,
    val baseRevision: String?,
    val sourceDraft: String?,
)

internal class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val sync = VaultSync.get(application)
    val repository = sync.repository

    var connection by mutableStateOf<VaultConnection?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var endpointSettings by mutableStateOf(false)
        private set
    var path by mutableStateOf<String?>(null)
        private set
    var edit by mutableStateOf<NoteEdit?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var lastRemoteCheckAt by mutableStateOf<Long?>(null)
        private set

    init {
        viewModelScope.launch {
            try {
                connection = withContext(Dispatchers.IO) { sync.settings.read() }
                if (connection != null) sync.scheduleUpload()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = "接続設定を読み込めませんでした。"
            } finally {
                loading = false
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

    private suspend fun select(selected: VaultConnection) {
        sync.saveConnection(selected)
        lastRemoteCheckAt = null
        connection = selected
        endpointSettings = false
        path = null
        edit = null
        upload()
    }

    fun open(path: String?) {
        this.path = path
        edit = null
        error = null
    }

    fun createDailyNote(date: LocalDate) {
        val connection = connection ?: return
        val path = connection.dailyNotePath(date)
        perform(getApplication<Application>().getString(R.string.vault_calendar_create_error)) {
            val created = repository.createDailyNote(connection, path)
            open(path)
            if (created) upload()
        }
    }

    fun edit(note: Note?, path: String, body: String) {
        edit = edit?.copy(body = body) ?: NoteEdit(
            path = path,
            body = body,
            baseBody = if (note?.draft != null) note.baseBody else note?.remoteBody,
            baseRevision = if (note?.draft != null) note.baseRevision else note?.remoteRevision,
            sourceDraft = note?.draft,
        )
    }

    fun save() {
        val connection = connection ?: return
        val draft = edit ?: return
        if (!draft.body.fitsVaultLimit()) {
            error = "ノートは UTF-8 で 256 KiB まで保存できます。"
            return
        }
        perform("下書きを端末に保存できませんでした。") {
            repository.save(
                connection, draft.path, draft.body, draft.baseBody, draft.baseRevision, draft.sourceDraft,
            )
            edit = null
            upload()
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
        viewModelScope.launch {
            try {
                sync.flush()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The sync card reports the failure and the Room draft stays queued.
            }
        }
    }

    private fun upload() {
        sync.scheduleUpload()
        flush()
    }

    private fun perform(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                action()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = when (failure) {
                    is SetupException -> failure.message
                    is VaultHttpException -> when (failure.status) {
                        401, 403 -> "CouchDB の認証に失敗しました。対象のアカウントとデータベースを確認してください。"
                        404 -> "Setup URI の CouchDB データベースが見つかりません。"
                        else -> message
                    }
                    else -> message
                }
            } finally {
                busy = false
            }
        }
    }
}
