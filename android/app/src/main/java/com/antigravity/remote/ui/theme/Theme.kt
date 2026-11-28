package com.antigravity.remote.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Immutable
data class PlayfulPalette(
    val isDark: Boolean,
    val inkBorder: Color,
    val shadowColor: Color,
    val coral: Color,
    val coralTint: Color,
    val butter: Color,
    val butterTint: Color,
    val mint: Color,
    val mintTint: Color,
    val sky: Color,
    val skyTint: Color,
    val rose: Color,
    val roseTint: Color,
    val lavender: Color,
    val lavenderTint: Color,
    val userBubbleBg: Color,
    val userBubbleText: Color,
    val assistantBubbleBg: Color,
    val codeBlockBg: Color,
    val codeHeaderBg: Color,
    val inlineCodeBg: Color
)

private val LightPlayfulPalette = PlayfulPalette(
    isDark = false,
    inkBorder = InkBorderLight,
    shadowColor = InkBorderLight,
    coral = PlayfulCoral,
    coralTint = PlayfulCoralTint,
    butter = ButterYellow,
    butterTint = ButterTint,
    mint = PlayfulMint,
    mintTint = PlayfulMintTint,
    sky = PlayfulSky,
    skyTint = PlayfulSkyTint,
    rose = PlayfulRose,
    roseTint = PlayfulRoseTint,
    lavender = PlayfulLavender,
    lavenderTint = PlayfulLavenderTint,
    userBubbleBg = ButterTint,
    userBubbleText = InkBlack,
    assistantBubbleBg = PaperWhite,
    codeBlockBg = Color(0xFFF6F2EA),
    codeHeaderBg = Color(0xFFECE6DA),
    inlineCodeBg = Color(0xFFF3ECDE)
)

private val DarkPlayfulPalette = PlayfulPalette(
    isDark = true,
    inkBorder = Color(0xFF5E564D),
    shadowColor = Color(0xFF0E0D0C),
    coral = DarkPrimary,
    coralTint = Color(0xFF3B241A),
    butter = ButterYellow,
    butterTint = Color(0xFF3B3117),
    mint = Color(0xFF3CD495),
    mintTint = Color(0xFF17362A),
    sky = Color(0xFF63B3FF),
    skyTint = Color(0xFF193047),
    rose = DarkError,
    roseTint = Color(0xFF421D28),
    lavender = Color(0xFFA79BFF),
    lavenderTint = Color(0xFF2B2645),
    userBubbleBg = Color(0xFF3A2C1B),
    userBubbleText = Color(0xFFFDF6EA),
    assistantBubbleBg = DarkSurface,
    codeBlockBg = Color(0xFF1B1917),
    codeHeaderBg = Color(0xFF2D2925),
    inlineCodeBg = Color(0xFF38322C)
)

val LocalPlayfulPalette = staticCompositionLocalOf { LightPlayfulPalette }

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainer = DarkSurfaceContainer,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer
)

private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainer = LightSurfaceContainer,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer
)

enum class ThemePreference {
    SYSTEM, DARK, LIGHT
}

@Composable
fun AntigravityTheme(
    themePreference: ThemePreference = ThemePreference.LIGHT,
    content: @Composable () -> Unit
) {
    val useDark = when (themePreference) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(useDark, view) {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    val palette = if (useDark) DarkPlayfulPalette else LightPlayfulPalette

    CompositionLocalProvider(LocalPlayfulPalette provides palette) {
        MaterialTheme(
            colorScheme = if (useDark) DarkColorScheme else LightColorScheme,
            typography = AntigravityTypography,
            content = content
        )
    }
}
