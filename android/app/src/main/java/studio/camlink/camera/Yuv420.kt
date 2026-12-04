package studio.camlink.camera

import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import org.webrtc.JavaI420Buffer
import org.webrtc.VideoFrame
import java.nio.ByteBuffer

/**
 * Converts CameraX YUV_420_888 planes into tightly packed I420.
 *
 * Camera2 row strides are not guaranteed to equal the image width and the U/V
 * planes may be interleaved with a pixel stride of two. Reading either plane as
 * a contiguous width*height block is the classic source of green/torn frames,
 * so every row is copied explicitly using the reported stride.
 */
object I420Converter {

    fun toI420Buffer(image: ImageProxy): VideoFrame.I420Buffer {
        require(image.format == ImageFormat.YUV_420_888) {
            "Expected YUV_420_888, got ${image.format}"
        }
        require(image.planes.size >= 3) { "Expected three YUV planes" }

        val width = image.width
        val height = image.height
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        val buffer = JavaI420Buffer.allocate(width, height)

        copyPlaneToBuffer(image.planes[0], width, height, buffer.dataY, buffer.strideY)
        copyPlaneToBuffer(image.planes[1], chromaWidth, chromaHeight, buffer.dataU, buffer.strideU)
        copyPlaneToBuffer(image.planes[2], chromaWidth, chromaHeight, buffer.dataV, buffer.strideV)
        return buffer
    }

    fun toPackedI420(image: ImageProxy): I420Frame {
        require(image.format == ImageFormat.YUV_420_888) {
            "Expected YUV_420_888, got ${image.format}"
        }
        require(image.planes.size >= 3) { "Expected three YUV planes" }

        val width = image.width
        val height = image.height
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        val ySize = width * height
        val chromaSize = chromaWidth * chromaHeight
        val data = ByteArray(ySize + chromaSize * 2)

        copyPlaneToArray(image.planes[0], width, height, data, 0, width)
        copyPlaneToArray(image.planes[1], chromaWidth, chromaHeight, data, ySize, chromaWidth)
        copyPlaneToArray(
            image.planes[2],
            chromaWidth,
            chromaHeight,
            data,
            ySize + chromaSize,
            chromaWidth,
        )
        return I420Frame(width, height, data)
    }

    private fun copyPlaneToBuffer(
        plane: ImageProxy.PlaneProxy,
        width: Int,
        height: Int,
        destination: ByteBuffer,
        destinationStride: Int,
    ) {
        val source = plane.buffer.duplicate()
        val base = source.position()
        val limit = source.limit()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        for (row in 0 until height) {
            val sourceRow = base + row * rowStride
            val destinationRow = row * destinationStride
            for (column in 0 until width) {
                val sourceIndex = sourceRow + column * pixelStride
                val value = if (sourceIndex < limit) source.get(sourceIndex) else 0
                destination.put(destinationRow + column, value)
            }
        }
    }

    private fun copyPlaneToArray(
        plane: ImageProxy.PlaneProxy,
        width: Int,
        height: Int,
        destination: ByteArray,
        destinationOffset: Int,
        destinationStride: Int,
    ) {
        val source = plane.buffer.duplicate()
        val base = source.position()
        val limit = source.limit()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride

        for (row in 0 until height) {
            val sourceRow = base + row * rowStride
            val destinationRow = destinationOffset + row * destinationStride
            for (column in 0 until width) {
                val sourceIndex = sourceRow + column * pixelStride
                destination[destinationRow + column] =
                    if (sourceIndex < limit) source.get(sourceIndex) else 0
            }
        }
    }
}

object I420Utils {

    /** Rotates a packed I420 frame clockwise by 0/90/180/270 degrees. */
    fun rotate(frame: I420Frame, rotationDegrees: Int): I420Frame {
        val rotation = ((rotationDegrees % 360) + 360) % 360
        if (rotation == 0) return frame
        if (rotation != 90 && rotation != 180 && rotation != 270) return frame

        val sourceWidth = frame.width
        val sourceHeight = frame.height
        val sourceChromaWidth = frame.chromaWidth
        val sourceChromaHeight = frame.chromaHeight

        val targetWidth = if (rotation == 180) sourceWidth else sourceHeight
        val targetHeight = if (rotation == 180) sourceHeight else sourceWidth
        val targetChromaWidth = (targetWidth + 1) / 2
        val targetChromaHeight = (targetHeight + 1) / 2

        val output = ByteArray(targetWidth * targetHeight + 2 * targetChromaWidth * targetChromaHeight)
        val sourceYSize = sourceWidth * sourceHeight
        val sourceChromaSize = sourceChromaWidth * sourceChromaHeight
        val targetYSize = targetWidth * targetHeight
        val targetChromaSize = targetChromaWidth * targetChromaHeight

        rotatePlane(
            source = frame.data,
            sourceOffset = 0,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            sourceStride = sourceWidth,
            target = output,
            targetOffset = 0,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            targetStride = targetWidth,
            rotation = rotation,
        )
        rotatePlane(
            source = frame.data,
            sourceOffset = sourceYSize,
            sourceWidth = sourceChromaWidth,
            sourceHeight = sourceChromaHeight,
            sourceStride = sourceChromaWidth,
            target = output,
            targetOffset = targetYSize,
            targetWidth = targetChromaWidth,
            targetHeight = targetChromaHeight,
            targetStride = targetChromaWidth,
            rotation = rotation,
        )
        rotatePlane(
            source = frame.data,
            sourceOffset = sourceYSize + sourceChromaSize,
            sourceWidth = sourceChromaWidth,
            sourceHeight = sourceChromaHeight,
            sourceStride = sourceChromaWidth,
            target = output,
            targetOffset = targetYSize + targetChromaSize,
            targetWidth = targetChromaWidth,
            targetHeight = targetChromaHeight,
            targetStride = targetChromaWidth,
            rotation = rotation,
        )
        return I420Frame(targetWidth, targetHeight, output)
    }

    private fun rotatePlane(
        source: ByteArray,
        sourceOffset: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceStride: Int,
        target: ByteArray,
        targetOffset: Int,
        targetWidth: Int,
        targetHeight: Int,
        targetStride: Int,
        rotation: Int,
    ) {
        for (y in 0 until sourceHeight) {
            for (x in 0 until sourceWidth) {
                val (targetX, targetY) = when (rotation) {
                    90 -> (sourceHeight - 1 - y) to x
                    180 -> (sourceWidth - 1 - x) to (sourceHeight - 1 - y)
                    270 -> y to (sourceWidth - 1 - x)
                    else -> x to y
                }
                if (targetX in 0 until targetWidth && targetY in 0 until targetHeight) {
                    target[targetOffset + targetY * targetStride + targetX] =
                        source[sourceOffset + y * sourceStride + x]
                }
            }
        }
    }

}
