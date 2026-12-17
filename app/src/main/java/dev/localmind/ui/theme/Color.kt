package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * "Quiet Instrument" palette.
 *
 * One signal colour, one waiting colour, one destructive colour. Everything
 * else is a shade of the canvas. There is no gradient and no glow anywhere in
 * this app — those are what make an AI product look dated in eighteen months.
 */
@Immutable
data class LMColors(
    val canvas: Color,
    val surface: Color,
    val surface2: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val line: Color,
    val line2: Color,
    val signal: Color,
    val signalSoft: Color,
    val waiting: Color,
    val danger: Color,
    val isDark: Boolean,
)

val DarkColors = LMColors(
    canvas = Color(0xFF101413),
    surface = Color(0xFF171C1A),
    surface2 = Color(0xFF1E2523),
    text = Color(0xFFE9EDE7),
    text2 = Color(0xFFA3ADA5),
    text3 = Color(0xFF6E7A72),
    line = Color(0x1AE9EDE7),      // 10%
    line2 = Color(0x2EE9EDE7),     // 18%
    signal = Color(0xFF8FBFA3),
    signalSoft = Color(0xFF1B2621),
    waiting = Color(0xFFD6A75C),
    danger = Color(0xFFD2765E),
    isDark = true,
)

val LightColors = LMColors(
    canvas = Color(0xFFF7F6F1),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFF0EEE7),
    text = Color(0xFF14181A),
    text2 = Color(0xFF55605A),
    text3 = Color(0xFF8A938D),
    line = Color(0x1A14181A),
    line2 = Color(0x2E14181A),
    signal = Color(0xFF2E6B52),
    signalSoft = Color(0xFFE4EDE7),
    waiting = Color(0xFF8A6F1E),
    danger = Color(0xFFA9503A),
    isDark = false,
)
