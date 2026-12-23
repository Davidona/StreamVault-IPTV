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

    @Test
    fun republishOnVisibilityChange_survivesUpstreamFlowErrorAndResubscribes() = runTest {
        var subscriptions = 0
        var reported = 0
        var republishes = 0
        val upstream = flow {
            subscriptions++
            emit(subscriptions)
            if (subscriptions == 1) {
                emit(100)
                kotlinx.coroutines.delay(100L)
                error("room restore")
            }
        }
        republishOnVisibilityChange(upstream, 10L, onFailure = { reported++ }, restartDelayMs = 50L) {
            republishes++
        }
        assertThat(subscriptions).isEqualTo(2)
        assertThat(reported).isEqualTo(1)
        // First subscription: initial state dropped, one change republished. Resubscribe: the
        // initial state republishes so a change missed during the outage is not lost.
        assertThat(republishes).isEqualTo(2)
    }

    @Test
    fun republishOnVisibilityChange_givesUpAfterRepeatedUpstreamFailures() = runTest {
        var subscriptions = 0
        republishOnVisibilityChange(
            flow<Int> { subscriptions++; error("always") },
            10L,
            onFailure = {},
            restartDelayMs = 1L
        ) {}
        assertThat(subscriptions).isEqualTo(6)
    }

    @Test
    fun tvInputTargetProviderIds_followsPickedProviderChangesWithoutActiveChange() = runTest {
        val active = kotlinx.coroutines.flow.MutableStateFlow<Long?>(1L)
        val picked = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)
        val seen = mutableListOf<Long?>()
        val existing = kotlinx.coroutines.flow.MutableStateFlow(listOf(1L, 2L, 7L))
        val job = launch { tvInputTargetProviderIds(active, picked, existing).collect { seen += it } }
        runCurrent()
        picked.value = 7L
        runCurrent()
        picked.value = null
        runCurrent()
        active.value = 2L
        runCurrent()
        picked.value = 7L
        runCurrent()
        // Deleting the picked provider goes back to the active one.
        existing.value = listOf(1L, 2L)
        runCurrent()
        job.cancel()
        assertThat(seen).containsExactly(1L, 7L, 1L, 2L, 7L, 2L).inOrder()
    }
}
