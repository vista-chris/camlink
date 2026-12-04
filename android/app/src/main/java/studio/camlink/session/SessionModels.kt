package studio.camlink.session

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/**
 * ICE servers use either a single URL string or an array on the wire. The
 * regular kotlinx serializer would only accept one of the two forms.
 */
object StringOrListSerializer : KSerializer<List<String>> {
    private val delegate = ListSerializer(String.serializer())

    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): List<String> {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val element = jsonDecoder.decodeJsonElement()
        return when {
            element is JsonPrimitive && element.isString -> listOf(element.content)
            element is JsonArray -> element.map { it.jsonPrimitive.content }
            else -> throw SerializationException("Expected a string or string array for ICE server urls")
        }
    }

    override fun serialize(encoder: Encoder, value: List<String>) {
        val jsonEncoder = encoder as? JsonEncoder ?: run {
            delegate.serialize(encoder, value)
            return
        }
        if (value.size == 1) {
            jsonEncoder.encodeJsonElement(JsonPrimitive(value.first()))
        } else {
            jsonEncoder.encodeJsonElement(JsonArray(value.map { JsonPrimitive(it) }))
        }
    }
}

@Serializable
data class IceServer(
    @Serializable(with = StringOrListSerializer::class)
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
)

@Serializable
data class SessionSummary(
    val id: String,
    val displayName: String,
    val visibility: String,
    val hasPassword: Boolean = false,
    val maxViewers: Int = 4,
    val createdAt: String = "",
    val expiresAt: String = "",
)

@Serializable
data class SessionPolicy(
    val maxViewers: Int = 4,
    val expiresAt: String = "",
    val allowAudio: Boolean = true,
    val requirePassword: Boolean = false,
)

@Serializable
data class CreateSessionRequest(
    val displayName: String,
    val visibility: String,
    val password: String? = null,
    val maxViewers: Int,
    val expiresInMinutes: Int,
)

@Serializable
data class CreateSessionResponse(
    val session: SessionSummary,
    val broadcasterKey: String,
    val viewerToken: String,
    val viewerUrl: String,
    val iceServers: List<IceServer> = emptyList(),
    val policy: SessionPolicy = SessionPolicy(),
)

@Serializable
data class RotateSessionResponse(
    val session: SessionSummary,
    val viewerToken: String,
    val viewerUrl: String,
)

@Serializable
data class RevokeSessionResponse(
    val revoked: Boolean,
)

@Serializable
data class SessionStatusResponse(
    val session: SessionSummary,
    val sessionState: String,
    val broadcasterConnected: Boolean,
    val viewers: Int,
    val viewerLimit: Int,
    val uptimeSeconds: Long,
)

@Serializable
data class HealthResponse(
    val status: String,
    val version: String = "",
    val protocolVersion: Int = 1,
    val uptimeSeconds: Long = 0,
    val activeSessions: Int = 0,
    val turnConfigured: Boolean = false,
)

@Serializable
data class ApiErrorBody(
    val code: String = "error",
    val message: String = "Request failed",
)

@Serializable
data class ApiErrorEnvelope(
    val error: ApiErrorBody,
)

/**
 * Everything needed to reconnect to a session after process death. The
 * broadcaster key inside is a secret; SessionStore encrypts it with an
 * AndroidKeyStore-backed AES/GCM key.
 */
@Serializable
data class SavedSession(
    val baseUrl: String,
    val session: SessionSummary,
    val broadcasterKey: String,
    val viewerToken: String,
    val viewerUrl: String,
    val iceServers: List<IceServer> = emptyList(),
    val policy: SessionPolicy = SessionPolicy(),
) {
    fun isExpired(now: Instant = Instant.now()): Boolean {
        val expiresAt = runCatching { Instant.parse(session.expiresAt) }.getOrNull() ?: return true
        return !expiresAt.isAfter(now)
    }
}

fun CreateSessionResponse.asSavedSession(baseUrl: String): SavedSession = SavedSession(
    baseUrl = baseUrl.trimEnd('/'),
    session = session,
    broadcasterKey = broadcasterKey,
    viewerToken = viewerToken,
    viewerUrl = viewerUrl,
    iceServers = iceServers,
    policy = policy,
)

fun RotateSessionResponse.applyTo(saved: SavedSession): SavedSession = saved.copy(
    session = session,
    viewerToken = viewerToken,
    viewerUrl = viewerUrl,
)

/** Wire-format constants shared with the Node server. */
object WireProtocol {
    const val VERSION = 1
    const val WS_PATH = "/ws"
    const val API_PREFIX = "/api"
}


