package com.streamvault.domain.trakt

import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.ContentType

data class TraktHistoryEntry(val historyId: Long, val media: TraktMediaIdentity, val watchedAtMs: Long) {
    init { require(historyId > 0 && watchedAtMs >= 0) }
}
data class TraktHistoryPage(val entries: List<TraktHistoryEntry>, val page: Int,
    val hasMore: Boolean, val skippedEntries: Int = 0)
sealed interface TraktHistoryResult {
    data class Success(val history: TraktHistoryPage) : TraktHistoryResult
    data object Disconnected : TraktHistoryResult
    data class Failure(val message: TraktMessage) : TraktHistoryResult
}
interface TraktHistorySource {
    suspend fun history(page: Int = 1): TraktHistoryResult
    /** The plays of one show, newest first. */
    suspend fun showHistory(showTmdbId: Long, page: Int = 1): TraktHistoryResult = TraktHistoryResult.Disconnected
    suspend fun upload(accountUsername: String,
        events: List<TraktHistoryUpload>): TraktHistoryUploadResult = TraktHistoryUploadResult.Failed
    /** Deletes single plays by their history IDs. False when Trakt did not accept it. */
    suspend fun removePlays(accountUsername: String, historyIds: List<Long>): Boolean = false
}

enum class TraktSyncFailure { DISCONNECTED, ACCOUNT_CHANGED, READ_FAILED, READ_LIMIT, IMPORT_FAILED, UPLOAD_FAILED, INCOGNITO }
sealed interface TraktHistorySyncResult {
    /**
     * [notInLibrary] are titles on Trakt that no provider here has under the same number.
     * [awaitingEpisodes] are episodes of shows it does have, whose episode list is not loaded yet;
     * [TraktHistorySync.importShow] marks them when the show is opened. [notSent] are titles finished
     * here that could not be told to Trakt because one of the two does not know the other's number.
     */
    data class Success(val imported: Int, val unchanged: Int, val notInLibrary: Int, val skipped: Int,
        val uploaded: Int = 0, val moreUploads: Boolean = false,
        val awaitingEpisodes: Int = 0, val notSent: Int = 0) : TraktHistorySyncResult
    data class Failure(val reason: TraktSyncFailure, val imported: Int = 0, val uploaded: Int = 0) : TraktHistorySyncResult
}
interface TraktHistorySync {
    suspend fun sync(): TraktHistorySyncResult

    /**
     * Marks what Trakt has as watched in the loaded episodes of [seriesIds], which are all the show
     * [showTmdbId]. True when Trakt has plays of any of them, so their history is worth reading again.
     * Does nothing while history sync is off or Trakt is not connected; a failure is not reported.
     */
    suspend fun importShow(seriesIds: List<Long>, showTmdbId: Long): Boolean = false
}

data class TraktHistoryUpload(val media: TraktMediaIdentity, val watchedAtMs: Long) {
    init { require(watchedAtMs > 0) }
}
sealed interface TraktHistoryUploadResult {
    /** [unknown] are the titles of the upload that Trakt does not know. */
    data class Success(val uploaded: Int, val unmatched: Int = 0,
        val unknown: Set<TraktMediaIdentity> = emptySet()) : TraktHistoryUploadResult
    data object Disconnected : TraktHistoryUploadResult
    data object Failed : TraktHistoryUploadResult
}

data class TraktHistoryMatch(val media: TraktMediaIdentity, val watchedAtMs: Long, val playCount: Int)

/** Duplicate pages do not add plays. Conflicting identities for one history ID are discarded. */
class TraktHistoryIndex(entries: List<TraktHistoryEntry>) {
    private val matches = buildMatches(entries)

    private fun buildMatches(entries: List<TraktHistoryEntry>): Map<TraktMediaIdentity, TraktHistoryMatch> {
        // Keep one entry per history ID. A null value marks an ID rejected for conflicting identities.
        val byHistoryId = HashMap<Long, TraktHistoryEntry?>()
        for (entry in entries) {
            val previous = byHistoryId[entry.historyId]
            if (previous == null) {
                if (!byHistoryId.containsKey(entry.historyId)) byHistoryId[entry.historyId] = entry
            } else if (previous.media != entry.media) {
                byHistoryId[entry.historyId] = null
            } else if (entry.watchedAtMs > previous.watchedAtMs) {
                byHistoryId[entry.historyId] = entry
            }
        }

        val byMedia = HashMap<TraktMediaIdentity, TraktHistoryMatch>()
        for (entry in byHistoryId.values) {
            if (entry == null) continue
            val previous = byMedia[entry.media]
            byMedia[entry.media] = TraktHistoryMatch(
                entry.media,
                maxOf(entry.watchedAtMs, previous?.watchedAtMs ?: 0L),
                (previous?.playCount ?: 0) + 1,
            )
        }
        return byMedia
    }

    fun find(media: TraktMediaIdentity): TraktHistoryMatch? = matches[media]

    /**
     * Trakt now normalizes watched_at to minute precision, so compare at that precision.
     * [toleranceMs] lets a Trakt play recorded up to that long before the local completion
     * (for example a scrobble STOP sent before the credits ended) cover it.
     */
    fun contains(media: TraktMediaIdentity, watchedAtMs: Long, toleranceMs: Long = 0L): Boolean =
        matches[media]?.watchedAtMs?.let {
            it >= watchedAtMs / 60_000 * 60_000 - toleranceMs.coerceAtLeast(0L)
        } == true

    companion object {
        /** Extra slack on top of the media duration, for pauses and time spent after the credits. */
        const val SCROBBLE_COVERAGE_SLACK_MS: Long = 30L * 60_000L
        private const val MAX_COVERED_DURATION_MS: Long = 6L * 60L * 60_000L

        /**
         * How long before a local completion a Trakt play may be and still be that completion.
         * The scrobbler sends STOP at 80 % or more, while the local row keeps updating
         * lastWatchedAt until the player is left, so the Trakt play is usually earlier.
         */
        fun scrobbleCoverageToleranceMs(totalDurationMs: Long): Long =
            totalDurationMs.coerceIn(0L, MAX_COVERED_DURATION_MS) + SCROBBLE_COVERAGE_SLACK_MS
    }
}

/** Produces an import candidate only; callers must explicitly choose to apply it. */
object TraktHistoryMergePolicy {
    fun importCandidate(local: PlaybackHistory, identity: TraktMediaIdentity, match: TraktHistoryMatch?): PlaybackHistory? {
        val correctKind = when (identity) {
            is TraktMediaIdentity.MovieId -> local.contentType == ContentType.MOVIE
            is TraktMediaIdentity.EpisodeId -> local.contentType == ContentType.SERIES_EPISODE &&
                local.seasonNumber == identity.season && local.episodeNumber == identity.number
        }
        if (!correctKind || match?.media != identity || local.watchedStatus == PlaybackWatchedStatus.COMPLETED_MANUAL ||
            local.lastWatchedAt > match.watchedAtMs || isOwnEarlyStop(local, match.watchedAtMs)) return null
        val candidate = local.copy(
            // Existing catalog projections use playback position to display completion.
            resumePositionMs = maxOf(local.resumePositionMs, local.totalDurationMs),
            watchedStatus = PlaybackWatchedStatus.COMPLETED_AUTO,
            lastWatchedAt = maxOf(local.lastWatchedAt, match.watchedAtMs),
            watchCount = maxOf(local.watchCount, match.playCount),
        )
        return candidate.takeIf { it != local }
    }

    /**
     * Trakt counts a scrobble STOP at 80 % as watched, the app only at 95 %. A play Trakt recorded shortly after
     * this device saved such a position is that STOP, so the local resume point must stay.
     */
    private fun isOwnEarlyStop(local: PlaybackHistory, watchedAtMs: Long): Boolean =
        local.watchedStatus == PlaybackWatchedStatus.IN_PROGRESS && local.totalDurationMs > 0 &&
            local.resumePositionMs >= local.totalDurationMs * TRAKT_WATCHED_FRACTION &&
            watchedAtMs - local.lastWatchedAt <= OWN_STOP_WINDOW_MS

    private const val TRAKT_WATCHED_FRACTION = 0.8
    private const val OWN_STOP_WINDOW_MS = 12L * 60L * 60_000L
}
