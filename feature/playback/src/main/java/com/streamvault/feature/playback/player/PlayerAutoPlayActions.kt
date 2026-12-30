package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.feature.playback.R
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val AUTO_PLAY_MIN_WATCHED_MS = 5_000L
private const val AUTO_PLAY_COUNTDOWN_SECONDS = 10

/**
 * Accumulates real elapsed playing time for the current playback session, so seeking to the end
 * or an item that ends immediately is not mistaken for a watched episode.
 */
internal class PlaybackWatchTimeTracker(
    private val elapsedRealtimeMs: () -> Long = android.os.SystemClock::elapsedRealtime
) {
    private var accumulatedMs = 0L
    private var playingSinceMs: Long? = null

    @Synchronized
    fun onPlayingChanged(isPlaying: Boolean) {
        val since = playingSinceMs
        if (isPlaying) {
            if (since == null) playingSinceMs = elapsedRealtimeMs()
        } else if (since != null) {
            accumulatedMs += (elapsedRealtimeMs() - since).coerceAtLeast(0L)
            playingSinceMs = null
        }
    }

    @Synchronized
    fun watchedMs(): Long {
        val since = playingSinceMs ?: return accumulatedMs
        return accumulatedMs + (elapsedRealtimeMs() - since).coerceAtLeast(0L)
    }

    @Synchronized
    fun reset() {
        accumulatedMs = 0L
        playingSinceMs = null
    }
}

internal fun hasWatchedEnoughForAutoPlay(watchedMs: Long): Boolean = watchedMs >= AUTO_PLAY_MIN_WATCHED_MS

/**
 * Whether the next-episode countdown waits because playback is paused, by any input, the media
 * session or audio focus. A player that reached the end is not paused, and one that only buffers
 * is not either unless the viewer paused it.
 */
internal fun isAutoPlayCountdownHeld(
    playbackState: PlaybackState,
    isPlaying: Boolean,
    pausedByUser: Boolean
): Boolean = !isPlaying && playbackState != PlaybackState.ENDED &&
    (pausedByUser || playbackState == PlaybackState.READY)

/** Counts [seconds] down, standing still while [isHeld] and going on from there afterwards. */
internal suspend fun runAutoPlayCountdown(
    seconds: Int,
    isHeld: () -> Boolean,
    onTick: (remaining: Int) -> Unit
) {
    var remaining = seconds
    while (remaining > 0) {
        onTick(remaining)
        delay(1_000L)
        if (!isHeld()) remaining--
    }
}

internal data class DeferredAutoPlay(val episode: Episode, val requestVersion: Long)

/** A watched mark saved for the item of [requestVersion] while it was at [positionMs]. */
internal data class PersistedCompletion(val requestVersion: Long, val positionMs: Long)

/**
 * Whether the progress save made when switching items would undo the watched mark just saved: the item is
 * the one that was marked and playback has not gone back before the point where it was marked. A credits
 * countdown marks an episode while it is short of the completion threshold, so saving that position again
 * would bring the episode back as in progress (#411). After a seek back the user is re-watching, so the save
 * goes ahead.
 */
internal fun isSwitchSaveCoveredByCompletion(
    completion: PersistedCompletion?,
    requestVersion: Long,
    positionMs: Long
): Boolean = completion != null &&
    completion.requestVersion == requestVersion &&
    positionMs >= completion.positionMs

/**
 * Duration to record when an item ends. VOD served without a duration (progressive TS, chunked
 * HTTP) reports <= 0 / C.TIME_UNSET; the end position is then the best available length.
 * Returns null when neither is usable, so nothing is recorded.
 */
internal fun resolveCompletionDurationMs(durationMs: Long, positionMs: Long): Long? = when {
    durationMs > 0L -> durationMs
    positionMs > 0L -> positionMs
    else -> null
}

/** An item that stops before this share of its known duration did not play to the end. */
private const val PLAYED_TO_END_FRACTION = 0.9

/**
 * Whether the engine's end of stream came too early to be the end of the item, as when a server
 * closes the connection partway. Without a known duration there is nothing to compare with.
 */
internal fun isEndedShortOfDuration(positionMs: Long, durationMs: Long): Boolean =
    durationMs > 0L && positionMs < durationMs * PLAYED_TO_END_FRACTION

internal suspend fun PlayerViewModel.persistPlaybackCompletion() {
    // Live channels never end and must not get watched state or a resume point.
    if (currentContentType == ContentType.LIVE) return
    val requestVersion = prepareRequestVersion
    val position = playerEngine.currentPosition.value
    val durationMs = resolveCompletionDurationMs(playerEngine.duration.value, position) ?: return
    if (currentStremioPlaybackReference != null) {
        val history = buildStremioPlaybackHistorySnapshot(
            positionMs = durationMs.coerceAtLeast(position),
            durationMs = durationMs,
            watched = true
        ) ?: return
        val result = playbackHistoryCoordinator.saveStremioPlaybackHistory(history)
        logRepositoryFailure(
            operation = "Mark Stremio playback watched",
            result = result
        )
        if (result.isSuccess) persistedCompletion = PersistedCompletion(requestVersion, position)
        return
    }
    val completedHistory = buildPlaybackHistorySnapshot(
        positionMs = durationMs.coerceAtLeast(position),
        durationMs = durationMs
    ) ?: return
    val result = playbackHistoryCoordinator.markAsWatched(completedHistory)
    logRepositoryFailure(
        operation = "Mark playback watched",
        result = result
    )
    if (result.isSuccess) {
        persistedCompletion = PersistedCompletion(requestVersion, position)
        playbackHistoryCoordinator.refreshPlaybackSurfaces()
    }
}

internal fun PlayerViewModel.handlePlaybackEnded() {
    // A replay has the LIVE content type but does end.
    if (isCatchUpPlayback()) {
        handleCatchUpEnded()
        return
    }
    if (currentContentType == ContentType.LIVE) {
        // Live TV has no end: the player already reconnected and the provider closed the stream again.
        showPlaybackFailure(appContext.getString(R.string.player_error_network))
        return
    }
    val requestVersion = prepareRequestVersion
    playbackSessionScope(requestVersion)?.launch {
        // A running countdown means the viewer already reached the credits.
        if (autoPlayCountdownJob?.isActive != true &&
            isEndedShortOfDuration(playerEngine.currentPosition.value, playerEngine.duration.value)
        ) {
            // Keep the resume point, and offer Retry instead of counting the item as watched.
            queueForcedProgressFlush()?.join()
            if (requestVersion == prepareRequestVersion && playerEngine.playbackState.value == PlaybackState.ENDED) {
                showPlaybackFailure(appContext.getString(R.string.player_error_network))
            }
            return@launch
        }
        persistPlaybackCompletion()
        if (currentStremioPlaybackReference != null && autoPlayNextEpisodeEnabled) {
            try {
                if (tryNextStremioEpisode()) return@launch
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel
            } catch (_: Exception) {}
        }
        if (currentContentType == ContentType.SERIES_EPISODE) {
            if (hasWatchedEnoughForAutoPlay(watchTimeTracker.watchedMs())) {
                val next = nextEpisode.value
                if (next != null && autoPlayNextEpisodeEnabled && !creditsAutoPlayTriggeredForSession) {
                    startAutoPlayCountdown(next)
                }
            }
        }
        if (autoPlayCountdownJob?.isActive == true) return@launch
        if (requestVersion == prepareRequestVersion && playerEngine.playbackState.value == PlaybackState.ENDED) {
            _playbackCompleted.value = true
        }
    }
}

internal fun PlayerViewModel.handleCreditsChapterObservation(
    observation: PlayerChapterObservation
) {
    if (readySideEffectsRequestVersion != prepareRequestVersion) {
        return
    }
    if (shouldRearmEndOfEpisodeAutoPlay(
            positionMs = observation.positionMs,
            durationMs = observation.durationMs,
            triggered = endOfEpisodeAutoPlayTriggered,
            countdownActive = autoPlayCountdownJob?.isActive == true
        )
    ) {
        endOfEpisodeAutoPlayTriggered = false
        creditsAutoPlayTriggeredForSession = false
    }
    if (shouldStartEndOfEpisodeAutoPlay(
            positionMs = observation.positionMs,
            durationMs = observation.durationMs,
            alreadyTriggered = creditsAutoPlayTriggeredForSession,
            hasNextEpisode = observation.nextEpisode != null,
            autoPlayEnabled = observation.autoPlayEnabled,
            contentType = currentContentType,
            hasWatchedEnough = hasWatchedEnoughForAutoPlay(watchTimeTracker.watchedMs())
        )
    ) {
        val nextEpisode = observation.nextEpisode ?: return
        creditsAutoPlayTriggeredForSession = true
        endOfEpisodeAutoPlayTriggered = true
        // Completion is persisted only when the countdown finishes (or playback ends), so cancelling keeps progress.
        startAutoPlayCountdown(
            episode = nextEpisode,
            seconds = endOfEpisodeCountdownSeconds(observation.positionMs, observation.durationMs)
        )
        return
    }
    val currentChapter = findCreditsChapter(
        chapters = observation.chapters,
        positionMs = observation.positionMs,
        durationMs = observation.durationMs
    )
    if (!shouldStartCreditsAutoPlay(
            currentChapter = currentChapter,
            lastTriggeredChapterStartMs = lastTriggeredCreditsChapterStartMs,
            hasNextEpisode = observation.nextEpisode != null,
            autoPlayEnabled = observation.autoPlayEnabled,
            contentType = currentContentType
        )
    ) {
        return
    }

    val nextEpisode = observation.nextEpisode ?: return
    lastTriggeredCreditsChapterStartMs = currentChapter?.startTimeMs
    creditsAutoPlayTriggeredForSession = true
    startAutoPlayCountdown(nextEpisode)
}

internal fun PlayerViewModel.startAutoPlayCountdown(
    episode: Episode,
    seconds: Int = AUTO_PLAY_COUNTDOWN_SECONDS
) {
    autoPlayCountdownJob?.cancel()
    val requestVersion = prepareRequestVersion
    autoPlayCountdownJob = playbackSessionScope()?.launch {
        runAutoPlayCountdown(
            seconds = seconds,
            isHeld = {
                isAutoPlayCountdownHeld(
                    playbackState = playerEngine.playbackState.value,
                    isPlaying = playerEngine.isPlaying.value,
                    pausedByUser = webhookState.userPaused
                )
            }
        ) { remaining ->
            _autoPlayCountdown.value = AutoPlayCountdownUiState(
                episode = episode,
                secondsRemaining = remaining
            )
        }
        _autoPlayCountdown.value = null
        if (!isAppInForeground) {
            // Never start the next episode behind the Home screen; onAppForegrounded re-arms it.
            deferredAutoPlay = DeferredAutoPlay(episode, requestVersion)
            return@launch
        }
        persistPlaybackCompletion()
        playEpisode(episode, showResumePrompt = false)
    }
}

fun PlayerViewModel.cancelAutoPlay() {
    deferredAutoPlay = null
    autoPlayCountdownJob?.cancel()
    autoPlayCountdownJob = null
    _autoPlayCountdown.value = null
}

fun PlayerViewModel.playNextEpisodeNow() {
    val episode = autoPlayCountdown.value?.episode ?: nextEpisode.value ?: return
    val countdownWasRunning = autoPlayCountdown.value != null
    cancelAutoPlay()
    if (countdownWasRunning) {
        playbackSessionScope()?.launch {
            persistPlaybackCompletion()
            playEpisode(episode, showResumePrompt = false)
        }
        return
    }
    playEpisode(episode, showResumePrompt = false)
}
