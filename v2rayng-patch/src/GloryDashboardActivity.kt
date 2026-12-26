package com.v2ray.ang.glory

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private enum class GloryDashScreen {
    HOME,
    SERVERS,
    LOGS,
    SPLIT_TUNNELING,
    SETTINGS
}

/**
 * Full Jetpack Compose Material 3 Glory VPN Dashboard wrapping 2dust/v2rayNG's native Xray + HevTUN core.
 * - Uses official BROADCAST_ACTION_ACTIVITY IPC with :daemon process
 * - Exact Persian Jalali expiry date + subscriber username + accurate client-side VPN traffic meter
 *   with idempotent POST /api/app/usage/{token} syncing to Cloudflare panel
 * - Native Xray Bypass Iran Sites & IPs toggle
 * - Pin favorite servers (persisted stably across syncs) + Auto-Ping ascending sort
 * - Smart Connect (Best Server), Dark & Light modes, RTL/LTR Navigation Drawer, Split Tunneling & Live Logs
 */
class GloryDashboardActivity : ComponentActivity() {

    private val ioExecutor = Executors.newFixedThreadPool(8)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pingGeneration = AtomicInteger(0)
    private val usageSyncInFlight = AtomicBoolean(false)

    private var isPersian by mutableStateOf(true)
    private var isDark by mutableStateOf(true)
    private var currentScreen by mutableStateOf(GloryDashScreen.HOME)
    private var subInfo by mutableStateOf<GlorySubInfo?>(null)
    private var servers by mutableStateOf<List<GloryV2rayNode>>(emptyList())
    private var selectedGuid by mutableStateOf<String?>(null)
    private var autoBestServer by mutableStateOf(true)
    private var bypassIran by mutableStateOf(true)
    private var adBlockEnabled by mutableStateOf(true)
    private var pinnedServerKeys by mutableStateOf<Set<String>>(emptySet())
    private var isConnected by mutableStateOf(false)
    private var isConnecting by mutableStateOf(false)
    private var isRestarting by mutableStateOf(false)
    private var isRefreshing by mutableStateOf(false)
    private var isTestingPings by mutableStateOf(false)
    private var connectedSinceMs by mutableLongStateOf(0L)
    private var elapsedSeconds by mutableLongStateOf(0L)
    private var liveSessionBytes by mutableLongStateOf(0L)
    private var pendingTrafficBytes by mutableLongStateOf(0L)
    private var realTunnelDelayText by mutableStateOf<String?>(null)
    private var coreErrorBanner by mutableStateOf<String?>(null)
    private var splitEnabled by mutableStateOf(false)
    private var splitBypass by mutableStateOf(true)
    private var splitPackages by mutableStateOf<Set<String>>(emptySet())
    private var assetHealth by mutableStateOf(GloryAssetHealth(-1, -1, -1, -1, -1))
    private var showLogoutDialog by mutableStateOf(false)

    // Presence / Concurrent Device Limit + In-App Updater + One-Time Announcements
    private var presenceStatus by mutableStateOf<GloryPresenceResult?>(null)
    private var deviceLimitBlocked by mutableStateOf(false)
    private var showDevicesDialog by mutableStateOf(false)
    private var kickingDeviceId by mutableStateOf<String?>(null)
    private var pendingUpdate by mutableStateOf<GloryAppUpdate?>(null)
    private var isCheckingUpdates by mutableStateOf(false)
    private var isDownloadingUpdate by mutableStateOf(false)
    private var updateDownloadProgress by mutableStateOf(0)
    private var updateDownloadDetail by mutableStateOf<String?>(null)
    private var updateDownloadError by mutableStateOf<String?>(null)
    private var downloadedApkFile by mutableStateOf<File?>(null)
    private var activeAnnouncement by mutableStateOf<GloryAnnouncement?>(null)

    private var receiverRegistered = false
    private var isActivityForeground = true
    @Volatile
    private var offlineSentSinceResume = false
    private var lastUsageSyncMs = 0L
    private var usageEndpointBackoffUntilMs = 0L
    private var lastPresenceHeartbeatMs = 0L
    private var presenceEndpointBackoffUntilMs = 0L
    private var metaEndpointBackoffUntilMs = 0L

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        GloryDiagnosticsLog.log("PERM", "POST_NOTIFICATIONS granted=$granted")
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            GloryDiagnosticsLog.log("PERM", "VpnService permission granted", GloryLogLevel.SUCCESS)
            startTunnelNow()
        } else {
            isConnecting = false
            val msg = if (isPersian) "مجوز VPN توسط سیستم تایید نشد." else "Android VPN permission denied."
            GloryDiagnosticsLog.log("PERM", msg, GloryLogLevel.ERROR)
            coreErrorBanner = msg
        }
    }

    private val daemonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val safeIntent = intent ?: return
            when (safeIntent.getIntExtra("key", 0)) {
                AppConfig.MSG_STATE_RUNNING -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_RUNNING", GloryLogLevel.SUCCESS)
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    isRestarting = false
                    isConnected = true
                    if (connectedSinceMs == 0L) connectedSinceMs = System.currentTimeMillis()
                    coreErrorBanner = null
                }

                AppConfig.MSG_STATE_NOT_RUNNING -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_NOT_RUNNING", GloryLogLevel.INFO)
                    if (!isRestarting) {
                        val wasConnected = isConnected
                        isConnecting = false
                        isConnected = false
                        connectedSinceMs = 0L
                        elapsedSeconds = 0L
                        realTunnelDelayText = null
                        GloryTrafficTracker.onSessionStopped()
                        syncPendingTrafficToPanel(force = true)
                        if (wasConnected) {
                            GloryPresenceService.setVpnConnected(this@GloryDashboardActivity, false)
                            reportPresenceAsync(
                                action = if (isActivityForeground) "online" else "offline",
                                vpnConnected = false,
                                force = true
                            )
                        }
                    }
                }

                AppConfig.MSG_STATE_START_SUCCESS -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_START_SUCCESS (Xray core + TUN active)", GloryLogLevel.SUCCESS)
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    isRestarting = false
                    isConnected = true
                    connectedSinceMs = System.currentTimeMillis()
                    elapsedSeconds = 0L
                    liveSessionBytes = 0L
                    realTunnelDelayText = null
                    coreErrorBanner = null
                    GloryTrafficTracker.onSessionStarted(Process.myUid())
                    GloryPresenceService.setVpnConnected(this@GloryDashboardActivity, true)
                    reportPresenceAsync(action = "online", vpnConnected = true, force = true)
                    mainHandler.postDelayed({
                        if (isConnected) GlorySubscriptionBridge.requestRealDelayTest(this@GloryDashboardActivity)
                    }, 1000L)
                }

                AppConfig.MSG_STATE_START_FAILURE -> {
                    val reason = safeIntent.getStringExtra("content").orEmpty()
                        .ifBlank { "Core failed to start (open Logs for details)" }
                    GloryDiagnosticsLog.log("ERROR", "MSG_STATE_START_FAILURE: $reason", GloryLogLevel.ERROR)
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    isRestarting = false
                    isConnected = false
                    connectedSinceMs = 0L
                    elapsedSeconds = 0L
                    realTunnelDelayText = null
                    GloryTrafficTracker.onSessionStopped()
                    coreErrorBanner = reason
                }

                AppConfig.MSG_STATE_STOP_SUCCESS -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_STOP_SUCCESS (restarting=$isRestarting)", GloryLogLevel.INFO)
                    isConnected = false
                    connectedSinceMs = 0L
                    elapsedSeconds = 0L
                    realTunnelDelayText = null
                    if (!isRestarting) {
                        mainHandler.removeCallbacks(connectTimeoutWatchdog)
                        isConnecting = false
                        GloryTrafficTracker.onSessionStopped()
                        GloryPresenceService.setVpnConnected(this@GloryDashboardActivity, false)
                        syncPendingTrafficToPanel(force = true)
                        reportPresenceAsync(
                            action = if (isActivityForeground) "online" else "offline",
                            vpnConnected = false,
                            force = true
                        )
                    }
                }

                AppConfig.MSG_MEASURE_DELAY_RESULT -> {
                    val result = try {
                        @Suppress("DEPRECATION")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            safeIntent.getSerializableExtra("content", ConnectionTestResult::class.java)
                        } else {
                            safeIntent.getSerializableExtra("content") as? ConnectionTestResult
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    if (result != null) {
                        if (result.delayMillis > 0) {
                            val country = result.country?.takeIf { it.isNotBlank() }
                            realTunnelDelayText = if (country != null) "${result.delayMillis} ms ($country)" else "${result.delayMillis} ms"
                            GloryDiagnosticsLog.log("TEST", "Real tunnel delay OK: $realTunnelDelayText", GloryLogLevel.SUCCESS)
                        } else {
                            val err = result.errorMessage.ifBlank { "No response" }
                            realTunnelDelayText = "ERR: $err"
                            GloryDiagnosticsLog.log("TEST", "Real tunnel delay failed: $err", GloryLogLevel.WARN)
                        }
                    }
                }
            }
        }
    }

    private val timerTicker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (isConnected && connectedSinceMs > 0L) {
                elapsedSeconds = ((now - connectedSinceMs) / 1000L).coerceAtLeast(0L)
                GloryTrafficTracker.sampleUidFallbackIfNeeded(Process.myUid(), isConnected = true)
            }
            liveSessionBytes = GloryTrafficTracker.getSessionBytes()
            pendingTrafficBytes = GloryTrafficTracker.getPendingBytes()

            // Enforce local quota ceiling if subscription has finite GB limit
            val currentSub = subInfo
            if (isConnected && currentSub != null && !currentSub.isUnlimitedQuota) {
                val limitBytes = (currentSub.totalGB * 1_073_741_824.0).toLong()
                if (limitBytes > 0L && (currentSub.usedBytes + pendingTrafficBytes) >= limitBytes) {
                    GloryDiagnosticsLog.log("QUOTA", "Data quota exhausted locally -> disconnecting", GloryLogLevel.WARN)
                    GlorySubscriptionBridge.stopV2Ray(this@GloryDashboardActivity)
                    isConnected = false
                    isConnecting = false
                    coreErrorBanner = if (isPersian) {
                        "حجم اشتراک شما به پایان رسیده است."
                    } else {
                        "Your data quota has been reached."
                    }
                    syncPendingTrafficToPanel(force = true, bypassMinThreshold = true)
                }
            }

            // Cloudflare Free KV-friendly batching (1,000 KV writes/day limit):
            // Local quota cutoff already runs every 1s on-device with 0 KV writes.
            // Sync to panel only every 15 min (>=5 MB) or 100 MB burst (unlimited: 30 min >=20 MB or 250 MB).
            val isUnlimited = currentSub?.isUnlimitedQuota ?: true
            val minIntervalMs = if (isUnlimited) 30L * 60_000L else 15L * 60_000L
            val minPeriodicBytes = if (isUnlimited) 20L * 1024L * 1024L else 5L * 1024L * 1024L
            val burstBytes = if (isUnlimited) 250L * 1024L * 1024L else 100L * 1024L * 1024L
            val minBurstCooldownMs = if (isUnlimited) 120_000L else 60_000L

            val shouldPeriodicSync = pendingTrafficBytes >= minPeriodicBytes && (now - lastUsageSyncMs >= minIntervalMs)
            val shouldBurstSync = pendingTrafficBytes >= burstBytes && (now - lastUsageSyncMs >= minBurstCooldownMs)
            if (shouldPeriodicSync || shouldBurstSync) {
                syncPendingTrafficToPanel(force = false)
            }

            // 4-minute online presence heartbeat while app is open or VPN is connected
            if ((isConnected || isActivityForeground) && now - lastPresenceHeartbeatMs >= 240_000L) {
                lastPresenceHeartbeatMs = now
                reportPresenceAsync(action = "heartbeat", vpnConnected = isConnected, force = false)
            }

            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val connectTimeoutWatchdog = Runnable {
        if (isConnecting && !isConnected) {
            isConnecting = false
            isRestarting = false
            coreErrorBanner = if (isPersian) {
                "پاسخی از هسته Xray دریافت نشد. بخش لاگ را بررسی کنید."
            } else {
                "No confirmation from Xray core. Inspect Live Logs."
            }
            GloryDiagnosticsLog.log("WARN", "Connect watchdog timed out after 10s", GloryLogLevel.WARN)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val savedSub = GlorySessionPrefs.load(this)
        if (savedSub == null) {
            returnToLogin(null)
            return
        }

        subInfo = savedSub
        isPersian = GlorySessionPrefs.isPersian(this)
        isDark = GlorySessionPrefs.isDarkMode(this)
        autoBestServer = GlorySessionPrefs.isAutoBestServer(this)
        bypassIran = GlorySessionPrefs.isBypassIran(this)
        adBlockEnabled = GlorySessionPrefs.isAdBlockEnabled(this)
        pinnedServerKeys = GlorySessionPrefs.getPinnedServerKeys(this)
        pendingTrafficBytes = GloryTrafficTracker.getPendingBytes()
        liveSessionBytes = GloryTrafficTracker.getSessionBytes()
        applySystemBars(isDark)
        loadSplitTunnelState()

        runBg {
            GlorySubscriptionBridge.ensureAssetsInitialized(this)
            val health = GloryDiagnosticsLog.inspectHealth(this)
            runUi { assetHealth = health }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                try {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } catch (_: Throwable) {
                }
            }
        }

        registerDaemonReceiver()
        reloadServersAndAutoPing()
        mainHandler.post(timerTicker)
        reportPresenceAsync(action = "online", vpnConnected = isConnected, force = true)
        checkServerMetaAsync(manual = false)

        setContent {
            val liveLogs by GloryDiagnosticsLog.entriesFlow.collectAsStateWithLifecycle()
            LaunchedEffect(isDark) { applySystemBars(isDark) }

            GloryAppTheme(isPersian = isPersian, isDark = isDark) {
                val activeSub = subInfo ?: return@GloryAppTheme
                when (currentScreen) {
                    GloryDashScreen.HOME -> {
                        GloryHomeScaffold(
                            isPersian = isPersian,
                            sub = activeSub,
                            servers = servers,
                            selectedGuid = selectedGuid,
                            autoBestServer = autoBestServer,
                            bypassIran = bypassIran,
                            pinnedServerKeys = pinnedServerKeys,
                            liveSessionBytes = liveSessionBytes,
                            pendingTrafficBytes = pendingTrafficBytes,
                            isConnected = isConnected,
                            isConnecting = isConnecting,
                            isRefreshing = isRefreshing,
                            isTestingPings = isTestingPings,
                            elapsedSeconds = elapsedSeconds,
                            realDelayText = realTunnelDelayText,
                            coreErrorBanner = coreErrorBanner,
                            splitEnabled = splitEnabled,
                            splitCount = splitPackages.size,
                            hasLogErrors = liveLogs.any { it.level == GloryLogLevel.ERROR },
                            presence = presenceStatus,
                            isCheckingUpdates = isCheckingUpdates,
                            onToggleConnection = { toggleConnection() },
                            onBestServerClick = { connectToBestServer() },
                            onToggleBypassIran = { enabled -> toggleBypassIran(enabled) },
                            onTogglePinServer = { pinKey -> togglePinServer(pinKey) },
                            onSelectServer = { guid -> onSelectManualServer(guid) },
                            onTestAllPings = { runConcurrentPingAndSort(autoSelectBest = autoBestServer) },
                            onTestSinglePing = { guid -> pingSingleServer(guid) },
                            onRequestRealDelay = {
                                if (isConnected) {
                                    GlorySubscriptionBridge.requestRealDelayTest(this)
                                    Toast.makeText(
                                        this,
                                        if (isPersian) "در حال تست تاخیر واقعی..." else "Testing real delay...",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onRefreshSub = { refreshFromCloudflare() },
                            onCopySubLink = {
                                copyText(
                                    "GloryVPN Sub",
                                    activeSub.subUrl,
                                    if (isPersian) "لینک اشتراک کپی شد" else "Subscription link copied"
                                )
                            },
                            onOpenLogs = {
                                runBg {
                                    val health = GloryDiagnosticsLog.inspectHealth(this)
                                    runUi { assetHealth = health }
                                }
                                currentScreen = GloryDashScreen.LOGS
                            },
                            onCheckUpdates = { checkServerMetaAsync(manual = true) },
                            onOpenSplitTunneling = {
                                loadSplitTunnelState()
                                currentScreen = GloryDashScreen.SPLIT_TUNNELING
                            },
                            onOpenCoreSettings = {
                                launchV2rayActivity(
                                    listOf(
                                        "com.v2ray.ang.ui.mobile.SettingsActivity",
                                        "com.v2ray.ang.ui.SettingsActivity"
                                    )
                                )
                            },
                            onOpenServers = { currentScreen = GloryDashScreen.SERVERS },
                            onOpenSettings = { currentScreen = GloryDashScreen.SETTINGS },
                            onOpenManageDevices = { openManageDevicesDialog() },
                            onOpenExternalUrl = { url -> openSafeExternalUrl(url) },
                            onToggleTheme = { isDark = GlorySessionPrefs.toggleDarkMode(this) },
                            onToggleLanguage = { isPersian = GlorySessionPrefs.toggleLanguage(this) },
                            onRequestLogout = { showLogoutDialog = true },
                            onDismissError = { coreErrorBanner = null }
                        )
                    }

                    GloryDashScreen.SERVERS -> {
                        GloryProductionServersScreen(
                            isPersian = isPersian,
                            servers = servers,
                            selectedGuid = selectedGuid,
                            autoBestServer = autoBestServer,
                            pinnedServerKeys = pinnedServerKeys,
                            isTestingPings = isTestingPings,
                            onBack = { currentScreen = GloryDashScreen.HOME },
                            onSelectServer = { guid ->
                                onSelectManualServer(guid)
                                currentScreen = GloryDashScreen.HOME
                            },
                            onBestServerClick = {
                                currentScreen = GloryDashScreen.HOME
                                connectToBestServer()
                            },
                            onTogglePinServer = { pinKey -> togglePinServer(pinKey) },
                            onTestAllPings = { runConcurrentPingAndSort(autoSelectBest = autoBestServer) },
                            onTestSinglePing = { guid -> pingSingleServer(guid) },
                            onRefreshSub = { refreshFromCloudflare() }
                        )
                    }

                    GloryDashScreen.LOGS -> {
                        GloryProductionLogsScreen(
                            isPersian = isPersian,
                            logs = liveLogs,
                            health = assetHealth,
                            onBack = { currentScreen = GloryDashScreen.SETTINGS },
                            onCopyFullReport = {
                                runBg {
                                    val report = GloryDiagnosticsLog.collectFullReport(this)
                                    runUi {
                                        copyText(
                                            "GloryVPN Logs",
                                            report,
                                            if (isPersian) "لاگ کامل کپی شد" else "Full diagnostics copied"
                                        )
                                    }
                                }
                            },
                            onClearLogs = { GloryDiagnosticsLog.clear() },
                            onOpenNativeLogcat = {
                                launchV2rayActivity(
                                    listOf(
                                        "com.v2ray.ang.ui.mobile.LogcatActivity",
                                        "com.v2ray.ang.ui.LogcatActivity"
                                    )
                                )
                            }
                        )
                    }

                    GloryDashScreen.SPLIT_TUNNELING -> {
                        GloryProductionSplitTunnelScreen(
                            isPersian = isPersian,
                            enabled = splitEnabled,
                            bypassApps = splitBypass,
                            selectedPackages = splitPackages,
                            onBack = { currentScreen = GloryDashScreen.SETTINGS },
                            onSave = { en, bypass, pkgs ->
                                splitEnabled = en
                                splitBypass = bypass
                                splitPackages = pkgs
                                GlorySubscriptionBridge.saveSplitTunnelSettings(en, bypass, pkgs)
                                if (isConnected) {
                                    triggerDaemonRestart()
                                }
                            }
                        )
                    }

                    GloryDashScreen.SETTINGS -> {
                        GloryProductionSettingsScreen(
                            isPersian = isPersian,
                            bypassIran = bypassIran,
                            adBlockEnabled = adBlockEnabled,
                            splitEnabled = splitEnabled,
                            splitCount = splitPackages.size,
                            hasLogErrors = liveLogs.any { it.level == GloryLogLevel.ERROR },
                            isCheckingUpdates = isCheckingUpdates,
                            onBack = { currentScreen = GloryDashScreen.HOME },
                            onToggleBypassIran = { enabled -> toggleBypassIran(enabled) },
                            onToggleAdBlock = { enabled -> toggleAdBlock(enabled) },
                            onOpenSplitTunneling = {
                                loadSplitTunnelState()
                                currentScreen = GloryDashScreen.SPLIT_TUNNELING
                            },
                            onOpenLogs = {
                                runBg {
                                    val health = GloryDiagnosticsLog.inspectHealth(this)
                                    runUi { assetHealth = health }
                                }
                                currentScreen = GloryDashScreen.LOGS
                            },
                            onCheckUpdates = { checkServerMetaAsync(manual = true) },
                            onOpenCoreSettings = {
                                launchV2rayActivity(
                                    listOf(
                                        "com.v2ray.ang.ui.mobile.SettingsActivity",
                                        "com.v2ray.ang.ui.SettingsActivity"
                                    )
                                )
                            },
                            onToggleTheme = { isDark = GlorySessionPrefs.toggleDarkMode(this) },
                            onToggleLanguage = { isPersian = GlorySessionPrefs.toggleLanguage(this) }
                        )
                    }
                }

                if (showLogoutDialog) {
                    val palette = LocalGloryPalette.current
                    AlertDialog(
                        onDismissRequest = { showLogoutDialog = false },
                        containerColor = palette.card,
                        titleContentColor = palette.textPrimary,
                        textContentColor = palette.textMuted,
                        title = { Text(if (isPersian) "خروج از اشتراک" else "Sign Out") },
                        text = {
                            Text(
                                if (isPersian) "آیا می‌خواهید از اشتراک فعلی خارج شوید؟"
                                else "Disconnect and remove saved subscription?"
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showLogoutDialog = false
                                    GloryPresenceService.clearAndStop(this)
                                    sendOfflinePresenceDetached()
                                    GlorySubscriptionBridge.clearAllGloryData(this)
                                    returnToLogin(null)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.crimson, contentColor = Color.White)
                            ) {
                                Text(if (isPersian) "خروج" else "Sign Out")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showLogoutDialog = false }) {
                                Text(if (isPersian) "انصراف" else "Cancel", color = palette.textMuted)
                            }
                        }
                    )
                }

                // In-App Update Modal (Download APK + Native Package Installer)
                val upd = pendingUpdate
                if (upd != null) {
                    GloryProductionUpdateDialog(
                        isPersian = isPersian,
                        update = upd,
                        isDownloading = isDownloadingUpdate,
                        progressPercent = updateDownloadProgress,
                        progressDetail = updateDownloadDetail,
                        errorMessage = updateDownloadError,
                        hasDownloadedApk = downloadedApkFile?.exists() == true,
                        onStartDownload = { startApkUpdateDownload(upd) },
                        onInstallApk = {
                            GloryCloudflareClient.installApkOrOpenBrowser(
                                activity = this,
                                apkFile = downloadedApkFile,
                                downloadUrl = upd.downloadUrl,
                                isPersian = isPersian
                            )
                        },
                        onDismiss = {
                            if (!upd.force && !isDownloadingUpdate) {
                                pendingUpdate = null
                                updateDownloadError = null
                            }
                        }
                    )
                }

                // One-Time Server Broadcast Announcement Modal
                val msg = activeAnnouncement
                if (msg != null && upd == null) {
                    GloryProductionAnnouncementDialog(
                        isPersian = isPersian,
                        announcement = msg,
                        onOpenActionUrl = { url -> openSafeExternalUrl(url) },
                        onDismiss = { activeAnnouncement = null }
                    )
                }

                // Concurrent Device Limit / Manage Active Devices Modal
                val pres = presenceStatus
                if ((deviceLimitBlocked || showDevicesDialog) && pres != null) {
                    GloryProductionDeviceLimitDialog(
                        isPersian = isPersian,
                        presence = pres,
                        isLimitBlocked = deviceLimitBlocked,
                        currentDeviceId = GlorySessionPrefs.getOrCreateDeviceId(this),
                        kickingDeviceId = kickingDeviceId,
                        onKickDevice = { targetId -> kickActiveDevice(targetId) },
                        onRetry = {
                            deviceLimitBlocked = false
                            reportPresenceAsync(action = "online", vpnConnected = isConnected, force = true)
                        },
                        onDismiss = {
                            deviceLimitBlocked = false
                            showDevicesDialog = false
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        GlorySubscriptionBridge.registerUiClient(this)
    }

    override fun onResume() {
        super.onResume()
        isActivityForeground = true
        offlineSentSinceResume = false
        GlorySubscriptionBridge.registerUiClient(this)
        val activeSub = subInfo
        if (activeSub != null) {
            GloryPresenceService.markOnline(
                context = this,
                origin = activeSub.panelOrigin,
                token = activeSub.token,
                deviceId = GlorySessionPrefs.getOrCreateDeviceId(this),
                deviceName = resolveDeviceName(),
                appVersion = BuildConfig.VERSION_NAME,
                vpnConnected = isConnected
            )
        }
        reportPresenceAsync(action = "online", vpnConnected = isConnected, force = true)
    }

    override fun onStop() {
        super.onStop()
        isActivityForeground = false
        if (!isConnected && !isChangingConfigurations && !offlineSentSinceResume) {
            offlineSentSinceResume = true
            sendOfflinePresenceDetached()
        }
        // Pending bytes are safely persisted in MMKV; only spend a KV write on background if >= 25 MB & 5 min elapsed
        val now = System.currentTimeMillis()
        if (pendingTrafficBytes >= 25L * 1024L * 1024L && now - lastUsageSyncMs >= 5L * 60_000L) {
            syncPendingTrafficToPanel(force = false)
        }
    }

    override fun onDestroy() {
        if (!isConnected && !isChangingConfigurations && !offlineSentSinceResume) {
            offlineSentSinceResume = true
            sendOfflinePresenceDetached()
        }
        mainHandler.removeCallbacks(timerTicker)
        mainHandler.removeCallbacks(connectTimeoutWatchdog)
        unregisterDaemonReceiver()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun syncPendingTrafficToPanel(force: Boolean, bypassMinThreshold: Boolean = false) {
        val activeSub = subInfo ?: return
        val now = System.currentTimeMillis()
        if (!force && now < usageEndpointBackoffUntilMs) return
        if (!usageSyncInFlight.compareAndSet(false, true)) return

        val batch = GloryTrafficTracker.snapshotPendingBatch()
        val minBytes = when {
            bypassMinThreshold -> 1L
            force -> 1L * 1024L * 1024L // Skip tiny <1 MB disconnect writes to conserve Cloudflare Free KV quota
            else -> 5L * 1024L * 1024L
        }
        if (batch == null || batch.totalBytes < minBytes) {
            usageSyncInFlight.set(false)
            return
        }

        lastUsageSyncMs = now
        val deviceId = GlorySessionPrefs.getOrCreateDeviceId(this)
        val appVersion = BuildConfig.VERSION_NAME

        runBg {
            try {
                when (
                    val res = GloryCloudflareClient.reportTrafficUsage(
                        panelOrigin = activeSub.panelOrigin,
                        token = activeSub.token,
                        txBytes = batch.txBytes,
                        rxBytes = batch.rxBytes,
                        batchId = batch.batchId,
                        deviceId = deviceId,
                        appVersion = appVersion
                    )
                ) {
                    is GloryUsageSyncResult.Synced -> {
                        GloryTrafficTracker.commitSyncedBatch(batch.batchId, batch.txBytes, batch.rxBytes)
                        val updatedUsed = if (res.usedBytes >= 0L) res.usedBytes else (activeSub.usedBytes + batch.totalBytes)
                        val updatedTotal = if (res.totalGB >= 0.0) res.totalGB else activeSub.totalGB
                        GlorySessionPrefs.updateUsageCache(this, updatedUsed, updatedTotal)
                        GloryDiagnosticsLog.log(
                            "USAGE",
                            "Synced ${GloryJalali.formatBytes(batch.totalBytes, false)} -> panel total=${GloryJalali.formatBytes(updatedUsed, false)}",
                            GloryLogLevel.SUCCESS
                        )
                        runUi {
                            subInfo = subInfo?.copy(usedBytes = updatedUsed, totalGB = updatedTotal)
                            pendingTrafficBytes = GloryTrafficTracker.getPendingBytes()
                            if (res.quotaExceeded && isConnected) {
                                GlorySubscriptionBridge.stopV2Ray(this)
                                isConnected = false
                                isConnecting = false
                                coreErrorBanner = res.serverMessage ?: if (isPersian) {
                                    "حجم اشتراک شما به پایان رسیده است."
                                } else {
                                    "Your subscription quota is exhausted."
                                }
                            }
                        }
                    }

                    is GloryUsageSyncResult.EndpointNotEnabledYet -> {
                        // Panel does not yet expose POST /api/app/usage/{token}; back off silently for 15 minutes
                        usageEndpointBackoffUntilMs = System.currentTimeMillis() + 15L * 60L * 1000L
                    }

                    is GloryUsageSyncResult.Rejected -> {
                        GloryDiagnosticsLog.log("USAGE", "Panel rejected usage report: ${res.reason}", GloryLogLevel.ERROR)
                        runUi {
                            if (isConnected) {
                                GlorySubscriptionBridge.stopV2Ray(this)
                                isConnected = false
                                isConnecting = false
                            }
                            coreErrorBanner = res.reason
                        }
                    }

                    is GloryUsageSyncResult.NetworkError -> {
                        // Keep pending bytes and activeBatchId intact for next retry
                        GloryDiagnosticsLog.log("USAGE", "Usage sync deferred: ${res.detail}", GloryLogLevel.WARN)
                    }
                }
            } finally {
                usageSyncInFlight.set(false)
            }
        }
    }

    private fun toggleBypassIran(enabled: Boolean) {
        bypassIran = enabled
        GlorySessionPrefs.setBypassIran(this, enabled)
        GlorySubscriptionBridge.applyRoutingRules(bypassIran = enabled, adBlockEnabled = adBlockEnabled)
        Toast.makeText(
            this,
            if (enabled) {
                if (isPersian) "دور زدن سایت‌ها و آی‌پی‌های ایران فعال شد" else "Bypass Iran enabled"
            } else {
                if (isPersian) "دور زدن سایت‌های ایران غیرفعال شد" else "Bypass Iran disabled"
            },
            Toast.LENGTH_SHORT
        ).show()
        if (isConnected) {
            triggerDaemonRestart()
        }
    }

    private fun toggleAdBlock(enabled: Boolean) {
        adBlockEnabled = enabled
        GlorySessionPrefs.setAdBlockEnabled(this, enabled)
        GlorySubscriptionBridge.applyRoutingRules(bypassIran = bypassIran, adBlockEnabled = enabled)
        Toast.makeText(
            this,
            if (enabled) {
                if (isPersian) "مسدودسازی تبلیغات (Ad Blocker) فعال شد" else "Ad Blocker enabled"
            } else {
                if (isPersian) "مسدودسازی تبلیغات غیرفعال شد" else "Ad Blocker disabled"
            },
            Toast.LENGTH_SHORT
        ).show()
        if (isConnected) {
            triggerDaemonRestart()
        }
    }

    private fun togglePinServer(stablePinKey: String) {
        val updatedPins = GlorySessionPrefs.togglePinnedServer(this, stablePinKey)
        pinnedServerKeys = updatedPins
        servers = GlorySubscriptionBridge.sortNodesByPing(servers, updatedPins)
    }

    private fun runBg(task: () -> Unit) {
        if (ioExecutor.isShutdown) return
        try {
            ioExecutor.execute {
                try {
                    task()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun runUi(task: () -> Unit) {
        if (isFinishing || isDestroyed) return
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                try {
                    task()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun applySystemBars(dark: Boolean) {
        try {
            val style = if (dark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
            enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        } catch (_: Throwable) {
        }
    }

    private fun launchV2rayActivity(candidates: List<String>) {
        for (cls in candidates) {
            try {
                val intent = Intent().setComponent(ComponentName(packageName, cls))
                if (packageManager.resolveActivity(intent, 0) != null) {
                    startActivity(intent)
                    return
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun loadSplitTunnelState() {
        splitEnabled = GlorySubscriptionBridge.isSplitTunnelEnabled()
        splitBypass = GlorySubscriptionBridge.isSplitTunnelBypass()
        splitPackages = GlorySubscriptionBridge.getSplitTunnelPackages()
    }

    private fun registerDaemonReceiver() {
        if (receiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                applicationContext,
                daemonReceiver,
                IntentFilter(AppConfig.BROADCAST_ACTION_ACTIVITY),
                Utils.receiverFlags()
            )
            receiverRegistered = true
            GlorySubscriptionBridge.registerUiClient(this)
            GloryDiagnosticsLog.log("IPC", "Registered BROADCAST_ACTION_ACTIVITY receiver", GloryLogLevel.INFO)
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("IPC", "Failed to register daemon receiver: ${e.message}", GloryLogLevel.ERROR)
        }
    }

    private fun unregisterDaemonReceiver() {
        if (!receiverRegistered) return
        try {
            GlorySubscriptionBridge.unregisterUiClient(this)
        } catch (_: Exception) {
        }
        try {
            applicationContext.unregisterReceiver(daemonReceiver)
        } catch (_: Exception) {
        }
        receiverRegistered = false
    }

    private fun reloadServersAndAutoPing() {
        val loaded = GlorySubscriptionBridge.sortNodesByPing(GlorySubscriptionBridge.listServers(), pinnedServerKeys)
        servers = loaded
        selectedGuid = GlorySubscriptionBridge.getSelectedServerGuid() ?: loaded.firstOrNull()?.guid
        if (loaded.isNotEmpty()) {
            runConcurrentPingAndSort(autoSelectBest = autoBestServer)
        }
    }

    private fun runConcurrentPingAndSort(autoSelectBest: Boolean, onComplete: (() -> Unit)? = null) {
        val snapshot = servers
        if (snapshot.isEmpty()) {
            onComplete?.invoke()
            return
        }
        val gen = pingGeneration.incrementAndGet()
        isTestingPings = true
        servers = snapshot.map { it.copy(isTestingPing = true) }
        GloryDiagnosticsLog.log("PING", "Auto-pinging ${snapshot.size} servers concurrently...", GloryLogLevel.INFO)

        val remaining = AtomicInteger(snapshot.size)
        val results = java.util.concurrent.ConcurrentHashMap<String, Int>()

        for (node in snapshot) {
            runBg {
                val ping = GloryCloudflareClient.measureTcpPing(node.host, node.port)
                results[node.guid] = ping
                val left = remaining.decrementAndGet()
                if (left == 0 && pingGeneration.get() == gen) {
                    val updated = snapshot.map { n ->
                        n.copy(pingMs = results[n.guid] ?: -1, isTestingPing = false)
                    }
                    val sorted = GlorySubscriptionBridge.sortNodesByPing(updated, pinnedServerKeys)
                    val fastest = GlorySubscriptionBridge.findFastestNode(sorted)
                    runUi {
                        servers = sorted
                        isTestingPings = false
                        if (autoSelectBest && fastest != null) {
                            selectedGuid = fastest.guid
                            GlorySubscriptionBridge.selectServer(fastest.guid)
                            GloryDiagnosticsLog.log(
                                "PING",
                                "Sorted ascending. Fastest: ${fastest.remark} (${fastest.pingMs} ms)",
                                GloryLogLevel.SUCCESS
                            )
                        } else {
                            GloryDiagnosticsLog.log("PING", "Ping sweep finished & sorted ascending", GloryLogLevel.INFO)
                        }
                        onComplete?.invoke()
                    }
                }
            }
        }
    }

    private fun pingSingleServer(guid: String) {
        val target = servers.firstOrNull { it.guid == guid } ?: return
        servers = servers.map { if (it.guid == guid) it.copy(isTestingPing = true) else it }
        runBg {
            val ping = GloryCloudflareClient.measureTcpPing(target.host, target.port)
            runUi {
                val updated = servers.map { if (it.guid == guid) it.copy(pingMs = ping, isTestingPing = false) else it }
                servers = GlorySubscriptionBridge.sortNodesByPing(updated, pinnedServerKeys)
            }
        }
    }

    private fun onSelectManualServer(guid: String) {
        autoBestServer = false
        GlorySessionPrefs.setAutoBestServer(this, false)
        selectedGuid = guid
        GlorySubscriptionBridge.selectServer(guid)
        if (isConnected) {
            triggerDaemonRestart()
        }
    }

    private fun connectToBestServer() {
        autoBestServer = true
        GlorySessionPrefs.setAutoBestServer(this, true)
        val fastest = GlorySubscriptionBridge.findFastestNode(servers)
        if (fastest != null) {
            selectedGuid = fastest.guid
            GlorySubscriptionBridge.selectServer(fastest.guid)
            GloryDiagnosticsLog.log("BEST", "Connecting to fastest: ${fastest.remark} (${fastest.pingMs} ms)", GloryLogLevel.SUCCESS)
            if (isConnected) {
                triggerDaemonRestart()
            } else {
                startConnectFlow()
            }
        } else {
            runConcurrentPingAndSort(autoSelectBest = true) {
                val found = GlorySubscriptionBridge.findFastestNode(servers) ?: servers.firstOrNull()
                if (found != null) {
                    selectedGuid = found.guid
                    GlorySubscriptionBridge.selectServer(found.guid)
                    if (isConnected) triggerDaemonRestart() else startConnectFlow()
                }
            }
        }
    }

    private fun triggerDaemonRestart() {
        isRestarting = true
        isConnecting = true
        coreErrorBanner = null
        mainHandler.removeCallbacks(connectTimeoutWatchdog)
        mainHandler.postDelayed(connectTimeoutWatchdog, 10000L)
        GlorySubscriptionBridge.restartV2Ray(this)
    }

    private fun toggleConnection() {
        if (isConnected || isConnecting) {
            mainHandler.removeCallbacks(connectTimeoutWatchdog)
            isConnecting = false
            isRestarting = false
            GlorySubscriptionBridge.stopV2Ray(this)
            isConnected = false
            connectedSinceMs = 0L
            elapsedSeconds = 0L
            realTunnelDelayText = null
            GloryTrafficTracker.onSessionStopped()
            syncPendingTrafficToPanel(force = true)
            return
        }
        startConnectFlow()
    }

    private fun startConnectFlow() {
        if (servers.isEmpty()) {
            Toast.makeText(
                this,
                if (isPersian) "ابتدا لیست سرورها را آپدیت کنید" else "Sync servers first",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        // Check quota before connecting
        val currentSub = subInfo
        if (currentSub != null && !currentSub.isUnlimitedQuota) {
            val limitBytes = (currentSub.totalGB * 1_073_741_824.0).toLong()
            if (limitBytes > 0L && (currentSub.usedBytes + pendingTrafficBytes) >= limitBytes) {
                coreErrorBanner = if (isPersian) {
                    "حجم اشتراک شما به پایان رسیده است."
                } else {
                    "Your data quota has been exhausted."
                }
                return
            }
        }

        if (autoBestServer) {
            val fastest = GlorySubscriptionBridge.findFastestNode(servers)
            if (fastest != null) {
                selectedGuid = fastest.guid
                GlorySubscriptionBridge.selectServer(fastest.guid)
            }
        }
        if (selectedGuid.isNullOrBlank()) {
            val first = servers.first().guid
            selectedGuid = first
            GlorySubscriptionBridge.selectServer(first)
        }

        coreErrorBanner = null
        isConnecting = true

        if (!GlorySubscriptionBridge.isVpnMode()) {
            startTunnelNow()
            return
        }

        try {
            val prepare = VpnService.prepare(this)
            if (prepare != null) {
                GloryDiagnosticsLog.log("PERM", "Launching system VpnService.prepare dialog", GloryLogLevel.INFO)
                vpnPermissionLauncher.launch(prepare)
            } else {
                startTunnelNow()
            }
        } catch (t: Throwable) {
            isConnecting = false
            coreErrorBanner = t.message ?: "VPN permission error"
            GloryDiagnosticsLog.log("PERM", "VpnService.prepare failed: ${t.message}", GloryLogLevel.ERROR)
        }
    }

    private fun startTunnelNow() {
        mainHandler.removeCallbacks(connectTimeoutWatchdog)
        mainHandler.postDelayed(connectTimeoutWatchdog, 10000L)
        val activeSub = subInfo
        runBg {
            // Pre-connect concurrent device limit verification
            if (activeSub != null && System.currentTimeMillis() >= presenceEndpointBackoffUntilMs) {
                val pres = GloryCloudflareClient.reportPresence(
                    panelOrigin = activeSub.panelOrigin,
                    token = activeSub.token,
                    action = "online",
                    deviceId = GlorySessionPrefs.getOrCreateDeviceId(this),
                    deviceName = resolveDeviceName(),
                    appVersion = BuildConfig.VERSION_NAME,
                    vpnConnected = true
                )
                if (pres != null) {
                    if (pres.endpointNotEnabled) {
                        presenceEndpointBackoffUntilMs = System.currentTimeMillis() + 15L * 60_000L
                    } else {
                        lastPresenceHeartbeatMs = System.currentTimeMillis()
                        runUi {
                            presenceStatus = pres
                            deviceLimitBlocked = !pres.allowed
                        }
                        if (!pres.allowed) {
                            GloryDiagnosticsLog.log("LIMIT", pres.reason ?: "Device limit exceeded", GloryLogLevel.ERROR)
                            runUi {
                                mainHandler.removeCallbacks(connectTimeoutWatchdog)
                                isConnecting = false
                            }
                            return@runBg
                        }
                    }
                }
            }

            GlorySubscriptionBridge.ensureAssetsInitialized(this)
            runUi {
                val started = GlorySubscriptionBridge.startV2Ray(this)
                if (!started) {
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    coreErrorBanner = if (isPersian) "شروع هسته Xray ناموفق بود" else "Failed to start Xray service"
                }
            }
        }
    }

    private fun refreshFromCloudflare() {
        val currentSub = subInfo ?: return
        if (isRefreshing) return
        isRefreshing = true
        val parts = GloryPanelParts(currentSub.panelOrigin, currentSub.token, currentSub.subUrl)

        runBg {
            // Try flushing pending usage first so panel returns up-to-date usedBytes
            val pendingBatch = GloryTrafficTracker.snapshotPendingBatch()
            if (pendingBatch != null && pendingBatch.totalBytes > 0L) {
                val syncRes = GloryCloudflareClient.reportTrafficUsage(
                    panelOrigin = currentSub.panelOrigin,
                    token = currentSub.token,
                    txBytes = pendingBatch.txBytes,
                    rxBytes = pendingBatch.rxBytes,
                    batchId = pendingBatch.batchId,
                    deviceId = GlorySessionPrefs.getOrCreateDeviceId(this),
                    appVersion = BuildConfig.VERSION_NAME
                )
                if (syncRes is GloryUsageSyncResult.Synced) {
                    GloryTrafficTracker.commitSyncedBatch(pendingBatch.batchId, pendingBatch.txBytes, pendingBatch.rxBytes)
                }
            }

            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runUi {
                        isRefreshing = false
                        subInfo = res.info
                        pendingTrafficBytes = GloryTrafficTracker.getPendingBytes()
                        reloadServersAndAutoPing()
                        applyServerMetaOnUi(res.embeddedUpdate, res.embeddedAnnouncement)
                        reportPresenceAsync(action = "online", vpnConnected = isConnected, force = true)
                        checkServerMetaAsync(manual = false)
                        Toast.makeText(
                            this,
                            if (isPersian) "اشتراک و سرورها بروزرسانی شد" else "Subscription synced",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is GloryCheckResult.Rejected -> {
                    GlorySessionPrefs.saveLastLinkAndUrls(
                        context = this,
                        subUrl = currentSub.subUrl,
                        renewUrl = res.renewUrl ?: currentSub.renewUrl,
                        supportUrl = res.supportUrl ?: currentSub.supportUrl
                    )
                    val bestRenew = GlorySessionPrefs.getBestRenewUrl(this, res.renewUrl, res.supportUrl)
                    GlorySubscriptionBridge.clearActiveSessionKeepLink(this)
                    runUi {
                        isRefreshing = false
                        returnToLogin(res.reason, res.kind, bestRenew)
                    }
                }
                is GloryCheckResult.NetworkError -> {
                    runUi {
                        isRefreshing = false
                        Toast.makeText(
                            this,
                            if (isPersian) "خطا در اتصال به پنل کلادفلر" else "Cloudflare sync failed",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun resolveDeviceName(): String {
        val m = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            model.startsWith(m, ignoreCase = true) -> model
            m.isNotBlank() && model.isNotBlank() -> "$m $model"
            model.isNotBlank() -> model
            else -> "Android"
        }.take(48)
    }

    private fun reportPresenceAsync(action: String, vpnConnected: Boolean, force: Boolean) {
        val activeSub = subInfo ?: return
        val now = System.currentTimeMillis()
        if (!force && action != "offline" && now < presenceEndpointBackoffUntilMs) return
        val devId = GlorySessionPrefs.getOrCreateDeviceId(this)
        val devName = resolveDeviceName()
        runBg {
            val res = GloryCloudflareClient.reportPresence(
                panelOrigin = activeSub.panelOrigin,
                token = activeSub.token,
                action = action,
                deviceId = devId,
                deviceName = devName,
                appVersion = BuildConfig.VERSION_NAME,
                vpnConnected = vpnConnected
            ) ?: return@runBg
            if (res.endpointNotEnabled) {
                presenceEndpointBackoffUntilMs = System.currentTimeMillis() + 15L * 60_000L
                return@runBg
            }
            lastPresenceHeartbeatMs = System.currentTimeMillis()
            if (action == "offline") {
                GloryPresenceService.markOfflineConfirmed(this)
            } else if (res.allowed) {
                GloryPresenceService.markOnline(
                    context = this,
                    origin = activeSub.panelOrigin,
                    token = activeSub.token,
                    deviceId = devId,
                    deviceName = devName,
                    appVersion = BuildConfig.VERSION_NAME,
                    vpnConnected = vpnConnected
                )
            }
            runUi {
                presenceStatus = res
                if (action != "offline" && !res.allowed) {
                    deviceLimitBlocked = true
                    if (isConnected || isConnecting) {
                        GlorySubscriptionBridge.stopV2Ray(this)
                        isConnected = false
                        isConnecting = false
                        GloryPresenceService.setVpnConnected(this, false)
                    }
                    GloryDiagnosticsLog.log("LIMIT", res.reason ?: "Device limit exceeded", GloryLogLevel.ERROR)
                } else if (res.allowed) {
                    deviceLimitBlocked = false
                    if (action == "online" && res.clientIp.isNotBlank()) {
                        GloryDiagnosticsLog.log(
                            "PRESENCE",
                            "Online (${res.onlineCount}/${if (res.maxDevices > 0) res.maxDevices else "∞"}) • IP: ${res.clientIp}",
                            GloryLogLevel.INFO
                        )
                    }
                }
            }
        }
    }

    /** Fires offline notification on a detached short-lived daemon thread so app exit/background completes immediately. */
    private fun sendOfflinePresenceDetached() {
        val activeSub = subInfo ?: return
        val appCtx = applicationContext
        val devId = GlorySessionPrefs.getOrCreateDeviceId(appCtx)
        val devName = resolveDeviceName()
        val appVer = BuildConfig.VERSION_NAME
        Thread {
            try {
                val res = GloryCloudflareClient.reportPresence(
                    panelOrigin = activeSub.panelOrigin,
                    token = activeSub.token,
                    action = "offline",
                    deviceId = devId,
                    deviceName = devName,
                    appVersion = appVer,
                    vpnConnected = false
                )
                if (res != null) {
                    GloryPresenceService.markOfflineConfirmed(appCtx)
                }
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun openManageDevicesDialog() {
        showDevicesDialog = true
        reportPresenceAsync(action = "online", vpnConnected = isConnected, force = true)
    }

    private fun kickActiveDevice(targetDeviceId: String) {
        val activeSub = subInfo ?: return
        val myDeviceId = GlorySessionPrefs.getOrCreateDeviceId(this)
        if (targetDeviceId.isBlank() || targetDeviceId == myDeviceId || kickingDeviceId != null) return
        kickingDeviceId = targetDeviceId
        val devName = resolveDeviceName()
        runBg {
            val res = GloryCloudflareClient.reportPresence(
                panelOrigin = activeSub.panelOrigin,
                token = activeSub.token,
                action = "kick",
                deviceId = myDeviceId,
                deviceName = devName,
                appVersion = BuildConfig.VERSION_NAME,
                vpnConnected = isConnected,
                targetDeviceId = targetDeviceId
            )
            runUi {
                kickingDeviceId = null
                if (res == null || res.endpointNotEnabled) {
                    Toast.makeText(
                        this,
                        if (isPersian) "امکان قطع اتصال از راه دور در نسخه فعلی پنل فعال نیست."
                        else "Remote device kick is not enabled on the panel yet.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runUi
                }
                presenceStatus = res
                if (deviceLimitBlocked && res.allowed) {
                    deviceLimitBlocked = false
                }
                GloryDiagnosticsLog.log("LIMIT", "Kicked device $targetDeviceId (online: ${res.onlineCount}/${res.maxDevices})", GloryLogLevel.SUCCESS)
                Toast.makeText(
                    this,
                    if (isPersian) "اتصال دستگاه انتخاب‌شده با موفقیت قطع شد." else "Selected device has been disconnected.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun checkServerMetaAsync(manual: Boolean) {
        val activeSub = subInfo ?: return
        val now = System.currentTimeMillis()
        if (!manual && now < metaEndpointBackoffUntilMs) return
        if (isCheckingUpdates) return
        if (manual) isCheckingUpdates = true
        runBg {
            val meta = GloryCloudflareClient.fetchAppMeta(
                panelOrigin = activeSub.panelOrigin,
                token = activeSub.token,
                appVersion = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE
            )
            if (meta.endpointNotEnabled) {
                metaEndpointBackoffUntilMs = System.currentTimeMillis() + 15L * 60_000L
            }
            if (!meta.supportUrl.isNullOrBlank() || !meta.renewUrl.isNullOrBlank()) {
                val mergedSupport = meta.supportUrl ?: activeSub.supportUrl
                val mergedRenew = meta.renewUrl ?: activeSub.renewUrl
                GlorySessionPrefs.updateSupportRenewUrls(this, mergedSupport, mergedRenew)
                runUi {
                    subInfo = subInfo?.copy(
                        supportUrl = mergedSupport,
                        renewUrl = mergedRenew
                    )
                }
            }
            runUi {
                val foundUpdate = applyServerMetaOnUi(meta.update, meta.announcement)
                if (manual) {
                    isCheckingUpdates = false
                    if (!foundUpdate) {
                        val toastMsg = when {
                            meta.endpointNotEnabled -> if (isPersian) "بخش بررسی آپدیت هنوز در پنل فعال نیست." else "Update endpoint is not enabled on panel."
                            !meta.errorDetail.isNullOrBlank() -> if (isPersian) "خطا در بررسی آپدیت: ${meta.errorDetail}" else "Update check failed: ${meta.errorDetail}"
                            else -> if (isPersian) "شما از آخرین نسخه Glory VPN استفاده می‌کنید." else "You are on the latest version."
                        }
                        Toast.makeText(this, toastMsg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun applyServerMetaOnUi(update: GloryAppUpdate?, announcement: GloryAnnouncement?): Boolean {
        var foundNewUpdate = false
        if (update != null && GloryCloudflareClient.isNewerVersion(
                remoteVersion = update.version,
                remoteVersionCode = update.versionCode,
                localVersion = BuildConfig.VERSION_NAME,
                localVersionCode = BuildConfig.VERSION_CODE
            )
        ) {
            foundNewUpdate = true
            GloryDiagnosticsLog.log("UPDATE", "New version available: v${update.version}", GloryLogLevel.INFO)
            pendingUpdate = update
            updateDownloadError = null
        }

        if (announcement != null) {
            val seen = GlorySessionPrefs.getSeenAnnouncementIds(this)
            if (announcement.id !in seen) {
                GlorySessionPrefs.markAnnouncementSeen(this, announcement.id)
                activeAnnouncement = announcement
                if (announcement.notify) {
                    GloryCloudflareClient.postAnnouncementNotification(this, announcement)
                }
                GloryDiagnosticsLog.log("MSG", "One-time server message: ${announcement.title}", GloryLogLevel.INFO)
            }
        }
        return foundNewUpdate
    }

    private fun startApkUpdateDownload(update: GloryAppUpdate) {
        if (isDownloadingUpdate) return
        isDownloadingUpdate = true
        updateDownloadProgress = 0
        updateDownloadDetail = null
        updateDownloadError = null
        downloadedApkFile = null

        val dest = File(cacheDir, "updates/gloryvpn-${update.version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk")
        runBg {
            val res = GloryCloudflareClient.downloadApkWithProgress(
                url = update.downloadUrl,
                destFile = dest
            ) { pct, dl, total ->
                val dlMb = String.format(Locale.US, "%.1f MB", dl / (1024.0 * 1024.0))
                val detail = if (total > 0L) {
                    val totMb = String.format(Locale.US, "%.1f MB", total / (1024.0 * 1024.0))
                    "$pct% • $dlMb / $totMb"
                } else {
                    dlMb
                }
                runUi {
                    updateDownloadProgress = pct
                    updateDownloadDetail = detail
                }
            }
            runUi {
                isDownloadingUpdate = false
                res.fold(
                    onSuccess = { apk ->
                        downloadedApkFile = apk
                        updateDownloadProgress = 100
                        GloryDiagnosticsLog.log("UPDATE", "APK downloaded (${apk.length() / 1024} KB) -> launching installer", GloryLogLevel.SUCCESS)
                        GloryCloudflareClient.installApkOrOpenBrowser(
                            activity = this,
                            apkFile = apk,
                            downloadUrl = update.downloadUrl,
                            isPersian = isPersian
                        )
                    },
                    onFailure = { err ->
                        updateDownloadError = err.localizedMessage ?: "Download failed"
                        GloryDiagnosticsLog.log("UPDATE", "APK download failed: ${err.message}", GloryLogLevel.ERROR)
                    }
                )
            }
        }
    }

    private fun openSafeExternalUrl(url: String) {
        if (!GloryCloudflareClient.isSafeHttpsPublicUrl(url)) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
        }
    }

    private fun copyText(label: String, text: String, toastMsg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
    }

    private fun returnToLogin(
        reason: String?,
        failureKind: GloryCheckFailureKind = GloryCheckFailureKind.NONE,
        renewUrl: String? = null
    ) {
        val intent = Intent(this, GloryLoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            if (!reason.isNullOrBlank()) {
                putExtra(GloryLoginActivity.EXTRA_LOGOUT_REASON, reason)
            }
            if (failureKind != GloryCheckFailureKind.NONE) {
                putExtra(GloryLoginActivity.EXTRA_FAILURE_KIND, failureKind.name)
            }
            if (!renewUrl.isNullOrBlank()) {
                putExtra(GloryLoginActivity.EXTRA_RENEW_URL, renewUrl)
            }
        }
        startActivity(intent)
        finish()
    }
}

@Composable
private fun GloryHomeScaffold(
    isPersian: Boolean,
    sub: GlorySubInfo,
    servers: List<GloryV2rayNode>,
    selectedGuid: String?,
    autoBestServer: Boolean,
    bypassIran: Boolean,
    pinnedServerKeys: Set<String>,
    liveSessionBytes: Long,
    pendingTrafficBytes: Long,
    isConnected: Boolean,
    isConnecting: Boolean,
    isRefreshing: Boolean,
    isTestingPings: Boolean,
    elapsedSeconds: Long,
    realDelayText: String?,
    coreErrorBanner: String?,
    splitEnabled: Boolean,
    splitCount: Int,
    hasLogErrors: Boolean,
    presence: GloryPresenceResult?,
    isCheckingUpdates: Boolean,
    onToggleConnection: () -> Unit,
    onBestServerClick: () -> Unit,
    onToggleBypassIran: (Boolean) -> Unit,
    onTogglePinServer: (String) -> Unit,
    onSelectServer: (String) -> Unit,
    onTestAllPings: () -> Unit,
    onTestSinglePing: (String) -> Unit,
    onRequestRealDelay: () -> Unit,
    onRefreshSub: () -> Unit,
    onCopySubLink: () -> Unit,
    onOpenLogs: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenSplitTunneling: () -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenServers: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenManageDevices: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLanguage: () -> Unit,
    onRequestLogout: () -> Unit,
    onDismissError: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val fastestServer = remember(servers) { GlorySubscriptionBridge.findFastestNode(servers) }
    val selectedNode = remember(servers, selectedGuid) { servers.firstOrNull { it.guid == selectedGuid } ?: servers.firstOrNull() }

    val spinAnim = rememberInfiniteTransition(label = "sync_spin")
    val spinAngle by spinAnim.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "angle"
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            GloryProductionDrawer(
                isPersian = isPersian,
                sub = sub,
                liveSessionBytes = liveSessionBytes,
                pendingTrafficBytes = pendingTrafficBytes,
                hasLogErrors = hasLogErrors,
                presence = presence,
                onCopySubLink = {
                    onCopySubLink()
                    scope.launch { drawerState.close() }
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    onOpenSettings()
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
                    onRequestLogout()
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
                    // Top Bar
                    item(key = "top_bar") {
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
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.card,
                                    border = BorderStroke(1.dp, palette.border)
                                ) {
                                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                        Icon(imageVector = GloryIcons.Menu, contentDescription = "Menu", tint = palette.textPrimary, modifier = Modifier.size(22.dp))
                                    }
                                }
                                Column {
                                    Text(
                                        text = sub.brandName.ifBlank { "GLORY VPN" },
                                        fontFamily = GlorySpaceGroteskFont,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        letterSpacing = 1.2.sp,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = sub.username,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = palette.emerald,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.card,
                                    border = BorderStroke(1.dp, palette.border)
                                ) {
                                    IconButton(onClick = onToggleTheme) {
                                        Icon(
                                            imageVector = if (palette.isDark) GloryIcons.Sun else GloryIcons.Moon,
                                            contentDescription = "Theme",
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
                                    IconButton(onClick = onRefreshSub, enabled = !isRefreshing) {
                                        Icon(
                                            imageVector = GloryIcons.Refresh,
                                            contentDescription = "Sync",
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

                    // Compact Subscriber Summary Strip (Exact Persian Expiry Date + Live Traffic Usage)
                    item(key = "subscriber_strip") {
                        ProdSubscriberSummaryStrip(
                            isPersian = isPersian,
                            sub = sub,
                            pendingTrafficBytes = pendingTrafficBytes,
                            onOpenDrawer = { scope.launch { drawerState.open() } }
                        )
                    }

                    // Renew Subscription CTA Banner (when quota >= 80% or daysLeft <= 3 and link exists)
                    val renewTargetUrl = sub.renewUrl?.takeIf { it.isNotBlank() }
                        ?: sub.supportUrl?.takeIf { it.isNotBlank() }
                    val effectiveUsedForRenew = (sub.usedBytes + pendingTrafficBytes).coerceAtLeast(0L)
                    val totalBytesForRenew = (sub.totalGB * 1_073_741_824.0).toLong().coerceAtLeast(0L)
                    val lowQuota = !sub.isUnlimitedQuota &&
                        totalBytesForRenew > 0L &&
                        (effectiveUsedForRenew.toDouble() / totalBytesForRenew.toDouble()) >= 0.80
                    val isUnlimitedTime = sub.expireAt <= 0L && sub.daysLeft >= 999
                    val lowDays = !isUnlimitedTime && sub.daysLeft in 0..3
                    if (renewTargetUrl != null && (lowQuota || lowDays)) {
                        item(key = "renew_cta_banner") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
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
                                        imageVector = GloryIcons.Renew,
                                        contentDescription = null,
                                        tint = palette.amber,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = if (lowQuota) {
                                            if (isPersian) "بیش از ۸۰٪ حجم اشتراک شما مصرف شده است. برای جلوگیری از قطعی تمدید کنید."
                                            else "Over 80% of your data quota is used. Renew now to stay connected."
                                        } else {
                                            if (isPersian) "زمان اشتراک شما رو به اتمام است. همین حالا اشتراک خود را تمدید کنید."
                                            else "Your subscription is expiring soon. Renew now to avoid interruption."
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = { onOpenExternalUrl(renewTargetUrl) },
                                        modifier = Modifier.minimumInteractiveComponentSize(),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.amber,
                                            contentColor = Color.Black
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = if (isPersian) "تمدید اشتراک" else "Renew",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Core error banner (tappable -> opens Logs)
                    item(key = "error_banner") {
                        AnimatedVisibility(visible = !coreErrorBanner.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(onClick = onOpenLogs),
                                shape = RoundedCornerShape(14.dp),
                                color = palette.crimsonContainer,
                                border = BorderStroke(1.dp, palette.crimson.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "⚠️ ${coreErrorBanner.orEmpty()}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = onDismissError) {
                                        Icon(imageVector = GloryIcons.Close, contentDescription = "Close", tint = palette.crimson, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Hero Glowing Connect Orb
                    item(key = "hero_orb") {
                        ProdHeroConnectOrb(
                            isPersian = isPersian,
                            isConnected = isConnected,
                            isConnecting = isConnecting,
                            elapsedSeconds = elapsedSeconds,
                            liveSessionBytes = liveSessionBytes,
                            realDelayText = realDelayText,
                            selectedNode = selectedNode,
                            autoBestActive = autoBestServer,
                            onToggle = onToggleConnection,
                            onTestDelay = onRequestRealDelay
                        )
                    }

                    // Single Default / Best Server Selector Card (FLAG ALWAYS ON LEFT -> Opens Full Server List)
                    item(key = "active_server_selector") {
                        val displayNode = selectedNode ?: fastestServer
                        val cleanName = displayNode?.let { GloryCountryFlagParser.stripFlagEmoji(it.remark) }
                            ?: if (isPersian) "انتخاب سرور" else "Select Location"
                        val isBest = displayNode != null && (autoBestServer || (fastestServer != null && displayNode.guid == fastestServer.guid))

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_server_selector_card")
                                .clip(RoundedCornerShape(20.dp))
                                .clickable(onClick = onOpenServers),
                            shape = RoundedCornerShape(20.dp),
                            color = palette.card,
                            border = BorderStroke(1.2.dp, palette.accent.copy(alpha = 0.65f)),
                            shadowElevation = if (palette.isDark) 0.dp else 3.dp
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // LEFT: Crisp Vector Country Flag
                                    GloryCountryFlagBadge(
                                        remark = displayNode?.remark ?: "",
                                        modifier = Modifier.size(width = 42.dp, height = 28.dp)
                                    )

                                    // CENTER: Server Name + Best/Protocol Meta
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = cleanName,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (isBest) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = palette.accentContainer
                                                ) {
                                                    Text(
                                                        text = if (isPersian) "⚡ بهترین" else "⚡ Best",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = palette.accent,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = if (displayNode != null) {
                                                val countTxt = if (isPersian) "${GloryJalali.toPersianDigits(servers.size.toString())} سرور" else "${servers.size} locations"
                                                "${displayNode.protocol} • $countTxt"
                                            } else {
                                                if (isPersian) "برای مشاهده لیست سرورها لمس کنید" else "Tap to choose a server"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    // RIGHT: Ping Pill + Chevron
                                    val pingVal = displayNode?.pingMs
                                    if (pingVal != null && pingVal > 0) {
                                        val pingColor = when {
                                            pingVal < 180 -> palette.emerald
                                            pingVal < 450 -> palette.amber
                                            else -> palette.crimson
                                        }
                                        Surface(shape = RoundedCornerShape(8.dp), color = palette.elevated) {
                                            Text(
                                                text = "$pingVal ms",
                                                fontFamily = GloryMonoFont,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = pingColor,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(palette.elevated),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = GloryIcons.ChevronRight,
                                            contentDescription = if (isPersian) "لیست سرورها" else "Server list",
                                            tint = palette.accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Clean Quick Routing Controls (Bypass Iran + Split Tunneling)
                    item(key = "quick_controls") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (isPersian) "سایت‌های ایران" else "Bypass Iran",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Switch(
                                        checked = bypassIran,
                                        onCheckedChange = onToggleBypassIran,
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = palette.accent,
                                            uncheckedThumbColor = palette.textMuted,
                                            uncheckedTrackColor = palette.elevated
                                        )
                                    )
                                }
                            }

                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(onClick = onOpenSplitTunneling),
                                shape = RoundedCornerShape(16.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, if (splitEnabled) palette.accent.copy(alpha = 0.6f) else palette.border)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (isPersian) "اسپلیت تانل" else "Split Tunnel",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (splitEnabled) palette.accentContainer else palette.elevated
                                    ) {
                                        Text(
                                            text = if (splitEnabled) {
                                                if (splitCount > 0) "$splitCount" else "ON"
                                            } else "OFF",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = if (splitEnabled) palette.accent else palette.textMuted,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "bottom_pad") { Spacer(modifier = Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun GloryProductionServersScreen(
    isPersian: Boolean,
    servers: List<GloryV2rayNode>,
    selectedGuid: String?,
    autoBestServer: Boolean,
    pinnedServerKeys: Set<String>,
    isTestingPings: Boolean,
    onBack: () -> Unit,
    onSelectServer: (String) -> Unit,
    onBestServerClick: () -> Unit,
    onTogglePinServer: (String) -> Unit,
    onTestAllPings: () -> Unit,
    onTestSinglePing: (String) -> Unit,
    onRefreshSub: () -> Unit
) {
    BackHandler(onBack = onBack)

    val palette = LocalGloryPalette.current
    var searchQuery by remember { mutableStateOf("") }
    val fastestServer = remember(servers) { GlorySubscriptionBridge.findFastestNode(servers) }
    val filteredServers = remember(servers, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) servers
        else servers.filter { node ->
            node.remark.contains(q, ignoreCase = true) ||
                node.protocol.contains(q, ignoreCase = true) ||
                GloryCountryFlagParser.detectCountryCode(node.remark).contains(q, ignoreCase = true)
        }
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top Bar
                item(key = "servers_top_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                IconButton(
                                    onClick = onBack,
                                    modifier = Modifier.testTag("servers_back_button")
                                ) {
                                    Icon(
                                        imageVector = GloryIcons.Back,
                                        contentDescription = if (isPersian) "بازگشت" else "Back",
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (isPersian) "انتخاب سرور" else "Locations",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = palette.textPrimary
                            )
                            Surface(shape = RoundedCornerShape(50), color = palette.elevated) {
                                Text(
                                    text = if (isPersian) GloryJalali.toPersianDigits(servers.size.toString()) else servers.size.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = palette.accent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onTestAllPings,
                            enabled = servers.isNotEmpty() && !isTestingPings,
                            modifier = Modifier.testTag("servers_ping_all_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.card,
                                contentColor = palette.accent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (isTestingPings) {
                                CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                            } else {
                                Icon(imageVector = GloryIcons.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isTestingPings) {
                                    if (isPersian) "پینگ..." else "Pinging..."
                                } else {
                                    if (isPersian) "تست پینگ" else "Ping All"
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }

                // Search Bar
                item(key = "servers_search") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("servers_search_input"),
                        placeholder = {
                            Text(
                                text = if (isPersian) "جستجوی کشور یا نام سرور..." else "Search country or server...",
                                color = palette.textMuted,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = GloryIcons.Close,
                                        contentDescription = "Clear",
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.accent,
                            unfocusedBorderColor = palette.border,
                            focusedContainerColor = palette.card,
                            unfocusedContainerColor = palette.card,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary,
                            cursorColor = palette.accent
                        )
                    )
                }

                // Auto Best Server Tile
                item(key = "servers_auto_best") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("servers_best_tile")
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(onClick = onBestServerClick),
                        shape = RoundedCornerShape(18.dp),
                        color = if (autoBestServer) palette.accentContainer else palette.card,
                        border = BorderStroke(
                            if (autoBestServer) 1.5.dp else 1.dp,
                            if (autoBestServer) palette.accent else palette.border
                        )
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 38.dp, height = 26.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.accent.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = GloryIcons.Sparkle,
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = if (isPersian) "بهترین سرور خودکار" else "Best Location (Auto)",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = if (fastestServer != null) {
                                            "${GloryCountryFlagParser.stripFlagEmoji(fastestServer.remark)} • ${fastestServer.pingMs} ms"
                                        } else {
                                            if (isPersian) "انتخاب خودکار کمترین پینگ" else "Auto-picks lowest latency"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (fastestServer != null) palette.emerald else palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(shape = RoundedCornerShape(8.dp), color = palette.accent) {
                                    Text(
                                        text = if (isPersian) "خودکار" else "Auto",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = palette.onAccent,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Server Rows (Left-Aligned Vector Country Flags)
                if (filteredServers.isEmpty()) {
                    item(key = "servers_empty") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = if (servers.isEmpty()) {
                                        if (isPersian) "سروری یافت نشد. روی بروزرسانی بزنید." else "No servers found. Tap Sync."
                                    } else {
                                        if (isPersian) "سروری با این جستجو پیدا نشد." else "No servers match your search."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textMuted,
                                    textAlign = TextAlign.Center
                                )
                                if (servers.isEmpty()) {
                                    Button(
                                        onClick = onRefreshSub,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                    ) {
                                        Text(if (isPersian) "بروزرسانی" else "Sync Now")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(filteredServers, key = { it.guid }) { node ->
                        val isSelected = node.guid == selectedGuid
                        val isPinned = node.stablePinKey in pinnedServerKeys
                        val isFastest = fastestServer != null && node.guid == fastestServer.guid
                        ProdServerCard(
                            isPersian = isPersian,
                            node = node,
                            isSelected = isSelected,
                            isPinned = isPinned,
                            isFastest = isFastest,
                            onSelect = { onSelectServer(node.guid) },
                            onTogglePin = { onTogglePinServer(node.stablePinKey) },
                            onPingClick = { onTestSinglePing(node.guid) }
                        )
                    }
                }

                item(key = "servers_bottom_pad") { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun ProdSubscriberSummaryStrip(
    isPersian: Boolean,
    sub: GlorySubInfo,
    pendingTrafficBytes: Long,
    onOpenDrawer: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val expireStr = GloryJalali.formatExpireDate(sub.expireAt, isPersian)
    val effectiveUsed = (sub.usedBytes + pendingTrafficBytes).coerceAtLeast(0L)
    val quotaText = GloryJalali.formatCompactQuota(
        usedBytes = effectiveUsed,
        totalGB = sub.totalGB,
        isUnlimited = sub.isUnlimitedQuota,
        isPersian = isPersian
    )
    val quotaFraction = if (!sub.isUnlimitedQuota && sub.totalGB > 0.0) {
        val totalBytes = sub.totalGB * 1_073_741_824.0
        (effectiveUsed.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
    } else {
        null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenDrawer),
            shape = RoundedCornerShape(16.dp),
            color = palette.card,
            border = BorderStroke(1.dp, palette.border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = GloryIcons.Calendar,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(16.dp)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clipToBounds(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (isPersian) "تاریخ انقضا" else "Expires",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = expireStr,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = palette.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenDrawer),
            shape = RoundedCornerShape(16.dp),
            color = palette.card,
            border = BorderStroke(1.dp, palette.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        imageVector = GloryIcons.DataUsage,
                        contentDescription = null,
                        tint = palette.emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clipToBounds(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (isPersian) "حجم مصرفی" else "Data Used",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = quotaText,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.emerald,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (quotaFraction != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(palette.elevated)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(quotaFraction.coerceAtLeast(0.03f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(
                                    if (quotaFraction >= 0.9f) palette.crimson else palette.emerald
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProdHeroConnectOrb(
    isPersian: Boolean,
    isConnected: Boolean,
    isConnecting: Boolean,
    elapsedSeconds: Long,
    liveSessionBytes: Long,
    realDelayText: String?,
    selectedNode: GloryV2rayNode?,
    autoBestActive: Boolean,
    onToggle: () -> Unit,
    onTestDelay: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val accent by animateColorAsState(
        targetValue = when {
            isConnected -> palette.emerald
            isConnecting -> palette.amber
            else -> palette.accent
        },
        animationSpec = tween(350),
        label = "orb_color"
    )
    val pulseTransition = rememberInfiniteTransition(label = "pulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            tween(if (isConnecting) 750 else 1800, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "pulse_val"
    )

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.minDimension <= 0f) return@Canvas
                val radius = ((size.minDimension / 2f) * if (isConnected || isConnecting) pulse else 0.94f)
                    .coerceAtLeast(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = if (isConnected) 0.28f else 0.14f), Color.Transparent),
                        radius = radius
                    ),
                    radius = radius
                )
                drawCircle(
                    color = accent.copy(alpha = if (isConnected || isConnecting) 0.45f else 0.20f),
                    radius = (size.minDimension * 0.42f).coerceAtLeast(1f),
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            Surface(
                modifier = Modifier
                    .size(138.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onToggle),
                shape = CircleShape,
                color = palette.card,
                border = BorderStroke(2.5.dp, Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.35f)))),
                shadowElevation = if (palette.isDark) 12.dp else 8.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.radialGradient(listOf(accent.copy(alpha = if (isConnected) 0.22f else 0.10f), palette.card))),
                    contentAlignment = Alignment.Center
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(color = accent, strokeWidth = 3.5.dp, modifier = Modifier.size(46.dp))
                    } else {
                        Icon(imageVector = GloryIcons.Power, contentDescription = "Power", tint = accent, modifier = Modifier.size(52.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = when {
                isConnected -> if (isPersian) "متصل و ایمن" else "Connected & Protected"
                isConnecting -> if (isPersian) "در حال اتصال به هسته Xray..." else "Connecting Xray core..."
                else -> if (isPersian) "آماده اتصال" else "Ready to Connect"
            },
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = if (isConnected) palette.emerald else if (isConnecting) palette.amber else palette.textPrimary
        )

        Spacer(modifier = Modifier.height(4.dp))

        if (isConnected) {
            val h = elapsedSeconds / 3600
            val m = (elapsedSeconds % 3600) / 60
            val s = elapsedSeconds % 60
            val clock = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
            val sessionPart = if (liveSessionBytes > 0L) "  •  ${GloryJalali.formatBytes(liveSessionBytes, isPersian)}" else ""
            val delayPart = realDelayText?.let { "  •  $it" } ?: if (isPersian) "  •  تست تاخیر" else "  •  Tap delay"
            Text(
                text = "$clock$sessionPart$delayPart",
                fontFamily = GloryMonoFont,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.emerald,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onTestDelay)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        } else {
            Text(
                text = if (isConnecting) {
                    if (isPersian) "لطفاً صبر کنید..." else "Please wait..."
                } else {
                    if (isPersian) "برای اتصال لمس کنید" else "Tap to connect"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted
            )
        }

        if (selectedNode != null) {
            Spacer(modifier = Modifier.height(8.dp))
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
                        imageVector = if (autoBestActive) GloryIcons.Sparkle else GloryIcons.Bolt,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = selectedNode.remark,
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
private fun ProdServerCard(
    isPersian: Boolean,
    node: GloryV2rayNode,
    isSelected: Boolean,
    isPinned: Boolean,
    isFastest: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onPingClick: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val cleanName = remember(node.remark) { GloryCountryFlagParser.stripFlagEmoji(node.remark) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) palette.accentContainer.copy(alpha = 0.65f) else palette.card,
        border = BorderStroke(
            if (isSelected) 1.5.dp else 1.dp,
            when {
                isSelected -> palette.accent
                isPinned -> palette.amber.copy(alpha = 0.45f)
                else -> palette.border
            }
        ),
        shadowElevation = if (palette.isDark) 0.dp else 2.dp
    ) {
        // Strict LTR row inside server card so the crisp vector Country Flag ALWAYS sits cleanly on the LEFT
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    // LEFT: Crisp Vector Country Flag
                    GloryCountryFlagBadge(
                        remark = node.remark,
                        modifier = Modifier.size(width = 38.dp, height = 26.dp)
                    )

                    // CENTER: Clean Server Name + Protocol / Pinned / Fastest Badges
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = cleanName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = GloryIcons.CheckCircle,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(6.dp), color = palette.elevated) {
                                Text(
                                    text = node.protocol,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accent,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (isPinned) {
                                Surface(shape = RoundedCornerShape(6.dp), color = palette.amberContainer) {
                                    Text(
                                        text = if (isPersian) "پین‌شده" else "Pinned",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = palette.amber,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (isFastest) {
                                Surface(shape = RoundedCornerShape(6.dp), color = palette.emeraldContainer) {
                                    Text(
                                        text = if (isPersian) "سریع‌ترین" else "Fastest",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = palette.emerald,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (node.transport.isNotBlank() && !isPinned) {
                                Text(
                                    text = node.transport,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // RIGHT: Latency Pill + Pin Icon
                Row(verticalAlignment = Alignment.CenterVertically) {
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
                                node.isTestingPing -> CircularProgressIndicator(
                                    color = palette.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                                node.pingMs == null -> Text("-- ms", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                                node.pingMs < 0 -> Text(
                                    if (isPersian) "ناموفق" else "Timeout",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.crimson
                                )
                                else -> {
                                    val pingColor = when {
                                        node.pingMs < 180 -> palette.emerald
                                        node.pingMs < 450 -> palette.amber
                                        else -> palette.crimson
                                    }
                                    Text(
                                        text = "${node.pingMs} ms",
                                        fontFamily = GloryMonoFont,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = pingColor
                                    )
                                }
                            }
                        }
                    }

                    IconButton(onClick = onTogglePin) {
                        Icon(
                            imageVector = if (isPinned) GloryIcons.PinFilled else GloryIcons.PinOutline,
                            contentDescription = if (isPinned) {
                                if (isPersian) "حذف پین" else "Unpin"
                            } else {
                                if (isPersian) "پین سرور" else "Pin"
                            },
                            tint = if (isPinned) palette.amber else palette.textSubtle,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
