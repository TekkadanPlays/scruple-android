package com.scruple.wallet.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.scruple.wallet.R
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular
import kotlin.math.abs

const val GRAINS_PER_SCRUPLE: Long = 100_000_000L
const val SCRUPLE_SYMBOL: String = "℈"
const val SCRUPLE_TICKER: String = "XSL"

/**
 * Format grains as decimal XSL matching Rust `fmt_xsl`:
 * whole numbers format as `<whole>.00`; fractional values strip trailing zeros up to 8 decimals.
 */
fun formatGrainsToXsl(grains: Long): String {
    val safe = if (grains < 0) 0L else grains
    val whole = safe / GRAINS_PER_SCRUPLE
    val frac = safe % GRAINS_PER_SCRUPLE
    return if (frac == 0L) {
        "$whole.00"
    } else {
        val fracPadded = frac.toString().padStart(8, '0').trimEnd('0')
        "$whole.$fracPadded"
    }
}

/**
 * Format signed net grains matching Rust `fmt_xsl_signed` (without duplicating currency symbol).
 */
fun formatSignedGrainsNumber(netGrains: Long): Pair<String, String> {
    val sign = if (netGrains < 0L) "-" else "+"
    val magnitude = if (netGrains == Long.MIN_VALUE) Long.MAX_VALUE else abs(netGrains)
    return sign to formatGrainsToXsl(magnitude)
}

/**
 * Formats integer grain count with thousands separators for subtitle readouts.
 */
fun formatGrainsCount(grains: Long): String {
    val sign = if (grains < 0L) "-" else ""
    val digits = abs(grains).toString()
    val grouped = buildString(digits.length + digits.length / 3) {
        digits.forEachIndexed { idx, c ->
            val rem = digits.length - idx
            if (idx > 0 && rem % 3 == 0) append(',')
            append(c)
        }
    }
    return "$sign$grouped"
}

/**
 * Vector rendering of the Scruple `℈` (U+2108) glyph so it never renders as a missing-font box
 * across Android devices and API levels.
 */
@Composable
fun ScrupleGlyphIcon(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    Icon(
        painter = painterResource(id = R.drawable.ic_scruple_glyph),
        contentDescription = SCRUPLE_SYMBOL,
        tint = tint,
        modifier = modifier.size(size),
    )
}

/**
 * Displays a Scruple amount with crisp vector `℈` glyph, tabular numerals (`tnum`),
 * and optional muted `XSL` (or `grains`) unit suffix.
 */
@Composable
fun AmountText(
    grains: Long,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = MaterialTheme.colorScheme.onSurface,
    showTicker: Boolean = true,
    showGrains: Boolean = false,
    tickerColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    glyphColor: Color = color,
) {
    val tabularStyle = style.tabular()
    val glyphSize = textUnitToGlyphDp(tabularStyle.fontSize)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!showGrains) {
            ScrupleGlyphIcon(
                size = glyphSize,
                tint = glyphColor,
            )
            Text(
                text = formatGrainsToXsl(grains),
                style = tabularStyle,
                color = color,
                maxLines = 1,
            )
            if (showTicker) {
                Text(
                    text = SCRUPLE_TICKER,
                    style = tabularStyle.copy(
                        fontSize = if (tabularStyle.fontSize.isSpecified) {
                            tabularStyle.fontSize * 0.62f
                        } else {
                            MaterialTheme.typography.labelMedium.fontSize
                        },
                    ),
                    color = tickerColor,
                    maxLines = 1,
                )
            }
        } else {
            Text(
                text = formatGrainsCount(grains),
                style = tabularStyle,
                color = color,
                maxLines = 1,
            )
            if (showTicker) {
                Text(
                    text = "grains",
                    style = MaterialTheme.typography.bodySmall,
                    color = tickerColor,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Displays a signed net transaction movement (`+℈1.00 XSL` / `-℈0.4 XSL`) using semantic
 * positive/negative/muted colors and tabular numerals.
 */
@Composable
fun SignedAmountText(
    netGrains: Long,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleSmall,
    showTicker: Boolean = true,
    colorOverride: Color? = null,
) {
    val semantic = MaterialTheme.scrupleColors
    val resolvedColor = colorOverride ?: when {
        netGrains > 0L -> semantic.positive
        netGrains < 0L -> semantic.negative
        else -> semantic.muted
    }
    val tabularStyle = style.tabular()
    val (sign, formatted) = formatSignedGrainsNumber(netGrains)
    val glyphSize = textUnitToGlyphDp(tabularStyle.fontSize)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = sign,
            style = tabularStyle,
            color = resolvedColor,
            maxLines = 1,
        )
        ScrupleGlyphIcon(
            size = glyphSize,
            tint = resolvedColor,
        )
        Text(
            text = formatted,
            style = tabularStyle,
            color = resolvedColor,
            maxLines = 1,
        )
        if (showTicker) {
            Text(
                text = " $SCRUPLE_TICKER",
                style = MaterialTheme.typography.labelSmall,
                color = resolvedColor.copy(alpha = 0.78f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun textUnitToGlyphDp(fontSize: TextUnit): Dp {
    if (!fontSize.isSpecified) return 16.dp
    return with(LocalDensity.current) { (fontSize.toPx() * 0.92f).toDp() }
}
