package com.scruple.wallet.core.crypto

import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.tx.Sighash

/**
 * Domain-separated binary Merkle tree and dual `(txid, wtxid)` block Merkle root
 * matching `scruple/src/crypto.rs::merkle_root` and `scruple/src/types.rs::Block::compute_merkle_root`.
 */
object MerkleTree {
    fun merkleRoot(leaves: List<ByteArray>): ByteArray {
        if (leaves.isEmpty()) return ByteArray(32)
        var level = leaves.map { leaf ->
            require(leaf.size == 32) { "Merkle leaf must be 32 bytes" }
            Blake3.domainHash("scruple-merkle-leaf", leaf)
        }
        while (level.size > 1) {
            val next = ArrayList<ByteArray>((level.size + 1) / 2)
            var i = 0
            while (i < level.size) {
                val left = level[i]
                val right = if (i + 1 < level.size) level[i + 1] else left
                next.add(Blake3.domainHash("scruple-merkle-node", left, right))
                i += 2
            }
            level = next
        }
        return level[0]
    }

    fun blockMerkleRoot(transactions: List<Transaction>): ByteArray {
        val txids = transactions.map { Sighash.computeTxId(it) }
        val wtxids = transactions.map { Sighash.computeWtxId(it) }
        val txRoot = merkleRoot(txids)
        val wtRoot = merkleRoot(wtxids)
        return Blake3.domainHash("scruple-block-root-v1", txRoot, wtRoot)
    }
}
