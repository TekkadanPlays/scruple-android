package com.scruple.wallet.miner.pow

import android.app.ActivityManager
import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Clean RandomX hashing contract decoupled from JNI so mining loops can be unit-tested
 * deterministically without allocating native RandomX memory.
 */
interface RandomXHasher : AutoCloseable {
    /** Whether the currently initialized RandomX state uses the ~2 GB full dataset. */
    val isFullMemory: Boolean

    /** Whether native JIT compilation is active (false when running in W^X interpreted fallback). */
    val isJitActive: Boolean

    /** Currently initialized 32-byte RandomX epoch seed hash, or `null` if uninitialized. */
    val currentSeedHash: ByteArray?

    /**
     * Ensure RandomX cache (and 2 GB dataset when `fullMemory` is enabled and permitted) is
     * initialized for `seedHash`. Safe to call repeatedly with the same seed and mode.
     */
    fun initForSeed(seedHash: ByteArray, fullMemory: Boolean)

    /**
     * Compute the 32-byte RandomX hash of `input` (typically an 85-byte serialized `BlockHeader`).
     * Thread-safe across concurrent mining worker threads after `initForSeed` completes.
     */
    fun hash(input: ByteArray): ByteArray

    /**
     * Optional hook allowing a worker thread to eagerly release its per-thread native VM
     * before exiting. All remaining VMs are also released on epoch rotation and [close].
     */
    fun releaseThreadResources() {}

    override fun close()
}

/**
 * Device RAM guard gating RandomX Full-Memory mode (~2,080 MB dataset) behind >= 6 GiB total RAM
 * so Android's `lmkd` does not OOM-kill the wallet process on lower-RAM phones.
 */
object MemoryGuard {
    const val MIN_TOTAL_RAM_FOR_FULL_MEMORY_BYTES: Long = 6L * 1024L * 1024L * 1024L
    const val MIN_AVAILABLE_RAM_FOR_FULL_MEMORY_BYTES: Long = 2_800L * 1024L * 1024L
    const val LIGHT_MODE_RAM_MB: Int = 256
    const val FULL_MEMORY_RAM_MB: Int = 2_080

    data class MemoryAssessment(
        val totalRamBytes: Long,
        val availableRamBytes: Long,
        val lowMemory: Boolean,
        val fullMemorySupported: Boolean,
        val fullMemoryRecommendedNow: Boolean,
        val warningReason: String?,
    )

    fun assess(context: Context): MemoryAssessment {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return assess(
                totalRamBytes = 0L,
                availableRamBytes = 0L,
                lowMemory = true,
            )
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return assess(
            totalRamBytes = info.totalMem,
            availableRamBytes = info.availMem,
            lowMemory = info.lowMemory,
        )
    }

    fun assess(
        totalRamBytes: Long,
        availableRamBytes: Long,
        lowMemory: Boolean = false,
    ): MemoryAssessment {
        val supported = totalRamBytes >= MIN_TOTAL_RAM_FOR_FULL_MEMORY_BYTES
        val enoughFree = availableRamBytes >= MIN_AVAILABLE_RAM_FOR_FULL_MEMORY_BYTES
        val recommended = supported && enoughFree && !lowMemory
        val reason = when {
            !supported -> {
                val totalGb = totalRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
                "Full-Memory RandomX (~2 GB) requires >= 6 GB total RAM (device reports %.1f GB); using Light Mode (~256 MB)."
                    .format(totalGb)
            }
            lowMemory -> "System reports low-memory pressure; using Light Mode (~256 MB)."
            !enoughFree -> {
                val availGb = availableRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
                "Low available RAM (%.1f GB free; >= 2.8 GB recommended for 2 GB dataset); Light Mode is safer."
                    .format(availGb)
            }
            else -> null
        }
        return MemoryAssessment(
            totalRamBytes = totalRamBytes,
            availableRamBytes = availableRamBytes,
            lowMemory = lowMemory,
            fullMemorySupported = supported,
            fullMemoryRecommendedNow = recommended,
            warningReason = reason,
        )
    }

    /**
     * Gate Full-Memory mode behind >= 6 GB total RAM and non-lowMemory status,
     * safely defaulting to Light Mode (`false`) on lower-RAM devices.
     */
    fun resolveFullMemory(
        requestedFullMemory: Boolean,
        assessment: MemoryAssessment?,
    ): Boolean {
        if (!requestedFullMemory) return false
        if (assessment == null) return true
        return assessment.fullMemorySupported && !assessment.lowMemory
    }
}

/**
 * Low-level JNI binding surface matching [RandomXNative] 1-to-1 so [NativeRandomXHasher] can be
 * thoroughly tested against both the real native library and deterministic test doubles.
 */
interface RandomXBindings {
    fun isAvailable(): Boolean
    fun getRecommendedFlags(): Int
    fun createCache(key: ByteArray, flags: Int): Long
    fun releaseCache(cachePtr: Long)
    fun createDataset(flags: Int): Long
    fun initDataset(datasetPtr: Long, cachePtr: Long, startItem: Long, itemCount: Long)
    fun getDatasetItemCount(): Long
    fun releaseDataset(datasetPtr: Long)
    fun createVm(flags: Int, cachePtr: Long, datasetPtr: Long): Long
    fun calculateHash(vmPtr: Long, input: ByteArray): ByteArray
    fun releaseVm(vmPtr: Long)

    companion object {
        const val FLAG_DEFAULT = RandomXNative.FLAG_DEFAULT
        const val FLAG_LARGE_PAGES = RandomXNative.FLAG_LARGE_PAGES
        const val FLAG_HARD_AES = RandomXNative.FLAG_HARD_AES
        const val FLAG_FULL_MEM = RandomXNative.FLAG_FULL_MEM
        const val FLAG_JIT = RandomXNative.FLAG_JIT
        const val FLAG_SECURE = RandomXNative.FLAG_SECURE
    }
}

/**
 * Production [RandomXBindings] delegating directly to [RandomXNative].
 */
object NativeRandomXBindings : RandomXBindings {
    override fun isAvailable(): Boolean = RandomXNative.isAvailable()
    override fun getRecommendedFlags(): Int = RandomXNative.getRecommendedFlags()
    override fun createCache(key: ByteArray, flags: Int): Long = RandomXNative.createCache(key, flags)
    override fun releaseCache(cachePtr: Long) = RandomXNative.releaseCache(cachePtr)
    override fun createDataset(flags: Int): Long = RandomXNative.createDataset(flags)
    override fun initDataset(datasetPtr: Long, cachePtr: Long, startItem: Long, itemCount: Long) =
        RandomXNative.initDataset(datasetPtr, cachePtr, startItem, itemCount)
    override fun getDatasetItemCount(): Long = RandomXNative.getDatasetItemCount()
    override fun releaseDataset(datasetPtr: Long) = RandomXNative.releaseDataset(datasetPtr)
    override fun createVm(flags: Int, cachePtr: Long, datasetPtr: Long): Long =
        RandomXNative.createVm(flags, cachePtr, datasetPtr)
    override fun calculateHash(vmPtr: Long, input: ByteArray): ByteArray =
        RandomXNative.calculateHash(vmPtr, input)
    override fun releaseVm(vmPtr: Long) = RandomXNative.releaseVm(vmPtr)
}

/**
 * Production RandomX hasher wrapping [RandomXNative] with:
 * - Automatic Android SELinux W^X handling (`FLAG_JIT | FLAG_SECURE` -> safe fallback without JIT)
 * - Shared read-only cache (~256 MB) or full dataset (~2 GB, parallel-initialized) across workers
 * - Per-worker-thread `randomx_vm` instances with guaranteed leak-free cleanup on rotation & close
 * - [MemoryGuard] gating Full-Memory behind `>= 6 GB` total RAM (defaulting safely to Light Mode).
 */
class NativeRandomXHasher(
    private val bindings: RandomXBindings = NativeRandomXBindings,
    private val memoryAssessmentProvider: () -> MemoryGuard.MemoryAssessment? = { null },
    private val datasetInitThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8),
) : RandomXHasher, PowEngine {

    constructor(context: Context) : this(
        bindings = NativeRandomXBindings,
        memoryAssessmentProvider = { MemoryGuard.assess(context.applicationContext) },
    )

    override val algorithmName: String = "RandomX"

    private data class WorkerVm(val generation: Long, val vmPtr: Long)

    private val rwLock = ReentrantReadWriteLock()
    private val workerVms = ConcurrentHashMap<Long, WorkerVm>()

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var cachePtr: Long = 0L

    @Volatile
    private var datasetPtr: Long = 0L

    @Volatile
    private var generation: Long = 0L

    @Volatile
    private var activeFlags: Int = RandomXBindings.FLAG_DEFAULT

    @Volatile
    private var _isFullMemory: Boolean = false

    @Volatile
    private var _isJitActive: Boolean = false

    @Volatile
    private var _currentSeedHash: ByteArray? = null

    override val isFullMemory: Boolean
        get() = _isFullMemory

    override val isJitActive: Boolean
        get() = _isJitActive

    val currentFlags: Int
        get() = activeFlags

    override val currentSeedHash: ByteArray?
        get() = _currentSeedHash?.copyOf()

    override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
        require(seedHash.size == PowTarget.HASH_SIZE) {
            "RandomX seed hash must be ${PowTarget.HASH_SIZE} bytes, got ${seedHash.size}"
        }
        val assessment = memoryAssessmentProvider()
        val effectiveFullMemory = MemoryGuard.resolveFullMemory(fullMemory, assessment)

        rwLock.write {
            check(!closed) { "NativeRandomXHasher has been closed" }
            val existingSeed = _currentSeedHash
            val hasAllocation = if (_isFullMemory) datasetPtr != 0L else cachePtr != 0L
            if (
                existingSeed != null &&
                existingSeed.contentEquals(seedHash) &&
                _isFullMemory == effectiveFullMemory &&
                hasAllocation
            ) {
                return
            }

            check(bindings.isAvailable()) {
                "RandomX native library (libscruple_randomx) is not available"
            }

            // Release previous epoch / mode resources first to avoid double memory footprint.
            releaseAllNativeLocked()

            val recommended = bindings.getRecommendedFlags() and RandomXBindings.FLAG_FULL_MEM.inv()
            val candidateFlags = buildCandidateFlags(recommended)

            var selectedFlags = RandomXBindings.FLAG_DEFAULT
            var newCache = 0L
            var lastError: Throwable? = null

            for (flags in candidateFlags) {
                val createdCache = runCatching { bindings.createCache(seedHash, flags) }
                    .onFailure { lastError = it }
                    .getOrDefault(0L)
                if (createdCache == 0L) {
                    continue
                }

                // Probe VM creation immediately to detect Android SELinux W^X JIT blocks
                // before spending time initializing a 2 GB dataset or spawning worker threads.
                val probeVm = runCatching { bindings.createVm(flags, createdCache, 0L) }
                    .onFailure { lastError = it }
                    .getOrDefault(0L)
                if (probeVm == 0L) {
                    bindings.releaseCache(createdCache)
                    continue
                }
                bindings.releaseVm(probeVm)
                newCache = createdCache
                selectedFlags = flags
                break
            }

            if (newCache == 0L) {
                throw IllegalStateException(
                    "Failed to initialize RandomX cache/VM under any flag configuration",
                    lastError,
                )
            }

            var actualFullMemory = false
            var newDataset = 0L

            if (effectiveFullMemory) {
                val allocatedDataset = runCatching { bindings.createDataset(selectedFlags) }
                    .getOrDefault(0L)
                if (allocatedDataset != 0L) {
                    try {
                        initializeDatasetParallel(allocatedDataset, newCache)
                        val fullVmFlags = selectedFlags or RandomXBindings.FLAG_FULL_MEM
                        val probeFullVm = runCatching {
                            bindings.createVm(fullVmFlags, 0L, allocatedDataset)
                        }.getOrDefault(0L)
                        if (probeFullVm != 0L) {
                            bindings.releaseVm(probeFullVm)
                            newDataset = allocatedDataset
                            actualFullMemory = true
                            // Once the 2 GB dataset is initialized, the 256 MB cache is no longer
                            // needed for Full-Memory VMs; release it immediately to save mobile RAM.
                            bindings.releaseCache(newCache)
                            newCache = 0L
                        } else {
                            bindings.releaseDataset(allocatedDataset)
                        }
                    } catch (t: Throwable) {
                        bindings.releaseDataset(allocatedDataset)
                        bindings.releaseCache(newCache)
                        throw t
                    }
                }
            }

            cachePtr = newCache
            datasetPtr = newDataset
            activeFlags = selectedFlags
            _isFullMemory = actualFullMemory
            _isJitActive = (selectedFlags and RandomXBindings.FLAG_JIT) != 0
            _currentSeedHash = seedHash.copyOf()
            generation += 1L
        }
    }

    override fun hash(input: ByteArray): ByteArray {
        return rwLock.read {
            check(!closed) { "NativeRandomXHasher has been closed" }
            val activeGen = generation
            val fullMem = _isFullMemory
            val currentCache = cachePtr
            val currentDataset = datasetPtr
            check(if (fullMem) currentDataset != 0L else currentCache != 0L) {
                "RandomXHasher is not initialized; call initForSeed() first"
            }

            val tid = currentThreadId()
            var handle = workerVms[tid]
            if (handle == null || handle.generation != activeGen) {
                if (handle != null && handle.vmPtr != 0L) {
                    bindings.releaseVm(handle.vmPtr)
                }
                val vmFlags = if (fullMem) {
                    activeFlags or RandomXBindings.FLAG_FULL_MEM
                } else {
                    activeFlags
                }
                val vmPtr = if (fullMem) {
                    bindings.createVm(vmFlags, 0L, currentDataset)
                } else {
                    bindings.createVm(vmFlags, currentCache, 0L)
                }
                check(vmPtr != 0L) { "Failed to create worker RandomX VM (flags=$vmFlags)" }
                handle = WorkerVm(activeGen, vmPtr)
                workerVms[tid] = handle
            }

            val hash = bindings.calculateHash(handle.vmPtr, input)
            check(hash.size == PowTarget.HASH_SIZE) {
                "Unexpected RandomX hash length: ${hash.size}"
            }
            hash
        }
    }

    override fun releaseThreadResources() {
        rwLock.read {
            val tid = currentThreadId()
            val removed = workerVms.remove(tid)
            if (removed != null && removed.vmPtr != 0L) {
                bindings.releaseVm(removed.vmPtr)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun currentThreadId(): Long = Thread.currentThread().id

    override fun close() {
        rwLock.write {
            if (closed) return
            closed = true
            releaseAllNativeLocked()
            _currentSeedHash = null
            _isFullMemory = false
            _isJitActive = false
            activeFlags = RandomXBindings.FLAG_DEFAULT
        }
    }

    private fun releaseAllNativeLocked() {
        for ((_, handle) in workerVms) {
            if (handle.vmPtr != 0L) {
                bindings.releaseVm(handle.vmPtr)
            }
        }
        workerVms.clear()

        if (datasetPtr != 0L) {
            bindings.releaseDataset(datasetPtr)
            datasetPtr = 0L
        }
        if (cachePtr != 0L) {
            bindings.releaseCache(cachePtr)
            cachePtr = 0L
        }
    }

    private fun initializeDatasetParallel(dataset: Long, cache: Long) {
        val totalItems = bindings.getDatasetItemCount()
        if (totalItems <= 0L) return

        val workers = datasetInitThreads.coerceIn(1, 8)
        if (workers == 1 || totalItems < workers.toLong()) {
            bindings.initDataset(dataset, cache, 0L, totalItems)
            return
        }

        val itemsPerWorker = totalItems / workers
        val remainder = totalItems % workers
        val latch = CountDownLatch(workers)
        val firstError = AtomicReference<Throwable?>(null)

        var start = 0L
        val threads = ArrayList<Thread>(workers)
        for (i in 0 until workers) {
            val count = itemsPerWorker + if (i < remainder) 1L else 0L
            val chunkStart = start
            start += count

            val t = Thread(
                {
                    try {
                        bindings.initDataset(dataset, cache, chunkStart, count)
                    } catch (e: Throwable) {
                        firstError.compareAndSet(null, e)
                    } finally {
                        latch.countDown()
                    }
                },
                "scruple-rx-ds-init-$i",
            ).apply { isDaemon = true }
            threads.add(t)
            t.start()
        }

        latch.await()
        threads.forEach { it.join() }
        firstError.get()?.let { throw it }
    }

    internal companion object {
        /**
         * Build ordered RandomX flag candidates for Android W^X compatibility:
         * 1. Recommended JIT + `FLAG_SECURE` (switches pages RW <-> RX, never RWX)
         * 2. Same without `FLAG_LARGE_PAGES` (if large pages were requested and unavailable)
         * 3. Interpreted fallback (no `FLAG_JIT`, no `FLAG_SECURE`, preserving `FLAG_HARD_AES`)
         * 4. Minimal `FLAG_DEFAULT` fallback.
         */
        internal fun buildCandidateFlags(recommendedFlags: Int): List<Int> {
            val base = recommendedFlags and RandomXBindings.FLAG_FULL_MEM.inv()
            val candidates = LinkedHashSet<Int>()

            if ((base and RandomXBindings.FLAG_JIT) != 0) {
                val secureJit = base or RandomXBindings.FLAG_SECURE
                candidates.add(secureJit)
                candidates.add(secureJit and RandomXBindings.FLAG_LARGE_PAGES.inv())
            } else {
                candidates.add(base)
                candidates.add(base and RandomXBindings.FLAG_LARGE_PAGES.inv())
            }

            // W^X interpreted fallback (keeps hardware AES if supported)
            val interpreted = base and (
                RandomXBindings.FLAG_JIT or
                    RandomXBindings.FLAG_SECURE or
                    RandomXBindings.FLAG_LARGE_PAGES
                ).inv()
            candidates.add(interpreted)
            candidates.add(RandomXBindings.FLAG_DEFAULT)

            return candidates.toList()
        }
    }
}
