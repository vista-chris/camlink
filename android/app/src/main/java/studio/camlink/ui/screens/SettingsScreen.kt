package studio.camlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import studio.camlink.AppContainer
import studio.camlink.BuildConfig
import studio.camlink.camera.FrameRates
import studio.camlink.camera.Resolutions
import studio.camlink.ui.components.LabeledValue
import studio.camlink.ui.components.ScreenHeader
import studio.camlink.ui.components.SectionHeader
import studio.camlink.ui.components.SettingToggle
import studio.camlink.ui.components.StudioCard
import studio.camlink.ui.components.StudioChip
import studio.camlink.ui.components.WarningBanner
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary
import studio.camlink.ui.viewmodel.SettingsViewModel
import studio.camlink.util.rememberPermissionController

@Composable
fun SettingsScreen(container: AppContainer) {
    val viewModel: SettingsViewModel = viewModel()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val camera by viewModel.camera.collectAsStateWithLifecycle()
    val hdmi by viewModel.hdmi.collectAsStateWithLifecycle()
    val ndi by viewModel.ndi.collectAsStateWithLifecycle()
    val permissions = rememberPermissionController()

    Box(Modifier.fillMaxSize().background(studio.camlink.ui.theme.Ink)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenHeader(
                title = "Settings",
                subtitle = "Camera defaults, overlays and permissions",
                trailing = {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextTertiary,
                    )
                },
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    StudioCard {
                        SectionHeader(
                            title = "Video",
                            subtitle = "Camera defaults; direct mode follows this resolution and frame rate",
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("Resolution", style = MaterialTheme.typography.labelMedium, color = TextTertiary)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Resolutions.all.forEach { resolution ->
                                StudioChip(
                                    text = resolution.label,
                                    selected = settings.defaultResolutionId == resolution.id,
                                    onClick = { viewModel.setResolution(resolution.id) },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Frame rate", style = MaterialTheme.typography.labelMedium, color = TextTertiary)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FrameRates.all.forEach { fps ->
                                StudioChip(
                                    text = "$fps",
                                    selected = settings.defaultFps == fps,
                                    onClick = { viewModel.setFps(fps) },
                                )
                            }
                        }
                        SettingToggle(
                            title = "Prefer front camera",
                            description = "Selects the first front lens when the camera starts.",
                            checked = settings.preferFrontCamera,
                            onCheckedChange = viewModel::setPreferFrontCamera,
                        )
                    }
                }

                item {
                    StudioCard {
                        SectionHeader(title = "Overlays", subtitle = "Viewfinder only; never burned into the camera link")
                        SettingToggle(
                            title = "Rule-of-thirds grid",
                            checked = settings.gridEnabled,
                            onCheckedChange = viewModel::setGridEnabled,
                        )
                        SettingToggle(
                            title = "Action-safe area",
                            checked = settings.safeAreaEnabled,
                            onCheckedChange = viewModel::setSafeAreaEnabled,
                        )
                        SettingToggle(
                            title = "Horizon level",
                            checked = settings.levelEnabled,
                            onCheckedChange = viewModel::setLevelEnabled,
                        )
                    }
                }

                item {
                    StudioCard {
                        SectionHeader(title = "Camera capabilities")
                        Spacer(Modifier.height(8.dp))
                        LabeledValue("Hardware level", camera.capabilities.hardwareLevel)
                        Spacer(Modifier.height(6.dp))
                        LabeledValue(
                            "Zoom",
                            "${camera.capabilities.minZoom}× – ${camera.capabilities.maxZoom}×",
                        )
                        Spacer(Modifier.height(6.dp))
                        LabeledValue(
                            "Torch",
                            if (camera.capabilities.hasFlash) "Available" else "Not available",
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Unsupported hardware controls stay visible but disabled. CamLink never simulates " +
                                "optical zoom, LOG or exposure values.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary,
                        )
                    }
                }

                item {
                    StudioCard {
                        SectionHeader(
                            title = "Permissions",
                            subtitle = "Runtime grants used by capture and the gallery",
                        )
                        Spacer(Modifier.height(8.dp))
                        PermissionRow(
                            title = "Camera",
                            granted = permissions.cameraGranted,
                            onRequest = { permissions.request(listOf(studio.camlink.util.AppPermissions.camera)) },
                        )
                        PermissionRow(
                            title = "Microphone",
                            granted = permissions.microphoneGranted,
                            onRequest = { permissions.requestCameraAndMicrophone() },
                        )
                        PermissionRow(
                            title = "Photos",
                            granted = permissions.galleryGranted,
                            onRequest = { permissions.requestGallery() },
                        )
                    }
                }

                item {
                    StudioCard {
                        SectionHeader(
                            title = "Outputs",
                            subtitle = "Clean HDMI uses the direct camera frames; NDI needs the official SDK",
                        )
                        SettingToggle(
                            title = "HDMI clean output",
                            description = "Renders the camera on the first external Presentation display with no app UI.",
                            checked = settings.hdmiEnabled,
                            onCheckedChange = viewModel::setHdmiEnabled,
                        )
                        Spacer(Modifier.height(6.dp))
                        LabeledValue(
                            "HDMI status",
                            when {
                                hdmi.presenting -> "Presenting on ${hdmi.displays.size} display(s)"
                                hdmi.enabled && hdmi.displayConnected -> "Display connected; waiting for frames"
                                hdmi.enabled -> "Armed; no Presentation display connected"
                                else -> "Off"
                            },
                            valueColor = if (hdmi.presenting) studio.camlink.ui.theme.Success else TextSecondary,
                        )
                        hdmi.note?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall, color = TextTertiary)
                        }
                        Spacer(Modifier.height(14.dp))
                        SettingToggle(
                            title = "NDI output",
                            description = if (ndi.available) {
                                "Starts the compiled NDI sender."
                            } else {
                                "NDI SDK not installed in this build."
                            },
                            checked = ndi.enabled,
                            onCheckedChange = viewModel::setNdiEnabled,
                            enabled = ndi.available,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            ndi.headline,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ndi.available) TextSecondary else TextTertiary,
                        )
                        if (!ndi.available) {
                            Spacer(Modifier.height(8.dp))
                            WarningBanner("NDI SDK not installed. This app never simulates an NDI source.")
                        }
                    }
                }

                item {
                    StudioCard {
                        SectionHeader(title = "About")
                        Spacer(Modifier.height(8.dp))
                        LabeledValue("Version", BuildConfig.VERSION_NAME)
                        Spacer(Modifier.height(6.dp))
                        LabeledValue("Camera transport", "H.264/WebRTC over local Wi-Fi")
                        Spacer(Modifier.height(6.dp))
                        LabeledValue("Computer server", "Not required")
                        Spacer(Modifier.height(6.dp))
                        LabeledValue("NDI compiled", if (BuildConfig.NDI_ENABLED) "Yes" else "No")
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "CamLink serves the camera page directly from this phone. OBS opens the " +
                                "copied link; no npm process or cloud account is involved.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(title: String, granted: Boolean, onRequest: () -> Unit) {
    Row(
        modifier = Modifier.padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(
                if (granted) "Granted" else "Not granted",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) studio.camlink.ui.theme.Success else TextTertiary,
            )
        }
        if (!granted) {
            OutlinedButton(
                onClick = onRequest,
                shape = RoundedCornerShape(10.dp),
            ) { Text("Allow", color = Accent) }
        }
    }
}
