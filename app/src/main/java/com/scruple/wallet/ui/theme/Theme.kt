package com.scruple.wallet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object ScrupleColors {
    val Obsidian = Color(0xFF0D0F12)
    val SlateSurface = Color(0xFF151920)
    val SlateVariant = Color(0xFF1E242E)
    val GoldAccent = Color(0xFFD4A853)
    val GoldMuted = Color(0xFF8C6E34)
    val InkLight = Color(0xFFF3F5F8)
    val InkMuted = Color(0xFF98A2B3)
    val BorderDark = Color(0xFF28303D)

    val Paper = Color(0xFFF8F9FB)
    val PaperSurface = Color(0xFFFFFFFF)
    val PaperVariant = Color(0xFFEEF1F5)
    val InkDark = Color(0xFF10141A)
    val InkSecondaryDark = Color(0xFF525E70)
}

object ScrupleSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
}

private val DarkColors = darkColorScheme(
    primary = ScrupleColors.GoldAccent,
    onPrimary = ScrupleColors.Obsidian,
    secondary = ScrupleColors.GoldMuted,
    onSecondary = ScrupleColors.InkLight,
    background = ScrupleColors.Obsidian,
    onBackground = ScrupleColors.InkLight,
    surface = ScrupleColors.SlateSurface,
    onSurface = ScrupleColors.InkLight,
    surfaceVariant = ScrupleColors.SlateVariant,
    onSurfaceVariant = ScrupleColors.InkMuted,
    outline = ScrupleColors.BorderDark,
)

private val LightColors = lightColorScheme(
    primary = ScrupleColors.GoldMuted,
    onPrimary = Color.White,
    secondary = ScrupleColors.GoldAccent,
    onSecondary = ScrupleColors.InkDark,
    background = ScrupleColors.Paper,
    onBackground = ScrupleColors.InkDark,
    surface = ScrupleColors.PaperSurface,
    onSurface = ScrupleColors.InkDark,
    surfaceVariant = ScrupleColors.PaperVariant,
    onSurfaceVariant = ScrupleColors.InkSecondaryDark,
)

val ScrupleTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        fontFeatureSettings = "tnum",
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
)

@Composable
fun ScrupleTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = ScrupleTypography,
        content = content,
    )
}
