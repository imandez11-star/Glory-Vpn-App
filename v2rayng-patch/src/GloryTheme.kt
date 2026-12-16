package com.v2ray.ang.glory

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.v2ray.ang.R

val GloryVazirmatnFont = FontFamily(
    Font(R.font.glory_vazirmatn, FontWeight.Normal),
    Font(R.font.glory_vazirmatn, FontWeight.Medium),
    Font(R.font.glory_vazirmatn, FontWeight.SemiBold),
    Font(R.font.glory_vazirmatn, FontWeight.Bold)
)

val GlorySpaceGroteskFont = FontFamily(
    Font(R.font.glory_space_grotesk, FontWeight.Normal),
    Font(R.font.glory_space_grotesk, FontWeight.Medium),
    Font(R.font.glory_space_grotesk, FontWeight.Bold)
)

val GloryMonoFont = FontFamily(
    Font(R.font.glory_jetbrains_mono, FontWeight.Normal),
    Font(R.font.glory_jetbrains_mono, FontWeight.Medium),
    Font(R.font.glory_jetbrains_mono, FontWeight.Bold)
)

@Immutable
data class GloryPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val card: Color,
    val elevated: Color,
    val border: Color,
    val accent: Color,
    val accentContainer: Color,
    val emerald: Color,
    val emeraldContainer: Color,
    val amber: Color,
    val amberContainer: Color,
    val crimson: Color,
    val crimsonContainer: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val textSubtle: Color,
    val onAccent: Color
)

val GloryDarkPalette = GloryPalette(
    isDark = true,
    background = Color(0xFF060A13),
    surface = Color(0xFF0B1220),
    card = Color(0xFF10192B),
    elevated = Color(0xFF162238),
    border = Color(0xFF1E2D45),
    accent = Color(0xFF38BDF8),
    accentContainer = Color(0xFF0C2B42),
    emerald = Color(0xFF10B981),
    emeraldContainer = Color(0xFF093026),
    amber = Color(0xFFF59E0B),
    amberContainer = Color(0xFF36260A),
    crimson = Color(0xFFF43F5E),
    crimsonContainer = Color(0xFF38101C),
    textPrimary = Color(0xFFF8FAFC),
    textMuted = Color(0xFF94A3B8),
    textSubtle = Color(0xFF64748B),
    onAccent = Color(0xFF060A13)
)

val GloryLightPalette = GloryPalette(
    isDark = false,
    background = Color(0xFFF4F7FB),
    surface = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    elevated = Color(0xFFEAF0F8),
    border = Color(0xFFD6E0EE),
    accent = Color(0xFF0284C7),
    accentContainer = Color(0xFFE0F2FE),
    emerald = Color(0xFF059669),
    emeraldContainer = Color(0xFFD1FAE5),
    amber = Color(0xFFD97706),
    amberContainer = Color(0xFFFEF3C7),
    crimson = Color(0xFFE11D48),
    crimsonContainer = Color(0xFFFFE4E6),
    textPrimary = Color(0xFF0F172A),
    textMuted = Color(0xFF475569),
    textSubtle = Color(0xFF64748B),
    onAccent = Color(0xFFFFFFFF)
)

val LocalGloryPalette = staticCompositionLocalOf { GloryDarkPalette }

private fun buildTypography(isPersian: Boolean): Typography {
    val body = if (isPersian) GloryVazirmatnFont else GlorySpaceGroteskFont
    return Typography(
        headlineMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 32.sp),
        titleLarge = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 28.sp),
        titleMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = TextStyle(fontFamily = body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        bodyMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = body, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 18.sp),
        labelLarge = TextStyle(fontFamily = body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
        labelSmall = TextStyle(fontFamily = body, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
    )
}

@Composable
fun GloryAppTheme(
    isPersian: Boolean,
    isDark: Boolean,
    content: @Composable () -> Unit
) {
    val palette = if (isDark) GloryDarkPalette else GloryLightPalette
    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentContainer,
            onPrimaryContainer = palette.accent,
            secondary = palette.emerald,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.card,
            onSurfaceVariant = palette.textMuted,
            outline = palette.border,
            error = palette.crimson
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentContainer,
            onPrimaryContainer = palette.accent,
            secondary = palette.emerald,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.card,
            onSurfaceVariant = palette.textMuted,
            outline = palette.border,
            error = palette.crimson
        )
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isPersian) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalGloryPalette provides palette
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = buildTypography(isPersian),
            shapes = Shapes(
                small = RoundedCornerShape(12.dp),
                medium = RoundedCornerShape(16.dp),
                large = RoundedCornerShape(22.dp)
            ),
            content = content
        )
    }
}
