package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.StreamInfo
import javax.inject.Inject

/** Owns the mutable identity of the item currently being prepared or played. */
class PlayerPlaybackContextCoordinator @Inject constructor() {
    internal var currentStreamUrl: String = ""
    internal var currentResolvedPlaybackUrl: String = ""
    internal var currentResolvedStreamInfo: StreamInfo? = null
    internal var currentContentId: Long = -1L
    internal var currentProviderId: Long = -1L
    internal var currentContentType: ContentType = ContentType.LIVE
    internal var currentTitle: String = ""
    internal var currentArtworkUrl: String? = null
    internal var pendingCatchUpUrls: List<String> = emptyList()
    internal var selectedCatchUpProgram: Program? = null

    internal fun storeSelectedCatchUpProgram(program: Program) {
        selectedCatchUpProgram = program
    }

    /** Replay position captured when the screen left, so same-route re-entry resumes the replay. */
    internal var catchUpResumePositionMs: Long = 0L

    internal fun clearSelectedCatchUpProgram() {
        selectedCatchUpProgram = null
        catchUpResumePositionMs = 0L
    }

    /** Remembers a positive replay position; a stopped engine reporting 0 never overwrites it. */
    internal fun rememberCatchUpResumePosition(positionMs: Long) {
        if (selectedCatchUpProgram != null && positionMs > 0L) catchUpResumePositionMs = positionMs
    }

    internal fun consumeCatchUpResumePosition(): Long {
        val position = catchUpResumePositionMs
        catchUpResumePositionMs = 0L
        return position
    }

    internal fun clearResolvedStream() {
        currentResolvedPlaybackUrl = ""
        currentResolvedStreamInfo = null
    }
}
