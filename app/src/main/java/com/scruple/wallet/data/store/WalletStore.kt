package com.scruple.wallet.data.store

/**
 * Local encrypted wallet persistence interface.
 */
interface WalletStore {
    suspend fun hasWallet(): Boolean
}
