package com.streamvault.data.local

import androidx.room.Room
import com.streamvault.data.local.dao.SearchDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** DB-10/13/14/16/18: tie-broken paging, browse indexes, global-only favorites, bounded short-query FTS. */
@RunWith(RobolectricTestRunner::class)
class CatalogIndexPagingSearchDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            listOf(1L, 2L).forEach {
                database.providerDao().insert(
                    ProviderEntity(id = it, name = "P$it", type = ProviderType.M3U, serverUrl = "https://example.org/$it")
                )
            }
        }
    }

    @After
    fun close() {
        database.close()
    }

    private fun movie(id: Long, name: String, provider: Long = 1L) =
        MovieEntity(id = id, streamId = id, name = name, providerId = provider, categoryId = 10L)

    private fun channel(id: Long, name: String, number: Int, provider: Long = 1L) =
        ChannelEntity(id = id, streamId = id, name = name, number = number, providerId = provider, categoryId = 10L)

    @Test
    fun movieSearchPagesWithDuplicateNamesHaveNoDuplicatesOrSkips() = runBlocking {
        val ids = (1L..30L).toList()
        database.movieDao().insertAll(ids.map { movie(it, "Avatar") })
        val seen = mutableListOf<Long>()
        for (offset in 0 until 30 step 7) {
            seen += database.movieDao().searchPage(1L, "avatar*", "avatar", "avatar%", 1, 7, offset).map { it.id }
        }
        assertEquals(ids, seen)
    }

    @Test
    fun seriesSearchPagesWithDuplicateNamesHaveNoDuplicatesOrSkips() = runBlocking {
        val ids = (1L..30L).toList()
        database.seriesDao().insertAll(
            ids.map { SeriesEntity(id = it, seriesId = it, name = "Avatar", providerId = 1L, categoryId = 10L) }
        )
        val seen = mutableListOf<Long>()
        for (offset in 0 until 30 step 7) {
            seen += database.seriesDao().searchPage(1L, "avatar*", "avatar", "avatar%", 1, 7, offset).map { it.id }
        }
        assertEquals(ids, seen)
    }

    @Test
    fun channelBrowsePagesWithDuplicateNumbersAreStableAndUseBrowseIndex() = runBlocking {
        insertProviderConfig()
        val ids = (1L..25L).toList()
        database.channelDao().insertAll(ids.map { channel(it, "Ch $it", number = 0) })
        val seen = mutableListOf<Long>()
        for (offset in 0 until 25 step 10) {
            seen += database.channelDao().getByCategoryBrowsePageOffset(1L, 10L, 10, offset).map { it.id }
        }
        assertEquals(ids, seen)

        val plan = mutableListOf<String>()
        database.openHelper.readableDatabase
            .query("EXPLAIN QUERY PLAN SELECT id FROM channels WHERE provider_id = 1 ORDER BY number ASC, sort_order ASC, id ASC LIMIT 10")
            .use { while (it.moveToNext()) plan += it.getString(3) }
        assertTrue(plan.toString(), plan.none { it.contains("TEMP B-TREE") })
        assertTrue(plan.toString(), plan.any { it.contains("index_channels_provider_id_number_sort_order_id") })
    }

    private fun insertProviderConfig() {
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO provider_configs (provider_id, type, schema_version, configuration_generation, identity_key, " +
                "encrypted_config_json, guide_source_policy, channel_logo_source_policy, updated_at) " +
                "VALUES (1, 'M3U', 1, 1, 'k', '{}', 'AUTO', 'SUPPLIER_PREFERRED', 1)"
        )
    }

    @Test
    fun literalNameSearchKeepsProviderAndCategoryAndTakesTheTextAsWritten() = runBlocking {
        insertProviderConfig()
        database.movieDao().insertAll(
            listOf(
                movie(1L, "Best of C+"),
                movie(2L, "C+ Action"),
                movie(3L, "C Action"),
                movie(4L, "C+ Elsewhere", provider = 2L),
                movie(5L, "C+ Drama").copy(categoryId = 11L)
            )
        )
        database.seriesDao().insertAll(
            listOf(SeriesEntity(id = 1L, seriesId = 1L, name = "E! News", providerId = 1L, categoryId = 10L))
        )
        database.channelDao().insertAll(listOf(channel(1L, "C+ Sport", number = 1), channel(2L, "Sport", number = 2)))

        val all = database.movieDao().searchByName(1L, null, "C+", "C+%", "%C+%", 10).first()
        val inCategory = database.movieDao().searchByName(1L, 10L, "C+", "C+%", "%C+%", 10).first()
        val series = database.seriesDao().searchByName(1L, null, "E!", "E!%", "%E!%", 10).first()
        val channels = database.channelDao().searchByName(1L, 10L, "C+", "C+%", "%C+%", 10).first()

        assertEquals(setOf(1L, 2L, 5L), all.map { it.id }.toSet())
        assertEquals(listOf(2L, 1L), inCategory.map { it.id })
        assertEquals(listOf(1L), series.map { it.id })
        assertEquals(listOf(1L), channels.map { it.id })
    }

    @Test
    fun shortQueryFtsIsCappedButStaysProviderScoped() = runBlocking {
        database.movieDao().insertAll(
            (1L..20L).map { movie(it, "Th title $it", provider = 1L) } +
                (101L..140L).map { movie(it, "Th other $it", provider = 2L) }
        )
        val dao = database.searchDao()

        val unbounded = dao.searchMovies(1L, "th*", "th", "th%", 100).first()
        assertEquals(20, unbounded.size)
        assertTrue(unbounded.all { it.contentId in 1L..20L })

        // Cap smaller than the number of matches across all providers bounds the candidate set.
        val capped = dao.searchMovies(1L, "th*", "th", "th%", 100, ftsCandidateCap = 10).first()
        assertTrue(capped.size <= 10)
        assertTrue(capped.all { it.contentId in 1L..20L })

        // A cap at or above the match count returns the same rows as the unbounded query.
        val large = dao.searchMovies(1L, "th*", "th", "th%", 100, SearchDao.SHORT_QUERY_FTS_CANDIDATE_CAP).first()
        assertEquals(unbounded.map { it.contentId }, large.map { it.contentId })

        // The saturation probe the repository uses to fall back per section.
        assertEquals(10, dao.countMovieFtsCandidates("th*", 10))
        assertEquals(60, dao.countMovieFtsCandidates("th*", SearchDao.SHORT_QUERY_FTS_CANDIDATE_CAP))
    }
}
