package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val OmegaDarkColorScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0C2B54),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = MetallicGold,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF3D3208),
    onSecondaryContainer = Color(0xFFFFEFA7),
    tertiary = AccentCyan,
    onTertiary = Color.Black,
    background = DeepNavy,
    onBackground = TextWhite,
    surface = DarkGraphite,
    onSurface = TextWhite,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextMuted,
    outline = BorderSubtle,
    outlineVariant = Color(0xFF1E293B)
)

private val OmegaLightColorScheme = lightColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1E4FF),
    onPrimaryContainer = Color(0xFF001D36),
    secondary = MetallicGoldDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEFA7),
    onSecondaryContainer = Color(0xFF241A00),
    tertiary = AccentCyan,
    onTertiary = Color.Black,
    background = Color(0xFFF1F5F9),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) OmegaDarkColorScheme else OmegaLightColorScheme
    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
