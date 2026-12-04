package studio.camlink.ndi

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import studio.camlink.util.AppLog
import kotlin.math.max

/**
 * Optional NDI audio feeder. AudioRecord is opened at 48 kHz stereo PCM16 and
 * pushed as planar NDI audio. Android may restrict a second concurrent capture
 * while WebRTC is recording the microphone; in that case video-only NDI is
 * still valid and the limitation is documented.
 */
class NdiAudioCapture(
    private val context: Context,
    private val sender: NdiSender,
) {
    @Volatile
    private var running = false

    private var thread: Thread? = null
    private var record: AudioRecord? = null

    fun start(): Boolean {
        if (running) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return false
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer * 2, 9_600),
            )
        } catch (error: Throwable) {
            AppLog.w("NDI AudioRecord could not be created", error)
            return false
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }
        record = recorder
        running = true
        try {
            recorder.startRecording()
        } catch (error: Throwable) {
            AppLog.w("NDI AudioRecord could not start", error)
            running = false
            recorder.release()
            record = null
            return false
        }
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ShortArray(4_800)
            while (running) {
                val read = try {
                    recorder.read(buffer, 0, buffer.size)
                } catch (error: Throwable) {
                    -1
                }
                if (read <= 0) {
                    if (!running) break
                    continue
                }
                val samples = if (read == buffer.size) buffer else buffer.copyOf(read)
                sender.sendAudio(samples, SAMPLE_RATE, CHANNELS)
            }
        }, "CamLink-NDI-Audio").apply { start() }
        return true
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        thread?.let { runCatching { it.join(750) } }
        thread = null
        runCatching { record?.release() }
        record = null
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
    }
}
