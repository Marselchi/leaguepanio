package com.lolremote.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF090E1A)
val SurfaceDark = Color(0xFF11192C)
val SurfaceVariantDark = Color(0xFF1B2640)
val HextechGold = Color(0xFFC8AA6E)
val ArcaneBlue = Color(0xFF3B82F6)
val EmeraldGreen = Color(0xFF22C55E)
val CrimsonRed = Color(0xFFEF4444)
val TextPrimary = Color(0xFFE2E8F0)
val TextMuted = Color(0xFF94A3B8)

private val DarkScheme = darkColorScheme(
    primary = HextechGold,
    onPrimary = Color(0xFF1A1408),
    secondary = ArcaneBlue,
    onSecondary = Color.White,
    tertiary = EmeraldGreen,
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextMuted,
    error = CrimsonRed,
    onError = Color.White
)

@Composable
fun LoLRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
