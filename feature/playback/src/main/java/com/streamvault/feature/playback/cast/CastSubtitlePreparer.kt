package com.streamvault.feature.playback.cast

import android.content.Context
import android.util.Log
import com.streamvault.feature.playback.api.CastSubtitleTrack
import com.streamvault.player.SubtitleWebVttConverter
import com.streamvault.player.subtitleBytesAsUtf8
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Makes subtitles usable on a Cast receiver: the phone reads or downloads each file (with the
 * headers the receiver cannot send), converts it to WebVTT and serves it on the local network.
 * That covers downloaded and device files, SRT and ASS, and servers without CORS.
 */
@Singleton
class CastSubtitlePreparer internal constructor(
    private val loader: CastSubtitleLoader,
    private val server: CastMediaServer,
    private val converter: (ByteArray, String?, String?) -> String?
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        server: CastMediaServer
    ) : this(
        loader = DefaultCastSubtitleLoader(context, okHttpClient),
        server = server,
        converter = SubtitleWebVttConverter::toWebVtt
    )

    /**
     * Returns the tracks to send, pointing at the phone's copies. When the phone cannot serve
     * them (no local network address), falls back to the links the receiver can fetch itself.
     */
    suspend fun prepare(tracks: List<CastSubtitleTrack>): List<CastSubtitleTrack> = withContext(Dispatchers.IO) {
        // The subtitle the phone shows goes first, so it survives the de-duplication and the cap.
        val candidates = tracks.sortedByDescending { it.selected }
            .distinctBy { it.url.trim() }
            .take(MAX_SUBTITLE_TRACKS)
        if (candidates.isEmpty()) {
            server.publish(emptyList())
            return@withContext emptyList()
        }
        val converted = coroutineScope {
            candidates.map { track ->
                async { convert(track)?.let { document -> track to document } }
            }.awaitAll().filterNotNull()
        }
        val urls = server.publish(converted.map { it.second })
        if (urls == null) {
            Log.w(TAG, "No local network address for cast subtitles; sending direct links only")
            return@withContext directlyFetchable(candidates)
        }
        converted.zip(urls) { (track, _), url ->
            track.copy(url = url, mimeType = CAST_MIME_VTT, headers = emptyMap())
        }
    }

    fun stop() = server.clearSubtitles()

    private suspend fun convert(track: CastSubtitleTrack): String? {
        val data = try {
            loader.load(track) ?: return null
        } catch (e: IOException) {
            Log.w(TAG, "Cast subtitle unavailable: ${e.javaClass.simpleName}")
            return null
        }
        return converter(
            subtitleBytesAsUtf8(data, track.language),
            track.mimeType.takeIf { it.isNotBlank() },
            track.url
        )
    }

    private fun directlyFetchable(tracks: List<CastSubtitleTrack>): List<CastSubtitleTrack> =
        tracks.filter { it.headers.isEmpty() && castSubtitleMimeType(it.url, it.mimeType) != null }

    private companion object {
        const val TAG = "CastSubtitlePreparer"
        const val MAX_SUBTITLE_TRACKS = 12
    }
}

internal fun interface CastSubtitleLoader {
    /** The file's bytes, or null when it is not a source the phone may read. */
    suspend fun load(track: CastSubtitleTrack): ByteArray?
}

internal class DefaultCastSubtitleLoader(
    private val context: Context,
    okHttpClient: OkHttpClient
) : CastSubtitleLoader {
    private val client = okHttpClient.newBuilder()
        .callTimeout(DOWNLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun load(track: CastSubtitleTrack): ByteArray? {
        val url = track.url.trim()
        return when (url.substringBefore("://", missingDelimiterValue = "").lowercase()) {
            "http", "https" -> download(url, track.headers)
            "file" -> readAppFile(url)
            else -> null
        }
    }

    private fun download(url: String, headers: Map<String, String>): ByteArray? {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> runCatching { header(name, value) } }
        }.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (body.contentLength() > MAX_SUBTITLE_BYTES) return null
            return body.byteStream().readAtMost(MAX_SUBTITLE_BYTES)
        }
    }

    /** Only files in this app's own storage, where downloaded and picked subtitles are kept. */
    private fun readAppFile(url: String): ByteArray? {
        val file = runCatching { File(URI(url)) }.getOrNull()?.canonicalFile ?: return null
        val allowedRoots = listOfNotNull(context.cacheDir, context.filesDir).map { it.canonicalFile }
        if (allowedRoots.none { root -> file.startsWith(root) }) return null
        if (!file.isFile || file.length() > MAX_SUBTITLE_BYTES) return null
        return file.inputStream().use { it.readAtMost(MAX_SUBTITLE_BYTES) }
    }

    private companion object {
        const val DOWNLOAD_TIMEOUT_SECONDS = 8L
    }
}

/** Subtitle files are small; anything larger is not a subtitle and is not loaded. */
internal const val MAX_SUBTITLE_BYTES = 4L * 1024 * 1024

private fun InputStream.readAtMost(limit: Long): ByteArray? {
    val bytes = readNBytesCompat(limit + 1)
    return bytes.takeIf { it.size <= limit }
}

private fun InputStream.readNBytesCompat(max: Long): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    while (total < max) {
        val read = read(buffer, 0, minOf(buffer.size.toLong(), max - total).toInt())
        if (read < 0) break
        out.write(buffer, 0, read)
        total += read
    }
    return out.toByteArray()
}
