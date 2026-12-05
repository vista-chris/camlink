package studio.camlink.direct

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tiny HTTP/MJPEG server that runs entirely on the phone.
 *
 * The OBS Browser Source loads `/`, which contains one full-screen <img> pointing
 * at `/video`. That multipart endpoint is the same MJPEG approach used by
 * IP Webcam and works in OBS/Chromium without a companion server or plugin.
 *
 * The session token is required in the query string. This keeps the camera feed
 * unguessable on a shared LAN while still allowing the URL to be pasted directly
 * into OBS.
 */
class DirectStreamServer(
    port: Int,
    private val token: String,
    private val frameProvider: () -> ByteArray?,
    private val onViewerCount: (Int) -> Unit,
    private val onFrameWritten: () -> Unit,
    private val webRtcOfferHandler: ((String) -> String?)? = null,
    private val statusProvider: (() -> String)? = null,
) {
    private val requestedPort = port
    private val running = AtomicBoolean(false)
    private val viewers = AtomicInteger(0)
    private val clients = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "CamLink-DirectHTTP").apply { isDaemon = true }
    }
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    @Volatile
    var boundPort: Int = requestedPort
        private set

    fun start() {
        check(!running.get()) { "Server already running" }
        val socket = ServerSocket(requestedPort)
        boundPort = socket.localPort
        serverSocket = socket
        running.set(true)
        acceptThread = Thread({
            while (running.get()) {
                try {
                    val client = socket.accept()
                    clients.add(client)
                    executor.execute { handle(client) }
                } catch (error: Throwable) {
                    if (running.get()) Log.w(TAG, "Direct HTTP accept failed", error)
                }
            }
        }, "CamLink-DirectAccept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "Direct camera server on port $boundPort")
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        executor.shutdownNow()
        acceptThread?.interrupt()
        acceptThread = null
    }

    fun viewerCount(): Int = viewers.get()

    fun frameCount(): Long = frameCounter

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 30_000
            val input = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
            val requestLine = input.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2 || (parts[0] != "GET" && parts[0] != "POST")) {
                writeTextResponse(client, 405, "Method Not Allowed", "Only GET and POST are supported.")
                return
            }
            val method = parts[0]
            var contentLength = 0
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val body = if (method == "POST" && contentLength > 0) {
                val chars = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val count = input.read(chars, read, contentLength - read)
                    if (count < 0) break
                    read += count
                }
                String(chars, 0, read)
            } else {
                ""
            }
            val rawPath = parts[1].substringBefore('#')
            val path = rawPath.substringBefore('?')
            val query = rawPath.substringAfter('?', "").split('&').associate {
                val pair = it.split('=', limit = 2)
                (pair.getOrNull(0) ?: "") to URLDecoder.decode(pair.getOrNull(1) ?: "", "UTF-8")
            }
            val shortCode = if (path.startsWith("/c/")) path.removePrefix("/c/") else null
            if ((query["k"] ?: shortCode) != token) {
                writeTextResponse(client, 403, "This link is private", "Open the exact URL shown in CamLink.")
                return
            }
            when {
                method == "POST" && path == "/api/webrtc/offer" -> {
                    val sdp = runCatching {
                        org.json.JSONObject(body).optString("sdp")
                    }.getOrNull()
                    val answer = sdp?.takeIf { it.isNotBlank() }?.let { webRtcOfferHandler?.invoke(it) }
                    if (answer.isNullOrBlank()) {
                        writeTextResponse(client, 503, "WebRTC unavailable", "The camera peer could not answer.", "text/plain; charset=utf-8")
                    } else {
                        val json = org.json.JSONObject()
                            .put("type", "answer")
                            .put("sdp", answer)
                            .toString()
                        writeTextResponse(client, 200, null, json, "application/json")
                    }
                }
                path == "/" || path == "/index.html" || path == "/c/$token" ->
                    writeTextResponse(client, 200, null, receiverPage())
                path == "/health" -> writeTextResponse(
                    client,
                    200,
                    null,
                    """{"app":"camlink","mode":"direct","viewers":${viewers.get()},"frames":$frameCounter,"camera":${statusProvider?.invoke() ?: "null"}}""",
                    "application/json",
                )
                path == "/snapshot.jpg" -> {
                    val frame = frameProvider()
                    if (frame == null) writeTextResponse(client, 503, "No frame", "Camera is starting.")
                    else writeJpeg(client, frame)
                }
                path == "/video" -> {
                    if (frameProvider() == null) {
                        writeTextResponse(client, 503, "WebRTC only", "This direct link uses WebRTC. Open the /c/ page.")
                    } else {
                        streamMjpeg(client)
                    }
                }
                else -> writeTextResponse(client, 404, "Not found", "Use /c/<code> for the OBS page or /video for MJPEG.")
            }
        } catch (error: Throwable) {
            if (running.get()) Log.d(TAG, "Client closed: ${error.message}")
        } finally {
            clients.remove(client)
            runCatching { client.close() }
        }
    }

    private fun streamMjpeg(client: Socket) {
        val output = client.getOutputStream()
        writeHeaders(output, "multipart/x-mixed-replace; boundary=frame")
        var last: ByteArray? = null
        val count = viewers.incrementAndGet()
        onViewerCount(count)
        try {
            while (running.get() && !client.isClosed) {
                val frame = frameProvider()
                if (frame != null && frame !== last) {
                    output.write(
                        "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${frame.size}\r\n\r\n"
                            .toByteArray(StandardCharsets.US_ASCII),
                    )
                    output.write(frame)
                    output.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
                    output.flush()
                    last = frame
                    frameCounter += 1
                    onFrameWritten()
                } else {
                    Thread.sleep(25)
                }
            }
        } finally {
            val remaining = viewers.decrementAndGet()
            onViewerCount(remaining)
        }
    }

    @Volatile
    private var frameCounter: Long = 0

    private fun writeJpeg(client: Socket, frame: ByteArray) {
        val output = client.getOutputStream()
        writeHeaders(output, "image/jpeg")
        output.write(frame)
        output.flush()
    }

    private fun writeHeaders(output: OutputStream, contentType: String) {
        output.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: $contentType\r\n" +
                "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
                "Pragma: no-cache\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n").toByteArray(StandardCharsets.US_ASCII),
        )
        output.flush()
    }

    private fun writeTextResponse(
        client: Socket,
        status: Int,
        title: String?,
        body: String,
        contentType: String = "text/html; charset=utf-8",
    ) {
        val reason = when (status) {
            200 -> "OK"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            503 -> "Service Unavailable"
            else -> "Error"
        }
        val bytes = if (contentType.startsWith("text/html")) {
            if (title == null) body.toByteArray(StandardCharsets.UTF_8)
            else errorPage(title, body).toByteArray(StandardCharsets.UTF_8)
        } else {
            body.toByteArray(StandardCharsets.UTF_8)
        }
        val output = client.getOutputStream()
        output.write(
            ("HTTP/1.1 $status $reason\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n").toByteArray(StandardCharsets.US_ASCII),
        )
        output.write(bytes)
        output.flush()
    }

    private fun errorPage(title: String, body: String): String =
        """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>$title</title><style>body{margin:0;background:#080a0c;color:#eee;font:14px system-ui;display:grid;place-items:center;min-height:100vh}
        main{max-width:440px;padding:28px;border:1px solid #333;border-radius:12px;background:#101418}code{color:#ff7a1a}</style></head>
        <body><main><h1>$title</h1><p>$body</p><p><code>CamLink Direct</code></p></main></body></html>"""

    private fun receiverPage(): String =
        """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>CamLink Direct</title>
<style>
html,body{margin:0;width:100%;height:100%;overflow:hidden;background:#000;color:#fff;font:14px system-ui}
#camera,#fallback{display:block;width:100vw;height:100vh;object-fit:contain;background:#000}
#fallback{display:none}
#status{position:fixed;left:50%;top:50%;transform:translate(-50%,-50%);padding:8px 12px;border-radius:8px;background:#000a;color:#ccc;z-index:2}
#diag{position:fixed;left:8px;bottom:8px;padding:4px 7px;border-radius:4px;background:#000a;color:#888;font:11px monospace;z-index:3}
</style>
</head>
<body>
<video id="camera" autoplay playsinline></video>
<img id="fallback" alt="CamLink camera">
<div id="status">Connecting to CamLink…</div>
<div id="diag">diagnostics</div>
<script>
const token = '$token';
const video = document.getElementById('camera');
const fallback = document.getElementById('fallback');
const status = document.getElementById('status');
const diag = document.getElementById('diag');
let pc = null;
let retry = 0;
let connected = false;

function showFallback() {
  if (connected) return;
  status.style.display = 'block';
  status.textContent = 'MJPEG fallback — WebRTC video not decoded';
  video.style.display = 'none';
  fallback.style.display = 'block';
  if (!fallback.src) fallback.src = '/video?k=' + encodeURIComponent(token) + '&t=' + Date.now();
}

setTimeout(showFallback, 9000);

function markVideoFrames() {
  if (video.videoWidth > 0 && video.videoHeight > 0) {
    connected = true;
    status.style.display = 'none';
    fallback.style.display = 'none';
    video.style.display = 'block';
  }
}

video.addEventListener('loadeddata', markVideoFrames);
video.addEventListener('resize', markVideoFrames);
video.addEventListener('playing', markVideoFrames);

let health = null;
setInterval(async () => {
  const state = pc ? pc.connectionState : 'new';
  try {
    const response = await fetch('/health?k=' + encodeURIComponent(token), { cache: 'no-store' });
    if (response.ok) health = await response.json();
  } catch (_) {}
  const camera = health && health.camera
    ? ' · cam bound=' + health.camera.bound + ' frames=' + health.camera.frames +
      (health.camera.error ? ' · ' + String(health.camera.error).slice(0, 100) : '')
    : '';
  diag.textContent = state + ' · video ' + video.videoWidth + 'x' + video.videoHeight +
    ' · ready ' + video.readyState + (connected ? ' · frames' : ' · no-frames') + camera;
}, 1000);

function waitForIce(peer) {
  if (peer.iceGatheringState === 'complete') return Promise.resolve();
  return new Promise(resolve => {
    const done = () => {
      if (peer.iceGatheringState === 'complete') {
        peer.removeEventListener('icegatheringstatechange', done);
        resolve();
      }
    };
    peer.addEventListener('icegatheringstatechange', done);
    setTimeout(resolve, 2500);
  });
}

async function connect() {
  status.textContent = 'Connecting to CamLink…';
  pc = new RTCPeerConnection({ iceServers: [] });
  const videoTransceiver = pc.addTransceiver('video', { direction: 'recvonly' });
  try {
    const caps = RTCRtpReceiver.getCapabilities('video');
    const vp8 = caps ? caps.codecs.filter(c => c.mimeType === 'video/VP8') : [];
    if (vp8.length) videoTransceiver.setCodecPreferences(vp8);
  } catch (_) {}
  pc.addTransceiver('audio', { direction: 'recvonly' });
  pc.ontrack = event => {
    if (event.streams && event.streams[0]) {
      video.srcObject = event.streams[0];
    } else {
      if (!video.srcObject) video.srcObject = new MediaStream();
      video.srcObject.addTrack(event.track);
    }
    video.play().catch(() => {});
  };
  pc.onconnectionstatechange = () => {
    if (pc.connectionState === 'connected') {
      retry = 0;
      status.style.display = 'block';
      status.textContent = 'Connected — waiting for video frames…';
      setTimeout(() => { if (!connected) showFallback(); }, 5000);
    } else if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') {
      connected = false;
      status.style.display = 'block';
      status.textContent = 'Reconnecting…';
      showFallback();
      scheduleRetry();
    }
  };
  const offer = await pc.createOffer();
  await pc.setLocalDescription(offer);
  await waitForIce(pc);
  const response = await fetch('/api/webrtc/offer?k=' + encodeURIComponent(token), {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ type: 'offer', sdp: pc.localDescription.sdp }),
  });
  if (!response.ok) throw new Error('WebRTC offer rejected (' + response.status + ')');
  const answer = await response.json();
  await pc.setRemoteDescription(answer);
}

function scheduleRetry() {
  retry = Math.min(retry + 1, 5);
  setTimeout(() => connect().catch(showError), 1500 * retry);
}

function showError(error) {
  console.error(error);
  status.style.display = 'block';
  status.textContent = 'Camera unavailable — retrying…';
  showFallback();
  scheduleRetry();
}

connect().catch(showError);
</script>
</body>
</html>"""

    private companion object {
        const val TAG = "CamLinkDirect"
    }
}
