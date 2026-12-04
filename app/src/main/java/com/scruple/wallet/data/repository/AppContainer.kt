package com.scruple.wallet.data.repository

import android.content.Context
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.data.settings.SettingsRepository
import com.scruple.wallet.data.store.FileWalletStore
import com.scruple.wallet.data.store.WalletStore
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.pow.NativeRandomXHasher
import com.scruple.wallet.miner.pow.RandomXHasher
import com.scruple.wallet.network.node.NetworkType
import com.scruple.wallet.network.node.NodeManager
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
) {
    /**
     * Load persisted node profiles and wallet metadata from disk.
     * Optionally seeds default localhost profiles (`Mainnet` active + `Testnet` 1-tap ready)
     * when [seedDefaultNodeIfEmpty] is `true` and no saved profiles exist yet.
     */
    suspend fun initialize(seedDefaultNodeIfEmpty: Boolean = false) {
        val nodeState = nodeManager.initialize()
        if (seedDefaultNodeIfEmpty && nodeState.profiles.isEmpty()) {
            nodeManager.addOrUpdateProfile(
                NodeProfile.defaultLocalhost(NetworkType.MAINNET),
                activate = true,
            )
            nodeManager.addOrUpdateProfile(
                NodeProfile.defaultLocalhost(NetworkType.TESTNET),
                activate = false,
            )
        }
        walletRepository.initialize()
    }

    /** Start periodic background node polling on [scope]. */
    fun startNodePolling(scope: CoroutineScope) {
        nodeManager.startPolling(scope)
    }

    /** Stop polling, halt active mining, release service providers, and lock the wallet. */
    suspend fun close() {
        nodeManager.stopPolling()
        minerRepository.release()
        walletRepository.lockWallet()
    }

    companion object {
        private const val WALLETS_DIR_NAME = "wallets"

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
            useForegroundService: Boolean = true,
        ): AppContainer {
            val appContext = context.applicationContext
            val settingsRepository = SettingsRepository.create(appContext)
            val nodeManager = NodeManager(
                store = settingsRepository,
                clientFactory = clientFactory,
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
            )
        }
    }
}
