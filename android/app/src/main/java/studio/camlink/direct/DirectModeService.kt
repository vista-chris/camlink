package studio.camlink.direct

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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import studio.camlink.CamLinkApplication
import studio.camlink.MainActivity
import studio.camlink.R
import studio.camlink.util.AppLog

/**
 * Keeps the direct camera link and CameraX analysis alive when the user switches
 * to OBS on the computer or turns the phone screen off.
 */
class DirectModeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: DirectModeController
    private var wakeLock: PowerManager.WakeLock? = null
    private var startedForeground = false

    override fun onCreate() {
        super.onCreate()
        controller = (application as CamLinkApplication).container.directModeController
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!startForegroundSafely()) return START_NOT_STICKY
                acquireWakeLock()
                val error = controller.start()
                if (error != null) {
                    updateNotification(error = error)
                    releaseWakeLock()
                    stopForegroundAndSelf()
                } else {
                    updateNotification()
                    observe()
                }
            }

            ACTION_STOP -> {
                controller.stop()
                releaseWakeLock()
                stopForegroundAndSelf()
            }

            else -> if (!startedForeground) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun observe() {
        scope.launch {
            controller.state.collect { state ->
                if (!state.running) {
                    releaseWakeLock()
                    stopForegroundAndSelf()
                } else {
                    updateNotification()
                }
            }
        }
    }

    private fun startForegroundSafely(): Boolean {
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
            startedForeground = true
            true
        } catch (error: Throwable) {
            AppLog.e("Unable to start direct mode foreground service", error)
            stopSelf()
            false
        }
    }

    private fun updateNotification(error: String? = null) {
        if (!startedForeground) return
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification(error))
        }
    }

    private fun buildNotification(error: String? = null): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DirectModeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val state = controller.state.value
        val text = error ?: state.url?.substringAfter("://") ?: "Starting camera link…"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_live)
            .setContentTitle(if (error == null) "CamLink direct link active" else "CamLink direct link failed")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager?.getNotificationChannel(CHANNEL_ID) != null) return
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "CamLink direct camera", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows the phone-hosted camera link while OBS is connected."
            },
        )
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val manager = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CamLink::DirectMode").apply {
            setReferenceCounted(false)
            acquire(8 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun stopForegroundAndSelf() {
        if (startedForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            startedForeground = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        controller.stop()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "camlink_direct"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_START = "studio.camlink.direct.START"
        private const val ACTION_STOP = "studio.camlink.direct.STOP"

        fun start(context: Context) {
            val intent = Intent(context, DirectModeService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, DirectModeService::class.java).setAction(ACTION_STOP))
        }
    }
}
