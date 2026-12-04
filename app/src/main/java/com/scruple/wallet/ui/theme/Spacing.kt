package com.scruple.wallet.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Spatial rhythm tokens for generous minimal whitespace across screens and sheets.
 */
object ScrupleSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp

    val screenHorizontal = 20.dp
    val sectionGap = 16.dp
    val cardPadding = 16.dp
    val minTouchTarget = 48.dp
}

/**
 * Corner radius tokens for cards, buttons, pills, and bottom sheets.
 */
object ScrupleRadius {
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val sheet = 24.dp
    val pill = 999.dp
}

/**
 * Hairline border stroke tokens.
 */
object ScrupleStroke {
    val hairline = 1.dp
    val focused = 1.5.dp
}

val ScrupleShapes = Shapes(
    small = RoundedCornerShape(ScrupleRadius.sm),
    medium = RoundedCornerShape(ScrupleRadius.md),
    large = RoundedCornerShape(ScrupleRadius.lg),
    extraLarge = RoundedCornerShape(ScrupleRadius.sheet),
)
