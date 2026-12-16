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
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.ui.mobile.LogcatActivity
import com.v2ray.ang.ui.mobile.SettingsActivity
import com.v2ray.ang.util.Utils
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Minimalist Glory VPN Dashboard wrapping 2dust/v2rayNG's native Xray + libhev-socks5-tunnel.so engine.
 * Uses official BROADCAST_ACTION_ACTIVITY IPC with the :daemon process (never calls CoreServiceManager
 * from the UI process!), initializes geoip/geosite assets, supports all v2rayNG protocols, displays
 * real Xray tunnel delay, and includes a built-in Live Logs & Diagnostics viewer.
 */
class GloryDashboardActivity : AppCompatActivity() {

    private val bgObsidian = Color.parseColor("#060A13")
    private val cardSurface = Color.parseColor("#10192B")
    private val tileSurface = Color.parseColor("#162238")
    private val borderColor = Color.parseColor("#1E2D45")
    private val cyanAccent = Color.parseColor("#38BDF8")
    private val emeraldAccent = Color.parseColor("#10B981")
    private val amberAccent = Color.parseColor("#F59E0B")
    private val crimsonAccent = Color.parseColor("#F43F5E")
    private val crimsonBg = Color.parseColor("#38101C")
    private val textPrimary = Color.parseColor("#F8FAFC")
    private val textMuted = Color.parseColor("#94A3B8")

    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var rootScroll: ScrollView
    private lateinit var brandTitleTv: TextView
    private lateinit var langBtn: Button
    private lateinit var logsBtn: Button
    private lateinit var refreshBtn: Button
    private lateinit var logoutBtn: Button
    private lateinit var errorBannerTv: TextView
    private lateinit var powerBtn: Button
    private lateinit var statusTv: TextView
    private lateinit var timerDelayTv: TextView
    private lateinit var activeServerTv: TextView
    private lateinit var userTitleTv: TextView
    private lateinit var daysValueTv: TextView
    private lateinit var quotaValueTv: TextView
    private lateinit var serversHeaderTv: TextView
    private lateinit var pingBtn: Button
    private lateinit var serverListContainer: LinearLayout

    private var servers: MutableList<GloryV2rayNode> = mutableListOf()
    private var isConnected = false
    private var isConnecting = false
    private var isRestarting = false
    private var connectedSinceMs = 0L
    private var realTunnelDelayText: String? = null
    private var lastCoreError: String? = null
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
            GloryDiagnosticsLog.log("PERM", "VpnService permission granted")
            startTunnelNow()
        } else {
            isConnecting = false
            updateConnectionUi()
            val isFa = GlorySessionPrefs.isPersian(this)
            val msg = if (isFa) "مجوز VPN توسط سیستم تایید نشد." else "Android VPN permission denied."
            GloryDiagnosticsLog.log("PERM", msg)
            showCoreError(msg)
        }
    }

    /**
     * Official v2rayNG IPC BroadcastReceiver listening to :bg daemon state updates.
     */
    private val daemonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val safeIntent = intent ?: return
            val key = safeIntent.getIntExtra("key", 0)
            when (key) {
                AppConfig.MSG_STATE_RUNNING -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_RUNNING")
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    isRestarting = false
                    isConnected = true
                    if (connectedSinceMs == 0L) connectedSinceMs = System.currentTimeMillis()
                    clearCoreError()
                    updateConnectionUi()
                }

                AppConfig.MSG_STATE_NOT_RUNNING -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_NOT_RUNNING")
                    if (!isRestarting) {
                        isConnecting = false
                        isConnected = false
                        connectedSinceMs = 0L
                        realTunnelDelayText = null
                        updateConnectionUi()
                    }
                }

                AppConfig.MSG_STATE_START_SUCCESS -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_START_SUCCESS (Xray core + TUN active)")
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    isRestarting = false
                    isConnected = true
                    connectedSinceMs = System.currentTimeMillis()
                    realTunnelDelayText = null
                    clearCoreError()
                    updateConnectionUi()
                    // Automatically verify real end-to-end tunnel connectivity after 1s
                    mainHandler.postDelayed({
                        if (isConnected) {
                            GlorySubscriptionBridge.requestRealDelayTest(this@GloryDashboardActivity)
                        }
                    }, 1000L)
                }

                AppConfig.MSG_STATE_START_FAILURE -> {
                    val reason = safeIntent.getStringExtra("content").orEmpty()
                        .ifBlank { "Core failed to start (check Logs for details)" }
                    GloryDiagnosticsLog.log("ERROR", "MSG_STATE_START_FAILURE: $reason")
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    isRestarting = false
                    isConnected = false
                    connectedSinceMs = 0L
                    realTunnelDelayText = null
                    showCoreError(reason)
                    updateConnectionUi()
                }

                AppConfig.MSG_STATE_STOP_SUCCESS -> {
                    GloryDiagnosticsLog.log("DAEMON", "MSG_STATE_STOP_SUCCESS (restarting=$isRestarting)")
                    isConnected = false
                    connectedSinceMs = 0L
                    realTunnelDelayText = null
                    if (!isRestarting) {
                        mainHandler.removeCallbacks(connectTimeoutWatchdog)
                        isConnecting = false
                    }
                    updateConnectionUi()
                }

                AppConfig.MSG_MEASURE_DELAY_RESULT -> {
                    @Suppress("DEPRECATION")
                    val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        safeIntent.getSerializableExtra("content", ConnectionTestResult::class.java)
                    } else {
                        safeIntent.getSerializableExtra("content") as? ConnectionTestResult
                    }
                    if (result != null) {
                        if (result.delayMillis > 0) {
                            val extra = listOfNotNull(result.country?.takeIf { it.isNotBlank() }).joinToString(" ")
                            realTunnelDelayText = if (extra.isNotBlank()) "${result.delayMillis} ms ($extra)" else "${result.delayMillis} ms"
                            GloryDiagnosticsLog.log("TEST", "Real tunnel delay OK: $realTunnelDelayText")
                        } else {
                            val err = result.errorMessage.ifBlank { "No response" }
                            realTunnelDelayText = "ERR: $err"
                            GloryDiagnosticsLog.log("TEST", "Real tunnel delay failed: $err")
                        }
                        updateConnectionUi()
                    }
                }
            }
        }
    }

    private val timerTicker = object : Runnable {
        override fun run() {
            if (isConnected && connectedSinceMs > 0L) {
                updateTimerLine()
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val connectTimeoutWatchdog = Runnable {
        if (isConnecting && !isConnected) {
            isConnecting = false
            val isFa = GlorySessionPrefs.isPersian(this)
            val msg = if (isFa) {
                "پاسخی از هسته Xray دریافت نشد. دکمه «لاگ» را بزنید تا علت دقیق را ببینید."
            } else {
                "No start confirmation from Xray core. Tap Logs to inspect details."
            }
            GloryDiagnosticsLog.log("WARN", "Connect watchdog timed out after 10s")
            showCoreError(msg)
            updateConnectionUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bgObsidian
        window.navigationBarColor = bgObsidian

        val sub = GlorySessionPrefs.load(this)
        if (sub == null) {
            returnToLogin(null)
            return
        }

        // Ensure geoip.dat & geosite.dat are copied out of APK assets in background immediately
        executor.execute { GlorySubscriptionBridge.ensureAssetsInitialized(this) }

        // Request POST_NOTIFICATIONS on Android 13+ identically to official v2rayNG MainActivity
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        buildUi()
        registerDaemonReceiver()
        reloadFromV2rayStore()
        applyTexts(sub)
        mainHandler.post(timerTicker)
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
        executor.shutdownNow()
        super.onDestroy()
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
            GloryDiagnosticsLog.log("IPC", "Registered BROADCAST_ACTION_ACTIVITY receiver")
        } catch (e: Exception) {
            GloryDiagnosticsLog.log("IPC", "Failed to register daemon receiver: ${e.message}")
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

    private fun buildUi() {
        rootScroll = ScrollView(this).apply {
            setBackgroundColor(bgObsidian)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(32), dp(18), dp(32))
        }

        // Top bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        brandTitleTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        langBtn = smallActionBtn(textPrimary, cardSurface, borderColor) {
            GlorySessionPrefs.toggleLanguage(this)
            GlorySessionPrefs.load(this)?.let { applyTexts(it) }
            renderServerList()
        }
        logsBtn = smallActionBtn(amberAccent, cardSurface, borderColor) {
            openDiagnosticsDialog()
        }
        refreshBtn = smallActionBtn(cyanAccent, cardSurface, borderColor) {
            refreshFromCloudflare()
        }
        logoutBtn = smallActionBtn(crimsonAccent, cardSurface, borderColor) {
            confirmLogout()
        }

        topBar.addView(brandTitleTv)
        topBar.addView(langBtn)
        topBar.addView(hSpacer(dp(5)))
        topBar.addView(logsBtn)
        topBar.addView(hSpacer(dp(5)))
        topBar.addView(refreshBtn)
        topBar.addView(hSpacer(dp(5)))
        topBar.addView(logoutBtn)
        root.addView(topBar)
        root.addView(vSpacer(dp(14)))

        // Core Error Banner (tappable to open full logs)
        errorBannerTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedDrawable(crimsonBg, crimsonAccent, dp(14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { openDiagnosticsDialog() }
        }
        root.addView(errorBannerTv)

        // Central Connect Orb
        val orbContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        powerBtn = Button(this).apply {
            text = "⏻"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
            setTextColor(cyanAccent)
            layoutParams = LinearLayout.LayoutParams(dp(148), dp(148))
            background = circleDrawable(Color.parseColor("#0B1220"), cyanAccent, dp(3))
            setOnClickListener { toggleConnection() }
        }
        orbContainer.addView(powerBtn)
        orbContainer.addView(vSpacer(dp(14)))

        statusTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        orbContainer.addView(statusTv)
        orbContainer.addView(vSpacer(dp(4)))

        timerDelayTv = TextView(this).apply {
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                if (isConnected) {
                    GlorySubscriptionBridge.requestRealDelayTest(this@GloryDashboardActivity)
                    Toast.makeText(
                        this@GloryDashboardActivity,
                        if (GlorySessionPrefs.isPersian(this@GloryDashboardActivity)) "در حال تست تاخیر واقعی..." else "Testing real delay...",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        orbContainer.addView(timerDelayTv)
        orbContainer.addView(vSpacer(dp(6)))

        activeServerTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = roundedDrawable(cardSurface, borderColor, dp(50))
        }
        orbContainer.addView(activeServerTv)
        root.addView(orbContainer)
        root.addView(vSpacer(dp(22)))

        // Subscription Status Card
        val subCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedDrawable(cardSurface, borderColor, dp(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        userTitleTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        subCard.addView(userTitleTv)
        subCard.addView(vSpacer(dp(12)))

        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        daysValueTv = statTile(cyanAccent)
        quotaValueTv = statTile(emeraldAccent)
        statsRow.addView(daysValueTv)
        statsRow.addView(hSpacer(dp(10)))
        statsRow.addView(quotaValueTv)
        subCard.addView(statsRow)
        root.addView(subCard)
        root.addView(vSpacer(dp(20)))

        // Server List Header
        val listHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        serversHeaderTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        pingBtn = smallActionBtn(cyanAccent, cardSurface, borderColor) {
            testAllPings()
        }
        listHeader.addView(serversHeaderTv)
        listHeader.addView(pingBtn)
        root.addView(listHeader)
        root.addView(vSpacer(dp(12)))

        serverListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(serverListContainer)

        rootScroll.addView(root)
        setContentView(rootScroll)
    }

    private fun applyTexts(sub: GlorySubInfo) {
        val isFa = GlorySessionPrefs.isPersian(this)
        rootScroll.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        brandTitleTv.text = "⚡ ${sub.brandName.ifBlank { "GLORY VPN" }}"
        langBtn.text = if (isFa) "EN" else "FA"
        logsBtn.text = if (isFa) "لاگ" else "Logs"
        refreshBtn.text = if (isFa) "آپدیت" else "Sync"
        logoutBtn.text = if (isFa) "خروج" else "Exit"
        userTitleTv.text = if (isFa) "مشترک: ${sub.username}" else "Subscriber: ${sub.username}"

        val daysStr = if (sub.daysLeft >= 999 || sub.expireAt <= 0L) {
            if (isFa) "نامحدود" else "Unlimited"
        } else {
            if (isFa) "${sub.daysLeft} روز باقی‌مانده" else "${sub.daysLeft} days left"
        }
        daysValueTv.text = daysStr

        val usedGb = sub.usedBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val totalFmt = if (sub.totalGB % 1.0 == 0.0) sub.totalGB.toInt().toString() else String.format(Locale.US, "%.1f", sub.totalGB)
        quotaValueTv.text = String.format(Locale.US, "%.1f / %s GB", usedGb, totalFmt)

        serversHeaderTv.text = if (isFa) "سرورهای اشتراک (${servers.size})" else "Servers (${servers.size})"
        pingBtn.text = if (isFa) "تست پینگ" else "Ping"
        updateConnectionUi()
    }

    private fun updateConnectionUi() {
        val isFa = GlorySessionPrefs.isPersian(this)
        val accent = when {
            isConnected -> emeraldAccent
            isConnecting -> amberAccent
            else -> cyanAccent
        }
        powerBtn.setTextColor(accent)
        powerBtn.background = circleDrawable(
            when {
                isConnected -> Color.parseColor("#093026")
                isConnecting -> Color.parseColor("#36260A")
                else -> Color.parseColor("#0B1220")
            },
            accent,
            dp(3)
        )
        statusTv.setTextColor(if (isConnected) emeraldAccent else if (isConnecting) amberAccent else textPrimary)
        statusTv.text = when {
            isConnected -> if (isFa) "متصل و ایمن" else "Connected & Protected"
            isConnecting -> if (isFa) "در حال اتصال به هسته Xray..." else "Connecting Xray core..."
            else -> if (isFa) "آماده اتصال" else "Ready to Connect"
        }

        updateTimerLine()

        val selectedGuid = GlorySubscriptionBridge.getSelectedServerGuid()
        val selected = servers.firstOrNull { it.guid == selectedGuid } ?: servers.firstOrNull()
        activeServerTv.text = selected?.remark ?: if (isFa) "سروری انتخاب نشده" else "No server selected"
    }

    private fun updateTimerLine() {
        val isFa = GlorySessionPrefs.isPersian(this)
        if (isConnected && connectedSinceMs > 0L) {
            val secs = ((System.currentTimeMillis() - connectedSinceMs) / 1000L).coerceAtLeast(0L)
            val h = secs / 3600
            val m = (secs % 3600) / 60
            val s = secs % 60
            val clock = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
            val delayPart = realTunnelDelayText?.let { "  •  $it" } ?: if (isFa) "  •  لمس برای تست واقعی" else "  •  Tap to test"
            timerDelayTv.text = "$clock$delayPart"
            timerDelayTv.setTextColor(emeraldAccent)
        } else if (isConnecting) {
            timerDelayTv.text = if (isFa) "لطفاً صبر کنید..." else "Please wait..."
            timerDelayTv.setTextColor(amberAccent)
        } else {
            timerDelayTv.text = if (isFa) "برای اتصال لمس کنید" else "Tap power button to connect"
            timerDelayTv.setTextColor(textMuted)
        }
    }

    private fun showCoreError(reason: String) {
        lastCoreError = reason
        val isFa = GlorySessionPrefs.isPersian(this)
        val hint = if (isFa) " (برای مشاهده لاگ کامل لمس کنید)" else " (Tap to view full logs)"
        errorBannerTv.text = "⚠️ $reason$hint"
        errorBannerTv.visibility = View.VISIBLE
    }

    private fun clearCoreError() {
        lastCoreError = null
        errorBannerTv.visibility = View.GONE
    }

    private fun reloadFromV2rayStore() {
        servers = GlorySubscriptionBridge.listServers().toMutableList()
        renderServerList()
        updateConnectionUi()
    }

    private fun renderServerList() {
        serverListContainer.removeAllViews()
        val isFa = GlorySessionPrefs.isPersian(this)
        val selectedGuid = GlorySubscriptionBridge.getSelectedServerGuid()

        if (servers.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = if (isFa) "سروری یافت نشد. روی «آپدیت» بزنید." else "No servers found. Tap Sync."
                setTextColor(textMuted)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(24), dp(16), dp(24))
                background = roundedDrawable(cardSurface, borderColor, dp(16))
            }
            serverListContainer.addView(emptyTv)
            return
        }

        for (node in servers) {
            val isSelected = node.guid == selectedGuid
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = roundedDrawable(
                    if (isSelected) Color.parseColor("#0C2B42") else cardSurface,
                    if (isSelected) cyanAccent else borderColor,
                    dp(16)
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    GlorySubscriptionBridge.selectServer(node.guid)
                    renderServerList()
                    if (isConnected) {
                        isRestarting = true
                        isConnecting = true
                        clearCoreError()
                        mainHandler.removeCallbacks(connectTimeoutWatchdog)
                        mainHandler.postDelayed(connectTimeoutWatchdog, 10000L)
                        GlorySubscriptionBridge.restartV2Ray(this@GloryDashboardActivity)
                    }
                    updateConnectionUi()
                }
            }

            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            val nameTv = TextView(this).apply {
                text = node.remark
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

            val metaParts = buildList {
                add(node.protocol)
                if (node.transport.isNotBlank()) add(node.transport)
                add("${node.port}")
            }.joinToString(" • ")

            val protoTv = TextView(this).apply {
                text = metaParts
                setTextColor(textMuted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
            }

            leftCol.addView(nameTv)
            leftCol.addView(protoTv)

            val pingTv = TextView(this).apply {
                val p = node.pingMs
                text = when {
                    p == null -> "-- ms"
                    p < 0 -> if (isFa) "ناموفق" else "Timeout"
                    else -> "$p ms"
                }
                val pColor = when {
                    p == null -> textMuted
                    p < 0 -> crimsonAccent
                    p < 180 -> emeraldAccent
                    p < 450 -> amberAccent
                    else -> crimsonAccent
                }
                setTextColor(pColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.MONOSPACE
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = roundedDrawable(tileSurface, borderColor, dp(10))
            }

            row.addView(leftCol)
            row.addView(pingTv)
            serverListContainer.addView(row)
        }
    }

    private fun toggleConnection() {
        if (isConnected || isConnecting) {
            mainHandler.removeCallbacks(connectTimeoutWatchdog)
            isConnecting = false
            isRestarting = false
            GlorySubscriptionBridge.stopV2Ray(this)
            isConnected = false
            connectedSinceMs = 0L
            realTunnelDelayText = null
            updateConnectionUi()
            return
        }

        if (servers.isEmpty()) {
            val isFa = GlorySessionPrefs.isPersian(this)
            Toast.makeText(
                this,
                if (isFa) "ابتدا لیست سرورها را آپدیت کنید" else "Sync servers first",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (GlorySubscriptionBridge.getSelectedServerGuid().isNullOrBlank()) {
            GlorySubscriptionBridge.selectServer(servers.first().guid)
        }

        clearCoreError()
        isConnecting = true
        updateConnectionUi()

        if (!GlorySubscriptionBridge.isVpnMode()) {
            startTunnelNow()
            return
        }

        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            GloryDiagnosticsLog.log("PERM", "Launching system VpnService.prepare dialog")
            vpnPermissionLauncher.launch(prepare)
        } else {
            startTunnelNow()
        }
    }

    private fun startTunnelNow() {
        mainHandler.removeCallbacks(connectTimeoutWatchdog)
        mainHandler.postDelayed(connectTimeoutWatchdog, 10000L)

        executor.execute {
            GlorySubscriptionBridge.ensureAssetsInitialized(this)
            runOnUiThread {
                val started = GlorySubscriptionBridge.startV2Ray(this)
                if (!started) {
                    mainHandler.removeCallbacks(connectTimeoutWatchdog)
                    isConnecting = false
                    showCoreError("Failed to start Xray service")
                    updateConnectionUi()
                }
            }
        }
    }

    private fun openDiagnosticsDialog() {
        val isFa = GlorySessionPrefs.isPersian(this)
        val loadingDialog = AlertDialog.Builder(this)
            .setTitle(if (isFa) "لاگ و عیب‌یابی اتصال" else "Connection Logs & Diagnostics")
            .setMessage(if (isFa) "در حال جمع‌آوری لاگ‌ها..." else "Collecting diagnostics...")
            .create()
        loadingDialog.show()

        executor.execute {
            val report = GloryDiagnosticsLog.collectFullReport(this)
            runOnUiThread {
                loadingDialog.dismiss()
                val logView = TextView(this).apply {
                    text = report
                    setTextColor(textPrimary)
                    setBackgroundColor(bgObsidian)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                    setTextIsSelectable(true)
                }
                val scroll = ScrollView(this).apply {
                    addView(logView)
                }
                AlertDialog.Builder(this)
                    .setTitle(if (isFa) "لاگ زنده اتصال (Xray / TUN)" else "Live Connection Logs (Xray / TUN)")
                    .setView(scroll)
                    .setPositiveButton(if (isFa) "کپی لاگ" else "Copy Logs") { _, _ ->
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("GloryVPN Logs", report))
                        Toast.makeText(
                            this,
                            if (isFa) "لاگ کامل کپی شد" else "Logs copied to clipboard",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNeutralButton(if (isFa) "لاگ کامل Xray / تنظیمات" else "Xray Logcat / Core Settings") { _, _ ->
                        showAdvancedCoreToolsDialog()
                    }
                    .setNegativeButton(if (isFa) "بستن" else "Close", null)
                    .show()
            }
        }
    }

    private fun showAdvancedCoreToolsDialog() {
        val isFa = GlorySessionPrefs.isPersian(this)
        val items = arrayOf(
            if (isFa) "مشاهده Logcat زنده هسته v2rayNG" else "Open v2rayNG Live Logcat",
            if (isFa) "تنظیمات هسته (مسیریابی / DNS / TUN)" else "Core Settings (Routing / DNS / TUN)",
            if (isFa) "پاک کردن حافظه لاگ" else "Clear App Event Logs"
        )
        AlertDialog.Builder(this)
            .setTitle(if (isFa) "ابزارهای هسته v2rayNG" else "v2rayNG Core Tools")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(this, LogcatActivity::class.java))
                    1 -> startActivity(Intent(this, SettingsActivity::class.java))
                    2 -> {
                        GloryDiagnosticsLog.clear()
                        Toast.makeText(this, if (isFa) "لاگ پاک شد" else "Cleared", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun refreshFromCloudflare() {
        val sub = GlorySessionPrefs.load(this) ?: return
        val isFa = GlorySessionPrefs.isPersian(this)
        refreshBtn.isEnabled = false
        val parts = GloryPanelParts(sub.panelOrigin, sub.token, sub.subUrl)

        executor.execute {
            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runOnUiThread {
                        refreshBtn.isEnabled = true
                        reloadFromV2rayStore()
                        applyTexts(res.info)
                        Toast.makeText(
                            this,
                            if (isFa) "اشتراک و سرورها بروزرسانی شد" else "Subscription synced",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                is GloryCheckResult.Rejected -> {
                    GlorySubscriptionBridge.clearAllGloryData(this)
                    runOnUiThread {
                        refreshBtn.isEnabled = true
                        returnToLogin(res.reason)
                    }
                }

                is GloryCheckResult.NetworkError -> {
                    runOnUiThread {
                        refreshBtn.isEnabled = true
                        Toast.makeText(
                            this,
                            if (isFa) "خطا در اتصال به پنل کلادفلر" else "Cloudflare sync failed",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun testAllPings() {
        if (servers.isEmpty()) return
        pingBtn.isEnabled = false
        val snapshot = servers.toList()
        executor.execute {
            for (node in snapshot) {
                node.pingMs = GloryCloudflareClient.measureTcpPing(node.host, node.port)
                runOnUiThread { renderServerList() }
            }
            runOnUiThread { pingBtn.isEnabled = true }
        }
    }

    private fun confirmLogout() {
        val isFa = GlorySessionPrefs.isPersian(this)
        AlertDialog.Builder(this)
            .setTitle(if (isFa) "خروج از اشتراک" else "Sign Out")
            .setMessage(
                if (isFa) "آیا می‌خواهید از اشتراک فعلی خارج شوید؟"
                else "Disconnect and remove saved subscription?"
            )
            .setPositiveButton(if (isFa) "خروج" else "Sign Out") { _, _ ->
                GlorySubscriptionBridge.clearAllGloryData(this)
                returnToLogin(null)
            }
            .setNegativeButton(if (isFa) "انصراف" else "Cancel", null)
            .show()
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

    private fun smallActionBtn(color: Int, bg: Int, stroke: Int, onClick: () -> Unit): Button {
        return Button(this).apply {
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            isAllCaps = false
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedDrawable(bg, stroke, dp(12))
            setOnClickListener { onClick() }
        }
    }

    private fun statTile(accent: Int): TextView {
        return TextView(this).apply {
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = roundedDrawable(tileSurface, borderColor, dp(14))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
    }

    private fun roundedDrawable(fillColor: Int, strokeColor: Int, radiusPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
            cornerRadius = radiusPx.toFloat()
        }
    }

    private fun circleDrawable(fillColor: Int, strokeColor: Int, strokeWidthPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(strokeWidthPx, strokeColor)
        }
    }

    private fun vSpacer(h: Int): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, h) }
    private fun hSpacer(w: Int): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(w, 1) }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
