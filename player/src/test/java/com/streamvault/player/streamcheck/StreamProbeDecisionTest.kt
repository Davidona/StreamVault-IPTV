package com.streamvault.player.streamcheck

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.streamcheck.StreamFailure
import com.streamvault.domain.streamcheck.StreamPicture
import com.streamvault.domain.streamcheck.StreamProbeOutcome
import com.streamvault.domain.streamcheck.StreamQuality
import org.junit.Test

class StreamProbeDecisionTest {
    private val hd = StreamQuality(1920, 1080, 6_000_000L, 50)
    private val playing = StreamProbeSnapshot(elapsedMs = 4_000L, hasVideoTrack = true, hasAudioTrack = true, quality = hd)
    private val black = playing.copy(blackSamples = BLACK_SAMPLES, blackSpanMs = BLACK_SPAN_MS, elapsedMs = 13_000L)

    private fun video(picture: StreamPicture, quality: StreamQuality = hd) = StreamProbeOutcome.Video(quality, picture)

    @Test
    fun `a visible picture waits for the bitrate, but not forever`() {
        val visible = playing.copy(visibleSamples = 3, visibleSinceMs = 3_000L, bitrateMediaMs = 1_000L)
        assertThat(decideStreamProbe(visible)).isNull()
        assertThat(decideStreamProbe(visible.copy(bitrateMediaMs = BITRATE_MEDIA_MS))).isEqualTo(video(StreamPicture.VISIBLE))
        assertThat(decideStreamProbe(visible.copy(elapsedMs = 3_000L + MAX_BITRATE_WAIT_MS))).isEqualTo(video(StreamPicture.VISIBLE))
    }

    @Test
    fun `the frame rate is waited for only briefly`() {
        val noRate = hd.copy(framesPerSecond = null)
        val visible = playing.copy(
            visibleSamples = 3, visibleSinceMs = 3_000L, bitrateMediaMs = BITRATE_MEDIA_MS, quality = noRate
        )
        assertThat(decideStreamProbe(visible)).isNull()
        assertThat(decideStreamProbe(visible.copy(quality = hd))).isEqualTo(video(StreamPicture.VISIBLE))
        assertThat(decideStreamProbe(visible.copy(elapsedMs = 3_000L + MAX_FRAME_RATE_WAIT_MS)))
            .isEqualTo(video(StreamPicture.VISIBLE, noRate))
    }

    @Test
    fun `black is reported only after a long stretch`() {
        assertThat(decideStreamProbe(black.copy(blackSpanMs = BLACK_SPAN_MS - 1L))).isNull()
        assertThat(decideStreamProbe(black.copy(blackSamples = BLACK_SAMPLES - 1))).isNull()
        assertThat(decideStreamProbe(black)).isEqualTo(video(StreamPicture.BLACK))
    }

    @Test
    fun `a single visible frame rules black out`() {
        assertThat(decideStreamProbe(black.copy(visibleSamples = 1, visibleSinceMs = 3_000L))).isNull()
        assertThat(decideStreamProbe(black.copy(visibleSamples = 1, elapsedMs = TOTAL_LIMIT_MS)))
            .isEqualTo(video(StreamPicture.UNVERIFIED))
    }

    @Test
    fun `black and missing frames mean nothing when frames cannot be trusted`() {
        assertThat(decideStreamProbe(black.copy(pictureTrusted = false))).isEqualTo(video(StreamPicture.BLACK_UNPROVEN))
        val noFrames = playing.copy(elapsedMs = START_LIMIT_MS)
        assertThat(decideStreamProbe(noFrames)).isEqualTo(StreamProbeOutcome.Failed(StreamFailure.NO_DATA))
        assertThat(decideStreamProbe(noFrames.copy(pictureTrusted = false)))
            .isEqualTo(StreamProbeOutcome.Failed(StreamFailure.DEVICE_UNSUPPORTED))
        assertThat(decideStreamProbe(noFrames.copy(framesDecoded = true))).isEqualTo(video(StreamPicture.UNVERIFIED))
    }

    @Test
    fun `nothing arriving fails with the problem the player was retrying`() {
        val silent = StreamProbeSnapshot(elapsedMs = START_LIMIT_MS - 1L)
        assertThat(decideStreamProbe(silent)).isNull()
        assertThat(decideStreamProbe(silent.copy(elapsedMs = START_LIMIT_MS)))
            .isEqualTo(StreamProbeOutcome.Failed(StreamFailure.TIMED_OUT))
        assertThat(decideStreamProbe(silent.copy(elapsedMs = START_LIMIT_MS, pendingFailure = StreamFailure.UNREACHABLE)))
            .isEqualTo(StreamProbeOutcome.Failed(StreamFailure.UNREACHABLE))
    }

    @Test
    fun `an error after a picture still counts as working`() {
        val broke = playing.copy(visibleSamples = 5, visibleSinceMs = 2_000L, error = StreamFailure.UNREACHABLE)
        assertThat(decideStreamProbe(broke)).isEqualTo(video(StreamPicture.VISIBLE))
        assertThat(decideStreamProbe(StreamProbeSnapshot(elapsedMs = 500L, error = StreamFailure.NOT_FOUND)))
            .isEqualTo(StreamProbeOutcome.Failed(StreamFailure.NOT_FOUND))
    }

    @Test
    fun `video this device cannot decode is the device's problem, not the channel's`() {
        val unsupported = StreamProbeOutcome.Failed(StreamFailure.DEVICE_UNSUPPORTED)
        assertThat(decideStreamProbe(playing.copy(error = StreamFailure.DEVICE_UNSUPPORTED))).isEqualTo(unsupported)
        assertThat(decideStreamProbe(playing.copy(videoSupported = false, ended = true))).isEqualTo(unsupported)
    }

    @Test
    fun `a server that keeps failing is not waited for`() {
        val failing = StreamProbeSnapshot(elapsedMs = 3_000L, pendingFailure = StreamFailure.UNREACHABLE)
        assertThat(decideStreamProbe(failing.copy(failedLoads = MAX_FAILED_LOADS - 1))).isNull()
        assertThat(decideStreamProbe(failing.copy(failedLoads = MAX_FAILED_LOADS)))
            .isEqualTo(StreamProbeOutcome.Failed(StreamFailure.UNREACHABLE))
    }

    @Test
    fun `a stream that ends without a frame has no data`() {
        assertThat(decideStreamProbe(StreamProbeSnapshot(elapsedMs = 900L, ended = true)))
            .isEqualTo(StreamProbeOutcome.Failed(StreamFailure.NO_DATA))
    }

    @Test
    fun `sound without a video track is radio`() {
        val radio = StreamProbeSnapshot(elapsedMs = 900L, hasAudioTrack = true)
        assertThat(decideStreamProbe(radio)).isEqualTo(StreamProbeOutcome.AudioOnly)
        // The player has nothing to play with sound off, so it reports the end at once.
        assertThat(decideStreamProbe(radio.copy(ended = true))).isEqualTo(StreamProbeOutcome.AudioOnly)
    }
}
