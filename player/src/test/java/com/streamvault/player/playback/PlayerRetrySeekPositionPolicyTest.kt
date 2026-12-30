package com.streamvault.player.playback

import androidx.media3.common.C
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import org.junit.Test

class PlayerRetrySeekPositionPolicyTest {

    @Test
    fun `network retry for an on-demand ts episode preserves current position`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.NETWORK,
            resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
            currentPositionMs = 2_400_000L,
            durationMs = C.TIME_UNSET,
            isCurrentMediaItemLive = false,
            playbackStarted = true,
            playbackContentKind = PlaybackContentKind.ON_DEMAND
        )

        assertThat(seekPosition).isEqualTo(2_400_000L)
    }

    @Test
    fun `network retry for a live ts channel does not preserve position`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.NETWORK,
            resolvedStreamType = ResolvedStreamType.MPEG_TS_LIVE,
            currentPositionMs = 2_400_000L,
            durationMs = C.TIME_UNSET,
            isCurrentMediaItemLive = false,
            playbackStarted = true,
            playbackContentKind = PlaybackContentKind.LIVE
        )

        assertThat(seekPosition).isNull()
    }

    @Test
    fun `on-demand ts and progressive preserve position on reprepare but live ts does not`() {
        assertThat(preservesPositionOnReprepare(ResolvedStreamType.MPEG_TS_LIVE, PlaybackContentKind.ON_DEMAND)).isTrue()
        assertThat(preservesPositionOnReprepare(ResolvedStreamType.PROGRESSIVE, PlaybackContentKind.UNKNOWN)).isTrue()
        assertThat(preservesPositionOnReprepare(ResolvedStreamType.MPEG_TS_LIVE, PlaybackContentKind.LIVE)).isFalse()
        assertThat(preservesPositionOnReprepare(ResolvedStreamType.MPEG_TS_LIVE, PlaybackContentKind.UNKNOWN)).isFalse()
    }

    @Test
    fun `a setting change keeps the position of on-demand media but not of live`() {
        fun position(type: ResolvedStreamType, kind: PlaybackContentKind) =
            resolveSettingChangeSeekPositionMs(90_000L, type, kind)

        assertThat(position(ResolvedStreamType.HLS, PlaybackContentKind.LIVE)).isNull()
        assertThat(position(ResolvedStreamType.MPEG_TS_LIVE, PlaybackContentKind.UNKNOWN)).isNull()
        assertThat(position(ResolvedStreamType.HLS, PlaybackContentKind.ON_DEMAND)).isEqualTo(90_000L)
        assertThat(position(ResolvedStreamType.HLS, PlaybackContentKind.CATCH_UP)).isEqualTo(90_000L)
        assertThat(position(ResolvedStreamType.HLS, PlaybackContentKind.TIMESHIFT_LOCAL)).isEqualTo(90_000L)
        assertThat(position(ResolvedStreamType.PROGRESSIVE, PlaybackContentKind.UNKNOWN)).isEqualTo(90_000L)
    }

    @Test
    fun `network retry for progressive movie preserves current position`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.NETWORK,
            resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
            currentPositionMs = 1_695_105L,
            durationMs = C.TIME_UNSET,
            isCurrentMediaItemLive = false,
            playbackStarted = true
        )

        assertThat(seekPosition).isEqualTo(1_695_105L)
    }

    @Test
    fun `startup retry for progressive movie does not preserve stuck resume position before first frame`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.NETWORK,
            resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
            currentPositionMs = 1_001_654L,
            durationMs = C.TIME_UNSET,
            isCurrentMediaItemLive = false,
            playbackStarted = false
        )

        assertThat(seekPosition).isNull()
    }

    @Test
    fun `network retry for finite hls movie preserves current position`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.NETWORK,
            resolvedStreamType = ResolvedStreamType.HLS,
            currentPositionMs = 1_695_105L,
            durationMs = 7_200_000L,
            isCurrentMediaItemLive = false,
            playbackStarted = true
        )

        assertThat(seekPosition).isEqualTo(1_695_105L)
    }

    @Test
    fun `network retry for live hls does not seek into the live window`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.NETWORK,
            resolvedStreamType = ResolvedStreamType.HLS,
            currentPositionMs = 1_695_105L,
            durationMs = 7_200_000L,
            isCurrentMediaItemLive = true,
            playbackStarted = true
        )

        assertThat(seekPosition).isNull()
    }

    @Test
    fun `live window retry does not preserve stale position`() {
        val seekPosition = resolveRetrySeekPositionMs(
            category = PlaybackErrorCategory.LIVE_WINDOW,
            resolvedStreamType = ResolvedStreamType.PROGRESSIVE,
            currentPositionMs = 1_695_105L,
            durationMs = 7_200_000L,
            isCurrentMediaItemLive = false,
            playbackStarted = true
        )

        assertThat(seekPosition).isNull()
    }

    @Test
    fun `ready movie playback after retry restores transient retry budget`() {
        val nextAttempt = resolveRetryAttemptAfterReady(
            currentAttempt = 1,
            playbackStarted = true
        )

        assertThat(nextAttempt).isEqualTo(0)
    }

    @Test
    fun `ready live playback after retry restores transient retry budget`() {
        val nextAttempt = resolveRetryAttemptAfterReady(
            currentAttempt = 1,
            playbackStarted = true
        )

        assertThat(nextAttempt).isEqualTo(0)
    }

    @Test
    fun `first frame after retry restores transient retry budget`() {
        val nextAttempt = resolveRetryAttemptAfterPlaybackStarted(currentAttempt = 1)

        assertThat(nextAttempt).isEqualTo(0)
    }

    @Test
    fun `whole source retry budget continues across changing error categories`() {
        assertThat(resolveNextAppSourceRetryAttempt(currentAttempt = 1)).isEqualTo(2)
    }

    @Test
    fun `first whole source retry starts at one`() {
        assertThat(resolveNextAppSourceRetryAttempt(currentAttempt = 0)).isEqualTo(1)
    }

    @Test
    fun `scheduled source retry is rejected after the source generation changes`() {
        assertThat(
            isScheduledAppSourceRetryCurrent(
                scheduledGeneration = 4L,
                currentGeneration = 5L,
                scheduledMediaId = "old-item",
                currentMediaId = "new-item",
                scheduledAttempt = 1,
                currentAttempt = 1
            )
        ).isFalse()
    }

    @Test
    fun `scheduled source retry remains valid only for its media item and attempt`() {
        assertThat(
            isScheduledAppSourceRetryCurrent(
                scheduledGeneration = 4L,
                currentGeneration = 4L,
                scheduledMediaId = "same-item",
                currentMediaId = "same-item",
                scheduledAttempt = 1,
                currentAttempt = 1
            )
        ).isTrue()
        assertThat(
            isScheduledAppSourceRetryCurrent(
                scheduledGeneration = 4L,
                currentGeneration = 4L,
                scheduledMediaId = "same-item",
                currentMediaId = "same-item",
                scheduledAttempt = 1,
                currentAttempt = 2
            )
        ).isFalse()
    }

    @Test
    fun `user seek during a pending retry replaces the captured stale position`() {
        assertThat(
            resolveScheduledRetrySeekPositionMs(
                category = PlaybackErrorCategory.NETWORK,
                plannedPositionMs = 120_000L,
                userSeekOverrideMs = 540_000L
            )
        ).isEqualTo(540_000L)
    }

    @Test
    fun `behind live window retry always uses the live default position`() {
        assertThat(
            resolveScheduledRetrySeekPositionMs(
                category = PlaybackErrorCategory.LIVE_WINDOW,
                plannedPositionMs = 120_000L,
                userSeekOverrideMs = 540_000L
            )
        ).isNull()
    }

    @Test
    fun `retry attempt is kept until playback has been stable for the window`() {
        org.junit.Assert.assertEquals(1, resolveRetryAttemptAfterStablePlayback(1, healthyForMs = 2_000L))
        org.junit.Assert.assertEquals(1, resolveRetryAttemptAfterStablePlayback(1, RETRY_STABILITY_WINDOW_MS - 1))
        org.junit.Assert.assertEquals(0, resolveRetryAttemptAfterStablePlayback(1, RETRY_STABILITY_WINDOW_MS))
        org.junit.Assert.assertEquals(0, resolveRetryAttemptAfterStablePlayback(0, 0L))
    }
}
