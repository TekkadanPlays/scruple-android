package com.scruple.wallet.network.dto

import kotlinx.serialization.Serializable

/**
 * RPC data transfer objects.
 */
@Serializable
data class NodeStatusDto(
    val connected: Boolean = false,
    val height: Long = 0L,
    val peerCount: Int = 0,
    val mempoolSize: Int = 0,
)
