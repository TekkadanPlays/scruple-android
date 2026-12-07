package com.scruple.wallet.ui.visualizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.formatGrainsToXsl
import com.scruple.wallet.ui.components.truncateMiddle
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.monoTabular
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular
import java.text.NumberFormat
import java.util.Locale

/**
 * Chain pulse, PoW odds radar, 60-block hashrate/LWMA cadence charts, and miner dominance
 * mirroring `scruple-gui/src/visualizer.rs`.
 */
@Composable
fun VisualizerScreen(
    state: VisualizerUiState = VisualizerUiState(),
    actions: VisualizerActions = VisualizerActions(),
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            horizontal = ScrupleSpacing.screenHorizontal,
            vertical = ScrupleSpacing.md,
        ),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sectionGap),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Visualizer",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val netNorm = state.networkLabel.trim().uppercase()
                    if (netNorm.isNotEmpty()) {
                        StatusPill(
                            text = netNorm,
                            tone = when (netNorm) {
                                "TESTNET" -> StatusTone.WARNING
                                "DEVNET" -> StatusTone.INFO
                                else -> StatusTone.PRIMARY
                            },
                        )
                    }
                    StatusPill(
                        text = state.dataSourceLabel,
                        tone = if (state.isConnectedOrPoolActive) StatusTone.POSITIVE else StatusTone.MUTED,
                        leadingDot = state.isConnectedOrPoolActive,
                    )
                    IconButton(
                        onClick = actions.onRefresh,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh analytics",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        item(key = "kpi") {
            VisualizerKpiCard(state = state)
        }

        item(key = "pulse") {
            BlockPulseCard(state = state)
        }

        item(key = "odds") {
            OddsRadarCard(state = state)
        }

        item(key = "hashrate_chart") {
            HashrateSparklineCard(state = state)
        }

        item(key = "cadence_chart") {
            CadenceChartCard(state = state)
        }

        if (state.maturityCountdowns.isNotEmpty()) {
            item(key = "maturity") {
                MaturityCountdownsCard(countdowns = state.maturityCountdowns)
            }
        }

        item(key = "dominance") {
            MinerDominanceCard(miners = state.recentMiners)
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        }
    }
}

@Composable
private fun VisualizerKpiCard(state: VisualizerUiState) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(title = "Network & PoW Telemetry")
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            KpiCell(
                label = "YOUR HASHRATE",
                value = formatHashrate(state.yourHashrateHps),
                valueColor = if (state.yourHashrateHps > 0.0) semantic.positive else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            KpiCell(
                label = "NETWORK HASHRATE",
                value = if (state.networkHashrateHps > 0.0) formatHashrate(state.networkHashrateHps) else "—",
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        HorizontalDivider(color = semantic.hairline)
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            KpiCell(
                label = "EST. TIME / BLOCK",
                value = if (state.expectedTimeToBlockSecs > 0.0) {
                    formatDurationSecs(state.expectedTimeToBlockSecs)
                } else {
                    "—"
                },
                modifier = Modifier.weight(1f),
            )
            KpiCell(
                label = "AVG CADENCE",
                value = if (state.avgBlockCadenceSecs > 0.0) {
                    String.format(Locale.US, "%.0fs / %ds", state.avgBlockCadenceSecs, state.targetBlockTimeSecs)
                } else {
                    "— / ${state.targetBlockTimeSecs}s"
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BlockPulseCard(state: VisualizerUiState) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(
            title = "Block Pulse",
            trailingContent = {
                if (state.chainHeight > 0L) {
                    StatusPill(
                        text = "#${formatInt(state.chainHeight)}",
                        tone = StatusTone.PRIMARY,
                    )
                }
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            KpiCell(
                label = "PEERS",
                value = state.connectedPeers.toString(),
                modifier = Modifier.weight(1f),
            )
            KpiCell(
                label = "MEMPOOL",
                value = "${state.mempoolLen} txs",
                subValue = "${formatCompactBytes(state.mempoolBytes)}",
                modifier = Modifier.weight(1f),
            )
            KpiCell(
                label = "LAST BLOCK",
                value = if (state.chainHeight > 0L) formatDurationSecs(state.lastBlockAgeSecs.toDouble()) else "—",
                subValue = "target ${state.targetBlockTimeSecs}s",
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        val target = state.targetBlockTimeSecs.coerceAtLeast(1L).toFloat()
        val progress = if (state.chainHeight > 0L) {
            (state.lastBlockAgeSecs.toFloat() / target).coerceIn(0f, 1f)
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(ScrupleRadius.pill)),
            color = if (state.lastBlockAgeSecs > state.targetBlockTimeSecs * 2L) semantic.warning else semantic.positive,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
    }
}

@Composable
private fun OddsRadarCard(state: VisualizerUiState) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(
            title = "Poisson Block Odds Radar",
            trailingContent = {
                StatusPill(
                    text = "Best ${PowTarget.formatDifficultyCount(state.bestDifficultyRoll)}",
                    tone = if (state.bestDifficultyRoll > 0uL) StatusTone.MINED else StatusTone.MUTED,
                )
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
            state.oddsHorizons.forEach { horizon ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = horizon.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(0.24f),
                    )
                    LinearProgressIndicator(
                        progress = { (horizon.probabilityPct / 100.0).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier
                            .weight(0.52f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(ScrupleRadius.pill)),
                        color = semantic.brand,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Text(
                        text = formatPct(horizon.probabilityPct),
                        style = MaterialTheme.typography.bodySmall.monoTabular(),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(0.24f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HashrateSparklineCard(state: VisualizerUiState) {
    val semantic = MaterialTheme.scrupleColors
    val series = state.hashrateSeries
    ScrupleCard {
        SectionHeader(
            title = "60-Block Network Hashrate",
            trailingContent = if (series.isNotEmpty()) {
                { StatusPill(text = "${series.size} blks", tone = StatusTone.MUTED) }
            } else {
                null
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        if (series.size < 2) {
            Text(
                text = "Connect to an embedded or remote Scruple RPC node to plot recent block hashrate.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val lineColor = semantic.positive
            val gridColor = semantic.hairline
            val values = series.map { it.impliedHashrateHps.coerceAtLeast(0.0) }
            val maxVal = values.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
            val minVal = values.minOrNull() ?: 0.0
            val span = (maxVal - minVal).coerceAtLeast(maxVal * 0.1).coerceAtLeast(1e-6)

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
            ) {
                val w = size.width
                val h = size.height
                for (g in 1..3) {
                    val y = h * (g / 4f)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1f,
                    )
                }

                val strokePath = Path()
                val fillPath = Path()
                values.forEachIndexed { idx, v ->
                    val x = if (values.size == 1) w / 2f else (idx.toFloat() / (values.size - 1)) * w
                    val norm = ((v - minVal) / span).toFloat().coerceIn(0f, 1f)
                    val y = h - 6.dp.toPx() - norm * (h - 12.dp.toPx())
                    if (idx == 0) {
                        strokePath.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        strokePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == values.lastIndex) {
                        fillPath.lineTo(x, h)
                        fillPath.close()
                    }
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.25f), Color.Transparent),
                    ),
                )
                drawPath(
                    path = strokePath,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            Spacer(modifier = Modifier.height(ScrupleSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "#${series.first().height}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Range ${formatHashrate(minVal)} – ${formatHashrate(maxVal)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "#${series.last().height}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CadenceChartCard(state: VisualizerUiState) {
    val semantic = MaterialTheme.scrupleColors
    val series = state.hashrateSeries
    ScrupleCard {
        SectionHeader(
            title = "Block Cadence (LWMA Target ${state.targetBlockTimeSecs}s)",
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        if (series.isEmpty()) {
            Text(
                text = "Block solve-time bars appear once header history is synced.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val targetSecs = state.targetBlockTimeSecs.coerceAtLeast(1L).toDouble()
            val maxBarSecs = maxOf(
                targetSecs * 3.0,
                series.maxOfOrNull { it.solveTimeSecs.toDouble() } ?: targetSecs,
            )
            val goodColor = semantic.positive
            val slowColor = semantic.warning
            val stallColor = semantic.negative
            val guideColor = semantic.muted

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp),
            ) {
                val w = size.width
                val h = size.height
                val barSlot = w / series.size.coerceAtLeast(1)
                val barWidth = (barSlot * 0.72f).coerceAtLeast(2f)

                series.forEachIndexed { idx, pt ->
                    val ratio = (pt.solveTimeSecs.toDouble() / maxBarSecs).toFloat().coerceIn(0.05f, 1f)
                    val barH = ratio * h
                    val color = when {
                        pt.solveTimeSecs >= state.targetBlockTimeSecs * 3L -> stallColor
                        pt.solveTimeSecs >= (state.targetBlockTimeSecs * 3L) / 2L -> slowColor
                        else -> goodColor
                    }
                    drawRect(
                        color = color,
                        topLeft = Offset(idx * barSlot + (barSlot - barWidth) / 2f, h - barH),
                        size = Size(barWidth, barH),
                    )
                }

                val targetY = h - ((targetSecs / maxBarSecs).toFloat().coerceIn(0f, 1f) * h)
                drawLine(
                    color = guideColor,
                    start = Offset(0f, targetY),
                    end = Offset(w, targetY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                )
            }
        }
    }
}

@Composable
private fun MaturityCountdownsCard(countdowns: List<MaturityCountdownUi>) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(
            title = "Coinbase Maturity Countdowns",
            trailingContent = {
                StatusPill(text = "${countdowns.size} pending", tone = StatusTone.MINED)
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs)) {
            countdowns.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Block #${item.minedHeight} · ${formatGrainsToXsl(item.amountGrains)} XSL",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Unlocks at #${item.unlockHeight} (~${formatDurationSecs(item.estimatedRemainingSecs.toDouble())})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusPill(
                        text = "${item.remainingBlocks} blks",
                        tone = StatusTone.WARNING,
                    )
                }
            }
        }
    }
}

@Composable
private fun MinerDominanceCard(miners: List<MinerDominanceUi>) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(title = "Recent Miner Dominance")
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        if (miners.isEmpty()) {
            Text(
                text = "Sample coinbase payouts appear once recent full blocks are fetched from a connected node.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                miners.forEach { miner ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = truncateMiddle(miner.address, 10),
                                style = MaterialTheme.typography.bodySmall.monoTabular(),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${miner.blockCount} blk · ${String.format(Locale.US, "%.1f%%", miner.sharePct)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (miner.sharePct / 100.0).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(ScrupleRadius.pill)),
                            color = semantic.info,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subValue: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = ScrupleTextStyles.sectionEyebrow,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold).tabular(),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subValue.isNullOrBlank()) {
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatHashrate(hps: Double): String {
    val safe = if (hps.isFinite() && hps > 0.0) hps else 0.0
    return when {
        safe >= 1_000_000.0 -> String.format(Locale.US, "%.2f MH/s", safe / 1_000_000.0)
        safe >= 1_000.0 -> String.format(Locale.US, "%.2f kH/s", safe / 1_000.0)
        safe > 0.0 -> String.format(Locale.US, "%.1f H/s", safe)
        else -> "0.00 H/s"
    }
}

private fun formatDurationSecs(secs: Double): String {
    if (!secs.isFinite() || secs <= 0.0) return "—"
    val total = secs.toLong()
    val days = total / 86_400L
    val hours = (total % 86_400L) / 3_600L
    val mins = (total % 3_600L) / 60L
    val remSecs = total % 60L
    return when {
        days > 0L -> "${days}d ${hours}h"
        hours > 0L -> "${hours}h ${mins}m"
        mins > 0L -> "${mins}m ${remSecs}s"
        else -> "${remSecs}s"
    }
}

private fun formatPct(pct: Double): String = when {
    pct <= 0.0 -> "0.00%"
    pct < 0.01 -> String.format(Locale.US, "%.4f%%", pct)
    else -> String.format(Locale.US, "%.2f%%", pct)
}

private fun formatCompactBytes(bytes: Long): String = when {
    bytes >= 1_000_000L -> String.format(Locale.US, "%.2f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

private fun formatInt(v: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(v)
