package com.scruple.wallet.core.tx

import com.scruple.wallet.core.codec.BinaryEncoder
import com.scruple.wallet.core.codec.ProtocolCodec
import com.scruple.wallet.core.codec.compareUnsignedBytes
import com.scruple.wallet.core.crypto.Blake3
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.params.ScrupleConstants

/**
 * Canonical transaction IDs (`txid`, `wtxid`), reorg-safe `sighash`, FSS-RBF `rbf_shrink_sighash`,
 * and transaction auth verification matching `scruple/src/types.rs` and `scruple/src/chain.rs`.
 */
object Sighash {

    /** Non-malleable transaction ID (excludes `auth` section): `BLAKE3("scruple-txid-v1" || encode_body(tx))`. */
    fun computeTxId(tx: Transaction): ByteArray =
        Blake3.domainHash("scruple-txid-v1", ProtocolCodec.encodeTransactionBody(tx))

    /** Full witness transaction ID (includes `auth`): `BLAKE3("scruple-wtxid-v1" || encode(tx))`. */
    fun computeWtxId(tx: Transaction): ByteArray =
        Blake3.domainHash("scruple-wtxid-v1", ProtocolCodec.encodeTransaction(tx))

    /**
     * Reorg-safe signature digest binding `txid` and every spent UTXO's creating `txid` + encoded `Output`
     * in exact 1-to-1 canonical `inputs` order:
     * `BLAKE3("scruple-sighash-v1" || txid || Σ(utxo.txid || encode(utxo.output)))`.
     */
    fun computeSighash(tx: Transaction, spentUtxos: List<Utxo>): ByteArray {
        require(tx.inputs.size == spentUtxos.size) {
            "inputs size (${tx.inputs.size}) must match spentUtxos size (${spentUtxos.size})"
        }
        val enc = BinaryEncoder(64 + spentUtxos.size * 48)
        enc.writeBytes(computeTxId(tx))
        for (u in spentUtxos) {
            enc.writeBytes(u.txid)
            ProtocolCodec.encodeOutput(u.output, enc)
        }
        return Blake3.domainHash("scruple-sighash-v1", enc.toByteArray())
    }

    /**
     * Off-chain Ownership-Proven FSS-RBF output shrink proof digest:
     * `BLAKE3("scruple-rbf-shrink-v1" || old_txid[32] || new_txid[32])`.
     */
    fun computeRbfShrinkSighash(oldTxid: ByteArray, newTxid: ByteArray): ByteArray {
        require(oldTxid.size == ScrupleConstants.HASH_LEN && newTxid.size == ScrupleConstants.HASH_LEN) {
            "oldTxid and newTxid must each be 32 bytes"
        }
        return Blake3.domainHash("scruple-rbf-shrink-v1", oldTxid, newTxid)
    }

    /**
     * Verify canonical sorting, per-address auth deduplication, and SQIsign signatures for a normal transaction.
     */
    fun verifyTransactionAuth(
        tx: Transaction,
        spentUtxos: List<Utxo>,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Boolean {
        if (tx.isCoinbase || tx.inputs.isEmpty() || tx.outputs.isEmpty() || tx.auth.isEmpty()) return false
        if (tx.inputs.size != spentUtxos.size) return false
        if (tx.toBytes().size > ScrupleConstants.MAX_TX_SIZE) return false

        // Strictly ascending inputs.
        for (i in 1 until tx.inputs.size) {
            if (tx.inputs[i - 1] >= tx.inputs[i]) return false
        }
        // Non-decreasing outputs.
        for (i in 1 until tx.outputs.size) {
            if (tx.outputs[i - 1] > tx.outputs[i]) return false
        }

        // Collect sorted unique spent (addr_version, addr_hash) keys.
        val expectedKeys = spentUtxos
            .map { AddrKey(it.output.addrVersion, it.output.addrHash) }
            .distinct()
            .sorted()

        if (tx.auth.size != expectedKeys.size) return false

        val sighash = computeSighash(tx, spentUtxos)
        for (i in tx.auth.indices) {
            val auth = tx.auth[i]
            if (runCatching { auth.validateStructure() }.isFailure) return false
            val authKey = AddrKey(auth.addrVersion, auth.addrHash())
            if (authKey != expectedKeys[i]) return false
            if (!verifyTxAuthOverDigest(auth, sighash, backend)) return false
        }
        return true
    }

    fun verifyTxAuthOverDigest(
        auth: TxAuth,
        digest: ByteArray,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Boolean {
        if (runCatching { auth.validateStructure() }.isFailure) return false
        return when (auth) {
            is TxAuth.SingleSig -> backend.verify(auth.pubkey, digest, auth.sig)
            is TxAuth.Multisig -> auth.sigs.all { s ->
                backend.verify(auth.pubkeys[s.signerIndex], digest, s.sig)
            }
        }
    }
}

/**
 * Canonical comparable key `(addrVersion, addrHash)` with unsigned byte-wise hash ordering.
 */
data class AddrKey(
    val version: Int,
    val hash: ByteArray,
) : Comparable<AddrKey> {
    override fun compareTo(other: AddrKey): Int {
        val v = version.compareTo(other.version)
        if (v != 0) return v
        return compareUnsignedBytes(hash, other.hash)
    }

    override fun equals(other: Any?): Boolean =
        other is AddrKey && version == other.version && hash.contentEquals(other.hash)

    override fun hashCode(): Int = 31 * version + hash.contentHashCode()
}
