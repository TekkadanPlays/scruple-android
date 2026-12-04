package com.scruple.wallet.core.tx

import com.scruple.wallet.core.codec.HexCodec
import com.scruple.wallet.core.crypto.AddressCodec
import com.scruple.wallet.core.crypto.Bip39
import com.scruple.wallet.core.crypto.NativeSqisignBackend
import com.scruple.wallet.core.crypto.ScrupleHd
import com.scruple.wallet.core.crypto.SqisignBackend
import com.scruple.wallet.core.model.BalanceBreakdown
import com.scruple.wallet.core.model.KeyRecord
import com.scruple.wallet.core.model.OutPoint
import com.scruple.wallet.core.model.RescanSummary
import com.scruple.wallet.core.model.Transaction
import com.scruple.wallet.core.model.TxDirection
import com.scruple.wallet.core.model.TxHistoryEntry
import com.scruple.wallet.core.model.UnconfirmedTxInfo
import com.scruple.wallet.core.model.Utxo
import com.scruple.wallet.core.model.WalletData
import com.scruple.wallet.core.params.ScrupleConstants
import java.security.SecureRandom
import java.util.Arrays

/**
 * Pure-Kotlin HD wallet lifecycle, BIP-44 gap-limit rescan, balance breakdown, pending-tx
 * reconciliation, and per-block rotating mining payout address management.
 * Mirrors `scruple/src/wallet.rs` and `gui/src/wallet_store.rs`.
 */
object WalletManager {
    private val secureRandom = SecureRandom()

    /** Create a brand-new 24-word HD wallet using OS CSPRNG, pre-deriving receive index 0. */
    fun createNew(backend: SqisignBackend = NativeSqisignBackend): Pair<WalletData, String> {
        val entropy = ByteArray(32).also { secureRandom.nextBytes(it) }
        return createFromEntropy32(entropy, backend)
    }

    /** Create a deterministic 24-word HD wallet from exact 32-byte entropy (zeroizes [entropy]). */
    fun createFromEntropy32(
        entropy: ByteArray,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, String> {
        require(entropy.size == 32) { "Entropy must be exactly 32 bytes" }
        val phrase = try {
            Bip39.fromEntropy(entropy)
        } finally {
            Arrays.fill(entropy, 0)
        }
        val seed = Bip39.toSeed(phrase, "")
        return try {
            val base = WalletData(
                masterSeedHex = HexCodec.encode(seed),
                nextIndex = 0L,
                nextReceiveIndex = 0L,
                nextChangeIndex = 1L,
            )
            val (wallet, _) = nextReceiveAddress(base, backend)
            wallet to phrase
        } finally {
            Arrays.fill(seed, 0)
        }
    }

    /** Recover a deterministic HD wallet from a BIP-39 mnemonic and pre-derive [gapLimit] even receive addresses. */
    fun fromMnemonic(
        phrase: String,
        gapLimit: Int = ScrupleConstants.DEFAULT_GAP_LIMIT,
        backend: SqisignBackend = NativeSqisignBackend,
    ): WalletData {
        val seed = Bip39.toSeed(phrase, "")
        return try {
            var wallet = WalletData(
                masterSeedHex = HexCodec.encode(seed),
                nextIndex = 0L,
                nextReceiveIndex = 0L,
                nextChangeIndex = 1L,
            )
            repeat(gapLimit.coerceAtLeast(0)) {
                wallet = nextReceiveAddress(wallet, backend).first
            }
            wallet
        } finally {
            Arrays.fill(seed, 0)
        }
    }

    /** Derive (or return existing) SQIsign keypair at HD [index] without mutating [wallet]. */
    fun deriveKeyAt(
        wallet: WalletData,
        index: Long,
        backend: SqisignBackend = NativeSqisignBackend,
    ): KeyRecord {
        val seed = wallet.decodeMasterSeed()
            ?: throw IllegalStateException("wallet has no HD master seed")
        return try {
            ScrupleHd.deriveKeyAt(seed, index, backend)
        } finally {
            Arrays.fill(seed, 0)
        }
    }

    private fun deriveOrGetHdKey(
        wallet: WalletData,
        index: Long,
        backend: SqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        wallet.keys.firstOrNull { it.index == index }?.let { return wallet to it }
        val rec = deriveKeyAt(wallet, index, backend)
        return wallet.copy(keys = wallet.keys + rec) to rec
    }

    private fun generateLegacyRandomKey(
        wallet: WalletData,
        backend: SqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        val (pk, sk) = backend.generateKeypair()
        return try {
            val hash = AddressCodec.addressHashFromPubkey(pk)
            val rec = KeyRecord(
                index = null,
                address = AddressCodec.formatLegacy(ScrupleConstants.ADDR_VERSION_SQISIGN_L1, hash),
                addrHashHex = HexCodec.encode(hash),
                pubkeyHex = HexCodec.encode(pk),
                secretKeyHex = HexCodec.encode(sk),
            )
            wallet.copy(keys = wallet.keys + rec) to rec
        } finally {
            Arrays.fill(sk, 0)
        }
    }

    /** Derive and store the next even HD receive address (`0, 2, 4, ...`). */
    fun nextReceiveAddress(
        wallet: WalletData,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        if (!wallet.isHd) return generateLegacyRandomKey(wallet, backend)
        val idx = wallet.nextReceiveIndex
        require((idx and 1L) == 0L) { "HD receive index must be even" }
        val next = WalletData.checkedAddU32(idx, 2L)
        val (w2, rec) = deriveOrGetHdKey(wallet, idx, backend)
        val updated = w2.copy(
            nextReceiveIndex = next,
            nextIndex = maxOf(next, w2.nextChangeIndex),
        )
        return updated to rec
    }

    /** Derive and store the next odd HD change address (`1, 3, 5, ...`). */
    fun nextChangeAddress(
        wallet: WalletData,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        if (!wallet.isHd) return generateLegacyRandomKey(wallet, backend)
        val idx = if (wallet.nextChangeIndex == 0L) 1L else wallet.nextChangeIndex
        require((idx and 1L) == 1L) { "HD change index must be odd" }
        val next = WalletData.checkedAddU32(idx, 2L)
        val (w2, rec) = deriveOrGetHdKey(wallet, idx, backend)
        val updated = w2.copy(
            nextChangeIndex = next,
            nextIndex = maxOf(w2.nextReceiveIndex, next),
        )
        return updated to rec
    }

    /**
     * Derive the next unused even HD receive address, skipping up to `MAX_UNUSED_SKIP` already-used
     * addresses (retaining skipped HD keys so funds received on another device remain tracked).
     */
    fun nextUnusedReceiveAddress(
        wallet: WalletData,
        isUsed: (ByteArray) -> Boolean,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        if (!wallet.isHd) {
            for (attempt in 0..ScrupleConstants.MAX_UNUSED_SKIP) {
                val (pk, sk) = backend.generateKeypair()
                val hash = AddressCodec.addressHashFromPubkey(pk)
                val rec = KeyRecord(
                    index = null,
                    address = AddressCodec.formatLegacy(ScrupleConstants.ADDR_VERSION_SQISIGN_L1, hash),
                    addrHashHex = HexCodec.encode(hash),
                    pubkeyHex = HexCodec.encode(pk),
                    secretKeyHex = HexCodec.encode(sk),
                )
                Arrays.fill(sk, 0)
                if (!isUsed(hash)) return wallet.copy(keys = wallet.keys + rec) to rec
            }
            throw IllegalStateException(
                "exceeded MAX_UNUSED_SKIP (${ScrupleConstants.MAX_UNUSED_SKIP}) already-used addresses without finding an unused address"
            )
        }
        var cur = wallet
        for (attempt in 0..ScrupleConstants.MAX_UNUSED_SKIP) {
            val (nextW, rec) = nextReceiveAddress(cur, backend)
            cur = nextW
            if (!isUsed(rec.addrHashBytes())) {
                return cur to rec
            }
        }
        throw IllegalStateException(
            "exceeded MAX_UNUSED_SKIP (${ScrupleConstants.MAX_UNUSED_SKIP}) already-used HD receive addresses without finding an unused address"
        )
    }

    /** Derive the next unused odd HD change address, skipping up to `MAX_UNUSED_SKIP` used indices. */
    fun nextUnusedChangeAddress(
        wallet: WalletData,
        isUsed: (ByteArray) -> Boolean,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        if (!wallet.isHd) {
            return nextUnusedReceiveAddress(wallet, isUsed, backend)
        }
        var cur = wallet
        for (attempt in 0..ScrupleConstants.MAX_UNUSED_SKIP) {
            val (nextW, rec) = nextChangeAddress(cur, backend)
            cur = nextW
            if (!isUsed(rec.addrHashBytes())) {
                return cur to rec
            }
        }
        throw IllegalStateException(
            "exceeded MAX_UNUSED_SKIP (${ScrupleConstants.MAX_UNUSED_SKIP}) already-used HD change addresses without finding an unused address"
        )
    }

    /**
     * Full BIP-44 dual-chain (even receive + odd change) gap-limit rescan combining live UTXOs and
     * ever-seen on-chain addresses (`seen_addresses` RPC).
     */
    fun rescanWithSeenQuery(
        wallet: WalletData,
        gapLimit: Int = ScrupleConstants.DEFAULT_GAP_LIMIT,
        queryUtxos: (List<ByteArray>) -> List<Pair<OutPoint, Utxo>>,
        querySeen: (List<ByteArray>) -> List<ByteArray> = { emptyList() },
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, RescanSummary> {
        val allFound = LinkedHashMap<OutPoint, Utxo>()
        val usedHashes = HashSet<String>() // lowercase hex
        var derivedKeys = 0
        var highestUsedIndex: Long? = null
        val keys = wallet.keys.toMutableList()

        val existingHashes = keys.map { it.addrHashBytes() }
        if (existingHashes.isNotEmpty()) {
            for ((op, u) in queryUtxos(existingHashes)) {
                usedHashes.add(HexCodec.encode(u.output.addrHash))
                allFound[op] = u
            }
            for (h in querySeen(existingHashes)) {
                usedHashes.add(HexCodec.encode(h))
            }
        }

        var nextRecv = wallet.nextReceiveIndex
        var nextChg = wallet.nextChangeIndex
        var nextIdx = wallet.nextIndex

        if (wallet.isHd) {
            val existingByIdx = HashMap<Long, String>()
            for (k in keys) {
                k.index?.let { existingByIdx[it] = k.addrHashHex.lowercase() }
            }
            val maxExistingEven = existingByIdx.keys.filter { (it and 1L) == 0L }.maxOrNull()
            val maxExistingOdd = existingByIdx.keys.filter { (it and 1L) == 1L }.maxOrNull()

            var curEven = 0L
            var curOdd = 1L
            var consecUnusedEven = 0
            var consecUnusedOdd = 0
            var highestUsedEven: Long? = null
            var highestUsedOdd: Long? = null

            while (existingByIdx.containsKey(curEven)) {
                val h = existingByIdx[curEven]!!
                if (usedHashes.contains(h)) {
                    consecUnusedEven = 0
                    highestUsedEven = curEven
                } else {
                    consecUnusedEven++
                }
                curEven = WalletData.checkedAddU32(curEven, 2L)
            }
            while (existingByIdx.containsKey(curOdd)) {
                val h = existingByIdx[curOdd]!!
                if (usedHashes.contains(h)) {
                    consecUnusedOdd = 0
                    highestUsedOdd = curOdd
                } else {
                    consecUnusedOdd++
                }
                curOdd = WalletData.checkedAddU32(curOdd, 2L)
            }

            while (consecUnusedEven < gapLimit ||
                consecUnusedOdd < gapLimit ||
                (maxExistingEven != null && curEven <= maxExistingEven) ||
                (maxExistingOdd != null && curOdd <= maxExistingOdd)
            ) {
                val needEven = when {
                    consecUnusedEven < gapLimit -> gapLimit - consecUnusedEven
                    maxExistingEven != null && curEven <= maxExistingEven -> ((maxExistingEven - curEven) / 2L + 1L).toInt()
                    else -> 0
                }
                val needOdd = when {
                    consecUnusedOdd < gapLimit -> gapLimit - consecUnusedOdd
                    maxExistingOdd != null && curOdd <= maxExistingOdd -> ((maxExistingOdd - curOdd) / 2L + 1L).toInt()
                    else -> 0
                }

                val evenBatch = ArrayList<Pair<Long, String>>(needEven.coerceAtMost(1024))
                val oddBatch = ArrayList<Pair<Long, String>>(needOdd.coerceAtMost(1024))
                val queryHashes = ArrayList<ByteArray>((needEven + needOdd).coerceAtMost(2048))

                repeat(needEven) {
                    val hHex = existingByIdx[curEven] ?: run {
                        val rec = deriveKeyAt(wallet, curEven, backend)
                        keys.add(rec)
                        existingByIdx[curEven] = rec.addrHashHex.lowercase()
                        derivedKeys++
                        queryHashes.add(rec.addrHashBytes())
                        rec.addrHashHex.lowercase()
                    }
                    evenBatch.add(curEven to hHex)
                    curEven = WalletData.checkedAddU32(curEven, 2L)
                }

                repeat(needOdd) {
                    val hHex = existingByIdx[curOdd] ?: run {
                        val rec = deriveKeyAt(wallet, curOdd, backend)
                        keys.add(rec)
                        existingByIdx[curOdd] = rec.addrHashHex.lowercase()
                        derivedKeys++
                        queryHashes.add(rec.addrHashBytes())
                        rec.addrHashHex.lowercase()
                    }
                    oddBatch.add(curOdd to hHex)
                    curOdd = WalletData.checkedAddU32(curOdd, 2L)
                }

                if (queryHashes.isNotEmpty()) {
                    for ((op, u) in queryUtxos(queryHashes)) {
                        usedHashes.add(HexCodec.encode(u.output.addrHash))
                        allFound[op] = u
                    }
                    for (h in querySeen(queryHashes)) {
                        usedHashes.add(HexCodec.encode(h))
                    }
                }

                for ((idx, hHex) in evenBatch) {
                    if (usedHashes.contains(hHex)) {
                        consecUnusedEven = 0
                        highestUsedEven = idx
                    } else {
                        consecUnusedEven++
                    }
                }
                for ((idx, hHex) in oddBatch) {
                    if (usedHashes.contains(hHex)) {
                        consecUnusedOdd = 0
                        highestUsedOdd = idx
                    } else {
                        consecUnusedOdd++
                    }
                }
            }

            keys.sortWith(compareBy<KeyRecord> { it.index == null }.thenBy { it.index ?: Long.MAX_VALUE })

            nextRecv = when {
                highestUsedEven != null -> WalletData.checkedAddU32(highestUsedEven, 2L)
                existingByIdx.containsKey(0L) -> 2L
                else -> 0L
            }
            nextChg = when {
                highestUsedOdd != null -> WalletData.checkedAddU32(highestUsedOdd, 2L)
                else -> 1L
            }
            nextIdx = maxOf(nextRecv, nextChg)
            highestUsedIndex = listOfNotNull(highestUsedEven, highestUsedOdd).maxOrNull()
        }

        val updated = reconcileWithUtxos(
            wallet.copy(
                keys = keys,
                nextReceiveIndex = nextRecv,
                nextChangeIndex = nextChg,
                nextIndex = nextIdx,
            ),
            allFound,
        )

        var totalBal = 0L
        for (u in allFound.values) {
            totalBal = FeeEstimator.saturatingAddU64(totalBal, u.output.amount)
        }
        return updated to RescanSummary(
            derivedKeys = derivedKeys,
            matchedUtxos = allFound.size,
            totalBalance = totalBal,
            highestUsedIndex = highestUsedIndex,
        )
    }

    /**
     * Compute balance breakdown including confirmed spendable/frozen/immature/pending outgoing
     * plus live unconfirmed mempool returning change & external incoming outputs.
     */
    fun availableBalance(
        wallet: WalletData,
        utxos: Map<OutPoint, Utxo>,
        currentHeight: Long,
        coinbaseMaturity: Long,
        unconfirmedTxs: List<UnconfirmedTxInfo> = emptyList(),
    ): BalanceBreakdown {
        val ownedHashes = wallet.keys.map { it.addrHashHex.lowercase() }.toHashSet()
        val pendingOps = HashSet<OutPoint>(wallet.pendingSpent)
        val seenUnconfirmedTxids = HashSet<String>()
        var unconfirmedChange = 0L
        var unconfirmedReceived = 0L
        var unconfirmedTxCount = 0

        for (tx in unconfirmedTxs) {
            val normalizedId = tx.txidHex.trim().lowercase()
            if (normalizedId.isNotEmpty() && !seenUnconfirmedTxids.add(normalizedId)) continue
            unconfirmedTxCount++
            pendingOps.addAll(tx.walletInputs)
            val outTotal = tx.walletOutputTotal.coerceAtLeast(0L)
            when (tx.direction.trim().lowercase()) {
                "sent", "self" -> {
                    unconfirmedChange = FeeEstimator.saturatingAddU64(unconfirmedChange, outTotal)
                }
                "received" -> {
                    unconfirmedReceived = FeeEstimator.saturatingAddU64(unconfirmedReceived, outTotal)
                }
            }
        }

        val nextH = currentHeight + 1L
        var spendable = 0L
        var frozen = 0L
        var immature = 0L
        var pendingOut = 0L
        var count = 0

        for ((op, u) in utxos) {
            val hHex = HexCodec.encode(u.output.addrHash)
            if (hHex !in ownedHashes) continue
            count++
            when {
                op in pendingOps -> pendingOut = FeeEstimator.saturatingAddU64(pendingOut, u.output.amount)
                u.isCoinbase && nextH < op.height + coinbaseMaturity ->
                    immature = FeeEstimator.saturatingAddU64(immature, u.output.amount)
                op in wallet.frozenOutpoints -> frozen = FeeEstimator.saturatingAddU64(frozen, u.output.amount)
                else -> spendable = FeeEstimator.saturatingAddU64(spendable, u.output.amount)
            }
        }
        return BalanceBreakdown(
            spendable = spendable,
            frozen = frozen,
            immature = immature,
            pendingOutgoing = pendingOut,
            utxoCount = count,
            unconfirmedChange = unconfirmedChange,
            unconfirmedReceived = unconfirmedReceived,
            unconfirmedTxCount = unconfirmedTxCount,
        )
    }

    /** Record a locally broadcast outgoing transaction, locking its inputs in `pendingSpent`. */
    fun recordPendingTx(
        wallet: WalletData,
        tx: Transaction,
        recipientAddress: String,
        amount: Long,
        fee: Long,
        nowSecs: Long = System.currentTimeMillis() / 1000L,
    ): WalletData {
        val txidHex = tx.txidHex()
        val newPending = wallet.pendingSpent + tx.inputs
        val newRaw = wallet.pendingTxRaw + (txidHex to HexCodec.encode(tx.toBytes()))
        val newHistory = if (wallet.txHistory.any { it.txidHex == txidHex }) {
            wallet.txHistory
        } else {
            wallet.txHistory + TxHistoryEntry(
                txidHex = txidHex,
                direction = TxDirection.SENT,
                recipientAddress = recipientAddress,
                amount = amount,
                fee = fee,
                timestamp = nowSecs,
                confirmed = false,
                spentOutpoints = tx.inputs,
            )
        }
        return wallet.copy(
            pendingSpent = newPending,
            pendingTxRaw = newRaw,
            txHistory = newHistory,
        )
    }

    /** Record an Ownership-Proven FSS-RBF replacement transaction. */
    fun recordRbfBump(
        wallet: WalletData,
        oldTxid: ByteArray,
        newTx: Transaction,
        recipientAddress: String,
        amount: Long,
        fee: Long,
        nowSecs: Long = System.currentTimeMillis() / 1000L,
    ): WalletData {
        val oldHex = HexCodec.encode(oldTxid)
        val newHex = newTx.txidHex()
        val newPendingRaw = (wallet.pendingTxRaw - oldHex) + (newHex to HexCodec.encode(newTx.toBytes()))
        val newStatuses = wallet.txStatuses + (oldHex to "replaced:$newHex")
        val newPendingSpent = wallet.pendingSpent + newTx.inputs
        val newHistory = if (wallet.txHistory.any { it.txidHex == newHex }) {
            wallet.txHistory
        } else {
            wallet.txHistory + TxHistoryEntry(
                txidHex = newHex,
                direction = TxDirection.SENT,
                recipientAddress = recipientAddress,
                amount = amount,
                fee = fee,
                timestamp = nowSecs,
                confirmed = false,
                spentOutpoints = newTx.inputs,
            )
        }
        return wallet.copy(
            pendingSpent = newPendingSpent,
            pendingTxRaw = newPendingRaw,
            txStatuses = newStatuses,
            txHistory = newHistory,
        )
    }

    /** Reorg-safe reconciliation of `pendingSpent` and `txHistory` against active chain UTXOs. */
    fun reconcileWithUtxos(
        wallet: WalletData,
        utxos: Map<OutPoint, Utxo>,
        isTxConfirmed: (String) -> Boolean? = { null },
    ): WalletData {
        val newPendingSpent = wallet.pendingSpent.filterTo(LinkedHashSet()) { it in utxos }
        val ownedHashes = wallet.keys.map { it.addrHashHex.lowercase() }.toHashSet()
        val liveTxids = utxos.values.map { HexCodec.encode(it.txid) }.toHashSet()
        val newPendingRaw = wallet.pendingTxRaw.toMutableMap()
        val newStatuses = wallet.txStatuses.toMutableMap()

        val newHistory = wallet.txHistory.map { entry ->
            if (entry.confirmed || entry.spentOutpoints.isEmpty()) return@map entry
            val status = newStatuses[entry.txidHex]
            if (status != null && (status.startsWith("replaced:") || status == "dropped_reorg")) {
                newPendingRaw.remove(entry.txidHex)
                return@map entry
            }
            val allInputsGone = entry.spentOutpoints.all { it !in utxos }
            if (!allInputsGone) return@map entry

            when (isTxConfirmed(entry.txidHex)) {
                true -> {
                    newPendingRaw.remove(entry.txidHex)
                    return@map entry.copy(confirmed = true)
                }
                false -> {
                    newStatuses[entry.txidHex] = "dropped_reorg"
                    newPendingRaw.remove(entry.txidHex)
                    return@map entry
                }
                null -> Unit
            }

            var confirmedOk = true
            val rawHex = newPendingRaw[entry.txidHex]
            if (rawHex != null) {
                runCatching { Transaction.fromBytes(HexCodec.decodeStrict(rawHex)) }.getOrNull()?.let { tx ->
                    val expectsWalletOutput = tx.outputs.any { HexCodec.encode(it.addrHash) in ownedHashes }
                    if (expectsWalletOutput && entry.txidHex.lowercase() !in liveTxids) {
                        confirmedOk = false
                        newStatuses[entry.txidHex] = "dropped_reorg"
                    }
                }
            }
            newPendingRaw.remove(entry.txidHex)
            if (confirmedOk) entry.copy(confirmed = true) else entry
        }

        return wallet.copy(
            pendingSpent = newPendingSpent,
            pendingTxRaw = newPendingRaw,
            txStatuses = newStatuses,
            txHistory = newHistory,
        )
    }

    fun clearPendingSpent(wallet: WalletData): WalletData =
        wallet.copy(pendingSpent = emptySet(), pendingTxRaw = emptyMap())

    /**
     * Resolve an unused even receive address for mining WITHOUT burning new addresses across
     * restarts or template refreshes (`gui/src/wallet_store.rs::resolve_unused_mining_address`).
     * Returns `Triple(updatedWallet, keyRecord, derivedNew)`.
     */
    fun resolveUnusedMiningAddress(
        wallet: WalletData,
        isUsed: (ByteArray) -> Boolean,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Triple<WalletData, KeyRecord, Boolean> {
        val receiveKeys = wallet.keys
            .filter { !it.isChange }
            .sortedWith(compareBy<KeyRecord> { it.index == null }.thenBy { it.index ?: Long.MAX_VALUE })

        var highestUsedHd: Long? = null
        val statuses = receiveKeys.map { rec ->
            val used = isUsed(rec.addrHashBytes())
            if (used && rec.index != null) {
                highestUsedHd = maxOf(highestUsedHd ?: rec.index, rec.index)
            }
            rec to used
        }

        for ((rec, used) in statuses) {
            if (used) continue
            if (rec.index != null && highestUsedHd != null && rec.index <= highestUsedHd!!) {
                continue
            }
            return Triple(wallet, rec, false)
        }

        val (updated, fresh) = nextUnusedReceiveAddress(wallet, isUsed, backend)
        return Triple(updated, fresh, true)
    }

    /**
     * Auto-label mined receive address and coinbase outpoint (`<height>:0:0`) with
     * `"Mined block #<height>"` (preserving existing custom labels) and rotate to next unused even address.
     */
    fun rotateMiningAddressAfterBlock(
        wallet: WalletData,
        minedAddress: String,
        height: Long,
        isUsed: (ByteArray) -> Boolean,
        backend: SqisignBackend = NativeSqisignBackend,
    ): Pair<WalletData, KeyRecord> {
        var cur = wallet
        if (height > 0L) {
            val label = "Mined block #$height"
            if (cur.getLabel(minedAddress) == null) {
                cur = cur.withLabel(minedAddress, label)
            }
            val coinbaseKey = "$height:0:0"
            if (cur.getLabel(coinbaseKey) == null) {
                cur = cur.withLabel(coinbaseKey, label)
            }
        }
        val minedHash = runCatching { AddressCodec.parseAddress(minedAddress).second }.getOrNull()
        val (updated, nextRec, _) = resolveUnusedMiningAddress(
            wallet = cur,
            isUsed = { h -> (minedHash != null && minedHash.contentEquals(h)) || isUsed(h) },
            backend = backend,
        )
        return updated to nextRec
    }
}
