package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The type scale.
 *
 * Seven roles, each with exactly one job. The old scale had four sizes with the
 * body at 13sp and captions at 11.5sp, which is small for a phone held at arm's
 * length and left the screens with almost no difference between a title, a
 * label and a note — the main reason the UI read as generic.
 *
 * Line heights are 1.2x for display, 1.45x for body, 1.4x for labels. Tracking is
 * negative on the large sizes (they look loose without it) and positive on
 * [label], which is the uppercase micro-heading used above groups.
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
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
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
    /** Paths, hashes, counts and anything that must line up between rows. */
    val mono: TextStyle = TextStyle(
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 0.sp,
    ),
    /** A number that is the point of the row: tokens/s, GB, MB. */
    val metric: TextStyle = TextStyle(
        fontSize = 15.sp,
        lineHeight = 19.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.2).sp,
    ),
)
