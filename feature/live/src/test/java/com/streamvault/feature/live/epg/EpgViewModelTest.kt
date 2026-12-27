package com.streamvault.feature.live.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.live.presentation.model.guideRowKey
import com.google.common.truth.Truth.assertWithMessage
import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.streamvault.feature.live.api.LivePreviewHandoffPort
import com.streamvault.feature.live.api.LivePreviewStreamPreparer
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ProgramReminderManager
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.player.PlayerEngine
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.CombinedCategory
import com.streamvault.domain.model.CombinedCategoryBinding
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.LiveStreamProgramRequest
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.usecase.ScheduleRecording
import kotlinx.coroutines.Dispatchers
import javax.inject.Provider as InjectProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.kotlin.argThat

@OptIn(ExperimentalCoroutinesApi::class)
class EpgViewModelTest {

    private val providerRepository: ProviderRepository = mock()
    private val combinedM3uRepository: CombinedM3uRepository = mock()
    private val liveChannelOrderRepository: com.streamvault.domain.repository.LiveChannelOrderRepository = mock()
    private val channelRepository: ChannelRepository = mock()
    private val epgRepository: EpgRepository = mock()
    private val epgSourceRepository: EpgSourceRepository = mock()
    private val favoriteRepository: FavoriteRepository = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val parentalControlManager: ParentalControlManager = mock()
    private val programReminderManager: ProgramReminderManager = mock()
    private val scheduleRecording: ScheduleRecording = mock()
    private val recordingManager: RecordingManager = mock()
    private val livePreviewHandoffManager: LivePreviewHandoffPort = mock()
    private val pluginManager: LivePreviewStreamPreparer = mock()
    private val playerEngine: PlayerEngine = mock()
    private val playerEngineProvider: InjectProvider<PlayerEngine> = mock()
    private val application: Application = mock()
    private val getCustomCategories by lazy { GetCustomCategories(favoriteRepository, channelRepository) }
    private val createdViewModels = mutableListOf<EpgViewModel>()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrder()))
        whenever(preferencesRepository.defaultLiveChannelOrder).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER))
        whenever(preferencesRepository.getLiveCategoryOrder(any())).thenAnswer { call ->
            val id = call.getArgument<Long>(0)
            kotlinx.coroutines.flow.combine(preferencesRepository.getCategorySortMode(id, ContentType.LIVE), preferencesRepository.getPinnedCategoryIds(id, ContentType.LIVE)) { mode, pins ->
                com.streamvault.domain.model.LiveCategoryOrder(sortMode = mode, pinnedCategoryIds = pins)
            }
        }
        whenever(preferencesRepository.getCategorySortMode(any(), any())).thenReturn(flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT))
        whenever(preferencesRepository.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(playerEngineProvider.get()).thenReturn(playerEngine)
        whenever(parentalControlManager.unlockedCategoriesByProvider).thenReturn(MutableStateFlow(emptyMap()))
        whenever(epgSourceRepository.observePinnedProgrammeFetches()).thenReturn(kotlinx.coroutines.flow.emptyFlow())
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(null))
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.showAllChannelsCategory).thenReturn(flowOf(true))
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(null))
        whenever(livePreviewHandoffManager.reverseHandoffOrigin).thenReturn(MutableStateFlow(null))
        runBlocking {
            whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(emptyMap())
            whenever(epgRepository.getProgramsForChannelsSnapshot(any(), any(), any(), any())).thenReturn(emptyMap())
            whenever(epgRepository.getProgramsForChannels(any(), any(), any(), any())).thenReturn(flowOf(emptyMap()))
            whenever(epgRepository.searchPrograms(any(), any(), any(), any(), anyOrNull(), any())).thenReturn(flowOf(emptyList()))
        }
        whenever(favoriteRepository.getGroups(any<Long>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getGroups(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(any<Long>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(channelRepository.getChannelsByCategory(any(), any())).thenReturn(flowOf(emptyList()))
        whenever(channelRepository.getChannelsPreferringHealthy(any(), any())).thenReturn(flowOf(emptyList()))
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(programReminderManager.observeUpcomingReminders()).thenReturn(flowOf(emptyList()))
        whenever(application.getString(any())).thenAnswer { "resource-${it.arguments[0]}" }
        whenever(application.getString(any(), any())).thenAnswer { "resource-${it.arguments[0]}" }
    }

    @After
    fun tearDown() {
        createdViewModels.asReversed().forEach(::clearViewModel)
        createdViewModels.clear()
        testDispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    private fun waitForUiState(maxAttempts: Int = 200, condition: () -> Boolean) {
        repeat(maxAttempts) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (condition()) {
                return
            }
        }
        testDispatcher.scheduler.advanceUntilIdle()
        assertWithMessage(createdViewModels.lastOrNull()?.uiState?.value.toString()).that(condition()).isTrue()
    }

    private fun createViewModel(
        providerRepository: ProviderRepository = this.providerRepository,
        savedState: SavedStateHandle = SavedStateHandle()
    ): EpgViewModel =
        EpgViewModel(
            savedState = savedState,
            liveChannelOrderRepository = liveChannelOrderRepository,
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            channelRepository = channelRepository,
            epgRepository = epgRepository,
            epgSourceRepository = epgSourceRepository,
            favoriteRepository = favoriteRepository,
            preferencesRepository = preferencesRepository,
            parentalControlManager = parentalControlManager,
            programReminderManager = programReminderManager,
            getCustomCategories = getCustomCategories,
            scheduleRecording = scheduleRecording,
            recordingManager = recordingManager,
            playerEngineProvider = playerEngineProvider,
            pluginManager = pluginManager,
            livePreviewHandoffManager = livePreviewHandoffManager,
            application = application
        ).also {
            it.computeDispatcher = testDispatcher
            createdViewModels.add(it)
        }

    private fun clearViewModel(viewModel: EpgViewModel) {
        val clearMethod = ViewModel::class.java.declaredMethods.firstOrNull {
            it.parameterCount == 0 && it.name.startsWith("clear")
        } ?: error("Unable to find ViewModel clear method")
        clearMethod.isAccessible = true
        clearMethod.invoke(viewModel)
    }

    private fun configureGuide(provider: Provider, channels: List<Channel>) {
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
    }

    @Test fun `saved guide anchor is restored only while its window still shows now`() {
        val now = 1_700_000_000_000L
        val hour = 60 * 60 * 1000L
        assertThat(EpgViewModel.restorableGuideAnchor(now - 2 * hour, now)).isEqualTo(now - 2 * hour)
        assertThat(EpgViewModel.restorableGuideAnchor(now + 30 * 60 * 1000L, now)).isEqualTo(now + 30 * 60 * 1000L)
        assertThat(EpgViewModel.restorableGuideAnchor(now - 7 * hour, now)).isNull()
        assertThat(EpgViewModel.restorableGuideAnchor(now - 7 * 24 * hour, now)).isNull()
        assertThat(EpgViewModel.restorableGuideAnchor(now + 24 * hour, now)).isNull()
        assertThat(EpgViewModel.restorableGuideAnchor(null, now)).isNull()
        assertThat(EpgViewModel.restorableGuideAnchor(0L, now)).isNull()
    }

    @Test fun `guide sorts complete membership before paging and follows saved overrides`() = runTest {
        val provider = Provider(id = 71L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        val channels = (1L..200L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(preferencesRepository.defaultLiveChannelOrder).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrderMode.TITLE_DESC))
        val saved = MutableStateFlow(com.streamvault.domain.model.LiveChannelOrder())
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(saved)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.channels.size == 60 }
        assertThat(viewModel.uiState.value.channels.first().id).isEqualTo(200L)
        saved.value = com.streamvault.domain.model.LiveChannelOrder(com.streamvault.domain.model.LiveChannelOrderMode.MANUAL, listOf("stream:150"))
        waitForUiState { viewModel.uiState.value.channels.firstOrNull()?.id == 150L }
        assertThat(viewModel.uiState.value.channels).hasSize(60)
    }

    @Test fun `guide Favorites use the shared manual scope and update with saved order`() = runTest {
        val provider = Provider(id = 72L, name = "Provider", type = ProviderType.M3U,
            serverUrl = "https://example.test", createdAt = 123)
        val rows = listOf(
            Channel(id = 101L, providerId = provider.id, streamId = 101L, name = "Zulu"),
            Channel(id = 102L, providerId = provider.id, streamId = 102L, name = "Alpha")
        )
        val favorites = listOf(
            Favorite(id = 1L, providerId = provider.id, contentId = 101L, contentType = ContentType.LIVE, position = 0, addedAt = 1),
            Favorite(id = 2L, providerId = provider.id, contentId = 102L, contentType = ContentType.LIVE, position = 1024, addedAt = 2)
        )
        configureGuide(provider, rows)
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(com.streamvault.domain.model.VirtualCategoryIds.FAVORITES))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(favorites))
        whenever(favoriteRepository.getAllFavorites(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(favorites))
        whenever(channelRepository.getChannelsByIds(listOf(101L, 102L))).thenReturn(flowOf(rows))
        val saved = MutableStateFlow(com.streamvault.domain.model.LiveChannelOrder())
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(saved)
        whenever(liveChannelOrderRepository.hasSavedOrder(any())).thenReturn(false)
        whenever(liveChannelOrderRepository.initializeIfAbsent(any(), any())).thenAnswer {
            val requested = it.getArgument<com.streamvault.domain.model.LiveChannelOrder>(1)
            saved.value = requested
            requested
        }
        val viewModel = createViewModel()

        waitForUiState { viewModel.uiState.value.selectedCategoryId == com.streamvault.domain.model.VirtualCategoryIds.FAVORITES &&
            viewModel.uiState.value.channels.size == 2 }
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(101L, 102L).inOrder()
        saved.value = com.streamvault.domain.model.LiveChannelOrder(
            com.streamvault.domain.model.LiveChannelOrderMode.MANUAL,
            listOf("stream:102", "stream:101"),
            revision = 1L
        )
        waitForUiState { viewModel.uiState.value.channels.firstOrNull()?.id == 102L }
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(102L, 101L).inOrder()
    }

    @Test
    fun `guide retains enriched schedules across empty database emissions but not a different window`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channel = Channel(id = 1L, name = "One", providerId = provider.id, streamId = 101L, epgChannelId = "one")
        configureGuide(provider, listOf(channel))
        val emissions = MutableStateFlow(listOf(channel))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(emissions)
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(emissions)
        val program = Program(id = 1L, channelId = "one", title = "Headline", startTime = System.currentTimeMillis() - 60_000L,
            endTime = System.currentTimeMillis() + 60_000L, providerId = provider.id)
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any()))
            .thenReturn(mapOf("101" to listOf(program)))
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.programsByChannel["1:101"] == listOf(program) }

        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        emissions.value = listOf(channel.copy(name = "Updated channel"))
        waitForUiState { viewModel.uiState.value.channels.firstOrNull()?.name == "Updated channel" }
        assertThat(viewModel.uiState.value.programsByChannel["1:101"]).containsExactly(program)
        assertThat(viewModel.uiState.value.channelsWithSchedule).isEqualTo(1)
        assertThat(viewModel.uiState.value.failedScheduleCount).isEqualTo(0)

        viewModel.jumpForward()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.programsByChannel).isEmpty()
    }

    @Test
    fun `guide discards retained schedules when provider guide source policy changes`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channel = Channel(id = 1L, name = "One", providerId = provider.id, streamId = 101L)
        configureGuide(provider, listOf(channel))
        val activeProvider = MutableStateFlow(provider)
        whenever(providerRepository.getActiveProvider()).thenReturn(activeProvider)
        val program = Program(id = 1L, channelId = "101", title = "Headline", startTime = System.currentTimeMillis() - 60_000L,
            endTime = System.currentTimeMillis() + 60_000L, providerId = provider.id)
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any()))
            .thenReturn(mapOf("101" to listOf(program)))
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.programsByChannel["1:101"] == listOf(program) }

        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        activeProvider.value = provider.copy(guideSourcePolicy = com.streamvault.domain.model.GuideSourcePolicy.DISABLED)
        waitForUiState { viewModel.uiState.value.programsByChannel.isEmpty() }
        assertThat(viewModel.uiState.value.channelsWithSchedule).isEqualTo(0)
    }

    @Test
    fun `guide pages through visible channels even when hidden categories span pages`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..200L).map {
            Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it,
                categoryId = if (it <= 65 || it in 90L..155L) 10L else 20L)
        }
        configureGuide(provider, channels)
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(setOf(10L)))
        val viewModel = createViewModel()

        waitForUiState { viewModel.uiState.value.channels.size == 60 }
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactlyElementsIn(
            channels.filter { it.categoryId == 20L }.take(60).map { it.id }
        ).inOrder()
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()

        viewModel.requestMoreChannels()
        waitForUiState { !viewModel.uiState.value.hasMoreChannels }
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactlyElementsIn(
            channels.filter { it.categoryId == 20L }.map { it.id }
        ).inOrder()
    }

    @Test
    fun `guide exposes paging progress when a page has no scheduled rows`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..180L).map {
            Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it)
        }
        configureGuide(provider, channels)
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(true))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any()))
            .thenAnswer { invocation ->
                val ids: List<Long> = invocation.getArgument(1)
                ids.filter { it <= 60L || it > 120L }.associate { id ->
                    id.toString() to listOf(Program(id = id, channelId = id.toString(), title = "Program $id",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L, providerId = provider.id))
                }
            }
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.uiState.value.channels).hasSize(60)

        viewModel.requestMoreChannels()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 120 && !viewModel.uiState.value.isLoadingMoreChannels }
        assertThat(viewModel.uiState.value.channels).hasSize(60)
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()

        viewModel.requestMoreChannels()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 180 && !viewModel.uiState.value.isLoadingMoreChannels }
        assertThat(viewModel.uiState.value.channels).hasSize(120)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
    }

    @Test
    fun `a guide filter that matches nothing on the first page loads further pages itself`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..600L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(true))
        stubPrograms(provider, setOf(75L, 500L))
        val viewModel = createViewModel()

        waitForUiState { viewModel.uiState.value.channels.map { it.id } == listOf(75L) }

        // Nothing but channel 500 matches now: paging stops after a few empty pages and offers more.
        stubPrograms(provider, setOf(500L))
        viewModel.jumpForward()
        waitForUiState { viewModel.uiState.value.canLoadMoreFilteredChannels }
        assertThat(viewModel.uiState.value.channels).isEmpty()

        repeat(3) {
            if (viewModel.uiState.value.channels.isEmpty()) {
                waitForUiState { viewModel.uiState.value.canLoadMoreFilteredChannels }
                viewModel.loadMoreFilteredChannels()
                testDispatcher.scheduler.advanceUntilIdle()
            }
        }
        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(500L)
    }

    private fun stubPrograms(provider: Provider, idsWithPrograms: Set<Long>) = runBlocking {
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any()))
            .thenAnswer { invocation ->
                val ids: List<Long> = invocation.getArgument(1)
                val start: Long = invocation.getArgument(2)
                val end: Long = invocation.getArgument(3)
                ids.filter { it in idsWithPrograms }.associate { id ->
                    id.toString() to listOf(Program(id = id, channelId = id.toString(), title = "Program $id",
                        startTime = start, endTime = end, providerId = provider.id))
                }
            }
    }

    @Test
    fun `guide keeps loaded channel pages when the snapshot is republished`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..150L).map {
            Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it)
        }
        configureGuide(provider, channels)
        val emissions = MutableStateFlow(channels)
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(emissions)
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(emissions)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }

        viewModel.requestMoreChannels()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 120 && !viewModel.uiState.value.isLoadingMoreChannels }

        emissions.value = channels.map { if (it.id == 1L) it.copy(name = "Renamed") else it }
        waitForUiState { viewModel.uiState.value.channels.firstOrNull()?.name == "Renamed" }
        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(120)

        viewModel.jumpForward()
        advanceUntilIdle()
        waitForUiState { !viewModel.uiState.value.isRefreshing }
        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(120)
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()
    }

    @Test
    fun `active search publishes no more pages and does not page the base list`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..200L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()

        viewModel.updateProgramSearchQuery("Channel 7")
        waitForUiState { viewModel.uiState.value.programSearchQuery == "Channel 7" && !viewModel.uiState.value.hasMoreChannels }
        viewModel.requestMoreChannels()
        assertThat(viewModel.requestChannelWindow(150L)).isFalse()
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(60)

        viewModel.clearProgramSearch()
        waitForUiState { viewModel.uiState.value.hasMoreChannels }
    }

    @Test
    fun `a name match beyond the loaded page shows its external guide schedule`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..200L).map {
            Channel(id = it, name = if (it == 150L) "Zebra" else "Channel $it", providerId = provider.id, streamId = it)
        }
        configureGuide(provider, channels)
        stubPrograms(provider, setOf(150L))
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }

        viewModel.updateProgramSearchQuery("Zebra")

        waitForUiState { viewModel.uiState.value.channels.map { it.id } == listOf(150L) }
        val row = viewModel.uiState.value.channels.single()
        assertThat(viewModel.uiState.value.programsByChannel[row.guideRowKey()].orEmpty().map { it.title })
            .containsExactly("Program 150")
    }

    @Test
    fun `favorites only narrows a custom group`() = runTest {
        val provider = Provider(id = 73L, name = "Provider", type = ProviderType.M3U,
            serverUrl = "https://example.test", createdAt = 123)
        val rows = listOf(
            Channel(id = 101L, providerId = provider.id, streamId = 101L, name = "One"),
            Channel(id = 102L, providerId = provider.id, streamId = 102L, name = "Two")
        )
        val group = com.streamvault.domain.model.VirtualGroup(id = 5L, providerId = provider.id, name = "Mine", identityKey = "mine")
        val members = rows.mapIndexed { index, row ->
            Favorite(id = index + 1L, providerId = provider.id, contentId = row.id, contentType = ContentType.LIVE,
                position = index, groupId = group.id, addedAt = 1)
        }
        val favorite = Favorite(id = 9L, providerId = provider.id, contentId = 102L, contentType = ContentType.LIVE, addedAt = 1)
        configureGuide(provider, rows)
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(-group.id))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(true))
        whenever(favoriteRepository.getGroups(any<Long>(), eq(ContentType.LIVE))).thenReturn(flowOf(listOf(group)))
        whenever(favoriteRepository.getGroups(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(listOf(group)))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(listOf(favorite)))
        whenever(favoriteRepository.getAllFavorites(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(members + favorite))
        whenever(favoriteRepository.getFavoritesByGroup(group.id)).thenReturn(flowOf(members))
        whenever(channelRepository.getChannelsByIds(any(), any())).thenReturn(flowOf(rows))
        whenever(liveChannelOrderRepository.hasSavedOrder(any())).thenReturn(false)
        whenever(liveChannelOrderRepository.initializeIfAbsent(any(), any())).thenAnswer {
            it.getArgument<com.streamvault.domain.model.LiveChannelOrder>(1)
        }
        whenever(liveChannelOrderRepository.save(any(), any(), any())).thenAnswer {
            com.streamvault.domain.repository.LiveChannelOrderSaveResult.Saved(it.getArgument(2))
        }

        val viewModel = createViewModel()

        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == -group.id &&
                viewModel.uiState.value.channels.map { it.id } == listOf(102L)
        }
    }

    @Test
    fun `EPG match cannot be adjusted when the guide policy ignores external sources`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        configureGuide(provider, emptyList())
        val viewModel = createViewModel()

        fun stubPolicy(policy: com.streamvault.domain.model.GuideSourcePolicy) = runBlocking {
            whenever(providerRepository.getProvider(provider.id)).thenReturn(provider.copy(guideSourcePolicy = policy))
        }
        stubPolicy(com.streamvault.domain.model.GuideSourcePolicy.PROVIDER_ONLY)
        assertThat(viewModel.canAdjustEpgMatch(provider.id)).isFalse()
        stubPolicy(com.streamvault.domain.model.GuideSourcePolicy.AUTO)
        assertThat(viewModel.canAdjustEpgMatch(provider.id)).isTrue()
    }

    @Test
    fun `changing an EPG match keeps the loaded rows and drops the old programmes`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..300L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        stubPrograms(provider, setOf(150L))
        whenever(epgSourceRepository.getOverrideCandidates(any(), any(), any())).thenReturn(emptyList())
        whenever(epgSourceRepository.clearManualOverride(provider.id, 150L))
            .thenReturn(com.streamvault.domain.model.Result.success(Unit))
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        viewModel.requestMoreChannels()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 120 && !viewModel.uiState.value.isLoadingMoreChannels }
        viewModel.requestMoreChannels()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 180 && !viewModel.uiState.value.isLoadingMoreChannels }
        val key = checkNotNull(channels[149].guideRowKey())
        assertThat(viewModel.uiState.value.programsByChannel[key]).isNotEmpty()

        stubPrograms(provider, emptySet())
        viewModel.openEpgOverride(channels[149])
        viewModel.clearEpgOverride()
        testDispatcher.scheduler.advanceUntilIdle()

        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(180)
        assertThat(viewModel.uiState.value.programsByChannel[key].orEmpty()).isEmpty()
    }

    @Test
    fun `an open guide shows programmes fetched later for a picked match`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..3L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        stubPrograms(provider, emptySet())
        val fetches = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        whenever(epgSourceRepository.observePinnedProgrammeFetches()).thenReturn(fetches)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 3 }
        val key = checkNotNull(channels[1].guideRowKey())

        stubPrograms(provider, setOf(2L))
        fetches.tryEmit(Unit)

        waitForUiState { viewModel.uiState.value.programsByChannel[key].orEmpty().isNotEmpty() }
    }

    @Test
    fun `focus restore to a far channel loads its page in one request`() = runTest {


        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }

        val callsBefore = programQueryCount()
        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 720 && !viewModel.uiState.value.isLoadingMoreChannels }
        assertThat(viewModel.uiState.value.channels.any { it.id == 700L }).isTrue()
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()
        // One programme query for the jump, not one per skipped page (11 pages).
        assertThat(programQueryCount() - callsBefore).isEqualTo(1)
    }

    @Test
    fun `focus restore skips paging for unknown or already loaded channels`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..200L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }

        val callsBefore = programQueryCount()
        assertThat(viewModel.requestChannelWindow(99_999L)).isFalse()
        assertThat(viewModel.requestChannelWindow(5L)).isFalse()
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(60)
        assertThat(programQueryCount()).isEqualTo(callsBefore)
    }

    private fun programQueryIds(): List<List<Long>> = org.mockito.Mockito.mockingDetails(epgRepository).invocations
        .filter { it.method.name == "getResolvedProgramsForChannels" }
        .map { @Suppress("UNCHECKED_CAST") (it.arguments[1] as List<Long>) }

    @Test
    fun `gap pages after a focus jump load only the pages scrolled into view and only once`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 720 && !viewModel.uiState.value.isLoadingMoreChannels }

        val before = programQueryCount()
        // Indexes 100..130 span pages 1 and 2 (channel ids 61..180).
        viewModel.ensureProgrammesForRange(100, 130)
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(programQueryCount() - before).isEqualTo(1)
        assertThat(programQueryIds().last()).containsExactlyElementsIn((61L..180L).toList())

        // Repeats, and ranges on already loaded pages (first page, jump page), do not re-query.
        viewModel.ensureProgrammesForRange(100, 130)
        viewModel.ensureProgrammesForRange(0, 30)
        viewModel.ensureProgrammesForRange(680, 700)
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(programQueryCount() - before).isEqualTo(1)
    }

    @Test
    fun `a refresh discards an in flight gap page load`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val emissions = MutableStateFlow(channels)
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(emissions)
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(emissions)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 720 && !viewModel.uiState.value.isLoadingMoreChannels }

        val now = System.currentTimeMillis()
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any()))
            .doSuspendableAnswer { invocation ->
                kotlinx.coroutines.delay(1_000L)
                val ids: List<Long> = invocation.getArgument(1)
                ids.associate { id ->
                    id.toString() to listOf(Program(id = id, channelId = id.toString(), title = "STALE",
                        startTime = now - 60_000L, endTime = now + 60_000L, providerId = provider.id))
                }
            }
        viewModel.ensureProgrammesForRange(100, 130)
        testDispatcher.scheduler.advanceTimeBy(500L)
        // Replace the snapshot while the gap load is still suspended.
        emissions.value = channels.map { if (it.id == 1L) it.copy(name = "Renamed") else it }
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        waitForUiState { viewModel.uiState.value.channels.firstOrNull()?.name == "Renamed" }
        testDispatcher.scheduler.advanceTimeBy(5_000L)
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.programsByChannel.values.flatten().none { it.title == "STALE" }).isTrue()
    }

    @Test
    fun `typing a guide search does not bulk load pending gap pages`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 720 && !viewModel.uiState.value.isLoadingMoreChannels }

        val before = programQueryCount()
        viewModel.updateProgramSearchQuery("n")
        testDispatcher.scheduler.advanceUntilIdle()
        // Only the shown matches are read, never the 600 rows of the skipped pages.
        assertThat(programQueryIds().drop(before).flatten().size).isAtMost(EpgViewModel.MAX_CHANNELS)
    }

    @Test
    fun `gap pages of a focus jump load immediately while a guide filter is active`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        // One visible row, so the guide shows its grid and does not page on by itself.
        stubPrograms(provider, setOf(1L))
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        viewModel.toggleScheduledOnly()

        testDispatcher.scheduler.advanceUntilIdle()

        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 720 && !viewModel.uiState.value.isLoadingMoreChannels }
        testDispatcher.scheduler.advanceUntilIdle()

        // Without the fix the skipped pages (ids 61..660) stay unloaded until the filter is toggled.
        assertThat(programQueryIds().flatten()).containsAtLeastElementsIn((61L..660L).toList())
    }

    @Test
    fun `a republish that retains a far jumped list reloads only a capped window`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 720 && !viewModel.uiState.value.isLoadingMoreChannels }

        val before = programQueryCount()
        viewModel.refresh()
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(programQueryCount()).isGreaterThan(before)
        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(720)
        assertThat(programQueryIds().drop(before).maxOf { it.size }).isAtMost(3 * EpgViewModel.MAX_CHANNELS)
    }

    @Test
    fun `a following guide saves no anchor and a user jump saves one`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..10L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }
        configureGuide(provider, channels)
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 10 }
        assertThat(viewModel.uiState.value.isFollowingNow).isTrue()

        viewModel.jumpForwardHalfHour()
        waitForUiState { !viewModel.uiState.value.isFollowingNow }
        verify(preferencesRepository).setGuideAnchorTime(any())

        viewModel.jumpToNow()
        waitForUiState { viewModel.uiState.value.isFollowingNow }
        verify(preferencesRepository).clearGuideAnchorTime()
    }

    @Test
    fun `a focus jump does not cancel or skip fallback enrichment of earlier rows`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.example.com")
        val channels = (1L..1000L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it, epgChannelId = "epg.$it") }
        configureGuide(provider, channels)
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(preferencesRepository.getEmptyGuideKeys(provider.id)).thenReturn(emptyMap())
        whenever(providerRepository.getProgramsForLiveStreams(eq(provider.id), any(), any())).doSuspendableAnswer { invocation ->
            kotlinx.coroutines.delay(5_000L)
            val requests: List<LiveStreamProgramRequest> = invocation.getArgument(1)
            requests.associateWith { request ->
                com.streamvault.domain.model.Result.success(listOf(Program(id = request.streamId, channelId = request.epgChannelId.orEmpty(), title = "Program ${request.streamId}",
                    startTime = System.currentTimeMillis() - 60_000L, endTime = System.currentTimeMillis() + 60_000L, providerId = provider.id)))
            }
        }
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceTimeBy(1_000L)
        waitForUiStateWithoutIdle { viewModel.uiState.value.loadedChannelCount == 60 }
        assertThat(viewModel.requestChannelWindow(700L)).isTrue()
        waitForUiState { viewModel.uiState.value.programsByChannel["1:700"].orEmpty().isNotEmpty() }
        waitForUiState { viewModel.uiState.value.programsByChannel["1:1"].orEmpty().isNotEmpty() }
    }

    private fun waitForUiStateWithoutIdle(condition: () -> Boolean) {
        assertWithMessage(createdViewModels.lastOrNull()?.uiState?.value.toString()).that(condition()).isTrue()
    }

    private fun programQueryCount(): Int = org.mockito.Mockito.mockingDetails(epgRepository).invocations
        .count { it.method.name == "getResolvedProgramsForChannels" }

    @Test
    fun `guide is empty when all channel categories are hidden`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")
        val channels = (1L..120L).map {
            Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it, categoryId = 10L)
        }
        configureGuide(provider, channels)
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(setOf(10L)))
        val viewModel = createViewModel()

        waitForUiState { !viewModel.uiState.value.isInitialLoading }
        assertThat(viewModel.uiState.value.channels).isEmpty()
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
    }

    @Test
    fun `guide enriches schedules for channels loaded after the first page`() = runTest {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.example.com")
        val channels = (1L..61L).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it, epgChannelId = "epg.$it") }
        configureGuide(provider, channels)
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(preferencesRepository.getEmptyGuideKeys(provider.id)).thenReturn(emptyMap())
        whenever(providerRepository.getProgramsForLiveStreams(eq(provider.id), any(), any())).thenAnswer { invocation ->
            val requests: List<LiveStreamProgramRequest> = invocation.getArgument(1)
            requests.associateWith { request ->
                com.streamvault.domain.model.Result.success(listOf(Program(id = request.streamId, channelId = request.epgChannelId.orEmpty(), title = "Program ${request.streamId}",
                    startTime = System.currentTimeMillis() - 60_000L, endTime = System.currentTimeMillis() + 60_000L, providerId = provider.id)))
            }
        }
        val viewModel = createViewModel()
        waitForUiState { viewModel.uiState.value.channelsWithSchedule == 60 }
        viewModel.requestMoreChannels()
        waitForUiState { viewModel.uiState.value.channels.size == 61 }
        waitForUiState { viewModel.uiState.value.programsByChannel["1:61"].orEmpty().isNotEmpty() }
        assertThat(viewModel.uiState.value.channelsWithSchedule).isEqualTo(61)
        assertThat(viewModel.uiState.value.failedScheduleCount).isEqualTo(0)
    }

    @Test
    fun `guide loads programs with one batched repository call and omits empty channels`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val channels = listOf(
            Channel(id = 1L, name = "One", providerId = provider.id, epgChannelId = "one"),
            Channel(id = 2L, name = "Two", providerId = provider.id, epgChannelId = "two")
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannels(provider.id)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), eq(listOf("one", "two")), any(), any())).thenReturn(
            mapOf(
                "one" to listOf(
                    Program(
                        id = 1L,
                        channelId = "one",
                        title = "Headline",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L,
                        providerId = provider.id
                    )
                ),
                "two" to emptyList()
            )
        )

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState { viewModel.uiState.value.programsByChannel.keys == setOf("1:one") }

        assertThat(viewModel.uiState.value.programsByChannel.keys).containsExactly("1:one")
        verify(epgRepository, atLeastOnce()).getResolvedProgramsForChannels(eq(provider.id), eq(listOf(1L, 2L)), any(), any())
        verify(epgRepository, atLeastOnce()).getProgramsForChannelsSnapshot(eq(provider.id), eq(listOf("one", "two")), any(), any())
        verify(epgRepository, never()).getProgramsForChannel(any(), any(), any(), any())
    }

    @Test
    fun `guide fallback loads native programs keyed by stream id`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val streamId = 101L
        val channels = listOf(
            Channel(id = 1L, name = "One", providerId = provider.id, epgChannelId = "native.one", streamId = streamId)
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannels(provider.id)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), eq(listOf("native.one", streamId.toString())), any(), any())).thenReturn(
            mapOf(
                "native.one" to listOf(
                    Program(
                        id = 1L,
                        channelId = "native.one",
                        title = "Headline",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L,
                        providerId = provider.id
                    )
                )
            )
        )

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState { viewModel.uiState.value.programsByChannel["1:$streamId"].orEmpty().isNotEmpty() }

        assertThat(viewModel.uiState.value.programsByChannel.keys).containsExactly("1:$streamId")
        verify(epgRepository, atLeastOnce()).getProgramsForChannelsSnapshot(eq(provider.id), eq(listOf("native.one", streamId.toString())), any(), any())
    }

    @Test
    fun `guide updates provider metadata when active provider id stays the same`() = runTest {
        val originalProvider = Provider(
            id = 1L,
            name = "Provider One",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val renamedProvider = originalProvider.copy(name = "Provider Renamed")

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(originalProvider, renamedProvider))
        whenever(preferencesRepository.getHiddenCategoryIds(originalProvider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(originalProvider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(originalProvider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(originalProvider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannelsByCategory(originalProvider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(emptyList()))
        whenever(channelRepository.getChannelsPreferringHealthy(originalProvider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(originalProvider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(originalProvider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(originalProvider.id), any(), any(), any())).thenReturn(emptyMap())

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState { viewModel.uiState.value.currentProviderName == renamedProvider.name }

        assertThat(viewModel.uiState.value.currentProviderName).isEqualTo(renamedProvider.name)
    }

    @Test
    fun `guide search finds matching program beyond initially loaded category page`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val loadedChannel = Channel(id = 1L, name = "One", providerId = provider.id, epgChannelId = "one", categoryId = 10L)
        val laterChannel = Channel(id = 2L, name = "Two", providerId = provider.id, epgChannelId = "two", categoryId = 10L)
        val channels = listOf(
            loadedChannel,
            laterChannel
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannels(provider.id)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(listOf(loadedChannel)))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(listOf(loadedChannel)))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, 10L)).thenReturn(flowOf(listOf(loadedChannel)))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), eq(listOf("one")), any(), any())).thenReturn(
            mapOf(
                "one" to listOf(
                    Program(
                        id = 1L,
                        channelId = "one",
                        title = "Headline",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L,
                        providerId = provider.id
                    )
                )
            )
        )
        whenever(epgRepository.searchPrograms(eq(provider.id), eq("Headline"), any(), any(), eq(10L), any())).thenReturn(
            flowOf(
                listOf(
                    Program(
                        id = 2L,
                        channelId = "two",
                        title = "Headline Update",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L,
                        providerId = provider.id
                    )
                )
            )
        )

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID &&
                !viewModel.uiState.value.isRefreshing
        }
        viewModel.selectCategory(10L)
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == 10L &&
                !viewModel.uiState.value.isRefreshing &&
                viewModel.uiState.value.channels.map { it.id } == listOf(1L) &&
                viewModel.uiState.value.programsByChannel.keys == setOf("1:one")
        }
        viewModel.updateProgramSearchQuery("Headline")
        testDispatcher.scheduler.advanceTimeBy(200L)
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.programSearchQuery == "Headline" &&
                viewModel.uiState.value.channels.map { it.id } == listOf(2L) &&
                viewModel.uiState.value.programsByChannel.keys == setOf("1:two")
        }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(2L)
        assertThat(viewModel.uiState.value.programsByChannel.keys).containsExactly("1:two")
        assertThat(viewModel.uiState.value.programSearchQuery).isEqualTo("Headline")
        verify(epgRepository).searchPrograms(eq(provider.id), eq("Headline"), any(), any(), eq(10L), any())
        verify(epgRepository, never()).getProgramsForChannel(any(), any(), any(), any())
    }

    @Test
    fun `guide search finds programmes from external guides`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val loadedChannel = Channel(id = 1L, name = "One", providerId = provider.id, epgChannelId = "one", categoryId = 10L)
        val laterChannel = Channel(id = 2L, name = "Two", providerId = provider.id, epgChannelId = "two", categoryId = 10L)
        val channels = listOf(loadedChannel, laterChannel)
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannels(provider.id)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(listOf(loadedChannel)))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(listOf(loadedChannel)))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, 10L)).thenReturn(flowOf(listOf(loadedChannel)))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        // The provider's own guide has no match: the programme only exists in an external XMLTV guide.
        whenever(epgRepository.searchPrograms(eq(provider.id), eq("Headline"), any(), any(), anyOrNull(), any()))
            .thenReturn(flowOf(emptyList()))
        whenever(epgRepository.searchResolvedPrograms(eq(provider.id), eq("Headline"), any(), any(), anyOrNull(), any()))
            .thenReturn(
                mapOf(
                    laterChannel.id to listOf(
                        Program(
                            id = 9L,
                            channelId = "xmltv.two",
                            title = "Headline Update",
                            startTime = System.currentTimeMillis() - 60_000L,
                            endTime = System.currentTimeMillis() + 60_000L,
                            providerId = provider.id
                        )
                    )
                )
            )

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID &&
                !viewModel.uiState.value.isRefreshing
        }
        viewModel.selectCategory(10L)
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == 10L && !viewModel.uiState.value.isRefreshing
        }
        viewModel.updateProgramSearchQuery("Headline")
        testDispatcher.scheduler.advanceTimeBy(200L)
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.programSearchQuery == "Headline" &&
                viewModel.uiState.value.channels.map { it.id } == listOf(2L)
        }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(2L)
        assertThat(viewModel.uiState.value.programsByChannel["1:two"].orEmpty().map { it.title })
            .containsExactly("Headline Update")
        verify(epgRepository).searchResolvedPrograms(
            eq(provider.id), eq("Headline"), any(), any(), eq(listOf(1L, 2L)), any()
        )
    }

    @Test
    fun `guide search by channel name preserves loaded schedule`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val channels = listOf(
            Channel(id = 1L, name = "BBC One", providerId = provider.id, epgChannelId = "one", categoryId = 10L, categoryName = "News"),
            Channel(id = 2L, name = "Sports Two", providerId = provider.id, epgChannelId = "two", categoryId = 10L, categoryName = "News")
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannels(provider.id)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, 10L)).thenReturn(flowOf(channels))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), eq(listOf("one", "two")), any(), any())).thenReturn(
            mapOf(
                "one" to listOf(
                    Program(
                        id = 1L,
                        channelId = "one",
                        title = "Breakfast",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L,
                        providerId = provider.id
                    ),
                    Program(
                        id = 2L,
                        channelId = "one",
                        title = "Midday Update",
                        startTime = System.currentTimeMillis() + 60_000L,
                        endTime = System.currentTimeMillis() + 120_000L,
                        providerId = provider.id
                    )
                ),
                "two" to listOf(
                    Program(
                        id = 3L,
                        channelId = "two",
                        title = "Scoreboard",
                        startTime = System.currentTimeMillis() - 60_000L,
                        endTime = System.currentTimeMillis() + 60_000L,
                        providerId = provider.id
                    )
                )
            )
        )

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID &&
                !viewModel.uiState.value.isRefreshing
        }
        viewModel.selectCategory(10L)
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == 10L &&
                !viewModel.uiState.value.isRefreshing &&
                viewModel.uiState.value.channels.map { it.id } == listOf(1L, 2L) &&
                viewModel.uiState.value.programsByChannel.keys == setOf("1:one", "1:two")
        }
        viewModel.updateProgramSearchQuery("BBC")
        testDispatcher.scheduler.advanceTimeBy(200L)
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.programSearchQuery == "BBC" &&
                viewModel.uiState.value.channels.map { it.id } == listOf(1L) &&
                viewModel.uiState.value.programsByChannel["1:one"]?.size == 2
        }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(1L)
        assertThat(viewModel.uiState.value.programsByChannel["1:one"]?.map(Program::title))
            .containsExactly("Breakfast", "Midday Update")
        assertThat(viewModel.uiState.value.programSearchQuery).isEqualTo("BBC")
    }

    @Test
    fun `guide prefers healthy channels but falls back when favorite channels have errors`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val healthyChannel = Channel(
            id = 1L,
            name = "Healthy",
            providerId = provider.id,
            epgChannelId = "healthy",
            number = 1,
            categoryId = 10L
        )
        val unhealthyFavorite = Channel(
            id = 2L,
            name = "Unhealthy Favorite",
            providerId = provider.id,
            epgChannelId = "unhealthy",
            number = 2,
            categoryId = 10L,
            errorCount = 3
        )

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(
            flowOf(listOf(healthyChannel, unhealthyFavorite))
        )
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(
            flowOf(listOf(healthyChannel))
        )
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(
            flowOf(listOf(healthyChannel, unhealthyFavorite))
        )
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, 10L)).thenReturn(
            flowOf(listOf(healthyChannel))
        )
        whenever(channelRepository.getChannelsByIds(listOf(unhealthyFavorite.id))).thenReturn(
            flowOf(listOf(unhealthyFavorite))
        )
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(
            flowOf(listOf(Favorite(providerId = provider.id, contentId = unhealthyFavorite.id, contentType = ContentType.LIVE)))
        )
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())

        val viewModel = createViewModel()

        advanceUntilIdle()
        viewModel.toggleFavoritesOnly()
        advanceUntilIdle()
        waitForUiState { viewModel.uiState.value.channels.map { it.id } == listOf(unhealthyFavorite.id) }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(unhealthyFavorite.id)
    }

    @Test
    fun `guide favorites only loads favorite channels outside first category page`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val firstPageChannel = Channel(
            id = 1L,
            name = "Paged Channel",
            providerId = provider.id,
            epgChannelId = "paged",
            number = 1,
            categoryId = 10L
        )
        val favoriteOutsidePage = Channel(
            id = 2L,
            name = "Favorite Outside Page",
            providerId = provider.id,
            epgChannelId = "favorite",
            number = 99,
            categoryId = 10L
        )

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(
            flowOf(listOf(firstPageChannel))
        )
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(
            flowOf(listOf(firstPageChannel))
        )
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(
            flowOf(listOf(firstPageChannel))
        )
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, 10L)).thenReturn(
            flowOf(listOf(firstPageChannel))
        )
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(
            flowOf(listOf(firstPageChannel, favoriteOutsidePage))
        )
        whenever(channelRepository.getChannelsByIds(listOf(favoriteOutsidePage.id))).thenReturn(
            flowOf(listOf(favoriteOutsidePage))
        )
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(
            flowOf(listOf(Favorite(providerId = provider.id, contentId = favoriteOutsidePage.id, contentType = ContentType.LIVE)))
        )
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID &&
                !viewModel.uiState.value.isRefreshing
        }
        viewModel.selectCategory(10L)
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == 10L &&
                !viewModel.uiState.value.isRefreshing &&
                viewModel.uiState.value.channels.map { it.id } == listOf(firstPageChannel.id)
        }
        viewModel.toggleFavoritesOnly()
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.showFavoritesOnly &&
                !viewModel.uiState.value.isRefreshing &&
                viewModel.uiState.value.channels.map { it.id } == listOf(favoriteOutsidePage.id)
        }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(favoriteOutsidePage.id)
        verify(channelRepository, atLeastOnce()).getChannelsByIds(listOf(favoriteOutsidePage.id))
    }

    @Test
    fun `guide defaults to all channels when favorite startup category is empty`() = runTest {
        val provider = Provider(
            id = 1L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://provider.example.com"
        )
        val channels = listOf(
            Channel(id = 1L, name = "One", providerId = provider.id, epgChannelId = "one", categoryId = 10L)
        )

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(provider.id, ContentType.LIVE)).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News", count = 1))))
        whenever(channelRepository.getChannelsByCategory(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, ChannelRepository.ALL_CHANNELS_ID)).thenReturn(flowOf(channels))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(com.streamvault.domain.model.VirtualCategoryIds.FAVORITES))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(eq(provider.id), any(), any(), any())).thenReturn(emptyMap())

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState { viewModel.uiState.value.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID }

        assertThat(viewModel.uiState.value.selectedCategoryId).isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
    }

    @Test
    fun `combined guide merges favorites across member providers`() = runTest {
        val providerOneChannel = Channel(
            id = 101L,
            name = "Provider One Favorite",
            providerId = 1L,
            epgChannelId = "one",
            number = 1,
            categoryId = 10L
        )
        val providerTwoChannel = Channel(
            id = 201L,
            name = "Provider Two Favorite",
            providerId = 2L,
            epgChannelId = "two",
            number = 2,
            categoryId = 20L
        )
        val profile = CombinedM3uProfile(
            id = 77L,
            name = "Combined",
            members = listOf(
                CombinedM3uProfileMember(profileId = 77L, providerId = 1L, priority = 0, enabled = true),
                CombinedM3uProfileMember(profileId = 77L, providerId = 2L, priority = 1, enabled = true)
            )
        )

        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(profile.id))
        )
        whenever(combinedM3uRepository.getProfile(profile.id)).thenReturn(profile)
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey)).thenReturn(
            flowOf(com.streamvault.domain.model.LiveCategoryOrder())
        )
        whenever(combinedM3uRepository.getCombinedAllChannels(profile.id)).thenReturn(
            flowOf(listOf(providerOneChannel, providerTwoChannel))
        )
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(
            flowOf(
                listOf(
                    CombinedCategory(
                        category = Category(id = 10L, name = "One"),
                        bindings = listOf(CombinedCategoryBinding(providerId = 1L, providerName = "Provider One", categoryId = 10L))
                    ),
                    CombinedCategory(
                        category = Category(id = 20L, name = "Two"),
                        bindings = listOf(CombinedCategoryBinding(providerId = 2L, providerName = "Provider Two", categoryId = 20L))
                    )
                )
            )
        )
        whenever(combinedM3uRepository.getCombinedChannels(eq(profile.id), any())).thenAnswer { invocation ->
            val combinedCategory = invocation.getArgument<CombinedCategory>(1)
            when (combinedCategory.category.id) {
                10L -> flowOf(listOf(providerOneChannel))
                20L -> flowOf(listOf(providerTwoChannel))
                else -> flowOf(emptyList())
            }
        }
        whenever(channelRepository.getChannelsByIds(listOf(providerOneChannel.id, providerTwoChannel.id))).thenReturn(
            flowOf(listOf(providerOneChannel, providerTwoChannel))
        )
        whenever(favoriteRepository.getFavorites(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(
            flowOf(
                listOf(
                    Favorite(providerId = 1L, contentId = providerOneChannel.id, contentType = ContentType.LIVE, position = 0),
                    Favorite(providerId = 2L, contentId = providerTwoChannel.id, contentType = ContentType.LIVE, position = 1)
                )
            )
        )
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(true))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(com.streamvault.domain.model.VirtualCategoryIds.FAVORITES))
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(any(), any(), any(), any())).thenReturn(emptyMap())

        val viewModel = createViewModel()

        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.channels.map { it.id } == listOf(providerOneChannel.id, providerTwoChannel.id)
        }

        assertThat(viewModel.uiState.value.channels.map { it.id })
            .containsExactly(providerOneChannel.id, providerTwoChannel.id)
        verify(favoriteRepository, atLeastOnce()).getFavorites(argThat<List<Long>> { this == listOf(1L, 2L) }, eq(ContentType.LIVE))
    }

    private data class CombinedSearchFixture(
        val one: Channel,
        val two: Channel,
        val viewModel: EpgViewModel
    )

    private fun combinedSearchProgram(id: Long, channelId: String, providerId: Long) = Program(
        id = id,
        channelId = channelId,
        title = "Derby Special",
        startTime = System.currentTimeMillis() - 60_000L,
        endTime = System.currentTimeMillis() + 60_000L,
        providerId = providerId
    )

    private fun setUpCombinedSearch(defaultCategoryId: Long): CombinedSearchFixture = runBlocking {
        val one = Channel(id = 101L, name = "Alpha", providerId = 1L, epgChannelId = "one", categoryId = 10L)
        val two = Channel(id = 201L, name = "Beta", providerId = 2L, epgChannelId = "two", categoryId = 20L)
        val profile = CombinedM3uProfile(
            id = 77L,
            name = "Combined",
            members = listOf(
                CombinedM3uProfileMember(profileId = 77L, providerId = 1L, priority = 0, enabled = true),
                CombinedM3uProfileMember(profileId = 77L, providerId = 2L, priority = 1, enabled = true)
            )
        )
        val merged = CombinedCategory(
            category = Category(id = 10L, name = "Sports"),
            bindings = listOf(
                CombinedCategoryBinding(providerId = 1L, providerName = "One", categoryId = 10L),
                CombinedCategoryBinding(providerId = 2L, providerName = "Two", categoryId = 20L)
            )
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(profile.id))
        )
        whenever(combinedM3uRepository.getProfile(profile.id)).thenReturn(profile)
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey)).thenReturn(
            flowOf(com.streamvault.domain.model.LiveCategoryOrder())
        )
        whenever(combinedM3uRepository.getCombinedAllChannels(profile.id)).thenReturn(flowOf(listOf(one, two)))
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(listOf(merged)))
        whenever(combinedM3uRepository.getCombinedChannels(eq(profile.id), any())).thenReturn(flowOf(listOf(one, two)))
        whenever(preferencesRepository.guideDensity).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideChannelMode).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideScheduledOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.guideAnchorTime).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(defaultCategoryId))
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.getProgramsForChannelsSnapshot(any(), any(), any(), any())).thenReturn(emptyMap())
        whenever(epgRepository.searchPrograms(eq(1L), eq("Derby"), any(), any(), anyOrNull(), any())).thenReturn(
            flowOf(listOf(combinedSearchProgram(1L, "one", 1L)))
        )
        whenever(epgRepository.searchPrograms(eq(2L), eq("Derby"), any(), any(), anyOrNull(), any())).thenReturn(
            flowOf(listOf(combinedSearchProgram(2L, "two", 2L)))
        )
        CombinedSearchFixture(one, two, createViewModel())
    }

    @Test
    fun `combined guide keeps the schedules of providers that reuse a stream id apart`() = runTest {
        val fixture = setUpCombinedSearch(ChannelRepository.ALL_CHANNELS_ID)
        // Both panels number their channel 101.
        val one = fixture.one.copy(streamId = 101L)
        val two = fixture.two.copy(streamId = 101L)
        whenever(combinedM3uRepository.getCombinedAllChannels(77L)).thenReturn(flowOf(listOf(one, two)))
        val news = combinedSearchProgram(1L, "101", 1L).copy(title = "News")
        val sports = combinedSearchProgram(2L, "101", 2L).copy(title = "Sports")
        whenever(epgRepository.getResolvedProgramsForChannels(eq(1L), any(), any(), any()))
            .thenReturn(mapOf("101" to listOf(news)))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(2L), any(), any(), any()))
            .thenReturn(mapOf("101" to listOf(sports)))

        advanceUntilIdle()
        waitForUiState {
            fixture.viewModel.uiState.value.programsByChannel.size == 2
        }

        val programs = fixture.viewModel.uiState.value.programsByChannel
        assertThat(programs[one.guideRowKey()]).containsExactly(news)
        assertThat(programs[two.guideRowKey()]).containsExactly(sports)
    }

    @Test
    fun `unlocking a combined category unlocks all of a provider's categories at once`() = runTest {
        val fixture = setUpCombinedSearch(ChannelRepository.ALL_CHANNELS_ID)
        val merged = CombinedCategory(
            category = Category(id = 10L, name = "Sports"),
            bindings = listOf(
                CombinedCategoryBinding(providerId = 1L, providerName = "One", categoryId = 10L),
                CombinedCategoryBinding(providerId = 1L, providerName = "One", categoryId = 11L),
                CombinedCategoryBinding(providerId = 2L, providerName = "Two", categoryId = 20L)
            )
        )
        whenever(combinedM3uRepository.getCombinedCategories(77L)).thenReturn(flowOf(listOf(merged)))
        advanceUntilIdle()
        waitForUiState {
            fixture.viewModel.uiState.value.combinedProfileId != null &&
                fixture.viewModel.uiState.value.categories.any { it.id == 10L }
        }

        fixture.viewModel.unlockCategory(10L)

        verify(parentalControlManager).unlockCategories(1L, setOf(10L, 11L))
        verify(parentalControlManager).unlockCategories(2L, setOf(20L))
        verify(parentalControlManager, never()).unlockCategory(any(), any())
    }

    @Test
    fun `the PIN for a channel of a combined guide unlocks that channel's own category`() = runTest {
        val fixture = setUpCombinedSearch(ChannelRepository.ALL_CHANNELS_ID)
        waitForUiState { fixture.viewModel.uiState.value.combinedProfileId != null }

        fixture.viewModel.unlockCategoryOf(Channel(id = 5L, name = "Five", categoryId = 20L, providerId = 2L))

        verify(parentalControlManager).unlockCategory(2L, 20L)
    }

    @Test
    fun `combined guide search on All Channels fans out to member providers`() = runTest {
        val fixture = setUpCombinedSearch(ChannelRepository.ALL_CHANNELS_ID)
        val viewModel = fixture.viewModel
        advanceUntilIdle()
        waitForUiState { viewModel.uiState.value.channels.size == 2 && !viewModel.uiState.value.isRefreshing }

        viewModel.updateProgramSearchQuery("Derby")
        testDispatcher.scheduler.advanceTimeBy(200L)
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.programSearchQuery == "Derby" &&
                viewModel.uiState.value.programsByChannel.keys == setOf("1:one", "2:two")
        }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(101L, 201L)
        verify(epgRepository).searchPrograms(eq(1L), eq("Derby"), any(), any(), anyOrNull(), any())
        verify(epgRepository).searchPrograms(eq(2L), eq("Derby"), any(), any(), anyOrNull(), any())
        verify(epgRepository, never()).searchPrograms(eq(0L), any(), any(), any(), anyOrNull(), any())
        verify(channelRepository, never()).getChannels(0L)

        assertThat(viewModel.guideMetadataSearch).isNotNull()
        viewModel.clearProgramSearch()
        testDispatcher.scheduler.advanceTimeBy(200L)
        advanceUntilIdle()
        waitForUiState { viewModel.guideMetadataSearch == null }
    }

    @Test
    fun `combined guide search on a merged category scopes each provider to its bound category`() = runTest {
        val fixture = setUpCombinedSearch(10L)
        val viewModel = fixture.viewModel
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == 10L &&
                viewModel.uiState.value.channels.size == 2 && !viewModel.uiState.value.isRefreshing
        }

        viewModel.updateProgramSearchQuery("Derby")
        testDispatcher.scheduler.advanceTimeBy(200L)
        advanceUntilIdle()
        waitForUiState {
            viewModel.uiState.value.programSearchQuery == "Derby" &&
                viewModel.uiState.value.programsByChannel.keys == setOf("1:one", "2:two")
        }

        assertThat(viewModel.uiState.value.channels.map { it.id }).containsExactly(101L, 201L)
        verify(epgRepository).searchPrograms(eq(1L), eq("Derby"), any(), any(), eq(10L), any())
        verify(epgRepository).searchPrograms(eq(2L), eq("Derby"), any(), any(), eq(20L), any())
        verify(channelRepository, never()).getChannelsByCategory(eq(0L), any())
    }

    // ── navigation arguments vs saved guide preferences (07 #18) ─────────────

    private fun configureSavedGuidePreferences(provider: Provider, savedAnchor: Long, gate: kotlinx.coroutines.CompletableDeferred<Unit>?) {
        val channels = listOf(Channel(id = 1L, name = "News One", providerId = provider.id, streamId = 1L, categoryId = 10L))
        configureGuide(provider, channels)
        runBlocking { whenever(providerRepository.getProvider(provider.id)).thenReturn(provider) }
        whenever(channelRepository.getChannelsByCategory(provider.id, 10L)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsPreferringHealthy(provider.id, 10L)).thenReturn(flowOf(channels))
        // Saved preferences that differ from every navigation argument below.
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.guideFavoritesOnly).thenReturn(flowOf(true))
        // The anchor is read last; holding it back makes the restore finish after navigation.
        whenever(preferencesRepository.guideAnchorTime).thenReturn(
            kotlinx.coroutines.flow.flow {
                gate?.await()
                emit(savedAnchor)
            }
        )
    }

    @Test
    fun `navigation arguments override saved guide preferences that finish restoring later`() = runTest(testDispatcher) {
        val provider = Provider(id = 73L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        val now = System.currentTimeMillis()
        val savedAnchor = now - 30 * 60 * 1000L
        val requestedAnchor = now + 15 * 60 * 1000L
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        configureSavedGuidePreferences(provider, savedAnchor, gate)

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.applyNavigationContext(categoryId = 10L, anchorTime = requestedAnchor, favoritesOnly = null)
        gate.complete(Unit) // the saved preferences now finish restoring
        testDispatcher.scheduler.advanceUntilIdle()

        waitForUiState {
            viewModel.uiState.value.selectedCategoryId == 10L && viewModel.uiState.value.guideAnchorTime == requestedAnchor
        }
        val state = viewModel.uiState.value
        assertThat(state.selectedCategoryId).isEqualTo(10L)
        assertThat(state.guideAnchorTime).isEqualTo(requestedAnchor)
        assertThat(state.showFavoritesOnly).isTrue()
    }

    @Test
    fun `a route without the favourites filter keeps the saved one and a later toggle`() = runTest(testDispatcher) {
        val provider = Provider(id = 75L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        configureSavedGuidePreferences(provider, System.currentTimeMillis() - 30 * 60 * 1000L, gate = null)

        val viewModel = createViewModel()
        viewModel.applyNavigationContext(categoryId = null, anchorTime = null, favoritesOnly = false)
        waitForUiState { viewModel.uiState.value.showFavoritesOnly }

        viewModel.toggleFavoritesOnly()
        viewModel.applyNavigationContext(categoryId = null, anchorTime = null, favoritesOnly = false)
        testDispatcher.scheduler.advanceUntilIdle()

        waitForUiState { !viewModel.uiState.value.showFavoritesOnly }
    }

    @Test
    fun `saved guide preferences apply when navigation passes no arguments`() = runTest(testDispatcher) {
        val provider = Provider(id = 74L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        val savedAnchor = System.currentTimeMillis() - 30 * 60 * 1000L
        configureSavedGuidePreferences(provider, savedAnchor, gate = null)

        val viewModel = createViewModel()
        viewModel.applyNavigationContext(categoryId = null, anchorTime = null, favoritesOnly = null)

        waitForUiState { viewModel.uiState.value.guideAnchorTime == savedAnchor }
        val state = viewModel.uiState.value
        assertThat(state.selectedCategoryId).isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
        assertThat(state.showFavoritesOnly).isTrue()
    }

    @Test
    fun `opens once at a programme of tomorrow, with its details`() = runTest(testDispatcher) {
        val provider = Provider(id = 75L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        val now = System.currentTimeMillis()
        configureSavedGuidePreferences(provider, savedAnchor = now, gate = null)
        val channel = Channel(id = 5L, name = "Five", providerId = provider.id, categoryId = 10L, streamUrl = "u", epgChannelId = "five")
        val tomorrow = now + 20 * 60 * 60 * 1000L
        val program = Program(channelId = "five", title = "Final", startTime = tomorrow, endTime = tomorrow + 3_600_000L)
        whenever(channelRepository.getChannel(5L)).thenReturn(channel)
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), eq(listOf(5L)), eq(tomorrow), any()))
            .thenReturn(mapOf("five" to listOf(program)))

        val viewModel = createViewModel()
        viewModel.applyNavigationContext(categoryId = 10L, anchorTime = tomorrow, favoritesOnly = false, channelId = 5L)

        waitForUiState { viewModel.uiState.value.guideAnchorTime == tomorrow && viewModel.programTarget.value != null }
        assertThat(viewModel.uiState.value.selectedCategoryId).isEqualTo(10L)
        assertThat(viewModel.uiState.value.showFavoritesOnly).isFalse()
        assertThat(viewModel.programTarget.value).isEqualTo(GuideProgramTarget(channel, program, isLocked = false))

        viewModel.onProgramTargetOpened()
        viewModel.applyNavigationContext(categoryId = 10L, anchorTime = tomorrow, favoritesOnly = false, channelId = 5L)
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.programTarget.value).isNull()
    }

    @Test
    fun `a restored guide does not open the route's programme again`() = runTest(testDispatcher) {
        val provider = Provider(id = 78L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        val now = System.currentTimeMillis()
        configureSavedGuidePreferences(provider, savedAnchor = now, gate = null)
        val channel = Channel(id = 5L, name = "Five", providerId = provider.id, categoryId = 10L, streamUrl = "u", epgChannelId = "five")
        val tomorrow = now + 20 * 60 * 60 * 1000L
        val program = Program(channelId = "five", title = "Final", startTime = tomorrow, endTime = tomorrow + 3_600_000L)
        whenever(channelRepository.getChannel(5L)).thenReturn(channel)
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), eq(listOf(5L)), eq(tomorrow), any()))
            .thenReturn(mapOf("five" to listOf(program)))
        val savedState = SavedStateHandle()
        val first = createViewModel(savedState = savedState)
        first.applyNavigationContext(categoryId = 10L, anchorTime = tomorrow, favoritesOnly = false, channelId = 5L)
        waitForUiState { first.programTarget.value != null }

        val restored = createViewModel(savedState = savedState)
        restored.applyNavigationContext(categoryId = 10L, anchorTime = tomorrow, favoritesOnly = false, channelId = 5L)
        waitForUiState { restored.uiState.value.showFavoritesOnly }

        assertThat(restored.programTarget.value).isNull()
        assertThat(restored.uiState.value.guideAnchorTime).isNotEqualTo(tomorrow)
    }

    @Test
    fun `a programme in a locked category asks for the PIN unless Search already unlocked it`() = runTest(testDispatcher) {
        val provider = Provider(id = 76L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test", createdAt = 123)
        val now = System.currentTimeMillis()
        configureSavedGuidePreferences(provider, savedAnchor = now, gate = null)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(1))
        whenever(channelRepository.getCategories(provider.id))
            .thenReturn(flowOf(listOf(Category(id = 10L, name = "Locked", isUserProtected = true))))
        val channel = Channel(id = 5L, name = "Five", providerId = provider.id, categoryId = 10L, streamUrl = "u", epgChannelId = "five")
        val start = now + 60 * 60 * 1000L
        val program = Program(channelId = "five", title = "Final", startTime = start, endTime = start + 3_600_000L)
        whenever(channelRepository.getChannel(5L)).thenReturn(channel)
        whenever(epgRepository.getResolvedProgramsForChannels(eq(provider.id), eq(listOf(5L)), eq(start), any()))
            .thenReturn(mapOf("five" to listOf(program)))

        listOf(emptySet<Long>() to true, setOf(10L) to false).forEach { (unlocked, locked) ->
            whenever(parentalControlManager.unlockedCategoriesForProvider(provider.id)).thenReturn(flowOf(unlocked))
            val viewModel = createViewModel()
            viewModel.applyNavigationContext(categoryId = 10L, anchorTime = start, favoritesOnly = false, channelId = 5L)
            waitForUiState { viewModel.programTarget.value != null }
            assertThat(viewModel.programTarget.value?.isLocked).isEqualTo(locked)
        }
    }

    private fun recordingFixture(): Triple<Channel, Program, com.streamvault.domain.model.RecordingItem> {
        val channel = Channel(id = 5L, name = "Five", providerId = 9L, streamId = 5L, streamUrl = "https://example.test/5")
        val now = System.currentTimeMillis()
        val program = Program(channelId = "5", title = "Show", startTime = now + 600_000L, endTime = now + 1_200_000L)
        val existing = com.streamvault.domain.model.RecordingItem(
            id = "r1", providerId = 9L, channelId = 6L, channelName = "Six", streamUrl = "https://example.test/6",
            scheduledStartMs = program.startTime, scheduledEndMs = program.endTime
        )
        return Triple(channel, program, existing)
    }

    @Test
    fun `a reminder that cannot be set is reported`() = runTest(testDispatcher) {
        val (channel, program, _) = recordingFixture()
        whenever(programReminderManager.scheduleReminder(any(), any(), any(), any(), any()))
            .thenReturn(com.streamvault.domain.model.Result.error("alarm limit"))
        whenever(programReminderManager.isReminderScheduled(any(), any(), any(), any())).thenReturn(false)
        configureGuide(Provider(id = 9L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test"), listOf(channel))
        val viewModel = createViewModel()

        viewModel.toggleProgramReminder(channel, program)
        waitForUiState { viewModel.uiState.value.reminderMessage != null }

        assertThat(viewModel.uiState.value.reminderMessage)
            .isEqualTo("resource-${com.streamvault.feature.live.R.string.epg_reminder_set_failed}")
    }

    @Test
    fun `typed recording conflict opens the conflict dialog regardless of message text`() = runTest(testDispatcher) {
        val (channel, program, existing) = recordingFixture()
        whenever(scheduleRecording.invoke(any())).thenReturn(
            com.streamvault.domain.model.Result.error(
                "not the english wording",
                com.streamvault.domain.model.RecordingConflictException("anything")
            )
        )
        whenever(recordingManager.getConflictingRecordings(any(), any(), eq(9L))).thenReturn(listOf(existing))
        configureGuide(Provider(id = 9L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test"), listOf(channel))
        val viewModel = createViewModel()

        viewModel.scheduleRecording(channel, program)
        waitForUiState { viewModel.uiState.value.pendingRecordingConflict != null }

        assertThat(viewModel.uiState.value.pendingRecordingConflict!!.conflictingItems).containsExactly(existing)
    }

    @Test
    fun `English conflict wording without the typed exception does not open the conflict dialog`() = runTest(testDispatcher) {
        val (channel, program, _) = recordingFixture()
        whenever(scheduleRecording.invoke(any())).thenReturn(
            com.streamvault.domain.model.Result.error("Recording conflicts with an existing active recording for X.")
        )
        configureGuide(Provider(id = 9L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test"), listOf(channel))
        val viewModel = createViewModel()

        viewModel.scheduleRecording(channel, program)
        waitForUiState { viewModel.uiState.value.recordingMessage != null }

        assertThat(viewModel.uiState.value.pendingRecordingConflict).isNull()
    }

    @Test
    fun `typed conflict with no resolvable recordings shows the localized conflict notice`() = runTest(testDispatcher) {
        val (channel, program, _) = recordingFixture()
        whenever(scheduleRecording.invoke(any())).thenReturn(
            com.streamvault.domain.model.Result.error(
                "English only text",
                com.streamvault.domain.model.RecordingConflictException("English only text")
            )
        )
        whenever(recordingManager.getConflictingRecordings(any(), any(), any())).thenReturn(emptyList())
        configureGuide(Provider(id = 9L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test"), listOf(channel))
        val viewModel = createViewModel()

        viewModel.scheduleRecording(channel, program)
        waitForUiState { viewModel.uiState.value.recordingMessage != null }

        assertThat(viewModel.uiState.value.pendingRecordingConflict).isNull()
        assertThat(viewModel.uiState.value.recordingMessage)
            .isEqualTo("resource-${com.streamvault.feature.live.R.string.epg_recording_conflict_notice}")
    }
}
