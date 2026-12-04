package com.scruple.wallet.ui.components

import java.net.URLDecoder

data class ParsedScrupleQr(
    val address: String,
    val amount: String? = null,
)

/**
 * Parses Scruple QR code payloads into an address and optional decimal XSL amount.
 *
 * Supports:
 * - Raw Bech32m addresses (`xsl1...`, `txsl1...`, `dxsl1...`)
 * - Raw legacy hex addresses (`xsl1:<64-hex>`, `xsl2:<64-hex>`) — prefixes are NEVER stripped
 * - Payment URIs (`scruple:<addr>?amount=1.25`, `xsl:<addr>?amount=1.25`)
 */
object ScrupleQrParser {

    fun parse(raw: String): ParsedScrupleQr {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParsedScrupleQr(address = "", amount = null)

        val querySep = trimmed.indexOf('?')
        val rawBody = if (querySep >= 0) trimmed.substring(0, querySep) else trimmed
        val rawQuery = if (querySep >= 0) trimmed.substring(querySep + 1) else null

        val strippedBody = stripUriScheme(rawBody.trim())
        val address = decodePercentSafe(strippedBody).trim()

        var amount: String? = null
        if (!rawQuery.isNullOrBlank()) {
            for (pair in rawQuery.split('&')) {
                if (pair.isBlank()) continue
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = decodePercentSafe(pair.substring(0, eq)).trim()
                if (key.equals("amount", ignoreCase = true)) {
                    val value = decodePercentSafe(pair.substring(eq + 1)).trim()
                    if (value.isNotEmpty()) {
                        amount = value
                    }
                }
            }
        }

        return ParsedScrupleQr(address = address, amount = amount)
    }

    /**
     * Strips ONLY explicit `scruple:` or `xsl:` URI schemes (with optional `//`),
     * while preserving legacy `xsl1:` and `xsl2:` address prefixes untouched.
     */
    private fun stripUriScheme(body: String): String {
        val lower = body.lowercase()
        val afterScheme = when {
            lower.startsWith("scruple:") -> body.substring("scruple:".length)
            lower.startsWith("xsl:") -> body.substring("xsl:".length)
            else -> return body
        }
        return afterScheme.removePrefix("//").trim()
    }

    private fun decodePercentSafe(value: String): String {
        if (!value.contains('%') && !value.contains('+')) return value
        return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}
