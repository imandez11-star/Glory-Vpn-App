package com.v2ray.ang.glory

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GloryInstalledApp(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean
)

@Composable
fun GloryProductionDrawer(
    isPersian: Boolean,
    sub: GlorySubInfo,
    liveSessionBytes: Long,
    pendingTrafficBytes: Long,
    hasLogErrors: Boolean,
    presence: GloryPresenceResult?,
    onCopySubLink: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenManageDevices: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onRequestLogout: () -> Unit
) {
    val palette = LocalGloryPalette.current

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
            // Brand header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.glory_icon_art),
                    contentDescription = "Glory VPN",
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(13.dp)),
                    contentScale = ContentScale.Crop
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sub.brandName.ifBlank { "GLORY VPN" },
                        fontFamily = GlorySpaceGroteskFont,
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
                            text = if (isPersian) "اشتراک فعال" else "Active Plan",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.emerald
                        )
                    }
                }
            }

            // Subscriber info card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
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
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.accentContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = GloryIcons.Person,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = if (isPersian) "نام مشترک" else "Subscriber",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted
                                )
                                Text(
                                    text = sub.username,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(onClick = onCopySubLink) {
                            Icon(
                                imageVector = GloryIcons.Copy,
                                contentDescription = if (isPersian) "کپی لینک" else "Copy Link",
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = palette.border)

                    val isUnlimitedTime = sub.expireAt <= 0L && sub.daysLeft >= 999
                    val lowDays = !isUnlimitedTime && sub.daysLeft <= 3
                    val remainingStr = GloryJalali.formatRemainingDuration(sub.expireAt, sub.daysLeft, isPersian)
                    DrawerInfoRow(
                        label = if (isPersian) "اعتبار باقی‌مانده" else "Time Left",
                        value = remainingStr,
                        valueColor = if (lowDays) palette.amber else palette.textPrimary
                    )

                    val expireStr = GloryJalali.formatExpireDate(sub.expireAt, isPersian)
                    DrawerInfoRow(
                        label = if (isPersian) "تاریخ انقضا (شمسی)" else "Expires On",
                        value = expireStr,
                        valueColor = palette.accent
                    )

                    val effectiveUsed = (sub.usedBytes + pendingTrafficBytes).coerceAtLeast(0L)
                    val totalBytes = (sub.totalGB * 1_073_741_824.0).toLong().coerceAtLeast(0L)
                    val progress = if (sub.isUnlimitedQuota || totalBytes <= 0L) {
                        0f
                    } else {
                        (effectiveUsed.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    }
                    val quotaValue = GloryJalali.formatQuotaRatio(
                        usedBytes = effectiveUsed,
                        totalGB = sub.totalGB,
                        isUnlimited = sub.isUnlimitedQuota,
                        isPersian = isPersian
                    )
                    DrawerInfoRow(
                        label = if (isPersian) "حجم مصرفی" else "Data Quota",
                        value = quotaValue,
                        valueColor = if (progress > 0.9f) palette.crimson else palette.emerald
                    )

                    if (!sub.isUnlimitedQuota) {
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

                    if (liveSessionBytes > 0L) {
                        DrawerInfoRow(
                            label = if (isPersian) "مصرف نشست فعلی" else "This Session",
                            value = GloryJalali.formatBytes(liveSessionBytes, isPersian),
                            valueColor = palette.textMuted
                        )
                    }

                    val maxDev = presence?.maxDevices?.takeIf { it > 0 } ?: sub.maxDevices
                    val onlineCnt = presence?.onlineCount ?: 0
                    val clientIp = presence?.clientIp.orEmpty()
                    if (maxDev > 0 || onlineCnt > 0 || clientIp.isNotBlank()) {
                        HorizontalDivider(color = palette.border)
                        if (maxDev > 0 || onlineCnt > 0) {
                            DrawerInfoRow(
                                label = if (isPersian) "دستگاه‌های آنلاین" else "Online Devices",
                                value = GloryJalali.formatDeviceRatio(onlineCnt, maxDev, isPersian),
                                valueColor = if (presence?.allowed == false) palette.crimson else palette.accent
                            )
                        }
                        if (clientIp.isNotBlank()) {
                            DrawerInfoRow(
                                label = if (isPersian) "آی‌پی اتصال" else "Client IP",
                                value = "\u2066$clientIp\u2069",
                                valueColor = palette.emerald,
                                mono = true
                            )
                        }
                    }
                }
            }

            // Manage Active Devices
            val maxDevItem = presence?.maxDevices?.takeIf { it > 0 } ?: sub.maxDevices
            val onlineCntItem = presence?.onlineCount ?: 0
            if (maxDevItem > 0 || onlineCntItem > 0 || presence?.activeDevices?.isNotEmpty() == true) {
                ProdDrawerItem(
                    icon = GloryIcons.Devices,
                    iconTint = if (presence?.allowed == false) palette.crimson else palette.accent,
                    title = if (isPersian) "مدیریت دستگاه‌های متصل" else "Manage Active Devices",
                    badgeText = GloryJalali.formatDeviceRatio(onlineCntItem, maxDevItem, isPersian),
                    badgeColor = if (presence?.allowed == false) palette.crimson else palette.accent,
                    badgeBg = if (presence?.allowed == false) palette.crimsonContainer else palette.accentContainer,
                    onClick = onOpenManageDevices
                )
            }

            // Renew Subscription & Direct Support (when provided by panel)
            val renewUrl = sub.renewUrl?.takeIf { it.isNotBlank() }
            if (renewUrl != null) {
                ProdDrawerItem(
                    icon = GloryIcons.Renew,
                    iconTint = palette.amber,
                    title = if (isPersian) "تمدید اشتراک" else "Renew Subscription",
                    titleColor = palette.amber,
                    onClick = { onOpenExternalUrl(renewUrl) }
                )
            }
            val supportUrl = sub.supportUrl?.takeIf { it.isNotBlank() }
            if (supportUrl != null) {
                ProdDrawerItem(
                    icon = GloryIcons.Support,
                    iconTint = palette.emerald,
                    title = if (isPersian) "پشتیبانی مستقیم" else "Direct Support",
                    onClick = { onOpenExternalUrl(supportUrl) }
                )
            }

            // Single consolidated Settings entry
            ProdDrawerItem(
                icon = GloryIcons.Settings,
                iconTint = palette.accent,
                title = if (isPersian) "تنظیمات" else "Settings",
                badgeText = if (hasLogErrors) "!" else null,
                badgeColor = palette.crimson,
                badgeBg = palette.crimsonContainer,
                onClick = onOpenSettings
            )

            // Logout
            ProdDrawerItem(
                icon = GloryIcons.Logout,
                iconTint = palette.crimson,
                title = if (isPersian) "خروج از اشتراک" else "Sign Out",
                titleColor = palette.crimson,
                onClick = onRequestLogout
            )

            Spacer(modifier = Modifier.weight(1f))
            Spacer(modifier = Modifier.height(10.dp))

            // App Version Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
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
                    Text(
                        text = if (isPersian) "نسخه برنامه" else "App Version",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textMuted
                    )
                    Text(
                        text = "\u2066v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\u2069",
                        fontFamily = GloryMonoFont,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun GloryProductionSettingsScreen(
    isPersian: Boolean,
    bypassIran: Boolean,
    adBlockEnabled: Boolean,
    splitEnabled: Boolean,
    splitCount: Int,
    hasLogErrors: Boolean,
    isCheckingUpdates: Boolean,
    onBack: () -> Unit,
    onToggleBypassIran: (Boolean) -> Unit,
    onToggleAdBlock: (Boolean) -> Unit,
    onOpenSplitTunneling: () -> Unit,
    onOpenLogs: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenCoreSettings: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLanguage: () -> Unit
) {
    BackHandler(onBack = onBack)
    val palette = LocalGloryPalette.current

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = GloryIcons.Back, contentDescription = "Back", tint = palette.textPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPersian) "تنظیمات" else "Settings",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = palette.textPrimary
                        )
                        Text(
                            text = if (isPersian) "مسیریابی، ابزارها، ظاهر و بروزرسانی برنامه" else "Routing, tools, appearance & updates",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                }

                Text(
                    text = if (isPersian) "مسیریابی و ابزارها" else "Routing & Tools",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = palette.accent,
                    modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                )

                // Bypass Iran Sites & IPs Toggle
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onToggleBypassIran(!bypassIran) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (bypassIran) palette.emeraldContainer.copy(alpha = 0.55f) else palette.card,
                    border = BorderStroke(1.dp, if (bypassIran) palette.emerald.copy(alpha = 0.45f) else palette.border)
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
                                imageVector = GloryIcons.Shield,
                                contentDescription = null,
                                tint = if (bypassIran) palette.emerald else palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = if (isPersian) "دور زدن سایت‌های ایران" else "Bypass Iran Sites & IPs",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isPersian) "اتصال مستقیم بانک‌ها و سایت‌های .ir" else "Direct routing for .ir & Iranian IPs",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Switch(
                            checked = bypassIran,
                            onCheckedChange = onToggleBypassIran,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.onAccent,
                                checkedTrackColor = palette.emerald
                            )
                        )
                    }
                }

                // Ad Blocker Toggle
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onToggleAdBlock(!adBlockEnabled) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (adBlockEnabled) palette.accentContainer.copy(alpha = 0.45f) else palette.card,
                    border = BorderStroke(1.dp, if (adBlockEnabled) palette.accent.copy(alpha = 0.50f) else palette.border)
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
                                imageVector = GloryIcons.AdBlock,
                                contentDescription = null,
                                tint = if (adBlockEnabled) palette.accent else palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = if (isPersian) "مسدودسازی تبلیغات (Ad Blocker)" else "Ad & Tracker Blocker",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isPersian) "حذف تبلیغات سایت‌ها، بازی‌ها و ردیاب‌ها (در هسته Xray)" else "Blocks web, game & tracker ad networks in Xray core",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Switch(
                            checked = adBlockEnabled,
                            onCheckedChange = onToggleAdBlock,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.onAccent,
                                checkedTrackColor = palette.accent
                            )
                        )
                    }
                }

                val splitBadge = if (splitEnabled) {
                    if (isPersian) "${GloryJalali.toPersianDigits(splitCount.toString())} برنامه" else "$splitCount apps"
                } else {
                    if (isPersian) "خاموش" else "Off"
                }
                ProdDrawerItem(
                    icon = GloryIcons.SplitTunnel,
                    iconTint = palette.accent,
                    title = if (isPersian) "تونل‌زنی انتخابی (Split Tunneling)" else "Split Tunneling",
                    badgeText = splitBadge,
                    badgeColor = if (splitEnabled) palette.emerald else palette.textMuted,
                    badgeBg = if (splitEnabled) palette.emeraldContainer else palette.elevated,
                    onClick = onOpenSplitTunneling
                )

                ProdDrawerItem(
                    icon = GloryIcons.Terminal,
                    iconTint = if (hasLogErrors) palette.crimson else palette.amber,
                    title = if (isPersian) "لاگ زنده و عیب‌یابی" else "Live Connection Logs",
                    badgeText = if (hasLogErrors) "!" else null,
                    badgeColor = palette.crimson,
                    badgeBg = palette.crimsonContainer,
                    onClick = onOpenLogs
                )

                ProdDrawerItem(
                    icon = GloryIcons.Settings,
                    iconTint = palette.textMuted,
                    title = if (isPersian) "تنظیمات هسته Xray" else "Xray Core Settings",
                    onClick = onOpenCoreSettings
                )

                Text(
                    text = if (isPersian) "ظاهر و زبان" else "Appearance & Language",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = palette.accent,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp)
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onToggleTheme),
                    shape = RoundedCornerShape(14.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (palette.isDark) GloryIcons.Moon else GloryIcons.Sun,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = if (palette.isDark) {
                                    if (isPersian) "حالت شب (Dark)" else "Dark Mode"
                                } else {
                                    if (isPersian) "حالت روز (Light)" else "Light Mode"
                                },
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

                ProdDrawerItem(
                    icon = GloryIcons.Globe,
                    iconTint = palette.accent,
                    title = if (isPersian) "زبان برنامه" else "Language",
                    badgeText = if (isPersian) "EN" else "فارسی",
                    badgeColor = palette.accent,
                    badgeBg = palette.accentContainer,
                    onClick = onToggleLanguage
                )

                Text(
                    text = if (isPersian) "بروزرسانی و درباره برنامه" else "Updates & About",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = palette.accent,
                    modifier = Modifier.padding(start = 6.dp, top = 6.dp)
                )

                ProdDrawerItem(
                    icon = GloryIcons.Download,
                    iconTint = palette.emerald,
                    title = if (isCheckingUpdates) {
                        if (isPersian) "در حال بررسی بروزرسانی..." else "Checking updates..."
                    } else {
                        if (isPersian) "بررسی بروزرسانی جدید" else "Check for Updates"
                    },
                    onClick = onCheckUpdates
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = palette.elevated,
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isPersian) "نسخه برنامه" else "App Version",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textMuted
                        )
                        Text(
                            text = "\u2066v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\u2069",
                            fontFamily = GloryMonoFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerInfoRow(
    label: String,
    value: String,
    valueColor: Color,
    mono: Boolean = false
) {
    val palette = LocalGloryPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = if (mono) GloryMonoFont else MaterialTheme.typography.labelLarge.fontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = valueColor
        )
    }
}

@Composable
private fun ProdDrawerItem(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    titleColor: Color? = null,
    badgeText: String? = null,
    badgeColor: Color = Color.Unspecified,
    badgeBg: Color = Color.Unspecified,
    onClick: () -> Unit
) {
    val palette = LocalGloryPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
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
                Surface(shape = RoundedCornerShape(8.dp), color = badgeBg) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun GloryProductionLogsScreen(
    isPersian: Boolean,
    logs: List<GloryLogEntry>,
    health: GloryAssetHealth,
    onBack: () -> Unit,
    onCopyFullReport: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenNativeLogcat: () -> Unit
) {
    BackHandler(onBack = onBack)

    val palette = LocalGloryPalette.current
    var selectedFilter by remember { mutableIntStateOf(0) } // 0=All, 1=Errors, 2=VPN

    val filtered = remember(logs, selectedFilter) {
        when (selectedFilter) {
            1 -> logs.filter { it.level == GloryLogLevel.ERROR || it.level == GloryLogLevel.WARN }
            2 -> logs.filter { it.tag in setOf("VPN", "DAEMON", "TEST", "BEST", "NODE", "SPLIT") }
            else -> logs
        }.reversed()
    }

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(imageVector = GloryIcons.Back, contentDescription = "Back", tint = palette.textPrimary)
                        }
                        Column {
                            Text(
                                text = if (isPersian) "لاگ زنده اتصال" else "Live Connection Logs",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = palette.textPrimary
                            )
                            Text(
                                text = if (isPersian) "وضعیت هسته Xray، فایل‌های Geo و رویدادها" else "Xray core, Geo assets & daemon events",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onCopyFullReport) {
                            Icon(imageVector = GloryIcons.Copy, contentDescription = "Copy", tint = palette.accent, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onClearLogs) {
                            Icon(imageVector = GloryIcons.Delete, contentDescription = "Clear", tint = palette.crimson, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Core & Assets Health Strip
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.border)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HealthBadge(Modifier.weight(1f), "Xray Core", health.gojniLibKb > 0)
                            HealthBadge(Modifier.weight(1f), "HevTUN", health.hevLibKb > 0)
                            HealthBadge(Modifier.weight(1f), "GeoIP", health.geoipKb > 0)
                            HealthBadge(Modifier.weight(1f), "GeoSite", health.geositeKb > 0)
                        }
                        OutlinedButton(
                            onClick = onOpenNativeLogcat,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.accentContainer.copy(alpha = 0.45f),
                                contentColor = palette.accent
                            )
                        ) {
                            Icon(imageVector = GloryIcons.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isPersian) "باز کردن Logcat زنده هسته Xray" else "Open Native Xray Logcat",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                // Filter Chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0 to (if (isPersian) "همه" else "All"),
                        1 to (if (isPersian) "خطاها" else "Errors"),
                        2 to (if (isPersian) "اتصال" else "VPN")
                    ).forEach { (idx, label) ->
                        FilterChip(
                            selected = selectedFilter == idx,
                            onClick = { selectedFilter = idx },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accentContainer,
                                selectedLabelColor = palette.accent,
                                containerColor = palette.card,
                                labelColor = palette.textMuted
                            ),
                            border = BorderStroke(1.dp, if (selectedFilter == idx) palette.accent.copy(alpha = 0.5f) else palette.border)
                        )
                    }
                }

                // Log list
                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isPersian) "رویدادی ثبت نشده است" else "No log events yet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            val (lvlColor, lvlBg) = when (entry.level) {
                                GloryLogLevel.ERROR -> palette.crimson to palette.crimsonContainer
                                GloryLogLevel.WARN -> palette.amber to palette.amberContainer
                                GloryLogLevel.SUCCESS -> palette.emerald to palette.emeraldContainer
                                GloryLogLevel.INFO -> palette.accent to palette.accentContainer
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 5.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(lvlColor)
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(shape = RoundedCornerShape(6.dp), color = lvlBg) {
                                                Text(
                                                    text = entry.tag,
                                                    fontFamily = GloryMonoFont,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = lvlColor,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = entry.timestamp,
                                                fontFamily = GloryMonoFont,
                                                fontSize = 11.sp,
                                                color = palette.textSubtle
                                            )
                                        }
                                        Text(
                                            text = entry.message,
                                            fontFamily = GloryMonoFont,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            color = palette.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthBadge(modifier: Modifier, label: String, ok: Boolean) {
    val palette = LocalGloryPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (ok) palette.emeraldContainer else palette.crimsonContainer
    ) {
        Column(
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                fontFamily = GloryMonoFont,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (ok) palette.emerald else palette.crimson,
                maxLines = 1
            )
            Text(
                text = if (ok) "OK" else "MISS",
                fontFamily = GloryMonoFont,
                fontSize = 9.sp,
                color = if (ok) palette.emerald else palette.crimson
            )
        }
    }
}

@Composable
fun GloryProductionSplitTunnelScreen(
    isPersian: Boolean,
    enabled: Boolean,
    bypassApps: Boolean,
    selectedPackages: Set<String>,
    onBack: () -> Unit,
    onSave: (enabled: Boolean, bypassApps: Boolean, packages: Set<String>) -> Unit
) {
    BackHandler(onBack = onBack)

    val palette = LocalGloryPalette.current
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<GloryInstalledApp>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    var selectedOnly by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            try {
                val pm = context.packageManager
                val selfPkg = context.packageName
                val raw = try {
                    pm.getInstalledApplications(0)
                } catch (_: Throwable) {
                    emptyList()
                }
                val launcherApps = try {
                    val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    pm.queryIntentActivities(mainIntent, 0).mapNotNull { it.activityInfo?.applicationInfo }
                } catch (_: Throwable) {
                    emptyList()
                }
                (raw + launcherApps)
                    .distinctBy { it.packageName }
                    .filter { it.packageName != selfPkg }
                    .map { info ->
                        val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        val label = try {
                            pm.getApplicationLabel(info).toString().ifBlank { info.packageName }
                        } catch (_: Throwable) {
                            info.packageName
                        }
                        GloryInstalledApp(info.packageName, label, isSys)
                    }
                    .sortedWith(compareBy<GloryInstalledApp>({ it.isSystemApp }, { it.appName.lowercase(Locale.US) }))
            } catch (_: Throwable) {
                emptyList()
            }
        }
        isLoading = false
    }

    val displayed = remember(apps, searchQuery, showSystem, selectedOnly, selectedPackages) {
        val q = searchQuery.trim().lowercase(Locale.US)
        apps.filter { app ->
            (showSystem || !app.isSystemApp) &&
                (!selectedOnly || app.packageName in selectedPackages) &&
                (q.isEmpty() || app.appName.lowercase(Locale.US).contains(q) || app.packageName.lowercase(Locale.US).contains(q))
        }.sortedWith(
            compareByDescending<GloryInstalledApp> { it.packageName in selectedPackages }
                .thenBy { it.appName.lowercase(Locale.US) }
        )
    }

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = GloryIcons.Back, contentDescription = "Back", tint = palette.textPrimary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPersian) "تونل‌زنی انتخابی (Split Tunneling)" else "Split Tunneling",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isPersian) "تعیین کنید کدام برنامه‌ها از VPN و کدام مستقیم متصل شوند" else "Control exactly which apps route through VPN or direct",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                }

                // Master Switch
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, if (enabled) palette.accent.copy(alpha = 0.55f) else palette.border)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isPersian) "فعال‌سازی Split Tunneling" else "Enable Split Tunneling",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = palette.textPrimary
                            )
                            Text(
                                text = if (enabled) {
                                    if (isPersian) {
                                        val modeTag = if (bypassApps) "عبور مستقیم" else "فقط VPN"
                                        "${GloryJalali.toPersianDigits(selectedPackages.size.toString())} برنامه در حالت «$modeTag»"
                                    } else {
                                        val modeTag = if (bypassApps) "Bypass" else "VPN Only"
                                        "${selectedPackages.size} apps in $modeTag mode"
                                    }
                                } else {
                                    if (isPersian) "خاموش — ترافیک تمام برنامه‌ها از VPN عبور می‌کند" else "Off — all device apps route through VPN"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (enabled) palette.emerald else palette.textMuted
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onSave(it, bypassApps, selectedPackages) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.onAccent,
                                checkedTrackColor = palette.accent
                            )
                        )
                    }
                }

                // Mode Cards
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SplitModeCard(
                        modifier = Modifier.weight(1f),
                        title = if (isPersian) "عبور مستقیم (بدون VPN)" else "Bypass VPN (Direct)",
                        desc = if (isPersian) "همه با VPN؛ فقط تیک‌خورده‌ها مستقیم (مناسب بانک‌ها)" else "All via VPN; checked apps go direct (e.g. banking)",
                        selected = bypassApps,
                        enabled = enabled,
                        onClick = { onSave(enabled, true, selectedPackages) }
                    )
                    SplitModeCard(
                        modifier = Modifier.weight(1f),
                        title = if (isPersian) "فقط برنامه‌های انتخابی" else "Only Selected via VPN",
                        desc = if (isPersian) "همه مستقیم؛ فقط تیک‌خورده‌ها با VPN (مناسب تلگرام/دیسکورد)" else "All direct; only checked apps use VPN",
                        selected = !bypassApps,
                        enabled = enabled,
                        onClick = { onSave(enabled, false, selectedPackages) }
                    )
                }

                // Contextual Plain-Language Guide Banner
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (enabled) palette.accentContainer.copy(alpha = 0.28f) else palette.elevated.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, if (enabled) palette.accent.copy(alpha = 0.35f) else palette.border)
                ) {
                    Text(
                        text = when {
                            !enabled -> if (isPersian) {
                                "راهنما: در حالت خاموش، همه برنامه‌های گوشی از VPN عبور می‌کنند. برای جدا کردن برنامه‌های ایرانی یا انتخاب چند برنامه خاص، کلید بالا را روشن کنید."
                            } else {
                                "Guide: While disabled, all apps use the VPN tunnel. Turn on Split Tunneling above to bypass local apps or isolate specific apps."
                            }
                            bypassApps -> if (isPersian) {
                                "حالت عبور مستقیم فعال است: کل گوشی از VPN رد می‌شود، اما برنامه‌هایی که پایین تیک می‌زنید مستقیم با اینترنت خودتان وصل می‌شوند (عالی برای همراه بانک، اسنپ، دیوار و بازی‌های آنلاین)."
                            } else {
                                "Bypass mode active: All apps use VPN except the ones checked below, which connect directly without VPN (ideal for banking & local apps)."
                            }
                            else -> if (isPersian) {
                                "حالت فقط برنامه‌های انتخابی فعال است: اینترنت کل گوشی مستقیم می‌ماند و فقط برنامه‌های تیک‌خورده پایین از VPN عبور می‌کنند (عالی وقتی فقط تلگرام، اینستاگرام، یوتیوب یا دیسکورد را با VPN می‌خواهید)."
                            } else {
                                "VPN-Only mode active: Your phone stays on direct internet and ONLY the apps checked below route through VPN (ideal for Telegram, Instagram, YouTube or Discord)."
                            }
                        },
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 18.sp),
                        color = palette.textPrimary.copy(alpha = 0.92f),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }

                // Search bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            text = if (isPersian) "جستجوی نام برنامه یا پکیج..." else "Search app or package...",
                            color = palette.textSubtle
                        )
                    },
                    leadingIcon = { Icon(imageVector = GloryIcons.Search, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(imageVector = GloryIcons.Close, contentDescription = "Clear", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    )
                )

                // Filters + Clear/Select All
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedOnly,
                            onClick = { selectedOnly = !selectedOnly },
                            label = {
                                Text(
                                    text = if (isPersian) "انتخاب‌شده (${selectedPackages.size})" else "Selected (${selectedPackages.size})",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accentContainer,
                                selectedLabelColor = palette.accent
                            )
                        )
                        FilterChip(
                            selected = showSystem,
                            onClick = { showSystem = !showSystem },
                            label = {
                                Text(
                                    text = if (isPersian) "سیستمی" else "System",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accentContainer,
                                selectedLabelColor = palette.accent
                            )
                        )
                    }

                    TextButton(
                        onClick = {
                            if (selectedPackages.isNotEmpty()) {
                                onSave(enabled, bypassApps, emptySet())
                            } else {
                                onSave(enabled, bypassApps, displayed.map { it.packageName }.toSet())
                            }
                        }
                    ) {
                        Text(
                            text = if (selectedPackages.isNotEmpty()) {
                                if (isPersian) "پاک کردن همه" else "Clear All"
                            } else {
                                if (isPersian) "انتخاب همه" else "Select All"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent
                        )
                    }
                }

                // Apps List
                if (isLoading) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = palette.accent)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(displayed, key = { it.packageName }) { app ->
                            val isChecked = app.packageName in selectedPackages
                            ProdAppSplitRow(
                                app = app,
                                checked = isChecked,
                                enabled = enabled,
                                onToggle = {
                                    val next = if (isChecked) selectedPackages - app.packageName else selectedPackages + app.packageName
                                    onSave(enabled, bypassApps, next)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitModeCard(
    modifier: Modifier,
    title: String,
    desc: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalGloryPalette.current
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (selected && enabled) palette.accentContainer else palette.card,
        border = BorderStroke(
            width = if (selected && enabled) 1.5.dp else 1.dp,
            color = if (selected && enabled) palette.accent else palette.border
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = if (selected && enabled) palette.accent else palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.labelSmall,
                lineHeight = 15.sp,
                color = palette.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ProdAppSplitRow(
    app: GloryInstalledApp,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val context = LocalContext.current
    var iconBitmap by remember(app.packageName) { mutableStateOf(ProdAppIconCache.get(app.packageName)) }

    LaunchedEffect(app.packageName) {
        if (iconBitmap == null) {
            iconBitmap = withContext(Dispatchers.IO) {
                try {
                    val d = context.packageManager.getApplicationIcon(app.packageName)
                    drawableToBitmap(d)?.also { ProdAppIconCache.put(app.packageName, it) }
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onToggle),
        shape = RoundedCornerShape(14.dp),
        color = if (checked && enabled) palette.accentContainer.copy(alpha = 0.5f) else palette.card,
        border = BorderStroke(1.dp, if (checked && enabled) palette.accent.copy(alpha = 0.55f) else palette.border)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val currentIcon = iconBitmap
            if (currentIcon != null) {
                Image(
                    bitmap = currentIcon,
                    contentDescription = app.appName,
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                )
            } else {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(palette.elevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(imageVector = GloryIcons.Server, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    fontFamily = GloryMonoFont,
                    fontSize = 11.sp,
                    color = palette.textSubtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Checkbox(
                checked = checked,
                onCheckedChange = { if (enabled) onToggle() },
                enabled = enabled,
                colors = CheckboxDefaults.colors(checkedColor = palette.accent, checkmarkColor = palette.onAccent)
            )
        }
    }
}

private object ProdAppIconCache {
    private val cache = LruCache<String, ImageBitmap>(120)
    fun get(pkg: String): ImageBitmap? = synchronized(cache) { cache.get(pkg) }
    fun put(pkg: String, bmp: ImageBitmap) = synchronized(cache) { cache.put(pkg, bmp) }
}

private fun drawableToBitmap(drawable: Drawable): ImageBitmap? {
    return try {
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            val src = drawable.bitmap
            val safe = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
                src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else {
                src
            }
            return safe.asImageBitmap()
        }
        val mutated = drawable.constantState?.newDrawable()?.mutate() ?: drawable.mutate()
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        mutated.setBounds(0, 0, size, size)
        mutated.draw(canvas)
        bmp.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

@Composable
fun GloryProductionUpdateDialog(
    isPersian: Boolean,
    update: GloryAppUpdate,
    isDownloading: Boolean,
    progressPercent: Int,
    progressDetail: String?,
    errorMessage: String?,
    hasDownloadedApk: Boolean,
    onStartDownload: () -> Unit,
    onInstallApk: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGloryPalette.current
    AlertDialog(
        onDismissRequest = { if (!update.force && !isDownloading) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !update.force && !isDownloading,
            dismissOnClickOutside = !update.force && !isDownloading
        ),
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textMuted,
        icon = {
            Icon(
                imageVector = GloryIcons.Download,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (isPersian) "نسخه جدید Glory VPN منتشر شد" else "New Glory VPN Update Available",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = palette.textPrimary
                )
                Spacer(modifier = Modifier.height(5.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = palette.accentContainer) {
                    Text(
                        text = "v${update.version}",
                        fontFamily = GloryMonoFont,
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
                        text = if (isPersian) "این بروزرسانی ضروری است و برای ادامه اتصال باید نصب شود."
                        else "This update is mandatory to continue using Glory VPN.",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.amber
                    )
                }
                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = progressDetail ?: if (isPersian) "در حال دانلود فایل نصب..." else "Downloading update APK...",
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
                onClick = { if (hasDownloadedApk) onInstallApk() else onStartDownload() },
                enabled = !isDownloading,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
            ) {
                Text(
                    text = if (hasDownloadedApk) {
                        if (isPersian) "نصب نسخه جدید" else "Install Update"
                    } else {
                        if (isPersian) "دانلود و نصب آپدیت" else "Download & Install"
                    }
                )
            }
        },
        dismissButton = {
            if (!update.force && !isDownloading) {
                TextButton(onClick = onDismiss) {
                    Text(if (isPersian) "بعداً" else "Later", color = palette.textMuted)
                }
            }
        }
    )
}

@Composable
fun GloryProductionAnnouncementDialog(
    isPersian: Boolean,
    announcement: GloryAnnouncement,
    onOpenActionUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGloryPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textMuted,
        icon = {
            Icon(
                imageVector = GloryIcons.Bell,
                contentDescription = null,
                tint = palette.emerald,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = announcement.title.ifBlank { if (isPersian) "پیام مدیریت Glory VPN" else "Server Message" },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = palette.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald, contentColor = Color.White)
            ) {
                Text(if (isPersian) "متوجه شدم" else "Got it")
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
                    }
                ) {
                    Text(actionLabel, color = palette.accent)
                }
            }
        }
    )
}

@Composable
fun GloryProductionDeviceLimitDialog(
    isPersian: Boolean,
    presence: GloryPresenceResult,
    isLimitBlocked: Boolean,
    currentDeviceId: String,
    kickingDeviceId: String?,
    onKickDevice: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val accentTint = if (isLimitBlocked) palette.crimson else palette.accent
    val pillBg = if (isLimitBlocked) palette.crimsonContainer else palette.accentContainer

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.card,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textMuted,
        icon = {
            Icon(
                imageVector = GloryIcons.Devices,
                contentDescription = null,
                tint = accentTint,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = if (isLimitBlocked) {
                    if (isPersian) "محدودیت تعداد کاربر همزمان" else "Concurrent Device Limit"
                } else {
                    if (isPersian) "دستگاه‌های آنلاین اشتراک" else "Active Online Devices"
                },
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
                        presence.reason ?: if (isPersian) {
                            "تعداد دستگاه‌های فعال روی این اشتراک به حداکثر مجاز رسیده است. می‌توانید یکی از دستگاه‌های دیگر را قطع اتصال کنید و دوباره تلاش نمایید."
                        } else {
                            "Maximum concurrent devices are currently online on this subscription. Kick another device or close it and retry."
                        }
                    } else {
                        if (isPersian) {
                            "می‌توانید دستگاه‌های آنلاین روی اشتراک خود را مشاهده یا اتصال دستگاه‌های دیگر را قطع کنید."
                        } else {
                            "View online devices on your subscription or disconnect another device remotely."
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )
                if (presence.maxDevices > 0 || presence.onlineCount > 0) {
                    Surface(shape = RoundedCornerShape(10.dp), color = pillBg) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isPersian) "دستگاه‌های آنلاین" else "Online Devices",
                                style = MaterialTheme.typography.labelMedium,
                                color = accentTint
                            )
                            Text(
                                text = if (presence.maxDevices > 0) {
                                    "\u2066${presence.onlineCount} / ${presence.maxDevices}\u2069"
                                } else {
                                    "\u2066${presence.onlineCount}\u2069"
                                },
                                fontFamily = GloryMonoFont,
                                fontWeight = FontWeight.Bold,
                                color = accentTint
                            )
                        }
                    }
                }
                if (presence.activeDevices.isNotEmpty()) {
                    Text(
                        text = if (isPersian) "دستگاه‌های فعال فعلی:" else "Currently active devices:",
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
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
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
                                        append(dev.platform.uppercase(Locale.US))
                                        if (dev.ip.isNotBlank()) {
                                            append(" • ")
                                            append(dev.ip)
                                        }
                                    }
                                    Text(
                                        text = "\u2066$metaLine\u2069",
                                        fontFamily = GloryMonoFont,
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
                                            text = if (isPersian) "این دستگاه" else "This Device",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = palette.emerald,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                    }
                                } else if (dev.deviceId.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = { onKickDevice(dev.deviceId) },
                                        enabled = kickingDeviceId == null,
                                        modifier = Modifier.minimumInteractiveComponentSize(),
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
                                                text = if (isPersian) "قطع اتصال" else "Kick",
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
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
            ) {
                Text(
                    if (isLimitBlocked) {
                        if (isPersian) "تلاش مجدد" else "Retry"
                    } else {
                        if (isPersian) "بروزرسانی" else "Refresh"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isPersian) "بستن" else "Close", color = palette.textMuted)
            }
        }
    )
}
