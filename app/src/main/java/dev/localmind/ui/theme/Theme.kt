package dev.localmind.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalLMColors = staticCompositionLocalOf { DarkColors }
val LocalLMTypography = staticCompositionLocalOf { LMTypography() }

/** Shorthand used across the UI: `LM.colors.signal`, `LM.type.heading`. */
object LM {
    val colors: LMColors
        @Composable get() = LocalLMColors.current

    val type: LMTypography
        @Composable get() = LocalLMTypography.current
}

@Composable
fun LocalMindTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors

    // Material 3 still owns dialogs, sheets and ripples; its scheme is derived
    // from the tokens so a bottom sheet does not arrive in default purple.
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.signal,
            onPrimary = colors.onSignal,
            background = colors.canvas,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.surface2,
            onSurfaceVariant = colors.text2,
            outline = colors.line2,
            error = colors.danger,
        )
    } else {
        lightColorScheme(
            primary = colors.signal,
            onPrimary = colors.onSignal,
            background = colors.canvas,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.surface2,
            onSurfaceVariant = colors.text2,
            outline = colors.line2,
            error = colors.danger,
        )
    }

    CompositionLocalProvider(
        LocalLMColors provides colors,
        LocalLMTypography provides LMTypography(),
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
