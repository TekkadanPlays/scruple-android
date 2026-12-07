package com.scruple.wallet.miner.service

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTargetMode
import com.scruple.wallet.miner.MinerTelemetry
import com.scruple.wallet.miner.MinerWorkSource
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.PoolMiningConfig
import com.scruple.wallet.miner.pow.NativeRandomXHasher
import com.scruple.wallet.miner.pow.RandomXHasher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Production Android `ForegroundService` (`dataSync`) running [MinerController].
 *
 * Responsibilities:
 * - Hosts multi-threaded RandomX solo mining off the UI thread with live foreground notification
 *   displaying hashrate, accepted blocks, and Pause / Resume / Stop actions
 * - Monitors Android `PowerManager` thermal status (`THERMAL_STATUS_SEVERE`+ auto-pause)
 * - Monitors Android `BatteryManager` charging state (`requireCharging` guard) & battery temperature
 * - Holds a partial `WakeLock` strictly while actively mining/initializing and releases it
 *   immediately on pause, thermal/battery guard, error, or stop.
 */
class MinerForegroundService : Service() {

    inner class LocalBinder : Binder() {
        val service: MinerForegroundService get() = this@MinerForegroundService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var controller: MinerController
    private var wakeLock: PowerManager.WakeLock? = null
    private var powerManager: PowerManager? = null
    private var thermalListener: Any? = null
    private var batteryReceiverRegistered = false
    private var hasStartedMiningInService = false
    private var lastNotificationUpdateMs = 0L
    private var lastNotifiedStatus: MinerStatus? = null
    private var lastNotifiedBlocks: Long = -1L
    private var lastNotifiedConnecting: Boolean = false
    private var lastNotifiedFullMem: Boolean = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            applyBatteryIntent(intent)
        }
    }

    val telemetry: StateFlow<MinerTelemetry>
        get() = controller.telemetry

    override fun onCreate() {
        super.onCreate()
        MinerNotification.ensureChannel(this)

        val customFactory = hasherFactoryOverride
        controller = controllerProvider?.invoke()
            ?: MinerController(
                hasherFactory = customFactory ?: { NativeRandomXHasher(applicationContext) },
            )

        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        registerThermalMonitor()
        registerBatteryMonitor()
        observeTelemetry()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            hasStartedMiningInService = false
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_STOP -> {
                hasStartedMiningInService = false
                controller.stop()
                releaseWakeLock()
                stopForegroundCompat()
                stopSelf(startId)
                return START_NOT_STICKY
            }

            ACTION_PAUSE -> {
                controller.pause("Mining paused from notification.")
                return START_NOT_STICKY
            }

            ACTION_RESUME -> {
                controller.resume()
                return START_NOT_STICKY
            }

            else -> {
                val targetModeName = intent?.getStringExtra(EXTRA_TARGET_MODE)
                val targetMode = MinerTargetMode.entries.firstOrNull { it.name == targetModeName }
                    ?: MinerTargetMode.SOLO
                promoteToForeground(controller.telemetry.value)

                if (targetMode == MinerTargetMode.POOL) {
                    val poolConfig = parsePoolConfigFromIntent(intent)
                    if (poolConfig != null) {
                        hasStartedMiningInService = true
                        controller.startPool(
                            poolConfig = poolConfig,
                            agent = intent?.getStringExtra(EXTRA_POOL_AGENT) ?: "scruple-android",
                        )
                    } else {
                        hasStartedMiningInService = false
                        releaseWakeLock()
                        stopForegroundCompat()
                        stopSelf(startId)
                    }
                } else {
                    val config = parseConfigFromIntent(intent)
                    val workSource = workSourceProvider?.invoke()
                    if (workSource != null) {
                        hasStartedMiningInService = true
                        controller.start(workSource, config)
                    } else {
                        hasStartedMiningInService = false
                        releaseWakeLock()
                        stopForegroundCompat()
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        handleServiceTimeout(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleServiceTimeout(startId)
    }

    private fun handleServiceTimeout(startId: Int) {
        hasStartedMiningInService = false
        controller.stop()
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf(startId)
    }

    /**
     * Directly start mining from a bound client using the provided [MinerWorkSource] and [MinerConfig].
     */
    fun startMining(workSource: MinerWorkSource, config: MinerConfig) {
        promoteToForeground(controller.telemetry.value)
        hasStartedMiningInService = true
        controller.start(workSource, config)
    }

    fun pauseMining() {
        controller.pause()
    }

    fun resumeMining() {
        controller.resume()
    }

    fun stopMining() {
        controller.stop()
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        controller.stop()
        releaseWakeLock()
        unregisterThermalMonitor()
        unregisterBatteryMonitor()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeTelemetry() {
        serviceScope.launch {
            controller.telemetry.collect { state ->
                _sharedTelemetry.value = state
                syncWakeLock(state.status)

                if (
                    hasStartedMiningInService &&
                    (state.status == MinerStatus.IDLE || state.status == MinerStatus.ERROR)
                ) {
                    hasStartedMiningInService = false
                    releaseWakeLock()
                    stopForegroundCompat()
                    stopSelf()
                    return@collect
                }

                maybeUpdateNotification(state)
            }
        }
    }

    private fun promoteToForeground(telemetry: MinerTelemetry) {
        val notification = MinerNotification.buildTelemetryNotification(this, telemetry)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                MinerNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(MinerNotification.NOTIFICATION_ID, notification)
        }
        lastNotificationUpdateMs = System.currentTimeMillis()
        lastNotifiedStatus = telemetry.status
        lastNotifiedBlocks = telemetry.blocksAccepted
        lastNotifiedConnecting = telemetry.connectingPool
        lastNotifiedFullMem = telemetry.fullMemoryActive
    }

    private fun maybeUpdateNotification(telemetry: MinerTelemetry) {
        if (!telemetry.status.isRunningOrPaused) {
            return
        }
        val now = System.currentTimeMillis()
        val importantChange = telemetry.status != lastNotifiedStatus ||
            telemetry.blocksAccepted != lastNotifiedBlocks ||
            telemetry.connectingPool != lastNotifiedConnecting ||
            telemetry.fullMemoryActive != lastNotifiedFullMem
        if (!importantChange && now - lastNotificationUpdateMs < NOTIFICATION_THROTTLE_MS) {
            return
        }

        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(
            MinerNotification.NOTIFICATION_ID,
            MinerNotification.buildTelemetryNotification(this, telemetry),
        )
        lastNotificationUpdateMs = now
        lastNotifiedStatus = telemetry.status
        lastNotifiedBlocks = telemetry.blocksAccepted
        lastNotifiedConnecting = telemetry.connectingPool
        lastNotifiedFullMem = telemetry.fullMemoryActive
    }

    private fun syncWakeLock(status: MinerStatus) {
        if (status.requiresWakeLock) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }
    }

    private fun acquireWakeLock() {
        val pm = powerManager ?: return
        val existing = wakeLock
        if (existing != null && existing.isHeld) return

        val lock = existing ?: pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            WAKELOCK_TAG,
        ).apply {
            setReferenceCounted(false)
            wakeLock = this
        }
        runCatching { lock.acquire(WAKELOCK_MAX_HOLD_MS) }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) {
            runCatching { lock.release() }
        }
    }

    private fun registerThermalMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return

        controller.updateThermalState(pm.currentThermalStatus)

        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            controller.updateThermalState(status)
        }
        thermalListener = listener
        runCatching { pm.addThermalStatusListener(listener) }
    }

    private fun unregisterThermalMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return
        val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener ?: return
        runCatching { pm.removeThermalStatusListener(listener) }
        thermalListener = null
    }

    private fun registerBatteryMonitor() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(batteryReceiver, filter)
        }
        batteryReceiverRegistered = true
        if (sticky != null) {
            applyBatteryIntent(sticky)
        }
    }

    private fun unregisterBatteryMonitor() {
        if (!batteryReceiverRegistered) return
        runCatching { unregisterReceiver(batteryReceiver) }
        batteryReceiverRegistered = false
    }

    private fun applyBatteryIntent(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> {
                controller.updateBatteryState(isCharging = true)
            }
            Intent.ACTION_POWER_DISCONNECTED -> {
                controller.updateBatteryState(isCharging = false)
            }
            else -> {
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL ||
                    plugged != 0
                val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                val tempC = if (tempTenths != Int.MIN_VALUE) tempTenths / 10.0f else null
                controller.updateBatteryState(isCharging = isCharging, batteryTempC = tempC)
            }
        }
    }

    private fun parseConfigFromIntent(intent: Intent?): MinerConfig {
        if (intent == null) return MinerConfig()
        val modeName = intent.getStringExtra(EXTRA_MODE)
        val mode = MiningMode.entries.firstOrNull { it.name == modeName } ?: MiningMode.CONTINUOUS
        val threads = intent.getIntExtra(EXTRA_THREADS, MinerConfig.defaultThreads())
            .coerceIn(1, MinerConfig.maxThreads())
        val fullMemory = intent.getBooleanExtra(EXTRA_FULL_MEMORY, false)
        val requireCharging = intent.getBooleanExtra(EXTRA_REQUIRE_CHARGING, true)
        val pauseOnThermal = intent.getBooleanExtra(EXTRA_PAUSE_ON_THERMAL, true)
        val maxBatteryTempC = intent.getFloatExtra(
            EXTRA_MAX_BATTERY_TEMP_C,
            MinerConfig.DEFAULT_MAX_BATTERY_TEMP_C,
        )
        return MinerConfig(
            mode = mode,
            threads = threads,
            fullMemory = fullMemory,
            requireCharging = requireCharging,
            pauseOnThermalThrottle = pauseOnThermal,
            maxBatteryTempC = maxBatteryTempC,
        )
    }

    private fun parsePoolConfigFromIntent(intent: Intent?): PoolMiningConfig? {
        if (intent == null) return null
        val url = intent.getStringExtra(EXTRA_POOL_URL)?.takeIf { it.isNotBlank() } ?: return null
        val address = intent.getStringExtra(EXTRA_POOL_REWARD_ADDRESS)?.takeIf { it.isNotBlank() } ?: return null
        val base = parseConfigFromIntent(intent)
        return PoolMiningConfig(
            poolId = intent.getStringExtra(EXTRA_POOL_ID).orEmpty(),
            poolName = intent.getStringExtra(EXTRA_POOL_NAME).orEmpty(),
            poolUrl = url,
            workerName = intent.getStringExtra(EXTRA_POOL_WORKER).orEmpty().ifBlank { "android" },
            rewardAddress = address,
            threads = base.threads,
            fullMemory = base.fullMemory,
            requireCharging = base.requireCharging,
            pauseOnThermalThrottle = base.pauseOnThermalThrottle,
            maxBatteryTempC = base.maxBatteryTempC,
        )
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    companion object {
        const val ACTION_START = "com.scruple.wallet.miner.ACTION_START"
        const val ACTION_STOP = "com.scruple.wallet.miner.ACTION_STOP"
        const val ACTION_PAUSE = "com.scruple.wallet.miner.ACTION_PAUSE"
        const val ACTION_RESUME = "com.scruple.wallet.miner.ACTION_RESUME"

        const val EXTRA_MODE = "com.scruple.wallet.miner.EXTRA_MODE"
        const val EXTRA_THREADS = "com.scruple.wallet.miner.EXTRA_THREADS"
        const val EXTRA_FULL_MEMORY = "com.scruple.wallet.miner.EXTRA_FULL_MEMORY"
        const val EXTRA_REQUIRE_CHARGING = "com.scruple.wallet.miner.EXTRA_REQUIRE_CHARGING"
        const val EXTRA_PAUSE_ON_THERMAL = "com.scruple.wallet.miner.EXTRA_PAUSE_ON_THERMAL"
        const val EXTRA_MAX_BATTERY_TEMP_C = "com.scruple.wallet.miner.EXTRA_MAX_BATTERY_TEMP_C"
        const val EXTRA_TARGET_MODE = "com.scruple.wallet.miner.EXTRA_TARGET_MODE"
        const val EXTRA_POOL_ID = "com.scruple.wallet.miner.EXTRA_POOL_ID"
        const val EXTRA_POOL_NAME = "com.scruple.wallet.miner.EXTRA_POOL_NAME"
        const val EXTRA_POOL_URL = "com.scruple.wallet.miner.EXTRA_POOL_URL"
        const val EXTRA_POOL_WORKER = "com.scruple.wallet.miner.EXTRA_POOL_WORKER"
        const val EXTRA_POOL_REWARD_ADDRESS = "com.scruple.wallet.miner.EXTRA_POOL_REWARD_ADDRESS"
        const val EXTRA_POOL_AGENT = "com.scruple.wallet.miner.EXTRA_POOL_AGENT"

        private const val WAKELOCK_TAG = "scruple:miner_wakelock"
        private const val WAKELOCK_MAX_HOLD_MS = 12L * 60L * 60L * 1000L
        private const val NOTIFICATION_THROTTLE_MS = 1_000L

        private val _sharedTelemetry = MutableStateFlow(MinerTelemetry())
        val sharedTelemetry: StateFlow<MinerTelemetry> = _sharedTelemetry.asStateFlow()

        @Volatile
        private var controllerProvider: (() -> MinerController?)? = null

        @Volatile
        private var workSourceProvider: (() -> MinerWorkSource?)? = null

        @Volatile
        internal var hasherFactoryOverride: (() -> RandomXHasher)? = null

        /**
         * Register the application's shared [MinerController] provider so the foreground service
         * drives the exact same controller instance observed by repositories and UI.
         */
        fun registerControllerProvider(provider: (() -> MinerController?)?) {
            controllerProvider = provider
        }

        /**
         * Register the application's [MinerWorkSource] provider so starting the service via
         * [createStartIntent] can automatically begin solo mining.
         */
        fun registerWorkSourceProvider(provider: (() -> MinerWorkSource?)?) {
            workSourceProvider = provider
        }

        fun createStartIntent(context: Context, config: MinerConfig): Intent =
            Intent(context, MinerForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TARGET_MODE, MinerTargetMode.SOLO.name)
                putExtra(EXTRA_MODE, config.mode.name)
                putExtra(EXTRA_THREADS, config.threads)
                putExtra(EXTRA_FULL_MEMORY, config.fullMemory)
                putExtra(EXTRA_REQUIRE_CHARGING, config.requireCharging)
                putExtra(EXTRA_PAUSE_ON_THERMAL, config.pauseOnThermalThrottle)
                putExtra(EXTRA_MAX_BATTERY_TEMP_C, config.maxBatteryTempC)
            }

        fun createPoolStartIntent(
            context: Context,
            poolConfig: PoolMiningConfig,
            agent: String = "scruple-android",
        ): Intent =
            Intent(context, MinerForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TARGET_MODE, MinerTargetMode.POOL.name)
                putExtra(EXTRA_THREADS, poolConfig.threads)
                putExtra(EXTRA_FULL_MEMORY, poolConfig.fullMemory)
                putExtra(EXTRA_REQUIRE_CHARGING, poolConfig.requireCharging)
                putExtra(EXTRA_PAUSE_ON_THERMAL, poolConfig.pauseOnThermalThrottle)
                putExtra(EXTRA_MAX_BATTERY_TEMP_C, poolConfig.maxBatteryTempC)
                putExtra(EXTRA_POOL_ID, poolConfig.poolId)
                putExtra(EXTRA_POOL_NAME, poolConfig.poolName)
                putExtra(EXTRA_POOL_URL, poolConfig.poolUrl)
                putExtra(EXTRA_POOL_WORKER, poolConfig.workerName)
                putExtra(EXTRA_POOL_REWARD_ADDRESS, poolConfig.rewardAddress)
                putExtra(EXTRA_POOL_AGENT, agent)
            }

        fun createPauseIntent(context: Context): Intent =
            Intent(context, MinerForegroundService::class.java).apply {
                action = ACTION_PAUSE
            }

        fun createResumeIntent(context: Context): Intent =
            Intent(context, MinerForegroundService::class.java).apply {
                action = ACTION_RESUME
            }

        fun createStopIntent(context: Context): Intent =
            Intent(context, MinerForegroundService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
