package com.scruple.wallet.ui.wallet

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.components.AmountText
import com.scruple.wallet.ui.components.ConfirmBottomSheet
import com.scruple.wallet.ui.components.ScrupleCard
import com.scruple.wallet.ui.components.ScrupleGlyphIcon
import com.scruple.wallet.ui.components.SectionHeader
import com.scruple.wallet.ui.components.StatusPill
import com.scruple.wallet.ui.components.StatusTone
import com.scruple.wallet.ui.components.formatGrainsCount
import com.scruple.wallet.ui.components.formatGrainsToXsl
import com.scruple.wallet.ui.components.truncateMiddle
import com.scruple.wallet.ui.theme.ScrupleColors
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleStroke
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.scrupleColors
import com.scruple.wallet.ui.theme.tabular
import kotlin.math.max
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendSheet(
    state: SendFormUiState,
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
        SendSheetContent(
            state = state,
            actions = actions,
            onClose = onDismiss,
        )
    }

    if (state.showConfirmStep && state.preview != null) {
        SendConfirmTwoStepSheet(
            state = state,
            preview = state.preview,
            onDismiss = actions::onSendConfirmDismissed,
            onConfirmBroadcast = actions::onSendBroadcastConfirmed,
        )
    }
}

/**
 * Reusable body of the Send flow (used inside [SendSheet] and in headless screenshot tests).
 */
@Composable
fun SendSheetContent(
    state: SendFormUiState,
    actions: WalletActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val semantic = MaterialTheme.scrupleColors
    var showCustomFee by remember { mutableStateOf(false) }

    val effectiveValidation = if (state.recipientValidation != RecipientValidationUi.EMPTY ||
        state.recipientInput.isBlank()
    ) {
        state.recipientValidation
    } else {
        validateScrupleRecipientPreview(state.recipientInput)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScrupleSpacing.screenHorizontal)
            .padding(bottom = ScrupleSpacing.lg),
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
                    text = "Send XSL",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StatusPill(
                    text = state.networkLabel,
                    tone = networkLabelTone(state.networkLabel),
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

        // 1. Recipient address
        Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs)) {
            SectionHeader(title = "Recipient Address")
            OutlinedTextField(
                value = state.recipientInput,
                onValueChange = actions::onSendRecipientChanged,
                modifier = Modifier.fillMaxWidth(),
                textStyle = ScrupleTextStyles.monoData,
                placeholder = {
                    Text(
                        text = "xsl1... / txsl1... or xsl1:/xsl2:",
                        style = ScrupleTextStyles.monoData,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(ScrupleRadius.md),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!clip.isNullOrBlank()) {
                                    actions.onSendRecipientChanged(clip.trim())
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentPaste,
                                contentDescription = "Paste address",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = actions::onSendScanQr) {
                            Icon(
                                imageVector = Icons.Outlined.QrCodeScanner,
                                contentDescription = "Scan QR",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
            )
            when (effectiveValidation) {
                RecipientValidationUi.VALID_V1_SINGLE_SIG -> {
                    StatusPill(text = "v1 single-sig (SQIsign)", tone = StatusTone.POSITIVE, leadingDot = true)
                }
                RecipientValidationUi.VALID_V2_MULTISIG -> {
                    StatusPill(text = "v2 native multisig vault", tone = StatusTone.INFO, leadingDot = true)
                }
                RecipientValidationUi.WRONG_NETWORK -> {
                    StatusPill(
                        text = "Wrong network — switch network or use matching address",
                        tone = StatusTone.NEGATIVE,
                        leadingDot = true,
                    )
                }
                RecipientValidationUi.INVALID -> {
                    StatusPill(text = "Invalid Scruple address", tone = StatusTone.NEGATIVE, leadingDot = true)
                }
                RecipientValidationUi.EMPTY -> Unit
            }
        }

        // 2. Amount + Send Max
        Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "AMOUNT",
                    style = ScrupleTextStyles.sectionEyebrow,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Spendable: ℈${formatGrainsToXsl(state.spendableGrains)} XSL",
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = if (state.sendMax) "" else state.amountInput,
                onValueChange = actions::onSendAmountChanged,
                enabled = !state.sendMax,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.headlineSmall.tabular(),
                placeholder = {
                    Text(
                        text = if (state.sendMax) "Sweeping max (zero change)" else "0.00",
                        style = MaterialTheme.typography.titleMedium.tabular(),
                        color = if (state.sendMax) semantic.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                leadingIcon = {
                    ScrupleGlyphIcon(
                        size = 20.dp,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingIcon = {
                    Surface(
                        onClick = actions::onSendMaxToggled,
                        shape = RoundedCornerShape(ScrupleRadius.sm),
                        color = if (state.sendMax) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        modifier = Modifier.padding(end = ScrupleSpacing.sm),
                    ) {
                        Text(
                            text = "MAX",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (state.sendMax) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                shape = RoundedCornerShape(ScrupleRadius.md),
            )
        }

        // 3. Coin Control card (prominent if pre-selected or enabled)
        ScrupleCard(
            containerColor = if (state.useCoinControl) {
                semantic.info.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surface
            },
            borderColor = if (state.useCoinControl) semantic.info.copy(alpha = 0.35f) else semantic.hairline,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Coin Control",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (state.selectedCoinCount > 0) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusPill(
                                text = "${state.selectedCoinCount} UTXO${if (state.selectedCoinCount == 1) "" else "s"} · ℈${formatGrainsToXsl(state.selectedCoinsSumGrains)}",
                                tone = StatusTone.INFO,
                            )
                            Text(
                                text = "Change",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(onClick = actions::onNavigateToCoinsUtxos),
                            )
                        }
                    } else {
                        Text(
                            text = "Spend only checked UTXOs from Coins tab",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = state.useCoinControl,
                    onCheckedChange = actions::onSendCoinControlToggled,
                )
            }
        }

        // 4. Fee Rate Presets + Custom
        Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "FEE RATE (GRAINS / BYTE)",
                    style = ScrupleTextStyles.sectionEyebrow,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { showCustomFee = !showCustomFee },
                    contentPadding = PaddingValues(horizontal = ScrupleSpacing.xs, vertical = 0.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        text = if (showCustomFee) "Hide custom" else "Custom",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                FeePresetCard(
                    label = "Min",
                    rate = state.feePresets.minGrPerByte,
                    selected = state.feeRateGrPerByte == state.feePresets.minGrPerByte,
                    onClick = { actions.onSendFeeRateChanged(state.feePresets.minGrPerByte) },
                    modifier = Modifier.weight(1f),
                )
                FeePresetCard(
                    label = "Normal",
                    rate = state.feePresets.normalGrPerByte,
                    selected = state.feeRateGrPerByte == state.feePresets.normalGrPerByte,
                    onClick = { actions.onSendFeeRateChanged(state.feePresets.normalGrPerByte) },
                    modifier = Modifier.weight(1f),
                )
                FeePresetCard(
                    label = "Priority",
                    rate = state.feePresets.priorityGrPerByte,
                    selected = state.feeRateGrPerByte == state.feePresets.priorityGrPerByte,
                    onClick = { actions.onSendFeeRateChanged(state.feePresets.priorityGrPerByte) },
                    modifier = Modifier.weight(1f),
                )
            }

            val mempoolNote = if (state.feePresets.mempoolTxCount > 0) {
                "Live estimates from ${state.feePresets.mempoolTxCount} mempool tx(s)"
            } else {
                "Mempool empty · minimum relay 1 gr/B"
            }
            Text(
                text = mempoolNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (showCustomFee) {
                val sliderMax = max(50L, state.feePresets.priorityGrPerByte * 2L).toFloat()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    Slider(
                        value = state.feeRateGrPerByte.toFloat().coerceIn(1f, sliderMax),
                        onValueChange = { actions.onSendFeeRateChanged(it.roundToLong().coerceAtLeast(1L)) },
                        valueRange = 1f..sliderMax,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = state.customFeeRateText,
                        onValueChange = actions::onSendCustomFeeTextChanged,
                        singleLine = true,
                        textStyle = ScrupleTextStyles.monoData,
                        suffix = { Text("gr/B", style = MaterialTheme.typography.labelSmall) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(ScrupleRadius.sm),
                        modifier = Modifier.fillMaxWidth(0.32f),
                    )
                }
            }
        }

        // 5. Live Transaction Preview Card
        ScrupleCard(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            borderColor = semantic.hairline,
            contentPadding = PaddingValues(ScrupleSpacing.md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm)) {
                Text(
                    text = "LIVE TRANSACTION PREVIEW",
                    style = ScrupleTextStyles.sectionEyebrow,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(color = semantic.hairline)

                val preview = state.preview
                when {
                    preview != null -> {
                        PreviewRow(label = "Send Amount") {
                            AmountText(
                                grains = preview.sendAmountGrains,
                                style = MaterialTheme.typography.titleSmall,
                                color = semantic.positive,
                            )
                        }
                        PreviewRow(
                            label = "Tx Size",
                            value = "${preview.exactBytes} B (${preview.inputCount} in → ${preview.outputCount} out)",
                        )
                        PreviewRow(
                            label = "Fee Rate",
                            value = "${"%.2f".format(preview.effectiveFeeRate)} gr/B (target ${state.feeRateGrPerByte})",
                        )
                        PreviewRow(
                            label = "Total Fee",
                            value = "${formatGrainsCount(preview.feeGrains)} gr (℈${formatGrainsToXsl(preview.feeGrains)})",
                            valueColor = semantic.warning,
                        )
                        val changeText = when {
                            preview.changeGrains > 0L ->
                                "℈${formatGrainsToXsl(preview.changeGrains)} (fresh odd change)"
                            preview.changeAbsorbedAsFeeGrains > 0L ->
                                "0 (sub-dust ${preview.changeAbsorbedAsFeeGrains} gr → fee)"
                            else -> "0 (exact zero-change sweep)"
                        }
                        PreviewRow(
                            label = "Change",
                            value = changeText,
                            valueColor = when {
                                preview.changeAbsorbedAsFeeGrains > 0L -> semantic.warning
                                preview.changeGrains == 0L -> semantic.positive
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                        HorizontalDivider(color = semantic.hairline)
                        PreviewRow(label = "Total Debited") {
                            AmountText(
                                grains = preview.totalOutGrains,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    !state.previewError.isNullOrBlank() -> {
                        Text(
                            text = state.previewError,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.amountInput.isBlank() && !state.sendMax) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                semantic.negative
                            },
                        )
                    }
                    else -> {
                        Text(
                            text = "Enter recipient and amount (or tap MAX) for exact byte & fee preview.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 6. Primary CTA
        Button(
            onClick = actions::onSendReviewClicked,
            enabled = state.canReview,
            shape = CircleShape,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(
                text = "Review & Sign Transaction",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            )
        }

        Text(
            text = "Signed locally with SQIsign Round-3 L1 and relayed via Dandelion++ stem phase.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FeePresetCard(
    label: String,
    rate: Long,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.scrupleColors
    val border = if (selected) MaterialTheme.colorScheme.primary else semantic.hairline
    val bg = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = ScrupleColors.BadgeTintAlpha)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(ScrupleRadius.md),
        color = bg,
        border = BorderStroke(if (selected) ScrupleStroke.focused else ScrupleStroke.hairline, border),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "$rate gr/B",
                style = MaterialTheme.typography.titleSmall.tabular(),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PreviewRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    PreviewRow(label = label) {
        Text(
            text = value,
            style = ScrupleTextStyles.monoData,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PreviewRow(
    label: String,
    valueContent: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        valueContent()
    }
}

@Composable
private fun SendConfirmTwoStepSheet(
    state: SendFormUiState,
    preview: TxPreviewUi,
    onDismiss: () -> Unit,
    onConfirmBroadcast: () -> Unit,
) {
    val semantic = MaterialTheme.scrupleColors
    val addrKind = if (state.recipientValidation == RecipientValidationUi.VALID_V2_MULTISIG) {
        "v2 M-of-N Multisig"
    } else {
        "v1 SQIsign Single-Sig"
    }
    val modeDesc = when {
        state.useCoinControl && state.sendMax -> "Coin Control + Send Max"
        state.useCoinControl -> "Coin Control (${state.selectedCoinCount} UTXOs)"
        state.sendMax -> "Auto-select + Send Max"
        else -> "Auto-select (largest-first)"
    }

    ConfirmBottomSheet(
        title = "Confirm Transaction",
        subtitle = "Review every field carefully before signing with SQIsign.",
        confirmLabel = "Sign & Broadcast",
        onConfirm = onConfirmBroadcast,
        onDismiss = onDismiss,
        confirmTone = StatusTone.POSITIVE,
        requireVerificationStep = true,
        verificationPrompt = "Step 2: I have verified the recipient address, amount, and fee",
        isProcessing = state.isBroadcasting,
    ) {
        PreviewRow("Pay to", truncateMiddle(state.recipientInput.trim(), 12))
        PreviewRow("Address Type", addrKind)
        PreviewRow("Send Amount") {
            AmountText(
                grains = preview.sendAmountGrains,
                style = MaterialTheme.typography.titleSmall,
                color = semantic.positive,
            )
        }
        PreviewRow(
            "Total Fee",
            "${formatGrainsCount(preview.feeGrains)} gr (${"%.2f".format(preview.effectiveFeeRate)} gr/B)",
            valueColor = semantic.warning,
        )
        PreviewRow(
            "Exact Size",
            "${preview.exactBytes} B (${preview.inputCount} in → ${preview.outputCount} out)",
        )
        PreviewRow("Mode", modeDesc)
        HorizontalDivider(color = semantic.hairline)
        PreviewRow("Total Debited") {
            AmountText(
                grains = preview.totalOutGrains,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
