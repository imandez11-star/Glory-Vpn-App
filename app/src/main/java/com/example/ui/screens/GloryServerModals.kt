package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.ui.strings.LocalGloryStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalGloryColors
import com.example.util.AppUpdateInfo
import com.example.util.PresenceStatus
import com.example.util.ServerAnnouncementInfo

@Composable
fun GloryUpdateDialog(
    update: AppUpdateInfo,
    isDownloading: Boolean,
    progressPercent: Int,
    progressDetail: String?,
    errorMessage: String?,
    downloadCompleted: Boolean,
    onStartDownload: () -> Unit,
    onOpenDownloadUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current

    AlertDialog(
        onDismissRequest = {
            if (!update.force && !isDownloading) onDismiss()
        },
        properties = DialogProperties(
            dismissOnBackPress = !update.force && !isDownloading,
            dismissOnClickOutside = !update.force && !isDownloading
        ),
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textMuted,
        icon = {
            Icon(
                imageVector = Icons.Rounded.SystemUpdate,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = strings.updateAvailableTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = palette.textPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.accentContainer
                ) {
                    Text(
                        text = "v${update.version}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (update.changelog.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.elevated,
                        border = BorderStroke(1.dp, palette.border)
                    ) {
                        Text(
                            text = update.changelog,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                if (update.force) {
                    Text(
                        text = strings.updateForcedNote,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.amber
                    )
                }
                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = progressDetail ?: strings.updateDownloadingLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent
                        )
                        if (progressPercent in 0..100) {
                            LinearProgressIndicator(
                                progress = { progressPercent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = palette.accent,
                                trackColor = palette.elevated,
                                strokeCap = StrokeCap.Round
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = palette.accent,
                                trackColor = palette.elevated
                            )
                        }
                    }
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.crimson
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (downloadCompleted) {
                        onOpenDownloadUrl(update.downloadUrl)
                    } else {
                        onStartDownload()
                    }
                },
                enabled = !isDownloading,
                modifier = Modifier.testTag("update_download_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent
                )
            ) {
                Text(
                    text = if (downloadCompleted) strings.updateOpenDownloadAction else strings.updateDownloadAction
                )
            }
        },
        dismissButton = {
            if (!update.force && !isDownloading) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("update_later_button")
                ) {
                    Text(strings.updateLaterAction, color = palette.textMuted)
                }
            }
        }
    )
}

@Composable
fun GloryAnnouncementDialog(
    announcement: ServerAnnouncementInfo,
    onOpenActionUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textMuted,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Campaign,
                contentDescription = null,
                tint = palette.emerald,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Text(
                text = announcement.title.ifBlank { strings.announcementDefaultTitle },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = palette.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = announcement.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("announcement_ok_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.emerald,
                    contentColor = Color.White
                )
            ) {
                Text(strings.announcementOkAction)
            }
        },
        dismissButton = {
            val actionUrl = announcement.actionUrl
            val actionLabel = announcement.actionLabel
            if (!actionUrl.isNullOrBlank() && !actionLabel.isNullOrBlank()) {
                OutlinedButton(
                    onClick = {
                        onOpenActionUrl(actionUrl)
                        onDismiss()
                    },
                    modifier = Modifier.testTag("announcement_action_button")
                ) {
                    Text(actionLabel, color = palette.accent)
                }
            }
        }
    )
}

@Composable
fun GloryDeviceLimitDialog(
    presence: PresenceStatus,
    isLimitBlocked: Boolean,
    currentDeviceId: String,
    kickingDeviceId: String?,
    onKickDevice: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val accentTint = if (isLimitBlocked) palette.crimson else palette.accent
    val pillBg = if (isLimitBlocked) palette.crimsonContainer else palette.accentContainer

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textMuted,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Devices,
                contentDescription = null,
                tint = accentTint,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Text(
                text = if (isLimitBlocked) strings.deviceLimitTitle else strings.activeDevicesDialogTitle,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = accentTint
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isLimitBlocked) {
                        presence.reason ?: strings.deviceLimitDefaultReason
                    } else {
                        strings.activeDevicesDialogDesc
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )
                if (presence.maxDevices > 0 || presence.onlineCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = pillBg
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.onlineDevicesLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = accentTint
                            )
                            Text(
                                text = if (presence.maxDevices > 0) {
                                    "\u2066${presence.onlineCount} / ${presence.maxDevices}\u2069"
                                } else {
                                    "\u2066${presence.onlineCount}\u2069"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = accentTint
                            )
                        }
                    }
                }
                if (presence.activeDevices.isNotEmpty()) {
                    Text(
                        text = strings.deviceLimitActiveListLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textMuted
                    )
                    presence.activeDevices.forEach { dev ->
                        val isSelf = currentDeviceId.isNotBlank() && dev.deviceId == currentDeviceId
                        val isKickingThis = kickingDeviceId != null && kickingDeviceId == dev.deviceId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.elevated,
                            border = BorderStroke(
                                1.dp,
                                if (isSelf) palette.emerald.copy(alpha = 0.45f) else palette.border
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = dev.deviceName,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val metaLine = buildString {
                                        append(dev.platform.uppercase())
                                        if (dev.ip.isNotBlank()) {
                                            append(" • ")
                                            append(dev.ip)
                                        }
                                    }
                                    Text(
                                        text = "\u2066$metaLine\u2069",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp,
                                        color = palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (isSelf) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = palette.emeraldContainer
                                    ) {
                                        Text(
                                            text = strings.currentDeviceBadge,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = palette.emerald,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                    }
                                } else if (dev.deviceId.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = { onKickDevice(dev.deviceId) },
                                        enabled = kickingDeviceId == null,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("kick_device_${dev.deviceId}"),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, palette.crimson.copy(alpha = 0.55f)),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = palette.crimsonContainer.copy(alpha = 0.45f),
                                            contentColor = palette.crimson
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        if (isKickingThis) {
                                            CircularProgressIndicator(
                                                color = palette.crimson,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        } else {
                                            Text(
                                                text = strings.kickDeviceAction,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onRetry,
                modifier = Modifier.testTag("device_limit_retry_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent
                )
            ) {
                Text(if (isLimitBlocked) strings.retryAction else strings.refreshAction)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("device_limit_dismiss_button")
            ) {
                Text(
                    text = if (isLimitBlocked) strings.cancelAction else strings.closeAction,
                    color = palette.textMuted
                )
            }
        }
    )
}
