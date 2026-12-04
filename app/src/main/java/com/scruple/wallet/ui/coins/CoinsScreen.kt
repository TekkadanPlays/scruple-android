package com.scruple.wallet.ui.coins

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Toll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.components.AmountText
import com.scruple.wallet.ui.components.EmptyState
import com.scruple.wallet.ui.components.MonoAddressRow
import com.scruple.wallet.ui.components.QrCodeCard
import com.scruple.wallet.ui.components.ScrupleCard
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
import com.scruple.wallet.ui.wallet.WalletActivityListRow
import com.scruple.wallet.ui.wallet.WalletHistoryKind

/**
 * Unified 4-way Coins & Ledger Hub (`Activity` | `UTXOs` | `Addresses` | `Multisig`).
 */
@Composable
fun CoinsScreen(
    state: CoinsUiState = CoinsUiState(),
    actions: CoinsActions = CoinsActions.NoOp,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.scrupleColors

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = ScrupleSpacing.md),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            // Screen header + 4-way SegmentedTabs
            Column(
                modifier = Modifier.padding(horizontal = ScrupleSpacing.screenHorizontal),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Coins & Activity",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (state.isHistoryScanning && state.activeSegment == CoinsSegment.ACTIVITY) {
                        StatusPill(text = "Syncing…", tone = StatusTone.WARNING, leadingDot = true)
                    }
                }

                SegmentedTabs(
                    options = CoinsSegment.entries.map { it.label },
                    selectedIndex = state.activeSegment.ordinal,
                    onSelect = { idx -> actions.onSelectSegment(CoinsSegment.entries[idx]) },
                )

                if (!state.statusBanner.isNullOrBlank()) {
                    val tone = if (state.statusIsError) StatusTone.NEGATIVE else StatusTone.POSITIVE
                    val col = tone.resolveColor()
                    ScrupleCard(
                        containerColor = col.copy(alpha = ScrupleColors.BadgeTintAlpha),
                        borderColor = col.copy(alpha = 0.32f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(text = state.statusBanner, style = MaterialTheme.typography.bodySmall, color = col)
                    }
                }
            }

            if (!state.walletOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = ScrupleSpacing.screenHorizontal),
                    contentAlignment = Alignment.Center,
                ) {
                    ScrupleCard {
                        EmptyState(
                            title = "No wallet unlocked",
                            description = "Open or create a wallet on the Wallet tab to inspect activity, UTXOs, addresses, and multisig vaults.",
                            icon = Icons.Outlined.Toll,
                        )
                    }
                }
            } else {
                when (state.activeSegment) {
                    CoinsSegment.ACTIVITY -> ActivitySegmentContent(
                        state = state,
                        actions = actions,
                        modifier = Modifier.weight(1f),
                    )
                    CoinsSegment.UTXOS -> UtxosSegmentContent(
                        state = state,
                        actions = actions,
                        modifier = Modifier.weight(1f),
                    )
                    CoinsSegment.ADDRESSES -> AddressesSegmentContent(
                        state = state,
                        actions = actions,
                        modifier = Modifier.weight(1f),
                    )
                    CoinsSegment.MULTISIG -> MultisigSegmentContent(
                        state = state.multisig,
                        actions = actions,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Sticky Coin Control bottom bar when UTXOs are checked
        AnimatedVisibility(
            visible = state.walletOpen &&
                state.activeSegment == CoinsSegment.UTXOS &&
                state.selectedUtxos.isNotEmpty(),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = semantic.surfaceElevated,
                border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ScrupleSpacing.screenHorizontal, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "${state.selectedUtxos.size} UTXO${if (state.selectedUtxos.size == 1) "" else "s"} selected",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        AmountText(
                            grains = state.selectedUtxoSumGrains,
                            style = MaterialTheme.typography.titleMedium,
                            color = semantic.positive,
                        )
                    }
                    Button(
                        onClick = actions::onSendSelectedUtxos,
                        shape = CircleShape,
                        modifier = Modifier.height(46.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NorthEast,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = "Send Selected",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        }
    }

    // Modals & sheets
    state.selectedTxDetail?.let { detail ->
        TxDetailSheet(
            detail = detail,
            rbfInput = state.rbfFeeRateInput,
            onRbfInputChanged = actions::onRbfFeeRateChanged,
            onBumpFee = { rate -> actions.onBumpFeeConfirm(detail.txidHex, rate) },
            onDismiss = actions::onDismissTxDetail,
        )
    }

    state.qrAddressModal?.let { addr ->
        AddressQrSheet(
            address = addr,
            onDismiss = actions::onDismissAddressQr,
        )
    }

    if (state.multisig.showCreateVaultSheet) {
        CreateMultisigVaultSheet(
            state = state.multisig,
            actions = actions,
            onDismiss = actions::onDismissCreateVaultSheet,
        )
    }

    if (state.editingLabelTargetKey != null) {
        AlertDialog(
            onDismissRequest = actions::onDismissLabelEdit,
            title = { Text(state.editingLabelTitle.ifBlank { "Edit Label" }) },
            text = {
                OutlinedTextField(
                    value = state.editingLabelDraft,
                    onValueChange = actions::onLabelDraftChanged,
                    placeholder = { Text("Enter label (blank to clear)") },
                    singleLine = true,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = actions::onCommitLabelEdit) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = actions::onDismissLabelEdit) { Text("Cancel") }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Segment 0: Activity
// ---------------------------------------------------------------------------

@Composable
private fun ActivitySegmentContent(
    state: CoinsUiState,
    actions: CoinsActions,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.scrupleColors
    val query = state.activityQuery.trim().lowercase()
    val filtered = state.activityRows.filter { row ->
        val filterOk = when (state.activityFilter) {
            ActivityFilterUi.ALL -> true
            ActivityFilterUi.RECEIVED -> row.kind == WalletHistoryKind.RECEIVED
            ActivityFilterUi.SENT -> row.kind == WalletHistoryKind.SENT
            ActivityFilterUi.MINED -> row.kind == WalletHistoryKind.MINED
            ActivityFilterUi.SELF -> row.kind == WalletHistoryKind.SELF_TRANSFER
        }
        val queryOk = query.isEmpty() ||
            row.txidHex.lowercase().contains(query) ||
            row.counterparty.lowercase().contains(query) ||
            (row.label?.lowercase()?.contains(query) == true)
        filterOk && queryOk
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = ScrupleSpacing.screenHorizontal,
            end = ScrupleSpacing.screenHorizontal,
            bottom = ScrupleSpacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "activity_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                OutlinedTextField(
                    value = state.activityQuery,
                    onValueChange = actions::onActivityQueryChanged,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search txid, address, or label") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    ActivityFilterUi.entries.forEach { filter ->
                        FilterChipPill(
                            label = filter.label,
                            selected = state.activityFilter == filter,
                            onClick = { actions.onActivityFilterSelected(filter) },
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "activity_empty") {
                ScrupleCard {
                    EmptyState(
                        title = if (state.activityRows.isEmpty()) "No transactions yet" else "No matching transactions",
                        description = if (state.activityRows.isEmpty()) {
                            "Your confirmed, mined, and pending mempool transactions will appear here."
                        } else {
                            "Try clearing the search query or switching the direction filter."
                        },
                        icon = Icons.Outlined.Toll,
                    )
                }
            }
        } else {
            item(key = "activity_card_list") {
                ScrupleCard(contentPadding = PaddingValues(0.dp)) {
                    filtered.forEachIndexed { idx, row ->
                        WalletActivityListRow(
                            row = row,
                            onClick = { actions.onOpenTxDetail(row.txidHex) },
                        )
                        if (idx < filtered.lastIndex) {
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
}

// ---------------------------------------------------------------------------
// Segment 1: UTXOs (Coin Control)
// ---------------------------------------------------------------------------

@Composable
private fun UtxosSegmentContent(
    state: CoinsUiState,
    actions: CoinsActions,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.scrupleColors
    val bottomPadding = if (state.selectedUtxos.isNotEmpty()) 96.dp else ScrupleSpacing.xl

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = ScrupleSpacing.screenHorizontal,
            end = ScrupleSpacing.screenHorizontal,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "utxo_toolbar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                    OutlinedButton(
                        onClick = actions::onSelectAllSpendable,
                        shape = CircleShape,
                        border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Select spendable", style = MaterialTheme.typography.labelMedium)
                    }
                    if (state.selectedUtxos.isNotEmpty()) {
                        TextButton(
                            onClick = actions::onClearUtxoSelection,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text("Clear", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (state.frozenUtxoCount > 0) {
                    StatusPill(
                        text = "${state.frozenUtxoCount} frozen · ℈${formatGrainsToXsl(state.frozenUtxoSumGrains)}",
                        tone = StatusTone.FROZEN,
                        icon = Icons.Outlined.AcUnit,
                    )
                }
            }
        }

        if (state.utxos.isEmpty()) {
            item(key = "utxos_empty") {
                ScrupleCard {
                    EmptyState(
                        title = "No live coins (UTXOs)",
                        description = "Receive or mine XSL to inspect, label, freeze, and control individual coins.",
                        icon = Icons.Outlined.Toll,
                    )
                }
            }
        } else {
            items(items = state.utxos, key = { it.outpointKey }) { utxo ->
                UtxoControlCard(
                    utxo = utxo,
                    onToggleSelect = { actions.onToggleUtxoSelection(utxo.outpointKey) },
                    onToggleFreeze = { actions.onToggleFreezeUtxo(utxo.outpointKey) },
                    onEditLabel = {
                        actions.onStartEditLabel(
                            key = utxo.outpointKey,
                            title = "Label UTXO ${utxo.outpointKey}",
                            currentLabel = utxo.label.orEmpty(),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun UtxoControlCard(
    utxo: UtxoItemUi,
    onToggleSelect: () -> Unit,
    onToggleFreeze: () -> Unit,
    onEditLabel: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    val amountColor = when {
        utxo.isFrozen -> semantic.frozen
        !utxo.isMature -> semantic.warning
        utxo.isPendingSpent -> semantic.info
        else -> semantic.positive
    }
    val borderColor = when {
        utxo.isSelected && utxo.isSelectable -> MaterialTheme.colorScheme.primary
        utxo.isFrozen -> semantic.frozen.copy(alpha = 0.32f)
        else -> semantic.hairline
    }

    ScrupleCard(
        borderColor = borderColor,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(
                checked = utxo.isSelected && utxo.isSelectable,
                onCheckedChange = { if (utxo.isSelectable) onToggleSelect() },
                enabled = utxo.isSelectable,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AmountText(
                        grains = utxo.amountGrains,
                        style = MaterialTheme.typography.titleMedium,
                        color = amountColor,
                        glyphColor = amountColor,
                    )
                    Text(
                        text = utxo.outpointKey,
                        style = ScrupleTextStyles.monoData,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Status badges
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (utxo.isFrozen) StatusPill("FROZEN", StatusTone.FROZEN)
                    if (utxo.isCoinbase) StatusPill("coinbase", StatusTone.MINED)
                    if (!utxo.isMature) {
                        val rem = if (utxo.confirmationsRemaining > 0L) {
                            "immature (${utxo.confirmationsRemaining} left)"
                        } else {
                            "immature"
                        }
                        StatusPill(rem, StatusTone.WARNING)
                    }
                    if (utxo.isPendingSpent) StatusPill("pending", StatusTone.INFO)
                    if (!utxo.isFrozen && utxo.isMature && !utxo.isPendingSpent && !utxo.isCoinbase) {
                        StatusPill("spendable", StatusTone.POSITIVE)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = truncateMiddle(utxo.address, 6),
                        style = ScrupleTextStyles.monoData,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }

                Row(
                    modifier = Modifier
                        .clickable(onClick = onEditLabel)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = utxo.label?.takeIf { it.isNotBlank() } ?: "Add label…",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (utxo.label.isNullOrBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(onClick = onToggleFreeze) {
                Icon(
                    imageVector = Icons.Outlined.AcUnit,
                    contentDescription = if (utxo.isFrozen) "Unfreeze coin" else "Freeze coin",
                    tint = if (utxo.isFrozen) semantic.frozen else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Segment 2: Addresses
// ---------------------------------------------------------------------------

@Composable
private fun AddressesSegmentContent(
    state: CoinsUiState,
    actions: CoinsActions,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.scrupleColors
    val recvCount = state.addresses.count { !it.isChange }
    val chgCount = state.addresses.size - recvCount
    val query = state.addressQuery.trim().lowercase()

    val filtered = state.addresses.filter { a ->
        val chainOk = when (state.addressFilter) {
            AddressFilterUi.ALL -> true
            AddressFilterUi.RECEIVE -> !a.isChange
            AddressFilterUi.CHANGE -> a.isChange
        }
        val unusedOk = !state.addressUnusedOnly || !a.isUsed
        val queryOk = query.isEmpty() ||
            a.address.lowercase().contains(query) ||
            (a.label?.lowercase()?.contains(query) == true)
        chainOk && unusedOk && queryOk
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = ScrupleSpacing.screenHorizontal,
            end = ScrupleSpacing.screenHorizontal,
            bottom = ScrupleSpacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "addresses_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$recvCount receive · $chgCount change",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = actions::onDeriveNextReceiveAddress,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.size(4.dp))
                        Text("Next Receive", style = MaterialTheme.typography.labelMedium)
                    }
                }

                OutlinedTextField(
                    value = state.addressQuery,
                    onValueChange = actions::onAddressQueryChanged,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Filter address or label") },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    AddressFilterUi.entries.forEach { f ->
                        FilterChipPill(
                            label = f.label,
                            selected = state.addressFilter == f,
                            onClick = { actions.onAddressFilterSelected(f) },
                        )
                    }
                    FilterChipPill(
                        label = "Unused only",
                        selected = state.addressUnusedOnly,
                        onClick = { actions.onAddressUnusedOnlyToggled(!state.addressUnusedOnly) },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "addresses_empty") {
                ScrupleCard {
                    EmptyState(
                        title = "No matching addresses",
                        description = "Derive a fresh receiving address or relax the active filters.",
                        icon = Icons.Outlined.Key,
                    )
                }
            }
        } else {
            items(items = filtered, key = { it.address }) { addr ->
                ScrupleCard(contentPadding = PaddingValues(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPill(
                                    text = addr.hdIndex?.let { "#$it" } ?: "legacy",
                                    tone = StatusTone.MUTED,
                                )
                                StatusPill(
                                    text = if (addr.isChange) "Change" else "Receive",
                                    tone = if (addr.isChange) StatusTone.WARNING else StatusTone.POSITIVE,
                                )
                                StatusPill(
                                    text = if (addr.isUsed) "used" else "new",
                                    tone = if (addr.isUsed) StatusTone.MUTED else StatusTone.PRIMARY,
                                )
                            }
                            AmountText(
                                grains = addr.balanceGrains,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (addr.balanceGrains > 0L) semantic.positive else semantic.muted,
                                showTicker = false,
                            )
                        }

                        MonoAddressRow(
                            address = addr.address,
                            truncateKeep = 11,
                            trailingContent = {
                                IconButton(onClick = { actions.onOpenAddressQr(addr.address) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.QrCode2,
                                        contentDescription = "Show QR",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable {
                                        actions.onStartEditLabel(
                                            key = addr.address,
                                            title = "Label address #${addr.hdIndex ?: "legacy"}",
                                            currentLabel = addr.label.orEmpty(),
                                        )
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit label",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = addr.label?.takeIf { it.isNotBlank() } ?: "Add label…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (addr.label.isNullOrBlank()) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            }
                            Text(
                                text = "${addr.utxoCount} coin${if (addr.utxoCount == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Segment 3: Native M-of-N Multisig (xsl2:) & PartialTx Cosigning
// ---------------------------------------------------------------------------

@Composable
private fun MultisigSegmentContent(
    state: MultisigUiState,
    actions: CoinsActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val semantic = MaterialTheme.scrupleColors

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = ScrupleSpacing.screenHorizontal,
            end = ScrupleSpacing.screenHorizontal,
            bottom = ScrupleSpacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
    ) {
        // 1. Vaults header + Create Vault action
        item(key = "multisig_vaults_header") {
            SectionHeader(
                title = "M-of-N Vaults (xsl2: · max 15 keys)",
                actionLabel = "+ Create Vault",
                onAction = actions::onOpenCreateVaultSheet,
            )
        }

        if (state.activeVault == null && state.vaults.isEmpty()) {
            item(key = "multisig_empty_vaults") {
                ScrupleCard {
                    EmptyState(
                        title = "No multisig vaults derived",
                        description = "Derive a native post-quantum xsl2: M-of-N SQIsign vault (up to 15 cosigners, zero Script VM).",
                        icon = Icons.Outlined.Shield,
                        primaryActionLabel = "Create xsl2: Vault",
                        onPrimaryAction = actions::onOpenCreateVaultSheet,
                    )
                }
            }
        } else {
            if (state.vaults.size > 1) {
                item(key = "multisig_vault_picker") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    ) {
                        state.vaults.forEach { v ->
                            FilterChipPill(
                                label = "${v.name} (${v.threshold}/${v.totalCosigners})",
                                selected = state.activeVault?.id == v.id,
                                onClick = { actions.onMultisigSelectVault(v) },
                            )
                        }
                    }
                }
            }

            state.activeVault?.let { vault ->
                item(key = "multisig_active_vault") {
                    ScrupleCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StatusPill(
                                        text = "${vault.threshold}-of-${vault.totalCosigners} xsl2:",
                                        tone = StatusTone.INFO,
                                        icon = Icons.Outlined.Shield,
                                    )
                                    Text(
                                        text = vault.name,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                                IconButton(onClick = actions::onMultisigRefreshVaultUtxos) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Refresh vault UTXOs",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            MonoAddressRow(
                                address = vault.vaultAddress,
                                truncateKeep = 12,
                                trailingContent = {
                                    IconButton(onClick = { actions.onOpenAddressQr(vault.vaultAddress) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.QrCode2,
                                            contentDescription = "Vault QR",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                },
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(
                                        text = "MATURE VAULT BALANCE",
                                        style = ScrupleTextStyles.sectionEyebrow,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    AmountText(
                                        grains = vault.matureBalanceGrains,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = semantic.positive,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { actions.onMultisigFundVault(vault.vaultAddress) },
                                    shape = CircleShape,
                                ) {
                                    Text("Fund Vault")
                                }
                            }

                            if (vault.utxoCount > 0) {
                                HorizontalDivider(color = semantic.hairline)
                                Text(
                                    text = "PROPOSE VAULT SPEND",
                                    style = ScrupleTextStyles.sectionEyebrow,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedTextField(
                                    value = state.proposeRecipient,
                                    onValueChange = actions::onMultisigProposeRecipientChanged,
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Recipient (xsl1 / txsl1 / xsl2)") },
                                    singleLine = true,
                                    textStyle = ScrupleTextStyles.monoData,
                                    shape = RoundedCornerShape(ScrupleRadius.md),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                                ) {
                                    OutlinedTextField(
                                        value = state.proposeAmount,
                                        onValueChange = actions::onMultisigProposeAmountChanged,
                                        modifier = Modifier.weight(1.3f),
                                        label = { Text("Amount (XSL)") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        shape = RoundedCornerShape(ScrupleRadius.md),
                                    )
                                    OutlinedTextField(
                                        value = state.proposeFeeRateGrPerByte.toString(),
                                        onValueChange = { v ->
                                            v.toLongOrNull()?.let { actions.onMultisigProposeFeeRateChanged(it.coerceAtLeast(1L)) }
                                        },
                                        modifier = Modifier.weight(0.9f),
                                        label = { Text("gr/B") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        shape = RoundedCornerShape(ScrupleRadius.md),
                                    )
                                }
                                Button(
                                    onClick = actions::onMultisigProposePartialTx,
                                    enabled = state.proposeRecipient.isNotBlank() && state.proposeAmount.isNotBlank(),
                                    shape = CircleShape,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Propose PartialTx")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Offline PartialTx Cosigning Workflow
        item(key = "multisig_cosign_section") {
            SectionHeader(title = "Cosign PartialTx (Offline JSON)")
        }

        item(key = "multisig_partial_card") {
            ScrupleCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.partialJsonInput,
                        onValueChange = actions::onMultisigPartialJsonChanged,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = ScrupleTextStyles.monoData,
                        label = { Text("PartialTx JSON") },
                        placeholder = { Text("Paste PartialTx JSON or propose a spend above…") },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(ScrupleRadius.md),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    ) {
                        OutlinedButton(
                            onClick = actions::onMultisigParsePartialJson,
                            enabled = state.partialJsonInput.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Parse JSON")
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                if (cm != null && state.partialJsonInput.isNotBlank()) {
                                    cm.setPrimaryClip(ClipData.newPlainText("PartialTx", state.partialJsonInput))
                                }
                            },
                            enabled = state.partialJsonInput.isNotBlank(),
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Copy JSON")
                        }
                    }

                    if (!state.partialError.isNullOrBlank()) {
                        Text(text = state.partialError, style = MaterialTheme.typography.bodySmall, color = semantic.negative)
                    }

                    state.partialSummary?.let { summary ->
                        HorizontalDivider(color = semantic.hairline)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("TxID", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(truncateMiddle(summary.txidHex, 10), style = ScrupleTextStyles.monoData)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("In / Out / Fee", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "℈${formatGrainsToXsl(summary.totalInGrains)} → ℈${formatGrainsToXsl(summary.totalOutGrains)} (${summary.feeGrains} gr)",
                                style = ScrupleTextStyles.monoData,
                            )
                        }

                        if (summary.progress.isNotEmpty()) {
                            Text(
                                text = "SIGNATURE PROGRESS",
                                style = ScrupleTextStyles.sectionEyebrow,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            summary.progress.forEach { prog ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StatusPill(
                                        text = "${prog.validSignatures}/${prog.requiredSignatures} sigs",
                                        tone = if (prog.isMet) StatusTone.POSITIVE else StatusTone.WARNING,
                                    )
                                    Text(
                                        text = truncateMiddle(prog.vaultAddress, 10),
                                        style = ScrupleTextStyles.monoData,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // Merge cosigner JSON
                        OutlinedTextField(
                            value = state.mergeJsonInput,
                            onValueChange = actions::onMultisigMergeJsonChanged,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = ScrupleTextStyles.monoData,
                            placeholder = { Text("Paste cosigner PartialTx JSON to merge…") },
                            singleLine = true,
                            trailingIcon = {
                                TextButton(
                                    onClick = actions::onMultisigMergeCosignerJson,
                                    enabled = state.mergeJsonInput.isNotBlank(),
                                ) {
                                    Text("Merge")
                                }
                            },
                            shape = RoundedCornerShape(ScrupleRadius.md),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                        ) {
                            OutlinedButton(
                                onClick = actions::onMultisigSignPartialTx,
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp),
                            ) {
                                Text("Sign")
                            }
                            Button(
                                onClick = actions::onMultisigFinalizeAndBroadcast,
                                enabled = summary.readyToFinalize && !state.isBusy,
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1.3f)
                                    .height(46.dp),
                            ) {
                                Text("Finalize & Send")
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Supporting Sheets & Components
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TxDetailSheet(
    detail: TxDetailUi,
    rbfInput: String,
    onRbfInputChanged: (String) -> Unit,
    onBumpFee: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val semantic = MaterialTheme.scrupleColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScrupleSpacing.screenHorizontal)
                .padding(bottom = ScrupleSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Transaction", style = MaterialTheme.typography.headlineSmall)
                    StatusPill(text = detail.kind.label, tone = detail.kind.tone)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }

            // Net movement hero
            ScrupleCard(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentPadding = PaddingValues(ScrupleSpacing.md),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SignedAmountText(
                        netGrains = detail.netAmountGrains,
                        style = MaterialTheme.typography.headlineMedium,
                        colorOverride = detail.kind.tone.resolveColor(),
                    )
                    if (!detail.confirmed) {
                        StatusPill(
                            text = "Unconfirmed · Mempool (0 conf)",
                            tone = StatusTone.WARNING,
                            leadingDot = true,
                        )
                    } else {
                        val blockLabel = if (detail.blockHeight != null) {
                            "Block #${formatGrainsCount(detail.blockHeight)} · ${detail.confirmations} confs · ${detail.timestampLabel}"
                        } else {
                            "Confirmed (pruned) · ${detail.timestampLabel}"
                        }
                        Text(
                            text = blockLabel,
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // FSS-RBF Fee Bump for unconfirmed outgoing transactions
            if (detail.canBumpFee && !detail.confirmed) {
                ScrupleCard(
                    containerColor = semantic.warning.copy(alpha = ScrupleColors.BadgeTintAlpha),
                    borderColor = semantic.warning.copy(alpha = 0.35f),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Bolt,
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Speed Up Transaction (FSS-RBF)",
                                style = MaterialTheme.typography.titleSmall,
                                color = semantic.warning,
                            )
                        }
                        Text(
                            text = "Current rate: ${detail.currentFeeRateGrPerByte} gr/B. Enter a higher fee rate to broadcast an ownership-proven fee bump.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = rbfInput,
                                onValueChange = onRbfInputChanged,
                                singleLine = true,
                                label = { Text("New gr/B") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(ScrupleRadius.md),
                                modifier = Modifier.weight(1f),
                            )
                            val parsedRate = rbfInput.trim().toLongOrNull() ?: 0L
                            Button(
                                onClick = { onBumpFee(parsedRate) },
                                enabled = parsedRate > detail.currentFeeRateGrPerByte,
                                shape = CircleShape,
                                modifier = Modifier.height(48.dp),
                            ) {
                                Text("Bump Fee")
                            }
                        }
                    }
                }
            }

            // Metadata rows
            ScrupleCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MonoAddressRow(
                        address = detail.txidHex,
                        label = "TxID",
                        truncateKeep = 12,
                    )
                    if (detail.wtxidHex.isNotBlank()) {
                        HorizontalDivider(color = semantic.hairline)
                        MonoAddressRow(
                            address = detail.wtxidHex,
                            label = "WtxID",
                            truncateKeep = 12,
                        )
                    }
                    HorizontalDivider(color = semantic.hairline)
                    DetailMetricRow("Fee", "${formatGrainsCount(detail.feeGrains)} gr (℈${formatGrainsToXsl(detail.feeGrains)})")
                    if (detail.bytes > 0) {
                        DetailMetricRow("Size", "${formatGrainsCount(detail.bytes.toLong())} bytes")
                    }
                    DetailMetricRow("Coinbase", if (detail.isCoinbase) "Yes" else "No")
                }
            }

            if (detail.walletInputs.isNotEmpty()) {
                SectionHeader(title = "Your Inputs (${detail.walletInputs.size})")
                IoListCard(items = detail.walletInputs)
            }
            if (detail.walletOutputs.isNotEmpty()) {
                val outputsTitle = if (detail.kind == WalletHistoryKind.SENT) {
                    "Returning Change / Wallet Outputs (${detail.walletOutputs.size})"
                } else {
                    "Wallet Outputs (${detail.walletOutputs.size})"
                }
                SectionHeader(title = outputsTitle)
                IoListCard(items = detail.walletOutputs)
            }
            if (detail.externalOutputs.isNotEmpty()) {
                SectionHeader(title = "External Outputs (${detail.externalOutputs.size})")
                IoListCard(items = detail.externalOutputs)
            }

            if (detail.rawHex.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Raw Tx Hex", detail.rawHex))
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Copy Raw Tx Hex")
                }
            }
        }
    }
}

@Composable
private fun DetailMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = ScrupleTextStyles.monoData, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun IoListCard(items: List<TxIoItemUi>) {
    val semantic = MaterialTheme.scrupleColors
    ScrupleCard(contentPadding = PaddingValues(0.dp)) {
        items.forEachIndexed { idx, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.idLabel, style = ScrupleTextStyles.monoData)
                    Text(
                        text = truncateMiddle(item.addressOrHash, 10),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AmountText(
                    grains = item.amountGrains,
                    style = MaterialTheme.typography.titleSmall,
                    showTicker = false,
                )
            }
            if (idx < items.lastIndex) {
                HorizontalDivider(color = semantic.hairline, modifier = Modifier.padding(horizontal = 14.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddressQrSheet(
    address: String,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = MaterialTheme.scrupleColors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = ScrupleSpacing.screenHorizontal)
                .padding(bottom = ScrupleSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            Text("Address QR", style = MaterialTheme.typography.titleLarge)
            QrCodeCard(content = address, qrSize = 220.dp)
            ScrupleCard(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                MonoAddressRow(address = address, truncateKeep = null)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateMultisigVaultSheet(
    state: MultisigUiState,
    actions: CoinsActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val parsedKeyCount = state.cosignerPubkeysInput
        .lines()
        .map { it.trim() }
        .count { it.isNotEmpty() && !it.startsWith("#") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = semantic.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScrupleSpacing.screenHorizontal)
                .padding(bottom = ScrupleSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Derive xsl2: Vault", style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }

            if (state.localCosignerKeys.isNotEmpty()) {
                val selectedKey = state.localCosignerKeys.getOrElse(state.selectedLocalKeyIndex) {
                    state.localCosignerKeys.first()
                }
                ScrupleCard(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "MY COSIGNER PUBKEY (#${selectedKey.hdIndex ?: "legacy"})",
                            style = ScrupleTextStyles.sectionEyebrow,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MonoAddressRow(
                            address = selectedKey.pubkeyHex,
                            truncateKeep = 12,
                        )
                        OutlinedButton(
                            onClick = actions::onMultisigAddLocalPubkey,
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Add My Pubkey to Vault")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Threshold (M of $parsedKeyCount, max 15)", style = MaterialTheme.typography.titleSmall)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    OutlinedButton(
                        onClick = { actions.onMultisigThresholdChanged((state.threshold - 1).coerceAtLeast(1)) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.size(36.dp),
                    ) { Text("−") }
                    Text(
                        text = state.threshold.toString(),
                        style = MaterialTheme.typography.titleMedium.tabular(),
                    )
                    OutlinedButton(
                        onClick = { actions.onMultisigThresholdChanged((state.threshold + 1).coerceAtMost(15)) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.size(36.dp),
                    ) { Text("+") }
                }
            }

            OutlinedTextField(
                value = state.cosignerPubkeysInput,
                onValueChange = actions::onMultisigPubkeysInputChanged,
                modifier = Modifier.fillMaxWidth(),
                textStyle = ScrupleTextStyles.monoData,
                label = { Text("83-byte SQIsign pubkeys (166 hex per line)") },
                minLines = 4,
                maxLines = 7,
                shape = RoundedCornerShape(ScrupleRadius.md),
            )

            if (!state.vaultError.isNullOrBlank()) {
                Text(text = state.vaultError, style = MaterialTheme.typography.bodySmall, color = semantic.negative)
            }

            Button(
                onClick = actions::onMultisigDeriveVault,
                enabled = parsedKeyCount in 1..15,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text("Derive xsl2: Vault Address")
            }
        }
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = ScrupleColors.BadgeTintAlpha)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            ScrupleStroke.hairline,
            if (selected) MaterialTheme.colorScheme.primary else semantic.hairline,
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}
