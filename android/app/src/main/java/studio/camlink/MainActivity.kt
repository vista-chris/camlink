package studio.camlink

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import studio.camlink.ui.CamLinkApp
import studio.camlink.ui.theme.CamLinkTheme
import studio.camlink.util.AppPermissions

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        applyImmersiveMode()
        val container = (application as CamLinkApplication).container

        // HDMI and NDI outputs are app-scoped, so their enablement follows the
        // persisted preference regardless of which screen is visible.
        lifecycleScope.launch {
            var lastNdiEnabled = false
            container.settingsRepository.settings.collect { settings ->
                container.hdmiController.setEnabled(settings.hdmiEnabled)
                if (settings.ndiEnabled != lastNdiEnabled) {
                    lastNdiEnabled = settings.ndiEnabled
                    if (settings.ndiEnabled) {
                        if (container.ndiController.state.value.available &&
                            AppPermissions.isGranted(this@MainActivity, AppPermissions.camera)
                        ) {
                            container.ndiController.setEnabled(
                                enabled = true,
                                requestedSourceName = settings.displayName,
                                includeAudio = settings.audioEnabled,
                            )
                        }
                    } else {
                        container.ndiController.stop()
                    }
                }
            }
        }

        setContent {
            CamLinkTheme {
                CamLinkApp(container)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyImmersiveMode()
        (application as CamLinkApplication).container.cameraEngine.updateRotation()
    }

    private fun applyImmersiveMode() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (landscape) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
