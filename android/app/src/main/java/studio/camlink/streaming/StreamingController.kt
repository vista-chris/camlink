package studio.camlink.streaming

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import studio.camlink.camera.CameraEngine
import studio.camlink.data.AppSettings
import studio.camlink.data.SessionStore
import studio.camlink.data.SettingsRepository
import studio.camlink.session.CreateSessionRequest
import studio.camlink.session.IceServer
import studio.camlink.session.SavedSession
import studio.camlink.session.SessionApi
import studio.camlink.session.WireProtocol
import studio.camlink.session.applyTo
import studio.camlink.session.asSavedSession
import studio.camlink.util.AppLog
import studio.camlink.util.DeviceInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * The broadcast state machine. It owns:
 *  - REST session creation/rotation/revocation,
 *  - one RTCPeerConnection per viewer (mesh, capped locally at 8),
 *  - WebSocket signaling and reconnect handling,
 *  - encoder/audio control and diagnostics.
 *
 * The Android foreground service owns process/background lifetime; this class
 * owns the media and signaling lifetime.
 */
class StreamingController(
    private val context: Context,
    private val cameraEngine: CameraEngine,
    private val api: SessionApi,
    private val settingsRepository: SettingsRepository,
    private val sessionStore: SessionStore,
    private val wsClient: OkHttpClient,
    private val onVideoTrackChanged: (VideoTrack?) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(StreamingState())
    val state: StateFlow<StreamingState> = _state.asStateFlow()

    private val _events = MutableStateFlow<List<StreamEvent>>(emptyList())
    val events: StateFlow<List<StreamEvent>> = _events.asStateFlow()

    private val _savedSession = MutableStateFlow(sessionStore.load())
    val savedSession: StateFlow<SavedSession?> = _savedSession.asStateFlow()

    @Volatile
    private var running = false

    @Volatile
    private var core: WebRtcCore? = null

    @Volatile
    private var signaling: SignalingClient? = null

    @Volatile
    private var activeSession: SavedSession? = null

    @Volatile
    private var audioEnabled = false

    @Volatile
    private var iceServers: List<IceServer> = emptyList()

    @Volatile
    private var maxBitrateKbps = 6000

    private var statsJob: Job? = null
    private var stateJob: Job? = null

    private val peers = ConcurrentHashMap<String, ViewerPeer>()
    private val viewerNames = ConcurrentHashMap<String, String>()
    private val viewerConnectedAt = ConcurrentHashMap<String, Long>()
    private val latestStats = ConcurrentHashMap<String, PeerStats>()
    private val viewerBitrates = ConcurrentHashMap<String, Int>()
    private val previousSamples = ConcurrentHashMap<String, ByteSample>()

    @Synchronized
    fun start(request: StartRequest) {
        if (running) {
            addEvent("A broadcast is already running.", EventLevel.WARN)
            return
        }
        running = true
        _state.update {
            StreamingState(phase = StreamingPhase.STARTING, maxViewers = it.maxViewers)
        }
        scope.launch {
            var created: SavedSession? = null
            try {
                val settings = settingsRepository.snapshot()
                val serverUrl = settings.serverUrl.trim().trimEnd('/')
                if (serverUrl.isBlank()) {
                    error("Configure the CamLink server URL in Settings.")
                }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    error("Camera permission is required to broadcast.")
                }
                audioEnabled = settings.audioEnabled && ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                maxBitrateKbps = settings.videoBitrateKbps.coerceIn(500, 50_000)

                val saved = when (request) {
                    is StartRequest.NewSession -> {
                        val response = api.create(
                            serverUrl,
                            CreateSessionRequest(
                                displayName = request.displayName.ifBlank {
                                    settings.displayName.ifBlank { "CamLink Camera" }
                                },
                                visibility = if (request.visibility == "private") "private" else "public",
                                password = request.password?.takeIf {
                                    request.visibility == "private" && it.isNotBlank()
                                },
                                maxViewers = request.maxViewers.coerceIn(1, 8),
                                expiresInMinutes = request.expiresInMinutes.coerceIn(5, 1440),
                            ),
                        )
                        created = response.asSavedSession(serverUrl)
                        created!!
                    }

                    StartRequest.ResumeSaved -> {
                        val stored = sessionStore.load()
                            ?: error("There is no saved session to resume.")
                        if (stored.isExpired()) {
                            sessionStore.clear()
                            _savedSession.value = null
                            error("The saved session has expired.")
                        }
                        stored
                    }
                }

                if (!running) {
                    // A stop raced session creation; revoke the unused session.
                    if (created != null) runCatching {
                        api.revoke(saved.baseUrl, saved.session.id, saved.broadcasterKey)
                    }
                    return@launch
                }

                activeSession = saved
                _savedSession.value = saved
                if (!sessionStore.save(saved)) {
                    addEvent("Session works but could not be stored for resume.", EventLevel.WARN)
                }
                iceServers = saved.iceServers

                val media = WebRtcCore(
                    context = context,
                    echoCancellation = settings.echoCancellation,
                    noiseSuppression = settings.noiseSuppression,
                )
                core?.release()
                core = media
                media.setAudioEnabled(audioEnabled)
                val format = cameraEngine.state.value.resolution
                media.startCapture(
                    format.width.coerceAtLeast(2),
                    format.height.coerceAtLeast(2),
                    cameraEngine.state.value.fps.coerceAtLeast(1),
                )
                cameraEngine.addFrameConsumer(media.capturer)
                cameraEngine.setServiceActive(true)
                onVideoTrackChanged(media.videoTrack)

                _state.update {
                    it.copy(
                        phase = StreamingPhase.CONNECTING,
                        session = saved.session,
                        sessionPolicy = saved.policy,
                        serverUrl = saved.baseUrl,
                        viewerUrl = saved.viewerUrl,
                        maxViewers = saved.session.maxViewers,
                        audioEnabled = audioEnabled,
                        startedAtMillis = System.currentTimeMillis(),
                        error = null,
                    )
                }
                addEvent("Session ready · ${saved.session.id}")
                if (settings.audioEnabled && !audioEnabled) {
                    addEvent("Microphone permission missing; the stream is video only.", EventLevel.WARN)
                }
                if (!media.aecSupported && settings.echoCancellation) {
                    addEvent("Hardware echo cancellation is not available on this device.", EventLevel.WARN)
                }
                startLoops()
                connectSignaling(saved)
            } catch (error: Throwable) {
                AppLog.e("Broadcast start failed", error)
                teardown(StreamingPhase.ERROR, error.message ?: "Unable to start the broadcast.")
            }
        }
    }

    @Synchronized
    fun stop(revoke: Boolean = true) {
        if (!running && _state.value.phase == StreamingPhase.IDLE) return
        running = false
        val session = activeSession
        if (_state.value.phase != StreamingPhase.STOPPING) {
            _state.update { it.copy(phase = StreamingPhase.STOPPING) }
        }
        scope.launch {
            if (revoke && session != null) {
                val result = runCatching {
                    api.revoke(session.baseUrl, session.session.id, session.broadcasterKey)
                }
                result.onSuccess {
                    sessionStore.clear()
                    _savedSession.value = null
                    addEvent("Session revoked on the server.")
                }.onFailure {
                    addEvent("Server revoke failed: ${it.message}", EventLevel.WARN)
                }
            }
            teardown(StreamingPhase.IDLE, null)
            addEvent("Broadcast stopped.")
        }
    }

    fun togglePaused() {
        if (_state.value.phase != StreamingPhase.LIVE) return
        val paused = !_state.value.paused
        peers.values.forEach { it.setVideoPaused(paused) }
        _state.update { it.copy(paused = paused) }
        addEvent(if (paused) "Video paused (replaceTrack null)." else "Video resumed.")
        sendBroadcastState()
    }

    fun setMicMuted(muted: Boolean) {
        _state.update { it.copy(micMuted = muted) }
        core?.setAudioEnabled(audioEnabled && !muted)
        sendBroadcastState()
    }

    fun rotateLink() {
        val saved = activeSession ?: _savedSession.value ?: return
        scope.launch {
            runCatching {
                api.rotate(saved.baseUrl, saved.session.id, saved.broadcasterKey)
            }.onSuccess { response ->
                val updated = response.applyTo(saved)
                activeSession = updated
                _savedSession.value = updated
                sessionStore.save(updated)
                closeAllPeers()
                _state.update {
                    it.copy(
                        session = updated.session,
                        sessionPolicy = updated.policy,
                        viewerUrl = updated.viewerUrl,
                        viewerCount = 0,
                        viewers = emptyList(),
                    )
                }
                addEvent("Viewer link rotated. Connected viewers were disconnected.")
            }.onFailure {
                addEvent("Could not rotate the viewer link: ${it.message}", EventLevel.ERROR)
            }
        }
    }

    fun revokeSavedSession() {
        val saved = _savedSession.value ?: return
        scope.launch {
            runCatching {
                api.revoke(saved.baseUrl, saved.session.id, saved.broadcasterKey)
            }.onSuccess {
                sessionStore.clear()
                _savedSession.value = null
                activeSession = null
                addEvent("Session revoked on the server.")
            }.onFailure {
                addEvent("Could not revoke the session: ${it.message}", EventLevel.ERROR)
            }
        }
    }

    fun refreshSavedSession() {
        _savedSession.value = sessionStore.load()
    }

    fun refreshStatus() {
        val saved = activeSession ?: _savedSession.value ?: return
        scope.launch {
            runCatching { api.status(saved.baseUrl, saved.session.id, saved.broadcasterKey) }
                .onSuccess { status ->
                    _state.update {
                        it.copy(
                            session = status.session,
                            viewerCount = status.viewers,
                            maxViewers = status.viewerLimit,
                        )
                    }
                }
                .onFailure {
                    addEvent("Status request failed: ${it.message}", EventLevel.WARN)
                }
        }
    }

    fun videoTrack(): VideoTrack? = core?.videoTrack

    /* ------------------------------------------------------------------ */
    /* Signaling                                                           */
    /* ------------------------------------------------------------------ */

    private fun connectSignaling(saved: SavedSession) {
        val client = SignalingClient(wsClient, scope, signalingListener)
        signaling = client
        client.start(
            baseUrl = saved.baseUrl,
            sessionId = saved.session.id,
            credential = saved.broadcasterKey,
            displayName = saved.session.displayName,
        )
    }

    private val signalingListener = object : SignalingListener {
        override fun onReady(info: ReadyInfo) {
            if (!running) return
            iceServers = info.iceServers
            val allowAudio = info.policy.allowAudio && audioEnabled
            audioEnabled = allowAudio
            core?.setAudioEnabled(allowAudio)
            closeAllPeers()
            _state.update {
                it.copy(
                    phase = StreamingPhase.LIVE,
                    signalingConnected = true,
                    session = info.session,
                    sessionPolicy = info.policy,
                    viewerUrl = activeSession?.viewerUrl ?: it.viewerUrl,
                    viewerCount = info.viewerCount,
                    maxViewers = info.session.maxViewers,
                    reconnectAttempt = 0,
                    audioEnabled = allowAudio,
                    error = null,
                )
            }
            addEvent("Signaling connected · protocol ${info.protocolVersion}")
            if (info.protocolVersion != WireProtocol.VERSION) {
                addEvent(
                    "Server protocol ${info.protocolVersion} differs from app ${WireProtocol.VERSION}.",
                    EventLevel.WARN,
                )
            }
            sendBroadcastState()
        }

        override fun onViewerJoined(viewerId: String, displayName: String, viewerCount: Int) {
            if (!running) return
            viewerNames[viewerId] = displayName
            viewerConnectedAt.putIfAbsent(viewerId, System.currentTimeMillis())
            _state.update { it.copy(viewerCount = viewerCount) }
            val limit = _state.value.maxViewers.coerceIn(1, MAX_LOCAL_VIEWERS)
            if (peers.size >= limit) {
                addEvent(
                    "Viewer limit reached locally ($limit); no offer created for $displayName.",
                    EventLevel.WARN,
                )
                return
            }
            if (!peers.containsKey(viewerId)) createViewerPeer(viewerId, displayName)
        }

        override fun onViewerLeft(viewerId: String, viewerCount: Int) {
            removePeer(viewerId)
            _state.update { it.copy(viewerCount = viewerCount) }
            addEvent("Viewer left · $viewerCount remaining")
        }

        override fun onViewerCount(count: Int) {
            _state.update { it.copy(viewerCount = count) }
        }

        override fun onSignal(from: String, data: JsonObject) {
            val peer = peers[from] ?: return
            when (data["type"]?.jsonPrimitive?.content) {
                "answer" -> {
                    val sdpObject = data["sdp"]?.jsonObject ?: return
                    val sdpText = sdpObject["sdp"]?.jsonPrimitive?.content ?: return
                    peer.setRemoteAnswer(
                        SessionDescription(SessionDescription.Type.ANSWER, sdpText),
                    )
                }

                "candidate" -> {
                    val candidate = data["candidate"]?.jsonObject ?: return
                    val value = candidate["candidate"]?.jsonPrimitive?.content ?: return
                    val mid = candidate["sdpMid"]?.jsonPrimitive?.content ?: ""
                    val index = candidate["sdpMLineIndex"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                    peer.addRemoteCandidate(IceCandidate(mid, index, value))
                }
            }
        }

        override fun onSessionRevoked(reason: String) {
            if (!running) return
            addEvent("Session ended by server: $reason", EventLevel.ERROR)
            teardown(StreamingPhase.REVOKED, "Session $reason.")
        }

        override fun onServerError(code: String, message: String) {
            addEvent("Server error [$code]: $message", EventLevel.WARN)
        }

        override fun onAuthError(code: String, message: String) {
            if (!running) return
            addEvent("Signaling authentication failed: $message", EventLevel.ERROR)
            teardown(StreamingPhase.ERROR, message)
        }

        override fun onDisconnected(reason: String) {
            if (!running) return
            _state.update {
                it.copy(
                    phase = StreamingPhase.RECONNECTING,
                    signalingConnected = false,
                    viewerCount = 0,
                    viewers = emptyList(),
                )
            }
            closeAllPeers()
            addEvent("Signaling disconnected ($reason); retrying.", EventLevel.WARN)
        }

        override fun onReconnecting(attempt: Int, delayMillis: Long) {
            if (!running) return
            _state.update {
                it.copy(
                    phase = StreamingPhase.RECONNECTING,
                    reconnectAttempt = attempt,
                    signalingConnected = false,
                )
            }
            addEvent("Reconnect attempt $attempt in ${delayMillis / 1000}s", EventLevel.WARN)
        }
    }

    private fun createViewerPeer(viewerId: String, displayName: String) {
        val media = core ?: return
        val peer = try {
            ViewerPeer(
                viewerId = viewerId,
                displayName = displayName,
                factory = media.factory,
                videoTrack = media.videoTrack,
                audioTrack = if (audioEnabled) media.audioTrack else null,
                iceServers = iceServers,
                maxBitrateKbps = maxBitrateKbps,
                onOfferReady = { sdp -> sendOffer(viewerId, sdp) },
                onLocalCandidate = { candidate -> sendCandidate(viewerId, candidate) },
                onFailure = { message ->
                    addEvent("Viewer $displayName: $message", EventLevel.WARN)
                },
                onIceConnectionChange = { state ->
                    when (state) {
                        org.webrtc.PeerConnection.IceConnectionState.FAILED,
                        org.webrtc.PeerConnection.IceConnectionState.CLOSED -> {
                            addEvent("Viewer $displayName connection $state", EventLevel.WARN)
                            scope.launch {
                                delay(1_500)
                                removePeer(viewerId)
                            }
                        }

                        org.webrtc.PeerConnection.IceConnectionState.CONNECTED -> {
                            addEvent("Viewer $displayName connected")
                        }

                        else -> Unit
                    }
                },
            )
        } catch (error: Throwable) {
            AppLog.e("Viewer peer creation failed", error)
            addEvent("Could not create an offer for $displayName: ${error.message}", EventLevel.ERROR)
            return
        }
        peers[viewerId] = peer
        peer.createOffer()
        if (_state.value.paused) peer.setVideoPaused(true)
        rebuildDiagnostics()
    }

    private fun sendOffer(viewerId: String, sdp: SessionDescription) {
        val data = buildJsonObject {
            put("type", "offer")
            put(
                "sdp",
                buildJsonObject {
                    put("type", "offer")
                    put("sdp", sdp.description)
                },
            )
        }
        if (signaling?.sendSignal(viewerId, data) != true) {
            addEvent("Offer could not be delivered to $viewerId.", EventLevel.WARN)
        }
    }

    private fun sendCandidate(viewerId: String, candidate: IceCandidate) {
        val data = buildJsonObject {
            put("type", "candidate")
            put(
                "candidate",
                buildJsonObject {
                    put("candidate", candidate.sdp)
                    put("sdpMid", candidate.sdpMid ?: "")
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                },
            )
        }
        signaling?.sendSignal(viewerId, data)
    }

    private fun removePeer(viewerId: String) {
        peers.remove(viewerId)?.close()
        viewerNames.remove(viewerId)
        viewerConnectedAt.remove(viewerId)
        latestStats.remove(viewerId)
        viewerBitrates.remove(viewerId)
        previousSamples.remove(viewerId)
        rebuildDiagnostics()
    }

    private fun closeAllPeers() {
        peers.values.forEach { runCatching { it.close() } }
        peers.clear()
        viewerNames.clear()
        viewerConnectedAt.clear()
        latestStats.clear()
        viewerBitrates.clear()
        previousSamples.clear()
        _state.update { it.copy(viewers = emptyList(), diagnostics = Diagnostics()) }
    }

    /* ------------------------------------------------------------------ */
    /* Diagnostics                                                         */
    /* ------------------------------------------------------------------ */

    private fun startLoops() {
        statsJob?.cancel()
        stateJob?.cancel()
        statsJob = scope.launch {
            while (isActive && running) {
                peers.entries.forEach { (viewerId, peer) ->
                    peer.requestStats { stats -> handlePeerStats(viewerId, stats) }
                }
                delay(2_000)
            }
        }
        stateJob = scope.launch {
            while (isActive && running) {
                sendBroadcastState()
                delay(3_000)
            }
        }
    }

    private fun handlePeerStats(viewerId: String, stats: PeerStats) {
        if (!peers.containsKey(viewerId)) return
        val now = System.currentTimeMillis()
        val previous = previousSamples[viewerId]
        val kbps = if (previous != null && now > previous.atMillis) {
            val seconds = ((now - previous.atMillis).coerceAtLeast(250)) / 1000.0
            val deltaBytes = (stats.bytesSent - previous.bytes).coerceAtLeast(0)
            ((deltaBytes * 8.0 / seconds) / 1000.0).toInt().coerceAtLeast(0)
        } else {
            0
        }
        previousSamples[viewerId] = ByteSample(stats.bytesSent, now)
        viewerBitrates[viewerId] = kbps
        latestStats[viewerId] = stats
        rebuildDiagnostics()
    }

    private fun rebuildDiagnostics() {
        val viewerList = peers.keys.mapNotNull { id ->
            val name = viewerNames[id] ?: return@mapNotNull null
            val stats = latestStats[id]
            ViewerInfo(
                id = id,
                displayName = name,
                connectedAtMillis = viewerConnectedAt[id] ?: 0L,
                bitrateKbps = viewerBitrates[id] ?: 0,
                fps = stats?.fps ?: 0f,
                rttMs = stats?.rttMs ?: 0,
                droppedFrames = stats?.droppedFrames ?: 0,
            )
        }.sortedBy { it.connectedAtMillis }

        val diagnostics = Diagnostics(
            bitrateKbps = viewerBitrates.values.sum(),
            fps = latestStats.values.mapNotNull { it.fps.takeIf { fps -> fps > 0f } }.maxOrNull() ?: 0f,
            rttMs = latestStats.values.maxOfOrNull { it.rttMs } ?: 0,
            droppedFrames = latestStats.values.sumOf { it.droppedFrames },
            audioLevel = latestStats.values.maxOfOrNull { it.audioLevel } ?: 0f,
            availableOutgoingKbps = latestStats.values.maxOfOrNull { it.availableOutgoingKbps } ?: 0,
            qualityLimitation = latestStats.values.mapNotNull { it.qualityLimitation }.firstOrNull(),
            codec = latestStats.values.mapNotNull { it.codec }.firstOrNull(),
        )
        _state.update { it.copy(viewers = viewerList, diagnostics = diagnostics) }
    }

    private fun sendBroadcastState() {
        val signaling = signaling ?: return
        val cameraState = cameraEngine.state.value
        val current = _state.value
        val diagnostics = current.diagnostics
        val stateObject = buildJsonObject {
            put("resolution", "${cameraState.resolution.width}x${cameraState.resolution.height}")
            put(
                "fps",
                if (cameraState.measuredFps > 0f) cameraState.measuredFps else cameraState.fps.toFloat(),
            )
            put("bitrateKbps", diagnostics.bitrateKbps)
            put("droppedFrames", diagnostics.droppedFrames)
            put("latencyMs", diagnostics.rttMs)
            put("audioEnabled", audioEnabled && !current.micMuted)
            put("paused", current.paused)
            diagnostics.codec?.let { put("codec", it) }
            put("network", DeviceInfo.networkLabel(context))
            val battery = DeviceInfo.batteryPercent(context)
            if (battery >= 0) put("battery", battery)
            DeviceInfo.thermalLevel(context)?.let { put("thermal", it) }
        }
        signaling.sendState(stateObject)
    }

    /* ------------------------------------------------------------------ */
    /* Teardown                                                            */
    /* ------------------------------------------------------------------ */

    private fun teardown(phase: StreamingPhase, error: String?) {
        running = false
        signaling?.stop()
        signaling = null
        statsJob?.cancel()
        statsJob = null
        stateJob?.cancel()
        stateJob = null
        closeAllPeers()
        core?.let { media ->
            cameraEngine.removeFrameConsumer(media.capturer)
            runCatching { media.stopCapture() }
            runCatching { media.release() }
        }
        core = null
        cameraEngine.setServiceActive(false)
        onVideoTrackChanged(null)
        activeSession = null
        iceServers = emptyList()
        _state.update { old ->
            StreamingState(
                phase = phase,
                serverUrl = old.serverUrl,
                maxViewers = old.maxViewers,
                error = error,
            )
        }
    }

    private fun addEvent(message: String, level: EventLevel = EventLevel.INFO) {
        when (level) {
            EventLevel.ERROR -> AppLog.e(message)
            EventLevel.WARN -> AppLog.w(message)
            EventLevel.INFO -> AppLog.i(message)
        }
        _events.update { existing ->
            (listOf(StreamEvent(System.currentTimeMillis(), level, message)) + existing)
                .take(MAX_EVENTS)
        }
    }

    private data class ByteSample(val bytes: Long, val atMillis: Long)

    private companion object {
        const val MAX_LOCAL_VIEWERS = 8
        const val MAX_EVENTS = 40
    }
}
