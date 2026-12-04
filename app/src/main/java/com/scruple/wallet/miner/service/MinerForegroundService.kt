package com.scruple.wallet.miner.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Foreground service shell that hosts background PoW mining workers.
 */
class MinerForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notification = MinerNotification.buildRunningNotification(
                    context = this,
                    statusText = "Mining service active",
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        MinerNotification.NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(MinerNotification.NOTIFICATION_ID, notification)
                }
            }
        }
        return START_STICKY
    }

    companion object {
        const val ACTION_START = "com.scruple.wallet.miner.ACTION_START"
        const val ACTION_STOP = "com.scruple.wallet.miner.ACTION_STOP"
    }
}
