package com.scruple.wallet

import android.app.Application
import com.scruple.wallet.miner.service.MinerNotification

class ScrupleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MinerNotification.ensureChannel(this)
    }
}
