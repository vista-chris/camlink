package studio.camlink.camera

import android.hardware.camera2.CaptureRequest
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageProxy

data class ResolutionOption(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int,
    val note: String,
)

object Resolutions {
    val all: List<ResolutionOption> = listOf(
        ResolutionOption("480p", "480p", 854, 480, "Reliable"),
        ResolutionOption("720p", "HD 720p", 1280, 720, "Recommended"),
        ResolutionOption("1080p", "Full HD 1080p", 1920, 1080, "Studio standard"),
        ResolutionOption("1440p", "2K 1440p", 2560, 1440, "High detail"),
        ResolutionOption("2160p", "4K 2160p", 3840, 2160, "Heavy encode"),
    )

    fun byId(id: String): ResolutionOption? = all.firstOrNull { it.id == id }

    fun closest(width: Int, height: Int): ResolutionOption =
        all.minByOrNull { option ->
            val dx = option.width - width
            val dy = option.height - height
            dx * dx + dy * dy
        } ?: all[1]
}

object FrameRates {
    val all: List<Int> = listOf(24, 25, 30, 50, 60)
}

data class LensInfo(
    val cameraId: String,
    val facing: Int?,
    val label: String,
    val focalLengthMm: Float?,
    val sensorOrientationDegrees: Int,
    val physicalCameraIds: Set<String> = emptySet(),
) {
    val isFront: Boolean get() = facing == CameraSelector.LENS_FACING_FRONT
    val facingLabel: String
        get() = when (facing) {
            CameraSelector.LENS_FACING_FRONT -> "Front"
            CameraSelector.LENS_FACING_BACK -> "Back"
            CameraSelector.LENS_FACING_EXTERNAL -> "External"
            else -> "Camera"
        }
}

enum class FocusMode(val label: String, val camera2Mode: Int) {
    CONTINUOUS_VIDEO("Continuous video", CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO),
    CONTINUOUS_PICTURE("Continuous picture", CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE),
    AUTO("Auto", CaptureRequest.CONTROL_AF_MODE_AUTO),
    MACRO("Macro", CaptureRequest.CONTROL_AF_MODE_MACRO),
    OFF("Fixed focus", CaptureRequest.CONTROL_AF_MODE_OFF);

    companion object {
        fun fromCamera2(value: Int): FocusMode? = entries.firstOrNull { it.camera2Mode == value }
    }
}

enum class WhiteBalanceMode(val label: String, val camera2Mode: Int) {
    AUTO("Auto", CaptureRequest.CONTROL_AWB_MODE_AUTO),
    INCANDESCENT("Incandescent", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("Fluorescent", CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT),
    WARM_FLUORESCENT("Warm fluorescent", CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT),
    DAYLIGHT("Daylight", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY_DAYLIGHT("Cloudy", CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    TWILIGHT("Twilight", CaptureRequest.CONTROL_AWB_MODE_TWILIGHT),
    SHADE("Shade", CaptureRequest.CONTROL_AWB_MODE_SHADE);

    companion object {
        fun fromCamera2(value: Int): WhiteBalanceMode? = entries.firstOrNull { it.camera2Mode == value }
    }
}

enum class ExposureMode(val label: String) {
    AUTO("Auto"),
    LOCKED("Locked"),
}

enum class DynamicRangeProfile(val label: String, val detail: String) {
    STANDARD("Standard · Rec.709 SDR", "8-bit SDR, the only mode delivered to WebRTC."),
    HLG10("HLG10", "10-bit HLG reported by Camera2; not encoded by the WebRTC path."),
    HDR10("HDR10", "10-bit PQ reported by Camera2; not encoded by the WebRTC path."),
    HDR10_PLUS("HDR10+", "Dynamic metadata HDR reported by Camera2; not encoded by WebRTC."),
}

data class CameraCapabilities(
    val lenses: List<LensInfo> = emptyList(),
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val exposureRange: IntRange? = null,
    val exposureStepEv: Float = 0f,
    val shutterRangeNs: LongRange? = null,
    val isoRange: IntRange? = null,
    val aperture: Float? = null,
    val focusModes: List<FocusMode> = emptyList(),
    val whiteBalanceModes: List<WhiteBalanceMode> = emptyList(),
    val hasFlash: Boolean = false,
    val fpsOptions: List<Int> = emptyList(),
    val analysisSizes: List<Size> = emptyList(),
    val jpegSizes: List<Size> = emptyList(),
    val dynamicRangeProfiles: List<DynamicRangeProfile> = emptyList(),
    val hardwareLevel: String = "Unknown",
) {
    val hasHlg: Boolean get() = dynamicRangeProfiles.contains(DynamicRangeProfile.HLG10)
    val hasHdr10: Boolean get() = dynamicRangeProfiles.contains(DynamicRangeProfile.HDR10)

    fun supportsResolution(width: Int, height: Int): Boolean =
        analysisSizes.any { it.width == width && it.height == height }

    fun supportsFps(fps: Int): Boolean = fpsOptions.contains(fps)

    fun nearestAnalysisSize(width: Int, height: Int): Size? {
        if (analysisSizes.isEmpty()) return null
        return analysisSizes.minByOrNull { size ->
            val dx = size.width - width
            val dy = size.height - height
            dx * dx + dy * dy
        }
    }
}

data class CameraState(
    val active: Boolean = false,
    val bound: Boolean = false,
    val lens: LensInfo? = null,
    val capabilities: CameraCapabilities = CameraCapabilities(),
    val zoomRatio: Float = 1f,
    val torchOn: Boolean = false,
    val exposureIndex: Int = 0,
    val shutterNs: Long = 0L,
    val iso: Int = 0,
    val shutterAuto: Boolean = true,
    val isoAuto: Boolean = true,
    val focusMode: FocusMode = FocusMode.CONTINUOUS_VIDEO,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.AUTO,
    val manualWhiteBalance: Boolean = false,
    val kelvin: Int = 5600,
    val tint: Int = 0,
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    val resolution: Size = Size(1920, 1080),
    val fps: Int = 30,
    val measuredFps: Float = 0f,
    val photoInProgress: Boolean = false,
    val lastPhotoUri: String? = null,
    val recording: Boolean = false,
    val recordingStartedAtMillis: Long = 0L,
    val lastVideoUri: String? = null,
    val error: String? = null,
) {
    val isFront: Boolean get() = lens?.isFront == true
    val exposureEv: Float
        get() = exposureIndex.toFloat() * capabilities.exposureStepEv
}

data class StreamFormat(val width: Int, val height: Int, val fps: Int)

/** A tightly packed I420 frame (Y, U, V, no row padding). */
data class I420Frame(
    val width: Int,
    val height: Int,
    val data: ByteArray,
) {
    val chromaWidth: Int get() = (width + 1) / 2
    val chromaHeight: Int get() = (height + 1) / 2
    val byteCount: Int get() = width * height + 2 * chromaWidth * chromaHeight
}

fun interface CameraFrameConsumer {
    /**
     * Called on the CameraX analysis executor. The [ImageProxy] is only valid
     * for the duration of the call and must not be retained.
     */
    fun onFrame(image: ImageProxy, rotationDegrees: Int, timestampNs: Long)
}
