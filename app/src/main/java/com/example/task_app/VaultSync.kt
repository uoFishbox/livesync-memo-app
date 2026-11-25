package com.example.task_app

import android.content.Context
import androidx.room.Room
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.await
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val UPLOAD_WORK = "vault-upload"
private const val REFRESH_WORK = "vault-refresh"
private const val MANUAL_SYNC_WORK = "vault-manual-sync"

private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

internal class VaultSync private constructor(context: Context) {
    val settings = VaultSettings(context)
    val client = VaultClient(context)
    private val database = Room.databaseBuilder(context, NoteDatabase::class.java, "vault-notes")
        .addMigrations(
            noteDatabaseMigration1To3, noteDatabaseMigration2To3, noteDatabaseMigration3To4,
            noteDatabaseMigration4To5, noteDatabaseMigration5To6, noteDatabaseMigration6To7,
            noteDatabaseMigration7To8,
        )
        .build()
    val repository = NoteRepository(database, client)
    val reminders = TaskReminders(context, settings, database)
    private val widgetUpdates = VaultWidgetUpdates(context, database)
    private val work = WorkManager.getInstance(context)
    private val activeConnection = Mutex()
    private val uploadScheduling = Mutex()
    private val uploadState = MutableStateFlow<Pair<String, UploadSyncStatus>?>(null)

    fun uploadStatus(connection: VaultConnection) = uploadState.map { update ->
        update?.takeIf { it.first == connection.cursorScope }?.second ?: UploadSyncStatus.Idle
    }

    suspend fun saveConnection(connection: VaultConnection) = activeConnection.withLock {
        withContext(Dispatchers.IO) { settings.save(connection) }
        reminders.requestRefresh()
        widgetUpdates.connectionChanged()
        uploadState.value = null
    }

    suspend fun clearConnection() = activeConnection.withLock {
        withContext(Dispatchers.IO) { settings.clear() }
        reminders.requestRefresh()
        widgetUpdates.connectionChanged()
        uploadState.value = null
        work.cancelUniqueWork(REFRESH_WORK).await()
        work.cancelUniqueWork(UPLOAD_WORK).await()
        work.cancelUniqueWork(MANUAL_SYNC_WORK).await()
    }

    suspend fun scheduleRefresh(): Unit = activeConnection.withLock {
        if (withContext(Dispatchers.IO) { settings.read() } == null) return@withLock
        val request = PeriodicWorkRequestBuilder<VaultRefreshWorker>(15, TimeUnit.MINUTES)
            .setInitialDelay(15, TimeUnit.MINUTES)
            .setConstraints(connected)
            .build()
        work.enqueueUniquePeriodicWork(REFRESH_WORK, ExistingPeriodicWorkPolicy.KEEP, request).await()
    }

    suspend fun scheduleManualSync(): Boolean {
        if (withContext(Dispatchers.IO) { settings.read() } == null) return false
        val upload = OneTimeWorkRequestBuilder<VaultUploadWorker>().setConstraints(connected).build()
        val refresh = OneTimeWorkRequestBuilder<VaultRefreshWorker>().setConstraints(connected).build()
        work.beginUniqueWork(MANUAL_SYNC_WORK, ExistingWorkPolicy.KEEP, upload)
            .then(refresh)
            .enqueue()
            .await()
        return true
    }

    suspend fun refresh() = activeConnection.withLock {
        val connection = withContext(Dispatchers.IO) { settings.read() } ?: return@withLock
        repository.refreshRemote(connection)
    }

    suspend fun flush() = activeConnection.withLock {
        val connection = withContext(Dispatchers.IO) { settings.read() } ?: return@withLock
        val scope = connection.cursorScope
        try {
            repository.flush(connection) {
                uploadState.value = scope to UploadSyncStatus.Sending
            }
            uploadState.value = null
        } catch (error: CancellationException) {
            if (uploadState.value?.second == UploadSyncStatus.Sending) uploadState.value = null
            throw error
        } catch (error: Exception) {
            uploadState.value = scope to UploadSyncStatus.Failed(SyncFailure.from(error), error.isRetryableSync())
            throw error
        }
    }

    suspend fun completeWidgetTask(
        scope: String,
        task: TaskLocation,
        draftId: String?,
        remoteRevision: String?,
    ): Boolean {
        val connection = withContext(Dispatchers.IO) { settings.read() } ?: return false
        if (connection.cursorScope != scope || !connection.includes(task.path)) return false
        val saved = repository.completeTask(connection, task, draftId, remoteRevision)
        if (saved) scheduleUpload()
        return saved
    }

    suspend fun scheduleUpload() {
        uploadScheduling.withLock {
            val waiting = WorkQuery.Builder.fromUniqueWorkNames(listOf(UPLOAD_WORK))
                .addStates(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED))
                .build()
            // An enqueued worker will read the drafts after this commit. A running one may
            // already have read them, so keep one follow-up available in that case.
            if (work.getWorkInfosFlow(waiting).first().isNotEmpty()) return
            val request = OneTimeWorkRequestBuilder<VaultUploadWorker>()
                .setConstraints(connected)
                .build()
            work.enqueueUniqueWork(UPLOAD_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request).await()
        }
    }

    companion object {
        @Volatile private var instance: VaultSync? = null

        fun get(context: Context): VaultSync = instance ?: synchronized(this) {
            instance ?: VaultSync(context.applicationContext).also { instance = it }
        }
    }
}

class VaultUploadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val sync = VaultSync.get(applicationContext)
        return try {
            sync.flush()
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error.isRetryableSync()) Result.retry() else Result.failure()
        }
    }
}

class VaultRefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        VaultSync.get(applicationContext).refresh()
        Result.success()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        if (error.isRetryableSync()) Result.retry() else Result.failure()
    }
}
