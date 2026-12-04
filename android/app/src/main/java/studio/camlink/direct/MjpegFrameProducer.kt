package studio.camlink.direct

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import studio.camlink.camera.CameraFrameConsumer
import java.io.ByteArrayOutputStream

/**
 * Converts the CameraX analysis frame into a JPEG for the direct MJPEG server.
 * Frame rate follows the selected camera frame rate; JPEG quality is kept high
 * so OBS does not show the ringing and soft edges of a low-quality MJPEG feed.
 */
class MjpegFrameProducer(
    targetFps: Int = 15,
    private val jpegQuality: Int = 95,
) : CameraFrameConsumer {
    @Volatile
    var latestJpeg: ByteArray? = null
        private set

    private var lastEncodedAt = 0L
    private val frameIntervalMs = (1000L / targetFps.coerceIn(1, 60)).coerceAtLeast(16L)

    override fun onFrame(image: ImageProxy, rotationDegrees: Int, timestamp: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastEncodedAt < frameIntervalMs) return
        lastEncodedAt = now
        val source = runCatching { image.toBitmap() }.getOrNull() ?: return
        var rotated: Bitmap? = null
        try {
            val output = if (rotationDegrees % 360 == 0) {
                source
            } else {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, rotationDegrees % 90 == 0)
                    .also { rotated = it }
            }
            val bytes = ByteArrayOutputStream(64 * 1024)
            output.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(40, 95), bytes)
            latestJpeg = bytes.toByteArray()
        } finally {
            rotated?.recycle()
            source.recycle()
        }
    }
}
