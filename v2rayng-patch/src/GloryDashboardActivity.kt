package com.v2ray.ang.glory

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.ui.mobile.LogcatActivity
import com.v2ray.ang.ui.mobile.SettingsActivity
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private enum class GloryDashScreen {
    HOME,
    LOGS,
    SPLIT_TUNNELING
}

/**
 * Full Jetpack Compose Material 3 Glory VPN Dashboard wrapping 2dust/v2rayNG's native Xray + HevTUN core.
 * - Uses official BROADCAST_ACTION_ACTIVITY IPC with :daemon process
 * - Auto-pings ALL servers on launch and sorts ascending by latency
 * - Supports Smart Connect (Best Server), Dark & Light modes, RTL/LTR Navigation Drawer,
 *   Pro Split Tunneling via native MMKV, and redesigned Live Logs & Diagnostics.
 */
class GloryDashboardActivity : ComponentActivity() {

    private val ioExecutor = Executors.newFixedThreadPool(8)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pingGeneration = AtomicInteger(0)

    private var isPersian by mutableStateOf(true)
    private var isDark by mutableStateOf(true)
    private var currentScreen by mutableStateOf(GloryDashScreen.HOME)
    private var subInfo by mutableStateOf<GlorySubInfo?>(null)
    private var servers by mutableStateOf<List<GloryV2rayNode>>(emptyList())
    private var selectedGuid by mutableStateOf<String?>(null)
    private var autoBestServer by mutableStateOf(true)
    private var isConnected by mutableStateOf(false)
    private var isConnecting by mutableStateOf(false)
    private var isRestarting by mutableStateOf(false)
    private var isRefreshing by mutableStateOf(false)
    private var isTestingPings by mutableStateOf(false)
    private var connectedSinceMs by mutableLongStateOf(0L)
    private var elapsedSeconds by mutableLongStateOf(0L)
    private var realTunnelDelayText by mutableStateOf<String?>(null)
    private var coreErrorBanner by mutableStateOf<String?>(null)
    private var splitEnabled by mutableStateOf(false)
    private var splitBypass by mutableStateOf(true)
    private var splitPackages by mutableStateOf<Set<String>>(emptySet())
    private var assetHealth by mutableStateOf(GloryAssetHealth(-1, -1, -1, -1, -1))
    private var showLogoutDialog by mutableStateOf(false)

    private var receiverRegistered = false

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
                        isConnecting = false
                        isConnected = false
                        connectedSinceMs = 0L
                        elapsedSeconds = 0L
                        realTunnelDelayText = null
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
                    realTunnelDelayText = null
                    coreErrorBanner = null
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
            if (isConnected && connectedSinceMs > 0L) {
                elapsedSeconds = ((System.currentTimeMillis() - connectedSinceMs) / 1000L).coerceAtLeast(0L)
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
                            onToggleConnection = { toggleConnection() },
                            onBestServerClick = { connectToBestServer() },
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
                            onCopySubLink = { copyText("GloryVPN Sub", activeSub.subUrl, if (isPersian) "لینک اشتراک کپی شد" else "Subscription link copied") },
                            onOpenLogs = {
                                runBg {
                                    val health = GloryDiagnosticsLog.inspectHealth(this)
                                    runUi { assetHealth = health }
                                }
                                currentScreen = GloryDashScreen.LOGS
                            },
                            onOpenSplitTunneling = {
                                loadSplitTunnelState()
                                currentScreen = GloryDashScreen.SPLIT_TUNNELING
                            },
                            onOpenCoreSettings = {
                                try {
                                    startActivity(Intent(this, SettingsActivity::class.java))
                                } catch (_: Throwable) {
                                }
                            },
                            onToggleTheme = { isDark = GlorySessionPrefs.toggleDarkMode(this) },
                            onToggleLanguage = { isPersian = GlorySessionPrefs.toggleLanguage(this) },
                            onRequestLogout = { showLogoutDialog = true },
                            onDismissError = { coreErrorBanner = null }
                        )
                    }

                    GloryDashScreen.LOGS -> {
                        GloryProductionLogsScreen(
                            isPersian = isPersian,
                            logs = liveLogs,
                            health = assetHealth,
                            onBack = { currentScreen = GloryDashScreen.HOME },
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
                                try {
                                    startActivity(Intent(this, LogcatActivity::class.java))
                                } catch (_: Throwable) {
                                }
                            }
                        )
                    }

                    GloryDashScreen.SPLIT_TUNNELING -> {
                        GloryProductionSplitTunnelScreen(
                            isPersian = isPersian,
                            enabled = splitEnabled,
                            bypassApps = splitBypass,
                            selectedPackages = splitPackages,
                            onBack = { currentScreen = GloryDashScreen.HOME },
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
        GlorySubscriptionBridge.registerUiClient(this)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(timerTicker)
        mainHandler.removeCallbacks(connectTimeoutWatchdog)
        unregisterDaemonReceiver()
        ioExecutor.shutdownNow()
        super.onDestroy()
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
        val loaded = GlorySubscriptionBridge.listServers()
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
                    val sorted = GlorySubscriptionBridge.sortNodesByPing(updated)
                    val fastest = sorted.firstOrNull { (it.pingMs ?: -1) > 0 }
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
                servers = GlorySubscriptionBridge.sortNodesByPing(updated)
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
        val fastest = servers.firstOrNull { (it.pingMs ?: -1) > 0 }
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
                val found = servers.firstOrNull { (it.pingMs ?: -1) > 0 } ?: servers.firstOrNull()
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

        if (autoBestServer) {
            val fastest = servers.firstOrNull { (it.pingMs ?: -1) > 0 }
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
        runBg {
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
            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runUi {
                        isRefreshing = false
                        subInfo = res.info
                        reloadServersAndAutoPing()
                        Toast.makeText(
                            this,
                            if (isPersian) "اشتراک و سرورها بروزرسانی شد" else "Subscription synced",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is GloryCheckResult.Rejected -> {
                    GlorySubscriptionBridge.clearAllGloryData(this)
                    runUi {
                        isRefreshing = false
                        returnToLogin(res.reason)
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

    private fun copyText(label: String, text: String, toastMsg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
    }

    private fun returnToLogin(reason: String?) {
        val intent = Intent(this, GloryLoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            if (!reason.isNullOrBlank()) {
                putExtra(GloryLoginActivity.EXTRA_LOGOUT_REASON, reason)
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
    onToggleConnection: () -> Unit,
    onBestServerClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    onTestAllPings: () -> Unit,
    onTestSinglePing: (String) -> Unit,
    onRequestRealDelay: () -> Unit,
    onRefreshSub: () -> Unit,
    onCopySubLink: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenSplitTunneling: () -> Unit,
    onOpenCoreSettings: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLanguage: () -> Unit,
    onRequestLogout: () -> Unit,
    onDismissError: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val fastestServer = remember(servers) { servers.firstOrNull { (it.pingMs ?: -1) > 0 } }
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
                splitEnabled = splitEnabled,
                splitCount = splitCount,
                hasLogErrors = hasLogErrors,
                onCopySubLink = {
                    onCopySubLink()
                    scope.launch { drawerState.close() }
                },
                onOpenSplitTunneling = {
                    scope.launch { drawerState.close() }
                    onOpenSplitTunneling()
                },
                onOpenLogs = {
                    scope.launch { drawerState.close() }
                    onOpenLogs()
                },
                onOpenCoreSettings = {
                    scope.launch { drawerState.close() }
                    onOpenCoreSettings()
                },
                onToggleTheme = onToggleTheme,
                onToggleLanguage = onToggleLanguage,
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
                    verticalArrangement = Arrangement.spacedBy(16.dp)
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
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                                        text = if (isPersian) "مشترک: ${sub.username}" else "Plan: ${sub.username}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.emerald,
                                        maxLines = 1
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
                            realDelayText = realDelayText,
                            selectedNode = selectedNode,
                            autoBestActive = autoBestServer,
                            onToggle = onToggleConnection,
                            onTestDelay = onRequestRealDelay
                        )
                    }

                    // Smart Best Server Card
                    item(key = "best_server") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .clickable(onClick = onBestServerClick),
                            shape = RoundedCornerShape(20.dp),
                            color = if (autoBestServer) palette.accentContainer else palette.card,
                            border = BorderStroke(
                                if (autoBestServer) 1.5.dp else 1.dp,
                                if (autoBestServer) palette.accent else palette.border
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
                                        Icon(imageVector = GloryIcons.Sparkle, contentDescription = null, tint = palette.accent, modifier = Modifier.size(22.dp))
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (isPersian) "اتصال هوشمند به بهترین سرور" else "Smart Connect (Best Server)",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = palette.textPrimary
                                        )
                                        Text(
                                            text = if (fastestServer != null) {
                                                "${fastestServer.remark} • ${fastestServer.pingMs} ms"
                                            } else {
                                                if (isPersian) "انتخاب خودکار کم‌ترین پینگ" else "Auto-picks lowest latency server"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (fastestServer != null) palette.emerald else palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(shape = RoundedCornerShape(10.dp), color = palette.accent) {
                                    Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                                        if (isTestingPings && fastestServer == null) {
                                            CircularProgressIndicator(color = palette.onAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                        } else {
                                            Text(
                                                text = if (isPersian) "بهترین سرور" else "Best Server",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = palette.onAccent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Servers Header
                    item(key = "servers_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(imageVector = GloryIcons.Server, contentDescription = null, tint = palette.accent, modifier = Modifier.size(19.dp))
                                    Text(
                                        text = if (isPersian) "سرورهای اشتراک" else "Servers",
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = palette.textPrimary
                                    )
                                    Surface(shape = RoundedCornerShape(50), color = palette.elevated) {
                                        Text(
                                            text = servers.size.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.accent,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = if (isPersian) "مرتب‌شده بر اساس کم‌ترین پینگ" else "Sorted by lowest latency",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSubtle
                                )
                            }

                            OutlinedButton(
                                onClick = onTestAllPings,
                                enabled = servers.isNotEmpty() && !isTestingPings,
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
                                        if (isPersian) "در حال پینگ..." else "Pinging..."
                                    } else {
                                        if (isPersian) "تست پینگ" else "Ping All"
                                    },
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    // Server list
                    if (servers.isEmpty()) {
                        item(key = "empty") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = if (isPersian) "سروری یافت نشد. روی بروزرسانی بزنید." else "No servers found. Tap Sync.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.textMuted,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = onRefreshSub,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                    ) {
                                        Text(if (isPersian) "بروزرسانی" else "Sync Now")
                                    }
                                }
                            }
                        }
                    } else {
                        itemsIndexed(servers, key = { _, n -> n.guid }) { idx, node ->
                            val isSelected = node.guid == selectedNode?.guid
                            val isFastest = idx == 0 && (node.pingMs ?: -1) > 0
                            ProdServerCard(
                                isPersian = isPersian,
                                node = node,
                                isSelected = isSelected,
                                isFastest = isFastest,
                                onSelect = { onSelectServer(node.guid) },
                                onPingClick = { onTestSinglePing(node.guid) }
                            )
                        }
                    }

                    item(key = "bottom_pad") { Spacer(modifier = Modifier.height(16.dp)) }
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
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(206.dp), contentAlignment = Alignment.Center) {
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
                    .size(142.dp)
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
                        Icon(imageVector = GloryIcons.Power, contentDescription = "Power", tint = accent, modifier = Modifier.size(54.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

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
            val delayPart = realDelayText?.let { "  •  $it" } ?: if (isPersian) "  •  لمس برای تست تاخیر" else "  •  Tap to test"
            Text(
                text = "$clock$delayPart",
                fontFamily = GloryMonoFont,
                fontSize = 13.sp,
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
    isFastest: Boolean,
    onSelect: () -> Unit,
    onPingClick: () -> Unit
) {
    val palette = LocalGloryPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) palette.accentContainer.copy(alpha = 0.65f) else palette.card,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) palette.accent else palette.border),
        shadowElevation = if (palette.isDark) 0.dp else 2.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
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
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) palette.accent else palette.border)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = node.remark,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isSelected) {
                            Icon(imageVector = GloryIcons.CheckCircle, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(shape = RoundedCornerShape(6.dp), color = palette.elevated) {
                            Text(
                                text = node.protocol,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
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
                        if (node.transport.isNotBlank()) {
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

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPingClick),
                shape = RoundedCornerShape(10.dp),
                color = palette.elevated,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    when {
                        node.isTestingPing -> CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                        node.pingMs == null -> Text("-- ms", style = MaterialTheme.typography.labelSmall, color = palette.textMuted)
                        node.pingMs < 0 -> Text(if (isPersian) "ناموفق" else "Timeout", style = MaterialTheme.typography.labelSmall, color = palette.crimson)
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
        }
    }
}
