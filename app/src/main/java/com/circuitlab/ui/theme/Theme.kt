package com.circuitlab.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Палитра CircuitLab: глубокий фиолетовый primary, тёмная «лабораторная» схема.
val Primary = Color(0xFFB388FF)
val OnPrimary = Color(0xFF311B92)
val Secondary = Color(0xFF80CBC4)
val BackgroundDark = Color(0xFF121212)
val SurfaceDark = Color(0xFF1E1B26)
val GridLine = Color(0xFF2C2A33)
val WireColor = Color(0xFF9E9E9E)
val WireGlow = Color(0xFFFFAB40)
val LedOn = Color(0xFFFF5252)
val LedOff = Color(0xFF6E2B2B)
val ComponentStroke = Color(0xFFE0E0E0)
val SelectionColor = Color(0xFFB388FF)
val MeterColor = Color(0xFF80CBC4)

private val DarkScheme = darkColorScheme(
    primary = Primary,
    onPrimary = OnPrimary,
    secondary = Secondary,
    background = BackgroundDark,
    surface = SurfaceDark,
    error = Color(0xFFCF6679),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF6200EE),
    onPrimary = Color.White,
    secondary = Color(0xFF03DAC6),
)

/**
 * Тема приложения: тёмная по умолчанию (среда лаборатории),
 * светлая — если системная тема светлая.
 */
@Composable
fun CircuitLabTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        content = content,
    )
}
