package com.streamvault.feature.catalog.presentation.movies

import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.launch
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.repository.SearchIndexPauseReason
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.VodMovieVariant
import org.mockito.kotlin.eq
import org.mockito.kotlin.anyOrNull
import com.streamvault.domain.model.VirtualGroup
import com.streamvault.domain.model.Result
import org.mockito.kotlin.verify
import com.streamvault.feature.catalog.presentation.vod.VodCategoryKey
import com.streamvault.domain.model.VodCategoryHydrationRequest
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.usecase.ObserveVodSectionSource
import android.content.Context
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.M3uClassificationRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktCustomList
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.domain.trakt.TraktDiscovery
import com.streamvault.domain.trakt.TraktDiscoveryState
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.FakeTraktCustomLists
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import com.streamvault.feature.catalog.presentation.customListItem
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.NoopTraktWatchlist
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MoviesViewModelTest {

    private val scheduler = TestCoroutineScheduler()

    @get:Rule
    val mainDispatcherRule = CatalogMainDispatcherRule(UnconfinedTestDispatcher(scheduler))

    private val context: Context = mock<Context>().also { ctx ->
        whenever(ctx.getString(any())).thenAnswer { "resource-${it.arguments[0]}" }
    }
    private val provider = LegacyProvider(
        id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.test"
    )
    private val category = Category(id = 5L, name = "Action", type = ContentType.MOVIE)

    @Suppress("UNCHECKED_CAST")
    private val flowDefaults = org.mockito.stubbing.Answer<Any?> { invocation ->
        if (Flow::class.java.isAssignableFrom(invocation.method.returnType)) emptyFlow<Any?>()
        else Mockito.RETURNS_DEFAULTS.answer(invocation)
    } as org.mockito.stubbing.Answer<Any>

    private val providerRepository: ProviderRepository = mock(defaultAnswer = flowDefaults)
    private val parentalControlManager: ParentalControlManager = mock(defaultAnswer = flowDefaults)
    private val repository: MovieRepository = mock(defaultAnswer = flowDefaults)
    private val preferencesRepository: PreferencesRepository = mock(defaultAnswer = flowDefaults)
    private val playbackHistoryRepository: PlaybackHistoryRepository = mock(defaultAnswer = flowDefaults)
    private val favoriteRepository: FavoriteRepository = mock(defaultAnswer = flowDefaults)
    private val getContinueWatching: GetContinueWatching = mock(defaultAnswer = flowDefaults)
    private val getCustomCategories: GetCustomCategories = mock(defaultAnswer = flowDefaults)

    private fun stubCommon() {
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(provider)))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(favoriteRepository.getAllFavorites(any<Long>(), any<ContentType>())).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(any<Long>(), any())).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(any(), any()))
            .thenReturn(flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT))
        whenever(repository.getLibraryCount(any())).thenReturn(flowOf(10))
    }

    private fun createViewModel(
        accountState: MutableStateFlow<TraktAccountState> = MutableStateFlow(TraktAccountState()),
        customLists: com.streamvault.domain.trakt.TraktCustomLists = FakeTraktCustomLists(),
        combinedProfile: CombinedM3uProfile? = null,
        combinedProfiles: Flow<List<CombinedM3uProfile>> = flowOf(listOfNotNull(combinedProfile)),
        indexProgress: Flow<SearchIndexProgress> = flowOf(SearchIndexProgress.Ready),
    ): MoviesViewModel {
        val account: TraktAccount = mock()
        whenever(account.state).thenReturn(accountState)
        val discovery: TraktDiscovery = mock()
        whenever(discovery.state).thenReturn(MutableStateFlow(TraktDiscoveryState()))
        return MoviesViewModel(
            appContext = context,
            providerRepository = providerRepository,
            movieRepository = repository,
            preferencesRepository = preferencesRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            favoriteRepository = favoriteRepository,
            getContinueWatching = getContinueWatching,
            removeContinueWatchingItem = mock(),
            markAsWatched = mock(),
            getCustomCategories = getCustomCategories,
            observeVodSectionSource = ObserveVodSectionSource(
                providerRepository,
                mock<CombinedM3uRepository>(defaultAnswer = flowDefaults).also { combined ->
                    // No combined source active: the section follows the active provider.
                    whenever(combined.getActiveLiveSource()).thenReturn(
                        flowOf(combinedProfile?.let { ActiveLiveSource.CombinedM3uSource(it.id) })
                    )
                    whenever(combined.getProfiles()).thenReturn(combinedProfiles)
                }
            ),
            parentalControlManager = parentalControlManager,
            vodParentalAccess = VodParentalAccess(
                preferencesRepository,
                mock<CategoryRepository>(defaultAnswer = flowDefaults),
                mock<ParentalControlManager>(defaultAnswer = flowDefaults),
                repository,
                mock()
            ),
            m3uClassificationRepository = mock<M3uClassificationRepository>(),
            traktFavorites = NoopTraktFavorites(),
            traktAccount = account,
            traktWatchlist = NoopTraktWatchlist(),
            traktCustomLists = customLists,
            searchIndexStatus = object : SearchIndexStatus { override val progress = indexProgress },
            traktDiscovery = discovery,
            librarySyncMonitor = mock(defaultAnswer = flowDefaults),
        )
    }

    @Test
    fun `the search upgrade is shown while a library search that uses the index is open, loading, found or empty`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        val found = listOf(Movie(id = 9L, name = "Lupin", providerId = 1L))
        // null never answers, so the grid keeps loading.
        val pages = mapOf("lupin" to found, "none" to emptyList(), "slow" to null)
        whenever(repository.browseMovies(any())).thenAnswer { call ->
            val query = call.getArgument<LibraryBrowseQuery>(0).searchQuery
            if (query == "slow") {
                kotlinx.coroutines.flow.flow<PagedResult<Movie>> { kotlinx.coroutines.awaitCancellation() }
            } else {
                val items = pages[query].orEmpty()
                flowOf(PagedResult(items = items, totalCount = items.size, offset = 0, limit = 1))
            }
        }
        val index = MutableStateFlow<SearchIndexProgress>(SearchIndexProgress.Running(42))
        val viewModel = createViewModel(indexProgress = index)
        backgroundScope.launch { viewModel.searchIndexProgress.collect { } }
        viewModel.selectFullLibraryBrowse()
        advanceUntilIdle()
        assertThat(viewModel.searchIndexProgress.value).isEqualTo(SearchIndexProgress.Ready)

        pages.forEach { (query, items) ->
            viewModel.setSearchQuery(query)
            // The grid shows its loading state when a category opens, not when only the query changes.
            if (items == null) {
                viewModel.selectCategory(null)
                advanceUntilIdle()
                viewModel.selectFullLibraryBrowse()
            }
            advanceUntilIdle()
            listOf(
                SearchIndexProgress.Running(42),
                SearchIndexProgress.Running(43),
                SearchIndexProgress.Paused(43, SearchIndexPauseReason.PLAYBACK),
                SearchIndexProgress.Paused(43, SearchIndexPauseReason.PROVIDER_SYNC),
                SearchIndexProgress.Failed(43),
            ).forEach { state ->
                index.value = state
                advanceUntilIdle()
                assertThat(viewModel.searchIndexProgress.value).isEqualTo(state)
                if (items == null) {
                    assertThat(viewModel.uiState.value.isLoadingSelectedCategory).isTrue()
                } else {
                    assertThat(viewModel.uiState.value.isLoadingSelectedCategory).isFalse()
                    assertThat(viewModel.uiState.value.selectedCategoryItems.map { it.id }).isEqualTo(items.map { it.id })
                }
            }
        }

        viewModel.setSearchQuery("")
        advanceUntilIdle()
        assertThat(viewModel.searchIndexProgress.value).isEqualTo(SearchIndexProgress.Ready)
    }

    @Test
    fun `an open library search loads again when the search index is complete, other pages do not`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        val queries = mutableListOf<String>()
        whenever(repository.browseMovies(any())).thenAnswer { call ->
            queries += call.getArgument<LibraryBrowseQuery>(0).searchQuery
            flowOf(PagedResult(items = emptyList<Movie>(), totalCount = 0, offset = 0, limit = 1))
        }
        val index = MutableStateFlow<SearchIndexProgress>(SearchIndexProgress.Running(99))
        val viewModel = createViewModel(indexProgress = index)
        viewModel.selectFullLibraryBrowse()
        advanceUntilIdle()
        viewModel.setSearchQuery("احمد")
        advanceUntilIdle()
        val whileFilling = queries.toList()

        index.value = SearchIndexProgress.Ready
        advanceUntilIdle()

        assertThat(whileFilling.last()).isEqualTo("احمد")
        assertThat(queries).isEqualTo(whileFilling + "احمد")

        viewModel.setSearchQuery("")
        advanceUntilIdle()
        val before = queries.size
        index.value = SearchIndexProgress.Running(99)
        advanceUntilIdle()
        assertThat(queries).hasSize(before)
    }

    @Test
    fun `the category counts of an open search load again when the search index is complete`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        whenever(repository.browseMovies(any())).thenReturn(
            flowOf(PagedResult(items = emptyList<Movie>(), totalCount = 0, offset = 0, limit = 1))
        )
        var found = listOf(Movie(id = 9L, name = "أحمد", providerId = 1L, categoryId = 5L))
        whenever(repository.searchMovies(1L, "أحمد")).thenAnswer { flowOf(found) }
        val index = MutableStateFlow<SearchIndexProgress>(SearchIndexProgress.Running(99))
        val viewModel = createViewModel(indexProgress = index)
        viewModel.setSearchQuery("أحمد")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.libraryCount).isEqualTo(1)

        found = found + Movie(id = 10L, name = "احمد", providerId = 1L, categoryId = 5L)
        index.value = SearchIndexProgress.Ready
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.libraryCount).isEqualTo(2)
    }

    @Test
    fun `a combined source offers and creates groups on the title's own provider`() = runTest(scheduler) {
        stubCommon()
        val other = provider.copy(id = 2L, name = "Other")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(provider, other)))
        val profile = CombinedM3uProfile(
            id = 3L,
            name = "Both",
            options = CombinedSourceOptions(includeMovies = true),
            members = listOf(
                CombinedM3uProfileMember(profileId = 3L, providerId = 1L, priority = 0),
                CombinedM3uProfileMember(profileId = 3L, providerId = 2L, priority = 1)
            )
        )
        val firstProvidersGroup = VirtualGroup(id = 11L, providerId = 1L, name = "Kids", contentType = ContentType.MOVIE)
        whenever(favoriteRepository.getGroups(1L, ContentType.MOVIE)).thenReturn(flowOf(listOf(firstProvidersGroup)))
        whenever(getCustomCategories.invoke(any<List<Long>>(), any())).thenReturn(
            flowOf(listOf(Category(id = -11L, name = "Kids", type = ContentType.MOVIE, isVirtual = true)))
        )
        whenever(favoriteRepository.getGroupMemberships(any(), any(), any())).thenReturn(emptyList())
        whenever(favoriteRepository.isFavorite(any(), any(), any())).thenReturn(false)
        whenever(favoriteRepository.createGroup(eq(2L), eq("Kids"), anyOrNull(), eq(ContentType.MOVIE))).thenReturn(
            Result.success(VirtualGroup(id = 12L, providerId = 2L, name = "Kids", contentType = ContentType.MOVIE))
        )
        whenever(favoriteRepository.addFavorite(2L, 700L, ContentType.MOVIE, 12L)).thenReturn(Result.error("rejected"))
        whenever(context.getString(eq(R.string.vod_msg_group_add_failed), any(), any())).thenReturn("add failed")

        val viewModel = createViewModel(combinedProfile = profile)
        try {
            runCurrent()
            viewModel.onShowDialog(Movie(id = 700L, name = "Theirs", providerId = 2L))
            runCurrent()
            assertThat(viewModel.uiState.value.dialogForeignGroupIds).containsExactly(-11L)

            viewModel.createCustomGroup("Kids")
            runCurrent()

            verify(favoriteRepository).createGroup(eq(2L), eq("Kids"), anyOrNull(), eq(ContentType.MOVIE))
            assertThat(viewModel.uiState.value.userMessage).isEqualTo("add failed")
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a group that cannot be created is reported in plain words`() = runTest(scheduler) {
        stubCommon()
        whenever(favoriteRepository.createGroup(eq(1L), eq("Kids"), anyOrNull(), eq(ContentType.MOVIE)))
            .thenReturn(Result.error("UNIQUE constraint failed"))
        whenever(context.getString(eq(R.string.vod_msg_group_create_failed), any())).thenReturn("create failed")

        val viewModel = createViewModel()
        try {
            runCurrent()

            viewModel.createCustomGroup("Kids")
            runCurrent()

            assertThat(viewModel.uiState.value.userMessage).isEqualTo("create failed")
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a failed add to favorites is reported as failed`() = runTest(scheduler) {
        stubCommon()
        whenever(favoriteRepository.addFavorite(1L, 700L, ContentType.MOVIE)).thenReturn(Result.error("disk full"))
        whenever(context.getString(R.string.favorite_add_failed)).thenReturn("add failed")

        val viewModel = createViewModel()
        try {
            runCurrent()

            viewModel.addFavorite(Movie(id = 700L, name = "Title", providerId = 1L))
            runCurrent()

            assertThat(viewModel.uiState.value.userMessage).isEqualTo("add failed")
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a failed group rename or delete is reported as failed`() = runTest(scheduler) {
        stubCommon()
        whenever(favoriteRepository.renameGroup(5L, "Other")).thenReturn(Result.error("disk full"))
        whenever(favoriteRepository.deleteGroup(5L)).thenReturn(Result.error("disk full"))
        whenever(context.getString(eq(R.string.vod_msg_group_rename_failed), any())).thenReturn("rename failed")
        whenever(context.getString(eq(R.string.favorites_msg_group_delete_failed), any())).thenReturn("delete failed")
        val group = Category(id = -5L, name = "Mine", type = ContentType.MOVIE, isVirtual = true)

        val viewModel = createViewModel()
        try {
            runCurrent()
            viewModel.requestRenameGroup(group)
            viewModel.confirmRenameGroup("Other")
            runCurrent()
            assertThat(viewModel.uiState.value.renameGroupError).isEqualTo("rename failed")
            assertThat(viewModel.uiState.value.showRenameGroupDialog).isTrue()

            viewModel.requestDeleteGroup(group)
            viewModel.confirmDeleteGroup()
            runCurrent()
            assertThat(viewModel.uiState.value.userMessage).isEqualTo("delete failed")
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a category of a combined source is fetched on open and on load more`() = runTest(scheduler) {
        stubCommon()
        val profile = CombinedM3uProfile(
            id = 3L,
            name = "Both",
            options = CombinedSourceOptions(includeMovies = true),
            members = listOf(CombinedM3uProfileMember(profileId = 3L, providerId = 1L, priority = 0))
        )
        val scope = CombinedVodScope.scopeId(profile.id)
        val categoryId = CombinedVodScope.categoryId(1L, 5L)
        val counts = MutableStateFlow(mapOf(categoryId to 1))
        var browses = 0
        whenever(repository.getCategories(scope)).thenReturn(flowOf(listOf(category.copy(id = categoryId))))
        whenever(repository.getCategoryItemCounts(scope)).thenReturn(counts)
        whenever(repository.getLibraryCount(scope)).thenReturn(flowOf(1))
        whenever(repository.getCategoryPreviewRows(any(), any(), any())).thenReturn(flowOf(emptyMap()))
        whenever(repository.browseMovies(any())).thenAnswer {
            browses++
            flowOf(PagedResult<Movie>(emptyList(), totalCount = 0, offset = 0, limit = 40, hasMoreRemote = true))
        }

        val viewModel = createViewModel(combinedProfile = profile)
        try {
            runCurrent()
            viewModel.selectCategory(VodCategoryKey.provider(categoryId))
            runCurrent()
            verify(repository).requestCategoryHydration(scope, categoryId, VodCategoryHydrationRequest.OPEN)
            // The unlock is stored as an absolute id, so opening the category must keep it under that.
            verify(parentalControlManager).retainUnlockedCategory(scope, -categoryId)

            viewModel.loadMoreSelectedCategory()
            runCurrent()
            verify(repository).requestCategoryHydration(scope, categoryId, VodCategoryHydrationRequest.NEXT_PAGE)

            val browsesBeforeNewRows = browses
            counts.value = mapOf(categoryId to 15)
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(browses).isGreaterThan(browsesBeforeNewRows)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a combined source hides its own and its members' hidden categories`() = runTest(scheduler) {
        stubCommon()
        val profile = CombinedM3uProfile(
            id = 3L,
            name = "Both",
            options = CombinedSourceOptions(includeMovies = true),
            members = listOf(CombinedM3uProfileMember(profileId = 3L, providerId = 1L, priority = 0))
        )
        val scope = CombinedVodScope.scopeId(profile.id)
        val ids = listOf(5L, 6L, 7L).map { CombinedVodScope.categoryId(1L, it) }
        whenever(preferencesRepository.getHiddenCategoryIds(scope, ContentType.MOVIE))
            .thenReturn(flowOf(setOf(ids[0])))
        whenever(preferencesRepository.getHiddenCategoryIds(1L, ContentType.MOVIE)).thenReturn(flowOf(setOf(6L)))
        whenever(repository.getCategories(scope)).thenReturn(flowOf(ids.map { category.copy(id = it) }))
        whenever(repository.getCategoryItemCounts(scope)).thenReturn(flowOf(ids.associateWith { 1 }))
        whenever(repository.getLibraryCount(scope)).thenReturn(flowOf(3))
        whenever(repository.getCategoryPreviewRows(any(), any(), any())).thenReturn(flowOf(emptyMap()))
        // Titles keep their provider's own category id.
        val movies = listOf(5L, 6L, 7L).map { Movie(id = it, name = "M$it", providerId = 1L, categoryId = it) }
        whenever(repository.browseMovies(any()))
            .thenReturn(flowOf(PagedResult(movies, totalCount = 3, offset = 0, limit = 40)))

        val viewModel = createViewModel(combinedProfile = profile)
        try {
            runCurrent()
            viewModel.selectFullLibraryBrowse()
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(viewModel.uiState.value.selectedCategoryItems.map { it.id }).containsExactly(7L)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a member added to a combined source brings its hidden categories along`() = runTest(scheduler) {
        stubCommon()
        val other = provider.copy(id = 2L, name = "Other")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(provider, other)))
        val first = CombinedM3uProfileMember(profileId = 3L, providerId = 1L, priority = 0)
        val profile = CombinedM3uProfile(
            id = 3L,
            name = "Both",
            options = CombinedSourceOptions(includeMovies = true),
            members = listOf(first)
        )
        val profiles = MutableStateFlow(listOf(profile))
        val scope = CombinedVodScope.scopeId(profile.id)
        val kept = CombinedVodScope.categoryId(1L, 5L)
        val hidden = CombinedVodScope.categoryId(2L, 6L)
        whenever(preferencesRepository.getHiddenCategoryIds(2L, ContentType.MOVIE)).thenReturn(flowOf(setOf(6L)))
        whenever(favoriteRepository.getAllFavorites(any<List<Long>>(), any())).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(any<List<Long>>(), any())).thenReturn(flowOf(emptyList()))
        whenever(repository.getCategories(scope))
            .thenReturn(flowOf(listOf(category.copy(id = kept), category.copy(id = hidden))))
        whenever(repository.getCategoryItemCounts(scope)).thenReturn(flowOf(mapOf(kept to 1, hidden to 1)))
        whenever(repository.getLibraryCount(scope)).thenReturn(flowOf(2))
        whenever(repository.getCategoryPreviewRows(any(), any(), any())).thenReturn(flowOf(emptyMap()))

        val viewModel = createViewModel(combinedProfile = profile, combinedProfiles = profiles)
        try {
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(viewModel.uiState.value.providerCategories.map { it.id }).containsExactly(kept, hidden)

            profiles.value = listOf(
                profile.copy(
                    members = listOf(first, CombinedM3uProfileMember(profileId = 3L, providerId = 2L, priority = 1))
                )
            )
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(viewModel.uiState.value.providerCategories.map { it.id }).containsExactly(kept)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `coming back from a title keeps the shelves, entering the section resets them`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L))
            .thenReturn(flowOf((1L..10L).map { category.copy(id = it, name = "C$it") }))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf((1L..10L).associateWith { 1 }))
        val requested = mutableListOf<Int>()
        whenever(repository.getCategoryPreviewRows(any(), any(), any())).thenAnswer { invocation ->
            val ids = invocation.getArgument<List<Long>>(1)
            requested += ids.size
            flowOf(ids.associateWith { emptyList<Movie>() })
        }

        val viewModel = createViewModel()
        try {
            runCurrent()
            viewModel.loadMorePreviewRows()
            runCurrent()
            assertThat(requested.last()).isEqualTo(10)

            viewModel.onTitleOpened()
            viewModel.resetPreviewRowsForScreenEntry()
            runCurrent()
            assertThat(requested.last()).isEqualTo(10)

            viewModel.resetPreviewRowsForScreenEntry()
            runCurrent()
            assertThat(requested.last()).isEqualTo(6)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `the open category is read again after playback, but not for every saved position`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        val history = MutableStateFlow<List<PlaybackHistory>>(emptyList())
        whenever(playbackHistoryRepository.getRecentlyWatchedByProvider(any(), any())).thenReturn(history)
        var browses = 0
        whenever(repository.browseMovies(any())).thenAnswer {
            browses++
            flowOf(PagedResult<Movie>(emptyList(), totalCount = 0, offset = 0, limit = 40))
        }
        fun watched(positionMs: Long) = PlaybackHistory(
            contentId = 7L, contentType = ContentType.MOVIE, providerId = 1L, title = "M", streamUrl = "",
            resumePositionMs = positionMs, totalDurationMs = 1_000_000L, lastWatchedAt = positionMs
        )

        val viewModel = createViewModel()
        try {
            runCurrent()
            viewModel.selectFullLibraryBrowse()
            runCurrent()
            val opened = browses

            history.value = listOf(watched(1_000L))
            runCurrent()
            assertThat(browses).isEqualTo(opened + 1)

            history.value = listOf(watched(2_000L))
            runCurrent()
            assertThat(browses).isEqualTo(opened + 1)

            history.value = listOf(watched(999_000L))
            runCurrent()
            assertThat(browses).isEqualTo(opened + 2)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `library queries pause behind the player and catch up on the way back`() = runTest(scheduler) {
        stubCommon()
        whenever(preferencesRepository.parentalControlLevel).thenReturn(MutableStateFlow(0))
        val counts = MutableStateFlow(mapOf(5L to 1))
        val previews = MutableStateFlow<Map<Long?, List<Movie>>>(mapOf(5L to listOf(Movie(id = 1L, name = "Old"))))
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(counts)
        whenever(repository.getCategoryPreviewRows(any(), any(), any())).thenReturn(previews)
        whenever(repository.browseMovies(any()))
            .thenReturn(flowOf(PagedResult(emptyList<Movie>(), totalCount = 0, offset = 0, limit = 40)))

        val viewModel = createViewModel()
        try {
            runCurrent()
            viewModel.selectCategory(VodCategoryKey.provider(5L))
            runCurrent()
            val shown = viewModel.uiState.value.moviesByCategory

            viewModel.setScreenVisible(false)
            advanceTimeBy(15_000)
            runCurrent()
            assertThat(counts.subscriptionCount.value).isEqualTo(0)
            assertThat(previews.subscriptionCount.value).isEqualTo(0)
            assertThat(viewModel.uiState.value.moviesByCategory).isEqualTo(shown)
            assertThat(viewModel.uiState.value.selectedCategory).isEqualTo(VodCategoryKey.provider(5L))

            counts.value = mapOf(5L to 2)
            viewModel.setScreenVisible(true)
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(previews.subscriptionCount.value).isEqualTo(1)
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(2)
            assertThat(viewModel.uiState.value.selectedCategory).isEqualTo(VodCategoryKey.provider(5L))
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `hiding a category while the screen is away reads the library again`() = runTest(scheduler) {
        stubCommon()
        whenever(preferencesRepository.parentalControlLevel).thenReturn(MutableStateFlow(0))
        val hidden = MutableStateFlow(emptySet<Long>())
        val counts = MutableStateFlow(mapOf(5L to 1))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(hidden)
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(counts)

        val viewModel = createViewModel()
        try {
            runCurrent()
            viewModel.setScreenVisible(false)
            advanceTimeBy(15_000)
            runCurrent()
            assertThat(counts.subscriptionCount.value).isEqualTo(0)

            hidden.value = setOf(5L)
            advanceTimeBy(1_000)
            runCurrent()

            assertThat(counts.subscriptionCount.value).isEqualTo(1)
            assertThat(viewModel.uiState.value.providerCategories).isEmpty()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `categories and counts are subscribed once even though three pipelines consume them`() = runTest(scheduler) {
        stubCommon()
        var categorySubscriptions = 0
        var countSubscriptions = 0
        whenever(repository.getCategories(1L)).thenReturn(flow {
            categorySubscriptions++
            emit(listOf(category))
            awaitCancellation()
        })
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flow {
            countSubscriptions++
            emit(mapOf(5L to 3))
            awaitCancellation()
        })

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(categorySubscriptions).isEqualTo(1)
            assertThat(countSubscriptions).isEqualTo(1)
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(3)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `counts keep updating during a sync, throttled to the latest value`() = runTest(scheduler) {
        stubCommon()
        val counts = MutableStateFlow(mapOf(5L to 1))
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(counts)

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(1)
            counts.value = mapOf(5L to 40)
            counts.value = mapOf(5L to 80)
            advanceTimeBy(1_000)
            runCurrent()
            assertThat(viewModel.uiState.value.categoryCounts.values).contains(80)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a load failure shows the localized string, never the exception text`() = runTest(scheduler) {
        stubCommon()
        // Only the first subscriber (the main browse pipeline, which owns the error handler) fails.
        var favoriteSubscriptions = 0
        whenever(favoriteRepository.getAllFavorites(any<Long>(), any<ContentType>())).thenAnswer {
            if (favoriteSubscriptions++ == 0) {
                flow<List<com.streamvault.domain.model.Favorite>> { throw IllegalStateException("raw English failure text") }
            } else flowOf(emptyList<com.streamvault.domain.model.Favorite>())
        }
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.errorMessage).isEqualTo("resource-" + R.string.vod_error_load_movies)
            assertThat(viewModel.uiState.value.errorMessage).doesNotContain("raw English")

            viewModel.retry()
            runCurrent()
            assertThat(viewModel.uiState.value.errorMessage).isNull()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a cancelled load never writes error state`() = runTest(scheduler) {
        stubCommon()
        var favoriteSubscriptions = 0
        whenever(favoriteRepository.getAllFavorites(any<Long>(), any<ContentType>())).thenAnswer {
            if (favoriteSubscriptions++ == 0) {
                flow<List<com.streamvault.domain.model.Favorite>> {
                    throw kotlinx.coroutines.CancellationException("caller left the screen")
                }
            } else flowOf(emptyList<com.streamvault.domain.model.Favorite>())
        }
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))

        val viewModel = createViewModel()
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.errorMessage).isNull()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    private val dana = TraktAccountState(connected = true, username = "dana")
    private val traktLists = listOf(
        TraktCustomList(id = 11L, name = "Weekend picks"),
        TraktCustomList(id = 12L, name = "Classics"),
    )

    @Test
    fun `custom lists become categories for the connected account and vanish on disconnect`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        val account = MutableStateFlow(TraktAccountState())
        val lists = FakeTraktCustomLists(username = "dana", served = traktLists)

        val viewModel = createViewModel(account, lists)
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.traktListCategories).isEmpty()
            assertThat(lists.refreshedLists).isEmpty()

            account.value = dana
            runCurrent()
            assertThat(lists.refreshedLists).hasSize(1)
            assertThat(viewModel.uiState.value.traktListCategories.map { it.name })
                .containsExactly("Weekend picks", "Classics").inOrder()
            assertThat(viewModel.uiState.value.categoryLabel(VodBrowseDefaults.traktListCategory(12L))).isEqualTo("Classics")

            account.value = TraktAccountState()
            runCurrent()
            assertThat(viewModel.uiState.value.traktListCategories).isEmpty()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `selecting a list refreshes its items and shows matched titles in Trakt order without hidden categories`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(setOf(99L)))
        whenever(repository.getMoviesByTmdbIds(any(), any())).thenReturn(
            listOf(
                Movie(id = 501L, name = "A", tmdbId = 1L, categoryId = 5L),
                Movie(id = 502L, name = "B", tmdbId = 2L, categoryId = 5L),
                Movie(id = 503L, name = "Hidden", tmdbId = 3L, categoryId = 99L),
                Movie(id = 504L, name = "D", tmdbId = 4L, categoryId = 5L),
            )
        )
        val account = MutableStateFlow(dana)
        val lists = FakeTraktCustomLists(
            username = "dana", served = traktLists,
            servedItems = mapOf(11L to listOf(
                customListItem(TraktCustomListItemType.MOVIE, 4L),
                customListItem(TraktCustomListItemType.SHOW, 2L),
                customListItem(TraktCustomListItemType.MOVIE, 3L),
                customListItem(TraktCustomListItemType.MOVIE, 1L),
                customListItem(TraktCustomListItemType.MOVIE, 777L),
            )),
        )

        val viewModel = createViewModel(account, lists)
        try {
            runCurrent()
            viewModel.selectCategory(VodBrowseDefaults.traktListCategory(11L))
            runCurrent()

            assertThat(lists.refreshedItems).containsExactly(11L)
            assertThat(viewModel.uiState.value.selectedCategoryItems.map { it.id }).containsExactly(504L, 501L).inOrder()
            assertThat(viewModel.uiState.value.selectedCategoryTotalCount).isEqualTo(2)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a movie watched in another version is neither unwatched nor in progress`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        fun version(id: Long) = VodMovieVariant(
            rawMovieId = id, name = "A", streamUrl = "u$id", streamId = id, containerExtension = null,
            releaseDate = null, year = null, durationSeconds = 0, rating = 0f, addedAt = 0L,
            qualityScore = 0, recencyScore = 0L, reliabilityScore = 0, label = "v$id"
        )
        whenever(repository.getMoviesByTmdbIds(any(), any())).thenReturn(
            listOf(
                Movie(id = 501L, name = "A", tmdbId = 1L, providerId = 1L, variants = listOf(version(501L), version(502L))),
                Movie(id = 504L, name = "D", tmdbId = 4L, providerId = 1L),
            )
        )
        whenever(playbackHistoryRepository.getRecentlyWatchedByProvider(any(), any())).thenReturn(
            flowOf(
                listOf(
                    PlaybackHistory(
                        contentId = 502L, contentType = ContentType.MOVIE, providerId = 1L, title = "A",
                        streamUrl = "u502", watchedStatus = PlaybackWatchedStatus.COMPLETED_MANUAL
                    )
                )
            )
        )
        val lists = FakeTraktCustomLists(
            username = "dana", served = traktLists,
            servedItems = mapOf(11L to listOf(
                customListItem(TraktCustomListItemType.MOVIE, 1L),
                customListItem(TraktCustomListItemType.MOVIE, 4L),
            )),
        )

        val viewModel = createViewModel(MutableStateFlow(dana), lists)
        try {
            runCurrent()
            viewModel.selectCategory(VodBrowseDefaults.traktListCategory(11L))
            viewModel.setSelectedLibraryFilterType(LibraryFilterType.UNWATCHED)
            runCurrent()

            assertThat(viewModel.uiState.value.selectedCategoryItems.map { it.id }).containsExactly(504L)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a selected list that disappears falls back to the shelves`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        val account = MutableStateFlow(dana)
        val lists = FakeTraktCustomLists(username = "dana", served = traktLists, servedItems = mapOf(11L to emptyList()))

        val viewModel = createViewModel(account, lists)
        try {
            runCurrent()
            viewModel.selectCategory(VodBrowseDefaults.traktListCategory(11L))
            runCurrent()
            assertThat(viewModel.uiState.value.selectedCategory).isEqualTo(VodBrowseDefaults.traktListCategory(11L))

            lists.mutableState.value = lists.mutableState.value.copy(lists = traktLists.filter { it.id != 11L })
            runCurrent()
            assertThat(viewModel.uiState.value.selectedCategory).isNull()

            viewModel.selectCategory(VodBrowseDefaults.traktListCategory(12L))
            runCurrent()
            account.value = TraktAccountState()
            runCurrent()
            assertThat(viewModel.uiState.value.selectedCategory).isNull()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a list from a different account shows nothing`() = runTest(scheduler) {
        stubCommon()
        whenever(repository.getCategories(1L)).thenReturn(flowOf(listOf(category)))
        whenever(repository.getCategoryItemCounts(1L)).thenReturn(flowOf(mapOf(5L to 1)))
        val stale = com.streamvault.domain.trakt.TraktCustomListsState(
            accountUsername = "someone-else", connected = true, lists = traktLists, listsLoadedAtMs = 1L,
        )
        val viewModel = createViewModel(MutableStateFlow(dana), FakeTraktCustomLists(initial = stale))
        try {
            runCurrent()
            assertThat(viewModel.uiState.value.traktListCategories).isEmpty()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }
}
