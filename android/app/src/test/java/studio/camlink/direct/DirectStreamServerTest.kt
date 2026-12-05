package studio.camlink.direct

import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Socket
import java.nio.charset.StandardCharsets

class DirectStreamServerTest {
    private lateinit var server: DirectStreamServer

    @Before
    fun setUp() {
        server = DirectStreamServer(
            port = 0,
            token = "test-token",
            frameProvider = { null },
            onViewerCount = {},
            onFrameWritten = {},
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun `serves full-screen camera page with token`() {
        val response = request("/?k=test-token")
        assertTrue(response.contains("HTTP/1.1 200 OK"))
        assertTrue(response.contains("<video id=\"camera\""))
        assertTrue(response.contains("/api/webrtc/offer"))
    }

    @Test
    fun `serves short stable path`() {
        val response = request("/c/test-token")
        assertTrue(response.contains("HTTP/1.1 200 OK"))
        assertTrue(response.contains("<video id=\"camera\""))
    }

    @Test
    fun `rejects missing token`() {
        val response = request("/")
        assertTrue(response.contains("HTTP/1.1 403 Forbidden"))
    }

    @Test
    fun `video endpoint reports unavailable without a frame`() {
        val response = request("/video?k=test-token")
        assertTrue(response.contains("HTTP/1.1 503 Service Unavailable"))
    }

    @Test
    fun `health endpoint reports direct mode`() {
        val response = request("/health?k=test-token")
        assertTrue(response.contains("\"mode\":\"direct\""))
    }

    private fun request(path: String): String {
        return Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.soTimeout = 3_000
            socket.getOutputStream().write(
                "GET $path HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray(),
            )
            socket.getOutputStream().flush()
            socket.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
        }
    }
}
