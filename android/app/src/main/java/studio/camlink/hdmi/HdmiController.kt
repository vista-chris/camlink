package studio.camlink.hdmi

import android.content.Context
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import studio.camlink.R
import studio.camlink.camera.CameraEngine
import studio.camlink.direct.MjpegFrameProducer
import studio.camlink.util.AppLog

data class HdmiStatus(
    val enabled: Boolean = false,
    val hardwareSupported: Boolean = false,
    val displays: List<String> = emptyList(),
    val presenting: Boolean = false,
    val note: String? = null,
) {
    val displayConnected: Boolean get() = displays.isNotEmpty()
}

/**
 * Discovers Presentation displays and renders direct camera frames on the first
 * external display. This is the clean HDMI confidence-monitor path and no longer
 * depends on a broadcast/WebRTC session.
 */
class HdmiController(
    private val context: Context,
    private val cameraEngine: CameraEngine,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayManager: DisplayManager? =
        context.getSystemService(DisplayManager::class.java)

    private val _status = MutableStateFlow(HdmiStatus())
    val status: StateFlow<HdmiStatus> = _status.asStateFlow()

    private var enabled = false
    private var presentation: BroadcastPresentation? = null
    private var listenerRegistered = false
    private var frameProducer: MjpegFrameProducer? = null
    private var lastJpeg: ByteArray? = null
    private var pumpScheduled = false

    private val framePump = object : Runnable {
        override fun run() {
            pumpScheduled = false
            if (!enabled) return
            val producer = frameProducer ?: return
            val jpeg = producer.latestJpeg
            if (jpeg != null && jpeg !== lastJpeg) {
                lastJpeg = jpeg
                val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
                val target = presentation
                if (target != null) {
                    target.updateFrame(bitmap)
                    publishStatus()
                } else {
                    bitmap?.recycle()
                }
            }
            schedulePump()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshPresentation()
        override fun onDisplayRemoved(displayId: Int) {
            if (presentation?.display?.displayId == displayId) dismissPresentation()
            refreshPresentation()
        }
        override fun onDisplayChanged(displayId: Int) = refreshPresentation()
    }

    fun setEnabled(value: Boolean) {
        mainHandler.post {
            if (enabled == value) {
                refreshPresentation()
                return@post
            }
            enabled = value
            if (enabled) {
                registerDisplayListener()
                startFrames()
                refreshPresentation()
            } else {
                unregisterDisplayListener()
                stopFrames()
                dismissPresentation()
                publishStatus()
            }
        }
    }

    fun refresh() {
        mainHandler.post { refreshPresentation() }
    }

    private fun startFrames() {
        if (frameProducer != null) return
        val producer = MjpegFrameProducer()
        frameProducer = producer
        lastJpeg = null
        cameraEngine.addFrameConsumer(producer)
        cameraEngine.setHdmiActive(true)
        schedulePump()
    }

    private fun stopFrames() {
        frameProducer?.let { cameraEngine.removeFrameConsumer(it) }
        frameProducer = null
        lastJpeg = null
        cameraEngine.setHdmiActive(false)
        mainHandler.removeCallbacks(framePump)
        pumpScheduled = false
        presentation?.updateFrame(null)
    }

    private fun schedulePump() {
        if (!enabled || pumpScheduled) return
        pumpScheduled = true
        mainHandler.postDelayed(framePump, 66L)
    }

    private fun registerDisplayListener() {
        if (listenerRegistered) return
        displayManager?.registerDisplayListener(displayListener, mainHandler)
        listenerRegistered = true
    }

    private fun unregisterDisplayListener() {
        if (!listenerRegistered) return
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        listenerRegistered = false
    }

    private fun refreshPresentation() {
        val displays = presentationDisplays()
        if (!enabled) {
            dismissPresentation()
            publishStatus(displays)
            return
        }
        if (displays.isEmpty()) {
            dismissPresentation()
            publishStatus(displays)
            return
        }
        val display = displays.first()
        val current = presentation
        if (current != null && current.display.displayId == display.displayId && current.isShowing) {
            publishStatus(displays)
            return
        }
        dismissPresentation()
        try {
            val next = BroadcastPresentation(context, display)
            next.setOnDismissListener {
                mainHandler.post {
                    if (presentation === next) {
                        presentation = null
                        publishStatus(presentationDisplays())
                    }
                }
            }
            next.show()
            presentation = next
            lastJpeg = null
            AppLog.i("HDMI presentation started on display ${display.displayId}")
        } catch (error: WindowManager.InvalidDisplayException) {
            AppLog.w("HDMI display disappeared before presentation", error)
            presentation = null
        } catch (error: Throwable) {
            AppLog.e("HDMI presentation failed", error)
            presentation = null
        }
        publishStatus(displays)
    }

    private fun dismissPresentation() {
        val current = presentation ?: return
        presentation = null
        runCatching { current.dismiss() }
            .onFailure { AppLog.w("HDMI presentation dismiss failed", it) }
    }

    private fun presentationDisplays(): List<Display> {
        return try {
            displayManager?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.toList().orEmpty()
        } catch (error: Throwable) {
            AppLog.w("Unable to enumerate Presentation displays", error)
            emptyList()
        }
    }

    private fun publishStatus(displays: List<Display> = presentationDisplays()) {
        val labels = displays.map { display ->
            val metrics = display.mode
            "Display ${display.displayId} · ${metrics.physicalWidth}×${metrics.physicalHeight}"
        }
        val hardware = try {
            context.packageManager.hasSystemFeature("android.hardware.hdmi.cec") || displays.isNotEmpty()
        } catch (error: Throwable) {
            displays.isNotEmpty()
        }
        val note = when {
            !enabled -> context.getString(R.string.hdmi_no_display)
            displays.isEmpty() -> context.getString(R.string.hdmi_hardware_note)
            presentation?.hasFrame() != true -> context.getString(R.string.waiting_for_video)
            else -> context.getString(R.string.hdmi_connected)
        }
        _status.value = HdmiStatus(
            enabled = enabled,
            hardwareSupported = hardware,
            displays = labels,
            presenting = presentation?.isShowing == true,
            note = note,
        )
    }
}
