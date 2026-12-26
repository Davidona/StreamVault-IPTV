package com.streamvault.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.MovieLibraryQuery
import com.streamvault.data.local.dao.SeriesLibraryQuery
import com.streamvault.data.local.dao.VodLibrarySelection
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs every library filter and sort on the SQLite of the device: old Android has a much older one. */
@RunWith(AndroidJUnit4::class)
class VodLibraryQueryTest {
    private lateinit var db: StreamVaultDatabase

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).build()
        runBlocking {
            db.providerDao().insert(
                ProviderEntity(id = 1L, name = "Synthetic", type = ProviderType.M3U)
            )
        }
    }

    @After
    fun closeDb() = db.close()

    private fun expected(filter: LibraryFilterType, unwatched: Int, all: Int) = when (filter) {
        LibraryFilterType.FAVORITES, LibraryFilterType.IN_PROGRESS -> 1
        LibraryFilterType.UNWATCHED -> unwatched
        else -> all
    }

    private fun selections() = LibraryFilterType.entries.flatMap { filter ->
        LibrarySortBy.entries.flatMap { sort ->
            listOf(5L, null).map { category ->
                VodLibrarySelection(1L, category, filter, sort, hideProtected = true, hiddenCategoryIds = setOf(6L))
            }
        }
    }

    @Test
    fun movies() = runBlocking {
        val dao = db.movieDao()
        dao.insertAll((1L..5L).map {
            MovieEntity(id = it, streamId = it, name = "Movie $it", providerId = 1L, categoryId = 5L, addedAt = it, rating = 1f)
        })
        watch(1L, ContentType.MOVIE, 10L)
        db.favoriteDao().insert(FavoriteEntity(providerId = 1L, contentId = 2L, contentType = ContentType.MOVIE))

        selections().forEach { selection ->
            val count = expected(selection.filter, unwatched = 4, all = 5)
            assertThat(dao.getLibraryRows(MovieLibraryQuery.page(selection, 10, 0))).hasSize(count)
            assertThat(dao.countLibraryRows(MovieLibraryQuery.count(selection))).isEqualTo(count)
            assertThat(dao.getLibraryGroupingRows(MovieLibraryQuery.groupingRows(selection))).hasSize(count)
        }
    }

    @Test
    fun series() = runBlocking {
        val dao = db.seriesDao()
        dao.insertAll((1L..5L).map {
            SeriesEntity(id = it, seriesId = it, name = "Series $it", providerId = 1L, categoryId = 5L, lastModified = it, rating = 1f)
        })
        db.episodeDao().insertAll(listOf(1L, 2L).map {
            EpisodeEntity(id = it, title = "E", episodeNumber = 1, seasonNumber = 1, seriesId = it, providerId = 1L)
        })
        watch(1L, ContentType.SERIES_EPISODE, 100L)
        watch(2L, ContentType.SERIES_EPISODE, 10L)
        db.favoriteDao().insert(FavoriteEntity(providerId = 1L, contentId = 3L, contentType = ContentType.SERIES))

        selections().forEach { selection ->
            val count = expected(selection.filter, unwatched = 4, all = 5)
            val rows = dao.getLibraryRows(SeriesLibraryQuery.page(selection, 10, 0))
            assertThat(rows).hasSize(count)
            assertThat(dao.countLibraryRows(SeriesLibraryQuery.count(selection))).isEqualTo(count)
            assertThat(dao.getLibraryGroupingRows(SeriesLibraryQuery.groupingRows(selection))).hasSize(count)
            if (selection.sortBy == LibrarySortBy.WATCH_COUNT && selection.filter == LibraryFilterType.ALL) {
                assertThat(rows.take(3).map { it.id }).containsExactly(2L, 1L, 3L).inOrder()
            }
        }
    }

    private suspend fun watch(contentId: Long, type: ContentType, resumeMs: Long) {
        db.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = contentId, contentType = type, providerId = 1L,
                resumePositionMs = resumeMs, totalDurationMs = 100L, lastWatchedAt = contentId
            )
        )
    }
}
