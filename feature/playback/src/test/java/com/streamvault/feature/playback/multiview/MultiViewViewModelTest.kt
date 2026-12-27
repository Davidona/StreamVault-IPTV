package com.streamvault.feature.playback.multiview

import com.google.common.truth.Truth.assertThat
import android.app.ActivityManager
import android.content.Context
import android.media.AudioManager
import androidx.lifecycle.ViewModel
import com.streamvault.domain.manager.ActiveRecordingConnection
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ChannelPickerEntry
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.settings.PlayerPreferences
import com.streamvault.domain.usecase.UnlockParentalCategory
import com.streamvault.feature.playback.R
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.Test
import org.junit.After
import org.junit.Before
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import javax.inject.Provider

@OptIn(ExperimentalCoroutinesApi::class)
class MultiViewViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val context: Context = mock()
    private val activityManager: ActivityManager = mock()
    private val manager = MultiViewManager()
    private val playerEngine: PlayerEngine = mock()
    private val playerEngineProvider: Provider<PlayerEngine> = mock()
    private val preferences: PlayerPreferences = mock()
    private val channels: ChannelRepository = mock()
    private val favorites: FavoriteRepository = mock()
    private val history: PlaybackHistoryRepository = mock()
    private val providers: ProviderRepository = mock()
    private val combined: CombinedM3uRepository = mock()
    private val parentalControl: ParentalControlManager = mock()
    private val unlockParentalCategory: UnlockParentalCategory = mock()
    private val downloadManager: com.streamvault.domain.repository.DownloadManager = mock()
    private val recordingManager: RecordingManager = mock()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        whenever(context.getSystemService(Context.ACTIVITY_SERVICE)).thenReturn(activityManager)
        // Resource text is looked up through the context; return a stable marker so tests can assert on the key.
        whenever(context.getString(any<Int>())).thenAnswer { "res:${it.getArgument<Int>(0)}" }
        whenever(context.getString(any<Int>(), anyVararg<Any>())).thenAnswer { "res:${it.getArgument<Int>(0)}" }
        whenever(activityManager.memoryClass).thenReturn(128)
        whenever(activityManager.isLowRamDevice).thenReturn(true)
        whenever(playerEngineProvider.get()).thenReturn(playerEngine)
        whenever(playerEngine.isPlaying).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(false))
        whenever(playerEngine.playbackState).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(com.streamvault.player.PlaybackState.IDLE))
        whenever(playerEngine.error).thenReturn(flowOf(null))
        whenever(preferences.playerAudioVideoSyncEnabled).thenReturn(flowOf(false))
        whenever(preferences.playerAudioVideoOffsetMs).thenReturn(flowOf(0))
        whenever(preferences.getMultiViewPreset(any())).thenReturn(flowOf(emptyList()))
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(null))
        whenever(preferences.multiViewCenterTwoSlotLayout).thenReturn(flowOf(false))
        whenever(preferences.multiViewRespectProviderConnectionLimit).thenReturn(flowOf(false))
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferences.lastActiveProviderId).thenReturn(flowOf(null))
        whenever(providers.getActiveProvider()).thenReturn(flowOf(null))
        whenever(combined.getActiveLiveSource()).thenReturn(flowOf(null))
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun replacementCandidates_inCombinedSourceMergeEnabledMembersOnly() {
        whenever(preferences.lastActiveProviderId).thenReturn(flowOf(1L))
        whenever(combined.getActiveLiveSource()).thenReturn(flowOf(ActiveLiveSource.CombinedM3uSource(5L)))
        kotlinx.coroutines.runBlocking {
            whenever(combined.getProfile(5L)).thenReturn(
                CombinedM3uProfile(
                    id = 5L,
                    name = "Combined",
                    members = listOf(
                        CombinedM3uProfileMember(profileId = 5L, providerId = 1L, priority = 0),
                        CombinedM3uProfileMember(profileId = 5L, providerId = 2L, priority = 1),
                        CombinedM3uProfileMember(profileId = 5L, providerId = 3L, priority = 2, enabled = false)
                    )
                )
            )
        }
        whenever(favorites.getFavorites(listOf(1L, 2L), ContentType.LIVE)).thenReturn(
            flowOf(listOf(Favorite(providerId = 2L, contentId = 20L, contentType = ContentType.LIVE)))
        )
        whenever(history.getRecentlyWatchedLiveByProvider(2L, 12)).thenReturn(flowOf(emptyList()))
        whenever(history.getRecentlyWatchedLiveByProvider(1L, 12)).thenReturn(
            flowOf(
                listOf(
                    PlaybackHistory(
                        contentId = 10L,
                        contentType = ContentType.LIVE,
                        providerId = 1L,
                        title = "One",
                        streamUrl = "https://example.test/10.m3u8"
                    )
                )
            )
        )
        whenever(channels.getChannelsByIds(listOf(20L, 10L))).thenReturn(flowOf(listOf(channel(20), channel(10))))

        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        assertThat(viewModel.uiState.value.replacementCandidates.map { it.id })
            .containsExactly(20L, 10L).inOrder()
        clear(viewModel)
    }

    @Test
    fun initSlots_blocksExtraOccupiedSlotsForTheSelectedPerformancePolicy() {
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.CONSERVATIVE.name))
        manager.setSlots(listOf(channel(1), channel(2), null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()

        assertThat(viewModel.uiState.value.slots[0].performanceBlockedReason).isNull()
        assertThat(viewModel.uiState.value.slots[1].performanceBlockedReason)
            .isEqualTo("res:${R.string.multiview_held_device_policy}")
        assertThat(viewModel.uiState.value.slots.filter(MultiViewSlot::isEmpty).map(MultiViewSlot::index))
            .containsExactly(2, 3).inOrder()
        clear(viewModel)
    }

    @Test
    fun `tiles hold downloads until the screen lets go of its players`() {
        manager.setSlots(listOf(channel(1), null, null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()
        verify(downloadManager).setMultiViewStreaming(true)

        viewModel.releasePlayersForBackground()
        verify(downloadManager).setMultiViewStreaming(false)
        clear(viewModel)
    }

    @Test
    fun clearSlot_cancelsStaggeredGenerationBeforeAnAuxiliaryEngineIsCreated() {
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.MAXIMUM.name))
        manager.setSlots(listOf(channel(1), channel(2), null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()
        dispatcher.scheduler.runCurrent()
        viewModel.clearSlot(1)
        dispatcher.scheduler.advanceTimeBy(1_000)
        dispatcher.scheduler.runCurrent()

        verify(playerEngineProvider, times(1)).get()
        assertThat(manager.slots.value).containsExactly(channel(1), null, null, null).inOrder()
        clear(viewModel)
    }

    @Test
    fun removeFocusedSlot_restartsOnlyTheRemovedTile() {
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.MAXIMUM.name))
        manager.setSlots(listOf(channel(1), channel(2), channel(3), null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()
        dispatcher.scheduler.advanceTimeBy(5_000)
        dispatcher.scheduler.runCurrent()
        // The low-tier test device runs two tiles; tile 3 waits in standby.
        verify(playerEngineProvider, times(2)).get()

        viewModel.setFocus(1)
        viewModel.removeFocusedSlot()
        dispatcher.scheduler.advanceTimeBy(5_000)
        dispatcher.scheduler.runCurrent()

        // Only tile 3 (freed from standby) starts; tile 1 keeps its engine. A full restart
        // would have created two more engines.
        verify(playerEngineProvider, times(3)).get()
        assertThat(manager.slots.value).containsExactly(channel(1), null, channel(3), null).inOrder()
        assertThat(viewModel.uiState.value.slots[1].isEmpty).isTrue()
        assertThat(viewModel.uiState.value.slots[0].channel).isEqualTo(channel(1))
        assertThat(viewModel.uiState.value.slots[2].channel).isEqualTo(channel(3))
        clear(viewModel)
    }

    @Test
    fun planMultiViewSlotAdmission_appliesEachTilesOwnProviderLimit() {
        val tiles = listOf(
            channel(1).copy(providerId = 7),
            channel(2).copy(providerId = 7),
            channel(3).copy(providerId = 9),
            null
        )

        val plan = planMultiViewSlotAdmission(
            channels = tiles,
            deviceActiveSlotLimit = 4,
            providerConnectionLimits = mapOf(7L to 1)
        )

        assertThat(plan).containsExactly(
            MultiViewSlotAdmission.Active,
            MultiViewSlotAdmission.HeldByProvider(1),
            MultiViewSlotAdmission.Active,
            null
        ).inOrder()
    }

    @Test
    fun planMultiViewSlotAdmission_fourTilesOnATwoConnectionAccountFollowTheSetting() {
        val tiles = (1L..4L).map { channel(it).copy(providerId = 7) }

        val respecting = planMultiViewSlotAdmission(tiles, 4, providerConnectionLimits = mapOf(7L to 2))
        // With the setting off no limit is handed to the plan.
        val ignoring = planMultiViewSlotAdmission(tiles, 4, providerConnectionLimits = emptyMap())

        assertThat(respecting.count { it == MultiViewSlotAdmission.Active }).isEqualTo(2)
        assertThat(ignoring.count { it == MultiViewSlotAdmission.Active }).isEqualTo(4)
    }

    @Test
    fun planMultiViewSlotAdmission_leavesRoomForRunningRecordings() {
        val tiles = listOf(channel(1).copy(providerId = 7), channel(2).copy(providerId = 7), null, null)

        val plan = planMultiViewSlotAdmission(
            channels = tiles,
            deviceActiveSlotLimit = 4,
            providerConnectionLimits = mapOf(7L to 2),
            providerRecordingConnections = mapOf(7L to 1)
        )

        assertThat(plan).containsExactly(
            MultiViewSlotAdmission.Active,
            MultiViewSlotAdmission.HeldByRecording(2),
            null,
            null
        ).inOrder()
    }

    @Test
    fun initSlots_holdsATileWhileARecordingUsesTheConnection() {
        whenever(preferences.multiViewRespectProviderConnectionLimit).thenReturn(flowOf(true))
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.MAXIMUM.name))
        val recording = RecordingItem(
            id = "rec",
            providerId = 7L,
            channelId = 9L,
            channelName = "Nine",
            streamUrl = "https://example.test/9.ts",
            scheduledStartMs = 0L,
            scheduledEndMs = 1L,
            status = RecordingStatus.RECORDING
        )
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(listOf(recording)))
        kotlinx.coroutines.runBlocking {
            whenever(providers.getProvider(7L)).thenReturn(
                LegacyProvider(
                    id = 7L,
                    name = "Seven",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = "https://example.test",
                    maxConnections = 2
                )
            )
            whenever(recordingManager.getActiveRecordingConnections(7L))
                .thenReturn(listOf(ActiveRecordingConnection("rec", 7L, 9L, "Nine")))
        }
        manager.setSlots(listOf(channel(1).copy(providerId = 7), channel(2).copy(providerId = 7), null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()
        dispatcher.scheduler.runCurrent()

        assertThat(viewModel.uiState.value.slots[0].performanceBlockedReason).isNull()
        assertThat(viewModel.uiState.value.slots[1].performanceBlockedReason)
            .isEqualTo("res:${R.string.multiview_held_recording}")
        clear(viewModel)
    }

    @Test
    fun planMultiViewSlotAdmission_holdsTilesPastTheDeviceLimit() {
        val plan = planMultiViewSlotAdmission(
            channels = listOf(channel(1), channel(2), channel(3), null),
            deviceActiveSlotLimit = 2,
            providerConnectionLimits = emptyMap()
        )

        assertThat(plan).containsExactly(
            MultiViewSlotAdmission.Active,
            MultiViewSlotAdmission.Active,
            MultiViewSlotAdmission.HeldByDevice,
            null
        ).inOrder()
    }

    @Test
    fun planMultiViewSlotAdmission_holdsFailedTilesBeforePlayingOnes() {
        val plan = planMultiViewSlotAdmission(
            channels = listOf(channel(1), channel(2), channel(3), channel(4)),
            deviceActiveSlotLimit = 3,
            providerConnectionLimits = emptyMap(),
            failedSlots = setOf(0, 1)
        )

        assertThat(plan).containsExactly(
            MultiViewSlotAdmission.Active,
            MultiViewSlotAdmission.HeldByDevice,
            MultiViewSlotAdmission.Active,
            MultiViewSlotAdmission.Active
        ).inOrder()
    }

    @Test
    fun `a tile that cannot start shows no technical text`() {
        kotlinx.coroutines.runBlocking {
            whenever(channels.getStreamInfo(any(), any()))
                .thenReturn(com.streamvault.domain.model.Result.error("Unable to resolve host example.test"))
        }
        manager.setSlots(listOf(channel(1), null, null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()
        dispatcher.scheduler.advanceTimeBy(5_000)
        dispatcher.scheduler.runCurrent()

        assertThat(viewModel.uiState.value.slots[0].hasError).isTrue()
        assertThat(viewModel.uiState.value.slots[0].errorMessage).isNull()
        clear(viewModel)
    }

    @Test
    fun `a portal's cap applies only when it can be told from the stored default`() {
        fun portal(maxConnections: Int) = LegacyProvider(
            id = 7L, name = "Portal", type = ProviderType.STALKER_PORTAL,
            serverUrl = "http://example.test", maxConnections = maxConnections
        )

        assertThat(splitScreenConnectionLimit(portal(2))).isEqualTo(2)
        assertThat(splitScreenConnectionLimit(portal(1))).isNull()
    }

    @Test
    fun `a tile shows the app's wording and not the player's error text`() {
        val failed = MultiViewSlot(index = 0, channel = channel(1))
            .withEngineError(PlayerError.NetworkError("Unable to resolve host"), mock(), "Network problem")

        assertThat(failed.errorMessage).isEqualTo("Network problem")
    }

    @Test
    fun engineError_leavesTheTileOnceTheSameEnginePreparesAgain() {
        val engine: PlayerEngine = mock()
        val failed = MultiViewSlot(index = 0, channel = channel(1))
            .withEngineError(PlayerError.NetworkError("timeout"), engine)
        assertThat(failed.hasError).isTrue()

        val recovered = failed.withEngineError(null, engine)

        assertThat(recovered.hasError).isFalse()
        assertThat(recovered.errorMessage).isNull()
        assertThat(recovered.playerEngine).isSameInstanceAs(engine)
    }

    @Test
    fun retryFocusedSlot_startsAFailedTileAgain() {
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.MAXIMUM.name))
        manager.setSlots(listOf(channel(1), null, null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        viewModel.initSlots()
        dispatcher.scheduler.advanceTimeBy(1_000)
        dispatcher.scheduler.runCurrent()
        // The bare test mocks cannot start a stream, so the tile ends in the error state.
        assertThat(viewModel.uiState.value.slots[0].hasError).isTrue()

        viewModel.retryFocusedSlot()
        dispatcher.scheduler.advanceTimeBy(1_000)
        dispatcher.scheduler.runCurrent()

        verify(playerEngineProvider, times(2)).get()
        clear(viewModel)
    }

    @Test
    fun audioFocus_lossSilencesTheAudibleTileAndGainRestoresIt() {
        val audioManager: AudioManager = mock()
        whenever(context.getSystemService(Context.AUDIO_SERVICE)).thenReturn(audioManager)
        whenever(audioManager.requestAudioFocus(any(), any(), any()))
            .thenReturn(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        val engine: PlayerEngine = mock()
        attachEngine(viewModel, 0, engine)
        viewModel.requestAudioFocus()
        val listener = argumentCaptor<AudioManager.OnAudioFocusChangeListener>()
        verify(audioManager).requestAudioFocus(listener.capture(), any(), any())
        clearInvocations(engine)

        listener.firstValue.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        val silenced = argumentCaptor<Float>()
        verify(engine, atLeastOnce()).setVolume(silenced.capture())
        assertThat(silenced.lastValue).isEqualTo(0f)
        clearInvocations(engine)

        listener.firstValue.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        val restored = argumentCaptor<Float>()
        verify(engine, atLeastOnce()).setVolume(restored.capture())
        assertThat(restored.lastValue).isEqualTo(1f)
        clear(viewModel)
    }

    @Test
    fun setFocus_makesTheFocusedEngineAudibleAndTheOtherEngineSilent() {
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        val firstEngine: PlayerEngine = mock()
        val secondEngine: PlayerEngine = mock()
        attachEngine(viewModel, 0, firstEngine)
        attachEngine(viewModel, 1, secondEngine)

        viewModel.setFocus(1)

        verify(secondEngine).setVolume(1f)
        verify(firstEngine).setVolume(0f)
        clear(viewModel)
    }

    @Test
    fun pinnedAudio_overridesFocusAndClearingPinReturnsAudioToFocusedSlot() {
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        val firstEngine: PlayerEngine = mock()
        val secondEngine: PlayerEngine = mock()
        attachEngine(viewModel, 0, firstEngine)
        attachEngine(viewModel, 1, secondEngine)

        viewModel.pinAudioToFocusedSlot()
        clearInvocations(firstEngine, secondEngine)
        viewModel.setFocus(1)

        verify(firstEngine).setVolume(1f)
        verify(secondEngine).setVolume(0f)

        clearInvocations(firstEngine, secondEngine)
        viewModel.clearPinnedAudio()

        verify(firstEngine).setVolume(0f)
        verify(secondEngine).setVolume(1f)
        clear(viewModel)
    }

    @Test fun `usage follows pinned audio then focus and stops when players leave the foreground`() {
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.MAXIMUM.name))
        manager.setSlots(listOf(channel(1).copy(providerId = 7, streamId = 101),
            channel(2).copy(providerId = 7, streamId = 102), null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        viewModel.initSlots()
        val first: PlayerEngine = mock()
        val second: PlayerEngine = mock()
        listOf(first, second).forEach { engine ->
            whenever(engine.isPlaying).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(true))
            whenever(engine.playbackState).thenReturn(kotlinx.coroutines.flow.MutableStateFlow(com.streamvault.player.PlaybackState.READY))
        }
        attachEngine(viewModel, 0, first)
        attachEngine(viewModel, 1, second)
        viewModel.setFocus(1)
        viewModel.pinAudioToFocusedSlot()
        clearInvocations(history)
        viewModel.setFocus(0)
        val pinned = org.mockito.kotlin.argumentCaptor<com.streamvault.domain.model.LiveWatchSample>()
        verify(history, org.mockito.kotlin.atLeastOnce()).sampleLiveUsage(pinned.capture())
        assertThat(pinned.allValues.map { it.target?.streamId }.distinct()).containsExactly(102L)
        assertThat(pinned.allValues.all { it.isPlaying }).isTrue()
        clearInvocations(history)
        viewModel.clearPinnedAudio()
        val focused = org.mockito.kotlin.argumentCaptor<com.streamvault.domain.model.LiveWatchSample>()
        verify(history, org.mockito.kotlin.atLeastOnce()).sampleLiveUsage(focused.capture())
        assertThat(focused.lastValue.target?.streamId).isEqualTo(101L)
        clearInvocations(history)
        viewModel.releasePlayersForBackground()
        val stopped = org.mockito.kotlin.argumentCaptor<com.streamvault.domain.model.LiveWatchSample>()
        verify(history, org.mockito.kotlin.atLeastOnce()).sampleLiveUsage(stopped.capture())
        assertThat(stopped.allValues.all { it.target == null && !it.isPlaying }).isTrue()
        clear(viewModel)
    }

    @Test
    fun loadPreset_leavesParentallyLockedChannelsOutAtLevelOne() {
        val adultChannel = channel(2).copy(isAdult = true)
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(1))
        whenever(preferences.getMultiViewPreset(0)).thenReturn(flowOf(listOf(1L, 2L)))
        whenever(parentalControl.unlockedCategoriesByProvider)
            .thenReturn(kotlinx.coroutines.flow.MutableStateFlow(emptyMap()))
        whenever(channels.getChannelsByIds(any(), any())).thenReturn(flowOf(listOf(channel(1), adultChannel)))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()

        viewModel.loadPreset(0)
        dispatcher.scheduler.runCurrent()

        assertThat(manager.slots.value).containsExactly(channel(1), null, null, null).inOrder()
        clear(viewModel)
    }

    @Test
    fun multiViewPinRejection_explainsMissingPinAndLockout() {
        assertThat(multiViewPinRejection(hasPin = false, lockoutRemainingMs = 0L))
            .isEqualTo(MultiViewPinResult.NotSet)
        assertThat(multiViewPinRejection(hasPin = true, lockoutRemainingMs = 61_000L))
            .isEqualTo(MultiViewPinResult.LockedOut(2))
        assertThat(multiViewPinRejection(hasPin = true, lockoutRemainingMs = 0L))
            .isEqualTo(MultiViewPinResult.Incorrect)
    }

    @Test
    fun setPerformanceMode_appliesNewPolicyBeforeRestartingTilesOnce() {
        whenever(preferences.multiViewPerformanceMode).thenReturn(flowOf(MultiViewPerformanceMode.CONSERVATIVE.name))
        manager.setSlots(listOf(channel(1), channel(2), null, null))
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        viewModel.initSlots()
        dispatcher.scheduler.runCurrent()
        assertThat(viewModel.uiState.value.slots[1].performanceBlockedReason).isNotNull()

        viewModel.setPerformanceMode(MultiViewPerformanceMode.MAXIMUM)
        dispatcher.scheduler.advanceTimeBy(2_000)
        dispatcher.scheduler.runCurrent()

        assertThat(viewModel.uiState.value.performancePolicy.mode).isEqualTo(MultiViewPerformanceMode.MAXIMUM)
        assertThat(viewModel.uiState.value.slots[1].performanceBlockedReason).isNull()
        clear(viewModel)
    }

    @Test
    fun initSlots_emptiesTilesOfLockedChannelsThatWereNotUnlocked() {
        val session = givenParentalSession(level = 1)
        session.unlockChannel(0L, 2L)
        manager.setSlots(listOf(channel(1).copy(isAdult = true), channel(2).copy(isAdult = true), channel(3), null))
        val viewModel = createViewModel(session)
        dispatcher.scheduler.runCurrent()

        viewModel.initSlots()
        dispatcher.scheduler.runCurrent()

        assertThat(manager.slots.value.map { it?.id }).containsExactly(null, 2L, 3L, null).inOrder()
        clear(viewModel)
    }

    @Test
    fun initSlots_emptiesAnUnlockedChannelAgainOnceTheAppRelocked() {
        val session = givenParentalSession(level = 1)
        session.unlockChannel(0L, 1L)
        manager.setSlots(listOf(channel(1).copy(isUserProtected = true), null, null, null))
        val viewModel = createViewModel(session)
        dispatcher.scheduler.runCurrent()
        viewModel.initSlots()
        dispatcher.scheduler.runCurrent()
        assertThat(manager.slots.value[0]?.id).isEqualTo(1L)

        session.clearUnlockedCategories()
        viewModel.initSlots()
        dispatcher.scheduler.runCurrent()

        assertThat(manager.slots.value[0]).isNull()
        clear(viewModel)
    }

    @Test
    fun replaceFocusedSlot_refusesALockedChannelUntilItIsUnlocked() {
        val session = givenParentalSession(level = 1)
        val locked = channel(5).copy(isAdult = true)
        val viewModel = createViewModel(session)
        dispatcher.scheduler.runCurrent()

        viewModel.replaceFocusedSlot(locked)
        dispatcher.scheduler.runCurrent()
        assertThat(manager.slots.value[0]).isNull()
        assertThat(viewModel.isPickerChannelLocked(entry(locked))).isTrue()

        viewModel.unlockPickerChannel(entry(locked))
        viewModel.replaceFocusedSlot(locked)
        dispatcher.scheduler.runCurrent()
        assertThat(manager.slots.value[0]?.id).isEqualTo(5L)
        clear(viewModel)
    }

    @Test
    fun replaceFocusedSlot_loadsTheFullChannelOfAPickerEntry_andKeepsTheLock() {
        val session = givenParentalSession(level = 1)
        val locked = channel(5).copy(isAdult = true)
        runBlocking { whenever(channels.getPickedChannel(entry(locked))).thenReturn(locked) }
        val viewModel = createViewModel(session)
        dispatcher.scheduler.runCurrent()

        viewModel.replaceFocusedSlot(entry(locked))
        dispatcher.scheduler.runCurrent()
        assertThat(manager.slots.value[0]).isNull()

        viewModel.unlockPickerChannel(entry(locked))
        viewModel.replaceFocusedSlot(entry(locked))
        dispatcher.scheduler.runCurrent()
        assertThat(manager.slots.value[0]).isEqualTo(locked)
        clear(viewModel)
    }

    private fun givenParentalSession(level: Int): ParentalControlManager {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        val store: ParentalControlSessionStore = mock()
        whenever(store.readSessionState()).thenReturn(ParentalControlSessionState())
        return ParentalControlManager(store)
    }

    private fun createViewModel(session: ParentalControlManager = parentalControl) = MultiViewViewModel(
        context = context,
        multiViewManager = manager,
        playerEngineProvider = playerEngineProvider,
        preferencesRepository = preferences,
        channelRepository = channels,
        favoriteRepository = favorites,
        playbackHistoryRepository = history,
        providerRepository = providers,
        combinedM3uRepository = combined,
        parentalControlManager = session,
        unlockParentalCategory = unlockParentalCategory,
        hardwareDecoderCapacity = object : HardwareDecoderCapacity {
            override fun maxConcurrentDecoders() = Int.MAX_VALUE
        },
        downloadManager = downloadManager,
        recordingManager = recordingManager
    ).also { it.computeDispatcher = dispatcher }

    private fun entry(channel: Channel) = ChannelPickerEntry(
        id = channel.id,
        name = channel.name,
        providerId = channel.providerId,
        categoryId = channel.categoryId,
        isAdult = channel.isAdult,
        isUserProtected = channel.isUserProtected,
        number = channel.number,
        variantIds = listOf(channel.id),
        variantNames = listOf(channel.name)
    )

    @Test
    fun pickerSearch_findsSpellingVariantsAndDropsResultsOfAnotherCategory() {
        val arabic = listOf(channel(1).copy(name = "الأهلي TV"), channel(2).copy(name = "الزمالك"), channel(3).copy(name = "CNN HD"))
        whenever(preferences.lastActiveProviderId).thenReturn(flowOf(1L))
        whenever(favorites.getFavorites(1L, ContentType.LIVE)).thenReturn(flowOf(emptyList()))
        whenever(history.getRecentlyWatchedLiveByProvider(1L, 12)).thenReturn(flowOf(emptyList()))
        runBlocking { whenever(channels.getChannelPickerEntries(1L, 5L)).thenReturn(arabic.map(::entry)) }
        runBlocking { whenever(channels.getChannelPickerEntries(1L, 6L)).thenReturn(listOf(entry(channel(9)))) }
        val viewModel = createViewModel()
        dispatcher.scheduler.runCurrent()
        viewModel.selectPickerCategory(Category(id = 5L, name = "Sports"))
        dispatcher.scheduler.runCurrent()
        fun found() = viewModel.uiState.value.pickerState.filteredChannels.map { it.id }

        viewModel.updatePickerSearch("الاهلي")
        assertThat(viewModel.uiState.value.pickerState.searchQuery).isEqualTo("الاهلي")
        dispatcher.scheduler.runCurrent()
        assertThat(found()).containsExactly(1L)

        viewModel.updatePickerSearch("cnn")
        dispatcher.scheduler.runCurrent()
        assertThat(found()).containsExactly(3L)

        viewModel.updatePickerSearch("الزمالك")
        viewModel.selectPickerCategory(Category(id = 6L, name = "News"))
        dispatcher.scheduler.runCurrent()
        assertThat(found()).containsExactly(9L)

        viewModel.updatePickerSearch("zzz")
        dispatcher.scheduler.runCurrent()
        assertThat(found()).isEmpty()
        assertThat(viewModel.pickerSearch).isNotNull()

        viewModel.updatePickerSearch("")
        assertThat(found()).containsExactly(9L)
        assertThat(viewModel.pickerSearch).isNull()

        viewModel.updatePickerSearch("zzz")
        viewModel.resetPicker()
        dispatcher.scheduler.runCurrent()
        assertThat(viewModel.pickerSearch).isNull()
        assertThat(found()).isEmpty()
        clear(viewModel)
    }

    private fun channel(id: Long) = Channel(
        id = id,
        name = "Channel $id",
        streamUrl = "https://example.test/$id.m3u8"
    )

    private fun attachEngine(viewModel: MultiViewViewModel, slotIndex: Int, engine: PlayerEngine) {
        val field = MultiViewViewModel::class.java.getDeclaredField("playerEngines")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val engines = field.get(viewModel) as MutableMap<Int, PlayerEngine>
        engines[slotIndex] = engine
    }

    private fun clear(viewModel: ViewModel) {
        val clearMethod = ViewModel::class.java.declaredMethods.first { method ->
            method.parameterCount == 0 && method.name.startsWith("clear")
        }
        clearMethod.isAccessible = true
        clearMethod.invoke(viewModel)
    }
}
