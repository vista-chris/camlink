package studio.camlink.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Accelerometer-backed horizon level. Values are degrees of screen-relative
 * roll: 0 means the device is level. The overlay renders this so an operator
 * can keep handheld shots square.
 */
class LevelMonitor(private val context: Context) {

    private val sensorManager: SensorManager? =
        context.getSystemService(SensorManager::class.java)
    private val accelerometer: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _rollDegrees = MutableStateFlow<Float?>(null)
    val rollDegrees: StateFlow<Float?> = _rollDegrees.asStateFlow()

    private var listening = false
    private var smoothed: Float? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
            val x = event.values[0]
            val y = event.values[1]
            val rotation = displayRotation()
            val (screenX, screenY) = when (rotation) {
                android.view.Surface.ROTATION_90 -> -y to x
                android.view.Surface.ROTATION_180 -> -x to -y
                android.view.Surface.ROTATION_270 -> y to -x
                else -> x to y
            }
            val raw = Math.toDegrees(atan2(screenX.toDouble(), screenY.toDouble())).toFloat()
            val previous = smoothed
            val next = if (previous == null) raw else previous + (raw - previous) * 0.18f
            smoothed = next
            _rollDegrees.value = (next * 10f).roundToInt() / 10f
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun start() {
        if (listening || accelerometer == null) return
        listening = sensorManager?.registerListener(
            listener,
            accelerometer,
            SensorManager.SENSOR_DELAY_UI,
        ) == true
    }

    fun stop() {
        if (!listening) {
            _rollDegrees.value = null
            return
        }
        sensorManager?.unregisterListener(listener)
        listening = false
        smoothed = null
        _rollDegrees.value = null
    }

    fun isAvailable(): Boolean = accelerometer != null

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int {
        return try {
            val windowManager = context.getSystemService(WindowManager::class.java)
            windowManager?.defaultDisplay?.rotation ?: android.view.Surface.ROTATION_0
        } catch (error: Throwable) {
            android.view.Surface.ROTATION_0
        }
    }
}
