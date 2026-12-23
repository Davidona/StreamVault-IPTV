package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackContentKind
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Edge cases for retry position restoration and the decoder fallback bookkeeping. */
@RunWith(RobolectricTestRunner::class)
class RetryPositionAndDecoderPolicyEdgeCasesTest {

    private fun seek(
        type: ResolvedStreamType,
        position: Long? = 60_000L,
        duration: Long? = 600_000L,
        category: PlaybackErrorCategory = PlaybackErrorCategory.NETWORK,
        live: Boolean = false,
        started: Boolean = true,
        kind: PlaybackContentKind = PlaybackContentKind.UNKNOWN
    ) = resolveRetrySeekPositionMs(category, type, position, duration, live, started, kind)

    // ---- resolveRetrySeekPositionMs ----

    @Test
    fun `a missing zero or negative position is never restored`() {
        for (type in ResolvedStreamType.entries) {
            assertThat(seek(type, position = null)).isNull()
            assertThat(seek(type, position = 0L)).isNull()
            assertThat(seek(type, position = -5L)).isNull()
        }
    }

    @Test
    fun `an on demand ts file keeps its position only after playback started`() {
        assertThat(seek(ResolvedStreamType.MPEG_TS_LIVE, kind = PlaybackContentKind.ON_DEMAND)).isEqualTo(60_000L)
        assertThat(seek(ResolvedStreamType.MPEG_TS_LIVE, kind = PlaybackContentKind.ON_DEMAND, started = false)).isNull()
    }

    @Test
    fun `an on demand ts file keeps its position even without a known duration`() {
        assertThat(
            seek(ResolvedStreamType.MPEG_TS_LIVE, duration = C.TIME_UNSET, kind = PlaybackContentKind.ON_DEMAND)
        ).isEqualTo(60_000L)
        assertThat(seek(ResolvedStreamType.MPEG_TS_LIVE, duration = null, kind = PlaybackContentKind.ON_DEMAND))
            .isEqualTo(60_000L)
    }

    @Test
    fun `live and unknown kind ts never restore a position`() {
        for (kind in listOf(PlaybackContentKind.LIVE, PlaybackContentKind.UNKNOWN, PlaybackContentKind.CATCH_UP)) {
            assertThat(seek(ResolvedStreamType.MPEG_TS_LIVE, kind = kind)).isNull()
        }
    }

    @Test
    fun `live window errors and live items win over an on demand ts file`() {
        assertThat(
            seek(
                ResolvedStreamType.MPEG_TS_LIVE,
                category = PlaybackErrorCategory.LIVE_WINDOW,
                kind = PlaybackContentKind.ON_DEMAND
            )
        ).isNull()
        assertThat(seek(ResolvedStreamType.MPEG_TS_LIVE, live = true, kind = PlaybackContentKind.ON_DEMAND)).isNull()
        assertThat(seek(ResolvedStreamType.PROGRESSIVE, live = true)).isNull()
    }

    @Test
    fun `adaptive and unknown sources need a finite positive duration`() {
        for (type in listOf(
            ResolvedStreamType.HLS,
            ResolvedStreamType.DASH,
            ResolvedStreamType.SMOOTH_STREAMING,
            ResolvedStreamType.UNKNOWN
        )) {
            assertThat(seek(type)).isEqualTo(60_000L)
            assertThat(seek(type, started = false)).isEqualTo(60_000L)
            assertThat(seek(type, duration = null)).isNull()
            assertThat(seek(type, duration = C.TIME_UNSET)).isNull()
            assertThat(seek(type, duration = 0L)).isNull()
            assertThat(seek(type, duration = -1L)).isNull()
        }
    }

    @Test
    fun `progressive restores only after playback started and rtsp never`() {
        assertThat(seek(ResolvedStreamType.PROGRESSIVE)).isEqualTo(60_000L)
        assertThat(seek(ResolvedStreamType.PROGRESSIVE, started = false)).isNull()
        assertThat(seek(ResolvedStreamType.RTSP)).isNull()
    }

    // ---- preservesPositionOnReprepare ----

    @Test
    fun `reprepare preserves position for progressive and on demand streams except rtsp`() {
        for (type in ResolvedStreamType.entries) {
            for (kind in PlaybackContentKind.entries) {
                val expected = type == ResolvedStreamType.PROGRESSIVE ||
                    (kind == PlaybackContentKind.ON_DEMAND && type != ResolvedStreamType.RTSP)
                assertThat(preservesPositionOnReprepare(type, kind)).isEqualTo(expected)
            }
        }
    }

    // ---- scheduled retry seek and attempt counters ----

    @Test
    fun `a user seek override replaces the planned position even when it is zero`() {
        assertThat(resolveScheduledRetrySeekPositionMs(PlaybackErrorCategory.NETWORK, 90_000L, 0L)).isEqualTo(0L)
        assertThat(resolveScheduledRetrySeekPositionMs(PlaybackErrorCategory.NETWORK, 90_000L, 12_000L)).isEqualTo(12_000L)
        assertThat(resolveScheduledRetrySeekPositionMs(PlaybackErrorCategory.NETWORK, 90_000L, null)).isEqualTo(90_000L)
        assertThat(resolveScheduledRetrySeekPositionMs(PlaybackErrorCategory.NETWORK, null, null)).isNull()
    }

    @Test
    fun `live window retries drop both the plan and a user override`() {
        assertThat(resolveScheduledRetrySeekPositionMs(PlaybackErrorCategory.LIVE_WINDOW, 90_000L, 12_000L)).isNull()
    }

    @Test
    fun `retry attempt counters reset only after ready or first frame with an active retry`() {
        assertThat(resolveRetryAttemptAfterReady(0, playbackStarted = true)).isEqualTo(0)
        assertThat(resolveRetryAttemptAfterReady(-2, playbackStarted = true)).isEqualTo(-2)
        assertThat(resolveRetryAttemptAfterReady(3, playbackStarted = false)).isEqualTo(3)
        assertThat(resolveRetryAttemptAfterReady(3, playbackStarted = true)).isEqualTo(0)
        assertThat(resolveRetryAttemptAfterPlaybackStarted(0)).isEqualTo(0)
        assertThat(resolveRetryAttemptAfterPlaybackStarted(-1)).isEqualTo(-1)
        assertThat(resolveRetryAttemptAfterPlaybackStarted(7)).isEqualTo(0)
    }

    @Test
    fun `next app source retry attempt is always at least one`() {
        assertThat(resolveNextAppSourceRetryAttempt(-3)).isEqualTo(1)
        assertThat(resolveNextAppSourceRetryAttempt(0)).isEqualTo(1)
        assertThat(resolveNextAppSourceRetryAttempt(4)).isEqualTo(5)
    }

    // ---- decoderFailureSide ----

    private fun rendererError(
        mime: String?,
        cause: Throwable = IllegalStateException("decode failed")
    ): ExoPlaybackException = ExoPlaybackException.createForRenderer(
        cause,
        "renderer",
        0,
        Format.Builder().apply { mime?.let { setSampleMimeType(it) } }.build(),
        C.FORMAT_HANDLED,
        false,
        PlaybackException.ERROR_CODE_DECODING_FAILED
    )

    private fun initException(mime: String) = MediaCodecRenderer.DecoderInitializationException(
        Format.Builder().setSampleMimeType(mime).build(), null, false, 0
    )

    @Test
    fun `a wrapped renderer error is still attributed`() {
        assertThat(decoderFailureSide(RuntimeException("wrapper", rendererError(MimeTypes.VIDEO_H265))))
            .isEqualTo(DecoderFailureSide.VIDEO)
        assertThat(decoderFailureSide(IOException(rendererError(MimeTypes.AUDIO_AC3))))
            .isEqualTo(DecoderFailureSide.AUDIO)
    }

    @Test
    fun `the renderer format wins over a decoder init exception of the other kind in its causes`() {
        val error = rendererError(MimeTypes.VIDEO_H264, cause = initException(MimeTypes.AUDIO_AAC))

        assertThat(decoderFailureSide(error)).isEqualTo(DecoderFailureSide.VIDEO)
    }

    @Test
    fun `a renderer error without a format falls back to the decoder init mime type`() {
        val error = ExoPlaybackException.createForRenderer(
            initException(MimeTypes.VIDEO_H265),
            "renderer",
            0,
            null,
            C.FORMAT_HANDLED,
            false,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        )

        assertThat(decoderFailureSide(error)).isEqualTo(DecoderFailureSide.VIDEO)
    }

    @Test
    fun `text and unlabeled formats are unknown`() {
        assertThat(decoderFailureSide(rendererError(MimeTypes.APPLICATION_SUBRIP))).isEqualTo(DecoderFailureSide.UNKNOWN)
        assertThat(decoderFailureSide(rendererError(MimeTypes.TEXT_VTT))).isEqualTo(DecoderFailureSide.UNKNOWN)
        assertThat(decoderFailureSide(rendererError(null))).isEqualTo(DecoderFailureSide.UNKNOWN)
    }

    @Test
    fun `a source type playback exception is not a renderer error`() {
        val error = ExoPlaybackException.createForSource(
            IOException("read failed"),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )

        assertThat(decoderFailureSide(error)).isEqualTo(DecoderFailureSide.UNKNOWN)
    }

    // ---- DefaultDecoderPreferencePolicy ----

    @Test
    fun `requested modes map to preferred modes before any failure`() {
        val policy = DefaultDecoderPreferencePolicy()

        assertThat(policy.preferredMode(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.HARDWARE)
        assertThat(policy.preferredMode(DecoderMode.HARDWARE, "a")).isEqualTo(DecoderMode.HARDWARE)
        assertThat(policy.preferredMode(DecoderMode.SOFTWARE, "a")).isEqualTo(DecoderMode.SOFTWARE)
        assertThat(policy.preferredMode(DecoderMode.COMPATIBILITY, "a")).isEqualTo(DecoderMode.SOFTWARE)
    }

    @Test
    fun `a decoder failure on one media id does not affect another`() {
        val policy = DefaultDecoderPreferencePolicy()

        assertThat(policy.onDecoderInitFailure(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.SOFTWARE)
        assertThat(policy.preferredMode(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.SOFTWARE)
        assertThat(policy.preferredMode(DecoderMode.AUTO, "b")).isEqualTo(DecoderMode.HARDWARE)
        assertThat(policy.onDecoderInitFailure(DecoderMode.AUTO, "b")).isEqualTo(DecoderMode.SOFTWARE)
    }

    @Test
    fun `explicit modes neither fall back nor poison a later auto request`() {
        val policy = DefaultDecoderPreferencePolicy()

        for (mode in listOf(DecoderMode.HARDWARE, DecoderMode.SOFTWARE, DecoderMode.COMPATIBILITY)) {
            assertThat(policy.onDecoderInitFailure(mode, "a")).isNull()
        }
        assertThat(policy.preferredMode(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.HARDWARE)
        assertThat(policy.onDecoderInitFailure(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.SOFTWARE)
    }

    @Test
    fun `reset allows one more software retry and unrelated resets are ignored`() {
        val policy = DefaultDecoderPreferencePolicy()
        policy.onDecoderInitFailure(DecoderMode.AUTO, "a")

        policy.resetForMedia("other")
        assertThat(policy.onDecoderInitFailure(DecoderMode.AUTO, "a")).isNull()
        policy.resetForMedia("a")
        assertThat(policy.preferredMode(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.HARDWARE)
        assertThat(policy.onDecoderInitFailure(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.SOFTWARE)
    }

    @Test
    fun `separate policy instances do not share fallback state`() {
        val first = DefaultDecoderPreferencePolicy()
        val second = DefaultDecoderPreferencePolicy()
        first.onDecoderInitFailure(DecoderMode.AUTO, "a")

        assertThat(second.preferredMode(DecoderMode.AUTO, "a")).isEqualTo(DecoderMode.HARDWARE)
    }
}
