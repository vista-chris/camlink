package studio.camlink.camera

import android.content.Context
import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import studio.camlink.util.AppLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bridges CameraX ImageAnalysis into a WebRTC video source.
 *
 * The SurfaceTextureHelper is supplied by WebRTC for ordinary camera
 * capturers. This capturer does not own a surface: CameraX has already decoded
 * frames, so the helper is retained only to satisfy the VideoCapturer contract.
 */
class WebRtcCameraCapturer : VideoCapturer, CameraFrameConsumer {

    @Volatile
    private var observer: CapturerObserver? = null

    private val capturing = AtomicBoolean(false)
    private val warningGate = AtomicBoolean(false)

    @Volatile
    private var requestedWidth: Int = 0

    @Volatile
    private var requestedHeight: Int = 0

    @Volatile
    private var requestedFps: Int = 0

    override fun initialize(
        surfaceTextureHelper: SurfaceTextureHelper?,
        applicationContext: Context?,
        capturerObserver: CapturerObserver?,
    ) {
        observer = capturerObserver
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        requestedWidth = width
        requestedHeight = height
        requestedFps = framerate
        warningGate.set(false)
        val wasCapturing = capturing.getAndSet(true)
        if (!wasCapturing) {
            // WebRTC's VideoSource waits for this callback before it starts
            // requesting/encoding frames from a custom capturer.
            observer?.onCapturerStarted(true)
        }
    }

    override fun stopCapture() {
        val wasCapturing = capturing.getAndSet(false)
        if (wasCapturing) {
            observer?.onCapturerStopped()
        }
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        requestedWidth = width
        requestedHeight = height
        requestedFps = framerate
        // The actual CameraX analysis resolution is controlled by CameraEngine;
        // this record is informational for diagnostics.
    }

    override fun isScreencast(): Boolean = false

    override fun dispose() {
        stopCapture()
        observer = null
    }

    override fun onFrame(image: ImageProxy, rotationDegrees: Int, timestampNs: Long) {
        if (!capturing.get()) return
        val observer = observer ?: return
        if (image.format != ImageFormat.YUV_420_888) {
            warnOnce("Unexpected camera format ${image.format}; expected YUV_420_888")
            return
        }
        val buffer = try {
            I420Converter.toI420Buffer(image)
        } catch (error: Throwable) {
            warnOnce("I420 conversion failed: ${error.message}")
            return
        }
        val timestamp = if (timestampNs > 0L) timestampNs else System.nanoTime()
        val frame = try {
            // VideoFrame takes ownership of the I420Buffer. The buffer must not
            // be released separately; only frame.release() is valid afterwards.
            VideoFrame(buffer, rotationDegrees, timestamp)
        } catch (error: Throwable) {
            buffer.release()
            warnOnce("VideoFrame construction failed: ${error.message}")
            return
        }
        try {
            observer.onFrameCaptured(frame)
        } catch (error: Throwable) {
            warnOnce("Frame delivery failed: ${error.message}")
        } finally {
            frame.release()
        }
    }

    val format: Triple<Int, Int, Int>
        get() = Triple(requestedWidth, requestedHeight, requestedFps)

    private fun warnOnce(message: String) {
        if (warningGate.compareAndSet(false, true)) {
            AppLog.w(message)
        }
    }
}
