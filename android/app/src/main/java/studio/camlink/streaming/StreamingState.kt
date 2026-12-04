package studio.camlink.streaming

import studio.camlink.session.SessionPolicy
import studio.camlink.session.SessionSummary

enum class StreamingPhase {
    IDLE,
    STARTING,
    CONNECTING,
    LIVE,
    RECONNECTING,
    STOPPING,
    ERROR,
    REVOKED,
}

enum class EventLevel { INFO, WARN, ERROR }

data class StreamEvent(
    val atMillis: Long,
    val level: EventLevel,
    val message: String,
)

data class Diagnostics(
    val bitrateKbps: Int = 0,
    val fps: Float = 0f,
    val rttMs: Int = 0,
    val droppedFrames: Long = 0,
    val audioLevel: Float = 0f,
    val availableOutgoingKbps: Int = 0,
    val qualityLimitation: String? = null,
    val codec: String? = null,
) {
    val audioLevelPercent: Int get() = (audioLevel.coerceIn(0f, 1f) * 100f).toInt()
}

data class ViewerInfo(
    val id: String,
    val displayName: String,
    val connectedAtMillis: Long,
    val bitrateKbps: Int = 0,
    val fps: Float = 0f,
    val rttMs: Int = 0,
    val droppedFrames: Long = 0,
)

data class StreamingState(
    val phase: StreamingPhase = StreamingPhase.IDLE,
    val session: SessionSummary? = null,
    val sessionPolicy: SessionPolicy? = null,
    val serverUrl: String = "",
    val viewerUrl: String? = null,
    val startedAtMillis: Long? = null,
    val viewerCount: Int = 0,
    val maxViewers: Int = 4,
    val signalingConnected: Boolean = false,
    val reconnectAttempt: Int = 0,
    val paused: Boolean = false,
    val micMuted: Boolean = false,
    val audioEnabled: Boolean = false,
    val diagnostics: Diagnostics = Diagnostics(),
    val viewers: List<ViewerInfo> = emptyList(),
    val error: String? = null,
    val resumed: Boolean = false,
) {
    val isLive: Boolean get() = phase == StreamingPhase.LIVE
    val isActive: Boolean
        get() = phase != StreamingPhase.IDLE &&
            phase != StreamingPhase.ERROR &&
            phase != StreamingPhase.REVOKED
}

sealed interface StartRequest {
    data class NewSession(
        val displayName: String,
        val visibility: String,
        val password: String?,
        val maxViewers: Int,
        val expiresInMinutes: Int,
    ) : StartRequest

    data object ResumeSaved : StartRequest
}

data class PeerStats(
    val bytesSent: Long,
    val fps: Float,
    val rttMs: Int,
    val droppedFrames: Long,
    val audioLevel: Float,
    val qualityLimitation: String?,
    val codec: String?,
    val availableOutgoingKbps: Int,
)

