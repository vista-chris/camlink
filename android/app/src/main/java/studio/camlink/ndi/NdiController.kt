package studio.camlink.ndi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import studio.camlink.R
import studio.camlink.camera.CameraEngine
import studio.camlink.camera.CameraFrameConsumer
import studio.camlink.camera.I420Converter
import studio.camlink.util.AppLog
import java.util.concurrent.atomic.AtomicBoolean

data class NdiUiState(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val headline: String = "",
    val detail: String = "",
    val senderName: String? = null,
)

/**
 * Capability-gated NDI output. When the native sender is missing the adapter
 * stays inactive and reports "NDI SDK not installed"; it never creates a fake
 * source or a placeholder network stream.
 */
class NdiController(
    private val context: Context,
    private val cameraEngine: CameraEngine,
) {
    private val _state = MutableStateFlow(NdiUiState())
    val state: StateFlow<NdiUiState> = _state.asStateFlow()

    private var sender: NdiSender? = null
    private var audio: NdiAudioCapture? = null
    private var consumer: CameraFrameConsumer? = null
    private var sourceName: String? = null
    private val warned = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null

    init {
        refresh()
    }

    fun refresh() {
        _state.value = initialState().copy(
            enabled = sender?.isOpen == true,
            senderName = sourceName,
        )
    }

    /**
     * Enables or disables NDI output. Returns false when NDI is unavailable or
     * the native sender could not be created.
     */
    fun setEnabled(enabled: Boolean, requestedSourceName: String, includeAudio: Boolean): Boolean {
        if (!enabled) {
            stop()
            return true
        }
        if (sender?.isOpen == true) return true

        val created = NdiSender.create(
            requestedSourceName.ifBlank { "CamLink Camera" },
        )
        val createdSender = created.getOrElse { error ->
            val message = error.message ?: "NDI sender could not be created."
            _state.value = NdiUiState(
                available = NdiSender.availability is NdiAvailability.Available,
                enabled = false,
                headline = context.getString(R.string.ndi_not_installed),
                detail = message,
            )
            return false
        }

        sender = createdSender
        sourceName = requestedSourceName
        acquireMulticastLock()
        val frameConsumer = CameraFrameConsumer { image, rotationDegrees, _ ->
            val active = sender ?: return@CameraFrameConsumer
            try {
                val frame = I420Converter.toPackedI420(image)
                val fps = cameraEngine.state.value.fps.coerceAtLeast(1)
                active.sendVideo(frame, rotationDegrees, fps)
            } catch (error: Throwable) {
                if (warned.compareAndSet(false, true)) {
                    AppLog.w("NDI frame conversion failed", error)
                }
            }
        }
        consumer = frameConsumer
        cameraEngine.addFrameConsumer(frameConsumer)
        cameraEngine.setNdiActive(true)

        val audioAllowed = includeAudio && ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (audioAllowed) {
            audio = NdiAudioCapture(context, createdSender).also { capture ->
                if (!capture.start()) {
                    audio = null
                    AppLog.w("NDI audio capture unavailable; sending video only")
                }
            }
        }

        _state.value = NdiUiState(
            available = true,
            enabled = true,
            headline = context.getString(R.string.available),
            detail = if (audio != null) {
                "Sending video and 48 kHz stereo PCM audio as an NDI source."
            } else {
                "Sending video only. NDI audio was not started (permission or audio device unavailable)."
            },
            senderName = sourceName,
        )
        AppLog.i("NDI output enabled: $sourceName")
        return true
    }

    fun stop() {
        consumer?.let { cameraEngine.removeFrameConsumer(it) }
        consumer = null
        cameraEngine.setNdiActive(false)
        runCatching { audio?.stop() }
        audio = null
        runCatching { sender?.close() }
        sender = null
        sourceName = null
        releaseMulticastLock()
        refresh()
        AppLog.i("NDI output stopped")
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        runCatching {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return
            multicastLock = wifi.createMulticastLock("CamLinkNDI").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure { AppLog.w("NDI multicast lock unavailable", it) }
    }

    private fun releaseMulticastLock() {
        runCatching {
            multicastLock?.takeIf { it.isHeld }?.release()
        }.onFailure { AppLog.w("NDI multicast lock release failed", it) }
        multicastLock = null
    }

    private fun initialState(): NdiUiState {
        return when (val availability = NdiSender.availability) {
            is NdiAvailability.Available -> NdiUiState(
                available = true,
                enabled = sender?.isOpen == true,
                headline = context.getString(R.string.available),
                detail = availability.message,
                senderName = sourceName,
            )

            is NdiAvailability.Unavailable -> NdiUiState(
                available = false,
                enabled = false,
                headline = context.getString(R.string.ndi_not_installed),
                detail = availability.reason,
                senderName = null,
            )
        }
    }
}
