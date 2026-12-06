package com.streamvault.app.tvinput

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TvInputChannelSyncManagerTest {

    @Test
    fun stableTvChannelKey_survivesChangedLocalProviderAndChannelIds() {
        val beforeProvider = LegacyProvider(
            id = 1,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "HTTPS://EXAMPLE.COM/",
            username = "user",
            password = "pass"
        )
        val afterProvider = beforeProvider.copy(id = 99, serverUrl = "https://example.com")
        val beforeChannel = Channel(id = 5, streamId = 42, name = "News", providerId = 1)
        val afterChannel = beforeChannel.copy(id = 500, providerId = 99)

        assertThat(stableTvChannelKey(beforeProvider, beforeChannel))
            .isEqualTo(stableTvChannelKey(afterProvider, afterChannel))
    }

    @Test
    fun shouldReplaceTvPrograms_preservesGuideWhenMappedChannelHasEmptySnapshot() {
        val channel = Channel(
            id = 1L,
            name = "News",
            providerId = 2L,
            epgChannelId = "news-hd"
        )

        assertThat(shouldReplaceTvPrograms(channel, emptyList())).isFalse()
    }

    @Test
    fun shouldReplaceTvPrograms_allowsReplacementWhenFreshProgramsExist() {
        val channel = Channel(
            id = 1L,
            name = "News",
            providerId = 2L,
            epgChannelId = "news-hd"
        )
        val programs = listOf(
            Program(
                channelId = "news-hd",
                title = "Morning News",
                startTime = 1_000L,
                endTime = 2_000L
            )
        )

        assertThat(shouldReplaceTvPrograms(channel, programs)).isTrue()
    }

    @Test
    fun shouldReplaceTvPrograms_allowsClearingWhenChannelHasNoGuideIdentity() {
        val channel = Channel(
            id = 1L,
            name = "No EPG",
            providerId = 2L,
            epgChannelId = null
        )

        assertThat(shouldReplaceTvPrograms(channel, emptyList())).isTrue()
    }

    @Test
    fun tvProgramChannelKey_recoversTheChannelKeyFromAProgramFingerprint() {
        val provider = LegacyProvider(
            id = 1,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user",
            password = "pass"
        )
        val channelKey = stableTvChannelKey(provider, Channel(id = 5, streamId = 42, name = "News", providerId = 1))

        assertThat(tvProgramChannelKey("$channelKey:1000:2000:abcdef")).isEqualTo(channelKey)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun republishOnVisibilityChange_skipsInitialStateAndDebouncesBursts() = runTest {
        val changes = MutableSharedFlow<Int>(replay = 1)
        var republishes = 0
        val job = launch { republishOnVisibilityChange(changes, 1_000L) { republishes++ } }
        runCurrent()

        changes.emit(0) // initial state: startup already published
        advanceTimeBy(5_000L)
        assertThat(republishes).isEqualTo(0)

        changes.emit(1)
        advanceTimeBy(400L)
        changes.emit(2)
        advanceTimeBy(400L)
        changes.emit(3)
        advanceUntilIdle()
        assertThat(republishes).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun republishOnVisibilityChange_survivesFailedRepublish() = runTest {
        var attempts = 0
        var reported = 0
        republishOnVisibilityChange(flow { emit(0); emit(1) }, 100L, onFailure = { reported++ }) {
            attempts++
            error("boom")
        }
        assertThat(attempts).isEqualTo(1)
        assertThat(reported).isEqualTo(1)
    }
}
