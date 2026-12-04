package com.scruple.wallet.network

import com.scruple.wallet.core.params.NetworkParams
import com.scruple.wallet.network.node.EmbeddedNodeNative
import com.scruple.wallet.network.rpc.RpcEndpointConfig
import com.scruple.wallet.network.rpc.ScrupleRpcClient
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real end-to-end JNI integration test for [EmbeddedNodeNative] (`libscruple_node.so`),
 * exercising live `redb` storage + P2P + localhost HTTP JSON-RPC via [ScrupleRpcClient].
 */
class EmbeddedNodeNativeTest {

    @After
    fun tearDown() {
        EmbeddedNodeNative.stopNode()
    }

    @Test
    fun startsDevnetServesRpcInfoSwitchesToTestnetAndStopsCleanly() = runBlocking {
        assertTrue(
            "libscruple_node.so should be loaded via java.library.path",
            EmbeddedNodeNative.isAvailable(),
        )

        val rootDir = Files.createTempDirectory("scruple-embedded-node-test").toFile()
        try {
            val devnetDir = File(rootDir, "devnet")
            val testnetDir = File(rootDir, "testnet")
            val mainnetDir = File(rootDir, "mainnet")

            // 1. Start embedded Devnet node on ephemeral ports with 288-block pruning
            val devnetCookie = EmbeddedNodeNative.startNode(
                network = "devnet",
                dataDir = devnetDir.absolutePath,
                rpcPort = 0,
                p2pPort = 0,
                pruneBlocks = 288,
            )
            assertEquals("Cookie should be 64-char hex", 64, devnetCookie.length)
            assertTrue(EmbeddedNodeNative.isRunning())
            assertEquals("devnet", EmbeddedNodeNative.getActiveNetwork())
            assertEquals(devnetCookie, EmbeddedNodeNative.getRpcCookie())
            val devnetPort = EmbeddedNodeNative.getRpcPort()
            assertTrue("Bound RPC port should be > 0 (got $devnetPort)", devnetPort > 0)
            assertNull(EmbeddedNodeNative.getLastError())

            // 2. Query real ScrupleRpcClient.getInfo() over localhost HTTP/1.1 with cookie auth
            val devnetClient = ScrupleRpcClient(
                RpcEndpointConfig(
                    baseUrl = "http://127.0.0.1:$devnetPort",
                    authToken = devnetCookie,
                ),
            )
            val devnetInfo = devnetClient.getInfo().getOrThrow()
            assertEquals("devnet", devnetInfo.network)
            assertEquals(0L, devnetInfo.height)
            assertEquals(
                "f581eafbef54b6ae4647bdee069b4c5a032ff1faf5ebc229498fdc6bd6a36036",
                devnetInfo.genesisHash,
            )

            // 3. Switch cleanly to Testnet in an isolated data directory
            val testnetCookie = EmbeddedNodeNative.startNode(
                network = "testnet",
                dataDir = testnetDir.absolutePath,
                rpcPort = 0,
                p2pPort = 0,
                pruneBlocks = 288,
            )
            assertEquals(64, testnetCookie.length)
            assertTrue(EmbeddedNodeNative.isRunning())
            assertEquals("testnet", EmbeddedNodeNative.getActiveNetwork())
            val testnetPort = EmbeddedNodeNative.getRpcPort()
            assertTrue("Bound Testnet RPC port should be > 0", testnetPort > 0)

            val testnetClient = ScrupleRpcClient(
                RpcEndpointConfig(
                    baseUrl = "http://127.0.0.1:$testnetPort",
                    authToken = testnetCookie,
                ),
            )
            val testnetInfo = testnetClient.getInfo().getOrThrow()
            assertEquals("testnet", testnetInfo.network)
            assertEquals(
                "a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b",
                testnetInfo.genesisHash,
            )

            // 4. Switch cleanly to Mainnet and verify embedded node genesis matches Kotlin NetworkParams.Mainnet
            val mainnetCookie = EmbeddedNodeNative.startNode(
                network = "mainnet",
                dataDir = mainnetDir.absolutePath,
                rpcPort = 0,
                p2pPort = 0,
                pruneBlocks = 1_000,
            )
            assertEquals(64, mainnetCookie.length)
            assertTrue(EmbeddedNodeNative.isRunning())
            assertEquals("mainnet", EmbeddedNodeNative.getActiveNetwork())
            val mainnetPort = EmbeddedNodeNative.getRpcPort()
            assertTrue("Bound Mainnet RPC port should be > 0", mainnetPort > 0)

            val mainnetClient = ScrupleRpcClient(
                RpcEndpointConfig(
                    baseUrl = "http://127.0.0.1:$mainnetPort",
                    authToken = mainnetCookie,
                ),
            )
            val mainnetInfo = mainnetClient.getInfo().getOrThrow()
            assertEquals("mainnet", mainnetInfo.network)
            assertEquals(24L, mainnetInfo.coinbaseMaturity)
            assertEquals(
                "d8e64c7500b36853a63af1ce775ab29f8cd748670388ce232f5894d8590da512",
                mainnetInfo.genesisHash,
            )
            assertEquals(NetworkParams.Mainnet.genesisHashHex(), mainnetInfo.genesisHash)

            // 5. Stop node cleanly and verify state resets
            EmbeddedNodeNative.stopNode()
            assertFalse(EmbeddedNodeNative.isRunning())
            assertNull(EmbeddedNodeNative.getActiveNetwork())
            assertEquals(0, EmbeddedNodeNative.getRpcPort())
            assertNull(EmbeddedNodeNative.getRpcCookie())
        } finally {
            EmbeddedNodeNative.stopNode()
            rootDir.deleteRecursively()
        }
    }
}
