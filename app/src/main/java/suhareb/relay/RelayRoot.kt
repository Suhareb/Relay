package suhareb.relay

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import suhareb.relay.feature.client.ClientScreen
import suhareb.relay.feature.connections.ConnectScreen
import suhareb.relay.feature.devices.DevicesScreen
import suhareb.relay.feature.home.HomeScreen
import suhareb.relay.feature.settings.SettingsScreen
import suhareb.relay.feature.statistics.StatisticsScreen

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

private enum class Dest(val route: String, val label: String, val icon: ImageVector?) {
    HOME("home", "Home", Icons.Rounded.Home),
    DEVICES("devices", "Devices", Icons.Rounded.Devices),
    STATS("stats", "Statistics", Icons.Rounded.BarChart),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings),
    CONNECT("connect", "Connect", null),
    CLIENT("client", "Receive", null)
}

@Composable
fun RelayRoot() {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val tabs = Dest.entries.filter { it.icon != null }
    val showBar = tabs.any { t -> backStack?.destination?.hierarchy?.any { it.route == t.route } == true }

    Scaffold(
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    tabs.forEach { dest ->
                        NavigationBarItem(
                            modifier = Modifier.testTag("nav_${dest.route}"),
                            selected = backStack?.destination?.hierarchy?.any { it.route == dest.route } == true,
                            onClick = {
                                nav.navigate(dest.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(dest.icon!!, contentDescription = null) },
                            label = { Text(dest.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            NavHost(
                navController = nav,
                startDestination = Dest.HOME.route,
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
                enterTransition = { fadeIn(tween(200)) },
                exitTransition = { fadeOut(tween(120)) },
                popEnterTransition = { fadeIn(tween(200)) },
                popExitTransition = { fadeOut(tween(120)) }
            ) {
                composable(Dest.HOME.route) {
                    HomeScreen(
                        onOpenSettings = { nav.navigate(Dest.SETTINGS.route) { launchSingleTop = true } },
                        onOpenConnect = { nav.navigate(Dest.CONNECT.route) { launchSingleTop = true } },
                        onOpenClient = { nav.navigate(Dest.CLIENT.route) { launchSingleTop = true } }
                    )
                }
                composable(Dest.DEVICES.route) { DevicesScreen() }
                composable(Dest.STATS.route) { StatisticsScreen() }
                composable(Dest.SETTINGS.route) { SettingsScreen() }
                composable(Dest.CONNECT.route) { ConnectScreen(onBack = { nav.popBackStack() }) }
                composable(Dest.CLIENT.route) { ClientScreen(onBack = { nav.popBackStack() }) }
            }
        }
    }
}
