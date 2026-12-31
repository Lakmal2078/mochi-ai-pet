package com.mochipet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.mochipet.model.PetEmotion

object MochiColors {
    val Primary = Color(0xFFD96C8A)
    val PrimaryHover = Color(0xFFC25775)
    val Blossom = Color(0xFFF2B8C1)
    val Peach = Color(0xFFE8B7A8)
    val Background = Color(0xFFFFFAF7)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceSoft = Color(0xFFFFF0EC)
    val TextPrimary = Color(0xFF493642)
    val TextMuted = Color(0xFF8B6571)
    val Success = Color(0xFF5FA882)
    val Warning = Color(0xFFE09F5A)
    val Error = Color(0xFFD65A65)
}

fun parseHexColor(hex: String, fallback: Color = MochiColors.Blossom): Color {
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
}

fun emotionAccentColor(emotion: PetEmotion): Color {
    return parseHexColor(emotion.accentHex, MochiColors.Primary)
}

@Composable
fun MochiAppTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = MochiColors.Primary,
        onPrimary = MochiColors.Surface,
        secondary = MochiColors.TextMuted,
        tertiary = MochiColors.Blossom,
        background = MochiColors.Background,
        onBackground = MochiColors.TextPrimary,
        surface = MochiColors.Surface,
        onSurface = MochiColors.TextPrimary,
        surfaceVariant = MochiColors.SurfaceSoft,
        onSurfaceVariant = MochiColors.TextPrimary,
        error = MochiColors.Error,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
