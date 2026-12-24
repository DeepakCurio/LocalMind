package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The colour grading.
 *
 * Five warm neutral surfaces, a blue accent for anything interactive, and three
 * semantic colours kept strictly apart from it: green means "this worked", amber
 * means "waiting or tight", red means "this failed". The accent is not used to
 * say success — that is the mistake that makes an interface feel like a
 * dashboard where everything glows.
 *
 *   bg #141413 · panel #1A1918 · surface #1F1E1D · raised #262523 · raised-2 #2E2D2A
 *   border 9% · hairline 7% · hairline-2 14%   (of #F4F3EE)
 *   text #F4F3EE · text-2 #B4B1A8 · text-3 #8A877E
 *   accent #58A6FF · accent-2 #79B8FF · on-accent #071018
 *   ok #5FBF8F · warn #D9A05B · bad #E4695E
 *
 * Contrast, measured against every surface the token can land on:
 *
 * DARK
 *   text     12.4:1 on raised-2, 16.6:1 on bg
 *   text-2    6.4:1 on raised-2,  8.6:1 on bg
 *   text-3    4.6:1 on surface,   5.1:1 on bg
 *   accent    5.5:1 on raised-2,  7.3:1 on bg
 *   ok        6.1:1 on raised-2 · warn 6.0:1 · bad 5.0:1 on danger-soft
 * LIGHT
 *   text     13.6:1 on raised-2, 17.3:1 on bg
 *   text-2    6.3:1 on raised-2,  8.1:1 on bg
 *   text-3    4.9:1 on surface2,  5.2:1 on bg
 *   accent    5.8:1 on raised-2,  6.1:1 on bg, 4.8:1 on signal-soft
 *   ok        4.7:1 on raised-2 · warn 5.2:1 · bad 5.0:1 on danger-soft
 *
 * text-3 is 4.26:1 on `raised` and 3.83:1 on `raised-2` in the dark palette, so
 * it is not used for text on those two: the code block's language label uses
 * text-2 instead.
 *
 * The light accent used to be #1F6FEB: 4.32:1 on the canvas and 3.48:1 on its
 * own soft tint, so every accent-coloured label failed AA in light mode. The
 * values below were chosen against the measured numbers, not by eye.
 */
@Immutable
data class LMColors(
    /** App background. */
    val canvas: Color,
    /** Panels that sit on the canvas: the bottom bar, flat cards. */
    val surface: Color,
    /** Raised cards. */
    val surface2: Color,
    /** Inputs, chips, table headers, the off state of a switch. */
    val surface3: Color,
    /** Code blocks, pressed states. */
    val surface4: Color,
    val text: Color,
    val text2: Color,
    /** Only on canvas, panel and surface: see the contrast note above. */
    val text3: Color,
    /** Card borders. */
    val line: Color,
    /** Control borders, dividers that need to be seen. */
    val line2: Color,
    /** Quote bars, the strongest separator. */
    val line3: Color,
    /** Quiet dividers. */
    val hairline: Color,
    /** Anything interactive: primary buttons, selection, focus. */
    val signal: Color,
    val signalSoft: Color,
    val signalLine: Color,
    /** The brighter accent, for a hover or a selected icon. */
    val signalBright: Color,
    /** Text on top of [signal]. */
    val onSignal: Color,
    /** This worked: verified, loaded, applied. */
    val ok: Color,
    val okSoft: Color,
    /** Waiting, tight, needs attention but is not wrong. */
    val waiting: Color,
    val waitingSoft: Color,
    /** This failed. */
    val danger: Color,
    val dangerSoft: Color,
    /** Diff lines. */
    val addBg: Color,
    val delBg: Color,
    val isDark: Boolean,
)

val DarkColors = LMColors(
    canvas = Color(0xFF141413),
    surface = Color(0xFF1A1918),
    surface2 = Color(0xFF1F1E1D),
    surface3 = Color(0xFF262523),
    surface4 = Color(0xFF2E2D2A),
    text = Color(0xFFF4F3EE),
    text2 = Color(0xFFB4B1A8),
    text3 = Color(0xFF8A877E),
    line = Color(0x17F4F3EE),      // border     9%
    line2 = Color(0x24F4F3EE),     // hairline-2 14%
    line3 = Color(0x3DF4F3EE),     // 24%
    hairline = Color(0x12F4F3EE),  // hairline   7%
    signal = Color(0xFF58A6FF),
    signalSoft = Color(0x2158A6FF),
    signalLine = Color(0x4D58A6FF),
    signalBright = Color(0xFF79B8FF),
    onSignal = Color(0xFF071018),
    ok = Color(0xFF5FBF8F),
    okSoft = Color(0x215FBF8F),
    waiting = Color(0xFFD9A05B),
    waitingSoft = Color(0x21D9A05B),
    danger = Color(0xFFEE7C71),
    dangerSoft = Color(0x21E4695E),
    addBg = Color(0x1C5FBF8F),
    delBg = Color(0x1CE4695E),
    isDark = true,
)

val LightColors = LMColors(
    canvas = Color(0xFFF8F7F2),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFF2F1EB),
    surface3 = Color(0xFFE9E7DF),
    surface4 = Color(0xFFDFDCD2),
    text = Color(0xFF14130F),
    text2 = Color(0xFF4E4B44),
    text3 = Color(0xFF6B6860),
    line = Color(0x1714130F),
    line2 = Color(0x2414130F),
    line3 = Color(0x3D14130F),
    hairline = Color(0x1214130F),
    signal = Color(0xFF1758C4),
    signalSoft = Color(0x211F6FEB),
    signalLine = Color(0x4D1F6FEB),
    signalBright = Color(0xFF0B5AC4),
    onSignal = Color(0xFFFFFFFF),
    ok = Color(0xFF1F7A4D),
    okSoft = Color(0x211F7A4D),
    waiting = Color(0xFF8A5A12),
    waitingSoft = Color(0x218A5A12),
    danger = Color(0xFFA2342A),
    dangerSoft = Color(0x21B23A2E),
    addBg = Color(0x1C1F7A4D),
    delBg = Color(0x1CB23A2E),
    isDark = false,
)
