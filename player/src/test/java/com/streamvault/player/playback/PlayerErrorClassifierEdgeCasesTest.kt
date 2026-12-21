package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.source.BehindLiveWindowException
import com.google.common.truth.Truth.assertThat
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Edge cases of [PlayerErrorClassifier]: HTTP statuses are read only from explicit sources, and
 * renderer errors never reinterpret embedded numbers as statuses.
 */
@RunWith(RobolectricTestRunner::class)
class PlayerErrorClassifierEdgeCasesTest {

    private val dataSpec = DataSpec.Builder().setUri("https://example.com/segment.ts").build()

    private fun classify(error: Throwable) = PlayerErrorClassifier.classify(error)

    private fun invalidResponse(code: Int) = HttpDataSource.InvalidResponseCodeException(
        code, null, null, emptyMap(), dataSpec, byteArrayOf()
    )

    private fun playback(message: String, code: Int, cause: Throwable? = null) =
        PlaybackException(message, cause, code)

    private fun rendererError(message: String, code: Int) = ExoPlaybackException.createForRenderer(
        IllegalStateException(message),
        "renderer",
        0,
        Format.Builder().setSampleMimeType("video/avc").build(),
        C.FORMAT_HANDLED,
        false,
        code
    )

    // ---- explicit HTTP statuses ----

    @Test
    fun `cloudflare 520 to 524 are retryable server errors`() {
        for (status in 520..524) {
            assertThat(classify(invalidResponse(status))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
            assertThat(classify(IOException("HTTP $status"))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        }
    }

    @Test
    fun `response code exceptions map by their numeric code`() {
        assertThat(classify(invalidResponse(403))).isEqualTo(PlaybackErrorCategory.HTTP_AUTH)
        assertThat(classify(invalidResponse(429))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(invalidResponse(408))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(invalidResponse(504))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(invalidResponse(509))).isEqualTo(PlaybackErrorCategory.PROVIDER_LIMIT)
    }

    @Test
    fun `unlisted http statuses stay unknown`() {
        assertThat(classify(invalidResponse(410))).isEqualTo(PlaybackErrorCategory.UNKNOWN)
        assertThat(classify(IOException("HTTP 418"))).isEqualTo(PlaybackErrorCategory.UNKNOWN)
    }

    @Test
    fun `a response code exception wrapped by another exception is still found`() {
        assertThat(classify(RuntimeException("load failed", invalidResponse(404))))
            .isEqualTo(PlaybackErrorCategory.HTTP_NOT_FOUND)
    }

    @Test
    fun `the numeric response code wins over a different number in the playback exception message`() {
        val error = playback("Bad status 404", PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, invalidResponse(509))

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.PROVIDER_LIMIT)
    }

    @Test
    fun `bad http status playback exception reads the status from its own message`() {
        assertThat(classify(playback("Bad status 404 for segment", PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)))
            .isEqualTo(PlaybackErrorCategory.HTTP_NOT_FOUND)
        assertThat(classify(playback("Bad status", PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)))
            .isEqualTo(PlaybackErrorCategory.UNKNOWN)
    }

    @Test
    fun `explicit status phrases are recognised in several spellings`() {
        assertThat(classify(IOException("HTTP/1.1 503 Service Unavailable"))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(IOException("HTTP/2 429"))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(IOException("status code: 504"))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(IOException("Status: 408"))).isEqualTo(PlaybackErrorCategory.HTTP_SERVER)
        assertThat(classify(IOException("response code 404"))).isEqualTo(PlaybackErrorCategory.HTTP_NOT_FOUND)
        assertThat(classify(IOException("http 403"))).isEqualTo(PlaybackErrorCategory.HTTP_AUTH)
    }

    @Test
    fun `a bare number in a message is not an http status`() {
        assertThat(classify(IOException("error 503 occurred"))).isEqualTo(PlaybackErrorCategory.UNKNOWN)
        assertThat(classify(IOException("channel 404 unavailable"))).isEqualTo(PlaybackErrorCategory.UNKNOWN)
        assertThat(classify(IOException("HTTP 4040"))).isEqualTo(PlaybackErrorCategory.UNKNOWN)
    }

    @Test
    fun `an explicit status in a cause message is found when the outer message has none`() {
        assertThat(classify(RuntimeException(IOException("Response code: 403"))))
            .isEqualTo(PlaybackErrorCategory.HTTP_AUTH)
    }

    // ---- renderer errors never use message parsing ----

    @Test
    fun `renderer error mentioning an http status is not treated as one`() {
        val error = rendererError("HTTP 403 while decoding", PlaybackException.ERROR_CODE_DECODING_FAILED)

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.DECODER)
    }

    @Test
    fun `renderer error with a network code and an embedded status stays network`() {
        val error = rendererError("Response code: 403", PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.NETWORK)
    }

    // ---- precedence ----

    @Test
    fun `behind live window wins over an http status in the same chain`() {
        val error = IOException("HTTP 404", BehindLiveWindowException())

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.LIVE_WINDOW)
    }

    @Test
    fun `behind live window error code maps to live window`() {
        assertThat(classify(playback("window", PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW)))
            .isEqualTo(PlaybackErrorCategory.LIVE_WINDOW)
    }

    @Test
    fun `ssl handshake caused by a socket error stays ssl`() {
        val error = SSLHandshakeException("handshake").apply { initCause(SocketException("Connection reset")) }

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.SSL)
    }

    @Test
    fun `certificate text and plain ssl exceptions map to ssl`() {
        assertThat(classify(IOException("certificate expired"))).isEqualTo(PlaybackErrorCategory.SSL)
        assertThat(classify(SSLException("protocol error"))).isEqualTo(PlaybackErrorCategory.SSL)
    }

    @Test
    fun `http auth status wins over ssl wording`() {
        assertThat(classify(IOException("HTTP 403 certificate required"))).isEqualTo(PlaybackErrorCategory.HTTP_AUTH)
    }

    // ---- decoder, drm, format, malformed ----

    @Test
    fun `decoder error codes map to decoder`() {
        for (code in listOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
        )) {
            assertThat(classify(playback("decode", code))).isEqualTo(PlaybackErrorCategory.DECODER)
        }
    }

    @Test
    fun `decoder initialisation wording maps to decoder`() {
        assertThat(classify(IllegalStateException("Decoder init failed: OMX.x"))).isEqualTo(PlaybackErrorCategory.DECODER)
        assertThat(classify(IllegalStateException("Codec init failed"))).isEqualTo(PlaybackErrorCategory.DECODER)
    }

    @Test
    fun `decoder failure with unsupported wording is decoder not format`() {
        val error = playback("unsupported profile", PlaybackException.ERROR_CODE_DECODING_FAILED)

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.DECODER)
    }

    @Test
    fun `drm codes map to drm even when the message says unsupported`() {
        assertThat(classify(playback("license failed", PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED)))
            .isEqualTo(PlaybackErrorCategory.DRM)
        assertThat(classify(playback("Scheme unsupported", PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED)))
            .isEqualTo(PlaybackErrorCategory.DRM)
    }

    @Test
    fun `unsupported format codes and wording map to format unsupported`() {
        assertThat(classify(playback("format", PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)))
            .isEqualTo(PlaybackErrorCategory.FORMAT_UNSUPPORTED)
        assertThat(classify(playback("format", PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES)))
            .isEqualTo(PlaybackErrorCategory.FORMAT_UNSUPPORTED)
        assertThat(classify(IOException("Unsupported container")))
            .isEqualTo(PlaybackErrorCategory.FORMAT_UNSUPPORTED)
    }

    @Test
    fun `transport wording with unsupported is not a format problem`() {
        listOf(
            "Unsupported protocol: ftp",
            "unsupported content encoding: br",
            "Unsupported authentication scheme",
            "Server error: unsupported request"
        ).forEach { message ->
            assertThat(classify(IOException(message))).isNotEqualTo(PlaybackErrorCategory.FORMAT_UNSUPPORTED)
            assertThat(classify(playback("Source error", PlaybackException.ERROR_CODE_IO_UNSPECIFIED, IOException(message))))
                .isEqualTo(PlaybackErrorCategory.NETWORK)
        }
    }

    @Test
    fun `http data source error mentioning unsupported is not a format problem`() {
        val error = HttpDataSource.HttpDataSourceException(
            "Unsupported media type",
            dataSpec,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            HttpDataSource.HttpDataSourceException.TYPE_OPEN
        )

        assertThat(classify(error)).isNotEqualTo(PlaybackErrorCategory.FORMAT_UNSUPPORTED)
    }

    @Test
    fun `parser exception with unsupported wording stays a parser error`() {
        val error = ParserException.createForUnsupportedContainerFeature("Unsupported container feature")

        assertThat(classify(error)).isEqualTo(PlaybackErrorCategory.SOURCE_MALFORMED)
        assertThat(classify(playback("Source error", PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, error)))
            .isEqualTo(PlaybackErrorCategory.SOURCE_MALFORMED)
    }

    @Test
    fun `unsupported wording about media still maps to format unsupported`() {
        assertThat(classify(IllegalStateException("Unsupported codec profile")))
            .isEqualTo(PlaybackErrorCategory.FORMAT_UNSUPPORTED)
    }

    @Test
    fun `cleartext wording and code map to clear text blocked`() {
        assertThat(classify(IOException("Cleartext HTTP traffic to host not permitted")))
            .isEqualTo(PlaybackErrorCategory.CLEAR_TEXT_BLOCKED)
        assertThat(classify(playback("blocked", PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED)))
            .isEqualTo(PlaybackErrorCategory.CLEAR_TEXT_BLOCKED)
    }

    @Test
    fun `parser exceptions and malformed codes map to source malformed`() {
        assertThat(classify(ParserException.createForMalformedContainer("bad", null)))
            .isEqualTo(PlaybackErrorCategory.SOURCE_MALFORMED)
        assertThat(classify(RuntimeException(ParserException.createForMalformedManifest("bad", null))))
            .isEqualTo(PlaybackErrorCategory.SOURCE_MALFORMED)
        assertThat(classify(playback("manifest", PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED)))
            .isEqualTo(PlaybackErrorCategory.SOURCE_MALFORMED)
        assertThat(classify(playback("container", PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)))
            .isEqualTo(PlaybackErrorCategory.SOURCE_MALFORMED)
    }

    // ---- network ----

    @Test
    fun `transport exceptions map to network`() {
        assertThat(classify(UnknownHostException("host"))).isEqualTo(PlaybackErrorCategory.NETWORK)
        assertThat(classify(EOFException())).isEqualTo(PlaybackErrorCategory.NETWORK)
        assertThat(classify(SocketTimeoutException("timeout"))).isEqualTo(PlaybackErrorCategory.NETWORK)
    }

    @Test
    fun `network playback error codes map to network`() {
        for (code in listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )) {
            assertThat(classify(playback("io", code))).isEqualTo(PlaybackErrorCategory.NETWORK)
        }
    }

    @Test
    fun `an accepted response whose body read fails is network but an open failure is not`() {
        val cause = IOException("unexpected end of stream")
        val read = HttpDataSource.HttpDataSourceException(
            cause, dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            HttpDataSource.HttpDataSourceException.TYPE_READ
        )
        val open = HttpDataSource.HttpDataSourceException(
            cause, dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            HttpDataSource.HttpDataSourceException.TYPE_OPEN
        )

        assertThat(classify(read)).isEqualTo(PlaybackErrorCategory.NETWORK)
        assertThat(classify(open)).isEqualTo(PlaybackErrorCategory.UNKNOWN)
        assertThat(read.isBodyReadFailure()).isTrue()
        assertThat(open.isBodyReadFailure()).isFalse()
        assertThat(IOException("x").isBodyReadFailure()).isFalse()
    }

    @Test
    fun `unrelated exceptions are unknown`() {
        assertThat(classify(RuntimeException("boom"))).isEqualTo(PlaybackErrorCategory.UNKNOWN)
        assertThat(classify(IllegalStateException())).isEqualTo(PlaybackErrorCategory.UNKNOWN)
    }
}
