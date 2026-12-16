package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.AppThemeMode
import com.example.ui.strings.LocalGloryStrings
import com.example.ui.strings.stringsFor

@Immutable
data class GloryColors(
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

val DarkGloryColors = GloryColors(
    isDark = true,
    background = ObsidianVoid,
    surface = DeepSlate,
    card = SurfaceCard,
    elevated = SurfaceElevated,
    border = BorderHairline,
    accent = ElectricCyan,
    accentContainer = CyanContainer,
    emerald = EmeraldGlow,
    emeraldContainer = EmeraldContainer,
    amber = AmberAlert,
    amberContainer = AmberContainer,
    crimson = CrimsonError,
    crimsonContainer = CrimsonContainer,
    textPrimary = SnowText,
    textMuted = MutedSlateText,
    textSubtle = SubtleSlateText,
    onAccent = ObsidianVoid
)

val LightGloryColors = GloryColors(
    isDark = false,
    background = LightCanvas,
    surface = LightSurface,
    card = LightCard,
    elevated = LightElevated,
    border = LightBorder,
    accent = LightCyan,
    accentContainer = LightCyanContainer,
    emerald = LightEmerald,
    emeraldContainer = LightEmeraldContainer,
    amber = LightAmber,
    amberContainer = LightAmberContainer,
    crimson = LightCrimson,
    crimsonContainer = LightCrimsonContainer,
    textPrimary = InkText,
    textMuted = InkMuted,
    textSubtle = InkSubtle,
    onAccent = Color.White
)

val LocalGloryColors = staticCompositionLocalOf { DarkGloryColors }

private val GloryDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianVoid,
    primaryContainer = CyanContainer,
    onPrimaryContainer = ElectricCyan,
    secondary = ElectricCyanDim,
    onSecondary = SnowText,
    secondaryContainer = SurfaceElevated,
    onSecondaryContainer = SnowText,
    tertiary = EmeraldGlow,
    onTertiary = ObsidianVoid,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldGlow,
    background = ObsidianVoid,
    onBackground = SnowText,
    surface = DeepSlate,
    onSurface = SnowText,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = MutedSlateText,
    surfaceContainerLowest = ObsidianVoid,
    surfaceContainerLow = DeepSlate,
    surfaceContainer = SurfaceCard,
    surfaceContainerHigh = SurfaceElevated,
    outline = BorderHairline,
    outlineVariant = BorderHairline,
    error = CrimsonError,
    onError = SnowText,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonError
)

private val GloryLightColorScheme = lightColorScheme(
    primary = LightCyan,
    onPrimary = Color.White,
    primaryContainer = LightCyanContainer,
    onPrimaryContainer = LightCyan,
    secondary = ElectricCyanDim,
    onSecondary = Color.White,
    secondaryContainer = LightElevated,
    onSecondaryContainer = InkText,
    tertiary = LightEmerald,
    onTertiary = Color.White,
    tertiaryContainer = LightEmeraldContainer,
    onTertiaryContainer = LightEmerald,
    background = LightCanvas,
    onBackground = InkText,
    surface = LightSurface,
    onSurface = InkText,
    surfaceVariant = LightCard,
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = LightCanvas,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightCard,
    surfaceContainerHigh = LightElevated,
    outline = LightBorder,
    outlineVariant = LightBorder,
    error = LightCrimson,
    onError = Color.White,
    errorContainer = LightCrimsonContainer,
    onErrorContainer = LightCrimson
)

private val GloryShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun GloryVpnTheme(
    language: AppLanguage,
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val isPersian = language == AppLanguage.FA
    val isDark = themeMode == AppThemeMode.DARK
    val layoutDirection = if (isPersian) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = stringsFor(language)
    val palette = if (isDark) DarkGloryColors else LightGloryColors

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalGloryStrings provides strings,
        LocalGloryColors provides palette
    ) {
        MaterialTheme(
            colorScheme = if (isDark) GloryDarkColorScheme else GloryLightColorScheme,
            typography = gloryTypography(isPersian),
            shapes = GloryShapes,
            content = content
        )
    }
}
