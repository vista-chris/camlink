package studio.camlink.ui.screens

import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import studio.camlink.AppContainer
import studio.camlink.camera.CameraState
import studio.camlink.camera.LevelMonitor
import studio.camlink.data.AppSettings
import studio.camlink.ui.components.CameraOverlays
import studio.camlink.ui.components.ConfirmDialog
import studio.camlink.ui.components.IconCircleButton
import studio.camlink.ui.components.HudMetric
import studio.camlink.ui.components.KeepScreenOn
import studio.camlink.ui.components.ManualBlue
import studio.camlink.ui.components.ManualControl
import studio.camlink.ui.components.ManualRuler
import studio.camlink.ui.components.ZoomScale
import studio.camlink.ui.components.ZoomScaleHorizontal
import studio.camlink.ui.components.WarningBanner
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.Ink
import studio.camlink.ui.theme.Panel
import studio.camlink.ui.theme.PanelElevated
import studio.camlink.ui.theme.ScrimBottom
import studio.camlink.ui.theme.ScrimTop
import studio.camlink.ui.theme.Stroke
import studio.camlink.ui.theme.StrokeSoft
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary
import studio.camlink.ui.theme.ViewfinderBlack
import studio.camlink.ui.viewmodel.CameraViewModel
import studio.camlink.util.AppPermissions
import studio.camlink.util.Formatters
import studio.camlink.util.PermissionController
import studio.camlink.util.rememberPermissionController
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    container: AppContainer,
    onOpenConnections: () -> Unit,
) {
    val viewModel: CameraViewModel = viewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissions = rememberPermissionController()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbar = remember { SnackbarHostState() }

    val previewHolder = remember { arrayOfNulls<PreviewView>(1) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var showControls by remember { mutableStateOf(false) }
    var showAllDetails by remember { mutableStateOf(false) }
    var manualControl by remember { mutableStateOf<ManualControl?>(null) }

    val levelMonitor = remember { LevelMonitor(context) }
    val roll by levelMonitor.rollDegrees.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner, permissions.cameraGranted) {
        val started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        container.cameraEngine.setUiActive(permissions.cameraGranted && started)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (permissions.cameraGranted) container.cameraEngine.setUiActive(true)
                }

                Lifecycle.Event.ON_STOP -> container.cameraEngine.setUiActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            container.cameraEngine.setUiActive(false)
        }
    }

    DisposableEffect(settings.levelEnabled) {
        if (settings.levelEnabled) levelMonitor.start() else levelMonitor.stop()
        onDispose { levelMonitor.stop() }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message -> snackbar.showSnackbar(message) }
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1_400)
            focusPoint = null
        }
    }

    KeepScreenOn()

    BoxWithConstraints(Modifier.fillMaxSize().background(ViewfinderBlack)) {
        val compact = maxHeight < 520.dp
        val landscape = maxWidth > maxHeight
        val tablet = maxWidth >= 1_000.dp
        val landscapeZoomHeight = maxOf(160.dp, maxHeight - 190.dp)

        if (permissions.cameraGranted) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        setBackgroundColor(android.graphics.Color.BLACK)
                        previewHolder[0] = this
                    }
                },
                update = { view ->
                    previewHolder[0] = view
                    container.cameraEngine.attachPreview(view)
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PermissionGate(
                onRequest = { permissions.requestCameraAndMicrophone() },
            )
        }

        CameraOverlays(
            showGrid = settings.gridEnabled,
            showSafeArea = settings.safeAreaEnabled,
            rollDegrees = if (settings.levelEnabled) roll else null,
            focusPoint = focusPoint,
            modifier = Modifier.fillMaxSize(),
        )

        if (permissions.cameraGranted) {
                // Gesture layer: tap to focus/meter, pinch to zoom.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            focusPoint = offset
                            previewHolder[0]?.meteringPointFactory?.let { factory ->
                                viewModel.focusAt(factory, offset.x, offset.y)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            if (zoom != 1f) viewModel.zoomBy(zoom)
                        }
                    },
            )

        }

        // Top scrim and status bar.
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(ScrimTop, Color.Transparent))),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.10f), Color.Black.copy(alpha = 0.28f)),
                        ),
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "CAMLink",
                            style = MaterialTheme.typography.labelSmall,
                            color = Accent,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "${Formatters.dimensions(state.resolution.width, state.resolution.height)} · ${state.fps}p",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HudMetric(
                            label = "LENS",
                            value = state.lens?.focalLengthMm?.let { "${it.roundToInt()}mm" } ?: "—",
                            selected = manualControl == ManualControl.LENS,
                            onClick = {
                                manualControl = if (manualControl == ManualControl.LENS) null else ManualControl.LENS
                            },
                        )
                        HudMetric(
                            label = "FPS",
                            value = state.fps.toString(),
                            selected = manualControl == ManualControl.FPS,
                            onClick = {
                                manualControl = if (manualControl == ManualControl.FPS) null else ManualControl.FPS
                            },
                        )
                        HudMetric(
                            label = "SHUTTER",
                            value = if (state.shutterAuto) "A ${Formatters.shutter(state.shutterNs)}" else Formatters.shutter(state.shutterNs),
                            selected = manualControl == ManualControl.SHUTTER,
                            onClick = {
                                manualControl = if (manualControl == ManualControl.SHUTTER) null else ManualControl.SHUTTER
                            },
                        )
                        HudMetric(
                            label = "ISO",
                            value = if (state.isoAuto) "A ${state.iso.takeIf { it > 0 } ?: ""}".trim() else state.iso.toString(),
                            selected = manualControl == ManualControl.ISO,
                            onClick = {
                                manualControl = if (manualControl == ManualControl.ISO) null else ManualControl.ISO
                            },
                        )
                        HudMetric(
                            label = "IRIS",
                            value = state.capabilities.aperture?.let { "f/${String.format(java.util.Locale.US, "%.1f", it)}" } ?: "—",
                        )
                        HudMetric(
                            label = "WB",
                            value = if (state.manualWhiteBalance) "${state.kelvin}K" else "A ${state.kelvin}K",
                            selected = manualControl == ManualControl.WHITE_BALANCE,
                            onClick = {
                                manualControl = if (manualControl == ManualControl.WHITE_BALANCE) null else ManualControl.WHITE_BALANCE
                            },
                        )
                        HudMetric(
                            label = "TINT",
                            value = if (state.manualWhiteBalance) state.tint.toString() else "A ${state.tint}",
                            selected = manualControl == ManualControl.TINT,
                            onClick = {
                                manualControl = if (manualControl == ManualControl.TINT) null else ManualControl.TINT
                            },
                        )
                    }
                }
                if (state.recording) {
                    Text(
                        "REC",
                        style = MaterialTheme.typography.labelSmall,
                        color = studio.camlink.ui.theme.LiveRed,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        if (state.error != null) {
            WarningBanner(
                text = state.error ?: "",
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(top = 88.dp),
            )
        }

        if (tablet) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 16.dp, top = 96.dp, bottom = 170.dp)
                    .width(330.dp),
                shape = RoundedCornerShape(20.dp),
                color = Panel.copy(alpha = 0.95f),
                border = BorderStroke(1.dp, Stroke),
            ) {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    CameraControlsContent(state, settings, viewModel)
                }
            }
        }

        if (landscape && manualControl == null && !tablet && state.capabilities.maxZoom > state.capabilities.minZoom + 0.01f) {
            val landscapeZoomHeight = maxOf(190.dp, maxHeight - 100.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 92.dp, end = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    Formatters.zoom(state.zoomRatio),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
                Spacer(Modifier.height(4.dp))
                ZoomScale(
                    minZoom = state.capabilities.minZoom,
                    maxZoom = state.capabilities.maxZoom,
                    value = state.zoomRatio,
                    onValueChange = viewModel::setZoom,
                    height = landscapeZoomHeight,
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, ScrimBottom)))
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp),
        ) {
            val activeManual = manualControl
            if (activeManual != null) {
                val shutterStops = remember(state.capabilities.shutterRangeNs) {
                    val range = state.capabilities.shutterRangeNs
                    listOf(24, 25, 30, 48, 50, 60, 96, 100, 120, 125, 250, 500, 1000, 2000)
                        .map { 1_000_000_000L / it }
                        .filter { range == null || it in range }
                        .ifEmpty { listOf(20_000_000L) }
                }
                val isoStops = remember(state.capabilities.isoRange) {
                    val range = state.capabilities.isoRange
                    listOf(100, 200, 400, 800, 1600, 3200, 6400, 12800, 25600)
                        .filter { range == null || it in range }
                        .ifEmpty { listOf(400) }
                }
                val wbStops = remember { (3000..7000 step 250).toList() }
                val tintStops = remember { (-50..50 step 5).toList() }
                when (activeManual) {
                    ManualControl.LENS -> {
                        val lenses = state.capabilities.lenses
                        val index = lenses.indexOfFirst { it.cameraId == state.lens?.cameraId }.coerceAtLeast(0)
                        ManualRuler(
                            title = "LENS",
                            labels = lenses.map { it.label },
                            selectedIndex = index,
                            auto = false,
                            onIndexChange = { lenses.getOrNull(it)?.let { lens -> viewModel.setLens(lens.cameraId) } },
                            onAuto = {},
                        )
                    }
                    ManualControl.FPS -> {
                        val fpsValues = state.capabilities.fpsOptions.ifEmpty { listOf(state.fps) }
                        val index = fpsValues.indexOf(state.fps).coerceAtLeast(0)
                        ManualRuler(
                            title = "FPS",
                            labels = fpsValues.map { it.toString() },
                            selectedIndex = index,
                            auto = false,
                            onIndexChange = { fpsValues.getOrNull(it)?.let(viewModel::setFps) },
                            onAuto = {},
                        )
                    }
                    ManualControl.SHUTTER -> {
                        val index = shutterStops.indices.minByOrNull {
                            kotlin.math.abs(shutterStops[it] - state.shutterNs)
                        } ?: 0
                        ManualRuler(
                            title = "SHUTTER",
                            labels = shutterStops.map(Formatters::shutter),
                            selectedIndex = index,
                            auto = state.shutterAuto,
                            onIndexChange = { viewModel.setShutterNs(shutterStops[it]) },
                            onAuto = viewModel::setShutterAuto,
                        )
                    }
                    ManualControl.ISO -> {
                        val index = isoStops.indices.minByOrNull {
                            kotlin.math.abs(isoStops[it] - state.iso)
                        } ?: 0
                        ManualRuler(
                            title = "ISO",
                            labels = isoStops.map { it.toString() },
                            selectedIndex = index,
                            auto = state.isoAuto,
                            onIndexChange = { viewModel.setIso(isoStops[it]) },
                            onAuto = viewModel::setIsoAuto,
                        )
                    }
                    ManualControl.WHITE_BALANCE -> {
                        val index = wbStops.indices.minByOrNull {
                            kotlin.math.abs(wbStops[it] - state.kelvin)
                        } ?: 0
                        ManualRuler(
                            title = "WHITE BALANCE",
                            labels = wbStops.map { "${it}K" },
                            selectedIndex = index,
                            auto = !state.manualWhiteBalance,
                            onIndexChange = { viewModel.setManualWhiteBalance(wbStops[it], state.tint) },
                            onAuto = viewModel::setWhiteBalanceAuto,
                        )
                    }
                    ManualControl.TINT -> {
                        val index = tintStops.indices.minByOrNull {
                            kotlin.math.abs(tintStops[it] - state.tint)
                        } ?: 0
                        ManualRuler(
                            title = "TINT",
                            labels = tintStops.map { it.toString() },
                            selectedIndex = index,
                            auto = !state.manualWhiteBalance,
                            onIndexChange = { viewModel.setManualWhiteBalance(state.kelvin, tintStops[it]) },
                            onAuto = viewModel::setWhiteBalanceAuto,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            } else if (!landscape && state.capabilities.maxZoom > state.capabilities.minZoom + 0.01f) {
                ZoomScaleHorizontal(
                    minZoom = state.capabilities.minZoom,
                    maxZoom = state.capabilities.maxZoom,
                    value = state.zoomRatio,
                    onValueChange = viewModel::setZoom,
                )
                Spacer(Modifier.height(8.dp))
            }

            val toolSize = if (landscape) 38.dp else 34.dp
            val toolGap = if (landscape) 8.dp else 5.dp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(toolGap, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconCircleButton(
                        icon = Icons.Filled.Tune,
                        contentDescription = "Camera controls",
                        onClick = { showControls = true },
                        size = toolSize,
                    )
                    IconCircleButton(
                        icon = if (state.torchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                        contentDescription = "Torch",
                        onClick = viewModel::toggleTorch,
                        tint = if (state.torchOn) Accent else TextPrimary,
                        enabled = state.capabilities.hasFlash,
                        size = toolSize,
                    )
                    IconCircleButton(
                        icon = Icons.Filled.Cameraswitch,
                        contentDescription = "Switch camera",
                        onClick = { viewModel.setFacing(!state.isFront) },
                        size = toolSize,
                    )
                }

                Spacer(Modifier.width(if (landscape) 12.dp else 8.dp))

                ShutterButton(
                    enabled = !state.photoInProgress && permissions.cameraGranted,
                    busy = state.photoInProgress,
                    recording = state.recording,
                    onClick = {
                        if (!permissions.storageWriteGranted) {
                            permissions.requestStorageIfNeeded()
                        } else if (!permissions.cameraGranted) {
                            permissions.request(listOf(AppPermissions.camera))
                        } else {
                            viewModel.capturePhoto()
                        }
                    },
                    onStartRecording = {
                        if (!permissions.storageWriteGranted) {
                            permissions.requestStorageIfNeeded()
                        } else if (!permissions.cameraGranted) {
                            permissions.request(listOf(AppPermissions.camera))
                        } else {
                            viewModel.startRecording()
                        }
                    },
                    onStopRecording = viewModel::stopRecording,
                )

                Spacer(Modifier.width(if (landscape) 12.dp else 8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(toolGap, Alignment.Start),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconCircleButton(
                        icon = Icons.Filled.GridOn,
                        contentDescription = "Toggle grid",
                        onClick = { viewModel.setGridEnabled(!settings.gridEnabled) },
                        tint = if (settings.gridEnabled) Accent else TextSecondary,
                        size = toolSize,
                    )
                    IconCircleButton(
                        icon = Icons.Filled.Straighten,
                        contentDescription = "Toggle level",
                        onClick = { viewModel.setLevelEnabled(!settings.levelEnabled) },
                        tint = if (settings.levelEnabled) Accent else TextSecondary,
                        size = toolSize,
                    )
                    IconCircleButton(
                        icon = Icons.Filled.Link,
                        contentDescription = "Camera link",
                        onClick = onOpenConnections,
                        size = toolSize,
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 120.dp),
        )
    }

    if (showControls) {
        ModalBottomSheet(
            onDismissRequest = { showControls = false },
            containerColor = Panel,
            contentColor = TextPrimary,
            dragHandle = { BottomSheetDefaults.DragHandle(color = TextTertiary) },
        ) {
            CameraControlsContent(
                state = state,
                settings = settings,
                viewModel = viewModel,
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
            )
        }
    }

    if (showAllDetails) {
        ModalBottomSheet(
            onDismissRequest = { showAllDetails = false },
            containerColor = Panel,
            contentColor = TextPrimary,
            dragHandle = { BottomSheetDefaults.DragHandle(color = TextTertiary) },
        ) {
            CameraControlsContent(
                state = state,
                settings = settings,
                viewModel = viewModel,
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
            )
        }
    }


}

@Composable
private fun PermissionGate(onRequest: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ViewfinderBlack)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(PanelElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.CameraAlt,
                contentDescription = null,
                tint = Accent,
                modifier = Modifier.size(32.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Camera access required",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "CamLink needs the camera to build the live viewfinder. Nothing is transmitted " +
                "until you start the camera link.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onRequest,
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.height(48.dp),
        ) {
            Text("Allow camera & microphone")
        }
    }
}

@Composable
private fun CameraTopChip(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color.Black.copy(alpha = 0.5f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun QuickChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
    }
}

@Composable
private fun QuickChipSelectable(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent else PanelElevated)
            .border(1.dp, if (selected) Accent else Stroke, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) Ink else TextSecondary,
        )
    }
}@Composable
private fun ShutterButton(
    enabled: Boolean,
    busy: Boolean,
    recording: Boolean,
    onClick: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var longPressTriggered by remember { mutableStateOf(false) }
    val recordingState by rememberUpdatedState(recording)
    Box(
        modifier = Modifier
            .size(76.dp)
            .clip(CircleShape)
            .border(
                3.dp,
                if (recording) studio.camlink.ui.theme.LiveRed else Color.White.copy(
                    alpha = if (enabled) 0.92f else 0.35f,
                ),
                CircleShape,
            )
            .pointerInput(enabled) {
                detectTapGestures(
                    onTap = {
                        if (!enabled) return@detectTapGestures
                        if (recordingState) onStopRecording() else onClick()
                    },
                    onLongPress = {
                        if (!enabled || recordingState) return@detectTapGestures
                        longPressTriggered = true
                        haptics.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress,
                        )
                        onStartRecording()
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (longPressTriggered) {
                            longPressTriggered = false
                            onStopRecording()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (recording) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(studio.camlink.ui.theme.LiveRed),
            )
        } else {
            Box(
                Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(if (enabled) Color.White else TextTertiary),
            )
        }
        if (busy) {
            CircularProgressIndicator(
                color = Ink,
                strokeWidth = 3.dp,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}


