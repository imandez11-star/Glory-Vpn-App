package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppLanguage
import com.example.model.SplitTunnelConfig
import com.example.model.SubscriptionInfo
import com.example.ui.strings.LocalGloryStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalGloryColors
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.util.GloryJalaliCalendar
import com.example.util.PresenceStatus
import java.util.Locale

@Composable
fun GloryDrawerContent(
    language: AppLanguage,
    subscription: SubscriptionInfo,
    effectiveUsedBytes: Long,
    sessionTrafficBytes: Long,
    bypassIran: Boolean,
    splitConfig: SplitTunnelConfig,
    hasLogErrors: Boolean,
    appVersionText: String,
    presenceStatus: PresenceStatus?,
    isCheckingUpdates: Boolean,
    onCopySubLink: () -> Unit,
    onToggleBypassIran: () -> Unit,
    onOpenSplitTunneling: () -> Unit,
    onOpenLogs: () -> Unit,
    onCheckUpdates: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLanguage: () -> Unit,
    onRequestLogout: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val isPersian = language == AppLanguage.FA

    ModalDrawerSheet(
        modifier = Modifier
            .width(316.dp)
            .fillMaxHeight(),
        drawerContainerColor = palette.surface,
        drawerContentColor = palette.textPrimary,
        windowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Brand Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_glory_icon_art),
                    contentDescription = stringResource(R.string.cd_brand_logo),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(13.dp)),
                    contentScale = ContentScale.Crop
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = subscription.brandName.ifBlank { strings.appTitle },
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        letterSpacing = 1.2.sp,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(palette.emerald)
                        )
                        Text(
                            text = strings.activeSubscription,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emerald
                        )
                    }
                }
            }

            // Subscriber Information Card (Username, Exact Persian Jalali Expiry Date, Remaining Time, Live Traffic)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("drawer_subscriber_card"),
                shape = RoundedCornerShape(18.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.accentContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = strings.subscriberLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted
                                )
                                Text(
                                    text = subscription.username,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = onCopySubLink,
                            modifier = Modifier.testTag("drawer_copy_link_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = strings.copyLinkAction,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = palette.border)

                    val lowDays = !subscription.isUnlimitedTime && subscription.daysLeft in 0..3
                    val remainingText = GloryJalaliCalendar.formatRemainingDuration(
                        expireAtRaw = subscription.expireAt,
                        daysLeft = subscription.daysLeft,
                        isPersian = isPersian,
                        unlimitedLabel = strings.unlimitedLabel
                    )
                    DrawerStatRow(
                        icon = Icons.Rounded.Schedule,
                        iconTint = if (lowDays) palette.amber else palette.accent,
                        label = strings.remainingTimeLabel,
                        value = remainingText,
                        valueColor = if (lowDays) palette.amber else palette.textPrimary
                    )

                    val expireDateStr = GloryJalaliCalendar.formatExpireDate(
                        expireAtRaw = subscription.expireAt,
                        daysLeft = subscription.daysLeft,
                        isPersian = isPersian,
                        unlimitedLabel = strings.unlimitedLabel
                    )
                    DrawerStatRow(
                        icon = Icons.Rounded.CalendarMonth,
                        iconTint = palette.emerald,
                        label = strings.expireDateLabel,
                        value = expireDateStr,
                        valueColor = palette.textPrimary
                    )

                    val totalBytes = subscription.totalBytes
                    val usedText = GloryJalaliCalendar.formatBytes(effectiveUsedBytes, isPersian)
                    val quotaText = if (subscription.isUnlimitedQuota) {
                        "$usedText / ${strings.unlimitedLabel}"
                    } else {
                        val totalFmt = if (subscription.totalGB % 1.0 == 0.0) {
                            subscription.totalGB.toInt().toString()
                        } else {
                            String.format(Locale.US, "%.1f", subscription.totalGB)
                        }
                        val totalDisplay = if (isPersian) GloryJalaliCalendar.toPersianDigits("$totalFmt GB") else "$totalFmt GB"
                        "$usedText / $totalDisplay"
                    }
                    DrawerStatRow(
                        icon = Icons.Rounded.DataUsage,
                        iconTint = palette.emerald,
                        label = strings.trafficUsageLabel,
                        value = quotaText,
                        valueColor = palette.textPrimary
                    )

                    if (sessionTrafficBytes > 0L) {
                        Text(
                            text = "${strings.sessionTrafficLabel}: ${GloryJalaliCalendar.formatBytes(sessionTrafficBytes, isPersian)} • ${strings.localTrackingNote}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSubtle
                        )
                    }

                    val progress = if (totalBytes <= 0L) 0f else (effectiveUsedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    if (totalBytes > 0L) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50)),
                            color = if (progress > 0.85f) palette.amber else palette.accent,
                            trackColor = palette.elevated,
                            strokeCap = StrokeCap.Round
                        )
                    }

                    val maxDev = presenceStatus?.maxDevices?.takeIf { it > 0 } ?: subscription.maxDevices
                    val onlineCnt = presenceStatus?.onlineCount ?: 0
                    val clientIp = presenceStatus?.clientIp.orEmpty()
                    if (maxDev > 0 || onlineCnt > 0 || clientIp.isNotBlank()) {
                        HorizontalDivider(color = palette.border)
                        if (maxDev > 0 || onlineCnt > 0) {
                            val devText = if (maxDev > 0) "$onlineCnt / $maxDev" else "$onlineCnt"
                            DrawerStatRow(
                                icon = Icons.Rounded.Devices,
                                iconTint = if (presenceStatus?.allowed == false) palette.crimson else palette.accent,
                                label = strings.onlineDevicesLabel,
                                value = if (isPersian) GloryJalaliCalendar.toPersianDigits(devText) else devText,
                                valueColor = if (presenceStatus?.allowed == false) palette.crimson else palette.textPrimary
                            )
                        }
                        if (clientIp.isNotBlank()) {
                            DrawerStatRow(
                                icon = Icons.Outlined.Public,
                                iconTint = palette.emerald,
                                label = strings.clientIpLabel,
                                value = clientIp,
                                valueColor = palette.accent
                            )
                        }
                    }
                }
            }

            // Smart Routing: Bypass Iran Sites & IPs
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onToggleBypassIran)
                    .testTag("drawer_bypass_iran_toggle"),
                shape = RoundedCornerShape(14.dp),
                color = if (bypassIran) palette.emeraldContainer.copy(alpha = 0.55f) else palette.card,
                border = BorderStroke(1.dp, if (bypassIran) palette.emerald.copy(alpha = 0.55f) else palette.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Public,
                            contentDescription = null,
                            tint = if (bypassIran) palette.emerald else palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = strings.bypassIranTitle,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = strings.bypassIranSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = bypassIran,
                        onCheckedChange = { onToggleBypassIran() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.emerald
                        )
                    )
                }
            }

            // Navigation Actions
            val splitBadge = if (splitConfig.enabled) {
                "${splitConfig.selectedPackages.size} ${strings.splitActiveCount}"
            } else {
                strings.splitOffLabel
            }
            DrawerActionItem(
                icon = Icons.AutoMirrored.Outlined.CallSplit,
                iconTint = palette.accent,
                title = strings.splitTunnelTitle,
                badgeText = splitBadge,
                badgeColor = if (splitConfig.enabled) palette.emerald else palette.textMuted,
                badgeBg = if (splitConfig.enabled) palette.emeraldContainer else palette.elevated,
                testTag = "drawer_split_tunneling",
                onClick = onOpenSplitTunneling
            )

            DrawerActionItem(
                icon = Icons.Outlined.Terminal,
                iconTint = if (hasLogErrors) palette.crimson else palette.amber,
                title = strings.logsTitle,
                badgeText = if (hasLogErrors) "!" else null,
                badgeColor = palette.crimson,
                badgeBg = palette.crimsonContainer,
                testTag = "drawer_logs",
                onClick = onOpenLogs
            )

            DrawerActionItem(
                icon = Icons.Rounded.SystemUpdate,
                iconTint = palette.emerald,
                title = if (isCheckingUpdates) strings.checkingUpdatesLabel else strings.checkUpdatesAction,
                testTag = "drawer_check_updates",
                onClick = onCheckUpdates
            )

            HorizontalDivider(color = palette.border)

            // Appearance Toggle Row (Dark / Light)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onToggleTheme)
                    .testTag("drawer_theme_toggle"),
                shape = RoundedCornerShape(14.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (palette.isDark) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = if (palette.isDark) strings.darkModeLabel else strings.lightModeLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = palette.textPrimary
                        )
                    }
                    Switch(
                        checked = palette.isDark,
                        onCheckedChange = { onToggleTheme() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent
                        )
                    )
                }
            }

            // Language Switcher Row
            DrawerActionItem(
                icon = Icons.Outlined.Language,
                iconTint = palette.accent,
                title = strings.languageLabel,
                badgeText = strings.languageToggleLabel,
                badgeColor = palette.accent,
                badgeBg = palette.accentContainer,
                testTag = "drawer_language_toggle",
                onClick = onToggleLanguage
            )

            // Sign Out Row
            DrawerActionItem(
                icon = Icons.AutoMirrored.Rounded.Logout,
                iconTint = palette.crimson,
                title = strings.logoutAction,
                titleColor = palette.crimson,
                testTag = "drawer_logout",
                onClick = onRequestLogout
            )

            Spacer(modifier = Modifier.height(10.dp))

            // App Version Footer
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("drawer_app_version"),
                shape = RoundedCornerShape(14.dp),
                color = palette.elevated,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Verified,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = strings.appVersionLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textMuted
                        )
                    }
                    Text(
                        text = appVersionText,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerStatRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    value: String,
    valueColor: Color
) {
    val palette = LocalGloryColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textMuted
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DrawerActionItem(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    titleColor: Color? = null,
    badgeText: String? = null,
    badgeColor: Color = Color.Unspecified,
    badgeBg: Color = Color.Unspecified,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = LocalGloryColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = titleColor ?: palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!badgeText.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}
