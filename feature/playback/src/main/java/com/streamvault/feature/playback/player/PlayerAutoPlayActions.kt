package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val AUTO_PLAY_MIN_WATCHED_MS = 5_000L
private const val AUTO_PLAY_COUNTDOWN_SECONDS = 10

internal suspend fun PlayerViewModel.persistPlaybackCompletion() {
    val durationMs = playerEngine.duration.value
    if (currentStremioPlaybackReference != null) {
        val history = buildStremioPlaybackHistorySnapshot(
            positionMs = durationMs.coerceAtLeast(playerEngine.currentPosition.value),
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
        positionMs = durationMs.coerceAtLeast(playerEngine.currentPosition.value),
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
            val position = playerEngine.currentPosition.value
            val duration = playerEngine.duration.value
            if (position > AUTO_PLAY_MIN_WATCHED_MS || duration > 0L) {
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
    if (shouldStartEndOfEpisodeAutoPlay(
            positionMs = observation.positionMs,
            durationMs = observation.durationMs,
            alreadyTriggered = creditsAutoPlayTriggeredForSession,
            hasNextEpisode = observation.nextEpisode != null,
            autoPlayEnabled = observation.autoPlayEnabled,
            contentType = currentContentType
        )
    ) {
        val nextEpisode = observation.nextEpisode ?: return
        creditsAutoPlayTriggeredForSession = true
        playbackSessionScope()?.launch {
            persistPlaybackCompletion()
        }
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
    playbackSessionScope()?.launch {
        persistPlaybackCompletion()
    }
    startAutoPlayCountdown(nextEpisode)
}

internal fun PlayerViewModel.startAutoPlayCountdown(
    episode: Episode,
    seconds: Int = AUTO_PLAY_COUNTDOWN_SECONDS
) {
    autoPlayCountdownJob?.cancel()
    autoPlayCountdownJob = playbackSessionScope()?.launch {
        for (remaining in seconds downTo 1) {
            _autoPlayCountdown.value = AutoPlayCountdownUiState(
                episode = episode,
                secondsRemaining = remaining
            )
            delay(1_000L)
        }
        _autoPlayCountdown.value = null
        playEpisode(episode, showResumePrompt = false)
    }
}

fun PlayerViewModel.cancelAutoPlay() {
    autoPlayCountdownJob?.cancel()
    autoPlayCountdownJob = null
    _autoPlayCountdown.value = null
}

fun PlayerViewModel.playNextEpisodeNow() {
    val episode = autoPlayCountdown.value?.episode ?: nextEpisode.value ?: return
    cancelAutoPlay()
    playEpisode(episode, showResumePrompt = false)
}
