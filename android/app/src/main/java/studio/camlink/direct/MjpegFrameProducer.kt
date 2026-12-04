package studio.camlink.direct

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import studio.camlink.camera.CameraFrameConsumer
import java.io.ByteArrayOutputStream

/**
 * Converts the CameraX analysis frame into a JPEG for the direct MJPEG server.
 * This path is intentionally limited to 720p/15 fps so it stays usable on
 * mid-range phones and leaves CPU headroom for the camera pipeline.
 */
class MjpegFrameProducer : CameraFrameConsumer {
    @Volatile
    var latestJpeg: ByteArray? = null
        private set

    private var lastEncodedAt = 0L

    override fun onFrame(image: ImageProxy, rotationDegrees: Int, timestamp: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastEncodedAt < FRAME_INTERVAL_MS) return
        lastEncodedAt = now
        val source = runCatching { image.toBitmap() }.getOrNull() ?: return
        var rotated: Bitmap? = null
        try {
            val output = if (rotationDegrees % 360 == 0) {
                source
            } else {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
                    .also { rotated = it }
            }
            val bytes = ByteArrayOutputStream(64 * 1024)
            output.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
            latestJpeg = bytes.toByteArray()
        } finally {
            rotated?.recycle()
            source.recycle()
        }
    }

    private companion object {
        const val FRAME_INTERVAL_MS = 66L // ~15 fps
        const val JPEG_QUALITY = 62
    }
}
