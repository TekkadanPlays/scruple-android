package com.scruple.wallet.core.tx

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.codec.compareUnsignedBytes
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.KeyRecord
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.TxBuildPreview
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.model.WalletData
import com.scruple.wallet.core.params.ScrupleConstants
import java.util.Arrays
import java.util.TreeMap

data class CoinControlPlan(
    val inputs: List<OutPoint>,
    val spentUtxos: List<Utxo>,
    val uniqueSigners: TreeMap<ByteArray, KeyRecord>,
    val preview: TxBuildPreview,
)

/**
 * Exact byte-rate coin selection, manual coin control, Send Max, `--fit-max` consolidation,
 * multi-recipient batch building, and SQIsign transaction signing.
 * Matches `scruple/src/wallet.rs` bit-for-bit.
 */
object CoinSelector {

    private fun buildKeyMap(wallet: WalletData): Map<String, KeyRecord> =
        wallet.keys.associateBy { it.addrHashHex.lowercase() }

    /**
     * Plan an explicit coin-control transaction (or Send Max when [amount] == null) with exact
     * 4-iteration fixed-point varint byte-size convergence.
     */
    fun prepareCoinControlPlan(
        wallet: WalletData,
        selectedUtxos: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int,
        recipientHash: ByteArray,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
    ): CoinControlPlan {
        require(ScrupleConstants.isSupportedAddrVersion(recipientVersion)) {
            "unsupported recipient address version $recipientVersion"
        }
        require(recipientHash.size == ScrupleConstants.HASH_LEN) { "recipientHash must be 32 bytes" }

        val keyMap = buildKeyMap(wallet)
        val seenOps = HashSet<OutPoint>()
        val selected = ArrayList<Pair<OutPoint, Utxo>>()
        for ((op, u) in selectedUtxos) {
            if (!seenOps.add(op)) continue
            if (op in wallet.frozenOutpoints) {
                throw IllegalArgumentException(
                    "selected UTXO ${op.toKeyString()} is frozen; unfreeze it before spending"
                )
            }
            if (op in wallet.pendingSpent) {
                throw IllegalArgumentException(
                    "selected UTXO ${op.toKeyString()} is already locked in a pending outgoing transaction"
                )
            }
            if (u.output.addrVersion != ScrupleConstants.ADDR_VERSION_SQISIGN_L1) {
                throw IllegalArgumentException(
                    "selected UTXO ${op.toKeyString()} is not a v1 single-sig output (version ${u.output.addrVersion})"
                )
            }
            if (u.output.amount <= 0L) {
                throw IllegalArgumentException("selected UTXO ${op.toKeyString()} has zero value")
            }
            val addrHex = HexCodec.encode(u.output.addrHash)
            if (addrHex !in keyMap) {
                throw IllegalArgumentException("wallet does not own key for selected UTXO ${op.toKeyString()}")
            }
            selected.add(op to u)
        }

        require(selected.isNotEmpty()) { "no UTXOs selected for transaction" }
        require(selected.size <= ScrupleConstants.MAX_TX_IO) {
            "transaction requires ${selected.size} inputs, exceeding MAX_TX_IO (${ScrupleConstants.MAX_TX_IO})"
        }

        selected.sortBy { it.first }
        val inputs = selected.map { it.first }
        val spentUtxos = selected.map { it.second }

        var totalIn = 0L
        val uniqueSigners = TreeMap<ByteArray, KeyRecord> { a, b -> compareUnsignedBytes(a, b) }
        for (u in spentUtxos) {
            totalIn = checkedAdd(totalIn, u.output.amount, "input sum overflow")
            val rec = keyMap[HexCodec.encode(u.output.addrHash)]
                ?: throw IllegalStateException("missing key for selected UTXO")
            uniqueSigners[u.output.addrHash] = rec
        }

        val signerCount = uniqueSigners.size
        val effRate = feeRateGrainsPerByte.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
        val overrideFee = feeOverride ?: 0L

        val preview = if (amount == null) {
            // Send Max: single output, zero change, 4-iteration fixed-point size convergence.
            var sendEst = totalIn
            var best: Triple<Int, Long, Long>? = null
            repeat(4) {
                val bytes = FeeEstimator.exactV1TxBytesWithOutputs(
                    inputs,
                    listOf(TxOutput(recipientVersion, recipientHash, sendEst)),
                    signerCount,
                )
                if (bytes > ScrupleConstants.MAX_TX_SIZE) {
                    throw IllegalArgumentException(
                        "transaction size $bytes bytes exceeds MAX_TX_SIZE (${ScrupleConstants.MAX_TX_SIZE})"
                    )
                }
                val minFee = checkedMul(bytes.toLong(), effRate, "fee calculation overflow")
                val fee = maxOf(minFee, overrideFee)
                if (totalIn <= fee) {
                    throw IllegalArgumentException(
                        "insufficient selected funds for send-max fee: have $totalIn, fee $fee"
                    )
                }
                val candidateSend = totalIn - fee
                val actualBytes = FeeEstimator.exactV1TxBytesWithOutputs(
                    inputs,
                    listOf(TxOutput(recipientVersion, recipientHash, candidateSend)),
                    signerCount,
                )
                if (actualBytes <= bytes) {
                    best = Triple(actualBytes, fee, candidateSend)
                    if (actualBytes == bytes) return@repeat
                    sendEst = candidateSend
                } else {
                    return@repeat
                }
            }
            val (exactBytes, fee, sendAmount) = best
                ?: throw IllegalStateException("failed to converge on exact send-max transaction size")
            if (sendAmount < ScrupleConstants.DUST_FLOOR) {
                throw IllegalArgumentException(
                    "send-max amount $sendAmount after fee $fee is below dust floor ${ScrupleConstants.DUST_FLOOR}"
                )
            }
            TxBuildPreview(
                exactBytes = exactBytes,
                fee = fee,
                effectiveFeeRate = fee.toDouble() / exactBytes.toDouble(),
                sendAmount = sendAmount,
                changeAmount = 0L,
                changeAbsorbedAsFee = 0L,
                inputCount = inputs.size,
                outputCount = 1,
            )
        } else {
            if (amount < ScrupleConstants.DUST_FLOOR) {
                throw IllegalArgumentException(
                    "send amount $amount is below dust floor ${ScrupleConstants.DUST_FLOOR}"
                )
            }
            val outRecip = TxOutput(recipientVersion, recipientHash, amount)
            var bestTwo: Triple<Int, Long, Long>? = null
            if (totalIn > amount) {
                var changeEst = totalIn - amount
                for (iter in 0 until 4) {
                    val bytes2 = FeeEstimator.exactV1TxBytesWithOutputs(
                        inputs,
                        listOf(outRecip, TxOutput.v1(ByteArray(32), changeEst)),
                        signerCount,
                    )
                    if (bytes2 > ScrupleConstants.MAX_TX_SIZE) break
                    val minFee2 = checkedMul(bytes2.toLong(), effRate, "fee calculation overflow")
                    val fee2 = maxOf(minFee2, overrideFee)
                    val target2 = checkedAdd(amount, fee2, "amount + fee overflow")
                    if (totalIn < target2) break
                    val rem = totalIn - target2
                    if (rem < ScrupleConstants.DUST_FLOOR) break
                    val actualBytes2 = FeeEstimator.exactV1TxBytesWithOutputs(
                        inputs,
                        listOf(outRecip, TxOutput.v1(ByteArray(32), rem)),
                        signerCount,
                    )
                    if (actualBytes2 <= bytes2) {
                        bestTwo = Triple(actualBytes2, fee2, rem)
                        if (actualBytes2 == bytes2) break
                        changeEst = rem
                    } else {
                        break
                    }
                }
            }

            if (bestTwo != null) {
                val (exactBytes, fee, changeAmount) = bestTwo
                TxBuildPreview(
                    exactBytes = exactBytes,
                    fee = fee,
                    effectiveFeeRate = fee.toDouble() / exactBytes.toDouble(),
                    sendAmount = amount,
                    changeAmount = changeAmount,
                    changeAbsorbedAsFee = 0L,
                    inputCount = inputs.size,
                    outputCount = 2,
                )
            } else {
                val bytes1 = FeeEstimator.exactV1TxBytesWithOutputs(inputs, listOf(outRecip), signerCount)
                if (bytes1 > ScrupleConstants.MAX_TX_SIZE) {
                    throw IllegalArgumentException(
                        "transaction size $bytes1 bytes exceeds MAX_TX_SIZE (${ScrupleConstants.MAX_TX_SIZE})"
                    )
                }
                val minFee1 = checkedMul(bytes1.toLong(), effRate, "fee calculation overflow")
                val reqFee1 = maxOf(minFee1, overrideFee)
                val target1 = checkedAdd(amount, reqFee1, "amount + fee overflow")
                if (totalIn < target1) {
                    throw IllegalArgumentException(
                        "insufficient selected funds: have $totalIn, need $target1 (amount $amount + fee $reqFee1)"
                    )
                }
                val totalFee = totalIn - amount
                TxBuildPreview(
                    exactBytes = bytes1,
                    fee = totalFee,
                    effectiveFeeRate = totalFee.toDouble() / bytes1.toDouble(),
                    sendAmount = amount,
                    changeAmount = 0L,
                    changeAbsorbedAsFee = totalFee - reqFee1,
                    inputCount = inputs.size,
                    outputCount = 1,
                )
            }
        }

        return CoinControlPlan(
            inputs = inputs,
            spentUtxos = spentUtxos,
            uniqueSigners = uniqueSigners,
            preview = preview,
        )
    }

    fun previewCoinControlTx(
        wallet: WalletData,
        selectedUtxos: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int,
        recipientHash: ByteArray,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
    ): TxBuildPreview = prepareCoinControlPlan(
        wallet, selectedUtxos, recipientVersion, recipientHash, amount, feeRateGrainsPerByte, feeOverride
    ).preview

    /**
     * Automatically select economical non-pending, non-frozen owned v1 UTXOs using greedy
     * marginal-effective-value selection (capturing 260 B SQIsign signature deduplication).
     */
    fun selectCoinsForFeeRate(
        wallet: WalletData,
        spendable: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int,
        recipientHash: ByteArray,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
    ): Pair<List<Pair<OutPoint, Utxo>>, TxBuildPreview> {
        require(ScrupleConstants.isSupportedAddrVersion(recipientVersion)) {
            "unsupported recipient address version $recipientVersion"
        }
        if (amount != null && amount < ScrupleConstants.DUST_FLOOR) {
            throw IllegalArgumentException("send amount $amount is below dust floor ${ScrupleConstants.DUST_FLOOR}")
        }

        val ownedHashes = wallet.keys.map { it.addrHashHex.lowercase() }.toHashSet()
        var pendingLockedTotal = 0L
        var frozenLockedTotal = 0L
        val seenOps = HashSet<OutPoint>()
        val owned = ArrayList<Pair<OutPoint, Utxo>>()
        for ((op, u) in spendable) {
            if (!seenOps.add(op)) continue
            if (u.output.addrVersion != ScrupleConstants.ADDR_VERSION_SQISIGN_L1 || u.output.amount <= 0L) continue
            if (HexCodec.encode(u.output.addrHash) in ownedHashes) {
                when {
                    op in wallet.pendingSpent -> pendingLockedTotal += u.output.amount
                    op in wallet.frozenOutpoints -> frozenLockedTotal += u.output.amount
                    else -> owned.add(op to u)
                }
            }
        }
        if (owned.isEmpty()) {
            throw insufficientFundsError(0L, pendingLockedTotal, frozenLockedTotal, "no spendable mature UTXOs available")
        }

        val effRate = feeRateGrainsPerByte.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
        val newAddrCost = (ScrupleConstants.MIN_TX_AUTH_BYTES + 5).toLong() * effRate
        val sameAddrCost = 5L * effRate

        // Group by address and exclude uneconomical dust UTXOs / negative-effective-value groups.
        val byAddr = owned.groupBy { HexCodec.encode(it.second.output.addrHash) }
        val economical = ArrayList<Pair<OutPoint, Utxo>>()
        var uneconomicalCount = 0
        for ((_, grp) in byAddr) {
            val sortedGrp = grp.sortedWith(
                compareByDescending<Pair<OutPoint, Utxo>> { it.second.output.amount }.thenBy { it.first }
            )
            val positiveGrp = ArrayList<Pair<OutPoint, Utxo>>()
            var grpSum = 0L
            for (item in sortedGrp) {
                if (item.second.output.amount > sameAddrCost) {
                    grpSum += item.second.output.amount
                    positiveGrp.add(item)
                } else {
                    uneconomicalCount++
                }
            }
            val grpCost = ScrupleConstants.MIN_TX_AUTH_BYTES.toLong() * effRate +
                positiveGrp.size.toLong() * sameAddrCost
            if (positiveGrp.isNotEmpty() && grpSum > grpCost) {
                economical.addAll(positiveGrp)
            } else {
                uneconomicalCount += positiveGrp.size
            }
        }

        if (economical.isEmpty()) {
            throw IllegalArgumentException(
                "no economical UTXOs at $effRate gr/B ($uneconomicalCount dust UTXO(s) cost more in fee than their value)"
            )
        }

        if (amount == null) {
            economical.sortWith(
                compareByDescending<Pair<OutPoint, Utxo>> { it.second.output.amount }.thenBy { it.first }
            )
            val preview = previewCoinControlTx(
                wallet, economical, recipientVersion, recipientHash, null, feeRateGrainsPerByte, feeOverride
            )
            return economical to preview
        }

        val remaining = economical.toMutableList()
        val selectedAddrs = HashSet<String>()
        val picked = ArrayList<Pair<OutPoint, Utxo>>()
        var totalIn = 0L
        var lastErr: Exception? = null

        while (remaining.isNotEmpty()) {
            var bestIdx = 0
            for (i in 1 until remaining.size) {
                val (opA, uA) = remaining[bestIdx]
                val (opB, uB) = remaining[i]
                val costA = if (HexCodec.encode(uA.output.addrHash) in selectedAddrs) sameAddrCost else newAddrCost
                val costB = if (HexCodec.encode(uB.output.addrHash) in selectedAddrs) sameAddrCost else newAddrCost
                val effA = uA.output.amount - costA
                val effB = uB.output.amount - costB
                val cmp = when {
                    effB != effA -> effB.compareTo(effA)
                    uB.output.amount != uA.output.amount -> uB.output.amount.compareTo(uA.output.amount)
                    else -> opA.compareTo(opB) // prefer smaller OutPoint on tie
                }
                if (cmp > 0) bestIdx = i
            }

            val item = remaining.removeAt(bestIdx)
            selectedAddrs.add(HexCodec.encode(item.second.output.addrHash))
            totalIn = checkedAdd(totalIn, item.second.output.amount, "input sum overflow")
            picked.add(item)
            if (picked.size > ScrupleConstants.MAX_TX_IO) {
                throw IllegalArgumentException(
                    "transaction requires ${picked.size} inputs, exceeding MAX_TX_IO (${ScrupleConstants.MAX_TX_IO})"
                )
            }
            if (totalIn >= amount) {
                try {
                    val preview = previewCoinControlTx(
                        wallet, picked, recipientVersion, recipientHash, amount, feeRateGrainsPerByte, feeOverride
                    )
                    return picked to preview
                } catch (e: IllegalArgumentException) {
                    if (e.message?.contains("insufficient") == true) {
                        lastErr = e
                    } else {
                        throw e
                    }
                }
            }
        }

        if (pendingLockedTotal > 0L || frozenLockedTotal > 0L) {
            throw insufficientFundsError(totalIn, pendingLockedTotal, frozenLockedTotal, null)
        }
        throw lastErr ?: IllegalArgumentException(
            "insufficient mature funds: have $totalIn, need at least $amount plus fee"
        )
    }

    /**
     * Build and sign a canonically sorted transaction spending ONLY [selectedUtxos].
     * Returns `Triple(updatedWallet, signedTx, preview)`.
     */
    fun buildAndSignTxCoinControl(
        wallet: WalletData,
        selectedUtxos: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int,
        recipientHash: ByteArray,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
        isUsedAddr: (ByteArray) -> Boolean = { false },
        backend: SqisignBackend = NativeSqisignBackend,
    ): Triple<WalletData, Transaction, TxBuildPreview> {
        val plan = prepareCoinControlPlan(
            wallet, selectedUtxos, recipientVersion, recipientHash, amount, feeRateGrainsPerByte, feeOverride
        )
        var updatedWallet = wallet
        val outputs = ArrayList<TxOutput>(2)
        outputs.add(TxOutput(recipientVersion, recipientHash.copyOf(), plan.preview.sendAmount))
        if (plan.preview.changeAmount >= ScrupleConstants.DUST_FLOOR) {
            val (w2, chgRec) = WalletManager.nextUnusedChangeAddress(updatedWallet, isUsedAddr, backend)
            updatedWallet = w2
            outputs.add(TxOutput.v1(chgRec.addrHashBytes(), plan.preview.changeAmount))
        }
        outputs.sort()

        val unsigned = Transaction(
            coinbaseHeight = null,
            inputs = plan.inputs,
            outputs = outputs,
            auth = emptyList(),
        )
        val sighash = unsigned.sighash(plan.spentUtxos)
        val auth = ArrayList<TxAuth>(plan.uniqueSigners.size)
        for ((_, rec) in plan.uniqueSigners) {
            val pk = rec.pubkeyBytes()
            val sk = rec.secretKeyBytes()
            try {
                val sig = backend.sign(sk, sighash)
                auth.add(TxAuth.SingleSig(pk, sig))
            } finally {
                Arrays.fill(sk, 0)
            }
        }
        val signed = unsigned.copy(auth = auth)
        check(signed.toBytes().size == plan.preview.exactBytes) {
            "Serialized tx size ${signed.toBytes().size} != planned ${plan.preview.exactBytes}"
        }
        return Triple(updatedWallet, signed, plan.preview)
    }

    /** Convenience auto-select + build + sign wrapper. */
    fun buildAndSignAuto(
        wallet: WalletData,
        spendable: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int,
        recipientHash: ByteArray,
        amount: Long?,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
        isUsedAddr: (ByteArray) -> Boolean = { false },
        backend: SqisignBackend = NativeSqisignBackend,
    ): Triple<WalletData, Transaction, TxBuildPreview> {
        val (selected, _) = selectCoinsForFeeRate(
            wallet, spendable, recipientVersion, recipientHash, amount, feeRateGrainsPerByte, feeOverride
        )
        return buildAndSignTxCoinControl(
            wallet, selected, recipientVersion, recipientHash, amount, feeRateGrainsPerByte, feeOverride, isUsedAddr, backend
        )
    }

    /**
     * Select maximum subset of economical spendable v1 UTXOs fitting strictly inside `MAX_TX_SIZE`
     * and `MAX_TX_IO` for Send Max consolidation (`select_max_fitting_coins`).
     */
    fun selectMaxFittingCoins(
        wallet: WalletData,
        spendable: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int,
        recipientHash: ByteArray,
        feeRateGrainsPerByte: Long,
        feeOverride: Long? = null,
    ): Triple<List<Pair<OutPoint, Utxo>>, TxBuildPreview, Int> {
        require(ScrupleConstants.isSupportedAddrVersion(recipientVersion)) {
            "unsupported recipient address version $recipientVersion"
        }
        val ownedHashes = wallet.keys.map { it.addrHashHex.lowercase() }.toHashSet()
        val effRate = feeRateGrainsPerByte.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
        val sameAddrCost = 5L * effRate

        val seenOps = HashSet<OutPoint>()
        val byAddr = LinkedHashMap<String, MutableList<Pair<OutPoint, Utxo>>>()
        var totalEligible = 0
        for ((op, u) in spendable) {
            if (!seenOps.add(op)) continue
            if (u.output.addrVersion != ScrupleConstants.ADDR_VERSION_SQISIGN_L1 || u.output.amount <= 0L) continue
            val hHex = HexCodec.encode(u.output.addrHash)
            if (hHex in ownedHashes && op !in wallet.pendingSpent && op !in wallet.frozenOutpoints) {
                totalEligible++
                byAddr.getOrPut(hHex) { ArrayList() }.add(op to u)
            }
        }
        require(totalEligible > 0) { "no spendable mature UTXOs available" }

        val groups = ArrayList<Pair<Long, List<Pair<OutPoint, Utxo>>>>()
        for ((_, grp) in byAddr) {
            val sorted = grp.sortedWith(
                compareByDescending<Pair<OutPoint, Utxo>> { it.second.output.amount }.thenBy { it.first }
            )
            val pos = ArrayList<Pair<OutPoint, Utxo>>()
            var sum = 0L
            for (item in sorted) {
                if (item.second.output.amount > sameAddrCost) {
                    sum += item.second.output.amount
                    pos.add(item)
                }
            }
            val grpCost = ScrupleConstants.MIN_TX_AUTH_BYTES.toLong() * effRate + pos.size.toLong() * sameAddrCost
            if (pos.isNotEmpty() && sum > grpCost) {
                groups.add((sum - grpCost) to pos)
            }
        }
        require(groups.isNotEmpty()) { "no economical UTXOs available at $effRate gr/B" }
        groups.sortByDescending { it.first }

        val picked = ArrayList<Pair<OutPoint, Utxo>>()
        val uniqueAddrs = HashSet<String>()
        var estBytes = 55
        for ((_, grp) in groups) {
            for ((op, u) in grp) {
                if (picked.size >= ScrupleConstants.MAX_TX_IO) break
                val hHex = HexCodec.encode(u.output.addrHash)
                val isNew = hHex !in uniqueAddrs
                val delta = 8 + if (isNew) ScrupleConstants.MIN_TX_AUTH_BYTES else 0
                if (estBytes + delta > ScrupleConstants.MAX_TX_SIZE) {
                    if (isNew) break else continue
                }
                if (isNew) uniqueAddrs.add(hHex)
                estBytes += delta
                picked.add(op to u)
            }
        }

        while (picked.isNotEmpty()) {
            try {
                val preview = previewCoinControlTx(
                    wallet, picked, recipientVersion, recipientHash, null, feeRateGrainsPerByte, feeOverride
                )
                return Triple(picked, preview, (totalEligible - picked.size).coerceAtLeast(0))
            } catch (e: IllegalArgumentException) {
                if (e.message?.contains("MAX_TX_SIZE") == true) {
                    picked.removeAt(picked.lastIndex)
                } else {
                    throw e
                }
            }
        }
        throw IllegalArgumentException("unable to fit any UTXO within MAX_TX_SIZE")
    }

    private fun insufficientFundsError(
        have: Long,
        pendingLocked: Long,
        frozenLocked: Long,
        fallback: String?,
    ): IllegalArgumentException {
        val notes = ArrayList<String>(2)
        if (pendingLocked > 0L) notes.add("$pendingLocked grains locked in pending outgoing txs")
        if (frozenLocked > 0L) notes.add("$frozenLocked grains frozen")
        return if (notes.isNotEmpty()) {
            val prefix = if (fallback != null) "no spendable UTXOs available" else "insufficient spendable funds: have $have"
            IllegalArgumentException("$prefix (${notes.joinToString(", ")})")
        } else {
            IllegalArgumentException(fallback ?: "insufficient spendable mature funds")
        }
    }

    internal fun checkedAdd(a: Long, b: Long, msg: String): Long {
        if (Long.MAX_VALUE - a < b) throw IllegalArgumentException(msg)
        return a + b
    }

    internal fun checkedMul(a: Long, b: Long, msg: String): Long {
        if (a != 0L && Long.MAX_VALUE / a < b) throw IllegalArgumentException(msg)
        return a * b
    }
}
