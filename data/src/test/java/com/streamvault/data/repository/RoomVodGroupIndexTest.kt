package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.VodDuplicateConfidence
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RoomVodGroupIndexTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var index: RoomVodGroupIndex

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        index = RoomVodGroupIndex(database)
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.org")
            )
        }
    }

    @After
    fun close() {
        database.close()
    }

    private fun request(sortBy: String = "LIBRARY", offset: Int = 0, limit: Int = 40, hidden: Set<Long> = emptySet(), hideProtected: Boolean = false) =
        VodGroupPageRequest(PROVIDER, null, hideProtected, sortBy, hidden, includeLikely = true, offset = offset, limit = limit)

    private suspend fun insertTempleGrandinFarApart(): List<Long> {
        val dao = database.movieDao()
        // Newest first puts the AR-SUBS copy on top and the other two after 50 fillers.
        val ids = listOf(
            dao.insert(MovieEntity(name = "AR-SUBS - Temple Grandin (2010)", streamId = 1, providerId = PROVIDER, tmdbId = 33602, addedAt = 100, rating = 7f, categoryId = 1)),
            dao.insert(MovieEntity(name = "EN - Temple Grandin (2010)", streamId = 2, providerId = PROVIDER, tmdbId = 33602, addedAt = 1, rating = 7f, categoryId = 2)),
            dao.insert(MovieEntity(name = "NF - Temple Grandin", streamId = 3, providerId = PROVIDER, tmdbId = 33602, addedAt = 1, rating = 7f, categoryId = 3))
        )
        dao.insertAll(List(50) { i ->
            MovieEntity(name = "Catalogue title $i", streamId = 100L + i, providerId = PROVIDER, addedAt = 10, rating = 5f, categoryId = 4)
        })
        return ids
    }

    @Test
    fun movieGroupIsOneSlotOnEverySortEvenWhenCopiesSortFarApart() = runBlocking<Unit> {
        val ids = insertTempleGrandinFarApart()
        for (sort in listOf("LIBRARY", "UPDATED", "TITLE", "RELEASE", "RATING")) {
            val first = index.page(ContentType.MOVIE, request(sort, limit = 1))!!
            val rest = index.page(ContentType.MOVIE, request(sort, offset = 1, limit = 100))!!
            val all = first.slots + rest.slots
            val temple = all.filter { slot -> slot.memberIds.any(ids::contains) }
            assertThat(temple).hasSize(1)
            assertThat(temple.single().memberIds).containsExactlyElementsIn(ids)
            assertThat(temple.single().confidence).isEqualTo(VodDuplicateConfidence.EXACT)
            assertThat(first.totalCount).isEqualTo(51)
            assertThat(all).hasSize(51)
            assertThat(all.flatMap { it.memberIds }.toSet()).hasSize(53)
        }
        // Newest first: the group takes the position of its newest copy.
        assertThat(index.page(ContentType.MOVIE, request("LIBRARY", limit = 1))!!.slots.single().memberIds)
            .containsExactlyElementsIn(ids)
    }

    @Test
    fun hiddenCategoryAndProtectedCopiesLeaveTheGroupButDoNotSplitIt() = runBlocking<Unit> {
        val ids = insertTempleGrandinFarApart()
        database.openHelper.writableDatabase.execSQL("UPDATE movies SET is_user_protected = 1 WHERE id = ${ids[1]}")

        val page = index.page(ContentType.MOVIE, request(hidden = setOf(3L), hideProtected = true, limit = 100))!!
        val temple = page.slots.filter { slot -> slot.memberIds.any(ids::contains) }
        assertThat(temple.single().memberIds).containsExactly(ids[0])
        assertThat(page.totalCount).isEqualTo(51)
    }

    @Test
    fun hiddenLevelQueriesLeaveOutAdultAndLockedTitles() = runBlocking<Unit> {
        val dao = database.movieDao()
        val open = dao.insert(MovieEntity(name = "Open title", streamId = 1, providerId = PROVIDER, categoryId = 1))
        dao.insert(MovieEntity(name = "Adult title", streamId = 2, providerId = PROVIDER, categoryId = 1, isAdult = true))
        dao.insert(MovieEntity(name = "Locked title", streamId = 3, providerId = PROVIDER, categoryId = 1, isUserProtected = true))

        val page = index.page(ContentType.MOVIE, request(hideProtected = true))!!
        assertThat(page.slots.flatMap { it.memberIds }).containsExactly(open)
        assertThat(page.totalCount).isEqualTo(1)
        assertThat(dao.getGroupingRows(PROVIDER, null, true, "LIBRARY").map { it.id }).containsExactly(open)
        assertThat(dao.getByProviderUnprotected(PROVIDER).first().map { it.id }).containsExactly(open)
        assertThat(dao.getByCategoryUnprotected(PROVIDER, 1).first().map { it.id }).containsExactly(open)
        assertThat(
            dao.searchPage(PROVIDER, "title*", "title", "title%", includeProtected = 0, limit = 10, offset = 0).map { it.id }
        ).containsExactly(open)
    }

    @Test
    fun yearlessTitlesAreNeverGrouped() = runBlocking<Unit> {
        val dao = database.movieDao()
        dao.insert(MovieEntity(name = "EN - WWE SmackDown (11/07/2025)", streamId = 1, providerId = PROVIDER))
        dao.insert(MovieEntity(name = "EN - WWE SmackDown (04/07/2025)", streamId = 2, providerId = PROVIDER))

        val page = index.page(ContentType.MOVIE, request())!!
        assertThat(page.slots).hasSize(2)
        assertThat(page.slots.map { it.confidence }).containsExactly(null, null)
    }

    @Test
    fun catalogueChangesMarkTheIndexDirtyAndRebuildPicksThemUp() = runBlocking<Unit> {
        val ids = insertTempleGrandinFarApart()
        index.page(ContentType.MOVIE, request())!!
        val stateDao = database.vodGroupIndexDao()
        assertThat(stateDao.getState(PROVIDER, "MOVIE")!!.dirty).isFalse()

        // Columns grouping does not read leave the index clean.
        database.openHelper.writableDatabase.execSQL("UPDATE movies SET watch_progress = 10, rating = 9 WHERE id = ${ids[0]}")
        assertThat(stateDao.getState(PROVIDER, "MOVIE")!!.dirty).isFalse()

        val added = database.movieDao().insert(
            MovieEntity(name = "4K-NF - Temple Grandin (2010)", streamId = 9, providerId = PROVIDER, tmdbId = 33602, addedAt = 1)
        )
        assertThat(stateDao.getState(PROVIDER, "MOVIE")!!.dirty).isTrue()

        index.rebuild(PROVIDER, ContentType.MOVIE)
        assertThat(stateDao.getState(PROVIDER, "MOVIE")!!.dirty).isFalse()
        val temple = index.page(ContentType.MOVIE, request(limit = 100))!!.slots.filter { slot -> slot.memberIds.any(ids::contains) }
        assertThat(temple.single().memberIds).containsExactlyElementsIn(ids + added)

        // A changed TMDB id is a grouping change too.
        database.openHelper.writableDatabase.execSQL("UPDATE movies SET tmdb_id = 1 WHERE id = $added")
        assertThat(stateDao.getState(PROVIDER, "MOVIE")!!.dirty).isTrue()
    }

    @Test
    fun rebuildCutShortByProcessDeathRunsAgain() = runBlocking<Unit> {
        val ids = insertTempleGrandinFarApart()
        index.page(ContentType.MOVIE, request())!!
        val added = database.movieDao().insert(
            MovieEntity(name = "4K-NF - Temple Grandin (2010)", streamId = 9, providerId = PROVIDER, tmdbId = 33602, addedAt = 1)
        )
        // What a rebuild leaves behind if the process dies before it commits the new groups.
        val stateDao = database.vodGroupIndexDao()
        val state = stateDao.getState(PROVIDER, "MOVIE")!!
        stateDao.upsertState(state.copy(dirty = false, builtAt = -state.builtAt))

        index.rebuild(PROVIDER, ContentType.MOVIE)

        assertThat(stateDao.getState(PROVIDER, "MOVIE")!!.builtAt).isGreaterThan(0L)
        val temple = index.page(ContentType.MOVIE, request(limit = 100))!!.slots.filter { slot -> slot.memberIds.any(ids::contains) }
        assertThat(temple.single().memberIds).containsExactlyElementsIn(ids + added)
    }

    @Test
    fun seriesCopiesWithAndWithoutCountrySuffixAreOneSlot() = runBlocking<Unit> {
        val dao = database.seriesDao()
        val ids = listOf("4K-NF - Russian Doll (US)", "EN - Russian Doll (US)", "NF - Russian Doll (US)", "AR-SUBS - Russian Doll")
            .mapIndexed { i, name ->
                dao.insert(
                    SeriesEntity(name = name, seriesId = 10L + i, providerId = PROVIDER, tmdbId = 84977, releaseDate = "2019-02-01", lastModified = i * 100L)
                )
            }
        dao.insert(SeriesEntity(name = "EN - Another Show", seriesId = 99, providerId = PROVIDER, lastModified = 150))

        val page = index.page(ContentType.SERIES, request())!!
        assertThat(page.totalCount).isEqualTo(2)
        assertThat(page.slots.first().memberIds).containsExactlyElementsIn(ids)
        assertThat(page.slots.first().confidence).isEqualTo(VodDuplicateConfidence.EXACT)
    }

    @Test
    fun deletingTheProviderRemovesItsIndexRows() = runBlocking<Unit> {
        insertTempleGrandinFarApart()
        index.page(ContentType.MOVIE, request())!!
        val db = database.openHelper.writableDatabase
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM providers WHERE id = $PROVIDER")
        db.query("SELECT (SELECT COUNT(*) FROM vod_group_members) + (SELECT COUNT(*) FROM vod_group_index_state)").use {
            it.moveToFirst()
            assertThat(it.getInt(0)).isEqualTo(0)
        }
    }

    private companion object {
        const val PROVIDER = 7L
    }
}
