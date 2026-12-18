package com.streamvault.data.playlist

import com.streamvault.domain.model.StreamLinkKind
import com.streamvault.domain.model.classifyStreamLinkHead
import com.streamvault.domain.repository.StreamLinkProbe
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Fetches at most [MAX_HEAD_BYTES] of a link with a short timeout and hands them to
 * [classifyStreamLinkHead]. The URL may carry credentials, so it is never logged.
 */
@Singleton
class StreamLinkProbeImpl @Inject constructor(
    baseClient: OkHttpClient
) : StreamLinkProbe {

    private val client: OkHttpClient = baseClient.newBuilder()
        .cache(null)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun probe(url: String, userAgent: String, referer: String): StreamLinkKind {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return StreamLinkKind.STREAM
        val httpUrl = trimmed.toHttpUrlOrNull() ?: return StreamLinkKind.UNKNOWN
        return try {
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(httpUrl)
                    .header("Range", "bytes=0-${MAX_HEAD_BYTES - 1}")
                    .apply {
                        if (userAgent.isNotBlank()) header("User-Agent", userAgent.trim())
                        if (referer.isNotBlank()) header("Referer", referer.trim())
                    }
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use StreamLinkKind.UNKNOWN
                    val body = response.body ?: return@use StreamLinkKind.UNKNOWN
                    val head = readHead(body.byteStream())
                    classifyStreamLinkHead(response.header("Content-Type"), String(head, Charsets.ISO_8859_1))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            StreamLinkKind.UNKNOWN
        }
    }

    /** Reads up to [MAX_HEAD_BYTES] whatever the server sends; the caller closes the response. */
    private fun readHead(input: java.io.InputStream): ByteArray {
        val buffer = ByteArray(MAX_HEAD_BYTES)
        var total = 0
        while (total < MAX_HEAD_BYTES) {
            val read = input.read(buffer, total, MAX_HEAD_BYTES - total)
            if (read < 0) break
            total += read
        }
        return buffer.copyOf(total)
    }

    internal companion object {
        const val MAX_HEAD_BYTES = 16 * 1024
        const val CALL_TIMEOUT_SECONDS = 5L
    }
}
