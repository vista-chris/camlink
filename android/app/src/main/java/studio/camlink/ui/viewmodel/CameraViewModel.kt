package studio.camlink.ui.viewmodel

import android.app.Application
import androidx.camera.core.MeteringPointFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import studio.camlink.CamLinkApplication
import studio.camlink.camera.CameraState
import studio.camlink.camera.ExposureMode
import studio.camlink.camera.FocusMode
import studio.camlink.camera.ResolutionOption
import studio.camlink.camera.WhiteBalanceMode
import studio.camlink.data.AppSettings

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CamLinkApplication).container
    private val engine = container.cameraEngine

    val state: StateFlow<CameraState> = engine.state
    val messages = engine.messages
    val settings: StateFlow<AppSettings> = container.settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    init {
        viewModelScope.launch {
            val initial = container.settingsRepository.settings.first()
            engine.applyDefaults(
                resolutionId = initial.defaultResolutionId,
                fps = initial.defaultFps,
                preferFront = initial.preferFrontCamera,
            )
        }
    }

    fun setLens(cameraId: String) = engine.selectLens(cameraId)

    fun setFacing(front: Boolean) = engine.selectFacing(front)

    fun zoomBy(factor: Float) = engine.zoomBy(factor)

    fun setZoom(ratio: Float) = engine.setZoomRatio(ratio)

    fun setTorch(on: Boolean) = engine.setTorch(on)

    fun toggleTorch() = engine.setTorch(!state.value.torchOn)

    fun setExposureCompensation(index: Int) = engine.setExposureCompensation(index)

    fun setFocusMode(mode: FocusMode) = engine.setFocusMode(mode)

    fun setWhiteBalance(mode: WhiteBalanceMode) = engine.setWhiteBalanceMode(mode)

    fun setExposureMode(mode: ExposureMode) = engine.setExposureMode(mode)

    fun setResolution(option: ResolutionOption) = engine.setResolution(option.width, option.height)

    fun setFps(fps: Int) = engine.setFps(fps)

    fun capturePhoto() = engine.capturePhoto()

    fun setShutterNs(value: Long) = engine.setShutterNs(value)

    fun setShutterAuto() = engine.setShutterAuto()

    fun setIso(value: Int) = engine.setIso(value)

    fun setIsoAuto() = engine.setIsoAuto()

    fun setManualWhiteBalance(kelvin: Int, tint: Int) = engine.setManualWhiteBalance(kelvin, tint)

    fun setWhiteBalanceAuto() = engine.setWhiteBalanceAuto()

    fun startRecording() = engine.startRecording()

    fun stopRecording() = engine.stopRecording()

    fun focusAt(factory: MeteringPointFactory, x: Float, y: Float) = engine.focusAt(factory, x, y)

    fun setGridEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(gridEnabled = enabled) }
        }
    }

    fun setSafeAreaEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(safeAreaEnabled = enabled) }
        }
    }

    fun setLevelEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(levelEnabled = enabled) }
        }
    }


}
