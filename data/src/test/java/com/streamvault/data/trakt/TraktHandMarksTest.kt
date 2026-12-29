package com.streamvault.data.trakt

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktMediaIdentity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class TraktHandMarksTest {
    private val sync = MutableStateFlow(true)
    private val remove = MutableStateFlow(true)
    private val incognito = MutableStateFlow(false)
    private var noted = emptySet<String>()
    private var syncs = 0
    private val movieRow = row(77L, ContentType.MOVIE)

    private fun row(id: Long, type: ContentType, seriesId: Long? = null) =
        PlaybackHistory(contentId = id, contentType = type, providerId = 5L, title = "", streamUrl = "", seriesId = seriesId)

    private suspend fun marks(connected: Boolean = true, username: String? = "viewer"): TraktHandMarks {
        val account = mock<TraktAccount>()
        whenever(account.state).thenReturn(
            MutableStateFlow(TraktAccountState(configured = true, connected = connected, username = username.takeIf { connected }))
        )
        val preferences = mock<PreferencesRepository>()
        whenever(preferences.historySyncEnabled).thenReturn(sync)
        whenever(preferences.removeUnmarkedEnabled).thenReturn(remove)
        whenever(preferences.isIncognitoMode).thenReturn(incognito)
        whenever(preferences.getLastTraktAccount()).thenReturn("viewer")
        whenever(preferences.getTraktPendingUnmarks("viewer")).thenAnswer { noted }
        whenever(preferences.updateTraktPendingUnmarks(any(), any(), any())).thenAnswer {
            noted = noted - it.getArgument<Set<String>>(2) + it.getArgument<Set<String>>(1)
        }
        val movies = mock<MovieDao>()
        whenever(movies.getByIdsSync(listOf(77L)))
            .thenReturn(listOf(Movie(id = 77L, name = "Movie", providerId = 5L, tmdbId = 603L).toEntity()))
        val series = mock<SeriesDao>()
        whenever(series.getByIdsSync(listOf(30L)))
            .thenReturn(listOf(Series(id = 30L, name = "Show", providerId = 5L, tmdbId = 1396L).toEntity()))
        val episodes = mock<EpisodeDao>()
        whenever(episodes.getEntitiesBySeriesSync(30L)).thenReturn((1..2).map {
            Episode(id = it.toLong(), title = "", seasonNumber = 1, episodeNumber = it, seriesId = 30L, providerId = 5L)
                .toEntity()
        })
        return TraktHandMarks(account, preferences, movies, series, episodes, syncSoon = { syncs++ },
            scope = TestScope(UnconfinedTestDispatcher()), now = { 1_000L })
    }

    @Test
    fun `unmarked titles are noted and a later mark takes the note back`() = runTest {
        val marks = marks()
        marks.onMarked(listOf(movieRow, row(2L, ContentType.SERIES_EPISODE, seriesId = 30L)), watched = false)
        assertThat(noted.map(TraktPendingUnmark::decode)).containsExactly(
            TraktPendingUnmark(TraktMediaIdentity.MovieId(603L), 1_000L),
            TraktPendingUnmark(TraktMediaIdentity.EpisodeId(1396L, 1, 2), 1_000L),
        )
        marks.onMarked(listOf(movieRow), watched = true)
        assertThat(noted.map { TraktPendingUnmark.decode(it)!!.media })
            .containsExactly(TraktMediaIdentity.EpisodeId(1396L, 1, 2))
        assertThat(syncs).isEqualTo(2)
    }

    @Test
    fun `offline since the start, the account of the last sync gets the note`() = runTest {
        marks(username = null).onMarked(listOf(movieRow), watched = false)
        assertThat(noted.map { TraktPendingUnmark.decode(it)!!.media }).containsExactly(TraktMediaIdentity.MovieId(603L))
        assertThat(syncs).isEqualTo(1)
    }

    @Test
    fun `with the setting off only watched marks reach Trakt`() = runTest {
        remove.value = false
        val marks = marks()
        marks.onMarked(listOf(movieRow), watched = false)
        assertThat(noted).isEmpty()
        assertThat(syncs).isEqualTo(0)
        marks.onMarked(listOf(movieRow), watched = true)
        assertThat(syncs).isEqualTo(1)
    }

    @Test
    fun `nothing happens without sync, without an account or in incognito`() = runTest {
        marks(connected = false).onMarked(listOf(movieRow), watched = true)
        sync.value = false
        marks().onMarked(listOf(movieRow), watched = true)
        sync.value = true
        incognito.value = true
        marks().onMarked(listOf(movieRow), watched = false)
        assertThat(syncs).isEqualTo(0)
        assertThat(noted).isEmpty()
    }
}
