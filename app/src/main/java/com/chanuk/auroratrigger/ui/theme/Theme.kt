package com.chanuk.auroratrigger.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AuroraColors = darkColorScheme(
    primary = Color(0xFF39FF9A),        // aurora green (O I 557.7 nm)
    onPrimary = Color(0xFF00230F),
    secondary = Color(0xFFB388FF),      // violet / magenta
    onSecondary = Color(0xFF1B0038),
    background = Color(0xFF05070A),
    onBackground = Color(0xFFE7EDF3),
    surface = Color(0xFF0E141A),
    onSurface = Color(0xFFE7EDF3),
    surfaceVariant = Color(0xFF18212A),
    onSurfaceVariant = Color(0xFF9BB0C1),
    error = Color(0xFFFF6E6E),
    outline = Color(0xFF33414D),
)

@Composable
fun AuroraTriggerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AuroraColors, content = content)
}
