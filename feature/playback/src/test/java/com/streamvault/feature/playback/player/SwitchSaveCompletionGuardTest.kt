package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SwitchSaveCompletionGuardTest {

    private val completion = PersistedCompletion(requestVersion = 4L, positionMs = 2_500_000L)

    @Test
    fun `switching right after autoplay marked the episode watched skips the progress save`() {
        assertThat(isSwitchSaveCoveredByCompletion(completion, requestVersion = 4L, positionMs = 2_500_000L)).isTrue()
        assertThat(isSwitchSaveCoveredByCompletion(completion, requestVersion = 4L, positionMs = 2_510_000L)).isTrue()
    }

    @Test
    fun `a seek back after the watched mark saves progress again`() {
        assertThat(isSwitchSaveCoveredByCompletion(completion, requestVersion = 4L, positionMs = 600_000L)).isFalse()
    }

    @Test
    fun `an end well before the known duration is not the end of the item`() {
        assertThat(isEndedShortOfDuration(positionMs = 1_200_000L, durationMs = 7_200_000L)).isTrue()
        assertThat(isEndedShortOfDuration(positionMs = 7_199_000L, durationMs = 7_200_000L)).isFalse()
        assertThat(isEndedShortOfDuration(positionMs = 6_480_000L, durationMs = 7_200_000L)).isFalse()
    }

    @Test
    fun `an end without a known duration still counts`() {
        assertThat(isEndedShortOfDuration(positionMs = 1_200_000L, durationMs = 0L)).isFalse()
        assertThat(isEndedShortOfDuration(positionMs = 1_200_000L, durationMs = Long.MIN_VALUE + 1)).isFalse()
    }

    @Test
    fun `a completion saved for another item does not apply`() {
        assertThat(isSwitchSaveCoveredByCompletion(completion, requestVersion = 5L, positionMs = 2_500_000L)).isFalse()
        assertThat(isSwitchSaveCoveredByCompletion(null, requestVersion = 4L, positionMs = 2_500_000L)).isFalse()
    }
}
