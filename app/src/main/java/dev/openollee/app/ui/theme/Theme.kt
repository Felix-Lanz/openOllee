package dev.openollee.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openollee.app.data.AppDesignTheme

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

// Evangelion UI (ff.bio/ui/evangelion) tokens — Original (1995 NERV broadcast)
val EvaOrigBg = Color(0xFF060405)
val EvaOrigSurface = Color(0xFF0B0607)
val EvaOrigSurface2 = Color(0xFF12090A)
val EvaOrigAccent = Color(0xFFF08724)
val EvaOrigMint = Color(0xFF5EE39B)
val EvaOrigAlert = Color(0xFFE31C18)
val EvaOrigAlertLift = Color(0xFF4A0700)
val EvaOrigBlue = Color(0xFF4C96FF)
val EvaOrigInk = Color(0xFFF4E8DC)
val EvaOrigMuted = Color(0x9EF4E8DC)

// Evangelion UI — Modern FUI (zinc + gold + crimson + cobalt)
val EvaModernBg = Color(0xFF09090B)
val EvaModernSurface = Color(0xFF111114)
val EvaModernCard = Color(0xFF18181B)
val EvaModernGold = Color(0xFFD5B465)
val EvaModernRed = Color(0xFFE0361C)
val EvaModernBlue = Color(0xFF5A69C4)

val LocalAppDesignTheme = staticCompositionLocalOf { AppDesignTheme.CASIO_DEFAULT }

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

private val EvaOriginalColors = darkColorScheme(
    primary = EvaOrigAccent,
    onPrimary = EvaOrigBg,
    primaryContainer = Color(0xFF331B06),
    onPrimaryContainer = EvaOrigInk,
    secondary = EvaOrigMint,
    onSecondary = EvaOrigBg,
    secondaryContainer = Color(0xFF0E2B1C),
    onSecondaryContainer = EvaOrigMint,
    tertiary = EvaOrigBlue,
    onTertiary = EvaOrigBg,
    background = EvaOrigBg,
    onBackground = EvaOrigInk,
    surface = EvaOrigSurface,
    onSurface = EvaOrigInk,
    surfaceVariant = EvaOrigSurface2,
    onSurfaceVariant = EvaOrigMuted,
    outline = Color(0x80F08724),
    outlineVariant = Color(0x3DF08724),
    error = EvaOrigAlert,
    onError = EvaOrigInk,
    errorContainer = EvaOrigAlertLift,
    onErrorContainer = EvaOrigInk,
)

private val EvaModernColors = darkColorScheme(
    primary = EvaModernGold,
    onPrimary = EvaModernBg,
    primaryContainer = Color(0xFF2B2414),
    onPrimaryContainer = Color(0xFFF4F4F5),
    secondary = EvaOrigMint,
    onSecondary = EvaModernBg,
    secondaryContainer = Color(0xFF122B1F),
    onSecondaryContainer = EvaOrigMint,
    tertiary = EvaModernBlue,
    onTertiary = Color(0xFFFAFAFA),
    background = EvaModernBg,
    onBackground = Color(0xFFF4F4F5),
    surface = EvaModernSurface,
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = EvaModernCard,
    onSurfaceVariant = Color(0xFFA1A1AA),
    outline = Color(0x73D5B465),
    outlineVariant = Color(0x33D5B465),
    error = EvaModernRed,
    onError = Color(0xFFFAFAFA),
    errorContainer = Color(0xFF3E0F09),
    onErrorContainer = Color(0xFFFAFAFA),
)

private val EvaMonoColors = darkColorScheme(
    primary = Color(0xFFE5E5E5),
    onPrimary = Color(0xFF050505),
    primaryContainer = Color(0xFF262626),
    onPrimaryContainer = Color(0xFFF5F5F5),
    secondary = Color(0xFFB5B5B5),
    onSecondary = Color(0xFF050505),
    secondaryContainer = Color(0xFF1F1F1F),
    onSecondaryContainer = Color(0xFFE5E5E5),
    tertiary = Color(0xFFD4D4D4),
    onTertiary = Color(0xFF050505),
    background = Color(0xFF050505),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF0C0C0C),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF141414),
    onSurfaceVariant = Color(0xFFA3A3A3),
    outline = Color(0x80E5E5E5),
    outlineVariant = Color(0x33E5E5E5),
    error = Color(0xFFFFFFFF),
    onError = Color(0xFF050505),
    errorContainer = Color(0xFF2B2B2B),
    onErrorContainer = Color(0xFFFFFFFF),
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

val EvaTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 1.4.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.9.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.3.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
    ),
)

private val DefaultShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val EvaShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp),
    extraLarge = RoundedCornerShape(2.dp),
)

@Composable
fun OpenOlleeTheme(
    designTheme: AppDesignTheme = AppDesignTheme.CASIO_DEFAULT,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = when (designTheme) {
        AppDesignTheme.CASIO_DEFAULT -> if (darkTheme) DarkColors else LightColors
        AppDesignTheme.EVA_ORIGINAL -> EvaOriginalColors
        AppDesignTheme.EVA_MODERN -> EvaModernColors
        AppDesignTheme.EVA_MONO -> EvaMonoColors
    }
    val typography = if (designTheme.isEvangelion) EvaTypography else OpenOlleeTypography
    val shapes = if (designTheme.isEvangelion) EvaShapes else DefaultShapes

    CompositionLocalProvider(LocalAppDesignTheme provides designTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            content = content,
        )
    }
}
