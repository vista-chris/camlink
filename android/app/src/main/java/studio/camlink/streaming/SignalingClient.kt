package studio.camlink.streaming

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import studio.camlink.session.IceServer
import studio.camlink.session.SessionPolicy
import studio.camlink.session.SessionSummary
import studio.camlink.util.AppLog
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

data class ReadyInfo(
    val protocolVersion: Int,
    val clientId: String,
    val session: SessionSummary,
    val policy: SessionPolicy,
    val iceServers: List<IceServer>,
    val viewerCount: Int,
)

interface SignalingListener {
    fun onReady(info: ReadyInfo)
    fun onViewerJoined(viewerId: String, displayName: String, viewerCount: Int)
    fun onViewerLeft(viewerId: String, viewerCount: Int)
    fun onViewerCount(count: Int)
    fun onSignal(from: String, data: JsonObject)
    fun onSessionRevoked(reason: String)
    fun onServerError(code: String, message: String)
    fun onAuthError(code: String, message: String)
    fun onDisconnected(reason: String)
    fun onReconnecting(attempt: Int, delayMillis: Long)
}

/**
 * OkHttp WebSocket broadcaster client. Reconnects with exponential backoff and
 * jitter, sends application-level pings, and reports every server message to
 * [SignalingListener]. Reconnection intentionally does not re-authenticate until
 * the socket opens; auth is always the first frame on a fresh connection.
 */
class SignalingClient(
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val listener: SignalingListener,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var pingJob: Job? = null

    @Volatile
    private var running = false

    @Volatile
    private var attempt = 0

    @Volatile
    private var lastPongAt = 0L

    private lateinit var baseUrl: String
    private lateinit var sessionId: String
    private lateinit var credential: String
    private lateinit var displayName: String

    fun start(baseUrl: String, sessionId: String, credential: String, displayName: String) {
        this.baseUrl = baseUrl
        this.sessionId = sessionId
        this.credential = credential
        this.displayName = displayName
        running = true
        attempt = 0
        lastPongAt = System.currentTimeMillis()
        connect()
    }

    fun stop() {
        running = false
        reconnectJob?.cancel()
        reconnectJob = null
        pingJob?.cancel()
        pingJob = null
        send(buildJsonObject { put("type", "bye") })
        runCatching { socket?.close(1000, "bye") }
        socket = null
    }

    fun sendSignal(target: String, data: JsonObject): Boolean = send(
        buildJsonObject {
            put("type", "signal")
            put("target", target)
            put("data", data)
        },
    )

    fun sendState(state: JsonObject): Boolean = send(
        buildJsonObject {
            put("type", "state")
            put("state", state)
        },
    )

    private fun connect() {
        if (!running) return
        val url = runCatching { webSocketUrl(baseUrl, sessionId) }
            .getOrElse { error ->
                AppLog.e("Invalid signaling URL", error)
                listener.onAuthError("bad_url", "The server URL is invalid.")
                return
            }
        runCatching { socket?.cancel() }
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, SocketListener())
        AppLog.i("Signaling connecting (${baseUrl.trimEnd('/')}/ws)")
    }

    private fun scheduleReconnect() {
        if (!running || reconnectJob?.isActive == true) return
        val exponent = attempt.coerceAtMost(5)
        val baseDelay = (1_000L shl exponent).coerceAtMost(30_000L)
        val delayMillis = baseDelay + Random.nextLong(0L, 750L)
        attempt++
        listener.onReconnecting(attempt, delayMillis)
        reconnectJob = scope.launch {
            delay(delayMillis)
            if (running) connect()
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (running) {
                delay(PING_INTERVAL_MS)
                val now = System.currentTimeMillis()
                send(
                    buildJsonObject {
                        put("type", "ping")
                        put("t", now)
                    },
                )
                if (now - lastPongAt > PONG_TIMEOUT_MS) {
                    AppLog.w("Signaling pong timeout; forcing reconnect")
                    socket?.cancel()
                }
            }
        }
    }

    private fun send(message: JsonObject): Boolean {
        return socket?.send(message.toString()) == true
    }

    private fun handleMessage(text: String) {
        val payload = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (payload == null) {
            listener.onServerError("bad_message", "The server sent malformed JSON.")
            return
        }
        when (payload["type"]?.jsonPrimitive?.content) {
            "ready" -> {
                val info = runCatching { parseReady(payload) }.getOrElse { error ->
                    listener.onServerError("protocol_error", "Could not parse ready: ${error.message}")
                    return
                }
                attempt = 0
                lastPongAt = System.currentTimeMillis()
                listener.onReady(info)
            }

            "viewer-joined" -> {
                val viewerId = payload["viewerId"]?.jsonPrimitive?.content ?: return
                val name = payload["displayName"]?.jsonPrimitive?.content ?: "Viewer"
                val count = payload["viewerCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                listener.onViewerJoined(viewerId, name, count)
            }

            "viewer-left" -> {
                val viewerId = payload["viewerId"]?.jsonPrimitive?.content ?: return
                val count = payload["viewerCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                listener.onViewerLeft(viewerId, count)
            }

            "viewer-count" -> {
                payload["count"]?.jsonPrimitive?.content?.toIntOrNull()?.let(listener::onViewerCount)
            }

            "signal" -> {
                val from = payload["from"]?.jsonPrimitive?.content ?: return
                val data = payload["data"]?.jsonObject ?: return
                listener.onSignal(from, data)
            }

            "session-revoked" -> {
                running = false
                val reason = payload["reason"]?.jsonPrimitive?.content ?: "revoked"
                listener.onSessionRevoked(reason)
                runCatching { socket?.close(1000, reason) }
            }

            "error" -> {
                val code = payload["code"]?.jsonPrimitive?.content ?: "error"
                val message = payload["message"]?.jsonPrimitive?.content ?: "Server error"
                listener.onServerError(code, message)
            }

            "auth-error" -> {
                running = false
                val code = payload["code"]?.jsonPrimitive?.content ?: "auth_error"
                val message = payload["message"]?.jsonPrimitive?.content
                    ?: "Signaling authentication failed."
                listener.onAuthError(code, message)
            }

            "pong" -> lastPongAt = System.currentTimeMillis()

            "broadcaster-ready", "broadcaster-left", "state" -> Unit

            else -> AppLog.d("Unhandled signaling message type")
        }
    }

    private fun parseReady(payload: JsonObject): ReadyInfo {
        val protocolVersion = payload["protocolVersion"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val clientId = payload["clientId"]?.jsonPrimitive?.content ?: ""
        val session = json.decodeFromString(
            SessionSummary.serializer(),
            (payload["session"] ?: error("missing session")).toString(),
        )
        val policy = json.decodeFromString(
            SessionPolicy.serializer(),
            (payload["policy"] ?: error("missing policy")).toString(),
        )
        val iceServers = payload["iceServers"]?.let { element ->
            json.decodeFromString(ListSerializer(IceServer.serializer()), element.toString())
        } ?: emptyList()
        val viewerCount = payload["viewerCount"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        return ReadyInfo(protocolVersion, clientId, session, policy, iceServers, viewerCount)
    }

    private inner class SocketListener : WebSocketListener() {
        private val finished = AtomicBoolean(false)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!running) {
                webSocket.close(1000, "stopped")
                return
            }
            AppLog.i("Signaling socket open")
            lastPongAt = System.currentTimeMillis()
            webSocket.send(
                buildJsonObject {
                    put("type", "auth")
                    put("credential", credential)
                    put("displayName", displayName)
                }.toString(),
            )
            startPingLoop()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleMessage(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            finish("closed $code")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            AppLog.w("Signaling socket failed", t)
            finish(t.message ?: "connection failure")
        }

        private fun finish(reason: String) {
            if (!finished.compareAndSet(false, true)) return
            if (!running) return
            listener.onDisconnected(reason)
            scheduleReconnect()
        }
    }

    private companion object {
        const val PING_INTERVAL_MS = 20_000L
        const val PONG_TIMEOUT_MS = 75_000L

        fun webSocketUrl(baseUrl: String, sessionId: String): String {
            val httpUrl = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
                ?: error("Invalid server URL")
            return httpUrl.newBuilder()
                .encodedPath("/ws")
                .query(null)
                .addQueryParameter("session", sessionId)
                .addQueryParameter("role", "broadcaster")
                .build()
                .toString()
        }
    }
}
