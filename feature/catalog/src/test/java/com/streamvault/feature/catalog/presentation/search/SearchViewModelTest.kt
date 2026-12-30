package com.streamvault.feature.catalog.presentation.search

import kotlinx.coroutines.flow.Flow
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexPauseReason
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.domain.model.CombinedVodScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.streamcheck.ChannelCheckKey
import com.streamvault.domain.streamcheck.ChannelCheckState
import com.streamvault.domain.streamcheck.StreamFailure
import com.streamvault.domain.streamcheck.StreamQuality
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SearchHistoryScope
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.ContentType
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.GuideChannelMatch
import com.streamvault.domain.repository.GuideSearchRepository
import com.streamvault.domain.repository.GuideSearchResult
import com.streamvault.domain.model.Program
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.SearchContent
import com.streamvault.domain.usecase.SearchContentResult
import com.streamvault.domain.usecase.SearchContentScope
import com.streamvault.domain.trakt.TraktFavoriteActionResult
import com.streamvault.domain.trakt.TraktFavoriteIdentity
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.trakt.TraktFavorites
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val providerRepository: ProviderRepository = mock()
    private val searchContent: SearchContent = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val parentalControlManager: ParentalControlManager = mock()
    private val favoriteRepository: FavoriteRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val recordingManager: RecordingManager = mock()
    private val epgRepository: EpgRepository = mock()
    private val combinedM3uRepository: CombinedM3uRepository = mock()
    private val guideSearchRepository: GuideSearchRepository = mock()
    private val streamChecker: com.streamvault.domain.streamcheck.ChannelStreamChecker = mock()

    private val indexProgress = MutableStateFlow<SearchIndexProgress>(SearchIndexProgress.Ready)
    private val searchIndexStatus = object : SearchIndexStatus { override val progress = indexProgress }

    private lateinit var viewModel: SearchViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(StandardTestDispatcher())
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(null))
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(flowOf(false))
        whenever(preferencesRepository.searchGuideUpcoming).thenReturn(flowOf(false))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenChannelIds(any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getRecentSearchQueries(any(), anyOrNull(), any())).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.getRecentSearchQueriesInScopes(any(), anyOrNull(), any())).thenReturn(flowOf(emptyList()))
        whenever(parentalControlManager.unlockedCategoriesForProvider(any())).thenReturn(flowOf(emptySet()))
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(flowOf(SearchContentResult()))
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(categoryRepository.getCategories(any())).thenReturn(flowOf(emptyList()))

        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val upgradeStates = listOf(
        SearchIndexProgress.Running(42),
        SearchIndexProgress.Paused(42, SearchIndexPauseReason.PLAYBACK),
        SearchIndexProgress.Paused(42, SearchIndexPauseReason.PROVIDER_SYNC),
        SearchIndexProgress.Failed(42),
    )

    private suspend fun kotlinx.coroutines.test.TestScope.openSearch(results: Flow<SearchContentResult>) {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(emptyMap())
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(results)
        viewModel = newViewModel()
        backgroundScope.launch { viewModel.uiState.collect { } }
        backgroundScope.launch { viewModel.searchIndexProgress.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        advanceUntilIdle()
    }

    @Test
    fun `the search upgrade is shown with results, while loading and when nothing is found`() = runTest {
        val movie = Movie(id = 1L, name = "News")
        val cases: Map<String, Pair<Flow<SearchContentResult>, (SearchUiState) -> Boolean>> = mapOf(
            "results" to (flowOf(SearchContentResult(movies = listOf(movie))) to { state -> state.movies.size == 1 }),
            "loading" to (flowOf(SearchContentResult(isSearching = true)) to { state -> state.isLoading }),
            "empty" to (flowOf(SearchContentResult()) to { state -> state.isEmpty && !state.isLoading }),
        )
        cases.forEach { (name, case) ->
            indexProgress.value = SearchIndexProgress.Ready
            openSearch(case.first)
            assertWithMessage(name).that(case.second(viewModel.uiState.value)).isTrue()
            assertWithMessage(name).that(viewModel.searchIndexProgress.value).isEqualTo(SearchIndexProgress.Ready)
            upgradeStates.forEach { state ->
                indexProgress.value = state
                advanceUntilIdle()
                assertWithMessage("$name $state").that(viewModel.searchIndexProgress.value).isEqualTo(state)
                assertWithMessage("$name $state").that(case.second(viewModel.uiState.value)).isTrue()
            }
        }
    }

    @Test
    fun `a new percent neither changes the results state nor searches again`() = runTest {
        indexProgress.value = SearchIndexProgress.Running(1)
        openSearch(flowOf(SearchContentResult(movies = listOf(Movie(id = 1L, name = "News")))))
        val before = viewModel.uiState.value
        org.mockito.kotlin.clearInvocations(searchContent)

        (2..99).forEach {
            indexProgress.value = SearchIndexProgress.Running(it)
            advanceUntilIdle()
        }

        assertThat(viewModel.uiState.value).isSameInstanceAs(before)
        verify(searchContent, org.mockito.kotlin.never()).invoke(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `the search upgrade is not shown before a search is open`() = runTest {
        indexProgress.value = SearchIndexProgress.Running(42)
        openSearch(flowOf(SearchContentResult()))

        viewModel.onQueryChange("")
        advanceUntilIdle()

        assertThat(viewModel.searchIndexProgress.value).isEqualTo(SearchIndexProgress.Ready)
    }

    @Test
    fun `submitted queries are stored trimmed deduplicated and capped`() = runTest {
        viewModel.onQueryChange(" news ")
        viewModel.onSearchSubmitted()
        advanceUntilIdle()

        verify(preferencesRepository).recordRecentSearchQuery(
            query = eq("news"),
            scope = eq(SearchHistoryScope.ALL),
            providerId = eq(null),
            usedAt = any()
        )
    }

    @Test
    fun `single character CJK query is submitted but a single latin letter is not`() = runTest {
        viewModel.onQueryChange("a")
        viewModel.onSearchSubmitted()
        advanceUntilIdle()
        verify(preferencesRepository, org.mockito.kotlin.never()).recordRecentSearchQuery(
            query = any(), scope = any(), providerId = any(), usedAt = any()
        )

        viewModel.onQueryChange("猫")
        viewModel.onSearchSubmitted()
        advanceUntilIdle()
        verify(preferencesRepository).recordRecentSearchQuery(
            query = eq("猫"),
            scope = eq(SearchHistoryScope.ALL),
            providerId = eq(null),
            usedAt = any()
        )
    }

    @Test
    fun `clearRecentQueries removes all stored search shortcuts`() = runTest {
        viewModel.clearRecentQueries()
        advanceUntilIdle()

        verify(preferencesRepository).clearRecentSearchQueries(
            scopes = eq(
                listOf(
                    SearchHistoryScope.ALL,
                    SearchHistoryScope.LIVE,
                    SearchHistoryScope.MOVIE,
                    SearchHistoryScope.SERIES
                )
            ),
            providerId = eq(null)
        )
    }

    @Test
    fun `recent queries read every search scope`() = runTest {
        whenever(
            preferencesRepository.getRecentSearchQueriesInScopes(any(), anyOrNull(), any())
        ).thenReturn(flowOf(listOf("news", "movies")))
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.recentQueries.collect { } }
        advanceUntilIdle()

        assertThat(viewModel.recentQueries.value).containsExactly("news", "movies").inOrder()
        verify(preferencesRepository).getRecentSearchQueriesInScopes(
            scopes = eq(
                listOf(
                    SearchHistoryScope.ALL,
                    SearchHistoryScope.LIVE,
                    SearchHistoryScope.MOVIE,
                    SearchHistoryScope.SERIES
                )
            ),
            providerId = anyOrNull(),
            limit = eq(6)
        )
        collectorJob.cancel()
    }

    @Test
    fun `search results carry the programme on air so the guide filter has data`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val now = System.currentTimeMillis()
        val onAir = Program(channelId = "bbc", title = "Evening News", startTime = now - 60_000L, endTime = now + 600_000L)
        val over = Program(channelId = "itv", title = "Old Show", startTime = now - 900_000L, endTime = now - 60_000L)
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(
                        Channel(id = 1L, name = "BBC", streamUrl = "u", providerId = 5L, epgChannelId = "bbc"),
                        Channel(id = 2L, name = "ITV", streamUrl = "u", providerId = 5L, epgChannelId = "itv"),
                        Channel(id = 3L, name = "No guide", streamUrl = "u", providerId = 5L)
                    )
                )
            )
        )
        whenever(epgRepository.getResolvedProgramsForChannels(eq(5L), any(), any(), any()))
            .thenReturn(mapOf("bbc" to listOf(onAir), "itv" to listOf(over)))
        viewModel = newViewModel()

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.channels.map { it.currentProgram?.title })
            .containsExactly("Evening News", null, null).inOrder()
        assertThat(viewModel.unrefinedState.value.channels.any { it.currentProgram != null }).isTrue()
        // One batched lookup for the whole result set.
        verify(epgRepository).getResolvedProgramsForChannels(eq(5L), eq(listOf(1L, 2L, 3L)), any(), any())
        collectorJob.cancel()
    }

    @Test
    fun `an active sort or filter searches deeper and the refined list is cut back to the cap`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val movies = (1L..300L).map { Movie(id = it, name = "Movie $it", releaseDate = "${1900 + it}-01-01") }
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(SearchContentResult(movies = movies))
        )
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("movie")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        verify(searchContent).invoke(eq(5L), eq("movie"), eq(SearchContentScope.ALL), eq(MAX_SEARCH_RESULTS_PER_SECTION), any(), any())

        viewModel.onTabSelected(SearchTab.MOVIES)
        viewModel.setSort(SearchSort.NEWEST)
        advanceUntilIdle()

        verify(searchContent).invoke(eq(5L), eq("movie"), eq(SearchContentScope.ALL), eq(REFINED_SEARCH_RESULT_LIMIT), any(), any())
        val shown = viewModel.uiState.value.movies
        assertThat(shown).hasSize(MAX_SEARCH_RESULTS_PER_SECTION)
        assertThat(shown.first().id).isEqualTo(300L)
        collectorJob.cancel()
    }

    @Test
    fun `the guide switch adds its channels without waiting for the guide`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val includeGuide = MutableStateFlow(false)
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(includeGuide)
        whenever(preferencesRepository.getHiddenChannelIds(eq(5L))).thenReturn(flowOf(setOf(3L)))
        fun channel(id: Long) = Channel(id = id, name = "C$id", streamUrl = "u", providerId = 5L)
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any()))
            .thenReturn(flowOf(SearchContentResult(channels = listOf(channel(1L)))))
        val game = Program(channelId = "x", title = "Arsenal v Chelsea", startTime = 1L, endTime = 2L)
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), any())).thenReturn(
            flow {
                delay(1_000)
                emit(GuideSearchResult(listOf(1L, 2L, 3L).map { GuideChannelMatch(channel(it), game) }, isComplete = true))
            }
        )
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("chelsea")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)
        verify(guideSearchRepository, org.mockito.kotlin.never()).searchChannels(any(), any(), any(), any())

        includeGuide.value = true
        testScheduler.advanceTimeBy(100)
        runCurrent()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)

        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertThat(state.channels.map { it.id }).containsExactly(1L, 2L).inOrder()
        assertThat(state.onNowPrograms.keys).containsExactly(1L, 2L)
        // Channel 1 is on now, so its name match is not listed again.
        assertThat(state.channelGroups.map { it.kind }).containsExactly(SearchChannelGroupKind.ON_NOW)
        assertThat(state.tabCounts[SearchTab.LIVE]).isEqualTo(2)
        collectorJob.cancel()
    }

    @Test
    fun `the guide search covers what is on now until the next 24 hours are picked`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val upcoming = MutableStateFlow(false)
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(flowOf(true))
        whenever(preferencesRepository.searchGuideUpcoming).thenReturn(upcoming)
        val game = Program(channelId = "x", title = "Arsenal v Chelsea", startTime = 1L, endTime = 2L)
        fun match(id: Long) = GuideChannelMatch(Channel(id = id, name = "C$id", streamUrl = "u", providerId = 5L), game)
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), eq(false)))
            .thenReturn(flowOf(GuideSearchResult(onNow = listOf(match(1L)), isComplete = true)))
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), eq(true)))
            .thenReturn(flowOf(GuideSearchResult(listOf(match(1L)), listOf(match(2L)), isComplete = true)))
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("chelsea")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)

        upcoming.value = true
        advanceUntilIdle()
        assertThat(viewModel.guideOptions.value).isEqualTo(SearchGuideOptions(enabled = true, includeUpcoming = true))
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L, 2L).inOrder()
        collectorJob.cancel()
    }

    @Test
    fun `a search with only guide results loads until the guide answers and survives its failure`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(flowOf(true))
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), any())).thenReturn(
            flow {
                delay(1_000)
                throw IllegalStateException("guide")
            }
        )
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("chelsea")
        testScheduler.advanceTimeBy(400)
        runCurrent()
        assertThat(viewModel.uiState.value.isLoading).isTrue()

        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.isEmpty).isTrue()
        assertThat(viewModel.uiState.value.hasSearchError).isFalse()
        collectorJob.cancel()
    }

    @Test
    fun `a check sorts the channels showing it now and later separately`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(flowOf(true))
        whenever(preferencesRepository.searchGuideUpcoming).thenReturn(flowOf(true))
        fun channel(id: Long) = Channel(id = id, name = "C$id", streamUrl = "u", providerId = 5L)
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any()))
            .thenReturn(flowOf(SearchContentResult(channels = listOf(channel(1L)))))
        val onAir = Program(channelId = "x", title = "Arsenal", startTime = 1L, endTime = 10L)
        val tonight = onAir.copy(startTime = 20L, endTime = 30L)
        val lateTonight = onAir.copy(startTime = 40L, endTime = 50L)
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), any())).thenReturn(
            flowOf(
                GuideSearchResult(
                    onNow = listOf(GuideChannelMatch(channel(5L), onAir), GuideChannelMatch(channel(2L), onAir)),
                    later = listOf(
                        // Both on now and later.
                        GuideChannelMatch(channel(2L), tonight),
                        GuideChannelMatch(channel(3L), tonight),
                        GuideChannelMatch(channel(4L), tonight),
                        GuideChannelMatch(channel(1L), lateTonight)
                    ),
                    isComplete = true
                )
            )
        )
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("arsenal")
        advanceUntilIdle()
        val state = viewModel.uiState.value
        fun SearchUiState.groups() = channelGroups.associate { group -> group.kind to group.channels.map { it.id } }
        assertThat(state.groups()).containsExactly(
            SearchChannelGroupKind.ON_NOW, listOf(5L, 2L),
            SearchChannelGroupKind.LATER, listOf(2L, 3L, 4L, 1L),
            SearchChannelGroupKind.BY_NAME, listOf(1L)
        ).inOrder()
        val laterGroup = state.channelGroups[1]
        assertThat(laterGroup.guideTarget(channel(2L))).isEqualTo(tonight)
        assertThat(state.channelGroups[0].guideTarget(channel(2L))).isNull()
        assertThat(state.offersLaterProgrammes).isFalse()

        fun working(height: Int) = ChannelCheckState.Working(StreamQuality(width = height * 16 / 9, height = height))
        val ranking = mapOf(
            ChannelCheckKey(5L, 1L) to working(720),
            ChannelCheckKey(5L, 2L) to working(1080),
            ChannelCheckKey(5L, 3L) to working(1080),
            ChannelCheckKey(5L, 4L) to working(2160),
            ChannelCheckKey(5L, 5L) to ChannelCheckState.NotWorking(StreamFailure.REFUSED)
        )
        assertThat(state.withChannelsRanked(ranking).groups()).containsExactly(
            SearchChannelGroupKind.ON_NOW, listOf(2L, 5L),
            SearchChannelGroupKind.LATER, listOf(4L, 2L, 3L, 1L),
            SearchChannelGroupKind.BY_NAME, listOf(1L)
        ).inOrder()
        assertThat(state.withChannelsRanked(emptyMap())).isSameInstanceAs(state)
        collectorJob.cancel()
    }

    @Test
    fun `offers the next 24 hours when nothing that matches is on now, also next to name matches`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val upcoming = MutableStateFlow(false)
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(flowOf(true))
        whenever(preferencesRepository.searchGuideUpcoming).thenReturn(upcoming)
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(SearchContentResult(channels = listOf(Channel(id = 1L, name = "Chelsea TV", streamUrl = "u", providerId = 5L))))
        )
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), any()))
            .thenReturn(flowOf(GuideSearchResult(isComplete = true)))
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("chelsea")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.offersLaterProgrammes).isTrue()
        assertThat(viewModel.uiState.value.channelGroups.map { it.kind }).containsExactly(SearchChannelGroupKind.BY_NAME)

        upcoming.value = true
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.offersLaterProgrammes).isFalse()
        collectorJob.cancel()
    }

    @Test
    fun `changing how the guide is searched stops the channel check, picking the same does not`() = runTest {
        advanceUntilIdle()
        viewModel.setIncludeGuide(false)
        viewModel.setGuideUpcoming(false)
        verify(streamChecker, org.mockito.kotlin.never()).stop()
        viewModel.setIncludeGuide(true)
        viewModel.setGuideUpcoming(true)
        verify(streamChecker, times(2)).stop()
    }

    @Test
    fun `a new query stops the channel check, the same one does not`() = runTest {
        verify(streamChecker).dropStaleResults()
        viewModel.onQueryChange("news")
        viewModel.onQueryChange("news ")
        verify(streamChecker, times(1)).stop()
        viewModel.onRecentQuerySelected("sport")
        verify(streamChecker, times(2)).stop()
    }

    @Test
    fun `results that arrive later follow the ones already listed`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.STALKER_PORTAL, serverUrl = "http://test"))
        )
        val local = Movie(id = 2L, name = "Movie two")
        val remote = Movie(id = 7L, name = "Movie seven")
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flow {
                emit(SearchContentResult(movies = listOf(local), isSearching = true))
                delay(1_000L)
                emit(SearchContentResult(movies = listOf(remote, local)))
            }
        )
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("movie")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.movies.map { it.id }).containsExactly(2L, 7L).inOrder()
        collectorJob.cancel()
    }

    @Test
    fun `a tab without results loads until the search is complete`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val channels = listOf(Channel(id = 1L, name = "News", streamUrl = "u", providerId = 5L))
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flow {
                emit(SearchContentResult(channels = channels, isSearching = true))
                delay(1_000L)
                emit(SearchContentResult(channels = channels))
            }
        )
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onTabSelected(SearchTab.MOVIES)
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        runCurrent()

        assertThat(viewModel.uiState.value.isLoading).isTrue()
        // No "Movies (0)" yet, but the channels found so far are counted.
        assertThat(viewModel.uiState.value.tabCounts).containsExactly(SearchTab.ALL, 1, SearchTab.LIVE, 1)
        viewModel.onTabSelected(SearchTab.LIVE)
        runCurrent()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)

        viewModel.onTabSelected(SearchTab.MOVIES)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.isEmpty).isTrue()
        assertThat(viewModel.uiState.value.tabCounts[SearchTab.MOVIES]).isEqualTo(0)
        collectorJob.cancel()
    }

    @Test
    fun `a pending guide search keeps only the tabs with channels loading`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(preferencesRepository.searchIncludeGuide).thenReturn(flowOf(true))
        whenever(guideSearchRepository.searchChannels(any(), any(), any(), any())).thenReturn(
            flow {
                delay(1_000L)
                emit(GuideSearchResult(isComplete = true))
            }
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any()))
            .thenReturn(flowOf(SearchContentResult(movies = listOf(Movie(id = 2L, name = "Movie")))))
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onTabSelected(SearchTab.LIVE)
        viewModel.onQueryChange("movie")
        testScheduler.advanceTimeBy(400)
        runCurrent()

        assertThat(viewModel.uiState.value.isLoading).isTrue()
        assertThat(viewModel.uiState.value.tabCounts)
            .containsExactly(SearchTab.ALL, 1, SearchTab.MOVIES, 1, SearchTab.SERIES, 0)
        viewModel.onTabSelected(SearchTab.SERIES)
        runCurrent()
        assertThat(viewModel.uiState.value.isLoading).isFalse()

        viewModel.onTabSelected(SearchTab.LIVE)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        collectorJob.cancel()
    }

    private fun newViewModel() = SearchViewModel(
        providerRepository,
        searchContent,
        preferencesRepository,
        parentalControlManager,
        favoriteRepository,
        categoryRepository,
        recordingManager,
        com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
        epgRepository,
        combinedM3uRepository,
        guideSearchRepository,
        streamChecker,
        searchIndexStatus
    )

    @Test
    fun `ui state exposes provider and query readiness before results load`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(
                Provider(
                    id = 1L,
                    name = "Provider",
                    type = ProviderType.M3U,
                    serverUrl = "http://test"
                )
            )
        )

        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("a")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.hasActiveProvider).isTrue()
        assertThat(viewModel.uiState.value.queryLength).isEqualTo(1)
        assertThat(viewModel.uiState.value.hasSearched).isFalse()
        collectorJob.cancel()
    }

    @Test
    fun `ui state reports loading while search results are pending`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(
                Provider(
                    id = 5L,
                    name = "Provider",
                    type = ProviderType.M3U,
                    serverUrl = "http://test"
                )
            )
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flow {
                delay(1_000)
                emit(SearchContentResult(channels = listOf(Channel(id = 1L, name = "News", streamUrl = "http://stream", providerId = 5L))))
            }
        )

        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        runCurrent()

        assertThat(viewModel.uiState.value.isLoading).isTrue()
        assertThat(viewModel.uiState.value.hasSearched).isTrue()

        testScheduler.advanceTimeBy(1_000)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)
        collectorJob.cancel()
    }

    @Test
    fun `search results flow through the shared search use case`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(
                Provider(
                    id = 5L,
                    name = "Provider",
                    type = ProviderType.M3U,
                    serverUrl = "http://test"
                )
            )
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(Channel(id = 1L, name = "News", streamUrl = "http://stream", providerId = 5L)),
                    movies = listOf(Movie(id = 2L, name = "Movie")),
                    series = listOf(Series(id = 3L, name = "Series"))
                )
            )
        )

        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)
        assertThat(viewModel.uiState.value.movies.map { it.id }).containsExactly(2L)
        assertThat(viewModel.uiState.value.series.map { it.id }).containsExactly(3L)
        assertThat(viewModel.uiState.value.hasSearched).isTrue()
        collectorJob.cancel()
    }

    @Test
    fun `unlocking a category keeps the listed results on screen`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        val unlocked = MutableStateFlow(emptySet<Long>())
        whenever(parentalControlManager.unlockedCategoriesForProvider(any())).thenReturn(unlocked)
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(SearchContentResult(movies = listOf(Movie(id = 2L, name = "Movie"))))
        )
        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )
        val states = mutableListOf<SearchUiState>()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { states += it } }
        advanceUntilIdle()
        viewModel.onQueryChange("movie")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        states.clear()

        unlocked.value = setOf(7L)
        advanceUntilIdle()
        // The collector is background work, which advanceUntilIdle does not wait for.
        runCurrent()

        assertThat(states).isNotEmpty()
        assertThat(states.none { it.isLoading || it.movies.isEmpty() }).isTrue()
        assertThat(states.last().unlockedCategoryIds).containsExactly(7L)
        collectorJob.cancel()
    }

    @Test
    fun `switching tab reuses the one all-sections search and keeps every tab count`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(Channel(id = 1L, name = "News", streamUrl = "http://stream", providerId = 5L)),
                    movies = listOf(Movie(id = 2L, name = "Movie"), Movie(id = 4L, name = "Movie 2")),
                    series = listOf(Series(id = 3L, name = "Series"))
                )
            )
        )
        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        viewModel.onTabSelected(SearchTab.MOVIES)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.movies.map { it.id }).containsExactly(2L, 4L)
        assertThat(state.channels).isEmpty()
        assertThat(state.series).isEmpty()
        assertThat(state.tabCounts).containsExactly(
            SearchTab.ALL, 4,
            SearchTab.LIVE, 1,
            SearchTab.MOVIES, 2,
            SearchTab.SERIES, 1
        )
        verify(searchContent).invoke(eq(5L), eq("news"), eq(SearchContentScope.ALL), eq(120), any(), any())
        collectorJob.cancel()
    }

    @Test
    fun `channels with a placeholder category name get the real live category name`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(categoryRepository.getCategories(any())).thenReturn(
            flowOf(
                listOf(
                    Category(id = 20L, name = "TH| THAILAND", type = ContentType.LIVE),
                    Category(id = 20L, name = "Thai movies", type = ContentType.MOVIE)
                )
            )
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(
                        Channel(
                            id = 1L, name = "News", streamUrl = "http://stream", providerId = 5L,
                            categoryId = 20L, categoryName = "Category 20"
                        ),
                        Channel(
                            id = 2L, name = "Orphan", streamUrl = "http://stream", providerId = 5L,
                            categoryId = 99L, categoryName = "Category 99"
                        )
                    )
                )
            )
        )
        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.channels.map { it.categoryName })
            .containsExactly("TH| THAILAND", "Category 99")
        collectorJob.cancel()
    }

    @Test
    fun `an empty tab still reports the counts of the other tabs`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(Channel(id = 1L, name = "News", streamUrl = "http://stream", providerId = 5L))
                )
            )
        )
        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("news")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        viewModel.onTabSelected(SearchTab.MOVIES)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isEmpty).isTrue()
        assertThat(state.tabCounts[SearchTab.LIVE]).isEqualTo(1)
        assertThat(state.tabCounts[SearchTab.MOVIES]).isEqualTo(0)
        collectorJob.cancel()
    }

    @Test
    fun `tab counts stay empty until a search has results to report`() = runTest {
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("n")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.tabCounts).isEmpty()
        collectorJob.cancel()
    }

    @Test
    fun `search hides hidden channels and channels from hidden live categories`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(preferencesRepository.getHiddenCategoryIds(eq(5L), eq(ContentType.LIVE))).thenReturn(flowOf(setOf(30L)))
        whenever(preferencesRepository.getHiddenChannelIds(eq(5L))).thenReturn(flowOf(setOf(2L)))
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(
                        Channel(id = 1L, name = "Shop One", streamUrl = "http://stream/1", providerId = 5L, categoryId = 10L),
                        Channel(id = 2L, name = "Shop Hidden", streamUrl = "http://stream/2", providerId = 5L, categoryId = 10L),
                        Channel(id = 3L, name = "Shop Hidden Category", streamUrl = "http://stream/3", providerId = 5L, categoryId = 30L)
                    )
                )
            )
        )

        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("shop")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)
        collectorJob.cancel()
    }

    @Test
    fun `partial results hidden by filters while the search failed stay filtered-empty and removable`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(
                        Channel(id = 1L, name = "Shop One", streamUrl = "http://stream/1", providerId = 5L, categoryId = 10L)
                    ),
                    isPartialResult = true,
                    searchFailed = true
                )
            )
        )

        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )

        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange("shop")
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredEmpty).isFalse()

        viewModel.applyFilters(SearchFilters(categories = setOf("no-such-category")))
        advanceUntilIdle()

        val filtered = viewModel.uiState.value
        assertThat(filtered.hasSearchError).isTrue()
        assertThat(filtered.isEmpty).isTrue()
        assertThat(filtered.filteredEmpty).isTrue()

        viewModel.applyFilters(SearchFilters())
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)
        assertThat(viewModel.uiState.value.filteredEmpty).isFalse()
        collectorJob.cancel()
    }

    @Test
    fun `movie favorite action also syncs its TMDB id to Trakt`() = runTest {
        val provider = Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        val favorites = RecordingTraktFavorites()
        viewModel = SearchViewModel(
            providerRepository,
            searchContent,
            preferencesRepository,
            parentalControlManager,
            favoriteRepository,
            categoryRepository,
            recordingManager,
            favorites,
            epgRepository,
            combinedM3uRepository,
            guideSearchRepository,
            streamChecker,
            searchIndexStatus
        )
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()

        viewModel.toggleFavorite(5L, 20L, ContentType.MOVIE, currentlyFavorite = false, tmdbId = 603L)
        advanceUntilIdle()

        verify(favoriteRepository).addFavorite(5L, 20L, ContentType.MOVIE)
        assertThat(favorites.writes).containsExactly(
            TraktFavoriteIdentity(TraktFavoriteType.MOVIE, 603L) to true,
        )
        collectorJob.cancel()
    }

    // ── Combined source search ───────────────────────────────────────────────────────────────────────────

    private fun combinedProfile(options: CombinedSourceOptions = CombinedSourceOptions()) = CombinedM3uProfile(
        id = 9L,
        name = "Combined",
        members = listOf(
            CombinedM3uProfileMember(profileId = 9L, providerId = 5L, priority = 0, providerName = "Alpha"),
            CombinedM3uProfileMember(profileId = 9L, providerId = 6L, priority = 1, providerName = "Beta")
        ),
        options = options
    )

    /** Active provider 5 (a member) in a combined source; each provider answers with its own channel, movie and series. */
    private fun givenCombinedSource(options: CombinedSourceOptions = CombinedSourceOptions()) {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Alpha", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(combinedM3uRepository.getActiveLiveSource())
            .thenReturn(flowOf(ActiveLiveSource.CombinedM3uSource(9L)))
        whenever(combinedM3uRepository.getProfiles()).thenReturn(flowOf(listOf(combinedProfile(options))))
        for (providerId in listOf(5L, 6L)) {
            whenever(searchContent.invoke(eq(providerId), any(), any(), any(), any(), any())).thenReturn(
                flowOf(
                    SearchContentResult(
                        channels = listOf(Channel(id = providerId * 10, name = "News $providerId", streamUrl = "u", providerId = providerId, categoryId = 1L)),
                        movies = listOf(Movie(id = providerId * 10 + 1, name = "News Movie $providerId", providerId = providerId)),
                        series = listOf(Series(id = providerId * 10 + 2, name = "News Show $providerId", providerId = providerId))
                    )
                )
            )
        }
    }

    private fun kotlinx.coroutines.test.TestScope.searchFor(query: String): SearchUiState {
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()
        viewModel.onQueryChange(query)
        testScheduler.advanceTimeBy(400)
        advanceUntilIdle()
        val state = viewModel.uiState.value
        collectorJob.cancel()
        return state
    }

    @Test
    fun `combined source searches live in every member and vod in the active provider only`() = runTest {
        givenCombinedSource()

        val state = searchFor("news")

        assertThat(state.channels.map { it.providerId }).containsExactly(5L, 6L).inOrder()
        assertThat(state.movies.map { it.providerId }).containsExactly(5L)
        assertThat(state.series.map { it.providerId }).containsExactly(5L)
        // Provider 6 only contributes Live, provider 5 contributes everything.
        verify(searchContent).invoke(eq(5L), eq("news"), eq(SearchContentScope.ALL), any(), any(), any())
        verify(searchContent).invoke(eq(6L), eq("news"), eq(SearchContentScope.LIVE), any(), any(), any())
    }

    @Test
    fun `combined source with movies included searches movies in every member`() = runTest {
        givenCombinedSource(CombinedSourceOptions(includeMovies = true))

        val state = searchFor("news")

        assertThat(state.movies.map { it.providerId }).containsExactly(5L, 6L).inOrder()
        assertThat(state.series.map { it.providerId }).containsExactly(5L)
        assertThat(state.channels.map { it.providerId }).containsExactly(5L, 6L).inOrder()
    }

    @Test
    fun `combined source with series included searches series in every member`() = runTest {
        givenCombinedSource(CombinedSourceOptions(includeSeries = true))

        val state = searchFor("news")

        assertThat(state.series.map { it.providerId }).containsExactly(5L, 6L).inOrder()
        assertThat(state.movies.map { it.providerId }).containsExactly(5L)
    }

    @Test
    fun `a section the combined source leaves out comes from its first provider, not the active one`() = runTest {
        givenCombinedSource()
        // Provider 6 is active, but provider 5 has the higher priority: Movies and Series follow the Movies tab.
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 6L, name = "Beta", type = ProviderType.M3U, serverUrl = "http://test"))
        )

        val state = searchFor("news")

        assertThat(state.movies.map { it.providerId }).containsExactly(5L)
        assertThat(state.series.map { it.providerId }).containsExactly(5L)
        assertThat(state.channels.map { it.providerId }).containsExactly(5L, 6L).inOrder()
    }

    @Test
    fun `a category hidden in the combined movies list hides only that provider's results`() = runTest {
        givenCombinedSource(CombinedSourceOptions(includeMovies = true))
        // Both providers use category 3; the combined source hides provider 6's.
        whenever(preferencesRepository.getHiddenCategoryIds(eq(CombinedVodScope.scopeId(9L)), eq(ContentType.MOVIE)))
            .thenReturn(flowOf(setOf(CombinedVodScope.categoryId(providerId = 6L, categoryId = 3L))))
        for (providerId in listOf(5L, 6L)) {
            whenever(searchContent.invoke(eq(providerId), any(), any(), any(), any(), any())).thenReturn(
                flowOf(
                    SearchContentResult(
                        movies = listOf(Movie(id = providerId * 10 + 1, name = "News Movie $providerId", providerId = providerId, categoryId = 3L))
                    )
                )
            )
        }

        val state = searchFor("news")

        assertThat(state.movies.map { it.providerId }).containsExactly(5L)
    }

    @Test
    fun `hidden channels and categories apply to their own provider only`() = runTest {
        givenCombinedSource()
        // Id 10 is hidden in provider 6 and category 1 is hidden in provider 5; neither may leak across.
        whenever(preferencesRepository.getHiddenChannelIds(eq(6L))).thenReturn(flowOf(setOf(50L)))
        whenever(preferencesRepository.getHiddenCategoryIds(eq(5L), eq(ContentType.LIVE))).thenReturn(flowOf(setOf(1L)))
        whenever(searchContent.invoke(eq(5L), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(
                        Channel(id = 50L, name = "Alpha 50", streamUrl = "u", providerId = 5L, categoryId = 2L),
                        Channel(id = 51L, name = "Alpha hidden category", streamUrl = "u", providerId = 5L, categoryId = 1L)
                    )
                )
            )
        )
        whenever(searchContent.invoke(eq(6L), any(), any(), any(), any(), any())).thenReturn(
            flowOf(
                SearchContentResult(
                    channels = listOf(
                        Channel(id = 50L, name = "Beta hidden", streamUrl = "u", providerId = 6L, categoryId = 1L),
                        Channel(id = 52L, name = "Beta visible", streamUrl = "u", providerId = 6L, categoryId = 1L)
                    )
                )
            )
        )

        val state = searchFor("news")

        assertThat(state.channels.map { it.name }).containsExactly("Alpha 50", "Beta visible").inOrder()
    }

    @Test
    fun `provider names are flagged only when a section spans providers`() = runTest {
        givenCombinedSource()

        val state = searchFor("news")

        assertThat(state.providerNames).containsExactly(5L, "Alpha", 6L, "Beta")
        assertThat(state.channelsSpanProviders).isTrue()
        assertThat(state.moviesSpanProviders).isFalse()
        assertThat(state.seriesSpanProviders).isFalse()
        assertThat(state.providerLabel(6L, state.channelsSpanProviders)).isEqualTo("Beta")
        assertThat(state.providerLabel(5L, state.moviesSpanProviders)).isNull()
    }

    @Test
    fun `a single provider source never shows provider labels`() = runTest {
        whenever(providerRepository.getActiveProvider()).thenReturn(
            flowOf(Provider(id = 5L, name = "Alpha", type = ProviderType.M3U, serverUrl = "http://test"))
        )
        whenever(searchContent.invoke(any(), any(), any(), any(), any(), any())).thenReturn(
            flowOf(SearchContentResult(channels = listOf(Channel(id = 1L, name = "News", streamUrl = "u", providerId = 5L))))
        )

        val state = searchFor("news")

        assertThat(state.channels).hasSize(1)
        assertThat(state.channelsSpanProviders).isFalse()
        verify(searchContent).invoke(eq(5L), eq("news"), eq(SearchContentScope.ALL), any(), any(), any())
    }

    @Test
    fun `favorite on a result from another member uses that member's provider id`() = runTest {
        givenCombinedSource()
        viewModel = newViewModel()
        val collectorJob = backgroundScope.launch { viewModel.uiState.collect { } }
        advanceUntilIdle()

        viewModel.toggleFavorite(6L, 60L, ContentType.LIVE, currentlyFavorite = false)
        advanceUntilIdle()

        verify(favoriteRepository).addFavorite(6L, 60L, ContentType.LIVE)
        collectorJob.cancel()
    }

    @Test
    fun `removing a favorite from a result removes it from every version`() = runTest {
        givenCombinedSource()
        viewModel = newViewModel()

        viewModel.toggleFavorite(6L, 60L, ContentType.LIVE, currentlyFavorite = true, versionIds = listOf(60L, 61L))
        advanceUntilIdle()

        verify(favoriteRepository).removeFavorite(6L, 60L, ContentType.LIVE)
        verify(favoriteRepository).removeFavorite(6L, 61L, ContentType.LIVE)
    }

    @Test
    fun `hiding a category and unlocking use the result's own provider`() = runTest {
        givenCombinedSource()
        viewModel = newViewModel()

        viewModel.hideItemCategory(6L, 7L, ContentType.LIVE)
        viewModel.unlockCategory(6L, 7L)
        advanceUntilIdle()

        verify(preferencesRepository).setCategoryHidden(6L, ContentType.LIVE, 7L, true)
        verify(parentalControlManager).unlockCategory(6L, 7L)
    }

    private class RecordingTraktFavorites : TraktFavorites {
        val writes = mutableListOf<Pair<TraktFavoriteIdentity, Boolean>>()

        override suspend fun setFavorited(identity: TraktFavoriteIdentity, favorited: Boolean): TraktFavoriteActionResult {
            writes += identity to favorited
            return TraktFavoriteActionResult.Success
        }
    }
}
