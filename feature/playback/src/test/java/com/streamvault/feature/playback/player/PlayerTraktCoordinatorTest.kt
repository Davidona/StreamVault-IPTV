package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Series
import com.streamvault.domain.trakt.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.verify

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PlayerTraktCoordinatorTest {
    private val movie = TraktMediaIdentity.MovieId(603)
    private val next = TraktMediaIdentity.EpisodeId(1396, 2, 3)
    private val account = mock<TraktAccount>()
    private val state = MutableStateFlow(TraktAccountState(configured = true, connected = true))
    init { whenever(account.state).thenReturn(state) }

    @Test fun `failed start cannot create watched history on completion`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.FAILED
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 900, 1000)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.ENDED, 1000, 1000)
        runCurrent()
        coordinator.close()
        runCurrent()
        // The start is tried once more; it still fails, so no stop is sent.
        assertEquals(listOf(TraktScrobbleAction.START, TraktScrobbleAction.START), events.map { it.action })
    }

    @Test fun `a viewing whose start failed is scrobbled when it ends as watched`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return if (events.size == 1) TraktScrobbleOutcome.FAILED else TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.STOPPED, 900, 1000)
        runCurrent()
        assertEquals(
            listOf(TraktScrobbleAction.START, TraktScrobbleAction.START, TraktScrobbleAction.STOP),
            events.map { it.action },
        )
        assertEquals(PlayerTraktTrackingStatus.SENT, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `turning off scrobbling pauses an active Trakt session without stopping it`() = runTest {
        val scrobbling = MutableStateFlow(true)
        val preferences = object : TraktFeaturePreferences {
            override val scrobblingEnabled = scrobbling
            override suspend fun setScrobblingEnabled(enabled: Boolean) { scrobbling.value = enabled }
            override val historySyncEnabled = MutableStateFlow(true)
            override suspend fun setHistorySyncEnabled(enabled: Boolean) = Unit
        }
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, preferences, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 500, 1000)
        runCurrent()
        scrobbling.value = false
        runCurrent()

        assertEquals(listOf(TraktScrobbleAction.START, TraktScrobbleAction.PAUSE), events.map { it.action })
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        coordinator.close()
        runCurrent()
    }

    @Test fun `nothing is sent to Trakt while incognito is on`() = runTest {
        val preferences = object : TraktFeaturePreferences {
            override val scrobblingEnabled = MutableStateFlow(true)
            override suspend fun setScrobblingEnabled(enabled: Boolean) = Unit
            override val scrobblingAllowed = MutableStateFlow(false)
            override val historySyncEnabled = MutableStateFlow(true)
            override suspend fun setHistorySyncEnabled(enabled: Boolean) = Unit
        }
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, preferences, backgroundScope)
        // Reported before the preference has been collected, then again afterwards.
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 500, 1000)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.ENDED, 1000, 1000)
        runCurrent()

        assertTrue(events.isEmpty())
        coordinator.close()
        runCurrent()
    }

    @Test fun `saved account loads without first opening Trakt settings`() = runTest {
        state.value = state.value.copy(connected = false)
        whenever(account.load()).thenAnswer {
            state.value = state.value.copy(connected = true)
            Unit
        }
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        verify(account).load()
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        assertEquals(TraktScrobbleAction.START, events.single().action)
        coordinator.close()
    }

    @Test fun `unexpected tracking failure cannot kill worker or cause a retry loop`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                if (events.size == 1) throw java.io.IOException("synthetic failure")
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 200, 1000)
        runCurrent()
        assertEquals(1, events.size)
        coordinator.report(2, next, TraktPlaybackPhase.PLAYING, 300, 1000)
        runCurrent()
        assertEquals(2, events.size)
        assertEquals(next, events.last().media)
        assertEquals(TraktScrobbleAction.START, events.last().action)
        coordinator.close()
    }

    @Test fun `ticks do not queue writes and switch stops at last observed progress`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 10, 1000)
        runCurrent()
        repeat(500) { coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 900, 1000) }
        coordinator.report(2, next, TraktPlaybackPhase.PLAYING, 5, 1000)
        runCurrent()
        assertEquals(listOf(TraktScrobbleAction.START, TraktScrobbleAction.STOP, TraktScrobbleAction.START), events.map { it.action })
        assertEquals(90.0, events[1].progress, .001)
        coordinator.close()
        runCurrent()
        assertEquals(TraktScrobbleAction.STOP, events.last().action)
    }

    @Test fun `in flight request does not lose completion or start a stale intermediate item`() = runTest {
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                if (events.size == 1) release.await()
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.ENDED, 1000, 1000)
        coordinator.report(2, next, TraktPlaybackPhase.PLAYING, 900, 1000)
        coordinator.report(3, movie, TraktPlaybackPhase.PLAYING, 0, 1000)
        release.complete(Unit)
        runCurrent()
        assertEquals(100.0, events.first { it.action == TraktScrobbleAction.STOP }.progress, .001)
        assertFalse("Skipped start must not produce a stop/history write", events.any { it.media == next })
        assertEquals(movie, events.last().media)
        assertEquals(TraktScrobbleAction.START, events.last().action)
        coordinator.close()
    }

    @Test fun `account connection during playback starts fresh while stale session is rejected`() = runTest {
        state.value = state.value.copy(connected = false)
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(10, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        assertTrue(events.isEmpty())
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        state.value = state.value.copy(connected = true)
        coordinator.report(10, movie, TraktPlaybackPhase.PLAYING, 200, 1000)
        runCurrent()
        assertEquals(1, events.size)
        assertEquals(PlayerTraktTrackingStatus.TRACKING, coordinator.status.value)
        coordinator.report(9, next, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        assertEquals(1, events.size)
        coordinator.close()
    }

    @Test fun `disconnected movies and episodes never prompt for Trakt during playback`() = runTest {
        state.value = state.value.copy(connected = false)
        var sends = 0
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                sends++
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        listOf(movie, next).forEachIndexed { index, identity ->
            listOf(TraktPlaybackPhase.BUFFERING, TraktPlaybackPhase.PLAYING,
                TraktPlaybackPhase.PAUSED, TraktPlaybackPhase.ENDED).forEach { phase ->
                coordinator.report(index.toLong(), identity, phase, 500, 1000)
                runCurrent()
                assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
            }
        }
        coordinator.close()
        runCurrent()
        assertEquals(0, sends)
    }

    @Test fun `expired Trakt session stays hidden on subsequent playback ticks`() = runTest {
        var sends = 0
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                sends++
                return TraktScrobbleOutcome.DISCONNECTED
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 200, 1000)
        runCurrent()
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        assertEquals(1, sends)
        coordinator.close()
    }

    @Test fun `in flight tracking result stays hidden after account disconnects`() = runTest {
        val release = CompletableDeferred<Unit>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                release.await()
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        state.value = state.value.copy(connected = false)
        release.complete(Unit)
        runCurrent()
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 200, 1000)
        runCurrent()
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `visible status confirms accepted start and pause events`() = runTest {
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent) = TraktScrobbleOutcome.SENT
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)

        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        assertEquals(PlayerTraktTrackingStatus.TRACKING, coordinator.status.value)

        coordinator.report(1, movie, TraktPlaybackPhase.PAUSED, 400, 1000)
        runCurrent()
        assertEquals(PlayerTraktTrackingStatus.PAUSED, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `failed status stays visible and does not retry on position ticks`() = runTest {
        var sends = 0
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                sends++
                return TraktScrobbleOutcome.FAILED
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)

        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 500, 1000)
        runCurrent()

        assertEquals(1, sends)
        assertEquals(PlayerTraktTrackingStatus.FAILED, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `live playback explains unsupported tracking without sending a scrobble`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)

        coordinator.report(
            1,
            movie,
            TraktPlaybackPhase.PLAYING,
            100,
            1000,
            eligibility = TraktPlaybackEligibility.LIVE,
        )
        runCurrent()

        assertTrue(events.isEmpty())
        assertEquals(PlayerTraktTrackingStatus.NOT_SUPPORTED, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `start is sent when duration becomes available after playback starts`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val sender = object : TraktScrobbler {
            override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
                events += event
                return TraktScrobbleOutcome.SENT
            }
        }
        val coordinator = PlayerTraktCoordinator(account, sender, backgroundScope)

        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 0, 0)
        runCurrent()
        coordinator.report(1, movie, TraktPlaybackPhase.PLAYING, 100, 1000)
        runCurrent()

        assertEquals(listOf(TraktScrobbleAction.START), events.map { it.action })
        assertEquals(PlayerTraktTrackingStatus.TRACKING, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `an episode of a series without an id is tracked once title and year match`() = runTest {
        val events = mutableListOf<TraktScrobbleEvent>()
        val lookup = FakeLookup(1396L)
        val coordinator = coordinator(recorder(events), lookup)
        val pending = coordinator.episodeIdentity(untagged, episode(1))
        assertNull(pending.identity)
        coordinator.report(1, pending.identity, TraktPlaybackPhase.PLAYING, 100, 1000,
            isLookupPending = pending.isLookupPending)
        // Too early for "no match" while the lookup runs.
        assertEquals(PlayerTraktTrackingStatus.HIDDEN, coordinator.status.value)
        runCurrent()

        val found = coordinator.episodeIdentity(untagged, episode(1))
        coordinator.report(1, found.identity, TraktPlaybackPhase.PLAYING, 200, 1000)
        runCurrent()

        assertEquals(listOf("Show" to 2008), lookup.calls)
        assertEquals(listOf(TraktMediaIdentity.EpisodeId(1396, 1, 1)), events.map { it.media })
        assertEquals(PlayerTraktTrackingStatus.TRACKING, coordinator.status.value)
        coordinator.close()
    }

    @Test fun `a year in the title stands in for a missing release date`() = runTest {
        val lookup = FakeLookup(1396L)
        val coordinator = coordinator(recorder(mutableListOf()), lookup)
        coordinator.episodeIdentity(untagged.copy(name = "Show (2008)", releaseDate = null), episode(1))
        runCurrent()
        assertEquals(listOf("Show" to 2008), lookup.calls)
        coordinator.close()
    }

    @Test fun `a series without a known year is not looked up`() = runTest {
        val lookup = FakeLookup(1396L)
        val coordinator = coordinator(recorder(mutableListOf()), lookup)
        val result = coordinator.episodeIdentity(untagged.copy(releaseDate = null), episode(1))
        runCurrent()
        assertNull(result.identity)
        assertFalse(result.isLookupPending)
        assertTrue(lookup.calls.isEmpty())
        coordinator.close()
    }

    @Test fun `no title leaves the device without a connected account`() = runTest {
        state.value = state.value.copy(connected = false)
        val lookup = FakeLookup(1396L)
        val coordinator = coordinator(recorder(mutableListOf()), lookup)
        assertNull(coordinator.episodeIdentity(untagged, episode(1)).identity)
        runCurrent()
        assertTrue(lookup.calls.isEmpty())
        coordinator.close()
    }

    @Test fun `no title leaves the device while tracking is not allowed`() = runTest {
        val lookup = FakeLookup(1396L)
        val preferences = mock<TraktFeaturePreferences>()
        whenever(preferences.scrobblingAllowed).thenReturn(MutableStateFlow(false))
        val coordinator = PlayerTraktCoordinator(
            account, recorder(mutableListOf()), preferences, backgroundScope, lookup)
        coordinator.episodeIdentity(untagged, episode(1))
        runCurrent()
        coordinator.episodeIdentity(untagged, episode(1))
        runCurrent()
        assertTrue(lookup.calls.isEmpty())
        coordinator.close()
    }

    @Test fun `the next episode reuses the answer`() = runTest {
        val lookup = FakeLookup(1396L)
        val coordinator = coordinator(recorder(mutableListOf()), lookup)
        coordinator.episodeIdentity(untagged, episode(1))
        coordinator.episodeIdentity(untagged, episode(1))
        runCurrent()
        assertEquals(TraktMediaIdentity.EpisodeId(1396, 1, 2),
            coordinator.episodeIdentity(untagged, episode(2)).identity)
        runCurrent()
        assertEquals(1, lookup.calls.size)
        coordinator.close()
    }

    @Test fun `a late answer is not applied to the item switched to`() = runTest {
        val release = CompletableDeferred<Unit>()
        val lookup = FakeLookup(1396L) { release.await() }
        val coordinator = coordinator(recorder(mutableListOf()), lookup)
        coordinator.episodeIdentity(untagged, episode(1))
        runCurrent()
        val other = untagged.copy(id = 43, name = "Other", releaseDate = null)
        release.complete(Unit)
        runCurrent()
        assertNull(coordinator.episodeIdentity(other, episode(1).copy(seriesId = 43)).identity)
        coordinator.close()
    }

    @Test fun `a failed lookup is retried later and not on every tick`() = runTest {
        var failing = true
        var now = 0L
        val lookup = FakeLookup(1396L) { if (failing) throw java.io.IOException("offline") }
        val coordinator = coordinator(recorder(mutableListOf()), lookup)
        coordinator.clockMs = { now }
        coordinator.episodeIdentity(untagged, episode(1))
        runCurrent()
        failing = false
        now = 29_000
        assertTrue(coordinator.episodeIdentity(untagged, episode(1)).isLookupPending)
        runCurrent()
        assertEquals(1, lookup.calls.size)
        now = 30_000
        coordinator.episodeIdentity(untagged, episode(1))
        runCurrent()
        assertNotNull(coordinator.episodeIdentity(untagged, episode(1)).identity)
        assertEquals(2, lookup.calls.size)
        coordinator.close()
    }

    private val untagged = Series(id = 42, name = "Show", providerId = 7, releaseDate = "2008-01-20")

    private fun episode(number: Int) = Episode(id = number.toLong(), title = "E$number",
        seasonNumber = 1, episodeNumber = number, seriesId = 42, providerId = 7)

    private fun recorder(events: MutableList<TraktScrobbleEvent>) = object : TraktScrobbler {
        override suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome {
            events += event
            return TraktScrobbleOutcome.SENT
        }
    }

    private fun TestScope.coordinator(sender: TraktScrobbler, lookup: TraktShowLookup) =
        PlayerTraktCoordinator(account, sender, object : TraktFeaturePreferences {
            override val scrobblingEnabled = MutableStateFlow(true)
            override suspend fun setScrobblingEnabled(enabled: Boolean) = Unit
            override val historySyncEnabled = MutableStateFlow(true)
            override suspend fun setHistorySyncEnabled(enabled: Boolean) = Unit
        }, backgroundScope, lookup)

    private class FakeLookup(
        private val result: Long?,
        private val before: suspend () -> Unit = {},
    ) : TraktShowLookup {
        val calls = mutableListOf<Pair<String, Int>>()
        override suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long? =
            error("Playback must use the strict lookup")
        override suspend fun findShowForTracking(title: String, year: Int): Long? {
            calls += title to year
            before()
            return result
        }
    }
}
