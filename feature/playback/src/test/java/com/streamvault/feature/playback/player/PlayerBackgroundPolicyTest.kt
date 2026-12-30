package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlaybackState
import org.junit.Test

class PlayerBackgroundPolicyTest {
    @Test
    fun bufferingStreamIsResumedAfterBackground() {
        assertThat(shouldResumeAfterBackground(false, false, PlaybackState.BUFFERING)).isTrue()
    }

    @Test
    fun playingOrRetryingIsResumed() {
        assertThat(shouldResumeAfterBackground(true, false, PlaybackState.READY)).isTrue()
        assertThat(shouldResumeAfterBackground(false, true, PlaybackState.IDLE)).isTrue()
    }

    @Test
    fun serviceStaysWhileAShortAudioInterruptionHoldsPlayback() {
        assertThat(isBackgroundPlaybackStillNeeded(false, PlaybackState.READY, false, true)).isTrue()
        assertThat(isBackgroundPlaybackStillNeeded(false, PlaybackState.READY, false, false)).isFalse()
    }

    @Test
    fun userPausedStreamStaysPaused() {
        assertThat(shouldResumeAfterBackground(false, false, PlaybackState.READY)).isFalse()
    }

    @Test
    fun backgroundPlaybackSettingKeepsPlayingStreamRunning() {
        assertThat(shouldContinuePlaybackInBackground(true, true, false, PlaybackState.READY)).isTrue()
        assertThat(shouldContinuePlaybackInBackground(true, false, false, PlaybackState.BUFFERING)).isTrue()
        assertThat(shouldContinuePlaybackInBackground(true, false, true, PlaybackState.IDLE)).isTrue()
    }

    @Test
    fun backgroundPlaybackSettingOffStillPauses() {
        assertThat(shouldContinuePlaybackInBackground(false, true, false, PlaybackState.READY)).isFalse()
    }

    @Test
    fun backgroundPlaybackSettingDoesNotStartAPausedStream() {
        assertThat(shouldContinuePlaybackInBackground(true, false, false, PlaybackState.READY)).isFalse()
    }

    @Test
    fun progressIsSavedWhilePlayingOnScreenOrInTheBackground() {
        assertThat(shouldTrackPlaybackProgress(false, true, true)).isTrue()
        assertThat(shouldTrackPlaybackProgress(true, false, true)).isTrue()
    }

    @Test
    fun progressIsNotSavedWhenPausedOrHiddenWithoutBackgroundPlayback() {
        assertThat(shouldTrackPlaybackProgress(false, true, false)).isFalse()
        assertThat(shouldTrackPlaybackProgress(true, false, false)).isFalse()
        assertThat(shouldTrackPlaybackProgress(false, false, true)).isFalse()
    }

    @Test
    fun castEndedInBackgroundReloadsOnlyAStoppedPlayerStillOnScreen() {
        // An audio-converted cast stops the phone's player, so Play alone would do nothing.
        assertThat(shouldRestartAfterCastOnForeground(isScreenActive = true, engineHasMedia = false)).isTrue()
        assertThat(shouldRestartAfterCastOnForeground(isScreenActive = true, engineHasMedia = true)).isFalse()
        assertThat(shouldRestartAfterCastOnForeground(isScreenActive = false, engineHasMedia = false)).isFalse()
    }

    @Test
    fun flushDuringResolvingWindowIsNotAttributedToNewItem() {
        // prepare() reset readySideEffectsRequestVersion; the engine still holds the old media.
        assertThat(isEngineMediaForCurrentContent(null, 5L)).isFalse()
        assertThat(isEngineMediaForCurrentContent(4L, 5L)).isFalse()
    }

    @Test
    fun flushAfterPreparedMediaIsAllowed() {
        assertThat(isEngineMediaForCurrentContent(5L, 5L)).isTrue()
    }
}
