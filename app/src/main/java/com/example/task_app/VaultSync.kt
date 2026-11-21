package com.example.task_app

import android.content.Context
import androidx.room.Room
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    private val uploadState = MutableStateFlow<Pair<String, UploadSyncStatus>?>(null)

    fun uploadStatus(connection: VaultConnection) = uploadState.map { update ->
        update?.takeIf { it.first == connection.cursorScope }?.second ?: UploadSyncStatus.Idle
    }

    suspend fun saveConnection(connection: VaultConnection) = activeConnection.withLock {
        withContext(Dispatchers.IO) { settings.save(connection) }
        uploadState.value = null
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

    fun scheduleUpload() {
        val request = OneTimeWorkRequestBuilder<VaultUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        work.enqueueUniqueWork("vault-upload", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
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
