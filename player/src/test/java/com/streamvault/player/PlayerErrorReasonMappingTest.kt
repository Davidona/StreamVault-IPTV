package com.streamvault.player

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.source.BehindLiveWindowException
import com.google.common.truth.Truth.assertThat
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLException
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Reason and subclass mapping of [PlayerError.fromException], with and without a localizing context. */
@RunWith(RobolectricTestRunner::class)
class PlayerErrorReasonMappingTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var originalLocale: Locale
    private val dataSpec = DataSpec.Builder().setUri("https://example.com/stream.ts").build()

    @Before
    fun setUp() {
        originalLocale = Locale.getDefault()
    }

    @After
    fun tearDown() {
        Locale.setDefault(originalLocale)
    }

    private fun invalidResponse(code: Int) =
        HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), dataSpec, byteArrayOf())

    private fun playback(code: Int, message: String? = "playback") = PlaybackException(message, null, code)

    // ---- HTTP ----

    @Test
    fun `auth statuses are access denied network errors`() {
        val plain = PlayerError.fromException(IOException("HTTP 403"))

        assertThat(plain).isInstanceOf(PlayerError.NetworkError::class.java)
        assertThat(plain.reason).isEqualTo(PlayerErrorReason.ACCESS_DENIED)
        assertThat(plain.message).isEqualTo("Access denied.")
        assertThat(PlayerError.fromException(invalidResponse(401)).message).isEqualTo("Access denied (HTTP 401).")
        assertThat(PlayerError.fromException(invalidResponse(456)).message).isEqualTo("Access denied (HTTP 456).")
    }

    @Test
    fun `server statuses carry their code when it is known`() {
        val withCode = PlayerError.fromException(invalidResponse(503))
        val withoutCode = PlayerError.fromException(IOException("HTTP 502"))

        assertThat(withCode).isInstanceOf(PlayerError.NetworkError::class.java)
        assertThat(withCode.reason).isEqualTo(PlayerErrorReason.SERVER_ERROR)
        assertThat(withCode.message).isEqualTo("Server error (HTTP 503).")
        assertThat(withoutCode.message).isEqualTo("Server error.")
        assertThat(PlayerError.fromException(invalidResponse(429)).reason).isEqualTo(PlayerErrorReason.SERVER_ERROR)
    }

    @Test
    fun `empty responses and missing streams are source errors`() {
        val empty = PlayerError.fromException(IOException("HTTP 204"))
        val missing = PlayerError.fromException(invalidResponse(404))

        assertThat(empty).isInstanceOf(PlayerError.SourceError::class.java)
        assertThat(empty.reason).isEqualTo(PlayerErrorReason.EMPTY_RESPONSE)
        assertThat(missing).isInstanceOf(PlayerError.SourceError::class.java)
        assertThat(missing.reason).isEqualTo(PlayerErrorReason.NOT_FOUND)
    }

    // ---- transport and format ----

    @Test
    fun `tls and cleartext failures are network errors with their own reason`() {
        val ssl = PlayerError.fromException(SSLException("protocol error"))
        val cleartext = PlayerError.fromException(IOException("Cleartext HTTP traffic to host not permitted"))

        assertThat(ssl).isInstanceOf(PlayerError.NetworkError::class.java)
        assertThat(ssl.reason).isEqualTo(PlayerErrorReason.SSL)
        assertThat(cleartext).isInstanceOf(PlayerError.NetworkError::class.java)
        assertThat(cleartext.reason).isEqualTo(PlayerErrorReason.CLEAR_TEXT_BLOCKED)
    }

    @Test
    fun `malformed sources and live window expiry are source errors`() {
        val malformed = PlayerError.fromException(ParserException.createForMalformedContainer("bad", null))
        val window = PlayerError.fromException(BehindLiveWindowException())

        assertThat(malformed).isInstanceOf(PlayerError.SourceError::class.java)
        assertThat(malformed.reason).isEqualTo(PlayerErrorReason.SOURCE_MALFORMED)
        assertThat(window).isInstanceOf(PlayerError.SourceError::class.java)
        assertThat(window.reason).isEqualTo(PlayerErrorReason.LIVE_WINDOW)
        assertThat(window.message).isEqualTo("Live stream position expired.")
    }

    @Test
    fun `network failures are told apart by their cause`() {
        fun reason(error: Throwable) = PlayerError.fromException(error).reason

        assertThat(reason(UnknownHostException("host"))).isEqualTo(PlayerErrorReason.SERVER_NOT_FOUND)
        assertThat(reason(ConnectException("refused"))).isEqualTo(PlayerErrorReason.CONNECT_FAILED)
        assertThat(reason(SocketTimeoutException("slow"))).isEqualTo(PlayerErrorReason.TIMEOUT)
        assertThat(reason(IOException("wrapper", SocketTimeoutException("slow")))).isEqualTo(PlayerErrorReason.TIMEOUT)
        assertThat(reason(EOFException())).isEqualTo(PlayerErrorReason.NETWORK)
    }

    @Test
    fun `a timeout earlier in the cause chain wins over a later host failure`() {
        val timeout = SocketTimeoutException("slow").apply { initCause(UnknownHostException("host")) }

        assertThat(PlayerError.fromException(IOException("wrapper", timeout)).reason).isEqualTo(PlayerErrorReason.TIMEOUT)
    }

    // ---- codec ----

    private fun initException(mime: String?) = MediaCodecRenderer.DecoderInitializationException(
        Format.Builder().apply { mime?.let { setSampleMimeType(it) } }.build(), null, false, 0
    )

    @Test
    fun `a missing decoder names a friendly codec label`() {
        val hevc = PlayerError.fromException(initException("video/hevc"))
        val vp9 = PlayerError.fromException(initException("video/x-vnd.on2.vp9"))
        val other = PlayerError.fromException(initException("video/x-custom"))

        assertThat(hevc).isInstanceOf(PlayerError.DecoderError::class.java)
        assertThat(hevc.reason).isEqualTo(PlayerErrorReason.CODEC)
        assertThat(hevc.message).isEqualTo("No decoder available for codec H.265/HEVC on this device.")
        assertThat(vp9.message).isEqualTo("No decoder available for codec VP9 on this device.")
        assertThat(other.message).isEqualTo("No decoder available for codec video/x-custom on this device.")
    }

    @Test
    fun `a decoder failure without a mime type never prints the word null`() {
        val error = PlayerError.fromException(initException(null))

        assertThat(error.message).doesNotContain("null")
    }

    @Test
    fun `unsupported formats use the raw message or a generic fallback`() {
        val withMessage = PlayerError.fromException(playback(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, "profile 7"))
        val withoutMessage = PlayerError.fromException(playback(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null))

        assertThat(withMessage).isInstanceOf(PlayerError.DecoderError::class.java)
        assertThat(withMessage.reason).isEqualTo(PlayerErrorReason.CODEC)
        assertThat(withMessage.message).isEqualTo("profile 7")
        assertThat(withoutMessage.message).isEqualTo("Unsupported media format.")
    }

    // ---- DRM ----

    @Test
    fun `each drm failure code has its own message and all share the drm reason`() {
        val expected = mapOf(
            PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED to "DRM license could not be obtained.",
            PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED to "DRM license has expired.",
            PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED to "DRM scheme is not supported on this device.",
            PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED to "This device has been revoked for DRM playback.",
            PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED to "DRM provisioning failed.",
            PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR to "DRM error — this content may require a license."
        )

        for ((code, message) in expected) {
            val error = PlayerError.fromException(playback(code))
            assertThat(error).isInstanceOf(PlayerError.DrmError::class.java)
            assertThat(error.reason).isEqualTo(PlayerErrorReason.DRM)
            assertThat(error.message).isEqualTo(message)
        }
    }

    // ---- unknown ----

    @Test
    fun `unknown errors show the raw text when there is one`() {
        val error = PlayerError.fromException(RuntimeException("boom"))

        assertThat(error).isInstanceOf(PlayerError.UnknownError::class.java)
        assertThat(error.reason).isEqualTo(PlayerErrorReason.UNKNOWN)
        assertThat(error.message).isEqualTo("boom")
    }

    @Test
    fun `unknown errors without text fall back to a generic message`() {
        assertThat(PlayerError.fromException(IllegalStateException()).message).isEqualTo("Unknown playback error")
    }

    @Test
    fun `a playback exception message is not shown as raw text`() {
        val error = PlayerError.fromException(playback(PlaybackException.ERROR_CODE_UNSPECIFIED, "internal detail"))

        assertThat(error.message).isEqualTo("Unknown playback error")
    }

    // ---- localization ----

    @Test
    fun `a context localizes plain and parameterized messages`() {
        Locale.setDefault(Locale.ENGLISH)

        val plain = PlayerError.fromException(IOException("HTTP 403"), context)
        val withCode = PlayerError.fromException(invalidResponse(503), context)

        assertThat(plain.message).isEqualTo(context.getString(R.string.player_error_access_denied))
        assertThat(withCode.message).isEqualTo(context.getString(R.string.player_error_server_error_http, 503))
    }

    @Test
    fun `a context localizes drm failures but keeps the reason`() {
        Locale.setDefault(Locale.ENGLISH)

        val error = PlayerError.fromException(playback(PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED), context)

        assertThat(error.reason).isEqualTo(PlayerErrorReason.DRM)
        assertThat(error.message).isEqualTo(context.getString(R.string.player_error_drm_license_failed))
    }

    @Test
    fun `raw unknown text is not replaced by a localized generic message`() {
        val error = PlayerError.fromException(RuntimeException("boom"), context)

        assertThat(error.message).isEqualTo("boom")
    }

    // ---- deferred live stall ----

    @Test
    fun `deferred stall is recognised by reason or by the legacy english text`() {
        val legacy = "Automatic recovery was not attempted to avoid opening another provider connection."

        assertThat(PlayerError.DecoderError("x", PlayerErrorReason.VIDEO_STALL_DEFERRED).isDeferredLiveStall).isTrue()
        assertThat(PlayerError.DecoderError(legacy).isDeferredLiveStall).isTrue()
        assertThat(PlayerError.DecoderError(legacy.uppercase(Locale.ROOT), PlayerErrorReason.VIDEO_STALL).isDeferredLiveStall).isTrue()
        assertThat(PlayerError.DecoderError("Video froze.", PlayerErrorReason.VIDEO_STALL).isDeferredLiveStall).isFalse()
        assertThat(PlayerError.DecoderError("x").isDeferredLiveStall).isFalse()
    }
}
