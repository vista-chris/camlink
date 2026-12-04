package studio.camlink.streaming

import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsCollectorCallback
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import studio.camlink.session.IceServer
import studio.camlink.util.AppLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One RTCPeerConnection per viewer. The broadcaster is the offerer: an offer is
 * created and sent for every viewer-joined event. ICE and SDP flow through the
 * signaling WebSocket; the server only relays.
 */
class ViewerPeer(
    val viewerId: String,
    val displayName: String,
    factory: PeerConnectionFactory,
    private val videoTrack: VideoTrack,
    audioTrack: AudioTrack?,
    iceServers: List<IceServer>,
    private val maxBitrateKbps: Int,
    private val onOfferReady: (SessionDescription) -> Unit,
    private val onLocalCandidate: (IceCandidate) -> Unit,
    private val onFailure: (String) -> Unit,
    private val onIceConnectionChange: (PeerConnection.IceConnectionState) -> Unit,
) {
    private val closed = AtomicBoolean(false)
    private val pendingCandidates = mutableListOf<IceCandidate>()

    @Volatile
    private var offerSent = false

    private lateinit var peerConnection: PeerConnection
    private lateinit var videoSender: RtpSender
    private var audioSender: RtpSender? = null

    fun createOffer() {
        if (closed.get()) return
        peerConnection.createOffer(
            sdpObserver(
                onCreateSuccess = { sdp ->
                    peerConnection.setLocalDescription(
                        sdpObserver(
                            onSetSuccess = {
                                tuneVideoSender()
                                offerSent = true
                                runCatching { onOfferReady(sdp) }
                                    .onFailure { onFailure("Offer could not be sent: ${it.message}") }
                                flushPendingCandidates()
                            },
                            onFailure = { onFailure("setLocalDescription failed: $it") },
                        ),
                        sdp,
                    )
                },
                onFailure = { onFailure("createOffer failed: $it") },
            ),
            MediaConstraints(),
        )
    }

    fun setRemoteAnswer(answer: SessionDescription) {
        if (closed.get()) return
        peerConnection.setRemoteDescription(
            sdpObserver(onFailure = { onFailure("setRemoteDescription failed: $it") }),
            answer,
        )
    }

    fun addRemoteCandidate(candidate: IceCandidate) {
        if (closed.get()) return
        runCatching { peerConnection.addIceCandidate(candidate) }
            .onFailure { AppLog.w("Remote ICE candidate rejected for $viewerId", it) }
    }

    /**
     * Pause uses replace-track semantics: the transceiver stays negotiated but
     * no frames are sent, so viewers do not need to renegotiate.
     */
    fun setVideoPaused(paused: Boolean) {
        if (closed.get()) return
        runCatching { videoSender.setTrack(if (paused) null else videoTrack, false) }
            .onFailure { onFailure("Could not ${if (paused) "pause" else "resume"} video: ${it.message}") }
    }

    fun requestStats(onResult: (PeerStats) -> Unit) {
        if (closed.get()) return
        runCatching {
            peerConnection.getStats(
                RTCStatsCollectorCallback { report ->
                    if (closed.get()) return@RTCStatsCollectorCallback
                    onResult(parseStats(report.statsMap.values))
                },
            )
        }.onFailure {
            AppLog.w("Stats collection failed for $viewerId", it)
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { peerConnection.close() }
        runCatching { peerConnection.dispose() }
        audioSender = null
        AppLog.i("Viewer peer closed: $viewerId")
    }

    private fun parseStats(stats: Collection<org.webrtc.RTCStats>): PeerStats {
        var bytesSent = 0L
        var fps = 0f
        var droppedFrames = 0L
        var audioLevel = 0f
        var limitation: String? = null
        var codecId: String? = null
        var codecMime: String? = null
        var rttSeconds = 0.0
        var availableOutgoingBps = 0.0

        for (stat in stats) {
            val members = stat.members
            when (stat.type) {
                "outbound-rtp" -> {
                    val kind = members["kind"] as? String ?: members["mediaType"] as? String
                    if (kind == "video") {
                        bytesSent += number(members["bytesSent"]).toLong()
                        fps = maxOf(fps, number(members["framesPerSecond"]).toFloat())
                        droppedFrames += number(members["framesDropped"]).toLong()
                        limitation = (members["qualityLimitationReason"] as? String)
                            ?.takeUnless { it == "none" }
                        codecId = members["codecId"] as? String
                    }
                }

                "codec" -> {
                    if (codecId != null && stat.id == codecId) {
                        codecMime = members["mimeType"] as? String
                    }
                }

                "candidate-pair" -> {
                    val nominated = members["nominated"] as? Boolean == true
                    val state = members["state"] as? String
                    if (nominated || state == "succeeded") {
                        rttSeconds = maxOf(rttSeconds, number(members["currentRoundTripTime"]))
                        availableOutgoingBps = maxOf(
                            availableOutgoingBps,
                            number(members["availableOutgoingBitrate"]),
                        )
                    }
                }

                "media-source" -> {
                    if ((members["kind"] as? String) == "audio") {
                        audioLevel = maxOf(audioLevel, number(members["audioLevel"]).toFloat())
                    }
                }
            }
        }

        return PeerStats(
            bytesSent = bytesSent,
            fps = fps,
            rttMs = (rttSeconds * 1000.0).toInt(),
            droppedFrames = droppedFrames,
            audioLevel = audioLevel.coerceIn(0f, 1f),
            qualityLimitation = limitation,
            codec = codecMime,
            availableOutgoingKbps = (availableOutgoingBps / 1000.0).toInt(),
        )
    }

    private fun tuneVideoSender() {
        runCatching {
            val parameters = videoSender.parameters
            parameters.degradationPreference =
                RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            parameters.encodings.forEach { encoding ->
                encoding.maxBitrateBps = maxBitrateKbps * 1000
            }
            videoSender.setParameters(parameters)
        }.onFailure {
            AppLog.w("Could not apply encoder bitrate for $viewerId", it)
        }
    }

    private fun flushPendingCandidates() {
        val candidates = synchronized(pendingCandidates) {
            pendingCandidates.toList().also { pendingCandidates.clear() }
        }
        candidates.forEach(onLocalCandidate)
    }

    private fun sdpObserver(
        onCreateSuccess: ((SessionDescription) -> Unit)? = null,
        onSetSuccess: (() -> Unit)? = null,
        onFailure: (String) -> Unit,
    ): SdpObserver = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {
            if (sdp != null) onCreateSuccess?.invoke(sdp)
        }

        override fun onSetSuccess() {
            onSetSuccess?.invoke()
        }

        override fun onCreateFailure(error: String?) {
            onFailure(error ?: "unknown SDP error")
        }

        override fun onSetFailure(error: String?) {
            onFailure(error ?: "unknown SDP error")
        }
    }

    private val observer: PeerConnection.Observer by lazy {
        object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
            newState?.let(onIceConnectionChange)
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate?) {
            val value = candidate ?: return
            if (offerSent) {
                onLocalCandidate(value)
            } else {
                synchronized(pendingCandidates) { pendingCandidates.add(value) }
            }
        }

        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) = Unit

        override fun onAddStream(stream: MediaStream?) = Unit

        override fun onRemoveStream(stream: MediaStream?) = Unit

        override fun onDataChannel(dataChannel: DataChannel?) = Unit

        override fun onRenegotiationNeeded() = Unit

            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<MediaStream>?) = Unit
        }
    }

    init {
        val configuration = PeerConnection.RTCConfiguration(buildIceServers(iceServers)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = PeerConnection.IceTransportsType.ALL
        }
        peerConnection = factory.createPeerConnection(configuration, observer)
            ?: throw IllegalStateException("Could not create a peer connection")
        videoSender = peerConnection.addTrack(videoTrack, listOf(STREAM_ID))
            ?: throw IllegalStateException("Could not attach the video track")
        audioSender = audioTrack?.let { track ->
            peerConnection.addTrack(track, listOf(STREAM_ID))
        }
        AppLog.i("Viewer peer created: $viewerId (${iceServers.size} ICE server entries)")
    }

    private companion object {
        const val STREAM_ID = "camlink"

        fun buildIceServers(servers: List<IceServer>): List<PeerConnection.IceServer> {
            return servers.mapNotNull { server ->
                val urls = server.urls.filter { it.isNotBlank() }
                if (urls.isEmpty()) return@mapNotNull null
                runCatching {
                    val builder = PeerConnection.IceServer.builder(urls)
                    val username = server.username
                    val credential = server.credential
                    if (!username.isNullOrBlank()) builder.setUsername(username)
                    if (!credential.isNullOrBlank()) builder.setPassword(credential)
                    builder.createIceServer()
                }.getOrNull()
            }
        }

        fun number(value: Any?): Double = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
    }
}
