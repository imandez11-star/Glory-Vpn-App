package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.ui.strings.LocalGloryStrings
import com.example.ui.strings.stringsFor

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
    content: @Composable () -> Unit
) {
    val isPersian = language == AppLanguage.FA
    val layoutDirection = if (isPersian) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = stringsFor(language)

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalGloryStrings provides strings
    ) {
        MaterialTheme(
            colorScheme = GloryDarkColorScheme,
            typography = gloryTypography(isPersian),
            shapes = GloryShapes,
            content = content
        )
    }
}
