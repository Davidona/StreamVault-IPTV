package com.streamvault.feature.playback.api

import com.streamvault.domain.model.ContentType

/**
 * What was handed to another app, so that a position it reports can be saved. It deliberately holds
 * no title or stream address: those come from the history entry written at the hand-off.
 */
data class ExternalPlaybackSubject(
    val contentId: Long,
    val contentType: ContentType,
    val providerId: Long,
    val seriesId: Long? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    /** Set for a Stremio title, whose history is kept under this key instead of the ids above. */
    val stremioContentKey: String? = null,
    /** Where the other app should start: null when nothing is known, 0 for the beginning. */
    val startPositionMs: Long? = null
)

/** What another app said about its playback when it closed. */
data class ExternalPlaybackReport(
    val positionMs: Long?,
    val durationMs: Long?,
    /** It played to the end. */
    val completed: Boolean = false
)

/** Where the player, if it is still on the same item, should continue after another app closed. */
data class ExternalPlaybackReturn(
    val subject: ExternalPlaybackSubject,
    val positionMs: Long
) {
    /** The other app reached the end. */
    val finished: Boolean get() = positionMs == 0L
}
