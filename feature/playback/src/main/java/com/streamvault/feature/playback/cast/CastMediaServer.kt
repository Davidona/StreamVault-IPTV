package com.streamvault.feature.playback.cast

import android.content.Context
import android.util.Log
import com.streamvault.core.ui.companion.CompanionHttpParser
import com.streamvault.core.ui.companion.CompanionRequestException
import com.streamvault.core.ui.companion.LanAddressResolver
import com.streamvault.player.castbridge.CAST_BRIDGE_PLAYLIST_NAME
import com.streamvault.player.castbridge.CastBridgeSession
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Serves a Cast receiver what the phone prepared for the current cast on the local network:
 * converted subtitles, and the playlist and segments of a converted-audio stream.
 *
 * Only what is published for the current cast is served, each under a random 128-bit path,
 * read-only, with the CORS headers the receiver needs. It listens on the Wi-Fi/Ethernet address
 * only and stops once nothing is published.
 */
@Singleton
class CastMediaServer internal constructor(
    /** Monotonic, and stands still while the phone is in deep sleep, when nothing could be served. */
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val addressProvider: () -> String?
) {
    @Inject
    constructor(@ApplicationContext context: Context) :
        this(addressProvider = { LanAddressResolver.resolve(context) })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val documents = ConcurrentHashMap<String, ByteArray>()
    private val bridges = ConcurrentHashMap<String, CastBridgeSession>()
    private val lastBridgeRequests = ConcurrentHashMap<CastBridgeSession, Long>()
    private val slots = Semaphore(MAX_CONCURRENT_CLIENTS)
    private val random = SecureRandom()
    private var socket: ServerSocket? = null
    private var boundAddress: String? = null
    private var acceptJob: Job? = null

    /**
     * Replaces the served subtitles with [webVttDocuments] and returns their URLs in the same
     * order, or null when there is no local network address to serve from.
     */
    @Synchronized
    fun publish(webVttDocuments: List<String>): List<String>? {
        documents.clear()
        if (webVttDocuments.isEmpty()) {
            stopIfIdle()
            return emptyList()
        }
        val address = addressProvider()?.takeIf { it.isNotBlank() } ?: return null
        val port = ensureListening(address) ?: return null
        return webVttDocuments.map { document ->
            val token = newToken()
            documents[token] = document.toByteArray(Charsets.UTF_8)
            "http://${hostForUrl(address)}:$port$SUBTITLE_PREFIX$token$SUBTITLE_SUFFIX"
        }
    }

    @Synchronized
    fun clearSubtitles() {
        documents.clear()
        stopIfIdle()
    }

    /**
     * Serves [session] and returns the URL of its playlist, or null when there is no local
     * network address. [fixedToken], [fixedPort] and [listenOnAllInterfaces] (so adb can forward
     * to it) are for the debug harness only.
     */
    @Synchronized
    fun publishBridge(
        session: CastBridgeSession,
        fixedToken: String? = null,
        fixedPort: Int = 0,
        listenOnAllInterfaces: Boolean = false
    ): String? {
        val address = addressProvider()?.takeIf { it.isNotBlank() } ?: return null
        val port = ensureListening(if (listenOnAllInterfaces) ALL_INTERFACES else address, fixedPort) ?: return null
        val token = fixedToken ?: newToken()
        bridges[token] = session
        return "http://${hostForUrl(address)}:$port$BRIDGE_PREFIX$token/$CAST_BRIDGE_PLAYLIST_NAME"
    }

    @Synchronized
    fun unpublishBridge(session: CastBridgeSession) {
        bridges.entries.removeAll { it.value === session }
        lastBridgeRequests.remove(session)
        stopIfIdle()
    }

    /** When the receiver last asked for a file of [session], on [clockMs]; null before its first request. */
    fun lastBridgeRequestMs(session: CastBridgeSession): Long? = lastBridgeRequests[session]

    /** False once the phone no longer has the address in [url], so the receiver cannot reach it. */
    fun isCurrentAddress(url: String): Boolean {
        val address = addressProvider()?.takeIf { it.isNotBlank() } ?: return false
        return url.startsWith("http://${hostForUrl(address)}:")
    }

    @Synchronized
    fun stop() {
        documents.clear()
        bridges.clear()
        lastBridgeRequests.clear()
        closeSocket()
    }

    private fun stopIfIdle() {
        if (documents.isEmpty() && bridges.isEmpty()) closeSocket()
    }

    private fun closeSocket() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { socket?.close() }
        socket = null
        boundAddress = null
    }

    private fun ensureListening(address: String, fixedPort: Int = 0): Int? {
        val current = socket
        if (current != null && !current.isClosed && boundAddress == address &&
            (fixedPort == 0 || current.localPort == fixedPort)
        ) {
            return current.localPort
        }
        closeSocket()
        val opened = try {
            ServerSocket(fixedPort, BACKLOG, InetAddress.getByName(address))
        } catch (e: IOException) {
            Log.w(TAG, "Cast media server could not listen: ${e.javaClass.simpleName}")
            return null
        }
        socket = opened
        boundAddress = address
        acceptJob = scope.launch { acceptLoop(opened) }
        return opened.localPort
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                // A client that resets before it is accepted makes accept() throw; keep serving.
                if (server.isClosed) break
                Thread.sleep(ACCEPT_RETRY_DELAY_MS)
                continue
            }
            if (!slots.tryAcquire()) {
                runCatching { client.close() }
                continue
            }
            scope.launch {
                try {
                    handle(client)
                } finally {
                    runCatching { client.close() }
                    slots.release()
                }
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = SOCKET_TIMEOUT_MS
        val response = try {
            val request = CompanionHttpParser.read(client.getInputStream(), maxBodyBytes = 0)
            respondTo(request.method, request.pathAndQuery)
        } catch (e: CompanionRequestException) {
            CastMediaResponse(e.statusCode)
        } catch (_: IOException) {
            return
        }
        runCatching {
            client.getOutputStream().apply {
                write(response.encodeHeader())
                response.body?.let(::write)
                flush()
            }
        }
    }

    /** Answers one request. Bridge segments may block briefly while they are being made. */
    internal fun respondTo(method: String, pathAndQuery: String): CastMediaResponse {
        if (method == "OPTIONS") return CastMediaResponse(204)
        if (method != "GET" && method != "HEAD") return CastMediaResponse(405)
        val includeBody = method == "GET"
        val path = pathAndQuery.substringBefore('?')
        if (path.startsWith(SUBTITLE_PREFIX) && path.endsWith(SUBTITLE_SUFFIX)) {
            val token = path.removePrefix(SUBTITLE_PREFIX).removeSuffix(SUBTITLE_SUFFIX)
            val body = documents[token] ?: return CastMediaResponse(404)
            return CastMediaResponse(200, SUBTITLE_CONTENT_TYPE, body, includeBody)
        }
        if (path.startsWith(BRIDGE_PREFIX)) {
            val rest = path.removePrefix(BRIDGE_PREFIX)
            val token = rest.substringBefore('/')
            val name = rest.substringAfter('/', missingDelimiterValue = "")
            if (name.isEmpty() || '/' in name) return CastMediaResponse(404)
            val session = bridges[token] ?: return CastMediaResponse(404)
            lastBridgeRequests[session] = clockMs()
            val resource = session.read(name) ?: return CastMediaResponse(404)
            return CastMediaResponse(200, resource.contentType, resource.body, includeBody)
        }
        return CastMediaResponse(404)
    }

    private fun newToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hostForUrl(address: String): String = if (':' in address) "[$address]" else address

    private companion object {
        const val TAG = "CastMediaServer"
        const val SUBTITLE_PREFIX = "/cast-subtitles/"
        const val SUBTITLE_SUFFIX = ".vtt"
        const val SUBTITLE_CONTENT_TYPE = "text/vtt; charset=utf-8"
        const val BRIDGE_PREFIX = "/cast-media/"
        const val ALL_INTERFACES = "0.0.0.0"
        const val BACKLOG = 16
        /** The receiver fetches the playlist and segments in parallel; segments may wait to be made. */
        const val MAX_CONCURRENT_CLIENTS = 8
        const val SOCKET_TIMEOUT_MS = 15_000
        const val ACCEPT_RETRY_DELAY_MS = 50L
    }
}

internal class CastMediaResponse(
    val status: Int,
    private val contentType: String? = null,
    private val content: ByteArray = ByteArray(0),
    private val includeBody: Boolean = true
) {
    val body: ByteArray? get() = content.takeIf { status == 200 && includeBody }

    fun encodeHeader(): ByteArray {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Error"
        }
        return buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            if (status == 200 && contentType != null) append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(if (status == 200) content.size else 0).append("\r\n")
            // The receiver is a web page, so it needs CORS for every file.
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
    }
}
