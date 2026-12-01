package com.streamvault.data.local

import androidx.room.Room
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesBrowseEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** "Recent Activity" (LibrarySortBy.WATCH_COUNT) means last watched first, never watched last. */
@RunWith(RobolectricTestRunner::class)
class RecentActivitySortDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(id = PROVIDER, name = "Synthetic", type = ProviderType.M3U, serverUrl = "https://example.org")
            )
        }
    }

    @After
    fun close() {
        database.close()
    }

    private fun movie(id: Long, name: String, lastWatchedAt: Long, watchCount: Int) = MovieEntity(
        id = id,
        streamId = id,
        name = name,
        providerId = PROVIDER,
        categoryId = CATEGORY,
        lastWatchedAt = lastWatchedAt,
        watchCount = watchCount
    )

    @Test
    fun movieWatchedYesterdayOnceRanksAboveMovieWatchedLastMonthTenTimes() = runBlocking {
        database.movieDao().insertAll(
            listOf(
                movie(1, "Alpha last month", lastWatchedAt = NOW - 30 * DAY, watchCount = 10),
                movie(2, "Bravo yesterday", lastWatchedAt = NOW - DAY, watchCount = 1)
            )
        )
        val dao = database.movieDao()

        val expected = listOf(2L, 1L)
        assertEquals(expected, dao.getByRecentActivityProviderPage(PROVIDER, 10, 0).first().map { it.id })
        assertEquals(expected, dao.getByRecentActivityCategoryPage(PROVIDER, CATEGORY, 10, 0).first().map { it.id })
        assertEquals(expected, dao.getByRecentActivityProviderCursorPage(PROVIDER, 10).map { it.id })
        assertEquals(expected, dao.getByRecentActivityCategoryCursorPage(PROVIDER, CATEGORY, 10).map { it.id })
    }

    @Test
    fun neverWatchedMoviesComeLastOrderedByName() = runBlocking {
        database.movieDao().insertAll(
            listOf(
                movie(1, "Alpha never", lastWatchedAt = 0L, watchCount = 0),
                movie(2, "Bravo watched", lastWatchedAt = NOW - 30 * DAY, watchCount = 1),
                movie(3, "Charlie never", lastWatchedAt = 0L, watchCount = 0),
                movie(4, "Delta watched", lastWatchedAt = NOW - DAY, watchCount = 1)
            )
        )

        assertEquals(
            listOf(4L, 2L, 1L, 3L),
            database.movieDao().getByRecentActivityProviderPage(PROVIDER, 10, 0).first().map { it.id }
        )
    }

    @Test
    fun movieCursorPagingWithEqualLastWatchedAtReturnsEveryItemOnce() = runBlocking {
        database.movieDao().insertAll(
            listOf(
                movie(1, "Same", lastWatchedAt = NOW, watchCount = 1),
                movie(2, "Same", lastWatchedAt = NOW, watchCount = 4),
                movie(3, "Other", lastWatchedAt = NOW, watchCount = 2),
                movie(4, "Newest", lastWatchedAt = NOW + DAY, watchCount = 1),
                movie(5, "Never", lastWatchedAt = 0L, watchCount = 0)
            )
        )
        val dao = database.movieDao()
        val expected = listOf(4L, 3L, 1L, 2L, 5L)

        val providerIds = pageAll(
            first = { dao.getByRecentActivityProviderCursorPage(PROVIDER, PAGE) },
            after = { last -> dao.getByRecentActivityProviderCursorPageAfter(PROVIDER, last.lastWatchedAt, last.name, last.id, PAGE) }
        ).map { it.id }
        val categoryIds = pageAll(
            first = { dao.getByRecentActivityCategoryCursorPage(PROVIDER, CATEGORY, PAGE) },
            after = { last ->
                dao.getByRecentActivityCategoryCursorPageAfter(PROVIDER, CATEGORY, last.lastWatchedAt, last.name, last.id, PAGE)
            }
        ).map { it.id }

        assertEquals(expected, providerIds)
        assertEquals(expected, categoryIds)
    }

    private suspend fun insertSeriesWithEpisodeHistory(seriesId: Long, name: String, lastWatchedAt: Long?, watchCount: Int) {
        database.seriesDao().insertAll(
            listOf(Series(id = seriesId, seriesId = seriesId, providerId = PROVIDER, categoryId = CATEGORY, name = name).toEntity())
        )
        val episodeId = seriesId * 100
        database.episodeDao().insertAll(
            listOf(
                Episode(
                    id = episodeId,
                    title = "$name E1",
                    providerId = PROVIDER,
                    seriesId = seriesId,
                    seasonNumber = 1,
                    episodeNumber = 1
                ).toEntity()
            )
        )
        if (lastWatchedAt != null) {
            database.playbackHistoryDao().insertOrUpdate(
                PlaybackHistoryEntity(
                    contentId = episodeId,
                    contentType = ContentType.SERIES_EPISODE,
                    providerId = PROVIDER,
                    lastWatchedAt = lastWatchedAt,
                    watchCount = watchCount,
                    seriesId = seriesId,
                    seasonNumber = 1,
                    episodeNumber = 1
                )
            )
        }
    }

    @Test
    fun seriesOrderByMostRecentEpisodeWatchWithNeverWatchedLast() = runBlocking {
        insertSeriesWithEpisodeHistory(1, "Alpha never", lastWatchedAt = null, watchCount = 0)
        insertSeriesWithEpisodeHistory(2, "Bravo last month", lastWatchedAt = NOW - 30 * DAY, watchCount = 10)
        insertSeriesWithEpisodeHistory(3, "Charlie yesterday", lastWatchedAt = NOW - DAY, watchCount = 1)
        val dao = database.seriesDao()

        val expected = listOf(3L, 2L, 1L)
        assertEquals(expected, dao.getByRecentActivityProviderPage(PROVIDER, 10, 0).first().map { it.id })
        assertEquals(expected, dao.getByRecentActivityCategoryPage(PROVIDER, CATEGORY, 10, 0).first().map { it.id })
        assertEquals(expected, dao.getByRecentActivityProviderCursorPage(PROVIDER, 10).map { it.id })
    }

    @Test
    fun seriesCursorPagingWithEqualLastWatchedAtReturnsEveryItemOnce() = runBlocking {
        insertSeriesWithEpisodeHistory(1, "Same", lastWatchedAt = NOW, watchCount = 1)
        insertSeriesWithEpisodeHistory(2, "Same", lastWatchedAt = NOW, watchCount = 5)
        insertSeriesWithEpisodeHistory(3, "Other", lastWatchedAt = NOW, watchCount = 2)
        insertSeriesWithEpisodeHistory(4, "Never", lastWatchedAt = null, watchCount = 0)
        val dao = database.seriesDao()
        val history = database.playbackHistoryDao().getAllSync()
        fun lastWatchedAtOf(series: SeriesBrowseEntity): Long =
            history.filter { it.seriesId == series.id }.maxOfOrNull { it.lastWatchedAt } ?: 0L

        val ids = pageAll(
            first = { dao.getByRecentActivityProviderCursorPage(PROVIDER, PAGE) },
            after = { last ->
                dao.getByRecentActivityProviderCursorPageAfter(PROVIDER, lastWatchedAtOf(last), last.name, last.id, PAGE)
            }
        ).map { it.id }

        assertEquals(listOf(3L, 1L, 2L, 4L), ids)
    }

    private suspend fun <T> pageAll(first: suspend () -> List<T>, after: suspend (T) -> List<T>): List<T> {
        val collected = mutableListOf<T>()
        var page = first()
        var pages = 0
        while (page.isNotEmpty()) {
            collected += page
            check(++pages < 20) { "paging did not terminate" }
            if (page.size < PAGE) break
            page = after(page.last())
        }
        return collected
    }

    private companion object {
        const val PROVIDER = 1L
        const val CATEGORY = 7L
        const val PAGE = 2
        const val DAY = 86_400_000L
        const val NOW = 1_800_000_000_000L
    }
}
