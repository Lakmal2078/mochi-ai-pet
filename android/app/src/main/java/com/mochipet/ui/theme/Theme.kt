package com.mochipet.ui.theme

import android.app.Activity
import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.mochipet.model.PetEmotion

@Immutable
data class MochiPalette(
    val primary: Color,
    val onPrimary: Color,
    val primaryHover: Color,
    val blossom: Color,
    val peach: Color,
    val background: Color,
    val surface: Color,
    val surfaceSoft: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val isDark: Boolean,
)

/**
 * WCAG AA compliant light palette tokens (>= 4.5:1 for foreground text and on-primary labels).
 */
object MochiColors {
    val Primary = Color(0xFFB84266)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimaryHover = Color(0xFF9E3354)
    val Blossom = Color(0xFFF2B8C1)
    val Peach = Color(0xFFE8B7A8)
    val Background = Color(0xFFFFFAF7)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceSoft = Color(0xFFFFF0EC)
    val TextPrimary = Color(0xFF493642)
    val TextMuted = Color(0xFF7B5763)
    val Success = Color(0xFF2E7D57)
    val Warning = Color(0xFF9A5B13)
    val Error = Color(0xFFB83241)
}

private val LightMochiPalette = MochiPalette(
    primary = MochiColors.Primary,
    onPrimary = MochiColors.OnPrimary,
    primaryHover = MochiColors.PrimaryHover,
    blossom = MochiColors.Blossom,
    peach = MochiColors.Peach,
    background = MochiColors.Background,
    surface = MochiColors.Surface,
    surfaceSoft = MochiColors.SurfaceSoft,
    textPrimary = MochiColors.TextPrimary,
    textMuted = MochiColors.TextMuted,
    success = MochiColors.Success,
    warning = MochiColors.Warning,
    error = MochiColors.Error,
    isDark = false,
)

private val DarkMochiPalette = MochiPalette(
    primary = Color(0xFFF08CA8),
    onPrimary = Color(0xFF260914),
    primaryHover = Color(0xFFF5A3BA),
    blossom = Color(0xFF8C4C60),
    peach = Color(0xFFE5A996),
    background = Color(0xFF1A1418),
    surface = Color(0xFF241C21),
    surfaceSoft = Color(0xFF30242B),
    textPrimary = Color(0xFFF6ECEF),
    textMuted = Color(0xFFCBB4BE),
    success = Color(0xFF7AD6A7),
    warning = Color(0xFFF2BE74),
    error = Color(0xFFFF8A93),
    isDark = true,
)

private val LocalMochiPalette = staticCompositionLocalOf { LightMochiPalette }

object MochiTheme {
    val colors: MochiPalette
        @Composable get() = LocalMochiPalette.current
}

fun parseHexColor(hex: String, fallback: Color = MochiColors.Blossom): Color {
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
}

fun emotionAccentColor(emotion: PetEmotion): Color {
    return parseHexColor(emotion.accentHex, MochiColors.Primary)
}

fun isReducedMotionEnabled(context: Context): Boolean {
    return runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)
}

@Composable
fun MochiAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    syncSystemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkMochiPalette else LightMochiPalette
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            secondary = palette.textMuted,
            tertiary = palette.blossom,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceSoft,
            onSurfaceVariant = palette.textPrimary,
            error = palette.error,
            onError = Color(0xFF2E070D),
        )
    } else {
        lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            secondary = palette.textMuted,
            tertiary = palette.blossom,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceSoft,
            onSurfaceVariant = palette.textPrimary,
            error = palette.error,
            onError = Color.White,
        )
    }

    val view = LocalView.current
    if (syncSystemBars && !view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = palette.background.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = palette.surface.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalMochiPalette provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
