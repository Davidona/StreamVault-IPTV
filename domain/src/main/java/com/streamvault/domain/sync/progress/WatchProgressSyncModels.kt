package com.streamvault.domain.sync.progress

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus

/** Content types whose progress is shared between devices. Live TV is never shared. */
val SYNCABLE_PROGRESS_TYPES: Set<ContentType> = setOf(ContentType.MOVIE, ContentType.SERIES_EPISODE)

/**
 * One title's progress as another device published it. Ids are provider ids, never local Room ids:
 * [providerKey] is the hashed provider identity (same value on every device that has the provider),
 * [remoteContentId] and [remoteSeriesId] are the provider's own ids.
 */
data class SyncedProgressEntry(
    val providerKey: String,
    val contentType: ContentType,
    val remoteContentId: String,
    val remoteSeriesId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val resumePositionMs: Long,
    val totalDurationMs: Long,
    val watchedStatus: PlaybackWatchedStatus,
    val watchCount: Int,
    val lastWatchedAt: Long,
    val title: String,
    val posterUrl: String? = null,
)

/** A title removed from history on a device; other devices remove it too unless watched since. */
data class SyncedProgressRemoval(
    val providerKey: String,
    val contentType: ContentType,
    val remoteContentId: String,
    val remoteSeriesId: String? = null,
    val removedAt: Long,
)

/** A local record that a history row was removed, kept so the removal can be passed on. */
data class PlaybackHistoryRemoval(
    val providerId: Long,
    val contentType: ContentType,
    val remoteContentId: String,
    val remoteSeriesId: String? = null,
    val removedAt: Long,
)

/**
 * What [com.streamvault.domain.repository.PlaybackHistoryRepository.applyRemoteProgress] did: [applied] rows were
 * written or deleted, and [deferred] newer changes were held back because the title is playing on this device. A pull
 * with deferred changes must read the same files again next time.
 */
data class RemoteProgressApplyResult(val applied: Int, val deferred: Int = 0)

/** Remote progress already resolved to this device's local ids, ready for the repository to merge. */
sealed interface RemoteProgressChange {
    /** [candidate] carries local ids and the local stream URL; progress fields come from the remote entry. */
    data class Upsert(val candidate: PlaybackHistory) : RemoteProgressChange

    /**
     * [remoteContentId] and [remoteSeriesId] let the repository keep the removal as a local record, so an older
     * copy of the title arriving later from yet another device cannot bring it back, and the removal is passed on.
     * [contentId] is null when the title is not in this device's catalog: the record is kept, no row is deleted.
     */
    data class Remove(
        val providerId: Long,
        val contentType: ContentType,
        val contentId: Long?,
        val removedAt: Long,
        val remoteContentId: String? = null,
        val remoteSeriesId: String? = null,
    ) : RemoteProgressChange
}
