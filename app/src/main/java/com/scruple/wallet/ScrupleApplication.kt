package com.scruple.wallet

import android.app.Application
import com.scruple.wallet.data.repository.AppContainer
import com.scruple.wallet.miner.service.MinerForegroundService
import com.scruple.wallet.miner.service.MinerNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point initializing Scruple's notification channel, singleton [AppContainer],
 * foreground miner work-source binding, and background node polling.
 */
class ScrupleApplication : Application() {

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var appContainer: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        MinerNotification.ensureChannel(this)

        appContainer = AppContainer.getInstance(this)
        MinerForegroundService.registerControllerProvider { appContainer.minerController }
        MinerForegroundService.registerWorkSourceProvider { appContainer.minerRepository }

        appScope.launch {
            appContainer.initialize(seedDefaultNodeIfEmpty = true)
            appContainer.startNodePolling(appScope)
            if (appContainer.walletRepository.state.value.isUnlocked &&
                appContainer.nodeManager.activeClient.value != null
            ) {
                appContainer.walletRepository.syncWallet()
            }
        }
    }
}
