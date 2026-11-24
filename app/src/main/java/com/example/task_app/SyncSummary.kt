package com.example.task_app

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import java.util.Date

@Composable
internal fun SyncSummary(
    directory: String,
    status: RemoteSyncStatus,
    uploadStatus: UploadSyncStatus,
    readLastRemoteCheckAt: () -> Long?,
    overview: VaultOverviewData?,
    modifier: Modifier,
) {
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val receiveLabel = when (status) {
        RemoteSyncStatus.Checking -> stringResource(R.string.vault_receive_checking)
        RemoteSyncStatus.Listing -> stringResource(R.string.vault_receive_listing)
        is RemoteSyncStatus.Applying ->
            stringResource(R.string.vault_receive_applying, status.completed, status.total)
        RemoteSyncStatus.Current -> stringResource(R.string.vault_receive_current)
        is RemoteSyncStatus.Retrying -> stringResource(R.string.vault_receive_failed)
    }
    val pending = overview?.pending ?: 0
    val conflicts = overview?.conflicts ?: 0
    val rejected = overview?.rejected ?: 0
    val failedUpload = (uploadStatus as? UploadSyncStatus.Failed)?.takeIf { pending > 0 }
    val showUploadIssues = uploadStatus != UploadSyncStatus.Sending && (conflicts > 0 || rejected > 0)
    val uploadLabel = when {
        failedUpload != null -> stringResource(R.string.vault_upload_failed_summary)
        uploadStatus == UploadSyncStatus.Sending && pending > 0 ->
            stringResource(R.string.vault_upload_sending_count, pending)
        uploadStatus == UploadSyncStatus.Sending -> stringResource(R.string.vault_upload_sending)
        overview == null -> stringResource(R.string.vault_upload_checking)
        showUploadIssues -> stringResource(R.string.vault_upload_attention)
        pending > 0 -> stringResource(R.string.vault_upload_pending_count, pending)
        else -> stringResource(R.string.vault_upload_clear)
    }

    // Icon-only summary: one glyph per direction, plus a count only while something is left to do.
    val summaryLabel = stringResource(R.string.vault_sync_summary, receiveLabel, uploadLabel)
    Surface(
        onClick = { showDetails = true },
        modifier = modifier,
        color = Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 32.dp)
                .padding(horizontal = SyncMarkGap)
                .clearAndSetSemantics { contentDescription = summaryLabel },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SyncMarkGap),
        ) {
            ReceiveMark(status)
            when {
                failedUpload != null || showUploadIssues -> SyncMark(
                    icon = R.drawable.ic_vault_sync_alert,
                    tint = colors.error,
                    count = (conflicts + rejected).takeIf { it > 0 },
                )
                uploadStatus == UploadSyncStatus.Sending -> SyncMark(
                    icon = R.drawable.ic_vault_sync_send,
                    tint = colors.primary,
                    count = pending.takeIf { it > 0 },
                )
                pending > 0 -> SyncMark(
                    icon = R.drawable.ic_vault_sync_pending,
                    tint = colors.onSurfaceVariant,
                    count = pending,
                )
            }
        }
    }

    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(stringResource(R.string.vault_sync_details)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.vault_sync_folder), style = typography.labelMedium)
                        Text(directory.ifEmpty { stringResource(R.string.vault_all_folders) })
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(receiveLabel, style = typography.titleSmall)
                        when (status) {
                            RemoteSyncStatus.Checking, RemoteSyncStatus.Listing ->
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            is RemoteSyncStatus.Applying -> LinearProgressIndicator(
                                progress = { status.completed.toFloat() / status.total },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            is RemoteSyncStatus.Retrying -> Text(
                                stringResource(
                                    R.string.vault_receive_retry,
                                    stringResource(status.failure.label()),
                                    status.delaySeconds,
                                ),
                                style = typography.bodySmall,
                            )
                            RemoteSyncStatus.Current -> Unit
                        }
                        LastRemoteCheck(readLastRemoteCheckAt)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(uploadLabel, style = typography.titleSmall)
                        if (failedUpload != null) {
                            Text(
                                stringResource(
                                    if (failedUpload.retryable) R.string.vault_upload_retry
                                    else R.string.vault_upload_failed,
                                    stringResource(failedUpload.failure.label()),
                                ),
                                style = typography.bodySmall,
                            )
                        }
                        if (pending > 0 && (failedUpload != null || showUploadIssues)) {
                            Text(
                                stringResource(R.string.vault_upload_pending_count, pending),
                                style = typography.bodySmall,
                            )
                        }
                        if (conflicts > 0) {
                            Text(
                                stringResource(R.string.vault_upload_conflicts, conflicts),
                                style = typography.bodySmall,
                            )
                        }
                        if (rejected > 0) {
                            Text(
                                stringResource(R.string.vault_upload_rejected, rejected),
                                style = typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetails = false }) {
                    Text(stringResource(R.string.vault_sync_details_close))
                }
            },
        )
    }
}

// The bottom bar is tight: small glyphs with a tight gap instead of a sentence.
private val SyncMarkSize = 16.dp
private val SyncMarkGap = 6.dp

/** One status glyph of the icon-only summary, with an optional count of items still to handle. */
@Composable
private fun SyncMark(@DrawableRes icon: Int, tint: Color, count: Int? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(SyncMarkSize),
            tint = tint,
        )
        if (count != null) {
            Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

/** Receiving progress, or whether the last pull succeeded. */
@Composable
private fun ReceiveMark(status: RemoteSyncStatus) {
    val colors = MaterialTheme.colorScheme
    when (status) {
        RemoteSyncStatus.Checking, RemoteSyncStatus.Listing ->
            SyncMark(R.drawable.ic_vault_sync_receive, colors.onSurfaceVariant)
        is RemoteSyncStatus.Applying -> {
            val total = status.total
            if (total > 0) {
                CircularProgressIndicator(
                    progress = { status.completed.toFloat() / total },
                    modifier = Modifier.size(SyncMarkSize),
                    color = colors.primary,
                    strokeWidth = 2.dp,
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(SyncMarkSize),
                    color = colors.primary,
                    strokeWidth = 2.dp,
                )
            }
        }
        RemoteSyncStatus.Current -> SyncMark(R.drawable.ic_vault_sync_synced, colors.onSurfaceVariant)
        is RemoteSyncStatus.Retrying -> SyncMark(R.drawable.ic_vault_sync_alert, colors.error)
    }
}

@Composable
private fun LastRemoteCheck(readLastRemoteCheckAt: () -> Long?) {
    val lastRemoteCheckAt = readLastRemoteCheckAt()
    val context = LocalContext.current
    val label = if (lastRemoteCheckAt == null) {
        stringResource(R.string.vault_receive_never_checked)
    } else {
        val checked = Date(lastRemoteCheckAt)
        stringResource(
            R.string.vault_receive_last_check,
            DateFormat.getMediumDateFormat(context).format(checked),
            DateFormat.getTimeFormat(context).format(checked),
        )
    }
    Text(label, style = MaterialTheme.typography.bodySmall)
}

@StringRes
private fun SyncFailure.label(): Int = when (this) {
    SyncFailure.AUTHENTICATION -> R.string.vault_sync_auth_error
    SyncFailure.DATABASE -> R.string.vault_sync_database_error
    SyncFailure.SERVER -> R.string.vault_sync_server_error
    SyncFailure.CONNECTION -> R.string.vault_sync_connection_error
    SyncFailure.OTHER -> R.string.vault_sync_other_error
}
