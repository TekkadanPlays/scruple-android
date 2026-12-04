package com.scruple.wallet.core

import com.scruple.wallet.core.codec.BinaryDecoder
import com.scruple.wallet.core.codec.BinaryEncoder
import com.scruple.wallet.core.codec.CodecException
import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.codec.PowMath
import com.scruple.wallet.core.codec.ProtocolCodec
import com.scruple.wallet.core.codec.U256
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.Bip39
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.crypto.ByoeEntropy
import com.scruple.wallet.core.crypto.EncryptedWalletPassphraseRequiredException
import com.scruple.wallet.core.crypto.EntropySource
import com.scruple.wallet.core.crypto.MerkleTree
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.ScrupleHd
import com.scruple.wallet.core.crypto.WalletDecryptionFailedException
import com.scruple.wallet.core.crypto.WalletEnvelopeCrypto
import com.scruple.wallet.core.model.Block
import com.scruple.wallet.core.model.BlockHeader
import com.scruple.wallet.core.model.IndexedSig
import com.scruple.wallet.core.model.MultisigConfig
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.NetworkParams
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.core.tx.Sighash
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bit-for-bit verification of every reference test vector in `protocol-spec.md` Section 6
 * (generated directly by the Rust `scruple v0.1.0-alpha.1` reference implementation).
 */
class ProtocolTestVectorsTest {

    // Reference pubkeys & hashes from Section 6.2 (all-zero 32-byte BIP-39 entropy)
    private val pk0Hex =
        "89e7ec14be3f38a9277f743336f64e9e6ce7a436b090dca0c802b5aad2bf218fb086def785d784ca16187a34daeb85f66533e0ed4ccbb4c531db4ce04c228f81d50d5a1d4217f4df466624aa039c22bbae2605"
    private val pk1Hex =
        "e5978767a0081584738e0440c8e94f5a8b8378c7bf88eb1894fe82ca3502d949e2e38dfec2bb88ce16db2e0b893d32578794858eb9ddaf5c67128af0fb9160fe92b3b9c05f598e7816285433104a96639a2a13"
    private val pk2Hex =
        "3c2c910b8513c020258f3078010ed418adda1b9e8d0dc94fc04d44dbed35250b702d031948af2ebc1d64043079cc1e96116ff6b8d78d044bd27d8a21da20fc551923ef0d7a0bbd8c0b4a8bcf7da666e0b7200a"

    private val addrHash0Hex = "70ba041c1ec0bf99c9aa56e27753a7034af74f9715bfee356960c25648e753f0"
    private val addrHash1Hex = "c3f0f75dad1c2ecd98e2392e6f1d80b86b3dfd0d1392738a55b0b99eaddab66e"
    private val addrHash2Hex = "0b0fc558ea78322c4bdefb626202ef1a06bc7e0144da9646d5bd3a6d08f800ab"

    @Test
    fun section6_1_genesisBlocksAndEpoch0SeedsAllNetworks() {
        // Mainnet (genesis_timestamp = 1796421600 -> 2026-12-04 22:00:00 UTC / 17:00:00 EST)
        val main = NetworkParams.Mainnet
        assertEquals(
            "1480013b92d4322e5a072d7e8a8649c771fec4cad69733f24efca13b5f36ccd2",
            HexCodec.encode(main.genesisCommitment()),
        )
        assertEquals(
            "7bd57bf72a5263ed09a75f3220c53b1996f7c84b9ecc95c18b77d79a559e11fb",
            HexCodec.encode(main.genesisRandomXSeed()),
        )
        val mainBlock = main.genesisBlock()
        assertEquals(
            "010001011480013b92d4322e5a072d7e8a8649c771fec4cad69733f24efca13b5f36ccd280c2d72f",
            HexCodec.encode(mainBlock.transactions[0].toBytes()),
        )
        assertEquals(
            "257cf535b8aadc4f3423b2dfcd44ebb0ac72e0a8be0ab6020200ae62e2dd4239",
            mainBlock.transactions[0].txidHex(),
        )
        assertEquals(
            "684c3fb734cd88118c095aab0e5bc6a9951855f1218b6ec6531020862b117cd5",
            mainBlock.transactions[0].wtxidHex(),
        )
        assertEquals(
            "248cc859a9dd91f201d2918cca7a07939733cc6cba42099448d0cfb493ada4fd",
            HexCodec.encode(mainBlock.header.merkleRoot),
        )
        assertEquals(
            "011480013b92d4322e5a072d7e8a8649c771fec4cad69733f24efca13b5f36ccd2248cc859a9dd91f201d2918cca7a07939733cc6cba42099448d0cfb493ada4fde037136b00000000ffff0f1e0000000000000000",
            HexCodec.encode(mainBlock.header.toBytes()),
        )
        assertEquals(
            "d8e64c7500b36853a63af1ce775ab29f8cd748670388ce232f5894d8590da512",
            mainBlock.header.blockHashHex(),
        )
        val mainBlockHex =
            "011480013b92d4322e5a072d7e8a8649c771fec4cad69733f24efca13b5f36ccd2248cc859a9dd91f201d2918cca7a07939733cc6cba42099448d0cfb493ada4fde037136b00000000ffff0f1e000000000000000001010001011480013b92d4322e5a072d7e8a8649c771fec4cad69733f24efca13b5f36ccd280c2d72f"
        assertEquals(mainBlockHex, HexCodec.encode(mainBlock.toBytes()))
        assertEquals(mainBlock, Block.fromBytes(HexCodec.decodeStrict(mainBlockHex)))

        // Testnet
        val test = NetworkParams.Testnet
        assertEquals(
            "bc42c365413e82e20808121ccc92490577b95179fa84ee2bdcfb3bc0d2449efa",
            HexCodec.encode(test.genesisCommitment()),
        )
        assertEquals(
            "9855f54fb67f456d3c5d7617137ac3b080327b682953553ffe954b884bdf1191",
            HexCodec.encode(test.genesisRandomXSeed()),
        )
        val testBlock = test.genesisBlock()
        assertEquals(
            "6f779eb764bebce2eaa1dded51afbc0ec3f0abbd1dcc728b11423b094d222a97",
            testBlock.transactions[0].txidHex(),
        )
        assertEquals(
            "ed2138e37b89a7da3513af88ddedcf2141705c3337e59f3cc8fe69ba19dd56e8",
            testBlock.transactions[0].wtxidHex(),
        )
        assertEquals(
            "2c523de865d5c3092a75102c25a0585a059a2a64c1b42a335f9e365652833d1f",
            HexCodec.encode(testBlock.header.merkleRoot),
        )
        assertEquals(
            "a87510c9982f68cadc8afadd628eee851bc7ac21fb4907363bf01b583699f34b",
            testBlock.header.blockHashHex(),
        )

        // Devnet
        val dev = NetworkParams.Devnet
        assertEquals(
            "cf248a3083db565af180f02f121242d93c10882c7bdd8d45dd76d07f062fd876",
            HexCodec.encode(dev.genesisCommitment()),
        )
        assertEquals(
            "b6f173fdd458b9d290db0e5fcb4f390d41c50c2ad34746482833ea910e4161e7",
            HexCodec.encode(dev.genesisRandomXSeed()),
        )
        val devBlock = dev.genesisBlock()
        assertEquals(
            "85524280d9a3ed4faa20915cf43d282ddb5b31924da769c2f837c3ca6b205ea8",
            devBlock.transactions[0].txidHex(),
        )
        assertEquals(
            "b7192185a815691c71f872ac020155c13c5f16e59f23a224a373675b2c22d590",
            devBlock.transactions[0].wtxidHex(),
        )
        assertEquals(
            "b02896a8978277e45414dc6836c54c83046b043bfc9d4ade1357ebd1e855dbb0",
            HexCodec.encode(devBlock.header.merkleRoot),
        )
        assertEquals(
            "f581eafbef54b6ae4647bdee069b4c5a032ff1faf5ebc229498fdc6bd6a36036",
            devBlock.header.blockHashHex(),
        )
    }

    @Test
    fun section6_2_bip39HdSeedsAndV1Addresses() {
        val zeroEntropy = ByteArray(32)
        val expectedPhrase =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon art"
        val phrase = Bip39.fromEntropy(zeroEntropy)
        assertEquals(expectedPhrase, phrase)
        assertTrue(Bip39.isValid(phrase))
        assertFalse(Bip39.isValid("not a valid mnemonic phrase at all"))

        val masterSeed = Bip39.toSeed(phrase, "")
        assertEquals(
            "408b285c123836004f4b8842c89324c1f01382450c0d439af345ba7fc49acf705489c6fc77dbd4e3dc1dd8cc6bc9f043db8ada1e243c4a0eafb290d399480840",
            HexCodec.encode(masterSeed),
        )

        assertEquals(
            "00a4eec709ad43e60940b251c1516010d54a40218983b1b42ec054f556da71a5",
            HexCodec.encode(ScrupleHd.deriveChildSeed(masterSeed, 0L)),
        )
        assertEquals(
            "cb379e58a0fd2f8b7d8eba0b16971319feab13892cc545c09b7963b79b487d91",
            HexCodec.encode(ScrupleHd.deriveChildSeed(masterSeed, 1L)),
        )
        assertEquals(
            "3a2c6371c04f5362c6ec920bc14627db6e0b76e3453c01a3a21849214f63edfa",
            HexCodec.encode(ScrupleHd.deriveChildSeed(masterSeed, 2L)),
        )

        // v1 address hashes & Bech32m / legacy formatting
        val h0 = AddressCodec.addressHashFromPubkey(HexCodec.decodeStrict(pk0Hex))
        val h1 = AddressCodec.addressHashFromPubkey(HexCodec.decodeStrict(pk1Hex))
        val h2 = AddressCodec.addressHashFromPubkey(HexCodec.decodeStrict(pk2Hex))
        assertEquals(addrHash0Hex, HexCodec.encode(h0))
        assertEquals(addrHash1Hex, HexCodec.encode(h1))
        assertEquals(addrHash2Hex, HexCodec.encode(h2))

        assertEquals("xsl1:$addrHash0Hex", AddressCodec.formatLegacy(1, h0))
        assertEquals(
            "xsl1pwzaqg8q7czlenjd22m38w5a8qd90wnuhzkl7udtfvrp9vj8820cql5gapu",
            AddressCodec.formatBech32m(Network.MAINNET, 1, h0),
        )
        assertEquals(
            "txsl1pwzaqg8q7czlenjd22m38w5a8qd90wnuhzkl7udtfvrp9vj8820cq5mvr7f",
            AddressCodec.formatBech32m(Network.TESTNET, 1, h0),
        )
        assertEquals(
            "dxsl1pwzaqg8q7czlenjd22m38w5a8qd90wnuhzkl7udtfvrp9vj8820cq3ke3x8",
            AddressCodec.formatBech32m(Network.DEVNET, 1, h0),
        )
        assertEquals(
            "xsl1pc0c0whddrshvmx8z8yhx78vqhp4nmlgdzwf88zj4kzueatw6kehqar50np",
            AddressCodec.formatBech32m(Network.MAINNET, 1, h1),
        )
        assertEquals(
            "xsl1ppv8u2k820qezcj77ld3xyqh0rgrtclspgndfv3k4h5ax6z8cqz4s9zfhfd",
            AddressCodec.formatBech32m(Network.MAINNET, 1, h2),
        )

        // Bech32m parse roundtrip, uppercase, typo rejection, network mismatch rejection, legacy rejection
        val mainBech = AddressCodec.formatBech32m(Network.MAINNET, 1, h0)
        val parsed = AddressCodec.parseAddressForNetwork(mainBech.uppercase(), Network.MAINNET)
        assertEquals(Network.MAINNET, parsed.network)
        assertEquals(1, parsed.version)
        assertArrayEquals(h0, parsed.hash)
        assertFalse(parsed.isLegacy)

        assertThrows(IllegalArgumentException::class.java) {
            AddressCodec.parseAddressForNetwork(mainBech, Network.TESTNET)
        }
        // Mixed case rejected
        assertThrows(IllegalArgumentException::class.java) {
            AddressCodec.parseAddress("X" + mainBech.substring(1))
        }
        // Single-char typo rejected
        val typo = mainBech.substring(0, mainBech.length - 3) +
            (if (mainBech[mainBech.length - 3] == 'q') 'p' else 'q') +
            mainBech.substring(mainBech.length - 2)
        assertThrows(IllegalArgumentException::class.java) {
            AddressCodec.parseAddress(typo)
        }
        // Non-canonical legacy variants rejected
        for (bad in listOf("xsl+1:$addrHash0Hex", "xsl01:$addrHash0Hex", "xsl0:$addrHash0Hex", "xsl3:$addrHash0Hex", "btc1:$addrHash0Hex")) {
            assertThrows(IllegalArgumentException::class.java) { AddressCodec.parseAddress(bad) }
        }

        // If native SQIsign JNI is loaded on host JVM, also assert bit-for-bit keypair derivation!
        if (NativeSqisignBackend.isAvailable()) {
            val k0 = ScrupleHd.deriveKeyAt(masterSeed, 0L, NativeSqisignBackend)
            assertEquals(pk0Hex, k0.pubkeyHex)
            assertEquals(ScrupleConstants.SK_LEN, k0.secretKeyBytes().size)
            assertEquals(addrHash0Hex, k0.addrHashHex)
        }
    }

    @Test
    fun section6_3_multisigV2Addresses() {
        val pk0 = HexCodec.decodeStrict(pk0Hex)
        val pk1 = HexCodec.decodeStrict(pk1Hex)
        val pk2 = HexCodec.decodeStrict(pk2Hex)

        // Argument-order independence
        val cfgA = MultisigConfig.create(2, listOf(pk0, pk1, pk2))
        val cfgB = MultisigConfig.create(2, listOf(pk2, pk0, pk1))
        assertEquals(cfgA, cfgB)

        val expectedHash = "5aaceefa4fc3c10b61d4b70cf60db9d6f374c3b7e14111bd196289ffe968fb4a"
        assertEquals(expectedHash, HexCodec.encode(cfgA.addrHash()))
        assertEquals("xsl2:$expectedHash", cfgA.legacyAddress())
        assertEquals(
            "xsl1zt2kwa7j0c0qskcw5kux0vrde6mehfsahu9q3r0gev2yll6tgld9qresgvm",
            cfgA.bech32mAddress(Network.MAINNET),
        )
        assertEquals(
            "txsl1zt2kwa7j0c0qskcw5kux0vrde6mehfsahu9q3r0gev2yll6tgld9qgk5knw",
            cfgA.bech32mAddress(Network.TESTNET),
        )
        assertEquals(
            "dxsl1zt2kwa7j0c0qskcw5kux0vrde6mehfsahu9q3r0gev2yll6tgld9qdmpytq",
            cfgA.bech32mAddress(Network.DEVNET),
        )
        assertEquals(607, cfgA.authEncodedLen())
    }

    @Test
    fun section6_4_normalV1TransactionSerializationTxidSighashWtxid() {
        val op = OutPoint(height = 1L, txIndex = 0, outIndex = 0)
        val utxo = Utxo(
            txid = ByteArray(32) { 0x11 },
            output = TxOutput.v1(HexCodec.decodeStrict(addrHash0Hex), ScrupleConstants.BLOCK_REWARD),
            isCoinbase = true,
        )
        val outputs = listOf(
            TxOutput.v1(HexCodec.decodeStrict(addrHash1Hex), 59_999_000L),
            TxOutput.v1(HexCodec.decodeStrict(addrHash2Hex), 40_000_000L),
        ).sorted()

        val sigHex =
            "d0dc07c7890f6959ecf6bbb282209f321e71aad37243902cbce4eb214ad0e504fc0ee97db181612d1178959050bd6af28ee575d9ef79ffc6a1e225b01856d7f004acde73e0c1844168c362cdd983ff94422924f1f95dd1fd3676a11c27e89f84a057e0eadcbf17478a7d0c0d47f530c190fe25b4e41dd5e54db8eef623341300b77df10d5ddbc050231ef0a6b024f072da152d33c97ab06af67918a90e508de937e0c1c7b1fc4682053444d6700d0d08"
        val tx = Transaction(
            coinbaseHeight = null,
            inputs = listOf(op),
            outputs = outputs,
            auth = listOf(TxAuth.SingleSig(HexCodec.decodeStrict(pk0Hex), HexCodec.decodeStrict(sigHex))),
        )

        val expectedBodyHex =
            "000101000002010b0fc558ea78322c4bdefb626202ef1a06bc7e0144da9646d5bd3a6d08f800ab80b4891301c3f0f75dad1c2ecd98e2392e6f1d80b86b3dfd0d1392738a55b0b99eaddab66e9886ce1c"
        assertEquals(80, tx.toBodyBytes().size)
        assertEquals(expectedBodyHex, HexCodec.encode(tx.toBodyBytes()))
        assertEquals("83df3e1d8e730722263232a70bb0c041c32c03b716f12ed68cdb0b0cd2d190c7", tx.txidHex())
        assertEquals(
            "888b40ee1639ac14d04a6b882f00c4c33aa16c2468e14cb124a58b3a2c47e57c",
            HexCodec.encode(tx.sighash(listOf(utxo))),
        )

        val expectedFullHex =
            "000101000002010b0fc558ea78322c4bdefb626202ef1a06bc7e0144da9646d5bd3a6d08f800ab80b4891301c3f0f75dad1c2ecd98e2392e6f1d80b86b3dfd0d1392738a55b0b99eaddab66e9886ce1c010189e7ec14be3f38a9277f743336f64e9e6ce7a436b090dca0c802b5aad2bf218fb086def785d784ca16187a34daeb85f66533e0ed4ccbb4c531db4ce04c228f81d50d5a1d4217f4df466624aa039c22bbae2605d0dc07c7890f6959ecf6bbb282209f321e71aad37243902cbce4eb214ad0e504fc0ee97db181612d1178959050bd6af28ee575d9ef79ffc6a1e225b01856d7f004acde73e0c1844168c362cdd983ff94422924f1f95dd1fd3676a11c27e89f84a057e0eadcbf17478a7d0c0d47f530c190fe25b4e41dd5e54db8eef623341300b77df10d5ddbc050231ef0a6b024f072da152d33c97ab06af67918a90e508de937e0c1c7b1fc4682053444d6700d0d08"
        assertEquals(341, tx.toBytes().size)
        assertEquals(expectedFullHex, HexCodec.encode(tx.toBytes()))
        assertEquals("48f985e40160615905af1ca0c5ad284e4ffb417f89813cbb08427f3edcf994fa", tx.wtxidHex())
        assertEquals(tx, Transaction.fromBytes(HexCodec.decodeStrict(expectedFullHex)))

        if (NativeSqisignBackend.isAvailable()) {
            assertTrue(Sighash.verifyTransactionAuth(tx, listOf(utxo), NativeSqisignBackend))
        }
    }

    @Test
    fun section6_5_merkleRbfShrinkAndByoeVectors() {
        val mr3 = MerkleTree.merkleRoot(
            listOf(ByteArray(32) { 0x01 }, ByteArray(32) { 0x02 }, ByteArray(32) { 0x03 })
        )
        assertEquals("c76cfb6581e93dff55e9ed5a1812287f770821442bacdc2ff28e9d7b57f8407f", HexCodec.encode(mr3))

        val shrink = Sighash.computeRbfShrinkSighash(
            ByteArray(32) { 0xaa.toByte() },
            ByteArray(32) { 0xbb.toByte() },
        )
        assertEquals("69065251e014ed3dfe1124d09b69132eae1b8e2ca9dcd6cdf8933d350b61225e", HexCodec.encode(shrink))

        // BYOE pure deterministic vectors
        val diceIn = "123456".repeat(16) + "123"
        assertEquals(
            "423b5108f95f4b5306a4b4f478e59d3049e378ab617c983fad9319c363feb5f2",
            HexCodec.encode(ByoeEntropy.entropyFromDiceRolls(diceIn, mixOsRng = false)),
        )
        val coinsIn = "Ht".repeat(128)
        assertEquals(
            "c3ecc6411d9c8a79f4c6d35be479536614fb04658e1dd8e757eb915fa8f4c1fe",
            HexCodec.encode(ByoeEntropy.entropyFromCoinFlips(coinsIn, mixOsRng = false)),
        )
        val textIn = "correct horse battery staple quantum scruple entropy 2026!"
        assertEquals(
            "790f08c5f6b31d9c7dc4c8019c7002c6873fcfa2bbd27a60292cb96f3da29178",
            HexCodec.encode(ByoeEntropy.entropyFromText(textIn, mixOsRng = false)),
        )
        // Mixed OS RNG produces distinct outputs
        val m1 = ByoeEntropy.entropyFromText(textIn, mixOsRng = true)
        val m2 = ByoeEntropy.entropyFromText(textIn, mixOsRng = true)
        assertFalse(m1.contentEquals(m2))
        assertTrue(ByoeEntropy.evaluateStatus(EntropySource.DICE_ROLLS, diceIn, mixOsRng = false).ready)
        assertFalse(ByoeEntropy.evaluateStatus(EntropySource.DICE_ROLLS, "123456", mixOsRng = false).ready)
    }

    @Test
    fun section6_6_compactTargetsWorkHeaderHashesAndLwma() {
        val dev = NetworkParams.Devnet
        val hdr0 = BlockHeader(
            version = 1,
            prevHash = ByteArray(32) { 0xaa.toByte() },
            merkleRoot = ByteArray(32) { 0xbb.toByte() },
            timestamp = dev.genesisTimestamp + 10L,
            targetBits = dev.initialTargetBits,
            nonce = 0L,
        )
        assertEquals(
            "01aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaabbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb0ab1106b00000000ffff0f200000000000000000",
            HexCodec.encode(hdr0.toBytes()),
        )
        assertEquals("770d83364990e2969ab7c08bcca75df4cc457b9b935709f4a32b5a2e6d9c6886", hdr0.blockHashHex())
        assertFalse(
            PowMath.hashMeetsTarget(
                HexCodec.decodeStrict("82472846786cb8a184a1bbf15854c495d7ab95cfae1fc3ba2d99d0e6d09de234"),
                hdr0.targetBits,
            )
        )

        val hdr22 = hdr0.copy(nonce = 22L)
        assertEquals("de68323226b3b869abdd433e57dbeb1cccadeb18c6a28e7bbfe453060553cd67", hdr22.blockHashHex())
        assertTrue(
            PowMath.hashMeetsTarget(
                HexCodec.decodeStrict("045c304f4fa2ace74b0ad068256e713da9d3006a097ba4cba84e50f8021c754c"),
                hdr22.targetBits,
            )
        )

        val vectors = listOf(
            Triple(0x1e0f_ffffL, "00000fffff000000000000000000000000000000000000000000000000000000", "0000000000000000000000000000000000000000000000000000000000100001"),
            Triple(0x1f0f_ffffL, "000fffff00000000000000000000000000000000000000000000000000000000", "0000000000000000000000000000000000000000000000000000000000001000"),
            Triple(0x200f_ffffL, "0fffff0000000000000000000000000000000000000000000000000000000000", "0000000000000000000000000000000000000000000000000000000000000010"),
            Triple(0x1f7f_ffffL, "007fffff00000000000000000000000000000000000000000000000000000000", "0000000000000000000000000000000000000000000000000000000000000200"),
            Triple(0x207f_ffffL, "7fffff0000000000000000000000000000000000000000000000000000000000", "0000000000000000000000000000000000000000000000000000000000000002"),
            Triple(0x0101_0000L, "0000000000000000000000000000000000000000000000000000000000000001", "8000000000000000000000000000000000000000000000000000000000000000"),
        )
        for ((bits, expTarget, expWork) in vectors) {
            val target = PowMath.bitsToTarget(bits)
            assertEquals(expTarget, HexCodec.encode(target.toBeBytes()))
            assertEquals(bits, PowMath.targetToBits(target))
            assertEquals(expWork, HexCodec.encode(PowMath.workFromBits(bits).toBeBytes()))
        }
        assertEquals(U256.ONE, PowMath.bitsToTarget(PowMath.targetToBits(U256.ZERO)))

        // LWMA fast & slow vectors
        val fastHdrs = (0 until 10).map { i ->
            BlockHeader(1, ByteArray(32), ByteArray(32), 1_000_000L + i * 100L, 0x1f0f_ffffL, 0L)
        }
        assertEquals(0x1f07_ffffL, PowMath.nextTargetBits(dev, fastHdrs))

        val slowHdrs = (0 until 10).map { i ->
            BlockHeader(1, ByteArray(32), ByteArray(32), 1_000_000L + i * 600L, 0x1f0f_ffffL, 0L)
        }
        assertEquals(0x1f1f_fffeL, PowMath.nextTargetBits(dev, slowHdrs))
    }

    @Test
    fun section6_7_decryptRealRustEncryptedWalletEnvelopeAndRoundtrip() {
        val rustEncryptedJson = """
            {
              "version": 1,
              "encrypted": true,
              "kdf": "argon2id",
              "kdf_m_cost": 19456,
              "kdf_t_cost": 2,
              "kdf_p_cost": 1,
              "salt_hex": "255e7f0d2666439889c73af197e5bfbc",
              "nonce_hex": "a6c3e2fa71e8d32f344c8c9d",
              "ciphertext_hex": "d3280d11f0a8994a2deae64df6824b9b77ee2e23e3541f75c10043355886d64852d33919b369b7641ceebb2ce2e7083754f7593c42174413a143f3be41e025b2065f981be530b9ac44ab0d417cf6336f177e524967f02074871065b47aaff23b4e9966a1c84dc6a003c305f644ad633dc60852463cd8cb57b9ea2a8d1e71e2b0481179668a4a04252aba4cd26f7330da0357d900b185952175f6d8dd5bb2f2e30f2598d1fbccfb0d565a7df79ecfc53e8ef683b66135dbae9c9bcdded4f4eb6b07dd1d040232acd9e4b419c4567eb740585807a703e9b23894f4f3a781c6d4f0ba415b9a42312986000aa5ccb067873e46f02b0fab18c558a1d72f567fe1c38ca451f986645bf8f5d7d6aea57ce4cd7ef40f8c23b58e70baeb3d6a6f56adb4ef8e70520d32e3f7a4b58b657a09154a57e8dd001fcbf43f3fc78109b1f121f609cd889eb7cdc2f61569adc550fb2ef9302a112322f3cf42c4c4da3482982375bd8843e9ae09ff1f837d5e31c1c7acbbc278485db1f68a6d2326e988d50e1bae04e5d0282330f49c2be49736c18b054f3083ecbe9a170d243a57c6fbec6a763d10f286762169f5bbb8bd2145877c84d68645f6323c61ab922502e387476b127c176de68c6a452617d3f0d089f7c0a30469b386effa6141ae763fc5424c03394c35d7839d8b88e83990e6763350b4c8fea96407658733c406feb265299c16ecf43569bddc0bc50327f32773877b5b9fd0dcc2ce3d9204aeb16368311262bb3ed6768e8536b56a044bbf5e7827ce52a3b2c36a7f20a0839195589004968431c2cac5bea5c961a52b3cba792cf6ae943369e622eb9db8d3f48ea099ea441df46f3714c604e23ab022b87d633d2d05df17f7e0e6112ed4288df27cf85dcd0d8252ab63cc78f1978e9770323c125d3c16b01a3e56ba4a48741efca1799ae3062952c8b77d28c3240ce6f38e6bae557b2336d16120f59c218e85e26c1d47bb55e74df14c1d6388dbcf55b2b50ed349e7f1f87c3a84e09a80ef81b5a76d2efc92f13ccb0cee437384dd4db1aacb32d0dc795158d57657245d02a0deea39947583fd6bb1183985a5d7c72a3788083c120b00e7f77e2b6716a2583cb0add6995b6408a019b98e9b6fa23d3b1ee0cc30df0840c2e053914595b412967b8b01e02bac3faee8e4ba8b4d1a2c811981da846c0397fa4080f9761835e154428ff5a68ae3380f8ea0fbbd37d54c9617ca5cd28564fc445b190cfc3712e8f9f5eaa49d9aa0b73f99b3efd9fbfe5cdc896638c9dce883fe102d750542e1c7f273b0ee13281e9e732c1b8598daffa269457dd76238dc9861ae3eb9c826fa91a4434efcd86dbece5a65cd075131346c67d2eb66382f0cb4fe60326ba2fe6123b1d412875f6fc1bbaf81b3fc0450320626b38aba65cb5af792a3364e1f57d1281496fafc33de62fc8a7cb4f19614ea05a71956f67167cad31e9ba362f6e6cc2fc7bd530d4442b628f450072e993f4e2717587926a48eeddd9c20f788f12b3c5563b4e4c1e3eb8f686990999747a326595bc4b6f2ca63f839e048d3be852e6e991e072a9aaa303810d94dd3658465af7349281d033189e80b862ef3c39ad8e0d1fdab1b649fe47374125261fa9dac3d18f6251cb3996b4b9f75895752d35d7cee388f56d6727aee23e1487a7bd95e81c6cfac03906aea09cb3051efe510fb99e4a6262faa8ee5f7a8c0a99c3e186a0d8ed68e"
            }
        """.trimIndent()

        assertTrue(WalletEnvelopeCrypto.isEncryptedJson(rustEncryptedJson))
        assertThrows(EncryptedWalletPassphraseRequiredException::class.java) {
            WalletEnvelopeCrypto.decodeWallet(rustEncryptedJson, passphrase = null)
        }
        assertThrows(WalletDecryptionFailedException::class.java) {
            WalletEnvelopeCrypto.decodeWallet(rustEncryptedJson, passphrase = "wrong-passphrase")
        }

        val wallet = WalletEnvelopeCrypto.decodeWallet(rustEncryptedJson, "scruple-test-passphrase-2026")
        assertEquals(
            "408b285c123836004f4b8842c89324c1f01382450c0d439af345ba7fc49acf705489c6fc77dbd4e3dc1dd8cc6bc9f043db8ada1e243c4a0eafb290d399480840",
            wallet.masterSeedHex,
        )
        assertEquals(1, wallet.keys.size)
        assertEquals(0L, wallet.keys[0].index)
        assertEquals("xsl1:$addrHash0Hex", wallet.keys[0].address)
        assertEquals(pk0Hex, wallet.keys[0].pubkeyHex)
        assertEquals(2L, wallet.nextReceiveIndex)
        assertEquals(1L, wallet.nextChangeIndex)
        assertEquals(2L, wallet.nextIndex)

        // Tampered AAD (`kdf_t_cost`) rejected
        val tamperedAad = rustEncryptedJson.replace("\"kdf_t_cost\": 2", "\"kdf_t_cost\": 1")
        assertThrows(WalletDecryptionFailedException::class.java) {
            WalletEnvelopeCrypto.decodeWallet(tamperedAad, "scruple-test-passphrase-2026")
        }
        // DoS huge m_cost rejected cleanly
        val dosCost = rustEncryptedJson.replace("\"kdf_m_cost\": 19456", "\"kdf_m_cost\": 999999999")
        assertThrows(WalletDecryptionFailedException::class.java) {
            WalletEnvelopeCrypto.decodeWallet(dosCost, "scruple-test-passphrase-2026")
        }

        // Re-encrypt in Kotlin and decrypt cleanly
        val reEncrypted = WalletEnvelopeCrypto.encodeEncrypted(wallet, "new-android-pass!")
        assertFalse(reEncrypted.contains(wallet.keys[0].secretKeyHex))
        val reDecrypted = WalletEnvelopeCrypto.decodeWallet(reEncrypted, "new-android-pass!")
        assertEquals(wallet, reDecrypted)
    }

    @Test
    fun section6_8_canonicalVarintAndTxAuthDecodeEdgeCases() {
        val validCases = listOf(
            0L to "00",
            1L to "01",
            127L to "7f",
            128L to "8001",
            100_000_000L to "80c2d72f",
            -1L to "ffffffffffffffffff01", // u64::MAX
        )
        for ((v, expectedHex) in validCases) {
            val enc = BinaryEncoder().apply { writeVarint(v) }.toByteArray()
            assertEquals(expectedHex, HexCodec.encode(enc))
            val dec = BinaryDecoder(enc)
            assertEquals(v, dec.readVarint())
            dec.ensureEof()
        }

        for (badHex in listOf("8000", "8100", "ff00", "808000", "80808080808080808000")) {
            assertThrows(CodecException.NonCanonicalVarint::class.java) {
                BinaryDecoder(HexCodec.decodeStrict(badHex)).readVarint()
            }
        }
        for (ovHex in listOf("80808080808080808002", "ffffffffffffffffff02", "8080808080808080808001")) {
            assertThrows(CodecException.VarintOverflow::class.java) {
                BinaryDecoder(HexCodec.decodeStrict(ovHex)).readVarint()
            }
        }

        // Trailing bytes rejected
        val cbBytes = NetworkParams.Mainnet.genesisBlock().transactions[0].toBytes()
        assertThrows(CodecException.TrailingBytes::class.java) {
            Transaction.fromBytes(cbBytes + byteArrayOf(0x00))
        }

        // Multisig TxAuth canonical roundtrip (2-of-3 = 607 B)
        val pks = listOf(ByteArray(83) { 0x10 }, ByteArray(83) { 0x20 }, ByteArray(83) { 0x30 })
        val ms = TxAuth.Multisig(
            threshold = 2,
            pubkeys = pks,
            sigs = listOf(IndexedSig(0, ByteArray(176) { 0xaa.toByte() }), IndexedSig(2, ByteArray(176) { 0xbb.toByte() })),
        )
        val enc = BinaryEncoder().apply { ProtocolCodec.encodeTxAuth(ms, this) }.toByteArray()
        assertEquals(607, enc.size)
        val dec = BinaryDecoder(enc)
        assertEquals(ms, ProtocolCodec.decodeTxAuth(dec))
        dec.ensureEof()

        // Multi-chunk BLAKE3 (> 1024 B): 15-of-15 multisig (1,262 bytes) verified directly against Rust `scruple`
        val fifteenPks = (1..15).map { idx -> ByteArray(83) { idx.toByte() } }
        val fifteenCfg = MultisigConfig.create(15, fifteenPks)
        assertEquals(
            "xsl2:c722e4c456b0b5da2496cedd302c24632ce9f4bf30d9ef5dd4747abf6d9be2b4",
            fifteenCfg.legacyAddress(),
        )
        // Official BLAKE3 empty-input vector:
        assertEquals(
            "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262",
            HexCodec.encode(Blake3.hash(ByteArray(0))),
        )
    }
}
