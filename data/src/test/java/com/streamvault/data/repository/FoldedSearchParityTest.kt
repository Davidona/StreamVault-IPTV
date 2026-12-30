package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.withSearchIndexTriggers
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCatalogItem
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodSearchResult
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.SearchRepositoryResult
import com.streamvault.domain.repository.VodRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * What the user may see must not depend on which index answers. Every rule runs on the real repositories and the
 * real SQL twice: while the folded index is still being filled (the old index), and when it is ready.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FoldedSearchParityTest {
    private inner class Fixture(val folded: Boolean) {
        val label = if (folded) "folded index" else "old index"
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().withSearchIndexTriggers().build()
        private val index =
            if (folded) FoldedCatalogSearch(db.foldedSearchDao(), db.searchIndexFillDao()) else foldedSearchStillFilling()
        val parentalLevel = MutableStateFlow(0)
        var hiddenCategories = emptySet<Long>()
        var hiddenChannels = emptySet<Long>()
        val preferences: PreferencesRepository = mock {
            on { parentalControlLevel } doReturn parentalLevel
            on { getHiddenCategoryIds(any(), any()) }.thenAnswer { flowOf(hiddenCategories) }
            on { getHiddenChannelIds(any()) }.thenAnswer { flowOf(hiddenChannels) }
            on { vodDuplicateHandlingMode } doReturn flowOf(VodDuplicateHandlingMode.SHOW_ALL)
            on { vodVariantPreferenceMode } doReturn flowOf(VodVariantPreferenceMode.BALANCED)
            on { vodVariantSelections } doReturn flowOf(emptyMap())
            on { vodVariantObservations } doReturn flowOf(emptyMap())
            on { preferredAudioLanguage } doReturn flowOf(null)
            on { vodPortalSearch } doReturn flowOf(true)
            on { liveChannelNumberingMode } doReturn flowOf(ChannelNumberingMode.PROVIDER)
            on { liveChannelGroupingMode } doReturn flowOf(LiveChannelGroupingMode.GROUPED)
            on { groupedChannelLabelMode } doReturn flowOf(GroupedChannelLabelMode.HYBRID)
            on { liveVariantPreferenceMode } doReturn flowOf(LiveVariantPreferenceMode.BALANCED)
            on { liveVariantSelections } doReturn flowOf(emptyMap())
            on { liveVariantObservations } doReturn flowOf(emptyMap())
            on { m3uCatchUpQueryFormat } doReturn flowOf("?utc={utc}")
            on { hideDecorativeLiveRows } doReturn flowOf(true)
        }
        private val snapshots: ProviderSnapshotDao = mock()
        private val providers: ProviderDao = mock()
        val portal: VodRepository = mock()
        val channels = ChannelRepositoryImpl(
            channelDao = db.channelDao(), categoryDao = db.categoryDao(), favoriteDao = db.favoriteDao(),
            categoryFlowCache = mock(), preferencesRepository = preferences,
            parentalControlManager = mock { on { unlockedCategoriesForProvider(any()) } doReturn flowOf(emptySet()) },
            xtreamStreamUrlResolver = mock(), providerSnapshotDao = snapshots, providerConfigurationCodec = mock(),
            foldedSearch = index
        )
        val movies = MovieRepositoryImpl(
            movieDao = db.movieDao(), categoryDao = mock(), providerDao = mock(), preferencesRepository = preferences,
            favoriteDao = db.favoriteDao(), playbackHistoryDao = db.playbackHistoryDao(), playbackHistoryRepository = mock(),
            xtreamStreamUrlResolver = mock(), movieCategoryHydrationDao = mock(), syncMetadataRepository = mock(),
            xtreamContentIndexDao = mock(), xtreamIndexJobDao = mock(), syncManager = mock(),
            transactionRunner = object : com.streamvault.data.local.DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            stalkerRequestCoordinator = com.streamvault.data.remote.stalker.StalkerRequestCoordinator(),
            providerCapabilityResolver = mock(), typedProviderClientFactory = mock(),
            vodGroupIndex = VodGroupIndex.Unavailable, foldedSearch = index
        )
        val series = SeriesRepositoryImpl(
            seriesDao = db.seriesDao(), episodeDao = db.episodeDao(), categoryDao = mock(), favoriteDao = db.favoriteDao(),
            playbackHistoryDao = db.playbackHistoryDao(), playbackHistoryRepository = mock(), providerDao = mock(),
            preferencesRepository = preferences, xtreamStreamUrlResolver = mock(), xtreamContentIndexDao = mock(),
            xtreamIndexJobDao = mock(), syncManager = mock(), seriesCategoryHydrationDao = mock(),
            stalkerRequestCoordinator = com.streamvault.data.remote.stalker.StalkerRequestCoordinator(),
            providerCapabilityResolver = mock(), typedProviderClientFactory = mock(),
            vodGroupIndex = VodGroupIndex.Unavailable, episodeMetadata = mock(), foldedSearch = index
        )
        val search = SearchRepositoryImpl(
            searchDao = db.searchDao(), channelRepository = channels, movieRepository = movies, seriesRepository = series,
            providerDao = providers, stalkerIndexJobDao = mock(), providerSnapshotDao = snapshots, vodRepository = portal,
            preferencesRepository = preferences, favoriteDao = db.favoriteDao(), foldedSearch = index
        )

        suspend fun setProviderType(type: ProviderType) {
            val entity = ProviderEntity(id = P, name = "P", type = type, serverUrl = "https://example.org")
            whenever(providers.getById(P)).thenReturn(entity)
        }

        /** Adds the titles to all three sections; ids start at [firstId]. */
        suspend fun add(
            firstId: Long, names: List<String>, category: Long = VISIBLE, adult: Boolean = false, locked: Boolean = false
        ) {
            val rows = names.mapIndexed { i, name -> firstId + i to name }
            db.channelDao().insertAll(rows.map { (id, name) ->
                ChannelEntity(id = id, streamId = id, name = name, providerId = P, categoryId = category, isAdult = adult, isUserProtected = locked, logicalGroupId = "g$id")
            })
            db.movieDao().insertAll(rows.map { (id, name) ->
                MovieEntity(id = id, streamId = id, name = name, providerId = P, categoryId = category, isAdult = adult, isUserProtected = locked)
            })
            db.seriesDao().insertAll(rows.map { (id, name) ->
                SeriesEntity(id = id, seriesId = id, name = name, providerId = P, categoryId = category, isAdult = adult, isUserProtected = locked)
            })
        }

        suspend fun global(query: String, limit: Int = 20): SearchRepositoryResult =
            search.searchContent(P, query, true, true, true, limit).toListUntilDone().last()

        suspend fun movieList(query: String, category: Long? = null, sort: LibrarySortBy = LibrarySortBy.LIBRARY) =
            movies.browseMovies(LibraryBrowseQuery(providerId = P, categoryId = category, searchQuery = query, sortBy = sort, limit = 20))
                .first().items.map(Movie::id)

        suspend fun seriesList(query: String, category: Long? = null, sort: LibrarySortBy = LibrarySortBy.LIBRARY) =
            series.browseSeries(LibraryBrowseQuery(providerId = P, categoryId = category, searchQuery = query, sortBy = sort, limit = 20))
                .first().items.map(Series::id)
    }

    /** The results stay live, so the flow never ends: read up to the first value that no longer searches. */
    private suspend fun kotlinx.coroutines.flow.Flow<SearchRepositoryResult>.toListUntilDone(): List<SearchRepositoryResult> {
        val seen = mutableListOf<SearchRepositoryResult>()
        withTimeout(20_000) { first { seen += it; !it.isSearching } }
        return seen
    }

    private fun onBothIndexes(block: suspend Fixture.(CoroutineScope) -> Unit) = runBlocking<Unit>(Dispatchers.Default) {
        for (folded in listOf(false, true)) {
            val fixture = Fixture(folded)
            try {
                fixture.db.providerDao().insert(
                    ProviderEntity(id = P, name = "P", type = ProviderType.M3U, serverUrl = "https://example.org")
                )
                fixture.db.openHelper.writableDatabase.execSQL(
                    "INSERT INTO provider_configs (provider_id, type, schema_version, configuration_generation, identity_key, " +
                        "encrypted_config_json, guide_source_policy, channel_logo_source_policy, updated_at) " +
                        "VALUES ($P, 'M3U', 1, 1, 'p', '{}', 'AUTO', 'SUPPLIER_PREFERRED', 1)"
                )
                fixture.setProviderType(ProviderType.M3U)
                fixture.block(this)
            } finally {
                fixture.db.close()
            }
        }
    }

    private fun Fixture.assertAllSections(what: String, result: SearchRepositoryResult, vararg ids: Long) {
        assertWithMessage("$label, $what, channels").that(result.channels.map(Channel::id)).containsExactlyElementsIn(ids.toList())
        assertWithMessage("$label, $what, movies").that(result.movies.map(Movie::id)).containsExactlyElementsIn(ids.toList())
        assertWithMessage("$label, $what, series").that(result.series.map(Series::id)).containsExactlyElementsIn(ids.toList())
    }

    @Test
    fun `hidden, adult and protected items do not use up the limit`() = onBothIndexes {
        // Every hidden title sorts before the visible ones; Latin and a script with spelling variants.
        for ((base, word) in listOf(0L to "Grandin", 10_000L to "أحمد")) {
            add(base + 1, (1..300).map { "$word %04d".format(it) }, category = HIDDEN)
            add(base + 301, (301..600).map { "$word %04d".format(it) }, adult = true)
            add(base + 601, (601..900).map { "$word %04d".format(it) }, locked = true)
            add(base + 901, listOf("$word 0901", "$word 0902"))
        }
        hiddenCategories = setOf(HIDDEN)
        parentalLevel.value = 3

        for ((base, query) in listOf(0L to "grandin", 10_000L to "احمد")) {
            val visible = listOf(base + 901, base + 902)
            assertAllSections(query, global(query), *visible.toLongArray())
            assertWithMessage("$label $query channel search").that(channels.searchChannels(P, query).first().map(Channel::id))
                .containsAtLeastElementsIn(visible)
            for (sort in listOf(LibrarySortBy.LIBRARY, LibrarySortBy.UPDATED)) for (category in listOf(null, VISIBLE)) {
                assertWithMessage("$label $query movies $sort $category").that(movieList(query, category, sort)).containsExactlyElementsIn(visible)
                assertWithMessage("$label $query series $sort $category").that(seriesList(query, category, sort)).containsExactlyElementsIn(visible)
            }
        }
    }

    @Test
    fun `a group match is shown when every channel name match is hidden`() = onBothIndexes {
        for ((base, word) in listOf(0L to "Sports", 10L to "رياضة")) {
            db.channelDao().insertAll(listOf(
                channel(base + 1, word),
                channel(base + 2, "One", group = word),
                channel(base + 3, word, category = HIDDEN),
                channel(base + 4, "Two", category = HIDDEN, group = word)
            ))
            hiddenChannels = setOf(base + 1)
            hiddenCategories = setOf(HIDDEN)

            assertWithMessage("$label $word category").that(channels.searchChannelsByCategory(P, VISIBLE, word).first().map(Channel::id))
                .containsExactly(base + 2)
            assertWithMessage("$label $word paged").that(channels.searchChannelsByCategoryPaged(P, VISIBLE, word, 60).first().channels.map(Channel::id))
                .containsExactly(base + 2)
            assertWithMessage("$label $word provider").that(channels.searchChannels(P, word).first().map(Channel::id))
                .containsExactly(base + 2)
        }
    }

    @Test
    fun `every category is searched by its group name however many match`() = onBothIndexes {
        db.channelDao().insertAll((1L..600L).map { channel(it, "One $it", category = 1000 + it, group = "Sports $it") })

        val found = (1L..600L).filter { channels.searchChannelsByCategory(P, 1000 + it, "sports").first().map(Channel::id) == listOf(it) }

        assertWithMessage(label).that(found).hasSize(600)
    }

    private fun channel(id: Long, name: String, category: Long = VISIBLE, group: String? = null) = ChannelEntity(
        id = id, streamId = id, name = name, providerId = P, categoryId = category, groupTitle = group, logicalGroupId = "g$id"
    )

    @Test
    fun `a genre match is shown when every title match is hidden`() = onBothIndexes {
        add(1, listOf("دراما 1", "دراما 2"), category = HIDDEN)
        db.movieDao().insertAll(listOf(MovieEntity(id = 9, streamId = 9, name = "Lupin", genre = "دراما", providerId = P, categoryId = VISIBLE)))
        db.seriesDao().insertAll(listOf(SeriesEntity(id = 9, seriesId = 9, name = "Lupin", genre = "دراما", providerId = P, categoryId = VISIBLE)))
        hiddenCategories = setOf(HIDDEN)

        val result = global("دراما")
        assertWithMessage(label).that(result.movies.map(Movie::id)).containsExactly(9L)
        assertWithMessage(label).that(result.series.map(Series::id)).containsExactly(9L)
        assertWithMessage(label).that(movies.searchMovies(P, "دراما").first().map(Movie::id)).containsExactly(9L)
        assertWithMessage(label).that(series.searchSeries(P, "دراما").first().map(Series::id)).containsExactly(9L)
        for (sort in listOf(LibrarySortBy.LIBRARY, LibrarySortBy.UPDATED)) {
            assertWithMessage("$label $sort").that(movieList("دراما", sort = sort)).containsExactly(9L)
            assertWithMessage("$label $sort").that(seriesList("دراما", sort = sort)).containsExactly(9L)
        }
    }

    @Test
    fun `more matching genres than SQLite can bind are paged in title order`() = runBlocking<Unit>(Dispatchers.Default) {
        val fixture = Fixture(folded = true)
        try {
            fixture.db.providerDao().insert(ProviderEntity(id = P, name = "P", type = ProviderType.M3U, serverUrl = "https://example.org"))
            val ids = (1L..1_200L).toList()
            fixture.db.movieDao().insertAll(ids.map {
                MovieEntity(id = it, streamId = it, name = "Movie", sortName = "%05d".format(9_999 - it), genre = "دراما $it", providerId = P, categoryId = VISIBLE)
            } + MovieEntity(id = 5_000, streamId = 5_000, name = "Other", genre = "رعب", providerId = P, categoryId = VISIBLE))
            fixture.db.seriesDao().insertAll(ids.map {
                SeriesEntity(id = it, seriesId = it, name = "Series", sortName = "%05d".format(9_999 - it), categoryName = "دراما $it", providerId = P, categoryId = VISIBLE)
            })
            val search = FoldedCatalogSearch(fixture.db.foldedSearchDao(), fixture.db.searchIndexFillDao())
            val pages = (0 until 1_200 step 500)
            assertWithMessage("movies").that(pages.flatMap { search.movieFallbackIds(P, null, "دراما", 500, it) }).isEqualTo(ids.reversed())
            assertWithMessage("series").that(pages.flatMap { search.seriesFallbackIds(P, null, "دراما", 500, it) }).isEqualTo(ids.reversed())
        } finally {
            fixture.db.close()
        }
    }

    @Test
    fun `names of one letter and a sign are matched as written`() = onBothIndexes {
        add(1, listOf("C+ Action", "Canal Cinema", "E! News", "Elite Europe", "Best of C+"))

        for ((query, ids) in listOf("C+" to listOf(1L, 5L), "c+" to listOf(1L, 5L), "E!" to listOf(3L))) {
            assertAllSections(query, global(query), *ids.toLongArray())
            assertWithMessage("$label $query channels").that(channels.searchChannels(P, query).first().map(Channel::id)).containsExactlyElementsIn(ids)
            for (category in listOf(ChannelRepository.ALL_CHANNELS_ID, VISIBLE)) {
                assertWithMessage("$label $query channel list $category")
                    .that(channels.searchChannelsByCategory(P, category, query).first().map(Channel::id)).containsExactlyElementsIn(ids)
            }
            for (sort in listOf(LibrarySortBy.LIBRARY, LibrarySortBy.UPDATED)) for (category in listOf(null, VISIBLE)) {
                assertWithMessage("$label $query movies $sort $category").that(movieList(query, category, sort)).containsExactlyElementsIn(ids)
                assertWithMessage("$label $query series $sort $category").that(seriesList(query, category, sort)).containsExactlyElementsIn(ids)
            }
        }
    }

    @Test
    fun `shown results follow lock and favourite changes but keep the same items`() = onBothIndexes { scope ->
        add(1, listOf("أحمد"))
        val latest = MutableStateFlow(SearchRepositoryResult(isSearching = true))
        val shown = scope.launch { search.searchContent(P, "أحمد", true, true, true, 20).collect { latest.value = it } }
        try {
            withTimeout(20_000) { latest.first { !it.isSearching } }
            assertAllSections("before", latest.value, 1L)
            assertWithMessage(label).that(latest.value.channels.single().isUserProtected).isFalse()

            for ((table, type) in listOf("channels" to ContentType.LIVE, "movies" to ContentType.MOVIE, "series" to ContentType.SERIES)) {
                db.favoriteDao().insert(FavoriteEntity(providerId = P, contentId = 1, contentType = type))
                db.openHelper.writableDatabase.execSQL("UPDATE $table SET is_user_protected = 1")
            }
            db.invalidationTracker.refreshVersionsAsync()
            add(2, listOf("أحمد زكي"))

            withTimeout(20_000) {
                latest.first {
                    it.channels.single().run { isFavorite && isUserProtected } &&
                        it.movies.single().run { isFavorite && isUserProtected } &&
                        it.series.single().run { isFavorite && isUserProtected }
                }
            }
            assertAllSections("after", latest.value, 1L)
        } finally {
            shown.cancelAndJoin()
        }
    }

    @Test
    fun `a grouped channel found by a variant that is not selected is shown once`() = onBothIndexes {
        db.channelDao().insertAll(
            listOf("Sports One HD", "Sports One 4K", "Sports One SD").mapIndexed { i, name ->
                ChannelEntity(id = i + 1L, streamId = i + 1L, name = name, providerId = P, categoryId = VISIBLE, logicalGroupId = "sports-one")
            }
        )

        val selected = global("sports one").channels.single()
        assertWithMessage(label).that(selected.allVariantRawIds()).containsExactly(1L, 2L, 3L)
        for (quality in listOf("hd", "4k", "sd")) {
            assertWithMessage("$label $quality").that(global("sports one $quality").channels.map(Channel::id)).containsExactly(selected.id)
        }
    }

    @Test
    fun `portal results follow the local ones with their stored locks`() = onBothIndexes {
        setProviderType(ProviderType.STALKER_PORTAL)
        add(1, listOf("Grandin"))
        add(5, listOf("Another Title"), locked = true)
        whenever(portal.searchVod(P, "grandin", 1)).thenReturn(
            Result.success(
                VodSearchResult(
                    items = listOf(VodCatalogItem.MovieItem(Movie(id = 5L, name = "Another Title"))),
                    totalCount = 1, page = 1, pageSize = 14, hasMore = false
                )
            )
        )

        val result = global("grandin")

        assertWithMessage(label).that(result.movies.map(Movie::id)).containsExactly(1L, 5L).inOrder()
        assertWithMessage(label).that(result.movies.last().isUserProtected).isTrue()
        assertWithMessage(label).that(result.series.map(Series::id)).containsExactly(1L)
    }

    private companion object {
        const val P = 1L
        const val VISIBLE = 5L
        const val HIDDEN = 6L
    }
}
