package com.mediax.browser.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mediax.browser.domain.BrowserThemeMode

object ShieldXPalette {
    val ShieldOrange = Color(0xFFFF6B2C)
    val ShieldAmber = Color(0xFFFFA938)
    val IncognitoViolet = Color(0xFF9B6BFF)
    val IncognitoSurfaceDark = Color(0xFF1A102B)
    val IncognitoBgDark = Color(0xFF120B1F)
    val SecureEmerald = Color(0xFF10B981)
    val WarningAmber = Color(0xFFF59E0B)
    val DangerRose = Color(0xFFF43F5E)
}

private val ShieldXDarkScheme = darkColorScheme(
    primary = Color(0xFFFF6B2C),
    onPrimary = Color(0xFF1A0900),
    primaryContainer = Color(0xFF431C08),
    onPrimaryContainer = Color(0xFFFFDCCB),
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF002026),
    secondaryContainer = Color(0xFF083A44),
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color(0xFF1F1240),
    tertiaryContainer = Color(0xFF2F1D5B),
    onTertiaryContainer = Color(0xFFE9D5FF),
    error = Color(0xFFF43F5E),
    onError = Color.White,
    errorContainer = Color(0xFF4C0519),
    onErrorContainer = Color(0xFFFECDD3),
    background = Color(0xFF0B0E14),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111622),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1A2233),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerHigh = Color(0xFF222C42),
    outline = Color(0xFF2E3B54)
)

private val ShieldXIncognitoDarkScheme = ShieldXDarkScheme.copy(
    primary = Color(0xFFA855F7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF331B57),
    onPrimaryContainer = Color(0xFFE9D5FF),
    background = ShieldXPalette.IncognitoBgDark,
    surface = ShieldXPalette.IncognitoSurfaceDark,
    surfaceVariant = Color(0xFF26183D),
    surfaceContainerHigh = Color(0xFF311F4E),
    outline = Color(0xFF4A3170)
)

private val ShieldXLightScheme = lightColorScheme(
    primary = Color(0xFFE25418),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4D6),
    onPrimaryContainer = Color(0xFF3B1200),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF002438),
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF2E1065),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF4C0519),
    background = Color(0xFFF6F7FA),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEAEFF6),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerHigh = Color(0xFFF1F5F9),
    outline = Color(0xFFCBD5E1)
)

private val ShieldXIncognitoLightScheme = ShieldXLightScheme.copy(
    primary = Color(0xFF7C3AED),
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF2E1065),
    background = Color(0xFFF5F1FC),
    surface = Color(0xFFFAF7FF),
    surfaceVariant = Color(0xFFECE4FA),
    outline = Color(0xFFD0C0EC)
)

private val ShieldXShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ShieldXBrowserTheme(
    themeMode: BrowserThemeMode,
    isIncognito: Boolean,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        BrowserThemeMode.DARK -> true
        BrowserThemeMode.LIGHT -> false
        BrowserThemeMode.SYSTEM -> systemDark
    }
    val colors = when {
        useDark && isIncognito -> ShieldXIncognitoDarkScheme
        useDark -> ShieldXDarkScheme
        isIncognito -> ShieldXIncognitoLightScheme
        else -> ShieldXLightScheme
    }

    MaterialTheme(
        colorScheme = colors,
        shapes = ShieldXShapes,
        content = content
    )
}
