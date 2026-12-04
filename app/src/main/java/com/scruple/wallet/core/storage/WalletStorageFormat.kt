package com.scruple.wallet.core.storage

/**
 * Encrypted wallet file format and serialization contract.
 */
interface WalletFormatCodec {
    val formatVersion: Int
}
