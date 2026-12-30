package com.streamvault.feature.playback.multiview

import android.util.Log
import android.app.ActivityManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.util.SearchableList
import com.streamvault.player.applyLivePlaybackQualityLimits
import com.streamvault.player.di.AuxiliaryPlayerEngine
import com.streamvault.domain.playback.associateByAnyRawId
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LiveWatchSample
import com.streamvault.domain.model.liveWatchTargetOrNull
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.playback.player.resolvePlaybackErrorMessage
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.repository.ChannelPickerEntry
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.UnlockParentalCategory
import com.streamvault.domain.usecase.UnlockParentalCategoryCommand
import com.streamvault.domain.settings.PlayerPreferences
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.isPlayerChannelLocked
import com.streamvault.feature.playback.player.parentalPinLockoutMinutes
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerError
import com.streamvault.player.audio.PlayerAudioFocusController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Provider
import kotlinx.coroutines.withContext

@HiltViewModel
class MultiViewViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val multiViewManager: MultiViewManager,
    @AuxiliaryPlayerEngine
    private val playerEngineProvider: Provider<PlayerEngine>,
    private val preferencesRepository: PlayerPreferences,
    private val channelRepository: ChannelRepository,
    private val favoriteRepository: FavoriteRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val parentalControlManager: ParentalControlManager,
    private val unlockParentalCategory: UnlockParentalCategory,
    private val hardwareDecoderCapacity: HardwareDecoderCapacity,
    private val downloadManager: DownloadManager,
    private val recordingManager: RecordingManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(MultiViewUiState())
    val uiState: StateFlow<MultiViewUiState> = _uiState.asStateFlow()
    
    /** Dispatcher for searching a long channel list off the main thread. */
    internal var computeDispatcher: CoroutineDispatcher = Dispatchers.Default
    internal var pickerSearch: SearchableList<ChannelPickerEntry>? = null
        private set
    private var borderHideJob: kotlinx.coroutines.Job? = null
    private var telemetryJob: kotlinx.coroutines.Job? = null
    private var pickerSearchJob: kotlinx.coroutines.Job? = null
    private var pinnedAudioSlotIndex: Int? = null
    private val detectedTier: DevicePerformanceTier by lazy { detectDeviceTier() }
    /** Concurrent hardware decoders the device supports; computed once. */
    private val decoderSlotCap: Int by lazy { hardwareDecoderCapacity.maxConcurrentDecoders() }
    private val powerManager: PowerManager? by lazy { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    private var thermalStatus: MultiViewThermalStatus = readThermalStatus()
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var runtimeActiveSlotLimit: Int = MultiViewManager.MAX_SLOTS
    /** Connection caps of the providers whose channels are in the tiles (Xtream only), by provider id. */
    private var providerConnectionLimits: Map<Long, Int> = emptyMap()
    /** Connections running recordings hold on those providers. A tile never shares one with a recording. */
    private var providerRecordingConnections: Map<Long, Int> = emptyMap()
    private var sustainedStressSamples: Int = 0
    private var stableSamples: Int = 0
    private var lastPolicyAdjustmentAt: Long = 0L
    private val lastDroppedFramesBySlot = mutableMapOf<Int, Int>()
    private val slotStartupJobs = mutableMapOf<Int, kotlinx.coroutines.Job>()
    private val slotErrorJobs = mutableMapOf<Int, kotlinx.coroutines.Job>()
    private val lastSlotErrors = mutableMapOf<Int, PlayerError?>()
    /** Channel id of each tile whose playback failed and has not recovered, also while it is held back. */
    private val failedTileChannels = mutableMapOf<Int, Long>()
    private val slotGenerations = mutableMapOf<Int, Long>()
    private var slotInitVersion: Long = 0L
    private var initJob: kotlinx.coroutines.Job? = null
    private val liveUsageOwner = "multiview:${java.util.UUID.randomUUID()}"
    private var playbackSessionActive: Boolean = false
    private var holdingDownloads = false
    private var currentProviderId: Long? = null
    private var lastPerformanceMode: MultiViewPerformanceMode? = null

    /** Flow of the current 4 slot channels from the manager */
    val slotsFlow = multiViewManager.slots

    private val playerEngines = mutableMapOf<Int, PlayerEngine>()

    /** One audio focus for the whole screen; the tiles' own engines bypass theirs. */
    private val audioFocusController: PlayerAudioFocusController? by lazy {
        if (context.getSystemService(Context.AUDIO_SERVICE) !is AudioManager) return@lazy null
        PlayerAudioFocusController(
            context = context,
            applyVolume = { volume ->
                focusVolume = volume
                applyFocusAudio(_uiState.value.focusedSlotIndex)
            },
            setPlayWhenReady = { allowed ->
                focusSilenced = !allowed
                applyFocusAudio(_uiState.value.focusedSlotIndex)
            }
        )
    }
    private var audioFocusRequested = false
    /** Volume of the audible tile under the current focus: lower while another app asks to duck. */
    private var focusVolume = 1f
    /** Another app or a call has the focus, so no tile is heard. Live tiles keep playing. */
    private var focusSilenced = false

    init {
        viewModelScope.launch {
            combine(
                preferencesRepository.playerAudioVideoSyncEnabled,
                preferencesRepository.playerAudioVideoOffsetMs
            ) { _, _ -> Unit }.collect {
                applyAudioVideoOffsetsToActiveEngines()
            }
        }
        viewModelScope.launch {
            combine(
                preferencesRepository.getMultiViewPreset(0),
                preferencesRepository.getMultiViewPreset(1),
                preferencesRepository.getMultiViewPreset(2),
                preferencesRepository.multiViewPerformanceMode,
                preferencesRepository.multiViewCenterTwoSlotLayout
            ) { preset1, preset2, preset3, performanceMode, centerTwoSlotLayout ->
                Triple(listOf(preset1, preset2, preset3), performanceMode, centerTwoSlotLayout)
            }.collect { presets ->
                val presetList = presets.first
                val mode = presets.second
                    ?.let { saved -> MultiViewPerformanceMode.entries.firstOrNull { it.name == saved } }
                    ?: MultiViewPerformanceMode.AUTO
                val policy = resolvePolicy(mode, detectedTier)
                // A mode already applied synchronously by setPerformanceMode() is not "changed"
                // here, so the tiles are restarted once, not twice.
                val modeChanged = applyPerformanceModeLocally(mode, policy)
                _uiState.value = _uiState.value.copy(
                    centerTwoSlotLayout = presets.third,
                    presets = presetList.mapIndexed { index, ids ->
                        MultiViewPresetUiModel(
                            index = index,
                            isPopulated = ids.isNotEmpty(),
                            channelCount = ids.size
                        )
                    },
                    pinnedAudioSlotIndex = pinnedAudioSlotIndex,
                    performancePolicy = policy,
                    telemetry = _uiState.value.telemetry.copy(
                        activeSlotLimit = runtimeActiveSlotLimit,
                        thermalStatus = thermalStatus,
                        recommendation = buildTelemetryRecommendation(
                            activeSlotLimit = runtimeActiveSlotLimit,
                            thermalStatus = thermalStatus,
                            isLowMemory = false,
                            sustainedLoadScore = 0,
                            policy = policy
                        )
                    )
                )
                if (modeChanged) restartPlaybackIfActive()
            }
        }

        viewModelScope.launch {
            // The cap belongs to the provider of each tile's channel (combined profiles mix
            // providers), not to the app's active provider.
            combine(
                multiViewManager.slots,
                preferencesRepository.multiViewRespectProviderConnectionLimit,
                // Only which recordings are running matters; progress writes re-emit the list.
                recordingManager.observeRecordingItems().map { items ->
                    items.filter { it.status == RecordingStatus.RECORDING }.map { it.id }.toSet()
                }.distinctUntilChanged()
            ) { slotChannels, respectProviderLimit, runningRecordings ->
                val providerIds = if (!respectProviderLimit) {
                    emptyList()
                } else {
                    slotChannels.mapNotNull { channel -> channel?.providerId?.takeIf { it > 0L } }.distinct()
                }
                providerIds to runningRecordings
            }.distinctUntilChanged().collectLatest { (providerIds, _) ->
                val nextLimits = buildMap<Long, Int> {
                    providerIds.forEach { providerId ->
                        providerRepository.getProvider(providerId)
                            ?.let(::splitScreenConnectionLimit)
                            ?.let { put(providerId, it) }
                    }
                }
                val nextRecordings = nextLimits.keys.associateWith { providerId ->
                    recordingManager.getActiveRecordingConnections(providerId).size
                }.filterValues { it > 0 }
                if (providerConnectionLimits != nextLimits || providerRecordingConnections != nextRecordings) {
                    providerConnectionLimits = nextLimits
                    providerRecordingConnections = nextRecordings
                    if (multiViewManager.hasAnyChannel) {
                        restartPlaybackIfActive()
                    }
                }
            }
        }

        viewModelScope.launch {
            preferencesRepository.parentalControlLevel.collect { level ->
                _uiState.value = _uiState.value.copy(parentalControlLevel = level)
            }
        }

        registerThermalListener()
        observeReplacementCandidates()
    }

    suspend fun verifyPin(pin: String): MultiViewPinResult {
        val accepted = preferencesRepository.verifyParentalPin(pin)
        if (accepted) return MultiViewPinResult.Accepted
        return multiViewPinRejection(
            hasPin = preferencesRepository.hasParentalPin.first(),
            lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
        )
    }

    fun unlockPickerCategory(categoryId: Long) {
        val providerId = currentProviderId ?: return
        parentalControlManager.unlockCategory(providerId, categoryId)
    }

    fun isPickerChannelLocked(entry: ChannelPickerEntry): Boolean =
        isPlayerChannelLocked(
            channel = Channel(
                id = entry.id,
                name = entry.name,
                providerId = entry.providerId,
                categoryId = entry.categoryId,
                isAdult = entry.isAdult,
                isUserProtected = entry.isUserProtected
            ),
            categories = _uiState.value.pickerState.categories,
            activeCategory = null,
            parentalControlLevel = _uiState.value.parentalControlLevel,
            unlockedCategoryIds = unlockedCategoryIds(),
            unlockedChannelIds = emptySet()
        ) && !parentalControlManager.isChannelUnlocked(entry.providerId, entry.id)

    fun unlockPickerChannel(entry: ChannelPickerEntry) {
        parentalControlManager.unlockChannel(entry.providerId, entry.id)
    }

    fun releasePlayersForBackground() {
        initJob?.cancel()
        reportLiveUsage(stop = true)
        playbackSessionActive = false
        telemetryJob?.cancel()
        telemetryJob = null
        releaseActivePlayers()
        updateDownloadHold()
    }

    /** "Pause downloads while playing" counts the tiles as playback. */
    private fun updateDownloadHold() {
        val streaming = playbackSessionActive && _uiState.value.slots.withIndex().any { (index, slot) ->
            multiViewManager.slots.value.getOrNull(index) != null && slot.performanceBlockedReason == null
        }
        if (streaming == holdingDownloads) return
        holdingDownloads = streaming
        downloadManager.setMultiViewStreaming(streaming)
    }

    /** Called when MultiViewScreen is opened — spins up player engines for occupied slots */
    fun initSlots() {
        // Stays off until locked tiles are gone, so nothing else starts them in the meantime.
        playbackSessionActive = false
        initJob?.cancel()
        val initVersion = ++slotInitVersion
        telemetryJob?.cancel()
        cancelSlotStartupJobs()
        cancelSlotErrorJobs()
        releaseActivePlayers()
        lastDroppedFramesBySlot.clear()
        failedTileChannels.clear()
        initJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            clearLockedTiles()
            if (initVersion == slotInitVersion) startPlannedSlots(initVersion)
        }
    }

    private fun startPlannedSlots(initVersion: Long) {
        playbackSessionActive = true
        normalizeCenteredTwoSlotLayoutIfNeeded()
        val slots = buildPlannedSlots()
        publishSlots(slots)

        // Start all occupied engines
        slots.forEachIndexed { index, slot ->
            if (!slot.isEmpty) {
                if (slot.performanceBlockedReason != null) {
                    updateSlot(index) { it.copy(isLoading = false, playerEngine = null) }
                    return@forEachIndexed
                }
                startSlotEngine(
                    index = index,
                    slot = slot,
                    initVersion = initVersion,
                    startupDelayMs = index * _uiState.value.performancePolicy.startupDelayMs
                )
            }
        }

        applyFocusAudio(0)
        showSelectionBorderTemporarily()
        startTelemetryMonitoring()
    }

    /** Empties the tiles whose channel would need the PIN, for example after the app relocked. */
    private suspend fun clearLockedTiles() {
        val channels = multiViewManager.slots.value.filterNotNull()
        if (channels.isEmpty()) return
        val allowedIds = withoutLockedChannels(channels).mapTo(mutableSetOf()) { it.id }
        multiViewManager.slots.value.forEachIndexed { index, channel ->
            if (channel != null && channel.id !in allowedIds) {
                multiViewManager.clearSlot(index)
                if (pinnedAudioSlotIndex == index) pinnedAudioSlotIndex = null
            }
        }
    }

    /** The tiles the manager holds, each marked active or held back (device policy or provider cap). */
    private fun buildPlannedSlots(): List<MultiViewSlot> {
        val channels = multiViewManager.slots.value
        val admissions = planMultiViewSlotAdmission(
            channels = channels,
            deviceActiveSlotLimit = deviceActiveSlotLimit(),
            providerConnectionLimits = providerConnectionLimits,
            providerRecordingConnections = providerRecordingConnections,
            failedSlots = channels.indices.filterTo(mutableSetOf()) { index ->
                channels[index] != null && failedTileChannels[index] == channels[index]?.id
            }
        )
        return channels.mapIndexed { index, channel ->
            if (channel != null) {
                val performanceBlockedReason = when (val admission = admissions[index]) {
                    MultiViewSlotAdmission.Active, null -> null
                    is MultiViewSlotAdmission.HeldByProvider ->
                        context.getString(R.string.multiview_held_provider_limit, admission.limit)
                    is MultiViewSlotAdmission.HeldByRecording ->
                        context.getString(R.string.multiview_held_recording, admission.limit)
                    MultiViewSlotAdmission.HeldByDevice ->
                        context.getString(
                            R.string.multiview_held_device_policy,
                            policyModeLabel(_uiState.value.performancePolicy.mode)
                        )
                }
                MultiViewSlot(
                    index = index,
                    channel = channel,
                    streamUrl = channel.streamUrl,
                    title = channel.name,
                    isLoading = performanceBlockedReason == null,
                    isAudioPinned = pinnedAudioSlotIndex == index,
                    performanceBlockedReason = performanceBlockedReason
                )
            } else {
                MultiViewSlot(index = index)
            }
        }
    }

    private fun deviceActiveSlotLimit(): Int = runtimeActiveSlotLimit
        .coerceAtLeast(1)
        .coerceAtMost(_uiState.value.performancePolicy.maxActiveSlots)

    private fun publishSlots(slots: List<MultiViewSlot>) {
        val activeSlotLimit = deviceActiveSlotLimit()
        _uiState.value = _uiState.value.copy(
            slots = slots,
            pinnedAudioSlotIndex = pinnedAudioSlotIndex,
            telemetry = _uiState.value.telemetry.copy(
                activeSlotLimit = activeSlotLimit,
                activeSlots = slots.count { !it.isEmpty && it.performanceBlockedReason == null },
                standbySlots = slots.count { !it.isEmpty && it.performanceBlockedReason != null },
                throttledReason = _uiState.value.telemetry.throttledReason,
                thermalStatus = thermalStatus,
                recommendation = buildTelemetryRecommendation(
                    activeSlotLimit = activeSlotLimit,
                    thermalStatus = thermalStatus,
                    isLowMemory = false,
                    sustainedLoadScore = _uiState.value.telemetry.sustainedLoadScore,
                    policy = _uiState.value.performancePolicy
                )
            )
        )
        updateDownloadHold()
    }

    /**
     * Applies a tile edit or a limit change without touching tiles that keep their channel and
     * their active or standby state. Only changed tiles stop or start, so the others keep playing.
     */
    private fun reconcileSlots() {
        normalizeCenteredTwoSlotLayoutIfNeeded()
        val previous = _uiState.value.slots
        val planned = buildPlannedSlots()
        val slotsToStart = mutableListOf<Int>()
        val merged = planned.map { slot ->
            val old = previous.getOrNull(slot.index)
            val wantsEngine = !slot.isEmpty && slot.performanceBlockedReason == null
            val sameChannel = old != null && !old.isEmpty && !slot.isEmpty &&
                old.channel?.id == slot.channel?.id && old.streamUrl == slot.streamUrl
            val oldWasActive = old != null && old.performanceBlockedReason == null
            val oldIsRunning = playerEngines.containsKey(slot.index) ||
                slotStartupJobs.containsKey(slot.index) ||
                old?.hasError == true
            if (old != null && sameChannel && wantsEngine && oldWasActive && oldIsRunning) {
                old.copy(isAudioPinned = slot.isAudioPinned)
            } else if (old != null && sameChannel && !wantsEngine && !oldWasActive) {
                old.copy(
                    isAudioPinned = slot.isAudioPinned,
                    performanceBlockedReason = slot.performanceBlockedReason
                )
            } else {
                stopSlotEngine(slot.index)
                if (wantsEngine) {
                    slotsToStart += slot.index
                    slot
                } else {
                    slot.copy(isLoading = false, playerEngine = null)
                }
            }
        }
        publishSlots(merged)
        val startupDelayMs = _uiState.value.performancePolicy.startupDelayMs
        slotsToStart.forEachIndexed { order, index ->
            startSlotEngine(
                index = index,
                slot = merged[index],
                initVersion = slotInitVersion,
                startupDelayMs = order * startupDelayMs
            )
        }
        applyFocusAudio(_uiState.value.focusedSlotIndex)
    }

    /** Stops one tile's engine and invalidates its pending startup; the other tiles are untouched. */
    private fun stopSlotEngine(index: Int) {
        slotStartupJobs.remove(index)?.cancel()
        slotErrorJobs.remove(index)?.cancel()
        slotGenerations[index] = slotGenerations.getOrDefault(index, 0L) + 1L
        lastDroppedFramesBySlot.remove(index)
        playerEngines.remove(index)?.let { engine ->
            runCatching { engine.stop() }
            runCatching { engine.setVolume(0f) }
            runCatching { engine.release() }
        }
    }

    private fun startSlotEngine(index: Int, slot: MultiViewSlot, initVersion: Long, startupDelayMs: Long) {
        val slotGen = slotGenerations.getOrDefault(index, 0L)
        val startupJob = viewModelScope.launch {
            kotlinx.coroutines.delay(startupDelayMs)
            if (initVersion != slotInitVersion) return@launch
            var localEngine: PlayerEngine? = null
            var enginePublished = false
            try {
                if (slotGen != slotGenerations.getOrDefault(index, 0L)) return@launch
                localEngine = playerEngineProvider.get()
                // Cap each multi-view slot to 720p so slots don't compete for 4K bandwidth
                localEngine.setResolutionConstrainedForMultiView(true)
                localEngine.setAudioFocusBypassed(true)
                localEngine.setMediaSessionEnabled(false)
                localEngine.setForceStereoAudio(preferencesRepository.playerForceStereoAudio.first())
                if (initVersion != slotInitVersion || slotGen != slotGenerations.getOrDefault(index, 0L)) {
                    return@launch
                }
                observeSlotErrors(index, localEngine, initVersion)

                val channel = slot.channel
                    ?: throw IllegalStateException("Missing channel for slot ${slot.index}")
                val avSyncEnabled = preferencesRepository.playerAudioVideoSyncEnabled.first()
                localEngine.setAudioVideoSyncEnabled(avSyncEnabled)
                localEngine.setAudioVideoOffsetMs(
                    if (avSyncEnabled) effectiveAudioVideoOffsetForChannel(channel.id) else 0
                )
                localEngine.setFastRetryOnTransientFailures(
                    preferencesRepository.playerFastRetryOnTransientFailures.first()
                )
                localEngine.applyLivePlaybackQualityLimits(preferencesRepository, channel)
                localEngine.setPlaybackBufferMode(preferencesRepository.playerPlaybackBufferMode.first())
                val streamInfo = when (val result = channelRepository.getStreamInfo(channel)) {
                    is Result.Success -> result.data
                    is Result.Error -> throw IllegalStateException(result.message)
                    Result.Loading -> throw IllegalStateException("Stream info still loading for ${slot.title}")
                }

                if (initVersion != slotInitVersion || slotGen != slotGenerations.getOrDefault(index, 0L)) {
                    return@launch
                }
                localEngine.prepare(streamInfo)
                localEngine.play()

                // Success: publish engine
                playerEngines[index] = localEngine
                enginePublished = true
                if (!audioFocusRequested) requestAudioFocus()

                // Copy the engine into the slot UI state as well
                updateSlot(index) {
                    it.copy(
                        isLoading = false,
                        hasError = false,
                        errorMessage = null,
                        playerEngine = localEngine
                    )
                }

                // Re-apply audio to make sure the focused one is audible
                applyFocusAudio(_uiState.value.focusedSlotIndex)
            } catch (e: Exception) {
                val isCancellation = e is kotlinx.coroutines.CancellationException
                if (!isCancellation) {
                    slotErrorJobs.remove(index)?.cancel()
                    // Only the type is logged: the message can contain the stream address.
                    runCatching { Log.w("MultiViewViewModel", "Tile $index failed to start: ${e.javaClass.simpleName}") }
                    if (initVersion == slotInitVersion && slotGen == slotGenerations.getOrDefault(index, 0L)) {
                        slot.channel?.let { failedTileChannels[index] = it.id }
                        updateSlot(index) {
                            it.copy(
                                isLoading = false,
                                hasError = true,
                                // The tile's own title says the stream failed, in the app's language.
                                errorMessage = null,
                                playerEngine = null
                            )
                        }
                    }
                }
                if (isCancellation) throw e
            } finally {
                if (!enginePublished) {
                    runCatching { localEngine?.stop() }
                    runCatching { localEngine?.release() }
                }
                // A replacement startup for this tile may already be registered; keep it.
                if (slotStartupJobs[index] === coroutineContext[kotlinx.coroutines.Job]) {
                    slotStartupJobs.remove(index)
                }
            }
        }
        slotStartupJobs[index] = startupJob
    }

    fun setFocus(slotIndex: Int) {
        reclaimAudioFocus()
        if (_uiState.value.focusedSlotIndex != slotIndex) {
            reportLiveUsage()
            _uiState.value = _uiState.value.copy(focusedSlotIndex = slotIndex)
            applyFocusAudio(slotIndex)
            showSelectionBorderTemporarily()
        }
    }

    private fun showSelectionBorderTemporarily() {
        borderHideJob?.cancel()
        _uiState.value = _uiState.value.copy(showSelectionBorder = true)
        borderHideJob = viewModelScope.launch {
            kotlinx.coroutines.delay(3000)
            _uiState.value = _uiState.value.copy(showSelectionBorder = false)
        }
    }

    private fun applyFocusAudio(focusedIndex: Int) {
        val audibleIndex = pinnedAudioSlotIndex
            ?.takeIf { playerEngines.containsKey(it) }
            ?: focusedIndex
        val audibleVolume = if (focusSilenced) 0f else focusVolume
        playerEngines.forEach { (index, engine) ->
            if (index == audibleIndex) engine.setVolume(audibleVolume) else engine.setVolume(0f)
        }
        reportLiveUsage()
    }

    internal fun requestAudioFocus() {
        val controller = audioFocusController ?: return
        audioFocusRequested = true
        focusSilenced = !controller.requestAudioFocusIfNeeded()
    }

    /** Takes the focus back when the viewer acts on the screen after another app took it. */
    private fun reclaimAudioFocus() {
        if (!focusSilenced) return
        requestAudioFocus()
        applyFocusAudio(_uiState.value.focusedSlotIndex)
    }

    private fun releaseAudioFocus() {
        if (!audioFocusRequested) return
        audioFocusController?.onPauseOrStop()
        audioFocusRequested = false
        focusSilenced = false
        focusVolume = 1f
    }

    /** Assign a channel to a specific slot (0–3). Called from dialog or AddToGroupDialog. */
    fun assignChannelToSlot(slotIndex: Int, channel: Channel) {
        multiViewManager.setChannel(slotIndex, channel)
        normalizeCenteredTwoSlotLayoutIfNeeded()
    }

    /** Clear a specific slot */
    fun clearSlot(slotIndex: Int) {
        reportLiveUsage()
        slotStartupJobs.remove(slotIndex)?.cancel()
        slotErrorJobs.remove(slotIndex)?.cancel()
        slotGenerations[slotIndex] = (slotGenerations.getOrDefault(slotIndex, 0L) + 1L)
        if (playbackSessionActive) {
            playerEngines.remove(slotIndex)?.let { engine ->
                runCatching { engine.stop() }
                runCatching { engine.release() }
            }
            updateSlot(slotIndex) { it.copy(isLoading = false, playerEngine = null) }
        }
        multiViewManager.clearSlot(slotIndex)
        if (playerEngines.isEmpty()) releaseAudioFocus()
        if (pinnedAudioSlotIndex == slotIndex) {
            pinnedAudioSlotIndex = null
        }
        _uiState.value = _uiState.value.copy(pinnedAudioSlotIndex = pinnedAudioSlotIndex)
        reportLiveUsage()
        updateDownloadHold()
    }

    /** Clear all slots */
    fun clearAll() {
        reportLiveUsage(stop = true)
        cancelSlotStartupJobs()
        multiViewManager.clearAll()
        pinnedAudioSlotIndex = null
        _uiState.value = _uiState.value.copy(pinnedAudioSlotIndex = null)
        updateDownloadHold()
    }

    /** Starts the focused tile's failed playback again. */
    fun retryFocusedSlot() {
        if (clearSlotFailure(_uiState.value.focusedSlotIndex)) restartPlaybackIfActive()
    }

    /** Drops a failed tile's engine and error so the next reconcile starts it afresh. */
    private fun clearSlotFailure(index: Int): Boolean {
        if (_uiState.value.slots.getOrNull(index)?.hasError != true) return false
        failedTileChannels.remove(index)
        stopSlotEngine(index)
        updateSlot(index) { it.copy(hasError = false, errorMessage = null, playerEngine = null) }
        return true
    }

    fun replaceFocusedSlot(channel: Channel) {
        val slotIndex = _uiState.value.focusedSlotIndex
        // Read now: closing the picker right after this drops its category unlock.
        val unlockedIds = unlockedCategoryIds()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            placeInSlot(slotIndex, channel, unlockedIds)
        }
    }

    fun replaceFocusedSlot(entry: ChannelPickerEntry) {
        val slotIndex = _uiState.value.focusedSlotIndex
        // Read now: closing the picker right after this drops its category unlock.
        val unlockedIds = unlockedCategoryIds()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val channel = channelRepository.getPickedChannel(entry) ?: return@launch
            placeInSlot(slotIndex, channel, unlockedIds)
        }
    }

    private suspend fun placeInSlot(slotIndex: Int, channel: Channel, unlockedIds: Set<Long>) {
        if (withoutLockedChannels(listOf(channel), unlockedIds).isEmpty()) return
        multiViewManager.setChannel(slotIndex, channel)
        // Picking the failed channel again is a retry.
        clearSlotFailure(slotIndex)
        restartPlaybackIfActive()
    }

    fun removeFocusedSlot() {
        clearSlot(_uiState.value.focusedSlotIndex)
        restartPlaybackIfActive()
    }

    fun pinAudioToFocusedSlot() {
        val focusedIndex = _uiState.value.focusedSlotIndex
        if (!playerEngines.containsKey(focusedIndex)) return  // Cannot pin audio to a slot without an active engine
        reclaimAudioFocus()
        reportLiveUsage()
        pinnedAudioSlotIndex = focusedIndex
        _uiState.value = _uiState.value.copy(
            pinnedAudioSlotIndex = pinnedAudioSlotIndex,
            slots = _uiState.value.slots.mapIndexed { index, slot -> slot.copy(isAudioPinned = index == pinnedAudioSlotIndex) }
        )
        applyFocusAudio(focusedIndex)
    }

    fun clearPinnedAudio() {
        reclaimAudioFocus()
        reportLiveUsage()
        pinnedAudioSlotIndex = null
        _uiState.value = _uiState.value.copy(
            pinnedAudioSlotIndex = null,
            slots = _uiState.value.slots.map { it.copy(isAudioPinned = false) }
        )
        applyFocusAudio(_uiState.value.focusedSlotIndex)
    }

    fun saveCurrentAsPreset(presetIndex: Int) {
        viewModelScope.launch {
            // Save as a fixed-size list (one entry per slot); 0L marks an empty slot so positions are preserved.
            val channelIds = multiViewManager.slots.value.map { it?.id ?: 0L }
            preferencesRepository.setMultiViewPreset(presetIndex, channelIds)
        }
    }

    fun setPerformanceMode(mode: MultiViewPerformanceMode) {
        viewModelScope.launch {
            preferencesRepository.setMultiViewPerformanceMode(mode.name)
            // Apply the new policy now so the restart below does not run with the old one; the
            // preference collector then sees no change and does not restart a second time.
            val policy = resolvePolicy(mode, detectedTier)
            if (applyPerformanceModeLocally(mode, policy)) {
                _uiState.value = _uiState.value.copy(
                    performancePolicy = policy,
                    telemetry = _uiState.value.telemetry.copy(activeSlotLimit = runtimeActiveSlotLimit)
                )
                restartPlaybackIfActive()
            }
        }
    }

    /** Records [mode] and recomputes the runtime slot limit. Returns true when the mode changed. */
    private fun applyPerformanceModeLocally(
        mode: MultiViewPerformanceMode,
        policy: MultiViewPerformancePolicyUiModel
    ): Boolean {
        val modeChanged = lastPerformanceMode != null && lastPerformanceMode != mode
        lastPerformanceMode = mode
        runtimeActiveSlotLimit = if (modeChanged &&
            thermalStatus != MultiViewThermalStatus.SEVERE &&
            thermalStatus != MultiViewThermalStatus.CRITICAL
        ) {
            policy.maxActiveSlots
        } else {
            runtimeActiveSlotLimit.coerceAtLeast(1).coerceAtMost(policy.maxActiveSlots)
        }
        return modeChanged
    }

    fun loadPreset(presetIndex: Int) {
        viewModelScope.launch {
            val channelIds = preferencesRepository.getMultiViewPreset(presetIndex).first()
            if (channelIds.isEmpty() || channelIds.all { it <= 0L }) return@launch
            val validIds = channelIds.filter { it > 0L }
            // Presets store raw channel ids, so a saved tile can point at a channel that is now locked.
            val channels = withoutLockedChannels(channelRepository.getChannelsByIds(validIds).first())
                .associateByAnyRawId()
            // Rebuild a fixed-size plan preserving slot positions; 0L entries become empty slots.
            val plan: List<com.streamvault.domain.model.Channel?> = List(MultiViewManager.MAX_SLOTS) { index ->
                val id = channelIds.getOrNull(index) ?: 0L
                if (id > 0L) channels[id] else null
            }
            multiViewManager.setSlots(plan)
            restartPlaybackIfActive()
        }
    }

    /**
     * The channels that may play without asking for the PIN. Same lock rule as the player; a
     * protected channel let through here stays allowed until the app relocks.
     */
    private suspend fun withoutLockedChannels(
        channels: List<Channel>,
        unlockedIds: Set<Long>? = null
    ): List<Channel> {
        val level = preferencesRepository.parentalControlLevel.first()
        if (level <= 0) return channels
        val unlockedCategoryIds = unlockedIds ?: unlockedCategoryIds()
        val categoriesByProvider = channels.map { it.providerId }.filter { it > 0L }.distinct()
            .associateWith { providerId -> channelRepository.getCategoriesSnapshot(providerId) }
        return channels.filter { channel ->
            fun lockedWith(unlocked: Set<Long>) = isPlayerChannelLocked(
                channel = channel,
                categories = categoriesByProvider[channel.providerId].orEmpty(),
                activeCategory = null,
                parentalControlLevel = 1,
                unlockedCategoryIds = unlocked,
                unlockedChannelIds = emptySet()
            )
            if (!lockedWith(emptySet())) return@filter true
            // Level 3 hides protected content, so no unlock applies there.
            val allowed = level < 3 && (
                parentalControlManager.isChannelUnlocked(channel.providerId, channel.id) ||
                    !lockedWith(unlockedCategoryIds)
                )
            if (allowed) parentalControlManager.unlockChannel(channel.providerId, channel.id)
            allowed
        }
    }

    private fun unlockedCategoryIds(): Set<Long> =
        parentalControlManager.unlockedCategoriesByProvider.value.values
            .flatMap { ids -> ids.map { kotlin.math.abs(it) } }
            .toSet()

    fun isQueued(channelId: Long): Boolean = multiViewManager.isQueued(channelId)

    fun normalizeCenteredTwoSlotLayoutIfNeeded() {
        if (!_uiState.value.centerTwoSlotLayout) return
        val current = multiViewManager.slots.value
        val normalized = buildCenteredTwoSlotPlan(current)
        if (normalized == current) return
        multiViewManager.setSlots(normalized)
        if (pinnedAudioSlotIndex != null && normalized.getOrNull(pinnedAudioSlotIndex ?: -1) == null) {
            pinnedAudioSlotIndex = null
            _uiState.value = _uiState.value.copy(pinnedAudioSlotIndex = null)
        }
    }

    private fun updateSlot(index: Int, transform: (MultiViewSlot) -> MultiViewSlot) {
        val updated = _uiState.value.slots.toMutableList()
        if (index < updated.size) {
            updated[index] = transform(updated[index])
            _uiState.value = _uiState.value.copy(slots = updated)
        }
    }

    private fun restartPlaybackIfActive() {
        if (playbackSessionActive) {
            reconcileSlots()
        }
    }

    private fun buildCenteredTwoSlotPlan(slots: List<Channel?>): List<Channel?> {
        val firstTwoPopulated = slots.filterNotNull().take(2)
        return List(MultiViewManager.MAX_SLOTS) { index ->
            firstTwoPopulated.getOrNull(index)
        }
    }

    private fun releaseActivePlayers() {
        reportLiveUsage(stop = true)
        cancelSlotStartupJobs()
        cancelSlotErrorJobs()
        playerEngines.values.forEach { engine ->
            runCatching { engine.stop() }
            runCatching { engine.setVolume(0f) }
            runCatching { engine.release() }
        }
        playerEngines.clear()
        releaseAudioFocus()
        _uiState.value = _uiState.value.copy(
            slots = _uiState.value.slots.map { slot ->
                if (slot.isEmpty) slot else slot.copy(isLoading = false, playerEngine = null)
            }
        )
    }

    fun openReplacementPicker() {
        val providerId = currentProviderId ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                pickerState = MultiViewPickerState(isLoading = true)
            )
            val categories = channelRepository.getCategoriesSnapshot(providerId)
            _uiState.value = _uiState.value.copy(
                pickerState = MultiViewPickerState(categories = categories)
            )
        }
    }

    fun selectPickerCategory(category: Category) {
        endPickerSearch()
        val providerId = currentProviderId ?: return
        parentalControlManager.retainUnlockedCategory(
            providerId = providerId,
            categoryId = category.id.takeIf { !category.isVirtual && it > 0L }
        )
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                pickerState = _uiState.value.pickerState.copy(
                    selectedCategory = category,
                    isLoading = true,
                    searchQuery = "",
                    channels = emptyList(),
                    filteredChannels = emptyList()
                )
            )
            val channels = channelRepository.getChannelPickerEntries(providerId, category.id)
            _uiState.value = _uiState.value.copy(
                pickerState = _uiState.value.pickerState.copy(
                    channels = channels,
                    filteredChannels = channels,
                    isLoading = false
                )
            )
        }
    }

    fun updatePickerSearch(query: String) {
        val channels = _uiState.value.pickerState.channels
        pickerSearchJob?.cancel()
        updatePickerState { it.copy(searchQuery = query) }
        if (query.isBlank()) {
            endPickerSearch()
            updatePickerState { it.copy(filteredChannels = channels) }
            return
        }
        val search = pickerSearch?.takeIf { it.items === channels }
            ?: SearchableList.ofNames(channels, ChannelPickerEntry::searchNames).also { pickerSearch = it }
        pickerSearchJob = viewModelScope.launch {
            val found = withContext(computeDispatcher) { search.filter(query) }
            // The picker may have moved to another category while the search ran.
            updatePickerState { if (it.channels === channels) it.copy(filteredChannels = found) else it }
        }
    }

    private fun updatePickerState(change: (MultiViewPickerState) -> MultiViewPickerState) {
        _uiState.update { it.copy(pickerState = change(it.pickerState)) }
    }

    private fun endPickerSearch() {
        pickerSearchJob?.cancel()
        pickerSearch = null
    }

    fun backToPickerCategories() {
        endPickerSearch()
        currentProviderId?.let { parentalControlManager.retainUnlockedCategory(it, null) }
        _uiState.value = _uiState.value.copy(
            pickerState = _uiState.value.pickerState.copy(
                selectedCategory = null,
                channels = emptyList(),
                filteredChannels = emptyList(),
                searchQuery = ""
            )
        )
    }

    fun resetPicker() {
        endPickerSearch()
        currentProviderId?.let { parentalControlManager.retainUnlockedCategory(it, null) }
        _uiState.value = _uiState.value.copy(pickerState = MultiViewPickerState())
    }

    private fun observeReplacementCandidates() {
        viewModelScope.launch {
            // currentProviderId stays the last active provider (picker categories and parental
            // unlock clearing are per provider); only the candidate pool widens for combined sources.
            combine(
                preferencesRepository.lastActiveProviderId,
                combinedM3uRepository.getActiveLiveSource()
            ) { providerId, source -> providerId to source }
                .collectLatest { (providerId, source) ->
                    val activeProviderId = providerId?.takeIf { it > 0L }
                    currentProviderId = activeProviderId
                    val combinedProviderIds = (source as? ActiveLiveSource.CombinedM3uSource)?.let { combined ->
                        combinedM3uRepository.getProfile(combined.profileId)
                            ?.members
                            .orEmpty()
                            .filter { it.enabled }
                            .map { it.providerId }
                            .distinct()
                    }.orEmpty()
                    val candidateProviderIds = combinedProviderIds.ifEmpty { listOfNotNull(activeProviderId) }
                    if (candidateProviderIds.isEmpty()) {
                        _uiState.value = _uiState.value.copy(replacementCandidates = emptyList())
                        return@collectLatest
                    }
                    val favoritesFlow = if (combinedProviderIds.isEmpty()) {
                        favoriteRepository.getFavorites(candidateProviderIds.first(), com.streamvault.domain.model.ContentType.LIVE)
                    } else {
                        favoriteRepository.getFavorites(candidateProviderIds, com.streamvault.domain.model.ContentType.LIVE)
                    }
                    // Channel rows only, so that films and episodes do not push channels out of the limit.
                    val historyFlow = combine(
                        candidateProviderIds.map {
                            playbackHistoryRepository.getRecentlyWatchedLiveByProvider(it, limit = 12)
                        }
                    ) { perProvider -> perProvider.flatMap { it }.sortedByDescending { it.lastWatchedAt }.take(12) }
                    combine(favoritesFlow, historyFlow) { favorites, history ->
                        val favoriteIds = favorites.map { it.contentId }
                        val historyIds = history.map { it.contentId }
                        (favoriteIds + historyIds)
                            .distinct()
                            .take(16)
                    }.collect { candidateIds ->
                        if (candidateIds.isEmpty()) {
                            _uiState.value = _uiState.value.copy(replacementCandidates = emptyList())
                        } else {
                            val channels = channelRepository.getChannelsByIds(candidateIds).first()
                            val currentSlotIds = multiViewManager.slots.value.mapNotNull { it?.id }.toSet()
                            _uiState.value = _uiState.value.copy(
                                replacementCandidates = channels.filterNot { it.id in currentSlotIds }
                            )
                        }
                    }
                }
        }
    }

    override fun onCleared() {
        super.onCleared()
        telemetryJob?.cancel()
        borderHideJob?.cancel()
        unregisterThermalListener()
        releasePlayersForBackground()
    }

    private fun cancelSlotStartupJobs() {
        slotStartupJobs.values.forEach { job -> job.cancel() }
        slotStartupJobs.clear()
    }

    private fun cancelSlotErrorJobs() {
        slotErrorJobs.values.forEach { job -> job.cancel() }
        slotErrorJobs.clear()
    }

    private fun observeSlotErrors(index: Int, engine: PlayerEngine, initVersion: Long) {
        slotErrorJobs.remove(index)?.cancel()
        lastSlotErrors.remove(index)
        slotErrorJobs[index] = viewModelScope.launch {
            combine(engine.error, engine.isPlaying, engine.playbackState) { error, _, _ -> error }.collect { error ->
                if (initVersion != slotInitVersion) return@collect
                lastSlotErrors[index] = error
                reportLiveUsage()
                val channelId = multiViewManager.slots.value.getOrNull(index)?.id
                if (error != null && channelId != null) {
                    failedTileChannels[index] = channelId
                } else {
                    failedTileChannels.remove(index)
                }
                // Text the app has no wording for is the player's own; the tile's title is enough then.
                val message = error?.let(::resolvePlaybackErrorMessage)
                    ?.takeIf { it.raw == null }
                    ?.resolve(context)
                updateSlot(index) { it.withEngineError(error, engine, message) }
            }
        }
    }

    private suspend fun effectiveAudioVideoOffsetForChannel(channelId: Long): Int {
        if (!preferencesRepository.playerAudioVideoSyncEnabled.first()) return 0
        val globalOffset = preferencesRepository.playerAudioVideoOffsetMs.first()
        if (channelId <= 0L) return globalOffset
        return preferencesRepository.observeAudioVideoOffsetForChannel(channelId).first() ?: globalOffset
    }

    private fun applyAudioVideoOffsetsToActiveEngines() {
        val slots = _uiState.value.slots
        playerEngines.forEach { (index, engine) ->
            val channelId = slots.getOrNull(index)?.channel?.id ?: return@forEach
            viewModelScope.launch {
                val enabled = preferencesRepository.playerAudioVideoSyncEnabled.first()
                engine.setAudioVideoSyncEnabled(enabled)
                engine.setAudioVideoOffsetMs(if (enabled) effectiveAudioVideoOffsetForChannel(channelId) else 0)
            }
        }
    }

    private fun detectDeviceTier(): DevicePerformanceTier {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryClass = activityManager?.memoryClass ?: 256
        val isLowRam = activityManager?.isLowRamDevice ?: false
        return when {
            isLowRam || memoryClass <= 192 -> DevicePerformanceTier.LOW
            memoryClass <= 320 -> DevicePerformanceTier.MID
            else -> DevicePerformanceTier.HIGH
        }
    }

    private fun resolvePolicy(
        mode: MultiViewPerformanceMode,
        tier: DevicePerformanceTier
    ): MultiViewPerformancePolicyUiModel {
        val (tierMaxSlots, startupDelayMs) = when (mode) {
            MultiViewPerformanceMode.AUTO -> when (tier) {
                DevicePerformanceTier.LOW -> 2 to 550L
                DevicePerformanceTier.MID -> 4 to 350L
                DevicePerformanceTier.HIGH -> 4 to 220L
            }
            MultiViewPerformanceMode.CONSERVATIVE -> when (tier) {
                DevicePerformanceTier.LOW -> 1 to 700L
                DevicePerformanceTier.MID -> 2 to 500L
                DevicePerformanceTier.HIGH -> 3 to 320L
            }
            MultiViewPerformanceMode.BALANCED -> when (tier) {
                DevicePerformanceTier.LOW -> 2 to 550L
                DevicePerformanceTier.MID -> 3 to 350L
                DevicePerformanceTier.HIGH -> 4 to 240L
            }
            MultiViewPerformanceMode.MAXIMUM -> when (tier) {
                DevicePerformanceTier.LOW -> 2 to 450L
                DevicePerformanceTier.MID -> 4 to 260L
                DevicePerformanceTier.HIGH -> 4 to 160L
            }
        }
        val maxSlots = tierMaxSlots.coerceAtMost(decoderSlotCap).coerceAtLeast(1)
        return MultiViewPerformancePolicyUiModel(
            tier = tier,
            mode = mode,
            maxActiveSlots = maxSlots,
            startupDelayMs = startupDelayMs
        )
    }

    private fun reportLiveUsage(stop: Boolean = false) {
        val state = _uiState.value
        val index = pinnedAudioSlotIndex?.takeIf { it in playerEngines } ?: state.focusedSlotIndex
        val engine = playerEngines[index]
        val target = if (stop || !playbackSessionActive || engine == null) null
            else state.slots.getOrNull(index)?.channel?.liveWatchTargetOrNull()
        val playing = target != null && engine != null && engine.isPlaying.value &&
            engine.playbackState.value == com.streamvault.player.PlaybackState.READY
        playbackHistoryRepository.sampleLiveUsage(LiveWatchSample(liveUsageOwner, target, playing,
            System.nanoTime() / 1_000_000, System.currentTimeMillis()))
    }

    private fun startTelemetryMonitoring() {
        telemetryJob?.cancel()
        telemetryJob = viewModelScope.launch {
            while (isActive) {
                reportLiveUsage()
                evaluateTelemetry()
                kotlinx.coroutines.delay(2_500)
            }
        }
    }

    private fun evaluateTelemetry() {
        val policy = _uiState.value.performancePolicy
        val engines = playerEngines.toMap()
        val memoryPressure = readMemoryPressure()
        val lowMemory = memoryPressure == MultiViewMemoryPressure.LOW
        var bufferingSlots = 0
        var errorSlots = 0
        var loadErrorSlots = 0
        var totalDroppedFrames = 0
        var droppedFramesDelta = 0

        engines.forEach { (index, engine) ->
            when (engine.playbackState.value) {
                com.streamvault.player.PlaybackState.BUFFERING -> bufferingSlots += 1
                com.streamvault.player.PlaybackState.ERROR -> {
                    errorSlots += 1
                    if (isDeviceLoadError(lastSlotErrors[index])) loadErrorSlots += 1
                }
                else -> Unit
            }

            val stats = engine.playerStats.value
            totalDroppedFrames += stats.droppedFrames
            val previousDropped = lastDroppedFramesBySlot[index] ?: stats.droppedFrames
            droppedFramesDelta += (stats.droppedFrames - previousDropped).coerceAtLeast(0)
            lastDroppedFramesBySlot[index] = stats.droppedFrames
        }

        val thermalPenalty = when (thermalStatus) {
            MultiViewThermalStatus.MODERATE -> 2
            MultiViewThermalStatus.SEVERE -> 4
            MultiViewThermalStatus.CRITICAL -> 6
            else -> 0
        }
        val loadScore = multiViewLoadScore(
            bufferingSlots = bufferingSlots,
            errorSlots = loadErrorSlots,
            droppedFramesDelta = droppedFramesDelta,
            memoryPressure = memoryPressure,
            thermalPenalty = thermalPenalty
        )

        val underStress = thermalStatus == MultiViewThermalStatus.SEVERE ||
            thermalStatus == MultiViewThermalStatus.CRITICAL ||
            loadScore >= 8 ||
            (bufferingSlots >= 2 && droppedFramesDelta >= 10) ||
            loadErrorSlots >= 2
        val stable = loadScore <= 2 &&
            !lowMemory &&
            (thermalStatus == MultiViewThermalStatus.NORMAL ||
                thermalStatus == MultiViewThermalStatus.LIGHT ||
                thermalStatus == MultiViewThermalStatus.UNKNOWN)

        when {
            underStress -> {
                sustainedStressSamples += 1
                stableSamples = 0
            }
            stable -> {
                stableSamples += 1
                sustainedStressSamples = 0
            }
            else -> {
                sustainedStressSamples = 0
                stableSamples = 0
            }
        }

        val activeSlots = _uiState.value.slots.count { !it.isEmpty && it.performanceBlockedReason == null }
        val standbySlots = _uiState.value.slots.count { !it.isEmpty && it.performanceBlockedReason != null }
        var throttledReason = _uiState.value.telemetry.throttledReason

        if (shouldThrottleDown()) {
            if (runtimeActiveSlotLimit > 1) {
                runtimeActiveSlotLimit -= 1
                throttledReason = if (thermalStatus == MultiViewThermalStatus.SEVERE || thermalStatus == MultiViewThermalStatus.CRITICAL) {
                    context.getString(R.string.multiview_throttled_thermal)
                } else {
                    context.getString(R.string.multiview_throttled_load)
                }
                lastPolicyAdjustmentAt = System.currentTimeMillis()
                _uiState.value = _uiState.value.copy(
                    telemetry = _uiState.value.telemetry.copy(throttledReason = throttledReason)
                )
                restartPlaybackIfActive()
                return
            }
        } else if (shouldRecover(policy)) {
            runtimeActiveSlotLimit = (runtimeActiveSlotLimit + 1).coerceAtMost(policy.maxActiveSlots)
            throttledReason = null
            lastPolicyAdjustmentAt = System.currentTimeMillis()
            _uiState.value = _uiState.value.copy(
                telemetry = _uiState.value.telemetry.copy(throttledReason = null)
            )
            restartPlaybackIfActive()
            return
        }

        _uiState.value = _uiState.value.copy(
            telemetry = _uiState.value.telemetry.copy(
                activeSlotLimit = runtimeActiveSlotLimit,
                activeSlots = activeSlots,
                standbySlots = standbySlots,
                bufferingSlots = bufferingSlots,
                errorSlots = errorSlots,
                droppedFramesDelta = droppedFramesDelta,
                totalDroppedFrames = totalDroppedFrames,
                sustainedLoadScore = loadScore,
                thermalStatus = thermalStatus,
                isLowMemory = lowMemory,
                throttledReason = throttledReason,
                recommendation = buildTelemetryRecommendation(
                    activeSlotLimit = runtimeActiveSlotLimit,
                    thermalStatus = thermalStatus,
                    isLowMemory = lowMemory,
                    sustainedLoadScore = loadScore,
                    policy = policy
                )
            )
        )
    }

    private fun shouldThrottleDown(): Boolean {
        val coolingDown = System.currentTimeMillis() - lastPolicyAdjustmentAt < 8_000
        if (coolingDown) return false
        if (thermalStatus == MultiViewThermalStatus.SEVERE || thermalStatus == MultiViewThermalStatus.CRITICAL) {
            return true
        }
        val activeSlots = _uiState.value.slots.count { !it.isEmpty && it.performanceBlockedReason == null }
        val loadScore = _uiState.value.telemetry.sustainedLoadScore
        return activeSlots > 2 && sustainedStressSamples >= 3 && loadScore >= 8
    }

    private fun shouldRecover(policy: MultiViewPerformancePolicyUiModel): Boolean {
        val coolingDown = System.currentTimeMillis() - lastPolicyAdjustmentAt < 6_000
        if (coolingDown) return false
        return stableSamples >= 3 &&
            runtimeActiveSlotLimit < policy.maxActiveSlots
    }

    private fun readMemoryPressure(): MultiViewMemoryPressure {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)
        return classifyMultiViewMemoryPressure(
            systemLowMemory = memoryInfo.lowMemory,
            availMemBytes = memoryInfo.availMem,
            totalMemBytes = memoryInfo.totalMem,
            systemThresholdBytes = memoryInfo.threshold
        )
    }

    private fun readThermalStatus(): MultiViewThermalStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return MultiViewThermalStatus.UNKNOWN
        val status = powerManager?.currentThermalStatus ?: return MultiViewThermalStatus.UNKNOWN
        return mapThermalStatus(status)
    }

    private fun registerThermalListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || thermalListener != null) return
        val manager = powerManager ?: return
        thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
            val newStatus = mapThermalStatus(status)
            val wasBelow = thermalStatus != MultiViewThermalStatus.SEVERE &&
                thermalStatus != MultiViewThermalStatus.CRITICAL
            thermalStatus = newStatus
            if ((newStatus == MultiViewThermalStatus.SEVERE || newStatus == MultiViewThermalStatus.CRITICAL) && wasBelow) {
                // Immediately cap admission and update UI without waiting for next telemetry tick
                runtimeActiveSlotLimit = (runtimeActiveSlotLimit - 1).coerceAtLeast(1)
                lastPolicyAdjustmentAt = System.currentTimeMillis()
                _uiState.value = _uiState.value.copy(
                    telemetry = _uiState.value.telemetry.copy(
                        thermalStatus = newStatus,
                        throttledReason = context.getString(R.string.multiview_throttled_thermal)
                    )
                )
                restartPlaybackIfActive()
            } else {
                _uiState.value = _uiState.value.copy(
                    telemetry = _uiState.value.telemetry.copy(thermalStatus = newStatus)
                )
            }
        }
        manager.addThermalStatusListener(context.mainExecutor, thermalListener!!)
    }

    private fun unregisterThermalListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val listener = thermalListener ?: return
        powerManager?.removeThermalStatusListener(listener)
        thermalListener = null
    }

    private fun mapThermalStatus(status: Int): MultiViewThermalStatus {
        return when (status) {
            PowerManager.THERMAL_STATUS_NONE -> MultiViewThermalStatus.NORMAL
            PowerManager.THERMAL_STATUS_LIGHT -> MultiViewThermalStatus.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> MultiViewThermalStatus.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> MultiViewThermalStatus.SEVERE
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> MultiViewThermalStatus.CRITICAL
            else -> MultiViewThermalStatus.UNKNOWN
        }
    }

    private fun buildTelemetryRecommendation(
        activeSlotLimit: Int,
        thermalStatus: MultiViewThermalStatus,
        isLowMemory: Boolean,
        sustainedLoadScore: Int,
        policy: MultiViewPerformancePolicyUiModel
    ): String {
        return when {
            thermalStatus == MultiViewThermalStatus.SEVERE || thermalStatus == MultiViewThermalStatus.CRITICAL ->
                context.resources.getQuantityString(R.plurals.multiview_reco_thermal, activeSlotLimit, policyModeLabel(policy.mode), activeSlotLimit)
            isLowMemory ->
                context.getString(R.string.multiview_low_memory_warning)
            sustainedLoadScore >= 8 ->
                context.getString(R.string.multiview_reco_load)
            activeSlotLimit < policy.maxActiveSlots ->
                context.getString(R.string.multiview_reco_stabilizing)
            else ->
                context.getString(R.string.multiview_reco_healthy)
        }
    }

    private fun policyModeLabel(mode: MultiViewPerformanceMode): String = context.getString(
        when (mode) {
            MultiViewPerformanceMode.AUTO -> R.string.multiview_policy_auto
            MultiViewPerformanceMode.CONSERVATIVE -> R.string.multiview_policy_conservative
            MultiViewPerformanceMode.BALANCED -> R.string.multiview_policy_balanced
            MultiViewPerformanceMode.MAXIMUM -> R.string.multiview_policy_maximum
        }
    )
}

/** The account's cap on streams at once, or null when it is not known. */
internal fun splitScreenConnectionLimit(provider: LegacyProvider): Int? = when (provider.type) {
    ProviderType.XTREAM_CODES -> provider.maxConnections.takeIf { it > 0 }
    // A portal that reports no cap is stored as 1, so only a higher number is known to be real.
    ProviderType.STALKER_PORTAL -> provider.maxConnections.takeIf { it > 1 }
    ProviderType.M3U, ProviderType.JELLYFIN -> null
}

/**
 * The tile after [engine] reported [error]. An engine reports null once it prepares again, which
 * takes its own earlier error off the tile; a failure to start (no engine) stays.
 */
internal fun MultiViewSlot.withEngineError(
    error: PlayerError?,
    engine: PlayerEngine,
    message: String? = null
): MultiViewSlot = when {
    error != null -> copy(isLoading = false, hasError = true, errorMessage = message, playerEngine = engine)
    hasError && playerEngine === engine -> copy(hasError = false, errorMessage = null)
    else -> this
}

/** Outcome of a parental PIN entry in the MultiView channel picker. */
sealed interface MultiViewPinResult {
    data object Accepted : MultiViewPinResult
    data object NotSet : MultiViewPinResult
    data class LockedOut(val minutes: Int) : MultiViewPinResult
    data object Incorrect : MultiViewPinResult
}

/** Why a PIN was rejected: there is no PIN yet, too many wrong tries, or a wrong PIN. */
internal fun multiViewPinRejection(hasPin: Boolean, lockoutRemainingMs: Long): MultiViewPinResult {
    if (!hasPin) return MultiViewPinResult.NotSet
    val minutes = parentalPinLockoutMinutes(lockoutRemainingMs)
    return if (minutes > 0) MultiViewPinResult.LockedOut(minutes) else MultiViewPinResult.Incorrect
}

internal enum class MultiViewMemoryPressure { NONE, MILD, LOW }

/**
 * Low memory follows the system's own signal (the flag, or availMem under the system threshold).
 * Free memory under 10% of total RAM is only a MILD signal: it adds a point of load but still
 * allows throttled tiles to recover, so 1-2 GB boxes do not read as low memory forever.
 */
internal fun classifyMultiViewMemoryPressure(
    systemLowMemory: Boolean,
    availMemBytes: Long,
    totalMemBytes: Long,
    systemThresholdBytes: Long
): MultiViewMemoryPressure = when {
    systemLowMemory -> MultiViewMemoryPressure.LOW
    systemThresholdBytes > 0L && availMemBytes < systemThresholdBytes -> MultiViewMemoryPressure.LOW
    totalMemBytes > 0L && availMemBytes < totalMemBytes / 10L -> MultiViewMemoryPressure.MILD
    else -> MultiViewMemoryPressure.NONE
}

/**
 * A dead link or refused stream holds no decoder, so it must not put healthy tiles on standby.
 * Decoder and unexplained failures still count towards the load.
 */
internal fun isDeviceLoadError(error: PlayerError?): Boolean =
    error !is PlayerError.NetworkError && error !is PlayerError.SourceError && error !is PlayerError.DrmError

internal fun multiViewLoadScore(
    bufferingSlots: Int,
    errorSlots: Int,
    droppedFramesDelta: Int,
    memoryPressure: MultiViewMemoryPressure,
    thermalPenalty: Int
): Int {
    val droppedPenalty = when {
        droppedFramesDelta >= 24 -> 3
        droppedFramesDelta >= 10 -> 2
        droppedFramesDelta > 0 -> 1
        else -> 0
    }
    val memoryPenalty = when (memoryPressure) {
        MultiViewMemoryPressure.LOW -> 2
        MultiViewMemoryPressure.MILD -> 1
        MultiViewMemoryPressure.NONE -> 0
    }
    return (bufferingSlots * 3) + (errorSlots * 4) + droppedPenalty + memoryPenalty + thermalPenalty
}

internal sealed interface MultiViewSlotAdmission {
    data object Active : MultiViewSlotAdmission
    data object HeldByDevice : MultiViewSlotAdmission
    data class HeldByProvider(val limit: Int) : MultiViewSlotAdmission
    /** The provider would have had a connection for this tile, but a recording is using it. */
    data class HeldByRecording(val limit: Int) : MultiViewSlotAdmission
}

/**
 * Decides which occupied tiles run. A tile runs while the device has an active slot left and its
 * own provider has a connection left; [providerConnectionLimits] holds the cap of each tile's
 * provider (absent means unlimited) and [providerRecordingConnections] how many of those recordings hold. Tiles are served in tile order, those in [failedSlots] last,
 * so a failed tile never takes the place of one that plays.
 */
internal fun planMultiViewSlotAdmission(
    channels: List<Channel?>,
    deviceActiveSlotLimit: Int,
    providerConnectionLimits: Map<Long, Int>,
    failedSlots: Set<Int> = emptySet(),
    providerRecordingConnections: Map<Long, Int> = emptyMap()
): List<MultiViewSlotAdmission?> {
    var activeCount = 0
    val activeByProvider = mutableMapOf<Long, Int>()
    val admissions = MutableList<MultiViewSlotAdmission?>(channels.size) { null }
    channels.indices.sortedBy { it in failedSlots }.forEach { index ->
        val channel = channels[index] ?: return@forEach
        val providerLimit = providerConnectionLimits[channel.providerId]
        val providerActive = activeByProvider.getOrDefault(channel.providerId, 0)
        admissions[index] = when {
            activeCount >= deviceActiveSlotLimit -> MultiViewSlotAdmission.HeldByDevice
            providerLimit != null && providerActive >= providerLimit ->
                MultiViewSlotAdmission.HeldByProvider(providerLimit)
            providerLimit != null &&
                providerActive >= providerLimit - providerRecordingConnections.getOrDefault(channel.providerId, 0) ->
                MultiViewSlotAdmission.HeldByRecording(providerLimit)
            else -> {
                activeCount++
                activeByProvider[channel.providerId] = providerActive + 1
                MultiViewSlotAdmission.Active
            }
        }
    }
    return admissions
}
