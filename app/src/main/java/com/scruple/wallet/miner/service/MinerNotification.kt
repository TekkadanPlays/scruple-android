package com.scruple.wallet.miner.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.scruple.wallet.R
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.MinerTelemetry

/**
 * Foreground notification builder for the Scruple RandomX background mining service.
 * Displays live hashrate, block height, blocks accepted, and Pause / Resume / Stop actions.
 */
object MinerNotification {
    const val CHANNEL_ID = "scruple_miner_channel"
    const val NOTIFICATION_ID = 1001

    private const val REQ_CODE_OPEN_APP = 100
    private const val REQ_CODE_PAUSE = 101
    private const val REQ_CODE_RESUME = 102
    private const val REQ_CODE_STOP = 103

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.miner_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.miner_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun buildRunningNotification(
        context: Context,
        statusText: String = "Miner ready",
    ): Notification {
        ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(context.getString(R.string.miner_channel_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                0,
                "Stop",
                serviceActionPendingIntent(
                    context = context,
                    action = MinerForegroundService.ACTION_STOP,
                    requestCode = REQ_CODE_STOP,
                ),
            )
            .build()
    }

    fun buildTelemetryNotification(
        context: Context,
        telemetry: MinerTelemetry,
    ): Notification {
        ensureChannel(context)

        val isConnectingPool = telemetry.status == MinerStatus.INITIALIZING_RANDOMX &&
            telemetry.targetMode == MinerTargetMode.POOL &&
            telemetry.connectingPool

        val title = when (telemetry.status) {
            MinerStatus.MINING -> {
                val prefix = if (telemetry.targetMode == MinerTargetMode.POOL) {
                    telemetry.poolName.ifBlank { "Pool Mining" }
                } else {
                    "Scruple Mining"
                }
                if (telemetry.currentHeight > 0L) {
                    "$prefix · #${telemetry.currentHeight}"
                } else {
                    prefix
                }
            }
            MinerStatus.INITIALIZING_RANDOMX -> if (isConnectingPool) {
                "Connecting to Pool..."
            } else {
                "Initializing RandomX..."
            }
            MinerStatus.PAUSED -> "Scruple Miner Paused"
            MinerStatus.PAUSED_THERMAL -> "Miner Paused · Thermal Limit"
            MinerStatus.PAUSED_BATTERY -> "Miner Paused · Waiting for Charger"
            MinerStatus.ERROR -> "Scruple Miner Error"
            MinerStatus.IDLE -> context.getString(R.string.miner_channel_name)
        }

        val modeLabel = if (telemetry.fullMemoryActive) "Full 2 GB" else "Light 256 MB"
        val prepModeLabel = if (telemetry.fullMemoryActive || telemetry.fullMemoryRequested) {
            "Full 2 GB"
        } else {
            "Light 256 MB"
        }
        val blocksLabel = "${telemetry.blocksAccepted} block${if (telemetry.blocksAccepted == 1L) "" else "s"}"
        val poolSharesLabel = "${telemetry.poolAcceptedShares} share${if (telemetry.poolAcceptedShares == 1uL) "" else "s"}"
        val contentText = when (telemetry.status) {
            MinerStatus.MINING -> {
                if (telemetry.targetMode == MinerTargetMode.POOL) {
                    "${formatHashrate(telemetry.liveHashrateHps)} · $poolSharesLabel · $modeLabel"
                } else {
                    "${formatHashrate(telemetry.liveHashrateHps)} · $blocksLabel · $modeLabel"
                }
            }
            MinerStatus.INITIALIZING_RANDOMX -> {
                if (isConnectingPool) {
                    val target = telemetry.poolName.ifBlank { telemetry.poolUrl.ifBlank { "pool" } }
                    "Connecting to $target ($prepModeLabel)..."
                } else {
                    "Preparing RandomX memory ($prepModeLabel)..."
                }
            }
            MinerStatus.PAUSED -> {
                "Paused · $blocksLabel found this session"
            }
            MinerStatus.PAUSED_THERMAL -> {
                val temp = telemetry.batteryTempC?.let { " (%.1f°C)".format(it) } ?: ""
                "Cooling down$temp · auto-resumes when safe"
            }
            MinerStatus.PAUSED_BATTERY -> {
                "Plug in charger to resume · $blocksLabel"
            }
            MinerStatus.ERROR -> {
                telemetry.lastError ?: "Mining encountered an error"
            }
            MinerStatus.IDLE -> "Miner idle"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(telemetry.status.isRunningOrPaused)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        val launchIntent = context.packageManager?.getLaunchIntentForPackage(context.packageName)
        if (launchIntent != null) {
            val contentPi = PendingIntent.getActivity(
                context,
                REQ_CODE_OPEN_APP,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(contentPi)
        }

        when {
            telemetry.status == MinerStatus.PAUSED -> {
                builder.addAction(
                    0,
                    "Resume",
                    serviceActionPendingIntent(
                        context = context,
                        action = MinerForegroundService.ACTION_RESUME,
                        requestCode = REQ_CODE_RESUME,
                    ),
                )
            }
            telemetry.status == MinerStatus.MINING ||
                telemetry.status == MinerStatus.INITIALIZING_RANDOMX -> {
                builder.addAction(
                    0,
                    "Pause",
                    serviceActionPendingIntent(
                        context = context,
                        action = MinerForegroundService.ACTION_PAUSE,
                        requestCode = REQ_CODE_PAUSE,
                    ),
                )
            }
            telemetry.status == MinerStatus.PAUSED_BATTERY ||
                telemetry.status == MinerStatus.PAUSED_THERMAL -> {
                builder.addAction(
                    0,
                    "Resume",
                    serviceActionPendingIntent(
                        context = context,
                        action = MinerForegroundService.ACTION_RESUME,
                        requestCode = REQ_CODE_RESUME,
                    ),
                )
            }
        }

        builder.addAction(
            0,
            "Stop",
            serviceActionPendingIntent(
                context = context,
                action = MinerForegroundService.ACTION_STOP,
                requestCode = REQ_CODE_STOP,
            ),
        )

        return builder.build()
    }

    fun formatHashrate(hps: Double): String {
        val safe = if (hps.isFinite() && hps > 0.0) hps else 0.0
        return when {
            safe >= 1_000_000.0 -> "%.2f MH/s".format(safe / 1_000_000.0)
            safe >= 1_000.0 -> "%.2f kH/s".format(safe / 1_000.0)
            safe >= 100.0 -> "%.0f H/s".format(safe)
            safe > 0.0 -> "%.1f H/s".format(safe)
            else -> "0 H/s"
        }
    }

    private fun serviceActionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, MinerForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
