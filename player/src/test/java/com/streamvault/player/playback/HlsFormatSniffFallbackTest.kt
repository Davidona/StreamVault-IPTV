package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamType
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HlsFormatSniffFallbackTest {

    private val unrecognized = ExoPlaybackException.createForSource(
        UnrecognizedInputFormatException("None of the available extractors could read the stream.", Uri.EMPTY),
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
    )

    @Test
    fun `unrecognized extensionless source before start retries as hls once`() {
        assertThat(retry(unrecognized, ResolvedStreamType.UNKNOWN)).isTrue()
        assertThat(retry(unrecognized, ResolvedStreamType.UNKNOWN, alreadyRetried = true)).isFalse()
    }

    @Test
    fun `unrecognized source under live path retries as hls`() {
        assertThat(retry(unrecognized, ResolvedStreamType.MPEG_TS_LIVE)).isTrue()
    }

    @Test
    fun `no hls retry after playback started or for other errors or declared types`() {
        assertThat(retry(unrecognized, ResolvedStreamType.UNKNOWN, started = true)).isFalse()
        assertThat(retry(IOException("reset"), ResolvedStreamType.UNKNOWN)).isFalse()
        assertThat(retry(unrecognized, ResolvedStreamType.PROGRESSIVE)).isFalse()
        assertThat(retry(unrecognized, ResolvedStreamType.UNKNOWN, declared = StreamType.MPEG_TS)).isFalse()
    }

    private fun retry(
        error: Throwable,
        resolved: ResolvedStreamType,
        declared: StreamType = StreamType.UNKNOWN,
        started: Boolean = false,
        alreadyRetried: Boolean = false
    ) = shouldRetryUnrecognizedSourceAsHls(error, resolved, declared, started, alreadyRetried)
}
