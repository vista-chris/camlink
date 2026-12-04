package studio.camlink.streaming

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import studio.camlink.MainActivity
import studio.camlink.CamLinkApplication
import studio.camlink.R
import studio.camlink.util.AppLog
import studio.camlink.util.AppPermissions

/**
 * Foreground service with camera|microphone service types. It keeps the
 * CameraX analysis pipeline and WebRTC peer connections alive while the user
 * navigates or the activity is not visible. The service does not implement the
 * camera itself; that is owned by the process-wide CameraEngine so the preview
 * can be re-attached when the activity returns.
 */
class StreamingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: StreamingController
    private var wakeLock: PowerManager.WakeLock? = null
    private var observing = false
    private var startedForeground = false

    override fun onCreate() {
        super.onCreate()
        controller = (application as CamLinkApplication).container.streamingController
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!startForegroundSafely()) {
                    return START_NOT_STICKY
                }
                acquireWakeLock()
                val request = requestFrom(intent)
                if (request == null) {
                    AppLog.e("StreamingService started without a valid request")
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                controller.start(request)
                observeController()
            }

            ACTION_STOP -> {
                controller.stop(revoke = true)
                observeController()
            }

            ACTION_TOGGLE_PAUSE -> {
                controller.togglePaused()
            }

            else -> {
                AppLog.w("StreamingService received an unknown action")
                if (!startedForeground) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (controller.state.value.isActive) {
            // The system or the user removed the service without an explicit
            // stop. Tear the media pipeline down without making a network call.
            controller.stop(revoke = false)
        }
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    private fun observeController() {
        if (observing) return
        observing = true
        scope.launch {
            controller.state
                .map { NotificationSnapshot(it.phase, it.viewerCount, it.paused) }
                .distinctUntilChanged()
                .collect { snapshot ->
                    if (!startedForeground) return@collect
                    val state = controller.state.value
                    updateNotification(state)
                    if (snapshot.phase == StreamingPhase.IDLE ||
                        snapshot.phase == StreamingPhase.ERROR ||
                        snapshot.phase == StreamingPhase.REVOKED
                    ) {
                        releaseWakeLock()
                        stopForegroundAndSelf()
                    }
                }
        }
    }

    private fun startForegroundSafely(): Boolean {
        createNotificationChannel()
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var value = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                AppPermissions.isGranted(this, AppPermissions.microphone)
            ) {
                value = value or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            value
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(StreamingState(phase = StreamingPhase.STARTING)),
                types,
            )
            startedForeground = true
            true
        } catch (error: Throwable) {
            AppLog.e("Unable to enter the foreground with camera/microphone types", error)
            stopSelf()
            false
        }
    }

    private fun updateNotification(state: StreamingState) {
        if (!startedForeground) return
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification(state))
        }.onFailure { AppLog.w("Notification update failed", it) }
    }

    private fun buildNotification(state: StreamingState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, StreamingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, StreamingService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val content = when (state.phase) {
            StreamingPhase.STARTING, StreamingPhase.CONNECTING ->
                getString(R.string.notification_starting)
            StreamingPhase.LIVE ->
                if (state.paused) {
                    getString(R.string.notification_paused, displaySessionName(state))
                } else {
                    getString(
                        R.string.notification_live,
                        displaySessionName(state),
                        state.viewerCount,
                    )
                }
            StreamingPhase.RECONNECTING -> getString(R.string.notification_reconnecting)
            StreamingPhase.STOPPING -> getString(R.string.notification_starting)
            StreamingPhase.ERROR, StreamingPhase.REVOKED -> getString(R.string.notification_error)
            StreamingPhase.IDLE -> getString(R.string.notification_starting)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_live)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                0,
                getString(
                    if (state.paused) R.string.notification_action_resume
                    else R.string.notification_action_pause,
                ),
                pauseIntent,
            )
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)

        if (state.phase == StreamingPhase.LIVE) {
            builder.setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    getString(
                        R.string.notification_live,
                        displaySessionName(state),
                        state.viewerCount,
                    ),
                ),
            )
        }
        return builder.build()
    }

    private fun displaySessionName(state: StreamingState): String =
        state.session?.displayName ?: getString(R.string.app_name)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val power = getSystemService(PowerManager::class.java) ?: return
        wakeLock = power.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "CamLink::Broadcast",
        ).apply {
            setReferenceCounted(false)
            acquire(MAX_WAKE_LOCK_MS)
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun stopForegroundAndSelf() {
        if (startedForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            startedForeground = false
        }
        stopSelf()
    }

    private fun requestFrom(intent: Intent): StartRequest? {
        if (intent.getBooleanExtra(EXTRA_RESUME, false)) return StartRequest.ResumeSaved
        val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: return null
        return StartRequest.NewSession(
            displayName = displayName,
            visibility = intent.getStringExtra(EXTRA_VISIBILITY) ?: "public",
            password = intent.getStringExtra(EXTRA_PASSWORD),
            maxViewers = intent.getIntExtra(EXTRA_MAX_VIEWERS, 4),
            expiresInMinutes = intent.getIntExtra(EXTRA_EXPIRES_MINUTES, 480),
        )
    }

    private data class NotificationSnapshot(
        val phase: StreamingPhase,
        val viewerCount: Int,
        val paused: Boolean,
    )

    companion object {
        const val ACTION_START = "studio.camlink.action.START_BROADCAST"
        const val ACTION_STOP = "studio.camlink.action.STOP_BROADCAST"
        const val ACTION_TOGGLE_PAUSE = "studio.camlink.action.TOGGLE_PAUSE"

        private const val EXTRA_RESUME = "resume"
        private const val EXTRA_DISPLAY_NAME = "display_name"
        private const val EXTRA_VISIBILITY = "visibility"
        private const val EXTRA_PASSWORD = "password"
        private const val EXTRA_MAX_VIEWERS = "max_viewers"
        private const val EXTRA_EXPIRES_MINUTES = "expires_minutes"

        private const val CHANNEL_ID = "camlink_broadcast"
        private const val NOTIFICATION_ID = 4101
        private const val MAX_WAKE_LOCK_MS = 6 * 60 * 60 * 1000L

        fun startNew(
            context: Context,
            displayName: String,
            visibility: String,
            password: String?,
            maxViewers: Int,
            expiresInMinutes: Int,
        ) {
            val intent = Intent(context, StreamingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_DISPLAY_NAME, displayName)
                .putExtra(EXTRA_VISIBILITY, visibility)
                .putExtra(EXTRA_PASSWORD, password)
                .putExtra(EXTRA_MAX_VIEWERS, maxViewers)
                .putExtra(EXTRA_EXPIRES_MINUTES, expiresInMinutes)
            ContextCompat.startForegroundService(context, intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, StreamingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESUME, true)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, StreamingService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
                .onFailure { AppLog.w("Could not deliver stop to StreamingService", it) }
        }

        fun togglePause(context: Context) {
            val intent = Intent(context, StreamingService::class.java).setAction(ACTION_TOGGLE_PAUSE)
            runCatching { context.startService(intent) }
                .onFailure { AppLog.w("Could not deliver pause to StreamingService", it) }
        }
    }
}
