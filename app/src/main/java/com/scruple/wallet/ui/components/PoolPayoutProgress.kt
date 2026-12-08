package com.scruple.wallet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.theme.ScrupleColors
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.monoTabular
import com.scruple.wallet.ui.theme.scrupleColors
import java.util.Locale

/**
 * Displays progress toward a pool's minimum batch payout threshold (`min_payout_grains`)
 * and reassures sub-threshold miners that unpaid balances remain safely credited until met.
 */
@Composable
fun PoolPayoutRequirementBanner(
    pendingGrains: Long,
    minPayoutGrains: Long,
    modifier: Modifier = Modifier,
) {
    if (minPayoutGrains <= 0L) return

    val semantic = MaterialTheme.scrupleColors
    val safePending = pendingGrains.coerceAtLeast(0L)
    val ratio = (safePending.toDouble() / minPayoutGrains.toDouble()).coerceIn(0.0, 1.0)
    val progress = ratio.toFloat()
    val pctText = String.format(Locale.US, "%.0f%%", ratio * 100.0)
    val minXsl = formatGrainsToXsl(minPayoutGrains)
    val pendingXsl = formatGrainsToXsl(safePending)
    val remainingXsl = formatGrainsToXsl((minPayoutGrains - safePending).coerceAtLeast(0L))
    val thresholdMet = safePending >= minPayoutGrains

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MIN PAYOUT THRESHOLD",
                style = ScrupleTextStyles.sectionEyebrow,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "$pendingXsl / $minXsl XSL ($pctText)",
                style = MaterialTheme.typography.labelMedium.monoTabular(),
                color = when {
                    thresholdMet -> semantic.positive
                    safePending > 0L -> semantic.warning
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(ScrupleRadius.pill)),
            color = if (thresholdMet) semantic.positive else semantic.warning,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )

        when {
            thresholdMet -> {
                Text(
                    text = "Minimum payout threshold ($minXsl XSL) met — queued for the pool's next matured batch payout.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.positive,
                )
            }
            safePending > 0L -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(ScrupleRadius.md))
                        .background(semantic.warning.copy(alpha = ScrupleColors.BadgeTintAlpha))
                        .padding(ScrupleSpacing.sm),
                ) {
                    Text(
                        text = "Below $minXsl XSL minimum payout ($remainingXsl XSL more needed). Unpaid balances stay safely credited to your address on the pool and pay out automatically once you reach $minXsl XSL.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            else -> {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = "Minimum batch payout: $minXsl XSL. Shares below $minXsl XSL stay credited on the pool and roll over until your pending balance reaches $minXsl XSL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
