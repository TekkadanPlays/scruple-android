package com.scruple.wallet.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.scruple.wallet.network.node.NodeProfile
import com.scruple.wallet.network.node.NodeProfileStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Persists Scruple Android application settings via AndroidX DataStore Preferences:
 * - Saved node profiles (`List<NodeProfile>`) and active node ID
 * - Active wallet filename
 * - Theme mode (`DARK`, `LIGHT`, `SYSTEM`)
 * - Solo miner preferences (threads, full-memory toggle, charging-only guard, thermal limit,
 *   background foreground-service notification).
 *
 * Also implements [NodeProfileStore] so [com.scruple.wallet.network.node.NodeManager] can persist
 * profile changes directly.
 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val json: Json = DEFAULT_JSON
) : NodeProfileStore {

    /** Reactive stream of all persisted application settings. */
    val settings: Flow<AppSettings> = dataStore.data
        .catch { err ->
            if (err is IOException) {
                emit(emptyPreferences())
            } else {
                throw err
            }
        }
        .map { prefs -> mapPreferences(prefs) }

    val nodeProfilesFlow: Flow<List<NodeProfile>> = settings.map { it.nodeProfiles }
    val activeNodeIdFlow: Flow<String?> = settings.map { it.activeNodeId }
    val activeWalletFilenameFlow: Flow<String?> = settings.map { it.activeWalletFilename }
    val themeModeFlow: Flow<ThemeMode> = settings.map { it.themeMode }
    val minerPreferencesFlow: Flow<MinerPreferences> = settings.map { it.minerPreferences }

    /** Reads the current [AppSettings] snapshot once. */
    suspend fun getSettings(): AppSettings = settings.first()

    // -----------------------------------------------------------------------
    // Node Profiles & Active Node (NodeProfileStore)
    // -----------------------------------------------------------------------

    override suspend fun loadNodeProfiles(): List<NodeProfile> = getSettings().nodeProfiles

    override suspend fun loadActiveNodeId(): String? = getSettings().activeNodeId

    override suspend fun saveNodeProfiles(profiles: List<NodeProfile>, activeNodeId: String?) {
        val encoded = json.encodeToString(ListSerializer(NodeProfile.serializer()), profiles)
        dataStore.edit { prefs ->
            prefs[KEY_NODE_PROFILES_JSON] = encoded
            if (activeNodeId.isNullOrBlank()) {
                prefs.remove(KEY_ACTIVE_NODE_ID)
            } else {
                prefs[KEY_ACTIVE_NODE_ID] = activeNodeId
            }
        }
    }

    suspend fun setActiveNodeId(nodeId: String?) {
        dataStore.edit { prefs ->
            if (nodeId.isNullOrBlank()) {
                prefs.remove(KEY_ACTIVE_NODE_ID)
            } else {
                prefs[KEY_ACTIVE_NODE_ID] = nodeId
            }
        }
    }

    // -----------------------------------------------------------------------
    // Active Wallet Filename
    // -----------------------------------------------------------------------

    suspend fun setActiveWalletFilename(filename: String?) {
        dataStore.edit { prefs ->
            if (filename.isNullOrBlank()) {
                prefs.remove(KEY_ACTIVE_WALLET_FILENAME)
            } else {
                prefs[KEY_ACTIVE_WALLET_FILENAME] = filename.trim()
            }
        }
    }

    // -----------------------------------------------------------------------
    // Theme Mode
    // -----------------------------------------------------------------------

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.name
        }
    }

    // -----------------------------------------------------------------------
    // Miner Preferences
    // -----------------------------------------------------------------------

    suspend fun updateMinerPreferences(preferences: MinerPreferences) {
        dataStore.edit { prefs ->
            prefs[KEY_MINER_THREADS] = preferences.threads.coerceIn(
                MinerPreferences.MIN_THREADS,
                MinerPreferences.MAX_THREADS
            )
            prefs[KEY_MINER_FULL_MEMORY] = preferences.fullMemory
            prefs[KEY_MINER_CHARGING_ONLY] = preferences.chargingOnly
            prefs[KEY_MINER_PAUSE_ON_THERMAL] = preferences.pauseOnThermal
            prefs[KEY_MINER_THERMAL_LIMIT_C] = preferences.thermalLimitCelsius.coerceIn(
                MinerPreferences.MIN_THERMAL_LIMIT_C,
                MinerPreferences.MAX_THERMAL_LIMIT_C
            )
            prefs[KEY_MINER_BACKGROUND_NOTIFICATION] = preferences.backgroundNotification
        }
    }

    suspend fun updateMinerPreferences(transform: (MinerPreferences) -> MinerPreferences) {
        val current = getSettings().minerPreferences
        updateMinerPreferences(transform(current))
    }

    suspend fun setMinerThreads(threads: Int) = updateMinerPreferences { it.copy(threads = threads) }

    suspend fun setMinerFullMemory(enabled: Boolean) = updateMinerPreferences { it.copy(fullMemory = enabled) }

    suspend fun setMinerChargingOnly(enabled: Boolean) = updateMinerPreferences { it.copy(chargingOnly = enabled) }

    suspend fun setMinerThermalLimit(celsius: Float, pauseOnThermal: Boolean = true) =
        updateMinerPreferences {
            it.copy(
                thermalLimitCelsius = celsius,
                pauseOnThermal = pauseOnThermal
            )
        }

    suspend fun setMinerBackgroundNotification(enabled: Boolean) =
        updateMinerPreferences { it.copy(backgroundNotification = enabled) }

    // -----------------------------------------------------------------------
    // Pool Profiles & Mining Mode
    // -----------------------------------------------------------------------

    suspend fun savePoolProfiles(
        pools: List<SavedPoolProfile>,
        activePoolId: String?,
        poolMiningSelected: Boolean? = null,
    ) {
        val encoded = json.encodeToString(ListSerializer(SavedPoolProfile.serializer()), pools)
        dataStore.edit { prefs ->
            prefs[KEY_SAVED_POOLS_JSON] = encoded
            if (activePoolId.isNullOrBlank()) {
                prefs.remove(KEY_ACTIVE_POOL_ID)
            } else {
                prefs[KEY_ACTIVE_POOL_ID] = activePoolId
            }
            if (poolMiningSelected != null) {
                prefs[KEY_POOL_MINING_SELECTED] = poolMiningSelected
            }
        }
    }

    suspend fun setActivePoolId(poolId: String?) {
        dataStore.edit { prefs ->
            if (poolId.isNullOrBlank()) {
                prefs.remove(KEY_ACTIVE_POOL_ID)
            } else {
                prefs[KEY_ACTIVE_POOL_ID] = poolId
            }
        }
    }

    suspend fun setPoolMiningSelected(selected: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_POOL_MINING_SELECTED] = selected
        }
    }

    // -----------------------------------------------------------------------
    // Internal Mapping
    // -----------------------------------------------------------------------

    private fun mapPreferences(prefs: Preferences): AppSettings {
        val profilesJson = prefs[KEY_NODE_PROFILES_JSON]
        val profiles = if (profilesJson.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching {
                json.decodeFromString(ListSerializer(NodeProfile.serializer()), profilesJson)
            }.getOrDefault(emptyList())
        }

        val themeMode = prefs[KEY_THEME_MODE]?.let { raw ->
            runCatching { ThemeMode.valueOf(raw) }.getOrNull()
        } ?: ThemeMode.DARK

        val minerPrefs = MinerPreferences(
            threads = (prefs[KEY_MINER_THREADS] ?: MinerPreferences.DEFAULT_THREADS)
                .coerceIn(MinerPreferences.MIN_THREADS, MinerPreferences.MAX_THREADS),
            fullMemory = prefs[KEY_MINER_FULL_MEMORY] ?: false,
            chargingOnly = prefs[KEY_MINER_CHARGING_ONLY] ?: true,
            pauseOnThermal = prefs[KEY_MINER_PAUSE_ON_THERMAL] ?: true,
            thermalLimitCelsius = (prefs[KEY_MINER_THERMAL_LIMIT_C] ?: MinerPreferences.DEFAULT_THERMAL_LIMIT_C)
                .coerceIn(MinerPreferences.MIN_THERMAL_LIMIT_C, MinerPreferences.MAX_THERMAL_LIMIT_C),
            backgroundNotification = prefs[KEY_MINER_BACKGROUND_NOTIFICATION] ?: true
        )

        val savedPoolsJson = prefs[KEY_SAVED_POOLS_JSON]
        val savedPools = if (savedPoolsJson.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching {
                json.decodeFromString(ListSerializer(SavedPoolProfile.serializer()), savedPoolsJson)
            }.getOrDefault(emptyList())
        }

        return AppSettings(
            nodeProfiles = profiles,
            activeNodeId = prefs[KEY_ACTIVE_NODE_ID],
            activeWalletFilename = prefs[KEY_ACTIVE_WALLET_FILENAME],
            themeMode = themeMode,
            minerPreferences = minerPrefs,
            savedPools = savedPools,
            activePoolId = prefs[KEY_ACTIVE_POOL_ID],
            poolMiningSelected = prefs[KEY_POOL_MINING_SELECTED] ?: false,
        )
    }

    companion object {
        private const val DATASTORE_FILE_NAME = "scruple_settings"

        private val KEY_NODE_PROFILES_JSON = stringPreferencesKey("node_profiles_json")
        private val KEY_ACTIVE_NODE_ID = stringPreferencesKey("active_node_id")
        private val KEY_ACTIVE_WALLET_FILENAME = stringPreferencesKey("active_wallet_filename")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")

        private val KEY_MINER_THREADS = intPreferencesKey("miner_threads")
        private val KEY_MINER_FULL_MEMORY = booleanPreferencesKey("miner_full_memory")
        private val KEY_MINER_CHARGING_ONLY = booleanPreferencesKey("miner_charging_only")
        private val KEY_MINER_PAUSE_ON_THERMAL = booleanPreferencesKey("miner_pause_on_thermal")
        private val KEY_MINER_THERMAL_LIMIT_C = floatPreferencesKey("miner_thermal_limit_c")
        private val KEY_MINER_BACKGROUND_NOTIFICATION = booleanPreferencesKey("miner_background_notification")
        private val KEY_SAVED_POOLS_JSON = stringPreferencesKey("saved_pools_json")
        private val KEY_ACTIVE_POOL_ID = stringPreferencesKey("active_pool_id")
        private val KEY_POOL_MINING_SELECTED = booleanPreferencesKey("pool_mining_selected")

        private val DEFAULT_JSON: Json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun create(context: Context): SettingsRepository {
            val appContext = context.applicationContext
            val store = PreferenceDataStoreFactory.create(
                produceFile = { appContext.preferencesDataStoreFile(DATASTORE_FILE_NAME) }
            )
            return SettingsRepository(store)
        }
    }
}
