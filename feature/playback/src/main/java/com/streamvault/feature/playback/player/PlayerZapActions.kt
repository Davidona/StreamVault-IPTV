package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.feature.playback.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val MAX_NUMERIC_CHANNEL_INPUT_DIGITS = 6

internal fun appendNumericChannelDigit(currentBuffer: String, digit: Int): String {
    val nextDigit = digit.toString()
    return if (currentBuffer.length >= MAX_NUMERIC_CHANNEL_INPUT_DIGITS) {
        nextDigit
    } else {
        currentBuffer + nextDigit
    }
}

internal data class LivePlaybackRecordCandidate(
    val playbackKey: Pair<Long, Long>,
    val history: PlaybackHistory
)

internal data class LivePlaybackRecordAttempt(
    val candidate: LivePlaybackRecordCandidate,
    val attemptId: Long
)

internal class LivePlaybackRecordCoordinator(
    private val recordPlayback: suspend (PlaybackHistory) -> com.streamvault.domain.model.Result<Unit>
) {
    private val stateLock = Any()
    private val writeMutex = Mutex()
    private var nextAttemptId = 0L
    private var latestRequestedKey: Pair<Long, Long>? = null
    private var lastSuccessfulKey: Pair<Long, Long>? = null
    private val inFlightGenerations = mutableMapOf<Pair<Long, Long>, Long>()

    fun begin(candidate: LivePlaybackRecordCandidate): LivePlaybackRecordAttempt? = synchronized(stateLock) {
        val playbackKey = candidate.playbackKey
        val isUninterruptedDuplicate = latestRequestedKey == playbackKey
        latestRequestedKey = playbackKey
        if (isUninterruptedDuplicate && playbackKey in inFlightGenerations) return@synchronized null
        if (playbackKey == lastSuccessfulKey && inFlightGenerations.isEmpty()) return@synchronized null

        LivePlaybackRecordAttempt(candidate, ++nextAttemptId).also { attempt ->
            inFlightGenerations[playbackKey] = attempt.attemptId
        }
    }

    suspend fun execute(
        attempt: LivePlaybackRecordAttempt
    ): com.streamvault.domain.model.Result<Unit>? {
        var succeeded = false
        try {
            return writeMutex.withLock {
                if (!isLatestRequest(attempt.candidate.playbackKey)) return@withLock null
                recordPlayback(attempt.candidate.history).also { result ->
                    currentCoroutineContext().ensureActive()
                    succeeded = result is com.streamvault.domain.model.Result.Success
                }
            }
        } finally {
            complete(attempt, succeeded)
        }
    }

    fun reset() {
        synchronized(stateLock) {
            latestRequestedKey = null
            lastSuccessfulKey = null
            inFlightGenerations.clear()
        }
    }

    private fun isLatestRequest(playbackKey: Pair<Long, Long>): Boolean = synchronized(stateLock) {
        latestRequestedKey == playbackKey
    }

    private fun complete(attempt: LivePlaybackRecordAttempt, succeeded: Boolean) {
        synchronized(stateLock) {
            val playbackKey = attempt.candidate.playbackKey
            if (inFlightGenerations[playbackKey] != attempt.attemptId) return
            inFlightGenerations.remove(playbackKey)
            if (succeeded && latestRequestedKey == playbackKey) {
                lastSuccessfulKey = playbackKey
            }
        }
    }
}

internal fun buildLivePlaybackRecordCandidate(
    currentProviderId: Long,
    currentContentType: ContentType,
    currentContentId: Long,
    currentTitle: String,
    currentResolvedPlaybackUrl: String,
    currentStreamUrl: String,
    channel: Channel?
): LivePlaybackRecordCandidate? {
    if (currentProviderId <= 0L || currentContentType != ContentType.LIVE) return null

    channel?.let {
        return LivePlaybackRecordCandidate(
            playbackKey = currentProviderId to it.id,
            history = PlaybackHistory(
                contentId = it.id,
                contentType = ContentType.LIVE,
                providerId = currentProviderId,
                title = it.name,
                streamUrl = it.streamUrl,
                lastWatchedAt = System.currentTimeMillis()
            )
        )
    }

    val contentId = currentContentId.takeIf { it > 0L } ?: return null
    val streamUrl = currentResolvedPlaybackUrl.ifBlank { currentStreamUrl }.takeIf { it.isNotBlank() } ?: return null
    return LivePlaybackRecordCandidate(
        playbackKey = currentProviderId to contentId,
        history = PlaybackHistory(
            contentId = contentId,
            contentType = ContentType.LIVE,
            providerId = currentProviderId,
            title = currentTitle,
            streamUrl = streamUrl,
            lastWatchedAt = System.currentTimeMillis()
        )
    )
}

/** The provider that owns [channel]; channels without one keep the session's provider. */
internal fun zappedChannelProviderId(currentProviderId: Long, channel: Channel): Long =
    channel.providerId.takeIf { it > 0L } ?: currentProviderId

internal fun releaseOutgoingLiveZapPlayback(
    stopPlayback: () -> Unit,
    stopLiveTimeshift: () -> Unit,
    clearPreload: () -> Unit
) {
    stopPlayback()
    stopLiveTimeshift()
    clearPreload()
}

/**
 * A decoder error switches the engine to software decoding for the stream that failed. That
 * override must not leak into the next channel, so reapply the preferred modes when a new
 * session starts after a software fallback. Returns true when modes were restored.
 */
internal fun restorePreferredDecoderModesAfterSoftwareFallback(
    softwareFallbackActive: Boolean,
    preferredAudioMode: DecoderMode,
    preferredVideoMode: DecoderMode,
    setEngineModes: (DecoderMode, DecoderMode) -> Unit,
    updateDiagnostics: (DecoderMode, DecoderMode) -> Unit
): Boolean {
    if (!softwareFallbackActive) return false
    setEngineModes(preferredAudioMode, preferredVideoMode)
    updateDiagnostics(preferredAudioMode, preferredVideoMode)
    return true
}

fun PlayerViewModel.playNext() = stepLiveChannel(1)

fun PlayerViewModel.playPrevious() = stepLiveChannel(-1)

/**
 * Next and previous in list order. On a phone the remote layout's reverse setting only turns the swipe around
 * (see [reverseChannelSwipe]), so a button labelled "Next channel" still goes to the next channel.
 */
internal fun PlayerViewModel.playNextInListOrder() = stepLiveChannel(1)

internal fun PlayerViewModel.playPreviousInListOrder() = stepLiveChannel(-1)

/**
 * The phone swipe follows the remote layout's "swap" setting, which the old "Reverse channel switching
 * direction" preference migrates into.
 */
internal val PlayerViewModel.reverseChannelSwipe: Boolean
    get() = playerPreferencesUiState.value.liveRemoteLayout.swapZap

/** [direction] is final: the input policy has already applied the remote layout and any swap. */
private fun PlayerViewModel.stepLiveChannel(direction: Int) {
    if (isSingleStreamFlow.value) return
    clearNumericChannelInput()
    if (channelList.isEmpty()) {
        stepBeforeListLoaded(direction)
        return
    }
    // While a recording-conflict check is pending the playing channel has not changed yet, so step
    // from the pending target; otherwise every press would recompute the same next channel.
    val pendingId = zapPendingTargetChannelId
    val pendingIndex = if (pendingId != null) channelList.indexOfFirst { it.id == pendingId } else -1
    val index = if (pendingIndex != -1) {
        nextZappableChannelIndexFrom(pendingIndex, direction)
    } else {
        nextZappableChannelIndex(direction)
    }
    if (index == -1) return
    if (isNoOpLiveStep(index, currentChannelIndex)) {
        // Stepping back onto the playing channel abandons a pending zap away from it.
        if (pendingIndex != -1) clearPendingZapConnectionCheck(cancelJob = true)
        return
    }
    changeChannel(index)
}

/**
 * A very large All Channels takes seconds to load. Until then the neighbour is asked for with a
 * query; other lists (a category, a virtual or combined one, a custom order) are waited for.
 */
private fun PlayerViewModel.stepBeforeListLoaded(direction: Int) {
    if (currentContentType != ContentType.LIVE || isVirtualCategory || currentCombinedProfileId != null) return
    if (currentCategoryId != ChannelRepository.ALL_CHANNELS_ID) return
    if (earlyZapJob?.isActive == true) return
    val providerId = currentProviderId
    val playingId = currentContentId
    val pendingId = zapPendingTargetChannelId
    val fromId = pendingId ?: playingId
    if (providerId <= 0L || fromId <= 0L) return
    earlyZapJob = viewModelScope.launch {
        // Read here: at start-up the screen's own copies of these may not have arrived yet.
        val level = playerPreferencesCoordinator.parentalControlLevel.first()
        val categories = playerPlaylistCoordinator.getCategories(providerId).first()
        val target = playerChannelCoordinator.getAdjacentChannel(providerId, fromId, direction) { channel ->
            isPlayerChannelLocked(
                channel = channel,
                categories = categories,
                activeCategory = categories.firstOrNull { it.id == ChannelRepository.ALL_CHANNELS_ID },
                parentalControlLevel = level,
                unlockedCategoryIds = parentalUnlockedCategoryIds(),
                unlockedChannelIds = parentalSessionUnlockedChannelIds
            )
        }?.sanitizedForPlayer()
        val playing = if (target != null && currentChannelFlow.value == null) {
            playerChannelCoordinator.getChannel(playingId)?.sanitizedForPlayer()
        } else {
            null
        }
        // Something else may have been picked meanwhile.
        if (currentProviderId != providerId || currentContentId != playingId ||
            zapPendingTargetChannelId != pendingId || currentCategoryId != ChannelRepository.ALL_CHANNELS_ID
        ) {
            return@launch
        }
        if (channelList.isNotEmpty()) {
            stepLiveChannel(direction)
            return@launch
        }
        if (target == null) return@launch
        if (target.id == playingId) {
            clearPendingZapConnectionCheck(cancelJob = true)
            return@launch
        }
        if (currentChannelFlow.value == null) currentChannelFlow.value = playing
        playBeforeListLoaded(target)
    }
}

private fun PlayerViewModel.playBeforeListLoaded(channel: Channel) {
    if (deferZapForConnectionCheck(channel) { playBeforeListLoaded(channel) }) return
    playChannelOutsideZappingList(channel)
    if (currentContentId != channel.id) return
    // The playlist is unchanged, so nothing else puts the new channel on the banner until it loads.
    currentChannelFlow.value = channel
    displayChannelNumberFlow.value = resolveChannelNumber(channel, -1)
    refreshCurrentChannelRecording()
    refreshCurrentPlaybackQualityPreferenceScope()
}

/**
 * A single-channel list (or one where every other channel is locked) resolves CH+/CH- to the
 * playing channel; re-tuning it would restart the stream and drop the timeshift buffer.
 */
internal fun isNoOpLiveStep(targetIndex: Int, currentIndex: Int): Boolean = targetIndex == currentIndex

internal fun PlayerViewModel.clearPendingZapConnectionCheck(cancelJob: Boolean) {
    if (cancelJob) zapConnectionCheckJob?.cancel()
    zapConnectionCheckJob = null
    zapPendingTargetChannelId = null
}

/**
 * CH+/CH- from a remote key. A first press zaps immediately. Auto-repeat events (the key is held)
 * only move a pending target and refresh the banner; the zap is committed once the key has been
 * quiet for [ZAP_REPEAT_DEBOUNCE_MS], so a hold results in one zap to the final channel.
 */
fun PlayerViewModel.stepLiveChannelFromKey(direction: Int, isRepeat: Boolean) {
    if (isSingleStreamFlow.value) return
    if (!isRepeat && !zapRepeatDebouncer.hasPending) {
        stepLiveChannel(direction)
        return
    }
    clearNumericChannelInput()
    if (channelList.isEmpty()) return
    zapRepeatDebouncer.onStep(
        scope = viewModelScope,
        baseIndex = currentChannelIndex,
        nextIndex = { from -> nextZappableChannelIndexFrom(from, direction) },
        outgoing = currentChannelFlow.value,
        onPreview = { index ->
            val channel = channelList.getOrNull(index) ?: return@onStep
            currentChannelFlow.value = channel
            displayChannelNumberFlow.value = resolveChannelNumber(channel, index)
            clearEpgState()
            openChannelInfoOverlay(ChannelInfoOverlayMode.PASSIVE)
        },
        onCommit = { index ->
            // Playback never left the outgoing channel during the hold: show it again before the
            // zap, so a deferred zap (connection check) or a vanished target leaves a true banner.
            restoreBannerToPlayingChannel(zapRepeatDebouncer.outgoingChannel)
            // Holding the key on a single-channel list resolves back to the playing channel;
            // re-tuning it would restart the stream and drop the timeshift buffer.
            if (index in channelList.indices && !isNoOpLiveStep(index, currentChannelIndex)) changeChannel(index)
        }
    )
}

/** Drops a pending CH+/CH- hold (the screen is leaving) and puts the playing channel back on the banner. */
internal fun PlayerViewModel.cancelPendingKeyRepeatZap() {
    if (!zapRepeatDebouncer.hasPending) return
    val outgoing = zapRepeatDebouncer.outgoingChannel
    zapRepeatDebouncer.cancel()
    restoreBannerToPlayingChannel(outgoing)
}

private fun PlayerViewModel.restoreBannerToPlayingChannel(playing: Channel?) {
    playing ?: return
    currentChannelFlow.value = playing
    val index = channelList.indexOfFirst { it.id == playing.id }
    if (index != -1) displayChannelNumberFlow.value = resolveChannelNumber(playing, index)
}

/** CH+/CH- skip parentally locked channels; picking one explicitly asks for the PIN instead. */
internal fun PlayerViewModel.nextZappableChannelIndex(direction: Int): Int {
    if (wrappedChannelIndex(direction) != -1) {
        return nextZappableChannelIndexFrom(currentChannelIndex, direction)
    }
    // The playing channel left the zapping list: keep stepping from where it used to be.
    val anchored = computeAnchoredCurrentIndex(channelAnchorIndex, channelList.size, direction)
    if (anchored == -1) return -1
    return nextZappableChannelIndexFrom(anchored, direction)
}

internal fun PlayerViewModel.nextZappableChannelIndexFrom(fromIndex: Int, direction: Int): Int {
    if (fromIndex !in channelList.indices) return -1
    val channels = channelList
    return nextUnlockedChannelIndex(
        currentIndex = fromIndex,
        channelCount = channels.size,
        direction = direction
    ) { index -> isChannelParentalLocked(channels[index]) }
}

const val ZAP_REPEAT_DEBOUNCE_MS = 350L

/** Collapses CH+/CH- key auto-repeat into one zap; the delay is injectable for tests. */
internal class ZapRepeatDebouncer(private val debounceMs: Long = ZAP_REPEAT_DEBOUNCE_MS) {
    private var job: Job? = null
    private var pendingIndex = -1

    /** The channel playing before the held key started; becomes "previous" when the zap commits. */
    var outgoingChannel: Channel? = null
        private set

    val hasPending: Boolean get() = pendingIndex != -1

    fun onStep(
        scope: CoroutineScope,
        baseIndex: Int,
        nextIndex: (Int) -> Int,
        outgoing: Channel?,
        onPreview: (Int) -> Unit,
        onCommit: (Int) -> Unit
    ) {
        val next = nextIndex(if (pendingIndex != -1) pendingIndex else baseIndex)
        if (next == -1) return
        if (pendingIndex == -1) outgoingChannel = outgoing
        pendingIndex = next
        onPreview(next)
        job?.cancel()
        job = scope.launch {
            delay(debounceMs)
            val target = pendingIndex
            pendingIndex = -1
            job = null
            if (target != -1) onCommit(target)
            outgoingChannel = null
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        pendingIndex = -1
        outgoingChannel = null
    }
}

/**
 * A pick from the channel list overlay. The channel can come from the browsed category, the
 * zapping list, or the Recent row (which spans every category).
 */
fun PlayerViewModel.zapToChannel(channelId: Long) {
    if (isSingleStreamFlow.value) return
    clearNumericChannelInput()
    if (currentContentType != ContentType.LIVE) return
    if (isPlayingLiveChannel(channelId)) {
        // OK on the playing channel (the list opens on it) just closes the list. A restart
        // would rebuffer and drop the timeshift buffer.
        endOverlayCategoryBrowse()
        closeOverlays()
        return
    }
    val browse = overlayCategoryBrowse
    val browsedChannel = browse?.channels?.firstOrNull { it.id == channelId }
    val listChannel = channelList.firstOrNull { it.id == channelId }
    val recentChannel = recentChannelsFlow.value.firstOrNull { it.id == channelId }
    val locked = when {
        browse != null && browsedChannel != null ->
            isChannelParentalLocked(browsedChannel, activeCategoryId = browse.categoryId)
        listChannel != null -> isChannelParentalLocked(listChannel)
        recentChannel != null -> isChannelParentalLocked(recentChannel, activeCategoryId = null)
        else -> return
    }
    if (locked) {
        requestParentalUnlock(PlayerParentalUnlockTarget.ChannelSelection(channelId, closeOverlays = true))
        return
    }
    switchToSelectedChannel(channelId, fromOverlay = true)
}

/**
 * Plays an explicitly selected channel. Overlay picks ([fromOverlay]) commit a browsed category
 * first; a Recent channel outside the zapping list reopens the player on All Channels.
 * Returns false when the channel is nowhere to be found.
 */
internal fun PlayerViewModel.switchToSelectedChannel(channelId: Long, fromOverlay: Boolean): Boolean {
    if (fromOverlay && commitOverlayCategoryBrowse(channelId, dismissOverlays = true)) return true
    val index = channelList.indexOfFirst { it.id == channelId }
    if (index != -1) {
        changeChannel(index)
        if (fromOverlay) closeOverlays()
        return true
    }
    val outsideChannel = recentChannelsFlow.value.firstOrNull { it.id == channelId }
        ?: previousChannel?.takeIf { it.id == channelId }
        ?: return false
    playChannelOutsideZappingList(outsideChannel)
    return true
}

internal fun PlayerViewModel.playChannelOutsideZappingList(channel: Channel) {
    if (channel.streamUrl.isBlank()) return
    if (deferZapForConnectionCheck(channel) { playChannelOutsideZappingList(channel) }) return
    endOverlayCategoryBrowse()
    currentChannelFlow.value?.takeIf { it.id != channel.id }?.let { previousChannel = it }
    prepare(
        streamUrl = channel.streamUrl,
        epgChannelId = channel.epgChannelId,
        internalChannelId = channel.id,
        categoryId = ChannelRepository.ALL_CHANNELS_ID,
        providerId = zappedChannelProviderId(currentProviderId, channel),
        isVirtual = false,
        combinedProfileId = currentCombinedProfileId,
        combinedSourceFilterProviderId = currentCombinedSourceFilterProviderId,
        contentType = ContentType.LIVE.name,
        title = channel.name,
        artworkUrl = channel.logoUrl,
        showResumePrompt = false
    )
    playerEngine.setScrubbingMode(false)
    closeOverlays()
}

/** True when [channelId] is the live channel on screen (not a catch-up replay of it). */
internal fun PlayerViewModel.isPlayingLiveChannel(channelId: Long): Boolean =
    currentContentType == ContentType.LIVE &&
        !isCatchUpPlayback() &&
        channelId > 0L &&
        channelId == (currentChannelFlow.value?.id ?: currentContentId)

/**
 * Index of the last watched channel in the current zapping list, or -1 when it is not in it.
 * The last channel is stored by identity because list indices change with the category,
 * a re-sort, a sync or the numbering mode.
 */
internal fun PlayerViewModel.previousChannelIndexInList(): Int {
    val previous = previousChannel ?: return -1
    return channelList.indexOfFirst { candidate -> isSameChannel(candidate, previous) }
}

internal fun isSameChannel(candidate: Channel, target: Channel): Boolean =
    candidate.id == target.id &&
        (candidate.providerId <= 0L || target.providerId <= 0L || candidate.providerId == target.providerId)

/**
 * Last channel from a held remote key. Unlike Media Previous, a hold the viewer chose on purpose
 * says so when there is nothing to go back to, instead of silently doing nothing.
 */
fun PlayerViewModel.zapToLastChannelOrNotify() {
    if (isSingleStreamFlow.value) return
    if (!hasLastChannel()) {
        showPlayerNotice(message = appContext.getString(R.string.player_no_last_channel))
        return
    }
    zapToLastChannel()
}

fun PlayerViewModel.zapToLastChannel() {
    clearNumericChannelInput()
    if (!hasLastChannel()) return
    val previous = previousChannel ?: return
    val index = previousChannelIndexInList()
    val target = if (index != -1) channelList[index] else previous
    val locked = if (index != -1) {
        isChannelParentalLocked(target)
    } else {
        isChannelParentalLocked(target, activeCategoryId = null)
    }
    if (locked) {
        requestParentalUnlock(PlayerParentalUnlockTarget.ChannelSelection(target.id, closeOverlays = false))
        return
    }
    if (index != -1) {
        changeChannel(index)
    } else {
        // The last channel belongs to another category: reopen the player on it.
        playChannelOutsideZappingList(previous)
    }
}

fun PlayerViewModel.hasLastChannel(): Boolean {
    if (isSingleStreamFlow.value) return false
    if (currentContentType != ContentType.LIVE) return false
    val previous = previousChannel ?: return false
    if (previous.streamUrl.isBlank()) return false
    return previous.id != (currentChannelFlow.value?.id ?: currentContentId)
}

fun PlayerViewModel.hasPendingNumericChannelInput(): Boolean = numericInputBuffer.isNotBlank()

fun PlayerViewModel.inputNumericChannelDigit(digit: Int) {
    if (isSingleStreamFlow.value) return
    if (currentContentType != ContentType.LIVE || channelList.isEmpty()) return
    if (digit !in 0..9) return
    // Without visible numbers only a lone "0" (last channel) means anything.
    if (
        channelNumberingMode == ChannelNumberingMode.HIDDEN &&
        !(numericInputBuffer.isEmpty() && digit == 0 && hasLastChannel())
    ) {
        return
    }
    // The number readout is hidden under the controls, so close them to show what was typed.
    if (showControlsFlow.value) toggleControls()

    numericInputBuffer = appendNumericChannelDigit(numericInputBuffer, digit)
    val exactMatch = resolveChannelByNumber(numericInputBuffer.toIntOrNull())
    val previewMatch = exactMatch ?: resolveChannelByPrefix(numericInputBuffer)

    numericChannelInputFlow.value = NumericChannelInputState(
        input = numericInputBuffer,
        matchedChannelName = previewMatch?.name,
        invalid = false
    )

    scheduleNumericChannelCommit()
}

fun PlayerViewModel.commitNumericChannelInput() {
    numericInputCommitJob?.cancel()
    if (numericInputBuffer.isBlank()) return

    // "0" committed alone after timeout ג†’ zap to last channel (standard IPTV remote behaviour)
    if (numericInputBuffer == "0" && hasLastChannel()) {
        clearNumericChannelInput()
        zapToLastChannel()
        return
    }

    val targetChannel = resolveChannelByNumber(numericInputBuffer.toIntOrNull())
    if (targetChannel != null) {
        val targetIndex = channelList.indexOfFirst { it.id == targetChannel.id }
        clearNumericChannelInput()
        if (isPlayingLiveChannel(targetChannel.id)) return
        if (targetIndex != -1) {
            if (isChannelParentalLocked(channelList[targetIndex])) {
                requestParentalUnlock(
                    PlayerParentalUnlockTarget.ChannelSelection(targetChannel.id, closeOverlays = false)
                )
            } else {
                changeChannel(targetIndex)
            }
        }
        return
    }

    numericChannelInputFlow.value = NumericChannelInputState(
        input = numericInputBuffer,
        matchedChannelName = null,
        invalid = true
    )

    numericInputFeedbackJob?.cancel()
    numericInputFeedbackJob = viewModelScope.launch {
        delay(900)
        clearNumericChannelInput()
    }
}

fun PlayerViewModel.clearNumericChannelInput() {
    numericInputCommitJob?.cancel()
    numericInputFeedbackJob?.cancel()
    numericInputBuffer = ""
    numericChannelInputFlow.value = null
}

internal fun PlayerViewModel.changeChannel(index: Int, isAutoFallback: Boolean = false) {
    check(index in channelList.indices) {
        "changeChannel index=$index out of channelList bounds (size=${channelList.size})"
    }
    if (!isAutoFallback) {
        val targetChannelId = channelList[index].id
        val deferred = deferZapForConnectionCheck(channelList[index]) {
            channelList.indexOfFirst { it.id == targetChannelId }.takeIf { it != -1 }?.let { index -> changeChannel(index) }
        }
        if (deferred) return
    }
    clearNumericChannelInput()
    endOverlayCategoryBrowse()
    val outgoingChannel = zapRepeatDebouncer.outgoingChannel
        ?: currentChannelFlow.value ?: channelList.getOrNull(currentChannelIndex)
    // Any other zap supersedes a pending key-repeat zap.
    zapRepeatDebouncer.cancel()
    if (outgoingChannel != null && outgoingChannel.id != channelList[index].id) {
        previousChannel = outgoingChannel
    }
    finishWebhookPlayback()
    // A failed resolution of the previous item must not cover (and hide errors of) this channel.
    clearPlaybackResolutionFailure()
    restorePreferredDecoderModesAfterSoftwareFallback()
    livePlaybackReadySinceLastZap = false
    val requestVersion = beginPlaybackSession()
    releaseOutgoingLiveZapPlayback(
        stopPlayback = playerEngine::stop,
        stopLiveTimeshift = playerEngine::stopLiveTimeshift,
        clearPreload = ::clearPreloadWindow
    )
    clearResolvedStream()
    val channel = channelList[index]
    currentChannelIndex = index
    // Combined profiles mix providers in one list. EPG, history, catch-up, recording and
    // quality preferences are keyed on the provider, so follow the zapped channel's provider.
    currentProviderId = zappedChannelProviderId(currentProviderId, channel)
    currentContentId = channel.id
    currentTitle = channel.name
    playbackTitleFlow.value = currentTitle
    currentStreamUrl = channel.streamUrl
    pendingCatchUpUrls = emptyList()
    playerPlaybackContextCoordinator.clearSelectedCatchUpProgram()
    updateStreamClass("Primary")
    // "Limit this playback" was about the channel that just ended.
    if (outgoingChannel?.id != channel.id) temporaryPlaybackQualityPreferenceFlow.value = null
    currentChannelFlow.value = channel
    refreshCurrentPlaybackQualityPreferenceScope()
    refreshCurrentChannelRecording()
    displayChannelNumberFlow.value = resolveChannelNumber(channel, index)
    recentChannelsFlow.update { channels -> channels.filterNot { it.id == channel.id } }
    observeChannelAspectRatio(channel.id)

    // Start a fresh live channel with scrubbing mode OFF. Scrubbing mode disables the
    // audio track and changes codec behaviour; previously the whole zap prepare was
    // wrapped so scrubbing was toggled ON before prepare and OFF at first frame. That
    // exit toggle re-enabled the audio renderer mid-stream and reset the codec, which
    // stalled playback for ~1-2s right as sound came in. Channel changes should behave
    // like normal playback (matching the smooth pro-mode preview).
    playerEngine.setScrubbingMode(false)

    // While casting, the receiver plays the channel: send it there instead of starting a second,
    // local stream (double audio, two provider connections).
    val castingToReceiver = receiverHasPlayback
    if (castingToReceiver) {
        // The phone's stream was stopped above; if the cast fails, this channel starts here.
        castReleasedLocalPlayback = true
        castSwitchPending = true
        castCurrentMedia(onRouteSelectionRequired = {})
    } else playbackSessionScope(requestVersion)?.launch {
        val streamInfo = resolvePlaybackStreamInfo(channel.streamUrl, channel.id, channel.providerId, ContentType.LIVE)
        if (!isActivePlaybackSession(requestVersion, channel.streamUrl)) return@launch
        if (streamInfo == null) {
            reportLiveZapResolutionFailure(channel)
            return@launch
        }
        if (!preparePlayer(streamInfo, requestVersion)) return@launch
        playIfForeground()

        playerEngine.playbackState
            .filter {
                it == com.streamvault.player.PlaybackState.READY ||
                    !isActivePlaybackSession(requestVersion, channel.streamUrl)
            }
            .first()
    }

    // Drop the previous channel's Now/Next before the lookup, which can take seconds.
    clearEpgState()
    requestEpg(
        providerId = currentProviderId,
        epgChannelId = channel.epgChannelId,
        streamId = channel.streamId,
        internalChannelId = channel.id
    )

    showZapOverlayFlow.value = false
    showControlsFlow.value = false
    openChannelInfoOverlay(ChannelInfoOverlayMode.PASSIVE)

    playerRecoveryCoordinator.clearStreamAttempts()
    playerRecoveryCoordinator.markStreamAttempt(channel.streamUrl)
    if (currentContentType == ContentType.LIVE && !isAutoFallback && !castingToReceiver) {
        scheduleZapBufferWatchdog(index)
    }
}

/**
 * The engine was stopped for the zap, so without this the info bar shows the new channel over a
 * silent black screen. The notice offers Retry and the last channel, and CH+/CH- keep working.
 */
internal fun PlayerViewModel.reportLiveZapResolutionFailure(channel: Channel) {
    markStreamFailure(channel.streamUrl)
    appendRecoveryAction("Live channel URL could not be resolved")
    showPlayerNotice(
        message = appContext.getString(R.string.player_live_channel_unavailable),
        recoveryType = PlayerRecoveryType.SOURCE,
        actions = buildRecoveryActions(PlayerRecoveryType.SOURCE)
    )
}

internal fun PlayerViewModel.recordLivePlayback(channel: com.streamvault.domain.model.Channel) {
    recordActiveLivePlayback(channel)
}

internal fun PlayerViewModel.recordActiveLivePlayback(channel: Channel? = currentChannelFlow.value?.sanitizedForPlayer()) {
    if (isSingleStreamFlow.value) return
    val candidate = buildLivePlaybackRecordCandidate(
        currentProviderId = currentProviderId,
        currentContentType = currentContentType,
        currentContentId = currentContentId,
        currentTitle = currentTitle,
        currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
        currentStreamUrl = currentStreamUrl,
        channel = channel
    ) ?: return

    val attempt = livePlaybackRecordCoordinator.begin(candidate) ?: return

    viewModelScope.launch {
        livePlaybackRecordCoordinator.execute(attempt)?.let { result ->
            logRepositoryFailure(operation = "Record live playback", result = result)
        }
    }
}

internal fun PlayerViewModel.scheduleNumericChannelCommit() {
    numericInputCommitJob?.cancel()
    numericInputCommitJob = viewModelScope.launch {
        delay(1300)
        commitNumericChannelInput()
    }
}

internal fun PlayerViewModel.resolveChannelByNumber(number: Int?): com.streamvault.domain.model.Channel? {
    if (number == null) return null
    return channelNumberIndex[number]
}

internal fun PlayerViewModel.resolveChannelByPrefix(prefix: String): com.streamvault.domain.model.Channel? {
    return channelNumberIndex.entries
        .firstOrNull { (key, _) -> key.toString().startsWith(prefix) }
        ?.value
}

internal fun PlayerViewModel.resolveChannelNumber(
    channel: com.streamvault.domain.model.Channel,
    index: Int
): Int = resolvePlayerChannelNumber(channel, index, channelNumberingMode)

internal fun resolvePlayerChannelNumber(
    channel: Channel,
    index: Int,
    numberingMode: ChannelNumberingMode
): Int = when (numberingMode) {
    ChannelNumberingMode.GROUP -> if (index >= 0) index + 1 else channel.number.takeIf { it > 0 } ?: 0
    ChannelNumberingMode.PROVIDER -> channel.number.takeIf { it > 0 } ?: if (index >= 0) index + 1 else 0
    ChannelNumberingMode.HIDDEN -> 0
}

/**
 * Number-entry lookup for the zapping list. The first channel with a number wins, matching the
 * list the user sees, and channels without a number (or HIDDEN numbering) are not indexed.
 */
internal fun buildChannelNumberIndex(
    channels: List<Channel>,
    numberingMode: ChannelNumberingMode
): Map<Int, Channel> {
    if (numberingMode == ChannelNumberingMode.HIDDEN) return emptyMap()
    val index = LinkedHashMap<Int, Channel>()
    channels.forEachIndexed { position, channel ->
        val number = resolvePlayerChannelNumber(channel, position, numberingMode)
        if (number > 0 && number !in index) index[number] = channel
    }
    return index
}
