package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.combined.CombinedAwareMovieRepository
import com.streamvault.data.repository.combined.CombinedAwareSeriesRepository
import com.streamvault.data.repository.combined.CombinedVodFanOut
import com.streamvault.data.repository.combined.VodItemFields
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.FeaturedPoolOrder
import com.streamvault.domain.model.FeaturedPoolRequest
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibraryFilterBy
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Filters and sorts reach the whole category, not only the newest 200 titles. Runs the real SQL. */
@RunWith(RobolectricTestRunner::class)
class VodLibraryBrowseTest {
    private lateinit var database: StreamVaultDatabase
    private val preferences: PreferencesRepository = mock()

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
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.vodDuplicateHandlingMode).thenReturn(flowOf(VodDuplicateHandlingMode.SHOW_ALL))
        whenever(preferences.vodVariantPreferenceMode).thenReturn(flowOf(VodVariantPreferenceMode.BALANCED))
        whenever(preferences.vodVariantSelections).thenReturn(flowOf(emptyMap()))
        whenever(preferences.vodVariantObservations).thenReturn(flowOf(emptyMap()))
        whenever(preferences.preferredAudioLanguage).thenReturn(flowOf(null))
    }

    @After
    fun close() {
        database.close()
    }

    /** 300 movies; a higher id was added later, is released earlier and is rated lower. */
    private suspend fun insertMovies(count: Int = 300, change: (MovieEntity) -> MovieEntity = { it }) {
        database.movieDao().insertAll(
            (1..count).map { index ->
                change(
                    MovieEntity(
                        id = index.toLong(),
                        streamId = index.toLong(),
                        name = "Movie %04d".format(index),
                        providerId = PROVIDER,
                        categoryId = CATEGORY,
                        addedAt = index.toLong(),
                        releaseDate = "%04d-01-01".format(2400 - index),
                        rating = (count - index + 1) / 100f
                    )
                )
            }
        )
    }

    private suspend fun browseMovies(
        filter: LibraryFilterType,
        sort: LibrarySortBy,
        limit: Int,
        offset: Int = 0,
        categoryId: Long? = CATEGORY
    ) = movieRepository().browseMovies(
        LibraryBrowseQuery(
            providerId = PROVIDER,
            categoryId = categoryId,
            sortBy = sort,
            filterBy = LibraryFilterBy(filter),
            offset = offset,
            limit = limit
        )
    ).first()

    @Test
    fun `an Arabic search finds both spellings in the first result`() = runBlocking<Unit> {
        val names = listOf("\u0623\u062d\u0645\u062f", "\u0627\u062d\u0645\u062f")
        database.movieDao().insertAll(
            names.mapIndexed { index, name ->
                MovieEntity(id = index + 1L, streamId = index + 1L, name = name, providerId = PROVIDER)
            }
        )

        val searched = movieRepository().searchMovies(PROVIDER, names[1]).first()
        val browsed = movieRepository().browseMovies(
            LibraryBrowseQuery(providerId = PROVIDER, searchQuery = names[1], limit = 10)
        ).first()

        assertThat(searched.map { it.id }).containsExactly(1L, 2L)
        assertThat(browsed.items.map { it.id }).containsExactly(1L, 2L)
    }

    @Test
    fun `hidden categories do not use up the search results`() = runBlocking<Unit> {
        // 250 hidden matches come before the three visible ones by name.
        val names = (1..250).map { "\u0424\u0438\u043b\u044c\u043c %04d".format(it) } +
            (251..253).map { "\u0424\u0438\u043b\u044c\u043c %04d".format(it) }
        database.movieDao().insertAll(
            names.mapIndexed { index, name ->
                val id = index + 1L
                MovieEntity(
                    id = id, streamId = id, name = name, providerId = PROVIDER,
                    categoryId = if (id <= 250) HIDDEN_CATEGORY else CATEGORY
                )
            }
        )
        database.seriesDao().insertAll(
            names.mapIndexed { index, name ->
                val id = index + 1L
                SeriesEntity(
                    id = id, seriesId = id, name = name, providerId = PROVIDER,
                    categoryId = if (id <= 250) HIDDEN_CATEGORY else CATEGORY
                )
            }
        )
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(setOf(HIDDEN_CATEGORY)))
        val query = "\u0424\u0438\u043b\u044c\u043c"

        assertThat(movieRepository().searchMovies(PROVIDER, query).first().map { it.id })
            .containsExactly(251L, 252L, 253L)
        assertThat(seriesRepository().searchSeries(PROVIDER, query).first().map { it.id })
            .containsExactly(251L, 252L, 253L)
    }

    @Test
    fun `a search under All reads past a first page that is mostly hidden`() = runBlocking {
        // More hidden matches than the first read takes, all before the 100 visible ones by name.
        insertMovies(count = 900) { if (it.id <= 800) it.copy(categoryId = HIDDEN_CATEGORY) else it }
        database.seriesDao().insertAll(
            (1L..900L).map {
                SeriesEntity(
                    id = it, seriesId = it, name = "Series %04d".format(it), providerId = PROVIDER,
                    categoryId = if (it <= 800) HIDDEN_CATEGORY else CATEGORY
                )
            }
        )
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(setOf(HIDDEN_CATEGORY)))
        val movies = movieRepository()
        val series = seriesRepository()

        for (offset in listOf(0, 60)) {
            val query = LibraryBrowseQuery(providerId = PROVIDER, offset = offset, limit = 60)
            val moviePage = movies.browseMovies(query.copy(searchQuery = "movie")).first()
            val seriesPage = series.browseSeries(query.copy(searchQuery = "series")).first()

            for (page in listOf(moviePage, seriesPage)) {
                assertThat(page.items).hasSize(if (offset == 0) 60 else 40)
                assertThat(page.totalCount).isEqualTo(100)
                assertThat(page.hasNextPage).isEqualTo(offset == 0)
            }
        }
    }

    @Test
    fun `unwatched reaches past 200 titles and pages to the end`() = runBlocking {
        insertMovies()
        (1L..10L).forEach { watch(it, ContentType.MOVIE, resumeMs = 1_000L) }

        val all = browseMovies(LibraryFilterType.UNWATCHED, LibrarySortBy.LIBRARY, limit = 300)
        assertThat(all.items).hasSize(290)
        assertThat(all.totalCount).isEqualTo(290)

        val last = browseMovies(LibraryFilterType.UNWATCHED, LibrarySortBy.LIBRARY, limit = 60, offset = 240)
        assertThat(last.items.map { it.id }).containsExactlyElementsIn(251L..300L).inOrder()
    }

    @Test
    fun `a watched mark without any position counts as watched`() = runBlocking {
        insertMovies(count = 3)
        // Imported from Trakt for a title whose duration is unknown.
        watch(1L, ContentType.MOVIE, resumeMs = 0L, status = "COMPLETED_AUTO")
        watch(2L, ContentType.MOVIE, resumeMs = 1_000L, status = "COMPLETED_AUTO")

        assertThat(browseMovies(LibraryFilterType.UNWATCHED, LibrarySortBy.RATING, limit = 10).items.map { it.id })
            .containsExactly(3L)
        assertThat(browseMovies(LibraryFilterType.IN_PROGRESS, LibrarySortBy.RATING, limit = 10).items).isEmpty()
    }

    @Test
    fun `filtered sorts are ordered over the whole category`() = runBlocking {
        insertMovies()
        // The oldest additions: outside the newest 200.
        listOf(1L, 2L, 3L).forEach { favorite(it, ContentType.MOVIE) }

        // The best rated and latest released movie is also the oldest addition.
        assertThat(browseMovies(LibraryFilterType.UNWATCHED, LibrarySortBy.RATING, limit = 1).items.single().id)
            .isEqualTo(1L)
        assertThat(browseMovies(LibraryFilterType.ALL, LibrarySortBy.RELEASE, limit = 1).items.single().id)
            .isEqualTo(1L)
        assertThat(browseMovies(LibraryFilterType.RECENTLY_UPDATED, LibrarySortBy.RELEASE, limit = 300).items)
            .hasSize(300)
        assertThat(browseMovies(LibraryFilterType.FAVORITES, LibrarySortBy.RATING, limit = 60).items.map { it.id })
            .containsExactly(1L, 2L, 3L).inOrder()
        val topRated = browseMovies(LibraryFilterType.TOP_RATED, LibrarySortBy.RATING, limit = 60, offset = 240)
        assertThat(topRated.totalCount).isEqualTo(300)
        assertThat(topRated.items.map { it.id }).containsExactlyElementsIn(241L..300L).inOrder()
        assertThat(browseMovies(LibraryFilterType.TOP_RATED, LibrarySortBy.TITLE, limit = 2).items.map { it.id })
            .containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `parental and hidden filters do not shorten a page`() = runBlocking {
        insertMovies { movie ->
            when {
                movie.id > 250 -> movie.copy(isAdult = true)
                movie.id > 200 -> movie.copy(categoryId = HIDDEN_CATEGORY)
                else -> movie
            }
        }
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(3))
        whenever(preferences.getHiddenCategoryIds(PROVIDER, ContentType.MOVIE)).thenReturn(flowOf(setOf(HIDDEN_CATEGORY)))

        val page = browseMovies(LibraryFilterType.UNWATCHED, LibrarySortBy.UPDATED, limit = 60, categoryId = null)

        assertThat(page.items.map { it.id }).containsExactlyElementsIn((141L..200L).reversed()).inOrder()
        assertThat(page.totalCount).isEqualTo(200)
    }

    @Test
    fun `at the hidden level rows are filled with visible movies and counts leave the others out`() = runBlocking<Unit> {
        insertMovies { movie ->
            when {
                movie.id > 290 -> movie.copy(isAdult = true)
                movie.id > 280 -> movie.copy(isUserProtected = true)
                else -> movie
            }
        }
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(3))
        val repository = movieRepository()

        assertThat(repository.getFreshPreview(PROVIDER, 20).first().map { it.id })
            .containsExactlyElementsIn((261L..280L).reversed()).inOrder()
        assertThat(repository.getFreshPreviewExcludingHiddenCategories(PROVIDER, setOf(HIDDEN_CATEGORY), 20).first())
            .hasSize(20)
        assertThat(repository.getLibraryCount(PROVIDER).first()).isEqualTo(280)
        assertThat(repository.getCategoryItemCounts(PROVIDER).first()).containsExactly(CATEGORY, 280)
    }

    @Test
    fun `at the hidden level a category page is filled with visible titles`() = runBlocking<Unit> {
        insertMovies { if (it.id > 280) it.copy(isAdult = true) else it }
        database.seriesDao().insertAll(
            (1L..300L).map {
                SeriesEntity(
                    id = it, seriesId = it, name = "Series %04d".format(it), providerId = PROVIDER,
                    categoryId = CATEGORY, lastModified = it, isUserProtected = it > 280
                )
            }
        )
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(3))

        assertThat(movieRepository().getMoviesByCategoryPage(PROVIDER, CATEGORY, 20, 20).first().map { it.id })
            .containsExactlyElementsIn((241L..260L).reversed()).inOrder()
        assertThat(seriesRepository().getSeriesByCategoryPage(PROVIDER, CATEGORY, 20, 20).first().map { it.id })
            .containsExactlyElementsIn((241L..260L).reversed()).inOrder()
    }

    @Test
    fun `more hidden categories than can be bound are still left out before the row limit`() = runBlocking<Unit> {
        // Everything newer and better rated than the 20 wanted rows is hidden.
        val hidden = (1_000L..2_100L).toSet()
        insertMovies { movie ->
            if (movie.id > 100) movie.copy(categoryId = 1_000L + movie.id, rating = 9f) else movie
        }
        database.seriesDao().insertAll(
            (1L..300L).map {
                SeriesEntity(
                    id = it, seriesId = it, name = "Series %04d".format(it), providerId = PROVIDER,
                    categoryId = if (it > 100) 1_000L + it else CATEGORY, lastModified = it,
                    rating = if (it > 100) 9f else it / 100f
                )
            }
        )
        val movies = movieRepository()
        val series = seriesRepository()
        val newest = (81L..100L).reversed()

        assertThat(movies.getFreshPreviewExcludingHiddenCategories(PROVIDER, hidden, 20).first().map { it.id })
            .containsExactlyElementsIn(newest).inOrder()
        assertThat(movies.getTopRatedPreviewExcludingHiddenCategories(PROVIDER, hidden, 20).first().map { it.id })
            .containsExactlyElementsIn(1L..20L).inOrder()
        assertThat(series.getFreshPreviewExcludingHiddenCategories(PROVIDER, hidden, 20).first().map { it.id })
            .containsExactlyElementsIn(newest).inOrder()
        assertThat(series.getTopRatedPreviewExcludingHiddenCategories(PROVIDER, hidden, 20).first().map { it.id })
            .containsExactlyElementsIn(newest).inOrder()
        for (order in FeaturedPoolOrder.entries) {
            val request = FeaturedPoolRequest(order, hidden, excludeAdult = true, seed = 3, limit = 20)
            val movieIds = movies.getFeaturedPool(PROVIDER, request).first().map { it.id }
            val seriesIds = series.getFeaturedPool(PROVIDER, request).first().map { it.id }
            for (ids in listOf(movieIds, seriesIds)) {
                assertThat(ids).hasSize(20)
                assertThat(ids.max()).isAtMost(100L)
            }
        }
    }

    @Test
    fun `a short query under All reads past hidden categories`() = runBlocking<Unit> {
        insertMovies { if (it.id > 20) it.copy(categoryId = HIDDEN_CATEGORY) else it }
        whenever(preferences.getHiddenCategoryIds(PROVIDER, ContentType.MOVIE)).thenReturn(flowOf(setOf(HIDDEN_CATEGORY)))

        val page = movieRepository().browseMovies(
            LibraryBrowseQuery(
                providerId = PROVIDER,
                searchQuery = "M",
                filterBy = LibraryFilterBy(LibraryFilterType.UNWATCHED),
                limit = 60
            )
        ).first()

        assertThat(page.items.map { it.id }).containsExactlyElementsIn(1L..20L)
    }

    @Test
    fun `all movies and its count leave out hidden and excluded categories`() = runBlocking {
        insertMovies { movie ->
            when {
                movie.id > 250 -> movie.copy(categoryId = EXCLUDED_CATEGORY)
                movie.id > 200 -> movie.copy(categoryId = HIDDEN_CATEGORY)
                else -> movie
            }
        }
        whenever(preferences.getHiddenCategoryIds(PROVIDER, ContentType.MOVIE)).thenReturn(flowOf(setOf(HIDDEN_CATEGORY)))

        val page = movieRepository().browseMovies(
            LibraryBrowseQuery(providerId = PROVIDER, limit = 60, excludedCategoryIds = setOf(EXCLUDED_CATEGORY))
        ).first()

        assertThat(page.items.map { it.id }).containsExactlyElementsIn((141L..200L).reversed()).inOrder()
        assertThat(page.totalCount).isEqualTo(200)
    }

    @Test
    fun `grouped duplicates are filtered and paged over the whole category`() = runBlocking {
        insertMovies { movie ->
            // Ids 1 and 2 are two copies of one film.
            if (movie.id <= 2) movie.copy(name = "Arrival ${if (movie.id == 1L) "HD" else "4K"}", year = "2016", releaseDate = "2016-11-11")
            else movie
        }
        whenever(preferences.vodDuplicateHandlingMode).thenReturn(flowOf(VodDuplicateHandlingMode.SMART))

        val result = browseMovies(LibraryFilterType.UNWATCHED, LibrarySortBy.TITLE, limit = 300)

        assertThat(result.totalCount).isEqualTo(299)
        assertThat(result.items).hasSize(299)
    }

    @Test
    fun `every movie filter and sort pair runs`() = runBlocking {
        insertMovies(count = 5)
        watch(1L, ContentType.MOVIE, resumeMs = 1_000L)
        favorite(2L, ContentType.MOVIE)

        for (filter in LibraryFilterType.entries) {
            for (sort in LibrarySortBy.entries) {
                for (category in listOf(CATEGORY, null)) {
                    val expected = when (filter) {
                        LibraryFilterType.FAVORITES, LibraryFilterType.IN_PROGRESS -> 1
                        LibraryFilterType.UNWATCHED -> 4
                        else -> 5
                    }
                    assertThat(browseMovies(filter, sort, limit = 10, categoryId = category).items).hasSize(expected)
                }
            }
        }
    }

    @Test
    fun `series filters and sorts reach past 200 titles`() = runBlocking {
        database.seriesDao().insertAll(
            (1..250).map { index ->
                SeriesEntity(
                    id = index.toLong(),
                    seriesId = index.toLong(),
                    name = "Series %04d".format(index),
                    providerId = PROVIDER,
                    categoryId = CATEGORY,
                    lastModified = index.toLong(),
                    releaseDate = "%04d-01-01".format(2400 - index),
                    rating = (251 - index) / 100f
                )
            }
        )
        // Series 1 is finished, series 2 is half watched.
        database.episodeDao().insertAll(
            listOf(1L, 2L).map { EpisodeEntity(id = it, title = "E", episodeNumber = 1, seasonNumber = 1, seriesId = it, providerId = PROVIDER) }
        )
        watch(1L, ContentType.SERIES_EPISODE, resumeMs = 100L, totalMs = 100L, seriesId = 1L)
        watch(2L, ContentType.SERIES_EPISODE, resumeMs = 10L, totalMs = 100L, seriesId = 2L)
        favorite(3L, ContentType.SERIES)
        val repository = seriesRepository()

        suspend fun browse(filter: LibraryFilterType, sort: LibrarySortBy, category: Long? = CATEGORY) =
            repository.browseSeries(
                LibraryBrowseQuery(
                    providerId = PROVIDER,
                    categoryId = category,
                    sortBy = sort,
                    filterBy = LibraryFilterBy(filter),
                    offset = 0,
                    limit = 300
                )
            ).first()

        val unwatched = browse(LibraryFilterType.UNWATCHED, LibrarySortBy.RATING)
        assertThat(unwatched.items).hasSize(249)
        assertThat(unwatched.totalCount).isEqualTo(249)
        assertThat(unwatched.items.first().id).isEqualTo(2L)
        assertThat(browse(LibraryFilterType.ALL, LibrarySortBy.RELEASE).items.first().id).isEqualTo(1L)
        assertThat(browse(LibraryFilterType.IN_PROGRESS, LibrarySortBy.WATCH_COUNT).items.map { it.id })
            .containsExactly(2L)
        for (filter in LibraryFilterType.entries) {
            for (sort in LibrarySortBy.entries) {
                for (category in listOf(CATEGORY, null)) {
                    val expected = when (filter) {
                        LibraryFilterType.FAVORITES, LibraryFilterType.IN_PROGRESS -> 1
                        LibraryFilterType.UNWATCHED -> 249
                        else -> 250
                    }
                    assertThat(browse(filter, sort, category).items).hasSize(expected)
                }
            }
        }
    }

    @Test
    fun `a combined source merges movies in the order of each member's query`() = runBlocking {
        database.movieDao().insertAll(
            MIXED_NAMES.mapIndexed { index, name ->
                val id = index + 1L
                MovieEntity(
                    id = id,
                    streamId = id,
                    name = name,
                    providerId = PROVIDER,
                    addedAt = id * 5 % 13,
                    releaseDate = if (index % 3 == 0) null else "20%02d-01-01".format(id * 7 % 13),
                    year = if (index % 2 == 0) "19%02d".format(id * 3 % 13) else null,
                    rating = (id * 11 % 7).toFloat(),
                    lastWatchedAt = id * 9 % 13
                )
            }
        )
        (1L..6L).forEach { watch(it, ContentType.MOVIE, resumeMs = 1_000L) }
        (1L..8L).forEach { favorite(it, ContentType.MOVIE) }
        val repository = movieRepository()

        assertMergeFollowsMembers(CombinedAwareMovieRepository.MOVIE_FIELDS) { query ->
            repository.browseMovies(query).first()
        }
    }

    @Test
    fun `a combined source merges series in the order of each member's query`() = runBlocking {
        database.seriesDao().insertAll(
            MIXED_NAMES.mapIndexed { index, name ->
                val id = index + 1L
                SeriesEntity(
                    id = id,
                    seriesId = id,
                    name = name,
                    providerId = PROVIDER,
                    lastModified = id * 5 % 13,
                    releaseDate = if (index % 3 == 0) null else "20%02d-01-01".format(id * 7 % 13),
                    rating = (id * 11 % 7).toFloat()
                )
            }
        )
        database.episodeDao().insertAll(
            (1L..6L).map { EpisodeEntity(id = it, title = "E", episodeNumber = 1, seasonNumber = 1, seriesId = it, providerId = PROVIDER) }
        )
        (1L..6L).forEach { watch(it, ContentType.SERIES_EPISODE, resumeMs = 10L, totalMs = 100L, seriesId = it) }
        (1L..8L).forEach { favorite(it, ContentType.SERIES) }
        val repository = seriesRepository()

        // As the combined repository: series rows carry no watch time, and [watch] stores the id as the time.
        assertMergeFollowsMembers(
            CombinedAwareSeriesRepository.SERIES_FIELDS,
            lastWatchedAt = { if (it.id <= 6L) it.id else 0L }
        ) { query -> repository.browseSeries(query).first() }
    }

    /** Splits each real result between two members: merging them must give the query's own order again. */
    private suspend fun <T> assertMergeFollowsMembers(
        fields: VodItemFields<T>,
        lastWatchedAt: (T) -> Long = fields.lastWatchedAt,
        browse: suspend (LibraryBrowseQuery) -> PagedResult<T>
    ) {
        val profile = CombinedM3uProfile(
            id = 7,
            name = "Mix",
            members = listOf(1L, 2L).map { CombinedM3uProfileMember(profileId = 7, providerId = it, priority = it.toInt()) }
        )
        val providers = listOf(1L, 2L).map {
            LegacyProvider(id = it, name = "Member $it", type = ProviderType.M3U, serverUrl = "http://member$it")
        }
        val fanOut = CombinedVodFanOut(
            profiles = { flowOf(listOf(profile)) },
            providers = { flowOf(providers) },
            fields = fields
        )
        for (filter in LibraryFilterType.entries) {
            for (sort in LibrarySortBy.entries) {
                val query = LibraryBrowseQuery(
                    providerId = PROVIDER,
                    sortBy = sort,
                    filterBy = LibraryFilterBy(filter),
                    limit = 100
                )
                val own = browse(query).items
                val merged = fanOut.browse(
                    query.copy(providerId = CombinedVodScope.scopeId(7)),
                    categories = { flowOf(emptyList()) },
                    base = { member ->
                        val part = own.filter { fields.id(it) % 2 == member.providerId % 2 }
                        flowOf(PagedResult(part, part.size, 0, member.limit))
                    },
                    lastWatchedAt = lastWatchedAt
                ).items

                assertWithMessage("$filter by $sort").that(own.size).isAtLeast(6)
                assertWithMessage("$filter by $sort").that(merged.map(fields.id))
                    .containsExactlyElementsIn(own.map(fields.id)).inOrder()
            }
        }
    }

    private suspend fun watch(
        contentId: Long,
        type: ContentType,
        resumeMs: Long,
        totalMs: Long = 0L,
        seriesId: Long? = null,
        status: String = "IN_PROGRESS"
    ) {
        database.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = contentId,
                contentType = type,
                providerId = PROVIDER,
                resumePositionMs = resumeMs,
                totalDurationMs = totalMs,
                lastWatchedAt = contentId,
                seriesId = seriesId,
                watchedStatus = status
            )
        )
    }

    private suspend fun favorite(contentId: Long, type: ContentType) {
        database.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = contentId, contentType = type))
    }

    private fun movieRepository() = MovieRepositoryImpl(
        movieDao = database.movieDao(),
        categoryDao = mock(),
        providerDao = mock(),
        preferencesRepository = preferences,
        favoriteDao = database.favoriteDao(),
        playbackHistoryDao = database.playbackHistoryDao(),
        playbackHistoryRepository = mock(),
        xtreamStreamUrlResolver = mock(),
        movieCategoryHydrationDao = mock(),
        syncMetadataRepository = mock(),
        xtreamContentIndexDao = mock(),
        xtreamIndexJobDao = mock(),
        syncManager = mock(),
        transactionRunner = object : com.streamvault.data.local.DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
        },
        stalkerRequestCoordinator = com.streamvault.data.remote.stalker.StalkerRequestCoordinator(),
        providerCapabilityResolver = mock(),
        typedProviderClientFactory = mock(),
        vodGroupIndex = VodGroupIndex.Unavailable,
        foldedSearch = foldedSearchStillFilling()
    )

    private fun seriesRepository() = SeriesRepositoryImpl(
        seriesDao = database.seriesDao(),
        episodeDao = database.episodeDao(),
        categoryDao = mock(),
        favoriteDao = database.favoriteDao(),
        playbackHistoryDao = database.playbackHistoryDao(),
        playbackHistoryRepository = mock(),
        providerDao = mock(),
        preferencesRepository = preferences,
        xtreamStreamUrlResolver = mock(),
        xtreamContentIndexDao = mock(),
        xtreamIndexJobDao = mock(),
        syncManager = mock(),
        seriesCategoryHydrationDao = mock(),
        stalkerRequestCoordinator = com.streamvault.data.remote.stalker.StalkerRequestCoordinator(),
        providerCapabilityResolver = mock(),
        typedProviderClientFactory = mock(),
        vodGroupIndex = VodGroupIndex.Unavailable,
        episodeMetadata = mock(),
        foldedSearch = foldedSearchStillFilling()
    )

    private companion object {
        const val PROVIDER = 1L
        const val CATEGORY = 5L
        const val HIDDEN_CATEGORY = 6L
        const val EXCLUDED_CATEGORY = 777L
        /** Their title order differs from the order of the raw names. */
        val MIXED_NAMES = listOf(
            "zulu", "Apple", "\u00c9lite", "banana", "Mango", "cherry",
            "Zebra", "apricot", "\u00e9cole", "Delta", "echo", "Banana Split"
        )
    }
}
