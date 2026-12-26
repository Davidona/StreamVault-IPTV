package com.streamvault.data.trakt

import com.streamvault.data.local.dao.*
import com.streamvault.data.mapper.toEntity
import com.streamvault.domain.model.*
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.trakt.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*

class TraktHistorySyncServiceTest {
    private val account = mock<TraktAccount>()
    private val state = MutableStateFlow(TraktAccountState(configured = true, connected = true, username = "viewer"))
    private val source = mock<TraktHistorySource>()
    private val movies = mock<MovieDao>()
    private val series = mock<SeriesDao>()
    private val episodes = mock<EpisodeDao>()
    private val history = mock<PlaybackHistoryRepository>()
    private val identity = TraktMediaIdentity.MovieId(603)
    init {
        whenever(account.state).thenReturn(state)
        whenever(history.getRecentlyWatched(5001)).thenReturn(flowOf(emptyList()))
        runBlocking { whenever(history.isIncognitoModeEnabled()).thenReturn(false) }
    }
    private fun service() = TraktHistorySyncService(account, source, movies, series, episodes, history)
    private fun page(number: Int = 1, more: Boolean = false) = TraktHistoryResult.Success(
        TraktHistoryPage(listOf(TraktHistoryEntry(1, identity, 2000)), number, more))

    @Test fun `all pages stage before writes and duplicate history IDs are not extra plays`() = runBlocking {
        whenever(source.history(1)).thenReturn(page(1, true))
        whenever(source.history(2)).thenReturn(page(2))
        whenever(movies.getByTmdbIdsSync(listOf(603))).thenReturn(listOf(Movie(id = 10, providerId = 5, name = "Movie", tmdbId = 603).toEntity().copy(watchCount = 4)))
        whenever(history.importTraktHistory(any(), eq(identity), any())).thenReturn(Result.success(true))
        assertEquals(TraktHistorySyncResult.Success(1, 0, 0, 0), service().sync())
        val order = inOrder(source, history)
        order.verify(source).history(1)
        order.verify(source).history(2)
        order.verify(history).importTraktHistory(check { assertEquals(4, it.watchCount) }, eq(identity), check { assertEquals(1, it.playCount) })
        Unit
    }

    @Test fun `removing one provider's copy keeps the other copies from being imported`() = runBlocking {
        whenever(source.history(1)).thenReturn(page())
        whenever(movies.getByTmdbIdsSync(listOf(603))).thenReturn(listOf(
            Movie(id = 10, providerId = 5, name = "Movie", tmdbId = 603).toEntity(),
            Movie(id = 20, providerId = 6, name = "Movie", tmdbId = 603).toEntity()))
        whenever(history.wasRemovedFromHistorySince(any(), eq(2000L))).thenAnswer {
            Result.success((it.arguments[0] as PlaybackHistory).providerId == 5L)
        }
        assertEquals(TraktHistorySyncResult.Success(0, 2, 0, 0), service().sync())
        verify(history, never()).importTraktHistory(any(), any(), any())
        Unit
    }

    @Test fun `failed later page applies nothing`() = runBlocking {
        whenever(source.history(1)).thenReturn(page(1, true))
        whenever(source.history(2)).thenReturn(TraktHistoryResult.Failure(TraktMessage.NETWORK_ERROR))
        assertEquals(TraktHistorySyncResult.Failure(TraktSyncFailure.READ_FAILED), service().sync())
        verify(history).isIncognitoModeEnabled()
        verify(history, never()).importTraktHistory(any(), any(), any())
        verify(source, never()).upload(any(), any())
        verifyNoInteractions(movies, series, episodes)
    }

    @Test fun `sync imports all 100000 plays and accepts an empty final page`() = runBlocking {
        whenever(source.history(any())).thenAnswer {
            val number = it.getArgument<Int>(0)
            val entries = if (number <= 400) {
                List(250) { offset ->
                    val id = (number - 1) * 250L + offset + 1
                    TraktHistoryEntry(id, identity, id * 60_000L)
                }
            } else emptyList()
            TraktHistoryResult.Success(TraktHistoryPage(entries, number, hasMore = entries.isNotEmpty()))
        }
        whenever(movies.getByTmdbIdsSync(listOf(603))).thenReturn(
            listOf(Movie(id = 10, providerId = 5, name = "Movie", tmdbId = 603).toEntity()),
        )
        whenever(history.importTraktHistory(any(), eq(identity), any())).thenReturn(Result.success(true))

        assertEquals(TraktHistorySyncResult.Success(1, 0, 0, 0), service().sync())
        val order = inOrder(source, history)
        order.verify(source).history(401)
        order.verify(history).importTraktHistory(
            any(), eq(identity), eq(TraktHistoryMatch(identity, 6_000_000_000L, 100_000)),
        )
        verify(source, times(401)).history(any())
        Unit
    }

    @Test fun `read limit includes skipped rows and never applies a partial snapshot`() = runBlocking {
        whenever(source.history(any())).thenAnswer {
            val number = it.getArgument<Int>(0)
            val entries = listOf(TraktHistoryEntry(number.toLong(), identity, 2000))
            TraktHistoryResult.Success(TraktHistoryPage(entries, number, hasMore = number < 401, skippedEntries = 249))
        }

        assertEquals(TraktHistorySyncResult.Failure(TraktSyncFailure.READ_LIMIT), service().sync())
        verify(source, times(401)).history(any())
        verify(history).isIncognitoModeEnabled()
        verify(history, never()).importTraktHistory(any(), any(), any())
        verify(source, never()).upload(any(), any())
        verifyNoInteractions(movies, series, episodes)
    }

    @Test fun `account switch after reading aborts before catalog or history access`() = runBlocking {
        whenever(source.history(1)).thenAnswer {
            state.value = state.value.copy(username = "another-viewer")
            page()
        }
        assertEquals(TraktHistorySyncResult.Failure(TraktSyncFailure.ACCOUNT_CHANGED), service().sync())
        verify(history).isIncognitoModeEnabled()
        verify(history, never()).importTraktHistory(any(), any(), any())
        verifyNoInteractions(movies, series, episodes)
    }

    @Test fun `episodes match cached show IDs and exact ownership without provider network calls`() = runBlocking {
        val episodeIdentity = TraktMediaIdentity.EpisodeId(1396, 2, 3)
        whenever(source.history(1)).thenReturn(TraktHistoryResult.Success(
            TraktHistoryPage(listOf(TraktHistoryEntry(1, episodeIdentity, 2000)), 1, false)))
        whenever(series.getByTmdbIdsSync(listOf(1396))).thenReturn(listOf(Series(id = 42, name = "Show", tmdbId = 1396, providerId = 5).toEntity()))
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(listOf(
            Episode(id = 10, title = "Matched", seasonNumber = 2, episodeNumber = 3, seriesId = 42, providerId = 5).toEntity(),
            Episode(id = 11, title = "Wrong provider", seasonNumber = 2, episodeNumber = 3, seriesId = 42, providerId = 6).toEntity()))
        whenever(history.importTraktHistory(any(), eq(episodeIdentity), any())).thenReturn(Result.success(true))
        assertEquals(TraktHistorySyncResult.Success(1, 0, 0, 0), service().sync())
        verify(history).importTraktHistory(check { assertEquals(10L, it.contentId) }, eq(episodeIdentity), any())
        Unit
    }

    private val seen = TraktMediaIdentity.EpisodeId(1396, 2, 3)
    private fun show(id: Long = 42, tmdbId: Long? = 1396, provider: Long = 5) =
        Series(id = id, name = "Show", tmdbId = tmdbId, providerId = provider).toEntity()
    private fun episode(series: Long = 42, provider: Long = 5) = Episode(id = series * 10, title = "E", seasonNumber = 2,
        episodeNumber = 3, seriesId = series, providerId = provider).toEntity()
    private fun plays(vararg media: TraktMediaIdentity) = TraktHistoryResult.Success(TraktHistoryPage(
        media.mapIndexed { index, it -> TraktHistoryEntry(index + 1L, it, 2000) }, 1, false))

    @Test fun `sync tells unopened series apart from titles missing in the library`() = runBlocking {
        whenever(source.history(1)).thenReturn(
            plays(identity, seen, TraktMediaIdentity.EpisodeId(1396, 9, 9), TraktMediaIdentity.EpisodeId(7, 1, 1)))
        whenever(movies.getByTmdbIdsSync(any())).thenReturn(emptyList())
        whenever(series.getByTmdbIdsSync(any())).thenReturn(listOf(show()))
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(emptyList())
        assertEquals(TraktHistorySyncResult.Success(0, 0, 2, 0, awaitingEpisodes = 2), service().sync())

        // Once the episodes are loaded, one is marked and the one the provider lacks is really missing.
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(listOf(episode()))
        whenever(history.importTraktHistory(any(), any(), any())).thenReturn(Result.success(true))
        assertEquals(TraktHistorySyncResult.Success(1, 0, 3, 0), service().sync())
    }

    @Test fun `marks from a show matched by title are not reported as unsent`() = runBlocking {
        fun row(id: Long, watchedAt: Long) = PlaybackHistory(contentId = id, contentType = ContentType.SERIES_EPISODE,
            providerId = 5, title = "Show", streamUrl = "", lastWatchedAt = watchedAt, seriesId = 42, seasonNumber = 2,
            episodeNumber = 3, watchedStatus = PlaybackWatchedStatus.COMPLETED_AUTO)
        whenever(source.history(1)).thenReturn(plays(seen))
        whenever(series.getByTmdbIdsSync(any())).thenReturn(emptyList())
        whenever(series.getByIdsSync(listOf(42))).thenReturn(listOf(show(tmdbId = null)))
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(emptyList())
        whenever(history.getRecentlyWatched(5001)).thenReturn(flowOf(listOf(row(420, 2000), row(421, 3000))))
        assertEquals(TraktHistorySyncResult.Success(0, 0, 1, 0, notSent = 1), service().sync())
    }

    @Test fun `opening a show imports its plays and asks Trakt only once`() = runBlocking {
        whenever(source.showHistory(1396, 1)).thenReturn(plays(seen, TraktMediaIdentity.EpisodeId(7, 2, 3), identity))
        // The opened row has no number of its own: it was matched by its title.
        whenever(series.getByIdsSync(listOf(42))).thenReturn(listOf(show(tmdbId = null)))
        whenever(series.getByTmdbIdsSync(any())).thenReturn(emptyList())
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(listOf(episode()))
        whenever(history.importTraktHistory(any(), any(), any())).thenReturn(Result.success(true))
        val service = service()
        assertTrue(service.importShow(listOf(42), 1396))
        assertTrue(service.importShow(listOf(42), 1396))
        verify(source, times(1)).showHistory(any(), any())
        verify(history, times(2)).importTraktHistory(check { assertEquals(420L, it.contentId) }, eq(seen), any())
        verify(source, never()).upload(any(), any())
        Unit
    }

    @Test fun `opening a show does not bring back a copy removed at another provider`() = runBlocking {
        whenever(source.showHistory(1396, 1)).thenReturn(plays(seen))
        whenever(series.getByIdsSync(listOf(42))).thenReturn(listOf(show()))
        whenever(series.getByTmdbIdsSync(listOf(1396))).thenReturn(listOf(show(), show(id = 43, provider = 6)))
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(listOf(episode()))
        whenever(episodes.getEntitiesBySeriesSync(43)).thenReturn(listOf(episode(43, 6)))
        whenever(history.wasRemovedFromHistorySince(any(), any())).thenAnswer {
            Result.success((it.arguments[0] as PlaybackHistory).providerId == 6L)
        }
        assertTrue(service().importShow(listOf(42), 1396))
        verify(history, never()).importTraktHistory(any(), any(), any())
        Unit
    }

    @Test fun `opening a show with another number does not take its marks`() = runBlocking {
        whenever(source.showHistory(1396, 1)).thenReturn(plays(seen))
        whenever(series.getByIdsSync(listOf(42))).thenReturn(listOf(show(tmdbId = 555)))
        whenever(series.getByTmdbIdsSync(any())).thenReturn(emptyList())
        whenever(episodes.getEntitiesBySeriesSync(42)).thenReturn(listOf(episode()))
        assertFalse(service().importShow(listOf(42), 1396))
        verify(episodes).getEntitiesBySeriesSync(42)
        verify(history, never()).importTraktHistory(any(), any(), any())
        Unit
    }

    @Test fun `opening a show asks nothing when sync is off, incognito or signed out`() = runBlocking {
        val preferences = mock<com.streamvault.data.preferences.PreferencesRepository>()
        whenever(preferences.historySyncEnabled).thenReturn(flowOf(false))
        assertFalse(TraktHistorySyncService(account, source, movies, series, episodes, history, preferences)
            .importShow(listOf(42), 1396))
        whenever(history.isIncognitoModeEnabled()).thenReturn(true)
        assertFalse(service().importShow(listOf(42), 1396))
        whenever(history.isIncognitoModeEnabled()).thenReturn(false)
        state.value = TraktAccountState(configured = true)
        assertFalse(service().importShow(listOf(42), 1396))
        verify(source, never()).showHistory(any(), any())
        Unit
    }

    @Test fun `a failed show read is asked again at the next opening`() = runBlocking {
        whenever(source.showHistory(1396, 1)).thenReturn(TraktHistoryResult.Failure(TraktMessage.NETWORK_ERROR))
        val service = service()
        assertFalse(service.importShow(listOf(42), 1396))
        assertFalse(service.importShow(listOf(42), 1396))
        verify(source, times(2)).showHistory(1396, 1)
        Unit
    }
}
