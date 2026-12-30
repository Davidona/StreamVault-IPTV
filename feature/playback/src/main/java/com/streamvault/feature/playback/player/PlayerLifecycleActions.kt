package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.api.ExternalPlaybackReturn
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerEngine
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val LIFECYCLE_TOKEN_RENEWAL_LEAD_MS = 60_000L
private const val LIFECYCLE_TOKEN_RENEWAL_RECHECK_INTERVAL_MS = 15_000L
private const val LIFECYCLE_TOKEN_RENEWAL_FINAL_GRACE_MS = 15_000L

/** Playback that stays idle this long in the background releases the keep-alive service. */
private const val BACKGROUND_PLAYBACK_IDLE_GRACE_MS = 20_000L

internal fun isSamePlaybackRequestForRenewal(current: StreamInfo, refreshed: StreamInfo): Boolean =
    current.copy(title = null, expirationTime = null) ==
        refreshed.copy(title = null, expirationTime = null)

internal fun shouldArmNextTokenRenewal(
    previousExpiryTime: Long,
    refreshedExpiryTime: Long?,
    nowMs: Long
): Boolean {
    val refreshedExpiry = refreshedExpiryTime ?: return false
    if (refreshedExpiry >= Long.MAX_VALUE || refreshedExpiry <= previousExpiryTime) return false
    return refreshedExpiry > nowMs && refreshedExpiry - nowMs > LIFECYCLE_TOKEN_RENEWAL_LEAD_MS
}

internal fun nextTokenRenewalCheckAtMs(
    previousExpiryTime: Long,
    refreshedExpiryTime: Long?,
    nowMs: Long
): Long? {
    val refreshedExpiry = refreshedExpiryTime?.takeIf { it > 0L && it < Long.MAX_VALUE } ?: return null
    if (refreshedExpiry > nowMs && refreshedExpiry - nowMs > LIFECYCLE_TOKEN_RENEWAL_LEAD_MS) {
        return refreshedExpiry - LIFECYCLE_TOKEN_RENEWAL_LEAD_MS
    }

    val latestExpiry = maxOf(previousExpiryTime, refreshedExpiry)
    val lastCheckAt = if (latestExpiry > Long.MAX_VALUE - LIFECYCLE_TOKEN_RENEWAL_FINAL_GRACE_MS) {
        Long.MAX_VALUE
    } else {
        latestExpiry + LIFECYCLE_TOKEN_RENEWAL_FINAL_GRACE_MS
    }
    if (nowMs >= lastCheckAt) return null

    val nextIntervalAt = if (nowMs > Long.MAX_VALUE - LIFECYCLE_TOKEN_RENEWAL_RECHECK_INTERVAL_MS) {
        Long.MAX_VALUE
    } else {
        nowMs + LIFECYCLE_TOKEN_RENEWAL_RECHECK_INTERVAL_MS
    }
    return minOf(nextIntervalAt, lastCheckAt)
}

internal fun isUsableTokenRenewalExpiry(
    previousExpiryTime: Long,
    refreshedExpiryTime: Long?,
    nowMs: Long
): Boolean {
    val refreshedExpiry = refreshedExpiryTime ?: return true
    if (refreshedExpiry == 0L || refreshedExpiry == Long.MAX_VALUE) return true
    return refreshedExpiry > previousExpiryTime && refreshedExpiry > nowMs
}

/**
 * The engine's position/duration belong to [currentContentId] only once that request has prepared
 * its media. While the next item is still resolving, [PlayerViewModel.applyPrepareSessionState]
 * has already switched the identity but the old media keeps playing, so a snapshot taken then
 * would save the old item's position under the new item.
 */
internal fun isEngineMediaForCurrentContent(
    readySideEffectsRequestVersion: Long?,
    prepareRequestVersion: Long
): Boolean = readySideEffectsRequestVersion == prepareRequestVersion

/**
 * Tracks the preparation whose "resume or start over" choice is not made yet. Until it is, the
 * engine sits near 0, and saving or reporting that would overwrite the stored position.
 */
internal class ResumeChoiceGate {
    private var openRequestVersion: Long? = null

    fun open(requestVersion: Long) {
        openRequestVersion = requestVersion
    }

    fun settle(requestVersion: Long) {
        if (openRequestVersion == requestVersion) openRequestVersion = null
    }

    fun isOpen(prepareRequestVersion: Long, promptShown: Boolean): Boolean =
        promptShown || openRequestVersion == prepareRequestVersion
}

internal val PlayerViewModel.isResumeChoiceOpen: Boolean
    get() = resumeChoiceGate.isOpen(prepareRequestVersion, resumePrompt.value.show)

/** Whether the engine's position is real progress of the current item. */
private fun PlayerViewModel.canSaveEngineProgress(): Boolean =
    isEngineMediaForCurrentContent(readySideEffectsRequestVersion, prepareRequestVersion) &&
        !isResumeChoiceOpen

/** An engine that stopped or never started reports 0, which must not replace a stored position. */
private fun PlayerViewModel.hasProgressToSave(): Boolean =
    canSaveEngineProgress() && playerEngine.currentPosition.value > 0L

/** Whether playback should come back when the app returns, judged from playback intent. */
internal fun shouldResumeAfterBackground(
    isPlaying: Boolean,
    hasPendingRetry: Boolean,
    playbackState: PlaybackState
): Boolean = isPlaying || hasPendingRetry || playbackState == PlaybackState.BUFFERING

/** Whether the periodic progress save applies: something is playing, on screen or as background audio. */
internal fun shouldTrackPlaybackProgress(
    isAppInForeground: Boolean,
    backgroundPlaybackActive: Boolean,
    isPlaying: Boolean
): Boolean = isPlaying && (isAppInForeground || backgroundPlaybackActive)

/** Whether background playback still needs its service: it plays, or is about to again. */
internal fun isBackgroundPlaybackStillNeeded(
    isPlaying: Boolean,
    playbackState: PlaybackState,
    hasPendingRetry: Boolean,
    resumePendingAfterFocusLoss: Boolean
): Boolean = isPlaying || playbackState == PlaybackState.BUFFERING || hasPendingRetry || resumePendingAfterFocusLoss

/**
 * With the "continue in background" setting on, playback that is running (or about to) when the
 * app is left keeps going instead of pausing.
 */
internal fun shouldContinuePlaybackInBackground(
    settingEnabled: Boolean,
    isPlaying: Boolean,
    hasPendingRetry: Boolean,
    playbackState: PlaybackState
): Boolean = settingEnabled && shouldResumeAfterBackground(isPlaying, hasPendingRetry, playbackState)

/**
 * Starts playback only while the app is visible or playing in the background on purpose. Session
 * coroutines (zap, recovery) outlive ON_STOP, so a deferred start is remembered and run by
 * [onAppForegrounded].
 */
internal fun PlayerViewModel.playIfForeground() {
    if (isAppInForeground || backgroundPlaybackActive.value) {
        playerEngine.play()
    } else {
        shouldResumeAfterForeground = !timerStoppedHiddenPlayback
    }
}

/** Captures the old content before prepare mutates the shared playback context. */
internal fun PlayerViewModel.queueContentSwitchProgressFlush(): Job? {
    if (currentContentType == ContentType.LIVE) return null
    if (!hasProgressToSave()) return null
    // Autoplay marks the episode watched right before switching; don't save it back as in progress.
    val coveredByCompletion = isSwitchSaveCoveredByCompletion(
        completion = persistedCompletion,
        requestVersion = prepareRequestVersion,
        positionMs = playerEngine.currentPosition.value
    )
    val stremioHistory = buildStremioPlaybackHistorySnapshot(
        positionMs = playerEngine.currentPosition.value,
        durationMs = playerEngine.duration.value
    ).takeUnless { coveredByCompletion }
    val history = buildPlaybackHistorySnapshot(
        positionMs = playerEngine.currentPosition.value,
        durationMs = playerEngine.duration.value
    ).takeIf { currentStremioPlaybackReference == null && !coveredByCompletion }
    return viewModelScope.launch {
        if (stremioHistory != null) {
            logRepositoryFailure(
                operation = "Flush Stremio progress for content switch",
                result = playbackHistoryCoordinator.saveStremioPlaybackHistory(stremioHistory)
            )
        } else if (history != null) {
            val result = playbackHistoryCoordinator.updateResumePosition(history)
            logRepositoryFailure(
                operation = "Flush playback progress for content switch",
                result = result
            )
            if (result.isSuccess) {
                playbackHistoryCoordinator.updateWatchNextProgress(history)
            }
        }
        logRepositoryFailure(
            operation = "Flush pending playback progress for content switch",
            result = playbackHistoryCoordinator.flushPendingProgress()
        )
    }
}

/**
 * Queues a lifecycle-boundary flush and returns the job so a transition owner can await it.
 * The job remains in viewModelScope, so a caller that only needs to request the flush may safely
 * ignore the return value.
 */
internal fun PlayerViewModel.queueForcedProgressFlush(): Job? {
    if (currentContentType == ContentType.LIVE) return null
    if (!hasProgressToSave()) {
        // The next item is still resolving (the engine still reports the previous item's position),
        // the resume choice is still open, or nothing has played.
        return viewModelScope.launch {
            logRepositoryFailure(
                operation = "Flush pending playback progress at lifecycle boundary",
                result = playbackHistoryCoordinator.flushPendingProgress()
            )
            playbackHistoryCoordinator.requestImmediateProgressUpload()
        }
    }
    val stremioHistory = buildStremioPlaybackHistorySnapshot(
        playerEngine.currentPosition.value,
        playerEngine.duration.value
    )
    val history = buildPlaybackHistorySnapshot(
        playerEngine.currentPosition.value,
        playerEngine.duration.value
    ).takeIf { currentStremioPlaybackReference == null }
    return viewModelScope.launch {
        if (stremioHistory != null) {
            logRepositoryFailure(
                "Persist Stremio playback progress",
                playbackHistoryCoordinator.saveStremioPlaybackHistory(stremioHistory)
            )
        } else if (history != null) {
            val result = playbackHistoryCoordinator.updateResumePosition(history)
            logRepositoryFailure("Persist playback resume position", result)
            if (result.isSuccess) playbackHistoryCoordinator.updateWatchNextProgress(history)
        }
        logRepositoryFailure(
            operation = "Flush pending playback progress at lifecycle boundary",
            result = playbackHistoryCoordinator.flushPendingProgress()
        )
        playbackHistoryCoordinator.requestImmediateProgressUpload()
    }
}

internal fun PlayerViewModel.startProgressTracking() {
    progressTrackingJob?.cancel()
    if (currentContentType == ContentType.LIVE) return

    val requestVersion = prepareRequestVersion
    progressTrackingJob = playbackSessionScope(requestVersion)?.launch {
        while (true) {
            delay(30_000)
            if (!shouldTrackPlaybackProgress(
                    isAppInForeground = isAppInForeground,
                    backgroundPlaybackActive = backgroundPlaybackActive.value,
                    isPlaying = playerEngine.isPlaying.value
                )
            ) continue
            persistPlaybackProgress()
        }
    }
}

internal suspend fun PlayerViewModel.persistPlaybackProgress() {
    if (!canSaveEngineProgress()) return
    val pos = playerEngine.currentPosition.value
    val dur = playerEngine.duration.value

    if (pos > 0 && dur > 0) {
        if (currentStremioPlaybackReference != null) {
            val history = buildStremioPlaybackHistorySnapshot(pos, dur) ?: return
            logRepositoryFailure(
                "Persist Stremio playback progress",
                playbackHistoryCoordinator.saveStremioPlaybackHistory(history)
            )
            return
        }
        val history = buildPlaybackHistorySnapshot(pos, dur) ?: return
        val result = playbackHistoryCoordinator.updateResumePosition(history)
        logRepositoryFailure(
            operation = "Persist playback resume position",
            result = result
        )
        if (result.isSuccess) {
            playbackHistoryCoordinator.updateWatchNextProgress(history)
        }
    }
}

internal fun PlayerViewModel.startTokenRenewalMonitoring(
    expirationTime: Long?,
    scheduledCheckAtMs: Long? = null
) {
    tokenRenewalJob?.cancel()
    tokenRenewalJob = null
    val expiry = expirationTime?.takeIf { it > 0L && it < Long.MAX_VALUE } ?: return
    val requestVersion = prepareRequestVersion
    val episodeToken = episodeSourceState.token
    tokenRenewalJob = playbackSessionScope(requestVersion)?.launch {
        val nowBeforeWait = System.currentTimeMillis()
        val defaultCheckAt = (expiry - LIFECYCLE_TOKEN_RENEWAL_LEAD_MS).coerceAtLeast(nowBeforeWait)
        val checkAt = scheduledCheckAtMs ?: defaultCheckAt
        delay((checkAt - nowBeforeWait).coerceAtLeast(0L))
        if (!isActivePlaybackSession(requestVersion) || !episodeSourceState.isCurrent(episodeToken)) return@launch

        // If playback is paused at the deadline, wait for resume instead of polling in the
        // background. Session cancellation still releases this wait when content changes.
        playerEngine.isPlaying.first { isPlaying -> isPlaying }
        if (!isActivePlaybackSession(requestVersion) || !episodeSourceState.isCurrent(episodeToken)) return@launch

        val refreshed = resolveCurrentItemStreamInfo(currentStreamUrl) ?: return@launch
        if (!isActivePlaybackSession(requestVersion) || !episodeSourceState.isCurrent(episodeToken)) return@launch

        val now = System.currentTimeMillis()
        val refreshedExpiry = refreshed.expirationTime
        val sameRequest = currentResolvedStreamInfo?.let {
            isSamePlaybackRequestForRenewal(it, refreshed)
        } == true
        val hasUsableChangedRequest = !sameRequest && refreshedExpiry?.let { it > now } == true
        if (!isUsableTokenRenewalExpiry(expiry, refreshedExpiry, now) && !hasUsableChangedRequest) {
            android.util.Log.w(
                "PlayerVM",
                "token-renewal skipped reason=stale-expiry current-remaining-ms=${expiry - now} " +
                "refreshed-remaining-ms=${refreshedExpiry?.minus(now)}"
            )
            nextTokenRenewalCheckAtMs(expiry, refreshedExpiry, now)?.let { nextCheckAt ->
                startTokenRenewalMonitoring(expiry, scheduledCheckAtMs = nextCheckAt)
            }
            return@launch
        }

        android.util.Log.i(
            "PlayerVM",
            "token-renewal request-changed=${!sameRequest} current-remaining-ms=${expiry - now} " +
                "refreshed-remaining-ms=${refreshedExpiry?.minus(now)}"
        )
        currentResolvedPlaybackUrl = refreshed.url
        currentResolvedStreamInfo = refreshed

        if (sameRequest) {
            // A timestamp or display-title change cannot justify replacing an identical request.
            // Recheck only during the final renewal window instead of discarding a healthy buffer.
            nextTokenRenewalCheckAtMs(expiry, refreshedExpiry, now)?.let { nextCheckAt ->
                startTokenRenewalMonitoring(refreshedExpiry, scheduledCheckAtMs = nextCheckAt)
            }
            return@launch
        }

        playerEngine.renewStreamUrl(refreshed)
        nextTokenRenewalCheckAtMs(expiry, refreshedExpiry, now)?.let { nextCheckAt ->
            startTokenRenewalMonitoring(refreshedExpiry, scheduledCheckAtMs = nextCheckAt)
        }
    }
}

/** Closing the small window means "stop", so the background playback setting does not apply. */
fun PlayerViewModel.onPictureInPictureDismissed(): Job? =
    onAppBackgrounded(mayContinueInBackground = false)

fun PlayerViewModel.onAppBackgrounded(mayContinueInBackground: Boolean = true): Job? {
    if (!isAppInForeground) {
        // Already playing in the background when the window is dismissed.
        if (!mayContinueInBackground && backgroundPlaybackActive.value) {
            playerEngine.pause()
            endBackgroundPlayback()
        }
        return null
    }
    reportLiveUsage(stop = true)
    isAppInForeground = false
    val continueInBackground = shouldContinuePlaybackInBackground(
        settingEnabled = continuePlaybackInBackground && mayContinueInBackground,
        isPlaying = playerEngine.isPlaying.value,
        hasPendingRetry = playerEngine.retryStatus.value != null,
        playbackState = playerEngine.playbackState.value
    )
    if (continueInBackground) {
        // Audio keeps playing with the screen off; the host keeps the process alive meanwhile.
        backgroundPlaybackActive.value = true
        watchBackgroundPlayback()
    } else {
        // A pending reconnect countdown is "about to play": pause defers it so it neither fires in the
        // background nor is lost; play() on return runs the deferred retry.
        // Buffering and an in-flight prepare are not isPlaying yet but would start in the background.
        shouldResumeAfterForeground = shouldResumeAfterBackground(
            isPlaying = playerEngine.isPlaying.value,
            hasPendingRetry = playerEngine.retryStatus.value != null,
            playbackState = playerEngine.playbackState.value
        ) || shouldResumeAfterForeground
        playerEngine.pause()
    }
    // A countdown must not start the next episode while hidden; onAppForegrounded restarts it.
    if (autoPlayCountdownJob?.isActive == true) {
        val episode = autoPlayCountdown.value?.episode
        cancelAutoPlay()
        if (episode != null) deferredAutoPlay = DeferredAutoPlay(episode, prepareRequestVersion)
    }
    return queueForcedProgressFlush()
}

/**
 * Releases the background-playback keep-alive once nothing is playing, buffering or retrying for a
 * while (sleep timer, stream end, unrecoverable error, or the user paused from the headset).
 */
@OptIn(FlowPreview::class)
private fun PlayerViewModel.watchBackgroundPlayback() {
    backgroundPlaybackWatchJob?.cancel()
    backgroundPlaybackWatchJob = viewModelScope.launch {
        combine(
            playerEngine.isPlaying,
            playerEngine.playbackState,
            playerEngine.retryStatus,
            playerEngine.isResumePendingAfterFocusLoss
        ) { playing, state, retry, resumePending ->
            // A call longer than the grace period must not cost the service and its wake lock.
            isBackgroundPlaybackStillNeeded(playing, state, retry != null, resumePending)
        }
            .debounce(BACKGROUND_PLAYBACK_IDLE_GRACE_MS)
            .first { active -> !active }
        // Releasing the keep-alive lets Android kill the process, so write the progress first.
        queueForcedProgressFlush()?.join()
        backgroundPlaybackActive.value = false
    }
}

private fun PlayerViewModel.endBackgroundPlayback() {
    backgroundPlaybackWatchJob?.cancel()
    backgroundPlaybackWatchJob = null
    backgroundPlaybackActive.value = false
}

/** The user tapped Stop on the background-playback notification. */
fun PlayerViewModel.stopBackgroundPlayback() {
    if (!backgroundPlaybackActive.value) return
    endBackgroundPlayback()
    playerEngine.pause()
    // Coming back to the app shows the paused player, like any other manual pause.
    shouldResumeAfterForeground = false
    // The service is gone and the process may be killed next.
    queueForcedProgressFlush()
}

fun PlayerViewModel.onAppForegrounded() {
    isLiveUsageScreenActive = true
    timerStoppedHiddenPlayback = false
    endBackgroundPlayback()
    if (isAppInForeground) return
    isAppInForeground = true
    pendingRewindLostNotice?.takeIf { it.first == prepareRequestVersion }
        ?.let { showPlayerNotice(message = it.second) }
    pendingRewindLostNotice = null
    val restartAfterCast = restartAfterCastOnForeground && !receiverHasPlayback
    restartAfterCastOnForeground = false
    if (restartAfterCast) {
        resumeLocalPlaybackAfterCast()
    } else if (shouldResumeAfterForeground && !resumePrompt.value.show) {
        playerEngine.play()
    }
    shouldResumeAfterForeground = false
    deferredAutoPlay?.let { deferred ->
        deferredAutoPlay = null
        if (deferred.requestVersion == prepareRequestVersion) startAutoPlayCountdown(deferred.episode)
    }
}

fun PlayerViewModel.onPlayerScreenDisposed(): Job? {
    endBackgroundPlayback()
    reportLiveUsage(stop = true)
    isLiveUsageScreenActive = false
    restartAfterCastOnForeground = false
    // A held CH+/CH- must not commit its zap after the screen is gone.
    cancelPendingKeyRepeatZap()
    val progressFlush = queueForcedProgressFlush()
    // Re-entering the screen prepares the item again by itself.
    awaitingReturnFromExternalPlayer = false
    episodeSourceState.reset(prepareRequestVersion)
    clearPreloadWindow()
    if (terminalPlaybackCleanupStarted) {
        playerPlaybackContextCoordinator.clearSelectedCatchUpProgram()
        clearPlaybackTimers()
    } else {
        // Same-route re-entry keeps the replay and the user's sleep/idle timers; only terminal
        // cleanup (ViewModel cleared) discards them.
        rememberCatchUpPositionForReentry()
    }
    playerEngine.stopLiveTimeshift()
    stopLiveTranslationSession()
    liveOverlayAutoHidePaused = false
    // The screen is gone, even when navigation kept the ViewModelStore alive. Cancel any
    // in-flight preparation before it can finish and start playback in the background, and
    // pause the engine in case it was already playing. Terminal cleanup owns the engine and
    // may hand it back to a preview surface, so it skips these steps.
    if (!terminalPlaybackCleanupStarted) {
        playbackSessionCoordinator.invalidate()
        if (playerEngine.playbackState.value != PlaybackState.IDLE) {
            playerEngine.pause()
        }
    }
    return progressFlush
}

internal fun PlayerViewModel.clearPlaybackTimers() {
    stopPlaybackTimerJob?.cancel()
    idleStandbyTimerJob?.cancel()
    stopPlaybackTimerJob = null
    idleStandbyTimerJob = null
    stopPlaybackTimerEndsAtMs = 0L
    idleStandbyTimerEndsAtMs = 0L
    playbackTimerDefaultsApplied = false
    sleepTimerExitEmitted = false
    _sleepTimerUiState.value = SleepTimerUiState()
}

fun PlayerViewModel.handOffPlaybackToMultiView(): Job? {
    allowPlayingChannelInMultiView()
    val progressFlush = queueForcedProgressFlush()
    episodeSourceState.reset(prepareRequestVersion)
    clearPreloadWindow()
    // Keep the selected replay: returning from MultiView re-enters this route and must resume it.
    rememberCatchUpPositionForReentry()
    playerEngine.stopLiveTimeshift()
    stopLiveTranslationSession()
    playerPreviewCoordinator.clear(playerEngine)
    // Release the decoder and provider connection while MultiView tiles open. Invalidate the
    // session first so the stop cannot be treated as a failure; re-entry re-prepares through
    // resumeCurrentItemAfterReentry.
    playbackSessionCoordinator.invalidate()
    playerEngine.stop()
    return progressFlush
}

/** The channel on screen is already playing, so multi-view must not ask for its PIN again. */
private fun PlayerViewModel.allowPlayingChannelInMultiView() {
    val channel = currentChannel.value ?: return
    val protected = isPlayerChannelLocked(
        channel = channel,
        categories = availableCategoriesFlow.value,
        activeCategory = null,
        parentalControlLevel = 1,
        unlockedCategoryIds = emptySet(),
        unlockedChannelIds = emptySet()
    )
    if (protected) parentalControlManager.unlockChannel(channel.providerId, channel.id)
}

/**
 * The stream was handed to another app from the player's own button. Ours is closed, not just paused,
 * so an account that allows one connection lets the other app in.
 */
internal fun PlayerViewModel.handOffPlaybackToExternalPlayer() {
    if (castingFromThisPlayer) {
        pause()
        return
    }
    val returnPositionMs = externalReturnPositionMs(
        contentType = currentContentType,
        engineMediaIsCurrent = isEngineMediaForCurrentContent(readySideEffectsRequestVersion, prepareRequestVersion),
        positionMs = playerEngine.currentPosition.value
    )
    pendingProcessRestorePosition = returnPositionMs?.let { currentContentId to it }
    val flush = queueForcedProgressFlush()
    viewModelScope.launch {
        flush?.join()
        recordExternalStartIfMissing()
    }
    episodeSourceState.reset(prepareRequestVersion)
    clearPreloadWindow()
    rememberCatchUpPositionForReentry()
    playerEngine.stopLiveTimeshift()
    stopLiveTranslationSession()
    // Invalidate first, so the stop is not treated as a failure.
    playbackSessionCoordinator.invalidate()
    playerEngine.stop()
    awaitingReturnFromExternalPlayer = true
}

/**
 * History entry for an item played in another app. It reports no position back, so what is already
 * stored is kept and only the time of the start changes.
 */
internal suspend fun PlayerViewModel.recordExternalPlaybackStart() {
    if (currentContentType == ContentType.LIVE) {
        // A replay counts as watching its channel. Without the channel, the replay's own address
        // would be stored as the channel's.
        val channel = currentChannelFlow.value?.sanitizedForPlayer()
        if (!isCatchUpPlayback() || channel != null) recordActiveLivePlayback(channel)
        return
    }
    val reference = currentStremioPlaybackReference
    if (reference != null) {
        recordExternalStremioStart(reference)
        return
    }
    val started = buildPlaybackHistorySnapshot(positionMs = 0L, durationMs = 1L)
        ?.copy(resumePositionMs = 0L, totalDurationMs = 0L)
        ?: return
    val stored = playbackHistoryCoordinator.getPlaybackHistory(
        contentId = started.contentId,
        contentType = started.contentType,
        providerId = started.providerId,
        seriesId = started.seriesId,
        seasonNumber = started.seasonNumber,
        episodeNumber = started.episodeNumber
    )
    val result = playbackHistoryCoordinator.updateResumePosition(externalStartHistory(stored, started))
    logRepositoryFailure("Record external playback", result)
    logRepositoryFailure("Save external playback", playbackHistoryCoordinator.flushPendingProgress())
}

private suspend fun PlayerViewModel.recordExternalStremioStart(
    reference: com.streamvault.core.navigation.StremioPlaybackReference
) {
    val started = buildStremioPlaybackHistorySnapshot(
        reference = reference,
        positionMs = 0L,
        durationMs = 1L,
        title = currentTitle,
        posterUrl = currentArtworkUrl
    )?.copy(totalDurationMs = 0L) ?: return
    val stored = playbackHistoryCoordinator.getStremioPlaybackHistory(started.contentKey)
    logRepositoryFailure(
        "Record external playback",
        playbackHistoryCoordinator.saveStremioPlaybackHistory(externalStartStremioHistory(stored, started))
    )
}

/**
 * Brings back the item that [handOffPlaybackToExternalPlayer] closed, where the other app stopped
 * when it said so.
 */
internal fun PlayerViewModel.resumeAfterExternalPlayer(returned: ExternalPlaybackReturn? = null) {
    if (!awaitingReturnFromExternalPlayer) return
    awaitingReturnFromExternalPlayer = false
    if (returned != null && isForCurrentItem(returned)) {
        pendingProcessRestorePosition = currentContentId to returned.positionMs
    }
    keepInternalForNextPrepare = true
    resumeCurrentItemAfterReentry()
}

private fun PlayerViewModel.rememberCatchUpPositionForReentry() {
    if (isCatchUpPlayback.value) {
        playerPlaybackContextCoordinator.rememberCatchUpResumePosition(playerEngine.currentPosition.value)
    }
}

/**
 * The Stop key: playback ends together with the screen, so a live stream is not handed back to the
 * preview it came from, as Back would.
 */
internal fun PlayerViewModel.stopPlaybackByViewer() {
    stoppedByViewer = true
    playerEngine.pause()
}

/** True when the live preview took the running stream back. */
internal fun PlayerViewModel.cleanupAfterCleared(mainPlayerEngine: PlayerEngine): Boolean {
    terminalPlaybackCleanupStarted = true
    onPlayerScreenDisposed()
    channelInfoHideJob?.cancel()
    liveOverlayHideJob?.cancel()
    diagnosticsHideJob?.cancel()
    numericInputCommitJob?.cancel()
    numericInputFeedbackJob?.cancel()
    playerNoticeHideJob?.cancel()
    epgCoordinator.cancel()
    playlistJob?.cancel()
    controlsHideJob?.cancel()
    zapOverlayJob?.cancel()
    zapBufferWatchdogJob?.cancel()
    progressTrackingJob?.cancel()
    tokenRenewalJob?.cancel()
    aspectRatioJob?.cancel()
    recentChannelsJob?.cancel()
    lastVisitedCategoryJob?.cancel()
    playerThumbnailCoordinator.clearCache()

    return releaseOrHandBackEngine(mainPlayerEngine)
}

/** True when the live preview took the running stream back. */
internal fun PlayerViewModel.releaseOrHandBackEngine(mainPlayerEngine: PlayerEngine): Boolean {
    val activeEngine = playerEngine
    val channel = currentChannel.value
    val streamInfo = currentResolvedStreamInfo
    val reverseHandoffSource = playerPreviewCoordinator.consumeAdoptedHandoffSource()
    // Neither a handed back preview nor the shared main engine may keep asking this player for links.
    activeEngine.setStreamLinkRefresher(null)
    mainPlayerEngine.setStreamLinkRefresher(null)
    val canReverseHandoff = currentContentType == ContentType.LIVE
        && !stoppedByViewer
        && !isCatchUpPlayback.value
        && activeEngine !== mainPlayerEngine
        && channel != null
        && streamInfo != null
        && reverseHandoffSource != null
        && activeEngine.playbackState.value != PlaybackState.ERROR

    if (canReverseHandoff) {
        playerPreviewCoordinator.beginReverseHandoff(
            channel = channel!!,
            streamInfo = streamInfo!!,
            engine = activeEngine,
            source = reverseHandoffSource!!
        )
        mainPlayerEngine.resetForReuse()
    } else {
        playerPreviewCoordinator.discardPendingFullscreenHandoff(mainPlayerEngine)
        playerPreviewCoordinator.clear(activeEngine)
        if (activeEngine === mainPlayerEngine) {
            mainPlayerEngine.resetForReuse()
        } else {
            activeEngine.release()
            mainPlayerEngine.resetForReuse()
        }
    }
    return canReverseHandoff
}
