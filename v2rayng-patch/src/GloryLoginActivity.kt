package com.v2ray.ang.glory

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import java.util.concurrent.Executors

/**
 * Minimal Jetpack Compose Material 3 Subscriber Login Gate for Glory VPN (2dust/v2rayNG build).
 * Displays only the brand emblem, stylized "Glory VPN" title, QR Scan + Paste + link input,
 * and app version footer.
 */
class GloryLoginActivity : ComponentActivity() {

    private val executor = Executors.newSingleThreadExecutor()

    private var isPersian by mutableStateOf(true)
    private var isDark by mutableStateOf(true)
    private var urlInput by mutableStateOf("")
    private var isVerifying by mutableStateOf(false)
    private var errorText by mutableStateOf<String?>(null)

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchNativeQrScanner()
        } else {
            errorText = if (isPersian) {
                "مجوز دوربین داده نشد. می‌توانید تصویر QR را از گالری انتخاب کنید."
            } else {
                "Camera permission denied. You can still pick a QR image from gallery."
            }
        }
    }

    private val qrScanLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val scanned = data?.getStringExtra("SCAN_RESULT")
                ?: data?.getStringExtra("scan_result")
                ?: data?.getStringExtra("result")
                ?: data?.dataString
            if (!scanned.isNullOrBlank()) {
                handleQrDecoded(scanned.trim())
            }
        }
    }

    private val galleryQrLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            decodeQrFromGalleryUri(uri)
        }
    }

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
                    onScanQrCamera = { requestQrCameraScan() },
                    onPickQrGallery = { openGalleryForQr() },
                    onSubmit = { verifyFromInput() }
                )
            }
        }
    }

    private fun requestQrCameraScan() {
        if (isVerifying) return
        errorText = null
        val scannerIntent = resolveNativeScannerIntent()
        if (scannerIntent == null) {
            openGalleryForQr()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchNativeQrScanner()
        } else {
            try {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } catch (_: Throwable) {
                openGalleryForQr()
            }
        }
    }

    private fun resolveNativeScannerIntent(): Intent? {
        val candidates = listOf(
            "com.v2ray.ang.ui.mobile.ScannerActivity",
            "com.v2ray.ang.ui.ScannerActivity",
            "com.v2ray.ang.ui.ScScannerActivity"
        )
        for (cls in candidates) {
            val intent = Intent().setComponent(ComponentName(packageName, cls))
            if (packageManager.resolveActivity(intent, 0) != null) {
                return intent
            }
        }
        return null
    }

    private fun launchNativeQrScanner() {
        val intent = resolveNativeScannerIntent()
        if (intent == null) {
            openGalleryForQr()
            return
        }
        try {
            qrScanLauncher.launch(intent)
        } catch (_: Throwable) {
            openGalleryForQr()
        }
    }

    private fun openGalleryForQr() {
        if (isVerifying) return
        errorText = null
        try {
            galleryQrLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: Throwable) {
            errorText = if (isPersian) "امکان باز کردن گالری وجود ندارد." else "Unable to open photo picker."
        }
    }

    private fun decodeQrFromGalleryUri(uri: Uri) {
        runBg {
            val decoded = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                var sampleSize = 1
                while (maxDim / sampleSize > 1200) sampleSize *= 2

                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                if (bmp == null) {
                    null
                } else {
                    try {
                        val w = bmp.width
                        val h = bmp.height
                        val pixels = IntArray(w * h)
                        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                        val source = RGBLuminanceSource(w, h, pixels)
                        val binary = BinaryBitmap(HybridBinarizer(source))
                        MultiFormatReader().decode(binary).text?.trim()
                    } finally {
                        bmp.recycle()
                    }
                }
            } catch (_: Throwable) {
                null
            }

            runUi {
                if (!decoded.isNullOrBlank()) {
                    handleQrDecoded(decoded)
                } else {
                    errorText = if (isPersian) {
                        "کد QR معتبری در این تصویر پیدا نشد."
                    } else {
                        "No valid QR code found in this image."
                    }
                }
            }
        }
    }

    private fun handleQrDecoded(rawQr: String) {
        val cleaned = rawQr.trim()
        urlInput = cleaned
        errorText = null
        if (GloryCloudflareClient.parsePanelLink(cleaned) != null) {
            verifyFromInput()
        } else {
            errorText = if (isPersian) {
                "کد QR اسکن‌شده لینک معتبر پنل نیست."
            } else {
                "Scanned QR code is not a valid panel subscription link."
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
    onScanQrCamera: () -> Unit,
    onPickQrGallery: () -> Unit,
    onSubmit: () -> Unit
) {
    val palette = LocalGloryPalette.current
    val clipboard = LocalClipboardManager.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Subtle atmospheric banner fade
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.glory_banner),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (palette.isDark) 0.36f else 0.12f),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                palette.background.copy(alpha = 0.20f),
                                palette.background.copy(alpha = 0.82f),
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
            // Minimal top utility bar (Theme + Language only)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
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

            Spacer(modifier = Modifier.height(40.dp))

            // Brand emblem
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .border(
                        width = 1.8.dp,
                        brush = Brush.linearGradient(listOf(palette.accent, palette.emerald)),
                        shape = RoundedCornerShape(30.dp)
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

            // Stylized "Glory VPN" wordmark only
            Text(
                text = "Glory VPN",
                style = TextStyle(
                    fontFamily = GlorySpaceGroteskFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 32.sp,
                    letterSpacing = 0.8.sp,
                    brush = Brush.linearGradient(
                        colors = listOf(palette.textPrimary, palette.accent)
                    )
                )
            )

            Spacer(modifier = Modifier.height(34.dp))

            // Minimal Subscription Entry Card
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
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Quick Actions Row: Scan QR + Gallery QR + Paste
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onScanQrCamera,
                            enabled = !isVerifying,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.accentContainer.copy(alpha = 0.45f),
                                contentColor = palette.accent
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp)
                        ) {
                            Icon(imageVector = GloryIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isPersian) "اسکن QR" else "Scan QR",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.elevated,
                            border = BorderStroke(1.dp, palette.border)
                        ) {
                            IconButton(
                                onClick = onPickQrGallery,
                                enabled = !isVerifying
                            ) {
                                Icon(
                                    imageVector = GloryIcons.Gallery,
                                    contentDescription = if (isPersian) "QR از گالری" else "QR from gallery",
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val text = clipboard.getText()?.text?.trim().orEmpty()
                                if (text.isNotEmpty()) onUrlChanged(text)
                            },
                            enabled = !isVerifying,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.elevated,
                                contentColor = palette.textPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Icon(imageVector = GloryIcons.Copy, contentDescription = null, tint = palette.accent, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isPersian) "جای‌گذاری" else "Paste",
                                style = MaterialTheme.typography.labelLarge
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
                                    text = "https://.../sub/...",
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
                                text = if (isPersian) "در حال ورود..." else "Signing in...",
                                style = MaterialTheme.typography.labelLarge
                            )
                        } else {
                            Icon(imageVector = GloryIcons.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isPersian) "ورود" else "Sign In",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))
            Spacer(modifier = Modifier.height(28.dp))

            // App Version Footer ONLY
            Text(
                text = versionText,
                fontFamily = GloryMonoFont,
                fontSize = 12.sp,
                color = palette.textSubtle
            )

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}
