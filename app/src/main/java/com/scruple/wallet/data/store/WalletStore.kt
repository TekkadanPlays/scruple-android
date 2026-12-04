package com.scruple.wallet.data.store

import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.crypto.WalletEnvelopeCrypto
import com.scruple.wallet.core.model.WalletData
import com.scruple.wallet.core.params.ScrupleConstants
import com.scruple.wallet.core.tx.WalletManager
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Arrays

data class WalletFileInfo(
    val name: String,
    val file: File,
    val encrypted: Boolean,
)

data class UnlockedWalletSession(
    val name: String,
    val file: File,
    val encrypted: Boolean,
    val wallet: WalletData,
    private val passphraseChars: CharArray? = null,
) {
    fun passphraseOrNull(): String? = passphraseChars?.concatToString()

    fun zeroize() {
        passphraseChars?.let { Arrays.fill(it, '\u0000') }
    }
}

/**
 * Local multi-wallet persistence contract supporting desktop-compatible wallet JSON files in `wallets/`.
 */
interface WalletStore {
    suspend fun hasWallet(): Boolean
    suspend fun listWallets(): List<WalletFileInfo>
    suspend fun isEncrypted(name: String): Boolean
    suspend fun createWallet(
        name: String,
        entropy32: ByteArray? = null,
        passphrase: String? = null,
    ): Triple<WalletData, String, WalletFileInfo>

    suspend fun importWalletFromMnemonic(
        name: String,
        mnemonic: String,
        passphrase: String? = null,
        gapLimit: Int = ScrupleConstants.DEFAULT_GAP_LIMIT,
    ): Pair<WalletData, WalletFileInfo>

    suspend fun importDesktopWalletJson(
        name: String,
        rawJson: String,
        passphrase: String? = null,
    ): Pair<WalletData, WalletFileInfo>

    suspend fun exportWalletJson(name: String): String
    suspend fun openWallet(name: String, passphrase: String? = null): UnlockedWalletSession
    suspend fun saveWallet(name: String, wallet: WalletData, passphrase: String? = null)
    suspend fun encryptOrChangePassphrase(
        name: String,
        currentPassphrase: String? = null,
        newPassphrase: String,
    )

    suspend fun deleteWallet(name: String): Boolean
}

/**
 * Production file-backed multi-wallet store managing wallet JSON files under `<filesDir>/wallets/`
 * in 100% desktop-compatible `WalletFileEnvelope` v1 JSON format with atomic `0600` writes.
 */
class FileWalletStore(
    private val walletsDir: File,
    private val sqisignBackend: SqisignBackend = NativeSqisignBackend,
) : WalletStore {
    private val secureRandom = SecureRandom()

    @Volatile
    private var activeSession: UnlockedWalletSession? = null

    fun currentSession(): UnlockedWalletSession? = activeSession

    fun lockActiveWallet() {
        activeSession?.zeroize()
        activeSession = null
    }

    override suspend fun hasWallet(): Boolean = listWallets().isNotEmpty()

    override suspend fun listWallets(): List<WalletFileInfo> {
        if (!walletsDir.exists() || !walletsDir.isDirectory) return emptyList()
        return walletsDir.listFiles()
            .orEmpty()
            .filter { it.isFile && it.extension.equals("json", ignoreCase = true) && !it.name.startsWith(".") }
            .map { f ->
                val enc = runCatching { WalletEnvelopeCrypto.isEncryptedJson(f.readText(Charsets.UTF_8)) }
                    .getOrDefault(false)
                WalletFileInfo(name = f.nameWithoutExtension, file = f, encrypted = enc)
            }
            .sortedBy { it.name.lowercase() }
    }

    override suspend fun isEncrypted(name: String): Boolean {
        val file = resolveExistingFile(name)
        return WalletEnvelopeCrypto.isEncryptedJson(file.readText(Charsets.UTF_8))
    }

    override suspend fun createWallet(
        name: String,
        entropy32: ByteArray?,
        passphrase: String?,
    ): Triple<WalletData, String, WalletFileInfo> {
        ensureDir()
        val file = uniqueWalletFile(name)
        val (wallet, mnemonic) = if (entropy32 != null) {
            WalletManager.createFromEntropy32(entropy32, sqisignBackend)
        } else {
            WalletManager.createNew(sqisignBackend)
        }
        writeWalletFile(file, wallet, passphrase)
        val info = WalletFileInfo(name = file.nameWithoutExtension, file = file, encrypted = !passphrase.isNullOrEmpty())
        setActiveSession(info, wallet, passphrase)
        return Triple(wallet, mnemonic, info)
    }

    override suspend fun importWalletFromMnemonic(
        name: String,
        mnemonic: String,
        passphrase: String?,
        gapLimit: Int,
    ): Pair<WalletData, WalletFileInfo> {
        ensureDir()
        val file = uniqueWalletFile(name)
        val wallet = WalletManager.fromMnemonic(mnemonic, gapLimit, sqisignBackend)
        writeWalletFile(file, wallet, passphrase)
        val info = WalletFileInfo(name = file.nameWithoutExtension, file = file, encrypted = !passphrase.isNullOrEmpty())
        setActiveSession(info, wallet, passphrase)
        return wallet to info
    }

    override suspend fun importDesktopWalletJson(
        name: String,
        rawJson: String,
        passphrase: String?,
    ): Pair<WalletData, WalletFileInfo> {
        ensureDir()
        val isEnc = WalletEnvelopeCrypto.isEncryptedJson(rawJson)
        val wallet = WalletEnvelopeCrypto.decodeWallet(rawJson, passphrase)
        val file = uniqueWalletFile(name)
        if (isEnc) {
            // Preserve desktop encrypted envelope verbatim when valid.
            writeFileAtomic0600(file, rawJson.toByteArray(Charsets.UTF_8))
        } else {
            writeWalletFile(file, wallet, passphrase)
        }
        val info = WalletFileInfo(
            name = file.nameWithoutExtension,
            file = file,
            encrypted = isEnc || !passphrase.isNullOrEmpty(),
        )
        setActiveSession(info, wallet, passphrase)
        return wallet to info
    }

    override suspend fun exportWalletJson(name: String): String {
        val file = resolveExistingFile(name)
        return file.readText(Charsets.UTF_8)
    }

    override suspend fun openWallet(name: String, passphrase: String?): UnlockedWalletSession {
        val file = resolveExistingFile(name)
        val raw = file.readText(Charsets.UTF_8)
        val enc = WalletEnvelopeCrypto.isEncryptedJson(raw)
        val wallet = WalletEnvelopeCrypto.decodeWallet(raw, passphrase)
        val info = WalletFileInfo(name = file.nameWithoutExtension, file = file, encrypted = enc)
        return setActiveSession(info, wallet, if (enc) passphrase else null)
    }

    override suspend fun saveWallet(name: String, wallet: WalletData, passphrase: String?) {
        ensureDir()
        val file = walletFile(name)
        // Guard against accidentally downgrading an encrypted wallet to plaintext.
        if (file.exists()) {
            val currentlyEncrypted = runCatching {
                WalletEnvelopeCrypto.isEncryptedJson(file.readText(Charsets.UTF_8))
            }.getOrDefault(false)
            if (currentlyEncrypted && passphrase.isNullOrEmpty()) {
                throw IllegalStateException("Refusing to downgrade encrypted wallet '$name' to plaintext without passphrase")
            }
        }
        writeWalletFile(file, wallet, passphrase)
        val current = activeSession
        if (current != null && current.name == file.nameWithoutExtension) {
            activeSession = current.copy(wallet = wallet, encrypted = !passphrase.isNullOrEmpty())
        }
    }

    override suspend fun encryptOrChangePassphrase(
        name: String,
        currentPassphrase: String?,
        newPassphrase: String,
    ) {
        require(newPassphrase.isNotEmpty()) { "New passphrase cannot be empty" }
        val file = resolveExistingFile(name)
        val raw = file.readText(Charsets.UTF_8)
        val wallet = WalletEnvelopeCrypto.decodeWallet(raw, currentPassphrase)
        writeWalletFile(file, wallet, newPassphrase)
        val info = WalletFileInfo(name = file.nameWithoutExtension, file = file, encrypted = true)
        setActiveSession(info, wallet, newPassphrase)
    }

    override suspend fun deleteWallet(name: String): Boolean {
        val file = walletFile(name)
        if (activeSession?.name == file.nameWithoutExtension) {
            lockActiveWallet()
        }
        val lockFile = File(file.parentFile, "${file.name}.lock")
        lockFile.delete()
        return file.delete()
    }

    private fun setActiveSession(
        info: WalletFileInfo,
        wallet: WalletData,
        passphrase: String?,
    ): UnlockedWalletSession {
        activeSession?.zeroize()
        val session = UnlockedWalletSession(
            name = info.name,
            file = info.file,
            encrypted = info.encrypted,
            wallet = wallet,
            passphraseChars = passphrase?.toCharArray(),
        )
        activeSession = session
        return session
    }

    private fun ensureDir() {
        if (!walletsDir.exists() && !walletsDir.mkdirs()) {
            throw IllegalStateException("Failed to create wallets directory: ${walletsDir.absolutePath}")
        }
    }

    private fun sanitizeName(name: String): String {
        val sb = StringBuilder()
        for (ch in name.trim()) {
            when {
                ch.isLetterOrDigit() && ch.code < 128 -> sb.append(ch.lowercaseChar())
                ch == '-' || ch == '_' -> sb.append(ch)
                ch.isWhitespace() -> sb.append('-')
            }
        }
        return if (sb.isEmpty()) "wallet" else sb.toString()
    }

    private fun walletFile(name: String): File = File(walletsDir, "${sanitizeName(name)}.json")

    private fun uniqueWalletFile(name: String): File {
        val base = walletFile(name)
        if (!base.exists()) return base
        val stem = base.nameWithoutExtension
        for (i in 2 until 10_000) {
            val cand = File(walletsDir, "$stem-$i.json")
            if (!cand.exists()) return cand
        }
        return base
    }

    private fun resolveExistingFile(name: String): File {
        val direct = File(walletsDir, if (name.endsWith(".json")) name else "$name.json")
        if (direct.isFile) return direct
        val sanitized = walletFile(name)
        if (sanitized.isFile) return sanitized
        throw IllegalArgumentException("Wallet '$name' not found in ${walletsDir.absolutePath}")
    }

    private fun writeWalletFile(file: File, wallet: WalletData, passphrase: String?) {
        val json = if (!passphrase.isNullOrEmpty()) {
            WalletEnvelopeCrypto.encodeEncrypted(wallet, passphrase)
        } else {
            WalletEnvelopeCrypto.encodeUnencrypted(wallet)
        }
        val bytes = json.toByteArray(Charsets.UTF_8)
        try {
            writeFileAtomic0600(file, bytes)
        } finally {
            Arrays.fill(bytes, 0)
        }
    }

    private fun writeFileAtomic0600(target: File, data: ByteArray) {
        val parent = target.parentFile ?: walletsDir
        if (!parent.exists()) parent.mkdirs()
        val rand = ByteArray(8).also { secureRandom.nextBytes(it) }
        val suffix = rand.joinToString("") { "%02x".format(it) }
        val tmp = File(parent, ".${target.name}.tmp.$suffix")
        try {
            FileOutputStream(tmp).use { fos ->
                applyOwnerOnlyPermissions(tmp)
                fos.write(data)
                fos.flush()
                fos.fd.sync()
            }
            applyOwnerOnlyPermissions(tmp)
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            applyOwnerOnlyPermissions(target)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun applyOwnerOnlyPermissions(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }
}
