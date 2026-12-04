package com.scruple.wallet.data.repository

import com.scruple.wallet.core.model.BalanceSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates wallet state, RPC sync, and local persistence.
 */
class ScrupleRepository {
    private val _balance = MutableStateFlow(BalanceSummary())
    val balance: StateFlow<BalanceSummary> = _balance.asStateFlow()
}
