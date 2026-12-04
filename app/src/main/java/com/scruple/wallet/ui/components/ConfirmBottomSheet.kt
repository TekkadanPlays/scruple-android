package com.scruple.wallet.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.scrupleColors

/**
 * Reusable Material 3 confirmation bottom sheet supporting both standard confirmations
 * (e.g., Delete Wallet) and mandatory two-step verification (e.g., Confirm Send & Broadcast).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmBottomSheet(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    cancelLabel: String = "Cancel",
    confirmTone: StatusTone = StatusTone.PRIMARY,
    requireVerificationStep: Boolean = false,
    verificationPrompt: String = "I have verified all details above",
    isProcessing: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var verified by remember(title, requireVerificationStep) { mutableStateOf(!requireVerificationStep) }

    val semantic = MaterialTheme.scrupleColors
    val buttonColors = when (confirmTone) {
        StatusTone.NEGATIVE -> ButtonDefaults.buttonColors(
            containerColor = semantic.negative,
            contentColor = MaterialTheme.colorScheme.onError,
        )
        StatusTone.POSITIVE -> ButtonDefaults.buttonColors(
            containerColor = semantic.positive,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        )
        else -> ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        )
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isProcessing) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = ScrupleRadius.sheet, topEnd = ScrupleRadius.sheet),
        containerColor = semantic.surfaceElevated,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier,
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
            Column(verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = semantic.hairline)

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                content = content,
            )

            if (requireVerificationStep) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(ScrupleRadius.md))
                        .clickable(enabled = !isProcessing) { verified = !verified }
                        .padding(vertical = ScrupleSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                ) {
                    Checkbox(
                        checked = verified,
                        onCheckedChange = { if (!isProcessing) verified = it },
                    )
                    Text(
                        text = verificationPrompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Spacer(modifier = Modifier.height(ScrupleSpacing.xs))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    Text(cancelLabel)
                }
                Button(
                    onClick = onConfirm,
                    enabled = confirmEnabled && verified && !isProcessing,
                    colors = buttonColors,
                    shape = RoundedCornerShape(ScrupleRadius.md),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(ScrupleSpacing.minTouchTarget),
                ) {
                    if (isProcessing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}
