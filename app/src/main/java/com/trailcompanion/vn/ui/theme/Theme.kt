package com.trailcompanion.vn.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val OutdoorHighContrastDarkScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF082F49),
    secondary = Color(0xFF22C55E),
    onSecondary = Color(0xFF052E16),
    tertiary = Color(0xFFF97316),
    background = Color(0xFF0F172A),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF1E293B),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF334155),
    onSurfaceVariant = Color(0xFFCBD5E1),
    error = Color(0xFFEF4444),
    onError = Color.White
)

@Composable
fun TrailCompanionTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OutdoorHighContrastDarkScheme,
        content = content
    )
}
