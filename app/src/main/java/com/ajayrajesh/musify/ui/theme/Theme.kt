package com.ajayrajesh.musify.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val MusifyBackground = Color(0xFF07050E)
val MusifySurface = Color(0xFF110D1E)
val MusifySurfaceElevated = Color(0xFF1B1430)
val MusifySurfaceGlass = Color(0xCC161028)
val MusifyAccent = Color(0xFF9327FF)
val MusifyVioletGlow = Color(0xFFB35CFF)
val MusifyVioletDeep = Color(0xFF3E1478)
val MusifyCardBorder = Color(0x3D9D4EDD)
val MusifyMagenta = Color(0xFFE040FB)
// Re-themed globally to Neon Electric Violet so every screen matches the obsidian-violet design
val MusifyEmerald = Color(0xFFA855F7)
val MusifyBlue = Color(0xFF5B8CFF)
val MusifyTextPrimary = Color(0xFFF8F7FF)
val MusifyTextMuted = Color(0xFF9B92B8)

private val MusifyColorScheme = darkColorScheme(
    primary = MusifyAccent,
    secondary = MusifyMagenta,
    tertiary = MusifyVioletGlow,
    background = MusifyBackground,
    surface = MusifySurface,
    surfaceVariant = MusifySurfaceElevated,
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = MusifyTextPrimary,
    onSurface = MusifyTextPrimary,
    onSurfaceVariant = MusifyTextMuted
)

private val MusifyTypography = Typography(
    headlineLarge = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 28.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp
    )
)

@Composable
fun MusifyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MusifyColorScheme,
        typography = MusifyTypography,
        content = content
    )
}
