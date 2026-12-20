package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import com.example.model.AppLanguage
import com.example.util.GloryJalaliCalendar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.ConnectionState
import com.example.model.DashboardDestination
import com.example.model.LogLevel
import com.example.model.ServerNode
import com.example.ui.strings.LocalGloryStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalGloryColors
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.viewmodel.GloryUiState
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun DashboardScreen(
    uiState: GloryUiState,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onBestServerConnectClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    onTogglePinServer: (ServerNode) -> Unit,
    onToggleBypassIran: () -> Unit,
    onTestAllPings: () -> Unit,
    onTestSinglePing: (String) -> Unit,
    onRefreshSubscription: () -> Unit,
    onToggleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onNavigate: (DashboardDestination) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenManageDevices: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onCopySubLink: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onLogoutConfirmed: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val clipboard = LocalClipboardManager.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showLogoutDialog by remember { mutableStateOf(false) }

    val subscription = uiState.subscription ?: return
    val isPersian = uiState.language == AppLanguage.FA
    val hasLogErrors = remember(uiState.logs) { uiState.logs.any { it.level == LogLevel.ERROR } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            GloryDrawerContent(
                language = uiState.language,
                subscription = subscription,
                effectiveUsedBytes = uiState.effectiveUsedBytes,
                sessionTrafficBytes = uiState.sessionTrafficBytes,
                hasLogErrors = hasLogErrors,
                appVersionText = uiState.appVersionText,
                presenceStatus = uiState.presenceStatus,
                onCopySubLink = {
                    clipboard.setText(AnnotatedString(subscription.subUrl))
                    onCopySubLink(strings.linkCopiedToast)
                    scope.launch { drawerState.close() }
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    onNavigate(DashboardDestination.SETTINGS)
                },
                onOpenManageDevices = {
                    scope.launch { drawerState.close() }
                    onOpenManageDevices()
                },
                onOpenExternalUrl = { url ->
                    scope.launch { drawerState.close() }
                    onOpenExternalUrl(url)
                },
                onRequestLogout = {
                    scope.launch { drawerState.close() }
                    showLogoutDialog = true
                }
            )
        }
    ) {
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
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. Clean Top Bar (Drawer Menu + Brand & Username + Sync + Theme)
                    item(key = "top_bar") {
                        DashboardTopBar(
                            brandName = subscription.brandName,
                            username = subscription.username,
                            isRefreshing = uiState.isRefreshing,
                            onOpenDrawer = { scope.launch { drawerState.open() } },
                            onRefresh = onRefreshSubscription,
                            onToggleTheme = onToggleTheme
                        )
                    }

                    // 1b. Compact Subscriber Info Strip (Exact Persian Expiry Date + Live Traffic Usage)
                    item(key = "subscriber_strip") {
                        SubscriberSummaryStrip(
                            isPersian = isPersian,
                            username = subscription.username,
                            expireAt = subscription.expireAt,
                            daysLeft = subscription.daysLeft,
                            effectiveUsedBytes = uiState.effectiveUsedBytes,
                            totalGB = subscription.totalGB
                        )
                    }

                    // 1c. Renew Subscription CTA Banner (when quota >= 80% or daysLeft <= 3 and link exists)
                    val renewTargetUrl = subscription.renewUrl?.takeIf { it.isNotBlank() }
                        ?: subscription.supportUrl?.takeIf { it.isNotBlank() }
                    val lowQuota = !subscription.isUnlimitedQuota &&
                        subscription.totalBytes > 0L &&
                        (uiState.effectiveUsedBytes.toDouble() / subscription.totalBytes.toDouble()) >= 0.80
                    val lowDays = !subscription.isUnlimitedTime && subscription.daysLeft in 0..3
                    if (renewTargetUrl != null && (lowQuota || lowDays)) {
                        item(key = "renew_cta_card") {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dashboard_renew_banner"),
                                shape = RoundedCornerShape(16.dp),
                                color = palette.amberContainer,
                                border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Autorenew,
                                        contentDescription = null,
                                        tint = palette.amber,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = if (lowQuota) strings.lowQuotaRenewBanner else strings.lowDaysRenewBanner,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = { onOpenExternalUrl(renewTargetUrl) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("dashboard_renew_button"),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.amber,
                                            contentColor = Color.Black
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = strings.renewSubscriptionAction,
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Transient Status/Error Banner
                    item(key = "banner") {
                        AnimatedVisibility(
                            visible = !uiState.bannerMessage.isNullOrBlank(),
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            val container = if (uiState.isBannerError) palette.crimsonContainer else palette.emeraldContainer
                            val accent = if (uiState.isBannerError) palette.crimson else palette.emerald
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dashboard_banner"),
                                shape = RoundedCornerShape(14.dp),
                                color = container,
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = uiState.bannerMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = onDismissBanner) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = strings.cancelAction,
                                            tint = accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 3. Hero Connect Orb Section
                    item(key = "connect_hero") {
                        HeroConnectSection(
                            connectionState = uiState.connectionState,
                            elapsedSeconds = uiState.elapsedSeconds,
                            selectedServer = uiState.selectedServer,
                            autoBestActive = uiState.autoBestServer,
                            onToggleConnection = {
                                when (uiState.connectionState) {
                                    is ConnectionState.Connected,
                                    is ConnectionState.Connecting -> onDisconnectClick()
                                    is ConnectionState.Disconnected -> onConnectClick()
                                    is ConnectionState.Disconnecting -> Unit
                                }
                            }
                        )
                    }

                    // 4. Smart Connect — Best Server Card
                    item(key = "best_server_card") {
                        SmartBestServerCard(
                            fastestServer = uiState.fastestServer,
                            isAutoBestActive = uiState.autoBestServer,
                            isTesting = uiState.isTestingAllPings,
                            onClick = onBestServerConnectClick
                        )
                    }

                    // 5. Server List Header + Ping All Button
                    item(key = "servers_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Dns,
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = strings.serversHeader,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = palette.textPrimary
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = palette.elevated
                                    ) {
                                        Text(
                                            text = uiState.servers.size.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.accent,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = strings.sortedByPingNote,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSubtle
                                )
                            }

                            OutlinedButton(
                                onClick = onTestAllPings,
                                enabled = uiState.servers.isNotEmpty() && !uiState.isTestingAllPings,
                                modifier = Modifier.testTag("test_all_pings_button"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, palette.border),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.card,
                                    contentColor = palette.accent
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                if (uiState.isTestingAllPings) {
                                    CircularProgressIndicator(
                                        color = palette.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Speed,
                                        contentDescription = stringResource(R.string.cd_test_ping),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (uiState.isTestingAllPings) strings.testingPingAction else strings.testPingAction,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    // 6. Sorted Server List
                    if (uiState.servers.isEmpty()) {
                        item(key = "empty_servers") {
                            EmptyServersCard(
                                isRefreshing = uiState.isRefreshing,
                                onRefresh = onRefreshSubscription
                            )
                        }
                    } else {
                        val fastestId = uiState.fastestServer?.id
                        itemsIndexed(items = uiState.servers, key = { _, item -> item.id }) { _, node ->
                            val isFastest = node.id == fastestId && (node.pingMs ?: -1) > 0
                            val isPinned = node.stablePinKey in uiState.pinnedServerKeys
                            ServerNodeCard(
                                node = node,
                                isSelected = node.id == uiState.selectedServer?.id,
                                isFastest = isFastest,
                                isPinned = isPinned,
                                onSelect = { onSelectServer(node.id) },
                                onTogglePin = { onTogglePinServer(node) },
                                onPingClick = { onTestSinglePing(node.id) }
                            )
                        }
                    }

                    item(key = "bottom_spacer") {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            containerColor = palette.card,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textMuted,
            title = { Text(text = strings.logoutDialogTitle, style = MaterialTheme.typography.titleLarge) },
            text = { Text(text = strings.logoutDialogMessage, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        onLogoutConfirmed()
                    },
                    modifier = Modifier.testTag("confirm_logout_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.crimson,
                        contentColor = Color.White
                    )
                ) {
                    Text(strings.confirmLogout)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(strings.cancelAction, color = palette.textMuted)
                }
            }
        )
    }
}

@Composable
private fun DashboardTopBar(
    brandName: String,
    username: String,
    isRefreshing: Boolean,
    onOpenDrawer: () -> Unit,
    onRefresh: () -> Unit,
    onToggleTheme: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val infiniteTransition = rememberInfiniteTransition(label = "refresh_spin")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(animation = tween(900, easing = LinearEasing)),
        label = "spin"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                IconButton(
                    onClick = onOpenDrawer,
                    modifier = Modifier.testTag("open_drawer_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Menu,
                        contentDescription = strings.drawerMenuDesc,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column {
                Text(
                    text = brandName.ifBlank { strings.appTitle },
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    letterSpacing = 1.2.sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${strings.subscriberLabel}: $username",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.emerald,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.testTag("dashboard_theme_button")
                ) {
                    Icon(
                        imageVector = if (palette.isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = strings.appearanceLabel,
                        tint = palette.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier.testTag("refresh_subscription_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_subscription),
                        tint = if (isRefreshing) palette.accent else palette.textPrimary,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(if (isRefreshing) spinAngle else 0f)
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroConnectSection(
    connectionState: ConnectionState,
    elapsedSeconds: Long,
    selectedServer: ServerNode?,
    autoBestActive: Boolean,
    onToggleConnection: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val isConnected = connectionState is ConnectionState.Connected
    val isConnecting = connectionState is ConnectionState.Connecting

    val accentColor by animateColorAsState(
        targetValue = when (connectionState) {
            is ConnectionState.Connected -> palette.emerald
            is ConnectionState.Connecting -> palette.accent
            is ConnectionState.Disconnecting -> palette.amber
            is ConnectionState.Disconnected -> palette.accent
        },
        animationSpec = tween(350),
        label = "orb_accent"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "orb_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isConnecting) 750 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(208.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.minDimension <= 0f) return@Canvas
                val radius = ((size.minDimension / 2f) * if (isConnected || isConnecting) pulseScale else 0.94f)
                    .coerceAtLeast(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = if (isConnected) 0.28f else 0.14f),
                            Color.Transparent
                        ),
                        radius = radius
                    ),
                    radius = radius
                )
                drawCircle(
                    color = accentColor.copy(alpha = if (isConnected || isConnecting) 0.45f else 0.20f),
                    radius = (size.minDimension * 0.42f).coerceAtLeast(1f),
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            Surface(
                modifier = Modifier
                    .size(142.dp)
                    .testTag("connect_power_button")
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.cd_connect_button),
                        onClick = onToggleConnection
                    ),
                shape = CircleShape,
                color = palette.card,
                border = BorderStroke(
                    width = 2.5.dp,
                    brush = Brush.linearGradient(listOf(accentColor, accentColor.copy(alpha = 0.35f)))
                ),
                shadowElevation = if (palette.isDark) 12.dp else 8.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    accentColor.copy(alpha = if (isConnected) 0.22f else 0.10f),
                                    palette.card
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            color = accentColor,
                            strokeWidth = 3.5.dp,
                            modifier = Modifier.size(46.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = stringResource(R.string.cd_connect_button),
                            tint = accentColor,
                            modifier = Modifier.size(54.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        val statusTitle = when (connectionState) {
            is ConnectionState.Connected -> strings.statusConnected
            is ConnectionState.Connecting -> strings.statusConnecting
            is ConnectionState.Disconnecting -> strings.statusDisconnecting
            is ConnectionState.Disconnected -> strings.statusDisconnected
        }

        Text(
            text = statusTitle,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = if (isConnected) palette.emerald else palette.textPrimary
        )

        Spacer(modifier = Modifier.height(4.dp))

        if (isConnected) {
            Text(
                text = formatElapsedTime(elapsedSeconds),
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                color = palette.textPrimary,
                modifier = Modifier.testTag("connection_timer")
            )
        } else {
            Text(
                text = if (isConnecting) selectedServer?.remark.orEmpty() else strings.tapToConnect,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted
            )
        }

        if (selectedServer != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (autoBestActive) Icons.Rounded.AutoAwesome else Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = selectedServer.remark,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartBestServerCard(
    fastestServer: ServerNode?,
    isAutoBestActive: Boolean,
    isTesting: Boolean,
    onClick: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("best_server_card")
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = if (isAutoBestActive) palette.accentContainer else palette.card,
        border = BorderStroke(
            width = if (isAutoBestActive) 1.5.dp else 1.dp,
            color = if (isAutoBestActive) palette.accent else palette.border
        ),
        shadowElevation = if (palette.isDark) 0.dp else 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(palette.accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = strings.bestServerTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (fastestServer != null) {
                            "${fastestServer.remark} • ${fastestServer.pingMs} ms"
                        } else {
                            strings.bestServerSubtitle
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (fastestServer != null) palette.emerald else palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.accent
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isTesting && fastestServer == null) {
                        CircularProgressIndicator(
                            color = palette.onAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Text(
                            text = strings.bestServerConnectBtn,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = palette.onAccent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriberSummaryStrip(
    isPersian: Boolean,
    username: String,
    expireAt: Long?,
    daysLeft: Int,
    effectiveUsedBytes: Long,
    totalGB: Double
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val expireShort = GloryJalaliCalendar.formatExpireDateShort(
        expireAtRaw = expireAt,
        daysLeft = daysLeft,
        isPersian = isPersian,
        unlimitedLabel = strings.unlimitedLabel
    )
    val quotaText = GloryJalaliCalendar.formatQuotaRatio(
        usedBytes = effectiveUsedBytes,
        totalGB = totalGB,
        isUnlimited = totalGB <= 0.0,
        isPersian = isPersian,
        unlimitedLabel = strings.unlimitedLabel
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_subscriber_strip"),
        shape = RoundedCornerShape(18.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CalendarMonth,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = strings.expireDateLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                    Text(
                        text = expireShort,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DataUsage,
                    contentDescription = null,
                    tint = palette.emerald,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = strings.trafficUsageLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                    Text(
                        text = quotaText,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = palette.emerald,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerNodeCard(
    node: ServerNode,
    isSelected: Boolean,
    isFastest: Boolean,
    isPinned: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onPingClick: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    val borderColor = when {
        isSelected -> palette.accent
        isPinned -> palette.amber.copy(alpha = 0.55f)
        else -> palette.border
    }
    val bgColor = if (isSelected) palette.accentContainer.copy(alpha = 0.65f) else palette.card

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server_item_${node.id}")
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(18.dp),
        color = bgColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor),
        shadowElevation = if (palette.isDark) 0.dp else 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) palette.accent else if (isPinned) palette.amber else palette.border)
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = node.remark,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = strings.selectedTag,
                                tint = palette.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.elevated
                        ) {
                            Text(
                                text = node.protocol.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (isPinned) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = palette.amberContainer
                            ) {
                                Text(
                                    text = strings.pinnedSectionLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = palette.amber,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (isFastest) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = palette.emeraldContainer
                            ) {
                                Text(
                                    text = strings.fastestBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = palette.emerald,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "${node.network} • ${node.security}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            IconButton(
                onClick = onTogglePin,
                modifier = Modifier.testTag("pin_server_${node.id}")
            ) {
                Icon(
                    imageVector = if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                    contentDescription = if (isPinned) strings.unpinServerAction else strings.pinServerAction,
                    tint = if (isPinned) palette.amber else palette.textSubtle,
                    modifier = Modifier.size(19.dp)
                )
            }

            Surface(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPingClick),
                shape = RoundedCornerShape(10.dp),
                color = palette.elevated,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        node.isTestingPing -> {
                            CircularProgressIndicator(
                                color = palette.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        node.pingMs == null -> {
                            Text(text = "-- ms", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        }
                        node.pingMs < 0 -> {
                            Text(text = strings.timeoutLabel, style = MaterialTheme.typography.labelSmall, color = palette.crimson)
                        }
                        else -> {
                            val pingColor = when {
                                node.pingMs < 180 -> palette.emerald
                                node.pingMs < 450 -> palette.amber
                                else -> palette.crimson
                            }
                            Text(
                                text = "${node.pingMs} ms",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = pingColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyServersCard(
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val palette = LocalGloryColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = palette.textMuted,
                modifier = Modifier.size(36.dp)
            )
            Text(text = strings.noServersTitle, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            Text(
                text = strings.noServersSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onRefresh,
                enabled = !isRefreshing,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
            ) {
                Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(strings.refreshAction)
            }
        }
    }
}

private fun formatElapsedTime(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}
