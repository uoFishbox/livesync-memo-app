package com.example.task_app

import android.content.Context
import androidx.room.Room
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.await
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val UPLOAD_WORK = "vault-upload"

internal class VaultSync private constructor(context: Context) {
    val settings = VaultSettings(context)
    val client = VaultClient(context)
    val repository = NoteRepository(
        Room.databaseBuilder(context, NoteDatabase::class.java, "vault-notes")
            .addMigrations(noteDatabaseMigration1To3, noteDatabaseMigration2To3)
            .build(),
        client,
    )
    private val work = WorkManager.getInstance(context)
    private val activeConnection = Mutex()
    private val uploadScheduling = Mutex()
    private val uploadState = MutableStateFlow<Pair<String, UploadSyncStatus>?>(null)

    fun uploadStatus(connection: VaultConnection) = uploadState.map { update ->
        update?.takeIf { it.first == connection.cursorScope }?.second ?: UploadSyncStatus.Idle
    }

    suspend fun saveConnection(connection: VaultConnection) = activeConnection.withLock {
        withContext(Dispatchers.IO) { settings.save(connection) }
        uploadState.value = null
    }

    suspend fun clearConnection() = activeConnection.withLock {
        withContext(Dispatchers.IO) { settings.clear() }
        uploadState.value = null
        work.cancelUniqueWork(UPLOAD_WORK).await()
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
            uploadState.value = scope to UploadSyncStatus.Failed(SyncFailure.from(error), error.isRetryableUpload())
            throw error
        }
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
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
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
            if (error.isRetryableUpload()) Result.retry() else Result.failure()
        }
    }
}
