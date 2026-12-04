package com.scruple.wallet.network.node

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NodeConnectionState(
    val endpointUrl: String = "http://127.0.0.1:8332",
    val isConnected: Boolean = false,
    val blockHeight: Long = 0L,
    val peerCount: Int = 0,
)

/**
 * Coordinates connection lifecycle, polling, and status for the configured Scruple node.
 */
class NodeManager {
    private val _state = MutableStateFlow(NodeConnectionState())
    val state: StateFlow<NodeConnectionState> = _state.asStateFlow()

    fun updateEndpoint(url: String) {
        _state.value = _state.value.copy(endpointUrl = url)
    }
}
