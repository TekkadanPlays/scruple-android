package com.scruple.wallet.core.tx

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.codec.compareUnsignedBytes
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.KeyRecord
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.RbfShrinkProof
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.TxBuildPreview
import com.scruple.wallet.core.model.TxBump
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.model.WalletData
import com.scruple.wallet.core.params.ScrupleConstants
import java.math.BigInteger
import java.util.Arrays
import java.util.TreeMap

/**
 * Ownership-Proven First-Seen-Safe RBF fee bump builder matching `scruple/src/wallet.rs::build_fee_bump_tx`.
 *
 * - Strategy 1 (works even with 1 UTXO): Shrinks or drops a wallet-owned change output, preserving
 *   all non-wallet outputs bit-for-bit, and attaches an `RbfShrinkProof` signed over `scruple-rbf-shrink-v1`.
 * - Strategy 2 (pure FSS-RBF fallback): Preserves ALL outputs identically and attaches extra confirmed
 *   non-pending non-frozen UTXO(s) with 0 shrink proofs.
 */
object RbfBuilder {

    fun buildFeeBumpTx(
        wallet: WalletData,
        oldTx: Transaction,
        spendable: List<Pair<OutPoint, Utxo>>,
        newFeeRate: Long,
        isUsedAddr: (ByteArray) -> Boolean = { false },
        backend: SqisignBackend = NativeSqisignBackend,
    ): Triple<WalletData, TxBump, TxBuildPreview> {
        require(!oldTx.isCoinbase && oldTx.inputs.isNotEmpty() && oldTx.outputs.isNotEmpty()) {
            "cannot fee-bump invalid or coinbase tx"
        }

        val keyMap = wallet.keys.associateBy { it.addrHashHex.lowercase() }
        val utxoByOp = spendable.toMap()

        val oldSpent = ArrayList<Pair<OutPoint, Utxo>>(oldTx.inputs.size)
        var oldInSum = 0L
        val oldSigners = TreeMap<ByteArray, KeyRecord> { a, b -> compareUnsignedBytes(a, b) }
        for (op in oldTx.inputs) {
            val u = utxoByOp[op] ?: throw IllegalArgumentException(
                "original input ${op.toKeyString()} is no longer unspent (tx may already be confirmed)"
            )
            require(u.output.addrVersion == ScrupleConstants.ADDR_VERSION_SQISIGN_L1) {
                "fee bump helper currently supports v1 single-sig wallet inputs"
            }
            val rec = keyMap[HexCodec.encode(u.output.addrHash)]
                ?: throw IllegalArgumentException("wallet does not own original input key")
            oldSigners[u.output.addrHash] = rec
            oldInSum = CoinSelector.checkedAdd(oldInSum, u.output.amount, "input sum overflow")
            oldSpent.add(op to u)
        }

        var oldOutSum = 0L
        for (o in oldTx.outputs) {
            oldOutSum = CoinSelector.checkedAdd(oldOutSum, o.amount, "output sum overflow")
        }
        require(oldInSum >= oldOutSum) { "original tx input sum < output sum" }
        val oldFee = oldInSum - oldOutSum
        val oldSize = oldTx.toBytes().size.coerceAtLeast(1)
        val oldTxid = oldTx.txid()

        fun requiredFeeForSize(newSize: Int): Long {
            val rate = newFeeRate.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
            val byRate = CoinSelector.checkedMul(newSize.toLong(), rate, "fee overflow")
            val minStep = newSize.toLong() * ScrupleConstants.MIN_RELAY_FEE_PER_BYTE
            val byAbs = FeeEstimator.saturatingAddU64(oldFee, minStep)
            val num = BigInteger.valueOf(oldFee).multiply(BigInteger.valueOf(newSize.toLong()))
                .add(
                    BigInteger.valueOf(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
                        .multiply(BigInteger.valueOf(newSize.toLong()))
                        .multiply(BigInteger.valueOf(oldSize.toLong()))
                )
            val oldSizeBi = BigInteger.valueOf(oldSize.toLong())
            val byOldRate = num.add(oldSizeBi.subtract(BigInteger.ONE)).divide(oldSizeBi).longValueExact()
            return maxOf(byRate, byAbs, byOldRate)
        }

        // Identify largest wallet-owned change output (preferring odd change index).
        val ownedChangeIdx = oldTx.outputs.withIndex()
            .filter { (_, o) ->
                o.addrVersion == ScrupleConstants.ADDR_VERSION_SQISIGN_L1 &&
                    HexCodec.encode(o.addrHash) in keyMap
            }
            .maxWithOrNull(
                compareBy<IndexedValue<TxOutput>> {
                    keyMap[HexCodec.encode(it.value.addrHash)]?.isChange == true
                }.thenBy { it.value.amount }
            )?.index

        // Strategy 1: shrink or drop wallet-owned change output with an owner shrink proof.
        if (ownedChangeIdx != null) {
            val chgOut = oldTx.outputs[ownedChangeIdx]
            val chgKey = keyMap[HexCodec.encode(chgOut.addrHash)]!!
            val otherOutputs = oldTx.outputs.filterIndexed { i, _ -> i != ownedChangeIdx }
            val otherSum = oldOutSum - chgOut.amount
            val inputs = oldTx.inputs
            val spentUtxos = oldSpent.map { it.second }
            val signerCount = oldSigners.size

            data class Candidate(
                val outputs: List<TxOutput>,
                val exactBytes: Int,
                val fee: Long,
                val changeAmount: Long,
                val absorbed: Long,
            )

            var candidate: Candidate? = null
            run {
                val testOuts = otherOutputs + chgOut
                val bytesKeep = FeeEstimator.exactV1TxBytesWithOutputs(inputs, testOuts, signerCount)
                val reqFeeKeep = requiredFeeForSize(bytesKeep)
                if (bytesKeep <= ScrupleConstants.MAX_TX_SIZE && oldInSum >= otherSum + reqFeeKeep) {
                    val newChg = oldInSum - otherSum - reqFeeKeep
                    if (newChg >= ScrupleConstants.DUST_FLOOR && newChg < chgOut.amount) {
                        val outs = (otherOutputs + TxOutput.v1(chgOut.addrHash, newChg)).sorted()
                        val exactB = FeeEstimator.exactV1TxBytesWithOutputs(inputs, outs, signerCount)
                        val finalFee = oldInSum - otherSum - newChg
                        if (exactB <= ScrupleConstants.MAX_TX_SIZE && finalFee >= requiredFeeForSize(exactB)) {
                            candidate = Candidate(outs, exactB, finalFee, newChg, 0L)
                        }
                    }
                }
            }
            if (candidate == null && otherOutputs.isNotEmpty()) {
                val outs = otherOutputs.sorted()
                val bytesDrop = FeeEstimator.exactV1TxBytesWithOutputs(inputs, outs, signerCount)
                val reqFeeDrop = requiredFeeForSize(bytesDrop)
                if (bytesDrop <= ScrupleConstants.MAX_TX_SIZE && oldInSum >= otherSum + reqFeeDrop) {
                    val finalFee = oldInSum - otherSum
                    candidate = Candidate(outs, bytesDrop, finalFee, 0L, finalFee - reqFeeDrop)
                }
            }

            candidate?.let { cand ->
                val unsigned = Transaction(
                    coinbaseHeight = null,
                    inputs = inputs,
                    outputs = cand.outputs,
                    auth = emptyList(),
                )
                val newTxid = unsigned.txid()
                val sighash = unsigned.sighash(spentUtxos)
                val auth = signMap(oldSigners, sighash, backend)
                val newTx = unsigned.copy(auth = auth)

                val shrinkDigest = Sighash.computeRbfShrinkSighash(oldTxid, newTxid)
                val chgPk = chgKey.pubkeyBytes()
                val chgSk = chgKey.secretKeyBytes()
                val shrinkProof = try {
                    RbfShrinkProof(
                        oldTxid = oldTxid,
                        auth = TxAuth.SingleSig(chgPk, backend.sign(chgSk, shrinkDigest)),
                    )
                } finally {
                    Arrays.fill(chgSk, 0)
                }

                val preview = TxBuildPreview(
                    exactBytes = cand.exactBytes,
                    fee = cand.fee,
                    effectiveFeeRate = cand.fee.toDouble() / cand.exactBytes.coerceAtLeast(1).toDouble(),
                    sendAmount = otherSum,
                    changeAmount = cand.changeAmount,
                    changeAbsorbedAsFee = cand.absorbed,
                    inputCount = newTx.inputs.size,
                    outputCount = newTx.outputs.size,
                )
                return Triple(wallet, TxBump(tx = newTx, shrinkProofs = listOf(shrinkProof)), preview)
            }
        }

        // Strategy 2 (Pure FSS-RBF): preserve ALL outputs of oldTx and attach extra confirmed UTXOs.
        val oldInputSet = oldTx.inputs.toHashSet()
        val extraCandidates = spendable
            .filter { (op, u) ->
                op !in oldInputSet &&
                    op !in wallet.pendingSpent &&
                    op !in wallet.frozenOutpoints &&
                    u.output.addrVersion == ScrupleConstants.ADDR_VERSION_SQISIGN_L1 &&
                    u.output.amount > 0L &&
                    HexCodec.encode(u.output.addrHash) in keyMap
            }
            .sortedWith(compareByDescending<Pair<OutPoint, Utxo>> { it.second.output.amount }.thenBy { it.first })

        val combinedSpent = oldSpent.toMutableList()
        var combinedIn = oldInSum
        val combinedSigners = TreeMap<ByteArray, KeyRecord> { a, b -> compareUnsignedBytes(a, b) }
        combinedSigners.putAll(oldSigners)

        for (extra in extraCandidates) {
            val rec = keyMap[HexCodec.encode(extra.second.output.addrHash)]!!
            combinedSigners[extra.second.output.addrHash] = rec
            combinedIn = CoinSelector.checkedAdd(combinedIn, extra.second.output.amount, "input sum overflow")
            combinedSpent.add(extra)
            if (combinedSpent.size > ScrupleConstants.MAX_TX_IO) {
                throw IllegalArgumentException("fee bump exceeds MAX_TX_IO (${ScrupleConstants.MAX_TX_IO})")
            }

            val sorted = combinedSpent.sortedBy { it.first }
            val inputs = sorted.map { it.first }
            val spentUtxos = sorted.map { it.second }
            val signerCount = combinedSigners.size

            if (oldTx.outputs.size < ScrupleConstants.MAX_STANDARD_TX_OUTPUTS) {
                val outsWithChg = oldTx.outputs + TxOutput.v1(ByteArray(32), combinedIn - oldOutSum)
                val b2 = FeeEstimator.exactV1TxBytesWithOutputs(inputs, outsWithChg, signerCount)
                if (b2 <= ScrupleConstants.MAX_TX_SIZE) {
                    val reqFee = requiredFeeForSize(b2)
                    if (combinedIn >= oldOutSum + reqFee) {
                        val chg = combinedIn - oldOutSum - reqFee
                        if (chg >= ScrupleConstants.DUST_FLOOR) {
                            val (updatedWallet, chgRec) =
                                WalletManager.nextUnusedChangeAddress(wallet, isUsedAddr, backend)
                            val outs = (oldTx.outputs + TxOutput.v1(chgRec.addrHashBytes(), chg)).sorted()
                            val exactB = FeeEstimator.exactV1TxBytesWithOutputs(inputs, outs, signerCount)
                            val unsigned = Transaction(null, inputs, outs, emptyList())
                            val sighash = unsigned.sighash(spentUtxos)
                            val newTx = unsigned.copy(auth = signMap(combinedSigners, sighash, backend))
                            val preview = TxBuildPreview(
                                exactBytes = exactB,
                                fee = reqFee,
                                effectiveFeeRate = reqFee.toDouble() / exactB.coerceAtLeast(1).toDouble(),
                                sendAmount = oldOutSum,
                                changeAmount = chg,
                                changeAbsorbedAsFee = 0L,
                                inputCount = newTx.inputs.size,
                                outputCount = newTx.outputs.size,
                            )
                            return Triple(updatedWallet, TxBump(tx = newTx, shrinkProofs = emptyList()), preview)
                        }
                    }
                }
            }

            val b1 = FeeEstimator.exactV1TxBytesWithOutputs(inputs, oldTx.outputs, signerCount)
            if (b1 <= ScrupleConstants.MAX_TX_SIZE) {
                val reqFee = requiredFeeForSize(b1)
                if (combinedIn >= oldOutSum + reqFee) {
                    val finalFee = combinedIn - oldOutSum
                    val outs = oldTx.outputs.sorted()
                    val unsigned = Transaction(null, inputs, outs, emptyList())
                    val sighash = unsigned.sighash(spentUtxos)
                    val newTx = unsigned.copy(auth = signMap(combinedSigners, sighash, backend))
                    val preview = TxBuildPreview(
                        exactBytes = b1,
                        fee = finalFee,
                        effectiveFeeRate = finalFee.toDouble() / b1.coerceAtLeast(1).toDouble(),
                        sendAmount = oldOutSum,
                        changeAmount = 0L,
                        changeAbsorbedAsFee = finalFee - reqFee,
                        inputCount = newTx.inputs.size,
                        outputCount = newTx.outputs.size,
                    )
                    return Triple(wallet, TxBump(tx = newTx, shrinkProofs = emptyList()), preview)
                }
            }
        }

        throw IllegalArgumentException(
            "insufficient change or extra confirmed UTXOs to fund fee bump without altering payment outputs"
        )
    }

    private fun signMap(
        signers: TreeMap<ByteArray, KeyRecord>,
        sighash: ByteArray,
        backend: SqisignBackend,
    ): List<TxAuth> {
        val auth = ArrayList<TxAuth>(signers.size)
        for ((_, rec) in signers) {
            val pk = rec.pubkeyBytes()
            val sk = rec.secretKeyBytes()
            try {
                auth.add(TxAuth.SingleSig(pk, backend.sign(sk, sighash)))
            } finally {
                Arrays.fill(sk, 0)
            }
        }
        return auth
    }
}
