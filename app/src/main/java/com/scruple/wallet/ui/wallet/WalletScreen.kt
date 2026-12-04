package com.scruple.wallet.ui.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.scruple.wallet.ui.theme.ScrupleSpacing

@Composable
fun WalletScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(ScrupleSpacing.md),
        verticalArrangement = Arrangement.spacedBy(ScrupleSpacing.md),
    ) {
        Text(
            text = "Scruple Wallet",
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
                    text = "TOTAL BALANCE",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "0.00000000 SCR",
                    style = MaterialTheme.typography.displaySmall,
                )
                Text(
                    text = "Wallet locked or not initialized",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ScrupleSpacing.sm),
        ) {
            Button(
                onClick = {},
                modifier = Modifier.weight(1f),
            ) {
                Text("Send")
            }
            OutlinedButton(
                onClick = {},
                modifier = Modifier.weight(1f),
            ) {
                Text("Receive")
            }
        }

        Spacer(modifier = Modifier.height(ScrupleSpacing.sm))
    }
}
