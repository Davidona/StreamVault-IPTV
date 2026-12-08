package com.streamvault.data.local.dao

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ParentInsertAndHistoryPageDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun close() = database.close()

    private fun provider(id: Long) =
        ProviderEntity(id = id, name = "p$id", type = ProviderType.M3U, isActive = false)

    @Test
    fun providerInsertConflictAbortsInsteadOfCascadeDeletingChildren() = runBlocking {
        database.providerDao().insert(provider(1L))
        database.movieDao().insertAll(listOf(Movie(id = 1L, providerId = 1L, name = "m").toEntity()))

        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { database.providerDao().insert(provider(1L).copy(name = "again")) }
        }

        assertEquals(1, database.movieDao().getByProviderSync(1L).size)
        assertEquals("p1", database.providerDao().getById(1L)?.name)
    }

    @Test
    fun providerUpdateNameKeepsSyncOwnedColumns() = runBlocking {
        database.providerDao().insert(
            provider(1L).copy(isActive = true, status = ProviderStatus.ACTIVE, lastSyncedAt = 77L)
        )

        database.providerDao().updateName(1L, "renamed")

        val stored = database.providerDao().getById(1L)!!
        assertEquals("renamed", stored.name)
        assertTrue(stored.isActive)
        assertEquals(ProviderStatus.ACTIVE, stored.status)
        assertEquals(77L, stored.lastSyncedAt)
    }

    @Test
    fun seriesInsertConflictAbortsAndKeepsEpisodes() = runBlocking {
        database.providerDao().insert(provider(1L))
        val seriesId = database.seriesDao().insert(SeriesEntity(name = "S", seriesId = 9L, providerId = 1L))
        database.episodeDao().insert(
            EpisodeEntity(episodeId = 1L, title = "e", seriesId = seriesId, providerId = 1L, seasonNumber = 1, episodeNumber = 1)
        )

        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { database.seriesDao().insert(SeriesEntity(name = "Other", seriesId = 9L, providerId = 1L)) }
        }

        assertEquals(1, database.episodeDao().getBySeriesSync(seriesId).size)
    }

    @Test
    fun virtualGroupInsertAlwaysCreatesNewRow() = runBlocking {
        database.providerDao().insert(provider(1L))
        val first = database.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = 1L, name = "A", contentType = ContentType.LIVE, identityKey = "a")
        )
        val second = database.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = 1L, name = "A", contentType = ContentType.LIVE, identityKey = "b")
        )
        assertTrue(first != second)
        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking {
                database.virtualGroupDao().insert(
                    VirtualGroupEntity(id = first, providerId = 1L, name = "dup", contentType = ContentType.LIVE, identityKey = "c")
                )
            }
        }
        Unit
    }

    @Test
    fun pagedHistoryExcludesOrphansLikeTheOtherRecentLists() = runBlocking {
        database.providerDao().insert(provider(1L))
        database.movieDao().insertAll(listOf(Movie(id = 1L, providerId = 1L, name = "m1").toEntity()))
        val dao = database.playbackHistoryDao()
        fun row(id: Long, at: Long) = PlaybackHistoryEntity(
            contentId = id, contentType = ContentType.MOVIE, providerId = 1L, title = "t$id",
            resumePositionMs = 1_000, totalDurationMs = 100_000, lastWatchedAt = at
        )
        dao.insertOrUpdate(row(1L, 200))
        dao.insertOrUpdate(row(99L, 300)) // no catalog row: orphan

        val page = dao.getRecentlyWatchedPage(limit = 10, offset = 0).first()
        val recent = dao.getRecentlyWatched(10).first()

        assertEquals(recent.map { it.contentId }, page.map { it.contentId })
        assertEquals(listOf(1L), page.map { it.contentId })
    }
}
