package com.streamvault.data.trakt

import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.titleOrCode
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.trakt.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Manual additive import. All network pages are staged before the first local write. */
@Singleton
class TraktHistorySyncService @Inject constructor(
    private val account: TraktAccount,
    private val source: TraktHistorySource,
    private val movies: MovieDao,
    private val series: SeriesDao,
    private val episodes: EpisodeDao,
    private val history: PlaybackHistoryRepository,
    /** Holds the upload mark; without it every completion missing on Trakt is uploaded. */
    private val preferences: PreferencesRepository? = null,
) : TraktHistorySync {
    private val mutex = Mutex()
    override suspend fun sync(): TraktHistorySyncResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            var imported = 0
            var uploaded = 0
            try {
                if (history.isIncognitoModeEnabled()) {
                    return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.INCOGNITO)
                }
                val owner = account.state.value.username?.takeIf { account.state.value.connected }
                    ?: return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.DISCONNECTED)
                fun sameAccount() = account.state.value.connected && account.state.value.username == owner
                val entries = mutableListOf<TraktHistoryEntry>()
                var skipped = 0
                for (page in 1..MAX_REMOTE_HISTORY_PAGES) {
                    if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.ACCOUNT_CHANGED)
                    when (val result = source.history(page)) {
                        is TraktHistoryResult.Success -> {
                            val remotePage = result.history
                            if (remotePage.page != page || remotePage.entries.size > TRAKT_HISTORY_PAGE_SIZE ||
                                remotePage.skippedEntries !in 0..(TRAKT_HISTORY_PAGE_SIZE - remotePage.entries.size)
                            ) {
                                return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.READ_FAILED)
                            }
                            val totalRows = entries.size + skipped + remotePage.entries.size + remotePage.skippedEntries
                            if (totalRows > MAX_REMOTE_HISTORY_ROWS ||
                                (remotePage.hasMore && page == MAX_REMOTE_HISTORY_PAGES)
                            ) {
                                return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.READ_LIMIT)
                            }
                            entries += remotePage.entries
                            skipped += remotePage.skippedEntries
                            if (!remotePage.hasMore) break
                        }
                        else -> return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.READ_FAILED)
                    }
                }
                if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.ACCOUNT_CHANGED)
                val index = TraktHistoryIndex(entries)
                val identities = entries.mapTo(linkedSetOf()) { it.media }
                val movieIds = identities.filterIsInstance<TraktMediaIdentity.MovieId>().map { it.tmdbId }
                val showIds = identities.filterIsInstance<TraktMediaIdentity.EpisodeId>().map { it.showTmdbId }.distinct()
                val movieRows = movieIds.chunked(400).flatMap { movies.getByTmdbIdsSync(it) }.groupBy { it.tmdbId }
                val showRows = showIds.chunked(400).flatMap { series.getByTmdbIdsSync(it) }.map { it.toDomain() }.groupBy { it.tmdbId }
                val episodeCache = mutableMapOf<Long, List<com.streamvault.domain.model.Episode>>()
                var unchanged = 0
                var unmatched = 0
                for (identity in identities) {
                    if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.ACCOUNT_CHANGED, imported)
                    val match = index.find(identity)
                    if (match == null) { unmatched++; continue }
                    val candidates = when (identity) {
                        is TraktMediaIdentity.MovieId -> movieRows[identity.tmdbId].orEmpty().map { row ->
                            val movie = row.toDomain()
                            PlaybackHistory(contentId = movie.id, contentType = ContentType.MOVIE,
                                providerId = movie.providerId, title = movie.name, posterUrl = movie.posterUrl,
                                streamUrl = movie.streamUrl, totalDurationMs = movie.durationSeconds.toLong() * 1000,
                                resumePositionMs = movie.watchProgress, lastWatchedAt = movie.lastWatchedAt,
                                watchCount = row.watchCount.coerceAtLeast(1))
                        }
                        is TraktMediaIdentity.EpisodeId -> showRows[identity.showTmdbId].orEmpty().flatMap { show ->
                            val localEpisodes = episodeCache[show.id] ?: episodes.getEntitiesBySeriesSync(show.id)
                                .map { it.toDomain() }.also { episodeCache[show.id] = it }
                            localEpisodes.filter { TraktMediaIdentityResolver.episode(show, it) == identity }.map { episode ->
                                PlaybackHistory(contentId = episode.id, contentType = ContentType.SERIES_EPISODE,
                                    providerId = episode.providerId, title = "${show.name} - ${episode.titleOrCode()}",
                                    posterUrl = episode.coverUrl ?: show.posterUrl, streamUrl = episode.streamUrl,
                                    totalDurationMs = episode.durationSeconds.toLong() * 1000, seriesId = show.id,
                                    seasonNumber = episode.seasonNumber, episodeNumber = episode.episodeNumber,
                                    resumePositionMs = episode.watchProgress, lastWatchedAt = episode.lastWatchedAt)
                            }
                        }
                    }
                    if (candidates.isEmpty()) unmatched++
                    // Removing one provider's copy removes the title: its other copies must not bring it back.
                    val removed = candidates.size > 1 && candidates.any {
                        (history.wasRemovedFromHistorySince(it, match.watchedAtMs) as? Result.Success)?.data == true
                    }
                    for (candidate in candidates) {
                        if (removed && history.getPlaybackHistory(
                                candidate.contentId, candidate.contentType, candidate.providerId) == null
                        ) {
                            unchanged++
                            continue
                        }
                        if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.ACCOUNT_CHANGED, imported)
                        when (val result = history.importTraktHistory(candidate, identity, match)) {
                            is Result.Success -> if (result.data) imported++ else unchanged++
                            else -> return@withLock TraktHistorySyncResult.Failure(TraktSyncFailure.IMPORT_FAILED, imported)
                        }
                    }
                }
                // Upload only the newest durable completion per exact media identity. Existing
                // Trakt entries (including imported entries) are reconciled before any POST.
                if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(
                    TraktSyncFailure.ACCOUNT_CHANGED, imported, uploaded)
                val firstLocalRows = history.getRecentlyWatched(limit = LOCAL_HISTORY_PAGE_SIZE + 1).first()
                var localRows = firstLocalRows.take(LOCAL_HISTORY_PAGE_SIZE)
                var localOffset = localRows.size
                var hasMoreLocalRows = firstLocalRows.size > LOCAL_HISTORY_PAGE_SIZE
                val localEpisodes = mutableMapOf<Long, List<com.streamvault.domain.model.Episode>>()
                val newestByIdentity = linkedMapOf<TraktMediaIdentity, TraktHistoryUpload>()
                val coverageToleranceByIdentity = mutableMapOf<TraktMediaIdentity, Long>()
                var unresolvedLocal = 0
                // Older than the mark says nothing about these: they were never compared with Trakt.
                val uploadMark = preferences?.getTraktUploadMarkMs(owner) ?: 0L
                val remembered = preferences?.getTraktUnresolvedCompletions(owner).orEmpty()
                val stillUnresolved = mutableListOf<Pair<String, Long>>()
                val rememberedByIdentity = mutableMapOf<TraktMediaIdentity, Pair<String, Long>>()
                while (localRows.isNotEmpty()) {
                    if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(
                        TraktSyncFailure.ACCOUNT_CHANGED, imported, uploaded)
                    val completedRows = localRows.filter { row ->
                        row.providerId > 0 && row.lastWatchedAt > 0 &&
                            row.watchedStatus in setOf(
                                PlaybackWatchedStatus.COMPLETED_AUTO,
                                PlaybackWatchedStatus.COMPLETED_MANUAL,
                            )
                    }
                    val movieIdsToResolve = completedRows
                        .filter { it.contentType == ContentType.MOVIE }
                        .map { it.contentId }
                        .distinct()
                    val localMovies = movieIdsToResolve.chunked(400)
                        .flatMap { movies.getByIdsSync(it) }
                        .associateBy { it.id }
                    val showIdsToResolve = completedRows
                        .filter { it.contentType == ContentType.SERIES_EPISODE }
                        .mapNotNull { it.seriesId }
                        .distinct()
                    val localShows = showIdsToResolve.chunked(400)
                        .flatMap { series.getByIdsSync(it) }
                        .map { it.toDomain() }
                        .associateBy { it.id }
                    for (row in completedRows) {
                        val identity = when (row.contentType) {
                            ContentType.MOVIE -> localMovies[row.contentId]?.toDomain()
                                ?.let(TraktMediaIdentityResolver::movie)
                            ContentType.SERIES_EPISODE -> {
                                val showId = row.seriesId
                                val show = showId?.let(localShows::get)
                                val episode = if (showId == null) null else (localEpisodes[showId]
                                    ?: episodes.getEntitiesBySeriesSync(showId).map { it.toDomain() }
                                        .also { localEpisodes[showId] = it })
                                    .firstOrNull { it.id == row.contentId && it.providerId == row.providerId }
                                if (show != null && episode != null) {
                                    TraktMediaIdentityResolver.episode(show, episode)
                                } else null
                            }
                            else -> null
                        }
                        val rowKey = "${row.contentType.name}:${row.providerId}:${row.contentId}"
                        if (identity == null) {
                            unresolvedLocal++
                            if (row.lastWatchedAt > uploadMark || rowKey in remembered) {
                                stillUnresolved += rowKey to row.lastWatchedAt
                            }
                        } else {
                            val upload = TraktHistoryUpload(identity, row.lastWatchedAt)
                            val existing = newestByIdentity[identity]
                            if (existing == null || upload.watchedAtMs > existing.watchedAtMs) {
                                newestByIdentity[identity] = upload
                                if (rowKey in remembered) {
                                    rememberedByIdentity[identity] = rowKey to row.lastWatchedAt
                                } else {
                                    rememberedByIdentity.remove(identity)
                                }
                                coverageToleranceByIdentity[identity] =
                                    TraktHistoryIndex.scrobbleCoverageToleranceMs(row.totalDurationMs)
                            }
                        }
                    }

                    if (!hasMoreLocalRows) break
                    if (history.isIncognitoModeEnabled()) return@withLock TraktHistorySyncResult.Failure(
                        TraktSyncFailure.INCOGNITO, imported, uploaded)
                    localRows = history.getRecentlyWatchedPage(
                        offset = localOffset,
                        limit = LOCAL_HISTORY_PAGE_SIZE,
                    )
                    localOffset += localRows.size
                    hasMoreLocalRows = localRows.size == LOCAL_HISTORY_PAGE_SIZE
                }
                // A scrobbled play is recorded when STOP is sent, before lastWatchedAt stops moving.
                // Older than the mark but not on Trakt means it was deleted there: leave it deleted.
                val missingEvents = newestByIdentity.values.filterNot {
                    (it.watchedAtMs <= uploadMark && it.media !in rememberedByIdentity) ||
                        index.contains(it.media, it.watchedAtMs, coverageToleranceByIdentity[it.media] ?: 0L)
                }
                // Titles Trakt did not know go last, so they cannot take every slot and hold the others back.
                val unknownBefore = preferences?.getTraktUnknownUploads(owner).orEmpty()
                val (retries, untried) = missingEvents.partition { it.media.toString() in unknownBefore }
                val uploadBatch = (untried + retries).take(MAX_UPLOADS_PER_SYNC)
                if (!sameAccount()) return@withLock TraktHistorySyncResult.Failure(
                    TraktSyncFailure.ACCOUNT_CHANGED, imported, uploaded)
                if (history.isIncognitoModeEnabled()) return@withLock TraktHistorySyncResult.Failure(
                    TraktSyncFailure.INCOGNITO, imported, uploaded)
                if (uploadBatch.isNotEmpty()) {
                    when (val result = source.upload(owner, uploadBatch)) {
                        is TraktHistoryUploadResult.Success -> {
                            uploaded += result.uploaded
                            val unknownNow = unknownBefore - uploadBatch.map { it.media.toString() }.toSet() +
                                result.unknown.map { it.toString() }
                            if (unknownNow != unknownBefore) preferences?.setTraktUnknownUploads(
                                owner, unknownNow.toList().takeLast(MAX_REMEMBERED_UNKNOWN).toSet())
                            unmatched += result.unmatched + unresolvedLocal
                        }
                        TraktHistoryUploadResult.Disconnected -> return@withLock TraktHistorySyncResult.Failure(
                            TraktSyncFailure.DISCONNECTED, imported, uploaded)
                        TraktHistoryUploadResult.Failed -> return@withLock TraktHistorySyncResult.Failure(
                            TraktSyncFailure.UPLOAD_FAILED, imported, uploaded)
                    }
                } else {
                    unmatched += unresolvedLocal
                }
                // Before the mark moves: what has no number, or waits for the next batch, is kept. Rows
                // that were sent, are on Trakt or are gone drop out.
                val waiting = (untried + retries).drop(MAX_UPLOADS_PER_SYNC)
                    .mapNotNull { rememberedByIdentity[it.media] }
                val keep = (stillUnresolved + waiting)
                    .sortedByDescending { it.second }
                    .take(MAX_REMEMBERED_UNRESOLVED)
                    .mapTo(mutableSetOf()) { it.first }
                if (keep != remembered) preferences?.setTraktUnresolvedCompletions(owner, keep)
                // Only once nothing is left over: a backlog larger than one batch continues next time.
                if (untried.size <= MAX_UPLOADS_PER_SYNC) {
                    // Never beyond now, so a row from a device with a wrong clock cannot hide later viewings.
                    val newest = newestByIdentity.values.maxOfOrNull { it.watchedAtMs }
                        ?.coerceAtMost(System.currentTimeMillis())
                    if (newest != null && newest > uploadMark) preferences?.setTraktUploadMarkMs(owner, newest)
                }
                TraktHistorySyncResult.Success(imported, unchanged, unmatched, skipped, uploaded,
                    moreUploads = untried.size > MAX_UPLOADS_PER_SYNC)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                TraktHistorySyncResult.Failure(TraktSyncFailure.IMPORT_FAILED, imported, uploaded)
            }
        }
    }

    private companion object {
        // Cover Trakt's published history allowance. Also allow 100-item responses and an empty final probe.
        const val MAX_REMOTE_HISTORY_ROWS = 100_000
        const val MAX_REMOTE_HISTORY_PAGES = 1_001
        const val LOCAL_HISTORY_PAGE_SIZE = 5_000
        const val MAX_UPLOADS_PER_SYNC = 100
        const val MAX_REMEMBERED_UNKNOWN = 2_000
        const val MAX_REMEMBERED_UNRESOLVED = 500
    }
}
