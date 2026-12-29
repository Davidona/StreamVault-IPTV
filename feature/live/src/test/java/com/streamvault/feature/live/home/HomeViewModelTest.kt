package com.streamvault.feature.live.home

import android.app.Application
import androidx.lifecycle.ViewModel
import com.streamvault.feature.live.api.LiveMultiViewStatus
import com.streamvault.feature.live.api.LiveMultiViewStatusPort
import com.streamvault.feature.live.api.LivePreviewHandoffPort
import com.streamvault.feature.live.api.LivePreviewOrigin
import com.streamvault.feature.live.api.LivePreviewSession
import com.streamvault.feature.live.api.LivePreviewStreamPreparer
import com.streamvault.feature.live.api.LiveSurfaceRefreshPort
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.sync.SyncManager
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.feature.live.R
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.*
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.usecase.UnlockParentalCategory
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*
import com.google.common.truth.Truth.assertThat
import javax.inject.Provider as InjectProvider
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val providerRepository: ProviderRepository = mock()
    private val combinedM3uRepository: CombinedM3uRepository = mock()
    private val channelRepository: ChannelRepository = mock()
    private val liveChannelOrderRepository: LiveChannelOrderRepository = mock()
    private val categoryRepository: CategoryRepository = mock()
    private val favoriteRepository: FavoriteRepository = mock()
    private val m3uClassificationRepository: M3uClassificationRepository = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val epgRepository: EpgRepository = mock()
    private val playbackHistoryRepository: PlaybackHistoryRepository = mock()
    private val getCustomCategories: GetCustomCategories = mock()
    private val unlockParentalCategory: UnlockParentalCategory = mock()
    private val parentalControlManager: ParentalControlManager = mock()
    private val syncManager: SyncManager = mock()
    private val tvInputChannelSyncManager: LiveSurfaceRefreshPort = mock()
    private val multiViewStatusPort: LiveMultiViewStatusPort = mock()
    private val livePreviewHandoffManager: LivePreviewHandoffPort = mock()
    private val pluginManager: LivePreviewStreamPreparer = mock()
    private val playerEngine: PlayerEngine = mock()
    private val playerEngineProvider: InjectProvider<PlayerEngine> = mock()
    private val application: Application = mock()
    private lateinit var reverseHandoffOrigin: MutableStateFlow<LivePreviewOrigin?>
    private val createdViewModels = mutableListOf<HomeViewModel>()

    private lateinit var viewModel: HomeViewModel

    private val testDispatcher = StandardTestDispatcher()
    private var useVirtualClock = false
    private val EPG_T0 = 1_700_000_000_000L
    private val minute = 60_000L

    private fun settle() {
        if (useVirtualClock) {
            testDispatcher.scheduler.advanceTimeBy(1_000L)
            testDispatcher.scheduler.runCurrent()
        } else {
            testDispatcher.scheduler.advanceUntilIdle()
        }
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        whenever(preferencesRepository.getLiveCategoryOrder(any())).thenAnswer { call ->
            val id = call.getArgument<Long>(0)
            kotlinx.coroutines.flow.combine(preferencesRepository.getCategorySortMode(id, ContentType.LIVE), preferencesRepository.getPinnedCategoryIds(id, ContentType.LIVE)) { mode, pins ->
                com.streamvault.domain.model.LiveCategoryOrder(sortMode = mode, pinnedCategoryIds = pins)
            }
        }
        whenever(application.getString(any())).thenReturn("test-message")
        val resources: android.content.res.Resources = mock()
        whenever(resources.getString(any())).thenReturn("test-message")
        whenever(application.resources).thenReturn(resources)

        // Mock default flows to prevent exceptions during init
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrder()))
        whenever(providerRepository.getProviders()).thenReturn(flowOf(emptyList()))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(null))
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
        whenever(combinedM3uRepository.getActiveLiveSourceOptions()).thenReturn(flowOf(emptyList()))
        whenever(combinedM3uRepository.getProfiles()).thenReturn(flowOf(emptyList()))
        reverseHandoffOrigin = MutableStateFlow(null)
        whenever(livePreviewHandoffManager.reverseHandoffOrigin).thenReturn(reverseHandoffOrigin)
        whenever(multiViewStatusPort.status).thenReturn(flowOf(LiveMultiViewStatus()))
        whenever(preferencesRepository.defaultLiveChannelOrder).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER))
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(favoriteRepository.getFavorites(any<Long>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(null))
        whenever(preferencesRepository.getLastLiveCategoryId(any())).thenReturn(flowOf(null))
        whenever(preferencesRepository.liveTvChannelMode).thenReturn(flowOf("COMPACT"))
        whenever(preferencesRepository.liveTvAutoHideCategories).thenReturn(flowOf(false))
        whenever(preferencesRepository.liveTvCategoryFilters).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.liveTvQuickFilterVisibility).thenReturn(flowOf(null))
        whenever(preferencesRepository.showRecentChannelsCategory).thenReturn(flowOf(true))
        whenever(preferencesRepository.showAllChannelsCategory).thenReturn(flowOf(true))
        whenever(preferencesRepository.showFavoritesCategory).thenReturn(flowOf(true))
        whenever(preferencesRepository.showLiveSourceSwitcher).thenReturn(flowOf(false))
        whenever(preferencesRepository.multiViewCenterTwoSlotLayout).thenReturn(flowOf(false))
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.PROVIDER))
        whenever(preferencesRepository.isIncognitoMode).thenReturn(flowOf(false))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenChannelIds(any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(any(), any())).thenReturn(flowOf(CategorySortMode.DEFAULT))
        whenever(preferencesRepository.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(any(), any())).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(any<Long>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavoritesByGroup(any())).thenReturn(flowOf(emptyList()))
        whenever(parentalControlManager.unlockedCategoriesForProvider(any())).thenReturn(flowOf(emptySet()))
        whenever(syncManager.syncStateForProvider(any())).thenReturn(flowOf(SyncState.Idle))
        runBlocking {
            whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(emptyMap())
            whenever(preferencesRepository.setLastActiveProviderId(any())).thenReturn(Unit)
        }
        whenever(playerEngineProvider.get()).thenReturn(playerEngine)
        runBlocking {
            whenever(pluginManager.prepare(any())).thenAnswer { invocation ->
                Result.Success(invocation.getArgument<StreamInfo>(0))
            }
        }

        viewModel = createViewModel()
    }

    @After
    fun tearDown() {
        createdViewModels.asReversed().forEach(::clearViewModel)
        createdViewModels.clear()
        testDispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        usage: com.streamvault.domain.repository.LiveWatchUsageRepository? = null,
        previewGate: com.streamvault.domain.manager.LivePreviewConnectionGate? = null
    ): HomeViewModel =
        HomeViewModel(
            application = application,
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            channelRepository = channelRepository,
            categoryRepository = categoryRepository,
            liveChannelOrderRepository = liveChannelOrderRepository,
            favoriteRepository = favoriteRepository,
            m3uClassificationRepository = m3uClassificationRepository,
            preferencesRepository = preferencesRepository,
            epgRepository = epgRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            getCustomCategories = getCustomCategories,
            unlockParentalCategory = unlockParentalCategory,
            parentalControlManager = parentalControlManager,
            syncManager = syncManager,
            tvInputChannelSyncManager = tvInputChannelSyncManager,
            multiViewStatusPort = multiViewStatusPort,
            livePreviewHandoffManager = livePreviewHandoffManager,
            pluginManager = pluginManager,
            playerEngineProvider = playerEngineProvider,
            liveWatchUsageRepository = usage,
            previewGate = previewGate
        ).also {
            it.computeDispatcher = testDispatcher
            it.epgRolloverEnabled = useVirtualClock
            if (useVirtualClock) it.clock = { EPG_T0 + testDispatcher.scheduler.currentTime }
            createdViewModels.add(it)
        }

    private fun clearViewModel(viewModel: HomeViewModel) {
        val clearMethod = ViewModel::class.java.declaredMethods.firstOrNull {
            it.parameterCount == 0 && it.name.startsWith("clear")
        } ?: error("Unable to find ViewModel clear method")
        clearMethod.isAccessible = true
        clearMethod.invoke(viewModel)
    }

    @Test
    fun `live source options survive emitting before providers are loaded`() = runTest {
        val options = listOf(
            com.streamvault.domain.model.ActiveLiveSourceOption(
                source = ActiveLiveSource.ProviderSource(5L),
                title = "Xtream",
                providerType = com.streamvault.domain.model.ProviderType.XTREAM_CODES
            ),
            com.streamvault.domain.model.ActiveLiveSourceOption(
                source = ActiveLiveSource.CombinedM3uSource(9L),
                title = "Combined"
            )
        )
        // Options emit while providers never load (empty list): they must not be dropped.
        whenever(combinedM3uRepository.getActiveLiveSourceOptions()).thenReturn(flowOf(options))
        viewModel = createViewModel()
        runCurrent()

        assertThat(viewModel.uiState.value.liveSourceOptions).isEqualTo(options)
    }

    @Test
    fun `split screen needs the PIN for a locked channel until it is unlocked`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(1))
        viewModel = createViewModel()
        runCurrent()
        val locked = Channel(id = 7L, name = "Locked", streamUrl = "", providerId = 1L, isAdult = true)

        assertThat(viewModel.admitToSplitScreen(locked)).isFalse()
        verify(parentalControlManager, never()).unlockChannel(any(), any())

        whenever(parentalControlManager.isChannelUnlocked(1L, 7L)).thenReturn(true)
        assertThat(viewModel.admitToSplitScreen(locked)).isTrue()
    }

    @Test
    fun `when switchProvider is called, it delegates to repository`() = runTest {
        viewModel.switchProvider(1L)
        runCurrent()
        verify(providerRepository).setActiveProvider(1L)
        // setActiveProvider moves the live source itself, so the two cannot end up apart.
        verify(combinedM3uRepository, never()).setActiveLiveSource(any())
    }

    @Test
    fun `switching to a provider without content says so`() = runTest {
        whenever(providerRepository.setActiveProvider(1L)).thenReturn(Result.error("no catalog"))
        viewModel.switchProvider(1L)
        runCurrent()
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("test-message")
        verify(combinedM3uRepository, never()).setActiveLiveSource(any())
    }

    @Test
    fun `source name shows only when there is more than one source`() {
        val option = com.streamvault.domain.model.ActiveLiveSourceOption(ActiveLiveSource.ProviderSource(1L), title = "A")
        val state = com.streamvault.feature.live.presentation.home.HomeUiState(activeLiveSourceTitle = "Mix")
        assertThat(state.copy(liveSourceOptions = listOf(option)).visibleLiveSourceName).isNull()
        assertThat(state.copy(liveSourceOptions = listOf(option, option)).visibleLiveSourceName).isEqualTo("Mix")
    }

    @Test
    fun `channel dialog exposes saved group memberships as virtual category ids`() = runTest {
        val channel = Channel(id = 42L, name = "Grouped channel", providerId = 7L)
        whenever(favoriteRepository.getGroupMemberships(7L, 42L, ContentType.LIVE))
            .thenReturn(listOf(1L, 23L))

        viewModel.onShowDialog(channel)
        runCurrent()

        assertThat(viewModel.uiState.value.dialogGroupMemberships)
            .containsExactly(-1L, -23L)
        assertThat(viewModel.uiState.value.showDialog).isTrue()
    }

    @Test
    fun `removing a channel from a custom group uses its saved group id`() = runTest {
        val channel = Channel(id = 42L, name = "Grouped channel", providerId = 7L)
        val group = Category(id = -23L, name = "My channels", type = ContentType.LIVE, isVirtual = true)
        whenever(favoriteRepository.removeFavorite(7L, 42L, ContentType.LIVE, 23L))
            .thenReturn(Result.Success(Unit))

        viewModel.removeFromGroup(channel, group)
        runCurrent()

        verify(favoriteRepository).removeFavorite(7L, 42L, ContentType.LIVE, 23L)
        verify(favoriteRepository, never()).removeFavorite(7L, 42L, ContentType.LIVE, null)
    }

    @Test
    fun `initial state has empty categories and is loading`() = runTest {
        val state = viewModel.uiState.value
        assertThat(state.isLoading).isTrue()
        assertThat(state.categories).isEmpty()
        assertThat(state.filteredChannels).isEmpty()
    }

    @Test
    fun `preview selection updates preview state without changing browse state`() = runTest {
        whenever(preferencesRepository.liveTvChannelMode).thenReturn(flowOf("PRO"))
        whenever(preferencesRepository.playerAudioDecoderMode).thenReturn(
            flowOf(com.streamvault.domain.model.DecoderMode.AUTO)
        )
        whenever(preferencesRepository.playerVideoDecoderMode).thenReturn(
            flowOf(com.streamvault.domain.model.DecoderMode.AUTO)
        )
        whenever(preferencesRepository.playerSurfaceMode).thenReturn(
            flowOf(com.streamvault.domain.model.PlayerSurfaceMode.AUTO)
        )
        whenever(preferencesRepository.playerForceStereoAudio).thenReturn(flowOf(true))
        whenever(preferencesRepository.playbackQualityPreferences).thenReturn(flowOf(com.streamvault.domain.settings.PlaybackQualityPreferences()))
        whenever(preferencesRepository.getPlaybackQualityPreference(any())).thenReturn(flowOf(null))
        whenever(preferencesRepository.playerPlaybackBufferMode).thenReturn(
            flowOf(com.streamvault.domain.model.PlaybackBufferMode.AUTO)
        )
        whenever(preferencesRepository.playerFastRetryOnTransientFailures).thenReturn(flowOf(false))
        whenever(playerEngine.playbackState).thenReturn(
            MutableStateFlow(com.streamvault.player.PlaybackState.IDLE)
        )
        whenever(playerEngine.isPlaying).thenReturn(MutableStateFlow(false))
        whenever(playerEngine.playerStats).thenReturn(
            MutableStateFlow(com.streamvault.player.PlayerStats())
        )
        whenever(playerEngine.error).thenReturn(flowOf(null))
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(
            Result.Success(StreamInfo(url = "https://example.com/live.m3u8"))
        )
        val previewViewModel = createViewModel()
        advanceUntilIdle()

        val browseStateBeforePreview = previewViewModel.uiState.value
        val channel = Channel(id = 42L, name = "Preview Channel", providerId = 7L)

        previewViewModel.previewChannel(channel)

        assertThat(previewViewModel.previewUiState.value.previewChannelId).isEqualTo(channel.id)
        assertThat(previewViewModel.previewUiState.value.previewPlayerEngine).isSameInstanceAs(playerEngine)
        assertThat(previewViewModel.previewUiState.value.isPreviewLoading).isTrue()
        assertThat(previewViewModel.uiState.value).isEqualTo(browseStateBeforePreview)
    }

    @Test
    fun `isPreviewing reports whether a channel owns the active preview`() = runTest {
        whenever(preferencesRepository.liveTvChannelMode).thenReturn(flowOf("PRO"))
        whenever(preferencesRepository.playerAudioDecoderMode).thenReturn(
            flowOf(com.streamvault.domain.model.DecoderMode.AUTO)
        )
        whenever(preferencesRepository.playerVideoDecoderMode).thenReturn(
            flowOf(com.streamvault.domain.model.DecoderMode.AUTO)
        )
        whenever(preferencesRepository.playerSurfaceMode).thenReturn(
            flowOf(com.streamvault.domain.model.PlayerSurfaceMode.AUTO)
        )
        whenever(preferencesRepository.playerForceStereoAudio).thenReturn(flowOf(true))
        whenever(preferencesRepository.playbackQualityPreferences).thenReturn(flowOf(com.streamvault.domain.settings.PlaybackQualityPreferences()))
        whenever(preferencesRepository.getPlaybackQualityPreference(any())).thenReturn(flowOf(null))
        whenever(preferencesRepository.playerPlaybackBufferMode).thenReturn(
            flowOf(com.streamvault.domain.model.PlaybackBufferMode.AUTO)
        )
        whenever(preferencesRepository.playerFastRetryOnTransientFailures).thenReturn(flowOf(false))
        whenever(playerEngine.playbackState).thenReturn(
            MutableStateFlow(com.streamvault.player.PlaybackState.IDLE)
        )
        whenever(playerEngine.isPlaying).thenReturn(MutableStateFlow(false))
        whenever(playerEngine.playerStats).thenReturn(
            MutableStateFlow(com.streamvault.player.PlayerStats())
        )
        whenever(playerEngine.error).thenReturn(flowOf(null))
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(
            Result.Success(StreamInfo(url = "https://example.com/live.m3u8"))
        )
        val previewViewModel = createViewModel()
        advanceUntilIdle()
        val channel = Channel(id = 42L, name = "Preview Channel", providerId = 7L)

        previewViewModel.previewChannel(channel)

        assertThat(previewViewModel.isPreviewing(channel.id)).isTrue()
        assertThat(previewViewModel.isPreviewing(channel.id + 1L)).isFalse()
    }

    @Test
    fun `a preview over the connection limit stays without video and opens on the next press`() = runTest {
        configurePreviewDependencies()
        val recordingManager: com.streamvault.domain.manager.RecordingManager = mock()
        whenever(recordingManager.getProviderConnectionLimit(7L)).thenReturn(1)
        whenever(recordingManager.getActiveRecordingConnections(7L)).thenReturn(
            listOf(com.streamvault.domain.manager.ActiveRecordingConnection("rec", 7L, 9L, "Nine"))
        )
        val viewModel = createViewModel(
            previewGate = com.streamvault.domain.manager.LivePreviewConnectionGate(
                com.streamvault.domain.util.LivePlaybackSessionRegistry(), recordingManager, mock()
            )
        )
        advanceUntilIdle()
        val channel = Channel(id = 42L, name = "Preview Channel", providerId = 7L)

        viewModel.previewChannel(channel)
        advanceUntilIdle()

        verify(playerEngine, never()).prepare(any())
        assertThat(viewModel.previewUiState.value.previewPlayerEngine).isNull()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isEqualTo("test-message")
        assertThat(viewModel.isPreviewing(channel.id)).isTrue()
    }

    @Test
    fun `preview preparation registers HOME session through the handoff port`() = runTest {
        configurePreviewDependencies()
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(Result.Success(streamInfo))
        whenever(pluginManager.prepare(any())).thenReturn(Result.Success(streamInfo))
        viewModel = createViewModel()
        advanceUntilIdle()

        val channel = Channel(id = 101L, name = "Port Channel", providerId = 7L)
        viewModel.previewChannel(channel)
        advanceUntilIdle()

        verify(playerEngine).setForceStereoAudio(true)
        verify(livePreviewHandoffManager).registerPreviewSession(
            eq(channel),
            eq(streamInfo),
            same(playerEngine),
            eq(LivePreviewOrigin.HOME)
        )
        assertThat(viewModel.previewUiState.value.previewChannelId).isEqualTo(channel.id)
    }

    @Test
    fun `preview preparation error is exposed without registering a session`() = runTest {
        configurePreviewDependencies()
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(
            Result.Success(StreamInfo(url = "https://example.com/live.m3u8"))
        )
        whenever(pluginManager.prepare(any())).thenReturn(Result.Error("renewal failed"))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.previewChannel(Channel(id = 102L, name = "Error Channel", providerId = 7L))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.liveTvChannelMode).isEqualTo(com.streamvault.domain.model.LiveTvChannelMode.PRO)
        verify(channelRepository).getStreamInfo(any(), eq(false))
        verify(pluginManager).prepare(any())
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isEqualTo("renewal failed")
        verify(livePreviewHandoffManager, never()).registerPreviewSession(any<Channel>(), any(), any(), any())
    }

    @Test
    fun `a channel that cannot be resolved does not leave the previous one playing`() = runTest {
        configurePreviewDependencies()
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
        val first = Channel(id = 110L, name = "First", providerId = 7L)
        val broken = Channel(id = 111L, name = "Broken", providerId = 7L)
        whenever(channelRepository.getStreamInfo(eq(first), any())).thenReturn(Result.Success(streamInfo))
        whenever(channelRepository.getStreamInfo(eq(broken), any())).thenReturn(Result.error("no stream"))
        whenever(pluginManager.prepare(any())).thenReturn(Result.Success(streamInfo))
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.previewChannel(first)
        advanceUntilIdle()
        clearInvocations(livePreviewHandoffManager, playerEngine)

        viewModel.previewChannel(broken)
        advanceUntilIdle()

        verify(playerEngine).stop()
        verify(livePreviewHandoffManager).clear(same(playerEngine))
        verify(playerEngine, never()).play()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isEqualTo("no stream")
    }

    @Test
    fun `a preview left while its settings are read does not start playing`() = runTest {
        configurePreviewDependencies()
        val settings = kotlinx.coroutines.CompletableDeferred<Unit>()
        whenever(preferencesRepository.playerFastRetryOnTransientFailures).thenReturn(
            kotlinx.coroutines.flow.flow { settings.await(); emit(false) }
        )
        val first = Channel(id = 113L, name = "First", providerId = 7L)
        val broken = Channel(id = 114L, name = "Broken", providerId = 7L)
        whenever(channelRepository.getStreamInfo(eq(first), any()))
            .thenReturn(Result.Success(StreamInfo(url = "https://example.com/live.m3u8")))
        whenever(channelRepository.getStreamInfo(eq(broken), any())).thenReturn(Result.error("no stream"))
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.previewChannel(first)
        advanceUntilIdle()

        viewModel.previewChannel(broken)
        advanceUntilIdle()
        settings.complete(Unit)
        advanceUntilIdle()

        verify(playerEngine, never()).prepare(any())
        verify(playerEngine, never()).play()
        verify(livePreviewHandoffManager, never()).registerPreviewSession(any<Channel>(), any(), any(), any())
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isEqualTo("no stream")
    }

    @Test
    fun `the error of the previous channel does not stay on the next preview`() = runTest {
        configurePreviewDependencies()
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
        val errors = MutableSharedFlow<PlayerError?>(replay = 1)
        errors.emit(PlayerError.SourceError("Stream not found (HTTP 404)."))
        whenever(playerEngine.error).thenReturn(errors)
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(Result.Success(streamInfo))
        whenever(pluginManager.prepare(any())).thenReturn(Result.Success(streamInfo))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.previewChannel(Channel(id = 112L, name = "Works", providerId = 7L))
        advanceUntilIdle()

        assertThat(viewModel.previewUiState.value.previewErrorMessage).isNull()
        errors.emit(PlayerError.SourceError("its own error"))
        advanceUntilIdle()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isEqualTo("its own error")
    }

    @Test
    fun `preview clears engine error when playback recovers`() = runTest {
        configurePreviewDependencies()
        val playbackState = MutableStateFlow(PlaybackState.IDLE)
        whenever(playerEngine.playbackState).thenReturn(playbackState)
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(
            Result.Success(StreamInfo(url = "https://example.com/live.m3u8"))
        )
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.previewChannel(Channel(id = 103L, name = "Recovery Channel", providerId = 7L))
        advanceUntilIdle()

        playbackState.value = PlaybackState.ERROR
        runCurrent()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isEqualTo("test-message")

        playbackState.value = PlaybackState.READY
        runCurrent()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isNull()
    }

    @Test
    fun `fullscreen handoff delegates and clears local preview only on success`() = runTest {
        configurePreviewDependencies()
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(Result.Success(streamInfo))
        whenever(pluginManager.prepare(any())).thenReturn(Result.Success(streamInfo))
        viewModel = createViewModel()
        advanceUntilIdle()
        val channel = Channel(id = 103L, name = "Handoff Channel", providerId = 7L)
        viewModel.previewChannel(channel)
        advanceUntilIdle()

        whenever(livePreviewHandoffManager.beginFullscreenHandoff(channel.id, playerEngine)).thenReturn(false)
        assertThat(viewModel.beginPreviewHandoff(channel)).isFalse()
        assertThat(viewModel.previewUiState.value.previewChannelId).isEqualTo(channel.id)

        whenever(livePreviewHandoffManager.beginFullscreenHandoff(channel.id, playerEngine)).thenReturn(true)
        assertThat(viewModel.beginPreviewHandoff(channel)).isTrue()
        verify(livePreviewHandoffManager, times(2)).beginFullscreenHandoff(channel.id, playerEngine)
        assertThat(viewModel.previewUiState.value.previewChannelId).isNull()
        assertThat(viewModel.previewUiState.value.previewPlayerEngine).isNull()
    }

    @Test
    fun `multi view status is mapped into HomeUiState`() = runTest {
        whenever(multiViewStatusPort.status).thenReturn(flowOf(LiveMultiViewStatus(channelCount = 3, slotCapacity = 6)))
        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.multiviewChannelCount).isEqualTo(3)
        assertThat(viewModel.uiState.value.multiviewSlotCapacity).isEqualTo(6)
    }

    @Test
    fun `reverse HOME handoff resumes preview while GUIDE notifications are ignored`() = runTest {
        configurePreviewDependencies()
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
        whenever(livePreviewHandoffManager.consumeReverseHandoff(LivePreviewOrigin.HOME)).thenReturn(
            LivePreviewSession(
                engine = playerEngine,
                channelId = 104L,
                providerId = 7L,
                streamInfo = streamInfo
            )
        )
        clearViewModel(viewModel)
        viewModel = createViewModel()
        advanceUntilIdle()

        reverseHandoffOrigin.value = LivePreviewOrigin.GUIDE
        advanceUntilIdle()
        verify(livePreviewHandoffManager, never()).consumeReverseHandoff(LivePreviewOrigin.GUIDE)

        reverseHandoffOrigin.value = LivePreviewOrigin.HOME
        advanceUntilIdle()

        verify(livePreviewHandoffManager).consumeReverseHandoff(LivePreviewOrigin.HOME)
        verify(livePreviewHandoffManager).registerPreviewSession(
            eq(104L),
            eq(7L),
            eq(streamInfo),
            same(playerEngine),
            eq(LivePreviewOrigin.HOME)
        )
        assertThat(viewModel.previewUiState.value.previewChannelId).isEqualTo(104L)
        assertThat(viewModel.previewUiState.value.previewPlayerEngine).isSameInstanceAs(playerEngine)
    }

    @Test
    fun `a handed back preview outside the loaded list keeps playing and reports its state`() = runTest {
        configurePreviewDependencies()
        val playbackState = MutableStateFlow(PlaybackState.READY)
        whenever(playerEngine.playbackState).thenReturn(playbackState)
        whenever(livePreviewHandoffManager.consumeReverseHandoff(LivePreviewOrigin.HOME)).thenReturn(
            LivePreviewSession(
                engine = playerEngine,
                channelId = 999L,
                providerId = 71L,
                streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
            )
        )
        clearViewModel(viewModel)
        createdViewModels.clear()
        prepareProviderReorder(20)
        reverseHandoffOrigin.value = LivePreviewOrigin.HOME
        advanceUntilIdle()

        // A new list arrives that does not hold the previewed channel.
        viewModel.updateChannelSearchQuery("x")
        advanceUntilIdle()
        playbackState.value = PlaybackState.BUFFERING
        advanceUntilIdle()

        assertThat(viewModel.previewUiState.value.previewChannelId).isEqualTo(999L)
        assertThat(viewModel.previewUiState.value.isPreviewLoading).isTrue()
        playbackState.value = PlaybackState.ERROR
        advanceUntilIdle()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isNotNull()
        playbackState.value = PlaybackState.READY
        advanceUntilIdle()
        assertThat(viewModel.previewUiState.value.previewErrorMessage).isNull()
    }

    @Test
    fun `clearing preview delegates release and clears local ownership`() = runTest {
        configurePreviewDependencies()
        val streamInfo = StreamInfo(url = "https://example.com/live.m3u8")
        whenever(channelRepository.getStreamInfo(any(), any())).thenReturn(Result.Success(streamInfo))
        whenever(pluginManager.prepare(any())).thenReturn(Result.Success(streamInfo))
        viewModel = createViewModel()
        advanceUntilIdle()
        val channel = Channel(id = 105L, name = "Clear Channel", providerId = 7L)
        viewModel.previewChannel(channel)
        advanceUntilIdle()

        clearInvocations(livePreviewHandoffManager, playerEngine)
        viewModel.clearPreview()

        verify(livePreviewHandoffManager).clear(same(playerEngine))
        verify(playerEngine).stop()
        verify(playerEngine).release()
        assertThat(viewModel.previewUiState.value.previewChannelId).isNull()
        assertThat(viewModel.previewUiState.value.previewPlayerEngine).isNull()
    }

    private fun configurePreviewDependencies() {
        whenever(preferencesRepository.liveTvChannelMode).thenReturn(flowOf("PRO"))
        whenever(preferencesRepository.playerAudioDecoderMode).thenReturn(
            flowOf(com.streamvault.domain.model.DecoderMode.AUTO)
        )
        whenever(preferencesRepository.playerVideoDecoderMode).thenReturn(
            flowOf(com.streamvault.domain.model.DecoderMode.AUTO)
        )
        whenever(preferencesRepository.playerSurfaceMode).thenReturn(
            flowOf(com.streamvault.domain.model.PlayerSurfaceMode.AUTO)
        )
        whenever(preferencesRepository.playerForceStereoAudio).thenReturn(flowOf(true))
        whenever(preferencesRepository.playbackQualityPreferences).thenReturn(flowOf(com.streamvault.domain.settings.PlaybackQualityPreferences()))
        whenever(preferencesRepository.getPlaybackQualityPreference(any())).thenReturn(flowOf(null))
        whenever(preferencesRepository.playerPlaybackBufferMode).thenReturn(
            flowOf(com.streamvault.domain.model.PlaybackBufferMode.AUTO)
        )
        whenever(preferencesRepository.playerFastRetryOnTransientFailures).thenReturn(flowOf(false))
        whenever(playerEngine.playbackState).thenReturn(MutableStateFlow(PlaybackState.IDLE))
        whenever(playerEngine.isPlaying).thenReturn(MutableStateFlow(false))
        whenever(playerEngine.playerStats).thenReturn(MutableStateFlow(com.streamvault.player.PlayerStats()))
        whenever(playerEngine.error).thenReturn(flowOf(null))
    }

    @Test
    fun `updateCategorySearchQuery updates state`() = runTest {
        viewModel.updateCategorySearchQuery("News")
        assertThat(viewModel.uiState.value.categorySearchQuery).isEqualTo("News")
    }

    @Test
    fun `updateChannelSearchQuery updates state and triggers filtering`() = runTest {
        viewModel.updateChannelSearchQuery("CNN")
        assertThat(viewModel.uiState.value.channelSearchQuery).isEqualTo("CNN")
    }

    @Test
    fun `selectCategory sets selected category and triggers loading`() = runTest {
        val category = Category(id = 1L, name = "Sports", parentId = null)
        
        // Mock the repositories needed for loading channels
        whenever(channelRepository.getChannelsByCategoryPage(any(), any(), any())).thenReturn(flowOf(ChannelPage(emptyList(), 0)))
        val provider = Provider(id = 1L, name = "Provider", type = com.streamvault.domain.model.ProviderType.M3U, serverUrl = "http://test")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.selectCategory(category)
        advanceUntilIdle()
        
        val state = viewModel.uiState.value
        assertThat(state.selectedCategory).isEqualTo(category)
        assertThat(state.isLoading).isFalse()
    }

    private suspend fun prepareProviderReorder(
        count: Int = 500,
        beforeSettle: (HomeViewModel) -> Unit = {}
    ): Pair<Category, List<Channel>> {
        val provider = Provider(id = 71L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://test", createdAt = 123)
        val category = Category(id = 12L, name = "Sports", count = count)
        val channels = (1..count).map { Channel(id = it.toLong(), providerId = provider.id, streamId = it.toLong(), name = "Channel $it") }
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(category.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(category.id), any())).thenAnswer { call ->
            flowOf(channels.take(call.getArgument<Int>(2)).let { ChannelPage(it, it.size) })
        }
        whenever(channelRepository.getChannelsByCategory(provider.id, category.id)).thenReturn(flowOf(channels))
        viewModel = createViewModel()
        beforeSettle(viewModel)
        settle()
        return category to channels
    }

    @Test fun `a new navigation with the same category selects it again`() = runTest {
        val (category, _) = prepareProviderReorder(20)

        viewModel.setPreferredInitialCategory(category.id)
        advanceUntilIdle()
        viewModel.selectCategory(
            viewModel.uiState.value.categories.first { it.id == VirtualCategoryIds.RECENT }
        )
        advanceUntilIdle()
        // The screen passes each navigation's category once, so a second call is a new navigation.
        viewModel.setPreferredInitialCategory(category.id)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(category.id)
    }

    @Test fun `leaving reorder mode keeps the favorite stars`() = runTest {

        whenever(favoriteRepository.getFavorites(71L, ContentType.LIVE)).thenReturn(flowOf(listOf(
            Favorite(id = 1L, providerId = 71L, contentId = 1L, contentType = ContentType.LIVE)
        )))
        val (category, _) = prepareProviderReorder(20)
        fun firstIsFavorite() = viewModel.uiState.value.filteredChannels.first { it.id == 1L }.isFavorite
        assertThat(firstIsFavorite()).isTrue()

        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.exitChannelReorderMode()
        advanceUntilIdle()
        assertThat(firstIsFavorite()).isTrue()

        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.saveChannelReorder()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isChannelReorderMode).isFalse()
        assertThat(firstIsFavorite()).isTrue()
    }

    @Test fun `clearing a category filter that hid the selected category reloads its channels`() = runTest {

        val (category, channels) = prepareProviderReorder(20)
        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(category.id)
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)

        viewModel.updateCategorySearchQuery("news")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEmpty()
        assertThat(viewModel.uiState.value.hasChannels).isFalse()

        viewModel.clearCategorySearchQuery()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(category.id)
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)
        assertThat(viewModel.uiState.value.hasChannels).isTrue()

        viewModel.applySavedCategoryFilter("news")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEmpty()
        viewModel.updateCategorySearchQuery("spo")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)
    }

    @Test fun `searching the shown name of the selected category keeps its channels`() = runTest {
        val shown = Category(id = 12L, name = "Sports", displayName = "Deportes", count = 20)
        val (category, channels) = prepareProviderReorder(20) {
            whenever(channelRepository.getCategories(71L)).thenReturn(flowOf(listOf(shown)))
        }
        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(category.id)

        viewModel.updateCategorySearchQuery("depor")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)
    }

    @Test fun `retry after a failed category load loads the categories again`() = runTest {
        val (category, channels) = prepareProviderReorder(20) {
            whenever(channelRepository.getCategories(71L)).thenReturn(
                kotlinx.coroutines.flow.flow { throw IllegalStateException("boom") },
                flowOf(listOf(Category(id = 12L, name = "Sports", count = 20)))
            )
        }
        assertThat(viewModel.uiState.value.errorMessage).isNotNull()
        assertThat(viewModel.uiState.value.selectedCategory).isNull()

        viewModel.retryChannels()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.errorMessage).isNull()
        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(category.id)
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)
    }

    @Test fun `re-selecting the category after a channel load error retries the load`() = runTest {
        val (category, channels) = prepareProviderReorder(20)
        whenever(channelRepository.getChannelsByCategoryPage(eq(71L), eq(category.id), any()))
            .thenReturn(kotlinx.coroutines.flow.flow { throw IllegalStateException("boom") })
        viewModel.retryChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.errorMessage).isNotNull()

        whenever(channelRepository.getChannelsByCategoryPage(eq(71L), eq(category.id), any())).thenAnswer { call ->
            flowOf(channels.take(call.getArgument<Int>(2)).let { ChannelPage(it, it.size) })
        }
        viewModel.selectCategory(category)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.errorMessage).isNull()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)
    }

    @Test fun `a one-character CJK channel search is run`() = runTest {
        val (category, channels) = prepareProviderReorder(20)
        whenever(channelRepository.searchChannelsByCategoryPaged(eq(71L), eq(category.id), eq("新"), any()))
            .thenReturn(flowOf(ChannelPage(channels.take(1), 1)))

        viewModel.updateChannelSearchQuery("新")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels.take(1))
    }

    @Test fun `a database search keeps the group numbers the player uses`() = runTest {
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.GROUP))
        val (category, channels) = prepareProviderReorder(20)
        whenever(channelRepository.searchChannelsByCategoryPaged(eq(71L), eq(category.id), eq("Channel 17"), any()))
            .thenReturn(flowOf(ChannelPage(listOf(channels[16]), 1)))

        viewModel.updateChannelSearchQuery("Channel 17")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.filteredChannels.map { it.number }).containsExactly(17)
    }

    @Test fun `further searches do not load the whole category again for its numbers`() = runTest {
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.GROUP))
        val (category, channels) = prepareProviderReorder(20)
        whenever(channelRepository.searchChannelsByCategoryPaged(eq(71L), eq(category.id), any(), any()))
            .thenReturn(flowOf(ChannelPage(listOf(channels[16]), 1)))
        clearInvocations(channelRepository)

        viewModel.updateChannelSearchQuery("Channel 1")
        advanceUntilIdle()
        viewModel.updateChannelSearchQuery("Channel 17")
        advanceUntilIdle()
        viewModel.loadMoreChannels()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.filteredChannels.map { it.number }).containsExactly(17)
        verify(channelRepository, times(1)).getChannelsByCategory(71L, category.id)
    }

    @Test fun `a custom order search keeps the group numbers the player uses`() = runTest {
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.GROUP))
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(
            com.streamvault.domain.model.LiveChannelOrder(com.streamvault.domain.model.LiveChannelOrderMode.MANUAL,
                listOf("stream:20"), revision = 1)))
        prepareProviderReorder(20)

        viewModel.updateChannelSearchQuery("Channel 17")
        advanceUntilIdle()

        // Channel 20 was moved to the top, so the seventeenth channel is now the eighteenth.
        assertThat(viewModel.uiState.value.filteredChannels.map { it.number }).containsExactly(18)
    }

    @Test fun `browse advances past 200 and 400 to the last channel and resets on category change`() = runTest {
        val (category, channels) = prepareProviderReorder(525)
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(viewModel.uiState.value.channelResultCount).isEqualTo(525)
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(400)
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
        val small = category.copy(id = 13, name = "News", count = 8)
        whenever(channelRepository.getChannelsByCategoryPage(eq(71L), eq(small.id), any()))
            .thenReturn(flowOf(ChannelPage(channels.take(8), 8)))
        viewModel.selectCategory(small)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.channelResultCount).isEqualTo(8)
        viewModel.selectCategory(category)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(viewModel.uiState.value.channelResultCount).isEqualTo(525)
    }

    @Test fun `search advances beyond first search page and clearing search restores browse total`() = runTest {
        val (_, channels) = prepareProviderReorder(725)
        whenever(channelRepository.searchChannelsByCategoryPaged(eq(71L), eq(12L), eq("Channel"), any()))
            .thenAnswer { call -> flowOf(channels.take(call.getArgument<Int>(3)).let { ChannelPage(it, it.size) }) }
        viewModel.updateChannelSearchQuery("Channel")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(300)
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(600)
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels.last().id).isEqualTo(725)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
        viewModel.updateChannelSearchQuery("")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(viewModel.uiState.value.channelResultCount).isEqualTo(725)
    }

    /** Pages behave like the repository: LIMIT on raw rows, then rows failing [isVisible] are dropped. */
    private suspend fun prepareFilteredProviderPages(total: Int, isVisible: (Channel) -> Boolean): List<Channel> {
        val provider = Provider(id = 71L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://test", createdAt = 123)
        val category = Category(id = 12L, name = "Sports", count = total)
        val channels = (1..total).map { Channel(id = it.toLong(), providerId = provider.id, streamId = it.toLong(), name = "Channel $it") }
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(category.id))
        whenever(channelRepository.getChannelsByCategory(provider.id, category.id)).thenReturn(flowOf(channels))
        whenever(channelRepository.getChannelsByCategoryPage(eq(71L), eq(12L), any())).thenAnswer { call ->
            val raw = channels.take(call.getArgument<Int>(2))
            flowOf(ChannelPage(raw.filter(isVisible), raw.size))
        }
        whenever(channelRepository.searchChannelsByCategoryPaged(eq(71L), eq(12L), eq("Channel"), any())).thenAnswer { call ->
            val raw = channels.take(call.getArgument<Int>(3))
            flowOf(ChannelPage(raw.filter(isVisible), raw.size))
        }
        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        return channels.filter(isVisible)
    }

    @Test fun `search of a sorted category finds spelling variants and leaves plain names as they were`() = runTest {
        val provider = Provider(id = 71L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://test", createdAt = 123)
        val category = Category(id = 12L, name = "Sports", count = 5)
        val names = listOf("الأهلي TV", "أهلي سبورت", "الزمالك", "CNN HD", "CNN ٢")
        val channels = names.mapIndexed { index, name ->
            Channel(id = index + 1L, providerId = provider.id, streamId = index + 1L, name = name, number = index + 1)
        }
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(category.id))
        whenever(preferencesRepository.defaultLiveChannelOrder)
            .thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrderMode.TITLE_ASC))
        whenever(channelRepository.getChannelsByCategory(provider.id, category.id)).thenReturn(flowOf(channels))
        viewModel = createViewModel()
        advanceUntilIdle()

        suspend fun found(query: String): List<String> {
            viewModel.updateChannelSearchQuery(query)
            testDispatcher.scheduler.advanceUntilIdle()
            return viewModel.uiState.value.filteredChannels.map { it.name }
        }
        assertThat(found("الاهلي")).containsExactly("الأهلي TV", "أهلي سبورت")
        assertThat(found("cnn")).containsExactly("CNN HD", "CNN ٢")
        assertThat(found("cnn 2")).containsExactly("CNN ٢")
        assertThat(found("ـــ")).isEmpty()
    }

    @Test fun `favourites search finds spelling variants`() = runTest {
        val provider = Provider(id = 71L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://test", createdAt = 123)
        val channels = listOf("مدرسة", "الجزيرة").mapIndexed { index, name ->
            Channel(id = index + 1L, providerId = provider.id, streamId = index + 1L, name = name)
        }
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(providerRepository.getProvider(provider.id)).thenReturn(provider)
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(
            flowOf(channels.mapIndexed { index, it -> Favorite(providerId = provider.id, contentId = it.id, contentType = ContentType.LIVE, position = index) })
        )
        whenever(liveChannelOrderRepository.hasSavedOrder(any())).thenReturn(true)
        whenever(channelRepository.getChannelsByIds(any(), any())).thenReturn(flowOf(channels))
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.selectCategory(Category(id = VirtualCategoryIds.FAVORITES, name = "Favorites", isVirtual = true))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(2)

        viewModel.updateChannelSearchQuery("مدرسه")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.filteredChannels.map { it.name }).containsExactly("مدرسة")
    }

    @Test fun `a category filter in another spelling keeps the selected category's channels`() = runTest {
        val provider = Provider(id = 71L, name = "Provider", type = ProviderType.M3U, serverUrl = "https://test", createdAt = 123)
        val category = Category(id = 12L, name = "قنوات الأهلي", count = 1)
        val channels = listOf(Channel(id = 1L, providerId = provider.id, streamId = 1L, name = "One"))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(category.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(71L), eq(12L), any())).thenReturn(flowOf(ChannelPage(channels, 1)))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.updateCategorySearchQuery("الاهلي")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels)

        viewModel.updateCategorySearchQuery("الزمالك")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEmpty()
    }

    @Test fun `browse keeps paging when the repository filtered rows out of a full page`() = runTest {
        // Every 50th row is a decorative separator, so each full page shows fewer than 200 rows.
        val visible = prepareFilteredProviderPages(525) { it.id % 50L != 0L }
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(196)
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(visible)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
    }

    @Test fun `search keeps paging when the repository filtered rows out of a full page`() = runTest {
        val visible = prepareFilteredProviderPages(725) { it.id != 3L }
        viewModel.updateChannelSearchQuery("Channel")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(299)
        assertThat(viewModel.uiState.value.hasMoreChannels).isTrue()
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(visible)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
    }

    @Test fun `browse loads the next page by itself when a whole page is filtered out`() = runTest {
        // First 200 rows hidden: nothing visible, so the list cannot trigger a scroll load.
        val visible = prepareFilteredProviderPages(300) { it.id > 200L }
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(visible)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
    }

    @Test fun `browse loads past a later page whose rows are all filtered out`() = runTest {
        // Rows 201-400 hidden: the second page adds no visible rows, so the list item count does not change.
        val visible = prepareFilteredProviderPages(500) { it.id !in 201L..400L }
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(visible)
        assertThat(viewModel.uiState.value.filteredChannels.last().id).isEqualTo(500L)
        assertThat(viewModel.uiState.value.hasMoreChannels).isFalse()
    }

    @Test fun `combined live categories apply profile ordering and pinned sections`() = runTest {
        val profile = com.streamvault.domain.model.CombinedM3uProfile(
            id = 31L, identityKey = "combined-home-profile", name = "Family",
            members = listOf(com.streamvault.domain.model.CombinedM3uProfileMember(
                profileId = 31L, providerId = 7L, priority = 0
            ))
        )
        val news = Category(id = com.streamvault.domain.model.CombinedCategoryIdentity.idForName("News"), name = "News")
        val sports = Category(id = com.streamvault.domain.model.CombinedCategoryIdentity.idForName("Sports"), name = "Sports")
        val saved = com.streamvault.domain.model.LiveCategoryOrder(
            sortMode = CategorySortMode.MANUAL,
            normalIds = listOf(news.id, sports.id),
            pinnedIds = listOf(sports.id),
            pinnedCategoryIds = setOf(sports.id)
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(profile.id))
        )
        whenever(combinedM3uRepository.getProfile(profile.id)).thenReturn(profile)
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(listOf(
            com.streamvault.domain.model.CombinedCategory(news, emptyList()),
            com.streamvault.domain.model.CombinedCategory(sports, emptyList())
        )))
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey)).thenReturn(flowOf(saved))
        whenever(favoriteRepository.getFavorites(listOf(7L), ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        val profiles = MutableStateFlow(listOf(profile))
        whenever(combinedM3uRepository.getProfiles()).thenReturn(profiles)
        viewModel = createViewModel()

        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isCombinedLiveSource).isTrue()
        assertThat(viewModel.uiState.value.pinnedCategoryIds).containsExactly(sports.id)
        assertThat(viewModel.uiState.value.categories.map { it.id }.filter { it == news.id || it == sports.id })
            .containsExactly(sports.id, news.id).inOrder()

        // Renaming the source or adding a provider to it in Settings reaches Live TV without a restart.
        assertThat(viewModel.uiState.value.activeLiveSourceTitle).isEqualTo("Family")
        profiles.value = listOf(profile.copy(
            name = "Everyone",
            members = profile.members + profile.members.single().copy(providerId = 8L, priority = 1)
        ))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.activeLiveSourceTitle).isEqualTo("Everyone")
        assertThat(viewModel.uiState.value.currentCombinedProfileMembers.map { it.providerId }).containsExactly(7L, 8L).inOrder()
        verify(combinedM3uRepository, org.mockito.kotlin.times(2)).getCombinedCategories(profile.id)
    }

    @Test fun `search filters combined all channels and recent`() = runTest {
        val news = Channel(id = 1L, name = "News", providerId = 7L, streamId = 101L)
        val sports = Channel(id = 2L, name = "Sports", providerId = 8L, streamId = 102L)
        prepareCombinedSource(listOf(news, sports))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(7L), any())).thenReturn(flowOf(
            listOf(news, sports).map {
                PlaybackHistory(
                    contentId = it.id, contentType = ContentType.LIVE, providerId = 7L,
                    title = it.name, streamUrl = "http://stream/${it.id}"
                )
            }
        ))
        whenever(channelRepository.getChannelsByIds(any(), any())).thenReturn(flowOf(listOf(news, sports)))
        viewModel = createViewModel()
        advanceUntilIdle()

        listOf(ChannelRepository.ALL_CHANNELS_ID, VirtualCategoryIds.RECENT).forEach { categoryId ->

            viewModel.updateChannelSearchQuery("")
            viewModel.selectCategory(viewModel.uiState.value.categories.first { it.id == categoryId })
            advanceUntilIdle()
            viewModel.updateChannelSearchQuery("spor")
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.filteredChannels.map { it.name }).containsExactly("Sports")
        }
    }

    @Test fun `channel menu actions in combined mode use the channel provider`() = runTest {
        val news = Channel(id = 1L, name = "News", providerId = 7L, streamId = 101L)
        val sports = Channel(id = 2L, name = "Sports", providerId = 8L, streamId = 102L)
        prepareCombinedSource(listOf(news, sports))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.hideChannel(sports)
        viewModel.removeChannelFromRecent(sports)
        viewModel.clearRecentChannels()
        advanceUntilIdle()

        verify(preferencesRepository).setChannelHidden(8L, sports.id, true)
        verify(playbackHistoryRepository).removeFromHistory(sports.id, ContentType.LIVE, 8L)
        verify(playbackHistoryRepository).clearLiveHistoryForProvider(7L)
        verify(playbackHistoryRepository).clearLiveHistoryForProvider(8L)
    }

    @Test fun `category actions in combined mode reach every member category`() = runTest {
        val merged = com.streamvault.domain.model.CombinedCategory(
            category = Category(id = -900L, name = "Sports", type = ContentType.LIVE),
            bindings = listOf(7L to 11L, 8L to 22L).map { (providerId, categoryId) ->
                com.streamvault.domain.model.CombinedCategoryBinding(providerId, "P$providerId", categoryId)
            }
        )
        val profile = prepareCombinedSource(emptyList())
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(listOf(merged)))
        whenever(combinedM3uRepository.getCombinedChannels(profile.id, merged)).thenReturn(flowOf(emptyList()))
        whenever(categoryRepository.setCategoryProtection(any(), any(), any(), any())).thenReturn(Result.success(Unit))
        whenever(application.getString(any(), any())).thenReturn("test-message")
        viewModel = createViewModel()
        advanceUntilIdle()
        val category = viewModel.uiState.value.categories.first { it.id == -900L }

        assertThat(viewModel.canToggleCategoryLock(category)).isTrue()
        assertThat(viewModel.canToggleCategoryLock(
            viewModel.uiState.value.categories.first { it.id == ChannelRepository.ALL_CHANNELS_ID }
        )).isFalse()
        viewModel.toggleCategoryLock(category)
        viewModel.hideCategory(category)
        viewModel.setDefaultCategory(category)
        advanceUntilIdle()

        verify(categoryRepository).setCategoryProtection(7L, 11L, ContentType.LIVE, true)
        verify(categoryRepository).setCategoryProtection(8L, 22L, ContentType.LIVE, true)
        verify(preferencesRepository).setCategoryHidden(7L, ContentType.LIVE, 11L, true)
        verify(preferencesRepository).setCategoryHidden(8L, ContentType.LIVE, 22L, true)
        verify(preferencesRepository).setDefaultCategory(-900L)
    }

    @Test fun `a PIN unlocks every member of a combined category`() = runTest {
        val merged = com.streamvault.domain.model.CombinedCategory(
            category = Category(id = -900L, name = "Sports", type = ContentType.LIVE, isUserProtected = true),
            bindings = listOf(7L to 11L, 8L to 22L).map { (providerId, categoryId) ->
                com.streamvault.domain.model.CombinedCategoryBinding(providerId, "P$providerId", categoryId)
            }
        )
        val profile = prepareCombinedSource(emptyList())
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(listOf(merged)))
        whenever(combinedM3uRepository.getCombinedChannels(profile.id, merged)).thenReturn(flowOf(emptyList()))
        whenever(unlockParentalCategory(any())).thenReturn(Result.success(Unit))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.unlockCategoryWithPin(viewModel.uiState.value.categories.first { it.id == -900L }, "1234")
        advanceUntilIdle()

        verify(unlockParentalCategory).invoke(
            com.streamvault.domain.usecase.UnlockParentalCategoryCommand(providerId = 7L, categoryId = 11L, pin = "1234")
        )
        verify(parentalControlManager).unlockCategories(7L, setOf(11L, 900L))
        verify(parentalControlManager).unlockCategories(8L, setOf(22L, 900L))
    }

    @Test fun `a combined category asked for before the categories load is opened`() = runTest {
        val sports = com.streamvault.domain.model.CombinedCategory(
            category = Category(id = -900L, name = "Sports", type = ContentType.LIVE),
            bindings = listOf(com.streamvault.domain.model.CombinedCategoryBinding(7L, "P7", 11L))
        )
        val profile = prepareCombinedSource(emptyList())
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(listOf(sports)))
        whenever(combinedM3uRepository.getCombinedChannels(profile.id, sports)).thenReturn(flowOf(emptyList()))
        viewModel = createViewModel()

        viewModel.setPreferredInitialCategory(-900L)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(-900L)
    }

    @Test fun `only a provider category can be locked`() = runTest {
        prepareProviderReorder(20)
        val allChannels = Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "All Channels", type = ContentType.LIVE)
        val favorites = Category(id = VirtualCategoryIds.FAVORITES, name = "Favorites", type = ContentType.LIVE, isVirtual = true)
        val group = Category(id = -5L, name = "Mine", type = ContentType.LIVE, isVirtual = true)

        listOf(allChannels, favorites, group).forEach { category ->
            assertThat(viewModel.canToggleCategoryLock(category)).isFalse()
            viewModel.toggleCategoryLock(category)
        }
        advanceUntilIdle()

        verify(categoryRepository, never()).setCategoryProtection(any(), any(), any(), any())
        assertThat(viewModel.canToggleCategoryLock(Category(id = 4L, name = "News", type = ContentType.LIVE))).isTrue()
    }

    @Test fun `locking a category ends the unlocks given earlier`() = runTest {
        prepareProviderReorder(20)
        whenever(categoryRepository.setCategoryProtection(any(), any(), any(), any())).thenReturn(Result.success(Unit))
        whenever(application.getString(any(), any())).thenReturn("test-message")
        clearInvocations(parentalControlManager)

        viewModel.toggleCategoryLock(Category(id = 4L, name = "News", type = ContentType.LIVE))
        advanceUntilIdle()

        verify(parentalControlManager).clearUnlockedCategories(71L)
    }

    @Test fun `an open combined category picks up a newly added member`() = runTest {
        fun sports(vararg members: Pair<Long, Long>) = com.streamvault.domain.model.CombinedCategory(
            category = Category(id = -900L, name = "Sports", type = ContentType.LIVE, count = members.size),
            bindings = members.map { (providerId, categoryId) ->
                com.streamvault.domain.model.CombinedCategoryBinding(providerId, "P$providerId", categoryId)
            }
        )
        val one = sports(7L to 11L)
        val two = sports(7L to 11L, 8L to 22L)
        val first = Channel(id = 1L, name = "One", providerId = 7L)
        val second = Channel(id = 2L, name = "Two", providerId = 8L)
        val categories = MutableStateFlow(listOf(one))
        val profile = prepareCombinedSource(emptyList())
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(categories)
        whenever(combinedM3uRepository.getCombinedChannels(profile.id, one)).thenReturn(flowOf(listOf(first)))
        whenever(combinedM3uRepository.getCombinedChannels(profile.id, two)).thenReturn(flowOf(listOf(first, second)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(-900L))
        viewModel = createViewModel()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels.map { it.id }).containsExactly(1L)

        categories.value = listOf(two)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.filteredChannels.map { it.id }).containsExactly(1L, 2L).inOrder()
        assertThat(viewModel.uiState.value.selectedCategory?.count).isEqualTo(2)
    }

    @Test fun `a failed group delete is not reported as deleted`() = runTest {
        whenever(application.getString(eq(R.string.home_group_delete_failed), any())).thenReturn("delete failed")
        whenever(application.getString(eq(R.string.home_group_rename_failed), any())).thenReturn("rename failed")
        whenever(favoriteRepository.deleteGroup(5L)).thenReturn(Result.error("disk full"))
        whenever(favoriteRepository.renameGroup(5L, "Other")).thenReturn(Result.error("disk full"))
        val group = Category(id = -5L, name = "Mine", type = ContentType.LIVE, isVirtual = true)
        advanceUntilIdle()

        viewModel.requestRenameGroup(group)
        viewModel.confirmRenameGroup("Other")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.renameGroupError).isEqualTo("rename failed")
        assertThat(viewModel.uiState.value.showRenameGroupDialog).isTrue()

        viewModel.requestDeleteGroup(group)
        viewModel.confirmDeleteGroup()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("delete failed")
    }

    @Test fun `combined source opens on the default category`() = runTest {
        prepareCombinedSource(emptyList())
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(ChannelRepository.ALL_CHANNELS_ID))
        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
    }

    @Test fun `a favorite saved on another quality variant is marked and removed`() = runTest {
        val shown = Channel(
            id = 77L, name = "News", providerId = 7L,
            variants = listOf(77L, 78L).map { rawId ->
                LiveChannelVariant(
                    rawChannelId = rawId, logicalGroupId = "news", providerId = 7L, originalName = "News $rawId",
                    canonicalName = "News", streamUrl = "http://stream/$rawId"
                )
            },
            selectedVariantId = 77L
        )
        prepareCombinedSource(listOf(shown))
        whenever(favoriteRepository.getFavorites(any<List<Long>>(), eq(ContentType.LIVE))).thenReturn(flowOf(listOf(
            Favorite(id = 1L, providerId = 7L, contentId = 78L, contentType = ContentType.LIVE)
        )))
        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.selectCategory(
            viewModel.uiState.value.categories.first { it.id == ChannelRepository.ALL_CHANNELS_ID }
        )
        advanceUntilIdle()

        val listed = viewModel.uiState.value.filteredChannels.single()
        assertThat(listed.isFavorite).isTrue()

        viewModel.removeFavorite(listed)
        viewModel.removeChannelFromRecent(listed)
        advanceUntilIdle()
        verify(favoriteRepository).removeFavorite(7L, 78L, ContentType.LIVE, null)
        verify(playbackHistoryRepository).removeFromHistory(78L, ContentType.LIVE, 7L)
    }

    private suspend fun prepareCombinedSource(


        channels: List<Channel>
    ): com.streamvault.domain.model.CombinedM3uProfile {
        val profile = com.streamvault.domain.model.CombinedM3uProfile(
            id = 31L, identityKey = "combined-home-profile", name = "Family",
            members = listOf(7L, 8L).map {
                com.streamvault.domain.model.CombinedM3uProfileMember(profileId = 31L, providerId = it, priority = 0)
            }
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(profile.id))
        )
        whenever(combinedM3uRepository.getProfile(profile.id)).thenReturn(profile)
        whenever(combinedM3uRepository.getProfiles()).thenReturn(flowOf(listOf(profile)))
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(emptyList()))
        whenever(combinedM3uRepository.getCombinedAllChannels(profile.id)).thenReturn(flowOf(channels))
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey))
            .thenReturn(flowOf(com.streamvault.domain.model.LiveCategoryOrder()))
        return profile
    }

    @Test fun `combined list shows each provider its own programme for a shared stream id`() = runTest {

        val profile = com.streamvault.domain.model.CombinedM3uProfile(
            id = 31L, identityKey = "combined-home-profile", name = "Family",
            members = listOf(7L, 8L).map {
                com.streamvault.domain.model.CombinedM3uProfileMember(profileId = 31L, providerId = it, priority = 0)
            }
        )
        val news = Channel(id = 1L, name = "News", providerId = 7L, streamId = 101L)
        val sports = Channel(id = 2L, name = "Sports", providerId = 8L, streamId = 101L)
        val now = System.currentTimeMillis()
        fun onAir(title: String) = mapOf(
            "101" to listOf(program("101", now - 60 * minute, now + 60 * minute, title))
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(profile.id))
        )
        whenever(combinedM3uRepository.getProfile(profile.id)).thenReturn(profile)
        whenever(combinedM3uRepository.getProfiles()).thenReturn(flowOf(listOf(profile)))
        whenever(combinedM3uRepository.getCombinedCategories(profile.id)).thenReturn(flowOf(emptyList()))
        whenever(combinedM3uRepository.getCombinedAllChannels(profile.id)).thenReturn(flowOf(listOf(news, sports)))
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey))
            .thenReturn(flowOf(com.streamvault.domain.model.LiveCategoryOrder()))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(7L), any(), any(), any())).thenReturn(onAir("Bulletin"))
        whenever(epgRepository.getResolvedProgramsForChannels(eq(8L), any(), any(), any())).thenReturn(onAir("Match"))
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.selectCategory(
            viewModel.uiState.value.categories.first { it.id == ChannelRepository.ALL_CHANNELS_ID }
        )
        advanceUntilIdle()

        assertThat(programOf(news.id)).isEqualTo("Bulletin")
        assertThat(programOf(sports.id)).isEqualTo("Match")
    }

    @Test fun `provider reorder loads the entire category not the first browse page`() = runTest {
        val (category, channels) = prepareProviderReorder()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(500)
        viewModel.moveChannelUp(channels.last())
        assertThat(viewModel.uiState.value.filteredChannels[498].id).isEqualTo(500L)
        viewModel.exitChannelReorderMode()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isChannelReorderMode).isFalse()
        verify(liveChannelOrderRepository, never()).save(any(), any(), any())
    }

    @Test fun `unchanged provider reorder does not create a manual override`() = runTest {
        val (category, _) = prepareProviderReorder()
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.saveChannelReorder()
        advanceUntilIdle()
        verify(liveChannelOrderRepository, never()).save(any(), any(), any())
        assertThat(viewModel.uiState.value.isChannelReorderMode).isFalse()
    }

    @Test fun `failed provider save keeps editable draft and original persistence`() = runTest {
        val (category, channels) = prepareProviderReorder()
        whenever(liveChannelOrderRepository.save(any(), any(), any())).thenThrow(IllegalStateException("disk unavailable"))
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.moveChannelDown(channels.first())
        viewModel.saveChannelReorder()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isChannelReorderMode).isTrue()
        assertThat(viewModel.uiState.value.isSavingChannelOrder).isFalse()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2L)
    }

    @Test fun `stale provider save reports conflict and does not close draft`() = runTest {
        val (category, channels) = prepareProviderReorder()
        whenever(liveChannelOrderRepository.save(any(), any(), any())).thenReturn(
            LiveChannelOrderSaveResult.Conflict(com.streamvault.domain.model.LiveChannelOrder(revision = 2)))
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.moveChannelDown(channels.first())
        viewModel.saveChannelReorder()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isChannelReorderMode).isTrue()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2L)
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("test-message")
    }

    @Test fun `direct position moves support large lists undo redo and canceled pickup`() = runTest {
        val (category, channels) = prepareProviderReorder(2000)
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.moveChannelToPosition(channels.last(), 1)
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2000L)
        viewModel.undoChannelReorder()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(1L)
        viewModel.redoChannelReorder()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2000L)
        viewModel.beginChannelReorderMove()
        viewModel.moveChannelDown(channels.last())
        viewModel.cancelChannelReorderMove()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2000L)
        assertThat(viewModel.uiState.value.canUndoChannelReorder).isTrue()
    }

    @Test fun `locked adult category cannot enter reorder through direct entry`() = runTest {
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(1))
        val (category, _) = prepareProviderReorder()
        viewModel.enterChannelReorderMode(category.copy(isAdult = true))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isChannelReorderMode).isFalse()
        verify(channelRepository, never()).getChannelsByCategory(any(), any())
    }

    @Test fun `successful provider save persists remote keys and reloads manual order`() = runTest {
        val orders = MutableStateFlow(com.streamvault.domain.model.LiveChannelOrder())
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(orders)
        whenever(liveChannelOrderRepository.save(any(), any(), any())).thenAnswer { invocation ->
            val requested = invocation.getArgument<com.streamvault.domain.model.LiveChannelOrder>(2)
            orders.value = requested.copy(revision = 1)
            LiveChannelOrderSaveResult.Saved(orders.value)
        }
        val (category, channels) = prepareProviderReorder()
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.moveChannelToPosition(channels.last(), 1)
        viewModel.saveChannelReorder()
        advanceUntilIdle()
        assertThat(orders.value.manualKeys.first()).isEqualTo("stream:500")
        assertThat(viewModel.uiState.value.isChannelReorderMode).isFalse()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(500L)
        verify(favoriteRepository, never()).reorderFavorites(any())
    }

    @Test fun `favorite reorder detects a concurrent phone save and retains the draft`() = runTest {
        val (_, rows) = prepareProviderReorder(2)
        val favorites = rows.mapIndexed { index, row -> Favorite(id = index + 1L, providerId = 71, contentId = row.id,
            contentType = ContentType.LIVE, position = index * 1024, addedAt = index + 1L) }
        val saved = com.streamvault.domain.model.LiveChannelOrder(revision = 4L)
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(saved))
        whenever(liveChannelOrderRepository.hasSavedOrder(any())).thenReturn(true)
        whenever(liveChannelOrderRepository.save(any(), any(), any())).thenReturn(
            LiveChannelOrderSaveResult.Conflict(saved.copy(revision = 5L))
        )
        whenever(favoriteRepository.getFavorites(71, ContentType.LIVE)).thenReturn(flowOf(favorites))
        whenever(channelRepository.getChannelsByIds(listOf(1, 2))).thenReturn(flowOf(rows))
        val category = Category(id = VirtualCategoryIds.FAVORITES, name = "Favorites", isVirtual = true)
        viewModel.selectCategory(category)
        advanceUntilIdle()
        viewModel.enterChannelReorderMode(category)
        advanceUntilIdle()
        viewModel.moveChannelToPosition(rows.last(), 1)
        viewModel.saveChannelReorder()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isChannelReorderMode).isTrue()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2L)
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("test-message")
        verify(liveChannelOrderRepository).save(any(), eq(4L), argThat {
            mode == com.streamvault.domain.model.LiveChannelOrderMode.MANUAL &&
                manualKeys.take(2) == listOf("stream:2", "stream:1")
        })
        verify(favoriteRepository, never()).reorderFavoritesIfUnchanged(any(), any(), anyOrNull(), any(), any())
    }

    @Test fun `use default keeps saved manual arrangement while restoring browse fallback`() = runTest {
        val (category, _) = prepareProviderReorder()
        val saved = com.streamvault.domain.model.LiveChannelOrder(com.streamvault.domain.model.LiveChannelOrderMode.MANUAL, listOf("stream:500"), revision = 3)
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(saved))
        whenever(liveChannelOrderRepository.save(any(), any(), any())).thenAnswer { invocation ->
            LiveChannelOrderSaveResult.Saved(invocation.getArgument(2))
        }
        viewModel.useDefaultChannelOrder(category)
        advanceUntilIdle()
        val capture = argumentCaptor<com.streamvault.domain.model.LiveChannelOrder>()
        verify(liveChannelOrderRepository).save(any(), eq(3), capture.capture())
        assertThat(capture.firstValue.mode).isEqualTo(com.streamvault.domain.model.LiveChannelOrderMode.USE_DEFAULT)
        assertThat(capture.firstValue.manualKeys).isEqualTo(saved.manualKeys)
    }

    @Test fun `inherited title sort is global before paging and explicit provider ignores default changes`() = runTest {
        val defaultMode = MutableStateFlow(com.streamvault.domain.model.LiveChannelOrderMode.TITLE_DESC)
        val order = MutableStateFlow(com.streamvault.domain.model.LiveChannelOrder())
        whenever(preferencesRepository.defaultLiveChannelOrder).thenReturn(defaultMode)
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(order)
        val (_, channels) = prepareProviderReorder(2000)
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(2000L)
        defaultMode.value = com.streamvault.domain.model.LiveChannelOrderMode.TITLE_ASC
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels.take(2).map { it.id }).containsExactly(1L, 2L).inOrder()
        order.value = com.streamvault.domain.model.LiveChannelOrder(com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels.take(200))
        defaultMode.value = com.streamvault.domain.model.LiveChannelOrderMode.TITLE_DESC
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isEqualTo(channels.take(200))
    }

    @Test fun `usage sorting is global before paging and watch ticks do not move browsing rows`() = runTest {
        val usage: com.streamvault.domain.repository.LiveWatchUsageRepository = mock()
        val stats = MutableStateFlow(mapOf("stream:500" to com.streamvault.domain.model.LiveWatchUsage(100, 1000)))
        val resets = MutableStateFlow(0L)
        whenever(usage.observe(71)).thenReturn(stats)
        whenever(usage.resetVersion).thenReturn(resets)
        whenever(preferencesRepository.defaultLiveChannelOrder).thenReturn(flowOf(com.streamvault.domain.model.LiveChannelOrderMode.MOST_WATCHED))
        prepareProviderReorder()
        viewModel = createViewModel(usage)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(500L)
        stats.value = mapOf("stream:1" to com.streamvault.domain.model.LiveWatchUsage(200, 2000))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(500L)
        resets.value++
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(1L)
    }

    @Test fun `saved manual order is applied before browsing page limit`() = runTest {
        val (_, channels) = prepareProviderReorder()
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(
            com.streamvault.domain.model.LiveChannelOrder(com.streamvault.domain.model.LiveChannelOrderMode.MANUAL,
                listOf("stream:500") + channels.dropLast(1).map { "stream:${it.streamId}" }, revision = 1)))
        viewModel = createViewModel()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(viewModel.uiState.value.filteredChannels.first().id).isEqualTo(500L)
    }

    @Test
    fun `recent live history becomes a virtual recent category`() = runTest {
        val provider = Provider(
            id = 9L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(
            flowOf(
                listOf(
                    Category(
                        id = VirtualCategoryIds.FAVORITES,
                        name = "Favorites",
                        isVirtual = true
                    )
                )
            )
        )
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(
            flowOf(
                listOf(
                    PlaybackHistory(
                        contentId = 21L,
                        contentType = ContentType.LIVE,
                        providerId = provider.id,
                        title = "News",
                        streamUrl = "http://stream"
                    )
                )
            )
        )
        whenever(channelRepository.getChannelsByIds(listOf(21L))).thenReturn(
            flowOf(
                listOf(
                    Channel(
                        id = 21L,
                        name = "News",
                        streamUrl = "http://stream",
                        providerId = provider.id
                    )
                )
            )
        )
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()

        advanceUntilIdle()

        assertThat(viewModel.uiState.value.categories.map { it.id }).contains(VirtualCategoryIds.RECENT)
        assertThat(viewModel.uiState.value.recentChannels.map { it.id }).containsExactly(21L)
    }

    @Test
    fun `default live category requests initial channel focus on entry`() = runTest {
        val provider = Provider(
            id = 5L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        val sportsCategory = Category(id = 12L, name = "Sports", type = ContentType.LIVE)

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(sportsCategory)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(sportsCategory.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(sportsCategory.id), any())).thenReturn(flowOf(ChannelPage(emptyList(), 0)))

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.selectedCategory?.id).isEqualTo(sportsCategory.id)
        assertThat(state.shouldAutoFocusFirstChannelOnEntry).isTrue()

        viewModel.consumeInitialChannelFocusRequest()

        assertThat(viewModel.uiState.value.shouldAutoFocusFirstChannelOnEntry).isFalse()
    }

    @Test
    fun `sync state does not end channel loading before the default category delivers its channels`() = runTest {
        val provider = Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test")
        val sportsCategory = Category(id = 12L, name = "Sports", type = ContentType.LIVE)
        val channel = Channel(id = 1L, name = "Sports One", providerId = provider.id, streamUrl = "http://stream")
        val pages = MutableStateFlow<ChannelPage?>(null)
        val syncState = MutableStateFlow<SyncState>(SyncState.Idle)

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(sportsCategory)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(sportsCategory.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(sportsCategory.id), any()))
            .thenReturn(pages.filterNotNull())
        whenever(syncManager.syncStateForProvider(provider.id)).thenReturn(syncState)

        viewModel = createViewModel()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(sportsCategory.id)

        // A sync state arrives while the channel list is still on its way.
        syncState.value = SyncState.Syncing()
        advanceUntilIdle()
        syncState.value = SyncState.Idle
        advanceUntilIdle()

        // Still loading: "loaded and empty" here made the screen drop the first channel request.
        assertThat(viewModel.uiState.value.isLoading).isTrue()
        assertThat(viewModel.uiState.value.hasChannels).isFalse()
        assertThat(viewModel.uiState.value.shouldAutoFocusFirstChannelOnEntry).isTrue()

        pages.value = ChannelPage(listOf(channel), 1)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.hasChannels).isTrue()
        assertThat(viewModel.uiState.value.filteredChannels.map { it.id }).containsExactly(channel.id)
    }

    @Test
    fun `sync state ends channel loading once the category delivered an empty list`() = runTest {
        val provider = Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test")
        val sportsCategory = Category(id = 12L, name = "Sports", type = ContentType.LIVE)
        val syncState = MutableStateFlow<SyncState>(SyncState.Syncing())

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(sportsCategory)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(sportsCategory.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(sportsCategory.id), any()))
            .thenReturn(flowOf(ChannelPage(emptyList(), 0)))
        whenever(syncManager.syncStateForProvider(provider.id)).thenReturn(syncState)

        viewModel = createViewModel()
        advanceUntilIdle()
        // Empty while syncing: keep the loading state, channels may still be imported.
        assertThat(viewModel.uiState.value.isLoading).isTrue()

        syncState.value = SyncState.Idle
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.hasChannels).isFalse()
    }

    @Test
    fun `loading state for a sync change keeps a pending channel load loading`() {
        fun resolve(isLoading: Boolean, hasChannels: Boolean, isSyncing: Boolean, pending: Boolean, selected: Boolean = true) =
            resolveLoadingForSyncState(
                isLoading = isLoading,
                hasChannels = hasChannels,
                hasSelectedCategory = selected,
                isSyncing = isSyncing,
                channelLoadPending = pending
            )

        assertThat(resolve(isLoading = true, hasChannels = false, isSyncing = false, pending = true)).isTrue()
        assertThat(resolve(isLoading = false, hasChannels = false, isSyncing = false, pending = true)).isFalse()
        // Unchanged rules.
        assertThat(resolve(isLoading = true, hasChannels = true, isSyncing = true, pending = false)).isFalse()
        assertThat(resolve(isLoading = false, hasChannels = false, isSyncing = true, pending = false)).isTrue()
        assertThat(resolve(isLoading = true, hasChannels = false, isSyncing = false, pending = false)).isFalse()
        assertThat(resolve(isLoading = true, hasChannels = false, isSyncing = true, pending = false, selected = false)).isTrue()
        assertThat(resolve(isLoading = false, hasChannels = false, isSyncing = true, pending = false, selected = false)).isFalse()
    }

    @Test
    fun `category from navigation that arrives after the default category drops the first channel request`() = runTest {
        val provider = Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test")
        val sportsCategory = Category(id = 12L, name = "Sports", type = ContentType.LIVE)
        val newsCategory = Category(id = 13L, name = "News", type = ContentType.LIVE)

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(sportsCategory, newsCategory)))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(sportsCategory.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), any(), any())).thenReturn(flowOf(ChannelPage(emptyList(), 0)))

        viewModel = createViewModel()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(sportsCategory.id)
        assertThat(viewModel.uiState.value.shouldAutoFocusFirstChannelOnEntry).isTrue()

        viewModel.setPreferredInitialCategory(newsCategory.id)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(newsCategory.id)
        assertThat(viewModel.uiState.value.shouldAutoFocusFirstChannelOnEntry).isFalse()
    }

    @Test
    fun `category from navigation that is known before the categories load never requests the first channel`() = runTest {
        val provider = Provider(id = 5L, name = "Provider", type = ProviderType.M3U, serverUrl = "http://test")
        val sportsCategory = Category(id = 12L, name = "Sports", type = ContentType.LIVE)
        val newsCategory = Category(id = 13L, name = "News", type = ContentType.LIVE)
        val categories = MutableStateFlow<List<Category>>(emptyList())

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(categories)
        whenever(preferencesRepository.showRecentChannelsCategory).thenReturn(flowOf(false))
        whenever(preferencesRepository.showAllChannelsCategory).thenReturn(flowOf(false))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(sportsCategory.id))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), any(), any())).thenReturn(flowOf(ChannelPage(emptyList(), 0)))

        viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.setPreferredInitialCategory(newsCategory.id)
        categories.value = listOf(sportsCategory, newsCategory)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.selectedCategory?.id).isEqualTo(newsCategory.id)
        assertThat(viewModel.uiState.value.shouldAutoFocusFirstChannelOnEntry).isFalse()
    }

    @Test
    fun `hidden favorites category is removed from live tv categories`() = runTest {
        val provider = Provider(
            id = 8L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(
            flowOf(
                listOf(
                    Category(
                        id = VirtualCategoryIds.FAVORITES,
                        name = "Favorites",
                        type = ContentType.LIVE,
                        isVirtual = true
                    )
                )
            )
        )
        whenever(preferencesRepository.showFavoritesCategory).thenReturn(flowOf(false))

        viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.categories.map { it.id }).doesNotContain(VirtualCategoryIds.FAVORITES)
    }

    @Test
    fun `recent category stays visible in live tv even when history is empty`() = runTest {
        val provider = Provider(
            id = 12L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(
            flowOf(
                listOf(
                    Category(
                        id = VirtualCategoryIds.FAVORITES,
                        name = "Favorites",
                        isVirtual = true
                    )
                )
            )
        )
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()

        advanceUntilIdle()

        val categories = viewModel.uiState.value.categories
        assertThat(categories.map { it.id }).containsExactly(
            VirtualCategoryIds.FAVORITES,
            VirtualCategoryIds.RECENT,
            ChannelRepository.ALL_CHANNELS_ID
        )
        assertThat(categories.first { it.id == VirtualCategoryIds.RECENT }.count).isEqualTo(0)
    }

    @Test
    fun `last visited live category is exposed for quick return`() = runTest {
        val provider = Provider(
            id = 14L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        val sportsCategory = Category(id = 5L, name = "Sports")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(sportsCategory)))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(
            flowOf(
                listOf(
                    Category(
                        id = VirtualCategoryIds.FAVORITES,
                        name = "Favorites",
                        isVirtual = true
                    )
                )
            )
        )
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.getLastLiveCategoryId(provider.id)).thenReturn(flowOf(sportsCategory.id))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()

        advanceUntilIdle()

        assertThat(viewModel.uiState.value.lastVisitedCategory?.id).isEqualTo(sportsCategory.id)
        assertThat(viewModel.uiState.value.lastVisitedCategory?.name).isEqualTo("Sports")
    }

    @Test
    fun `selecting a live category remembers it for the current provider`() = runTest {
        val provider = Provider(
            id = 20L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        val category = Category(id = 7L, name = "Kids")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(category.id), any())).thenReturn(flowOf(ChannelPage(emptyList(), 0)))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()

        advanceUntilIdle()
        viewModel.selectCategory(category)
        advanceUntilIdle()

        verify(preferencesRepository).setLastLiveCategoryId(provider.id, category.id)
    }

    @Test
    fun `selecting recent does not overwrite remembered live group`() = runTest {
        val provider = Provider(
            id = 21L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "http://test"
        )
        val recentCategory = Category(
            id = VirtualCategoryIds.RECENT,
            name = "Recent",
            type = ContentType.LIVE,
            isVirtual = true
        )
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()

        advanceUntilIdle()
        viewModel.selectCategory(recentCategory)
        advanceUntilIdle()

        verify(preferencesRepository, never()).setLastLiveCategoryId(provider.id, recentCategory.id)
    }

    @Test
    fun `channel search delegates to repository for provider categories`() = runTest {
        val provider = Provider(
            id = 30L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://test"
        )
        val category = Category(id = 11L, name = "News")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(category.id), any())).thenReturn(
            flowOf(ChannelPage(listOf(Channel(id = 1L, name = "BBC News", providerId = provider.id, streamUrl = "https://stream")), 1))
        )
        whenever(channelRepository.searchChannelsByCategoryPaged(eq(provider.id), eq(category.id), eq("bbc"), any())).thenReturn(
            flowOf(ChannelPage(listOf(Channel(id = 1L, name = "BBC News", providerId = provider.id, streamUrl = "https://stream")), 1))
        )
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.selectCategory(category)
        advanceUntilIdle()
        viewModel.updateChannelSearchQuery("bbc")
        advanceUntilIdle()

        verify(channelRepository).searchChannelsByCategoryPaged(eq(provider.id), eq(category.id), eq("bbc"), any())
    }

    @Test
    fun `hidden numbering mode hides the number but keeps the real one`() = runTest {
        val provider = Provider(
            id = 31L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://test"
        )
        val category = Category(id = 12L, name = "News")
        val channel = Channel(
            id = 1L,
            name = "BBC News",
            providerId = provider.id,
            streamUrl = "https://stream",
            number = 23
        )
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.HIDDEN))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(channelRepository.getChannelsByCategoryPage(eq(provider.id), eq(category.id), any())).thenReturn(flowOf(ChannelPage(listOf(channel), 1)))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.selectCategory(category)
        advanceUntilIdle()

        val shown = viewModel.uiState.value.filteredChannels.single()
        assertThat(shown.number).isEqualTo(23)
        assertThat(shown.displayNumber).isNull()
    }

    @Test
    fun `hideChannel delegates to repository with hidden=true and dismisses dialog`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        val channel = Channel(id = 77L, name = "BBC", streamUrl = "http://stream", providerId = provider.id)
        viewModel.hideChannel(channel)
        advanceUntilIdle()

        verify(preferencesRepository).setChannelHidden(
            providerId = provider.id,
            channelId = 77L,
            hidden = true
        )
        assertThat(viewModel.uiState.value.showDialog).isFalse()
    }

    @Test
    fun `hiding and unhiding a grouped channel covers every quality variant`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        val channel = Channel(
            id = 77L,
            name = "BBC",
            streamUrl = "http://stream",
            providerId = provider.id,
            variants = listOf(77L, 78L).map { rawId ->
                LiveChannelVariant(
                    rawChannelId = rawId,
                    logicalGroupId = "bbc",
                    providerId = provider.id,
                    originalName = "BBC",
                    canonicalName = "BBC",
                    streamUrl = "http://stream/$rawId"
                )
            }
        )
        viewModel.hideChannel(channel)
        advanceUntilIdle()
        viewModel.unhideChannel(channel)
        advanceUntilIdle()

        for (rawId in listOf(77L, 78L)) {
            verify(preferencesRepository).setChannelHidden(provider.id, rawId, true)
            verify(preferencesRepository).setChannelHidden(provider.id, rawId, false)
        }
    }

    @Test
    fun `a refused add to a group is not reported as added`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.addFavorite(provider.id, 77L, ContentType.LIVE, 4L))
            .thenReturn(Result.error("wrong provider"))
        whenever(application.getString(eq(R.string.home_msg_group_add_failed), any(), any())).thenReturn("add failed")

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.addToGroup(
            Channel(id = 77L, name = "BBC", streamUrl = "http://stream", providerId = provider.id),
            Category(id = -4L, name = "News", type = ContentType.LIVE, isVirtual = true)
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.userMessage).isEqualTo("add failed")
    }

    @Test
    fun `unhideCategory delegates to repository with hidden=false`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        val category = Category(id = 42L, name = "DELAY", type = ContentType.LIVE)
        viewModel.unhideCategory(category)
        advanceUntilIdle()

        verify(preferencesRepository).setCategoryHidden(
            providerId = provider.id,
            type = ContentType.LIVE,
            categoryId = 42L,
            hidden = false
        )
    }

    @Test
    fun `unhideChannel delegates to repository with hidden=false`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        val channel = Channel(id = 77L, name = "BBC", streamUrl = "http://stream", providerId = provider.id)
        viewModel.unhideChannel(channel)
        advanceUntilIdle()

        verify(preferencesRepository).setChannelHidden(
            providerId = provider.id,
            channelId = 77L,
            hidden = false
        )
    }

    @Test
    fun `unhideAllLiveCategories clears the hidden set for live`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.unhideAllLiveCategories()
        advanceUntilIdle()

        verify(preferencesRepository).setHiddenCategoryIds(
            providerId = provider.id,
            type = ContentType.LIVE,
            categoryIds = emptySet()
        )
    }

    @Test
    fun `unhideAllChannels clears the hidden set`() = runTest {
        val provider = Provider(id = 9L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))

        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.unhideAllChannels()
        advanceUntilIdle()

        verify(preferencesRepository).setHiddenChannelIds(
            providerId = provider.id,
            channelIds = emptySet()
        )
    }

    @Test
    fun `unhideCategory is a no-op when no provider is active`() = runTest {
        val category = Category(id = 42L, name = "DELAY", type = ContentType.LIVE)
        viewModel.unhideCategory(category)
        advanceUntilIdle()
        verify(preferencesRepository, never()).setCategoryHidden(any(), any(), any(), any())
    }

    @Test
    fun `hiddenLiveCategories surfaces categories whose id is in the hidden set`() = runTest {
        val provider = Provider(id = 11L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        val visible = Category(id = 1L, name = "News", type = ContentType.LIVE)
        val hidden = Category(id = 2L, name = "DELAY", type = ContentType.LIVE)
        val alsoHidden = Category(id = 3L, name = "TNT HD", type = ContentType.LIVE)

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(visible, hidden, alsoHidden)))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE))
            .thenReturn(flowOf(setOf(2L, 3L)))

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.hiddenLiveCategories.map(Category::id)).containsExactly(2L, 3L)
    }

    @Test
    fun `hiddenChannelsLiveTv surfaces channels whose id is in the hidden set, in name order`() = runTest {
        val provider = Provider(id = 11L, name = "Acme", type = ProviderType.XTREAM_CODES, serverUrl = "url")
        val hiddenA = Channel(id = 2L, name = "Alpha", streamUrl = "http://a", providerId = provider.id)
        val hiddenZ = Channel(id = 3L, name = "Zulu", streamUrl = "http://z", providerId = provider.id)

        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(channelRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(getCustomCategories.invoke(eq(provider.id), eq(ContentType.LIVE))).thenReturn(flowOf(emptyList()))
        whenever(playbackHistoryRepository.getRecentlyWatchedLiveByProvider(eq(provider.id), any())).thenReturn(flowOf(emptyList()))
        whenever(favoriteRepository.getFavorites(provider.id, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(preferencesRepository.getHiddenChannelIds(provider.id))
            .thenReturn(flowOf(setOf(2L, 3L)))
        whenever(channelRepository.getChannelsByIds(any<List<Long>>(), eq(true)))
            .thenReturn(flowOf(listOf(hiddenZ, hiddenA)))

        viewModel = createViewModel()
        // hiddenChannelsLiveTv uses SharingStarted.WhileSubscribed — keep a
        // collector alive so the upstream flow actually emits.
        backgroundScope.launch { viewModel.hiddenChannelsLiveTv.collect {} }
        advanceUntilIdle()

        val collected = viewModel.hiddenChannelsLiveTv.value
        assertThat(collected.map(Channel::id)).containsExactly(2L, 3L).inOrder()
        assertThat(collected.map(Channel::name)).containsExactly("Alpha", "Zulu").inOrder()
    }

    // The EPG rollover loop never goes idle on a virtual clock, so stop it before runTest drains.
    private fun virtualEpgTest(body: suspend TestScope.() -> Unit) = runTest {
        useVirtualClock = true
        try {
            body()
        } finally {
            createdViewModels.forEach(::clearViewModel)
        }
    }

    private fun program(key: String, start: Long, end: Long, title: String) =
        com.streamvault.domain.model.Program(channelId = key, title = title, startTime = start, endTime = end)

    private fun stubEpg() = runBlocking {
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(
            mapOf(
                "1" to listOf(
                    program("1", EPG_T0 - 30 * minute, EPG_T0 + 10 * minute, "A"),
                    program("1", EPG_T0 + 10 * minute, EPG_T0 + 40 * minute, "B")
                ),
                // One ended before now, one starts later: neither is on now.
                "2" to listOf(
                    program("2", EPG_T0 - 50 * minute, EPG_T0 - 10 * minute, "Old"),
                    program("2", EPG_T0 + 30 * minute, EPG_T0 + 60 * minute, "Later")
                )
            )
        )
    }

    private fun programOf(id: Long) =
        viewModel.uiState.value.filteredChannels.first { it.id == id }.currentProgram?.title

    @Test fun `now playing never falls back to a programme that is not on now`() = virtualEpgTest {
        stubEpg()
        prepareProviderReorder(20)
        assertThat(programOf(1L)).isEqualTo("A")
        assertThat(programOf(2L)).isNull()
    }

    @Test fun `an empty guide window is asked for again within minutes`() = virtualEpgTest {
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any())).thenReturn(
            emptyMap(),
            mapOf("1" to listOf(program("1", EPG_T0 - 30 * minute, EPG_T0 + 40 * minute, "A")))
        )
        prepareProviderReorder(20)
        assertThat(programOf(1L)).isNull()

        testDispatcher.scheduler.advanceTimeBy(minute)
        testDispatcher.scheduler.runCurrent()

        assertThat(programOf(1L)).isEqualTo("A")
    }

    @Test fun `a provider request that keeps failing is repeated less and less often`() = virtualEpgTest {
        whenever(preferencesRepository.getEmptyGuideKeys(any())).thenReturn(emptyMap())
        var requests = 0
        whenever(providerRepository.getProgramsForLiveStreams(eq(71L), any(), any())).thenAnswer { call ->
            requests++
            call.getArgument<List<LiveStreamProgramRequest>>(1).associateWith { Result.error("refused") }
        }
        prepareProviderReorder(1)
        whenever(providerRepository.getProvider(71L)).thenReturn(
            Provider(id = 71L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://test")
        )
        viewModel.setEpgScreenActive(false)
        viewModel.setEpgScreenActive(true)
        testDispatcher.scheduler.runCurrent()
        assertThat(requests).isEqualTo(1)
        // The first retries stay quick: after one minute, then after two more.
        testDispatcher.scheduler.advanceTimeBy(minute)
        testDispatcher.scheduler.runCurrent()
        assertThat(requests).isEqualTo(2)
        testDispatcher.scheduler.advanceTimeBy(2 * minute)
        testDispatcher.scheduler.runCurrent()
        assertThat(requests).isEqualTo(3)

        testDispatcher.scheduler.advanceTimeBy(3 * 60 * minute)
        testDispatcher.scheduler.runCurrent()

        // Retried every five minutes it would be asked about forty times here.
        assertThat(requests).isAtMost(10)
    }

    @Test fun `a guide that has only half arrived is asked for again`() = virtualEpgTest {
        val first = "1" to listOf(program("1", EPG_T0 - 30 * minute, EPG_T0 + 40 * minute, "A"))
        val second = "2" to listOf(program("2", EPG_T0 - 30 * minute, EPG_T0 + 40 * minute, "C"))
        whenever(epgRepository.getResolvedProgramsForChannels(any(), any(), any(), any()))
            .thenReturn(mapOf(first), mapOf(first, second))
        prepareProviderReorder(2)
        assertThat(programOf(2L)).isNull()

        testDispatcher.scheduler.advanceTimeBy(5 * minute)
        testDispatcher.scheduler.runCurrent()

        assertThat(programOf(2L)).isEqualTo("C")
    }

    @Test fun `current programme rolls over when it ends without a refetch`() = virtualEpgTest {
        stubEpg()
        // Every channel has a guide, so nothing is asked for again.
        prepareProviderReorder(2)
        assertThat(programOf(1L)).isEqualTo("A")
        testDispatcher.scheduler.advanceTimeBy(11 * minute)
        testDispatcher.scheduler.runCurrent()
        assertThat(programOf(1L)).isEqualTo("B")
        // Channel 2's "Later" programme starts at +30m.
        testDispatcher.scheduler.advanceTimeBy(20 * minute)
        testDispatcher.scheduler.runCurrent()
        assertThat(programOf(1L)).isEqualTo("B")
        assertThat(programOf(2L)).isEqualTo("Later")
        verify(epgRepository, times(1)).getResolvedProgramsForChannels(any(), any(), any(), any())
    }

    @Test fun `an EPG result does not trigger a second fetch`() = virtualEpgTest {
        stubEpg()
        prepareProviderReorder(20)
        assertThat(programOf(1L)).isEqualTo("A")
        verify(epgRepository, times(1)).getResolvedProgramsForChannels(any(), any(), any(), any())
    }

    @Test fun `toggling a favourite does not refetch EPG`() = virtualEpgTest {
        stubEpg()
        val favorites = MutableStateFlow<List<Favorite>>(emptyList())
        whenever(favoriteRepository.getFavorites(any<Long>(), eq(ContentType.LIVE))).thenReturn(favorites)
        prepareProviderReorder(20)
        verify(epgRepository, times(1)).getResolvedProgramsForChannels(any(), any(), any(), any())
        favorites.value = listOf(Favorite(providerId = 71L, contentId = 1L, contentType = ContentType.LIVE))
        settle()
        assertThat(viewModel.uiState.value.filteredChannels.first { it.id == 1L }.isFavorite).isTrue()
        assertThat(programOf(1L)).isEqualTo("A")
        verify(epgRepository, times(1)).getResolvedProgramsForChannels(any(), any(), any(), any())
    }

    @Test fun `now playing loop pauses while the screen is stopped and resumes on start`() = virtualEpgTest {
        stubEpg()
        prepareProviderReorder(20)
        assertThat(programOf(1L)).isEqualTo("A")
        viewModel.setEpgScreenActive(false)
        testDispatcher.scheduler.advanceTimeBy(2 * 60 * minute)
        testDispatcher.scheduler.runCurrent()
        // Neither the rollover nor the hourly refetch ran while hidden.
        verify(epgRepository, times(1)).getResolvedProgramsForChannels(any(), any(), any(), any())
        viewModel.setEpgScreenActive(true)
        testDispatcher.scheduler.runCurrent()
        verify(epgRepository, times(2)).getResolvedProgramsForChannels(any(), any(), any(), any())
    }

    @Test fun `custom order sorts once while paging and searching`() = runTest {
        whenever(liveChannelOrderRepository.observe(any())).thenReturn(flowOf(
            com.streamvault.domain.model.LiveChannelOrder(com.streamvault.domain.model.LiveChannelOrderMode.MANUAL,
                listOf("stream:500"), revision = 1)))
        var sorts = 0
        prepareProviderReorder(525) { vm ->
            vm.channelSorter = { snapshot, channels -> sorts++; snapshot.apply(channels) }
        }
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(200)
        assertThat(sorts).isEqualTo(1)
        viewModel.loadMoreChannels()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).hasSize(400)
        viewModel.updateChannelSearchQuery("Channel 52")
        advanceUntilIdle()
        viewModel.updateChannelSearchQuery("Channel 5")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteredChannels).isNotEmpty()
        assertThat(sorts).isEqualTo(1)
    }
}
