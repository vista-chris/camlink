package studio.camlink.ndi

import studio.camlink.BuildConfig
import studio.camlink.camera.I420Frame
import studio.camlink.camera.I420Utils
import studio.camlink.util.AppLog
import java.nio.ByteBuffer

sealed interface NdiAvailability {
    data class Available(val message: String) : NdiAvailability
    data class Unavailable(val reason: String) : NdiAvailability
}

/**
 * Thin JNI wrapper around the official NDI SDK sender. The native target is
 * only built when `camlink.ndi.enabled=true` and `NDI_SDK_DIR` points at an
 * installed official SDK. When the .so is absent, [availability] reports that
 * honestly and no source is ever advertised to the network.
 */
class NdiSender private constructor() {

    private val lock = Any()
    @Volatile
    private var handle: Long = 0L
    private var directBuffer: ByteBuffer? = null

    val isOpen: Boolean get() = handle != 0L

    fun sendVideo(frame: I420Frame, rotationDegrees: Int, fps: Int): Boolean {
        synchronized(lock) {
            if (handle == 0L) return false
            val upright = I420Utils.rotate(frame, rotationDegrees)
            if (upright.width % 2 != 0 || upright.height % 2 != 0) {
                return false
            }
            val required = upright.byteCount
            var buffer = directBuffer
            if (buffer == null || buffer.capacity() < required) {
                buffer = ByteBuffer.allocateDirect(required)
                directBuffer = buffer
            }
            buffer.clear()
            buffer.put(upright.data)
            buffer.flip()
            return try {
                nativeSendVideo(
                    handle,
                    buffer,
                    upright.width,
                    upright.height,
                    fps.coerceAtLeast(1),
                    1,
                )
            } catch (error: Throwable) {
                AppLog.w("NDI video send failed", error)
                false
            }
        }
    }

    fun sendAudio(samples: ShortArray, sampleRate: Int, channels: Int): Boolean {
        if (samples.isEmpty()) return true
        synchronized(lock) {
            if (handle == 0L) return false
            return try {
                nativeSendAudio(handle, samples, sampleRate, channels)
            } catch (error: Throwable) {
                AppLog.w("NDI audio send failed", error)
                false
            }
        }
    }

    fun close() {
        synchronized(lock) {
            val current = handle
            handle = 0L
            if (current != 0L) {
                runCatching { nativeDestroy(current) }
                    .onFailure { AppLog.w("NDI sender destroy failed", it) }
            }
        }
    }

    private external fun nativeCreate(sourceName: String): Long
    private external fun nativeSendVideo(
        handle: Long,
        data: ByteBuffer,
        width: Int,
        height: Int,
        fpsNumerator: Int,
        fpsDenominator: Int,
    ): Boolean

    private external fun nativeSendAudio(
        handle: Long,
        samples: ShortArray,
        sampleRate: Int,
        channels: Int,
    ): Boolean

    private external fun nativeDestroy(handle: Long)

    companion object {
        private const val LIBRARY_NAME = "camlink_ndi"

        private val loadError: String? = try {
            System.loadLibrary(LIBRARY_NAME)
            null
        } catch (error: Throwable) {
            error.message ?: error.javaClass.simpleName
        }

        val availability: NdiAvailability by lazy {
            if (loadError == null) {
                NdiAvailability.Available(
                    "Native NDI sender loaded. Frames are sent with NDIlib_send_send_video_v2.",
                )
            } else {
                NdiAvailability.Unavailable(buildUnavailableReason(loadError))
            }
        }

        fun create(sourceName: String): Result<NdiSender> {
            val failure = loadError
            if (failure != null) {
                return Result.failure(
                    IllegalStateException(buildUnavailableReason(failure)),
                )
            }
            if (sourceName.isBlank()) {
                return Result.failure(IllegalArgumentException("NDI source name is blank"))
            }
            val sender = NdiSender()
            return try {
                val created = sender.nativeCreate(sourceName.trim())
                if (created == 0L) {
                    sender.close()
                    Result.failure(
                        IllegalStateException(
                            "NDI could not create a sender. Check that the NDI runtime is installed " +
                                "and the source name is valid.",
                        ),
                    )
                } else {
                    sender.handle = created
                    Result.success(sender)
                }
            } catch (error: Throwable) {
                AppLog.e("NDI sender creation failed", error)
                Result.failure(error)
            }
        }

        private fun buildUnavailableReason(detail: String): String {
            return if (!BuildConfig.NDI_ENABLED) {
                "NDI SDK not installed. This APK was compiled without the native NDI sender " +
                    "(camlink.ndi.enabled=false). See android/README.md."
            } else {
                "NDI SDK not installed or libcamlink_ndi.so could not be loaded: $detail"
            }
        }
    }
}
