package studio.camlink.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import studio.camlink.CamLinkApplication
import studio.camlink.camera.Resolutions
import studio.camlink.data.CameraPreset
import studio.camlink.data.SettingsRepository
import java.util.UUID

class PresetsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CamLinkApplication).container
    private val repository = container.presetRepository
    private val settingsRepository: SettingsRepository = container.settingsRepository
    private val engine = container.cameraEngine

    val presets: StateFlow<List<CameraPreset>> = repository.presets.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val messages = _messages.asSharedFlow()

    fun apply(preset: CameraPreset) {
        viewModelScope.launch {
            settingsRepository.update {
                it.copy(
                    defaultResolutionId = preset.resolutionId,
                    defaultFps = preset.fps,
                    videoBitrateKbps = preset.videoBitrateKbps,
                    audioEnabled = preset.audioEnabled,
                    defaultMaxViewers = preset.maxViewers.coerceIn(1, 8),
                    defaultVisibility = preset.visibility,
                    defaultExpiresMinutes = preset.expiresInMinutes.coerceIn(5, 1440),
                    preferFrontCamera = preset.preferFrontCamera,
                )
            }
            Resolutions.byId(preset.resolutionId)?.let { resolution ->
                engine.setResolution(resolution.width, resolution.height)
            }
            engine.setFps(preset.fps)
            engine.selectFacing(preset.preferFrontCamera)
            _messages.emit("Preset applied · ${preset.name}")
        }
    }

    fun saveCurrent(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val settings = settingsRepository.snapshot()
            val actual = engine.state.value.resolution
            val resolutionId = Resolutions.all.firstOrNull {
                it.width == actual.width && it.height == actual.height
            }?.id ?: settings.defaultResolutionId
            val preset = CameraPreset(
                id = "custom_${UUID.randomUUID()}",
                name = trimmed.take(60),
                description = "Saved from the current camera setup on this device.",
                builtIn = false,
                resolutionId = resolutionId,
                fps = engine.state.value.fps,
                videoBitrateKbps = settings.videoBitrateKbps,
                audioEnabled = settings.audioEnabled,
                maxViewers = settings.defaultMaxViewers,
                visibility = settings.defaultVisibility,
                expiresInMinutes = settings.defaultExpiresMinutes,
                preferFrontCamera = settings.preferFrontCamera,
            )
            repository.save(preset)
            _messages.emit("Preset saved · ${preset.name}")
        }
    }

    fun delete(preset: CameraPreset) {
        if (preset.builtIn) return
        viewModelScope.launch {
            repository.delete(preset.id)
            _messages.emit("Preset deleted")
        }
    }
}
