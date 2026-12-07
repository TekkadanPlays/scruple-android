package com.scruple.wallet.data.settings

import com.scruple.wallet.network.node.NodeProfile
import kotlinx.serialization.Serializable

/** Application visual theme preference (dark-first by default per Scruple UX spec). */
@Serializable
enum class ThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

/** Persisted RandomX solo miner preferences for Android mobile hardware guardrails. */
@Serializable
data class MinerPreferences(
    val threads: Int = DEFAULT_THREADS,
    val fullMemory: Boolean = false,
    val chargingOnly: Boolean = true,
    val pauseOnThermal: Boolean = true,
    val thermalLimitCelsius: Float = DEFAULT_THERMAL_LIMIT_C,
    val backgroundNotification: Boolean = true
) {
    companion object {
        const val DEFAULT_THREADS: Int = 2
        const val MIN_THREADS: Int = 1
        const val MAX_THREADS: Int = 64
        const val DEFAULT_THERMAL_LIMIT_C: Float = 42.0f
        const val MIN_THERMAL_LIMIT_C: Float = 35.0f
        const val MAX_THERMAL_LIMIT_C: Float = 55.0f
    }
}

/** Saved third-party or self-hosted `scruple-pool-v1` mining pool endpoint. */
@Serializable
data class SavedPoolProfile(
    val id: String,
    val name: String,
    val url: String,
    val worker: String = "android",
    val customPayoutAddress: String = "",
)

/** Complete snapshot of persisted application settings. */
data class AppSettings(
    val nodeProfiles: List<NodeProfile> = emptyList(),
    val activeNodeId: String? = null,
    val activeWalletFilename: String? = null,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val minerPreferences: MinerPreferences = MinerPreferences(),
    val savedPools: List<SavedPoolProfile> = emptyList(),
    val activePoolId: String? = null,
    val poolMiningSelected: Boolean = false,
)
