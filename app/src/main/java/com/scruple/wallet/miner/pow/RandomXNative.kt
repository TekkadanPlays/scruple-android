package com.scruple.wallet.miner.pow

/**
 * JNI bridge to `tevador/RandomX` C++ (`libscruple_randomx.so`).
 *
 * Handles Android W^X (`FLAG_JIT | FLAG_SECURE`) with automatic safe fallback to
 * interpreted mode when JIT code pages are restricted by the OS.
 */
object RandomXNative {
    const val FLAG_DEFAULT = 0
    const val FLAG_LARGE_PAGES = 1
    const val FLAG_HARD_AES = 2
    const val FLAG_FULL_MEM = 4
    const val FLAG_JIT = 8
    const val FLAG_SECURE = 16

    const val HASH_LEN = 32

    private val loaded: Boolean = runCatching {
        System.loadLibrary("scruple_randomx")
        true
    }.getOrDefault(false)

    fun isAvailable(): Boolean = loaded

    fun getRecommendedFlags(): Int {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        return nativeGetRecommendedFlags()
    }

    fun createCache(key: ByteArray, flags: Int): Long {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        val ptr = nativeCreateCache(key, flags)
        check(ptr != 0L) { "Failed to allocate/initialize RandomX cache (flags=$flags)" }
        return ptr
    }

    fun releaseCache(cachePtr: Long) {
        if (!loaded || cachePtr == 0L) return
        nativeReleaseCache(cachePtr)
    }

    fun createDataset(flags: Int): Long {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        val ptr = nativeCreateDataset(flags)
        check(ptr != 0L) { "Failed to allocate RandomX dataset (flags=$flags)" }
        return ptr
    }

    fun initDataset(datasetPtr: Long, cachePtr: Long, startItem: Long, itemCount: Long) {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        require(datasetPtr != 0L) { "datasetPtr must not be 0" }
        require(cachePtr != 0L) { "cachePtr must not be 0" }
        require(startItem >= 0L && itemCount >= 0L) {
            "startItem ($startItem) and itemCount ($itemCount) must be non-negative"
        }
        nativeInitDataset(datasetPtr, cachePtr, startItem, itemCount)
    }

    fun getDatasetItemCount(): Long {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        return nativeGetDatasetItemCount()
    }

    fun releaseDataset(datasetPtr: Long) {
        if (!loaded || datasetPtr == 0L) return
        nativeReleaseDataset(datasetPtr)
    }

    fun createVm(flags: Int, cachePtr: Long, datasetPtr: Long): Long {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        val ptr = nativeCreateVm(flags, cachePtr, datasetPtr)
        check(ptr != 0L) { "Failed to create RandomX VM (flags=$flags)" }
        return ptr
    }

    fun calculateHash(vmPtr: Long, input: ByteArray): ByteArray {
        check(loaded) { "Native library libscruple_randomx is not loaded" }
        require(vmPtr != 0L) { "vmPtr must not be 0" }
        val hash = nativeCalculateHash(vmPtr, input)
            ?: error("Native RandomX calculateHash failed")
        check(hash.size == HASH_LEN) {
            "Unexpected RandomX hash size: ${hash.size} (expected $HASH_LEN)"
        }
        return hash
    }

    fun releaseVm(vmPtr: Long) {
        if (!loaded || vmPtr == 0L) return
        nativeReleaseVm(vmPtr)
    }

    @JvmStatic
    private external fun nativeGetRecommendedFlags(): Int

    @JvmStatic
    private external fun nativeCreateCache(key: ByteArray, flags: Int): Long

    @JvmStatic
    private external fun nativeReleaseCache(cachePtr: Long)

    @JvmStatic
    private external fun nativeCreateDataset(flags: Int): Long

    @JvmStatic
    private external fun nativeInitDataset(
        datasetPtr: Long,
        cachePtr: Long,
        startItem: Long,
        itemCount: Long,
    )

    @JvmStatic
    private external fun nativeGetDatasetItemCount(): Long

    @JvmStatic
    private external fun nativeReleaseDataset(datasetPtr: Long)

    @JvmStatic
    private external fun nativeCreateVm(flags: Int, cachePtr: Long, datasetPtr: Long): Long

    @JvmStatic
    private external fun nativeCalculateHash(vmPtr: Long, input: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeReleaseVm(vmPtr: Long)
}
