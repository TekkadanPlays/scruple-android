package com.scruple.wallet.ui.coins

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
fun CoinsScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(ScrupleSpacing.md),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
    ) {
        Text(
            text = "Coins & Activity",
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
                    text = "UTXO Control, History & Multisig Tools",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "No coins or transactions loaded yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
