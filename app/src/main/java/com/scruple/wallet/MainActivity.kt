package com.scruple.wallet

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.scruple.wallet.data.repository.AppContainer
import com.scruple.wallet.data.settings.ThemeMode
import com.scruple.wallet.miner.pow.MemoryGuard
import com.scruple.wallet.ui.MainViewModel
import com.scruple.wallet.ui.theme.ScrupleTheme
import kotlinx.coroutines.launch

/**
 * Single-activity host for Scruple Android:
 * - Syncs edge-to-edge system bar styles to [ThemeMode]
 * - Dynamically enforces [WindowManager.LayoutParams.FLAG_SECURE] for screen-capture protection
 *   and sensitive mnemonic/passphrase sheets
 * - Requests `POST_NOTIFICATIONS` cleanly on Android 13+ when solo mining starts.
 */
class MainActivity : ComponentActivity() {

    private lateinit var mainViewModel: MainViewModel

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Permission outcome handled gracefully; ForegroundService still operates cleanly. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = (application as? ScrupleApplication)?.appContainer
            ?: AppContainer.getInstance(this)
        val memoryAssessment = MemoryGuard.assess(this)
        mainViewModel = ViewModelProvider(
            this,
            MainViewModel.Factory(container, memoryAssessment),
        )[MainViewModel::class.java]

        // Apply FLAG_SECURE immediately on launch and keep synced with ViewModel state.
        applyFlagSecure(mainViewModel.requireFlagSecure.value)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    mainViewModel.requireFlagSecure.collect { secure ->
                        applyFlagSecure(secure)
                    }
                }
                launch {
                    mainViewModel.requestNotificationPermissionEvents.collect {
                        maybeRequestNotificationPermission()
                    }
                }
            }
        }

        setContent {
            val themeMode by mainViewModel.themeMode.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkTheme = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(useDarkTheme) {
                val barStyle = if (useDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }

            ScrupleTheme(darkTheme = useDarkTheme) {
                ScrupleApp(viewModel = mainViewModel)
            }
        }
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
