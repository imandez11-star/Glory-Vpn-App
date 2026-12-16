package com.v2ray.ang.glory

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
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
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Minimalist Glory VPN Dashboard wrapping 2dust/v2rayNG's native Xray + libhev-socks5-tunnel.so engine.
 * Shows the central Connect button, Subscription Status Card, and selectable Server List with TCP Ping.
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
    private val textPrimary = Color.parseColor("#F8FAFC")
    private val textMuted = Color.parseColor("#94A3B8")

    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var rootScroll: ScrollView
    private lateinit var brandTitleTv: TextView
    private lateinit var langBtn: Button
    private lateinit var refreshBtn: Button
    private lateinit var logoutBtn: Button
    private lateinit var powerBtn: Button
    private lateinit var statusTv: TextView
    private lateinit var activeServerTv: TextView
    private lateinit var userTitleTv: TextView
    private lateinit var daysValueTv: TextView
    private lateinit var quotaValueTv: TextView
    private lateinit var serversHeaderTv: TextView
    private lateinit var pingBtn: Button
    private lateinit var serverListContainer: LinearLayout

    private var servers: MutableList<GloryV2rayNode> = mutableListOf()
    private var isConnected = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startTunnelNow()
        } else {
            val isFa = GlorySessionPrefs.isPersian(this)
            Toast.makeText(
                this,
                if (isFa) "مجوز VPN تایید نشد" else "VPN permission denied",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private val statusPoller = object : Runnable {
        override fun run() {
            val running = GlorySubscriptionBridge.isV2RayRunning()
            if (running != isConnected) {
                isConnected = running
                updateConnectionUi()
            }
            mainHandler.postDelayed(this, 1200L)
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

        buildUi()
        reloadFromV2rayStore()
        applyTexts(sub)
        mainHandler.post(statusPoller)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(statusPoller)
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun buildUi() {
        rootScroll = ScrollView(this).apply {
            setBackgroundColor(bgObsidian)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        langBtn = smallActionBtn(textPrimary, cardSurface, borderColor) {
            GlorySessionPrefs.toggleLanguage(this)
            GlorySessionPrefs.load(this)?.let { applyTexts(it) }
            renderServerList()
        }
        refreshBtn = smallActionBtn(cyanAccent, cardSurface, borderColor) {
            refreshFromCloudflare()
        }
        logoutBtn = smallActionBtn(crimsonAccent, cardSurface, borderColor) {
            confirmLogout()
        }

        topBar.addView(brandTitleTv)
        topBar.addView(langBtn)
        topBar.addView(hSpacer(dp(6)))
        topBar.addView(refreshBtn)
        topBar.addView(hSpacer(dp(6)))
        topBar.addView(logoutBtn)
        root.addView(topBar)
        root.addView(vSpacer(dp(26)))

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
        orbContainer.addView(vSpacer(dp(6)))

        activeServerTv = TextView(this).apply {
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = roundedDrawable(cardSurface, borderColor, dp(50))
        }
        orbContainer.addView(activeServerTv)
        root.addView(orbContainer)
        root.addView(vSpacer(dp(24)))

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
        root.addView(vSpacer(dp(22)))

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
        langBtn.text = if (isFa) "EN" else "فارسی"
        refreshBtn.text = if (isFa) "بروزرسانی" else "Sync"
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
        val accent = if (isConnected) emeraldAccent else cyanAccent
        powerBtn.setTextColor(accent)
        powerBtn.background = circleDrawable(
            if (isConnected) Color.parseColor("#093026") else Color.parseColor("#0B1220"),
            accent,
            dp(3)
        )
        statusTv.setTextColor(if (isConnected) emeraldAccent else textPrimary)
        statusTv.text = if (isConnected) {
            if (isFa) "متصل و ایمن" else "Connected & Protected"
        } else {
            if (isFa) "آماده اتصال" else "Ready to Connect"
        }

        val selectedGuid = GlorySubscriptionBridge.getSelectedServerGuid()
        val selected = servers.firstOrNull { it.guid == selectedGuid } ?: servers.firstOrNull()
        activeServerTv.text = selected?.remark ?: if (isFa) "سروری انتخاب نشده" else "No server selected"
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
                text = if (isFa) "سروری یافت نشد. روی بروزرسانی بزنید." else "No servers found. Tap Sync."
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
                minimumHeight = dp(58)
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
                    updateConnectionUi()
                    if (isConnected) {
                        GlorySubscriptionBridge.stopV2Ray(this@GloryDashboardActivity)
                        mainHandler.postDelayed({ startTunnelNow() }, 350L)
                    }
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

            val protoTv = TextView(this).apply {
                text = "${node.protocol} • ${node.port}"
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
        if (isConnected) {
            GlorySubscriptionBridge.stopV2Ray(this)
            isConnected = false
            updateConnectionUi()
            return
        }

        if (servers.isEmpty()) {
            val isFa = GlorySessionPrefs.isPersian(this)
            Toast.makeText(
                this,
                if (isFa) "ابتدا لیست سرورها را بروزرسانی کنید" else "Sync servers first",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (GlorySubscriptionBridge.getSelectedServerGuid().isNullOrBlank()) {
            GlorySubscriptionBridge.selectServer(servers.first().guid)
        }

        val prepare = VpnService.prepare(this)
        if (prepare != null) {
            vpnPermissionLauncher.launch(prepare)
        } else {
            startTunnelNow()
        }
    }

    private fun startTunnelNow() {
        val started = GlorySubscriptionBridge.startV2Ray(this)
        if (started) {
            isConnected = true
            updateConnectionUi()
        }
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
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
