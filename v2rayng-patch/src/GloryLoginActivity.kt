package com.v2ray.ang.glory

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import java.util.concurrent.Executors

/**
 * Mandatory Jetpack Compose Material 3 Subscriber Login Gate for Glory VPN (2dust/v2rayNG build).
 * Supports Dark & Light themes, Persian RTL / English LTR, pre-extracts geo assets early,
 * and validates live against the Cloudflare Worker panel (/api/app/check/{token}).
 */
class GloryLoginActivity : ComponentActivity() {

    private val executor = Executors.newSingleThreadExecutor()

    private var isPersian by mutableStateOf(true)
    private var isDark by mutableStateOf(true)
    private var urlInput by mutableStateOf("")
    private var isVerifying by mutableStateOf(false)
    private var errorText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isPersian = GlorySessionPrefs.isPersian(this)
        isDark = GlorySessionPrefs.isDarkMode(this)
        applySystemBars(isDark)

        // Pre-extract geoip.dat / geosite.dat early in background
        runBg { GlorySubscriptionBridge.ensureAssetsInitialized(this) }

        val reasonFromRedirect = intent.getStringExtra(EXTRA_LOGOUT_REASON)
        if (!reasonFromRedirect.isNullOrBlank()) {
            GloryDiagnosticsLog.log("AUTH", "Redirected to login: $reasonFromRedirect", GloryLogLevel.WARN)
            errorText = reasonFromRedirect
        } else {
            val saved = GlorySessionPrefs.load(this)
            if (saved != null) {
                urlInput = saved.subUrl
                validateExistingSession(saved)
            }
        }

        setContent {
            LaunchedEffect(isDark) { applySystemBars(isDark) }
            GloryAppTheme(isPersian = isPersian, isDark = isDark) {
                GloryLoginScreen(
                    isPersian = isPersian,
                    urlInput = urlInput,
                    isVerifying = isVerifying,
                    errorText = errorText,
                    versionText = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    onUrlChanged = {
                        urlInput = it
                        errorText = null
                    },
                    onToggleLanguage = {
                        isPersian = GlorySessionPrefs.toggleLanguage(this)
                    },
                    onToggleTheme = {
                        isDark = GlorySessionPrefs.toggleDarkMode(this)
                    },
                    onSubmit = { verifyFromInput() }
                )
            }
        }
    }

    private fun runBg(task: () -> Unit) {
        if (executor.isShutdown) return
        try {
            executor.execute {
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

    private fun validateExistingSession(saved: GlorySubInfo) {
        isVerifying = true
        val parts = GloryPanelParts(saved.panelOrigin, saved.token, saved.subUrl)
        runBg {
            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GloryDiagnosticsLog.log("AUTH", "Session verified OK for ${res.info.username}", GloryLogLevel.SUCCESS)
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runUi {
                        isVerifying = false
                        openDashboard()
                    }
                }
                is GloryCheckResult.Rejected -> {
                    GloryDiagnosticsLog.log("AUTH", "Session rejected: ${res.reason}", GloryLogLevel.ERROR)
                    GlorySubscriptionBridge.clearAllGloryData(this)
                    runUi {
                        isVerifying = false
                        errorText = res.reason
                    }
                }
                is GloryCheckResult.NetworkError -> {
                    GloryDiagnosticsLog.log("AUTH", "Session check network error: ${res.detail}", GloryLogLevel.WARN)
                    val expiredLocally = saved.expireAt > 0L && System.currentTimeMillis() > saved.expireAt
                    runUi {
                        isVerifying = false
                        if (expiredLocally) {
                            GlorySubscriptionBridge.clearAllGloryData(this)
                            errorText = if (isPersian) "مهلت زمانی اشتراک شما به پایان رسیده است." else "Your subscription has expired."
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
        val raw = urlInput.trim()
        if (raw.isEmpty()) {
            errorText = if (isPersian) "لطفاً لینک اختصاصی اشتراک خود را وارد کنید." else "Please enter your subscription link."
            return
        }
        val parts = GloryCloudflareClient.parsePanelLink(raw)
        if (parts == null) {
            errorText = if (isPersian) {
                "فقط لینک اختصاصی پنل کلادفلر (با https:// و مسیر /sub/ یا /info/) معتبر است."
            } else {
                "Only a valid HTTPS Glory VPN panel link (/sub/ or /info/) is accepted."
            }
            return
        }

        errorText = null
        isVerifying = true
        runBg {
            when (val res = GloryCloudflareClient.verifySubscription(parts)) {
                is GloryCheckResult.Ok -> {
                    GloryDiagnosticsLog.log("AUTH", "Login verified OK for ${res.info.username}", GloryLogLevel.SUCCESS)
                    GlorySessionPrefs.save(this, res.info)
                    GlorySubscriptionBridge.importAndSyncSubscription(this, res.info)
                    runUi {
                        isVerifying = false
                        openDashboard()
                    }
                }
                is GloryCheckResult.Rejected -> {
                    GloryDiagnosticsLog.log("AUTH", "Login rejected: ${res.reason}", GloryLogLevel.ERROR)
                    runUi {
                        isVerifying = false
                        errorText = res.reason
                    }
                }
                is GloryCheckResult.NetworkError -> {
                    GloryDiagnosticsLog.log("AUTH", "Login network error: ${res.detail}", GloryLogLevel.ERROR)
                    runUi {
                        isVerifying = false
                        errorText = if (isPersian) {
                            "خطا در ارتباط با سرور کلادفلر (${res.detail})"
                        } else {
                            "Cannot reach Cloudflare panel (${res.detail})"
                        }
                    }
                }
            }
        }
    }

    private fun openDashboard() {
        startActivity(Intent(this, GloryDashboardActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_LOGOUT_REASON = "glory_logout_reason"
    }
}

@Composable
private fun GloryLoginScreen(
    isPersian: Boolean,
    urlInput: String,
    isVerifying: Boolean,
    errorText: String?,
    versionText: String,
    onUrlChanged: (String) -> Unit,
    onToggleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onSubmit: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val clipboard = LocalClipboardManager.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Atmospheric banner fade
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.glory_banner),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (palette.isDark) 0.40f else 0.14f),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                palette.background.copy(alpha = 0.25f),
                                palette.background.copy(alpha = 0.80f),
                                palette.background
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(palette.accent)
                    )
                    Text(
                        text = "GLORY VPN",
                        fontFamily = GlorySpaceGroteskFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 1.6.sp,
                        color = palette.textPrimary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.card.copy(alpha = 0.88f),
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

                    OutlinedButton(
                        onClick = onToggleLanguage,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.border),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.card.copy(alpha = 0.88f),
                            contentColor = palette.textPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = GloryIcons.Globe,
                            contentDescription = "Language",
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = if (isPersian) "EN" else "فارسی", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            // Brand emblem
            Box(
                modifier = Modifier
                    .size(90.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(listOf(palette.accent, palette.emerald)),
                        shape = RoundedCornerShape(26.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.glory_icon_art),
                    contentDescription = "Glory VPN",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Surface(
                shape = RoundedCornerShape(50),
                color = palette.accentContainer,
                border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.35f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = GloryIcons.Shield,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (isPersian) "ورود اختصاصی مشترکین" else "SUBSCRIBER ACCESS",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (isPersian) "اتصال امن و پرسرعت" else "Fast & Private Tunnel",
                style = MaterialTheme.typography.headlineMedium,
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (isPersian) {
                    "برای ورود به برنامه، لینک اختصاصی اشتراک دریافت‌شده از پنل Glory VPN را وارد کنید."
                } else {
                    "Enter your dedicated subscription link from your Glory VPN Cloudflare panel."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp)
            )

            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                shape = RoundedCornerShape(24.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border),
                shadowElevation = if (palette.isDark) 0.dp else 4.dp
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isPersian) "لینک اختصاصی اشتراک" else "Subscription Link",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary
                        )

                        OutlinedButton(
                            onClick = {
                                val text = clipboard.getText()?.text?.trim().orEmpty()
                                if (text.isNotEmpty()) onUrlChanged(text)
                            },
                            enabled = !isVerifying,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.elevated,
                                contentColor = palette.accent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(imageVector = GloryIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isPersian) "جای‌گذاری" else "Paste",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = onUrlChanged,
                            enabled = !isVerifying,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = GloryMonoFont,
                                color = palette.textPrimary
                            ),
                            placeholder = {
                                Text(
                                    text = "https://sub.spotacc.ir/sub/...",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = GloryMonoFont),
                                    color = palette.textSubtle,
                                    maxLines = 1
                                )
                            },
                            leadingIcon = {
                                Icon(imageVector = GloryIcons.Link, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                            },
                            trailingIcon = {
                                if (urlInput.isNotEmpty() && !isVerifying) {
                                    IconButton(onClick = { onUrlChanged("") }) {
                                        Icon(imageVector = GloryIcons.Close, contentDescription = "Clear", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = palette.background,
                                unfocusedContainerColor = palette.background,
                                focusedBorderColor = palette.accent,
                                unfocusedBorderColor = palette.border,
                                cursorColor = palette.accent,
                                errorBorderColor = palette.crimson
                            ),
                            isError = errorText != null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { if (!isVerifying) onSubmit() })
                        )
                    }

                    Text(
                        text = if (isPersian) {
                            "فقط لینک‌های اختصاصی پنل (/sub/ یا /info/) پذیرفته می‌شوند"
                        } else {
                            "Only dedicated panel links (/sub/ or /info/) are accepted"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )

                    AnimatedVisibility(visible = !errorText.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = palette.crimsonContainer,
                            border = BorderStroke(1.dp, palette.crimson.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "⚠️ ${errorText.orEmpty()}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }

                    Button(
                        onClick = onSubmit,
                        enabled = !isVerifying,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.onAccent,
                            disabledContainerColor = palette.accent.copy(alpha = 0.45f),
                            disabledContentColor = palette.onAccent
                        )
                    ) {
                        if (isVerifying) {
                            CircularProgressIndicator(
                                color = palette.onAccent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (isPersian) "در حال بررسی اشتراک..." else "Verifying subscription...",
                                style = MaterialTheme.typography.labelLarge
                            )
                        } else {
                            Icon(imageVector = GloryIcons.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isPersian) "تایید اشتراک و ورود" else "Verify & Enter",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = if (isPersian) {
                    "اعتبار، تاریخ انقضا و حجم اشتراک به‌صورت آنلاین از سرور کلادفلر بررسی می‌شود."
                } else {
                    "Status, expiration, and quota are verified live against your Cloudflare panel."
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSubtle,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = if (isPersian) "نسخه برنامه: $versionText" else "App Version: $versionText",
                fontFamily = GloryMonoFont,
                fontSize = 11.sp,
                color = palette.textSubtle
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
