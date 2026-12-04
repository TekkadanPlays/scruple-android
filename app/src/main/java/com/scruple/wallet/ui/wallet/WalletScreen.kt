package com.scruple.wallet.ui.wallet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SouthWest
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.components.AmountText
import com.scruple.wallet.ui.components.EmptyState
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.ScrupleIconMark
import com.scruple.wallet.ui.components.ScrupleWordmark
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.SegmentedTabs
import com.scruple.wallet.ui.components.SignedAmountText
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.formatGrainsCount
import com.scruple.wallet.ui.components.formatGrainsToXsl
import com.scruple.wallet.ui.components.resolveColor
import com.scruple.wallet.ui.components.truncateMiddle
import com.scruple.wallet.ui.theme.ScrupleColors
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleStroke
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular

/**
 * Primary Wallet Home screen: minimal top bar, hero balance card with `℈` & tabular numerals,
 * conditional breakdown chips, Send/Receive pills, active miner status strip, and recent activity.
 */
@Composable
fun WalletScreen(
    state: WalletUiState = WalletUiState(),
    actions: WalletActions = WalletActions.NoOp,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.scrupleColors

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
        // 1. Minimal contextual top bar: Wallet switcher pill + Node sync pill
        item(key = "wallet_top_bar") {
            WalletTopBar(
                activeWallet = state.activeWallet,
                networkLabel = state.networkLabel,
                nodeStatus = state.nodeStatus,
                chainHeight = state.chainHeight,
                headerHeight = state.headerHeight,
                onWalletPillClick = { actions.onOpenSheet(WalletSheetMode.SWITCHER) },
                onNodePillClick = actions::onNavigateToNode,
            )
        }

        // Optional transient banner (status / error)
        if (!state.bannerMessage.isNullOrBlank()) {
            item(key = "wallet_banner") {
                val tone = if (state.bannerIsError) StatusTone.NEGATIVE else StatusTone.POSITIVE
                val tint = tone.resolveColor()
                ScrupleCard(
                    containerColor = tint.copy(alpha = ScrupleColors.BadgeTintAlpha),
                    borderColor = tint.copy(alpha = 0.35f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = state.bannerMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = tint,
                    )
                }
            }
        }

        // 2. Onboarding / Locked state OR Unlocked Balance Hero
        if (state.activeWallet == null) {
            item(key = "wallet_empty_onboarding") {
                WalletNoActiveCard(
                    hasExistingWallets = state.wallets.isNotEmpty(),
                    networkLabel = state.networkLabel,
                    onSelectNetwork = actions::onSelectNetwork,
                    onCreateWallet = { actions.onOpenSheet(WalletSheetMode.CREATE) },
                    onRecoverWallet = { actions.onOpenSheet(WalletSheetMode.RECOVER) },
                    onOpenSwitcher = { actions.onOpenSheet(WalletSheetMode.SWITCHER) },
                )
            }
        } else {
            item(key = "wallet_balance_hero") {
                WalletBalanceHeroCard(
                    balance = state.balance,
                    showGrains = state.showGrainsUnit,
                    onToggleUnit = actions::onToggleUnit,
                    onSendClick = { actions.onOpenSheet(WalletSheetMode.SEND) },
                    onReceiveClick = { actions.onOpenSheet(WalletSheetMode.RECEIVE) },
                    onFrozenClick = actions::onNavigateToCoinsUtxos,
                )
            }
        }

        // 3. Subtle Active Miner Banner (only while mining or initializing)
        if (state.activeMiner.isActive || state.activeMiner.isInitializing) {
            item(key = "wallet_miner_banner") {
                ActiveMinerStrip(
                    miner = state.activeMiner,
                    onOpenMiner = actions::onNavigateToMiner,
                    onStopMiner = actions::onStopMinerQuick,
                )
            }
        }

        // 4. Recent Activity preview (when wallet is unlocked)
        if (state.activeWallet != null) {
            item(key = "recent_activity_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    SectionHeader(
                        title = "Recent Activity",
                        actionLabel = if (state.recentActivity.isNotEmpty()) "See all" else null,
                        onAction = actions::onNavigateToCoinsActivity,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (state.isHistoryScanning) {
                item(key = "history_scanning_pill") {
                    StatusPill(
                        text = "Syncing chain history…",
                        tone = StatusTone.WARNING,
                        leadingDot = true,
                    )
                }
            }

            if (state.recentActivity.isEmpty()) {
                item(key = "recent_activity_empty") {
                    ScrupleCard {
                        EmptyState(
                            title = "No transactions yet",
                            description = "Receive XSL or start solo mining to see incoming coins here.",
                            icon = Icons.Outlined.AccountBalanceWallet,
                            primaryActionLabel = "Receive XSL",
                            onPrimaryAction = { actions.onOpenSheet(WalletSheetMode.RECEIVE) },
                        )
                    }
                }
            } else {
                item(key = "recent_activity_list") {
                    ScrupleCard(contentPadding = PaddingValues(0.dp)) {
                        val previewRows = state.recentActivity.take(6)
                        previewRows.forEachIndexed { index, row ->
                            WalletActivityListRow(
                                row = row,
                                onClick = { actions.onOpenTxDetail(row.txidHex) },
                            )
                            if (index < previewRows.lastIndex) {
                                HorizontalDivider(
                                    color = semantic.hairline,
                                    modifier = Modifier.padding(horizontal = ScrupleSpacing.md),
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "wallet_bottom_spacer") {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        }
    }

    // Active Modal Bottom Sheets
    when (state.activeSheet) {
        WalletSheetMode.SEND -> {
            SendSheet(
                state = state.sendState,
                actions = actions,
                onDismiss = actions::onDismissSheet,
            )
        }
        WalletSheetMode.RECEIVE -> {
            ReceiveSheet(
                state = state.receiveState,
                actions = actions,
                onDismiss = actions::onDismissSheet,
            )
        }
        WalletSheetMode.SWITCHER,
        WalletSheetMode.UNLOCK,
        WalletSheetMode.CREATE,
        WalletSheetMode.BACKUP,
        WalletSheetMode.RECOVER,
        WalletSheetMode.ENCRYPT,
        WalletSheetMode.DELETE,
        -> {
            WalletOnboardingSheet(
                mode = state.activeSheet,
                activeWallet = state.activeWallet,
                wallets = state.wallets,
                onboarding = state.onboardingState,
                actions = actions,
                onDismiss = actions::onDismissSheet,
                networkLabel = state.networkLabel,
                pendingOutgoingGrains = state.balance.pendingOutgoingGrains,
            )
        }
        WalletSheetMode.NONE -> Unit
    }
}

@Composable
private fun WalletTopBar(
    activeWallet: WalletSummaryUi?,
    networkLabel: String,
    nodeStatus: NodeStatusUi,
    chainHeight: Long,
    headerHeight: Long,
    onWalletPillClick: () -> Unit,
    onNodePillClick: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Active wallet selector pill
        Surface(
            onClick = onWalletPillClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                ScrupleIconMark(size = 24.dp)
                Text(
                    text = activeWallet?.name ?: "Scruple Wallet",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (activeWallet?.isEncrypted == true) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = "Encrypted",
                        tint = semantic.positive,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Switch wallet",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        // Node sync & full network status pill (never truncates TESTNET; stays visible while syncing)
        val normalizedNet = stateNetworkLabelOrDefault(networkLabel)
        val netTone = networkLabelTone(normalizedNet)
        val netColor = netTone.resolveColor()
        val isNonMainnet = normalizedNet != "MAINNET"
        val nodeSuffix = when {
            nodeStatus == NodeStatusUi.SYNCING && headerHeight > chainHeight ->
                "#${formatGrainsCount(chainHeight)}/${formatGrainsCount(headerHeight)}"
            nodeStatus == NodeStatusUi.CONNECTED && chainHeight > 0L ->
                "#${formatGrainsCount(chainHeight)}"
            else -> nodeStatus.label
        }
        Surface(
            onClick = onNodePillClick,
            shape = CircleShape,
            color = if (isNonMainnet) netColor.copy(alpha = ScrupleColors.BadgeTintAlpha) else MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                ScrupleStroke.hairline,
                if (isNonMainnet) netColor.copy(alpha = 0.45f) else semantic.hairline,
            ),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(nodeStatus.tone.resolveColor()),
                )
                Text(
                    text = normalizedNet,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = netColor,
                    maxLines = 1,
                )
                Text(
                    text = "· $nodeSuffix",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun stateNetworkLabelOrDefault(raw: String): String =
    raw.trim().uppercase().ifBlank { "MAINNET" }

@Composable
private fun WalletNoActiveCard(
    hasExistingWallets: Boolean,
    networkLabel: String,
    onSelectNetwork: (String) -> Unit,
    onCreateWallet: () -> Unit,
    onRecoverWallet: () -> Unit,
    onOpenSwitcher: () -> Unit,
) {
    val normalizedNet = stateNetworkLabelOrDefault(networkLabel)
    ScrupleCard(
        contentPadding = PaddingValues(ScrupleSpacing.lg),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.xs))
            ScrupleWordmark(height = 38.dp)
            Text(
                text = "Post-quantum SQIsign HD wallet, solo RandomX miner, and node manager.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "NETWORK",
                        style = ScrupleTextStyles.sectionEyebrow,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StatusPill(
                        text = normalizedNet,
                        tone = networkLabelTone(normalizedNet),
                    )
                }
                SegmentedTabs(
                    options = listOf("Mainnet", "Testnet", "Devnet"),
                    selectedIndex = networkIndexFromLabel(normalizedNet),
                    onSelect = { idx -> onSelectNetwork(networkLabelFromIndex(idx)) },
                )
            }
            Spacer(modifier = Modifier.height(ScrupleSpacing.xxs))
            if (hasExistingWallets) {
                Button(
                    onClick = onOpenSwitcher,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Text("Unlock Existing Wallet")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                Button(
                    onClick = onCreateWallet,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                ) {
                    Text("New Wallet")
                }
                OutlinedButton(
                    onClick = onRecoverWallet,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                ) {
                    Text("Recover")
                }
            }
        }
    }
}

@Composable
private fun WalletBalanceHeroCard(
    balance: BalanceBreakdownUi,
    showGrains: Boolean,
    onToggleUnit: () -> Unit,
    onSendClick: () -> Unit,
    onReceiveClick: () -> Unit,
    onFrozenClick: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    ScrupleCard(
        contentPadding = PaddingValues(ScrupleSpacing.lg),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            // Hero spendable balance (tappable to toggle XSL / grains)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(ScrupleRadius.md))
                    .clickable(onClick = onToggleUnit)
                    .padding(vertical = ScrupleSpacing.xxs),
                verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "SPENDABLE BALANCE",
                        style = ScrupleTextStyles.sectionEyebrow,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${balance.utxoCount} UTXO${if (balance.utxoCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                AmountText(
                    grains = balance.spendableGrains,
                    style = ScrupleTextStyles.displayHero,
                    color = MaterialTheme.colorScheme.onSurface,
                    glyphColor = MaterialTheme.colorScheme.primary,
                    showGrains = showGrains,
                    showTicker = true,
                )

                val subtitle = if (showGrains) {
                    "℈ ${formatGrainsToXsl(balance.spendableGrains)} XSL · tap to switch"
                } else {
                    "${formatGrainsCount(balance.spendableGrains)} grains"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (balance.unconfirmedIncomingGrains > 0L) {
                    Text(
                        text = "Est. after confirm: ℈${formatGrainsToXsl(balance.estimatedAfterConfirmGrains)} XSL",
                        style = MaterialTheme.typography.bodySmall.tabular().copy(fontWeight = FontWeight.Medium),
                        color = semantic.warning,
                    )
                }
            }

            // Conditional breakdown chips (Unconfirmed Change / Incoming / Immature / Frozen / Pending Out)
            val hasBreakdown = balance.unconfirmedIncomingGrains > 0L ||
                balance.frozenCount > 0 ||
                balance.immatureGrains > 0L ||
                balance.pendingOutgoingGrains > 0L
            if (hasBreakdown) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (balance.unconfirmedChangeGrains > 0L) {
                        StatusPill(
                            text = "Change +℈${formatGrainsToXsl(balance.unconfirmedChangeGrains)} (unconfirmed)",
                            tone = StatusTone.WARNING,
                            icon = Icons.Outlined.Schedule,
                        )
                    }
                    if (balance.unconfirmedReceivedGrains > 0L) {
                        StatusPill(
                            text = "Incoming +℈${formatGrainsToXsl(balance.unconfirmedReceivedGrains)} (unconfirmed)",
                            tone = StatusTone.POSITIVE,
                            icon = Icons.Outlined.Schedule,
                        )
                    }
                    if (balance.immatureGrains > 0L) {
                        StatusPill(
                            text = "Immature ℈${formatGrainsToXsl(balance.immatureGrains)}",
                            tone = StatusTone.WARNING,
                            icon = Icons.Outlined.Schedule,
                        )
                    }
                    if (balance.frozenCount > 0) {
                        StatusPill(
                            text = "Frozen ℈${formatGrainsToXsl(balance.frozenGrains)} (${balance.frozenCount})",
                            tone = StatusTone.FROZEN,
                            icon = Icons.Outlined.AcUnit,
                            modifier = Modifier.clickable(onClick = onFrozenClick),
                        )
                    }
                    if (balance.pendingOutgoingGrains > 0L) {
                        StatusPill(
                            text = "Pending Out ℈${formatGrainsToXsl(balance.pendingOutgoingGrains)}",
                            tone = StatusTone.INFO,
                        )
                    }
                }
            }

            // Primary pill buttons: Send & Receive
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                Button(
                    onClick = onSendClick,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NorthEast,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = "Send",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }

                OutlinedButton(
                    onClick = onReceiveClick,
                    shape = CircleShape,
                    border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SouthWest,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = "Receive",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveMinerStrip(
    miner: ActiveMinerBannerUi,
    onOpenMiner: () -> Unit,
    onStopMiner: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    val accent = if (miner.isInitializing) semantic.warning else semantic.positive

    ScrupleCard(
        onClick = onOpenMiner,
        containerColor = accent.copy(alpha = 0.08f),
        borderColor = accent.copy(alpha = 0.28f),
        contentPadding = PaddingValues(horizontal = ScrupleSpacing.md, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Column {
                    val headline = if (miner.isInitializing) {
                        "Initializing RandomX dataset…"
                    } else {
                        "Mining · ${formatGrainsCount(miner.hashrateHps)} H/s"
                    }
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = accent,
                    )
                    Text(
                        text = if (miner.statusText.isNotBlank()) {
                            miner.statusText
                        } else {
                            "${miner.blocksFoundSession} block${if (miner.blocksFoundSession == 1L) "" else "s"} found this session"
                        },
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            TextButton(
                onClick = onStopMiner,
                contentPadding = PaddingValues(horizontal = ScrupleSpacing.sm, vertical = 0.dp),
            ) {
                Text(
                    text = "Stop",
                    style = MaterialTheme.typography.labelLarge,
                    color = semantic.negative,
                )
            }
        }
    }
}

@Composable
fun WalletActivityListRow(
    row: WalletActivityRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val kindColor = row.kind.tone.resolveColor()
    val icon = when (row.kind) {
        WalletHistoryKind.MINED -> Icons.Outlined.Bolt
        WalletHistoryKind.RECEIVED -> Icons.Outlined.SouthWest
        WalletHistoryKind.SENT -> Icons.Outlined.NorthEast
        WalletHistoryKind.SELF_TRANSFER -> Icons.Outlined.SwapHoriz
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = ScrupleSpacing.md, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(kindColor.copy(alpha = ScrupleColors.BadgeTintAlpha)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = row.kind.label,
                tint = kindColor,
                modifier = Modifier.size(18.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = row.label?.takeIf { it.isNotBlank() } ?: row.kind.label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!row.confirmed) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = "Unconfirmed",
                        tone = StatusTone.WARNING,
                        leadingDot = true,
                    )
                    Text(
                        text = "0 conf",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            } else {
                val statusText = if (row.blockHeight != null) {
                    "${row.timestampLabel} · #${formatGrainsCount(row.blockHeight)}"
                } else {
                    "${row.timestampLabel} · Confirmed"
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SignedAmountText(
                netGrains = row.netAmountGrains,
                style = MaterialTheme.typography.titleSmall,
                showTicker = false,
                colorOverride = kindColor,
            )
            Text(
                text = truncateMiddle(row.txidHex, 5),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
