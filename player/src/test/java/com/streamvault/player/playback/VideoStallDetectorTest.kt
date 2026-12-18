package com.streamvault.player.playback

import androidx.media3.common.C
import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlaybackState
import org.junit.Test

class VideoStallDetectorTest {
    private var nowMs = 0L

    @Test
    fun `active refill can outlast frame silence but stalled refill still times out`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        for (second in 2..14) {
            nowMs = second * 1_000L
            assertThat(detector.shouldReportStall(
                PlaybackState.BUFFERING, false, true, 500L, (second - 2) * 1_000L,
                playWhenReady = true, recoverBufferingStalls = true
            )).isFalse()
        }
        nowMs = 21_999L
        assertThat(detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, 12_000L,
            playWhenReady = true, recoverBufferingStalls = true
        )).isFalse()
        nowMs = 22_000L
        assertThat(detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, 12_000L,
            playWhenReady = true, recoverBufferingStalls = true
        )).isTrue()
        assertThat(detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, 12_000L,
            playWhenReady = true, recoverBufferingStalls = true
        )).isFalse()
    }

    @Test
    fun `reserve oscillation below previous maximum is not refill progress`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        for ((time, reserve) in listOf(2_000L to 1_000L, 3_000L to 2_000L,
            4_000L to 1_900L, 5_000L to 2_000L)) {
            nowMs = time
            assertThat(detector.shouldReportStall(
                PlaybackState.BUFFERING, false, true, 500L, reserve,
                playWhenReady = true, recoverBufferingStalls = true
            )).isFalse()
        }
        nowMs = 11_000L
        assertThat(detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, 2_000L,
            playWhenReady = true, recoverBufferingStalls = true
        )).isTrue()
    }

    @Test
    fun `refill progress does not suppress a ready decoder stall`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 7_000L
        detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, 100L,
            playWhenReady = true, recoverBufferingStalls = true
        )
        nowMs = 8_000L
        detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, 4_000L,
            playWhenReady = true, recoverBufferingStalls = true
        )
        nowMs = 9_000L
        assertThat(detector.shouldReportStall(
            PlaybackState.READY, true, true, 9_000L, 4_000L,
            recoverFrameSilentReadyStalls = true
        )).isTrue()
    }

    @Test
    fun `unsuccessful recovery is reported again after grace without inventing a rendered frame`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 9_000L
        assertThat(detector.shouldReportStall(
            PlaybackState.READY, true, true, 9_000L, 5_000L,
            recoverFrameSilentReadyStalls = true
        )).isTrue()
        detector.restartAfterRecoveryAttempt()
        assertThat(detector.lastVideoFrameAgoMs()).isEqualTo(8_000L)
        nowMs = 12_000L
        assertThat(detector.shouldReportStall(
            PlaybackState.READY, true, true, 12_000L, 5_000L,
            recoverFrameSilentReadyStalls = true
        )).isFalse()
        nowMs = 18_000L
        assertThat(detector.shouldReportStall(
            PlaybackState.READY, true, true, 18_000L, 5_000L,
            recoverFrameSilentReadyStalls = true
        )).isTrue()
    }

    @Test
    fun `does not report before initial grace`() {
        val detector = detector()
        detector.reset()
        detector.onVideoFrameRendered()
        nowMs = 3_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playbackStarted = true,
                currentPositionMs = 3_000L,
                bufferedDurationMs = 5_000L
            )
        ).isFalse()
    }

    @Test
    fun `reports once when position advances and frames stop`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playbackStarted = true,
                currentPositionMs = 3_000L,
                bufferedDurationMs = 5_000L
            )
        ).isTrue()
        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playbackStarted = true,
                currentPositionMs = 5_000L,
                bufferedDurationMs = 5_000L
            )
        ).isFalse()
    }

    @Test
    fun `does not report ready stall when ready stall recovery is disabled`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playbackStarted = true,
                currentPositionMs = 3_000L,
                bufferedDurationMs = 5_000L,
                recoverReadyStalls = false
            )
        ).isFalse()
    }

    @Test
    fun `does not report while buffering paused or empty buffered`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(detector.shouldReportStall(PlaybackState.BUFFERING, true, true, 4_000L, 5_000L)).isFalse()
        assertThat(detector.shouldReportStall(PlaybackState.READY, false, true, 4_000L, 5_000L)).isFalse()
        assertThat(detector.shouldReportStall(PlaybackState.READY, true, false, 4_000L, 5_000L)).isFalse()
        assertThat(detector.shouldReportStall(PlaybackState.READY, true, true, 4_000L, 0L)).isFalse()
    }

    @Test
    fun `reports live buffering recovery after prior playback started without new frame`() {
        val detector = detector()
        detector.reset()
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.BUFFERING,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 0L,
                bufferedDurationMs = 5_000L,
                recoverBufferingStalls = true
            )
        ).isTrue()
    }

    @Test
    fun `does not report live buffering recovery before grace period`() {
        val detector = detector()
        detector.reset()
        nowMs = 3_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.BUFFERING,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 0L,
                bufferedDurationMs = 0L,
                recoverBufferingStalls = true
            )
        ).isFalse()
    }

    @Test
    fun `does not report live buffering recovery before buffering threshold`() {
        val detector = VideoStallDetector(
            nowMs = { nowMs },
            initialGraceMs = 5_000L,
            stallThresholdMs = 4_000L,
            bufferingStallThresholdMs = 10_000L,
            minPositionAdvanceMs = 1_000L
        )
        detector.reset()
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.BUFFERING,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 0L,
                bufferedDurationMs = 5_000L,
                recoverBufferingStalls = true
            )
        ).isFalse()

        nowMs = 10_000L
        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.BUFFERING,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 0L,
                bufferedDurationMs = 5_000L,
                recoverBufferingStalls = true
            )
        ).isTrue()
    }

    @Test
    fun `default live buffering recovery reports after buffering threshold`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.BUFFERING,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 500L,
                bufferedDurationMs = 5_000L,
                recoverBufferingStalls = true
            )
        ).isTrue()
    }

    @Test
    fun `reports when playback is requested but exoplayer stops isPlaying updates`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 500L,
                bufferedDurationMs = 5_000L
            )
        ).isTrue()
    }

    @Test
    fun `reports requested playback stall even when live buffer is empty`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 500L,
                bufferedDurationMs = 0L
            )
        ).isTrue()
    }

    @Test
    fun `does not report position advancing ready stall when that recovery is disabled`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 3_000L,
                bufferedDurationMs = 5_000L,
                recoverPositionAdvancingReadyStalls = false
            )
        ).isFalse()
    }

    @Test
    fun `reports requested playback stall when position advancing recovery is disabled`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = false,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 500L,
                bufferedDurationMs = 5_000L,
                recoverPositionAdvancingReadyStalls = false
            )
        ).isTrue()
    }

    @Test
    fun `reports live ready stall when frames stop and live position is not useful`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 0L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playWhenReady = true,
                playbackStarted = true,
                currentPositionMs = 0L,
                bufferedDurationMs = 0L,
                recoverPositionAdvancingReadyStalls = false,
                recoverFrameSilentReadyStalls = true
            )
        ).isTrue()
    }

    @Test
    fun `does not report when playback is not requested`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = false,
                playWhenReady = false,
                playbackStarted = true,
                currentPositionMs = 500L,
                bufferedDurationMs = 5_000L
            )
        ).isFalse()
    }

    @Test
    fun `new rendered frame clears stalled state`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        nowMs = 9_000L
        assertThat(detector.shouldReportStall(PlaybackState.READY, true, true, 3_000L, 5_000L)).isTrue()

        nowMs = 9_100L
        detector.onVideoFrameRendered(currentPositionMs = 3_000L)
        nowMs = 15_000L
        assertThat(detector.shouldReportStall(PlaybackState.READY, true, true, 6_000L, 5_000L)).isTrue()
    }

    @Test
    fun `does not report before playback advances beyond first frame`() {
        val detector = detector()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(currentPositionMs = 2_500L)
        nowMs = 9_000L

        assertThat(
            detector.shouldReportStall(
                playbackState = PlaybackState.READY,
                isPlaying = true,
                playbackStarted = true,
                currentPositionMs = 3_000L,
                bufferedDurationMs = 5_000L
            )
        ).isFalse()
    }

    @Test
    fun `network starved buffering is a wait not a stall`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        // A 35 s outage: buffering with ~0.2 s left and no media load completing.
        for (second in 2..40) {
            nowMs = second * 1_000L
            assertThat(starvedBuffering(detector, bufferMs = 200L)).isFalse()
        }
        assertThat(detector.isWaitingForInput).isTrue()
    }

    @Test
    fun `repeated outages within the recovery refill window never report a stall`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        var t = 1_000L
        // Outages of 15, 25 and 35 s with short healthy stretches in between, all inside 90 s.
        for (outageMs in listOf(15_000L, 25_000L, 35_000L)) {
            val outageEnd = t + outageMs
            while (t < outageEnd) {
                t += 500L
                nowMs = t
                assertThat(starvedBuffering(detector, bufferMs = 200L)).isFalse()
            }
            // Network back: segments load, the buffer refills and frames flow again.
            detector.onMediaLoadCompleted()
            assertThat(starvedBuffering(detector, bufferMs = 6_000L)).isFalse()
            repeat(4) {
                t += 1_000L
                nowMs = t
                detector.onVideoFrameRendered(t)
                assertThat(detector.shouldReportStall(
                    PlaybackState.READY, true, true, t, 6_000L,
                    recoverFrameSilentReadyStalls = true
                )).isFalse()
            }
        }
        assertThat(t).isLessThan(91_000L)
    }

    @Test
    fun `buffered but frozen still reports while buffering`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 2_000L
        assertThat(starvedBuffering(detector, bufferMs = 6_000L)).isFalse()
        nowMs = 9_000L
        assertThat(starvedBuffering(detector, bufferMs = 6_000L)).isTrue()
        assertThat(detector.isWaitingForInput).isFalse()
    }

    @Test
    fun `starved buffer that received media during the silence still reports`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 2_000L
        assertThat(starvedBuffering(detector, bufferMs = 300L)).isFalse()
        // A segment arrived but the reserve did not grow: the samples went somewhere without
        // producing frames, which is decoder-side evidence, not a network wait.
        nowMs = 4_000L
        detector.onMediaLoadCompleted()
        nowMs = 9_000L
        assertThat(starvedBuffering(detector, bufferMs = 300L)).isTrue()
    }

    @Test
    fun `media arriving after a network wait restarts the stall window`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 2_000L
        starvedBuffering(detector, bufferMs = 100L)
        nowMs = 30_000L
        assertThat(starvedBuffering(detector, bufferMs = 100L)).isFalse()
        nowMs = 31_000L
        detector.onMediaLoadCompleted()
        assertThat(starvedBuffering(detector, bufferMs = 4_000L)).isFalse()
        assertThat(detector.isWaitingForInput).isFalse()
        nowMs = 38_999L
        assertThat(starvedBuffering(detector, bufferMs = 4_000L)).isFalse()
        // Media is buffered and still no frame 8 s later: a real decoder hang.
        nowMs = 39_000L
        assertThat(starvedBuffering(detector, bufferMs = 4_000L)).isTrue()
    }

    @Test
    fun `resuming after a load retry pause gets a fresh window before reporting`() {
        // Emulator log, 25 s outage: network wait, the request times out, load retry pauses
        // stall evaluation, data returns and the first resumed check already sees a full buffer.
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        for (second in 2..16) {
            nowMs = second * 1_000L
            assertThat(starvedBuffering(detector, bufferMs = 160L)).isFalse()
        }
        assertThat(detector.isWaitingForInput).isTrue()
        for (second in 17..20) {
            nowMs = second * 1_000L
            assertThat(retryPausedBuffering(detector, bufferMs = 160L)).isFalse()
        }
        nowMs = 21_000L
        detector.onMediaLoadCompleted()
        assertThat(starvedBuffering(detector, bufferMs = 3_100L)).isFalse()
        nowMs = 22_000L
        detector.onVideoFrameRendered(22_000L)
        assertThat(detector.shouldReportStall(
            PlaybackState.READY, true, true, 22_000L, 3_000L,
            recoverFrameSilentReadyStalls = true
        )).isFalse()
    }

    @Test
    fun `a real hang after a load retry pause is still reported one window later`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 10_000L
        assertThat(retryPausedBuffering(detector, bufferMs = 160L)).isFalse()
        nowMs = 11_000L
        detector.onMediaLoadCompleted()
        assertThat(starvedBuffering(detector, bufferMs = 4_000L)).isFalse()
        nowMs = 18_999L
        assertThat(starvedBuffering(detector, bufferMs = 4_000L)).isFalse()
        nowMs = 19_000L
        assertThat(starvedBuffering(detector, bufferMs = 4_000L)).isTrue()
    }

    @Test
    fun `media that just arrived is not decoder evidence before the reserve sample catches up`() {
        val detector = VideoStallDetector(nowMs = { nowMs })
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        for (second in 2..14) {
            nowMs = second * 1_000L
            assertThat(starvedBuffering(detector, bufferMs = 150L)).isFalse()
        }
        nowMs = 14_200L
        detector.onMediaLoadCompleted()
        // The sampled reserve still shows the outage value for a stats tick.
        nowMs = 14_500L
        assertThat(starvedBuffering(detector, bufferMs = 150L)).isFalse()
        assertThat(detector.isWaitingForInput).isFalse()
        nowMs = 15_000L
        assertThat(starvedBuffering(detector, bufferMs = 2_500L)).isFalse()
    }

    @Test
    fun `only video or muxed media chunks count as decoder input`() {
        assertThat(isVideoInputLoad(C.DATA_TYPE_MEDIA, C.TRACK_TYPE_DEFAULT)).isTrue()
        assertThat(isVideoInputLoad(C.DATA_TYPE_MEDIA, C.TRACK_TYPE_VIDEO)).isTrue()
        assertThat(isVideoInputLoad(C.DATA_TYPE_MEDIA, C.TRACK_TYPE_UNKNOWN)).isTrue()
        assertThat(isVideoInputLoad(C.DATA_TYPE_MEDIA, C.TRACK_TYPE_AUDIO)).isFalse()
        assertThat(isVideoInputLoad(C.DATA_TYPE_MEDIA, C.TRACK_TYPE_TEXT)).isFalse()
        assertThat(isVideoInputLoad(C.DATA_TYPE_MANIFEST, C.TRACK_TYPE_UNKNOWN)).isFalse()
        assertThat(isVideoInputLoad(C.DATA_TYPE_MEDIA_INITIALIZATION, C.TRACK_TYPE_VIDEO)).isFalse()
    }

    private fun starvedBuffering(detector: VideoStallDetector, bufferMs: Long): Boolean =
        detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, bufferMs,
            playWhenReady = true, recoverBufferingStalls = true
        )

    private fun retryPausedBuffering(detector: VideoStallDetector, bufferMs: Long): Boolean =
        detector.shouldReportStall(
            PlaybackState.BUFFERING, false, true, 500L, bufferMs,
            playWhenReady = true, recoverBufferingStalls = false
        )

    private fun detector() = VideoStallDetector(
        nowMs = { nowMs },
        initialGraceMs = 5_000L,
        stallThresholdMs = 4_000L,
        bufferingStallThresholdMs = 4_000L,
        minPositionAdvanceMs = 1_000L
    )
}
