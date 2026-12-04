package studio.camlink.direct

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import studio.camlink.camera.CameraEngine
import java.security.SecureRandom

/**
 * Owns the phone-hosted camera link. No HTTP API, signaling server or cloud
 * session is involved; the Android device serves both the OBS page and the
 * MJPEG stream directly.
 */
class DirectModeController(
    private val context: Context,
    private val cameraEngine: CameraEngine,
) {
    private val _state = MutableStateFlow(DirectModeState())
    val state: StateFlow<DirectModeState> = _state.asStateFlow()

    private var server: DirectStreamServer? = null
    private var producer: MjpegFrameProducer? = null
    private var previousResolution: android.util.Size? = null
    private var previousFps: Int? = null
    private val preferences = context.getSharedPreferences("camlink_direct", Context.MODE_PRIVATE)

    @Synchronized
    fun start(): String? {
        if (_state.value.running) return null
        val ip = LocalNetwork.ipv4Address()
        if (ip == null) {
            val message = "Connect the phone to Wi-Fi, then try again."
            _state.value = DirectModeState(error = message)
            return message
        }
        val token = persistentCode()
        val frameProducer = MjpegFrameProducer()
        val nextServer = DirectStreamServer(
            port = PORT,
            token = token,
            frameProvider = { frameProducer.latestJpeg },
            onViewerCount = { count -> _state.update { it.copy(viewers = count) } },
            onFrameWritten = { /* intentionally no UI state churn per frame */ },
        )
        runCatching { nextServer.start() }.onFailure { error ->
            val message = "Port $PORT is busy. Stop the other camera app and try again."
            _state.value = DirectModeState(error = message)
            return message
        }

        previousResolution = cameraEngine.state.value.resolution
        previousFps = cameraEngine.state.value.fps
        cameraEngine.setResolution(1280, 720)
        cameraEngine.setFps(15)
        cameraEngine.setServiceActive(true)
        cameraEngine.addFrameConsumer(frameProducer)
        producer = frameProducer
        server = nextServer
        val url = "http://$ip:$PORT/c/$token"
        _state.value = DirectModeState(
            running = true,
            url = url,
            startedAt = System.currentTimeMillis(),
            resolution = "1280×720",
            fps = 15,
        )
        Log.i(TAG, "Direct camera link started: $url")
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
        previousResolution?.let { cameraEngine.setResolution(it.width, it.height) }
        previousFps?.let { cameraEngine.setFps(it) }
        previousResolution = null
        previousFps = null
        _state.value = DirectModeState()
        Log.i(TAG, "Direct camera link stopped")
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
