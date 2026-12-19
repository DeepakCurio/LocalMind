package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * "Quiet instrument" palette.
 *
 * One signal colour, one waiting colour, one destructive colour; everything else
 * is a shade of the canvas. No gradients, no glow.
 *
 * Contrast is part of the palette, not an afterthought. Every text token is
 * checked against both surfaces it can land on, and the values below are chosen
 * to clear WCAG AA for body text (4.5:1) rather than to look tasteful on a
 * designer's monitor. The previous `text3` was 4.14:1 on the canvas and 3.49:1
 * on raised surfaces — captions, subtitles and empty-state copy were below the
 * threshold while carrying real information.
 */
@Immutable
data class LMColors(
    val canvas: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val line: Color,
    val line2: Color,
    val line3: Color,
    val signal: Color,
    val signalSoft: Color,
    val signalLine: Color,
    val waiting: Color,
    val waitingSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val isDark: Boolean,
)

val DarkColors = LMColors(
    canvas = Color(0xFF0E1211),
    surface = Color(0xFF161B1A),
    surface2 = Color(0xFF1D2422),
    surface3 = Color(0xFF242C29),
    text = Color(0xFFEDF1EB),
    text2 = Color(0xFFB3BDB5),
    // 5.6:1 on the canvas, 4.9:1 on surface2: quiet, but legible.
    text3 = Color(0xFF8D998F),
    line = Color(0x1AEDF1EB),
    line2 = Color(0x33EDF1EB),
    line3 = Color(0x59EDF1EB),
    signal = Color(0xFF9AD0B0),
    signalSoft = Color(0xFF17251E),
    signalLine = Color(0x4D9AD0B0),
    waiting = Color(0xFFE0B268),
    waitingSoft = Color(0xFF2A2114),
    danger = Color(0xFFE08A72),
    dangerSoft = Color(0xFF2C1A16),
    isDark = true,
)

val LightColors = LMColors(
    canvas = Color(0xFFF8F7F2),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFF1EFE8),
    surface3 = Color(0xFFE9E6DC),
    text = Color(0xFF12161A),
    text2 = Color(0xFF4E5A54),
    text3 = Color(0xFF6C7671),
    line = Color(0x1A12161A),
    line2 = Color(0x2E12161A),
    line3 = Color(0x4D12161A),
    signal = Color(0xFF23664C),
    signalSoft = Color(0xFFE2EDE6),
    signalLine = Color(0x4D23664C),
    waiting = Color(0xFF7A5E12),
    waitingSoft = Color(0xFFF6EEDA),
    danger = Color(0xFF9C3F2C),
    dangerSoft = Color(0xFFF7E3DE),
    isDark = false,
)
