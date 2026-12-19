package com.streamvault.feature.playback.cast

import android.content.Context
import android.util.Log
import com.streamvault.core.ui.companion.CompanionHttpParser
import com.streamvault.core.ui.companion.CompanionRequestException
import com.streamvault.core.ui.companion.LanAddressResolver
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
 * Serves converted subtitles to a Cast receiver on the local network while a cast runs.
 *
 * Only documents published for the current cast are served, each under a random 128-bit path,
 * read-only, with the CORS header the receiver needs. It listens on the Wi-Fi/Ethernet address
 * only and stops when the cast session ends.
 */
@Singleton
class CastSubtitleServer internal constructor(
    private val addressProvider: () -> String?
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this({ LanAddressResolver.resolve(context) })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val documents = ConcurrentHashMap<String, ByteArray>()
    private val slots = Semaphore(MAX_CONCURRENT_CLIENTS)
    private val random = SecureRandom()
    private var socket: ServerSocket? = null
    private var boundAddress: String? = null
    private var acceptJob: Job? = null

    /**
     * Replaces the served documents with [webVttDocuments] and returns their URLs in the same
     * order, or null when there is no local network address to serve from.
     */
    @Synchronized
    fun publish(webVttDocuments: List<String>): List<String>? {
        documents.clear()
        if (webVttDocuments.isEmpty()) return emptyList()
        val address = addressProvider()?.takeIf { it.isNotBlank() } ?: return null
        val port = ensureListening(address) ?: return null
        return webVttDocuments.map { document ->
            val token = newToken()
            documents[token] = document.toByteArray(Charsets.UTF_8)
            "http://$address:$port$PATH_PREFIX$token$PATH_SUFFIX"
        }
    }

    @Synchronized
    fun stop() {
        documents.clear()
        acceptJob?.cancel()
        acceptJob = null
        runCatching { socket?.close() }
        socket = null
        boundAddress = null
    }

    private fun ensureListening(address: String): Int? {
        val current = socket
        if (current != null && !current.isClosed && boundAddress == address) return current.localPort
        stop()
        val opened = try {
            ServerSocket(0, BACKLOG, InetAddress.getByName(address))
        } catch (e: IOException) {
            Log.w(TAG, "Cast subtitle server could not listen: ${e.javaClass.simpleName}")
            return null
        }
        socket = opened
        boundAddress = address
        acceptJob = scope.launch { acceptLoop(opened) }
        return opened.localPort
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try { server.accept() } catch (_: IOException) { break }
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
            CastSubtitleResponse(e.statusCode)
        } catch (_: IOException) {
            return
        }
        runCatching { client.getOutputStream().apply { write(response.encode()); flush() } }
    }

    internal fun respondTo(method: String, pathAndQuery: String): CastSubtitleResponse {
        if (method == "OPTIONS") return CastSubtitleResponse(204)
        if (method != "GET" && method != "HEAD") return CastSubtitleResponse(405)
        val path = pathAndQuery.substringBefore('?')
        if (!path.startsWith(PATH_PREFIX) || !path.endsWith(PATH_SUFFIX)) return CastSubtitleResponse(404)
        val token = path.removePrefix(PATH_PREFIX).removeSuffix(PATH_SUFFIX)
        val body = documents[token] ?: return CastSubtitleResponse(404)
        return CastSubtitleResponse(200, body, includeBody = method == "GET")
    }

    private fun newToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "CastSubtitleServer"
        const val PATH_PREFIX = "/cast-subtitles/"
        const val PATH_SUFFIX = ".vtt"
        const val BACKLOG = 8
        const val MAX_CONCURRENT_CLIENTS = 4
        const val SOCKET_TIMEOUT_MS = 5_000
    }
}

internal class CastSubtitleResponse(
    val status: Int,
    private val body: ByteArray = ByteArray(0),
    private val includeBody: Boolean = true
) {
    fun encode(): ByteArray {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "Error"
        }
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            if (status == 200) append("Content-Type: text/vtt; charset=utf-8\r\n")
            append("Content-Length: ").append(if (status == 200) body.size else 0).append("\r\n")
            // The receiver fetches text tracks from a web page, so it needs CORS.
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: *\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
        return if (status == 200 && includeBody) header + body else header
    }
}
