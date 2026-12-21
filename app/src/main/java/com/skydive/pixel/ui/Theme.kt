package com.skydive.pixel.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF0A0E14)
val CardSurface = Color(0xFF121926)
val CardElevated = Color(0xFF1A2334)
val CyanAccent = Color(0xFF22D3EE)
val EmeraldFast = Color(0xFF34D399)
val VioletNpu = Color(0xFFA78BFA)
val AmberCountdown = Color(0xFFFBBF24)
val CrimsonBlock = Color(0xFFEF4444)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)

private val SkydiveColorScheme = darkColorScheme(
    primary = CyanAccent,
    onPrimary = Color(0xFF062028),
    secondary = EmeraldFast,
    onSecondary = Color(0xFF042218),
    tertiary = VioletNpu,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = CardElevated,
    onSurfaceVariant = TextSecondary,
    error = CrimsonBlock,
    onError = Color.White,
)

@Composable
fun SkydivePixelTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkydiveColorScheme,
        content = content,
    )
}
