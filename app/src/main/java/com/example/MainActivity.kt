package com.example

import android.app.Activity
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.AppThemeMode
import com.example.model.AuthState
import com.example.model.DashboardDestination
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.GloryAnnouncementDialog
import com.example.ui.screens.GloryDeviceLimitDialog
import com.example.ui.screens.GloryUpdateDialog
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.SessionCheckingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplitTunnelingScreen
import com.example.ui.theme.GloryVpnTheme
import com.example.util.GloryServerExtras
import com.example.viewmodel.GloryViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val viewModel: GloryViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val context = LocalContext.current

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { /* optional notification permission */ }

            LaunchedEffect(Unit) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.POST_NOTIFICATIONS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        try {
                            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }

            LaunchedEffect(uiState.themeMode) {
                try {
                    val style = if (uiState.themeMode == AppThemeMode.DARK) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                } catch (_: Throwable) {
                }
            }

            val vpnPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    viewModel.onVpnPermissionGrantedAndConnect()
                } else {
                    viewModel.onVpnPermissionDenied()
                }
            }

            val launchConnectFlow: () -> Unit = {
                try {
                    val prepareIntent = VpnService.prepare(context)
                    if (prepareIntent != null) {
                        vpnPermissionLauncher.launch(prepareIntent)
                    } else {
                        viewModel.onVpnPermissionGrantedAndConnect()
                    }
                } catch (_: Throwable) {
                    viewModel.onVpnPermissionDenied()
                }
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> viewModel.onAppForegrounded()
                        Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded(isChangingConfigurations)
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            val openSafeExternalUrl: (String) -> Unit = { url ->
                if (GloryServerExtras.isSafeHttpsPublicUrl(url)) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Throwable) {
                    }
                }
            }

            GloryVpnTheme(
                language = uiState.language,
                themeMode = uiState.themeMode
            ) {
                Crossfade(
                    targetState = uiState.authState,
                    animationSpec = tween(durationMillis = 260),
                    label = "auth_gate_transition"
                ) { auth ->
                    when (auth) {
                        is AuthState.CheckingSession -> {
                            SessionCheckingScreen()
                        }

                        is AuthState.LoggedOut -> {
                            LoginScreen(
                                linkInput = uiState.loginLinkInput,
                                isVerifying = false,
                                errorMessage = auth.errorMessage,
                                appVersionText = uiState.appVersionText,
                                onLinkChanged = viewModel::onLoginLinkChanged,
                                onSubmit = viewModel::submitSubscriptionLink,
                                onToggleLanguage = viewModel::toggleLanguage,
                                onToggleTheme = viewModel::toggleThemeMode
                            )
                        }

                        is AuthState.Verifying -> {
                            LoginScreen(
                                linkInput = uiState.loginLinkInput,
                                isVerifying = true,
                                errorMessage = null,
                                appVersionText = uiState.appVersionText,
                                onLinkChanged = viewModel::onLoginLinkChanged,
                                onSubmit = viewModel::submitSubscriptionLink,
                                onToggleLanguage = viewModel::toggleLanguage,
                                onToggleTheme = viewModel::toggleThemeMode
                            )
                        }

                        is AuthState.Authenticated -> {
                            when (uiState.destination) {
                                DashboardDestination.HOME -> {
                                    DashboardScreen(
                                        uiState = uiState,
                                        onConnectClick = launchConnectFlow,
                                        onDisconnectClick = viewModel::disconnectVpn,
                                        onBestServerConnectClick = {
                                            viewModel.enableBestServerAndConnect(launchConnectFlow)
                                        },
                                        onSelectServer = viewModel::selectServer,
                                        onTogglePinServer = viewModel::togglePinServer,
                                        onToggleBypassIran = viewModel::toggleBypassIran,
                                        onTestAllPings = { viewModel.testAllServerPings() },
                                        onTestSinglePing = viewModel::testSingleServerPing,
                                        onRefreshSubscription = viewModel::refreshSubscription,
                                        onToggleLanguage = viewModel::toggleLanguage,
                                        onToggleTheme = viewModel::toggleThemeMode,
                                        onNavigate = viewModel::navigateTo,
                                        onCheckUpdates = { viewModel.checkServerMeta(manual = true) },
                                        onOpenManageDevices = viewModel::openManageDevicesDialog,
                                        onOpenExternalUrl = openSafeExternalUrl,
                                        onCopySubLink = { msg -> viewModel.showTransientBanner(msg, isError = false) },
                                        onDismissBanner = viewModel::dismissBanner,
                                        onLogoutConfirmed = viewModel::logout
                                    )
                                }

                                DashboardDestination.LOGS -> {
                                    LogsScreen(
                                        logs = uiState.logs,
                                        onBack = { viewModel.navigateTo(DashboardDestination.SETTINGS) },
                                        onClearLogs = viewModel::clearLogs,
                                        onCopiedToast = { msg -> viewModel.showTransientBanner(msg, isError = false) }
                                    )
                                }

                                DashboardDestination.SPLIT_TUNNELING -> {
                                    SplitTunnelingScreen(
                                        config = uiState.splitTunnelConfig,
                                        installedApps = uiState.installedApps,
                                        isLoadingApps = uiState.isLoadingApps,
                                        onBack = { viewModel.navigateTo(DashboardDestination.SETTINGS) },
                                        onToggleEnabled = viewModel::setSplitTunnelEnabled,
                                        onChangeMode = viewModel::setSplitTunnelMode,
                                        onTogglePackage = viewModel::toggleSplitTunnelPackage,
                                        onSetPackages = viewModel::setSplitTunnelPackages
                                    )
                                }

                                DashboardDestination.SETTINGS -> {
                                    SettingsScreen(
                                        bypassIran = uiState.bypassIran,
                                        splitConfig = uiState.splitTunnelConfig,
                                        hasLogErrors = uiState.logs.any { it.level == com.example.model.LogLevel.ERROR },
                                        isCheckingUpdates = uiState.isCheckingUpdates,
                                        appVersionText = uiState.appVersionText,
                                        onBack = { viewModel.navigateTo(DashboardDestination.HOME) },
                                        onToggleBypassIran = viewModel::toggleBypassIran,
                                        onOpenSplitTunneling = { viewModel.navigateTo(DashboardDestination.SPLIT_TUNNELING) },
                                        onOpenLogs = { viewModel.navigateTo(DashboardDestination.LOGS) },
                                        onToggleTheme = viewModel::toggleThemeMode,
                                        onToggleLanguage = viewModel::toggleLanguage,
                                        onCheckUpdates = { viewModel.checkServerMeta(manual = true) }
                                    )
                                }
                            }
                        }
                    }
                }

                // In-App Update Alert & Downloader Modal
                val pendingUpdate = uiState.pendingUpdate
                if (pendingUpdate != null) {
                    GloryUpdateDialog(
                        update = pendingUpdate,
                        isDownloading = uiState.isDownloadingUpdate,
                        progressPercent = uiState.updateDownloadProgress,
                        progressDetail = uiState.updateDownloadDetail,
                        errorMessage = uiState.updateDownloadError,
                        downloadCompleted = uiState.updateDownloadCompleted,
                        onStartDownload = { viewModel.startUpdateDownload(openSafeExternalUrl) },
                        onOpenDownloadUrl = openSafeExternalUrl,
                        onDismiss = viewModel::dismissUpdateDialog
                    )
                }

                // One-Time Server Broadcast Announcement Modal
                val announcement = uiState.activeAnnouncement
                if (announcement != null && pendingUpdate == null) {
                    GloryAnnouncementDialog(
                        announcement = announcement,
                        onOpenActionUrl = openSafeExternalUrl,
                        onDismiss = viewModel::dismissAnnouncementDialog
                    )
                }

                // Concurrent Device Limit / Manage Online Devices Modal
                val presence = uiState.presenceStatus
                if ((uiState.deviceLimitBlocked || uiState.showDevicesDialog) && presence != null) {
                    GloryDeviceLimitDialog(
                        presence = presence,
                        isLimitBlocked = uiState.deviceLimitBlocked,
                        currentDeviceId = uiState.currentDeviceId,
                        kickingDeviceId = uiState.kickingDeviceId,
                        onKickDevice = viewModel::kickActiveDevice,
                        onRetry = viewModel::retryAfterDeviceLimit,
                        onDismiss = viewModel::dismissDeviceLimitDialog
                    )
                }
            }
        }
    }
}
