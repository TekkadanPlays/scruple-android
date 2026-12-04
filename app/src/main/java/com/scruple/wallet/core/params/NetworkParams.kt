package com.scruple.wallet.core.params

/**
 * Chain and network configuration parameters.
 * Concrete consensus constants will be populated from the protocol specification.
 */
enum class ScrupleNetwork {
    MAINNET,
    TESTNET,
    DEVNET,
}

data class NetworkParams(
    val network: ScrupleNetwork,
    val defaultRpcPort: Int,
) {
    companion object {
        val Mainnet = NetworkParams(
            network = ScrupleNetwork.MAINNET,
            defaultRpcPort = 8332,
        )
    }
}
