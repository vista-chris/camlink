package studio.camlink.direct

import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import studio.camlink.util.AppLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One local OBS/browser viewer. The browser is the offerer; the phone creates
 * the answer after ICE gathering so the SDP can be returned over plain HTTP.
 */
class DirectWebRtcPeer(
    factory: PeerConnectionFactory,
    private val videoTrack: VideoTrack,
    audioTrack: AudioTrack?,
    private val maxBitrateBps: Int = 10_000_000,
) {
    private val closed = AtomicBoolean(false)
    private val iceComplete = CountDownLatch(1)
    private val peerConnection: PeerConnection

    init {
        val configuration = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = PeerConnection.IceTransportsType.ALL
        }
        peerConnection = factory.createPeerConnection(configuration, createObserver())
            ?: error("Could not create the WebRTC peer connection")

        val videoSender = peerConnection.addTrack(videoTrack, listOf("camlink"))
        runCatching {
            val parameters = videoSender.parameters
            parameters.encodings.forEach { encoding ->
                encoding.maxBitrateBps = maxBitrateBps
                encoding.maxFramerate = 30
            }
            videoSender.parameters = parameters
        }.onFailure { AppLog.w("Could not set WebRTC video bitrate", it) }

        if (audioTrack != null) {
            peerConnection.addTrack(audioTrack, listOf("camlink"))
        }
    }

    /**
     * Blocking answer generation. Called from the direct HTTP executor, never
     * the Android main thread. Returns SDP including host ICE candidates.
     */
    fun answer(offerSdp: String): String? {
        if (closed.get()) return null
        if (!setRemoteDescription(offerSdp)) return null
        if (!createAnswer()) return null
        // Wait for host candidate gathering; fall back to the local SDP if the
        // browser's offer already contains all candidates.
        iceComplete.await(3, TimeUnit.SECONDS)
        return runCatching { peerConnection.localDescription?.description }.getOrNull()
    }

    private fun setRemoteDescription(sdp: String): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val description = SessionDescription(SessionDescription.Type.OFFER, sdp)
        peerConnection.setRemoteDescription(
            sdpObserver(
                onSuccess = {
                    ok.set(true)
                    latch.countDown()
                },
                onFailure = {
                    AppLog.w("WebRTC remote offer rejected: $it")
                    latch.countDown()
                },
            ),
            description,
        )
        latch.await(4, TimeUnit.SECONDS)
        return ok.get()
    }

    private fun createAnswer(): Boolean {
        val answerLatch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        var answer: SessionDescription? = null
        peerConnection.createAnswer(
            object : SdpObserver {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    answer = sdp
                    answerLatch.countDown()
                }

                override fun onSetSuccess() = Unit
                override fun onCreateFailure(error: String?) {
                    AppLog.w("WebRTC answer creation failed: $error")
                    answerLatch.countDown()
                }

                override fun onSetFailure(error: String?) = Unit
            },
            MediaConstraints(),
        )
        answerLatch.await(4, TimeUnit.SECONDS)
        val local = answer ?: return false

        val setLatch = CountDownLatch(1)
        peerConnection.setLocalDescription(
            sdpObserver(
                onSuccess = {
                    ok.set(true)
                    setLatch.countDown()
                },
                onFailure = {
                    AppLog.w("WebRTC local answer rejected: $it")
                    setLatch.countDown()
                },
            ),
            local,
        )
        setLatch.await(4, TimeUnit.SECONDS)
        return ok.get()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { peerConnection.close() }
        runCatching { peerConnection.dispose() }
    }

    private fun sdpObserver(
        onSuccess: () -> Unit = {},
        onFailure: (String) -> Unit = {},
    ): SdpObserver = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = onSuccess()
        override fun onSetSuccess() = onSuccess()
        override fun onCreateFailure(error: String?) = onFailure(error ?: "unknown SDP error")
        override fun onSetFailure(error: String?) = onFailure(error ?: "unknown SDP error")
    }

    private fun createObserver(): PeerConnection.Observer =
        object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            AppLog.i("Direct WebRTC ICE state: $state")
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) iceComplete.countDown()
        }

        override fun onIceCandidate(candidate: IceCandidate?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<MediaStream>?) = Unit
        }
}
