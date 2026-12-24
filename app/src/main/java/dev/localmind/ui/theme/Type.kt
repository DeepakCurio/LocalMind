package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.localmind.R

/**
 * JetBrains Mono, bundled.
 *
 * The system monospace on Android is Roboto Mono, which is fine for a log line
 * and wrong for a code block: it has no slashed zero, no dotted zero, and its
 * 1/l/I are hard to tell apart in a 60-line file on a phone. JetBrains Mono is
 * designed for code at small sizes and carries its own ligatures off by default,
 * so nothing shifts under the reader.
 *
 * Three weights only — Regular, Medium, Bold — because three is what the UI
 * uses; each one costs ~270 KB in the APK.
 */
val JetBrainsMono: FontFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

/**
 * The type scale.
 *
 * Eight roles, each with exactly one job. Line heights are 1.2x for display,
 * 1.45x for body, 1.4x for labels. Tracking is negative on the large sizes (they
 * look loose without it) and positive on [label], the uppercase micro-heading
 * used above groups.
 */
@Immutable
data class LMTypography(
    /** Screen titles. One per screen. */
    val title: TextStyle = TextStyle(
        fontSize = 24.sp,
        lineHeight = 29.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.5).sp,
    ),
    /** Card titles and section headings. */
    val heading: TextStyle = TextStyle(
        fontSize = 16.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    /** Reading text: chat, notes, explanations. */
    val body: TextStyle = TextStyle(
        fontSize = 14.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.05.sp,
    ),
    /** Supporting text: subtitles, hints, timestamps. */
    val caption: TextStyle = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
    ),
    /** Uppercase micro-heading above a group. Pair with [LMColors.text3]. */
    val label: TextStyle = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.1.sp,
    ),
    /** Button text. */
    val button: TextStyle = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp,
    ),
    /** Code inside a block. Tabular, generous leading, never justified. */
    val code: TextStyle = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 19.sp,
        fontFamily = JetBrainsMono,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.sp,
    ),
    /** Inline `code`, paths, hashes. */
    val mono: TextStyle = TextStyle(
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFamily = JetBrainsMono,
        letterSpacing = 0.sp,
    ),
    /** A number that is the point of the row: tokens/s, GB, MB. */
    val metric: TextStyle = TextStyle(
        fontSize = 15.sp,
        lineHeight = 19.sp,
        fontFamily = JetBrainsMono,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.2).sp,
    ),
)
