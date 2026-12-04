package com.scruple.wallet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

private val DarkColorScheme = darkColorScheme(
    primary = ScrupleColors.BrandSage,
    onPrimary = ScrupleColors.DarkOnPrimary,
    primaryContainer = ScrupleColors.BrandForestInk,
    onPrimaryContainer = ScrupleColors.DarkOnSurface,
    secondary = ScrupleColors.BrandSage,
    onSecondary = ScrupleColors.DarkOnPrimary,
    secondaryContainer = ScrupleColors.BrandSage.copy(alpha = 0.16f),
    onSecondaryContainer = ScrupleColors.BrandSage,
    tertiary = ScrupleColors.MinedDark,
    onTertiary = ScrupleColors.DarkOnPrimary,
    background = ScrupleColors.DarkBackground,
    onBackground = ScrupleColors.DarkOnSurface,
    surface = ScrupleColors.DarkSurface,
    onSurface = ScrupleColors.DarkOnSurface,
    surfaceVariant = ScrupleColors.DarkSurfaceVariant,
    onSurfaceVariant = ScrupleColors.DarkOnSurfaceVariant,
    surfaceContainerLowest = ScrupleColors.DarkBackground,
    surfaceContainerLow = ScrupleColors.DarkSurface,
    surfaceContainer = ScrupleColors.DarkSurfaceElevated,
    surfaceContainerHigh = ScrupleColors.DarkSurfaceVariant,
    surfaceContainerHighest = ScrupleColors.DarkSurfaceVariant,
    outline = ScrupleColors.DarkOutlineStrong,
    outlineVariant = ScrupleColors.DarkOutline,
    error = ScrupleColors.NegativeDark,
    onError = ScrupleColors.DarkOnPrimary,
    errorContainer = ScrupleColors.DangerContainerDark,
    onErrorContainer = ScrupleColors.NegativeDark,
)

private val LightColorScheme = lightColorScheme(
    primary = ScrupleColors.BrandSageLight,
    onPrimary = ScrupleColors.LightOnPrimary,
    primaryContainer = ScrupleColors.BrandSage.copy(alpha = 0.20f),
    onPrimaryContainer = ScrupleColors.BrandForestInk,
    secondary = ScrupleColors.BrandSageLight,
    onSecondary = ScrupleColors.LightOnPrimary,
    secondaryContainer = ScrupleColors.BrandSage.copy(alpha = 0.20f),
    onSecondaryContainer = ScrupleColors.BrandForestInk,
    tertiary = ScrupleColors.MinedLight,
    onTertiary = ScrupleColors.LightOnPrimary,
    background = ScrupleColors.LightBackground,
    onBackground = ScrupleColors.LightOnSurface,
    surface = ScrupleColors.LightSurface,
    onSurface = ScrupleColors.LightOnSurface,
    surfaceVariant = ScrupleColors.LightSurfaceVariant,
    onSurfaceVariant = ScrupleColors.LightOnSurfaceVariant,
    surfaceContainerLowest = ScrupleColors.LightSurface,
    surfaceContainerLow = ScrupleColors.LightBackground,
    surfaceContainer = ScrupleColors.LightSurfaceElevated,
    surfaceContainerHigh = ScrupleColors.LightSurfaceVariant,
    surfaceContainerHighest = ScrupleColors.LightSurfaceVariant,
    outline = ScrupleColors.LightOutlineStrong,
    outlineVariant = ScrupleColors.LightOutline,
    error = ScrupleColors.NegativeLight,
    onError = ScrupleColors.LightOnPrimary,
    errorContainer = ScrupleColors.DangerContainerLight,
    onErrorContainer = ScrupleColors.NegativeLight,
)

/**
 * Convenience accessor for theme-aware semantic colors (`positive`, `negative`, `warning`,
 * `mined`, `info`, `frozen`, `muted`, `hairline`, etc.).
 */
val MaterialTheme.scrupleColors: ScrupleSemanticColors
    @Composable
    @ReadOnlyComposable
    get() = LocalScrupleSemanticColors.current

@Composable
fun ScrupleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semanticColors = if (darkTheme) DarkScrupleSemanticColors else LightScrupleSemanticColors

    CompositionLocalProvider(
        LocalScrupleSemanticColors provides semanticColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ScrupleTypography,
            shapes = ScrupleShapes,
            content = content,
        )
    }
}
