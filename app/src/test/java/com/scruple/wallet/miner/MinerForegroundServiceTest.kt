package com.scruple.wallet.miner.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.scruple.wallet.miner.BlockSubmissionResult
import com.scruple.wallet.miner.BlockTemplate
import com.scruple.wallet.miner.ChainTip
import com.scruple.wallet.miner.MinerConfig
import com.scruple.wallet.miner.MinerController
import com.scruple.wallet.miner.MinerStatus
import com.scruple.wallet.miner.MinerTelemetry
import com.scruple.wallet.miner.MinerWorkSource
import com.scruple.wallet.miner.MiningMode
import com.scruple.wallet.miner.PayoutAddress
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.miner.pow.RandomXHasher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MinerForegroundServiceTest {

    @Before
    fun setUp() {
        // ScrupleApplication.onCreate() registers AppContainer's controller & workSource;
        // reset hooks before each test so standalone service tests stay isolated.
        MinerForegroundService.registerControllerProvider(null)
        MinerForegroundService.registerWorkSourceProvider(null)
        MinerForegroundService.hasherFactoryOverride = null
    }

    @After
    fun tearDown() {
        MinerForegroundService.registerControllerProvider(null)
        MinerForegroundService.registerWorkSourceProvider(null)
        MinerForegroundService.hasherFactoryOverride = null
        ShadowPowerManager.reset()
    }

    @Test
    fun notificationDisplaysHashrateBlocksAndContextSensitiveActions() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val miningNotification = MinerNotification.buildTelemetryNotification(
            context = context,
            telemetry = MinerTelemetry(
                status = MinerStatus.MINING,
                liveHashrateHps = 148.4,
                blocksAccepted = 2L,
                currentHeight = 42L,
                fullMemoryActive = false,
            ),
        )
        val miningTitles = miningNotification.actions?.map { it.title.toString() }.orEmpty()
        assertEquals(listOf("Pause", "Stop"), miningTitles)
        assertTrue(miningNotification.extras.getString("android.title").orEmpty().contains("#42"))
        assertTrue(miningNotification.extras.getString("android.text").orEmpty().contains("148 H/s"))
        assertTrue(miningNotification.extras.getString("android.text").orEmpty().contains("2 blocks"))

        val pausedNotification = MinerNotification.buildTelemetryNotification(
            context = context,
            telemetry = MinerTelemetry(
                status = MinerStatus.PAUSED_THERMAL,
                batteryTempC = 44.2f,
                blocksAccepted = 1L,
            ),
        )
        val pausedTitles = pausedNotification.actions?.map { it.title.toString() }.orEmpty()
        assertEquals(listOf("Resume", "Stop"), pausedTitles)
        assertTrue(pausedNotification.extras.getString("android.text").orEmpty().contains("44.2"))
    }

    @Test
    fun foregroundServiceManagesWakeLockAndNotificationActions() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        MinerForegroundService.hasherFactoryOverride = {
            object : RandomXHasher {
                override val isFullMemory: Boolean = false
                override val isJitActive: Boolean = true
                override var currentSeedHash: ByteArray? = null
                    private set

                override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
                    currentSeedHash = seedHash.copyOf()
                }

                override fun hash(input: ByteArray): ByteArray {
                    Thread.sleep(5L)
                    return ByteArray(32) { 0xff.toByte() }
                }

                override fun close() {}
            }
        }

        val dummyWorkSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip = ChainTip(10L, "aa".repeat(32))
            override suspend fun peekNextPayoutAddress(): PayoutAddress = PayoutAddress(0, "xsl1:svc_0")
            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val hdr = ByteArray(PowTarget.HEADER_SIZE).apply {
                    this[0] = 1
                    for (i in 1 until 33) this[i] = 0xaa.toByte()
                    this[73] = 0xff.toByte()
                    this[74] = 0xff.toByte()
                    this[75] = 0x0f
                    this[76] = 0x20
                }
                return BlockTemplate(
                    height = 11L,
                    prevHashHex = "aa".repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { 0x07 },
                    headerBytes = hdr,
                    blockBytes = hdr,
                )
            }

            override suspend fun submitBlock(solvedBlockBytes: ByteArray, height: Long): BlockSubmissionResult =
                BlockSubmissionResult.Accepted(height)

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress = PayoutAddress(2, "xsl1:svc_2")
        }
        MinerForegroundService.registerWorkSourceProvider { dummyWorkSource }

        val serviceController = Robolectric.buildService(
            MinerForegroundService::class.java,
            MinerForegroundService.createStartIntent(
                context,
                MinerConfig(
                    mode = MiningMode.CONTINUOUS,
                    threads = 1,
                    requireCharging = false,
                    pauseOnThermalThrottle = true,
                ),
            ),
        ).create().startCommand(0, 1)

        val service = serviceController.get()
        assertNotNull(service)

        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())

        // Wait briefly for worker coroutine to reach MINING and acquire WakeLock.
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && service.telemetry.value.status != MinerStatus.MINING) {
            mainLooper.idle()
            Thread.sleep(20L)
        }
        mainLooper.idle()
        assertEquals(MinerStatus.MINING, service.telemetry.value.status)

        val wakeLock = ShadowPowerManager.getLatestWakeLock()
        assertNotNull("WakeLock should be acquired while actively mining", wakeLock)
        assertTrue("WakeLock must be held while mining", wakeLock!!.isHeld)

        // Verify Pause action pauses mining and releases WakeLock immediately.
        service.onStartCommand(MinerForegroundService.createPauseIntent(context), 0, 2)
        val pauseDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < pauseDeadline && service.telemetry.value.status != MinerStatus.PAUSED) {
            mainLooper.idle()
            Thread.sleep(20L)
        }
        mainLooper.idle()
        assertEquals(MinerStatus.PAUSED, service.telemetry.value.status)
        assertFalse("WakeLock must be released while paused", wakeLock.isHeld)

        // Verify battery overheat broadcast auto-pauses into PAUSED_THERMAL, and Stop tears down service.
        val batteryIntent = Intent(Intent.ACTION_BATTERY_CHANGED).apply {
            putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_DISCHARGING)
            putExtra(BatteryManager.EXTRA_TEMPERATURE, 460) // 46.0°C
        }
        context.sendBroadcast(batteryIntent)
        mainLooper.idle()
        assertEquals(MinerStatus.PAUSED_THERMAL, service.telemetry.value.status)
        assertFalse("WakeLock must stay released while thermally paused", wakeLock.isHeld)

        service.onStartCommand(MinerForegroundService.createStopIntent(context), 0, 3)
        mainLooper.idle()
        serviceController.destroy()

        assertFalse("WakeLock must be released after service stop/destroy", wakeLock.isHeld)
    }

    @Test
    fun sharedControllerProviderDrivesSameInstanceAndPreservesMaxBatteryTempC() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val sharedController = MinerController(
            hasherFactory = {
                object : RandomXHasher {
                    override val isFullMemory: Boolean = false
                    override val isJitActive: Boolean = true
                    override var currentSeedHash: ByteArray? = null
                        private set

                    override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
                        currentSeedHash = seedHash.copyOf()
                    }

                    override fun hash(input: ByteArray): ByteArray {
                        Thread.sleep(5L)
                        return ByteArray(32) { 0xff.toByte() }
                    }

                    override fun close() {}
                }
            },
        )

        val workSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip = ChainTip(10L, "aa".repeat(32))
            override suspend fun peekNextPayoutAddress(): PayoutAddress = PayoutAddress(0, "xsl1:shared_0")
            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val hdr = ByteArray(PowTarget.HEADER_SIZE).apply {
                    this[0] = 1
                    for (i in 1 until 33) this[i] = 0xaa.toByte()
                    this[73] = 0xff.toByte()
                    this[74] = 0xff.toByte()
                    this[75] = 0x0f
                    this[76] = 0x20
                }
                return BlockTemplate(
                    height = 11L,
                    prevHashHex = "aa".repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { 0x07 },
                    headerBytes = hdr,
                    blockBytes = hdr,
                )
            }

            override suspend fun submitBlock(solvedBlockBytes: ByteArray, height: Long): BlockSubmissionResult =
                BlockSubmissionResult.Accepted(height)

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress = PayoutAddress(2, "xsl1:shared_2")
        }

        MinerForegroundService.registerControllerProvider { sharedController }
        MinerForegroundService.registerWorkSourceProvider { workSource }

        val customTempLimitC = 38.5f
        val startIntent = MinerForegroundService.createStartIntent(
            context,
            MinerConfig(
                mode = MiningMode.CONTINUOUS,
                threads = 1,
                requireCharging = false,
                pauseOnThermalThrottle = true,
                maxBatteryTempC = customTempLimitC,
            ),
        )
        val serviceController = Robolectric.buildService(
            MinerForegroundService::class.java,
            startIntent,
        ).create().startCommand(0, 1)
        val service = serviceController.get()
        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())

        fun waitStatus(expected: MinerStatus) {
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && sharedController.telemetry.value.status != expected) {
                mainLooper.idle()
                Thread.sleep(20L)
            }
            mainLooper.idle()
            assertEquals(expected, sharedController.telemetry.value.status)
            assertEquals(expected, MinerForegroundService.sharedTelemetry.value.status)
        }

        waitStatus(MinerStatus.MINING)
        // Custom maxBatteryTempC must round-trip intact through createStartIntent -> parseConfigFromIntent!
        assertEquals(customTempLimitC, sharedController.config.value.maxBatteryTempC, 0.001f)

        // Pause & Resume via service intents must drive the shared controller instance directly.
        service.onStartCommand(MinerForegroundService.createPauseIntent(context), 0, 2)
        waitStatus(MinerStatus.PAUSED)

        service.onStartCommand(MinerForegroundService.createResumeIntent(context), 0, 3)
        waitStatus(MinerStatus.MINING)

        // 39.5°C exceeds custom 38.5°C limit (while below default 42.0°C) -> MUST trigger PAUSED_THERMAL!
        val warmBatteryIntent = Intent(Intent.ACTION_BATTERY_CHANGED).apply {
            putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            putExtra(BatteryManager.EXTRA_TEMPERATURE, 395) // 39.5°C
        }
        context.sendBroadcast(warmBatteryIntent)
        waitStatus(MinerStatus.PAUSED_THERMAL)

        // Stop via service intent must stop the shared controller cleanly.
        val stopResult = service.onStartCommand(MinerForegroundService.createStopIntent(context), 0, 4)
        assertEquals(Service.START_NOT_STICKY, stopResult)
        waitStatus(MinerStatus.IDLE)

        serviceController.destroy()
    }

    @Test
    fun nullIntentReturnsNotStickyAndStopsSelfImmediately() {
        val serviceController = Robolectric.buildService(MinerForegroundService::class.java).create()
        val service = serviceController.get()

        val startMode = service.onStartCommand(null, 0, 1)
        assertEquals(Service.START_NOT_STICKY, startMode)
        assertTrue("Null intent must call stopSelf()", Shadows.shadowOf(service).isStoppedBySelf)

        serviceController.destroy()
    }

    @Test
    fun errorStatusAndOnTimeoutStopForegroundReleaseWakeLockAndStopSelf() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Failing workSource -> MinerStatus.ERROR must release WakeLock, stop foreground, and stopSelf().
        val failingController = MinerController(
            hasherFactory = {
                object : RandomXHasher {
                    override val isFullMemory: Boolean = false
                    override val isJitActive: Boolean = true
                    override val currentSeedHash: ByteArray? = null
                    override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {}
                    override fun hash(input: ByteArray): ByteArray = ByteArray(32)
                    override fun close() {}
                }
            },
        )
        val failingWorkSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip = ChainTip(0L, "00".repeat(32))
            override suspend fun peekNextPayoutAddress(): PayoutAddress =
                throw IllegalStateException("Wallet is locked")
            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate =
                error("unreachable")
            override suspend fun submitBlock(solvedBlockBytes: ByteArray, height: Long): BlockSubmissionResult =
                error("unreachable")
            override suspend fun onBlockAccepted(payoutAddress: PayoutAddress, acceptedHeight: Long): PayoutAddress =
                error("unreachable")
        }

        MinerForegroundService.registerControllerProvider { failingController }
        MinerForegroundService.registerWorkSourceProvider { failingWorkSource }

        val errServiceCtrl = Robolectric.buildService(
            MinerForegroundService::class.java,
            MinerForegroundService.createStartIntent(
                context,
                MinerConfig(mode = MiningMode.CONTINUOUS, threads = 1, requireCharging = false),
            ),
        ).create()
        val errService = errServiceCtrl.get()
        val startMode = errService.onStartCommand(
            MinerForegroundService.createStartIntent(
                context,
                MinerConfig(mode = MiningMode.CONTINUOUS, threads = 1, requireCharging = false),
            ),
            0,
            1,
        )
        assertEquals(Service.START_NOT_STICKY, startMode)

        val mainLooper = Shadows.shadowOf(Looper.getMainLooper())
        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline && !Shadows.shadowOf(errService).isStoppedBySelf) {
            mainLooper.idle()
            Thread.sleep(20L)
        }
        mainLooper.idle()
        assertEquals(MinerStatus.ERROR, failingController.telemetry.value.status)
        assertTrue("ERROR state must stop foreground service", Shadows.shadowOf(errService).isStoppedBySelf)
        ShadowPowerManager.getLatestWakeLock()?.let {
            assertFalse("WakeLock must be released on ERROR", it.isHeld)
        }
        errServiceCtrl.destroy()

        // 2. Android 15+/17 dataSync FGS onTimeout() must stop controller, release WakeLock, and stopSelf().
        val timeoutController = MinerController(
            hasherFactory = {
                object : RandomXHasher {
                    override val isFullMemory: Boolean = false
                    override val isJitActive: Boolean = true
                    override var currentSeedHash: ByteArray? = null
                        private set
                    override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
                        currentSeedHash = seedHash.copyOf()
                    }
                    override fun hash(input: ByteArray): ByteArray {
                        Thread.sleep(5L)
                        return ByteArray(32) { 0xff.toByte() }
                    }
                    override fun close() {}
                }
            },
        )
        val okWorkSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip = ChainTip(1L, "aa".repeat(32))
            override suspend fun peekNextPayoutAddress(): PayoutAddress = PayoutAddress(0, "xsl1:timeout_0")
            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val hdr = ByteArray(PowTarget.HEADER_SIZE).apply {
                    this[0] = 1
                    for (i in 1 until 33) this[i] = 0xaa.toByte()
                    this[73] = 0xff.toByte()
                    this[74] = 0xff.toByte()
                    this[75] = 0x0f
                    this[76] = 0x20
                }
                return BlockTemplate(1L, "aa".repeat(32), 0x200f_ffff, ByteArray(32) { 0x01 }, hdr, hdr)
            }
            override suspend fun submitBlock(solvedBlockBytes: ByteArray, height: Long): BlockSubmissionResult =
                BlockSubmissionResult.Accepted(height)
            override suspend fun onBlockAccepted(payoutAddress: PayoutAddress, acceptedHeight: Long): PayoutAddress =
                PayoutAddress(2, "xsl1:timeout_2")
        }

        MinerForegroundService.registerControllerProvider { timeoutController }
        MinerForegroundService.registerWorkSourceProvider { okWorkSource }

        val timeoutServiceCtrl = Robolectric.buildService(
            MinerForegroundService::class.java,
            MinerForegroundService.createStartIntent(
                context,
                MinerConfig(mode = MiningMode.CONTINUOUS, threads = 1, requireCharging = false),
            ),
        ).create().startCommand(0, 7)
        val timeoutService = timeoutServiceCtrl.get()

        val mineDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < mineDeadline && timeoutController.telemetry.value.status != MinerStatus.MINING) {
            mainLooper.idle()
            Thread.sleep(20L)
        }
        mainLooper.idle()
        assertEquals(MinerStatus.MINING, timeoutController.telemetry.value.status)

        timeoutService.onTimeout(7, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val stopDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < stopDeadline && timeoutController.telemetry.value.status != MinerStatus.IDLE) {
            mainLooper.idle()
            Thread.sleep(20L)
        }
        mainLooper.idle()
        assertEquals(MinerStatus.IDLE, timeoutController.telemetry.value.status)
        assertTrue("onTimeout must call stopSelf()", Shadows.shadowOf(timeoutService).isStoppedBySelf)
        ShadowPowerManager.getLatestWakeLock()?.let {
            assertFalse("WakeLock must be released on onTimeout()", it.isHeld)
        }
        timeoutServiceCtrl.destroy()
    }
}
