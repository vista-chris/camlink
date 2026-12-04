package studio.camlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import studio.camlink.AppContainer
import studio.camlink.ui.components.ScreenHeader
import studio.camlink.ui.components.SectionHeader
import studio.camlink.ui.components.StudioCard
import studio.camlink.ui.components.copyToClipboard
import studio.camlink.ui.theme.Ink
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.viewmodel.ConnectionsViewModel
import studio.camlink.util.AppPermissions
import studio.camlink.util.rememberPermissionController

@Composable
fun ConnectionsScreen(container: AppContainer, onOpenCamera: () -> Unit) {
    val viewModel: ConnectionsViewModel = viewModel()
    val direct by viewModel.direct.collectAsStateWithLifecycle()
    val permissions = rememberPermissionController()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(Ink)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenHeader(
                title = "Camera link",
                subtitle = "Phone-hosted OBS source. No computer server.",
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    DirectModeCard(
                        state = direct,
                        cameraReady = permissions.cameraGranted,
                        onStart = {
                            if (!permissions.cameraGranted) {
                                permissions.request(listOf(AppPermissions.camera))
                                scope.launch { snackbar.showSnackbar("Allow camera access, then start the camera link") }
                            } else {
                                viewModel.startDirect()
                            }
                        },
                        onStop = viewModel::stopDirect,
                        onCopy = { url ->
                            copyToClipboard(context, url, "CamLink camera link")
                            scope.launch { snackbar.showSnackbar("OBS camera link copied") }
                        },
                        onOpenCamera = onOpenCamera,
                    )
                }

                item {
                    StudioCard {
                        SectionHeader(
                            title = "Add to OBS",
                            subtitle = "One Browser Source, no plugin or PC server",
                        )
                        Spacer(Modifier.height(10.dp))
                        StepRow("1", "Start the camera link above and copy the URL.")
                        StepRow("2", "In OBS choose Sources → + → Browser.")
                        StepRow("3", "Paste the URL and set 1920×1080.")
                        StepRow("4", "Keep CamLink running; stop it from the notification when finished.")
                    }
                }

                item {
                    StudioCard {
                        SectionHeader(
                            title = "Network",
                            subtitle = "The phone is the camera server",
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "OBS and the phone must be on the same Wi-Fi/LAN. The link uses a private random token and " +
                                "works over plain HTTP inside your network. Guest Wi-Fi with client isolation will block it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
            }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(16.dp),
        )
    }
}

@Composable
private fun StepRow(number: String, text: String) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(
            number,
            style = MaterialTheme.typography.labelSmall,
            color = studio.camlink.ui.theme.Accent,
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
        )
    }
}
