package studio.camlink.streaming

import android.content.Context
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.audio.JavaAudioDeviceModule
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnectionFactory
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import studio.camlink.camera.WebRtcCameraCapturer
import studio.camlink.util.AppLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * PeerConnectionFactory.initialize is process-global and must happen exactly
 * once before any factory is built.
 */
object WebRtcRuntime {
    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val options = PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
            PeerConnectionFactory.initialize(options)
            initialized = true
            AppLog.i("WebRTC runtime initialized")
        }
    }
}

/**
 * Owns the media pipeline for one broadcast. The factory, EGL context and
 * audio device module are released with [release] when the foreground service
 * stops, so a subsequent broadcast picks up current audio processing settings.
 */
class WebRtcCore(
    context: Context,
    echoCancellation: Boolean,
    noiseSuppression: Boolean,
) {
    private val appContext = context.applicationContext
    private val released = AtomicBoolean(false)

    val aecSupported: Boolean = JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported()
    val noiseSuppressionSupported: Boolean = JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported()

    val eglBase: EglBase = EglBase.create()
    private val audioModule: JavaAudioDeviceModule
    val factory: PeerConnectionFactory
    val videoSource: VideoSource
    val videoTrack: VideoTrack
    val audioSource: AudioSource
    val audioTrack: AudioTrack
    val capturer = WebRtcCameraCapturer()

    init {
        WebRtcRuntime.ensureInitialized(appContext)

        audioModule = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(echoCancellation && aecSupported)
            .setUseHardwareNoiseSuppressor(noiseSuppression && noiseSuppressionSupported)
            .createAudioDeviceModule()

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioModule)
            .setVideoEncoderFactory(
                DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true),
            )
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()

        videoSource = factory.createVideoSource(false)
        capturer.initialize(null, appContext, videoSource.capturerObserver)
        videoTrack = factory.createVideoTrack("camlink-video", videoSource)

        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("camlink-audio", audioSource)
        audioTrack.setEnabled(false)
    }

    fun startCapture(width: Int, height: Int, fps: Int) {
        if (released.get()) return
        capturer.startCapture(width.coerceAtLeast(2), height.coerceAtLeast(2), fps.coerceAtLeast(1))
        videoTrack.setEnabled(true)
    }

    fun stopCapture() {
        capturer.stopCapture()
    }

    fun setAudioEnabled(enabled: Boolean) {
        audioTrack.setEnabled(enabled)
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { capturer.dispose() }
        runCatching { videoTrack.dispose() }
        runCatching { videoSource.dispose() }
        runCatching { audioTrack.dispose() }
        runCatching { audioSource.dispose() }
        runCatching { factory.dispose() }
        runCatching { audioModule.release() }
        runCatching { eglBase.release() }
        AppLog.i("WebRTC media pipeline released")
    }
}
