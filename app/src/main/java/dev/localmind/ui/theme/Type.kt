package dev.localmind.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Four sizes, all of them chosen for reading on a 6.5 inch screen at arm's
 * length. Line heights are 1.14x for headings and 1.5x for body: tight titles
 * read as deliberate, tight body text reads as cramped.
 */
@Immutable
data class LMTypography(
    val title: TextStyle = TextStyle(
        fontSize = 22.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp,
    ),
    val heading: TextStyle = TextStyle(
        fontSize = 16.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.2).sp,
    ),
    val body: TextStyle = TextStyle(
        fontSize = 13.sp,
        lineHeight = 19.5.sp,
        fontWeight = FontWeight.Normal,
    ),
    val caption: TextStyle = TextStyle(
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal,
    ),
    val mono: TextStyle = TextStyle(
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFamily = FontFamily.Monospace,
    ),
)
