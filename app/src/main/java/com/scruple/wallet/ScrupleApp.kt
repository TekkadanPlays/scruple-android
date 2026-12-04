package com.scruple.wallet

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Toll
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.scruple.wallet.ui.coins.CoinsScreen
import com.scruple.wallet.ui.miner.MinerScreen
import com.scruple.wallet.ui.node.NodeScreen
import com.scruple.wallet.ui.wallet.WalletScreen

enum class ScrupleDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    WALLET("wallet", "Wallet", Icons.Outlined.AccountBalanceWallet),
    COINS("coins", "Coins", Icons.Outlined.Toll),
    MINER("miner", "Miner", Icons.Outlined.Memory),
    NODE("node", "Node", Icons.Outlined.Dns),
}

@Composable
fun ScrupleApp(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                ScrupleDestination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = destination.label,
                            )
                        },
                        label = { Text(destination.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = ScrupleDestination.WALLET.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(ScrupleDestination.WALLET.route) { WalletScreen() }
            composable(ScrupleDestination.COINS.route) { CoinsScreen() }
            composable(ScrupleDestination.MINER.route) { MinerScreen() }
            composable(ScrupleDestination.NODE.route) { NodeScreen() }
        }
    }
}
