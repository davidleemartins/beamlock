package io.github.davidleemartins.beamlock.ui

import android.os.Build
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily

/** The color-bar palette on neutral graphite (approved in M0). Dark only. */
object Bars {
    val locked = Color(0xFF8CE0A4)
    val onLocked = Color(0xFF00391C)
    val yellow = Color(0xFFF2D45C)
    val record = Color(0xFFE5484D)
    val alpha = Color(0xFFFFB95C)
    val onAlpha = Color(0xFF432C00)
    val viewfinder = Color(0xFF050607)
    val scrim = Color(0xC71C1E22)
    val bars = listOf(
        Color(0xFFDADADA), Color(0xFFE6D14A), Color(0xFF4FCBE3), Color(0xFF5CC96E),
        Color(0xFFCC5EC6), Color(0xFFE3584F), Color(0xFF4C5FD8),
    )
}

val Mono = FontFamily.Monospace

/** Numbers styled like a TV's on-screen display: monospaced, with a soft phosphor glow. */
fun osd(color: androidx.compose.ui.graphics.Color, size: Int = 15) = androidx.compose.ui.text.TextStyle(
    fontFamily = Mono, fontSize = androidx.compose.ui.unit.TextUnit(size.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp),
    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = androidx.compose.ui.unit.TextUnit(0.5f, androidx.compose.ui.unit.TextUnitType.Sp),
    color = color, shadow = androidx.compose.ui.graphics.Shadow(color.copy(alpha = 0.7f), blurRadius = 10f),
)

private val palette = darkColorScheme(
    primary = Color(0xFF7FD3F0),
    onPrimary = Color(0xFF00354A),
    primaryContainer = Color(0xFF004D69),
    onPrimaryContainer = Color(0xFFB8EBFF),
    secondary = Color(0xFFB8C8D6),
    onSecondary = Color(0xFF23323E),
    secondaryContainer = Color(0xFF384856),
    onSecondaryContainer = Color(0xFFD4E4F0),
    tertiary = Color(0xFFF2B0E4),
    onTertiary = Color(0xFF50184A),
    tertiaryContainer = Color(0xFF5A2D55),
    onTertiaryContainer = Color(0xFFFFD7F3),
    background = Color(0xFF111316),
    onBackground = Color(0xFFE3E3E8),
    surface = Color(0xFF111316),
    onSurface = Color(0xFFE3E3E8),
    surfaceVariant = Color(0xFF313439),
    onSurfaceVariant = Color(0xFFC4C6CD),
    surfaceContainerLowest = Color(0xFF0C0D10),
    surfaceContainerLow = Color(0xFF17191C),
    surfaceContainer = Color(0xFF1C1E22),
    surfaceContainerHigh = Color(0xFF26292D),
    surfaceContainerHighest = Color(0xFF313439),
    outline = Color(0xFF8E9199),
    outlineVariant = Color(0xFF44484E),
)

@Composable
fun BeamlockTheme(wallpaperColors: Boolean, content: @Composable () -> Unit) {
    val scheme = if (wallpaperColors && Build.VERSION.SDK_INT >= 31) {
        dynamicDarkColorScheme(LocalContext.current).copy(background = palette.background, surface = palette.surface)
    } else palette
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}
