package com.scruple.wallet.miner.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class RandomXHasherTest {

    private class FakeRandomXBindings(
        private val recommendedFlags: Int = RandomXBindings.FLAG_JIT or RandomXBindings.FLAG_HARD_AES,
        private val failJitVm: Boolean = false,
        private val failDatasetAlloc: Boolean = false,
        private val datasetItemCount: Long = 1000L,
    ) : RandomXBindings {
        private val nextHandle = AtomicLong(100L)
        val activeCaches = ConcurrentHashMap.newKeySet<Long>()
        val activeDatasets = ConcurrentHashMap.newKeySet<Long>()
        val activeVms = ConcurrentHashMap.newKeySet<Long>()
        val createdVmCount = AtomicInteger(0)
        val releasedVmCount = AtomicInteger(0)
        val cacheFlagsAttempted = mutableListOf<Int>()
        val initializedItems = AtomicLong(0L)

        override fun isAvailable(): Boolean = true

        override fun getRecommendedFlags(): Int = recommendedFlags

        override fun createCache(key: ByteArray, flags: Int): Long {
            synchronized(cacheFlagsAttempted) { cacheFlagsAttempted.add(flags) }
            val ptr = nextHandle.incrementAndGet()
            activeCaches.add(ptr)
            return ptr
        }

        override fun releaseCache(cachePtr: Long) {
            activeCaches.remove(cachePtr)
        }

        override fun createDataset(flags: Int): Long {
            if (failDatasetAlloc) {
                throw IllegalStateException("Simulated OOM allocating 2 GB dataset")
            }
            val ptr = nextHandle.incrementAndGet()
            activeDatasets.add(ptr)
            return ptr
        }

        override fun initDataset(datasetPtr: Long, cachePtr: Long, startItem: Long, itemCount: Long) {
            check(activeDatasets.contains(datasetPtr))
            check(activeCaches.contains(cachePtr))
            initializedItems.addAndGet(itemCount)
        }

        override fun getDatasetItemCount(): Long = datasetItemCount

        override fun releaseDataset(datasetPtr: Long) {
            activeDatasets.remove(datasetPtr)
        }

        override fun createVm(flags: Int, cachePtr: Long, datasetPtr: Long): Long {
            if (failJitVm && (flags and RandomXBindings.FLAG_JIT) != 0) {
                throw IllegalStateException("SELinux W^X blocked JIT VM creation")
            }
            val ptr = nextHandle.incrementAndGet()
            activeVms.add(ptr)
            createdVmCount.incrementAndGet()
            return ptr
        }

        override fun calculateHash(vmPtr: Long, input: ByteArray): ByteArray {
            check(activeVms.contains(vmPtr)) { "Use-after-free detected on vmPtr=$vmPtr" }
            val out = ByteArray(32)
            out[0] = (input.lastOrNull() ?: 0)
            out[31] = (vmPtr and 0xFF).toByte()
            return out
        }

        override fun releaseVm(vmPtr: Long) {
            if (activeVms.remove(vmPtr)) {
                releasedVmCount.incrementAndGet()
            }
        }
    }

    @Test
    fun memoryGuardGatesFullMemoryBehind6GbTotalRam() {
        val gb = 1024L * 1024L * 1024L

        // 4 GB phone: Full-Memory MUST be blocked -> defaults safely to Light Mode.
        val lowRamDevice = MemoryGuard.assess(totalRamBytes = 4L * gb, availableRamBytes = 3L * gb)
        assertFalse(lowRamDevice.fullMemorySupported)
        assertFalse(lowRamDevice.fullMemoryRecommendedNow)
        assertNotNull(lowRamDevice.warningReason)
        assertFalse(MemoryGuard.resolveFullMemory(requestedFullMemory = true, assessment = lowRamDevice))

        // 6 GB phone with 3.5 GB free: Full-Memory permitted & recommended.
        val midRamDevice = MemoryGuard.assess(totalRamBytes = 6L * gb, availableRamBytes = (3.5 * gb).toLong())
        assertTrue(midRamDevice.fullMemorySupported)
        assertTrue(midRamDevice.fullMemoryRecommendedNow)
        assertNull(midRamDevice.warningReason)
        assertTrue(MemoryGuard.resolveFullMemory(requestedFullMemory = true, assessment = midRamDevice))
        assertFalse(MemoryGuard.resolveFullMemory(requestedFullMemory = false, assessment = midRamDevice))

        // 8 GB phone under active OS lowMemory pressure: safely gated to Light Mode.
        val pressuredDevice = MemoryGuard.assess(totalRamBytes = 8L * gb, availableRamBytes = 4L * gb, lowMemory = true)
        assertTrue(pressuredDevice.fullMemorySupported)
        assertFalse(pressuredDevice.fullMemoryRecommendedNow)
        assertFalse(MemoryGuard.resolveFullMemory(requestedFullMemory = true, assessment = pressuredDevice))
    }

    @Test
    fun androidWxJitFailureFallsBackToInterpretedWithoutLeaks() {
        val bindings = FakeRandomXBindings(
            recommendedFlags = RandomXBindings.FLAG_JIT or RandomXBindings.FLAG_HARD_AES,
            failJitVm = true,
        )
        val hasher = NativeRandomXHasher(bindings = bindings)
        val seed = ByteArray(32) { 0x11 }

        hasher.initForSeed(seed, fullMemory = false)

        // First attempt must include FLAG_JIT | FLAG_SECURE; second must drop JIT & SECURE but keep HARD_AES.
        assertTrue(bindings.cacheFlagsAttempted.size >= 2)
        assertEquals(
            RandomXBindings.FLAG_JIT or RandomXBindings.FLAG_SECURE or RandomXBindings.FLAG_HARD_AES,
            bindings.cacheFlagsAttempted[0],
        )
        assertFalse(hasher.isJitActive)
        assertFalse(hasher.isFullMemory)
        assertEquals(RandomXBindings.FLAG_HARD_AES, hasher.currentFlags)
        assertEquals(1, bindings.activeCaches.size)

        val hash = hasher.hash(ByteArray(PowTarget.HEADER_SIZE) { 0x42 })
        assertEquals(32, hash.size)

        hasher.close()
        assertEquals(0, bindings.activeCaches.size)
        assertEquals(0, bindings.activeDatasets.size)
        assertEquals(0, bindings.activeVms.size)
    }

    @Test
    fun fullMemoryInitializesDatasetInParallelAndReleasesCache() {
        val gb = 1024L * 1024L * 1024L
        val bindings = FakeRandomXBindings(
            recommendedFlags = RandomXBindings.FLAG_JIT or RandomXBindings.FLAG_HARD_AES,
            datasetItemCount = 1007L, // non-multiple of thread count to test remainder handling
        )
        val hasher = NativeRandomXHasher(
            bindings = bindings,
            memoryAssessmentProvider = { MemoryGuard.assess(8L * gb, 4L * gb) },
            datasetInitThreads = 4,
        )
        val seed = ByteArray(32) { 0x22 }

        hasher.initForSeed(seed, fullMemory = true)

        assertTrue(hasher.isFullMemory)
        assertTrue(hasher.isJitActive)
        assertEquals(1007L, bindings.initializedItems.get())
        // 256 MB cache should have been released after dataset init completed.
        assertEquals(0, bindings.activeCaches.size)
        assertEquals(1, bindings.activeDatasets.size)

        // Concurrent worker threads each create and reuse their own VM sharing the 1 dataset.
        val workerThreads = 4
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(workerThreads)
        val workers = (0 until workerThreads).map { idx ->
            Thread {
                startLatch.await()
                try {
                    repeat(10) {
                        val res = hasher.hash(ByteArray(PowTarget.HEADER_SIZE) { idx.toByte() })
                        assertEquals(32, res.size)
                    }
                } finally {
                    hasher.releaseThreadResources()
                    doneLatch.countDown()
                }
            }.apply { start() }
        }
        startLatch.countDown()
        doneLatch.await()
        workers.forEach { it.join() }

        assertEquals(0, bindings.activeVms.size)

        // Rotating to a new seed releases the old dataset and allocates a fresh one.
        val seed2 = ByteArray(32) { 0x33 }
        hasher.initForSeed(seed2, fullMemory = true)
        assertEquals(1, bindings.activeDatasets.size)
        assertEquals(2014L, bindings.initializedItems.get())

        hasher.close()
        assertEquals(0, bindings.activeCaches.size)
        assertEquals(0, bindings.activeDatasets.size)
        assertEquals(0, bindings.activeVms.size)
    }

    @Test
    fun datasetAllocationFailureGracefullyFallsBackToLightMode() {
        val gb = 1024L * 1024L * 1024L
        val bindings = FakeRandomXBindings(failDatasetAlloc = true)
        val hasher = NativeRandomXHasher(
            bindings = bindings,
            memoryAssessmentProvider = { MemoryGuard.assess(8L * gb, 4L * gb) },
        )

        hasher.initForSeed(ByteArray(32) { 0x55 }, fullMemory = true)

        assertFalse(hasher.isFullMemory)
        assertEquals(1, bindings.activeCaches.size)
        assertEquals(0, bindings.activeDatasets.size)
        assertEquals(32, hasher.hash(ByteArray(85)).size)

        hasher.close()
        assertEquals(0, bindings.activeCaches.size)
        assertEquals(0, bindings.activeVms.size)
    }

    @Test
    fun realNativeHasherMatchesReferenceDevnetPowVectorWhenAvailable() {
        if (!RandomXNative.isAvailable()) {
            return
        }
        val seed = PowTarget.hexToBytes("b6f173fdd458b9d290db0e5fcb4f390d41c50c2ad34746482833ea910e4161e7")
        val header0 = PowTarget.hexToBytes(
            "01aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaabbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb0ab1106b00000000ffff0f200000000000000000"
        )
        val header22 = PowTarget.withNonce(header0, 22L)

        NativeRandomXHasher().use { hasher ->
            hasher.initForSeed(seed, fullMemory = false)
            val hash0 = hasher.hash(header0)
            assertEquals(
                "82472846786cb8a184a1bbf15854c495d7ab95cfae1fc3ba2d99d0e6d09de234",
                PowTarget.bytesToHex(hash0),
            )
            assertFalse(PowTarget.hashMeetsTargetBits(hash0, 0x200f_ffffu))

            val hash22 = hasher.hash(header22)
            assertEquals(
                "045c304f4fa2ace74b0ad068256e713da9d3006a097ba4cba84e50f8021c754c",
                PowTarget.bytesToHex(hash22),
            )
            assertTrue(PowTarget.hashMeetsTargetBits(hash22, 0x200f_ffffu))
        }
    }
}
