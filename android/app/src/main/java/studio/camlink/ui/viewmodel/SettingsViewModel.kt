package studio.camlink.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import studio.camlink.CamLinkApplication
import studio.camlink.camera.CameraState
import studio.camlink.camera.Resolutions
import studio.camlink.data.AppSettings
import studio.camlink.hdmi.HdmiStatus
import studio.camlink.ndi.NdiUiState
import studio.camlink.session.HealthResponse

sealed interface HealthUiState {
    data object Idle : HealthUiState
    data object Checking : HealthUiState
    data class Online(val health: HealthResponse) : HealthUiState
    data class Offline(val message: String) : HealthUiState
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CamLinkApplication).container
    private val repository = container.settingsRepository
    private val engine = container.cameraEngine

    val settings: StateFlow<AppSettings> = repository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )
    val hdmi: StateFlow<HdmiStatus> = container.hdmiController.status
    val ndi: StateFlow<NdiUiState> = container.ndiController.state
    val camera: StateFlow<CameraState> = engine.state

    private val _health = MutableStateFlow<HealthUiState>(HealthUiState.Idle)
    val health: StateFlow<HealthUiState> = _health.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val messages = _messages.asSharedFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repository.update(transform) }
    }

    fun setServerUrl(url: String) = update { it.copy(serverUrl = url.trim()) }

    fun setDisplayName(name: String) = update { it.copy(displayName = name.take(60)) }

    fun setVisibility(visibility: String) =
        update { it.copy(defaultVisibility = if (visibility == "private") "private" else "public") }

    fun setMaxViewers(value: Int) = update { it.copy(defaultMaxViewers = value.coerceIn(1, 8)) }

    fun setExpiresMinutes(value: Int) =
        update { it.copy(defaultExpiresMinutes = value.coerceIn(5, 1440)) }

    fun setResolution(id: String) {
        update { it.copy(defaultResolutionId = id) }
        Resolutions.byId(id)?.let { engine.setResolution(it.width, it.height) }
    }

    fun setFps(fps: Int) {
        update { it.copy(defaultFps = fps) }
        engine.setFps(fps)
    }

    fun setVideoBitrate(kbps: Int) =
        update { it.copy(videoBitrateKbps = kbps.coerceIn(500, 50_000)) }

    fun setAudioEnabled(enabled: Boolean) = update { it.copy(audioEnabled = enabled) }

    fun setEchoCancellation(enabled: Boolean) = update { it.copy(echoCancellation = enabled) }

    fun setNoiseSuppression(enabled: Boolean) = update { it.copy(noiseSuppression = enabled) }

    fun setGridEnabled(enabled: Boolean) = update { it.copy(gridEnabled = enabled) }

    fun setSafeAreaEnabled(enabled: Boolean) = update { it.copy(safeAreaEnabled = enabled) }

    fun setLevelEnabled(enabled: Boolean) = update { it.copy(levelEnabled = enabled) }

    fun setPreferFrontCamera(enabled: Boolean) {
        update { it.copy(preferFrontCamera = enabled) }
        engine.selectFacing(enabled)
    }

    fun setHdmiEnabled(enabled: Boolean) {
        container.hdmiController.setEnabled(enabled)
        update { it.copy(hdmiEnabled = enabled) }
    }

    fun setNdiEnabled(enabled: Boolean) {
        val current = settings.value
        if (enabled) {
            if (!container.ndiController.state.value.available) {
                _messages.tryEmit("NDI SDK not installed. Use a build compiled with NDI_SDK_DIR.")
                update { it.copy(ndiEnabled = false) }
                return
            }
            val started = container.ndiController.setEnabled(
                enabled = true,
                requestedSourceName = current.displayName,
                includeAudio = current.audioEnabled,
            )
            update { it.copy(ndiEnabled = started) }
            if (!started) _messages.tryEmit("NDI sender could not be started.")
        } else {
            container.ndiController.stop()
            update { it.copy(ndiEnabled = false) }
        }
    }

    fun checkHealth() {
        if (_health.value is HealthUiState.Checking) return
        val url = settings.value.serverUrl
        if (url.isBlank()) {
            _health.value = HealthUiState.Offline("Server URL is empty")
            return
        }
        viewModelScope.launch {
            _health.value = HealthUiState.Checking
            _health.value = runCatching { container.sessionApi.health(url) }
                .fold(
                    onSuccess = { HealthUiState.Online(it) },
                    onFailure = {
                        HealthUiState.Offline(it.message ?: "Connection failed")
                    },
                )
        }
    }
}
