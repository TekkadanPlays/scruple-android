package com.scruple.wallet.ui.wallet

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.components.MonoAddressRow
import com.scruple.wallet.ui.components.QrCodeCard
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.SegmentedTabs
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.formatGrainsToXsl
import com.scruple.wallet.ui.components.truncateMiddle
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleStroke
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveSheet(
    state: ReceiveUiState,
    actions: WalletActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = MaterialTheme.scrupleColors.surfaceElevated,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
    ) {
        ReceiveSheetContent(
            state = state,
            actions = actions,
            onClose = onDismiss,
        )
    }
}

/**
 * Reusable body of the Receive flow (next unused even HD address, high-contrast QR,
 * Bech32m vs legacy toggle, label editor, and recent/change address selector).
 */
@Composable
fun ReceiveSheetContent(
    state: ReceiveUiState,
    actions: WalletActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val semantic = MaterialTheme.scrupleColors
    var copiedBanner by remember(state.activeAddress) { mutableStateOf(false) }

    LaunchedEffect(copiedBanner) {
        if (copiedBanner) {
            delay(1_800L)
            copiedBanner = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScrupleSpacing.screenHorizontal)
            .padding(bottom = ScrupleSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                Text(
                    text = "Receive XSL",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StatusPill(
                    text = state.networkLabel,
                    tone = networkLabelTone(state.networkLabel),
                )
                val idxLabel = state.hdIndex?.let {
                    if (state.isChange) "#$it · change" else "#$it · even"
                } ?: "legacy"
                StatusPill(
                    text = idxLabel,
                    tone = if (state.isChange) StatusTone.WARNING else StatusTone.POSITIVE,
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Bech32m vs Legacy toggle
        if (state.bech32mAddress.isNotBlank() && state.legacyAddress.isNotBlank()) {
            SegmentedTabs(
                options = listOf("Bech32m", "Legacy xsl1:"),
                selectedIndex = if (state.preferBech32m) 0 else 1,
                onSelect = { idx -> actions.onReceiveFormatToggled(idx == 0) },
            )
        }

        // High-contrast QR card
        QrCodeCard(
            content = state.activeAddress,
            qrSize = 204.dp,
            caption = if (state.isChange) {
                "Internal change address (odd HD index)"
            } else {
                "Fresh unused receiving address (even HD index)"
            },
        )

        // Full monospace address card
        ScrupleCard(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            borderColor = semantic.hairline,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            MonoAddressRow(
                address = state.activeAddress.ifBlank { "No address derived yet" },
                badgeText = if (state.preferBech32m && state.bech32mAddress.isNotBlank()) "Bech32m" else "Legacy",
                badgeTone = StatusTone.PRIMARY,
                truncateKeep = null,
                showCopyButton = state.activeAddress.isNotBlank(),
                onCopied = { copiedBanner = true },
            )
        }

        // Inline label editor
        OutlinedTextField(
            value = state.labelInput,
            onValueChange = actions::onReceiveLabelChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Address label (optional)") },
            placeholder = { Text("e.g. Hardware backup, Mining payout") },
            singleLine = true,
            shape = RoundedCornerShape(ScrupleRadius.md),
            trailingIcon = {
                TextButton(onClick = actions::onReceiveLabelSaved) {
                    Text("Save")
                }
            },
        )

        // Primary actions: Copy & Derive Next Unused
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            Button(
                onClick = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    if (cm != null && state.activeAddress.isNotBlank()) {
                        cm.setPrimaryClip(ClipData.newPlainText("Scruple Address", state.activeAddress))
                        copiedBanner = true
                    }
                },
                enabled = state.activeAddress.isNotBlank(),
                shape = CircleShape,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Icon(
                    imageVector = if (copiedBanner) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = if (copiedBanner) "Copied" else "Copy Address",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }

            OutlinedButton(
                onClick = actions::onReceiveDeriveNext,
                shape = CircleShape,
                border = BorderStroke(ScrupleStroke.hairline, semantic.hairline),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = "Next Address",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        // Recent addresses section with Show Change toggle
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            HorizontalDivider(color = semantic.hairline)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(title = "Recent Addresses", modifier = Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Change",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Switch(
                        checked = state.showChangeAddresses,
                        onCheckedChange = actions::onReceiveShowChangeToggled,
                    )
                }
            }

            val visible = state.recentAddresses.filter { state.showChangeAddresses || !it.isChange }
            if (visible.isEmpty()) {
                Text(
                    text = "No derived addresses yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ScrupleCard(contentPadding = PaddingValues(0.dp)) {
                    visible.take(6).forEachIndexed { i, item ->
                        val displayAddr = if (state.preferBech32m && item.bech32mAddress.isNotBlank()) {
                            item.bech32mAddress
                        } else {
                            item.legacyAddress
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { actions.onReceiveSelectRecent(item) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusPill(
                                text = item.hdIndex?.let { "#$it" } ?: "leg",
                                tone = if (item.isChange) StatusTone.WARNING else StatusTone.POSITIVE,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = truncateMiddle(displayAddr, 9),
                                    style = ScrupleTextStyles.monoData,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!item.label.isNullOrBlank()) {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = "℈${formatGrainsToXsl(item.balanceGrains)}",
                                style = ScrupleTextStyles.monoData.tabular(),
                                color = if (item.balanceGrains > 0L) semantic.positive else semantic.muted,
                            )
                        }
                        if (i < visible.take(6).lastIndex) {
                            HorizontalDivider(
                                color = semantic.hairline,
                                modifier = Modifier.padding(horizontal = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
