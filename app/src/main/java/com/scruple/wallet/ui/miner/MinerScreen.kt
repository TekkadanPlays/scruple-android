package com.scruple.wallet.ui.miner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.scruple.wallet.ui.theme.ScrupleSpacing

@Composable
fun MinerScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(ScrupleSpacing.md),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
    ) {
        Text(
            text = "Miner",
            style = MaterialTheme.typography.headlineSmall,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
        ) {
            Column(
                modifier = Modifier.padding(ScrupleSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
            ) {
                Text(
                    text = "STATUS: IDLE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "0.00 H/s",
                    style = MaterialTheme.typography.displaySmall,
                )
                Text(
                    text = "Connect a node and configure payout address to mine.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
