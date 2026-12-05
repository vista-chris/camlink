package studio.camlink.direct

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import studio.camlink.camera.CameraEngine
import java.security.SecureRandom

/**
 * Phone-hosted camera link using the proven 0.9 MJPEG transport. OBS loads the
 * generated page and receives a multipart JPEG stream directly from the phone.
 *
 * The current preview improvements are retained: Direct mode binds only
 * Preview + ImageAnalysis, VideoCapture stays lazy, and the viewfinder uses the
 * performance/full-screen preview configuration.
 */
class DirectModeController(
    private val context: Context,
    private val cameraEngine: CameraEngine,
) {
    private val _state = MutableStateFlow(DirectModeState())
    val state: StateFlow<DirectModeState> = _state.asStateFlow()

    private var server: DirectStreamServer? = null
    private var producer: MjpegFrameProducer? = null
    private val preferences = context.getSharedPreferences("camlink_direct", Context.MODE_PRIVATE)

    @Synchronized
    fun start(): String? {
        if (_state.value.running) return null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            val message = "Camera permission is required. Open CamLink and allow camera access."
            _state.value = DirectModeState(error = message)
            return message
        }
        val ip = LocalNetwork.ipv4Address()
        if (ip == null) {
            val message = "Connect the phone to Wi-Fi, then try again."
            _state.value = DirectModeState(error = message)
            return message
        }
        val token = persistentCode()
        val cameraState = cameraEngine.state.value
        val targetWidth = cameraState.resolution.width
        val targetHeight = cameraState.resolution.height
        val targetFps = cameraState.fps.coerceIn(1, 60)
        val frameProducer = MjpegFrameProducer(targetFps = targetFps, jpegQuality = 95)
        val nextServer = DirectStreamServer(
            port = PORT,
            token = token,
            frameProvider = { frameProducer.latestJpeg },
            onViewerCount = { count -> _state.update { it.copy(viewers = count) } },
            onFrameWritten = { },
        )
        runCatching { nextServer.start() }.onFailure { error ->
            val message = "Port $PORT is busy. Stop the other camera app and try again."
            _state.value = DirectModeState(error = message)
            return message
        }

        cameraEngine.setDirectMode(true)
        cameraEngine.setServiceActive(true)
        cameraEngine.addFrameConsumer(frameProducer)
        producer = frameProducer
        server = nextServer
        val url = "http://$ip:$PORT/c/$token"
        _state.value = DirectModeState(
            running = true,
            url = url,
            startedAt = System.currentTimeMillis(),
            resolution = "${targetWidth}×${targetHeight}",
            fps = targetFps,
            transport = "MJPEG",
            audio = false,
        )
        Log.i(TAG, "Direct MJPEG link started: $url")
        return null
    }

    @Synchronized
    fun stop() {
        if (!_state.value.running) return
        producer?.let { cameraEngine.removeFrameConsumer(it) }
        producer = null
        runCatching { server?.stop() }
        server = null
        cameraEngine.setServiceActive(false)
        cameraEngine.setDirectMode(false)
        _state.value = DirectModeState()
        Log.i(TAG, "Direct MJPEG link stopped")
    }

    private fun persistentCode(): String {
        preferences.getString(KEY_CODE, null)?.takeIf { it.length == 8 }?.let { return it }
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        val code = buildString {
            repeat(8) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
        preferences.edit().putString(KEY_CODE, code).apply()
        return code
    }

    private companion object {
        const val PORT = 8080
        const val KEY_CODE = "stable_code"
        const val TAG = "CamLinkDirect"
    }
}
