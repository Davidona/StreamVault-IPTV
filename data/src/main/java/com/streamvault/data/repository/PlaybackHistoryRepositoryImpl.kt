package com.streamvault.data.repository

import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.PlaybackHistoryRemovalDao
import com.streamvault.data.local.entity.PlaybackHistoryRemovalEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.mapper.toEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SeriesWatchState
import com.streamvault.domain.model.WatchedTitles
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.sync.progress.RemoteProgressChange
import com.streamvault.domain.sync.progress.RemoteProgressApplyResult
import com.streamvault.domain.sync.progress.SYNCABLE_PROGRESS_TYPES
import com.streamvault.domain.sync.progress.WatchProgressMergePolicy
import com.streamvault.domain.usecase.decidingSeriesRow
import com.streamvault.domain.usecase.isPlaybackFinished
import com.streamvault.domain.util.DEFAULT_PLAYBACK_COMPLETION_THRESHOLD
import com.streamvault.domain.util.isPlaybackComplete
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.xtream.XtreamUrlFactory

@Singleton
class PlaybackHistoryRepositoryImpl @Inject constructor(
    private val dao: PlaybackHistoryDao,
    private val preferencesRepository: PreferencesRepository,
    private val movieDao: MovieDao,
    private val episodeDao: EpisodeDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val liveWatchUsageRepository: com.streamvault.domain.repository.LiveWatchUsageRepository? = null,
    /** Records removed rows for watch progress sync; without it removals are simply not recorded. */
    private val removalDao: PlaybackHistoryRemovalDao? = null,
    /** Holds the watched state of Stremio titles, which "clear watch history" deletes too. */
    private val stremioAddonDao: com.streamvault.data.local.dao.StremioAddonDao? = null
) : PlaybackHistoryRepository {
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncableChanges = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val syncableHistoryChanges: Flow<Unit> = syncableChanges.asSharedFlow()
    private val pendingResumeUpdates = ConcurrentHashMap<PlaybackKey, PlaybackHistory>()
    private val pendingResumeUpdatesState = MutableStateFlow<Map<PlaybackKey, PlaybackHistory>>(emptyMap())
    private val pendingProgressMutex = Mutex()
    private val isIncognito: StateFlow<Boolean> =
        preferencesRepository.isIncognitoMode
            .stateIn(repositoryScope, SharingStarted.Eagerly, false)
    private val liveUsageRecorder = liveWatchUsageRepository?.let {
        LiveUsageRecorder(it, isIncognito, preferencesRepository.isIncognitoMode, repositoryScope) {
            Log.w(TAG, "Live watch-time persistence failed")
        }
    }

    override fun sampleLiveUsage(sample: com.streamvault.domain.model.LiveWatchSample) {
        liveUsageRecorder?.sample(sample)
    }

    init {
        repositoryScope.launch {
            while (currentCoroutineContext().isActive) {
                delay(RESUME_POSITION_FLUSH_INTERVAL_MS)
                try {
                    flushPendingResumeUpdates()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    // Keep the periodic actor alive. The latest in-memory progress remains
                    // pending and will be retried on the next interval or lifecycle flush.
                    Log.w(TAG, "Periodic playback progress flush failed", error)
                }
            }
        }
    }

    override suspend fun isIncognitoModeEnabled(): Boolean = preferencesRepository.isIncognitoMode.first()

    override fun getRecentlyWatched(limit: Int): Flow<List<PlaybackHistory>> {
        return mergedRecentHistory(
            persisted = dao.getRecentlyWatched(limit).map { list -> list.map { it.toDomain() } },
            limit = limit
        ) { true }
    }

    override suspend fun getRecentlyWatchedPage(offset: Int, limit: Int): List<PlaybackHistory> {
        require(offset >= 0)
        require(limit > 0)
        return pendingProgressMutex.withLock {
            flushPendingResumeUpdatesLocked()
            dao.getRecentlyWatchedPage(limit = limit, offset = offset).first().map { it.toDomain() }
        }
    }

    override fun getRecentlyWatchedByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistory>> {
        return mergedRecentHistory(
            persisted = dao.getRecentlyWatchedByProvider(providerId, limit).map { list -> list.map { it.toDomain() } },
            limit = limit
        ) { history -> history.providerId == providerId }
    }

    override fun getRecentlyWatchedLiveByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistory>> {
        return mergedRecentHistory(
            persisted = dao.getRecentlyWatchedLiveByProvider(providerId, limit)
                .map { list -> list.map { it.toDomain() } },
            limit = limit
        ) { history -> history.providerId == providerId && history.contentType == ContentType.LIVE }
    }

    override fun getRecentlyWatchedByProviders(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistory>> {
        if (providerIds.isEmpty()) {
            return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        return mergedRecentHistory(
            persisted = dao.getRecentlyWatchedByProviders(providerIds, limit).map { list -> list.map { it.toDomain() } },
            limit = limit
        ) { history -> history.providerId in providerIds }
    }

    override fun getContinueWatchingCandidates(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistory>> {
        if (providerIds.isEmpty() || limit <= 0) {
            return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        return mergedRecentHistory(
            persisted = dao.getContinueWatchingCandidates(providerIds, limit).map { list -> list.map { it.toDomain() } },
            limit = limit
        ) { history -> history.providerId in providerIds && history.contentType != ContentType.LIVE }
    }

    override fun getUnwatchedCount(providerId: Long, seriesId: Long): Flow<Int> {
        return episodeDao.getUnwatchedCount(
            providerId = providerId,
            seriesId = seriesId,
            completionThreshold = DEFAULT_PLAYBACK_COMPLETION_THRESHOLD
        )
    }

    override fun observeWatchedTitles(): Flow<WatchedTitles> =
        combine(dao.observeWatchedMovieIds(), dao.observeFullyWatchedSeriesIds()) { movies, series ->
            WatchedTitles(movieIds = movies.toSet(), seriesIds = series.toSet())
        }.distinctUntilChanged()

    override suspend fun getSeriesWatchState(seriesIds: List<Long>): SeriesWatchState {
        // Chunks of 400: one statement binds the list twice, and old SQLite allows 999 values.
        val chunks = seriesIds.distinct().chunked(400)
        return SeriesWatchState(
            inProgressIds = chunks.flatMapTo(mutableSetOf()) { dao.getInProgressSeriesIds(it) },
            fullyWatchedIds = chunks.flatMapTo(mutableSetOf()) { dao.getFullyWatchedSeriesIds(it) }
        )
    }

    override suspend fun getLatestEpisodeHistoryForSeries(providerId: Long, seriesId: Long): PlaybackHistory? {
        return getEpisodeHistoryForSeries(providerId, listOf(seriesId))
            .filter { it.seriesId == seriesId }
            .decidingSeriesRow()
    }

    override suspend fun getEpisodeHistoryForSeries(providerId: Long, seriesIds: List<Long>): List<PlaybackHistory> {
        // Chunks of 900: old SQLite allows 999 values.
        val persisted = seriesIds.distinct().chunked(900)
            .flatMap { dao.getEpisodeHistoryForSeriesIds(providerId, it) }
            .map { it.toDomain() }
        val pending = pendingResumeUpdates.values.filter {
            it.providerId == providerId && it.contentType == ContentType.SERIES_EPISODE &&
                (it.seriesId == null || it.seriesId in seriesIds)
        }
        // A position not written yet replaces the stored row.
        return (persisted.associateBy { it.contentId } + pending.associateBy { it.contentId }).values.toList()
    }

    override suspend fun getPlaybackHistory(
        contentId: Long,
        contentType: ContentType,
        providerId: Long,
        seriesId: Long?,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): PlaybackHistory? {
        val key = PlaybackKey(contentId, contentType, providerId)
        pendingResumeUpdates[key]?.let { return it }

        val directMatch = dao.get(contentId, contentType.name, providerId)?.toDomain()
        if (directMatch != null) {
            return directMatch
        }

        return when (contentType) {
            ContentType.MOVIE -> dao.getLatestMovieHistoryBySharedTmdb(contentId, providerId)?.toDomain()
            ContentType.SERIES -> dao.getLatestSeriesHistoryBySharedTmdb(contentId, providerId)?.toDomain()
            ContentType.SERIES_EPISODE -> {
                if (seriesId != null && seasonNumber != null && episodeNumber != null) {
                    dao.getLatestEpisodeHistoryByCoordinates(providerId, seriesId, seasonNumber, episodeNumber)
                        ?.toDomain()
                } else null
            }
            ContentType.LIVE,
            ContentType.VOD -> null
        }
    }

    override suspend fun markAsWatched(history: PlaybackHistory): Result<Unit> {
        return try {
            if (preferencesRepository.isIncognitoMode.first()) {
                return Result.success(Unit)
            }

            pendingProgressMutex.withLock {
                val key = history.playbackKey()
                val existing = pendingResumeUpdates[key]
                    ?: dao.get(history.contentId, history.contentType.name, history.providerId)?.toDomain()
                val resolvedTotalDuration = history.totalDurationMs.takeIf { it > 0L } ?: existing?.totalDurationMs ?: 0L
                val resolvedResumePosition = when {
                    resolvedTotalDuration > 0L -> resolvedTotalDuration
                    history.resumePositionMs > 0L -> history.resumePositionMs
                    else -> existing?.resumePositionMs ?: 0L
                }
                val updatedHistory = history.copy(
                    streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(history.streamUrl, history.providerId),
                    resumePositionMs = resolvedResumePosition,
                    totalDurationMs = resolvedTotalDuration,
                    watchCount = existing?.watchCount ?: history.watchCount,
                    watchedStatus = history.watchedStatus.takeIf { it == PlaybackWatchedStatus.COMPLETED_AUTO }
                        ?: PlaybackWatchedStatus.COMPLETED_MANUAL,
                    lastWatchedAt = System.currentTimeMillis()
                )
                transactionRunner.inTransaction {
                    dao.insertOrUpdate(updatedHistory.toEntity())
                    syncDenormalizedProgress(updatedHistory.contentId, updatedHistory.contentType, updatedHistory.providerId)
                }
                clearPendingResumeUpdateLocked(key)
                notifySyncableChange(updatedHistory.contentType)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to mark content as watched", e)
        }
    }

    override suspend fun setWatched(items: List<PlaybackHistory>, watched: Boolean): Result<Unit> {
        return try {
            val titles = items.filter { it.contentType in SYNCABLE_PROGRESS_TYPES }.distinctBy { it.playbackKey() }
            if (titles.isEmpty() || (watched && preferencesRepository.isIncognitoMode.first())) {
                return Result.success(Unit)
            }
            pendingProgressMutex.withLock {
                val now = System.currentTimeMillis()
                val recordRemovals = !watched && shouldRecordRemovals()
                val changed = mutableListOf<PlaybackKey>()
                transactionRunner.inTransaction {
                    for (title in titles) {
                        val key = title.playbackKey()
                        val stored = dao.get(title.contentId, title.contentType.name, title.providerId)?.toDomain()
                        val existing = pendingResumeUpdates[key] ?: stored
                        if (watched) {
                            if (existing?.isPlaybackFinished() == true) continue
                            dao.insertOrUpdate(title.markedByHand(existing, now).toEntity())
                        } else {
                            if (existing == null) continue
                            // The stored row carries the catalog keys; a pending one may lack them.
                            if (recordRemovals) recordRemovalFor(stored ?: existing, now)
                            dao.delete(title.contentId, title.contentType.name, title.providerId)
                        }
                        syncDenormalizedProgress(title.contentId, title.contentType, title.providerId)
                        changed += key
                    }
                }
                changed.forEach { pendingResumeUpdates.remove(it) }
                if (changed.isNotEmpty()) {
                    publishPendingResumeUpdates()
                    if (watched || recordRemovals) syncableChanges.tryEmit(Unit)
                }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to change the watched state", e)
        }
    }

    private fun PlaybackHistory.markedByHand(existing: PlaybackHistory?, now: Long): PlaybackHistory {
        val duration = existing?.totalDurationMs?.takeIf { it > 0L } ?: totalDurationMs
        return copy(
            streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(streamUrl, providerId),
            resumePositionMs = duration.takeIf { it > 0L } ?: existing?.resumePositionMs ?: 0L,
            totalDurationMs = duration,
            watchCount = existing?.watchCount ?: 1,
            watchedStatus = PlaybackWatchedStatus.COMPLETED_MANUAL,
            lastWatchedAt = now
        )
    }

    override suspend fun importTraktHistory(history: PlaybackHistory,
        identity: com.streamvault.domain.trakt.TraktMediaIdentity,
        match: com.streamvault.domain.trakt.TraktHistoryMatch): Result<Boolean> {
        return try {
            if (preferencesRepository.isIncognitoMode.first()) return Result.success(false)
            pendingProgressMutex.withLock {
                val key = history.playbackKey()
                val didImport = transactionRunner.inTransaction {
                    val existing = pendingResumeUpdates[key]
                        ?: dao.get(history.contentId, history.contentType.name, history.providerId)?.toDomain()
                    val candidate = com.streamvault.domain.trakt.TraktHistoryMergePolicy.importCandidate(
                        existing ?: history, identity, match) ?: return@inTransaction false
                    // A play from before the user cleared the history must not come back; a later one does.
                    if (existing == null &&
                        match.watchedAtMs <= (preferencesRepository.getHistoryClearedAtMs() ?: 0L)
                    ) return@inTransaction false
                    val imported = candidate.copy(streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(candidate.streamUrl, candidate.providerId))
                    dao.insertOrUpdate(imported.toEntity())
                    if (existing == null && wasRemovedSince(imported, match.watchedAtMs)) {
                        dao.delete(imported.contentId, imported.contentType.name, imported.providerId)
                        return@inTransaction false
                    }
                    syncDenormalizedProgress(imported.contentId, imported.contentType, imported.providerId)
                    true
                }
                if (didImport) clearPendingResumeUpdateLocked(key)
                Result.success(didImport)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.error("Failed to import Trakt history", failure)
        }
    }

    override suspend fun wasRemovedFromHistorySince(history: PlaybackHistory, watchedAtMs: Long): Result<Boolean> = try {
        pendingProgressMutex.withLock {
            Result.success(transactionRunner.inTransaction {
                if (dao.get(history.contentId, history.contentType.name, history.providerId) != null) {
                    return@inTransaction false
                }
                // The database fills in the catalog keys that removals are recorded under, so the row is
                // written for the lookup and taken out again.
                val probe = history.copy(
                    streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(history.streamUrl, history.providerId))
                dao.insertOrUpdate(probe.toEntity())
                val removed = wasRemovedSince(probe, watchedAtMs)
                dao.delete(probe.contentId, probe.contentType.name, probe.providerId)
                removed
            })
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.error("Failed to read history removals", failure)
    }

    override suspend fun recordPlayback(history: PlaybackHistory): Result<Unit> {
        return try {
            if (preferencesRepository.isIncognitoMode.first()) {
                return Result.success(Unit)
            }

            pendingProgressMutex.withLock {
                val key = history.playbackKey()
                val existing = pendingResumeUpdates[key]
                    ?: dao.get(history.contentId, history.contentType.name, history.providerId)?.toDomain()
                val updatedHistory = history.copy(
                    streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(history.streamUrl, history.providerId),
                    resumePositionMs = history.resumePositionMs.takeIf { it > 0L } ?: existing?.resumePositionMs ?: 0L,
                    totalDurationMs = history.totalDurationMs.takeIf { it > 0L } ?: existing?.totalDurationMs ?: 0L,
                    watchCount = (existing?.watchCount ?: 0) + 1,
                    watchedStatus = resolveWatchedStatus(
                        resumePositionMs = history.resumePositionMs.takeIf { it > 0L } ?: existing?.resumePositionMs ?: 0L,
                        totalDurationMs = history.totalDurationMs.takeIf { it > 0L } ?: existing?.totalDurationMs ?: 0L,
                        fallback = history.watchedStatus
                    ),
                    lastWatchedAt = System.currentTimeMillis()
                )
                transactionRunner.inTransaction {
                    dao.insertOrUpdate(updatedHistory.toEntity())
                    syncDenormalizedProgress(updatedHistory.contentId, updatedHistory.contentType, updatedHistory.providerId)
                }
                clearPendingResumeUpdateLocked(key)
                notifySyncableChange(updatedHistory.contentType)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to record playback history", e)
        }
    }

    override suspend fun updateResumePosition(history: PlaybackHistory): Result<Unit> {
        return try {
            if (preferencesRepository.isIncognitoMode.first()) {
                return Result.success(Unit)
            }

            pendingProgressMutex.withLock {
                val key = history.playbackKey()
                val existing = pendingResumeUpdates[key]
                    ?: dao.get(history.contentId, history.contentType.name, history.providerId)?.toDomain()
                if (existing != null && keepsWatchedMark(existing, history)) return@withLock

                val updatedHistory = history.copy(
                    streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(history.streamUrl, history.providerId),
                    watchCount = existing?.watchCount ?: 1,
                    watchedStatus = resolveWatchedStatus(
                        resumePositionMs = history.resumePositionMs,
                        totalDurationMs = history.totalDurationMs,
                        fallback = existing?.watchedStatus ?: history.watchedStatus
                    ),
                    lastWatchedAt = System.currentTimeMillis()
                )
                // Steady-state playback is memory-only. The periodic actor and lifecycle
                // boundaries flush this coalesced value to Room as one durable write.
                pendingResumeUpdates[key] = updatedHistory
                publishPendingResumeUpdates()
                notifySyncableChange(updatedHistory.contentType)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to update playback resume position", e)
        }
    }

    override suspend fun removeFromHistory(contentId: Long, contentType: ContentType, providerId: Long): Result<Unit> = try {
        pendingProgressMutex.withLock {
            if (contentType == ContentType.LIVE) liveUsageRecorder?.clearContent(providerId, contentId)
            val pending = pendingResumeUpdates.remove(PlaybackKey(contentId, contentType, providerId))
            val recordRemoval = contentType in SYNCABLE_PROGRESS_TYPES && shouldRecordRemovals()
            transactionRunner.inTransaction {
                if (recordRemoval) {
                    val stored = dao.get(contentId, contentType.name, providerId)?.toDomain()
                    (stored ?: pending)?.let { recordRemovalFor(it, System.currentTimeMillis()) }
                }
                dao.delete(contentId, contentType.name, providerId)
                syncDenormalizedProgress(contentId, contentType, providerId)
            }
            publishPendingResumeUpdates()
            if (recordRemoval) notifySyncableChange(contentType)
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to remove playback history item", e)
    }

    override suspend fun clearAllHistory(): Result<Unit> = try {
        pendingProgressMutex.withLock {
            liveUsageRecorder?.clearAll()
            val pendingSnapshot = pendingResumeUpdates.values.toList()
            pendingResumeUpdates.clear()
            val recordRemovals = shouldRecordRemovals()
            transactionRunner.inTransaction {
                if (recordRemovals) {
                    val removedAt = System.currentTimeMillis()
                    // Stored rows first: they carry the catalog keys; pending-only rows are the fallback.
                    val rows = LinkedHashMap<PlaybackKey, PlaybackHistory>()
                    pendingSnapshot.forEach { rows[it.playbackKey()] = it }
                    dao.getAllSync().forEach { entity -> entity.toDomain().let { rows[it.playbackKey()] = it } }
                    rows.values.forEach { recordRemovalFor(it, removedAt) }
                }
                dao.deleteAll()
                movieDao.resetAllWatchProgress()
                episodeDao.resetAllWatchProgress()
                stremioAddonDao?.clearWatchHistory()
            }
            // Outlasts the removal records, which sync prunes, and covers catalog copies that had no row.
            // Also kept in incognito mode: it says nothing about what was watched, and without it Trakt
            // and Stremio would bring the cleared history back later.
            preferencesRepository.setHistoryClearedAtMs(System.currentTimeMillis())
            publishPendingResumeUpdates()
            if (recordRemovals) syncableChanges.tryEmit(Unit)
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to clear playback history", e)
    }

    override suspend fun clearHistoryForProvider(providerId: Long): Result<Unit> = try {
        pendingProgressMutex.withLock {
            liveUsageRecorder?.clearProvider(providerId)
            pendingResumeUpdates.keys.removeIf { it.providerId == providerId }
            transactionRunner.inTransaction {
                dao.deleteByProvider(providerId)
                syncDenormalizedProgressForProvider(providerId)
            }
            publishPendingResumeUpdates()
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to clear provider playback history", e)
    }

    override suspend fun clearLiveHistoryForProvider(providerId: Long): Result<Unit> = try {
        pendingProgressMutex.withLock {
            liveUsageRecorder?.clearProvider(providerId)
            pendingResumeUpdates.keys.removeIf { it.providerId == providerId && it.contentType == ContentType.LIVE }
            dao.deleteByProviderAndType(providerId, ContentType.LIVE.name)
            publishPendingResumeUpdates()
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to clear live playback history", e)
    }

    override suspend fun flushPendingProgress(): Result<Unit> = try {
        flushPendingResumeUpdates()
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to flush pending progress", e)
    }

    private suspend fun flushPendingResumeUpdates() {
        pendingProgressMutex.withLock {
            flushPendingResumeUpdatesLocked()
        }
    }

    private suspend fun flushPendingResumeUpdatesLocked() {
        val snapshot = pendingResumeUpdates.toMap()
        if (snapshot.isEmpty()) return

        // One transaction per item: a single bad row (for example a provider that was deleted
        // while its content was playing, which violates the providers FK) must not roll back or
        // block every other pending resume position.
        var firstFailure: Throwable? = null
        var wroteSyncable = false
        snapshot.forEach { (key, history) ->
            try {
                transactionRunner.inTransaction {
                    dao.insertOrUpdate(history.toEntity())
                    syncDenormalizedProgress(history.contentId, history.contentType, history.providerId)
                }
                if (history.contentType in SYNCABLE_PROGRESS_TYPES) wroteSyncable = true
                pendingResumeUpdates.remove(key, history)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (constraint: android.database.sqlite.SQLiteConstraintException) {
                // The row can never be written (its provider is gone): drop it instead of retrying forever.
                Log.w(TAG, "Dropping unsaveable resume position for provider ${key.providerId}", constraint)
                pendingResumeUpdates.remove(key, history)
            } catch (error: Throwable) {
                // Keep the item pending for the next flush and carry on with the others.
                if (firstFailure == null) firstFailure = error
            }
        }
        publishPendingResumeUpdates()
        if (wroteSyncable) syncableChanges.tryEmit(Unit)
        firstFailure?.let { throw it }
    }

    private fun notifySyncableChange(contentType: ContentType) {
        if (contentType in SYNCABLE_PROGRESS_TYPES) syncableChanges.tryEmit(Unit)
    }

    /** Removal records are only kept where sync can use them, and never in incognito mode. */
    private suspend fun shouldRecordRemovals(): Boolean =
        removalDao != null && !preferencesRepository.isIncognitoMode.first()

    /** Upserts a removal record for a movie or episode row that has a provider key; call inside a transaction. */
    private suspend fun recordRemovalFor(history: PlaybackHistory, removedAt: Long) {
        if (history.contentType !in SYNCABLE_PROGRESS_TYPES) return
        val remoteId = history.remoteContentId?.takeIf { it.isNotBlank() } ?: return
        if (removalDao == null) return
        upsertRemovalKeepingNewest(
            PlaybackHistoryRemovalEntity(
                providerId = history.providerId,
                contentType = history.contentType,
                remoteContentId = remoteId,
                parentRemoteContentId = history.remoteSeriesId.orEmpty(),
                removedAt = removedAt
            )
        )
    }

    /**
     * Whether the title of the just inserted [history] row was removed from history at or after [watchedAtMs].
     * The row is read back because the database fills in the catalog keys that removals are recorded under.
     */
    private suspend fun wasRemovedSince(history: PlaybackHistory, watchedAtMs: Long): Boolean {
        val removals = removalDao ?: return false
        val stored = dao.get(history.contentId, history.contentType.name, history.providerId) ?: return false
        val remoteId = stored.remoteContentId?.takeIf { it.isNotBlank() } ?: return false
        val removedAt = removals.removedAt(
            providerId = history.providerId,
            contentType = history.contentType.name,
            remoteContentId = remoteId,
            parentRemoteContentId = stored.parentRemoteContentId.orEmpty()
        ) ?: return false
        return watchedAtMs <= removedAt
    }

    /**
     * Stores a removal unless a newer one is already recorded for the title: an older removal received from another
     * device must not move the record back, or a viewing between the two removals would bring the title back.
     * Call inside a transaction.
     */
    private suspend fun upsertRemovalKeepingNewest(removal: PlaybackHistoryRemovalEntity) {
        val removals = removalDao ?: return
        val known = removals.removedAt(
            providerId = removal.providerId,
            contentType = removal.contentType.name,
            remoteContentId = removal.remoteContentId,
            parentRemoteContentId = removal.parentRemoteContentId
        )
        if (known == null || removal.removedAt > known) removals.upsert(removal)
    }

    override suspend fun getSyncableHistory(limit: Int): List<PlaybackHistory> {
        if (limit <= 0) return emptyList()
        val newest = dao.getSyncable(limit)
        val unfinishedPlaces = limit * UNFINISHED_SYNC_SHARE_PERCENT / 100
        val unfinished = if (newest.size < limit) emptyList() else dao.getSyncableUnfinished(unfinishedPlaces)
        val persisted = (newest + unfinished).map { it.toDomain() }.associateBy { it.playbackKey() }
        val merged = LinkedHashMap(persisted)
        pendingResumeUpdates.values
            .filter { it.contentType in SYNCABLE_PROGRESS_TYPES }
            .forEach { pending ->
                val key = pending.playbackKey()
                val stored = persisted[key]
                // A progress save built by the player may lack the catalog keys the stored row has.
                val overlaid = pending.copy(
                    remoteContentId = pending.remoteContentId?.takeIf { it.isNotBlank() } ?: stored?.remoteContentId,
                    remoteSeriesId = pending.remoteSeriesId?.takeIf { it.isNotBlank() } ?: stored?.remoteSeriesId
                )
                if (!overlaid.remoteContentId.isNullOrBlank()) merged[key] = overlaid
            }
        val newestFirst = compareByDescending<PlaybackHistory> { it.lastWatchedAt }.thenByDescending { it.contentId }
        val rows = merged.values.sortedWith(newestFirst)
        if (rows.size <= limit) return rows
        val kept = rows.filterNot { it.isPlaybackFinished() }.take(unfinishedPlaces)
        return (kept + (rows - kept.toSet()).take(limit - kept.size)).sortedWith(newestFirst)
    }

    override suspend fun getHistoryRemovals(sinceMs: Long): List<com.streamvault.domain.sync.progress.PlaybackHistoryRemoval> =
        removalDao?.getSince(sinceMs).orEmpty().map {
            com.streamvault.domain.sync.progress.PlaybackHistoryRemoval(
                providerId = it.providerId,
                contentType = it.contentType,
                remoteContentId = it.remoteContentId,
                remoteSeriesId = it.parentRemoteContentId.takeIf { parent -> parent.isNotEmpty() },
                removedAt = it.removedAt
            )
        }

    override suspend fun pruneHistoryRemovals(beforeMs: Long): Result<Unit> = try {
        removalDao?.pruneBefore(beforeMs)
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to prune history removals", e)
    }

    override suspend fun applyRemoteProgress(
        changes: List<RemoteProgressChange>,
        nowMs: Long
    ): Result<RemoteProgressApplyResult> = try {
        if (changes.isEmpty() || preferencesRepository.isIncognitoMode.first()) {
            Result.success(RemoteProgressApplyResult(applied = 0))
        } else {
            pendingProgressMutex.withLock {
                val touched = mutableListOf<PlaybackKey>()
                var deferred = 0
                transactionRunner.inTransaction {
                    for (change in changes) {
                        when (change) {
                            is RemoteProgressChange.Upsert -> {
                                val candidate = change.candidate
                                val key = candidate.playbackKey()
                                val local = pendingResumeUpdates[key]
                                    ?: dao.get(candidate.contentId, candidate.contentType.name, candidate.providerId)?.toDomain()
                                if (WatchProgressMergePolicy.isDeferred(local, candidate.lastWatchedAt, nowMs)) {
                                    deferred++
                                    continue
                                }
                                val merged = WatchProgressMergePolicy.merge(local, candidate, nowMs) ?: continue
                                val toWrite = merged.copy(
                                    streamUrl = XtreamUrlFactory.sanitizePersistedStreamUrl(merged.streamUrl, merged.providerId)
                                )
                                dao.insertOrUpdate(toWrite.toEntity())
                                syncDenormalizedProgress(toWrite.contentId, toWrite.contentType, toWrite.providerId)
                                touched += key
                            }
                            is RemoteProgressChange.Remove -> {
                                // Keep the removal here too (no change signal): an older copy of the title from a
                                // third device is then dropped, and this device passes the removal on.
                                val remoteId = change.remoteContentId?.takeIf { it.isNotBlank() }
                                if (remoteId != null && change.contentType in SYNCABLE_PROGRESS_TYPES) {
                                    upsertRemovalKeepingNewest(
                                        PlaybackHistoryRemovalEntity(
                                            providerId = change.providerId,
                                            contentType = change.contentType,
                                            remoteContentId = remoteId,
                                            parentRemoteContentId = change.remoteSeriesId.orEmpty(),
                                            removedAt = change.removedAt
                                        )
                                    )
                                }
                                // Not in this device's catalog: there is no row to delete, only the record above.
                                val contentId = change.contentId ?: continue
                                val key = PlaybackKey(contentId, change.contentType, change.providerId)
                                val local = pendingResumeUpdates[key]
                                    ?: dao.get(contentId, change.contentType.name, change.providerId)?.toDomain()
                                if (WatchProgressMergePolicy.isDeferred(local, change.removedAt, nowMs)) {
                                    deferred++
                                    continue
                                }
                                if (!WatchProgressMergePolicy.shouldRemove(local, change.removedAt, nowMs)) continue
                                dao.delete(contentId, change.contentType.name, change.providerId)
                                syncDenormalizedProgress(contentId, change.contentType, change.providerId)
                                touched += key
                            }
                        }
                    }
                }
                // Only after the transaction committed: the written or deleted row now supersedes the pending one.
                touched.forEach { pendingResumeUpdates.remove(it) }
                if (touched.isNotEmpty()) publishPendingResumeUpdates()
                Result.success(RemoteProgressApplyResult(applied = touched.size, deferred = deferred))
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to apply remote watch progress", e)
    }

    private fun clearPendingResumeUpdateLocked(key: PlaybackKey) {
        if (pendingResumeUpdates.remove(key) != null) {
            publishPendingResumeUpdates()
        }
    }

    private fun publishPendingResumeUpdates() {
        pendingResumeUpdatesState.value = pendingResumeUpdates.toMap()
    }

    private fun mergedRecentHistory(
        persisted: Flow<List<PlaybackHistory>>,
        limit: Int,
        includePending: (PlaybackHistory) -> Boolean
    ): Flow<List<PlaybackHistory>> = combine(persisted, pendingResumeUpdatesState) { persistedItems, pendingItems ->
        val mergedByKey = LinkedHashMap<PlaybackKey, PlaybackHistory>()
        persistedItems.forEach { history ->
            mergedByKey[history.playbackKey()] = history
        }
        pendingItems.values
            .asSequence()
            .filter(includePending)
            .forEach { history ->
                mergedByKey[history.playbackKey()] = history
            }
        mergedByKey.values
            .sortedWith(
                compareByDescending<PlaybackHistory> { it.lastWatchedAt }
                    .thenByDescending { it.contentId }
                    .thenByDescending { it.contentType.name }
                    .thenByDescending { it.providerId }
            )
            .take(limit)
    }

    private suspend fun syncDenormalizedProgress(contentId: Long, contentType: ContentType, providerId: Long) {
        when (contentType) {
            ContentType.MOVIE -> movieDao.syncWatchProgressFromHistory(contentId, providerId)
            ContentType.SERIES_EPISODE -> episodeDao.syncWatchProgressFromHistory(contentId, providerId)
            else -> Unit
        }
    }


    private suspend fun syncDenormalizedProgressForProvider(providerId: Long) {
        movieDao.syncWatchProgressFromHistoryByProvider(providerId)
        episodeDao.syncWatchProgressFromHistoryByProvider(providerId)
    }
    /**
     * A watched title starts again from the beginning, so opening it and backing out saves a position near zero.
     * Such a save is ignored (mark, position and last-watched time stay) until a real rewatch has got somewhere.
     * Removing the title from history deletes the row, so it can be saved as unwatched again.
     */
    private fun keepsWatchedMark(existing: PlaybackHistory, update: PlaybackHistory): Boolean {
        val watched = existing.watchedStatus == PlaybackWatchedStatus.COMPLETED_AUTO ||
            existing.watchedStatus == PlaybackWatchedStatus.COMPLETED_MANUAL
        return watched &&
            update.resumePositionMs < MIN_REWATCH_POSITION_MS &&
            !isPlaybackComplete(update.resumePositionMs, update.totalDurationMs, DEFAULT_PLAYBACK_COMPLETION_THRESHOLD)
    }

    private fun resolveWatchedStatus(
        resumePositionMs: Long,
        totalDurationMs: Long,
        fallback: PlaybackWatchedStatus
    ): PlaybackWatchedStatus {
        if (totalDurationMs <= 0L) {
            return fallback
        }
        return if (isPlaybackComplete(resumePositionMs, totalDurationMs, DEFAULT_PLAYBACK_COMPLETION_THRESHOLD)) {
            PlaybackWatchedStatus.COMPLETED_AUTO
        } else {
            PlaybackWatchedStatus.IN_PROGRESS
        }
    }

    private companion object {
        const val TAG = "PlaybackHistoryRepository"
    }
}

private const val RESUME_POSITION_FLUSH_INTERVAL_MS = 30_000L
private const val MIN_REWATCH_POSITION_MS = 60_000L
private const val UNFINISHED_SYNC_SHARE_PERCENT = 40

private data class PlaybackKey(
    val contentId: Long,
    val contentType: ContentType,
    val providerId: Long
)

private fun PlaybackHistory.playbackKey(): PlaybackKey =
    PlaybackKey(contentId = contentId, contentType = contentType, providerId = providerId)
