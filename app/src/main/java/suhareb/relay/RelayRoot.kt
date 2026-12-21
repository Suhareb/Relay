package suhareb.relay

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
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
import suhareb.relay.core.designsystem.LocalHaptics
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
    CONNECT("connect", "Connect", null)
}

private fun routeIndex(route: String?): Int = when (route) {
    "home" -> 0
    "devices" -> 1
    "stats" -> 2
    "settings" -> 3
    else -> -1
}

@Composable
fun RelayRoot() {
    val nav = rememberNavController()
    val haptics = LocalHaptics.current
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
                                haptics.tick()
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
                enterTransition = {
                    val from = routeIndex(initialState.destination.route)
                    val to = routeIndex(targetState.destination.route)
                    val tabs = from >= 0 && to >= 0
                    val dir = if (tabs && to < from) AnimatedContentTransitionScope.SlideDirection.Right
                    else AnimatedContentTransitionScope.SlideDirection.Left
                    slideIntoContainer(dir, tween(320, easing = FastOutSlowInEasing), initialOffset = { if (tabs) it / 5 else it / 3 }) +
                        fadeIn(tween(260))
                },
                exitTransition = {
                    val from = routeIndex(initialState.destination.route)
                    val to = routeIndex(targetState.destination.route)
                    val tabs = from >= 0 && to >= 0
                    val dir = if (tabs && to < from) AnimatedContentTransitionScope.SlideDirection.Right
                    else AnimatedContentTransitionScope.SlideDirection.Left
                    slideOutOfContainer(dir, tween(260, easing = FastOutSlowInEasing), targetOffset = { if (tabs) it / 5 else it / 6 }) +
                        fadeOut(tween(180))
                },
                popEnterTransition = {
                    slideIntoContainer(
                        AnimatedContentTransitionScope.SlideDirection.Right, tween(320, easing = FastOutSlowInEasing),
                        initialOffset = { it / 6 }
                    ) + fadeIn(tween(260))
                },
                popExitTransition = {
                    slideOutOfContainer(
                        AnimatedContentTransitionScope.SlideDirection.Right, tween(260, easing = FastOutSlowInEasing),
                        targetOffset = { it / 3 }
                    ) + fadeOut(tween(180))
                }
            ) {
                composable(Dest.HOME.route) {
                    HomeScreen(
                        onOpenConnect = { nav.navigate(Dest.CONNECT.route) { launchSingleTop = true } }
                    )
                }
                composable(Dest.DEVICES.route) { DevicesScreen() }
                composable(Dest.STATS.route) { StatisticsScreen() }
                composable(Dest.SETTINGS.route) { SettingsScreen() }
                composable(Dest.CONNECT.route) { ConnectScreen(onBack = { nav.popBackStack() }) }
            }
        }
    }
}
