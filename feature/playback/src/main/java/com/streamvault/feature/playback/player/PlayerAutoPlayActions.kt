package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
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

internal data class DeferredAutoPlay(val episode: Episode, val requestVersion: Long)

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

internal suspend fun PlayerViewModel.persistPlaybackCompletion() {
    // Live channels never end and must not get watched state or a resume point.
    if (currentContentType == ContentType.LIVE) return
    val position = playerEngine.currentPosition.value
    val durationMs = resolveCompletionDurationMs(playerEngine.duration.value, position) ?: return
    if (currentStremioPlaybackReference != null) {
        val history = buildStremioPlaybackHistorySnapshot(
            positionMs = durationMs.coerceAtLeast(position),
            durationMs = durationMs,
            watched = true
        ) ?: return
        logRepositoryFailure(
            operation = "Mark Stremio playback watched",
            result = playbackHistoryCoordinator.saveStremioPlaybackHistory(history)
        )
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
        playbackHistoryCoordinator.refreshPlaybackSurfaces()
    }
}

internal fun PlayerViewModel.handlePlaybackEnded() {
    if (currentContentType == ContentType.LIVE) return
    val requestVersion = prepareRequestVersion
    playbackSessionScope(requestVersion)?.launch {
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
        for (remaining in seconds downTo 1) {
            _autoPlayCountdown.value = AutoPlayCountdownUiState(
                episode = episode,
                secondsRemaining = remaining
            )
            delay(1_000L)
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
