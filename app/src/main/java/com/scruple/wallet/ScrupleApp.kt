package com.scruple.wallet

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Toll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scruple.wallet.ui.MainViewModel
import com.scruple.wallet.ui.coins.CoinsActions
import com.scruple.wallet.ui.coins.CoinsScreen
import com.scruple.wallet.ui.coins.CoinsUiState
import com.scruple.wallet.ui.components.QrScannerDialog
import com.scruple.wallet.ui.miner.MinerActions
import com.scruple.wallet.ui.miner.MinerScreen
import com.scruple.wallet.ui.miner.MinerUiState
import com.scruple.wallet.ui.node.NodeActions
import com.scruple.wallet.ui.node.NodeScreen
import com.scruple.wallet.ui.node.NodeUiState
import com.scruple.wallet.ui.theme.ScrupleStroke
import com.scruple.wallet.ui.visualizer.VisualizerActions
import com.scruple.wallet.ui.visualizer.VisualizerScreen
import com.scruple.wallet.ui.visualizer.VisualizerUiState
import com.scruple.wallet.ui.wallet.WalletActions
import com.scruple.wallet.ui.wallet.WalletScreen
import com.scruple.wallet.ui.wallet.WalletUiState

enum class ScrupleDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    WALLET("wallet", "Wallet", Icons.Outlined.AccountBalanceWallet),
    COINS("coins", "Coins", Icons.Outlined.Toll),
    MINER("miner", "Mine", Icons.Outlined.Memory),
    VISUALIZER("visualizer", "Visualizer", Icons.Outlined.Insights),
    NODE("node", "Node", Icons.Outlined.Dns),
}

/**
 * Stateful root composable binding [MainViewModel] to the 4-tab Material 3 shell,
 * clipboard events (with Android 13+ `EXTRA_IS_SENSITIVE`), and transient snackbars.
 */
@Composable
fun ScrupleApp(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val selectedDestination by viewModel.selectedDestination.collectAsStateWithLifecycle()
    val walletState by viewModel.walletUiState.collectAsStateWithLifecycle()
    val coinsState by viewModel.coinsUiState.collectAsStateWithLifecycle()
    val minerState by viewModel.minerUiState.collectAsStateWithLifecycle()
    val visualizerState by viewModel.visualizerUiState.collectAsStateWithLifecycle()
    val nodeState by viewModel.nodeUiState.collectAsStateWithLifecycle()
    val showQrScanner by viewModel.showQrScanner.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(viewModel, context) {
        viewModel.clipboardEvents.collect { event ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return@collect
            val clip = ClipData.newPlainText(event.label, event.text)
            if (event.sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            clipboard.setPrimaryClip(clip)
        }
    }

    ScrupleAppContent(
        selectedDestination = selectedDestination,
        onSelectDestination = viewModel::selectDestination,
        walletState = walletState,
        walletActions = viewModel.walletActions,
        coinsState = coinsState,
        coinsActions = viewModel.coinsActions,
        minerState = minerState,
        minerActions = viewModel.minerActions,
        visualizerState = visualizerState,
        visualizerActions = viewModel.visualizerActions,
        nodeState = nodeState,
        nodeActions = viewModel.nodeActions,
        showQrScanner = showQrScanner,
        onQrScanned = viewModel::onQrCodeScanned,
        onQrScannerDismissed = viewModel::onQrScannerDismissed,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/**
 * Stateless 4-tab Material 3 Scaffold hosting `WalletScreen`, `CoinsScreen`, `MinerScreen`,
 * and `NodeScreen` with cohesive hairline bottom navigation and snackbar feedback.
 */
@Composable
fun ScrupleAppContent(
    selectedDestination: ScrupleDestination = ScrupleDestination.WALLET,
    onSelectDestination: (ScrupleDestination) -> Unit = {},
    walletState: WalletUiState = WalletUiState(),
    walletActions: WalletActions = WalletActions.NoOp,
    coinsState: CoinsUiState = CoinsUiState(),
    coinsActions: CoinsActions = CoinsActions.NoOp,
    minerState: MinerUiState = MinerUiState(),
    minerActions: MinerActions = MinerActions(),
    visualizerState: VisualizerUiState = VisualizerUiState(),
    visualizerActions: VisualizerActions = VisualizerActions(),
    nodeState: NodeUiState = NodeUiState(),
    nodeActions: NodeActions = NodeActions(),
    showQrScanner: Boolean = false,
    onQrScanned: (String) -> Unit = {},
    onQrScannerDismissed: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            Column {
                HorizontalDivider(
                    thickness = ScrupleStroke.hairline,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    ScrupleDestination.entries.forEach { destination ->
                        val selected = selectedDestination == destination
                        NavigationBarItem(
                            selected = selected,
                            onClick = { onSelectDestination(destination) },
                            icon = {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = destination.label,
                                )
                            },
                            label = {
                                Text(
                                    text = destination.label,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            ),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when (selectedDestination) {
            ScrupleDestination.WALLET -> WalletScreen(
                state = walletState,
                actions = walletActions,
                modifier = contentModifier,
            )
            ScrupleDestination.COINS -> CoinsScreen(
                state = coinsState,
                actions = coinsActions,
                modifier = contentModifier,
            )
            ScrupleDestination.MINER -> MinerScreen(
                state = minerState,
                actions = minerActions,
                modifier = contentModifier,
            )
            ScrupleDestination.VISUALIZER -> VisualizerScreen(
                state = visualizerState,
                actions = visualizerActions,
                modifier = contentModifier,
            )
            ScrupleDestination.NODE -> NodeScreen(
                state = nodeState,
                actions = nodeActions,
                modifier = contentModifier,
            )
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            onScanned = onQrScanned,
            onDismiss = onQrScannerDismissed,
        )
    }
}
