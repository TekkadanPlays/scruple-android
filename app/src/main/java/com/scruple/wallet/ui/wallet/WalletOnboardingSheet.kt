package com.scruple.wallet.ui.wallet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.SegmentedTabs
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.formatGrainsToXsl
import com.scruple.wallet.ui.theme.ScrupleColors
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleStroke
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletOnboardingSheet(
    mode: WalletSheetMode,
    activeWallet: WalletSummaryUi?,
    wallets: List<WalletSummaryUi>,
    onboarding: WalletOnboardingUiState,
    actions: WalletActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    networkLabel: String = "MAINNET",
    pendingOutgoingGrains: Long = 0L,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = {
            // Backup sheet requires explicit acknowledgement so users never accidentally dismiss their phrase
            if (mode != WalletSheetMode.BACKUP) onDismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = MaterialTheme.scrupleColors.surfaceElevated,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        WalletOnboardingContent(
            mode = mode,
            activeWallet = activeWallet,
            wallets = wallets,
            onboarding = onboarding,
            actions = actions,
            onDismiss = onDismiss,
            networkLabel = networkLabel,
            pendingOutgoingGrains = pendingOutgoingGrains,
        )
    }
}

@Composable
fun WalletOnboardingContent(
    mode: WalletSheetMode,
    activeWallet: WalletSummaryUi?,
    wallets: List<WalletSummaryUi>,
    onboarding: WalletOnboardingUiState,
    actions: WalletActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    networkLabel: String = "MAINNET",
    pendingOutgoingGrains: Long = 0L,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScrupleSpacing.screenHorizontal)
            .padding(bottom = ScrupleSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
    ) {
        when (mode) {
            WalletSheetMode.SWITCHER -> WalletSwitcherSection(
                activeWallet = activeWallet,
                wallets = wallets,
                pendingOutgoingGrains = pendingOutgoingGrains,
                actions = actions,
                onDismiss = onDismiss,
            )
            WalletSheetMode.UNLOCK -> WalletUnlockSection(
                onboarding = onboarding,
                actions = actions,
                onDismiss = onDismiss,
            )
            WalletSheetMode.CREATE -> CreateWalletByoeSection(
                onboarding = onboarding,
                networkLabel = networkLabel,
                actions = actions,
                onDismiss = onDismiss,
            )
            WalletSheetMode.BACKUP -> BackupMnemonicSection(
                onboarding = onboarding,
                onConfirmed = actions::onBackupConfirmed,
            )
            WalletSheetMode.RECOVER -> RecoverWalletSection(
                onboarding = onboarding,
                networkLabel = networkLabel,
                actions = actions,
                onDismiss = onDismiss,
            )
            WalletSheetMode.ENCRYPT -> EncryptWalletSection(
                onboarding = onboarding,
                actions = actions,
                onDismiss = onDismiss,
            )
            WalletSheetMode.DELETE -> DeleteWalletSection(
                onboarding = onboarding,
                actions = actions,
                onDismiss = onDismiss,
            )
            else -> Unit
        }
    }
}

@Composable
private fun SheetHeaderRow(
    title: String,
    subtitle: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onDismiss != null) {
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WalletSwitcherSection(
    activeWallet: WalletSummaryUi?,
    wallets: List<WalletSummaryUi>,
    pendingOutgoingGrains: Long,
    actions: WalletActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    var advancedExpanded by remember(activeWallet?.id) { mutableStateOf(false) }

    SheetHeaderRow(
        title = "Wallets",
        subtitle = "Switch, create, recover, or manage encrypted HD wallets",
        onDismiss = onDismiss,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        Button(
            onClick = { actions.onOpenSheet(WalletSheetMode.CREATE) },
            shape = CircleShape,
            modifier = Modifier
                .weight(1f)
                .height(46.dp),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.size(6.dp))
            Text("New (BYOE)")
        }
        OutlinedButton(
            onClick = { actions.onOpenSheet(WalletSheetMode.RECOVER) },
            shape = CircleShape,
            border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
            modifier = Modifier
                .weight(1f)
                .height(46.dp),
        ) {
            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.size(6.dp))
            Text("Recover")
        }
    }

    if (wallets.isNotEmpty()) {
        SectionHeader(title = "Saved Wallets (${wallets.size})")
        ScrupleCard(contentPadding = PaddingValues(0.dp)) {
            wallets.forEachIndexed { idx, w ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onSelectWallet(w) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (w.isEncrypted) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                        contentDescription = null,
                        tint = if (w.isEncrypted) semantic.positive else semantic.muted,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = w.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${w.receiveKeyCount} recv · ${w.changeKeyCount} change" +
                                if (w.isEncrypted) " · encrypted" else " · plaintext",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (w.isActive) {
                        StatusPill(text = "Active", tone = StatusTone.POSITIVE, icon = Icons.Outlined.Check)
                    }
                }
                if (idx < wallets.lastIndex) {
                    HorizontalDivider(color = semantic.hairline, modifier = Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }

    if (activeWallet != null) {
        SectionHeader(title = "Active Wallet Actions")
        ScrupleCard(contentPadding = PaddingValues(0.dp)) {
            WalletActionRow(
                icon = Icons.Outlined.Refresh,
                label = "Rescan UTXOs (gap limit 20)",
                onClick = actions::onRescanWallet,
            )
            HorizontalDivider(color = semantic.hairline, modifier = Modifier.padding(horizontal = 14.dp))
            if (activeWallet.isEncrypted) {
                WalletActionRow(
                    icon = Icons.Outlined.Lock,
                    label = "Lock Wallet",
                    onClick = actions::onLockWallet,
                )
            } else {
                WalletActionRow(
                    icon = Icons.Outlined.Security,
                    label = "Encrypt Wallet at Rest (Argon2id)",
                    onClick = { actions.onOpenSheet(WalletSheetMode.ENCRYPT) },
                )
            }
            HorizontalDivider(color = semantic.hairline, modifier = Modifier.padding(horizontal = 14.dp))
            WalletActionRow(
                icon = Icons.Outlined.Upload,
                label = "Export Desktop wallet.json",
                onClick = actions::onExportWalletJson,
            )
            HorizontalDivider(color = semantic.hairline, modifier = Modifier.padding(horizontal = 14.dp))
            WalletActionRow(
                icon = Icons.Outlined.DeleteOutline,
                label = "Delete Wallet",
                destructive = true,
                onClick = { actions.onStartDeleteWallet(activeWallet) },
            )
        }

        // Collapsible Advanced / Recovery section (tucked away from main wallet home)
        ScrupleCard(contentPadding = PaddingValues(0.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advancedExpanded = !advancedExpanded }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Advanced / Recovery",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = if (advancedExpanded) {
                        Icons.Outlined.KeyboardArrowUp
                    } else {
                        Icons.Outlined.KeyboardArrowDown
                    },
                    contentDescription = if (advancedExpanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(visible = advancedExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    HorizontalDivider(color = semantic.hairline)
                    Text(
                        text = "Only use if a sent transaction was dropped from the network mempool.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (pendingOutgoingGrains > 0L) {
                        StatusPill(
                            text = "Locked pending: ℈${formatGrainsToXsl(pendingOutgoingGrains)}",
                            tone = StatusTone.INFO,
                        )
                    } else {
                        Text(
                            text = "No pending outgoing UTXO locks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = actions::onClearPendingLocks,
                        enabled = pendingOutgoingGrains > 0L,
                        shape = CircleShape,
                        border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Clear Pending Locks")
                    }
                }
            }
        }
    }
}

@Composable
private fun WalletActionRow(
    icon: ImageVector,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (destructive) MaterialTheme.scrupleColors.negative else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@Composable
private fun WalletUnlockSection(
    onboarding: WalletOnboardingUiState,
    actions: WalletActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    var reveal by remember { mutableStateOf(false) }

    SheetHeaderRow(
        title = "Unlock Wallet",
        subtitle = onboarding.unlockTarget?.name?.let { "Enter Argon2id passphrase for '$it'" },
        onDismiss = onDismiss,
    )

    OutlinedTextField(
        value = onboarding.passphrase,
        onValueChange = actions::onOnboardingPassphraseChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Passphrase") },
        singleLine = true,
        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { reveal = !reveal }) {
                Icon(
                    imageVector = if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = "Toggle visibility",
                )
            }
        },
        shape = RoundedCornerShape(ScrupleRadius.md),
    )

    if (!onboarding.errorMessage.isNullOrBlank()) {
        Text(text = onboarding.errorMessage, style = MaterialTheme.typography.bodySmall, color = semantic.negative)
    }

    Button(
        onClick = actions::onUnlockWalletSubmit,
        enabled = onboarding.passphrase.isNotEmpty() && !onboarding.isWorking,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
    ) {
        Text(if (onboarding.isWorking) "Unlocking…" else "Unlock Wallet")
    }
}

@Composable
private fun OnboardingNetworkSelector(
    networkLabel: String,
    onSelectNetwork: (String) -> Unit,
) {
    val normalized = networkLabel.trim().uppercase().ifBlank { "MAINNET" }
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
                text = "ACTIVE NETWORK",
                style = ScrupleTextStyles.sectionEyebrow,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StatusPill(
                text = normalized,
                tone = networkLabelTone(normalized),
            )
        }
        SegmentedTabs(
            options = listOf("Mainnet", "Testnet", "Devnet"),
            selectedIndex = networkIndexFromLabel(normalized),
            onSelect = { idx -> onSelectNetwork(networkLabelFromIndex(idx)) },
        )
    }
}

@Composable
private fun CreateWalletByoeSection(
    onboarding: WalletOnboardingUiState,
    networkLabel: String,
    actions: WalletActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    SheetHeaderRow(
        title = "New Wallet (BYOE)",
        subtitle = "24-word BIP-39 SQIsign HD wallet with optional Bring-Your-Own-Entropy",
        onDismiss = onDismiss,
    )

    OnboardingNetworkSelector(
        networkLabel = networkLabel,
        onSelectNetwork = actions::onSelectNetwork,
    )

    OutlinedTextField(
        value = onboarding.walletName,
        onValueChange = actions::onOnboardingNameChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Wallet name") },
        placeholder = { Text("my-wallet") },
        singleLine = true,
        shape = RoundedCornerShape(ScrupleRadius.md),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        OutlinedTextField(
            value = onboarding.passphrase,
            onValueChange = actions::onOnboardingPassphraseChanged,
            modifier = Modifier.weight(1f),
            label = { Text("Passphrase") },
            placeholder = { Text("Optional") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(ScrupleRadius.md),
        )
        OutlinedTextField(
            value = onboarding.confirmPassphrase,
            onValueChange = actions::onOnboardingConfirmPassphraseChanged,
            modifier = Modifier.weight(1f),
            label = { Text("Confirm") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(ScrupleRadius.md),
        )
    }

    SectionHeader(title = "Entropy Source")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        ByoeSourceUi.entries.forEach { src ->
            val selected = onboarding.byoeSource == src
            Surface(
                onClick = { actions.onByoeSourceSelected(src) },
                shape = CircleShape,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                border = if (!selected) BorderStroke(ScrupleStroke.hairline, semantic.hairline) else null,
            ) {
                Text(
                    text = src.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }

    when (onboarding.byoeSource) {
        ByoeSourceUi.OS_RANDOM -> {
            Text(
                text = "Generates 256 bits of cryptographic entropy from Android SecureRandom CSPRNG.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ByoeSourceUi.DICE_ROLLS -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ('1'..'6').forEach { face ->
                    OutlinedButton(
                        onClick = { actions.onByoeAppendToken(face.toString()) },
                        contentPadding = PaddingValues(0.dp),
                        shape = RoundedCornerShape(ScrupleRadius.sm),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) {
                        Text(face.toString(), style = MaterialTheme.typography.titleSmall.tabular())
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = actions::onByoeUndo) { Text("Undo") }
                TextButton(onClick = actions::onByoeClear) { Text("Clear") }
            }
            OutlinedTextField(
                value = onboarding.byoeInput,
                onValueChange = actions::onByoeInputChanged,
                modifier = Modifier.fillMaxWidth(),
                textStyle = ScrupleTextStyles.monoData,
                placeholder = { Text("Enter dice rolls 1–6 (99+ for pure deterministic)") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(ScrupleRadius.md),
            )
        }
        ByoeSourceUi.COIN_FLIPS -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = { actions.onByoeAppendToken("H") },
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Text("Heads (H)")
                }
                OutlinedButton(
                    onClick = { actions.onByoeAppendToken("T") },
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                ) {
                    Text("Tails (T)")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = actions::onByoeUndo) { Text("Undo") }
                TextButton(onClick = actions::onByoeClear) { Text("Clear") }
            }
            OutlinedTextField(
                value = onboarding.byoeInput,
                onValueChange = actions::onByoeInputChanged,
                modifier = Modifier.fillMaxWidth(),
                textStyle = ScrupleTextStyles.monoData,
                placeholder = { Text("Enter H/T or 0/1 flips (256+ for pure deterministic)") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(ScrupleRadius.md),
            )
        }
        ByoeSourceUi.RAW_HEX -> {
            OutlinedTextField(
                value = onboarding.byoeInput,
                onValueChange = actions::onByoeInputChanged,
                modifier = Modifier.fillMaxWidth(),
                textStyle = ScrupleTextStyles.monoData,
                placeholder = { Text("64 hex characters (32 bytes / 256 bits)") },
                singleLine = true,
                shape = RoundedCornerShape(ScrupleRadius.md),
            )
        }
        ByoeSourceUi.FREEFORM_TEXT -> {
            OutlinedTextField(
                value = onboarding.byoeInput,
                onValueChange = actions::onByoeInputChanged,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("High-entropy text (32+ bytes if OS RNG mixing is off)") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(ScrupleRadius.md),
            )
        }
    }

    if (onboarding.byoeSource != ByoeSourceUi.OS_RANDOM) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Mix with OS Random (Recommended)", style = MaterialTheme.typography.titleSmall)
                if (!onboarding.mixOsRng) {
                    Text(
                        text = "Pure deterministic mode: requires full 256-bit user entropy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.warning,
                    )
                }
            }
            Switch(
                checked = onboarding.mixOsRng,
                onCheckedChange = actions::onByoeMixOsRngToggled,
            )
        }
    }

    // Live entropy progress meter
    val progress = (onboarding.byoeStatus.bits / 256.0).toFloat().coerceIn(0f, 1f)
    val barColor = when {
        !onboarding.byoeStatus.valid -> semantic.negative
        onboarding.byoeStatus.ready -> semantic.positive
        else -> semantic.info
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { progress },
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
        )
        Text(
            text = "${"%.1f".format(onboarding.byoeStatus.bits)} / 256 bits — ${onboarding.byoeStatus.message}",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = if (!onboarding.byoeStatus.valid) semantic.negative else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (!onboarding.errorMessage.isNullOrBlank()) {
        Text(text = onboarding.errorMessage, style = MaterialTheme.typography.bodySmall, color = semantic.negative)
    }

    Button(
        onClick = actions::onCreateWalletSubmit,
        enabled = onboarding.byoeStatus.ready && !onboarding.isWorking,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
    ) {
        Text(if (onboarding.isWorking) "Deriving SQIsign Keys…" else "Create Wallet")
    }
}

@Composable
private fun BackupMnemonicSection(
    onboarding: WalletOnboardingUiState,
    onConfirmed: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    var acknowledged by remember(onboarding.backupWalletName) { mutableStateOf(false) }

    SheetHeaderRow(
        title = "Backup Recovery Phrase",
        subtitle = "Write down all 24 words for '${onboarding.backupWalletName}' in exact order.",
    )

    ScrupleCard(
        containerColor = semantic.warning.copy(alpha = ScrupleColors.BadgeTintAlpha),
        borderColor = semantic.warning.copy(alpha = 0.35f),
        contentPadding = PaddingValues(12.dp),
    ) {
        Text(
            text = "Clipboard copy is disabled for security. This phrase is shown once and zeroized when closed.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.warning,
        )
    }

    // 2-column × 12-row non-selectable monospace grid (optimized for 360-412dp phone screens)
    ScrupleCard(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        borderColor = semantic.hairline,
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in 0 until 12) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
                ) {
                    val leftIdx = row
                    val rightIdx = row + 12
                    MnemonicWordCell(
                        number = leftIdx + 1,
                        word = onboarding.backupWords.getOrNull(leftIdx).orEmpty(),
                        modifier = Modifier.weight(1f),
                    )
                    MnemonicWordCell(
                        number = rightIdx + 1,
                        word = onboarding.backupWords.getOrNull(rightIdx).orEmpty(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ScrupleRadius.md))
            .clickable { acknowledged = !acknowledged }
            .padding(vertical = ScrupleSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
        Text(
            text = "I have written down all 24 recovery words offline",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }

    Button(
        onClick = onConfirmed,
        enabled = acknowledged,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
    ) {
        Text("I've Saved My Phrase")
    }
}

@Composable
private fun MnemonicWordCell(
    number: Int,
    word: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = number.toString().padStart(2, ' '),
            style = ScrupleTextStyles.monoData,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = word,
            style = ScrupleTextStyles.monoAddress.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun RecoverWalletSection(
    onboarding: WalletOnboardingUiState,
    networkLabel: String,
    actions: WalletActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    SheetHeaderRow(
        title = "Recover / Import Wallet",
        subtitle = "Restore from a 24-word BIP-39 phrase or desktop wallet.json",
        onDismiss = onDismiss,
    )

    OnboardingNetworkSelector(
        networkLabel = networkLabel,
        onSelectNetwork = actions::onSelectNetwork,
    )

    SegmentedTabs(
        options = listOf("24-Word Phrase", "Desktop wallet.json"),
        selectedIndex = if (onboarding.recoverTabJson) 1 else 0,
        onSelect = { idx -> actions.onRecoverModeChanged(idx == 1) },
    )

    OutlinedTextField(
        value = onboarding.walletName,
        onValueChange = actions::onOnboardingNameChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Wallet name") },
        placeholder = { Text("restored") },
        singleLine = true,
        shape = RoundedCornerShape(ScrupleRadius.md),
    )

    if (!onboarding.recoverTabJson) {
        val wordCount = onboarding.recoverMnemonicInput
            .trim()
            .split(Regex("\\s+"))
            .count { it.isNotEmpty() }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "24-WORD BIP-39 PHRASE",
                style = ScrupleTextStyles.sectionEyebrow,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StatusPill(
                text = "$wordCount / 24 words",
                tone = if (wordCount == 24) StatusTone.POSITIVE else StatusTone.MUTED,
            )
        }
        OutlinedTextField(
            value = onboarding.recoverMnemonicInput,
            onValueChange = actions::onRecoverMnemonicChanged,
            modifier = Modifier.fillMaxWidth(),
            textStyle = ScrupleTextStyles.monoData,
            placeholder = { Text("Enter 24 space-separated recovery words…") },
            minLines = 3,
            maxLines = 5,
            shape = RoundedCornerShape(ScrupleRadius.md),
        )
    } else {
        OutlinedTextField(
            value = onboarding.recoverJsonInput,
            onValueChange = actions::onRecoverJsonChanged,
            modifier = Modifier.fillMaxWidth(),
            textStyle = ScrupleTextStyles.monoData,
            label = { Text("Desktop wallet.json contents") },
            placeholder = { Text("{\"version\": 1, \"encrypted\": ...}") },
            minLines = 4,
            maxLines = 6,
            shape = RoundedCornerShape(ScrupleRadius.md),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        OutlinedTextField(
            value = onboarding.passphrase,
            onValueChange = actions::onOnboardingPassphraseChanged,
            modifier = Modifier.weight(1f),
            label = { Text(if (onboarding.recoverTabJson) "File passphrase" else "Passphrase") },
            placeholder = { Text("Optional") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(ScrupleRadius.md),
        )
        if (!onboarding.recoverTabJson) {
            OutlinedTextField(
                value = onboarding.confirmPassphrase,
                onValueChange = actions::onOnboardingConfirmPassphraseChanged,
                modifier = Modifier.weight(1f),
                label = { Text("Confirm") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(ScrupleRadius.md),
            )
        }
    }

    if (!onboarding.errorMessage.isNullOrBlank()) {
        Text(text = onboarding.errorMessage, style = MaterialTheme.typography.bodySmall, color = semantic.negative)
    }

    Button(
        onClick = actions::onRecoverWalletSubmit,
        enabled = !onboarding.isWorking && (
            if (onboarding.recoverTabJson) onboarding.recoverJsonInput.isNotBlank()
            else onboarding.recoverMnemonicInput.isNotBlank()
            ),
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
    ) {
        Text(if (onboarding.isWorking) "Recovering & Rescanning…" else "Recover & Rescan UTXOs")
    }
}

@Composable
private fun EncryptWalletSection(
    onboarding: WalletOnboardingUiState,
    actions: WalletActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors

    SheetHeaderRow(
        title = "Encrypt Wallet at Rest",
        subtitle = "Protects SQIsign keys and master seed with Argon2id + ChaCha20-Poly1305",
        onDismiss = onDismiss,
    )

    OutlinedTextField(
        value = onboarding.passphrase,
        onValueChange = actions::onOnboardingPassphraseChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Passphrase") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        shape = RoundedCornerShape(ScrupleRadius.md),
    )

    OutlinedTextField(
        value = onboarding.confirmPassphrase,
        onValueChange = actions::onOnboardingConfirmPassphraseChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Confirm passphrase") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        shape = RoundedCornerShape(ScrupleRadius.md),
    )

    if (!onboarding.errorMessage.isNullOrBlank()) {
        Text(text = onboarding.errorMessage, style = MaterialTheme.typography.bodySmall, color = semantic.negative)
    }

    Button(
        onClick = actions::onEncryptWalletSubmit,
        enabled = onboarding.passphrase.isNotEmpty() && !onboarding.isWorking,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
    ) {
        Text(if (onboarding.isWorking) "Encrypting…" else "Encrypt Wallet")
    }
}

@Composable
private fun DeleteWalletSection(
    onboarding: WalletOnboardingUiState,
    actions: WalletActions,
    onDismiss: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    val target = onboarding.deleteTarget

    SheetHeaderRow(
        title = "Delete Wallet?",
        subtitle = "Make sure your 24-word recovery phrase is backed up offline.",
        onDismiss = onDismiss,
    )

    ScrupleCard(
        containerColor = semantic.dangerContainer,
        borderColor = semantic.negative.copy(alpha = 0.4f),
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Permanently deletes '${target?.name ?: "wallet"}' and its local key file.",
                style = MaterialTheme.typography.bodyMedium,
                color = semantic.negative,
            )
            if (!target?.filePath.isNullOrBlank()) {
                Text(
                    text = target?.filePath.orEmpty(),
                    style = ScrupleTextStyles.monoData,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
    ) {
        OutlinedButton(
            onClick = onDismiss,
            shape = CircleShape,
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Text("Cancel")
        }
        Button(
            onClick = actions::onDeleteWalletConfirmed,
            colors = ButtonDefaults.buttonColors(
                containerColor = semantic.negative,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            shape = CircleShape,
            modifier = Modifier
                .weight(1.2f)
                .height(48.dp),
        ) {
            Text("Delete Permanently")
        }
    }
}
