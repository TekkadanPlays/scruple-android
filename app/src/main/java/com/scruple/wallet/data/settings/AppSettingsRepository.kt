package com.scruple.wallet.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val rpcUrl: String = "http://127.0.0.1:8332",
    val minerThreads: Int = 2,
    val darkTheme: Boolean = true,
)

/**
 * Application preferences & settings repository placeholder.
 */
class AppSettingsRepository {
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        _settings.value = transform(_settings.value)
    }
}
