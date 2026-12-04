package com.scruple.wallet.core.model

import kotlinx.serialization.Serializable

/**
 * Core domain placeholders for balances, coins/UTXOs, and transactions.
 */
@Serializable
data class BalanceSummary(
    val confirmedAtomic: Long = 0L,
    val unconfirmedAtomic: Long = 0L,
    val immatureAtomic: Long = 0L,
)
