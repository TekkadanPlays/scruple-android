package com.scruple.wallet.ui.node

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.components.EmptyState
import com.scruple.wallet.ui.components.MonoAddressRow
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.SegmentedTabs
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.truncateMiddle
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

/**
 * Minimal mobile Node Manager & Settings dashboard following `gui-spec.md`.
 */
@Composable
fun NodeScreen(
    state: NodeUiState = NodeUiState(),
    actions: NodeActions = NodeActions(),
    modifier: Modifier = Modifier,
) {
    var showProfileSheet by rememberSaveable { mutableStateOf(false) }
    var editingProfileDraft by remember { mutableStateOf<NodeProfileDraft?>(null) }
    var showAddPeerSheet by rememberSaveable { mutableStateOf(false) }
    var knownPeersExpanded by rememberSaveable { mutableStateOf(false) }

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
                    text = "Node",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                val network = state.activeProfile?.network
                if (network != null) {
                    StatusPill(text = network.label, tone = networkTone(network))
                }
            }
        }

        // 0. 1-Tap Network Switcher (Mainnet | Testnet | Devnet)
        item(key = "network_switcher") {
            val activeNetwork = state.activeProfile?.network ?: NodeNetworkBadge.MAINNET
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs)) {
                SectionHeader(title = "Network")
                SegmentedTabs(
                    options = NodeNetworkBadge.entries.map { it.displayName },
                    selectedIndex = activeNetwork.ordinal,
                    onSelect = { idx -> actions.onSelectNetwork(NodeNetworkBadge.entries[idx]) },
                )
            }
        }

        // 1. Active Node Profile Hero Card
        item(key = "hero") {
            ActiveNodeHeroCard(
                state = state,
                onSwitchOrEdit = {
                    editingProfileDraft = null
                    showProfileSheet = true
                },
                onAddProfile = {
                    editingProfileDraft = NodeProfileDraft()
                    showProfileSheet = true
                },
                onSyncNow = actions.onSyncNow,
                onRestartEmbeddedNode = actions.onRestartEmbeddedNode,
            )
        }

        // 2. Chain Overview Card
        item(key = "chain_overview") {
            ChainOverviewCard(state = state, onSyncNow = actions.onSyncNow)
        }

        // 3. 3-Way Segmented Sub-Views: Blocks | Mempool | Peers
        item(key = "subtabs") {
            SegmentedTabs(
                options = NodeSubTab.entries.map { it.label },
                selectedIndex = state.selectedTab.ordinal,
                onSelect = { idx -> actions.onSelectTab(NodeSubTab.entries[idx]) },
            )
        }

        item(key = "subtab_content") {
            when (state.selectedTab) {
                NodeSubTab.BLOCKS -> BlocksSectionCard(blocks = state.recentBlocks)
                NodeSubTab.MEMPOOL -> MempoolSectionCard(
                    mempoolCount = state.mempoolCount,
                    mempoolBytes = state.mempoolBytes,
                    feeTiers = state.feeTiers,
                    txs = state.mempoolTxs,
                )
                NodeSubTab.PEERS -> PeersSectionCard(
                    activePeers = state.activePeers,
                    knownPeers = state.knownPeers,
                    bannedIps = state.bannedIps,
                    knownPeersExpanded = knownPeersExpanded,
                    onToggleKnownPeers = { knownPeersExpanded = !knownPeersExpanded },
                    onOpenAddPeer = { showAddPeerSheet = true },
                    onUnban = actions.onUnbanPeer,
                )
            }
        }

        // 4. App Settings Card (Theme + Screen-Capture Protection)
        item(key = "settings") {
            AppSettingsCard(
                themeOption = state.themeOption,
                screenCaptureProtectionEnabled = state.screenCaptureProtectionEnabled,
                onThemeChanged = actions.onThemeChanged,
                onScreenCaptureProtectionChanged = actions.onScreenCaptureProtectionChanged,
            )
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
        }
    }

    if (showProfileSheet) {
        NodeProfileBottomSheet(
            profiles = state.profiles,
            initialDraft = editingProfileDraft,
            isTestingConnection = state.isTestingConnection,
            testConnectionResult = state.testConnectionResult,
            onDismiss = {
                showProfileSheet = false
                editingProfileDraft = null
            },
            onSwitchProfile = { id ->
                actions.onSwitchProfile(id)
                showProfileSheet = false
            },
            onEditProfile = { profile ->
                editingProfileDraft = NodeProfileDraft(
                    id = profile.id,
                    name = profile.name,
                    rpcUrl = profile.rpcUrl,
                    cookieToken = profile.cookieToken,
                    network = profile.network,
                    isEmbedded = profile.isEmbedded,
                )
            },
            onNewProfile = {
                editingProfileDraft = NodeProfileDraft()
            },
            onDeleteProfile = actions.onDeleteProfile,
            onTestProfile = actions.onTestProfile,
            onSaveProfile = { draft ->
                actions.onSaveProfile(draft)
                showProfileSheet = false
                editingProfileDraft = null
            },
        )
    }

    if (showAddPeerSheet) {
        AddPeerBottomSheet(
            onDismiss = { showAddPeerSheet = false },
            onAddPeer = { peer ->
                actions.onAddPeer(peer)
                showAddPeerSheet = false
            },
        )
    }
}

@Composable
private fun ActiveNodeHeroCard(
    state: NodeUiState,
    onSwitchOrEdit: () -> Unit,
    onAddProfile: () -> Unit,
    onSyncNow: () -> Unit,
    onRestartEmbeddedNode: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    val profile = state.activeProfile
    val isEmbedded = state.isEmbeddedNode || profile?.isEmbedded == true

    val (statusLabel, statusTone, showDot) = if (isEmbedded && state.isEmbeddedStarting) {
        Triple("STARTING", StatusTone.INFO, true)
    } else {
        when (state.connectionStatus) {
            NodeConnectionBadge.CONNECTED -> Triple(state.connectionStatus.label, StatusTone.POSITIVE, true)
            NodeConnectionBadge.SYNCING -> Triple(state.connectionStatus.label, StatusTone.WARNING, true)
            NodeConnectionBadge.CONNECTING -> Triple(state.connectionStatus.label, StatusTone.INFO, true)
            NodeConnectionBadge.DISCONNECTED -> Triple(state.connectionStatus.label, StatusTone.MUTED, false)
            NodeConnectionBadge.ERROR -> Triple(state.connectionStatus.label, StatusTone.NEGATIVE, true)
        }
    }

    ScrupleCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(
                    text = statusLabel,
                    tone = statusTone,
                    leadingDot = showDot,
                )
                if (isEmbedded) {
                    StatusPill(
                        text = "ON-PHONE",
                        tone = StatusTone.PRIMARY,
                        icon = Icons.Outlined.PhoneAndroid,
                    )
                }
            }
            if (state.latencyMs != null && state.connectionStatus == NodeConnectionBadge.CONNECTED && !state.isEmbeddedStarting) {
                Text(
                    text = "${state.latencyMs} ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.positive,
                )
            }
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Text(
            text = profile?.name ?: "No Active Node Profile",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.xs))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = profile?.rpcUrl ?: "Configure a remote or local Scruple JSON-RPC node.",
                style = if (profile != null) ScrupleTextStyles.monoData else MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (profile?.hasCookieAuth == true || isEmbedded) {
                StatusPill(
                    text = if (isEmbedded) "Auto Cookie" else "Cookie",
                    tone = StatusTone.MUTED,
                    icon = Icons.Outlined.Lock,
                )
            }
        }

        // Embedded on-phone node startup / status bar
        if (isEmbedded && (state.isEmbeddedStarting || !state.embeddedNodeStatus.isNullOrBlank())) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(ScrupleRadius.md))
                    .background(
                        (if (state.isEmbeddedStarting) semantic.info else MaterialTheme.colorScheme.primary)
                            .copy(alpha = ScrupleColors.BadgeTintAlpha),
                    )
                    .padding(ScrupleSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isEmbeddedStarting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = semantic.info,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.PhoneAndroid,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = state.embeddedNodeStatus
                        ?: if (state.isEmbeddedStarting) "Starting on-phone node…" else "On-Phone Node running",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isEmbeddedStarting) semantic.info else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // Plaintext non-loopback HTTP warning banner
        if (profile?.showPlaintextHttpWarning == true) {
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
                    text = "Plaintext HTTP over a non-loopback host. Prefer HTTPS or an encrypted VPN/Tailscale tunnel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.warning,
                )
            }
        }

        // Error message banner (suppressed while embedded node is booting)
        if (!state.errorMessage.isNullOrBlank() && !(isEmbedded && state.isEmbeddedStarting)) {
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
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.negative,
                )
            }
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.md))

        // Quick Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            OutlinedButton(
                onClick = onSwitchOrEdit,
                shape = RoundedCornerShape(ScrupleRadius.md),
                contentPadding = PaddingValues(horizontal = ScrupleSpacing.sm),
                modifier = Modifier
                    .weight(1.05f)
                    .height(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                Text("Profiles", maxLines = 1)
            }

            if (isEmbedded) {
                OutlinedButton(
                    onClick = onRestartEmbeddedNode,
                    enabled = !state.isEmbeddedStarting,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    contentPadding = PaddingValues(horizontal = ScrupleSpacing.sm),
                    modifier = Modifier
                        .weight(1.0f)
                        .height(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Restart", maxLines = 1)
                }
            } else {
                OutlinedButton(
                    onClick = onAddProfile,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    contentPadding = PaddingValues(horizontal = ScrupleSpacing.sm),
                    modifier = Modifier
                        .weight(0.95f)
                        .height(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Add", maxLines = 1)
                }
            }

            Button(
                onClick = onSyncNow,
                enabled = !state.isSyncingNow && !state.isEmbeddedStarting && profile != null,
                shape = RoundedCornerShape(ScrupleRadius.md),
                contentPadding = PaddingValues(horizontal = ScrupleSpacing.sm),
                modifier = Modifier
                    .weight(1.1f)
                    .height(44.dp),
            ) {
                if (state.isSyncingNow) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(ScrupleSpacing.xs))
                    Text("Sync Now", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ChainOverviewCard(
    state: NodeUiState,
    onSyncNow: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    ScrupleCard {
        SectionHeader(
            title = "Chain Overview",
            trailingContent = {
                StatusPill(text = state.storageModeLabel, tone = StatusTone.MUTED)
            },
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        // Chain & Header Heights
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "CHAIN HEIGHT",
                    style = ScrupleTextStyles.sectionEyebrow,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "#${formatInt(state.chainHeight)}",
                    style = MaterialTheme.typography.headlineSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "HEADERS",
                    style = ScrupleTextStyles.sectionEyebrow,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "#${formatInt(state.headerHeight)}",
                    style = MaterialTheme.typography.headlineSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Sync Progress Bar
        if (state.headerHeight > 0L) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            LinearProgressIndicator(
                progress = { state.syncProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(ScrupleRadius.pill)),
                color = if (state.syncProgress >= 1f) semantic.positive else semantic.warning,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Spacer(modifier = Modifier.height(ScrupleSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (state.syncProgress >= 1f) {
                        "Fully synced"
                    } else {
                        "Syncing ${(state.syncProgress * 100f).toInt()}%"
                    },
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = if (state.syncProgress >= 1f) semantic.positive else semantic.warning,
                )
                Text(
                    text = "Target ${state.nextTargetBitsHex} · ${formatInt(state.utxoCount.toLong())} UTXOs",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (state.tipHashHex.isNotBlank() || state.genesisHashHex.isNotBlank() || state.epoch0SeedHex.isNotBlank()) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            HorizontalDivider(color = semantic.hairline)
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

            if (state.tipHashHex.isNotBlank()) {
                MonoAddressRow(
                    address = state.tipHashHex,
                    label = "Tip Hash",
                    truncateKeep = 10,
                )
            }
            if (state.genesisHashHex.isNotBlank()) {
                MonoAddressRow(
                    address = state.genesisHashHex,
                    label = "Genesis Hash",
                    truncateKeep = 10,
                )
            }
            if (state.epoch0SeedHex.isNotBlank()) {
                MonoAddressRow(
                    address = state.epoch0SeedHex,
                    label = "Epoch-0 RandomX Seed",
                    truncateKeep = 10,
                )
            }
        } else if (state.connectionStatus == NodeConnectionBadge.DISCONNECTED) {
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
            TextButton(
                onClick = onSyncNow,
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("Connect a node to inspect chainstate & genesis")
            }
        }
    }
}

@Composable
private fun BlocksSectionCard(blocks: List<NodeBlockItemUi>) {
    val semantic = MaterialTheme.scrupleColors

    ScrupleCard {
        SectionHeader(
            title = "Recent Blocks",
            trailingContent = {
                StatusPill(text = "${blocks.size} shown", tone = StatusTone.MUTED)
            },
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        if (blocks.isEmpty()) {
            EmptyState(
                title = "No blocks loaded",
                description = "Sync with a Scruple node to view recent confirmed blocks.",
                icon = Icons.Outlined.Dns,
            )
        } else {
            blocks.forEachIndexed { idx, block ->
                if (idx > 0) {
                    HorizontalDivider(
                        color = semantic.hairline,
                        modifier = Modifier.padding(vertical = ScrupleSpacing.sm),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "#${formatInt(block.height)}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold).tabular(),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = truncateMiddle(block.hashHex, keep = 8),
                                style = ScrupleTextStyles.monoData,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = formatTimestamp(block.timestampEpochSecs),
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "${block.txCount} tx${if (block.txCount == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = formatBytes(block.sizeBytes.toLong()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MempoolSectionCard(
    mempoolCount: Int,
    mempoolBytes: Long,
    feeTiers: NodeFeeTiersUi,
    txs: List<NodeMempoolTxItemUi>,
) {
    val semantic = MaterialTheme.scrupleColors

    Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sectionGap)) {
        ScrupleCard {
            SectionHeader(
                title = "Mempool & Fee Tiers",
                trailingContent = {
                    StatusPill(
                        text = "$mempoolCount tx · ${formatBytes(mempoolBytes)}",
                        tone = if (mempoolCount > 0) StatusTone.INFO else StatusTone.MUTED,
                    )
                },
            )
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                FeeTierTile(
                    label = "MIN",
                    rate = "${feeTiers.minGrPerByte} gr/B",
                    modifier = Modifier.weight(1f),
                )
                FeeTierTile(
                    label = "NORMAL",
                    rate = "${feeTiers.normalGrPerByte} gr/B",
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                FeeTierTile(
                    label = "PRIORITY",
                    rate = "${feeTiers.priorityGrPerByte} gr/B",
                    accentColor = semantic.warning,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        ScrupleCard {
            SectionHeader(title = "Pending Transactions")
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

            if (txs.isEmpty()) {
                Text(
                    text = "Mempool is empty (minimum relay fee 1 gr/B).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                txs.forEachIndexed { idx, tx ->
                    if (idx > 0) {
                        HorizontalDivider(
                            color = semantic.hairline,
                            modifier = Modifier.padding(vertical = ScrupleSpacing.sm),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = truncateMiddle(tx.txidHex, keep = 10),
                                style = ScrupleTextStyles.monoData,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${tx.inputCount} in → ${tx.outputCount} out · ${formatBytes(tx.sizeBytes.toLong())}",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = String.format(Locale.US, "%.1f gr/B", tx.feePerByte),
                                style = MaterialTheme.typography.labelLarge.tabular(),
                                color = semantic.warning,
                            )
                            Text(
                                text = "${formatInt(tx.feeGrains)} gr",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeeTierTile(
    label: String,
    rate: String,
    modifier: Modifier = Modifier,
    accentColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(ScrupleRadius.md))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(ScrupleSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = ScrupleTextStyles.sectionEyebrow,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = rate,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold).tabular(),
            color = accentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun PeersSectionCard(
    activePeers: List<NodePeerItemUi>,
    knownPeers: List<String>,
    bannedIps: List<NodeBanItemUi>,
    knownPeersExpanded: Boolean,
    onToggleKnownPeers: () -> Unit,
    onOpenAddPeer: () -> Unit,
    onUnban: (String) -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sectionGap)) {
        ScrupleCard {
            SectionHeader(
                title = "Active Peers (${activePeers.size})",
                actionLabel = "+ Add Peer",
                onAction = onOpenAddPeer,
            )
            Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

            if (activePeers.isEmpty()) {
                EmptyState(
                    title = "No connected peers",
                    description = "Add a peer by host:port or wait for DNS seed discovery.",
                    primaryActionLabel = "Add Peer",
                    onPrimaryAction = onOpenAddPeer,
                )
            } else {
                activePeers.forEachIndexed { idx, peer ->
                    if (idx > 0) {
                        HorizontalDivider(
                            color = semantic.hairline,
                            modifier = Modifier.padding(vertical = ScrupleSpacing.sm),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPill(
                                    text = if (peer.isOutbound) "OUT" else "IN",
                                    tone = if (peer.isOutbound) StatusTone.INFO else StatusTone.PRIMARY,
                                )
                                Text(
                                    text = peer.address,
                                    style = ScrupleTextStyles.monoData,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val rttText = peer.rttMs?.let { "${it}ms" } ?: "—"
                            Text(
                                text = "#${formatInt(peer.bestHeight)} · RTT $rttText · up ${formatDuration(peer.connectedSecs)}",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusPill(
                            text = "${peer.misbehaviorScore}/100",
                            tone = if (peer.misbehaviorScore >= 50) StatusTone.WARNING else StatusTone.POSITIVE,
                        )
                    }
                }
            }
        }

        // Collapsible Known Peers
        if (knownPeers.isNotEmpty()) {
            ScrupleCard(contentPadding = PaddingValues(0.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleKnownPeers)
                        .padding(ScrupleSpacing.cardPadding),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "KNOWN PEER BOOK (${knownPeers.size})",
                        style = ScrupleTextStyles.sectionEyebrow,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector = if (knownPeersExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(visible = knownPeersExpanded) {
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
                        knownPeers.forEach { addr ->
                            Text(
                                text = addr,
                                style = ScrupleTextStyles.monoData,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Banned IPs List
        if (bannedIps.isNotEmpty()) {
            ScrupleCard {
                SectionHeader(
                    title = "Ban List",
                    trailingContent = {
                        StatusPill(text = "${bannedIps.size} banned", tone = StatusTone.NEGATIVE)
                    },
                )
                Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

                bannedIps.forEachIndexed { idx, ban ->
                    if (idx > 0) {
                        HorizontalDivider(
                            color = semantic.hairline,
                            modifier = Modifier.padding(vertical = ScrupleSpacing.sm),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = ban.ip,
                                style = ScrupleTextStyles.monoData,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${ban.reason} · ${formatDuration(ban.remainingSecs)} left",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { onUnban(ban.ip) }) {
                            Text("Unban", color = semantic.negative)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppSettingsCard(
    themeOption: ThemeOption,
    screenCaptureProtectionEnabled: Boolean,
    onThemeChanged: (ThemeOption) -> Unit,
    onScreenCaptureProtectionChanged: (Boolean) -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    ScrupleCard {
        SectionHeader(title = "Appearance & Security")
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Text(
            text = "Theme",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        SegmentedTabs(
            options = ThemeOption.entries.map { it.label },
            selectedIndex = themeOption.ordinal,
            onSelect = { idx -> onThemeChanged(ThemeOption.entries[idx]) },
        )

        Spacer(modifier = Modifier.height(ScrupleSpacing.md))
        HorizontalDivider(color = semantic.hairline)
        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Screen-Capture Protection",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Blocks screenshots & app-switcher previews on backup, unlock, and key screens (FLAG_SECURE).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = screenCaptureProtectionEnabled,
                onCheckedChange = onScreenCaptureProtectionChanged,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodeProfileBottomSheet(
    profiles: List<NodeProfileItemUi>,
    initialDraft: NodeProfileDraft?,
    isTestingConnection: Boolean,
    testConnectionResult: String?,
    onDismiss: () -> Unit,
    onSwitchProfile: (String) -> Unit,
    onEditProfile: (NodeProfileItemUi) -> Unit,
    onNewProfile: () -> Unit,
    onDeleteProfile: (String) -> Unit,
    onTestProfile: (NodeProfileDraft) -> Unit,
    onSaveProfile: (NodeProfileDraft) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = MaterialTheme.scrupleColors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = semantic.surfaceElevated,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = ScrupleSpacing.screenHorizontal)
                .padding(bottom = ScrupleSpacing.lg)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            if (initialDraft == null) {
                // Profile Switcher view
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Node Profiles",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(onClick = onNewProfile) {
                        Text("+ New Profile")
                    }
                }
                HorizontalDivider(color = semantic.hairline)

                if (profiles.isEmpty()) {
                    EmptyState(
                        title = "No saved node profiles",
                        description = "Add your Scruple RPC node endpoint and cookie token.",
                        primaryActionLabel = "Add Node Profile",
                        onPrimaryAction = onNewProfile,
                    )
                } else {
                    profiles.forEach { profile ->
                        ScrupleCard(
                            onClick = { onSwitchProfile(profile.id) },
                            borderColor = if (profile.isActive) MaterialTheme.colorScheme.primary else semantic.hairline,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = profile.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        StatusPill(
                                            text = profile.network.label,
                                            tone = networkTone(profile.network),
                                        )
                                        if (profile.isEmbedded) {
                                            StatusPill(
                                                text = "ON-PHONE",
                                                tone = StatusTone.PRIMARY,
                                            )
                                        }
                                    }
                                    Text(
                                        text = profile.rpcUrl,
                                        style = ScrupleTextStyles.monoData,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (profile.isActive) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = "Active",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(onClick = { onEditProfile(profile) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Edit profile",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    if (!profile.isActive) {
                                        IconButton(onClick = { onDeleteProfile(profile.id) }) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete profile",
                                                tint = semantic.negative,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Add / Edit Profile form
                var isEmbedded by remember(initialDraft) { mutableStateOf(initialDraft.isEmbedded) }
                var name by remember(initialDraft) { mutableStateOf(initialDraft.name) }
                var rpcUrl by remember(initialDraft) { mutableStateOf(initialDraft.rpcUrl) }
                var cookieToken by remember(initialDraft) { mutableStateOf(initialDraft.cookieToken) }
                var network by remember(initialDraft) { mutableStateOf(initialDraft.network) }

                Text(
                    text = if (initialDraft.id == null) "Add Node Profile" else "Edit Node Profile",
                    style = MaterialTheme.typography.titleLarge,
                )
                HorizontalDivider(color = semantic.hairline)

                Text(
                    text = "Node Mode",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                )
                SegmentedTabs(
                    options = listOf("On-Phone Node", "Remote RPC"),
                    selectedIndex = if (isEmbedded) 0 else 1,
                    onSelect = { idx ->
                        val nextEmbedded = idx == 0
                        if (nextEmbedded != isEmbedded) {
                            isEmbedded = nextEmbedded
                            if (nextEmbedded) {
                                rpcUrl = "http://127.0.0.1:${network.defaultRpcPort}"
                                cookieToken = ""
                                if (name.isBlank()) {
                                    name = "On-Phone ${network.displayName}"
                                }
                            }
                        }
                    },
                )

                Text(
                    text = "Network",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                )
                SegmentedTabs(
                    options = NodeNetworkBadge.entries.map { it.displayName },
                    selectedIndex = network.ordinal,
                    onSelect = { idx ->
                        val nextNetwork = NodeNetworkBadge.entries[idx]
                        if (nextNetwork != network) {
                            rpcUrl = if (isEmbedded) {
                                "http://127.0.0.1:${nextNetwork.defaultRpcPort}"
                            } else {
                                swapDefaultRpcPort(rpcUrl, network, nextNetwork)
                            }
                            if (isEmbedded && name == "On-Phone ${network.displayName}") {
                                name = "On-Phone ${nextNetwork.displayName}"
                            }
                            network = nextNetwork
                        }
                    },
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Profile Name") },
                    placeholder = {
                        Text(
                            if (isEmbedded) {
                                "On-Phone ${network.displayName}"
                            } else {
                                "Home ${network.displayName} Node"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (isEmbedded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(ScrupleRadius.md))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(ScrupleSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PhoneAndroid,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Runs a pruned Scruple full node directly on your phone (127.0.0.1:${network.defaultRpcPort}). RPC cookie authentication is managed automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = rpcUrl,
                        onValueChange = { rpcUrl = it },
                        label = { Text("RPC Endpoint URL") },
                        placeholder = { Text("https://node.home.arpa:${network.defaultRpcPort}") },
                        singleLine = true,
                        textStyle = ScrupleTextStyles.monoData,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = cookieToken,
                        onValueChange = { cookieToken = it },
                        label = { Text("RPC Cookie / Auth Token") },
                        placeholder = { Text("64-char hex from <data-dir>/.cookie") },
                        singleLine = true,
                        textStyle = ScrupleTextStyles.monoData,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (!testConnectionResult.isNullOrBlank()) {
                    Text(
                        text = testConnectionResult,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                val effectiveName = name.trim().ifBlank {
                    if (isEmbedded) "On-Phone ${network.displayName}" else ""
                }
                val effectiveRpcUrl = if (isEmbedded) {
                    "http://127.0.0.1:${network.defaultRpcPort}"
                } else {
                    rpcUrl.trim()
                }
                val currentDraft = NodeProfileDraft(
                    id = initialDraft.id,
                    name = effectiveName,
                    rpcUrl = effectiveRpcUrl,
                    cookieToken = if (isEmbedded) "" else cookieToken.trim(),
                    network = network,
                    isEmbedded = isEmbedded,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    if (!isEmbedded) {
                        OutlinedButton(
                            onClick = { onTestProfile(currentDraft) },
                            enabled = !isTestingConnection && currentDraft.rpcUrl.isNotBlank(),
                            shape = RoundedCornerShape(ScrupleRadius.md),
                            modifier = Modifier
                                .weight(1f)
                                .height(ScrupleSpacing.minTouchTarget),
                        ) {
                            if (isTestingConnection) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Test")
                            }
                        }
                    }
                    Button(
                        onClick = { onSaveProfile(currentDraft) },
                        enabled = currentDraft.name.isNotBlank() && currentDraft.rpcUrl.isNotBlank(),
                        shape = RoundedCornerShape(ScrupleRadius.md),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(ScrupleSpacing.minTouchTarget),
                    ) {
                        Text(if (isEmbedded) "Save On-Phone Node" else "Save Profile")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPeerBottomSheet(
    onDismiss: () -> Unit,
    onAddPeer: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = MaterialTheme.scrupleColors
    var peerAddress by rememberSaveable { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = semantic.surfaceElevated,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = ScrupleSpacing.screenHorizontal)
                .padding(bottom = ScrupleSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            Text(
                text = "Add Peer",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Connect explicitly to a Scruple P2P node (bypasses /16 subnet diversity limits).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = peerAddress,
                onValueChange = { peerAddress = it },
                label = { Text("Peer Address (host:port)") },
                placeholder = { Text("192.168.1.10:28333") },
                singleLine = true,
                textStyle = ScrupleTextStyles.monoData,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onAddPeer(peerAddress.trim()) },
                    enabled = peerAddress.trim().contains(":"),
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Text("Connect & Sync")
                }
            }
        }
    }
}

private fun networkTone(network: NodeNetworkBadge): StatusTone = when (network) {
    NodeNetworkBadge.MAINNET -> StatusTone.PRIMARY
    NodeNetworkBadge.TESTNET -> StatusTone.WARNING
    NodeNetworkBadge.DEVNET -> StatusTone.INFO
}

internal fun swapDefaultRpcPort(
    rpcUrl: String,
    fromNetwork: NodeNetworkBadge,
    toNetwork: NodeNetworkBadge,
): String {
    if (rpcUrl.isBlank() || fromNetwork.defaultRpcPort == toNetwork.defaultRpcPort) {
        return rpcUrl
    }
    val oldPort = ":${fromNetwork.defaultRpcPort}"
    val newPort = ":${toNetwork.defaultRpcPort}"
    return when {
        rpcUrl.endsWith(oldPort) -> rpcUrl.removeSuffix(oldPort) + newPort
        rpcUrl.contains("$oldPort/") -> rpcUrl.replaceFirst("$oldPort/", "$newPort/")
        else -> rpcUrl
    }
}

private fun formatInt(value: Long): String =
    NumberFormat.getIntegerInstance(Locale.US).format(value)

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000L -> String.format(Locale.US, "%.2f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

private fun formatDuration(secs: Long): String = when {
    secs >= 3600L -> "${secs / 3600L}h ${(secs % 3600L) / 60L}m"
    secs >= 60L -> "${secs / 60L}m ${secs % 60L}s"
    else -> "${secs}s"
}

private fun formatTimestamp(epochSecs: Long): String {
    if (epochSecs <= 0L) return "—"
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    return fmt.format(Date(epochSecs * 1000L))
}
