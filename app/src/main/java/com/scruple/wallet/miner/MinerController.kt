package com.scruple.wallet.miner

import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.miner.pow.RandomXHasher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
                    mode = normalizedConfig.mode,
                    liveHashrateHps = 0.0,
                    peakHashrateHps = 0.0,
                    totalHashes = 0L,
                    blocksFound = 0L,
                    blocksAccepted = 0L,
                    blocksRejected = 0L,
                    currentHeight = 0L,
                    currentTargetBits = 0,
                    currentTargetBitsHex = "0x00000000",
                    currentDifficultyWork = "0",
                    activePayoutAddress = null,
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
                    _telemetry.update { cur ->
                        cur.copy(
                            fullMemoryActive = hasher.isFullMemory,
                            jitActive = hasher.isJitActive,
                            logs = appendLogToList(
                                cur.logs,
                                MinerLogEntry(
                                    clockMs(),
                                    MinerLogLevel.INFO,
                                    "RandomX ready: $modeDesc · $jitDesc.",
                                ),
                            ),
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
                )

                // Always sync totalHashes immediately after each round.
                _telemetry.update { cur ->
                    cur.copy(
                        totalHashes = sessionHashes.get(),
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

    private fun launchHashrateSampler(
        config: MinerConfig,
        stopFlag: AtomicBoolean,
        sessionHashes: AtomicLong,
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
    }
}
