package com.streamvault.feature.playback.player

import com.streamvault.feature.playback.api.PlaybackSurfaceRefreshPort
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.StremioPlaybackHistoryRepository
import com.streamvault.domain.sync.progress.WatchProgressSync
import com.streamvault.domain.usecase.MarkAsWatched
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** Keeps player history reads and writes behind one feature-scoped boundary. */
class PlayerHistoryCoordinator @Inject constructor(
    private val repository: PlaybackHistoryRepository,
    private val stremioRepository: StremioPlaybackHistoryRepository,
    private val playbackSurfaceRefreshPort: PlaybackSurfaceRefreshPort,
    private val markAsWatched: MarkAsWatched,
    private val watchProgressSync: WatchProgressSync
) {
    internal suspend fun isIncognito(): Boolean = repository.isIncognitoModeEnabled()

    /** Asks for an upload of this device's progress now, after the player has flushed it. Never blocks. */
    internal fun requestImmediateProgressUpload() = watchProgressSync.requestPush(immediate = true)

    internal fun sampleLiveUsage(sample: com.streamvault.domain.model.LiveWatchSample) = repository.sampleLiveUsage(sample)

    internal fun recentlyWatchedByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistory>> =
        repository.getRecentlyWatchedLiveByProvider(providerId, limit)

    internal suspend fun getPlaybackHistory(
        contentId: Long,
        contentType: ContentType,
        providerId: Long,
        seriesId: Long?,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): PlaybackHistory? = repository.getPlaybackHistory(
        contentId = contentId,
        contentType = contentType,
        providerId = providerId,
        seriesId = seriesId,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber
    )

    internal suspend fun recordPlayback(history: PlaybackHistory): Result<Unit> =
        repository.recordPlayback(history)

    /** For a title that was played to its end. */
    internal suspend fun markAsWatched(history: PlaybackHistory): Result<Unit> =
        markAsWatched.invoke(history, playedToEnd = true)

    internal suspend fun updateResumePosition(history: PlaybackHistory): Result<Unit> =
        repository.updateResumePosition(history)

    internal suspend fun updateWatchNextProgress(history: PlaybackHistory) {
        playbackSurfaceRefreshPort.updateWatchNextProgress(history)
    }

    internal suspend fun flushPendingProgress(): Result<Unit> =
        repository.flushPendingProgress()

    internal suspend fun getStremioPlaybackHistory(contentKey: String): StremioPlaybackHistory? =
        stremioRepository.get(contentKey)

    /**
     * Saves nothing in incognito mode, like the provider history does itself. The check is here and
     * not in the Stremio repository, which also stores what the viewer sets by hand (watched, start over).
     */
    internal suspend fun saveStremioPlaybackHistory(history: StremioPlaybackHistory): Result<Unit> =
        if (isIncognito()) Result.success(Unit) else stremioRepository.save(history)

    internal suspend fun refreshPlaybackSurfaces() {
        playbackSurfaceRefreshPort.refreshWatchNext()
        playbackSurfaceRefreshPort.refreshRecommendations()
    }
}
