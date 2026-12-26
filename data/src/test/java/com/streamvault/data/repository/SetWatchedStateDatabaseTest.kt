package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.TmdbIdentityEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.WatchedTitles
import com.streamvault.domain.trakt.TraktHistoryMatch
import com.streamvault.domain.trakt.TraktMediaIdentity
import com.streamvault.domain.usecase.SetWatchedState
import com.streamvault.domain.usecase.isPlaybackFinished
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Marking by hand from the use case down to a real Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SetWatchedStateDatabaseTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var repository: PlaybackHistoryRepositoryImpl
    private lateinit var setWatched: SetWatchedState
    private val incognito = MutableStateFlow(false)

    private val series = Series(id = 7L, name = "Show", providerId = PROVIDER)

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Provider", type = ProviderType.XTREAM_CODES))
        val preferences = mock<PreferencesRepository> { on { isIncognitoMode } doReturn incognito }
        repository = PlaybackHistoryRepositoryImpl(
            dao = db.playbackHistoryDao(),
            preferencesRepository = preferences,
            movieDao = db.movieDao(),
            episodeDao = db.episodeDao(),
            transactionRunner = RoomDatabaseTransactionRunner(db),
            removalDao = db.playbackHistoryRemovalDao()
        )
        setWatched = SetWatchedState(repository)
    }

    @After
    fun tearDown() { db.close() }

    @Test
    fun `marking a movie finishes it and unmarking resets it`() = runTest {
        val movie = seedMovie(1L)
        assertThat(setWatched.markMovieWatched(movie).isSuccess).isTrue()

        val row = row(1L, ContentType.MOVIE)!!
        assertThat(row.watchedStatus).isEqualTo(PlaybackWatchedStatus.COMPLETED_MANUAL)
        assertThat(row.resumePositionMs).isEqualTo(6_000_000L)
        assertThat(db.movieDao().getById(1L)!!.watchProgress).isEqualTo(6_000_000L)

        assertThat(setWatched.markMovieUnwatched(movie, emptyList()).isSuccess).isTrue()
        assertThat(row(1L, ContentType.MOVIE)).isNull()
        assertThat(db.movieDao().getById(1L)!!.watchProgress).isEqualTo(0L)
        assertThat(repository.getHistoryRemovals(0L).map { it.remoteContentId }).containsExactly("1001")
    }

    @Test
    fun `an unmarked movie is not brought back by its old Trakt play but by a new one`() = runTest {
        val movie = seedMovie(1L)
        setWatched.markMovieWatched(movie)
        setWatched.markMovieUnwatched(movie, emptyList())

        val identity = TraktMediaIdentity.MovieId(603)
        val shell = PlaybackHistory(
            contentId = 1L, contentType = ContentType.MOVIE, providerId = PROVIDER, title = "Movie", streamUrl = ""
        )
        val old = TraktHistoryMatch(identity, System.currentTimeMillis() - 60_000L, 1)
        assertThat(repository.importTraktHistory(shell, identity, old).getOrNull()).isFalse()
        assertThat(row(1L, ContentType.MOVIE)).isNull()
        val new = TraktHistoryMatch(identity, System.currentTimeMillis() + 60_000L, 1)
        assertThat(repository.importTraktHistory(shell, identity, new).getOrNull()).isTrue()
    }

    @Test
    fun `unmarking a movie also clears finished copies but keeps a half watched one`() = runTest {
        val movie = seedMovie(1L, tmdbId = 603L)
        val version = seedMovie(2L, tmdbId = 603L)
        val copy = seedMovie(3L, tmdbId = 603L)
        val half = seedMovie(4L, tmdbId = 603L)
        setWatched.markMovieWatched(version)
        setWatched.markMovieWatched(copy)
        db.playbackHistoryDao().insertOrUpdate(
            playing(half.id, ContentType.MOVIE).copy(lastWatchedAt = 1_000L).toEntity()
        )
        assertThat(repository.getPlaybackHistory(1L, ContentType.MOVIE, PROVIDER)!!.isPlaybackFinished()).isTrue()

        setWatched.markMovieUnwatched(movie, listOf(1L, 2L))

        assertThat(row(2L, ContentType.MOVIE)).isNull()
        assertThat(row(3L, ContentType.MOVIE)).isNull()
        assertThat(row(4L, ContentType.MOVIE)).isNotNull()
        assertThat(repository.getPlaybackHistory(1L, ContentType.MOVIE, PROVIDER)!!.isPlaybackFinished()).isFalse()
    }

    @Test
    fun `marking a season keeps really played episodes and the position in another season`() = runTest {
        val season = seedEpisodes(season = 1, count = 3)
        val later = seedEpisodes(season = 3, count = 5).last()
        repository.markAsWatched(
            playing(season[0].id, ContentType.SERIES_EPISODE).copy(
                seriesId = 7L, seasonNumber = 1, episodeNumber = 1,
                watchedStatus = PlaybackWatchedStatus.COMPLETED_AUTO
            )
        )
        val playedAt = row(season[0].id)!!.lastWatchedAt
        // Not written to the database yet.
        repository.updateResumePosition(
            playing(later.id, ContentType.SERIES_EPISODE).copy(seriesId = 7L, seasonNumber = 3, episodeNumber = 5)
        )

        assertThat(setWatched.markEpisodesWatched(series, season).isSuccess).isTrue()

        assertThat(row(season[0].id)!!.watchedStatus).isEqualTo(PlaybackWatchedStatus.COMPLETED_AUTO)
        assertThat(row(season[0].id)!!.lastWatchedAt).isEqualTo(playedAt)
        assertThat(season.drop(1).map { row(it.id)!!.watchedStatus }.distinct())
            .containsExactly(PlaybackWatchedStatus.COMPLETED_MANUAL)
        val deciding = repository.getLatestEpisodeHistoryForSeries(PROVIDER, 7L)!!
        assertThat(deciding.contentId).isEqualTo(later.id)
        assertThat(deciding.isPlaybackFinished()).isFalse()
    }

    @Test
    fun `marking replaces a position that was not saved yet`() = runTest {
        val episode = seedEpisodes(season = 1, count = 1).single()
        repository.updateResumePosition(
            playing(episode.id, ContentType.SERIES_EPISODE).copy(seriesId = 7L, seasonNumber = 1, episodeNumber = 1)
        )
        setWatched.markEpisodesWatched(series, listOf(episode))
        repository.flushPendingProgress()
        assertThat(row(episode.id)!!.watchedStatus).isEqualTo(PlaybackWatchedStatus.COMPLETED_MANUAL)

        setWatched.markEpisodesUnwatched(series, listOf(episode))
        repository.flushPendingProgress()
        assertThat(row(episode.id)).isNull()
    }

    @Test
    fun `unmarking an episode also clears a row left under its number by an older id`() = runTest {
        val (first, second) = seedEpisodes(season = 1, count = 2)
        db.playbackHistoryDao().insertOrUpdate(
            playing(999L, ContentType.SERIES_EPISODE).copy(
                seriesId = 7L, seasonNumber = 1, episodeNumber = 1,
                watchedStatus = PlaybackWatchedStatus.COMPLETED_AUTO
            ).toEntity()
        )
        setWatched.markEpisodesWatched(series, listOf(second))

        setWatched.markEpisodesUnwatched(series, listOf(first))

        assertThat(row(999L)).isNull()
        assertThat(row(second.id)).isNotNull()
    }

    @Test
    fun `hundreds of marks do not push resume positions out of the synced rows`() = runTest {
        val half = seedMovie(1L)
        db.playbackHistoryDao().insertOrUpdate(
            playing(half.id, ContentType.MOVIE).copy(lastWatchedAt = 1_000L).toEntity()
        )
        val episodes = seedEpisodes(season = 1, count = 600)

        setWatched.markEpisodesWatched(series, episodes)

        val synced = repository.getSyncableHistory(500)
        assertThat(synced).hasSize(500)
        assertThat(synced.count { it.contentType == ContentType.MOVIE && it.contentId == 1L }).isEqualTo(1)
    }

    @Test
    fun `posters tick finished movies and series without an unfinished episode`() = runTest {
        val movie = seedMovie(1L)
        seedMovie(2L)
        val (first, second) = seedEpisodes(season = 1, count = 2)
        setWatched.markMovieWatched(movie)
        setWatched.markEpisodesWatched(series, listOf(first))
        assertThat(repository.observeWatchedTitles().first()).isEqualTo(WatchedTitles(movieIds = setOf(1L)))

        setWatched.markEpisodesWatched(series, listOf(second))
        assertThat(repository.observeWatchedTitles().first())
            .isEqualTo(WatchedTitles(movieIds = setOf(1L), seriesIds = setOf(7L)))

        setWatched.markMovieUnwatched(movie, emptyList())
        setWatched.markEpisodesUnwatched(series, listOf(first))
        assertThat(repository.observeWatchedTitles().first()).isEqualTo(WatchedTitles())
    }

    @Test
    fun `incognito marks nothing`() = runTest {
        incognito.value = true
        assertThat(setWatched.markMovieWatched(seedMovie(1L)).isSuccess).isTrue()
        assertThat(row(1L, ContentType.MOVIE)).isNull()
    }

    private suspend fun row(id: Long, type: ContentType = ContentType.SERIES_EPISODE) =
        db.playbackHistoryDao().get(id, type.name, PROVIDER)?.toDomain()

    private fun playing(id: Long, type: ContentType) = PlaybackHistory(
        contentId = id, contentType = type, providerId = PROVIDER, title = "T", streamUrl = "",
        resumePositionMs = 600_000L, totalDurationMs = 3_000_000L, lastWatchedAt = System.currentTimeMillis()
    )

    private suspend fun seedMovie(id: Long, tmdbId: Long? = null): Movie {
        if (tmdbId != null) db.tmdbIdentityDao().upsertAll(
            listOf(TmdbIdentityEntity(tmdbId, ContentType.MOVIE, canonicalProviderId = PROVIDER, firstSeenAt = 1L))
        )
        db.movieDao().insert(
            MovieEntity(id = id, streamId = 1000L + id, name = "Movie", providerId = PROVIDER, tmdbId = tmdbId)
        )
        return Movie(id = id, name = "Movie", providerId = PROVIDER, durationSeconds = 6_000, tmdbId = tmdbId)
    }

    private suspend fun seedEpisodes(season: Int, count: Int): List<Episode> {
        if (db.seriesDao().getById(7L) == null) {
            db.seriesDao().insert(SeriesEntity(id = 7L, seriesId = 70L, name = "Show", providerId = PROVIDER))
        }
        val episodes = (1..count).map { number ->
            Episode(
                id = season * 10_000L + number, title = "", episodeNumber = number, seasonNumber = season,
                durationSeconds = 3_000, seriesId = 7L, providerId = PROVIDER
            )
        }
        db.episodeDao().insertAll(episodes.map {
            EpisodeEntity(
                id = it.id, episodeId = it.id, title = "E", episodeNumber = it.episodeNumber,
                seasonNumber = season, seriesId = 7L, providerId = PROVIDER
            )
        })
        return episodes
    }

    private companion object {
        const val PROVIDER = 5L
    }
}
