package studio.camlink.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow
import studio.camlink.CamLinkApplication
import studio.camlink.direct.DirectModeService
import studio.camlink.direct.DirectModeState

class ConnectionsViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CamLinkApplication).container

    val direct: StateFlow<DirectModeState> = container.directModeController.state

    fun startDirect() = DirectModeService.start(getApplication())

    fun stopDirect() = DirectModeService.stop(getApplication())
}
