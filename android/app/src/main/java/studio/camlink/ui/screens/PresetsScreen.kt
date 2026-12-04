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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.collect
import studio.camlink.AppContainer
import studio.camlink.camera.Resolutions
import studio.camlink.data.CameraPreset
import studio.camlink.ui.components.ScreenHeader
import studio.camlink.ui.components.StudioChip
import studio.camlink.ui.components.StudioCard
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.Ink
import studio.camlink.ui.theme.PanelElevated
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary
import studio.camlink.ui.theme.LiveRed
import studio.camlink.ui.viewmodel.PresetsViewModel
import studio.camlink.util.Formatters

@Composable
fun PresetsScreen(container: AppContainer) {
    val viewModel: PresetsViewModel = viewModel()
    val presets by viewModel.presets.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showSaveDialog by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbar.showSnackbar(it) }
    }

    val builtIn = presets.filter { it.builtIn }
    val custom = presets.filterNot { it.builtIn }

    Box(Modifier.fillMaxSize().background(studio.camlink.ui.theme.Ink)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenHeader(
                title = "Presets",
                subtitle = "Complete camera, audio and session configurations",
                trailing = {
                    Button(
                        onClick = { showSaveDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.height(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save current")
                    }
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        "BUILT-IN",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary,
                    )
                }
                items(builtIn, key = { it.id }) { preset ->
                    PresetCard(
                        preset = preset,
                        onApply = { viewModel.apply(preset) },
                        onDelete = null,
                    )
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "SAVED ON THIS DEVICE",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary,
                    )
                }
                if (custom.isEmpty()) {
                    item {
                        StudioCard {
                            Text(
                                "No saved presets yet. Configure the camera, then tap Save current.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                    }
                } else {
                    items(custom, key = { it.id }) { preset ->
                        PresetCard(
                            preset = preset,
                            onApply = { viewModel.apply(preset) },
                            onDelete = { viewModel.delete(preset) },
                        )
                    }
                }
            }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save current setup", color = TextPrimary) },
            text = {
                Column {
                    Text(
                        "Stores the current resolution, frame rate, bitrate, audio and session defaults. " +
                            "Passwords are never stored.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = saveName,
                        onValueChange = { saveName = it.take(60) },
                        label = { Text("Preset name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (saveName.isNotBlank()) {
                            viewModel.saveCurrent(saveName)
                            saveName = ""
                            showSaveDialog = false
                        }
                    },
                ) { Text("Save", color = Accent) }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = PanelElevated,
        )
    }
}

@Composable
private fun PresetCard(
    preset: CameraPreset,
    onApply: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    StudioCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = preset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            if (onDelete != null) {
                TextButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "Delete preset",
                        tint = LiveRed,
                        modifier = Modifier.height(18.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioChip(
                text = Resolutions.byId(preset.resolutionId)?.label ?: preset.resolutionId,
                selected = false,
                onClick = onApply,
            )
            StudioChip(text = "${preset.fps} fps", selected = false, onClick = onApply)
            StudioChip(
                text = Formatters.bitrate(preset.videoBitrateKbps),
                selected = false,
                onClick = onApply,
            )
            StudioChip(
                text = if (preset.audioEnabled) "Audio on" else "Silent",
                selected = false,
                onClick = onApply,
            )
            StudioChip(
                text = if (preset.visibility == "private") "Private" else "Public",
                selected = false,
                onClick = onApply,
            )
            StudioChip(
                text = "${preset.maxViewers} viewers",
                selected = false,
                onClick = onApply,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onApply,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Apply")
            }
            if (preset.builtIn) {
                OutlinedButton(
                    onClick = onApply,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Apply to camera", color = TextPrimary)
                }
            }
        }
    }
}
