package com.scruple.wallet.miner

import com.scruple.wallet.miner.pool.PoolProtocol
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.miner.pow.RandomXHasher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-threaded RandomX solo miner controller mirroring `scruple-gui` (`gui/src/miner.rs`).
 *
 * Features:
 * - Continuous and single-block (`Mine 1 Block`) solo mining modes
 * - 1-second moving-window hashrate sampler + peak hashrate & total hash counters
 * - 200ms chain tip-change watcher + periodic template freshness refresh
 * - Per-block rotating unused even receive address: displays candidate payout address without
 *   burning it on stop/cancel, and commits/labels/rotates STRICTLY after a block is accepted
 * - Automatic RandomX seed/epoch re-initialization when `template.seedHash` changes
 * - Thermal throttle (`THERMAL_STATUS_SEVERE`+ / battery temp) and charging-only auto-pause/resume
 * - Deterministic native resource cleanup (`RandomXHasher.close()`) with zero VM/cache/dataset leaks.
 */
class MinerController(
    private val hasherFactory: () -> RandomXHasher,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxLogEntries: Int = DEFAULT_MAX_LOG_ENTRIES,
    private val webSocketClientProvider: () -> OkHttpClient = { DEFAULT_WS_CLIENT },
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lifecycleLock = Any()

    private val _telemetry = MutableStateFlow(MinerTelemetry())
    val telemetry: StateFlow<MinerTelemetry> = _telemetry.asStateFlow()

    private val _config = MutableStateFlow(MinerConfig())
    val config: StateFlow<MinerConfig> = _config.asStateFlow()

    private val sessionCounter = AtomicLong(0L)
    private var activeSessionJob: Job? = null
    private var activeStopFlag: AtomicBoolean? = null
    private val activeRoundCancel = AtomicReference<AtomicBoolean?>(null)

    private val userPaused = AtomicBoolean(false)
    private val thermalPaused = AtomicBoolean(false)
    private val batteryPaused = AtomicBoolean(false)
    private val stateSignal = MutableStateFlow(0L)

    @Volatile
    private var latestCharging: Boolean = false

    @Volatile
    private var latestBatteryTempC: Float? = null

    @Volatile
    private var latestThermalStatus: Int = 0

    val isActive: Boolean
        get() = _telemetry.value.status.isRunningOrPaused

    /**
     * Start a new solo mining session. If a previous session is running, it is stopped first.
     */
    fun start(workSource: MinerWorkSource, config: MinerConfig = MinerConfig()) {
        val normalizedThreads = config.threads.coerceIn(1, MinerConfig.maxThreads())
        val normalizedConfig = config.copy(threads = normalizedThreads)

        synchronized(lifecycleLock) {
            stopLocked()

            _config.value = normalizedConfig
            userPaused.set(false)
            recomputeEnvironmentPausesLocked(normalizedConfig, emitLogs = false)

            val sessionId = sessionCounter.incrementAndGet()
            val stopFlag = AtomicBoolean(false)
            activeStopFlag = stopFlag

            val startMs = clockMs()
            _telemetry.update { prev ->
                MinerTelemetry(
                    status = MinerStatus.INITIALIZING_RANDOMX,
                    targetMode = MinerTargetMode.SOLO,
                    mode = normalizedConfig.mode,
                    liveHashrateHps = 0.0,
                    peakHashrateHps = 0.0,
                    totalHashes = 0L,
                    bestDifficultyRoll = 0uL,
                    blocksFound = 0L,
                    blocksAccepted = 0L,
                    blocksRejected = 0L,
                    currentHeight = 0L,
                    currentTargetBits = 0,
                    currentTargetBitsHex = "0x00000000",
                    currentDifficultyWork = "0",
                    activePayoutAddress = null,
                    fullMemoryRequested = normalizedConfig.fullMemory,
                    fullMemoryActive = false,
                    jitActive = false,
                    activeThreads = 0,
                    uptimeMillis = 0L,
                    isCharging = latestCharging,
                    batteryTempC = latestBatteryTempC,
                    thermalStatus = latestThermalStatus,
                    lastError = null,
                    logs = appendLogToList(
                        prev.logs,
                        MinerLogEntry(
                            timestampEpochMs = startMs,
                            level = MinerLogLevel.INFO,
                            message = "Starting ${normalizedConfig.mode.name.lowercase().replace('_', ' ')} miner " +
                                "(${normalizedConfig.threads} thread(s), " +
                                "${if (normalizedConfig.fullMemory) "Full 2 GB" else "Light 256 MB"}).",
                        ),
                    ),
                )
            }

            activeSessionJob = scope.launch {
                runMiningSession(
                    sessionId = sessionId,
                    workSource = workSource,
                    config = normalizedConfig,
                    stopFlag = stopFlag,
                    sessionStartMs = startMs,
                )
            }
        }
    }

    /**
     * Start an open `scruple-pool-v1` WebSocket pool mining session against any compatible pool.
     * Does not require an active local or remote RPC node.
     */
    fun startPool(poolConfig: PoolMiningConfig, agent: String = "scruple-android/0.0.4.2") {
        val validUrl = PoolProtocol.validatePoolUrl(poolConfig.poolUrl).getOrThrow()
        val normalizedThreads = poolConfig.threads.coerceIn(1, MinerConfig.maxThreads())
        val normalizedPoolConfig = poolConfig.copy(
            poolUrl = validUrl,
            threads = normalizedThreads,
            workerName = poolConfig.workerName.trim().ifEmpty { "android" },
            rewardAddress = poolConfig.rewardAddress.trim(),
        )
        val normalizedConfig = normalizedPoolConfig.toMinerConfig()

        synchronized(lifecycleLock) {
            stopLocked()

            _config.value = normalizedConfig
            userPaused.set(false)
            recomputeEnvironmentPausesLocked(normalizedConfig, emitLogs = false)

            val sessionId = sessionCounter.incrementAndGet()
            val stopFlag = AtomicBoolean(false)
            activeStopFlag = stopFlag

            val startMs = clockMs()
            val payout = PayoutAddress(null, normalizedPoolConfig.rewardAddress, normalizedPoolConfig.rewardAddress)
            _telemetry.update { prev ->
                MinerTelemetry(
                    status = MinerStatus.INITIALIZING_RANDOMX,
                    targetMode = MinerTargetMode.POOL,
                    mode = MiningMode.CONTINUOUS,
                    liveHashrateHps = 0.0,
                    peakHashrateHps = 0.0,
                    totalHashes = 0L,
                    bestDifficultyRoll = 0uL,
                    blocksFound = 0L,
                    blocksAccepted = 0L,
                    blocksRejected = 0L,
                    currentHeight = 0L,
                    currentTargetBits = 0,
                    currentTargetBitsHex = "0x00000000",
                    currentDifficultyWork = "0",
                    activePayoutAddress = payout,
                    fullMemoryRequested = normalizedPoolConfig.fullMemory,
                    fullMemoryActive = false,
                    jitActive = false,
                    activeThreads = 0,
                    uptimeMillis = 0L,
                    isCharging = latestCharging,
                    batteryTempC = latestBatteryTempC,
                    thermalStatus = latestThermalStatus,
                    poolConnected = false,
                    connectingPool = true,
                    poolName = normalizedPoolConfig.poolName,
                    poolUrl = validUrl,
                    lastError = null,
                    logs = appendLogToList(
                        prev.logs,
                        MinerLogEntry(
                            timestampEpochMs = startMs,
                            level = MinerLogLevel.INFO,
                            message = "Connecting pool miner to $validUrl (${normalizedThreads} thread(s), " +
                                "${if (normalizedPoolConfig.fullMemory) "Full 2 GB" else "Light 256 MB"}).",
                        ),
                    ),
                )
            }

            activeSessionJob = scope.launch {
                runPoolMiningSession(
                    sessionId = sessionId,
                    poolConfig = normalizedPoolConfig,
                    config = normalizedConfig,
                    agent = agent,
                    stopFlag = stopFlag,
                    sessionStartMs = startMs,
                )
            }
        }
    }

    /**
     * Request an immediate stop of the active mining session without blocking the caller.
     */
    fun stop() {
        synchronized(lifecycleLock) {
            stopLocked()
        }
    }

    /**
     * Stop the active mining session and suspend until all worker threads have exited and
     * native RandomX resources have been released.
     */
    suspend fun stopAndJoin() {
        val jobToJoin: Job?
        synchronized(lifecycleLock) {
            jobToJoin = activeSessionJob
            stopLocked()
        }
        jobToJoin?.cancelAndJoin()
    }

    /**
     * Wait for the currently running session to complete naturally (e.g., `SINGLE_BLOCK` mode).
     */
    suspend fun awaitSessionCompletion() {
        val job = synchronized(lifecycleLock) { activeSessionJob }
        job?.join()
    }

    /**
     * Manually pause mining (e.g., from notification Pause action) without tearing down
     * RandomX memory or burning the active payout address.
     */
    fun pause(reason: String = "Mining paused by user.") {
        val changed = userPaused.compareAndSet(false, true)
        if (!changed) return
        activeRoundCancel.get()?.set(true)
        if (_telemetry.value.status.isRunningOrPaused) {
            updatePausedTelemetry(reason, MinerLogLevel.INFO)
        }
        notifyStateChange()
    }

    /**
     * Resume mining from a manual pause (will remain paused if thermal or battery guards hold).
     */
    fun resume() {
        val changed = userPaused.compareAndSet(true, false)
        if (!changed) return
        if (_telemetry.value.status.isRunningOrPaused) {
            appendLog(MinerLogLevel.INFO, "Mining resume requested.")
        }
        notifyStateChange()
    }

    /**
     * Update Android `PowerManager` thermal status (API 29+ `THERMAL_STATUS_*`) and optional
     * battery temperature in Celsius. Automatically pauses on `THERMAL_STATUS_SEVERE` (4)+
     * or `batteryTempC > config.maxBatteryTempC`, and resumes once temperature/status clears.
     */
    fun updateThermalState(thermalStatus: Int, batteryTempC: Float? = null) {
        synchronized(lifecycleLock) {
            latestThermalStatus = thermalStatus
            if (batteryTempC != null) {
                latestBatteryTempC = batteryTempC
            }
            _telemetry.update {
                it.copy(
                    thermalStatus = latestThermalStatus,
                    batteryTempC = latestBatteryTempC,
                )
            }
            recomputeEnvironmentPausesLocked(_config.value, emitLogs = true)
        }
    }

    /**
     * Update Android `BatteryManager` charging state and optional battery temperature in Celsius.
     * Automatically pauses when `config.requireCharging == true` and device is unplugged, and
     * resumes when charging resumes.
     */
    fun updateBatteryState(isCharging: Boolean, batteryTempC: Float? = null) {
        synchronized(lifecycleLock) {
            latestCharging = isCharging
            if (batteryTempC != null) {
                latestBatteryTempC = batteryTempC
            }
            _telemetry.update {
                it.copy(
                    isCharging = latestCharging,
                    batteryTempC = latestBatteryTempC,
                )
            }
            recomputeEnvironmentPausesLocked(_config.value, emitLogs = true)
        }
    }

    private fun stopLocked() {
        activeStopFlag?.set(true)
        activeRoundCancel.get()?.set(true)
        userPaused.set(false)
        notifyStateChange()
        activeSessionJob?.cancel()
    }

    private fun recomputeEnvironmentPausesLocked(config: MinerConfig, emitLogs: Boolean) {
        val shouldThermalPause = config.pauseOnThermalThrottle && (
            latestThermalStatus >= MinerConfig.THERMAL_STATUS_SEVERE ||
                (latestBatteryTempC != null && latestBatteryTempC!! > config.maxBatteryTempC)
            )
        val shouldBatteryPause = config.requireCharging && !latestCharging

        val prevThermal = thermalPaused.getAndSet(shouldThermalPause)
        val prevBattery = batteryPaused.getAndSet(shouldBatteryPause)

        if (shouldThermalPause || shouldBatteryPause) {
            activeRoundCancel.get()?.set(true)
        }

        val running = _telemetry.value.status.isRunningOrPaused
        if (emitLogs && running) {
            if (!prevThermal && shouldThermalPause) {
                val tempNote = latestBatteryTempC?.let { " (%.1f°C)".format(it) } ?: ""
                updatePausedTelemetry(
                    "Auto-paused due to thermal throttling (status=$latestThermalStatus$tempNote).",
                    MinerLogLevel.WARNING,
                )
            } else if (prevThermal && !shouldThermalPause) {
                appendLog(MinerLogLevel.INFO, "Thermal pressure cleared; ready to resume mining.")
            }

            if (!prevBattery && shouldBatteryPause) {
                updatePausedTelemetry(
                    "Auto-paused because charger was disconnected (charging guard enabled).",
                    MinerLogLevel.WARNING,
                )
            } else if (prevBattery && !shouldBatteryPause) {
                appendLog(MinerLogLevel.INFO, "Charger connected; ready to resume mining.")
            }
        }

        if (prevThermal != shouldThermalPause || prevBattery != shouldBatteryPause) {
            notifyStateChange()
        }
    }

    private fun currentPauseStatus(): MinerStatus? = when {
        thermalPaused.get() -> MinerStatus.PAUSED_THERMAL
        batteryPaused.get() -> MinerStatus.PAUSED_BATTERY
        userPaused.get() -> MinerStatus.PAUSED
        else -> null
    }

    private fun isAnyPauseActive(): Boolean = currentPauseStatus() != null

    private fun updatePausedTelemetry(message: String, level: MinerLogLevel) {
        val pauseStatus = currentPauseStatus() ?: return
        _telemetry.update { cur ->
            if (!cur.status.isRunningOrPaused) return@update cur
            cur.copy(
                status = pauseStatus,
                liveHashrateHps = 0.0,
                activeThreads = 0,
                logs = appendLogToList(
                    cur.logs,
                    MinerLogEntry(clockMs(), level, message),
                ),
            )
        }
    }

    private fun notifyStateChange() {
        stateSignal.update { it + 1L }
    }

    private suspend fun runMiningSession(
        sessionId: Long,
        workSource: MinerWorkSource,
        config: MinerConfig,
        stopFlag: AtomicBoolean,
        sessionStartMs: Long,
    ) {
        val hasher = hasherFactory()
        val sessionHashes = AtomicLong(0L)
        val bestDiffBits = AtomicLong(0L)
        var currentPayout: PayoutAddress? = null
        var completedSingleBlock = false
        var terminalError: String? = null
        var samplerJob: Job? = null

        try {
            // 1. Resolve initial candidate payout address WITHOUT burning it on cancel.
            val initialPayout = workSource.peekNextPayoutAddress()
            currentPayout = initialPayout
            _telemetry.update { cur ->
                cur.copy(
                    activePayoutAddress = initialPayout,
                    logs = appendLogToList(
                        cur.logs,
                        MinerLogEntry(
                            clockMs(),
                            MinerLogLevel.INFO,
                            "Payout address ready: ${formatPayoutTag(initialPayout)}",
                        ),
                    ),
                )
            }

            // 2. Launch 1-second moving-window hashrate sampler.
            samplerJob = launchHashrateSampler(
                config = config,
                stopFlag = stopFlag,
                sessionHashes = sessionHashes,
                bestDiffBits = bestDiffBits,
                sessionStartMs = sessionStartMs,
            )

            // 3. Main block-mining loop.
            while (!stopFlag.get() && scope.isActive) {
                // Respect thermal / battery / user pause before fetching work or hashing.
                val pauseStatus = currentPauseStatus()
                if (pauseStatus != null) {
                    _telemetry.update { cur ->
                        cur.copy(
                            status = pauseStatus,
                            liveHashrateHps = 0.0,
                            activeThreads = 0,
                            uptimeMillis = (clockMs() - sessionStartMs).coerceAtLeast(0L),
                        )
                    }
                    stateSignal.first { stopFlag.get() || !isAnyPauseActive() }
                    if (stopFlag.get()) break
                    continue
                }

                val payout = currentPayout!!
                val template = try {
                    workSource.fetchBlockTemplate(payout)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (stopFlag.get()) break
                    appendLog(
                        MinerLogLevel.WARNING,
                        "Failed to fetch block template: ${e.message ?: e::class.simpleName}; retrying...",
                    )
                    delay(TEMPLATE_ERROR_BACKOFF_MS)
                    continue
                }

                if (stopFlag.get()) break

                val targetBe = PowTarget.bitsToTarget(template.targetBits)
                val targetHex = PowTarget.formatTargetBitsHex(template.targetBits)
                val difficultyWork = PowTarget.workFromBits(template.targetBits).toString()
                _telemetry.update { cur ->
                    cur.copy(
                        currentHeight = template.height,
                        currentTargetBits = template.targetBits,
                        currentTargetBitsHex = targetHex,
                        currentDifficultyWork = difficultyWork,
                    )
                }

                // Re-initialize RandomX automatically whenever the epoch seed or mode changes.
                val existingSeed = hasher.currentSeedHash
                val needsInit = existingSeed == null ||
                    !existingSeed.contentEquals(template.seedHash)
                if (needsInit) {
                    _telemetry.update { cur ->
                        cur.copy(
                            status = MinerStatus.INITIALIZING_RANDOMX,
                            liveHashrateHps = 0.0,
                            activeThreads = 0,
                            logs = appendLogToList(
                                cur.logs,
                                MinerLogEntry(
                                    clockMs(),
                                    MinerLogLevel.INFO,
                                    "Initializing RandomX (${if (config.fullMemory) "Full 2 GB" else "Light 256 MB"}) " +
                                        "for epoch seed ${PowTarget.bytesToHex(template.seedHash).take(12)}...",
                                ),
                            ),
                        )
                    }

                    hasher.initForSeed(template.seedHash, config.fullMemory)

                    val modeDesc = if (hasher.isFullMemory) "Full 2 GB" else "Light 256 MB"
                    val jitDesc = if (hasher.isJitActive) "JIT active" else "Interpreted (W^X fallback)"
                    val fallbackWarn = if (config.fullMemory && !hasher.isFullMemory) {
                        MinerLogEntry(
                            clockMs(),
                            MinerLogLevel.WARNING,
                            "Full 2 GB dataset allocation unavailable under current free RAM; fell back to Light 256 MB.",
                        )
                    } else {
                        null
                    }
                    _telemetry.update { cur ->
                        var nextLogs = appendLogToList(
                            cur.logs,
                            MinerLogEntry(
                                clockMs(),
                                MinerLogLevel.INFO,
                                "RandomX ready: $modeDesc · $jitDesc.",
                            ),
                        )
                        if (fallbackWarn != null) {
                            nextLogs = appendLogToList(nextLogs, fallbackWarn)
                        }
                        cur.copy(
                            fullMemoryActive = hasher.isFullMemory,
                            jitActive = hasher.isJitActive,
                            logs = nextLogs,
                        )
                    }
                }

                if (stopFlag.get() || isAnyPauseActive()) continue

                // Run multi-threaded PoW search with 200ms tip-change watcher.
                _telemetry.update { cur ->
                    cur.copy(
                        status = MinerStatus.MINING,
                        activeThreads = config.threads,
                        fullMemoryActive = hasher.isFullMemory,
                        jitActive = hasher.isJitActive,
                    )
                }

                val roundResult = mineTemplateRound(
                    template = template,
                    targetBe = targetBe,
                    hasher = hasher,
                    workSource = workSource,
                    config = config,
                    stopFlag = stopFlag,
                    sessionHashes = sessionHashes,
                    bestDiffBits = bestDiffBits,
                )

                // Always sync totalHashes immediately after each round.
                _telemetry.update { cur ->
                    cur.copy(
                        totalHashes = sessionHashes.get(),
                        bestDifficultyRoll = bestDiffBits.get().toULong(),
                        uptimeMillis = (clockMs() - sessionStartMs).coerceAtLeast(0L),
                    )
                }

                if (roundResult.error != null) {
                    throw roundResult.error
                }

                val solvedHeader = roundResult.solvedHeader
                if (solvedHeader != null && !stopFlag.get()) {
                    _telemetry.update { it.copy(blocksFound = it.blocksFound + 1L) }

                    val solvedBlock = PowTarget.patchBlockHeader(template.blockBytes, solvedHeader)
                    val submission = try {
                        workSource.submitBlock(solvedBlock, template.height)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        BlockSubmissionResult.Rejected(e.message ?: "Block submission failed")
                    }

                    when (submission) {
                        is BlockSubmissionResult.Accepted -> {
                            val nextPayout = workSource.onBlockAccepted(payout, submission.height)
                            currentPayout = nextPayout

                            _telemetry.update { cur ->
                                cur.copy(
                                    blocksAccepted = cur.blocksAccepted + 1L,
                                    activePayoutAddress = nextPayout,
                                    logs = appendLogToList(
                                        cur.logs,
                                        MinerLogEntry(
                                            clockMs(),
                                            MinerLogLevel.SUCCESS,
                                            "Mined block #${submission.height} accepted! " +
                                                "Rotated next payout -> ${formatPayoutTag(nextPayout)}",
                                        ),
                                    ),
                                )
                            }

                            if (config.mode == MiningMode.SINGLE_BLOCK) {
                                completedSingleBlock = true
                                break
                            }
                        }

                        is BlockSubmissionResult.Rejected -> {
                            _telemetry.update { cur ->
                                cur.copy(
                                    blocksRejected = cur.blocksRejected + 1L,
                                    logs = appendLogToList(
                                        cur.logs,
                                        MinerLogEntry(
                                            clockMs(),
                                            MinerLogLevel.WARNING,
                                            "Block #${template.height} rejected: ${submission.reason} (payout address preserved).",
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        } catch (_: CancellationException) {
            // Normal cancellation via stop() / stopAndJoin()
        } catch (t: Throwable) {
            terminalError = t.message ?: t::class.simpleName ?: "Unknown miner error"
        } finally {
            stopFlag.set(true)
            activeRoundCancel.getAndSet(null)?.set(true)
            samplerJob?.cancel()

            // Always release native RandomX resources cleanly (VMs, dataset, cache).
            runCatching { hasher.close() }

            // Notify workSource if stopped/cancelled with an unused candidate payout address.
            val unusedPayout = currentPayout
            if (unusedPayout != null && !completedSingleBlock) {
                runCatching { workSource.onMiningCancelled(unusedPayout) }
            }

            // Only update shared telemetry if we are still the latest session.
            if (sessionCounter.get() == sessionId) {
                val now = clockMs()
                val err = terminalError
                _telemetry.update { cur ->
                    val finalStatus = if (err != null) MinerStatus.ERROR else MinerStatus.IDLE
                    val finalLog = when {
                        err != null -> MinerLogEntry(now, MinerLogLevel.ERROR, "Miner error: $err")
                        completedSingleBlock -> MinerLogEntry(now, MinerLogLevel.INFO, "Single-block mining complete.")
                        else -> MinerLogEntry(now, MinerLogLevel.INFO, "Miner stopped.")
                    }
                    cur.copy(
                        status = finalStatus,
                        liveHashrateHps = 0.0,
                        totalHashes = sessionHashes.get(),
                        activeThreads = 0,
                        activePayoutAddress = null,
                        uptimeMillis = (now - sessionStartMs).coerceAtLeast(0L),
                        lastError = err,
                        logs = appendLogToList(cur.logs, finalLog),
                    )
                }
            }
        }
    }

    private data class RoundOutcome(
        val solvedHeader: ByteArray? = null,
        val error: Throwable? = null,
    )

    private suspend fun mineTemplateRound(
        template: BlockTemplate,
        targetBe: ByteArray,
        hasher: RandomXHasher,
        workSource: MinerWorkSource,
        config: MinerConfig,
        stopFlag: AtomicBoolean,
        sessionHashes: AtomicLong,
        bestDiffBits: AtomicLong,
    ): RoundOutcome {
        val roundCancel = AtomicBoolean(false)
        activeRoundCancel.set(roundCancel)

        val found = AtomicBoolean(false)
        val winnerHeader = AtomicReference<ByteArray?>(null)
        val firstError = AtomicReference<Throwable?>(null)
        val roundStartMs = clockMs()

        // 200ms tip-change & template-freshness watcher coroutine.
        val watcherJob = scope.launch {
            while (!roundCancel.get() && !stopFlag.get() && isActive) {
                delay(config.tipPollIntervalMs)
                if (roundCancel.get() || stopFlag.get()) break
                if (isAnyPauseActive()) {
                    roundCancel.set(true)
                    break
                }
                if (clockMs() - roundStartMs >= config.templateRefreshIntervalMs) {
                    appendLog(
                        MinerLogLevel.INFO,
                        "Refreshing template for height #${template.height} (freshness interval).",
                    )
                    roundCancel.set(true)
                    break
                }
                val tip = runCatching { workSource.getCurrentTip() }.getOrNull()
                if (tip != null && !tip.tipHashHex.equals(template.prevHashHex, ignoreCase = true)) {
                    appendLog(
                        MinerLogLevel.INFO,
                        "Chain tip changed to #${tip.height} (${tip.tipHashHex.take(12)}...); restarting template.",
                    )
                    roundCancel.set(true)
                    break
                }
            }
        }

        val workerCount = config.threads.coerceAtLeast(1)
        val baseNonce = PowTarget.readNonceLe(template.headerBytes)
        val step = workerCount.toLong()
        val workers = ArrayList<Thread>(workerCount)

        try {
            for (workerIdx in 0 until workerCount) {
                val workerThread = Thread(
                    {
                        val localHeader = template.headerBytes.copyOf()
                        var nonce = baseNonce + workerIdx.toLong()
                        try {
                            while (!roundCancel.get() && !found.get() && !stopFlag.get()) {
                                PowTarget.writeNonceLe(localHeader, nonce)
                                val hash = hasher.hash(localHeader)
                                sessionHashes.incrementAndGet()
                                recordBestDiff(bestDiffBits, PowTarget.hashDifficultyApprox(hash))
                                if (PowTarget.hashMeetsTarget(hash, targetBe)) {
                                    if (found.compareAndSet(false, true)) {
                                        winnerHeader.set(localHeader.copyOf())
                                        roundCancel.set(true)
                                    }
                                    break
                                }
                                nonce += step
                            }
                        } catch (t: Throwable) {
                            firstError.compareAndSet(null, t)
                            roundCancel.set(true)
                        } finally {
                            // Eagerly release this thread's native RandomX VM before thread exit.
                            runCatching { hasher.releaseThreadResources() }
                        }
                    },
                    "scruple-miner-w$workerIdx",
                ).apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
                workers.add(workerThread)
                workerThread.start()
            }

            // Wait cleanly for all workers to terminate before releasing/rotating resources.
            joinWorkersUninterruptibly(workers)
        } finally {
            roundCancel.set(true)
            joinWorkersUninterruptibly(workers)
            activeRoundCancel.compareAndSet(roundCancel, null)
            watcherJob.cancel()
        }

        return RoundOutcome(
            solvedHeader = winnerHeader.get(),
            error = firstError.get(),
        )
    }

    private fun joinWorkersUninterruptibly(workers: List<Thread>) {
        var interrupted = false
        for (worker in workers) {
            while (worker.isAlive) {
                try {
                    worker.join()
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt()
        }
    }

    private data class HashSample(val timestampMs: Long, val hashes: Long)

    private fun recordBestDiff(bestDiffBits: AtomicLong, diff: ULong) {
        val candidate = diff.toLong()
        while (true) {
            val current = bestDiffBits.get()
            if (java.lang.Long.compareUnsigned(candidate, current) <= 0) return
            if (bestDiffBits.compareAndSet(current, candidate)) return
        }
    }

    private sealed interface PoolWsEvent {
        data object Opened : PoolWsEvent
        data class Text(val raw: String) : PoolWsEvent
        data class Failure(val reason: String) : PoolWsEvent
        data class Closed(val code: Int, val reason: String) : PoolWsEvent
    }

    private suspend fun runPoolMiningSession(
        sessionId: Long,
        poolConfig: PoolMiningConfig,
        config: MinerConfig,
        agent: String,
        stopFlag: AtomicBoolean,
        sessionStartMs: Long,
    ) {
        val hasher = hasherFactory()
        val sessionHashes = AtomicLong(0L)
        val bestDiffBits = AtomicLong(0L)
        val submitReqCounter = AtomicLong(0L)
        var terminalError: String? = null
        var samplerJob: Job? = null
        val wsClient = webSocketClientProvider()
        val activeWsRef = AtomicReference<WebSocket?>(null)
        val activeWorkersLock = Any()
        var activePoolWorkers: List<Thread> = emptyList()
        var activeJobCancel: AtomicBoolean? = null
        var currentJobId: String? = null
        var resumeOffsetForJob = 0uL

        fun cancelPoolJobWorkers() {
            val workersToJoin: List<Thread>
            synchronized(activeWorkersLock) {
                activeJobCancel?.set(true)
                workersToJoin = activePoolWorkers
                activePoolWorkers = emptyList()
                activeJobCancel = null
            }
            joinWorkersUninterruptibly(workersToJoin)
        }

        try {
            samplerJob = launchHashrateSampler(
                config = config,
                stopFlag = stopFlag,
                sessionHashes = sessionHashes,
                bestDiffBits = bestDiffBits,
                sessionStartMs = sessionStartMs,
            )

            var reconnectBackoffMs = PoolProtocol.BASE_RECONNECT_DELAY_MS
            while (!stopFlag.get() && scope.isActive) {
                val pauseStatus = currentPauseStatus()
                if (pauseStatus != null) {
                    cancelPoolJobWorkers()
                    _telemetry.update { cur ->
                        cur.copy(
                            status = pauseStatus,
                            poolConnected = false,
                            connectingPool = false,
                            liveHashrateHps = 0.0,
                            activeThreads = 0,
                            uptimeMillis = (clockMs() - sessionStartMs).coerceAtLeast(0L),
                        )
                    }
                    stateSignal.first { stopFlag.get() || !isAnyPauseActive() }
                    if (stopFlag.get()) break
                    _telemetry.update { cur ->
                        cur.copy(
                            status = MinerStatus.INITIALIZING_RANDOMX,
                            connectingPool = true,
                        )
                    }
                    reconnectBackoffMs = PoolProtocol.BASE_RECONNECT_DELAY_MS
                    continue
                }

                val events = Channel<PoolWsEvent>(Channel.UNLIMITED)
                val request = Request.Builder().url(poolConfig.poolUrl).build()
                val ws = wsClient.newWebSocket(
                    request,
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            events.trySend(PoolWsEvent.Opened)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            events.trySend(PoolWsEvent.Text(text))
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            events.trySend(PoolWsEvent.Closed(code, reason))
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            events.trySend(PoolWsEvent.Closed(code, reason))
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            val msg = t.message ?: t::class.simpleName ?: "WebSocket connection failed"
                            events.trySend(PoolWsEvent.Failure(msg))
                        }
                    },
                )
                activeWsRef.set(ws)

                var pingJob: Job? = null
                var pauseWatcherJob: Job? = null
                var fatalStop = false
                var receivedFirstFrame = false

                try {
                    pauseWatcherJob = scope.launch {
                        stateSignal.first { stopFlag.get() || isAnyPauseActive() }
                        events.trySend(PoolWsEvent.Closed(1000, "Paused or stopped"))
                    }

                    for (ev in events) {
                        if (stopFlag.get() || isAnyPauseActive()) break
                        when (ev) {
                            is PoolWsEvent.Opened -> {
                                reconnectBackoffMs = PoolProtocol.BASE_RECONNECT_DELAY_MS
                                val helloJson = PoolProtocol.encodeClientMsg(
                                    PoolProtocol.ClientMsg.Hello(
                                        address = poolConfig.rewardAddress,
                                        worker = poolConfig.workerName,
                                        agent = agent,
                                        reportedHps = _telemetry.value.liveHashrateHps,
                                    ),
                                )
                                ws.send(helloJson)
                                pingJob?.cancel()
                                pingJob = scope.launch {
                                    while (isActive && !stopFlag.get() && !isAnyPauseActive()) {
                                        val pingJson = PoolProtocol.encodeClientMsg(
                                            PoolProtocol.ClientMsg.Ping(
                                                ts = (clockMs() / 1000L).coerceAtLeast(1L).toULong(),
                                                reportedHps = _telemetry.value.liveHashrateHps,
                                            ),
                                        )
                                        ws.send(pingJson)
                                        delay(PoolProtocol.PING_INTERVAL_MS)
                                    }
                                }
                            }

                            is PoolWsEvent.Text -> {
                                receivedFirstFrame = true
                                val parsed = PoolProtocol.decodeServerMsg(ev.raw).getOrElse { err ->
                                    appendLog(MinerLogLevel.WARNING, "Ignored malformed pool frame: ${err.message}")
                                    continue
                                }
                                when (parsed) {
                                    is PoolProtocol.ServerMsg.Welcome -> {
                                        _telemetry.update { cur ->
                                            cur.copy(
                                                poolConnected = true,
                                                connectingPool = false,
                                                poolName = parsed.poolName.ifBlank { poolConfig.poolName },
                                                poolNetwork = parsed.network,
                                                poolFeeBps = parsed.feeBps,
                                                poolMinPayoutGrains = parsed.minPayoutGrains,
                                                poolWorkerId = parsed.workerId,
                                                poolShareDifficulty = parsed.shareDifficulty,
                                                logs = appendLogToList(
                                                    cur.logs,
                                                    MinerLogEntry(
                                                        clockMs(),
                                                        MinerLogLevel.SUCCESS,
                                                        "Joined ${parsed.poolName} (${parsed.network}, worker=${parsed.workerId}, diff=${parsed.shareDifficulty}).",
                                                    ),
                                                ),
                                            )
                                        }
                                    }

                                    is PoolProtocol.ServerMsg.Pong -> {
                                        _telemetry.update { cur ->
                                            cur.copy(
                                                poolHashrateHps = parsed.poolHps,
                                                poolWorkers = parsed.workers,
                                                poolPendingGrains = parsed.pendingGrains,
                                            )
                                        }
                                    }

                                    is PoolProtocol.ServerMsg.ShareAck -> {
                                        val lvl = when {
                                            parsed.blockFound && parsed.accepted -> MinerLogLevel.SUCCESS
                                            parsed.accepted -> MinerLogLevel.INFO
                                            else -> MinerLogLevel.WARNING
                                        }
                                        val msgText = when {
                                            parsed.blockFound && parsed.accepted ->
                                                "Pool BLOCK accepted! Shares: ${parsed.acceptedShares}, pending ${parsed.pendingGrains} gr."
                                            parsed.accepted ->
                                                "Share accepted (#${parsed.acceptedShares}, diff=${parsed.shareDifficulty})."
                                            else ->
                                                "Share rejected: ${parsed.reason ?: "stale/invalid"}."
                                        }
                                        _telemetry.update { cur ->
                                            cur.copy(
                                                blocksFound = if (parsed.blockFound) cur.blocksFound + 1L else cur.blocksFound,
                                                blocksAccepted = if (parsed.blockFound && parsed.accepted) cur.blocksAccepted + 1L else cur.blocksAccepted,
                                                blocksRejected = if (parsed.blockFound && !parsed.accepted) cur.blocksRejected + 1L else cur.blocksRejected,
                                                poolAcceptedShares = parsed.acceptedShares,
                                                poolRejectedShares = parsed.rejectedShares,
                                                poolPendingGrains = parsed.pendingGrains,
                                                poolPaidGrains = parsed.paidGrains,
                                                poolShareDifficulty = if (parsed.shareDifficulty > 0uL) parsed.shareDifficulty else cur.poolShareDifficulty,
                                                bestDifficultyRoll = bestDiffBits.get().toULong(),
                                                logs = appendLogToList(cur.logs, MinerLogEntry(clockMs(), lvl, msgText)),
                                            )
                                        }
                                    }

                                    is PoolProtocol.ServerMsg.Error -> {
                                        appendLog(MinerLogLevel.ERROR, "Pool error (${parsed.code}): ${parsed.message}")
                                        if (parsed.code == "invalid_address" || parsed.code == "unsupported_protocol") {
                                            terminalError = "${parsed.code}: ${parsed.message}"
                                            fatalStop = true
                                            break
                                        }
                                    }

                                    is PoolProtocol.ServerMsg.Job -> {
                                        val headerBytes = PowTarget.hexToBytes(parsed.headerHex)
                                        require(headerBytes.size == PowTarget.HEADER_SIZE) {
                                            "Pool job header must be ${PowTarget.HEADER_SIZE} bytes"
                                        }
                                        val seedHash = PowTarget.hexToBytes(parsed.seedHash)
                                        require(seedHash.size == PowTarget.HASH_SIZE) {
                                            "Pool job seed must be ${PowTarget.HASH_SIZE} bytes"
                                        }
                                        val netBitsInt = parsed.networkTargetBits.toInt()
                                        val netTargetBe = PowTarget.bitsToTarget(netBitsInt)
                                        val shareTargetBe = PowTarget.parseShareTarget(
                                            parsed.shareTargetHex,
                                            parsed.shareDifficulty,
                                            netBitsInt,
                                        )
                                        val difficultyWork = PowTarget.workFromBits(netBitsInt).toString()

                                        cancelPoolJobWorkers()

                                        if (currentJobId != parsed.jobId || parsed.cleanJobs) {
                                            currentJobId = parsed.jobId
                                            resumeOffsetForJob = 0uL
                                        }

                                        _telemetry.update { cur ->
                                            cur.copy(
                                                currentHeight = parsed.height,
                                                currentTargetBits = netBitsInt,
                                                currentTargetBitsHex = PowTarget.formatTargetBitsHex(netBitsInt),
                                                currentDifficultyWork = difficultyWork,
                                                poolShareDifficulty = parsed.shareDifficulty,
                                            )
                                        }

                                        val existingSeed = hasher.currentSeedHash
                                        if (existingSeed == null || !existingSeed.contentEquals(seedHash)) {
                                            _telemetry.update { cur ->
                                                cur.copy(
                                                    status = MinerStatus.INITIALIZING_RANDOMX,
                                                    connectingPool = false,
                                                    liveHashrateHps = 0.0,
                                                    activeThreads = 0,
                                                    logs = appendLogToList(
                                                        cur.logs,
                                                        MinerLogEntry(
                                                            clockMs(),
                                                            MinerLogLevel.INFO,
                                                            "Initializing RandomX (${if (config.fullMemory) "Full 2 GB" else "Light 256 MB"}) " +
                                                                "for seed ${parsed.seedHash.take(12)}...",
                                                        ),
                                                    ),
                                                )
                                            }
                                            hasher.initForSeed(seedHash, config.fullMemory)
                                            _telemetry.update { cur ->
                                                var nextLogs = appendLogToList(
                                                    cur.logs,
                                                    MinerLogEntry(
                                                        clockMs(),
                                                        MinerLogLevel.INFO,
                                                        "RandomX ready: ${if (hasher.isFullMemory) "Full 2 GB" else "Light 256 MB"} · " +
                                                            "${if (hasher.isJitActive) "JIT active" else "Interpreted"}.",
                                                    ),
                                                )
                                                if (config.fullMemory && !hasher.isFullMemory) {
                                                    nextLogs = appendLogToList(
                                                        nextLogs,
                                                        MinerLogEntry(
                                                            clockMs(),
                                                            MinerLogLevel.WARNING,
                                                            "Full 2 GB dataset allocation unavailable under current free RAM; fell back to Light 256 MB.",
                                                        ),
                                                    )
                                                }
                                                cur.copy(
                                                    fullMemoryActive = hasher.isFullMemory,
                                                    jitActive = hasher.isJitActive,
                                                    logs = nextLogs,
                                                )
                                            }
                                        }

                                        if (stopFlag.get() || isAnyPauseActive()) break

                                        val jobCancel = AtomicBoolean(false)
                                        activeRoundCancel.set(jobCancel)
                                        val workerCount = config.threads.coerceAtLeast(1)
                                        val rangeStart = parsed.nonceStart + resumeOffsetForJob
                                        val step = workerCount.toULong()
                                        val workers = ArrayList<Thread>(workerCount)

                                        _telemetry.update { cur ->
                                            cur.copy(
                                                status = MinerStatus.MINING,
                                                activeThreads = workerCount,
                                                fullMemoryActive = hasher.isFullMemory,
                                                jitActive = hasher.isJitActive,
                                            )
                                        }

                                        for (workerIdx in 0 until workerCount) {
                                            val wOffset = workerIdx.toULong()
                                            val workerThread = Thread(
                                                {
                                                    val localHeader = headerBytes.copyOf()
                                                    if (rangeStart > parsed.nonceEnd || parsed.nonceEnd - rangeStart < wOffset) {
                                                        return@Thread
                                                    }
                                                    var nonce = rangeStart + wOffset
                                                    try {
                                                        while (!jobCancel.get() && !stopFlag.get()) {
                                                            PowTarget.writeNonceLe(localHeader, nonce.toLong())
                                                            val hash = hasher.hash(localHeader)
                                                            sessionHashes.incrementAndGet()
                                                            recordBestDiff(bestDiffBits, PowTarget.hashDifficultyApprox(hash))

                                                            if (PowTarget.hashMeetsTarget(hash, shareTargetBe)) {
                                                                val isBlock = PowTarget.hashMeetsTarget(hash, netTargetBe)
                                                                if (isBlock) {
                                                                    appendLog(
                                                                        MinerLogLevel.SUCCESS,
                                                                        "Candidate BLOCK hit at height #${parsed.height}! Submitting share...",
                                                                    )
                                                                }
                                                                val reqId = submitReqCounter.incrementAndGet().toULong()
                                                                val submitJson = PoolProtocol.encodeClientMsg(
                                                                    PoolProtocol.ClientMsg.Submit(
                                                                        reqId = reqId,
                                                                        jobId = parsed.jobId,
                                                                        nonce = nonce,
                                                                        hashHex = PowTarget.bytesToHex(hash),
                                                                        reportedHps = _telemetry.value.liveHashrateHps,
                                                                    ),
                                                                )
                                                                activeWsRef.get()?.send(submitJson)
                                                            }
                                                            if (parsed.nonceEnd - nonce < step) {
                                                                break
                                                            }
                                                            nonce += step
                                                        }
                                                    } finally {
                                                        runCatching { hasher.releaseThreadResources() }
                                                    }
                                                },
                                                "scruple-pool-w$workerIdx",
                                            ).apply {
                                                isDaemon = true
                                                priority = Thread.NORM_PRIORITY - 1
                                            }
                                            workers.add(workerThread)
                                        }

                                        synchronized(activeWorkersLock) {
                                            if (!stopFlag.get() && !isAnyPauseActive()) {
                                                activeJobCancel = jobCancel
                                                activePoolWorkers = workers
                                                workers.forEach { it.start() }
                                            } else {
                                                jobCancel.set(true)
                                            }
                                        }
                                        resumeOffsetForJob += step * 1024uL
                                    }
                                }
                            }

                            is PoolWsEvent.Failure -> {
                                appendLog(MinerLogLevel.WARNING, "Pool connection interrupted: ${ev.reason}")
                                break
                            }

                            is PoolWsEvent.Closed -> {
                                if (!stopFlag.get() && !isAnyPauseActive()) {
                                    val reasonNote = ev.reason.ifBlank { "code ${ev.code}" }
                                    appendLog(MinerLogLevel.WARNING, "Pool closed connection ($reasonNote); reconnecting...")
                                }
                                break
                            }
                        }
                    }
                } finally {
                    pingJob?.cancel()
                    pauseWatcherJob?.cancel()
                    activeWsRef.compareAndSet(ws, null)
                    runCatching { ws.close(1000, "Session cycle") }
                    cancelPoolJobWorkers()
                    activeRoundCancel.set(null)
                    _telemetry.update { cur ->
                        cur.copy(
                            poolConnected = false,
                            connectingPool = !stopFlag.get() && !isAnyPauseActive() && !fatalStop,
                            liveHashrateHps = 0.0,
                            activeThreads = 0,
                        )
                    }
                }

                if (fatalStop || stopFlag.get()) break
                if (!isAnyPauseActive()) {
                    delay(reconnectBackoffMs)
                    if (!receivedFirstFrame) {
                        reconnectBackoffMs = (reconnectBackoffMs * 2L).coerceAtMost(PoolProtocol.MAX_RECONNECT_DELAY_MS)
                    } else {
                        reconnectBackoffMs = PoolProtocol.BASE_RECONNECT_DELAY_MS
                    }
                }
            }
        } catch (_: CancellationException) {
            // Normal cancellation
        } catch (t: Throwable) {
            terminalError = t.message ?: t::class.simpleName ?: "Unknown pool miner error"
        } finally {
            stopFlag.set(true)
            cancelPoolJobWorkers()
            activeRoundCancel.getAndSet(null)?.set(true)
            samplerJob?.cancel()
            runCatching { activeWsRef.getAndSet(null)?.close(1000, "Miner stopped") }
            runCatching { hasher.close() }

            if (sessionCounter.get() == sessionId) {
                val now = clockMs()
                val err = terminalError
                _telemetry.update { cur ->
                    val finalStatus = if (err != null) MinerStatus.ERROR else MinerStatus.IDLE
                    val finalLog = if (err != null) {
                        MinerLogEntry(now, MinerLogLevel.ERROR, "Pool miner error: $err")
                    } else {
                        MinerLogEntry(now, MinerLogLevel.INFO, "Pool miner stopped.")
                    }
                    cur.copy(
                        status = finalStatus,
                        poolConnected = false,
                        connectingPool = false,
                        liveHashrateHps = 0.0,
                        totalHashes = sessionHashes.get(),
                        bestDifficultyRoll = bestDiffBits.get().toULong(),
                        activeThreads = 0,
                        uptimeMillis = (now - sessionStartMs).coerceAtLeast(0L),
                        lastError = err,
                        logs = appendLogToList(cur.logs, finalLog),
                    )
                }
            }
        }
    }

    private fun launchHashrateSampler(
        config: MinerConfig,
        stopFlag: AtomicBoolean,
        sessionHashes: AtomicLong,
        bestDiffBits: AtomicLong,
        sessionStartMs: Long,
    ): Job = scope.launch {
        val windowMs = config.hashrateSampleWindowMs
        val tickMs = (windowMs / 4L).coerceIn(25L, 250L)
        val samples = ArrayDeque<HashSample>()
        var lastNonMiningHashes = 0L

        while (!stopFlag.get() && isActive) {
            delay(tickMs)
            if (stopFlag.get()) break

            val now = clockMs()
            val hashes = sessionHashes.get()
            val curStatus = _telemetry.value.status

            if (curStatus != MinerStatus.MINING) {
                samples.clear()
                lastNonMiningHashes = hashes
                _telemetry.update { cur ->
                    cur.copy(
                        liveHashrateHps = 0.0,
                        totalHashes = hashes,
                        bestDifficultyRoll = bestDiffBits.get().toULong(),
                        uptimeMillis = (now - sessionStartMs).coerceAtLeast(0L),
                    )
                }
                continue
            }

            if (samples.isEmpty()) {
                samples.addLast(HashSample(now - tickMs, lastNonMiningHashes))
            }
            samples.addLast(HashSample(now, hashes))

            while (samples.size > 2 && now - samples[1].timestampMs >= windowMs) {
                samples.removeFirst()
            }

            val anchor = samples.first()
            val elapsedMs = (now - anchor.timestampMs).coerceAtLeast(1L)
            val deltaHashes = (hashes - anchor.hashes).coerceAtLeast(0L)
            val hps = (deltaHashes.toDouble() * 1_000.0) / elapsedMs.toDouble()

            _telemetry.update { cur ->
                if (cur.status != MinerStatus.MINING) return@update cur
                cur.copy(
                    liveHashrateHps = hps,
                    peakHashrateHps = maxOf(cur.peakHashrateHps, hps),
                    totalHashes = hashes,
                    bestDifficultyRoll = bestDiffBits.get().toULong(),
                    uptimeMillis = (now - sessionStartMs).coerceAtLeast(0L),
                )
            }
        }
    }

    private fun appendLog(level: MinerLogLevel, message: String) {
        val entry = MinerLogEntry(clockMs(), level, message)
        _telemetry.update { cur ->
            cur.copy(logs = appendLogToList(cur.logs, entry))
        }
    }

    private fun appendLogToList(
        existing: List<MinerLogEntry>,
        entry: MinerLogEntry,
    ): List<MinerLogEntry> {
        val cap = maxLogEntries.coerceAtLeast(1)
        return if (existing.size >= cap) {
            existing.drop(existing.size - cap + 1) + entry
        } else {
            existing + entry
        }
    }

    private fun formatPayoutTag(payout: PayoutAddress): String {
        val idxTag = payout.hdIndex?.let { "[#$it]" } ?: "[legacy]"
        return "$idxTag ${payout.displayAddress}"
    }

    companion object {
        const val DEFAULT_MAX_LOG_ENTRIES = 100
        private const val TEMPLATE_ERROR_BACKOFF_MS = 1_000L

        private val DEFAULT_WS_CLIENT: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .connectTimeout(15, TimeUnit.SECONDS)
                .build()
        }
    }
}
