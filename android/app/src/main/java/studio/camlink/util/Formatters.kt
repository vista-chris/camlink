package studio.camlink.util

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

object Formatters {
    private val dateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault()).withZone(ZoneId.systemDefault())

    fun duration(millis: Long): String {
        if (millis <= 0L) return "00:00"
        val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(millis)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun bitrate(kbps: Int): String {
        return when {
            kbps <= 0 -> "—"
            kbps >= 1000 -> String.format(Locale.US, "%.1f Mbps", kbps / 1000f)
            else -> "$kbps kbps"
        }
    }

    fun fps(value: Float): String {
        if (value <= 0f) return "—"
        return String.format(Locale.US, "%.0f fps", value)
    }

    fun rtt(millis: Int): String {
        if (millis <= 0) return "—"
        return "$millis ms"
    }

    fun bytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return String.format(Locale.US, if (index == 0) "%.0f %s" else "%.1f %s", value, units[index])
    }

    fun ev(value: Float): String {
        val rounded = (value * 10f).roundToInt() / 10f
        return if (abs(rounded) < 0.05f) "0.0 EV" else String.format(Locale.US, "%+.1f EV", rounded)
    }

    fun percent(value: Int): String = "$value%"

    fun dateTime(epochMillis: Long): String = dateTimeFormatter.format(Instant.ofEpochMilli(epochMillis))

    fun dateTimeIso(iso: String?): String {
        if (iso.isNullOrBlank()) return "—"
        return runCatching {
            dateTimeFormatter.format(Instant.parse(iso))
        }.getOrElse {
            iso
        }
    }

    fun timeOfDay(epochMillis: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMillis))

    fun expiresIn(iso: String?): String {
        if (iso.isNullOrBlank()) return "—"
        return runCatching {
            val remaining = Instant.parse(iso).toEpochMilli() - System.currentTimeMillis()
            if (remaining <= 0) "Expired" else "in ${duration(remaining)}"
        }.getOrElse { "—" }
    }

    fun zoom(value: Float): String {
        val rounded = (value * 10f).roundToInt() / 10f
        return if (abs(rounded - rounded.toInt()) < 0.05f) {
            "${rounded.toInt()}×"
        } else {
            String.format(Locale.US, "%.1f×", rounded)
        }
    }

    fun dimensions(width: Int, height: Int): String = if (width > 0 && height > 0) "${width}×${height}" else "—"

    fun shutter(nanoseconds: Long): String {
        if (nanoseconds <= 0L) return "A"
        val seconds = nanoseconds / 1_000_000_000.0
        return if (seconds >= 1.0) {
            String.format(Locale.US, "%.1fs", seconds)
        } else {
            "1/${(1.0 / seconds).roundToInt()}"
        }
    }

    fun iso(value: Int): String = if (value > 0) value.toString() else "A"
}

object DeviceInfo {
    fun networkLabel(context: Context): String {
        return try {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return "Unknown"
            val network = manager.activeNetwork ?: return "Offline"
            val capabilities = manager.getNetworkCapabilities(network) ?: return "Offline"
            when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                else -> "Unknown"
            }
        } catch (error: Throwable) {
            "Unknown"
        }
    }

    fun batteryPercent(context: Context): Int {
        return try {
            val manager = context.getSystemService(BatteryManager::class.java)
            manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: -1
        } catch (error: Throwable) {
            -1
        }
    }

    /** Maps Android thermal status onto the server's BroadcastState vocabulary. */
    fun thermalLevel(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val power = context.getSystemService(PowerManager::class.java) ?: return null
            when (power.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT -> "nominal"
                PowerManager.THERMAL_STATUS_MODERATE -> "fair"
                PowerManager.THERMAL_STATUS_SEVERE -> "serious"
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "critical"
                else -> "nominal"
            }
        } catch (error: Throwable) {
            null
        }
    }

    fun isSpeakerphone(context: Context): Boolean? {
        return try {
            val audio = context.getSystemService(AudioManager::class.java) ?: return null
            audio.isSpeakerphoneOn
        } catch (error: Throwable) {
            null
        }
    }
}
