package com.scruple.wallet.data.store

import com.scruple.wallet.core.crypto.WalletDecryptionFailedException
import com.scruple.wallet.core.tx.FakeSqisignBackend
import com.scruple.wallet.core.tx.WalletManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileWalletStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val backend = FakeSqisignBackend()

    @Test
    fun multiWalletCreateEncryptOpenExportDeleteLifecycle() = runTest {
        val dir = tempFolder.newFolder("wallets")
        val store = FileWalletStore(dir, backend)
        assertFalse(store.hasWallet())
        assertTrue(store.listWallets().isEmpty())

        // Create plaintext wallet and encrypted wallet
        val (plainWallet, plainMnemonic, plainInfo) = store.createWallet("Primary Wallet", passphrase = null)
        assertEquals("primary-wallet", plainInfo.name)
        assertFalse(plainInfo.encrypted)
        assertEquals(24, plainMnemonic.split(" ").size)

        val (encWallet, _, encInfo) = store.createWallet("Vault", passphrase = "strong-passphrase-2026")
        assertEquals("vault", encInfo.name)
        assertTrue(encInfo.encrypted)
        assertTrue(store.hasWallet())
        assertEquals(2, store.listWallets().size)

        // Lock active session & reopen encrypted wallet
        store.lockActiveWallet()
        assertNull(store.currentSession())

        val wrongPassFailed = runCatching { store.openWallet("vault", "wrong") }.exceptionOrNull()
        assertTrue(wrongPassFailed is WalletDecryptionFailedException)

        val session = store.openWallet("vault", "strong-passphrase-2026")
        assertEquals(encWallet.keys[0].address, session.wallet.keys[0].address)
        assertNotNull(store.currentSession())

        // Guard: refusing to downgrade encrypted wallet to plaintext
        val downgradeErr = runCatching { store.saveWallet("vault", session.wallet, passphrase = null) }.exceptionOrNull()
        assertTrue(downgradeErr is IllegalStateException)

        // Encrypt previously plaintext wallet
        store.encryptOrChangePassphrase("primary-wallet", currentPassphrase = null, newPassphrase = "now-encrypted!")
        assertTrue(store.isEncrypted("primary-wallet"))
        val exportedJson = store.exportWalletJson("primary-wallet")
        assertFalse(exportedJson.contains(plainWallet.keys[0].secretKeyHex))

        // Import exported desktop JSON into a second store cleanly
        val dir2 = tempFolder.newFolder("wallets-import")
        val store2 = FileWalletStore(dir2, backend)
        val (imported, importedInfo) = store2.importDesktopWalletJson("restored", exportedJson, "now-encrypted!")
        assertTrue(importedInfo.encrypted)
        assertEquals(plainWallet.keys[0].address, imported.keys[0].address)

        // Advance HD key & save encrypted
        val (advanced, _) = WalletManager.nextReceiveAddress(imported, backend)
        store2.saveWallet("restored", advanced, "now-encrypted!")
        val reopened = store2.openWallet("restored", "now-encrypted!")
        assertEquals(2, reopened.wallet.keys.size)

        // Delete wallet
        assertTrue(store2.deleteWallet("restored"))
        assertFalse(store2.hasWallet())
    }
}
