package com.streamvault.player.playback

import androidx.media3.common.PlaybackException
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** One source refresh per outage after a corrupt live HLS segment fails decoding; nothing else gets it. */
@RunWith(RobolectricTestRunner::class)
class LiveHlsDecodeRefreshPolicyTest {

    private fun context(
        type: ResolvedStreamType = ResolvedStreamType.HLS,
        kind: PlaybackContentKind = PlaybackContentKind.LIVE
    ) = PlaybackRetryContext(type, PlayerTimeoutProfile.LIVE, kind)

    private fun policy(
        context: PlaybackRetryContext = context(),
        started: Boolean = true
    ) = PlayerRetryPolicy(context) { started }

    private fun playback(code: Int) = PlaybackException("failure", null, code)

    private val decodingFailed = playback(PlaybackException.ERROR_CODE_DECODING_FAILED)

    @Test
    fun `a started live hls decoding failure is refreshed and labelled as such`() {
        val policy = policy()

        assertThat(policy.isLiveHlsMidStreamDecodingFailure(decodingFailed, playbackStarted = true)).isTrue()
        assertThat(policy.retryReason(decodingFailed)).isEqualTo("live-hls-decode-refresh")
        assertThat(policy.maxWholeSourceRetryAttempts(decodingFailed, playbackStarted = true)).isEqualTo(1)
    }

    @Test
    fun `before playback started the same failure stays terminal`() {
        val policy = policy(started = false)

        assertThat(policy.isLiveHlsMidStreamDecodingFailure(decodingFailed, playbackStarted = false)).isFalse()
        assertThat(policy.retryReason(decodingFailed)).isEqualTo("terminal-decoder")
        assertThat(policy.maxWholeSourceRetryAttempts(decodingFailed, playbackStarted = false)).isEqualTo(0)
    }

    @Test
    fun `a wrapped decoding failure is still found in the cause chain`() {
        val wrapped = RuntimeException("outer", IllegalStateException("middle", decodingFailed))

        assertThat(policy().isLiveHlsMidStreamDecodingFailure(wrapped, playbackStarted = true)).isTrue()
        assertThat(policy().shouldRetryWholeSource(wrapped, playbackStarted = true, attempt = 1)).isTrue()
    }

    @Test
    fun `other decoder codes are not refreshed`() {
        val policy = policy()

        for (code in listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        )) {
            assertThat(policy.isLiveHlsMidStreamDecodingFailure(playback(code), playbackStarted = true)).isFalse()
        }
    }

    @Test
    fun `only hls gets the refresh`() {
        for (type in ResolvedStreamType.entries.filter { it != ResolvedStreamType.HLS }) {
            val policy = policy(context(type = type))
            assertThat(policy.isLiveHlsMidStreamDecodingFailure(decodingFailed, playbackStarted = true)).isFalse()
        }
    }

    @Test
    fun `on demand and catch up hls are not live`() {
        for (kind in listOf(PlaybackContentKind.ON_DEMAND, PlaybackContentKind.CATCH_UP)) {
            val policy = policy(context(kind = kind))
            assertThat(policy.isLiveHlsMidStreamDecodingFailure(decodingFailed, playbackStarted = true)).isFalse()
            assertThat(policy.retryReason(decodingFailed)).isEqualTo("terminal-decoder")
        }
    }

    @Test
    fun `hls with an unknown content kind is treated as live`() {
        val policy = policy(context(kind = PlaybackContentKind.UNKNOWN))

        assertThat(policy.isLiveHlsMidStreamDecodingFailure(decodingFailed, playbackStarted = true)).isTrue()
    }

    @Test
    fun `an exception that only mentions decoding is not a decoding failure`() {
        val lookalike = IllegalStateException("decoding failed")

        assertThat(policy().isLiveHlsMidStreamDecodingFailure(lookalike, playbackStarted = true)).isFalse()
        assertThat(policy().retryReason(lookalike)).isNotEqualTo("live-hls-decode-refresh")
    }

    @Test
    fun `the refresh is limited to one attempt per outage`() {
        val policy = policy()

        assertThat(policy.shouldRetryWholeSource(decodingFailed, playbackStarted = true, attempt = 0)).isTrue()
        assertThat(policy.shouldRetryWholeSource(decodingFailed, playbackStarted = true, attempt = 1)).isTrue()
        assertThat(policy.shouldRetryWholeSource(decodingFailed, playbackStarted = true, attempt = 2)).isFalse()
    }

    @Test
    fun `terminal categories never get a whole source refresh`() {
        val policy = policy()
        val drm = playback(PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED)
        val ssl = javax.net.ssl.SSLHandshakeException("certificate verify failed")

        assertThat(policy.shouldRetryWholeSource(drm, playbackStarted = true, attempt = 1)).isFalse()
        assertThat(policy.shouldRetryWholeSource(ssl, playbackStarted = true, attempt = 1)).isFalse()
        assertThat(policy.maxWholeSourceRetryAttempts(drm, playbackStarted = true)).isEqualTo(0)
        assertThat(policy.maxWholeSourceRetryAttempts(ssl, playbackStarted = true)).isEqualTo(0)
    }
}
