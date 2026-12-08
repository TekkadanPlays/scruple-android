package com.scruple.wallet.ui.miner

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.data.settings.SavedPoolProfile
import com.scruple.wallet.miner.MinerLogEntry
import com.scruple.wallet.miner.MinerLogLevel
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.ui.components.MonoAddressRow
import com.scruple.wallet.ui.components.PoolPayoutRequirementBanner
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.SegmentedTabs
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.formatGrainsToXsl
import com.scruple.wallet.ui.theme.ScrupleColors
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.monoTabular
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Calm, architectural RandomX Solo Miner dashboard following `gui-spec.md`.
 */
@Composable
fun MinerScreen(
    state: MinerUiState = MinerUiState(),
    actions: MinerActions = MinerActions(),
    modifier: Modifier = Modifier,
) {
    var logExpanded by rememberSaveable { mutableStateOf(false) }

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
        // Screen Header
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Mine",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val normalizedNet = state.networkLabel.trim().uppercase()
                    if (normalizedNet.isNotEmpty()) {
                        val netTone = when (normalizedNet) {
                            "TESTNET" -> StatusTone.WARNING
                            "DEVNET" -> StatusTone.INFO
                            else -> StatusTone.PRIMARY
                        }
                        StatusPill(text = normalizedNet, tone = netTone)
                    }
                    val memTag = if (state.fullMemoryActive || (!state.isRunningOrPaused && state.fullMemoryRequested)) {
                        "RandomX · 2 GB"
                    } else {
                        "RandomX · 256 MB"
                    }
                    StatusPill(
                        text = memTag,
                        tone = if (state.fullMemoryActive) StatusTone.INFO else StatusTone.MUTED,
                    )
                }
            }
        }

        // Mode Switcher: Solo Node | Pool Mining
        item(key = "mode_tabs") {
            SegmentedTabs(
                options = listOf("Solo Node", "Pool Mining"),
                selectedIndex = if (state.targetMode == MinerTargetMode.POOL) 1 else 0,
                onSelect = { idx ->
                    if (!state.isRunningOrPaused) {
                        actions.onSelectTargetMode(
                            if (idx == 1) MinerTargetMode.POOL else MinerTargetMode.SOLO,
                        )
                    }
                },
            )
        }

        // 1. Live Hashrate Hero Card
        item(key = "hero") {
            MinerHeroCard(state = state, actions = actions)
        }

        // 2. Pool Endpoints & Selection (when Pool Mining selected)
        if (state.targetMode == MinerTargetMode.POOL) {
            item(key = "pools") {
                PoolSelectorCard(state = state, actions = actions)
            }
        }

        // 3. Compact Session Stats Grid
        item(key = "stats") {
            if (state.targetMode == MinerTargetMode.POOL) {
                PoolStatsGridCard(state = state)
            } else {
                MinerStatsGridCard(state = state)
            }
        }

        // 4. Payout Address Card
        item(key = "payout") {
            MinerPayoutCard(state = state, actions = actions)
        }

        // 5. Configuration & Mobile Safety Guards
        item(key = "config") {
            MinerConfigCard(state = state, actions = actions)
        }

        // 6. Collapsible Monospace Live Event Log
        item(key = "logs") {
            MinerLogCard(
                logs = state.logs,
                expanded = logExpanded,
                onToggleExpanded = { logExpanded = !logExpanded },
            )
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        }
    }

    if (state.poolEditor.isVisible) {
        PoolEditorDialog(editor = state.poolEditor, actions = actions)
    }
}

@Composable
private fun MinerHeroCard(
    state: MinerUiState,
    actions: MinerActions,
) {
    val semantic = MaterialTheme.scrupleColors
    val (statusLabel, statusTone, showDot) = when (state.status) {
        MinerStatus.IDLE -> Triple("IDLE", StatusTone.MUTED, false)
        MinerStatus.INITIALIZING_RANDOMX -> Triple(
            if (state.targetMode == MinerTargetMode.POOL && !state.poolConnected) {
                "CONNECTING POOL"
            } else {
                "INITIALIZING RANDOMX"
            },
            StatusTone.WARNING,
            true,
        )
        MinerStatus.MINING -> Triple(
            when {
                state.targetMode == MinerTargetMode.POOL && state.poolConnected -> "MINING · POOL"
                state.targetMode == MinerTargetMode.POOL -> "CONNECTING POOL"
                state.mode == MiningMode.SINGLE_BLOCK -> "MINING 1 BLOCK"
                else -> "MINING"
            },
            StatusTone.POSITIVE,
            true,
        )
        MinerStatus.PAUSED -> Triple("PAUSED", StatusTone.INFO, false)
        MinerStatus.PAUSED_THERMAL -> Triple("PAUSED · THERMAL", StatusTone.WARNING, true)
        MinerStatus.PAUSED_BATTERY -> Triple("PAUSED · BATTERY", StatusTone.WARNING, true)
        MinerStatus.ERROR -> Triple("ERROR", StatusTone.NEGATIVE, true)
    }

    ScrupleCard {
        // Top status strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(
                text = statusLabel,
                tone = statusTone,
                leadingDot = showDot,
            )
            if (state.isRunningOrPaused) {
                StatusPill(
                    text = if (state.jitActive) "JIT Active" else "Interpreted",
                    tone = if (state.jitActive) StatusTone.PRIMARY else StatusTone.WARNING,
                )
            }
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.md))

        // Tabular H/s Hero
        Text(
            text = formatHeroHashrate(state.liveHashrateHps),
            style = ScrupleTextStyles.displayHero,
            color = if (state.status == MinerStatus.MINING) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
            },
            maxLines = 1,
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.xs))

        // Peak H/s & thread subtitle
        val subtitle = when {
            state.status == MinerStatus.INITIALIZING_RANDOMX -> {
                state.logs.lastOrNull()?.message
                    ?: if (state.fullMemoryRequested) {
                        "Preparing RandomX memory (Full 2 GB)..."
                    } else {
                        "Preparing RandomX memory (Light 256 MB)..."
                    }
            }
            state.isRunningOrPaused -> {
                val activeCount = if (state.status == MinerStatus.MINING) state.activeThreads else 0
                val modePrefix = if (state.targetMode == MinerTargetMode.POOL) {
                    val poolTitle = state.poolName.ifBlank { state.activePool?.name.orEmpty() }.ifBlank { "Pool" }
                    "$poolTitle · "
                } else {
                    ""
                }
                "${modePrefix}Peak ${formatHeroHashrate(state.peakHashrateHps)} · $activeCount/${state.maxThreads} threads active"
            }
            state.targetMode == MinerTargetMode.POOL -> {
                val pool = state.activePool
                when {
                    pool == null -> "Add any scruple-pool-v1 WebSocket URL below — no local node required."
                    !state.poolHasRewardAddress -> "Unlock a wallet or add a custom payout address on '${pool.name.ifBlank { pool.url }}'."
                    else -> "Pool: ${pool.name.ifBlank { pool.url }} · Peak ${formatHeroHashrate(state.peakHashrateHps)}"
                }
            }
            !state.walletReady && !state.nodeConnected ->
                "Unlock a wallet and connect a node to start solo mining."
            !state.walletReady ->
                "Open or unlock a wallet to derive a rotating payout address."
            !state.nodeConnected ->
                "Connect a Scruple RPC node in the Node tab to fetch block templates."
            else ->
                "Ready · Peak ${formatHeroHashrate(state.peakHashrateHps)}"
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Error callout if present
        if (state.status == MinerStatus.ERROR && !state.lastError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(ScrupleRadius.md))
                    .background(semantic.negative.copy(alpha = ScrupleColors.BadgeTintAlpha))
                    .padding(ScrupleSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = semantic.negative,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = state.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.negative,
                )
            }
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.md))

        // Primary & Secondary CTAs
        if (state.isRunningOrPaused) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                Button(
                    onClick = actions.onStop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.negative,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Stop Mining")
                }

                OutlinedButton(
                    onClick = if (state.isPaused) actions.onResume else actions.onPause,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = if (state.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text(if (state.isPaused) "Resume" else "Pause")
                }
            }
        } else if (state.targetMode == MinerTargetMode.POOL) {
            val pool = state.activePool
            if (pool == null) {
                Button(
                    onClick = actions.onOpenAddPool,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Add Pool")
                }
            } else if (!state.poolHasRewardAddress) {
                Button(
                    onClick = actions.onOpenWallet,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AccountBalanceWallet,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text(state.walletActionLabel.ifBlank { "Unlock Wallet" })
                }
            } else {
                Button(
                    onClick = actions.onStartPoolMining,
                    enabled = state.canStartMining,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Start Pool Mining")
                }
            }
        } else if (!state.walletReady) {
            Button(
                onClick = actions.onOpenWallet,
                shape = RoundedCornerShape(ScrupleRadius.md),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ScrupleSpacing.minTouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Outlined.AccountBalanceWallet,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                Text(state.walletActionLabel.ifBlank { "Unlock Wallet" })
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                Button(
                    onClick = actions.onStartContinuous,
                    enabled = state.canStartMining,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Start Mining")
                }

                OutlinedButton(
                    onClick = actions.onStartSingleBlock,
                    enabled = state.canStartMining,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Text("Mine 1 Block", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun MinerStatsGridCard(state: MinerUiState) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(title = "Session Telemetry")
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Row 1: Blocks Accepted / Found / Rejected
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            MetricCell(
                label = "FOUND",
                value = formatNumber(state.blocksFound),
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "ACCEPTED",
                value = formatNumber(state.blocksAccepted),
                valueColor = if (state.blocksAccepted > 0L) semantic.mined else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "REJECTED",
                value = formatNumber(state.blocksRejected),
                valueColor = if (state.blocksRejected > 0L) semantic.negative else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        HorizontalDivider(color = semantic.hairline)
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Row 2: Height / Difficulty / Uptime
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            MetricCell(
                label = "HEIGHT",
                value = if (state.currentHeight > 0L) "#${formatNumber(state.currentHeight)}" else "—",
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "DIFFICULTY",
                value = formatDifficulty(state.currentDifficultyWork),
                subValue = if (state.bestDifficultyRoll > 0uL) {
                    "Best ${PowTarget.formatDifficultyCount(state.bestDifficultyRoll)}"
                } else {
                    state.currentTargetBitsHex.takeIf { it != "0x00000000" }
                },
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "UPTIME",
                value = formatUptime(state.uptimeMillis),
                subValue = "${formatCompactHashes(state.totalHashes)} hashes",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PoolSelectorCard(
    state: MinerUiState,
    actions: MinerActions,
) {
    val semantic = MaterialTheme.scrupleColors
    val editable = !state.isRunningOrPaused

    ScrupleCard {
        SectionHeader(
            title = "Mining Pools (scruple-pool-v1)",
            trailingContent = {
                TextButton(
                    onClick = actions.onOpenAddPool,
                    enabled = editable,
                    contentPadding = PaddingValues(horizontal = ScrupleSpacing.sm, vertical = ScrupleSpacing.xs),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xxs))
                    Text("Add Pool")
                }
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.xs))

        if (state.savedPools.isEmpty()) {
            Text(
                text = "No pools saved yet. Add any WebSocket pool URL (ws:// or wss://) to pool-mine without running a full node on your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs)) {
                state.savedPools.forEach { pool ->
                    val isSelected = pool.id == state.activePool?.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(ScrupleRadius.md))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                            )
                            .clickable(enabled = editable) { actions.onSelectPool(pool.id) }
                            .padding(horizontal = ScrupleSpacing.sm, vertical = ScrupleSpacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSelected) {
                                Icons.Outlined.RadioButtonChecked
                            } else {
                                Icons.Outlined.RadioButtonUnchecked
                            },
                            contentDescription = if (isSelected) "Selected pool" else "Select pool",
                            tint = if (isSelected) MaterialTheme.colorScheme.primary else semantic.muted,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = pool.name.ifBlank { pool.url },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                StatusPill(
                                    text = "@${pool.worker.ifBlank { "android" }}",
                                    tone = if (isSelected) StatusTone.PRIMARY else StatusTone.MUTED,
                                )
                            }
                            Text(
                                text = pool.url,
                                style = MaterialTheme.typography.bodySmall.monoTabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (pool.customPayoutAddress.isNotBlank()) {
                                Text(
                                    text = "Custom payout: ${pool.customPayoutAddress.take(12)}…${pool.customPayoutAddress.takeLast(6)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = semantic.info,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(
                            onClick = { actions.onEditPool(pool) },
                            enabled = editable,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = "Edit pool",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        IconButton(
                            onClick = { actions.onDeletePool(pool.id) },
                            enabled = editable,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Remove pool",
                                tint = semantic.negative,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PoolStatsGridCard(state: MinerUiState) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard {
        SectionHeader(
            title = "Pool Telemetry",
            trailingContent = if (state.poolConnected && state.poolFeeBps >= 0) {
                {
                    val feePct = String.format(Locale.US, "%.2f%% fee", state.poolFeeBps / 100.0)
                    StatusPill(text = feePct, tone = StatusTone.INFO)
                }
            } else {
                null
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Row 1: Accepted Shares / Rejected Shares / Share Diff
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            MetricCell(
                label = "SHARES",
                value = state.poolAcceptedShares.toString(),
                valueColor = if (state.poolAcceptedShares > 0uL) semantic.positive else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "REJECTED",
                value = state.poolRejectedShares.toString(),
                valueColor = if (state.poolRejectedShares > 0uL) semantic.negative else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "SHARE DIFF",
                value = PowTarget.formatDifficultyCount(state.poolShareDifficulty),
                subValue = if (state.bestDifficultyRoll > 0uL) {
                    "Best ${PowTarget.formatDifficultyCount(state.bestDifficultyRoll)}"
                } else {
                    null
                },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        HorizontalDivider(color = semantic.hairline)
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Row 2: Pending XSL / Paid XSL / Pool Hashrate
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            MetricCell(
                label = "PENDING",
                value = "${formatGrainsToXsl(state.poolPendingGrains.coerceAtMost(Long.MAX_VALUE.toULong()).toLong())} XSL",
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "PAID",
                value = "${formatGrainsToXsl(state.poolPaidGrains.coerceAtMost(Long.MAX_VALUE.toULong()).toLong())} XSL",
                valueColor = if (state.poolPaidGrains > 0uL) semantic.mined else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "POOL HASH",
                value = if (state.poolHashrateHps > 0.0) formatHeroHashrate(state.poolHashrateHps) else "—",
                subValue = if (state.poolWorkers > 0) "${state.poolWorkers} workers" else null,
                modifier = Modifier.weight(1f),
            )
        }

        if (state.poolMinPayoutGrains > 0uL) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            HorizontalDivider(color = semantic.hairline)
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            PoolPayoutRequirementBanner(
                pendingGrains = state.poolPendingGrains.coerceAtMost(Long.MAX_VALUE.toULong()).toLong(),
                minPayoutGrains = state.poolMinPayoutGrains.coerceAtMost(Long.MAX_VALUE.toULong()).toLong(),
            )
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        HorizontalDivider(color = semantic.hairline)
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Row 3: Height / Blocks / Uptime
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            MetricCell(
                label = "HEIGHT",
                value = if (state.currentHeight > 0L) "#${formatNumber(state.currentHeight)}" else "—",
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "BLOCKS",
                value = formatNumber(state.blocksAccepted),
                valueColor = if (state.blocksAccepted > 0L) semantic.mined else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            MetricCell(
                label = "UPTIME",
                value = formatUptime(state.uptimeMillis),
                subValue = "${formatCompactHashes(state.totalHashes)} hashes",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PoolEditorDialog(
    editor: PoolEditorUiState,
    actions: MinerActions,
) {
    val semantic = MaterialTheme.scrupleColors
    AlertDialog(
        onDismissRequest = actions.onDismissPoolEditor,
        title = {
            Text(
                text = if (editor.editingPoolId == null) "Add Mining Pool" else "Edit Mining Pool",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                OutlinedTextField(
                    value = editor.name,
                    onValueChange = actions.onPoolEditorNameChanged,
                    label = { Text("Pool Name") },
                    placeholder = { Text("Community Mainnet Pool") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = editor.url,
                    onValueChange = actions.onPoolEditorUrlChanged,
                    label = { Text("WebSocket URL (ws:// or wss://)") },
                    placeholder = { Text("wss://pool.example.com/ws") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = editor.worker,
                    onValueChange = actions.onPoolEditorWorkerChanged,
                    label = { Text("Worker Name") },
                    placeholder = { Text("android") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = editor.customPayoutAddress,
                    onValueChange = actions.onPoolEditorCustomAddressChanged,
                    label = { Text("Custom Payout Address (optional)") },
                    placeholder = { Text("Uses unlocked wallet address if blank") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!editor.error.isNullOrBlank()) {
                    Text(
                        text = editor.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.negative,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = actions.onSavePoolEditor) {
                Text("Save Pool")
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissPoolEditor) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subValue: String? = null,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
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

@Composable
private fun MinerPayoutCard(
    state: MinerUiState,
    actions: MinerActions,
) {
    val isPool = state.targetMode == MinerTargetMode.POOL
    val hasCustomPoolAddress = isPool && !state.activePool?.customPayoutAddress.isNullOrBlank()
    ScrupleCard {
        SectionHeader(
            title = if (isPool) "Pool Payout Address" else "Rotating Payout Address",
            trailingContent = {
                StatusPill(
                    text = when {
                        hasCustomPoolAddress -> "Custom Override"
                        state.activePayoutIndex != null -> "#${state.activePayoutIndex} even"
                        else -> "Unused Even"
                    },
                    tone = if (hasCustomPoolAddress) StatusTone.INFO else StatusTone.POSITIVE,
                )
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        if (!state.activePayoutAddress.isNullOrBlank()) {
            MonoAddressRow(
                address = state.activePayoutAddress,
                truncateKeep = 12,
                onCopied = { actions.onCopyPayoutAddress(state.activePayoutAddress) },
            )
        } else {
            Text(
                text = if (isPool) {
                    "Unlock a wallet or enter a custom payout address on your active pool profile."
                } else {
                    "No payout address assigned yet — unlock a wallet to resolve the next unused even receive address."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.xs))
        Text(
            text = if (isPool) {
                "Shares accrue rewards to this address on your chosen pool. No wallet keys leave your phone."
            } else {
                "Non-burn guarantee: stopping or cancelling never burns this address. It auto-labels and rotates strictly after a mined block is accepted."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MinerConfigCard(
    state: MinerUiState,
    actions: MinerActions,
) {
    val semantic = MaterialTheme.scrupleColors
    val editable = !state.isRunningOrPaused

    ScrupleCard {
        SectionHeader(
            title = "Miner Configuration",
            trailingContent = if (!editable) {
                { StatusPill(text = "Locked while active", tone = StatusTone.MUTED) }
            } else {
                null
            },
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.md))

        // CPU Threads Slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "CPU Threads",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "${state.threads} / ${state.maxThreads}",
                style = MaterialTheme.typography.labelLarge.monoTabular(),
                color = MaterialTheme.colorScheme.primary,
            )
        }

        val maxFloat = state.maxThreads.coerceAtLeast(1).toFloat()
        Slider(
            value = state.threads.coerceIn(1, state.maxThreads.coerceAtLeast(1)).toFloat(),
            onValueChange = { actions.onThreadsChanged(it.roundToInt().coerceIn(1, state.maxThreads)) },
            valueRange = 1f..maxFloat,
            steps = (state.maxThreads - 2).coerceAtLeast(0),
            enabled = editable && state.maxThreads > 1,
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // RandomX Memory Mode
        Text(
            text = "RandomX Memory Mode",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        SegmentedTabs(
            options = listOf("Light (256 MB)", "Full (2 GB)"),
            selectedIndex = if (state.fullMemoryRequested) 1 else 0,
            onSelect = { idx ->
                if (editable) {
                    actions.onFullMemoryChanged(idx == 1)
                }
            },
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.xs))
        val ramDetail = state.deviceTotalRamGb?.let { "Device RAM: %.1f GB · ".format(it) } ?: ""
        Text(
            text = "${ramDetail}Full-Memory (~2 GB dataset) requires >= 6 GB total RAM to avoid Android OOM kills; lower-RAM devices default safely to Light Mode (~256 MB).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!state.fullMemorySupported || !state.memoryWarningReason.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(ScrupleRadius.md))
                    .background(semantic.warning.copy(alpha = ScrupleColors.BadgeTintAlpha))
                    .padding(ScrupleSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = semantic.warning,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = state.memoryWarningReason
                        ?: "Device has less than 6 GB total RAM; Full-Memory mode is gated to Light Mode.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.warning,
                )
            }
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.md))
        HorizontalDivider(color = semantic.hairline)
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Mobile Safety Guards
        GuardSwitchRow(
            icon = Icons.Outlined.Bolt,
            title = "Require Charging",
            subtitle = if (state.isCharging) "Charger connected · guard satisfied" else "Unplugged · auto-pauses until charging",
            checked = state.requireCharging,
            enabled = editable,
            onCheckedChange = actions.onRequireChargingChanged,
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.xs))

        val tempText = state.batteryTempC?.let { "%.1f°C · ".format(it) } ?: ""
        GuardSwitchRow(
            icon = Icons.Outlined.Thermostat,
            title = "Pause on Thermal Throttle",
            subtitle = "${tempText}Auto-pauses on Android SEVERE thermal status or >42°C",
            checked = state.pauseOnThermalThrottle,
            enabled = editable,
            onCheckedChange = actions.onPauseOnThermalChanged,
        )
    }
}

@Composable
private fun GuardSwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = ScrupleSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun MinerLogCard(
    logs: List<MinerLogEntry>,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    ScrupleCard(
        contentPadding = PaddingValues(0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded)
                .padding(ScrupleSpacing.cardPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "LIVE EVENT LOG",
                    style = ScrupleTextStyles.sectionEyebrow,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StatusPill(
                    text = "${logs.size}",
                    tone = StatusTone.MUTED,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "Collapse event log" else "Expand event log",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = ScrupleSpacing.cardPadding,
                        end = ScrupleSpacing.cardPadding,
                        bottom = ScrupleSpacing.cardPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
            ) {
                HorizontalDivider(color = semantic.hairline)
                Spacer(modifier = Modifier.height(ScrupleSpacing.xs))

                if (logs.isEmpty()) {
                    Text(
                        text = "No mining events recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    logs.takeLast(20).asReversed().forEach { entry ->
                        val dotColor = when (entry.level) {
                            MinerLogLevel.SUCCESS -> semantic.positive
                            MinerLogLevel.WARNING -> semantic.warning
                            MinerLogLevel.ERROR -> semantic.negative
                            MinerLogLevel.INFO -> semantic.muted
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Text(
                                text = formatLogTime(entry.timestampEpochMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodySmall.monoTabular(),
                                color = if (entry.isError) semantic.negative else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatHeroHashrate(hps: Double): String {
    val safe = if (hps.isFinite() && hps > 0.0) hps else 0.0
    return when {
        safe >= 1_000_000.0 -> String.format(Locale.US, "%.2f MH/s", safe / 1_000_000.0)
        safe >= 1_000.0 -> String.format(Locale.US, "%.2f kH/s", safe / 1_000.0)
        safe > 0.0 -> String.format(Locale.US, "%.1f H/s", safe)
        else -> "0.00 H/s"
    }
}

private fun formatUptime(uptimeMs: Long): String {
    if (uptimeMs <= 0L) return "00:00"
    val totalSecs = uptimeMs / 1000L
    val hours = totalSecs / 3600L
    val mins = (totalSecs % 3600L) / 60L
    val secs = totalSecs % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%dh %02dm", hours, mins)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

private fun formatCompactHashes(hashes: Long): String = when {
    hashes >= 1_000_000_000L -> String.format(Locale.US, "%.2fB", hashes / 1_000_000_000.0)
    hashes >= 1_000_000L -> String.format(Locale.US, "%.2fM", hashes / 1_000_000.0)
    hashes >= 1_000L -> String.format(Locale.US, "%.1fK", hashes / 1_000.0)
    else -> hashes.toString()
}

private fun formatDifficulty(workDecimal: String): String {
    val parsed = workDecimal.toLongOrNull() ?: return workDecimal.take(10)
    return when {
        parsed >= 1_000_000_000L -> String.format(Locale.US, "%.2fG", parsed / 1_000_000_000.0)
        parsed >= 1_000_000L -> String.format(Locale.US, "%.2fM", parsed / 1_000_000.0)
        parsed >= 1_000L -> String.format(Locale.US, "%.1fK", parsed / 1_000.0)
        parsed > 0L -> parsed.toString()
        else -> "—"
    }
}

private fun formatNumber(value: Long): String =
    NumberFormat.getIntegerInstance(Locale.US).format(value)

private fun formatLogTime(epochMs: Long): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    return fmt.format(Date(epochMs))
}
