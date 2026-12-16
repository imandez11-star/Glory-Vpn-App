package com.v2ray.ang.glory

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/**
 * Mandatory Dark-Mode Login Gate for Glory VPN (2dust/v2rayNG build).
 * Users cannot access the dashboard or VPN controls until their dedicated Cloudflare panel
 * subscription link passes /api/app/check/{token} validation.
 */
class GloryLoginActivity : AppCompatActivity() {

    private val bgObsidian = Color.parseColor("#060A13")
    private val cardSurface = Color.parseColor("#10192B")
    private val inputBg = Color.parseColor("#080E1A")
    private val borderColor = Color.parseColor("#1E2D45")
    private val cyanAccent = Color.parseColor("#38BDF8")
    private val crimsonBg = Color.parseColor("#38101C")
    private val crimsonBorder = Color.parseColor("#F43F5E")
    private val textPrimary = Color.parseColor("#F8FAFC")
    private val textMuted = Color.parseColor("#94A3B8")

    private val executor = Executors.newSingleThreadExecutor()

    private lateinit var rootScroll: ScrollView
    private lateinit var langBtn: Button
    private lateinit var badgeTv: TextView
    private lateinit var titleTv: TextView
    private lateinit var subtitleTv: TextView
    private lateinit var labelTv: TextView
    private lateinit var pasteBtn: Button
    private lateinit var urlInput: EditText
    private lateinit var helperTv: TextView
    private lateinit var errorTv: TextView
    private lateinit var submitBtn: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var footerTv: TextView

    private var isVerifying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bgObsidian
        window.navigationBarColor = bgObsidian

        buildDarkUi()
        applyLocalizedTexts()

        // Pre-extract geoip.dat / geosite.dat from APK assets early so Xray is ready immediately
        executor.execute { GlorySubscriptionBridge.ensureAssetsInitialized(this) }

        val reasonFromRedirect = intent.getStringExtra(EXTRA_LOGOUT_REASON)
        if (!reasonFromRedirect.isNullOrBlank()) {
            GloryDiagnosticsLog.log("AUTH", "Redirected to login: $reasonFromRedirect")
            showError(reasonFromRedirect)
        } else {
            val saved = GlorySessionPrefs.load(this)
            if (saved != null) {
                urlInput.setText(saved.subUrl)
                validateExistingSession(saved)
            }
        }
    }

    private fun buildDarkUi() {
        rootScroll = ScrollView(this).apply {
            setBackgroundColor(bgObsidian)
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), dp(32))
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val brandTv = TextView(this).apply {
            text = "⚡ GLORY VPN"
            setTextColor(cyanAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        langBtn = Button(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isAllCaps = false
            background = roundedDrawable(cardSurface, borderColor, dp(12))
            minimumHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                GlorySessionPrefs.toggleLanguage(this@GloryLoginActivity)
                applyLocalizedTexts()
            }
        }
        topBar.addView(brandTv)
        topBar.addView(langBtn)
        container.addView(topBar)

        container.addView(spacer(dp(34)))

        badgeTv = TextView(this).apply {
            setTextColor(cyanAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(7), dp(16), dp(7))
            background = roundedDrawable(Color.parseColor("#0C2B42"), cyanAccent, dp(50))
        }
        container.addView(badgeTv)
        container.addView(spacer(dp(14)))

        titleTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        container.addView(titleTv)
        container.addView(spacer(dp(8)))

        subtitleTv = TextView(this).apply {
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
        }
        container.addView(subtitleTv)
        container.addView(spacer(dp(28)))

        // Auth Card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(22))
            background = roundedDrawable(cardSurface, borderColor, dp(22))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val labelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        labelTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        pasteBtn = Button(this).apply {
            setTextColor(cyanAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            minimumHeight = dp(48)
            background = roundedDrawable(Color.parseColor("#162238"), borderColor, dp(10))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(this@GloryLoginActivity)?.toString()?.trim()
                if (!clip.isNullOrEmpty()) {
                    urlInput.setText(clip)
                    hideError()
                }
            }
        }
        labelRow.addView(labelTv)
        labelRow.addView(pasteBtn)
        card.addView(labelRow)
        card.addView(spacer(dp(12)))

        urlInput = EditText(this).apply {
            setTextColor(textPrimary)
            setHintTextColor(Color.parseColor("#64748B"))
            hint = "https://sub.spotacc.ir/sub/..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = roundedDrawable(inputBg, borderColor, dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        card.addView(urlInput)
        card.addView(spacer(dp(8)))

        helperTv = TextView(this).apply {
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        card.addView(helperTv)
        card.addView(spacer(dp(14)))

        errorTv = TextView(this).apply {
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedDrawable(crimsonBg, crimsonBorder, dp(14))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        card.addView(errorTv)
        card.addView(spacer(dp(14)))

        progressBar = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            }
        }
        card.addView(progressBar)

        submitBtn = Button(this).apply {
            setTextColor(bgObsidian)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = roundedDrawable(cyanAccent, cyanAccent, dp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(54)
            )
            setOnClickListener { verifyFromInput() }
        }
        card.addView(submitBtn)

        container.addView(card)
        container.addView(spacer(dp(20)))

        footerTv = TextView(this).apply {
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
        }
        container.addView(footerTv)

        rootScroll.addView(container)
        setContentView(rootScroll)
    }

    private fun applyLocalizedTexts() {
        val isFa = GlorySessionPrefs.isPersian(this)
        rootScroll.layoutDirection = if (isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        langBtn.text = if (isFa) "EN" else "فارسی"
        badgeTv.text = if (isFa) "ورود اختصاصی مشترکین" else "SUBSCRIBER ACCESS"
        titleTv.text = if (isFa) "اتصال امن و پرسرعت" else "Fast & Private Tunnel"
        subtitleTv.text = if (isFa) {
            "برای ورود به برنامه، لینک اختصاصی اشتراک دریافت‌شده از پنل Glory VPN را وارد کنید."
        } else {
            "Enter your dedicated subscription link from the Glory VPN Cloudflare panel."
        }
        labelTv.text = if (isFa) "لینک اختصاصی اشتراک" else "Subscription Link"
        pasteBtn.text = if (isFa) "جای‌گذاری" else "Paste"
        helperTv.text = if (isFa) {
            "فقط لینک‌های اختصاصی پنل (/sub/ یا /info/) پذیرفته می‌شوند"
        } else {
            "Only dedicated panel links (/sub/ or /info/) are accepted"
        }
        submitBtn.text = if (isVerifying) {
            if (isFa) "در حال بررسی..." else "Verifying..."
        } else {
            if (isFa) "تایید اشتراک و ورود" else "Verify & Enter"
        }
        footerTv.text = if (isFa) {
            "اعتبار، تاریخ انقضا و حجم اشتراک به‌صورت آنلاین از کلادفلر بررسی می‌شود."
        } else {
            "Status, expiration, and quota are verified live against your Cloudflare panel."
        }
    }

    private fun validateExistingSession(saved: GlorySubInfo) {
        setLoading(true)
        val parts = GloryPanelParts(saved.panelOrigin, saved.token, saved.subUrl)
        executor.execute {
            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GloryDiagnosticsLog.log("AUTH", "Session verified OK for ${res.info.username}")
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runOnUiThread {
                        setLoading(false)
                        openDashboard()
                    }
                }
                is GloryCheckResult.Rejected -> {
                    GloryDiagnosticsLog.log("AUTH", "Session rejected: ${res.reason}")
                    GlorySubscriptionBridge.clearAllGloryData(this)
                    runOnUiThread {
                        setLoading(false)
                        showError(res.reason)
                    }
                }
                is GloryCheckResult.NetworkError -> {
                    GloryDiagnosticsLog.log("AUTH", "Session check network error: ${res.detail}")
                    val expiredLocally = saved.expireAt > 0L && System.currentTimeMillis() > saved.expireAt
                    runOnUiThread {
                        setLoading(false)
                        if (expiredLocally) {
                            GlorySubscriptionBridge.clearAllGloryData(this)
                            showError("مهلت زمانی اشتراک شما به پایان رسیده است.")
                        } else {
                            openDashboard()
                        }
                    }
                }
            }
        }
    }

    private fun verifyFromInput() {
        if (isVerifying) return
        val isFa = GlorySessionPrefs.isPersian(this)
        val raw = urlInput.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            showError(if (isFa) "لطفاً لینک اختصاصی اشتراک خود را وارد کنید." else "Please enter your subscription link.")
            return
        }

        val parts = GloryCloudflareClient.parsePanelLink(raw)
        if (parts == null) {
            showError(
                if (isFa) "فقط لینک اختصاصی پنل کلادفلر (با https:// و مسیر /sub/ یا /info/) معتبر است."
                else "Only a valid HTTPS Glory VPN panel link (/sub/ or /info/) is accepted."
            )
            return
        }

        hideError()
        setLoading(true)
        executor.execute {
            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GloryDiagnosticsLog.log("AUTH", "Login verified OK for ${res.info.username}")
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runOnUiThread {
                        setLoading(false)
                        openDashboard()
                    }
                }
                is GloryCheckResult.Rejected -> {
                    GloryDiagnosticsLog.log("AUTH", "Login rejected: ${res.reason}")
                    runOnUiThread {
                        setLoading(false)
                        showError(res.reason)
                    }
                }
                is GloryCheckResult.NetworkError -> {
                    GloryDiagnosticsLog.log("AUTH", "Login network error: ${res.detail}")
                    runOnUiThread {
                        setLoading(false)
                        val msg = if (isFa) {
                            "خطا در ارتباط با سرور کلادفلر (${res.detail})"
                        } else {
                            "Cannot reach Cloudflare panel (${res.detail})"
                        }
                        showError(msg)
                    }
                }
            }
        }
    }

    private fun openDashboard() {
        startActivity(Intent(this, GloryDashboardActivity::class.java))
        finish()
    }

    private fun setLoading(loading: Boolean) {
        isVerifying = loading
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        submitBtn.isEnabled = !loading
        urlInput.isEnabled = !loading
        pasteBtn.isEnabled = !loading
        applyLocalizedTexts()
    }

    private fun showError(message: String) {
        errorTv.text = message
        errorTv.visibility = View.VISIBLE
    }

    private fun hideError() {
        errorTv.visibility = View.GONE
    }

    private fun roundedDrawable(fillColor: Int, strokeColor: Int, radiusPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
            cornerRadius = radiusPx.toFloat()
        }
    }

    private fun spacer(heightPx: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, heightPx)
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_LOGOUT_REASON = "glory_logout_reason"
    }
}
