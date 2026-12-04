package studio.camlink.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class ApiException(
    val statusCode: Int,
    val code: String,
    message: String,
) : IOException(message)

/**
 * REST half of the wire contract. Every method throws [ApiException] for a
 * protocol error and [IOException] for a transport error, so callers can keep a
 * single error path.
 */
class SessionApi(
    private val client: OkHttpClient,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    },
) {
    suspend fun create(baseUrl: String, request: CreateSessionRequest): CreateSessionResponse {
        val body = json.encodeToString(CreateSessionRequest.serializer(), request)
            .toRequestBody(JSON_MEDIA_TYPE)
        val httpRequest = Request.Builder()
            .url(url(baseUrl, "/api/sessions"))
            .post(body)
            .header("Accept", "application/json")
            .build()
        return decode(execute(httpRequest), CreateSessionResponse.serializer())
    }

    suspend fun rotate(baseUrl: String, sessionId: String, broadcasterKey: String): RotateSessionResponse {
        val httpRequest = Request.Builder()
            .url(url(baseUrl, "/api/sessions/$sessionId/rotate"))
            .post(EMPTY_BODY)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $broadcasterKey")
            .build()
        return decode(execute(httpRequest), RotateSessionResponse.serializer())
    }

    suspend fun revoke(baseUrl: String, sessionId: String, broadcasterKey: String): RevokeSessionResponse {
        val httpRequest = Request.Builder()
            .url(url(baseUrl, "/api/sessions/$sessionId/revoke"))
            .post(EMPTY_BODY)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $broadcasterKey")
            .build()
        return decode(execute(httpRequest), RevokeSessionResponse.serializer())
    }

    suspend fun status(baseUrl: String, sessionId: String, broadcasterKey: String): SessionStatusResponse {
        val httpRequest = Request.Builder()
            .url(url(baseUrl, "/api/sessions/$sessionId/status"))
            .get()
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $broadcasterKey")
            .build()
        return decode(execute(httpRequest), SessionStatusResponse.serializer())
    }

    suspend fun health(baseUrl: String): HealthResponse {
        val httpRequest = Request.Builder()
            .url(url(baseUrl, "/api/health"))
            .get()
            .header("Accept", "application/json")
            .build()
        return decode(execute(httpRequest), HealthResponse.serializer())
    }

    /** Builds the authenticated WebSocket URL for the broadcaster role. */
    fun webSocketUrl(baseUrl: String, sessionId: String): String {
        val httpUrl = normalized(baseUrl).toHttpUrlOrNull()
            ?: throw IOException("Invalid server URL: $baseUrl")
        return httpUrl.newBuilder()
            .encodedPath("/ws")
            .query(null)
            .addQueryParameter("session", sessionId)
            .addQueryParameter("role", "broadcaster")
            .build()
            .toString()
    }

    private fun normalized(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    private fun url(baseUrl: String, path: String): String {
        val clean = normalized(baseUrl)
        if (clean.toHttpUrlOrNull() == null) throw IOException("Invalid server URL: $baseUrl")
        return clean + path
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            body
        }
    }

    private fun apiError(status: Int, body: String): ApiException {
        val envelope = runCatching {
            json.decodeFromString(ApiErrorEnvelope.serializer(), body)
        }.getOrNull()
        return ApiException(
            statusCode = status,
            code = envelope?.error?.code ?: "http_$status",
            message = envelope?.error?.message ?: "Server returned HTTP $status",
        )
    }

    private fun <T> decode(body: String, deserializer: DeserializationStrategy<T>): T {
        return try {
            json.decodeFromString(deserializer, body)
        } catch (error: Exception) {
            throw IOException("Malformed server response", error)
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val EMPTY_BODY: RequestBody = ByteArray(0).toRequestBody(null)
    }
}
