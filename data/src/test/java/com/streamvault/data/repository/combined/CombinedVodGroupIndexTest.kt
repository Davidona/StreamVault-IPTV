package com.streamvault.data.repository.combined

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.VodDuplicateConfidence
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CombinedVodGroupIndexTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var index: CombinedVodGroupIndex
    private var profileId = 0L

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        index = CombinedVodGroupIndex(database)
        runBlocking {
            listOf(A, B, C).forEach { id ->
                database.providerDao().insert(
                    ProviderEntity(id = id, name = "Provider $id", type = ProviderType.XTREAM_CODES, serverUrl = "https://$id.example.org")
                )
            }
            profileId = database.combinedM3uProfileDao().insert(CombinedM3uProfileEntity(name = "Mix", includeMovies = true))
            database.combinedM3uProfileMemberDao().insert(CombinedM3uProfileMemberEntity(profileId = profileId, providerId = A, priority = 0))
            database.combinedM3uProfileMemberDao().insert(CombinedM3uProfileMemberEntity(profileId = profileId, providerId = B, priority = 1))
        }
    }

    @After
    fun close() {
        database.close()
    }

    private fun request(
        sortBy: String = "LIBRARY",
        offset: Int = 0,
        limit: Int = 40,
        hidden: Set<String> = emptySet(),
        providers: List<Long> = listOf(A, B)
    ) = CombinedGroupPageRequest(profileId, providers, false, sortBy, hidden, includeLikely = true, offset = offset, limit = limit)

    /** The same film in both providers, one more copy in A, and fillers in each provider. */
    private suspend fun insertCatalogue(): List<Long> {
        val dao = database.movieDao()
        val copies = listOf(
            dao.insert(MovieEntity(name = "EN - Temple Grandin (2010)", streamId = 1, providerId = A, tmdbId = 33602, addedAt = 100, categoryId = 7)),
            dao.insert(MovieEntity(name = "NF - Temple Grandin (2010)", streamId = 2, providerId = A, tmdbId = 33602, addedAt = 1, categoryId = 8)),
            dao.insert(MovieEntity(name = "Temple Grandin (2010)", streamId = 1, providerId = B, tmdbId = 33602, addedAt = 5, categoryId = 7))
        )
        dao.insertAll(List(10) { i -> MovieEntity(name = "A title $i", streamId = 100L + i, providerId = A, addedAt = 10, categoryId = 9) })
        dao.insertAll(List(10) { i -> MovieEntity(name = "B title $i", streamId = 100L + i, providerId = B, addedAt = 10, categoryId = 9) })
        // Not a member: never listed, never grouped.
        dao.insert(MovieEntity(name = "Temple Grandin (2010)", streamId = 1, providerId = C, tmdbId = 33602, addedAt = 1))
        return copies
    }

    @Test
    fun nothingIsServedUntilTheGroupsAreBuilt() = runBlocking<Unit> {
        insertCatalogue()
        assertThat(index.page(ContentType.MOVIE, request())).isNull()
    }

    @Test
    fun theSameFilmFromTwoProvidersIsOneSlotOnEverySort() = runBlocking<Unit> {
        val copies = insertCatalogue()
        index.rebuild(profileId, listOf(A, B), ContentType.MOVIE)

        for (sort in listOf("LIBRARY", "UPDATED", "TITLE", "RELEASE", "RATING")) {
            val first = index.page(ContentType.MOVIE, request(sort, limit = 1))!!
            val rest = index.page(ContentType.MOVIE, request(sort, offset = 1, limit = 100))!!
            val all = first.slots + rest.slots
            val temple = all.filter { slot -> slot.memberIds.any(copies::contains) }
            if (sort == "RATING") {
                // Nothing in the fixture is rated.
                assertThat(all).isEmpty()
                continue
            }
            assertThat(temple).hasSize(1)
            assertThat(temple.single().memberIds).containsExactlyElementsIn(copies)
            assertThat(temple.single().confidence).isEqualTo(VodDuplicateConfidence.EXACT)
            assertThat(first.totalCount).isEqualTo(21)
            assertThat(all).hasSize(21)
        }
    }

    @Test
    fun aHiddenCategoryHidesOnlyThatProvidersCopy() = runBlocking<Unit> {
        val copies = insertCatalogue()
        index.rebuild(profileId, listOf(A, B), ContentType.MOVIE)

        // Both providers use category id 7; only B's is hidden.
        val page = index.page(ContentType.MOVIE, request(hidden = setOf("$B:7"), limit = 100))!!
        val temple = page.slots.single { slot -> slot.memberIds.any(copies::contains) }
        assertThat(temple.memberIds).containsExactly(copies[0], copies[1])
    }

    @Test
    fun seriesAreGroupedAcrossProvidersToo() = runBlocking<Unit> {
        val dao = database.seriesDao()
        val a = dao.insert(SeriesEntity(name = "Severance (2022)", seriesId = 1, providerId = A, tmdbId = 95396))
        val b = dao.insert(SeriesEntity(name = "EN - Severance (2022)", seriesId = 1, providerId = B, tmdbId = 95396))
        index.rebuild(profileId, listOf(A, B), ContentType.SERIES)

        val page = index.page(ContentType.SERIES, request())!!
        assertThat(page.slots.single().memberIds).containsExactly(a, b)
    }

    @Test
    fun aMemberCatalogueChangeOrADifferentMemberSetMakesTheGroupsStale() = runBlocking<Unit> {
        insertCatalogue()
        index.rebuild(profileId, listOf(A, B), ContentType.MOVIE)
        index.page(ContentType.MOVIE, request())!!
        val stateDao = database.combinedVodGroupDao()
        assertThat(stateDao.getState(profileId, "MOVIE")!!.dirty).isFalse()

        // A provider outside the combined source changes nothing.
        database.movieDao().insert(MovieEntity(name = "Elsewhere (2020)", streamId = 50, providerId = C))
        assertThat(stateDao.getState(profileId, "MOVIE")!!.dirty).isFalse()

        database.movieDao().insert(MovieEntity(name = "New in B (2024)", streamId = 51, providerId = B))
        assertThat(stateDao.getState(profileId, "MOVIE")!!.dirty).isTrue()

        index.rebuild(profileId, listOf(A, B), ContentType.MOVIE)
        assertThat(stateDao.getState(profileId, "MOVIE")!!.dirty).isFalse()
        assertThat(stateDao.getState(profileId, "MOVIE")!!.membersKey)
            .isEqualTo(CombinedVodGroupIndex.membersKeyOf(listOf(B, A)))
    }

    private companion object {
        const val A = 11L
        const val B = 12L
        const val C = 13L
    }
}
