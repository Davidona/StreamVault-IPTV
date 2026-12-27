package com.streamvault.data.local

import androidx.room.Room
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A-Z browse order uses the normalized sort_name key, not SQLite's BINARY collation on name. */
@RunWith(RobolectricTestRunner::class)
class CatalogSortOrderDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(id = 1L, name = "Synthetic", type = ProviderType.M3U, serverUrl = "https://example.org")
            )
        }
    }

    @After
    fun close() {
        database.close()
    }

    private val titles = listOf("Zorro", "Élite", "avatar", "Zoo")

    @Test
    fun movieAzPageOrdersByFoldedName() = runBlocking {
        database.movieDao().insertAll(
            titles.mapIndexed { i, t -> MovieEntity(id = i + 1L, streamId = i + 1L, name = t, providerId = 1L, categoryId = 5L) }
        )
        val dao = database.movieDao()
        val expected = listOf("avatar", "Élite", "Zoo", "Zorro")

        assertEquals(expected, dao.getByProviderCursorPage(1L, 10).map { it.name })
        assertEquals(expected, dao.getByCategoryCursorPage(1L, 5L, 10).map { it.name })
    }

    @Test
    fun movieCursorContinuesOnTheSameKey() = runBlocking {
        database.movieDao().insertAll(
            titles.mapIndexed { i, t -> MovieEntity(id = i + 1L, streamId = i + 1L, name = t, providerId = 1L, categoryId = 5L) }
        )
        val dao = database.movieDao()
        val first = dao.getByProviderCursorPage(1L, 2)
        val last = first.last()
        val rest = dao.getByProviderCursorPageAfter(1L, catalogSortKey(last.name), last.id, 10)
        val restInCategory = dao.getByCategoryCursorPageAfter(1L, 5L, catalogSortKey(last.name), last.id, 10)

        assertEquals(listOf("avatar", "Élite"), first.map { it.name })
        assertEquals(listOf("Zoo", "Zorro"), rest.map { it.name })
        assertEquals(listOf("Zoo", "Zorro"), restInCategory.map { it.name })
    }

    @Test
    fun seriesAzPageAndCursorOrderByFoldedName() = runBlocking {
        database.seriesDao().insertAll(
            titles.mapIndexed { i, t -> SeriesEntity(id = i + 1L, seriesId = i + 1L, name = t, providerId = 1L) }
        )
        val dao = database.seriesDao()

        val first = dao.getByProviderCursorPage(1L, 2)
        val rest = dao.getByProviderCursorPageAfter(1L, catalogSortKey(first.last().name), first.last().id, 10)
        assertEquals(listOf("avatar", "Élite"), first.map { it.name })
        assertEquals(listOf("Zoo", "Zorro"), rest.map { it.name })
    }

    @Test
    fun movieRatingPagesKeepUnratedTitlesLast() = runBlocking {
        database.movieDao().insertAll(
            listOf(0f, 7f, 0f).mapIndexed { i, rating ->
                MovieEntity(id = i + 1L, streamId = i + 1L, name = "Film ${i + 1}", providerId = 1L, categoryId = 5L, rating = rating)
            }
        )
        val dao = database.movieDao()
        val expected = listOf("Film 2", "Film 1", "Film 3")

        val first = dao.getTopRatedCursorPage(1L, 2)
        val last = first.last()
        val rest = dao.getTopRatedCursorPageAfter(1L, last.rating, last.name, last.id, 10)

        assertEquals(expected, (first + rest).map { it.name })
        assertEquals(expected, dao.getTopRatedByCategoryCursorPage(1L, 5L, 10).map { it.name })
        assertEquals(listOf("Film 3"), dao.getTopRatedByCategoryCursorPageAfter(1L, 5L, 0f, "Film 1", 1L, 10).map { it.name })
        assertEquals(3, dao.getGroupingRows(1L, null, false, "RATING").size)
    }
}
