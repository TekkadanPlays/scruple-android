package com.scruple.wallet.data.repository

import android.content.Context
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.data.store.FileWalletStore
import com.scruple.wallet.data.store.WalletStore
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.pow.NativeRandomXHasher
import com.scruple.wallet.miner.pow.RandomXHasher
import com.scruple.wallet.network.node.EmbeddedNodeController
import com.scruple.wallet.network.node.NetworkType
import com.scruple.wallet.network.node.NodeManager
import com.scruple.wallet.network.node.NodeMode
import com.scruple.wallet.network.node.NodeProfile
import com.scruple.wallet.network.rpc.ScrupleRpcApi
import com.scruple.wallet.network.rpc.ScrupleRpcClient
import kotlinx.coroutines.CoroutineScope
import java.io.File

/**
 * Application-wide dependency container wiring Scruple's settings, node manager, local wallet
 * storage, protocol wallet repository, RandomX miner controller, and miner repository.
 *
 * Production callers obtain the shared singleton via [AppContainer.getInstance] (from
 * `ScrupleApplication` or Compose screens), while tests can instantiate [AppContainer] directly
 * with injectable storage, RPC clients, crypto backends, and fake hashers.
 */
class AppContainer(
    val settingsRepository: SettingsRepository,
    val nodeManager: NodeManager,
    val walletStore: WalletStore,
    val walletRepository: WalletRepository,
    val minerController: MinerController,
    val minerRepository: MinerRepository,
    val embeddedNodeController: EmbeddedNodeController? = null,
) {
    /**
     * Load wallet metadata and persisted node profiles from disk.
     *
     * Initializes [walletRepository] FIRST (fast local JSON load, <5ms) before [nodeManager]
     * (which may boot the embedded Rust node), then syncs the active node's network onto the
     * wallet without clearing or re-locking it so startup races can never cause spurious
     * "Wallet is locked" errors.
     *
     * Optionally seeds default on-phone embedded profiles (`Mainnet` active + `Testnet` 1-tap ready)
     * when [seedDefaultNodeIfEmpty] is `true` and no saved profiles exist yet, and upgrades any
     * legacy unauthenticated default localhost profiles to [NodeMode.EMBEDDED].
     */
    suspend fun initialize(seedDefaultNodeIfEmpty: Boolean = false) {
        // 1. Unlock plaintext wallet / load wallet list immediately before slow node startup.
        walletRepository.initialize()

        // 2. Load/upgrade node profiles and start embedded node if active.
        val nodeState = nodeManager.initialize()
        if (seedDefaultNodeIfEmpty && nodeState.profiles.isEmpty()) {
            nodeManager.addOrUpdateProfile(
                NodeProfile.defaultEmbedded(NetworkType.MAINNET),
                activate = true,
            )
            nodeManager.addOrUpdateProfile(
                NodeProfile.defaultEmbedded(NetworkType.TESTNET),
                activate = false,
            )
        } else if (seedDefaultNodeIfEmpty && embeddedNodeController != null) {
            for (profile in nodeState.profiles) {
                if (profile.mode == NodeMode.LOCALHOST && profile.isEmbeddedManaged) {
                    nodeManager.addOrUpdateProfile(
                        profile.upgradeIfLegacyDefault(),
                        activate = nodeState.activeProfile?.id == profile.id,
                    )
                }
            }
        }

        // 3. Reflect the resolved active node network onto the already-initialized wallet.
        val resolvedNetwork = nodeManager.state.value.activeProfile?.network?.let {
            runCatching { Network.fromRpcName(it.rpcName) }.getOrNull()
        }
        if (resolvedNetwork != null) {
            walletRepository.onNetworkChanged(resolvedNetwork, clearChainData = false)
        }
    }

    /** Start periodic background node polling on [scope]. */
    fun startNodePolling(scope: CoroutineScope) {
        nodeManager.startPolling(scope)
    }

    /** Stop polling, halt active mining, shut down any embedded node, and lock the wallet. */
    suspend fun close() {
        nodeManager.stopPolling()
        minerRepository.release()
        embeddedNodeController?.stop()
        walletRepository.lockWallet()
    }

    companion object {
        private const val WALLETS_DIR_NAME = "wallets"
        private const val NODE_DATA_DIR_NAME = "node"

        @Volatile
        private var instance: AppContainer? = null

        /** Return the process-wide singleton [AppContainer], creating it lazily on first access. */
        fun getInstance(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        /** Create a production [AppContainer] wired to Android app storage, DataStore, and native JNI. */
        fun create(
            context: Context,
            sqisignBackend: SqisignBackend = NativeSqisignBackend,
            hasherFactory: (() -> RandomXHasher)? = null,
            clientFactory: (NodeProfile) -> ScrupleRpcApi = { profile ->
                ScrupleRpcClient(profile.toEndpointConfig())
            },
            embeddedNodeController: EmbeddedNodeController? = EmbeddedNodeController(
                baseDataDir = File(context.applicationContext.filesDir, NODE_DATA_DIR_NAME),
            ),
            useForegroundService: Boolean = true,
        ): AppContainer {
            val appContext = context.applicationContext
            val settingsRepository = SettingsRepository.create(appContext)
            val nodeManager = NodeManager(
                store = settingsRepository,
                clientFactory = clientFactory,
                embeddedNodeController = embeddedNodeController,
            )
            val walletsDir = File(appContext.filesDir, WALLETS_DIR_NAME)
            val walletStore = FileWalletStore(
                walletsDir = walletsDir,
                sqisignBackend = sqisignBackend,
            )
            val walletRepository = WalletRepository(
                walletStore = walletStore,
                nodeManager = nodeManager,
                settingsRepository = settingsRepository,
                sqisignBackend = sqisignBackend,
            )
            val minerController = MinerController(
                hasherFactory = hasherFactory ?: { NativeRandomXHasher(appContext) },
            )
            val minerRepository = MinerRepository(
                nodeManager = nodeManager,
                walletRepository = walletRepository,
                settingsRepository = settingsRepository,
                minerController = minerController,
                appContext = appContext,
                useForegroundService = useForegroundService,
            )
            return AppContainer(
                settingsRepository = settingsRepository,
                nodeManager = nodeManager,
                walletStore = walletStore,
                walletRepository = walletRepository,
                minerController = minerController,
                minerRepository = minerRepository,
                embeddedNodeController = embeddedNodeController,
            )
        }
    }
}
