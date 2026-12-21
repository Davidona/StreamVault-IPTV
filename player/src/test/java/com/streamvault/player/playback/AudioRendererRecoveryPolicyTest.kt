package com.streamvault.player.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRendererRecoveryPolicyTest {
    @Test fun duplicateCallbacksAndRepeatedFailuresAreBounded() {
        val policy = AudioRendererRecoveryPolicy()

        assertTrue(policy.shouldRecover("channel-a", 1_000L))
        assertFalse(policy.shouldRecover("channel-a", 1_001L))
        assertTrue(policy.shouldRecover("channel-a", 16_000L))
        assertFalse(policy.shouldRecover("channel-a", 32_000L))
    }

    @Test fun changingMediaOrResettingEngineRestoresBudget() {
        val policy = AudioRendererRecoveryPolicy(maxAttemptsPerMedia = 1)

        assertTrue(policy.shouldRecover("channel-a", 1_000L))
        assertFalse(policy.shouldRecover("channel-a", 20_000L))
        assertTrue(policy.shouldRecover("channel-b", 20_001L))
        policy.reset()
        assertTrue(policy.shouldRecover("channel-b", 20_002L))
    }

    @Test fun stablePlaybackRestoresBudgetForLongRunningLiveChannel() {
        val policy = AudioRendererRecoveryPolicy(maxAttemptsPerMedia = 1)

        assertTrue(policy.shouldRecover("channel-a", 1_000L))
        assertFalse(policy.shouldRecover("channel-a", 100_000L))
        assertTrue(policy.shouldRecover("channel-a", 301_000L))
    }

    @Test fun audioSinkErrorWithContinuingPlaybackDoesNotRecreate() {
        assertTrue(audioSinkPlaybackHealthy(true, isReady = true, isPlaying = true, positionDeltaMs = 3_900L))
        assertTrue(audioSinkPlaybackHealthy(false, isReady = false, isPlaying = false, positionDeltaMs = 0L))
    }

    @Test fun audioSinkErrorWithStalledPlaybackRecreates() {
        assertFalse(audioSinkPlaybackHealthy(true, isReady = true, isPlaying = true, positionDeltaMs = 0L))
        assertFalse(audioSinkPlaybackHealthy(true, isReady = false, isPlaying = false, positionDeltaMs = 4_000L))
        assertFalse(audioSinkPlaybackHealthy(true, isReady = true, isPlaying = false, positionDeltaMs = 4_000L))
    }

    @Test fun audioSinkStillFailingWhileVideoAdvancesRecreates() {
        assertTrue(
            audioSinkPlaybackHealthy(true, isReady = true, isPlaying = true, positionDeltaMs = 4_000L, sinkErrorsDuringCheck = 1)
        )
        assertFalse(
            audioSinkPlaybackHealthy(
                true,
                isReady = true,
                isPlaying = true,
                positionDeltaMs = 4_000L,
                sinkErrorsDuringCheck = AUDIO_SINK_PERSISTENT_ERROR_COUNT
            )
        )
    }
}
