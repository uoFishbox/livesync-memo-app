package com.example.task_app

import java.io.IOException

internal sealed interface RemoteSyncStatus {
    data object Checking : RemoteSyncStatus
    data object Listing : RemoteSyncStatus
    data class Applying(val completed: Int, val total: Int) : RemoteSyncStatus
    data object Current : RemoteSyncStatus
    data class Retrying(val failure: SyncFailure, val delaySeconds: Int) : RemoteSyncStatus
}

internal sealed interface UploadSyncStatus {
    data object Idle : UploadSyncStatus
    data object Sending : UploadSyncStatus
    data class Failed(val failure: SyncFailure, val retryable: Boolean) : UploadSyncStatus
}

internal enum class SyncFailure {
    AUTHENTICATION, DATABASE, SERVER, CONNECTION, OTHER;

    companion object {
        fun from(error: Exception): SyncFailure = when (error) {
            is VaultHttpException -> when (error.status) {
                401, 403 -> AUTHENTICATION
                404 -> DATABASE
                408 -> CONNECTION
                429, in 500..599 -> SERVER
                else -> OTHER
            }
            is IOException -> CONNECTION
            else -> OTHER
        }
    }
}

internal fun Exception.isRetryableUpload(): Boolean = when (this) {
    is VaultHttpException -> status == 408 || status == 429 || status >= 500
    is IOException -> true
    else -> false
}
