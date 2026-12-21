package com.example.procam.ui

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

object Tokens {
    // Matched to Blackmagic reference screenshot: crisp cyan-blue active highlight on pure black
    val Accent = Color(0xFF47B5FF)
    val Record = Color(0xFFE5433D)
    val Muted = Color(0xFF8E8E93)
    val Gap = 16.dp
    val Shutter = 76.dp

    val PanelBg = Color(0xEB101214)
    val PillBg = Color(0xB3141618)
    val ChipBg = Color(0xFF1C1C1E)
    val ViewfinderBg = Color(0xFF1A1A1C)
    val BorderSubtle = Color(0x2EFFFFFF)
    val Good = Color(0xFF34C759)
    val Warn = Color(0xFFFF9F0A)
    val Mono = FontFamily.SansSerif
}

@Composable
fun ProCamTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Tokens.Accent,
        background = Color.Black,
        surface = Color(0xFF101214),
        surfaceVariant = Color(0xFF1C1C1E),
        onSurface = Color.White,
        onBackground = Color.White,
    )
) {
    Surface(color = Color.Black, contentColor = Color.White, content = content)
}
