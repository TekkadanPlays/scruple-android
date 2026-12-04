package com.scruple.wallet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.scruple.wallet.ui.theme.ScrupleColors
import com.scruple.wallet.ui.theme.ScrupleRadius
import com.scruple.wallet.ui.theme.ScrupleSpacing
import com.scruple.wallet.ui.theme.scrupleColors

enum class StatusTone {
    PRIMARY,
    POSITIVE,
    NEGATIVE,
    WARNING,
    MINED,
    INFO,
    FROZEN,
    MUTED,
}

@Composable
fun StatusTone.resolveColor(): Color {
    val semantic = MaterialTheme.scrupleColors
    return when (this) {
        StatusTone.PRIMARY -> MaterialTheme.colorScheme.primary
        StatusTone.POSITIVE -> semantic.positive
        StatusTone.NEGATIVE -> semantic.negative
        StatusTone.WARNING -> semantic.warning
        StatusTone.MINED -> semantic.mined
        StatusTone.INFO -> semantic.info
        StatusTone.FROZEN -> semantic.frozen
        StatusTone.MUTED -> semantic.muted
    }
}

/**
 * Compact semantic badge pill matching desktop `scruple-gui`'s tinted badge formula (14% alpha fill).
 */
@Composable
fun StatusPill(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = false,
    icon: ImageVector? = null,
) {
    StatusPill(
        text = text,
        color = tone.resolveColor(),
        modifier = modifier,
        leadingDot = leadingDot,
        icon = icon,
    )
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = false,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(ScrupleRadius.sm))
            .background(color.copy(alpha = ScrupleColors.BadgeTintAlpha))
            .padding(horizontal = ScrupleSpacing.sm, vertical = ScrupleSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}
