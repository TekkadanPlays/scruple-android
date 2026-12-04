package com.scruple.wallet.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.ScrupleTextStyles
import com.scruple.wallet.ui.theme.scrupleColors
import kotlinx.coroutines.delay

/**
 * Truncates long hex/address strings in the middle (`xsl1:ab12…ef90`), matching `scruple-gui::short()`.
 */
fun truncateMiddle(value: String, keep: Int = 10): String {
    if (keep <= 0 || value.length <= keep * 2 + 1) return value
    return "${value.take(keep)}…${value.takeLast(keep)}"
}

/**
 * Displays a monospace address, hash, or outpoint with optional truncation, label, semantic badge,
 * and one-tap clipboard copy with transient checkmark confirmation.
 */
@Composable
fun MonoAddressRow(
    address: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    badgeText: String? = null,
    badgeTone: StatusTone = StatusTone.PRIMARY,
    truncateKeep: Int? = 10,
    showCopyButton: Boolean = true,
    sensitiveClipboard: Boolean = false,
    onCopied: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var copiedRecently by remember(address) { mutableStateOf(false) }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1_800L)
            copiedRecently = false
        }
    }

    val displayed = remember(address, truncateKeep) {
        if (truncateKeep != null) truncateMiddle(address, truncateKeep) else address
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.xs),
        ) {
            if (badgeText != null || !label.isNullOrBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (badgeText != null) {
                        StatusPill(text = badgeText, tone = badgeTone)
                    }
                    if (!label.isNullOrBlank()) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Text(
                text = displayed,
                style = if (truncateKeep == null) ScrupleTextStyles.monoAddress else ScrupleTextStyles.monoData,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (truncateKeep == null) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showCopyButton) {
            IconButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    if (clipboard != null) {
                        val clip = ClipData.newPlainText("Scruple", address)
                        if (sensitiveClipboard && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            clip.description.extras = PersistableBundle().apply {
                                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                        }
                        clipboard.setPrimaryClip(clip)
                    }
                    copiedRecently = true
                    onCopied?.invoke()
                },
            ) {
                Icon(
                    imageVector = if (copiedRecently) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = if (copiedRecently) "Copied" else "Copy",
                    tint = if (copiedRecently) {
                        MaterialTheme.scrupleColors.positive
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        trailingContent?.invoke()
    }
}
