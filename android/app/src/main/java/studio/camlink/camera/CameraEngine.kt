package studio.camlink.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.RggbChannelVector
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.util.Size
import android.view.WindowManager
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExposureState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Observer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import studio.camlink.data.PhotoStore
import studio.camlink.data.VideoStore
import studio.camlink.util.AppLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Owns CameraX independently of Compose. Preview, ImageAnalysis and ImageCapture
 * are bound to an engine-owned LifecycleOwner so the analysis pipeline keeps
 * running when the UI navigates away, as long as the streaming foreground
 * service (or NDI output) asks the engine to stay active.
 *
 * All CameraX interactions are marshalled to the main thread. Frame consumers
 * are called synchronously on a dedicated analysis executor.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraEngine(
    private val context: Context,
    private val photoStore: PhotoStore,
    private val videoStore: VideoStore,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val analysisExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CamLink-CameraAnalysis").apply {
            priority = Thread.NORM_PRIORITY
        }
    }
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frameConsumers = CopyOnWriteArrayList<CameraFrameConsumer>()
    private val frameCounter = AtomicInteger(0)

    private val _state = MutableStateFlow(CameraState())
    val state: StateFlow<CameraState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val lifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry

        fun moveTo(target: Lifecycle.State) {
            if (registry.currentState != target) registry.currentState = target
        }
    }

    private var provider: ProcessCameraProvider? = null
    private var providerLoading = false
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var videoEnabled = false
    private var directMode = false
    private var activeRecording: Recording? = null
    private var recordingTarget: VideoStore.Target? = null
    private var camera: Camera? = null
    private var camera2Control: Camera2CameraControl? = null
    private var observedCameraInfo: CameraInfo? = null
    private var pendingSurfaceProvider: Preview.SurfaceProvider? = null
    private var selectedLens: LensInfo? = null
    private var lensCatalog: List<LensInfo> = emptyList()
    private var fpsRanges: List<Range<Int>> = emptyList()

    private var uiActive = false
    private var serviceActive = false
    private var ndiActive = false
    private var hdmiActive = false

    private var requestedResolution = Size(1920, 1080)
    private var requestedFps = 30
    private var preferredFront: Boolean? = null
    @Volatile
    private var photoInProgress = false
    private var lastFrameWarningAt = 0L

    private val cameraManager: CameraManager? by lazy {
        context.getSystemService(CameraManager::class.java)
    }

    private val zoomObserver = Observer<ZoomState> { zoomState ->
        _state.update { it.copy(zoomRatio = zoomState.zoomRatio) }
    }
    private val torchObserver = Observer<Int> { torchState ->
        _state.update { it.copy(torchOn = torchState == 1) }
    }

    init {
        lifecycleOwner.moveTo(Lifecycle.State.CREATED)
        engineScope.launch {
            while (isActive) {
                delay(1_000)
                val frames = frameCounter.getAndSet(0)
                if (_state.value.bound) {
                    _state.update { it.copy(measuredFps = frames.toFloat()) }
                }
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Activation                                                          */
    /* ------------------------------------------------------------------ */

    fun setUiActive(active: Boolean) = post {
        if (uiActive == active) return@post
        uiActive = active
        refreshActivation()
    }

    fun setDirectMode(active: Boolean) = post {
        if (directMode == active) return@post
        directMode = active
        if (isActive()) bindInternal()
    }

    fun setServiceActive(active: Boolean) = post {
        if (serviceActive == active) return@post
        serviceActive = active
        refreshActivation()
    }

    fun setNdiActive(active: Boolean) = post {
        if (ndiActive == active) return@post
        ndiActive = active
        refreshActivation()
    }

    fun setHdmiActive(active: Boolean) = post {
        if (hdmiActive == active) return@post
        hdmiActive = active
        refreshActivation()
    }

    private fun isActive(): Boolean = uiActive || serviceActive || ndiActive || hdmiActive

    private fun refreshActivation() {
        val active = isActive()
        _state.update { it.copy(active = active) }
        if (active) {
            lifecycleOwner.moveTo(Lifecycle.State.RESUMED)
            ensureProvider()
            if (provider != null) bindInternal()
        } else {
            unbindInternal()
            lifecycleOwner.moveTo(Lifecycle.State.CREATED)
            _state.update { it.copy(active = false, bound = false, measuredFps = 0f) }
        }
    }

    fun attachPreview(previewView: PreviewView) {
        mainHandler.post {
            pendingSurfaceProvider = previewView.surfaceProvider
            preview?.setSurfaceProvider(pendingSurfaceProvider)
        }
    }

    fun updateRotation() = post {
        val rotation = displayRotation()
        preview?.setTargetRotation(rotation)
        analysis?.setTargetRotation(rotation)
        imageCapture?.setTargetRotation(rotation)
        videoCapture?.targetRotation = rotation
    }

    /* ------------------------------------------------------------------ */
    /* Defaults and lens selection                                         */
    /* ------------------------------------------------------------------ */

    /**
     * Applies user defaults once per app process. Manual controls remain in
     * effect afterwards instead of being overwritten by a settings collector.
     */
    fun applyDefaults(resolutionId: String, fps: Int, preferFront: Boolean) = post {
        val resolution = Resolutions.byId(resolutionId) ?: Resolutions.byId("1080p")!!
        requestedResolution = Size(resolution.width, resolution.height)
        requestedFps = fps
        preferredFront = preferFront
        val capabilities = _state.value.capabilities
        if (capabilities.lenses.isNotEmpty()) {
            val desiredLens = capabilities.lenses.firstOrNull { it.isFront == preferFront }
            if (desiredLens != null && selectedLens?.cameraId != desiredLens.cameraId) {
                selectedLens = desiredLens
            }
            val nearest = capabilities.nearestAnalysisSize(
                requestedResolution.width,
                requestedResolution.height,
            ) ?: requestedResolution
            _state.update { it.copy(resolution = nearest, fps = resolvedFps()) }
        } else {
            // The provider has not been queried yet. Remember the requested
            // format in state so the first bind uses it instead of 1080p.
            _state.update { it.copy(resolution = requestedResolution, fps = requestedFps) }
        }
        if (isActive() && capabilities.lenses.isNotEmpty()) {
            bindInternal()
        }
    }

    fun selectLens(cameraId: String) = post {
        val lens = lensCatalog.firstOrNull { it.cameraId == cameraId } ?: return@post
        if (selectedLens?.cameraId == lens.cameraId) return@post
        selectedLens = lens
        if (isBound()) bindInternal()
    }

    fun selectFacing(front: Boolean) = post {
        preferredFront = front
        val lens = lensCatalog.firstOrNull { it.isFront == front } ?: return@post
        if (selectedLens?.cameraId == lens.cameraId) return@post
        selectedLens = lens
        if (isBound()) bindInternal()
    }

    private fun isBound(): Boolean = camera != null

    /* ------------------------------------------------------------------ */
    /* Controls                                                            */
    /* ------------------------------------------------------------------ */

    fun setZoomRatio(ratio: Float) = post {
        val capabilities = _state.value.capabilities
        val clamped = ratio.coerceIn(capabilities.minZoom, capabilities.maxZoom.coerceAtLeast(capabilities.minZoom))
        val control = camera?.cameraControl ?: return@post
        runCatching { control.setZoomRatio(clamped) }
            .onSuccess { _state.update { it.copy(zoomRatio = clamped) } }
            .onFailure { report("Zoom is not available on this lens.") }
    }

    fun zoomBy(factor: Float) = post {
        if (factor <= 0f) return@post
        setZoomRatio(_state.value.zoomRatio * factor)
    }

    fun setTorch(on: Boolean) = post {
        val camera = camera
        if (camera == null || !_state.value.capabilities.hasFlash) {
            report("This lens has no flash unit.")
            return@post
        }
        runCatching { camera.cameraControl.enableTorch(on) }
            .onFailure { report("Torch could not be changed while the camera is busy.") }
    }

    fun setExposureCompensation(index: Int) = post {
        val range = _state.value.capabilities.exposureRange ?: return@post
        val clamped = index.coerceIn(range.first, range.last)
        val camera = camera ?: return@post
        runCatching { camera.cameraControl.setExposureCompensationIndex(clamped) }
            .onSuccess { _state.update { it.copy(exposureIndex = clamped) } }
            .onFailure { report("Exposure compensation is not supported by this lens.") }
    }

    fun setExposureMode(mode: ExposureMode) = post {
        _state.update { it.copy(exposureMode = mode) }
        applyCaptureOptions()
    }

    fun setFocusMode(mode: FocusMode) = post {
        val capabilities = _state.value.capabilities
        if (!capabilities.focusModes.contains(mode)) {
            report("The selected lens does not report ${mode.label.lowercase()} focus.")
            return@post
        }
        _state.update { it.copy(focusMode = mode) }
        applyCaptureOptions()
    }

    fun setWhiteBalanceMode(mode: WhiteBalanceMode) = post {
        val capabilities = _state.value.capabilities
        if (!capabilities.whiteBalanceModes.contains(mode)) {
            report("The selected lens does not report ${mode.label.lowercase()} white balance.")
            return@post
        }
        _state.update { it.copy(whiteBalanceMode = mode, manualWhiteBalance = false) }
        applyCaptureOptions()
    }

    fun setShutterNs(value: Long) = post {
        val range = _state.value.capabilities.shutterRangeNs ?: run {
            report("Manual shutter is not reported by this camera.")
            return@post
        }
        val clamped = value.coerceIn(range.first, range.last)
        _state.update { it.copy(shutterNs = clamped, shutterAuto = false) }
        applyCaptureOptions()
    }

    fun setShutterAuto() = post {
        _state.update { it.copy(shutterAuto = true) }
        applyCaptureOptions()
    }

    fun setIso(value: Int) = post {
        val range = _state.value.capabilities.isoRange ?: run {
            report("Manual ISO is not reported by this camera.")
            return@post
        }
        val clamped = value.coerceIn(range.first, range.last)
        _state.update { it.copy(iso = clamped, isoAuto = false) }
        applyCaptureOptions()
    }

    fun setIsoAuto() = post {
        _state.update { it.copy(isoAuto = true) }
        applyCaptureOptions()
    }

    fun setManualWhiteBalance(kelvin: Int, tint: Int) = post {
        _state.update {
            it.copy(
                kelvin = kelvin.coerceIn(2000, 10000),
                tint = tint.coerceIn(-100, 100),
                manualWhiteBalance = true,
            )
        }
        applyCaptureOptions()
    }

    fun setWhiteBalanceAuto() = post {
        _state.update { it.copy(manualWhiteBalance = false) }
        applyCaptureOptions()
    }

    fun setFps(fps: Int) = post {
        val capabilities = _state.value.capabilities
        if (capabilities.fpsOptions.isNotEmpty() && !capabilities.fpsOptions.contains(fps)) {
            report("$fps fps is not reported by this camera.")
            return@post
        }
        requestedFps = fps
        _state.update { it.copy(fps = fps) }
        applyCaptureOptions()
    }

    fun setResolution(width: Int, height: Int) = post {
        val capabilities = _state.value.capabilities
        val nearest = capabilities.nearestAnalysisSize(width, height) ?: Size(width, height)
        requestedResolution = Size(width, height)
        val changed = _state.value.resolution != nearest
        _state.update { it.copy(resolution = nearest) }
        if (nearest.width != width || nearest.height != height) {
            report(
                "Requested ${width}×$height; this camera streams " +
                    "${nearest.width}×${nearest.height}.",
            )
        }
        if (changed && isBound()) bindInternal()
    }

    fun focusAt(factory: MeteringPointFactory, x: Float, y: Float) = post {
        val camera = camera ?: return@post
        val point = factory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        ).setAutoCancelDuration(5, TimeUnit.SECONDS).build()
        runCatching { camera.cameraControl.startFocusAndMetering(action) }
            .onFailure { report("Tap-to-focus is not supported on this lens.") }
    }

    /* ------------------------------------------------------------------ */
    /* Video recording                                                     */
    /* ------------------------------------------------------------------ */

    fun startRecording() = post {
        if (activeRecording != null) return@post
        if (videoCapture == null) {
            videoEnabled = true
            bindInternal()
        }
        val capture = videoCapture
        if (capture == null) {
            report("The camera is not ready for video recording yet.")
            return@post
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            report("Camera permission is required to record video.")
            return@post
        }
        val target = try {
            videoStore.newTarget()
        } catch (error: Throwable) {
            report("Could not create a video destination: ${error.message}")
            return@post
        }
        runCatching {
            var pending = when (val options = target.outputOptions) {
                is MediaStoreOutputOptions -> capture.output.prepareRecording(context, options)
                is FileOutputOptions -> capture.output.prepareRecording(context, options)
                else -> error("Unsupported video output options")
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                pending = pending.withAudioEnabled()
            }
            activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Finalize -> {
                        val savedUri = event.outputResults.outputUri
                        activeRecording = null
                        val finished = recordingTarget
                        recordingTarget = null
                        _state.update {
                            it.copy(
                                recording = false,
                                recordingStartedAtMillis = 0L,
                            )
                        }
                        if (event.hasError()) {
                            AppLog.w("Video recording failed", event.cause)
                            report("Video recording failed: ${event.cause?.message ?: "unknown error"}")
                        } else {
                            if (finished != null) {
                                engineScope.launch {
                                    runCatching { videoStore.complete(finished, savedUri) }
                                        .onSuccess { uri ->
                                            _state.update { it.copy(lastVideoUri = uri?.toString()) }
                                            _messages.tryEmit("Video saved to Movies/CamLink")
                                        }
                                        .onFailure { error ->
                                            report("Video could not be finalized: ${error.message}")
                                        }
                                }
                            }
                        }
                    }
                }
            }
            recordingTarget = target
            _state.update {
                it.copy(
                    recording = true,
                    recordingStartedAtMillis = System.currentTimeMillis(),
                )
            }
            _messages.tryEmit("Recording to Movies/CamLink")
        }.onFailure { error ->
            activeRecording = null
            recordingTarget = null
            _state.update { it.copy(recording = false, recordingStartedAtMillis = 0L) }
            report("Could not start recording: ${error.message}")
        }
    }

    fun stopRecording() = post {
        val recording = activeRecording ?: return@post
        runCatching { recording.stop() }
            .onFailure { report("Could not stop recording: ${it.message}") }
    }

    /* ------------------------------------------------------------------ */
    /* Still capture                                                       */
    /* ------------------------------------------------------------------ */

    fun capturePhoto() = post {
        val capture = imageCapture
        if (capture == null) {
            report("The camera is not ready yet.")
            return@post
        }
        if (photoInProgress) return@post
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            report("Camera permission is required to take a photo.")
            return@post
        }
        val target = try {
            photoStore.newTarget()
        } catch (error: Throwable) {
            report("Could not create a photo destination: ${error.message}")
            return@post
        }
        photoInProgress = true
        _state.update { it.copy(photoInProgress = true) }
        capture.takePicture(
            target.outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    engineScope.launch {
                        runCatching { photoStore.complete(target, outputFileResults.savedUri) }
                            .onSuccess { uri ->
                                photoInProgress = false
                                _state.update {
                                    it.copy(photoInProgress = false, lastPhotoUri = uri.toString())
                                }
                                _messages.tryEmit("Photo saved to Pictures/CamLink")
                            }
                            .onFailure { error ->
                                photoInProgress = false
                                _state.update { it.copy(photoInProgress = false) }
                                report("Photo could not be finalized: ${error.message}")
                            }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    photoInProgress = false
                    _state.update { it.copy(photoInProgress = false) }
                    AppLog.w("Still capture failed", exception)
                    _messages.tryEmit("Photo capture failed: ${exception.message ?: "camera error"}")
                }
            },
        )
    }

    /* ------------------------------------------------------------------ */
    /* Frame consumers                                                     */
    /* ------------------------------------------------------------------ */

    fun frameCount(): Int = frameCounter.get()

    fun addFrameConsumer(consumer: CameraFrameConsumer) {
        if (!frameConsumers.contains(consumer)) frameConsumers.add(consumer)
    }

    fun removeFrameConsumer(consumer: CameraFrameConsumer) {
        frameConsumers.remove(consumer)
    }

    private fun handleFrame(image: ImageProxy) {
        try {
            frameCounter.incrementAndGet()
            val consumers = frameConsumers.toList()
            if (consumers.isEmpty()) return
            val rotation = image.imageInfo.rotationDegrees
            val timestamp = image.imageInfo.timestamp.takeIf { it > 0L } ?: System.nanoTime()
            for (consumer in consumers) {
                try {
                    consumer.onFrame(image, rotation, timestamp)
                } catch (error: Throwable) {
                    val now = System.currentTimeMillis()
                    if (now - lastFrameWarningAt > 5_000) {
                        lastFrameWarningAt = now
                        AppLog.w("A camera frame consumer failed", error)
                    }
                }
            }
        } finally {
            image.close()
        }
    }

    /* ------------------------------------------------------------------ */
    /* Binding                                                             */
    /* ------------------------------------------------------------------ */

    private fun ensureProvider() {
        if (provider != null || providerLoading) return
        providerLoading = true
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                providerLoading = false
                try {
                    provider = future.get()
                    if (isActive()) {
                        loadLensCatalog()
                        bindInternal()
                    }
                } catch (error: Throwable) {
                    AppLog.e("Camera provider unavailable", error)
                    _state.update {
                        it.copy(error = "Camera provider unavailable: ${error.message}")
                    }
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun bindInternal() {
        val provider = provider ?: return
        if (!isActive()) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            _state.update {
                it.copy(bound = false, error = "Camera permission is required.")
            }
            return
        }
        try {
            val available = provider.availableCameraInfos
            if (available.isEmpty()) {
                _state.update {
                    it.copy(bound = false, error = "No camera is currently available.")
                }
                return
            }
            if (lensCatalog.isEmpty()) loadLensCatalog()
            if (selectedLens == null) {
                selectedLens = chooseDefaultLens()
            }
            val lens = selectedLens
            val selector = selectorFor(lens, available)
            val requested = _state.value.resolution
            val targetSize = _state.value.capabilities.nearestAnalysisSize(
                requested.width,
                requested.height,
            ) ?: requested
            _state.update { it.copy(resolution = targetSize, fps = resolvedFps()) }
            val rotation = displayRotation()

            unbindInternal()

            val previewUseCase = Preview.Builder()
                .setResolutionSelector(resolutionSelector(targetSize, preview = true))
                .setTargetRotation(rotation)
                .build()
            val analysisUseCase = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector(targetSize, preview = false))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .setTargetRotation(rotation)
                .build()
                .also { analysis -> analysis.setAnalyzer(analysisExecutor) { image -> handleFrame(image) } }

            val videoUseCase = if (videoEnabled) {
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.fromOrderedList(
                            listOf(Quality.FHD, Quality.HD, Quality.SD),
                            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
                        ),
                    )
                    .build()
                VideoCapture.withOutput(recorder)
            } else {
                null
            }

            val captureUseCase = if (!directMode) {
                ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setJpegQuality(95)
                    .setTargetRotation(rotation)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                            .build(),
                    )
                    .build()
            } else {
                null
            }

            pendingSurfaceProvider?.let { previewUseCase.setSurfaceProvider(it) }

            var videoBound = false
            var captureBound = true
            val boundCamera = runCatching {
                val useCases = buildList {
                    add(previewUseCase)
                    add(analysisUseCase)
                    captureUseCase?.let(::add)
                    videoUseCase?.let(::add)
                }
                provider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    *useCases.toTypedArray(),
                ).also { videoBound = videoUseCase != null }
            }.recoverCatching { firstError ->
                if (videoUseCase != null) {
                    AppLog.w("Combined CameraX use cases are unsupported; retrying without video", firstError)
                    videoEnabled = false
                    videoBound = false
                    runCatching {
                        if (captureUseCase != null) {
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                selector,
                                previewUseCase,
                                analysisUseCase,
                                captureUseCase,
                            )
                        } else {
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                selector,
                                previewUseCase,
                                analysisUseCase,
                            )
                        }
                    }.getOrElse { error ->
                        AppLog.w("Preview+Analysis+Capture is unsupported; retrying analysis only", error)
                        captureBound = false
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            selector,
                            previewUseCase,
                            analysisUseCase,
                        )
                    }
                } else {
                    AppLog.w("Preview+Analysis+Capture is unsupported; retrying analysis only", firstError)
                    captureBound = false
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        previewUseCase,
                        analysisUseCase,
                    )
                }
            }.getOrThrow()

            preview = previewUseCase
            analysis = analysisUseCase
            imageCapture = if (captureBound) captureUseCase else null
            videoCapture = if (videoBound) videoUseCase else null
            camera = boundCamera
            camera2Control = Camera2CameraControl.from(boundCamera.cameraControl)
            observe(boundCamera.cameraInfo)
            updateCapabilities(boundCamera.cameraInfo, available)
            applyCaptureOptions()

            _state.update {
                it.copy(
                    bound = true,
                    active = true,
                    lens = lens,
                    resolution = targetSize,
                    fps = resolvedFps(),
                    error = null,
                )
            }
            AppLog.i(
                "Camera bound: lens=${lens?.cameraId ?: "default"} " +
                    "format=${targetSize.width}x${targetSize.height}@${resolvedFps()}",
            )
        } catch (error: Throwable) {
            detachObservers()
            runCatching { provider.unbindAll() }
            camera = null
            preview = null
            analysis = null
            imageCapture = null
            camera2Control = null
            AppLog.e("Camera bind failed", error)
            _state.update {
                it.copy(
                    bound = false,
                    error = "Unable to start the camera: ${error.message ?: error.javaClass.simpleName}",
                )
            }
        }
    }

    private fun unbindInternal() {
        detachObservers()
        runCatching { activeRecording?.stop() }
        activeRecording = null
        recordingTarget = null
        videoCapture = null
        _state.update { it.copy(recording = false, recordingStartedAtMillis = 0L) }
        runCatching { provider?.unbindAll() }
            .onFailure { AppLog.w("unbindAll failed", it) }
        preview = null
        analysis = null
        imageCapture = null
        videoCapture = null
        camera = null
        camera2Control = null
        frameCounter.set(0)
        _state.update { it.copy(bound = false, measuredFps = 0f) }
    }

    private fun resolutionSelector(size: Size, preview: Boolean): ResolutionSelector {
        val builder = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    size,
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
            )
        return builder.build()
    }

    private fun selectorFor(lens: LensInfo?, available: List<CameraInfo>): CameraSelector {
        if (lens == null) {
            return if (available.any { it.lensFacing == CameraSelector.LENS_FACING_BACK }) {
                CameraSelector.DEFAULT_BACK_CAMERA
            } else {
                CameraSelector.DEFAULT_FRONT_CAMERA
            }
        }
        val selector = CameraSelector.Builder()
            .addCameraFilter { infos ->
                infos.filter { info -> Camera2CameraInfo.from(info).cameraId == lens.cameraId }
            }
            .build()
        return selector
    }

    private fun displayRotation(): Int {
        return try {
            @Suppress("DEPRECATION")
            val defaultDisplay = context.getSystemService(WindowManager::class.java)?.defaultDisplay
            defaultDisplay?.rotation ?: android.view.Surface.ROTATION_0
        } catch (error: Throwable) {
            android.view.Surface.ROTATION_0
        }
    }

    /* ------------------------------------------------------------------ */
    /* Capabilities                                                        */
    /* ------------------------------------------------------------------ */

    private fun loadLensCatalog() {
        val provider = provider ?: return
        val raw = provider.availableCameraInfos.mapNotNull { info ->
            val facing: Int? = info.lensFacing
            if (facing == null) return@mapNotNull null
            val camera2 = Camera2CameraInfo.from(info)
            val cameraId = camera2.cameraId
            val focal = characteristic(
                camera2,
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS,
            )?.minOrNull()
            RawLens(
                cameraId = cameraId,
                facing = facing,
                focal = focal,
                sensorOrientation = info.sensorRotationDegrees,
                physicalIds = physicalCameraIds(cameraId),
            )
        }.distinctBy { it.cameraId }

        val counts = raw.groupingBy { it.facing }.eachCount()
        val seen = mutableMapOf<Int?, Int>()
        lensCatalog = raw.map { lens ->
            val index = (seen[lens.facing] ?: 0) + 1
            seen[lens.facing] = index
            val base = when (lens.facing) {
                CameraSelector.LENS_FACING_FRONT -> "Front"
                CameraSelector.LENS_FACING_BACK -> "Back"
                CameraSelector.LENS_FACING_EXTERNAL -> "External"
                else -> "Camera"
            }
            val label = buildString {
                append(base)
                lens.focal?.let { append(" · ${it.roundToInt()} mm") }
                if ((counts[lens.facing] ?: 0) > 1) append(" ($index)")
            }
            LensInfo(
                cameraId = lens.cameraId,
                facing = lens.facing,
                label = label,
                focalLengthMm = lens.focal,
                sensorOrientationDegrees = lens.sensorOrientation,
                physicalCameraIds = lens.physicalIds,
            )
        }.sortedWith(compareBy({ if (it.isFront) 1 else 0 }, { -(it.focalLengthMm ?: 0f) }))

        if (lensCatalog.isEmpty()) {
            _state.update { it.copy(error = "No camera lenses were reported by CameraX.") }
        } else {
            _state.update { it.copy(capabilities = it.capabilities.copy(lenses = lensCatalog)) }
            if (selectedLens == null) selectedLens = chooseDefaultLens()
        }
    }

    private fun chooseDefaultLens(): LensInfo? {
        val preferFrontValue = preferredFront == true
        return lensCatalog.firstOrNull { it.isFront == preferFrontValue }
            ?: lensCatalog.firstOrNull { !it.isFront }
            ?: lensCatalog.firstOrNull()
    }

    private fun updateCapabilities(cameraInfo: CameraInfo, available: List<CameraInfo>) {
        val camera2 = Camera2CameraInfo.from(cameraInfo)
        val exposure: ExposureState = cameraInfo.exposureState
        val exposureRange = exposure.exposureCompensationRange
        val step = runCatching { exposure.exposureCompensationStep.toFloat() }.getOrElse { 0f }
        val zoomState = cameraInfo.zoomState.value
        val maxDigitalZoom = characteristic(
            camera2,
            CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM,
        ) ?: 1f
        val streamConfiguration = characteristic(
            camera2,
            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
        )
        val analysisSizes = streamConfiguration
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.toList()
            ?.filter { it.width in 1..4096 && it.height in 1..4096 }
            ?.sortedByDescending { it.width.toLong() * it.height }
            ?.take(48)
            .orEmpty()
        val jpegSizes = streamConfiguration
            ?.getOutputSizes(ImageFormat.JPEG)
            ?.toList()
            ?.filter { it.width in 1..8192 && it.height in 1..8192 }
            ?.sortedByDescending { it.width.toLong() * it.height }
            ?.take(48)
            .orEmpty()

        val shutterRange = characteristic(
            camera2,
            CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE,
        )?.let { it.lower..it.upper }
        val isoRange = characteristic(
            camera2,
            CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE,
        )?.let { it.lower..it.upper }
        val aperture = characteristic(
            camera2,
            CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES,
        )?.minOrNull()

        val focusReported = characteristic(
            camera2,
            CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES,
        )?.toList().orEmpty()
        val focusModes = FocusMode.entries.filter { focusReported.contains(it.camera2Mode) }

        val whiteBalanceReported = characteristic(
            camera2,
            CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES,
        )?.toList().orEmpty()
        val whiteBalanceModes = WhiteBalanceMode.entries
            .filter { whiteBalanceReported.contains(it.camera2Mode) }

        val ranges = characteristic(
            camera2,
            CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
        )?.toList().orEmpty()
        fpsRanges = ranges
        val fpsOptions = FrameRates.all.filter { candidate ->
            ranges.any { it.contains(candidate) }
        }

        val dynamicRanges = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val profiles = characteristic(
                camera2,
                CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES,
            )
            val supported: Set<Long> = profiles?.supportedProfiles ?: emptySet()
            buildList {
                add(DynamicRangeProfile.STANDARD)
                if (supported.contains(DynamicRangeProfiles.HLG10)) {
                    add(DynamicRangeProfile.HLG10)
                }
                if (supported.contains(DynamicRangeProfiles.HDR10)) {
                    add(DynamicRangeProfile.HDR10)
                }
            }
        } else {
            listOf(DynamicRangeProfile.STANDARD)
        }

        val hardwareLevel = when (
            characteristic(camera2, CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
        ) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "Legacy"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "Limited"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "Full"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "Level 3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "External"
            else -> "Unknown"
        }

        val capabilities = _state.value.capabilities.copy(
            lenses = lensCatalog.ifEmpty { _state.value.capabilities.lenses },
            minZoom = zoomState?.minZoomRatio ?: 1f,
            maxZoom = zoomState?.maxZoomRatio ?: maxDigitalZoom,
            exposureRange = exposureRange?.let { it.lower..it.upper },
            exposureStepEv = step,
            shutterRangeNs = shutterRange,
            isoRange = isoRange,
            aperture = aperture,
            focusModes = focusModes,
            whiteBalanceModes = whiteBalanceModes,
            hasFlash = cameraInfo.hasFlashUnit(),
            fpsOptions = fpsOptions,
            analysisSizes = analysisSizes,
            jpegSizes = jpegSizes,
            dynamicRangeProfiles = dynamicRanges,
            hardwareLevel = hardwareLevel,
        )

        val selectedFocus = when {
            focusModes.contains(_state.value.focusMode) -> _state.value.focusMode
            focusModes.contains(FocusMode.CONTINUOUS_VIDEO) -> FocusMode.CONTINUOUS_VIDEO
            else -> focusModes.firstOrNull() ?: _state.value.focusMode
        }
        val selectedWhiteBalance = when {
            whiteBalanceModes.contains(_state.value.whiteBalanceMode) -> _state.value.whiteBalanceMode
            whiteBalanceModes.contains(WhiteBalanceMode.AUTO) -> WhiteBalanceMode.AUTO
            else -> whiteBalanceModes.firstOrNull() ?: _state.value.whiteBalanceMode
        }
        val exposureIndex = exposureRange?.let {
            _state.value.exposureIndex.coerceIn(it.lower, it.upper)
        } ?: 0

        _state.update {
            it.copy(
                capabilities = capabilities,
                zoomRatio = zoomState?.zoomRatio ?: it.zoomRatio,
                exposureIndex = exposureIndex,
                shutterNs = it.shutterNs.takeIf { value -> value > 0L }
                    ?: shutterRange?.let { range -> 20_000_000L.coerceIn(range.first, range.last) }
                    ?: 0L,
                iso = it.iso.takeIf { value -> value > 0 }
                    ?: isoRange?.let { range -> 400.coerceIn(range.first, range.last) }
                    ?: 0,
                focusMode = selectedFocus,
                whiteBalanceMode = selectedWhiteBalance,
                fps = resolvedFps(),
                torchOn = cameraInfo.torchState.value == 1,
            )
        }
        loadLensCatalog()
    }

    private fun resolvedFps(): Int {
        val options = _state.value.capabilities.fpsOptions
        return when {
            options.isEmpty() -> requestedFps
            options.contains(requestedFps) -> requestedFps
            else -> options.minByOrNull { kotlin.math.abs(it - requestedFps) } ?: requestedFps
        }
    }

    private fun applyCaptureOptions() {
        val control = camera2Control ?: return
        val capabilities = _state.value.capabilities
        val state = _state.value
        val builder = CaptureRequestOptions.Builder()
        var hasOption = false

        if (capabilities.focusModes.contains(state.focusMode)) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                state.focusMode.camera2Mode,
            )
            hasOption = true
        }
        if (state.manualWhiteBalance) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_OFF,
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX,
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                whiteBalanceGains(state.kelvin, state.tint),
            )
            hasOption = true
        } else if (capabilities.whiteBalanceModes.contains(state.whiteBalanceMode)) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                state.whiteBalanceMode.camera2Mode,
            )
            hasOption = true
        }
        val manualExposure = !state.shutterAuto || !state.isoAuto
        if (manualExposure) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_OFF,
            )
            builder.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                state.shutterNs.coerceAtLeast(1L),
            )
            builder.setCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                state.iso.coerceAtLeast(1),
            )
            hasOption = true
        } else {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_ON,
            )
            hasOption = true
        }
        if (capabilities.exposureRange != null && !manualExposure) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_LOCK,
                state.exposureMode == ExposureMode.LOCKED,
            )
            hasOption = true
        }
        val fpsRange = fpsRangeFor(state.fps)
        if (fpsRange != null) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
            hasOption = true
        }
        if (!hasOption) return
        runCatching { control.setCaptureRequestOptions(builder.build()) }
            .onFailure {
                AppLog.w("Camera2 capture options rejected", it)
                report("This camera rejected a manual control setting.")
            }
    }

    private fun whiteBalanceGains(kelvin: Int, tint: Int): RggbChannelVector {
        val kelvinOffset = (kelvin - 5600).coerceIn(-3000, 4000) / 4000f
        val green = (1f - tint / 100f * 0.35f).coerceIn(0.25f, 4f)
        val red = (1f + kelvinOffset * 0.55f).coerceIn(0.25f, 4f)
        val blue = (1f - kelvinOffset * 0.55f).coerceIn(0.25f, 4f)
        return RggbChannelVector(red, green, blue, green)
    }

    private fun fpsRangeFor(fps: Int): Range<Int>? {
        if (fpsRanges.isEmpty()) return null
        val containing = fpsRanges.filter { it.contains(fps) }
        return if (containing.isNotEmpty()) {
            containing.minByOrNull { it.upper - it.lower }
        } else {
            fpsRanges.minByOrNull { kotlin.math.abs(it.upper - fps) }
        }
    }

    private fun observe(cameraInfo: CameraInfo) {
        detachObservers()
        observedCameraInfo = cameraInfo
        cameraInfo.zoomState.observeForever(zoomObserver)
        cameraInfo.torchState.observeForever(torchObserver)
    }

    private fun detachObservers() {
        observedCameraInfo?.let { info ->
            info.zoomState.removeObserver(zoomObserver)
            info.torchState.removeObserver(torchObserver)
        }
        observedCameraInfo = null
    }

    private fun physicalCameraIds(cameraId: String): Set<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return emptySet()
        return runCatching {
            cameraManager?.getCameraCharacteristics(cameraId)?.physicalCameraIds ?: emptySet()
        }.getOrElse { emptySet() }
    }

    private fun <T> characteristic(
        info: Camera2CameraInfo,
        key: CameraCharacteristics.Key<T>,
    ): T? = runCatching { info.getCameraCharacteristic(key) }.getOrNull()

    /* ------------------------------------------------------------------ */
    /* Helpers                                                             */
    /* ------------------------------------------------------------------ */

    private fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun report(message: String) {
        AppLog.w(message)
        _messages.tryEmit(message)
    }

    private data class RawLens(
        val cameraId: String,
        val facing: Int,
        val focal: Float?,
        val sensorOrientation: Int,
        val physicalIds: Set<String>,
    )
}
