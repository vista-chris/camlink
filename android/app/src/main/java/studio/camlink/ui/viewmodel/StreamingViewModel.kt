package studio.camlink.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import studio.camlink.CamLinkApplication
import studio.camlink.data.AppSettings
import studio.camlink.session.SavedSession
import studio.camlink.streaming.StreamEvent
import studio.camlink.streaming.StreamingPhase
import studio.camlink.streaming.StreamingService
import studio.camlink.streaming.StreamingState

class StreamingViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CamLinkApplication).container
    private val controller = container.streamingController

    val state: StateFlow<StreamingState> = controller.state
    val events: StateFlow<List<StreamEvent>> = controller.events
    val savedSession: StateFlow<SavedSession?> = controller.savedSession
    val settings: StateFlow<AppSettings> = container.settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    fun goLive(
        displayName: String,
        visibility: String,
        password: String?,
        maxViewers: Int,
        expiresInMinutes: Int,
    ) {
        StreamingService.startNew(
            context = getApplication(),
            displayName = displayName,
            visibility = visibility,
            password = password,
            maxViewers = maxViewers,
            expiresInMinutes = expiresInMinutes,
        )
    }

    fun stop() {
        StreamingService.stop(getApplication())
    }

    fun resumeSaved() {
        StreamingService.resume(getApplication())
    }

    fun rotateLink() = controller.rotateLink()

    fun togglePause() = controller.togglePaused()

    fun toggleMute() = controller.setMicMuted(!controller.state.value.micMuted)

    fun revokeSaved() = controller.revokeSavedSession()

    fun refresh() {
        controller.refreshSavedSession()
        controller.refreshStatus()
    }

    fun isBroadcasting(): Boolean = controller.state.value.phase !in setOf(
        StreamingPhase.IDLE,
        StreamingPhase.ERROR,
        StreamingPhase.REVOKED,
    )
}
