package com.scruple.wallet.miner

import com.scruple.wallet.miner.pow.PowTarget

/**
 * Solo mining execution mode mirroring `scruple-gui` (`gui/src/miner.rs`).
 */
enum class MiningMode {
    /** Continuously mine blocks, rotating to a fresh unused even payout address after each accepted block. */
    CONTINUOUS,

    /** Mine until one block is found and accepted (or cancelled), rotating payout address strictly on acceptance. */
    SINGLE_BLOCK,
}

/** Whether the active miner targets a direct node (`SOLO`) or an open `scruple-pool-v1` server (`POOL`). */
enum class MinerTargetMode {
    SOLO,
    POOL,
}

/**
 * Lifecycle and health status of the mobile RandomX miner.
 */
enum class MinerStatus {
    IDLE,
    INITIALIZING_RANDOMX,
    MINING,
    PAUSED,
    PAUSED_THERMAL,
    PAUSED_BATTERY,
    ERROR;

    val isRunningOrPaused: Boolean
        get() = this != IDLE && this != ERROR

    val isPaused: Boolean
        get() = this == PAUSED || this == PAUSED_THERMAL || this == PAUSED_BATTERY

    val requiresWakeLock: Boolean
        get() = this == MINING || this == INITIALIZING_RANDOMX
}

/**
 * Configuration for a solo RandomX mining session.
 */
data class MinerConfig(
    val mode: MiningMode = MiningMode.CONTINUOUS,
    val threads: Int = defaultThreads(),
    val fullMemory: Boolean = false,
    val requireCharging: Boolean = true,
    val pauseOnThermalThrottle: Boolean = true,
    val maxBatteryTempC: Float = DEFAULT_MAX_BATTERY_TEMP_C,
    val tipPollIntervalMs: Long = DEFAULT_TIP_POLL_INTERVAL_MS,
    val hashrateSampleWindowMs: Long = DEFAULT_HASHRATE_WINDOW_MS,
    val templateRefreshIntervalMs: Long = DEFAULT_TEMPLATE_REFRESH_INTERVAL_MS,
) {
    init {
        require(threads >= 1) { "threads must be >= 1, got $threads" }
        require(tipPollIntervalMs > 0L) { "tipPollIntervalMs must be > 0" }
        require(hashrateSampleWindowMs > 0L) { "hashrateSampleWindowMs must be > 0" }
        require(templateRefreshIntervalMs > 0L) { "templateRefreshIntervalMs must be > 0" }
    }

    companion object {
        const val DEFAULT_MAX_BATTERY_TEMP_C = 42.0f
        const val DEFAULT_TIP_POLL_INTERVAL_MS = 200L
        const val DEFAULT_HASHRATE_WINDOW_MS = 1_000L
        const val DEFAULT_TEMPLATE_REFRESH_INTERVAL_MS = 45_000L

        /** Android `PowerManager.THERMAL_STATUS_SEVERE` (API 29+). */
        const val THERMAL_STATUS_SEVERE = 4

        fun maxThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 64)

        fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 2)
    }
}

/**
 * Configuration for an open `scruple-pool-v1` WebSocket pool mining session.
 */
data class PoolMiningConfig(
    val poolId: String = "",
    val poolName: String = "",
    val poolUrl: String,
    val workerName: String = "android",
    val rewardAddress: String,
    val threads: Int = MinerConfig.defaultThreads(),
    val fullMemory: Boolean = false,
    val requireCharging: Boolean = true,
    val pauseOnThermalThrottle: Boolean = true,
    val maxBatteryTempC: Float = MinerConfig.DEFAULT_MAX_BATTERY_TEMP_C,
    val hashrateSampleWindowMs: Long = MinerConfig.DEFAULT_HASHRATE_WINDOW_MS,
) {
    init {
        require(threads >= 1) { "threads must be >= 1, got $threads" }
        require(hashrateSampleWindowMs > 0L) { "hashrateSampleWindowMs must be > 0" }
    }

    fun toMinerConfig(): MinerConfig = MinerConfig(
        mode = MiningMode.CONTINUOUS,
        threads = threads,
        fullMemory = fullMemory,
        requireCharging = requireCharging,
        pauseOnThermalThrottle = pauseOnThermalThrottle,
        maxBatteryTempC = maxBatteryTempC,
        hashrateSampleWindowMs = hashrateSampleWindowMs,
    )
}

/**
 * Candidate or active mining payout receive address (even HD index `0, 2, 4, ...`).
 */
data class PayoutAddress(
    val hdIndex: Int?,
    val address: String,
    val displayAddress: String = address,
)

enum class MinerLogLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

/**
 * Timestamped entry in the miner telemetry ring buffer.
 */
data class MinerLogEntry(
    val timestampEpochMs: Long,
    val level: MinerLogLevel,
    val message: String,
) {
    val isError: Boolean get() = level == MinerLogLevel.ERROR
    val timestampEpochSecs: Long get() = timestampEpochMs / 1000L
}

/**
 * Immutable snapshot of live miner telemetry emitted via `StateFlow`.
 */
data class MinerTelemetry(
    val status: MinerStatus = MinerStatus.IDLE,
    val targetMode: MinerTargetMode = MinerTargetMode.SOLO,
    val mode: MiningMode = MiningMode.CONTINUOUS,
    val liveHashrateHps: Double = 0.0,
    val peakHashrateHps: Double = 0.0,
    val totalHashes: Long = 0L,
    val bestDifficultyRoll: ULong = 0uL,
    val blocksFound: Long = 0L,
    val blocksAccepted: Long = 0L,
    val blocksRejected: Long = 0L,
    val currentHeight: Long = 0L,
    val currentTargetBits: Int = 0,
    val currentTargetBitsHex: String = "0x00000000",
    val currentDifficultyWork: String = "0",
    val activePayoutAddress: PayoutAddress? = null,
    val fullMemoryRequested: Boolean = false,
    val fullMemoryActive: Boolean = false,
    val jitActive: Boolean = false,
    val activeThreads: Int = 0,
    val uptimeMillis: Long = 0L,
    val isCharging: Boolean = false,
    val batteryTempC: Float? = null,
    val thermalStatus: Int = 0,
    val poolConnected: Boolean = false,
    val connectingPool: Boolean = false,
    val poolName: String = "",
    val poolUrl: String = "",
    val poolNetwork: String = "",
    val poolFeeBps: Int = 0,
    val poolWorkerId: String = "",
    val poolShareDifficulty: ULong = 0uL,
    val poolAcceptedShares: ULong = 0uL,
    val poolRejectedShares: ULong = 0uL,
    val poolPendingGrains: ULong = 0uL,
    val poolPaidGrains: ULong = 0uL,
    val poolMinPayoutGrains: ULong = 0uL,
    val poolHashrateHps: Double = 0.0,
    val poolWorkers: Int = 0,
    val lastError: String? = null,
    val logs: List<MinerLogEntry> = emptyList(),
) {
    val liveHashrateRounded: Long get() = liveHashrateHps.toLong()
}

/**
 * Candidate block template returned by a Scruple node (`get_block_template` RPC).
 */
data class BlockTemplate(
    val height: Long,
    val prevHashHex: String,
    val targetBits: Int,
    val seedHash: ByteArray,
    val headerBytes: ByteArray,
    val blockBytes: ByteArray,
) {
    init {
        require(seedHash.size == PowTarget.HASH_SIZE) {
            "seedHash must be ${PowTarget.HASH_SIZE} bytes, got ${seedHash.size}"
        }
        require(headerBytes.size == PowTarget.HEADER_SIZE) {
            "headerBytes must be ${PowTarget.HEADER_SIZE} bytes, got ${headerBytes.size}"
        }
        require(blockBytes.size >= PowTarget.HEADER_SIZE) {
            "blockBytes must be at least ${PowTarget.HEADER_SIZE} bytes, got ${blockBytes.size}"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BlockTemplate) return false
        return height == other.height &&
            prevHashHex == other.prevHashHex &&
            targetBits == other.targetBits &&
            seedHash.contentEquals(other.seedHash) &&
            headerBytes.contentEquals(other.headerBytes) &&
            blockBytes.contentEquals(other.blockBytes)
    }

    override fun hashCode(): Int {
        var result = height.hashCode()
        result = 31 * result + prevHashHex.hashCode()
        result = 31 * result + targetBits
        result = 31 * result + seedHash.contentHashCode()
        result = 31 * result + headerBytes.contentHashCode()
        result = 31 * result + blockBytes.contentHashCode()
        return result
    }
}

/**
 * Current chain tip snapshot polled by the 200ms tip-change watcher.
 */
data class ChainTip(
    val height: Long,
    val tipHashHex: String,
)

/**
 * Outcome of submitting a solved block to the Scruple node (`submit_block` RPC).
 */
sealed class BlockSubmissionResult {
    data class Accepted(
        val height: Long,
        val blockHashHex: String? = null,
    ) : BlockSubmissionResult()

    data class Rejected(
        val reason: String,
    ) : BlockSubmissionResult()
}

/**
 * Clean callback abstraction decoupling `miner/` from `network/` and `core/` until app wiring.
 *
 * **Payout Address Non-Burn Invariant:**
 * - [peekNextPayoutAddress] resolves and returns the lowest unused even receive address WITHOUT
 *   marking it as used or burning it if mining stops or is cancelled.
 * - [onBlockAccepted] is invoked STRICTLY after [submitBlock] returns [BlockSubmissionResult.Accepted];
 *   it commits/auto-labels the mined address and coinbase outpoint (`"<height>:0:0"`) as
 *   `"Mined block #<height>"`, persists the wallet, and returns the next unused even receive address.
 */
interface MinerWorkSource {
    /** Fetch the current chain tip for fast 200ms stale-template detection. */
    suspend fun getCurrentTip(): ChainTip

    /**
     * Resolve the candidate unused even receive address (`0, 2, 4, ...`) WITHOUT burning it on cancel.
     */
    suspend fun peekNextPayoutAddress(): PayoutAddress

    /**
     * Request a block template paying the coinbase reward to `payoutAddress`.
     */
    suspend fun fetchBlockTemplate(payoutAddress: PayoutAddress): BlockTemplate

    /**
     * Submit a solved serialized block (with the winning 85-byte header patched into bytes `0..85`).
     */
    suspend fun submitBlock(solvedBlockBytes: ByteArray, height: Long): BlockSubmissionResult

    /**
     * Called strictly after a solved block is ACCEPTED: labels the mined address & coinbase outpoint
     * (`"<acceptedHeight>:0:0"`), persists the wallet, and returns the next unused even payout address.
     */
    suspend fun onBlockAccepted(payoutAddress: PayoutAddress, acceptedHeight: Long): PayoutAddress

    /**
     * Optional notification invoked when mining stops or is cancelled without an accepted block
     * for `payoutAddress`, confirming it was NOT burned.
     */
    suspend fun onMiningCancelled(payoutAddress: PayoutAddress) {}
}
