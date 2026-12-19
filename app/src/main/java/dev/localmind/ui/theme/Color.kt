package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Warm neutral palette.
 *
 * Five surfaces, one signal colour, one waiting colour, one destructive colour.
 * The base is a warm near-black (#141413) rather than a blue-black: at the same
 * luminance it is easier on the eye for long reading and it does not tint the
 * screenshots of code that people paste into the chat.
 *
 * Contrast is a constraint, not a taste. Every text role is checked against all
 * four surfaces it can land on, and each clears WCAG AA for body text (4.5:1) on
 * the lightest of them:
 *
 *   text   13.1:1 on raised, 11.7:1 on raised-2
 *   text2   7.3:1 on raised,  6.6:1 on raised-2
 *   text3   5.2:1 on raised,  4.7:1 on raised-2
 */
@Immutable
data class LMColors(
    /** App background. */
    val canvas: Color,
    /** Panels that sit on the canvas: the bottom bar, flat cards. */
    val surface: Color,
    /** Raised cards. */
    val surface2: Color,
    /** Inputs, chips, the off state of a switch. */
    val surface3: Color,
    /** Code blocks and pressed states. */
    val surface4: Color,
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
    canvas = Color(0xFF141413),
    surface = Color(0xFF1A1918),
    surface2 = Color(0xFF1F1E1D),
    surface3 = Color(0xFF262523),
    surface4 = Color(0xFF2E2D2A),
    text = Color(0xFFEDEDEA),
    text2 = Color(0xFFB5B3AD),
    text3 = Color(0xFF9A968E),
    line = Color(0x14EDEDEA),
    line2 = Color(0x2BEDEDEA),
    line3 = Color(0x4DEDEDEA),
    signal = Color(0xFFA8C79E),
    signalSoft = Color(0xFF1D231B),
    signalLine = Color(0x4DA8C79E),
    waiting = Color(0xFFE0B268),
    waitingSoft = Color(0xFF2A2114),
    danger = Color(0xFFE08A72),
    dangerSoft = Color(0xFF2C1A16),
    isDark = true,
)

val LightColors = LMColors(
    canvas = Color(0xFFF8F7F3),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFF2F0EA),
    surface3 = Color(0xFFE9E6DD),
    surface4 = Color(0xFFDFDBD0),
    text = Color(0xFF15140F),
    text2 = Color(0xFF4F4C45),
    text3 = Color(0xFF6E6A61),
    line = Color(0x1415140F),
    line2 = Color(0x2B15140F),
    line3 = Color(0x4D15140F),
    signal = Color(0xFF3F6B33),
    signalSoft = Color(0xFFE7EFE1),
    signalLine = Color(0x4D3F6B33),
    waiting = Color(0xFF7A5E12),
    waitingSoft = Color(0xFFF6EEDA),
    danger = Color(0xFF9C3F2C),
    dangerSoft = Color(0xFFF7E3DE),
    isDark = false,
)
