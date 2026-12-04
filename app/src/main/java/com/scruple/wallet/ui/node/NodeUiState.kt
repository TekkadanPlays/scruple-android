package com.scruple.wallet.ui.node

import androidx.compose.runtime.Immutable

@Immutable
enum class NodeNetworkBadge(
    val label: String,
    val displayName: String,
    val defaultRpcPort: Int,
) {
    MAINNET("MAINNET", "Mainnet", 18332),
    TESTNET("TESTNET", "Testnet", 28332),
    DEVNET("DEVNET", "Devnet", 18332),
}

@Immutable
enum class NodeConnectionBadge(val label: String) {
    CONNECTED("CONNECTED"),
    SYNCING("SYNCING"),
    CONNECTING("CONNECTING"),
    DISCONNECTED("DISCONNECTED"),
    ERROR("ERROR"),
}

@Immutable
enum class NodeSubTab(val label: String) {
    BLOCKS("Blocks"),
    MEMPOOL("Mempool"),
    PEERS("Peers"),
}

@Immutable
enum class ThemeOption(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System"),
}

@Immutable
data class NodeProfileItemUi(
    val id: String,
    val name: String,
    val rpcUrl: String,
    val network: NodeNetworkBadge,
    val hasCookieAuth: Boolean,
    val isHttps: Boolean,
    val isLoopback: Boolean,
    val isActive: Boolean,
    val cookieToken: String = "",
    val isEmbedded: Boolean = false,
) {
    val showPlaintextHttpWarning: Boolean get() = !isEmbedded && !isHttps && !isLoopback
}

@Immutable
data class NodeProfileDraft(
    val id: String? = null,
    val name: String = "",
    val rpcUrl: String = "",
    val cookieToken: String = "",
    val network: NodeNetworkBadge = NodeNetworkBadge.TESTNET,
    val isEmbedded: Boolean = false,
)

@Immutable
data class NodeBlockItemUi(
    val height: Long,
    val hashHex: String,
    val txCount: Int,
    val sizeBytes: Int,
    val timestampEpochSecs: Long,
)

@Immutable
data class NodeMempoolTxItemUi(
    val txidHex: String,
    val inputCount: Int,
    val outputCount: Int,
    val sizeBytes: Int,
    val feeGrains: Long,
    val feePerByte: Double,
)

@Immutable
data class NodeFeeTiersUi(
    val minGrPerByte: Long = 1L,
    val normalGrPerByte: Long = 2L,
    val priorityGrPerByte: Long = 5L,
    val mempoolTxCount: Int = 0,
)

@Immutable
data class NodePeerItemUi(
    val address: String,
    val isOutbound: Boolean,
    val bestHeight: Long,
    val rttMs: Long?,
    val connectedSecs: Long,
    val misbehaviorScore: Int,
)

@Immutable
data class NodeBanItemUi(
    val ip: String,
    val score: Int,
    val remainingSecs: Long,
    val reason: String,
)

/**
 * Immutable UI state for the Node tab covering Node Profiles, Chain Overview,
 * Blocks, Mempool, Peers/Bans, and Theme/Security Settings.
 */
@Immutable
data class NodeUiState(
    val profiles: List<NodeProfileItemUi> = emptyList(),
    val activeProfile: NodeProfileItemUi? = null,
    val connectionStatus: NodeConnectionBadge = NodeConnectionBadge.DISCONNECTED,
    val latencyMs: Long? = null,
    val isSyncingNow: Boolean = false,
    val errorMessage: String? = null,
    val chainHeight: Long = 0L,
    val headerHeight: Long = 0L,
    val tipHashHex: String = "",
    val genesisHashHex: String = "",
    val epoch0SeedHex: String = "",
    val nextTargetBitsHex: String = "0x00000000",
    val prunedBelowHeight: Long = 0L,
    val txIndexEnabled: Boolean = true,
    val utxoCount: Int = 0,
    val mempoolCount: Int = 0,
    val mempoolBytes: Long = 0L,
    val feeTiers: NodeFeeTiersUi = NodeFeeTiersUi(),
    val recentBlocks: List<NodeBlockItemUi> = emptyList(),
    val mempoolTxs: List<NodeMempoolTxItemUi> = emptyList(),
    val activePeers: List<NodePeerItemUi> = emptyList(),
    val knownPeers: List<String> = emptyList(),
    val bannedIps: List<NodeBanItemUi> = emptyList(),
    val selectedTab: NodeSubTab = NodeSubTab.BLOCKS,
    val themeOption: ThemeOption = ThemeOption.DARK,
    val screenCaptureProtectionEnabled: Boolean = true,
    val isTestingConnection: Boolean = false,
    val testConnectionResult: String? = null,
    val isEmbeddedNode: Boolean = false,
    val embeddedNodeStatus: String? = null,
    val isEmbeddedStarting: Boolean = false,
) {
    val storageModeLabel: String
        get() = when {
            prunedBelowHeight > 0L -> "Pruned (#$prunedBelowHeight+)"
            txIndexEnabled -> "Archive · txindex"
            else -> "Archive"
        }

    val syncProgress: Float
        get() = when {
            headerHeight <= 0L -> 0f
            chainHeight >= headerHeight -> 1f
            else -> (chainHeight.toFloat() / headerHeight.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * Callback interface decoupling [NodeScreen] from ViewModels/NodeManager/SettingsRepository.
 */
@Immutable
data class NodeActions(
    val onSelectNetwork: (NodeNetworkBadge) -> Unit = {},
    val onSelectTab: (NodeSubTab) -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onSwitchProfile: (String) -> Unit = {},
    val onSaveProfile: (NodeProfileDraft) -> Unit = {},
    val onDeleteProfile: (String) -> Unit = {},
    val onTestProfile: (NodeProfileDraft) -> Unit = {},
    val onAddPeer: (String) -> Unit = {},
    val onUnbanPeer: (String) -> Unit = {},
    val onThemeChanged: (ThemeOption) -> Unit = {},
    val onScreenCaptureProtectionChanged: (Boolean) -> Unit = {},
    val onRestartEmbeddedNode: () -> Unit = {},
)
