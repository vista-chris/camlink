package studio.camlink.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import studio.camlink.AppContainer
import studio.camlink.R
import studio.camlink.ui.screens.CameraScreen
import studio.camlink.ui.screens.ConnectionsScreen
import studio.camlink.ui.screens.GalleryScreen
import studio.camlink.ui.screens.PresetsScreen
import studio.camlink.ui.screens.SettingsScreen
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.Ink
import studio.camlink.ui.theme.Panel
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary

private enum class Destination(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    Camera("camera", R.string.nav_camera, Icons.Filled.CameraAlt),
    Connections("connections", R.string.nav_connections, Icons.Filled.Link),
    Presets("presets", R.string.nav_presets, Icons.Filled.Tune),
    Gallery("gallery", R.string.nav_gallery, Icons.Filled.PhotoLibrary),
    Settings("settings", R.string.nav_settings, Icons.Filled.Settings),
}

@Composable
fun CamLinkApp(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val navigateTo: (Destination) -> Unit = { destination ->
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        // Landscape phones use a Blackmagic-style navigation rail on the right.
        val wide = maxWidth > maxHeight || maxWidth >= 1_000.dp
        val visibleDestinations = Destination.entries.filter { it != Destination.Connections }
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                NavHost(
                    navController = navController,
                    startDestination = Destination.Camera.route,
                    modifier = Modifier.weight(1f),
                ) {
                    composable(Destination.Camera.route) {
                        CameraScreen(
                            container = container,
                            onOpenConnections = { navigateTo(Destination.Connections) },
                        )
                    }
                    composable(Destination.Connections.route) {
                        ConnectionsScreen(
                            container = container,
                            onOpenCamera = { navigateTo(Destination.Camera) },
                        )
                    }
                    composable(Destination.Presets.route) {
                        PresetsScreen(container = container)
                    }
                    composable(Destination.Gallery.route) {
                        GalleryScreen(container = container)
                    }
                    composable(Destination.Settings.route) {
                        SettingsScreen(container = container)
                    }
                }

                if (!wide) {
                    NavigationBar(
                        containerColor = Panel,
                        tonalElevation = 0.dp,
                    ) {
                        visibleDestinations.forEach { destination ->
                            NavigationBarItem(
                                selected = currentRoute == destination.route,
                                onClick = { navigateTo(destination) },
                                icon = { Icon(destination.icon, contentDescription = null) },
                                label = {
                                    Text(
                                        text = stringResource(destination.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Ink,
                                    selectedTextColor = Accent,
                                    indicatorColor = Accent,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextTertiary,
                                ),
                            )
                        }
                    }
                }
            }

            if (wide) {
                NavigationRail(
                    containerColor = Panel,
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    Spacer(Modifier.weight(0.08f))
                    visibleDestinations.forEach { destination ->
                        NavigationRailItem(
                            selected = currentRoute == destination.route,
                            onClick = { navigateTo(destination) },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = { Text(stringResource(destination.labelRes)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = Ink,
                                selectedTextColor = Accent,
                                indicatorColor = Accent,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextTertiary,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
