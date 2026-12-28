package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.ThemeMode

private val CyberDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = CyberVoid,
    primaryContainer = DeepCyanContainer,
    onPrimaryContainer = NeonAqua,
    secondary = CobaltBlue,
    onSecondary = Color.White,
    secondaryContainer = IndigoMuted,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = SuccessTeal,
    onTertiary = CyberVoid,
    background = CyberVoid,
    onBackground = TextPrimaryDark,
    surface = CyberSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = CyberSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerHigh = CyberSurfaceElevated,
    outline = CyberOutline,
    outlineVariant = CyberOutlineSubtle,
    error = ErrorRed,
    onError = Color(0xFF2B0004),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFECACA),
)

private val AmoledDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = AmoledBlack,
    primaryContainer = DeepCyanContainer,
    onPrimaryContainer = NeonAqua,
    secondary = CobaltBlue,
    onSecondary = Color.White,
    secondaryContainer = IndigoMuted,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = SuccessTeal,
    onTertiary = AmoledBlack,
    background = AmoledBlack,
    onBackground = TextPrimaryDark,
    surface = AmoledSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = AmoledSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerHigh = Color(0xFF101929),
    outline = AmoledOutline,
    outlineVariant = Color(0xFF121E30),
    error = ErrorRed,
    onError = Color(0xFF2B0004),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFECACA),
)

private val LightColorScheme = lightColorScheme(
    primary = LightPrimaryCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = LightSecondaryBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = Color(0xFF0D9488),
    onTertiary = Color.White,
    background = LightCanvas,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerHigh = Color(0xFFECF3FB),
    outline = LightOutline,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

val AhadShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

object AhadGradients {
    fun primaryAccent(primary: Color, secondary: Color): Brush =
        Brush.linearGradient(colors = listOf(primary, secondary))

    fun userBubble(primary: Color, secondary: Color): Brush =
        Brush.horizontalGradient(colors = listOf(secondary.copy(alpha = 0.88f), primary.copy(alpha = 0.82f)))
}

@Composable
fun AhadAiTheme(
    themeMode: ThemeMode = ThemeMode.CYBER_DARK,
    content: @Composable () -> Unit,
) {
    val colorScheme = when (themeMode) {
        ThemeMode.CYBER_DARK -> CyberDarkColorScheme
        ThemeMode.AMOLED_DARK -> AmoledDarkColorScheme
        ThemeMode.LIGHT -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AhadTypography,
        shapes = AhadShapes,
        content = content,
    )
}
