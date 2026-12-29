package com.streamvault.feature.live.epg

import android.app.Application
import androidx.lifecycle.ViewModel
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ProgramReminderManager
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.usecase.ScheduleRecording
import com.streamvault.feature.live.api.LivePreviewHandoffPort
import com.streamvault.feature.live.api.LivePreviewStreamPreparer
import com.streamvault.feature.live.presentation.epg.GuideChannelMode
import com.streamvault.player.PlayerEngine
import javax.inject.Provider as InjectProvider
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel as TickChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** UI-07 (guide window follows the clock) and UI-09 (a time shift only reloads programmes). */
@OptIn(ExperimentalCoroutinesApi::class)
class EpgGuideWindowTest {

    private class FakeClock(var now: Long) : GuideClock() {
        private val ticks = TickChannel<Unit>(TickChannel.UNLIMITED)
        override val tickContext: CoroutineContext = EmptyCoroutineContext
        override fun nowMs(): Long = now
        override suspend fun awaitTick() = ticks.receive()
        fun tick() {
            ticks.trySend(Unit)
        }
    }

    private val hour = 60 * 60 * 1000L
    private val t0 = 1_800_000_000_000L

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
    private val provider = Provider(id = 1L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://provider.example.com")

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrder()))
        whenever(preferencesRepository.defaultLiveChannelOrder).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER))
        whenever(preferencesRepository.getLiveCategoryOrder(any())).thenAnswer { call ->
            val id = call.getArgument<Long>(0)
            kotlinx.coroutines.flow.combine(
                preferencesRepository.getCategorySortMode(id, ContentType.LIVE),
                preferencesRepository.getPinnedCategoryIds(id, ContentType.LIVE)
            ) { mode, pins ->
                com.streamvault.domain.model.LiveCategoryOrder(sortMode = mode, pinnedCategoryIds = pins)
            }
        }
        whenever(preferencesRepository.getCategorySortMode(any(), any())).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(preferencesRepository.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(playerEngineProvider.get()).thenReturn(playerEngine)
        whenever(parentalControlManager.unlockedCategoriesByProvider).thenReturn(MutableStateFlow(emptyMap()))
        whenever(epgSourceRepository.observePinnedProgrammeFetches()).thenReturn(kotlinx.coroutines.flow.emptyFlow())
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.showAllChannelsCategory).thenReturn(flowOf(true))
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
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

    private fun configureGuide(channels: List<Channel>) {
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        runBlocking { whenever(providerRepository.getProvider(provider.id)).thenReturn(provider) }
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(Category(id = 10L, name = "News"))))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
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

    private fun channels(count: Int) =
        (1L..count.toLong()).map { Channel(id = it, name = "Channel $it", providerId = provider.id, streamId = it) }

    private fun createViewModel(clock: GuideClock): EpgViewModel = EpgViewModel(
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
        application = application,
        clock = clock
    ).also(createdViewModels::add)

    private fun clearViewModel(viewModel: EpgViewModel) {
        val clearMethod = ViewModel::class.java.declaredMethods.firstOrNull {
            it.parameterCount == 0 && it.name.startsWith("clear")
        } ?: error("Unable to find ViewModel clear method")
        clearMethod.isAccessible = true
        clearMethod.invoke(viewModel)
    }

    private fun waitForUiState(condition: () -> Boolean) {
        repeat(200) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (condition()) return
        }
        testDispatcher.scheduler.advanceUntilIdle()
        assertWithMessage(createdViewModels.lastOrNull()?.uiState?.value.toString()).that(condition()).isTrue()
    }

    private fun programQueryIds(): List<List<Long>> = org.mockito.Mockito.mockingDetails(epgRepository).invocations
        .filter { it.method.name == "getResolvedProgramsForChannels" }
        .map { @Suppress("UNCHECKED_CAST") (it.arguments[1] as List<Long>) }

    private fun channelQueryCount(): Int = org.mockito.Mockito.mockingDetails(channelRepository).invocations
        .count { it.method.name == "getChannelsByCategory" || it.method.name == "getChannelsPreferringHealthy" }

    @Test
    fun `a guide following now re-anchors once now passes the window mid-point`() = runTest {
        configureGuide(channels(3))
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        waitForUiState { viewModel.uiState.value.channels.size == 3 }
        assertThat(viewModel.uiState.value.guideAnchorTime).isEqualTo(t0)

        clock.now = t0 + 2 * hour
        clock.tick()
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.guideAnchorTime).isEqualTo(t0)

        clock.now = t0 + EpgViewModel.FOLLOW_NOW_REANCHOR_MS + 1
        clock.tick()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == clock.now }
        assertThat(viewModel.uiState.value.guideWindowStart).isEqualTo(clock.now - EpgViewModel.LOOKBACK_MS)
        assertThat(viewModel.uiState.value.guideWindowEnd).isEqualTo(clock.now + EpgViewModel.LOOKAHEAD_MS)
    }

    @Test
    fun `at selected time follows the clock while the guide follows now`() = runTest {
        configureGuide(channels(2))
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(
            mapOf(
                "1" to listOf(Program(channelId = "1", title = "Long", startTime = t0 - hour, endTime = t0 + 3 * hour)),
                "2" to listOf(Program(channelId = "2", title = "Short", startTime = t0 - hour, endTime = t0 + hour / 2))
            )
        )
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        waitForUiState { viewModel.uiState.value.channels.size == 2 }
        viewModel.selectChannelMode(GuideChannelMode.ANCHORED)
        waitForUiState { viewModel.uiState.value.selectedChannelMode == GuideChannelMode.ANCHORED }
        assertThat(viewModel.uiState.value.channels).hasSize(2)

        clock.now = t0 + hour
        clock.tick()

        waitForUiState { viewModel.uiState.value.channels.map { it.id } == listOf(1L) }
    }

    @Test
    fun `archive ready does not list programmes that have not aired`() = runTest {
        val catchUp = channels(1).map {
            it.copy(catchUpSupported = true, catchUpDays = 7, catchUpSource = "https://example.test/{utc}",
                streamUrl = "https://example.test/live")
        }
        configureGuide(catchUp)
        val tomorrow = t0 + 24 * hour
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(
            mapOf("1" to listOf(Program(channelId = "1", title = "Later", startTime = tomorrow - hour, endTime = tomorrow)))
        )
        val viewModel = createViewModel(FakeClock(t0))
        waitForUiState { viewModel.uiState.value.channels.size == 1 }
        viewModel.jumpToTomorrow()
        viewModel.selectChannelMode(GuideChannelMode.ARCHIVE_READY)

        waitForUiState {
            viewModel.uiState.value.selectedChannelMode == GuideChannelMode.ARCHIVE_READY &&
                viewModel.uiState.value.channels.isEmpty()
        }
    }

    @Test
    fun `a user jump stops following and jump to now resumes it`() = runTest {
        configureGuide(channels(3))
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        waitForUiState { viewModel.uiState.value.channels.size == 3 }

        viewModel.jumpForwardHalfHour()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == t0 + EpgViewModel.HALF_HOUR_SHIFT_MS }
        clock.now = t0 + 5 * hour
        clock.tick()
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.guideAnchorTime).isEqualTo(t0 + EpgViewModel.HALF_HOUR_SHIFT_MS)

        viewModel.jumpToNow()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == clock.now }
        val resumed = clock.now
        clock.now = resumed + EpgViewModel.FOLLOW_NOW_REANCHOR_MS + 1
        clock.tick()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == clock.now }
    }

    @Test
    fun `a stale navigation anchor is replaced by now and a fresh one is kept`() = runTest {
        configureGuide(channels(3))
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        waitForUiState { viewModel.uiState.value.channels.size == 3 }

        viewModel.applyNavigationContext(categoryId = null, anchorTime = t0 - 7 * hour, favoritesOnly = null)
        waitForUiState { viewModel.uiState.value.guideAnchorTime == t0 }

        // Ahead of now: a user jump, so the ticker must leave it alone.
        viewModel.applyNavigationContext(categoryId = null, anchorTime = t0 + hour / 2, favoritesOnly = null)
        waitForUiState { viewModel.uiState.value.guideAnchorTime == t0 + hour / 2 }
        clock.now = t0 + 4 * hour
        clock.tick()
        testDispatcher.scheduler.advanceUntilIdle()
        assertThat(viewModel.uiState.value.guideAnchorTime).isEqualTo(t0 + hour / 2)
    }

    @Test
    fun `an anchor carried back from a following guide keeps following now`() = runTest {
        configureGuide(channels(3))
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        waitForUiState { viewModel.uiState.value.channels.size == 3 }

        // The guide opened an hour ago (following), the user watched a channel and came back.
        viewModel.applyNavigationContext(categoryId = null, anchorTime = t0 - hour, favoritesOnly = null)
        waitForUiState { viewModel.uiState.value.guideAnchorTime == t0 - hour }
        clock.now = t0 + 2 * hour
        clock.tick()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == clock.now }
    }

    @Test
    fun `a stale navigation anchor that arrives after open also falls back to following now`() = runTest {
        configureGuide(channels(3))
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        viewModel.applyNavigationContext(categoryId = null, anchorTime = t0 - 8 * hour, favoritesOnly = null)
        waitForUiState { viewModel.uiState.value.channels.size == 3 }
        assertThat(viewModel.uiState.value.guideAnchorTime).isEqualTo(t0)

        clock.now = t0 + EpgViewModel.FOLLOW_NOW_REANCHOR_MS + 1
        clock.tick()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == clock.now }
    }

    @Test
    fun `a time jump reuses the channel list and reloads programmes only around the visible rows`() = runTest {
        configureGuide(channels(400))
        val clock = FakeClock(t0)
        val viewModel = createViewModel(clock)
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 60 }
        repeat(4) {
            viewModel.requestMoreChannels()
            waitForUiState { !viewModel.uiState.value.isLoadingMoreChannels }
        }
        waitForUiState { viewModel.uiState.value.loadedChannelCount == 300 }
        // The grid is showing channels 121..140 (page 2).
        viewModel.ensureProgrammesForChannels((121L..140L).toList())
        testDispatcher.scheduler.advanceUntilIdle()

        val channelQueriesBefore = channelQueryCount()
        val programQueriesBefore = programQueryIds().size
        viewModel.jumpForwardHalfHour()
        waitForUiState { viewModel.uiState.value.guideAnchorTime == t0 + EpgViewModel.HALF_HOUR_SHIFT_MS && !viewModel.uiState.value.isRefreshing }

        assertThat(channelQueryCount()).isEqualTo(channelQueriesBefore)
        assertThat(viewModel.uiState.value.loadedChannelCount).isEqualTo(300)
        val shifted = programQueryIds().drop(programQueriesBefore)
        assertThat(shifted).hasSize(1)
        // Pages 1-3 (ids 61..240): the visible page and one either side, not all 300 loaded rows.
        assertThat(shifted.single()).containsExactlyElementsIn((61L..240L).toList())

        // Rows outside that range are filled when they scroll into view.
        viewModel.ensureProgrammesForChannels(listOf(1L, 2L))
        testDispatcher.scheduler.advanceUntilIdle()
        val lazy = programQueryIds().drop(programQueriesBefore + 1)
        assertThat(lazy).hasSize(1)
        assertThat(lazy.single()).containsExactlyElementsIn((1L..60L).toList())
        assertThat(channelQueryCount()).isEqualTo(channelQueriesBefore)
    }
}
