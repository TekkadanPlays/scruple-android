package com.scruple.wallet.miner

import com.scruple.wallet.miner.pool.PoolProtocol
import com.scruple.wallet.miner.pool.PoolRestClient
import com.scruple.wallet.miner.pow.PowTarget
import com.scruple.wallet.miner.pow.RandomXHasher
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PoolProtocolAndMinerTest {

    @Test
    fun clientAndServerMessagesHandleUnsigned64BitNoncesAndValidUrls() {
        val largeNonce = 14_000_000_000_000_000_000uL // Exceeds signed Long.MAX_VALUE
        val hello = PoolProtocol.encodeClientMsg(
            PoolProtocol.ClientMsg.Hello(
                address = "xsl1ptestaddress000000000000000000000000000000000",
                worker = "pixel-9",
                agent = "scruple-android/0.0.4.1",
                reportedHps = 142.5,
            ),
        )
        val helloObj = Json.parseToJsonElement(hello).jsonObject
        assertEquals("hello", helloObj["type"]?.jsonPrimitive?.content)
        assertEquals("scruple-pool-v1", helloObj["protocol"]?.jsonPrimitive?.content)
        assertEquals("143", helloObj["reported_hps"]?.jsonPrimitive?.content)

        val submit = PoolProtocol.encodeClientMsg(
            PoolProtocol.ClientMsg.Submit(
                reqId = 42uL,
                jobId = "job-99",
                nonce = largeNonce,
                hashHex = "00".repeat(32),
                reportedHps = 142.5,
            ),
        )
        val submitObj = Json.parseToJsonElement(submit).jsonObject
        assertEquals("submit", submitObj["type"]?.jsonPrimitive?.content)
        assertEquals(largeNonce.toString(), submitObj["nonce"]?.jsonPrimitive?.content)
        assertEquals("143", submitObj["reported_hps"]?.jsonPrimitive?.content)
        assertFalse(submit.contains("142.5"))

        val jobRaw = """
            {
              "type":"job",
              "job_id":"job-1",
              "height":4501,
              "header_hex":"${"aa".repeat(PowTarget.HEADER_SIZE)}",
              "seed_hash":"${"11".repeat(32)}",
              "network_target_bits":504365055,
              "share_target_hex":"",
              "share_difficulty":8,
              "nonce_start":14000000000000000000,
              "nonce_end":14000000000000001000,
              "clean_jobs":true
            }
        """.trimIndent()
        val parsedJob = PoolProtocol.decodeServerMsg(jobRaw).getOrThrow() as PoolProtocol.ServerMsg.Job
        assertEquals("job-1", parsedJob.jobId)
        assertEquals(4501L, parsedJob.height)
        assertEquals(largeNonce, parsedJob.nonceStart)
        assertEquals(largeNonce + 1000uL, parsedJob.nonceEnd)
        assertTrue(parsedJob.cleanJobs)

        val ackRaw = """
            {
              "type":"share_ack",
              "req_id":42,
              "accepted":true,
              "block_found":false,
              "share_difficulty":8,
              "pending_grains":25000000,
              "paid_grains":0,
              "accepted_shares":3,
              "rejected_shares":0,
              "reason":null
            }
        """.trimIndent()
        val ack = PoolProtocol.decodeServerMsg(ackRaw).getOrThrow() as PoolProtocol.ServerMsg.ShareAck
        assertTrue(ack.accepted)
        assertEquals(25_000_000uL, ack.pendingGrains)
        assertEquals(3uL, ack.acceptedShares)

        assertTrue(PoolProtocol.validatePoolUrl("wss://pool.example.com/ws").isSuccess)
        assertTrue(PoolProtocol.validatePoolUrl("ws://192.168.1.50:3333/ws/pool").isSuccess)
        assertTrue(PoolProtocol.validatePoolUrl("http://not-ws.example.com").isFailure)
        assertTrue(PoolProtocol.validatePoolUrl("   ").isFailure)
    }

    @Test
    fun powTargetShareDifficultyAndHashApproxMatchProtocol() {
        val netBits = 0x1f0f_ffff
        val netTarget = PowTarget.bitsToTarget(netBits)
        val easyTarget = PowTarget.effectiveShareTarget(1uL, netBits)
        assertTrue(PowTarget.compareUnsigned256(easyTarget, netTarget) > 0)

        val hardShareTarget = PowTarget.effectiveShareTarget(1_000_000_000_000uL, netBits)
        // Must never be harder (smaller) than network target
        assertEquals(0, PowTarget.compareUnsigned256(hardShareTarget, netTarget))

        val smallHash = ByteArray(32)
        smallHash[7] = 1 // top u64 == 1
        assertEquals(ULong.MAX_VALUE, PowTarget.hashDifficultyApprox(smallHash))
    }

    @Test
    fun minerControllerConnectsSubmitsShareAndClosesCleanly() = runBlocking {
        val server = MockWebServer()
        val gotHello = CountDownLatch(1)
        val gotSubmit = CountDownLatch(1)
        val closedHasher = AtomicInteger(0)

        val fakeHasher = object : RandomXHasher {
            override var isFullMemory: Boolean = false
            override val isJitActive: Boolean = false
            override var currentSeedHash: ByteArray? = null

            override fun initForSeed(seedHash: ByteArray, fullMemory: Boolean) {
                currentSeedHash = seedHash.copyOf()
                isFullMemory = fullMemory
            }

            override fun hash(input: ByteArray): ByteArray {
                val nonce = PowTarget.readNonceLe(input)
                return ByteArray(32).apply {
                    // Hit on the very first nonce (0) and miss others
                    this[0] = if (nonce == 0L) 0x00 else 0x7F.toByte()
                }
            }

            override fun close() {
                closedHasher.incrementAndGet()
            }
        }

        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val obj = Json.parseToJsonElement(text).jsonObject
                        when (obj["type"]?.jsonPrimitive?.content) {
                            "hello" -> {
                                gotHello.countDown()
                                webSocket.send(
                                    """
                                    {
                                      "type":"welcome",
                                      "protocol":"scruple-pool-v1",
                                      "pool_name":"Open Community Pool",
                                      "network":"testnet",
                                      "fee_bps":100,
                                      "maturity":24,
                                      "min_payout_grains":10000000,
                                      "worker_id":"w-1",
                                      "share_difficulty":4
                                    }
                                    """.trimIndent(),
                                )
                                webSocket.send(
                                    """
                                    {
                                      "type":"job",
                                      "job_id":"j-1",
                                      "height":101,
                                      "header_hex":"${"00".repeat(PowTarget.HEADER_SIZE)}",
                                      "seed_hash":"${"22".repeat(32)}",
                                      "network_target_bits":521142271,
                                      "share_target_hex":"",
                                      "share_difficulty":4,
                                      "nonce_start":0,
                                      "nonce_end":50,
                                      "clean_jobs":true
                                    }
                                    """.trimIndent(),
                                )
                            }
                            "submit" -> {
                                val reqId = obj["req_id"]?.jsonPrimitive?.content ?: "1"
                                webSocket.send(
                                    """
                                    {
                                      "type":"share_ack",
                                      "req_id":$reqId,
                                      "accepted":true,
                                      "block_found":false,
                                      "share_difficulty":4,
                                      "pending_grains":50000000,
                                      "paid_grains":0,
                                      "accepted_shares":1,
                                      "rejected_shares":0
                                    }
                                    """.trimIndent(),
                                )
                                gotSubmit.countDown()
                            }
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                    }
                },
            ),
        )
        server.start()

        val wsUrl = server.url("/ws").toString().replaceFirst("http://", "ws://")
        val controller = MinerController(hasherFactory = { fakeHasher })
        try {
            controller.startPool(
                PoolMiningConfig(
                    poolId = "open-pool",
                    poolName = "Open Community Pool",
                    poolUrl = wsUrl,
                    workerName = "pixel",
                    rewardAddress = "txsl1qexample00000000000000000000000000000000",
                    threads = 1,
                    requireCharging = false,
                    pauseOnThermalThrottle = false,
                ),
            )

            assertTrue("Expected hello frame", gotHello.await(5, TimeUnit.SECONDS))
            assertTrue("Expected share submission", gotSubmit.await(5, TimeUnit.SECONDS))

            val deadline = System.currentTimeMillis() + 3_000L
            while ((controller.telemetry.value.poolAcceptedShares == 0uL ||
                controller.telemetry.value.bestDifficultyRoll == 0uL) &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(25L)
            }

            val tel = controller.telemetry.value
            assertEquals(MinerTargetMode.POOL, tel.targetMode)
            assertTrue(tel.poolConnected)
            assertEquals("Open Community Pool", tel.poolName)
            assertEquals(10_000_000uL, tel.poolMinPayoutGrains)
            assertEquals(1uL, tel.poolAcceptedShares)
            assertEquals(50_000_000uL, tel.poolPendingGrains)
            assertTrue(tel.bestDifficultyRoll > 0uL)

            controller.stopAndJoin()
            assertFalse(controller.telemetry.value.poolConnected)
            assertEquals(MinerStatus.IDLE, controller.telemetry.value.status)
            assertTrue(closedHasher.get() >= 1)
        } finally {
            controller.stopAndJoin()
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun poolRestClientFetchesStatsAndFallsBackBetweenLegacyAndBech32mAddresses() = kotlinx.coroutines.runBlocking {
        val hash = ByteArray(32) { 0x42 }
        val legacyAddr = com.scruple.wallet.core.crypto.AddressCodec.formatLegacy(1, hash)
        val bechAddr = com.scruple.wallet.core.crypto.AddressCodec.formatBech32m(
            com.scruple.wallet.core.params.Network.MAINNET,
            1,
            hash,
        )

        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/custom/api/v1/stats" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "pool_name": "Community Pool",
                          "network": "mainnet",
                          "fee_bps": 100,
                          "coinbase_maturity": 24,
                          "min_payout_grains": 10000000,
                          "height": 745,
                          "network_target_bits": "0x1e0fffff",
                          "active_workers": 2,
                          "unique_miners_connected": 2,
                          "pool_hashrate_hps": 1850,
                          "round_shares": 99,
                          "blocks_found": 3,
                          "blocks_confirmed": 2,
                          "total_paid_grains": 198000000,
                          "active_worker_list": [
                            { "worker_id": "w1", "address_short": "xsl1p..mv05j", "worker_name": "phone", "reported_hps": 103, "share_difficulty": 1024, "best_difficulty": 4096 }
                          ]
                        }
                        """.trimIndent(),
                    )
                    path.endsWith("/api/v1/miner/$bechAddr") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "found": true,
                          "account": {
                            "address": "$bechAddr",
                            "pending_grains": 2500000,
                            "paid_grains": 99000000,
                            "accepted_shares": 14,
                            "rejected_shares": 0,
                            "best_difficulty": 8192,
                            "blocks_found": 1
                          },
                          "active_workers": [
                            { "worker_id": "w2", "address_short": "xsl1p..mv05j", "worker_name": "desktop", "reported_hps": 1747, "share_difficulty": 8192, "best_difficulty": 8192 }
                          ]
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(200).setBody("""{"found":false,"account":{},"active_workers":[]}""")
                }
            }
        }
        server.start()
        try {
            val wsUrl = server.url("/custom/ws/pool").toString().replaceFirst("http://", "ws://")
            assertEquals(
                "https://pool.example.com/custom",
                PoolRestClient.deriveHttpBaseUrl("wss://pool.example.com/custom/ws?token=1"),
            )
            val overview = PoolRestClient()
                .fetchOverview(wsUrl, legacyAddr, com.scruple.wallet.core.params.Network.MAINNET)
                .getOrThrow()
            assertEquals("Community Pool", overview.poolName)
            assertEquals(1850.0, overview.poolHashrateHps, 0.1)
            assertEquals(2, overview.activeWorkers)
            assertEquals(2_500_000L, overview.minerAccount?.pendingGrains)
            assertEquals(99_000_000L, overview.minerAccount?.paidGrains)
            assertEquals(8192uL, overview.minerAccount?.bestDifficulty)
        } finally {
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun visualizerRandomxEpochAndDualOddsMatchConsensusBoundaries() {
        val e0 = com.scruple.wallet.ui.visualizer.VisualizerUiState.computeRandomxEpoch(736L)
        assertEquals(0L, e0.epochIndex)
        assertEquals(736L, e0.blocksIntoEpoch)
        assertEquals(2112L - 736L, e0.blocksUntilRotation)

        val e1 = com.scruple.wallet.ui.visualizer.VisualizerUiState.computeRandomxEpoch(2_112L)
        assertEquals(1L, e1.epochIndex)
        assertEquals(0L, e1.blocksIntoEpoch)
        assertEquals(2_048L, e1.blocksUntilRotation)

        val odds = com.scruple.wallet.ui.visualizer.VisualizerUiState.defaultOddsHorizons(
            yourHashrateHps = 100.0,
            expectedHashesPerBlock = 1_000_000.0,
            poolHashrateHps = 2_000.0,
        )
        assertEquals(3, odds.size)
        assertTrue(odds[1].poolProbabilityPct > odds[1].probabilityPct)
    }
}
