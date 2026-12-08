package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerEpgCoordinatorTest {

    @Test
    fun `request publishes local programs and cancellation stops refresh`() = runTest {
        val epgRepository = mock<EpgRepository>()
        val providerRepository = mock<ProviderRepository>()
        val program = Program(channelId = "epg-1", title = "Now", startTime = 1L, endTime = 2L)
        whenever(
            epgRepository.getResolvedProgramsForPlaybackChannel(
                providerId = eq(7L),
                internalChannelId = eq(42L),
                epgChannelId = eq("epg-1"),
                streamId = eq(99L),
                startTime = org.mockito.kotlin.any(),
                endTime = org.mockito.kotlin.any()
            )
        ).thenReturn(listOf(program))
        val coordinator = PlayerEpgCoordinator(epgRepository, providerRepository)
        val received = mutableListOf<List<Program>>()

        coordinator.request(
            scope = this,
            sessionId = 1L,
            requestKey = EpgRequestKey(7L, 42L, "epg-1", 99L),
            onPrograms = { programs, _ -> received += programs },
            onClear = {}
        )
        runCurrent()
        coordinator.cancel()

        assertThat(received).containsExactly(listOf(program))
    }

    @Test
    fun `empty local guide falls back to provider-native programs`() = runTest {
        val epgRepository = mock<EpgRepository>()
        val providerRepository = mock<ProviderRepository>()
        val program = Program(channelId = "epg-1", title = "Remote", startTime = 3L, endTime = 4L)
        whenever(
            epgRepository.getResolvedProgramsForPlaybackChannel(
                providerId = eq(7L),
                internalChannelId = eq(42L),
                epgChannelId = eq("epg-1"),
                streamId = eq(99L),
                startTime = org.mockito.kotlin.any(),
                endTime = org.mockito.kotlin.any()
            )
        ).thenReturn(emptyList())
        whenever(
            providerRepository.getProgramsForLiveStream(
                providerId = 7L,
                streamId = 99L,
                epgChannelId = "epg-1",
                limit = 12
            )
        ).thenReturn(Result.Success(listOf(program)))
        val coordinator = PlayerEpgCoordinator(epgRepository, providerRepository)
        val received = mutableListOf<List<Program>>()

        coordinator.request(
            scope = this,
            sessionId = 1L,
            requestKey = EpgRequestKey(7L, 42L, "epg-1", 99L),
            onPrograms = { programs, _ -> received += programs },
            onClear = {}
        )
        runCurrent()
        coordinator.cancel()

        assertThat(received).containsExactly(listOf(program))
    }

    @Test
    fun `same request key from a newer session rejects stale results`() = runTest {
        val firstRequestStarted = CompletableDeferred<Unit>()
        val releaseFirstRequest = CompletableDeferred<Unit>()
        val providerRepository = mock<ProviderRepository>()
        val staleProgram = Program(channelId = "epg-1", title = "Stale", startTime = 1L, endTime = 2L)
        val currentProgram = Program(channelId = "epg-1", title = "Current", startTime = 3L, endTime = 4L)
        val epgRepository = object : EpgRepository {
            private var requestCount = 0

            override suspend fun getResolvedProgramsForPlaybackChannel(
                providerId: Long,
                internalChannelId: Long,
                epgChannelId: String?,
                streamId: Long,
                startTime: Long,
                endTime: Long
            ): List<Program> {
                return if (requestCount++ == 0) {
                    firstRequestStarted.complete(Unit)
                    withContext(NonCancellable) { releaseFirstRequest.await() }
                    listOf(staleProgram)
                } else {
                    listOf(currentProgram)
                }
            }

            override fun getProgramsForChannel(
                providerId: Long,
                channelId: String,
                startTime: Long,
                endTime: Long
            ): Flow<List<Program>> = emptyFlow()

            override fun getProgramsForChannels(
                providerId: Long,
                channelIds: List<String>,
                startTime: Long,
                endTime: Long
            ): Flow<Map<String, List<Program>>> = emptyFlow()

            override suspend fun getProgramsForChannelsSnapshot(
                providerId: Long,
                channelIds: List<String>,
                startTime: Long,
                endTime: Long
            ): Map<String, List<Program>> = emptyMap()

            override fun getProgramsByCategory(
                providerId: Long,
                categoryId: Long,
                startTime: Long,
                endTime: Long
            ): Flow<List<Program>> = emptyFlow()

            override fun searchPrograms(
                providerId: Long,
                query: String,
                startTime: Long,
                endTime: Long,
                categoryId: Long?,
                limit: Int
            ): Flow<List<Program>> = emptyFlow()

            override fun getNowPlaying(providerId: Long, channelId: String): Flow<Program?> = flowOf(null)

            override fun getNowPlayingForChannels(
                providerId: Long,
                channelIds: List<String>
            ): Flow<Map<String, Program?>> = flowOf(emptyMap())

            override suspend fun getNowPlayingForChannelsSnapshot(
                providerId: Long,
                channelIds: List<String>
            ): Map<String, Program?> = emptyMap()

            override fun getNowAndNext(providerId: Long, channelId: String): Flow<Pair<Program?, Program?>> =
                flowOf(null to null)

            override suspend fun refreshEpg(providerId: Long, epgUrl: String): Result<Unit> = Result.Success(Unit)

            override suspend fun clearOldPrograms(beforeTime: Long) = Unit

            override fun onProviderDeleted(providerId: Long) = Unit

            override suspend fun getResolvedProgramsForChannels(
                providerId: Long,
                channelIds: List<Long>,
                startTime: Long,
                endTime: Long
            ): Map<String, List<Program>> = emptyMap()
        }
        val coordinator = PlayerEpgCoordinator(epgRepository, providerRepository)
        val received = mutableListOf<List<Program>>()
        val requestKey = EpgRequestKey(7L, 42L, "epg-1", 99L)

        coordinator.request(
            scope = this,
            sessionId = 1L,
            requestKey = requestKey,
            onPrograms = { programs, _ -> received += programs },
            onClear = {}
        )
        runCurrent()
        firstRequestStarted.await()

        coordinator.request(
            scope = this,
            sessionId = 2L,
            requestKey = requestKey,
            onPrograms = { programs, _ -> received += programs },
            onClear = {}
        )
        runCurrent()
        releaseFirstRequest.complete(Unit)
        runCurrent()
        coordinator.cancel()

        assertThat(received).containsExactly(listOf(currentProgram))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerEpgCoordinatorRemoteCacheTest {
    private val key = EpgRequestKey(7L, 42L, "epg-1", 99L)

    private suspend fun fixture(
        remote: Result<List<Program>>
    ): Triple<EpgRepository, ProviderRepository, Unit> {
        val epg = mock<EpgRepository>()
        val provider = mock<ProviderRepository>()
        whenever(
            epg.getResolvedProgramsForPlaybackChannel(
                providerId = org.mockito.kotlin.any(),
                internalChannelId = org.mockito.kotlin.any(),
                epgChannelId = org.mockito.kotlin.anyOrNull(),
                streamId = org.mockito.kotlin.any(),
                startTime = org.mockito.kotlin.any(),
                endTime = org.mockito.kotlin.any()
            )
        ).thenReturn(emptyList())
        whenever(
            provider.getProgramsForLiveStream(
                providerId = org.mockito.kotlin.any(),
                streamId = org.mockito.kotlin.any(),
                epgChannelId = org.mockito.kotlin.anyOrNull(),
                limit = org.mockito.kotlin.any()
            )
        ).thenReturn(remote)
        return Triple(epg, provider, Unit)
    }

    private fun remoteCalls(provider: ProviderRepository, times: Int) = kotlinx.coroutines.runBlocking {
        org.mockito.kotlin.verify(provider, org.mockito.kotlin.times(times)).getProgramsForLiveStream(
            providerId = org.mockito.kotlin.any(),
            streamId = org.mockito.kotlin.any(),
            epgChannelId = org.mockito.kotlin.anyOrNull(),
            limit = org.mockito.kotlin.any()
        )
    }

    @Test
    fun `empty remote result is negative cached and backs off`() = runTest {
        val (epg, provider, _) = fixture(Result.Success(emptyList()))
        var now = 1_000_000L
        val coordinator = PlayerEpgCoordinator(epg, provider) { now }
        coordinator.request(this, 1L, key, { _, _ -> }, {})
        runCurrent()
        remoteCalls(provider, 1)

        // Many 30s passes within the 10 minute window: no further remote calls.
        repeat(15) { now += 30_000L; testScheduler.advanceTimeBy(30_000L); runCurrent() }
        remoteCalls(provider, 1)

        // After 10+ minutes it retries once, then the backoff doubles.
        now += 5 * 60_000L; testScheduler.advanceTimeBy(30_000L); runCurrent()
        remoteCalls(provider, 2)
        now += 15 * 60_000L; testScheduler.advanceTimeBy(30_000L); runCurrent()
        remoteCalls(provider, 2)
        coordinator.cancel()
    }

    @Test
    fun `remote programs refresh only near end of current programme`() = runTest {
        var now = 10_000_000L
        val program = Program(channelId = "epg-1", title = "Now", startTime = now - 60_000L, endTime = now + 30 * 60_000L)
        val (epg, provider, _) = fixture(Result.Success(listOf(program)))
        val coordinator = PlayerEpgCoordinator(epg, provider) { now }
        val received = mutableListOf<List<Program>>()
        coordinator.request(this, 1L, key, { p, _ -> received += p }, {})
        runCurrent()
        repeat(10) { now += 30_000L; testScheduler.advanceTimeBy(30_000L); runCurrent() }
        remoteCalls(provider, 1)
        assertThat(received.size).isAtLeast(10)

        now = program.endTime - 30_000L
        testScheduler.advanceTimeBy(30_000L); runCurrent()
        remoteCalls(provider, 2)
        coordinator.cancel()
    }

    @Test
    fun `epg history days follows catch-up days within bounds`() {
        assertThat(epgHistoryDays(0)).isEqualTo(1)
        assertThat(epgHistoryDays(-3)).isEqualTo(1)
        assertThat(epgHistoryDays(3)).isEqualTo(3)
        assertThat(epgHistoryDays(365)).isEqualTo(14)
    }

    @Test
    fun `local guide query reaches back catch-up days`() = runTest {
        val (epg, provider, _) = fixture(Result.Success(emptyList()))
        val now = 100L * 24 * 60 * 60 * 1000L
        val coordinator = PlayerEpgCoordinator(epg, provider) { now }
        coordinator.request(this, 1L, EpgRequestKey(7L, 42L, "epg-1", 99L, catchUpDays = 5), { _, _ -> }, {})
        runCurrent()
        coordinator.cancel()

        org.mockito.kotlin.verify(epg).getResolvedProgramsForPlaybackChannel(
            providerId = eq(7L),
            internalChannelId = eq(42L),
            epgChannelId = eq("epg-1"),
            streamId = eq(99L),
            startTime = eq(now - 5L * 24 * 60 * 60 * 1000L),
            endTime = eq(now + 6L * 60 * 60 * 1000L)
        )
    }
}
