package com.streamvault.data.local.dao

import androidx.room.Room
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ContinueWatchingCandidatesDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun close() = database.close()

    private fun row(id: Long, type: ContentType, at: Long, resume: Long = 0L, total: Long = 0L, provider: Long = 1L) =
        PlaybackHistoryEntity(
            contentId = id, contentType = type, providerId = provider, title = "t$id",
            resumePositionMs = resume, totalDurationMs = total, lastWatchedAt = at
        )

    @Test
    fun candidatesExcludeLiveAndFinishedMoviesAndKeepOrderingAndProviderScope() = runBlocking {
        listOf(1L, 2L, 3L).forEach {
            database.providerDao().insert(
                ProviderEntity(id = it, name = "p$it", type = ProviderType.M3U, serverUrl = "https://example.org/$it")
            )
        }
        database.movieDao().insertAll(
            listOf(1L to 1L, 2L to 1L, 3L to 1L, 4L to 1L, 5L to 2L, 6L to 3L).map { (id, provider) ->
                Movie(id = id, providerId = provider, name = "m$id").toEntity()
            }
        )
        val dao = database.playbackHistoryDao()
        (1L..50L).forEach { dao.insertOrUpdate(row(1_000 + it, ContentType.LIVE, at = 10_000 + it)) }
        dao.insertOrUpdate(row(1, ContentType.MOVIE, at = 900, resume = 30_000, total = 100_000))
        dao.insertOrUpdate(row(2, ContentType.MOVIE, at = 800, resume = 99_000, total = 100_000)) // finished
        dao.insertOrUpdate(row(3, ContentType.MOVIE, at = 700, resume = 95_500, total = 100_000)) // 95-96%: left to the use case
        dao.insertOrUpdate(row(4, ContentType.MOVIE, at = 600, resume = 0, total = 100_000))
        dao.insertOrUpdate(row(5, ContentType.MOVIE, at = 500, resume = 30_000, total = 100_000, provider = 2L))
        dao.insertOrUpdate(row(6, ContentType.MOVIE, at = 400, resume = 30_000, total = 100_000, provider = 3L))

        val both = dao.getContinueWatchingCandidates(setOf(1L, 2L), 100).first()
        assertEquals(listOf(1L, 3L, 4L, 5L), both.map { it.contentId })

        val one = dao.getContinueWatchingCandidates(setOf(1L), 100).first()
        assertEquals(listOf(1L, 3L, 4L), one.map { it.contentId })

        assertEquals(listOf(1L, 3L), dao.getContinueWatchingCandidates(setOf(1L), 2).first().map { it.contentId })
    }

    @Test
    fun inProgressMoviesLeaveOutTitlesMarkedWatched() = runBlocking {
        database.providerDao().insert(
            ProviderEntity(id = 1L, name = "p1", type = ProviderType.M3U, serverUrl = "https://example.org/1")
        )
        database.movieDao().insertAll((1L..2L).map { Movie(id = it, providerId = 1L, name = "m$it").toEntity() })
        val dao = database.playbackHistoryDao()
        dao.insertOrUpdate(row(1, ContentType.MOVIE, at = 900, resume = 40_000, total = 100_000))
        dao.insertOrUpdate(
            row(2, ContentType.MOVIE, at = 800, resume = 40_000, total = 100_000)
                .copy(watchedStatus = "COMPLETED_MANUAL")
        )

        assertEquals(listOf(1L), database.movieDao().getInProgressByProviderPage(1L, 10, 0).first().map { it.id })
        assertEquals(1, database.movieDao().getInProgressCountByProvider(1L).first())
    }

    @Test
    fun finishedEpisodesStayCandidatesSoTheirSeriesCardCanFollowThem() = runBlocking {
        database.providerDao().insert(
            ProviderEntity(id = 1L, name = "p1", type = ProviderType.M3U, serverUrl = "https://example.org/1")
        )
        val seriesId = database.seriesDao().insert(SeriesEntity(seriesId = 70L, name = "s", providerId = 1L))
        val dao = database.playbackHistoryDao()
        dao.insertOrUpdate(
            row(6, ContentType.SERIES_EPISODE, at = 900, resume = 100_000, total = 100_000).copy(seriesId = seriesId)
        )
        dao.insertOrUpdate(
            row(3, ContentType.SERIES_EPISODE, at = 800, resume = 40_000, total = 100_000).copy(seriesId = seriesId)
        )

        val candidates = dao.getContinueWatchingCandidates(setOf(1L), 100).first()

        assertEquals(listOf(6L, 3L), candidates.map { it.contentId })
    }

    @Test
    fun seriesWatchStateFollowsItsEpisodesAndIgnoresMoviesWithTheSameId() = runBlocking {
        database.providerDao().insert(
            ProviderEntity(id = 1L, name = "p1", type = ProviderType.M3U, serverUrl = "https://example.org/1")
        )
        // 1: one of two episodes finished. 2: both finished. 3: one stopped half way. 4: no episodes.
        database.seriesDao().insertAll((1L..4L).map { SeriesEntity(id = it, seriesId = it, name = "s$it", providerId = 1L) })
        database.episodeDao().insertAll(
            listOf(11L to 1L, 12L to 1L, 21L to 2L, 22L to 2L, 31L to 3L).map { (id, series) ->
                EpisodeEntity(
                    id = id, episodeId = id, title = "e$id", episodeNumber = (id % 10).toInt(), seasonNumber = 1,
                    seriesId = series, providerId = 1L
                )
            }
        )
        val dao = database.playbackHistoryDao()
        listOf(11L, 21L, 22L).forEach {
            dao.insertOrUpdate(row(it, ContentType.SERIES_EPISODE, at = it, resume = 99_000, total = 100_000))
        }
        dao.insertOrUpdate(row(31, ContentType.SERIES_EPISODE, at = 31, resume = 40_000, total = 100_000))
        dao.insertOrUpdate(row(4, ContentType.MOVIE, at = 40, resume = 40_000, total = 100_000))

        val ids = listOf(1L, 2L, 3L, 4L)
        assertEquals(listOf(3L), dao.getInProgressSeriesIds(ids))
        assertEquals(listOf(2L), dao.getFullyWatchedSeriesIds(ids))
    }
}
