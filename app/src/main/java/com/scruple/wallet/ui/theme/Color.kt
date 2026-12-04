package com.scruple.wallet.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Brand, surface, and semantic color tokens derived from `scruple-gui` and `/assets/scruple-*.svg`.
 *
 * Dark-first forest-obsidian palette grounded in BrandSage (#78A47B) and BrandForestInk (#1E2A21),
 * paired with a refined high-contrast light palette.
 */
object ScrupleColors {
    // --- Brand identity (from /assets/scruple-icon.svg & scruple-logo.svg) ---
    val BrandSage = Color(0xFF78A47B)
    val BrandSageLight = Color(0xFF4E7A52)
    val BrandSageDim = Color(0xFF5A805D)
    val BrandForestInk = Color(0xFF1E2A21)

    // --- Forest-obsidian dark surfaces ---
    val DarkBackground = Color(0xFF0D100E)
    val DarkSurface = Color(0xFF141916)
    val DarkSurfaceVariant = Color(0xFF1B221E)
    val DarkSurfaceElevated = Color(0xFF181E1A)
    val DarkOutline = Color(0xFF252F28)
    val DarkOutlineStrong = Color(0xFF334137)
    val DarkOnPrimary = Color(0xFF0C140D)
    val DarkOnSurface = Color(0xFFEFF3F0)
    val DarkOnSurfaceVariant = Color(0xFF8E9B91)

    // --- Alabaster light surfaces ---
    val LightBackground = Color(0xFFF6F7F5)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceVariant = Color(0xFFEEF1EE)
    val LightSurfaceElevated = Color(0xFFFFFFFF)
    val LightOutline = Color(0xFFE1E6E2)
    val LightOutlineStrong = Color(0xFFC7D0C9)
    val LightOnPrimary = Color(0xFFFFFFFF)
    val LightOnSurface = BrandForestInk
    val LightOnSurfaceVariant = Color(0xFF5B675E)

    // --- Semantic palette (dark theme, extracted directly from gui/src/main.rs & snapshot.rs) ---
    val PositiveDark = Color(0xFF60CD84) // GREEN rgb(96, 205, 132)
    val NegativeDark = Color(0xFFEC6A6A) // RED rgb(236, 106, 106)
    val WarningDark = Color(0xFFE8C15A) // YELLOW rgb(232, 193, 90)
    val MinedDark = Color(0xFFF0C864) // HistoryKind::Mined rgb(240, 200, 100)
    val InfoDark = Color(0xFF6E96FF) // BLUE rgb(110, 150, 255)
    val FrozenDark = Color(0xFF60C6E0) // CYAN rgb(96, 198, 224)
    val MutedDark = Color(0xFF96969E) // MUTED rgb(150, 150, 158)
    val DangerContainerDark = Color(0xFF461E1E) // DeleteWallet button fill rgb(70, 30, 30)

    // --- Semantic palette (light theme, WCAG AA contrast on light surfaces) ---
    val PositiveLight = Color(0xFF248A49)
    val NegativeLight = Color(0xFFC83E3E)
    val WarningLight = Color(0xFFB37D16)
    val MinedLight = Color(0xFFB88214)
    val InfoLight = Color(0xFF3B63D6)
    val FrozenLight = Color(0xFF1C85A0)
    val MutedLight = Color(0xFF6A746D)
    val DangerContainerLight = Color(0xFFFCEAEA)

    /** Matches desktop `badge()` alpha (36 / 255 ≈ 14.1%). */
    const val BadgeTintAlpha: Float = 0.14f

    // --- Legacy aliases kept for source compatibility ---
    val Obsidian = DarkBackground
    val SlateSurface = DarkSurface
    val SlateVariant = DarkSurfaceVariant
    val GoldAccent = BrandSage
    val GoldMuted = BrandSageLight
    val InkLight = DarkOnSurface
    val InkMuted = DarkOnSurfaceVariant
    val BorderDark = DarkOutline
    val Paper = LightBackground
    val PaperSurface = LightSurface
    val PaperVariant = LightSurfaceVariant
    val InkDark = LightOnSurface
    val InkSecondaryDark = LightOnSurfaceVariant
}

/**
 * Theme-aware semantic colors available throughout Compose trees via `MaterialTheme.scrupleColors`.
 */
@Immutable
data class ScrupleSemanticColors(
    val brand: Color,
    val positive: Color,
    val negative: Color,
    val warning: Color,
    val mined: Color,
    val info: Color,
    val frozen: Color,
    val muted: Color,
    val dangerContainer: Color,
    val surfaceElevated: Color,
    val hairline: Color,
    val isDark: Boolean,
)

val DarkScrupleSemanticColors = ScrupleSemanticColors(
    brand = ScrupleColors.BrandSage,
    positive = ScrupleColors.PositiveDark,
    negative = ScrupleColors.NegativeDark,
    warning = ScrupleColors.WarningDark,
    mined = ScrupleColors.MinedDark,
    info = ScrupleColors.InfoDark,
    frozen = ScrupleColors.FrozenDark,
    muted = ScrupleColors.MutedDark,
    dangerContainer = ScrupleColors.DangerContainerDark,
    surfaceElevated = ScrupleColors.DarkSurfaceElevated,
    hairline = ScrupleColors.DarkOutline,
    isDark = true,
)

val LightScrupleSemanticColors = ScrupleSemanticColors(
    brand = ScrupleColors.BrandSageLight,
    positive = ScrupleColors.PositiveLight,
    negative = ScrupleColors.NegativeLight,
    warning = ScrupleColors.WarningLight,
    mined = ScrupleColors.MinedLight,
    info = ScrupleColors.InfoLight,
    frozen = ScrupleColors.FrozenLight,
    muted = ScrupleColors.MutedLight,
    dangerContainer = ScrupleColors.DangerContainerLight,
    surfaceElevated = ScrupleColors.LightSurfaceElevated,
    hairline = ScrupleColors.LightOutline,
    isDark = false,
)

val LocalScrupleSemanticColors = staticCompositionLocalOf { DarkScrupleSemanticColors }
