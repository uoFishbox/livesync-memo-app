package com.example.task_app

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

@Composable
internal fun VaultBottomBar(
    directory: String,
    status: RemoteSyncStatus,
    uploadStatus: UploadSyncStatus,
    readLastRemoteCheckAt: () -> Long?,
    overview: VaultOverviewData?,
    daysFromToday: Long,
    snsMode: Boolean,
    enabled: Boolean,
    settingsEnabled: Boolean,
    keepEnabledIconColor: Boolean,
    onToday: () -> Unit,
    onDateJump: () -> Unit,
    onSnsModeChange: (Boolean) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keep the bottom bar slim: 40dp touch targets instead of the default 48dp.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        val toolbarIconColors = IconButtonDefaults.iconButtonColors().let { colors ->
            if (keepEnabledIconColor) colors.copy(disabledContentColor = colors.contentColor) else colors
        }
        Row(
            modifier = modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SyncSummary(
                directory, status, uploadStatus, readLastRemoteCheckAt, overview,
                Modifier.weight(1f).padding(start = 12.dp),
            )
            TodayButton(
                daysFromToday = daysFromToday,
                enabled = enabled,
                keepEnabledColors = keepEnabledIconColor,
                onClick = onToday,
                onLongClick = onDateJump,
            )
            Row(
                modifier = Modifier.weight(1f).padding(end = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val snsModeLabel = stringResource(R.string.vault_sns_mode)
                val switchColors = MaterialTheme.colorScheme
                Switch(
                    checked = snsMode,
                    onCheckedChange = onSnsModeChange,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = snsModeLabel },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = switchColors.onSecondaryContainer,
                        checkedTrackColor = switchColors.secondaryContainer,
                        checkedIconColor = switchColors.secondaryContainer,
                    ),
                    thumbContent = {
                        Icon(
                            painter = painterResource(
                                if (snsMode) R.drawable.ic_vault_sns else R.drawable.ic_vault_note,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                IconButton(
                    onClick = onSettings,
                    enabled = settingsEnabled,
                    modifier = Modifier.size(40.dp),
                    colors = toolbarIconColors,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_vault_settings),
                        contentDescription = stringResource(R.string.vault_sync_settings),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayButton(
    daysFromToday: Long,
    enabled: Boolean,
    keepEnabledColors: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val isToday = daysFromToday == 0L
    val relativeDate = when {
        isToday -> stringResource(R.string.vault_calendar_today)
        daysFromToday < 0 -> stringResource(R.string.vault_relative_days_ago, -daysFromToday)
        else -> stringResource(R.string.vault_relative_days_from_now, daysFromToday)
    }
    val actionLabel = stringResource(R.string.vault_calendar_go_to_today)
    DatePill(
        label = relativeDate,
        isToday = isToday,
        showEnabledColors = enabled || keepEnabledColors,
        rowModifier = Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = stringResource(R.string.vault_calendar_jump_by_days),
            onLongClick = onLongClick,
            onClick = onClick,
        ).semantics {
            contentDescription = actionLabel
            stateDescription = relativeDate
        },
        labelModifier = Modifier.clearAndSetSemantics {},
    )
}

@Composable
internal fun DatePill(
    label: String,
    isToday: Boolean,
    showEnabledColors: Boolean = true,
    rowModifier: Modifier = Modifier,
    labelModifier: Modifier = Modifier,
) {
    val colors = ButtonDefaults.filledTonalButtonColors()
    Surface(
        shape = CircleShape,
        color = if (showEnabledColors) colors.containerColor else colors.disabledContainerColor,
        contentColor = if (showEnabledColors) colors.contentColor else colors.disabledContentColor,
    ) {
        Row(
            modifier = Modifier.width(96.dp).heightIn(min = 40.dp)
                .then(rowModifier)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (isToday) R.drawable.ic_vault_today_filled else R.drawable.ic_vault_today),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                label,
                modifier = labelModifier,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
