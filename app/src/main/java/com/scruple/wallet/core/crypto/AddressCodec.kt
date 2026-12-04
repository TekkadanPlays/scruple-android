package com.scruple.wallet.core.crypto

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.codec.compareUnsignedBytes
import com.scruple.wallet.core.params.Network
import com.scruple.wallet.core.params.ScrupleConstants

data class ParsedAddress(
    val network: Network?, // null for legacy unchecksummed `xsl1:` / `xsl2:`
    val version: Int,
    val hash: ByteArray,
) {
    val isLegacy: Boolean get() = network == null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedAddress) return false
        return network == other.network && version == other.version && hash.contentEquals(other.hash)
    }

    override fun hashCode(): Int {
        var r = network?.hashCode() ?: 0
        r = 31 * r + version
        r = 31 * r + hash.contentHashCode()
        return r
    }
}

/**
 * Scruple address derivation, BIP-350 Bech32m encoding/decoding, and legacy `xsl1:`/`xsl2:` hex codec.
 * Matches `scruple/src/crypto.rs` bit-for-bit.
 */
object AddressCodec {
    private const val BECH32M_CONST = 0x2BC8_30A3
    private const val BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val POLYMOD_GEN = intArrayOf(
        0x3B6A_57B2,
        0x2650_8E6D,
        0x1EA1_19FA,
        0x3D42_33DD,
        0x2A14_62B3,
    )

    /** Derive 32-byte v1 Scruple address hash from an 83-byte SQIsign Level 1 public key. */
    fun addressHashFromPubkey(pubkey: ByteArray): ByteArray {
        require(pubkey.size == ScrupleConstants.PK_LEN) {
            "SQIsign public key must be exactly ${ScrupleConstants.PK_LEN} bytes, got ${pubkey.size}"
        }
        return Blake3.domainHash("scruple-addr-v1", pubkey)
    }

    /**
     * Derive 32-byte v2 Scruple M-of-N multisig address hash from threshold and strictly ascending
     * 83-byte SQIsign Level 1 public keys (`1 <= threshold <= n <= 15`).
     */
    fun multisigAddressHash(threshold: Int, pubkeys: List<ByteArray>): ByteArray {
        require(pubkeys.isNotEmpty() && pubkeys.size <= ScrupleConstants.MAX_MULTISIG_KEYS) {
            "multisig key count ${pubkeys.size} out of range 1..=${ScrupleConstants.MAX_MULTISIG_KEYS}"
        }
        require(threshold in 1..pubkeys.size) {
            "multisig threshold $threshold out of range 1..=${pubkeys.size}"
        }
        for (i in pubkeys.indices) {
            require(pubkeys[i].size == ScrupleConstants.PK_LEN) {
                "multisig pubkey[$i] must be ${ScrupleConstants.PK_LEN} bytes"
            }
            if (i > 0 && compareUnsignedBytes(pubkeys[i - 1], pubkeys[i]) >= 0) {
                throw IllegalArgumentException(
                    "multisig pubkeys must be strictly sorted ascending without duplicates"
                )
            }
        }
        val data = ByteArray(2 + pubkeys.size * ScrupleConstants.PK_LEN)
        data[0] = threshold.toByte()
        data[1] = pubkeys.size.toByte()
        var pos = 2
        for (pk in pubkeys) {
            System.arraycopy(pk, 0, data, pos, ScrupleConstants.PK_LEN)
            pos += ScrupleConstants.PK_LEN
        }
        return Blake3.domainHash("scruple-addr-v2", data)
    }

    /** Legacy hex address (`xsl1:<64-hex>` or `xsl2:<64-hex>`). Required in desktop `wallet.json`. */
    fun formatLegacy(version: Int, hash: ByteArray): String {
        require(ScrupleConstants.isSupportedAddrVersion(version)) { "Unsupported address version: $version" }
        require(hash.size == ScrupleConstants.HASH_LEN) { "Address hash must be 32 bytes" }
        return "xsl$version:${HexCodec.encode(hash)}"
    }

    /** BIP-350 Bech32m checksummed network-scoped address (`xsl1p...`, `txsl1p...`, `dxsl1z...`). */
    fun formatBech32m(network: Network, version: Int, hash: ByteArray): String {
        require(ScrupleConstants.isSupportedAddrVersion(version)) { "Unsupported address version: $version" }
        require(hash.size == ScrupleConstants.HASH_LEN) { "Address hash must be 32 bytes" }
        val hrp = network.hrp
        val words = convertBits(hash, 8, 5, pad = true)
        val data = ByteArray(1 + words.size)
        data[0] = (version and 31).toByte()
        System.arraycopy(words, 0, data, 1, words.size)
        val checksum = createChecksum(hrp, data)

        val sb = StringBuilder(hrp.length + 1 + data.size + 6)
        sb.append(hrp).append('1')
        for (d in data) sb.append(BECH32_CHARSET[d.toInt() and 0xFF])
        for (c in checksum) sb.append(BECH32_CHARSET[c.toInt() and 0xFF])
        return sb.toString()
    }

    /** Parse either Bech32m (`xsl1...`/`txsl1...`/`dxsl1...`) or legacy hex (`xsl1:<64-hex>`/`xsl2:<64-hex>`). */
    fun parseAddressWithNetwork(input: String): ParsedAddress {
        val trimmed = input.trim()
        return if (trimmed.contains(':')) {
            val (ver, hash) = parseLegacy(trimmed)
            ParsedAddress(network = null, version = ver, hash = hash)
        } else {
            parseBech32m(trimmed)
        }
    }

    /** Parse and enforce network match for Bech32m addresses (legacy addresses pass with `isLegacy = true`). */
    fun parseAddressForNetwork(input: String, expected: Network): ParsedAddress {
        val parsed = parseAddressWithNetwork(input)
        if (parsed.network != null && parsed.network != expected) {
            throw IllegalArgumentException(
                "address network mismatch: address is for ${parsed.network.rpcName} (${parsed.network.hrp}1...), " +
                    "but active network is ${expected.rpcName} (${expected.hrp}1...)"
            )
        }
        return parsed
    }

    fun parseAddress(input: String): Pair<Int, ByteArray> {
        val p = parseAddressWithNetwork(input)
        return p.version to p.hash
    }

    private fun parseBech32m(s: String): ParsedAddress {
        var hasLower = false
        var hasUpper = false
        for (ch in s) {
            val code = ch.code
            if (code !in 33..126) {
                throw IllegalArgumentException("Bech32m address contains invalid ASCII characters")
            }
            if (ch in 'a'..'z') hasLower = true
            if (ch in 'A'..'Z') hasUpper = true
        }
        if (hasLower && hasUpper) {
            throw IllegalArgumentException("Bech32m address must not mix uppercase and lowercase characters")
        }
        val lower = s.lowercase()
        val sep = lower.lastIndexOf('1')
        if (sep < 0) {
            throw IllegalArgumentException(
                "invalid address format (expected Bech32m xsl1.../txsl1.../dxsl1... or xsl1:<64-hex>)"
            )
        }
        val hrp = lower.substring(0, sep)
        val dataPart = lower.substring(sep + 1)
        val network = Network.fromHrp(hrp)
            ?: throw IllegalArgumentException("unknown Scruple address prefix '$hrp' (expected 'xsl', 'txsl', or 'dxsl')")
        if (dataPart.length < 7) {
            throw IllegalArgumentException("Bech32m address payload too short")
        }
        val values = ByteArray(dataPart.length) { i ->
            val idx = BECH32_CHARSET.indexOf(dataPart[i])
            if (idx < 0) throw IllegalArgumentException("invalid Bech32m character '${dataPart[i]}'")
            idx.toByte()
        }
        if (!verifyChecksum(hrp, values)) {
            throw IllegalArgumentException("invalid Bech32m address checksum (possible typo)")
        }
        val payloadLen = values.size - 6
        val version = values[0].toInt() and 0xFF
        if (!ScrupleConstants.isSupportedAddrVersion(version)) {
            throw IllegalArgumentException("unsupported address version $version")
        }
        val hashWords = values.copyOfRange(1, payloadLen)
        val decoded = convertBits(hashWords, 5, 8, pad = false)
        if (decoded.size != ScrupleConstants.HASH_LEN) {
            throw IllegalArgumentException("Bech32m address hash must be exactly 32 bytes")
        }
        return ParsedAddress(network = network, version = version, hash = decoded)
    }

    private fun parseLegacy(s: String): Pair<Int, ByteArray> {
        val colon = s.indexOf(':')
        if (colon < 0) {
            throw IllegalArgumentException("address must look like xsl1:<64-hex> or xsl2:<64-hex>")
        }
        val prefix = s.substring(0, colon)
        val hexPart = s.substring(colon + 1)
        if (!prefix.startsWith("xsl")) {
            throw IllegalArgumentException("address prefix must start with 'xsl'")
        }
        val verStr = prefix.removePrefix("xsl")
        if (verStr.isEmpty() || !verStr.all { it in '0'..'9' } || (verStr.length > 1 && verStr[0] == '0')) {
            throw IllegalArgumentException("invalid address version number")
        }
        val version = verStr.toIntOrNull() ?: throw IllegalArgumentException("invalid address version number")
        if (!ScrupleConstants.isSupportedAddrVersion(version)) {
            throw IllegalArgumentException("unsupported address version $version")
        }
        if (hexPart.length != ScrupleConstants.HASH_LEN * 2) {
            throw IllegalArgumentException("address hash must be 64 hex chars (32 bytes)")
        }
        val hash = HexCodec.decodeStrict(hexPart)
        return version to hash
    }

    private fun polymod(values: ByteArray): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x01FF_FFFF) shl 5) xor (v.toInt() and 0xFF)
            for (i in 0 until 5) {
                if (((top ushr i) and 1) != 0) {
                    chk = chk xor POLYMOD_GEN[i]
                }
            }
        }
        return chk
    }

    private fun hrpExpand(hrp: String): ByteArray {
        val out = ByteArray(hrp.length * 2 + 1)
        for (i in hrp.indices) {
            val c = hrp[i].code
            out[i] = (c ushr 5).toByte()
            out[hrp.length + 1 + i] = (c and 31).toByte()
        }
        out[hrp.length] = 0
        return out
    }

    private fun createChecksum(hrp: String, data: ByteArray): ByteArray {
        val expanded = hrpExpand(hrp)
        val values = ByteArray(expanded.size + data.size + 6)
        System.arraycopy(expanded, 0, values, 0, expanded.size)
        System.arraycopy(data, 0, values, expanded.size, data.size)
        val pm = polymod(values) xor BECH32M_CONST
        return ByteArray(6) { i -> ((pm ushr (5 * (5 - i))) and 31).toByte() }
    }

    private fun verifyChecksum(hrp: String, dataWithChecksum: ByteArray): Boolean {
        val expanded = hrpExpand(hrp)
        val values = ByteArray(expanded.size + dataWithChecksum.size)
        System.arraycopy(expanded, 0, values, 0, expanded.size)
        System.arraycopy(dataWithChecksum, 0, values, expanded.size, dataWithChecksum.size)
        return polymod(values) == BECH32M_CONST
    }

    private fun convertBits(data: ByteArray, fromBits: Int, toBits: Int, pad: Boolean): ByteArray {
        var acc = 0
        var bits = 0
        val maxv = (1 shl toBits) - 1
        val outCap = (data.size * fromBits + toBits - 1) / toBits
        val out = ArrayList<Byte>(outCap)
        for (raw in data) {
            val v = raw.toInt() and 0xFF
            if ((v ushr fromBits) != 0) {
                throw IllegalArgumentException("invalid base32 value")
            }
            acc = (acc shl fromBits) or v
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                out.add(((acc ushr bits) and maxv).toByte())
            }
        }
        if (pad) {
            if (bits > 0) {
                out.add(((acc shl (toBits - bits)) and maxv).toByte())
            }
        } else if (bits >= fromBits || ((acc shl (toBits - bits)) and maxv) != 0) {
            throw IllegalArgumentException("non-zero padding in Bech32m address")
        }
        return out.toByteArray()
    }
}
