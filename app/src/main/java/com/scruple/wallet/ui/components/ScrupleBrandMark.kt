package com.scruple.wallet.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.scruple.wallet.R
import com.scruple.wallet.ui.theme.scrupleColors

/**
 * Circular Scruple mark (`#78A47B` sage disc with white `℈` apothecary glyph).
 */
@Composable
fun ScrupleIconMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_scruple_icon),
        contentDescription = "Scruple",
        contentScale = ContentScale.Fit,
        modifier = modifier.size(size),
    )
}

/**
 * Full horizontal Scruple wordmark (`ic_scruple_logo_dark` in dark theme, `ic_scruple_logo` in light).
 */
@Composable
fun ScrupleWordmark(
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
) {
    val resId = if (MaterialTheme.scrupleColors.isDark) {
        R.drawable.ic_scruple_logo_dark
    } else {
        R.drawable.ic_scruple_logo
    }
    Image(
        painter = painterResource(id = resId),
        contentDescription = "Scruple",
        contentScale = ContentScale.FillHeight,
        modifier = modifier.height(height),
    )
}
