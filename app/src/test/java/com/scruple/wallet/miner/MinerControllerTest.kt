package com.scruple.wallet.miner

import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.miner.pow.RandomXHasher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class MinerControllerTest {

    /**
     * Deterministic fake hasher: returns all-zero (meets any target) when nonce matches
     * `winningNonceSelector(seedHash, headerBytes)`, otherwise returns all-0xFF (misses target).
     */
    private class FakeRandomXHasher(
        private val hashDelayMs: Long = 0L,
        private val winningNonceSelector: (seedHash: ByteArray, nonce: Long) -> Boolean,
    ) : RandomXHasher {
        val initCalls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val closed = AtomicBoolean(false)
        val releasedThreadCount = AtomicInteger(0)

        @Volatile
        private var seed: ByteArray? = null

        @Volatile
        private var fullMem: Boolean = false

        override val isFullMemory: Boolean get() = fullMem
        override val isJitActive: Boolean get() = true
        override val currentSeedHash: ByteArray? get() = seed?.copyOf()

        override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
            seed = seedHash.copyOf()
            fullMem = fullMemory
            initCalls.add(PowTarget.bytesToHex(seedHash) to fullMemory)
        }

        override fun hash(input: ByteArray): ByteArray {
            if (hashDelayMs > 0L) {
                Thread.sleep(hashDelayMs)
            }
            val nonce = PowTarget.readNonceLe(input)
            val s = seed ?: ByteArray(32)
            return if (winningNonceSelector(s, nonce)) {
                ByteArray(32) // 0x00..00 <= target
            } else {
                ByteArray(32) { 0xff.toByte() } // 0xff..ff > target
            }
        }

        override fun releaseThreadResources() {
            releasedThreadCount.incrementAndGet()
        }

        override fun close() {
            closed.set(true)
        }
    }

    private fun makeHeader(
        prevHashByte: Byte,
        targetBits: Int = 0x200f_ffff,
        startNonce: Long = 0L,
    ): ByteArray {
        val hdr = ByteArray(PowTarget.HEADER_SIZE)
        hdr[0] = 1
        for (i in 1 until 33) hdr[i] = prevHashByte
        for (i in 33 until 65) hdr[i] = 0x55
        hdr[73] = (targetBits and 0xFF).toByte()
        hdr[74] = ((targetBits ushr 8) and 0xFF).toByte()
        hdr[75] = ((targetBits ushr 16) and 0xFF).toByte()
        hdr[76] = ((targetBits ushr 24) and 0xFF).toByte()
        PowTarget.writeNonceLe(hdr, startNonce)
        return hdr
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(15L)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", predicate())
    }

    @Test
    fun singleBlockModeFindsBlockCommitsPayoutOnceAndClosesHasher() = runBlocking {
        val hasherRef = AtomicReference<FakeRandomXHasher>()
        val controller = MinerController(
            hasherFactory = {
                FakeRandomXHasher { _, nonce -> nonce == 17L }.also { hasherRef.set(it) }
            },
        )

        val acceptedPayouts = CopyOnWriteArrayList<Pair<PayoutAddress, Long>>()
        val cancelledPayouts = CopyOnWriteArrayList<PayoutAddress>()
        val submittedBlocks = CopyOnWriteArrayList<ByteArray>()
        val txTail = byteArrayOf(0x01, 0x09, 0x08, 0x07)

        val workSource = object : MinerWorkSource {
            private val nextEvenIndex = AtomicInteger(0)

            override suspend fun getCurrentTip(): ChainTip =
                ChainTip(height = 10L, tipHashHex = "aa".repeat(32))

            override suspend fun peekNextPayoutAddress(): PayoutAddress {
                val idx = nextEvenIndex.get()
                return PayoutAddress(idx, "xsl1:addr_$idx")
            }

            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val header = makeHeader(prevHashByte = 0xaa.toByte())
                return BlockTemplate(
                    height = 11L,
                    prevHashHex = "aa".repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { 0x01 },
                    headerBytes = header,
                    blockBytes = header + txTail,
                )
            }

            override suspend fun submitBlock(
                solvedBlockBytes: ByteArray,
                height: Long,
            ): BlockSubmissionResult {
                submittedBlocks.add(solvedBlockBytes)
                return BlockSubmissionResult.Accepted(height = height)
            }

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress {
                acceptedPayouts.add(payoutAddress to acceptedHeight)
                val nextIdx = nextEvenIndex.addAndGet(2)
                return PayoutAddress(nextIdx, "xsl1:addr_$nextIdx")
            }

            override suspend fun onMiningCancelled(payoutAddress: PayoutAddress) {
                cancelledPayouts.add(payoutAddress)
            }
        }

        controller.start(
            workSource = workSource,
            config = MinerConfig(
                mode = MiningMode.SINGLE_BLOCK,
                threads = 2,
                fullMemory = false,
                requireCharging = false,
                pauseOnThermalThrottle = false,
            ),
        )
        controller.awaitSessionCompletion()

        val state = controller.telemetry.value
        assertEquals(MinerStatus.IDLE, state.status)
        assertEquals(1L, state.blocksFound)
        assertEquals(1L, state.blocksAccepted)
        assertEquals(0L, state.blocksRejected)
        assertTrue(state.totalHashes >= 1L)
        assertNull(state.activePayoutAddress)

        // Exactly one payout committed at index 0 for block #11, never cancelled.
        assertEquals(1, acceptedPayouts.size)
        assertEquals(0, acceptedPayouts[0].first.hdIndex)
        assertEquals(11L, acceptedPayouts[0].second)
        assertTrue(cancelledPayouts.isEmpty())

        // Submitted block has winning nonce = 17 patched into header and intact tx payload.
        assertEquals(1, submittedBlocks.size)
        val submitted = submittedBlocks[0]
        assertEquals(17L, PowTarget.readNonceLe(submitted.copyOfRange(0, PowTarget.HEADER_SIZE)))
        assertArrayEquals(txTail, submitted.copyOfRange(PowTarget.HEADER_SIZE, submitted.size))

        // Hasher cleanly closed with zero leaks.
        assertTrue(hasherRef.get().closed.get())
        assertTrue(hasherRef.get().releasedThreadCount.get() >= 2)
    }

    @Test
    fun continuousModeRotatesEvenAddressesAndReinitializesOnEpochSeedChange() = runBlocking {
        val hasherRef = AtomicReference<FakeRandomXHasher>()
        val controller = MinerController(
            hasherFactory = {
                FakeRandomXHasher { _, nonce -> nonce == 5L }.also { hasherRef.set(it) }
            },
        )

        val currentHeight = AtomicLong(2110L)
        val nextEvenIndex = AtomicInteger(0)
        val committedIndices = CopyOnWriteArrayList<Int?>()
        val templatePayouts = CopyOnWriteArrayList<Int?>()

        val workSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip {
                val h = currentHeight.get()
                return ChainTip(height = h, tipHashHex = "%02x".format((h and 0xFF).toInt()).repeat(32))
            }

            override suspend fun peekNextPayoutAddress(): PayoutAddress {
                val idx = nextEvenIndex.get()
                return PayoutAddress(idx, "xsl1:even_$idx")
            }

            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                templatePayouts.add(payoutAddress.hdIndex)
                val tipH = currentHeight.get()
                val nextH = tipH + 1L
                val tipByte = (tipH and 0xFF).toByte()
                // Cross RandomX epoch boundary at height 2112!
                val seedByte = if (nextH < 2112L) 0x10.toByte() else 0x20.toByte()
                val header = makeHeader(prevHashByte = tipByte)
                return BlockTemplate(
                    height = nextH,
                    prevHashHex = "%02x".format((tipH and 0xFF).toInt()).repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { seedByte },
                    headerBytes = header,
                    blockBytes = header,
                )
            }

            override suspend fun submitBlock(
                solvedBlockBytes: ByteArray,
                height: Long,
            ): BlockSubmissionResult {
                currentHeight.set(height)
                return BlockSubmissionResult.Accepted(height = height)
            }

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress {
                committedIndices.add(payoutAddress.hdIndex)
                val next = nextEvenIndex.addAndGet(2)
                return PayoutAddress(next, "xsl1:even_$next")
            }
        }

        controller.start(
            workSource = workSource,
            config = MinerConfig(
                mode = MiningMode.CONTINUOUS,
                threads = 2,
                requireCharging = false,
                pauseOnThermalThrottle = false,
            ),
        )

        waitUntil { controller.telemetry.value.blocksAccepted >= 3L }
        controller.stopAndJoin()

        assertTrue(committedIndices.size >= 3)
        assertEquals(listOf(0, 2, 4), committedIndices.take(3))
        // Seed crossed height 2111 -> 2112: RandomX must have initialized for BOTH seeds!
        val distinctSeeds = hasherRef.get().initCalls.map { it.first }.distinct()
        assertEquals(2, distinctSeeds.size)
        assertTrue(hasherRef.get().closed.get())
    }

    @Test
    fun tipChangeRefreshesTemplateWithoutBurningPayoutAddress() = runBlocking {
        val tipHashRef = AtomicReference("11".repeat(32))
        val tipHeightRef = AtomicLong(1L)
        val fetchedHeights = CopyOnWriteArrayList<Long>()
        val committedCount = AtomicInteger(0)

        // Only solve when mining height 3 (prevHash == 0x22..); height 2 (0x11..) never solves.
        val controller = MinerController(
            hasherFactory = {
                FakeRandomXHasher(hashDelayMs = 2L) { _, nonce ->
                    tipHeightRef.get() == 2L && nonce == 4L
                }
            },
        )

        val workSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip =
                ChainTip(height = tipHeightRef.get(), tipHashHex = tipHashRef.get())

            override suspend fun peekNextPayoutAddress(): PayoutAddress =
                PayoutAddress(0, "xsl1:unburned_0")

            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val h = tipHeightRef.get() + 1L
                fetchedHeights.add(h)
                val prevByte = if (h == 2L) 0x11.toByte() else 0x22.toByte()
                val header = makeHeader(prevHashByte = prevByte)
                return BlockTemplate(
                    height = h,
                    prevHashHex = if (h == 2L) "11".repeat(32) else "22".repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { 0x0a },
                    headerBytes = header,
                    blockBytes = header,
                )
            }

            override suspend fun submitBlock(
                solvedBlockBytes: ByteArray,
                height: Long,
            ): BlockSubmissionResult = BlockSubmissionResult.Accepted(height = height)

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress {
                committedCount.incrementAndGet()
                assertEquals(0, payoutAddress.hdIndex)
                assertEquals(3L, acceptedHeight)
                return PayoutAddress(2, "xsl1:next_2")
            }
        }

        controller.start(
            workSource = workSource,
            config = MinerConfig(
                mode = MiningMode.SINGLE_BLOCK,
                threads = 1,
                requireCharging = false,
                pauseOnThermalThrottle = false,
                tipPollIntervalMs = 50L,
            ),
        )

        // Wait until height #2 template is actively being mined.
        waitUntil { controller.telemetry.value.status == MinerStatus.MINING && controller.telemetry.value.currentHeight == 2L }

        // Advance external chain tip -> watcher must cancel height #2 and fetch height #3.
        tipHeightRef.set(2L)
        tipHashRef.set("22".repeat(32))

        controller.awaitSessionCompletion()

        assertTrue(fetchedHeights.contains(2L))
        assertTrue(fetchedHeights.contains(3L))
        assertEquals(1, committedCount.get())
        assertEquals(1L, controller.telemetry.value.blocksAccepted)
    }

    @Test
    fun stopOrRejectionNeverBurnsPayoutAddress() = runBlocking {
        val nextEvenIndex = AtomicInteger(6)
        val acceptedCalls = AtomicInteger(0)
        val cancelledCalls = AtomicInteger(0)
        val rejectFirstBlock = AtomicBoolean(true)

        val controller = MinerController(
            hasherFactory = {
                FakeRandomXHasher(hashDelayMs = 2L) { _, nonce ->
                    // First attempt finds a block (which will be rejected); after that never solves.
                    rejectFirstBlock.get() && nonce == 3L
                }
            },
        )

        val workSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip =
                ChainTip(height = 10L, tipHashHex = "aa".repeat(32))

            override suspend fun peekNextPayoutAddress(): PayoutAddress {
                val idx = nextEvenIndex.get()
                return PayoutAddress(idx, "xsl1:addr_$idx")
            }

            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val header = makeHeader(prevHashByte = 0xaa.toByte())
                return BlockTemplate(
                    height = 11L,
                    prevHashHex = "aa".repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { 0x05 },
                    headerBytes = header,
                    blockBytes = header,
                )
            }

            override suspend fun submitBlock(
                solvedBlockBytes: ByteArray,
                height: Long,
            ): BlockSubmissionResult {
                rejectFirstBlock.set(false)
                return BlockSubmissionResult.Rejected("stale block")
            }

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress {
                acceptedCalls.incrementAndGet()
                val next = nextEvenIndex.addAndGet(2)
                return PayoutAddress(next, "xsl1:addr_$next")
            }

            override suspend fun onMiningCancelled(payoutAddress: PayoutAddress) {
                cancelledCalls.incrementAndGet()
                assertEquals(6, payoutAddress.hdIndex)
            }
        }

        controller.start(
            workSource = workSource,
            config = MinerConfig(
                mode = MiningMode.SINGLE_BLOCK,
                threads = 1,
                requireCharging = false,
                pauseOnThermalThrottle = false,
            ),
        )

        // Wait for the rejected submission to be recorded, then stop before finding another block.
        waitUntil { controller.telemetry.value.blocksRejected >= 1L }
        assertEquals(6, controller.telemetry.value.activePayoutAddress?.hdIndex)

        controller.stopAndJoin()

        assertEquals(0, acceptedCalls.get())
        assertEquals(1, cancelledCalls.get())
        assertEquals(6, nextEvenIndex.get()) // Index 6 was NEVER burned!
        assertEquals(MinerStatus.IDLE, controller.telemetry.value.status)
    }

    @Test
    fun hashrateTelemetryAndThermalBatteryAutoPauseTransitions() = runBlocking {
        val controller = MinerController(
            hasherFactory = {
                // Never solves; hashes continuously at ~200 H/s (5ms per hash on 1 thread).
                FakeRandomXHasher(hashDelayMs = 5L) { _, _ -> false }
            },
            maxLogEntries = 8,
        )

        val workSource = object : MinerWorkSource {
            override suspend fun getCurrentTip(): ChainTip =
                ChainTip(height = 1L, tipHashHex = "cc".repeat(32))

            override suspend fun peekNextPayoutAddress(): PayoutAddress =
                PayoutAddress(0, "xsl1:telemetry_0")

            override suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate {
                val header = makeHeader(prevHashByte = 0xcc.toByte())
                return BlockTemplate(
                    height = 2L,
                    prevHashHex = "cc".repeat(32),
                    targetBits = 0x200f_ffff,
                    seedHash = ByteArray(32) { 0x09 },
                    headerBytes = header,
                    blockBytes = header,
                )
            }

            override suspend fun submitBlock(
                solvedBlockBytes: ByteArray,
                height: Long,
            ): BlockSubmissionResult = BlockSubmissionResult.Accepted(height)

            override suspend fun onBlockAccepted(
                payoutAddress: PayoutAddress,
                acceptedHeight: Long,
            ): PayoutAddress = PayoutAddress(2, "xsl1:telemetry_2")
        }

        // Start unplugged with requireCharging = true -> MUST immediately enter PAUSED_BATTERY.
        controller.updateBatteryState(isCharging = false, batteryTempC = 32.0f)
        controller.updateThermalState(thermalStatus = 0)
        controller.start(
            workSource = workSource,
            config = MinerConfig(
                mode = MiningMode.CONTINUOUS,
                threads = 1,
                requireCharging = true,
                pauseOnThermalThrottle = true,
                hashrateSampleWindowMs = 200L,
                tipPollIntervalMs = 50L,
            ),
        )

        waitUntil { controller.telemetry.value.status == MinerStatus.PAUSED_BATTERY }
        assertEquals(0.0, controller.telemetry.value.liveHashrateHps, 0.001)

        // Plug in charger -> transitions to MINING and accumulates live & peak hashrate.
        controller.updateBatteryState(isCharging = true, batteryTempC = 33.0f)
        waitUntil {
            val t = controller.telemetry.value
            t.status == MinerStatus.MINING && t.liveHashrateHps > 0.0 && t.totalHashes > 0L
        }
        val miningSnap = controller.telemetry.value
        assertTrue(miningSnap.liveHashrateHps > 0.0)
        assertTrue(miningSnap.peakHashrateHps >= miningSnap.liveHashrateHps)
        assertTrue(miningSnap.logs.size <= 8)

        // Trigger Android THERMAL_STATUS_SEVERE (4) -> auto-pauses into PAUSED_THERMAL.
        controller.updateThermalState(thermalStatus = MinerConfig.THERMAL_STATUS_SEVERE, batteryTempC = 44.5f)
        waitUntil { controller.telemetry.value.status == MinerStatus.PAUSED_THERMAL }
        assertEquals(0.0, controller.telemetry.value.liveHashrateHps, 0.001)
        assertEquals(0, controller.telemetry.value.activeThreads)

        // Cool down -> auto-resumes MINING.
        controller.updateThermalState(thermalStatus = 1, batteryTempC = 36.0f)
        waitUntil { controller.telemetry.value.status == MinerStatus.MINING }

        // Manual pause & resume from notification controls.
        controller.pause()
        waitUntil { controller.telemetry.value.status == MinerStatus.PAUSED }
        assertEquals(0.0, controller.telemetry.value.liveHashrateHps, 0.001)

        controller.resume()
        waitUntil { controller.telemetry.value.status == MinerStatus.MINING }

        // Unplug charger again -> PAUSED_BATTERY.
        controller.updateBatteryState(isCharging = false)
        waitUntil { controller.telemetry.value.status == MinerStatus.PAUSED_BATTERY }

        controller.stopAndJoin()
        assertEquals(MinerStatus.IDLE, controller.telemetry.value.status)
        assertTrue(controller.telemetry.value.logs.size <= 8)
    }
}
