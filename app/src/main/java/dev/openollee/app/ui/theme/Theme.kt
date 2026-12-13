package dev.openollee.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Retro-digital obsidian + Casio phosphor cyan/amber palette
val ObsidianBg = Color(0xFF0B0F14)
val ObsidianSurface = Color(0xFF131922)
val ObsidianCard = Color(0xFF1A222E)
val PhosphorCyan = Color(0xFF38BDF8)
val PhosphorMint = Color(0xFF34D399)
val AmberGlow = Color(0xFFF59E0B)
val LcdScreenBg = Color(0xFF9EB59A)
val LcdScreenInk = Color(0xFF141E17)
val LcdBezel = Color(0xFF1F2937)

private val DarkColors = darkColorScheme(
    primary = PhosphorCyan,
    onPrimary = Color(0xFF061B26),
    primaryContainer = Color(0xFF0E3A52),
    onPrimaryContainer = Color(0xFFC2EBFF),
    secondary = PhosphorMint,
    onSecondary = Color(0xFF052419),
    secondaryContainer = Color(0xFF103F2E),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = AmberGlow,
    onTertiary = Color(0xFF281700),
    background = ObsidianBg,
    onBackground = Color(0xFFE6EDF3),
    surface = ObsidianSurface,
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = Color(0xFF9CA8B8),
    outline = Color(0xFF313C4E),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0808),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF082F49),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    background = Color(0xFFF4F7FA),
    onBackground = Color(0xFF111827),
    surface = Color.White,
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE9EFF5),
    onSurfaceVariant = Color(0xFF4B5563),
    outline = Color(0xFFCBD5E1),
)

val OpenOlleeTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.4.sp,
    ),
)

@Composable
fun OpenOlleeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = OpenOlleeTypography,
        content = content,
    )
}
