package com.scruple.wallet.core.tx

import com.scruple.wallet.core.codec.BinaryEncoder
import com.scruple.wallet.core.codec.ProtocolCodec
import com.scruple.wallet.core.codec.compareUnsignedBytes
import com.scruple.wallet.core.model.FeeEstimate
import com.scruple.wallet.core.model.FeeRatePresets
import com.scruple.wallet.core.model.FeeTier
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.params.ScrupleConstants
import java.util.TreeSet
import kotlin.math.ceil

data class MempoolTxFeeSample(
    val fee: Long,
    val bytes: Int,
    val feePerByte: Double = if (bytes > 0) fee.toDouble() / bytes.toDouble() else 0.0,
)

/**
 * Live mempool fee-rate preset estimator and exact v1 transaction byte-size calculator
 * matching `gui/src/fees.rs` and `src/wallet.rs::estimate_v1_tx_bytes`.
 */
object FeeEstimator {

    /**
     * Compute `Min`, `Normal` (p50 median), and `Priority` (p90, at least `normal + 1`)
     * fee rates in grains/byte from live mempool entries.
     */
    fun presetsFromMempool(entries: List<MempoolTxFeeSample>, totalCount: Int = entries.size): FeeRatePresets {
        val min = ScrupleConstants.MIN_RELAY_FEE_PER_BYTE.coerceAtLeast(1L)
        if (entries.isEmpty()) {
            return FeeRatePresets(
                min = min,
                normal = maxOf(min * 2L, 2L),
                priority = maxOf(min * 5L, 5L),
                mempoolTxs = 0,
            )
        }
        val rates = entries.map { t ->
            if (t.feePerByte.isFinite() && t.feePerByte > 0.0) {
                t.feePerByte
            } else {
                t.fee.toDouble() / t.bytes.coerceAtLeast(1).toDouble()
            }
        }.sorted()

        val p50 = percentile(rates, 0.50)
        val p90 = percentile(rates, 0.90)

        val normal = ceil(p50).toLong().coerceAtLeast(min)
        val priority = maxOf(ceil(p90).toLong(), normal + 1L, min)

        return FeeRatePresets(
            min = min,
            normal = normal,
            priority = priority,
            mempoolTxs = maxOf(totalCount, entries.size),
        )
    }

    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return ScrupleConstants.MIN_RELAY_FEE_PER_BYTE.toDouble()
        val idx = ceil((sorted.size - 1).toDouble() * p.coerceIn(0.0, 1.0)).toInt()
        return sorted[idx.coerceAtMost(sorted.size - 1)]
    }

    /** Exact canonical serialized byte length of a v1 transaction with the given inputs, outputs, and unique signer count. */
    fun exactV1TxBytesWithOutputs(
        sortedInputs: List<OutPoint>,
        outputs: List<TxOutput>,
        uniqueSignerCount: Int,
    ): Int {
        val enc = BinaryEncoder(256)
        enc.writeU8(0) // normal tx flag
        enc.writeVarint(sortedInputs.size)
        for (inp in sortedInputs) {
            ProtocolCodec.encodeOutPoint(inp, enc)
        }
        enc.writeVarint(outputs.size)
        for (out in outputs) {
            ProtocolCodec.encodeOutput(out, enc)
        }
        enc.writeVarint(uniqueSignerCount)
        return enc.size() + uniqueSignerCount * ScrupleConstants.MIN_TX_AUTH_BYTES
    }

    /**
     * Estimate canonical byte length of a v1 single-sig spend transaction consuming [selected] UTXOs,
     * accounting for deduplicated unique signing addresses (matches `src/wallet.rs::estimate_v1_tx_bytes`).
     */
    fun estimateV1TxBytes(
        selected: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int = ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
        hasChange: Boolean = true,
    ): Int {
        val seenOps = HashSet<OutPoint>()
        val inputs = ArrayList<OutPoint>()
        val uniqueSigners = TreeSet<ByteArray> { a, b -> compareUnsignedBytes(a, b) }
        var totalIn = 0L

        for ((op, u) in selected) {
            if (!seenOps.add(op)) continue
            inputs.add(op)
            uniqueSigners.add(u.output.addrHash)
            totalIn = saturatingAddU64(totalIn, u.output.amount)
        }
        inputs.sort()

        val estAmt = maxOf(totalIn, ScrupleConstants.DUST_FLOOR)
        val outputs = ArrayList<TxOutput>(2)
        outputs.add(TxOutput(recipientVersion, ByteArray(32), estAmt))
        if (hasChange) {
            outputs.add(TxOutput.v1(ByteArray(32), estAmt))
        }
        return exactV1TxBytesWithOutputs(inputs, outputs, uniqueSigners.size)
    }

    fun estimateForTier(
        selected: List<Pair<OutPoint, Utxo>>,
        recipientVersion: Int = ScrupleConstants.ADDR_VERSION_SQISIGN_L1,
        hasChange: Boolean = true,
        tier: FeeTier,
        presets: FeeRatePresets = FeeRatePresets(),
        customRateGrainsPerByte: Long = presets.normal,
    ): FeeEstimate {
        val rate = when (tier) {
            FeeTier.MIN -> presets.min
            FeeTier.NORMAL -> presets.normal
            FeeTier.PRIORITY -> presets.priority
            FeeTier.CUSTOM -> customRateGrainsPerByte
        }.coerceAtLeast(ScrupleConstants.MIN_RELAY_FEE_PER_BYTE)
        val bytes = estimateV1TxBytes(selected, recipientVersion, hasChange)
        return FeeEstimate(
            tier = tier,
            rateGrainsPerByte = rate,
            estimatedBytes = bytes,
            estimatedFeeGrains = bytes.toLong() * rate,
        )
    }

    internal fun saturatingAddU64(a: Long, b: Long): Long {
        val r = a + b
        return if (r < a) Long.MAX_VALUE else r
    }
}
