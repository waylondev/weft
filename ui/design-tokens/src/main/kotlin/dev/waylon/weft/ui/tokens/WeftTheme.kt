package dev.waylon.weft.ui.tokens

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val WeftColorScheme = darkColorScheme(
    primary = WeftColors.Accent,
    onPrimary = WeftColors.Void,
    primaryContainer = WeftColors.AccentDeep,
    onPrimaryContainer = WeftColors.TextPrimary,
    secondary = WeftColors.Amber,
    onSecondary = WeftColors.Void,
    background = WeftColors.Void,
    onBackground = WeftColors.TextPrimary,
    surface = WeftColors.Surface,
    onSurface = WeftColors.TextPrimary,
    surfaceVariant = WeftColors.SurfaceHigh,
    onSurfaceVariant = WeftColors.TextSecondary,
    outline = WeftColors.Outline,
    error = WeftColors.Danger,
    onError = WeftColors.TextPrimary,
)

private val WeftTypography = Typography().let { base ->
    base.copy(
        displayLarge = WeftType.Display,
        headlineMedium = WeftType.Headline,
        titleLarge = WeftType.Title,
        titleMedium = WeftType.Title,
        bodyLarge = WeftType.Body,
        bodyMedium = WeftType.Body,
        labelLarge = WeftType.Label,
        labelMedium = WeftType.Label,
    )
}

@Composable
fun WeftTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WeftColorScheme,
        typography = WeftTypography,
        content = content,
    )
}
