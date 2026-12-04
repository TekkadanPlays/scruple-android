package com.scruple.wallet.core.codec

import com.scruple.wallet.core.model.Block
import com.scruple.wallet.core.model.BlockHeader
import com.scruple.wallet.core.model.DoubleSpendProof
import com.scruple.wallet.core.model.IndexedSig
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.RbfShrinkProof
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxAuth
import com.scruple.wallet.core.model.TxBump
import com.scruple.wallet.core.model.TxOutput
import com.scruple.wallet.core.params.ScrupleConstants

/**
 * Canonical binary wire serializer/deserializer for every Scruple consensus and P2P/RPC object.
 * Matches `scruple/src/types.rs` bit-for-bit, rejecting all non-canonical encodings and trailing bytes.
 */
object ProtocolCodec {

    fun encodeOutPoint(op: OutPoint, enc: BinaryEncoder) {
        enc.writeVarint(op.height)
        enc.writeVarint(op.txIndex.toLong() and 0xFFFF_FFFFL)
        enc.writeVarint(op.outIndex.toLong() and 0xFFFF_FFFFL)
    }

    fun decodeOutPoint(dec: BinaryDecoder): OutPoint {
        val height = dec.readVarint()
        val txIndex = dec.readVarintBounded(0xFFFF_FFFFL).toInt()
        val outIndex = dec.readVarintBounded(0xFFFF_FFFFL).toInt()
        return OutPoint(height = height, txIndex = txIndex, outIndex = outIndex)
    }

    fun encodeOutput(output: TxOutput, enc: BinaryEncoder) {
        enc.writeU8(output.addrVersion)
        enc.writeBytes(output.addrHash)
        enc.writeVarint(output.amount)
    }

    fun decodeOutput(dec: BinaryDecoder): TxOutput {
        val addrVersion = dec.readU8()
        val addrHash = dec.readExact(ScrupleConstants.HASH_LEN)
        val amount = dec.readVarint()
        return TxOutput(addrVersion = addrVersion, addrHash = addrHash, amount = amount)
    }

    fun encodeTxAuth(auth: TxAuth, enc: BinaryEncoder) {
        when (auth) {
            is TxAuth.SingleSig -> {
                enc.writeU8(ScrupleConstants.ADDR_VERSION_SQISIGN_L1)
                enc.writeBytes(auth.pubkey)
                enc.writeBytes(auth.sig)
            }
            is TxAuth.Multisig -> {
                enc.writeU8(ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1)
                enc.writeU8(auth.threshold)
                enc.writeU8(auth.pubkeys.size)
                for (pk in auth.pubkeys) {
                    enc.writeBytes(pk)
                }
                enc.writeU8(auth.sigs.size)
                for (s in auth.sigs) {
                    enc.writeU8(s.signerIndex)
                    enc.writeBytes(s.sig)
                }
            }
        }
    }

    fun decodeTxAuth(dec: BinaryDecoder): TxAuth {
        val tag = dec.readU8()
        return when (tag) {
            ScrupleConstants.ADDR_VERSION_SQISIGN_L1 -> {
                val pk = dec.readExact(ScrupleConstants.PK_LEN)
                val sig = dec.readExact(ScrupleConstants.SIG_LEN)
                TxAuth.SingleSig(pubkey = pk, sig = sig)
            }
            ScrupleConstants.ADDR_VERSION_MULTISIG_SQISIGN_L1 -> {
                val threshold = dec.readU8()
                val n = dec.readU8()
                if (threshold == 0) {
                    throw CodecException.OutOfBounds("multisig threshold cannot be 0")
                }
                if (n == 0 || n > ScrupleConstants.MAX_MULTISIG_KEYS) {
                    throw CodecException.OutOfBounds(
                        "multisig key count $n out of range 1..=${ScrupleConstants.MAX_MULTISIG_KEYS}"
                    )
                }
                if (threshold > n) {
                    throw CodecException.OutOfBounds("multisig threshold $threshold exceeds key count $n")
                }
                val minNeeded = n * ScrupleConstants.PK_LEN + 1 + threshold * (1 + ScrupleConstants.SIG_LEN)
                if (dec.remaining() < minNeeded) {
                    throw CodecException.UnexpectedEof()
                }
                val pubkeys = ArrayList<ByteArray>(n)
                for (i in 0 until n) {
                    val pk = dec.readExact(ScrupleConstants.PK_LEN)
                    if (i > 0 && compareUnsignedBytes(pubkeys[i - 1], pk) >= 0) {
                        throw CodecException.OutOfBounds("multisig pubkeys must be strictly sorted ascending")
                    }
                    pubkeys.add(pk)
                }
                val m = dec.readU8()
                if (m != threshold) {
                    throw CodecException.OutOfBounds("multisig signature count $m != threshold $threshold")
                }
                if (dec.remaining() < m * (1 + ScrupleConstants.SIG_LEN)) {
                    throw CodecException.UnexpectedEof()
                }
                val sigs = ArrayList<IndexedSig>(m)
                for (i in 0 until m) {
                    val signerIdx = dec.readU8()
                    if (signerIdx >= n) {
                        throw CodecException.OutOfBounds("multisig signer index $signerIdx >= key count $n")
                    }
                    if (i > 0 && sigs[i - 1].signerIndex >= signerIdx) {
                        throw CodecException.OutOfBounds("multisig signer indices must be strictly sorted ascending")
                    }
                    val sig = dec.readExact(ScrupleConstants.SIG_LEN)
                    sigs.add(IndexedSig(signerIndex = signerIdx, sig = sig))
                }
                TxAuth.Multisig(threshold = threshold, pubkeys = pubkeys, sigs = sigs)
            }
            else -> throw CodecException.OutOfBounds("unsupported TxAuth tag $tag")
        }
    }

    fun encodeTransactionBody(tx: Transaction, enc: BinaryEncoder) {
        if (tx.coinbaseHeight != null) {
            enc.writeU8(1)
            enc.writeVarint(tx.coinbaseHeight)
        } else {
            enc.writeU8(0)
            enc.writeVarint(tx.inputs.size)
            for (inp in tx.inputs) {
                encodeOutPoint(inp, enc)
            }
        }
        enc.writeVarint(tx.outputs.size)
        for (out in tx.outputs) {
            encodeOutput(out, enc)
        }
    }

    fun encodeTransactionBody(tx: Transaction): ByteArray {
        val enc = BinaryEncoder(128)
        encodeTransactionBody(tx, enc)
        return enc.toByteArray()
    }

    fun encodeTransaction(tx: Transaction, enc: BinaryEncoder) {
        encodeTransactionBody(tx, enc)
        if (!tx.isCoinbase) {
            enc.writeVarint(tx.auth.size)
            for (a in tx.auth) {
                encodeTxAuth(a, enc)
            }
        }
    }

    fun encodeTransaction(tx: Transaction): ByteArray {
        val enc = BinaryEncoder(384)
        encodeTransaction(tx, enc)
        return enc.toByteArray()
    }

    fun decodeTransaction(dec: BinaryDecoder): Transaction {
        val flag = dec.readU8()
        val coinbaseHeight: Long?
        val inputs: List<OutPoint>
        when (flag) {
            1 -> {
                coinbaseHeight = dec.readVarint()
                inputs = emptyList()
            }
            0 -> {
                coinbaseHeight = null
                val inLen = dec.readVarintInt(ScrupleConstants.MAX_TX_IO)
                val list = ArrayList<OutPoint>(minOf(inLen, dec.remaining() / 3))
                for (i in 0 until inLen) {
                    list.add(decodeOutPoint(dec))
                }
                inputs = list
            }
            else -> throw CodecException.OutOfBounds("invalid tx type flag $flag")
        }

        val outLen = dec.readVarintInt(ScrupleConstants.MAX_TX_IO)
        val outputs = ArrayList<TxOutput>(minOf(outLen, dec.remaining() / 34))
        for (i in 0 until outLen) {
            outputs.add(decodeOutput(dec))
        }

        val auth = if (coinbaseHeight != null) {
            emptyList()
        } else {
            val authLen = dec.readVarintInt(ScrupleConstants.MAX_TX_IO)
            val list = ArrayList<TxAuth>(minOf(authLen, dec.remaining() / ScrupleConstants.MIN_TX_AUTH_BYTES))
            for (i in 0 until authLen) {
                list.add(decodeTxAuth(dec))
            }
            list
        }

        return Transaction(
            coinbaseHeight = coinbaseHeight,
            inputs = inputs,
            outputs = outputs,
            auth = auth,
        )
    }

    fun decodeTransaction(bytes: ByteArray): Transaction {
        val dec = BinaryDecoder(bytes)
        val tx = decodeTransaction(dec)
        dec.ensureEof()
        return tx
    }

    fun encodeRbfShrinkProof(proof: RbfShrinkProof, enc: BinaryEncoder) {
        enc.writeBytes(proof.oldTxid)
        encodeTxAuth(proof.auth, enc)
    }

    fun encodeRbfShrinkProof(proof: RbfShrinkProof): ByteArray {
        val enc = BinaryEncoder(32 + proof.auth.encodedLen())
        encodeRbfShrinkProof(proof, enc)
        return enc.toByteArray()
    }

    fun decodeRbfShrinkProof(dec: BinaryDecoder): RbfShrinkProof {
        val oldTxid = dec.readExact(ScrupleConstants.HASH_LEN)
        val auth = decodeTxAuth(dec)
        return RbfShrinkProof(oldTxid = oldTxid, auth = auth)
    }

    fun encodeTxBump(bump: TxBump, enc: BinaryEncoder) {
        encodeTransaction(bump.tx, enc)
        enc.writeVarint(bump.shrinkProofs.size)
        for (p in bump.shrinkProofs) {
            encodeRbfShrinkProof(p, enc)
        }
    }

    fun encodeTxBump(bump: TxBump): ByteArray {
        val enc = BinaryEncoder(512)
        encodeTxBump(bump, enc)
        return enc.toByteArray()
    }

    fun decodeTxBump(dec: BinaryDecoder): TxBump {
        val tx = decodeTransaction(dec)
        val count = dec.readVarintInt(ScrupleConstants.MAX_RBF_SHRINK_PROOFS)
        val proofs = ArrayList<RbfShrinkProof>(
            minOf(count, dec.remaining() / (32 + ScrupleConstants.MIN_TX_AUTH_BYTES))
        )
        for (i in 0 until count) {
            proofs.add(decodeRbfShrinkProof(dec))
        }
        return TxBump(tx = tx, shrinkProofs = proofs)
    }

    fun decodeTxBump(bytes: ByteArray): TxBump {
        val dec = BinaryDecoder(bytes)
        val bump = decodeTxBump(dec)
        dec.ensureEof()
        return bump
    }

    fun encodeDoubleSpendProof(proof: DoubleSpendProof, enc: BinaryEncoder) {
        encodeOutPoint(proof.outpoint, enc)
        enc.writeBytes(proof.originalTxid)
        encodeTransaction(proof.conflictingTx, enc)
    }

    fun encodeDoubleSpendProof(proof: DoubleSpendProof): ByteArray {
        val enc = BinaryEncoder(512)
        encodeDoubleSpendProof(proof, enc)
        return enc.toByteArray()
    }

    fun decodeDoubleSpendProof(dec: BinaryDecoder): DoubleSpendProof {
        val outpoint = decodeOutPoint(dec)
        val originalTxid = dec.readExact(ScrupleConstants.HASH_LEN)
        val conflictingTx = decodeTransaction(dec)
        return DoubleSpendProof(outpoint = outpoint, originalTxid = originalTxid, conflictingTx = conflictingTx)
    }

    fun decodeDoubleSpendProof(bytes: ByteArray): DoubleSpendProof {
        val dec = BinaryDecoder(bytes)
        val proof = decodeDoubleSpendProof(dec)
        dec.ensureEof()
        return proof
    }

    fun encodeBlockHeader(header: BlockHeader, enc: BinaryEncoder) {
        enc.writeU8(header.version)
        enc.writeBytes(header.prevHash)
        enc.writeBytes(header.merkleRoot)
        enc.writeU64Le(header.timestamp)
        enc.writeU32Le(header.targetBits)
        enc.writeU64Le(header.nonce)
    }

    fun encodeBlockHeader(header: BlockHeader): ByteArray {
        val enc = BinaryEncoder(ScrupleConstants.HEADER_BYTE_LEN)
        encodeBlockHeader(header, enc)
        val out = enc.toByteArray()
        check(out.size == ScrupleConstants.HEADER_BYTE_LEN) { "Expected 85-byte header" }
        return out
    }

    fun decodeBlockHeader(dec: BinaryDecoder): BlockHeader {
        return BlockHeader(
            version = dec.readU8(),
            prevHash = dec.readExact(ScrupleConstants.HASH_LEN),
            merkleRoot = dec.readExact(ScrupleConstants.HASH_LEN),
            timestamp = dec.readU64Le(),
            targetBits = dec.readU32Le(),
            nonce = dec.readU64Le(),
        )
    }

    fun decodeBlockHeader(bytes: ByteArray): BlockHeader {
        val dec = BinaryDecoder(bytes)
        val header = decodeBlockHeader(dec)
        dec.ensureEof()
        return header
    }

    fun encodeBlock(block: Block, enc: BinaryEncoder) {
        encodeBlockHeader(block.header, enc)
        enc.writeVarint(block.transactions.size)
        for (tx in block.transactions) {
            encodeTransaction(tx, enc)
        }
    }

    fun encodeBlock(block: Block): ByteArray {
        val enc = BinaryEncoder(512)
        encodeBlock(block, enc)
        return enc.toByteArray()
    }

    fun decodeBlock(dec: BinaryDecoder): Block {
        val header = decodeBlockHeader(dec)
        val txCount = dec.readVarintInt(ScrupleConstants.MAX_TX_PER_BLOCK)
        val txs = ArrayList<Transaction>(minOf(txCount, dec.remaining() / 3))
        for (i in 0 until txCount) {
            txs.add(decodeTransaction(dec))
        }
        return Block(header = header, transactions = txs)
    }

    fun decodeBlock(bytes: ByteArray): Block {
        val dec = BinaryDecoder(bytes)
        val block = decodeBlock(dec)
        dec.ensureEof()
        return block
    }
}
