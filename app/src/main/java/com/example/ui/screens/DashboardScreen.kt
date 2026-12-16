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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
import com.example.model.ServerNode
import com.example.model.SubscriptionInfo
import com.example.ui.strings.LocalGloryStrings
import com.example.ui.theme.AmberAlert
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.BorderHairline
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.DeepSlate
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MutedSlateText
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.SnowText
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.viewmodel.GloryUiState
import java.util.Locale

@Composable
fun DashboardScreen(
    uiState: GloryUiState,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    onTestAllPings: () -> Unit,
    onTestSinglePing: (String) -> Unit,
    onRefreshSubscription: () -> Unit,
    onToggleLanguage: () -> Unit,
    onCopySubLink: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onLogoutConfirmed: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val clipboard = LocalClipboardManager.current
    var showLogoutDialog by remember { mutableStateOf(false) }

    val subscription = uiState.subscription ?: return

    Scaffold(
        containerColor = ObsidianVoid,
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
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Minimal Top Bar
                item(key = "top_bar") {
                    DashboardTopBar(
                        brandName = subscription.brandName,
                        isRefreshing = uiState.isRefreshing,
                        onToggleLanguage = onToggleLanguage,
                        onRefresh = onRefreshSubscription,
                        onRequestLogout = { showLogoutDialog = true }
                    )
                }

                // 2. Transient Status/Error Banner
                item(key = "banner") {
                    AnimatedVisibility(
                        visible = !uiState.bannerMessage.isNullOrBlank(),
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        val container = if (uiState.isBannerError) CrimsonContainer else EmeraldContainer
                        val accent = if (uiState.isBannerError) CrimsonError else EmeraldGlow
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
                                    color = SnowText,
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

                // 4. Subscription Status Card
                item(key = "subscription_card") {
                    SubscriptionStatusCard(
                        subscription = subscription,
                        onCopyLink = {
                            clipboard.setText(AnnotatedString(subscription.subUrl))
                            onCopySubLink(strings.linkCopiedToast)
                        }
                    )
                }

                // 5. Server List Header
                item(key = "servers_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Dns,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = strings.serversHeader,
                                style = MaterialTheme.typography.titleMedium,
                                color = SnowText
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = SurfaceElevated
                            ) {
                                Text(
                                    text = uiState.servers.size.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onTestAllPings,
                            enabled = uiState.servers.isNotEmpty() && !uiState.isTestingAllPings,
                            modifier = Modifier.testTag("test_all_pings_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, BorderHairline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = SurfaceCard,
                                contentColor = ElectricCyan
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (uiState.isTestingAllPings) {
                                CircularProgressIndicator(
                                    color = ElectricCyan,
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

                // 6. Server Nodes or Empty State
                if (uiState.servers.isEmpty()) {
                    item(key = "empty_servers") {
                        EmptyServersCard(
                            isRefreshing = uiState.isRefreshing,
                            onRefresh = onRefreshSubscription
                        )
                    }
                } else {
                    items(items = uiState.servers, key = { it.id }) { node ->
                        ServerNodeCard(
                            node = node,
                            isSelected = node.id == uiState.selectedServer?.id,
                            onSelect = { onSelectServer(node.id) },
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

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            containerColor = SurfaceCard,
            titleContentColor = SnowText,
            textContentColor = MutedSlateText,
            title = {
                Text(
                    text = strings.logoutDialogTitle,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = strings.logoutDialogMessage,
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        onLogoutConfirmed()
                    },
                    modifier = Modifier.testTag("confirm_logout_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrimsonError,
                        contentColor = SnowText
                    )
                ) {
                    Text(strings.confirmLogout)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(strings.cancelAction, color = MutedSlateText)
                }
            }
        )
    }
}

@Composable
private fun DashboardTopBar(
    brandName: String,
    isRefreshing: Boolean,
    onToggleLanguage: () -> Unit,
    onRefresh: () -> Unit,
    onRequestLogout: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val infiniteTransition = rememberInfiniteTransition(label = "refresh_spin")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing)
        ),
        label = "spin"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_glory_icon_art),
                contentDescription = stringResource(R.string.cd_brand_logo),
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .border(1.dp, ElectricCyan.copy(alpha = 0.4f), RoundedCornerShape(11.dp)),
                contentScale = ContentScale.Crop
            )
            Column {
                Text(
                    text = brandName.ifBlank { strings.appTitle },
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    letterSpacing = 1.2.sp,
                    color = SnowText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = strings.activeSubscription,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    color = EmeraldGlow
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onToggleLanguage,
                modifier = Modifier.testTag("dashboard_language_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = stringResource(R.string.cd_language_switch),
                    tint = MutedSlateText,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(
                onClick = onRefresh,
                enabled = !isRefreshing,
                modifier = Modifier.testTag("refresh_subscription_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.cd_refresh_subscription),
                    tint = if (isRefreshing) ElectricCyan else SnowText,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(if (isRefreshing) spinAngle else 0f)
                )
            }
            IconButton(
                onClick = onRequestLogout,
                modifier = Modifier.testTag("logout_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = stringResource(R.string.cd_logout),
                    tint = CrimsonError,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun HeroConnectSection(
    connectionState: ConnectionState,
    elapsedSeconds: Long,
    selectedServer: ServerNode?,
    onToggleConnection: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val isConnected = connectionState is ConnectionState.Connected
    val isConnecting = connectionState is ConnectionState.Connecting

    val accentColor by animateColorAsState(
        targetValue = when (connectionState) {
            is ConnectionState.Connected -> EmeraldGlow
            is ConnectionState.Connecting -> ElectricCyan
            is ConnectionState.Disconnecting -> AmberAlert
            is ConnectionState.Disconnected -> ElectricCyan
        },
        animationSpec = tween(350),
        label = "orb_accent"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "orb_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isConnecting) 750 else 1800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(216.dp),
            contentAlignment = Alignment.Center
        ) {
            // Ambient radial halo & orbital ring
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = (size.minDimension / 2f) * if (isConnected || isConnecting) pulseScale else 0.94f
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
                    color = accentColor.copy(alpha = if (isConnected || isConnecting) 0.42f else 0.18f),
                    radius = size.minDimension * 0.42f,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // Central Power Orb
            Surface(
                modifier = Modifier
                    .size(144.dp)
                    .testTag("connect_power_button")
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.cd_connect_button),
                        onClick = onToggleConnection
                    ),
                shape = CircleShape,
                color = DeepSlate,
                border = BorderStroke(
                    width = 2.5.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(accentColor, accentColor.copy(alpha = 0.35f))
                    )
                ),
                shadowElevation = 12.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    accentColor.copy(alpha = if (isConnected) 0.22f else 0.10f),
                                    DeepSlate
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            color = accentColor,
                            strokeWidth = 3.5.dp,
                            modifier = Modifier.size(48.dp)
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

        Spacer(modifier = Modifier.height(6.dp))

        val statusTitle = when (connectionState) {
            is ConnectionState.Connected -> strings.statusConnected
            is ConnectionState.Connecting -> strings.statusConnecting
            is ConnectionState.Disconnecting -> strings.statusDisconnecting
            is ConnectionState.Disconnected -> strings.statusDisconnected
        }

        Text(
            text = statusTitle,
            style = MaterialTheme.typography.titleLarge,
            color = if (isConnected) EmeraldGlow else SnowText
        )

        Spacer(modifier = Modifier.height(4.dp))

        if (isConnected) {
            Text(
                text = formatElapsedTime(elapsedSeconds),
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                color = SnowText,
                modifier = Modifier.testTag("connection_timer")
            )
        } else {
            Text(
                text = if (isConnecting) selectedServer?.remark.orEmpty() else strings.tapToConnect,
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSlateText
            )
        }

        if (selectedServer != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = SurfaceCard,
                border = BorderStroke(1.dp, BorderHairline)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = selectedServer.remark,
                        style = MaterialTheme.typography.labelMedium,
                        color = SnowText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SubscriptionStatusCard(
    subscription: SubscriptionInfo,
    onCopyLink: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val lowDaysWarning = !subscription.isUnlimitedTime && subscription.daysLeft <= 3

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subscription_status_card"),
        shape = RoundedCornerShape(22.dp),
        color = SurfaceCard,
        border = BorderStroke(1.dp, BorderHairline)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CyanContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = strings.subscriberLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MutedSlateText
                        )
                        Text(
                            text = subscription.username,
                            style = MaterialTheme.typography.titleMedium,
                            color = SnowText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = onCopyLink,
                    modifier = Modifier.testTag("copy_sub_link_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceElevated,
                        contentColor = ElectricCyan
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_sub_link),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = strings.copyLinkAction,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Remaining Time Tile
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    color = if (lowDaysWarning) AmberContainer else SurfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (lowDaysWarning) AmberAlert.copy(alpha = 0.4f) else BorderHairline
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = if (lowDaysWarning) AmberAlert else ElectricCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = strings.remainingTimeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MutedSlateText
                            )
                        }
                        val timeDisplay = if (subscription.isUnlimitedTime) {
                            strings.unlimitedLabel
                        } else {
                            "${subscription.daysLeft} ${strings.daysUnit}"
                        }
                        Text(
                            text = timeDisplay,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (lowDaysWarning) AmberAlert else SnowText
                        )
                    }
                }

                // Data Quota Tile
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    color = SurfaceElevated,
                    border = BorderStroke(1.dp, BorderHairline)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DataUsage,
                                contentDescription = null,
                                tint = EmeraldGlow,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = strings.trafficUsageLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MutedSlateText
                            )
                        }
                        val usedFmt = String.format(Locale.US, "%.1f", subscription.usedGB)
                        val totalFmt = if (subscription.totalGB % 1.0 == 0.0) {
                            subscription.totalGB.toInt().toString()
                        } else {
                            String.format(Locale.US, "%.1f", subscription.totalGB)
                        }
                        Text(
                            text = "$usedFmt / $totalFmt ${strings.gbUnit}",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            ),
                            color = SnowText
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { subscription.usageProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = if (subscription.usageProgress > 0.85f) AmberAlert else ElectricCyan,
                trackColor = ObsidianVoid,
                strokeCap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun ServerNodeCard(
    node: ServerNode,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onPingClick: () -> Unit
) {
    val strings = LocalGloryStrings.current
    val borderColor = if (isSelected) ElectricCyan.copy(alpha = 0.7f) else BorderHairline
    val bgColor = if (isSelected) CyanContainer.copy(alpha = 0.45f) else SurfaceCard

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server_item_${node.id}")
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(18.dp),
        color = bgColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor)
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
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) ElectricCyan else BorderHairline)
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
                            style = MaterialTheme.typography.titleMedium,
                            color = SnowText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = strings.selectedTag,
                                tint = ElectricCyan,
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
                            color = SurfaceElevated
                        ) {
                            Text(
                                text = node.protocol.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "${node.network} • ${node.security}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedSlateText,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Tappable latency pill (>= 48dp minimum interactive target)
            Surface(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPingClick),
                shape = RoundedCornerShape(10.dp),
                color = SurfaceElevated,
                border = BorderStroke(1.dp, BorderHairline)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        node.isTestingPing -> {
                            CircularProgressIndicator(
                                color = ElectricCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        node.pingMs == null -> {
                            Text(
                                text = "-- ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSlateText
                            )
                        }
                        node.pingMs < 0 -> {
                            Text(
                                text = strings.timeoutLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = CrimsonError
                            )
                        }
                        else -> {
                            val pingColor = when {
                                node.pingMs < 180 -> EmeraldGlow
                                node.pingMs < 450 -> AmberAlert
                                else -> CrimsonError
                            }
                            Text(
                                text = "${node.pingMs} ms",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = SurfaceCard,
        border = BorderStroke(1.dp, BorderHairline)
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
                tint = MutedSlateText,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = strings.noServersTitle,
                style = MaterialTheme.typography.titleMedium,
                color = SnowText
            )
            Text(
                text = strings.noServersSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSlateText,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onRefresh,
                enabled = !isRefreshing,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ObsidianVoid
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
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
