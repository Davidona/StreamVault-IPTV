package com.streamvault.player.playback

import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.BehindLiveWindowException
import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

enum class PlaybackErrorCategory {
    NETWORK,
    HTTP_AUTH,
    HTTP_NOT_FOUND,
    HTTP_SERVER,
    PROVIDER_LIMIT,
    EMPTY_RESPONSE,
    FORMAT_UNSUPPORTED,
    DECODER,
    DRM,
    SOURCE_MALFORMED,
    LIVE_WINDOW,
    CLEAR_TEXT_BLOCKED,
    SSL,
    UNKNOWN
}

object PlayerErrorClassifier {
    fun classify(error: Throwable): PlaybackErrorCategory {
        val chain = generateSequence(error) { it.cause }.toList()
        val playbackException = chain.filterIsInstance<PlaybackException>().firstOrNull()
        val httpError = chain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()

        val httpCode = httpError?.responseCode
            ?: when (playbackException?.errorCode) {
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> parseHttpStatus(playbackException.message)
                else -> null
            }
            // Other message text is trusted only when it explicitly names an HTTP status ("HTTP 403",
            // "Response code: 404"). Renderer errors embed Format strings such as "Format(1/502, ...)" whose
            // TS PIDs would otherwise read as HTTP statuses, so they never use message parsing.
            ?: if (chain.any { it is ExoPlaybackException && it.type == ExoPlaybackException.TYPE_RENDERER }) {
                null
            } else {
                chain.firstNotNullOfOrNull { parseExplicitHttpStatus(it.message) }
            }

        return when {
            chain.any { it is BehindLiveWindowException } ||
                playbackException?.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ->
                PlaybackErrorCategory.LIVE_WINDOW
            httpCode == 401 || httpCode == 403 || httpCode == 456 -> PlaybackErrorCategory.HTTP_AUTH
            httpCode == 404 -> PlaybackErrorCategory.HTTP_NOT_FOUND
            httpCode == 509 -> PlaybackErrorCategory.PROVIDER_LIMIT
            httpCode == 204 -> PlaybackErrorCategory.EMPTY_RESPONSE
            httpCode in setOf(408, 429, 500, 502, 503, 504, 520, 521, 522, 523, 524) -> PlaybackErrorCategory.HTTP_SERVER
            chain.any { it is SSLHandshakeException || it is SSLException } ||
                chain.any { it.message?.contains("certificate", ignoreCase = true) == true } ->
                PlaybackErrorCategory.SSL
            playbackException?.errorCode == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ||
                chain.any { it.message?.contains("cleartext", ignoreCase = true) == true } ->
                PlaybackErrorCategory.CLEAR_TEXT_BLOCKED
            chain.any { it is MediaCodecRenderer.DecoderInitializationException } ||
                chain.any {
                    it.message?.contains("decoder init", ignoreCase = true) == true ||
                        it.message?.contains("codec init", ignoreCase = true) == true
                } ||
                playbackException?.errorCode in decoderErrors ->
                PlaybackErrorCategory.DECODER
            playbackException?.errorCode in drmErrors -> PlaybackErrorCategory.DRM
            playbackException?.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                playbackException?.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                PlaybackErrorCategory.FORMAT_UNSUPPORTED
            // Parser errors come before any wording check, so a parser message that happens to say
            // "unsupported" stays a source problem.
            chain.any { it is ParserException } ||
                playbackException?.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                playbackException?.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
                PlaybackErrorCategory.SOURCE_MALFORMED
            chain.any { it.isMediaFormatUnsupportedWording() } -> PlaybackErrorCategory.FORMAT_UNSUPPORTED
            // A failure while reading an accepted response body is a transport failure: for example an idle VOD
            // connection closed while the buffer was full ("Connection reset", or "unexpected end of stream" when it is
            // closed cleanly). Media3 reports it as HttpDataSourceException(TYPE_READ) without a PlaybackException.
            // SocketException also covers ConnectException.
            chain.any { it is SocketTimeoutException || it is SocketException || it is UnknownHostException || it is EOFException } ||
                chain.any { it.isBodyReadFailure() } ||
                playbackException?.errorCode in networkErrors ->
                PlaybackErrorCategory.NETWORK
            else -> PlaybackErrorCategory.UNKNOWN
        }
    }

    private fun parseHttpStatus(message: String?): Int? {
        return Regex("""\b(204|401|403|404|408|429|456|500|502|503|504|509|520|521|522|523|524)\b""").find(message.orEmpty())
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
    }

    private fun parseExplicitHttpStatus(message: String?): Int? {
        return explicitHttpStatusPattern.find(message.orEmpty())
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
    }

    private val explicitHttpStatusPattern = Regex(
        """(?i)\b(?:HTTP(?:/\d(?:\.\d)?)?|response code:?|status(?: code)?:?)\s*(204|401|403|404|408|429|456|500|502|503|504|509|520|521|522|523|524)\b"""
    )

    private val networkErrors = setOf(
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED
    )
    private val decoderErrors = setOf(
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED
    )
    private val drmErrors = setOf(
        PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR,
        PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED,
        PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION,
        PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
        PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED,
        PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
        PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR,
        PlaybackException.ERROR_CODE_DRM_UNSPECIFIED
    )
}

/** True for Media3's error while reading the body of an HTTP response that had already been accepted. */
internal fun Throwable.isBodyReadFailure(): Boolean =
    this is HttpDataSource.HttpDataSourceException && type == HttpDataSource.HttpDataSourceException.TYPE_READ

// Network-stack wording that says "unsupported" about the transport, not the media: for example
// "Unsupported protocol", "unsupported content encoding", "Unsupported authentication scheme".
private val transportUnsupportedPattern = Regex(
    """(?i)\b(?:protocol|content[- ]encoding|transfer[- ]encoding|encoding|scheme|authentication|auth|method|proxy|http|tls|ssl|cipher)\b"""
)

// Media wording, so a bare "unsupported" in an unrelated message (server error body, URL) never counts.
private val mediaUnsupportedPattern = Regex(
    """(?i)\b(?:container|format|codec|profile|mime|media|stream type|video|audio|track)\b"""
)

/**
 * Message-only fallback for a throwable without a Media3 error code. It accepts "unsupported" only
 * with media wording, and never for transport wording or network/HTTP exceptions.
 */
private fun Throwable.isMediaFormatUnsupportedWording(): Boolean {
    if (this is HttpDataSource.HttpDataSourceException || this is SocketException ||
        this is SocketTimeoutException || this is UnknownHostException || this is SSLException
    ) {
        return false
    }
    val text = message ?: return false
    if (!text.contains("unsupported", ignoreCase = true)) return false
    return !transportUnsupportedPattern.containsMatchIn(text) && mediaUnsupportedPattern.containsMatchIn(text)
}
