package com.ajayrajesh.musify.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val MusifyBackground = Color(0xFF09090F)
val MusifySurface = Color(0xFF13131E)
val MusifySurfaceElevated = Color(0xFF1C1C2B)
val MusifyAccent = Color(0xFF8B5CF6)
val MusifyMagenta = Color(0xFFEC4899)
val MusifyEmerald = Color(0xFF1DB954)
val MusifyBlue = Color(0xFF3B82F6)
val MusifyTextPrimary = Color(0xFFF8FAFC)
val MusifyTextMuted = Color(0xFF94A3B8)

private val MusifyColorScheme = darkColorScheme(
    primary = MusifyAccent,
    secondary = MusifyMagenta,
    tertiary = MusifyEmerald,
    background = MusifyBackground,
    surface = MusifySurface,
    surfaceVariant = MusifySurfaceElevated,
    onPrimary = Color.White,
    onSecondary = Color.White,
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
