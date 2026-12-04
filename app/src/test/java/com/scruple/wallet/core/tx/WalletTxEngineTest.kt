package com.scruple.wallet.core.tx

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.MultisigConfig
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.PartialSig
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.TxBump
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.params.ScrupleConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic fast fake SQIsign backend for pure-Kotlin transaction, coin selection,
 * multisig, RBF, and rescan unit tests (independent of native .so timing).
 */
internal class FakeSqisignBackend : SqisignBackend {
    override fun isAvailable(): Boolean = true

    override fun keypairFromSeed32(seed32: ByteArray): Pair<ByteArray, ByteArray> {
        val pk = expand("fake-pk", seed32, ScrupleConstants.PK_LEN)
        val sk = expand("fake-sk", seed32, ScrupleConstants.SK_LEN)
        System.arraycopy(seed32, 0, sk, 0, 32)
        return pk to sk
    }

    override fun sign(secretKey: ByteArray, message: ByteArray): ByteArray {
        val seed = secretKey.copyOfRange(0, 32)
        val pk = expand("fake-pk", seed, ScrupleConstants.PK_LEN)
        return expand("fake-sig", pk + message, ScrupleConstants.SIG_LEN)
    }

    override fun verify(pubkey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (pubkey.size != ScrupleConstants.PK_LEN || signature.size != ScrupleConstants.SIG_LEN) return false
        val expected = expand("fake-sig", pubkey + message, ScrupleConstants.SIG_LEN)
        return signature.contentEquals(expected)
    }

    private fun expand(tag: String, input: ByteArray, len: Int): ByteArray {
        val out = ByteArray(len)
        var pos = 0
        var ctr = 0
        while (pos < len) {
            val block = Blake3.domainHash("$tag-$ctr", input)
            val take = minOf(32, len - pos)
            System.arraycopy(block, 0, out, pos, take)
            pos += take
            ctr++
        }
        return out
    }
}

class WalletTxEngineTest {

    private val backend = FakeSqisignBackend()

    private fun makeUtxo(addrHash: ByteArray, amount: Long, seed: Byte, coinbase: Boolean = false) = Utxo(
        txid = ByteArray(32) { seed },
        output = TxOutput.v1(addrHash, amount),
        isCoinbase = coinbase,
    )

    @Test
    fun feePresetsAndByteEstimatesMatchDesktop() {
        val emptyPresets = FeeEstimator.presetsFromMempool(emptyList())
        assertEquals(1L, emptyPresets.min)
        assertEquals(2L, emptyPresets.normal)
        assertEquals(5L, emptyPresets.priority)

        val congested = listOf(1.0, 2.0, 3.0, 5.0, 10.0, 12.0, 20.0).map { r ->
            MempoolTxFeeSample(fee = r.toLong() * 350L, bytes = 350, feePerByte = r)
        }
        val presets = FeeEstimator.presetsFromMempool(congested)
        assertEquals(1L, presets.min)
        assertEquals(5L, presets.normal)
        assertEquals(20L, presets.priority)
        assertEquals(7, presets.mempoolTxs)

        val (w0, _) = WalletManager.createNew(backend)
        val (w1, k2) = WalletManager.nextReceiveAddress(w0, backend)
        val a0 = w1.keys[0].addrHashBytes()
        val a2 = k2.addrHashBytes()
        val op1 = OutPoint(1, 0, 0)
        val op2 = OutPoint(2, 0, 0)
        val op3 = OutPoint(3, 0, 0)
        val u1 = makeUtxo(a0, 100_000_000L, 1)
        val u2 = makeUtxo(a0, 50_000_000L, 2)
        val u3 = makeUtxo(a2, 20_000_000L, 3)

        assertEquals(341, FeeEstimator.estimateV1TxBytes(listOf(op1 to u1)))
        assertEquals(344, FeeEstimator.estimateV1TxBytes(listOf(op1 to u1, op2 to u2)))
        assertEquals(604, FeeEstimator.estimateV1TxBytes(listOf(op1 to u1, op3 to u3)))
        assertEquals(607, FeeEstimator.estimateV1TxBytes(listOf(op1 to u1, op2 to u2, op3 to u3)))
    }

    @Test
    fun coinSelectionCoinControlSendMaxAndSubDustAbsorption() {
        var (wallet, _) = WalletManager.createNew(backend)
        val (w2, k2) = WalletManager.nextReceiveAddress(wallet, backend)
        wallet = w2
        val a0 = wallet.keys[0].addrHashBytes()
        val a2 = k2.addrHashBytes()
        val recipient = ByteArray(32) { 0xAB.toByte() }

        val op1 = OutPoint(1, 0, 0)
        val op2 = OutPoint(2, 0, 0)
        val op3 = OutPoint(3, 0, 0)
        val u1 = makeUtxo(a0, 100_000_000L, 1)
        val u2 = makeUtxo(a0, 50_000_000L, 2)
        val u3 = makeUtxo(a2, 20_000_000L, 3)

        // Freeze op1 -> auto-select skips op1 and spends op2
        wallet = wallet.withFrozen(op1, true)
        val spendable = listOf(op1 to u1, op2 to u2, op3 to u3)
        val (picked, prev) = CoinSelector.selectCoinsForFeeRate(
            wallet, spendable, 1, recipient, 40_000_000L, 1L
        )
        assertEquals(listOf(op2), picked.map { it.first })
        assertEquals(2, prev.outputCount)

        // Explicit coin control rejects frozen coin
        assertThrows(IllegalArgumentException::class.java) {
            CoinSelector.previewCoinControlTx(wallet, listOf(op1 to u1), 1, recipient, 10_000_000L, 1L)
        }

        // Unfreeze & build exact 2 gr/B tx
        wallet = wallet.withFrozen(op1, false)
        val (wAfter, tx, buildPrev) = CoinSelector.buildAndSignTxCoinControl(
            wallet, listOf(op1 to u1), 1, recipient, 40_000_000L, 2L, backend = backend
        )
        assertEquals(tx.toBytes().size, buildPrev.exactBytes)
        assertEquals(buildPrev.exactBytes * 2L, buildPrev.fee)
        assertEquals(100_000_000L, buildPrev.sendAmount + buildPrev.changeAmount + buildPrev.fee)
        assertTrue(Sighash.verifyTransactionAuth(tx, listOf(u1), backend))
        assertEquals(3L, wAfter.nextChangeIndex) // derived odd change index 1

        // Sub-dust change (< 5,000) absorbed into 1-output fee
        val smallOp = OutPoint(9, 0, 0)
        val smallU = makeUtxo(a0, 100_000L, 9)
        val (_, txAbsorb, prevAbsorb) = CoinSelector.buildAndSignTxCoinControl(
            wAfter, listOf(smallOp to smallU), 1, recipient, 95_000L, 1L, backend = backend
        )
        assertEquals(1, prevAbsorb.outputCount)
        assertEquals(0L, prevAbsorb.changeAmount)
        assertEquals(5_000L, prevAbsorb.fee)
        assertEquals(5_000L - prevAbsorb.exactBytes, prevAbsorb.changeAbsorbedAsFee)
        assertTrue(Sighash.verifyTransactionAuth(txAbsorb, listOf(smallU), backend))

        // Send Max at exact varint boundary (16,686 grains near 16,384)
        val boundaryOp = OutPoint(1, 0, 0)
        val boundaryU = makeUtxo(a0, 16_686L, 11)
        val (_, txBoundary, prevBoundary) = CoinSelector.buildAndSignTxCoinControl(
            wAfter, listOf(boundaryOp to boundaryU), 1, recipient, null, 1L, backend = backend
        )
        assertEquals(txBoundary.toBytes().size, prevBoundary.exactBytes)
        assertEquals(16_686L, prevBoundary.sendAmount + prevBoundary.fee)
        assertTrue(prevBoundary.fee >= prevBoundary.exactBytes)
    }

    @Test
    fun ownershipProvenFssRbfStrategy1AndStrategy2() {
        var (wallet, _) = WalletManager.createNew(backend)
        val a0 = wallet.keys[0].addrHashBytes()
        val merchant = ByteArray(32) { 0xDD.toByte() }
        val op1 = OutPoint(1, 0, 0)
        val op2 = OutPoint(2, 0, 0)
        val u1 = makeUtxo(a0, 100_000_000L, 1)
        val u2 = makeUtxo(a0, 50_000_000L, 2)

        // Original 2-output tx (merchant 40_000_000 + change) at 1 gr/B
        val (w1, oldTx, oldPrev) = CoinSelector.buildAndSignTxCoinControl(
            wallet, listOf(op1 to u1), 1, merchant, 40_000_000L, 1L, backend = backend
        )
        wallet = w1

        // Strategy 1: bump to 5 gr/B using ONLY op1 (shrinks change, preserves merchant output, 1 valid shrink proof!)
        val (_, bump1, prev1) = RbfBuilder.buildFeeBumpTx(
            wallet, oldTx, listOf(op1 to u1), newFeeRate = 5L, backend = backend
        )
        assertEquals(1, bump1.shrinkProofs.size)
        assertTrue(prev1.fee > oldPrev.fee)
        assertTrue(bump1.tx.outputs.any { it.addrHash.contentEquals(merchant) && it.amount == 40_000_000L })
        assertTrue(Sighash.verifyTransactionAuth(bump1.tx, listOf(u1), backend))
        val shrinkDigest = Sighash.computeRbfShrinkSighash(oldTx.txid(), bump1.tx.txid())
        assertTrue(Sighash.verifyTxAuthOverDigest(bump1.shrinkProofs[0].auth, shrinkDigest, backend))
        // Wire roundtrip of TxBump
        assertEquals(bump1, TxBump.fromBytes(bump1.toBytes()))

        // Strategy 2: original Send Max (1 output, zero change) -> bump adds op2 with 0 shrink proofs!
        val (w2, sendMaxTx, _) = CoinSelector.buildAndSignTxCoinControl(
            wallet, listOf(op1 to u1), 1, merchant, null, 1L, backend = backend
        )
        val (_, bump2, _) = RbfBuilder.buildFeeBumpTx(
            w2, sendMaxTx, listOf(op1 to u1, op2 to u2), newFeeRate = 5L, backend = backend
        )
        assertEquals(0, bump2.shrinkProofs.size)
        assertEquals(2, bump2.tx.inputs.size)
        assertTrue(bump2.tx.outputs.any { it == sendMaxTx.outputs[0] })
        assertTrue(Sighash.verifyTransactionAuth(bump2.tx, listOf(u1, u2), backend))
    }

    @Test
    fun multisig2Of3OfflineCosigningMergePoisonToleranceAndStrictJson() {
        val (w1, _) = WalletManager.createNew(backend)
        val (w2, _) = WalletManager.createNew(backend)
        val (w3, _) = WalletManager.createNew(backend)
        val desc = MultisigConfig.create(
            2,
            listOf(w1.keys[0].pubkeyBytes(), w2.keys[0].pubkeyBytes(), w3.keys[0].pubkeyBytes()),
        )
        val msHash = desc.addrHash()
        val msOp = OutPoint(5, 1, 0)
        val msUtxo = Utxo(ByteArray(32) { 0x22 }, TxOutput.v2(msHash, 60_000_000L), isCoinbase = false)
        val recipient = ByteArray(32) { 0xEE.toByte() }

        var partial = MultisigBuilder.propose(desc, listOf(msOp to msUtxo), 1, recipient, 25_000_000L, 100_000L)
        val json = MultisigBuilder.encodePartialTxJson(partial)
        // Verify JSON contains integer array representation for Hash32, not hex
        assertTrue(json.contains("\"txid\": [\n"))
        assertEquals(partial, MultisigBuilder.decodePartialTxJson(json))
        // Reject unknown fields (deny_unknown_fields parity)
        assertThrows(Exception::class.java) {
            MultisigBuilder.decodePartialTxJson(json.replace("\"signatures\": []", "\"signatures\": [], \"extra\": 1"))
        }

        // Inject poisoned signature before real cosigning
        partial = partial.copy(
            signatures = listOf(
                PartialSig(HexCodec.encode(msHash), w3.keys[0].pubkeyHex, "aa".repeat(176))
            )
        )
        assertEquals(0, MultisigBuilder.signatureProgress(partial, backend)[0].validSignatures)

        // Parallel offline signing by w1 and w2, then merge
        val (signed1, added1) = MultisigBuilder.signWithWallet(partial, w1, backend)
        val (signed2, added2) = MultisigBuilder.signWithWallet(partial, w2, backend)
        assertEquals(1, added1)
        assertEquals(1, added2)
        val (merged, mergedAdded) = MultisigBuilder.mergeSignatures(signed1, signed2, backend)
        assertEquals(1, mergedAdded)
        assertEquals(2, MultisigBuilder.signatureProgress(merged, backend)[0].validSignatures)

        val finalTx = MultisigBuilder.finalize(merged, backend)
        assertEquals(1, finalTx.auth.size)
        val msAuth = finalTx.auth[0] as TxAuth.Multisig
        assertEquals(2, msAuth.threshold)
        assertEquals(2, msAuth.sigs.size)
        assertTrue(msAuth.sigs[0].signerIndex < msAuth.sigs[1].signerIndex)
        assertTrue(Sighash.verifyTransactionAuth(finalTx, listOf(msUtxo), backend))
    }

    @Test
    fun gapLimitRescanWithSeenAddressesAndRotatingMiningPayout() {
        var (orig, phrase) = WalletManager.createNew(backend)
        // Derive receive indices 2, 4, 6, 8, 10 and change index 1
        repeat(5) { orig = WalletManager.nextReceiveAddress(orig, backend).first }
        orig = WalletManager.nextChangeAddress(orig, backend).first

        val recv0 = orig.keys.first { it.index == 0L }.addrHashBytes()
        val recv10 = orig.keys.first { it.index == 10L }.addrHashBytes()
        val chg1 = orig.keys.first { it.index == 1L }.addrHashBytes()

        val op10 = OutPoint(10, 0, 0)
        val opChg1 = OutPoint(11, 1, 0)
        val liveUtxos = mapOf(
            op10 to makeUtxo(recv10, 50_000_000L, 10),
            opChg1 to makeUtxo(chg1, 25_000_000L, 11),
        )
        // Suppose index 0 was already spent (only in `seen_addresses`, not live UTXOs!)
        val everSeen = setOf(HexCodec.encode(recv0), HexCodec.encode(recv10), HexCodec.encode(chg1))

        val recovered = WalletManager.fromMnemonic(phrase, gapLimit = 2, backend = backend)
        val (rescanned, summary) = WalletManager.rescanWithSeenQuery(
            wallet = recovered,
            gapLimit = 5,
            queryUtxos = { batch ->
                val set = batch.map { HexCodec.encode(it) }.toHashSet()
                liveUtxos.entries.filter { HexCodec.encode(it.value.output.addrHash) in set }.map { it.toPair() }
            },
            querySeen = { batch ->
                batch.filter { HexCodec.encode(it) in everSeen }
            },
            backend = backend,
        )
        assertEquals(2, summary.matchedUtxos)
        assertEquals(75_000_000L, summary.totalBalance)
        assertEquals(10L, summary.highestUsedIndex)
        assertEquals(12L, rescanned.nextReceiveIndex)
        assertEquals(3L, rescanned.nextChangeIndex)

        // Rotating mining payout address never burns unused address on repeated resolves, and rotates after block!
        var (minerW, _) = WalletManager.createNew(backend)
        val used = HashSet<String>()
        val (mw1, addrA, derivedA) = WalletManager.resolveUnusedMiningAddress(minerW, { HexCodec.encode(it) in used }, backend)
        val (_, addrB, derivedB) = WalletManager.resolveUnusedMiningAddress(mw1, { HexCodec.encode(it) in used }, backend)
        assertEquals(addrA.address, addrB.address)
        assertFalse(derivedA)
        assertFalse(derivedB)

        used.add(addrA.addrHashHex)
        val (mwAfter, nextAddr) = WalletManager.rotateMiningAddressAfterBlock(
            mw1, addrA.address, height = 1L, isUsed = { HexCodec.encode(it) in used }, backend = backend
        )
        assertNotEquals(addrA.address, nextAddr.address)
        assertEquals(2L, nextAddr.index)
        assertEquals("Mined block #1", mwAfter.getLabel(addrA.address))
        assertEquals("Mined block #1", mwAfter.getLabel("1:0:0"))

        // 5-part balance breakdown includes frozen + immature + pending
        val coinbaseOp = OutPoint(100, 0, 0)
        val utxoMap = mapOf(
            op10 to liveUtxos[op10]!!,
            opChg1 to liveUtxos[opChg1]!!,
            coinbaseOp to makeUtxo(recv0, ScrupleConstants.BLOCK_REWARD, 99, coinbase = true),
        )
        val bal = WalletManager.availableBalance(
            rescanned.withFrozen(opChg1, true),
            utxoMap,
            currentHeight = 100L,
            coinbaseMaturity = 24L,
        )
        assertEquals(50_000_000L, bal.spendable)
        assertEquals(25_000_000L, bal.frozen)
        assertEquals(100_000_000L, bal.immature)
        assertEquals(0L, bal.pendingOutgoing)
        assertEquals(3, bal.utxoCount)
    }
}
