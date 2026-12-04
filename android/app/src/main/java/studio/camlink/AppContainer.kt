package studio.camlink

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import studio.camlink.camera.CameraEngine
import studio.camlink.direct.DirectModeController
import studio.camlink.data.GalleryRepository
import studio.camlink.data.PhotoStore
import studio.camlink.data.PresetRepository
import studio.camlink.data.SessionStore
import studio.camlink.data.VideoStore
import studio.camlink.data.SettingsRepository
import studio.camlink.hdmi.HdmiController
import studio.camlink.ndi.NdiController
import studio.camlink.session.SessionApi
import studio.camlink.streaming.StreamingController
import java.util.concurrent.TimeUnit

/**
 * Manual dependency container. A DI framework is unnecessary for an app this
 * size, and explicit construction makes the process-wide media ownership clear.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val apiClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val signalingClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val settingsRepository = SettingsRepository(appContext)
    val presetRepository = PresetRepository(appContext)
    val photoStore = PhotoStore(appContext)
    val videoStore = VideoStore(appContext)
    val galleryRepository = GalleryRepository(photoStore)
    val sessionApi = SessionApi(apiClient)
    val sessionStore = SessionStore(appContext)
    val cameraEngine = CameraEngine(appContext, photoStore, videoStore)
    val directModeController: DirectModeController by lazy { DirectModeController(appContext, cameraEngine) }

    val hdmiController: HdmiController by lazy { HdmiController(appContext, cameraEngine) }

    val ndiController: NdiController by lazy { NdiController(appContext, cameraEngine) }

    val streamingController: StreamingController by lazy {
        StreamingController(
            context = appContext,
            cameraEngine = cameraEngine,
            api = sessionApi,
            settingsRepository = settingsRepository,
            sessionStore = sessionStore,
            wsClient = signalingClient,
            onVideoTrackChanged = { _ -> },
        )
    }
}
