package com.scruple.wallet.network

import com.scruple.wallet.network.dto.Hash32AsIntListSerializer
import com.scruple.wallet.network.dto.OutputDto
import com.scruple.wallet.network.dto.RpcException
import com.scruple.wallet.network.dto.UtxoDto
import com.scruple.wallet.network.dto.hexToBytes
import com.scruple.wallet.network.dto.toLowerHex
import com.scruple.wallet.network.rpc.RpcAuthMode
import com.scruple.wallet.network.rpc.RpcEndpointConfig
import com.scruple.wallet.network.rpc.ScrupleRpcClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit

class ScrupleRpcClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun newClient(
        authToken: String = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        authUsername: String = RpcEndpointConfig.DEFAULT_COOKIE_USERNAME,
        authMode: RpcAuthMode = RpcAuthMode.BASIC_COOKIE,
        readTimeoutMs: Long = 5_000L,
        connectTimeoutMs: Long = 5_000L,
        callTimeoutMs: Long = 10_000L
    ): ScrupleRpcClient = ScrupleRpcClient(
        config = RpcEndpointConfig(
            baseUrl = server.url("/").toString(),
            authToken = authToken,
            authUsername = authUsername,
            authMode = authMode,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
            writeTimeoutMs = 5_000L,
            callTimeoutMs = callTimeoutMs
        )
    )

    private fun enqueueOk(resultJson: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"ok":true,"result":$resultJson}""")
        )
    }

    // -----------------------------------------------------------------------
    // Transport: Explicit Content-Length, No Chunked, HTTP/1.1 POST /
    // -----------------------------------------------------------------------

    @Test
    fun sendsExplicitContentLengthAndNeverChunked() = runTest {
        enqueueOk(SAMPLE_CHAIN_INFO_JSON)
        val client = newClient()

        val result = client.getInfo()
        assertTrue(result.isSuccess)

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(recorded)
        assertEquals("POST", recorded!!.method)
        assertEquals("/", recorded.path)
        assertNull(
            "Transfer-Encoding header must NEVER be sent to Scruple RPC server",
            recorded.getHeader("Transfer-Encoding")
        )

        val bodyBytes = recorded.body.readByteArray()
        val contentLengthHeader = recorded.getHeader("Content-Length")
        assertNotNull("Content-Length header must be explicitly set", contentLengthHeader)
        assertEquals(bodyBytes.size.toString(), contentLengthHeader)
        assertTrue(recorded.getHeader("Content-Type")!!.startsWith("application/json"))
    }

    // -----------------------------------------------------------------------
    // Authentication Header Formatting
    // -----------------------------------------------------------------------

    @Test
    fun formatsBasicCookieAuthHeaderCorrectly() = runTest {
        val cookieToken = "deadbeefcafebabe00112233445566778899aabbccddeeff0011223344556677"
        enqueueOk(SAMPLE_CHAIN_INFO_JSON)
        val client = newClient(authToken = cookieToken, authMode = RpcAuthMode.BASIC_COOKIE)

        assertTrue(client.getInfo().isSuccess)

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
        val expectedBase64 = Base64.getEncoder()
            .encodeToString("__cookie__:$cookieToken".toByteArray(Charsets.UTF_8))
        assertEquals("Basic $expectedBase64", recorded.getHeader("Authorization"))
        assertNull(recorded.getHeader("X-Scruple-Cookie"))
    }

    @Test
    fun supportsCustomUsernameHeaderCookieAndBothModes() = runTest {
        val token = "my-custom-token-42"

        // Custom Basic username
        enqueueOk(SAMPLE_CHAIN_INFO_JSON)
        val customUserClient = newClient(
            authToken = token,
            authUsername = "rpcadmin",
            authMode = RpcAuthMode.BASIC_COOKIE
        )
        assertTrue(customUserClient.getInfo().isSuccess)
        val req1 = server.takeRequest(2, TimeUnit.SECONDS)!!
        val expectedCustom = Base64.getEncoder()
            .encodeToString("rpcadmin:$token".toByteArray(Charsets.UTF_8))
        assertEquals("Basic $expectedCustom", req1.getHeader("Authorization"))

        // X-Scruple-Cookie mode
        enqueueOk(SAMPLE_CHAIN_INFO_JSON)
        val headerOnlyClient = newClient(authToken = token, authMode = RpcAuthMode.HEADER_COOKIE)
        assertTrue(headerOnlyClient.getInfo().isSuccess)
        val req2 = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertNull(req2.getHeader("Authorization"))
        assertEquals(token, req2.getHeader("X-Scruple-Cookie"))

        // BOTH mode
        enqueueOk(SAMPLE_CHAIN_INFO_JSON)
        val bothClient = newClient(authToken = token, authMode = RpcAuthMode.BOTH)
        assertTrue(bothClient.getInfo().isSuccess)
        val req3 = server.takeRequest(2, TimeUnit.SECONDS)!!
        val expectedDefault = Base64.getEncoder()
            .encodeToString("__cookie__:$token".toByteArray(Charsets.UTF_8))
        assertEquals("Basic $expectedDefault", req3.getHeader("Authorization"))
        assertEquals(token, req3.getHeader("X-Scruple-Cookie"))
    }

    // -----------------------------------------------------------------------
    // HTTPS & Plaintext HTTP Security Flag
    // -----------------------------------------------------------------------

    @Test
    fun plaintextHttpWarningFlagDetectsNonLoopbackHttp() {
        val remoteHttp = RpcEndpointConfig(baseUrl = "http://192.168.1.50:18332")
        assertFalse(remoteHttp.isHttps)
        assertFalse(remoteHttp.isLoopback)
        assertTrue(remoteHttp.hasPlaintextHttpWarning)

        val remoteDomainHttp = RpcEndpointConfig(baseUrl = "http://node.example.com:28332")
        assertTrue(remoteDomainHttp.hasPlaintextHttpWarning)

        val remoteHttps = RpcEndpointConfig(baseUrl = "https://node.example.com:18332")
        assertTrue(remoteHttps.isHttps)
        assertFalse(remoteHttps.isLoopback)
        assertFalse(remoteHttps.hasPlaintextHttpWarning)

        val loopbackV4 = RpcEndpointConfig(baseUrl = "http://127.0.0.1:18332")
        assertTrue(loopbackV4.isLoopback)
        assertFalse(loopbackV4.hasPlaintextHttpWarning)

        val loopbackLocalhost = RpcEndpointConfig(baseUrl = "http://localhost:28332")
        assertTrue(loopbackLocalhost.isLoopback)
        assertFalse(loopbackLocalhost.hasPlaintextHttpWarning)

        val loopbackV6 = RpcEndpointConfig(baseUrl = "http://[::1]:18332")
        assertTrue(loopbackV6.isLoopback)
        assertFalse(loopbackV6.hasPlaintextHttpWarning)
    }

    // -----------------------------------------------------------------------
    // Protocol Gotcha: [0..255] Integer Array Serialization for Utxo.txid & Output.addr_hash
    // -----------------------------------------------------------------------

    @Test
    fun deserializesAndRoundTripsUtxoTxidAndOutputAddrHashAsUnsignedIntArrays() = runTest {
        // Real reference vectors from protocol-spec.md Section 6.1 & 6.2 (includes bytes > 127!)
        val txidHex = "bdf5dcb8a8b02ffdc0dfbb812fbd29d13f6305aefb2344a3feb703e7774055a5"
        val addrHashHex = "70ba041c1ec0bf99c9aa56e27753a7034af74f9715bfee356960c25648e753f0"
        val txidInts = txidHex.hexToBytes().joinToString(",") { (it.toInt() and 0xFF).toString() }
        val addrInts = addrHashHex.hexToBytes().joinToString(",") { (it.toInt() and 0xFF).toString() }

        enqueueOk(
            """
            [
              {
                "outpoint": { "height": 1, "tx_index": 0, "out_index": 0 },
                "utxo": {
                  "txid": [$txidInts],
                  "output": {
                    "addr_version": 1,
                    "addr_hash": [$addrInts],
                    "amount": 100000000
                  },
                  "is_coinbase": true
                },
                "mature": true
              }
            ]
            """.trimIndent()
        )

        val client = newClient()
        val utxos = client.getUtxos(listOf(addrHashHex)).getOrThrow()
        assertEquals(1, utxos.size)

        val item = utxos[0]
        assertEquals(1L, item.outpoint.height)
        assertEquals(0, item.outpoint.txIndex)
        assertEquals(0, item.outpoint.outIndex)
        assertEquals("1:0:0", item.outpoint.key)
        assertTrue(item.mature)
        assertTrue(item.utxo.isCoinbase)
        assertEquals(txidHex, item.utxo.txidHex)
        assertEquals(addrHashHex, item.utxo.output.addrHashHex)
        assertEquals(1, item.utxo.output.addrVersion)
        assertEquals(100_000_000L, item.utxo.output.amount)
        assertArrayEquals(txidHex.hexToBytes(), item.utxo.txid)
        assertArrayEquals(addrHashHex.hexToBytes(), item.utxo.output.addrHash)

        // Verify re-serialization produces unsigned 0..255 JSON integer arrays (not negative bytes!)
        val reEncoded = ScrupleRpcClient.DEFAULT_JSON.encodeToString(UtxoDto.serializer(), item.utxo)
        val parsed = Json.parseToJsonElement(reEncoded).jsonObject
        val firstTxidInt = parsed["txid"]!!.jsonArray[0].jsonPrimitive.content.toInt()
        assertEquals(0xbd, firstTxidInt) // 189, NOT -67!
        val roundTripped = ScrupleRpcClient.DEFAULT_JSON.decodeFromString(UtxoDto.serializer(), reEncoded)
        assertEquals(item.utxo, roundTripped)
    }

    @Test(expected = SerializationException::class)
    fun hash32SerializerRejectsOutOfRangeInt() {
        val invalid = (0 until 32).map { if (it == 0) 256 else 0 }.joinToString(",", "[", "]")
        ScrupleRpcClient.DEFAULT_JSON.decodeFromString(Hash32AsIntListSerializer, invalid)
    }

    @Test(expected = SerializationException::class)
    fun hash32SerializerRejectsWrongLength() {
        val tooShort = (0 until 31).joinToString(",", "[", "]")
        ScrupleRpcClient.DEFAULT_JSON.decodeFromString(Hash32AsIntListSerializer, tooShort)
    }

    // -----------------------------------------------------------------------
    // Automatic 1,000-Address Batching for `utxos` and `seen_addresses`
    // -----------------------------------------------------------------------

    @Test
    fun batchesUtxosCallsInChunksOf1000AndMergesResults() = runTest {
        val allHashes = (0 until 2_500).map { i -> "%064x".format(i) }
        val hash0Ints = allHashes[0].hexToBytes().joinToString(",") { (it.toInt() and 0xFF).toString() }
        val hash1500Ints = allHashes[1500].hexToBytes().joinToString(",") { (it.toInt() and 0xFF).toString() }
        val hash2499Ints = allHashes[2499].hexToBytes().joinToString(",") { (it.toInt() and 0xFF).toString() }
        val zero32 = List(32) { 1 }.joinToString(",")

        // Batch 1 (1,000 addresses) -> 1 UTXO
        enqueueOk(
            """[{"outpoint":{"height":10,"tx_index":0,"out_index":0},"utxo":{"txid":[$zero32],"output":{"addr_version":1,"addr_hash":[$hash0Ints],"amount":100000000},"is_coinbase":true},"mature":true}]"""
        )
        // Batch 2 (1,000 addresses) -> 1 UTXO
        enqueueOk(
            """[{"outpoint":{"height":20,"tx_index":1,"out_index":0},"utxo":{"txid":[$zero32],"output":{"addr_version":1,"addr_hash":[$hash1500Ints],"amount":50000000},"is_coinbase":false},"mature":true}]"""
        )
        // Batch 3 (500 addresses) -> 1 UTXO
        enqueueOk(
            """[{"outpoint":{"height":30,"tx_index":2,"out_index":1},"utxo":{"txid":[$zero32],"output":{"addr_version":1,"addr_hash":[$hash2499Ints],"amount":25000000},"is_coinbase":false},"mature":true}]"""
        )

        val client = newClient()
        val utxos = client.getUtxos(allHashes).getOrThrow()

        assertEquals(3, server.requestCount)
        assertEquals(3, utxos.size)
        assertEquals(10L, utxos[0].outpoint.height)
        assertEquals(20L, utxos[1].outpoint.height)
        assertEquals(30L, utxos[2].outpoint.height)

        val chunkSizes = (0 until 3).map {
            val body = server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()
            val req = Json.parseToJsonElement(body).jsonObject
            assertEquals("utxos", req["method"]!!.jsonPrimitive.content)
            req["params"]!!.jsonObject["addr_hashes"]!!.jsonArray.size
        }
        assertEquals(listOf(1000, 1000, 500), chunkSizes)
    }

    @Test
    fun batchesSeenAddressesCallsInChunksOf1000AndDeduplicates() = runTest {
        val allHashes = (0 until 2_001).map { i -> "%064x".format(i) }

        enqueueOk("""["${allHashes[0]}", "${allHashes[999]}"]""")
        enqueueOk("""["${allHashes[1000]}", "${allHashes[999]}"]""")
        enqueueOk("""["${allHashes[2000]}"]""")

        val client = newClient()
        val seen = client.getSeenAddresses(allHashes).getOrThrow()

        assertEquals(3, server.requestCount)
        assertEquals(
            listOf(allHashes[0], allHashes[999], allHashes[1000], allHashes[2000]),
            seen
        )

        val chunkSizes = (0 until 3).map {
            val body = server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()
            val req = Json.parseToJsonElement(body).jsonObject
            assertEquals("seen_addresses", req["method"]!!.jsonPrimitive.content)
            req["params"]!!.jsonObject["addr_hashes"]!!.jsonArray.size
        }
        assertEquals(listOf(1000, 1000, 1), chunkSizes)
    }

    @Test
    fun emptyAddressListShortCircuitsWithoutNetworkCall() = runTest {
        val client = newClient()
        assertEquals(emptyList<String>(), client.getSeenAddresses(emptyList()).getOrThrow())
        assertEquals(emptyList<Any>(), client.getUtxos(emptyList()).getOrThrow())
        assertEquals(emptyList<Any>(), client.getAddressHistory(emptyList()).getOrThrow())
        assertEquals(0, server.requestCount)
    }

    // -----------------------------------------------------------------------
    // All 17 Scruple JSON-RPC Endpoints Happy Path
    // -----------------------------------------------------------------------

    @Test
    fun all17RpcEndpointsHappyPath() = runTest {
        val client = newClient()
        val h64 = "aa".repeat(32)
        val h64b = "bb".repeat(32)
        val addrV1 = "xsl1:$h64"
        val intArr = List(32) { 170 }.joinToString(",")

        // 1. info
        enqueueOk(SAMPLE_CHAIN_INFO_JSON)
        val info = client.getInfo().getOrThrow()
        assertEquals(42L, info.height)
        assertEquals(42L, info.headerHeight)
        assertEquals("testnet", info.network)
        assertEquals(6L, info.coinbaseMaturity)
        assertEquals(100_000_000L, info.blockReward)
        assertEquals(5_000L, info.dustFloor)
        assertTrue(info.txindex)
        assertMethod("info")

        // 2. seen_addresses
        enqueueOk("""["$h64"]""")
        val seen = client.getSeenAddresses(listOf(h64)).getOrThrow()
        assertEquals(listOf(h64), seen)
        assertMethod("seen_addresses")

        // 3. utxos
        enqueueOk(
            """[{"outpoint":{"height":5,"tx_index":0,"out_index":0},"utxo":{"txid":[$intArr],"output":{"addr_version":1,"addr_hash":[$intArr],"amount":100000000},"is_coinbase":true},"mature":true}]"""
        )
        val utxos = client.getUtxos(listOf(h64)).getOrThrow()
        assertEquals(1, utxos.size)
        assertEquals(h64, utxos[0].utxo.txidHex)
        assertMethod("utxos")

        // 4. address_history
        enqueueOk(
            """
            [
              {
                "txid": "$h64",
                "direction": "sent",
                "amount": -40100000,
                "fee": 100000,
                "block_height": null,
                "timestamp": null,
                "confirmations": 0,
                "coinbase": false,
                "wallet_outputs": [{"out_index": 0, "addr_hash": "$h64", "amount": 59900000}],
                "wallet_inputs": [{"outpoint": {"height": 1, "tx_index": 0, "out_index": 0}, "addr_hash": "$h64", "amount": 100000000}],
                "external_outputs": [{"out_index": 1, "addr_hash": "$h64b", "amount": 40000000}],
                "raw_hex": "deadbeef"
              }
            ]
            """.trimIndent()
        )
        val history = client.getAddressHistory(listOf(h64), includeMempool = true, limit = 50, offset = 0).getOrThrow()
        assertEquals(1, history.size)
        assertEquals("sent", history[0].direction)
        assertEquals(-40_100_000L, history[0].amount)
        assertNull(history[0].blockHeight)
        assertEquals(1, history[0].walletInputs.size)
        assertMethod("address_history")

        // 5. mempool
        enqueueOk(
            """{"count":2,"bytes":682,"txs":[{"txid":"$h64","fee":1000,"bytes":341,"fee_per_byte":2.9325513,"inputs":1,"outputs":2}]}"""
        )
        val mempool = client.getMempool().getOrThrow()
        assertEquals(2, mempool.count)
        assertEquals(682L, mempool.bytes)
        assertEquals(1, mempool.txs.size)
        assertEquals(1000L, mempool.txs[0].fee)
        assertMethod("mempool")

        // 6. get_tx
        enqueueOk(
            """
            {
              "txid": "$h64",
              "wtxid": "$h64b",
              "status": "confirmed",
              "confirmations": 3,
              "block_height": 40,
              "block_hash": "$h64",
              "tx_index": 1,
              "timestamp": 1796257200,
              "is_coinbase": false,
              "bytes": 341,
              "fee": 100000,
              "fee_per_byte": 293.255,
              "double_spend_detected": false,
              "inputs": [{"height":1,"tx_index":0,"out_index":0,"amount":100000000,"address":"$addrV1","addr_version":1,"addr_hash":"$h64"}],
              "outputs": [{"index":0,"address":"$addrV1","addr_version":1,"addr_hash":"$h64","amount":40000000}],
              "raw_hex": "001122"
            }
            """.trimIndent()
        )
        val txDetail = client.getTx(h64).getOrThrow()
        assertEquals("confirmed", txDetail.status)
        assertEquals(3L, txDetail.confirmations)
        assertEquals(1, txDetail.inputs.size)
        assertEquals(1, txDetail.outputs.size)
        assertMethod("get_tx")

        // 7. get_headers (also test ULong nonce > Long.MAX_VALUE!)
        enqueueOk(
            """
            {
              "tip_height": 42,
              "headers": [
                {
                  "height": 42,
                  "hash": "$h64",
                  "prev_hash": "$h64b",
                  "merkle_root": "$h64",
                  "timestamp": 1796268600,
                  "target_bits": "0x1f0fffff",
                  "nonce": 18446744073709551610,
                  "work": "0000000000000000000000000000000000000000000000000000000000001000",
                  "tx_count": 2,
                  "bytes": 468
                }
              ]
            }
            """.trimIndent()
        )
        val headers = client.getHeaders(fromHeight = 42L, count = 1).getOrThrow()
        assertEquals(42L, headers.tipHeight)
        assertEquals(1, headers.headers.size)
        assertEquals(18446744073709551610UL, headers.headers[0].nonce)
        assertMethod("get_headers")

        // 8a. get_block by height (verbose = false)
        enqueueOk(
            """
            {
              "height": 4,
              "hash": "$h64",
              "prev_hash": "$h64b",
              "merkle_root": "$h64",
              "timestamp": 1796257200,
              "target_bits": "0x200fffff",
              "nonce": 22,
              "tx_count": 1,
              "bytes": 126,
              "txids": ["$h64"],
              "raw_hex": "01aa"
            }
            """.trimIndent()
        )
        val blockByH = client.getBlockByHeight(4L, verbose = false).getOrThrow()
        assertEquals(4L, blockByH.height)
        assertEquals(22UL, blockByH.nonce)
        assertNull(blockByH.txs)
        assertMethod("get_block")

        // 8b. get_block by hash (verbose = true)
        enqueueOk(
            """
            {
              "height": 4,
              "hash": "$h64",
              "prev_hash": "$h64b",
              "merkle_root": "$h64",
              "timestamp": 1796257200,
              "target_bits": "0x200fffff",
              "nonce": 22,
              "tx_count": 1,
              "bytes": 126,
              "txids": ["$h64"],
              "raw_hex": "01aa",
              "txs": [
                {
                  "txid": "$h64",
                  "wtxid": "$h64b",
                  "tx_index": 0,
                  "is_coinbase": true,
                  "bytes": 40,
                  "fee": 0,
                  "fee_per_byte": 0.0,
                  "inputs": [],
                  "outputs": [{"index":0,"address":"$addrV1","addr_version":1,"addr_hash":"$h64","amount":100000000}]
                }
              ]
            }
            """.trimIndent()
        )
        val blockByHash = client.getBlockByHash(h64, verbose = true).getOrThrow()
        assertEquals(1, blockByHash.txs?.size)
        assertTrue(blockByHash.txs!![0].isCoinbase)
        assertMethod("get_block")

        // 9. get_block_template
        enqueueOk(
            """
            {
              "height": 43,
              "prev_hash": "$h64",
              "merkle_root": "$h64b",
              "timestamp": 1796268900,
              "target_bits": "0x1f0fffff",
              "target_bits_u32": 521142271,
              "seed_hash": "$h64",
              "tx_count": 2,
              "header_hex": "${"00".repeat(85)}",
              "block_hex": "${"00".repeat(126)}"
            }
            """.trimIndent()
        )
        val template = client.getBlockTemplate(addrV1).getOrThrow()
        assertEquals(43L, template.height)
        assertEquals(521142271L, template.targetBitsU32)
        assertEquals(170, template.headerHex.length)
        assertMethod("get_block_template")

        // 10. submit_block
        enqueueOk("""{"height":43,"hash":"$h64","became_tip":true}""")
        val submitBlock = client.submitBlock("00".repeat(126)).getOrThrow()
        assertEquals(43L, submitBlock.height)
        assertTrue(submitBlock.becameTip)
        assertMethod("submit_block")

        // 11. submit_tx
        enqueueOk("""{"txid":"$h64","fee":341,"bytes":341,"fast_fluff":true}""")
        val submitTx = client.submitTx("deadbeef", fastFluff = true).getOrThrow()
        assertEquals(h64, submitTx.txid)
        assertTrue(submitTx.fastFluff)
        assertMethod("submit_tx")

        // 12. bump_tx
        enqueueOk("""{"txid":"$h64b","fee":1023,"bytes":341,"replaced_txids":["$h64"]}""")
        val bumpTx = client.bumpTx("cafebabe").getOrThrow()
        assertEquals(h64b, bumpTx.txid)
        assertEquals(listOf(h64), bumpTx.replacedTxids)
        assertMethod("bump_tx")

        // 13. dsproofs
        enqueueOk("""[{"outpoint":"1:0:0","original_txid":"$h64","conflicting_txid":"$h64b"}]""")
        val dsproofs = client.getDsProofs().getOrThrow()
        assertEquals(1, dsproofs.size)
        assertEquals("1:0:0", dsproofs[0].outpoint)
        assertMethod("dsproofs")

        // 14. mine
        enqueueOk(
            """{"mined":[{"height":1,"hash":"$h64","txs":1,"bytes":126,"hashes":19,"threads":2,"full_mem":false}]}"""
        )
        val mineRes = client.mine(address = addrV1, blocks = 1, threads = 2, fullMem = false).getOrThrow()
        assertEquals(1, mineRes.mined.size)
        assertEquals(19L, mineRes.mined[0].hashes)
        assertMethod("mine")

        // 15. add_peer
        enqueueOk("""{"peer":"192.168.1.11:28333","added":true}""")
        val addPeer = client.addPeer("192.168.1.11:28333").getOrThrow()
        assertTrue(addPeer.added)
        assertEquals("192.168.1.11:28333", addPeer.peer)
        assertMethod("add_peer")

        // 16. peers
        enqueueOk(
            """[{"id":1,"addr":"192.168.1.11:28333","advertised_addr":"192.168.1.11:28333","direction":"outbound","best_height":42,"misbehavior_score":0,"connected_secs":120,"last_seen_secs":3,"rtt_ms":14}]"""
        )
        val peers = client.getPeers().getOrThrow()
        assertEquals(1, peers.size)
        assertTrue(peers[0].isOutbound)
        assertEquals(14L, peers[0].rttMs)
        assertMethod("peers")

        // 17. ban_list
        enqueueOk(
            """[{"ip":"203.0.113.55","score":100,"reason":"invalid RandomX proof-of-work","banned_at":1796268000,"expires_at":1796271600,"remaining_secs":3420}]"""
        )
        val bans = client.getBanList().getOrThrow()
        assertEquals(1, bans.size)
        assertEquals("203.0.113.55", bans[0].ip)
        assertEquals(3420L, bans[0].remainingSecs)
        assertMethod("ban_list")
    }

    // -----------------------------------------------------------------------
    // Error Handling: JSON-RPC Errors, HTTP 401/400/503, Malformed JSON, Network Failures
    // -----------------------------------------------------------------------

    @Test
    fun mapsJsonRpcMethodError() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":false,"error":"transaction not found in mempool"}""")
        )
        val client = newClient()
        val res = client.getTx("00".repeat(32))
        assertTrue(res.isFailure)
        val err = res.exceptionOrNull()
        assertTrue(err is RpcException.MethodError)
        err as RpcException.MethodError
        assertEquals("get_tx", err.method)
        assertEquals("transaction not found in mempool", err.rpcError)
    }

    @Test
    fun mapsHttp401ToUnauthorized() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .addHeader("WWW-Authenticate", """Basic realm="scruple-rpc"""")
                .setBody("""{"ok":false,"error":"unauthorized: missing or invalid RPC cookie"}""")
        )
        val client = newClient()
        val res = client.getInfo()
        assertTrue(res.isFailure)
        val err = res.exceptionOrNull()
        assertTrue(err is RpcException.Unauthorized)
        assertTrue(err!!.message!!.contains("unauthorized", ignoreCase = true))
    }

    @Test
    fun mapsHttp503ToHttpErrorWithServerMessage() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setBody("""{"ok":false,"error":"too many concurrent RPC connections"}""")
        )
        val client = newClient()
        val res = client.getInfo()
        assertTrue(res.isFailure)
        val err = res.exceptionOrNull() as RpcException.HttpError
        assertEquals(503, err.statusCode)
        assertEquals("too many concurrent RPC connections", err.rpcError)
    }

    @Test
    fun mapsMalformedJsonToSerializationError() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("not valid json {{{")
        )
        val client = newClient()
        val res = client.getInfo()
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is RpcException.SerializationError)
    }

    @Test
    fun rejectsOversizedPayloadBeforeSending() = runTest {
        val client = newClient()
        val oversizedHex = "00".repeat(1_050_000) // > 2,065,536 bytes
        val res = client.submitBlock(oversizedHex)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is RpcException.SerializationError)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun mapsConnectionFailureAndTimeoutToNetworkError() = runTest {
        // 1. Socket disconnect / no response
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val client = newClient(readTimeoutMs = 500L, connectTimeoutMs = 500L, callTimeoutMs = 1_000L)
        val disconnectRes = client.getInfo()
        assertTrue(disconnectRes.isFailure)
        assertTrue(disconnectRes.exceptionOrNull() is RpcException.NetworkError)

        // 2. Unreachable closed port
        val closedServer = MockWebServer()
        closedServer.start()
        val deadUrl = closedServer.url("/").toString()
        closedServer.shutdown()

        val deadClient = ScrupleRpcClient(
            RpcEndpointConfig(
                baseUrl = deadUrl,
                connectTimeoutMs = 500L,
                readTimeoutMs = 500L,
                callTimeoutMs = 1_000L
            )
        )
        val refusedRes = deadClient.getInfo()
        assertTrue(refusedRes.isFailure)
        assertTrue(refusedRes.exceptionOrNull() is RpcException.NetworkError)
    }

    private fun assertMethod(expected: String) {
        val req = server.takeRequest(2, TimeUnit.SECONDS)!!
        val json = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(expected, json["method"]!!.jsonPrimitive.content)
    }

    companion object {
        private val SAMPLE_CHAIN_INFO_JSON = """
            {
              "height": 42,
              "header_height": 42,
              "tip_hash": "${"11".repeat(32)}",
              "genesis_hash": "a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b",
              "mempool_len": 3,
              "mempool_bytes": 1050,
              "utxo_count": 58,
              "pruned_below_height": 0,
              "next_target_bits": "0x1f0fffff",
              "peers": ["192.168.1.11:28333"],
              "connected_peers": 1,
              "ban_count": 0,
              "network": "testnet",
              "coinbase_maturity": 6,
              "block_reward": 100000000,
              "dust_floor": 5000,
              "txindex": true,
              "clock_skew_warnings": 0,
              "dsproof_count": 0
            }
        """.trimIndent()
    }
}
