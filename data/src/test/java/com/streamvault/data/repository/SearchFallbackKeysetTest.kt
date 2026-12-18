package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.util.SearchTextNormalizer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import kotlinx.coroutines.flow.toList
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.never
import org.mockito.kotlin.spy
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SearchFallbackKeysetTest {

    private lateinit var database: StreamVaultDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            database.providerDao().insert(ProviderEntity(id = PROVIDER_ID, name = "P", type = ProviderType.M3U))
            database.providerDao().insert(ProviderEntity(id = OTHER_PROVIDER_ID, name = "Q", type = ProviderType.M3U))
            // The browse queries read the guide/logo policies from provider_configs (non-null in the entity).
            listOf(PROVIDER_ID, OTHER_PROVIDER_ID).forEach { id ->
                database.providerSnapshotDao().commitConfiguration(
                    ProviderConfigEntity(
                        providerId = id,
                        type = ProviderType.M3U,
                        schemaVersion = 1,
                        configurationGeneration = 1,
                        identityKey = "id-$id",
                        encryptedConfigJson = "{}",
                        updatedAt = 1
                    )
                )
            }
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    /** The pre-fix implementation: OFFSET paging over the joined browse query. */
    private suspend fun legacyChannelFallback(categoryId: Long, query: String, limit: Int): List<Long> {
        val folded = SearchTextNormalizer.normalize(query)
        val dao = database.channelDao()
        val matches = sortedSetOf(
            compareBy<com.streamvault.data.local.entity.ChannelBrowseEntity> { it.name }.thenBy { it.id }
        )
        var offset = 0
        while (true) {
            val page = if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
                dao.getByProviderBrowsePageOffset(PROVIDER_ID, 7, offset)
            } else {
                dao.getByCategoryBrowsePageOffset(PROVIDER_ID, categoryId, 7, offset)
            }
            if (page.isEmpty()) break
            page.forEach { c ->
                if (sequenceOf(c.name, c.groupTitle, c.categoryName).filterNotNull()
                        .any { SearchTextNormalizer.normalize(it).contains(folded) }
                ) {
                    matches += c
                    if (matches.size > limit) matches.remove(matches.last())
                }
            }
            offset += page.size
            if (page.size < 7) break
        }
        return matches.map { it.id }
    }

    private suspend fun seedChannels() {
        val rows = (1..60).map { i ->
            ChannelEntity(
                streamId = i.toLong(),
                name = when {
                    i % 5 == 0 -> "Café News $i"
                    i % 7 == 0 -> "Sport $i"
                    else -> "Channel ${(100 - i)}"
                },
                groupTitle = if (i % 11 == 0) "Cafe Group" else null,
                categoryId = (i % 3).toLong(),
                categoryName = if (i % 13 == 0) "Movies Cafe" else "Cat",
                number = 61 - i,
                providerId = PROVIDER_ID
            )
        } + ChannelEntity(streamId = 999, name = "Cafe Other Provider", providerId = OTHER_PROVIDER_ID)
        database.channelDao().insertAll(rows)
    }

    @Test
    fun `channel fallback matches the legacy offset implementation`() = runTest {
        seedChannels()
        val dao = database.channelDao()
        for (categoryId in listOf(ChannelRepository.ALL_CHANNELS_ID, 0L, 1L, 2L)) {
            for ((query, limit) in listOf("cafe" to 100, "cafe" to 5, "SPORT" to 3, "nothing-matches" to 10, "13" to 4)) {
                val expected = legacyChannelFallback(categoryId, query, limit)
                val actual = ChannelSearchFallback.search(dao, PROVIDER_ID, categoryId, query, limit, pageSize = 7)
                assertThat(actual.map { it.id }).containsExactlyElementsIn(expected).inOrder()
                assertThat(actual.all { it.providerId == PROVIDER_ID }).isTrue()
            }
        }
        // Sanity: the cases above are not vacuous.
        assertThat(legacyChannelFallback(ChannelRepository.ALL_CHANNELS_ID, "cafe", 100)).isNotEmpty()
    }

    @Test
    fun `channel fallback pages by keyset and hydrates only the matched ids`() = runTest {
        seedChannels()
        val dao = spy(database.channelDao())
        val result = ChannelSearchFallback.search(dao, PROVIDER_ID, ChannelRepository.ALL_CHANNELS_ID, "cafe", 3, pageSize = 7)

        assertThat(result).hasSize(3)
        // 60 channels / 7 per page => 9 keyset pages, no OFFSET query and a single id hydration.
        verify(dao, times(9)).getSearchCandidatesByProviderAfter(any(), any(), any())
        verify(dao, never()).getByProviderBrowsePageOffset(any(), any(), any())
        verify(dao, never()).getByCategoryBrowsePageOffset(any(), any(), any(), any())
        verify(dao, times(1)).getBrowseByIds(any(), any())
    }

    @Test
    fun `channel fallback with no matches does no hydration`() = runTest {
        seedChannels()
        val dao = spy(database.channelDao())
        assertThat(ChannelSearchFallback.search(dao, PROVIDER_ID, ChannelRepository.ALL_CHANNELS_ID, "zzz", 5, pageSize = 7))
            .isEmpty()
        verify(dao, never()).getBrowseByIds(any(), any())
    }

    @Test
    fun `channel fallback hydrates in chunks under the sqlite variable limit`() = runTest {
        database.channelDao().insertAll(
            (1..1300).map { ChannelEntity(streamId = it.toLong(), name = "Match $it", providerId = PROVIDER_ID) }
        )
        val dao: ChannelDao = spy(database.channelDao())
        val result = ChannelSearchFallback.search(dao, PROVIDER_ID, ChannelRepository.ALL_CHANNELS_ID, "match", 1200)
        assertThat(result).hasSize(1200)
        assertThat(result.map { it.name }).isInStrictOrder()
        verify(dao, times(3)).getBrowseByIds(any(), any())
    }

    @Test
    fun `normalized fallback for scripts FTS cannot unify stops after the scan budget`() = runTest {
        var fetched = 0
        val result = keysetSearchFallback(
            query = "أحمد", limit = 5, pageSize = 1_000,
            candidateId = { c: Pair<Long, String> -> c.first },
            candidateName = { it.second },
            candidateTexts = { listOf(it.second) },
            fetchCandidates = { last, n ->
                val start = if (last == Long.MIN_VALUE) 1L else last + 1
                (start until start + n).map { it to "none $it" }.also { fetched += it.size }
            },
            fetchRows = { ids -> ids.map { it to "row" } },
            rowId = { it.first }
        )
        assertThat(result).isEmpty()
        assertThat(fetched).isEqualTo(SCRIPT_FALLBACK_MAX_SCAN_ROWS)

        // Latin queries keep the exhaustive scan semantics (budget is not applied).
        assertThat(normalizedFallbackScanBudget("cafe")).isEqualTo(Int.MAX_VALUE)
    }

    @Test
    fun `fts first pass is merged with the bounded fallback without duplicates`() = runTest {
        val emissions = ftsThenBoundedNormalizedSearch(
            source = kotlinx.coroutines.flow.flowOf(listOf(1L, 2L)),
            fallback = { kotlinx.coroutines.flow.flowOf(listOf(2L, 3L)) },
            rowId = { it },
            onFtsError = {}
        ).toList()
        assertThat(emissions).containsExactly(listOf(1L, 2L), listOf(1L, 2L, 3L)).inOrder()
    }

    @Test
    fun `movie and series keyset fallbacks rank by name then id`() = runTest {
        database.movieDao().insertAll(
            listOf("Zeta Cafe", "alpha cafe", "Beta", "Café Noir").mapIndexed { i, n ->
                MovieEntity(streamId = i + 1L, name = n, providerId = PROVIDER_ID)
            }
        )
        database.seriesDao().insertAll(
            listOf("Zeta Cafe", "alpha cafe", "Beta", "Café Noir").mapIndexed { i, n ->
                SeriesEntity(seriesId = i + 1L, name = n, providerId = PROVIDER_ID)
            }
        )
        val movies = keysetSearchFallback(
            query = "cafe", limit = 2, pageSize = 2,
            candidateId = { c: com.streamvault.data.local.dao.MovieSearchCandidate -> c.id },
            candidateName = { it.name },
            candidateTexts = { listOf(it.name, it.genre, it.categoryName, it.year) },
            fetchCandidates = { last, n -> database.movieDao().getSearchCandidatesByProviderAfter(PROVIDER_ID, last, n) },
            fetchRows = { ids -> database.movieDao().getBrowseByIds(PROVIDER_ID, ids) },
            rowId = { it.id }
        )
        assertThat(movies.map { it.name }).containsExactly("Café Noir", "Zeta Cafe").inOrder()

        val series = keysetSearchFallback(
            query = "cafe", limit = 5, pageSize = 2,
            candidateId = { c: com.streamvault.data.local.dao.SeriesSearchCandidate -> c.id },
            candidateName = { it.name },
            candidateTexts = { listOf(it.name, it.genre, it.categoryName) },
            fetchCandidates = { last, n -> database.seriesDao().getSearchCandidatesByProviderAfter(PROVIDER_ID, last, n) },
            fetchRows = { ids -> database.seriesDao().getBrowseByIds(PROVIDER_ID, ids) },
            rowId = { it.id }
        )
        assertThat(series.map { it.name }).containsExactly("Café Noir", "Zeta Cafe", "alpha cafe").inOrder()
    }

    private companion object {
        const val PROVIDER_ID = 1L
        const val OTHER_PROVIDER_ID = 2L
    }

    @Test
    fun `channel fallback unifies arabic cyrillic and greek spelling variants`() = runTest {
        database.channelDao().insertAll(
            listOf(
                ChannelEntity(streamId = 501, name = "أحمد TV", providerId = PROVIDER_ID),
                ChannelEntity(streamId = 502, name = "قناة الجزيرة", providerId = PROVIDER_ID),
                ChannelEntity(streamId = 503, name = "Ёлки", providerId = PROVIDER_ID),
                ChannelEntity(streamId = 504, name = "ΟΔΟΣ", providerId = PROVIDER_ID)
            )
        )
        val dao = database.channelDao()
        suspend fun search(query: String) =
            ChannelSearchFallback.search(dao, PROVIDER_ID, ChannelRepository.ALL_CHANNELS_ID, query, 10, pageSize = 7)
                .map { it.name }

        assertThat(search("احمد")).containsExactly("أحمد TV")
        assertThat(search("الجزيره")).containsExactly("قناة الجزيرة")
        assertThat(search("елки")).containsExactly("Ёлки")
        assertThat(search("οδοσ")).containsExactly("ΟΔΟΣ")
        assertThat(search("οδος")).containsExactly("ΟΔΟΣ")
    }
}
