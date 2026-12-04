package studio.camlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import studio.camlink.camera.CameraState
import studio.camlink.camera.DynamicRangeProfile
import studio.camlink.camera.FocusMode
import studio.camlink.camera.FrameRates
import studio.camlink.camera.Resolutions
import studio.camlink.camera.WhiteBalanceMode
import studio.camlink.data.AppSettings
import studio.camlink.ui.components.LabeledValue
import studio.camlink.ui.components.SettingToggle
import studio.camlink.ui.components.StudioChip
import studio.camlink.ui.components.WarningBanner
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.PanelElevated
import studio.camlink.ui.theme.StrokeSoft
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary
import studio.camlink.ui.viewmodel.CameraViewModel
import studio.camlink.util.Formatters
import kotlin.math.roundToInt

/**
 * All lens/format/color controls in one reusable panel. It is rendered in a
 * bottom sheet on phones and docked as a side panel on tablets.
 */
@Composable
fun CameraControlsContent(
    state: CameraState,
    settings: AppSettings,
    viewModel: CameraViewModel,
    modifier: Modifier = Modifier,
) {
    val capabilities = state.capabilities
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Camera controls",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
        )
        Text(
            text = "Controls are listed only when the selected lens reports them.",
            style = MaterialTheme.typography.bodySmall,
            color = TextTertiary,
        )
        Spacer(Modifier.height(8.dp))

        ControlsSection("Lens") {
            if (capabilities.lenses.isEmpty()) {
                SectionNote("No lenses reported yet.")
            } else {
                ChipRow {
                    capabilities.lenses.forEach { lens ->
                        StudioChip(
                            text = lens.label,
                            selected = state.lens?.cameraId == lens.cameraId,
                            onClick = { viewModel.setLens(lens.cameraId) },
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("Format & frame rate") {
            ChipRow {
                Resolutions.all.forEach { resolution ->
                    val supported = capabilities.analysisSizes.isEmpty() ||
                        capabilities.supportsResolution(resolution.width, resolution.height)
                    StudioChip(
                        text = resolution.label,
                        selected = state.resolution.width == resolution.width &&
                            state.resolution.height == resolution.height,
                        enabled = supported,
                        onClick = { viewModel.setResolution(resolution) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            if (capabilities.fpsOptions.isEmpty()) {
                SectionNote("This camera does not report frame-rate ranges; CameraX chooses the closest rate.")
            } else {
                ChipRow {
                    capabilities.fpsOptions.forEach { fps ->
                        StudioChip(
                            text = "$fps fps",
                            selected = state.fps == fps,
                            onClick = { viewModel.setFps(fps) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Streaming ${Formatters.dimensions(state.resolution.width, state.resolution.height)} · " +
                    "${state.fps} fps · measured ${Formatters.fps(state.measuredFps)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("Focus") {
            if (capabilities.focusModes.isEmpty()) {
                SectionNote("Focus modes were not reported by this camera.")
            } else {
                ChipRow {
                    capabilities.focusModes.forEach { mode ->
                        StudioChip(
                            text = mode.label,
                            selected = state.focusMode == mode,
                            onClick = { viewModel.setFocusMode(mode) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            SectionNote("Tap the viewfinder to run AF + AE metering at that point.")
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("White balance") {
            if (capabilities.whiteBalanceModes.isEmpty()) {
                SectionNote("White-balance modes were not reported by this camera.")
            } else {
                ChipRow {
                    capabilities.whiteBalanceModes.forEach { mode ->
                        StudioChip(
                            text = mode.label,
                            selected = state.whiteBalanceMode == mode,
                            onClick = { viewModel.setWhiteBalance(mode) },
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("Exposure") {
            val range = capabilities.exposureRange
            if (range == null) {
                SectionNote("Exposure compensation is not reported by this lens.")
            } else {
                ChipRow {
                    StudioChip(
                        text = "Auto",
                        selected = state.exposureMode ==
                            studio.camlink.camera.ExposureMode.AUTO,
                        onClick = {
                            viewModel.setExposureMode(studio.camlink.camera.ExposureMode.AUTO)
                        },
                    )
                    StudioChip(
                        text = "Locked",
                        selected = state.exposureMode ==
                            studio.camlink.camera.ExposureMode.LOCKED,
                        onClick = {
                            viewModel.setExposureMode(studio.camlink.camera.ExposureMode.LOCKED)
                        },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Compensation ${Formatters.ev(state.exposureEv)} " +
                        "(index ${state.exposureIndex} of ${range.first}…${range.last})",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                Slider(
                    value = state.exposureIndex.toFloat(),
                    onValueChange = { viewModel.setExposureCompensation(it.roundToInt()) },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    steps = (range.last - range.first - 1).coerceAtLeast(0),
                    colors = SliderDefaults.colors(
                        thumbColor = Accent,
                        activeTrackColor = Accent,
                        inactiveTrackColor = PanelElevated,
                    ),
                )
            }
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("Color, HDR & LOG") {
            val profiles = capabilities.dynamicRangeProfiles.ifEmpty {
                listOf(DynamicRangeProfile.STANDARD)
            }
            SectionNote(
                "Reported: " + profiles.joinToString(" · ") { it.label },
            )
            if (profiles.any { it != DynamicRangeProfile.STANDARD }) {
                Spacer(Modifier.height(6.dp))
                WarningBanner(
                    "Camera2 reports 10-bit HDR/HLG on this lens. The OBS MJPEG pipeline is " +
                        "8-bit SDR, so HDR is informational only and is never passed off as streamed HDR.",
                )
            }
            Spacer(Modifier.height(6.dp))
            LabeledValue("LOG capture", "Unavailable")
            SectionNote(
                "Android Camera2 does not expose a native log transfer curve to third-party " +
                    "apps. CamLink will not simulate LOG. A flat monitoring view, if added, " +
                    "would be labeled 'Flat preview (not LOG)'.",
            )
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("Overlays") {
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
                description = "Uses the accelerometer and accounts for screen rotation.",
            )
        }

        HorizontalDivider(color = StrokeSoft)

        ControlsSection("Capabilities") {
            LabeledValue("Camera hardware level", capabilities.hardwareLevel)
            Spacer(Modifier.height(6.dp))
            LabeledValue(
                "Zoom range",
                "${Formatters.zoom(capabilities.minZoom)} – ${Formatters.zoom(capabilities.maxZoom)}",
            )
            Spacer(Modifier.height(6.dp))
            LabeledValue("Analysis sizes reported", capabilities.analysisSizes.size.toString())
            Spacer(Modifier.height(6.dp))
            LabeledValue("JPEG still sizes reported", capabilities.jpegSizes.size.toString())
            Spacer(Modifier.height(6.dp))
            LabeledValue(
                "Physical camera IDs on lens",
                state.lens?.physicalCameraIds?.size?.toString() ?: "0",
            )
            Spacer(Modifier.height(6.dp))
            LabeledValue(
                "Torch",
                if (capabilities.hasFlash) "Available" else "Not present",
            )
        }
    }
}

@Composable
private fun ControlsSection(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary,
        )
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

@Composable
private fun SectionNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
    )
}
