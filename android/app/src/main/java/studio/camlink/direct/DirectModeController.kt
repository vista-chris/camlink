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
import studio.camlink.streaming.WebRtcCore
import java.security.SecureRandom

/**
 * Owns the phone-hosted WebRTC camera link. The phone serves the OBS browser
 * page and answers the browser's SDP offer over plain HTTP; media travels
 * peer-to-peer over WebRTC, so the feed is H.264/VP8 with Opus audio instead of
 * a compressed MJPEG image.
 */
class DirectModeController(
    private val context: Context,
    private val cameraEngine: CameraEngine,
) {
    private val _state = MutableStateFlow(DirectModeState())
    val state: StateFlow<DirectModeState> = _state.asStateFlow()

    private var server: DirectStreamServer? = null
    private var core: WebRtcCore? = null
    private var peer: DirectWebRtcPeer? = null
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

        val nextCore = try {
            WebRtcCore(
                context = context,
                echoCancellation = true,
                noiseSuppression = true,
            )
        } catch (error: Throwable) {
            val message = "WebRTC could not start: ${error.message ?: "encoder unavailable"}"
            _state.value = DirectModeState(error = message)
            return message
        }

        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        nextCore.setAudioEnabled(micGranted)
        cameraEngine.setDirectMode(true)
        nextCore.startCapture(targetWidth, targetHeight, targetFps)
        cameraEngine.addFrameConsumer(nextCore.capturer)
        cameraEngine.addFrameConsumer(frameProducer)
        cameraEngine.setServiceActive(true)

        val nextServer = DirectStreamServer(
            port = PORT,
            token = token,
            frameProvider = { frameProducer.latestJpeg },
            onViewerCount = { count -> _state.update { it.copy(viewers = count) } },
            onFrameWritten = { /* WebRTC does not use the MJPEG writer */ },
            statusProvider = {
                val camera = cameraEngine.state.value
                """{"bound":${camera.bound},"active":${camera.active},"frames":${cameraEngine.frameCount()},"error":${org.json.JSONObject.quote(camera.error ?: "")}}"""
            },
            webRtcOfferHandler = { offer ->
                synchronized(this) {
                    peer?.let { runCatching { it.close() } }
                    val next = runCatching {
                        DirectWebRtcPeer(
                            factory = nextCore.factory,
                            videoTrack = nextCore.videoTrack,
                            audioTrack = nextCore.audioTrack.takeIf { micGranted },
                        )
                    }.getOrElse { error ->
                        Log.w(TAG, "Could not create WebRTC peer", error)
                        null
                    }
                    peer = next
                    if (next != null) _state.update { it.copy(viewers = 1) }
                    next?.answer(offer)
                }
            },
        )
        runCatching { nextServer.start() }.onFailure { error ->
            runCatching { cameraEngine.removeFrameConsumer(nextCore.capturer) }
            runCatching { cameraEngine.removeFrameConsumer(frameProducer) }
            runCatching { nextCore.release() }
            val message = "Port $PORT is busy. Stop the other camera app and try again."
            _state.value = DirectModeState(error = message)
            return message
        }

        core = nextCore
        producer = frameProducer
        server = nextServer
        val url = "http://$ip:$PORT/c/$token"
        _state.value = DirectModeState(
            running = true,
            url = url,
            startedAt = System.currentTimeMillis(),
            resolution = "${targetWidth}×${targetHeight}",
            fps = targetFps,
            transport = "WebRTC",
            audio = micGranted,
        )
        Log.i(TAG, "Direct WebRTC link started: $url")
        return null
    }

    @Synchronized
    fun stop() {
        if (!_state.value.running) return
        peer?.let { runCatching { it.close() } }
        peer = null
        producer?.let { cameraEngine.removeFrameConsumer(it) }
        producer = null
        core?.let { runningCore ->
            cameraEngine.removeFrameConsumer(runningCore.capturer)
            runCatching { runningCore.release() }
        }
        core = null
        runCatching { server?.stop() }
        server = null
        cameraEngine.setServiceActive(false)
        cameraEngine.setDirectMode(false)
        _state.value = DirectModeState()
        Log.i(TAG, "Direct WebRTC link stopped")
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
