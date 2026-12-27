package com.streamvault.feature.playback.player

import com.streamvault.player.PlayerChapter
import java.util.Locale

internal data class VodOverlayState(
    val isVod: Boolean,
    val chapters: List<PlayerChapter>,
    val currentChapter: PlayerChapter?,
    val showChapterAction: Boolean,
    val showChapterSkipActions: Boolean,
    val showPreviousEpisodeAction: Boolean,
    val showNextEpisodeAction: Boolean,
    val showEpisodesAction: Boolean,
    val showSubtitleAction: Boolean,
    val showAudioAction: Boolean,
    val showVideoQualityAction: Boolean,
    val showAudioVideoSyncAction: Boolean,
    val showExternalPlayerAction: Boolean,
    val showSettingsAction: Boolean,
    /** A replay from a channel's archive. It uses this overlay too, with a few actions of its channel. */
    val isCatchUp: Boolean = false,
    val showRestartAction: Boolean = false,
    val showArchiveAction: Boolean = false,
    val showRecordingActions: Boolean = false,
    val isRecording: Boolean = false
) {
    /** Some archive streams do not tell how long they are; those get no seek bar instead of a dead one. */
    fun showsTimeline(durationMs: Long): Boolean = !isCatchUp || durationMs > 0L
}

internal fun buildVodOverlayState(
    contentType: String,
    isCatchUpPlayback: Boolean,
    chapters: List<PlayerChapter>,
    currentPositionMs: Long,
    showEpisodesAction: Boolean,
    hasPreviousEpisode: Boolean = false,
    hasNextEpisode: Boolean = false,
    subtitleTrackCount: Int,
    showStremioSubtitleAction: Boolean = false,
    audioTrackCount: Int,
    videoQualityCount: Int,
    audioVideoSyncEnabled: Boolean = false,
    onlineSubtitleSearchAvailable: Boolean = false,
    localSubtitleLoadingAvailable: Boolean = true,
    showExternalPlayerAction: Boolean,
    isCastConnected: Boolean,
    phoneLayout: Boolean = false,
    liveTranslationAvailable: Boolean = false,
    canRestartReplay: Boolean = false,
    canBrowseArchive: Boolean = false,
    isRecording: Boolean = false
): VodOverlayState {
    val normalizedContentType = contentType.uppercase(Locale.ROOT)
    val isVod = isVodPlayback(contentType, isCatchUpPlayback)
    val isCatchUp = isCatchUpPlayback && !phoneLayout
    val usesOverlay = isVod || isCatchUp
    val visibleChapters = if (isVod) {
        chapters.sortedBy(PlayerChapter::startTimeMs)
    } else {
        emptyList()
    }

    return VodOverlayState(
        isVod = isVod,
        chapters = visibleChapters,
        currentChapter = currentChapter(visibleChapters, currentPositionMs),
        showChapterAction = isVod && visibleChapters.isNotEmpty() && !isCastConnected,
        showChapterSkipActions = isVod && visibleChapters.size > 1 && !isCastConnected,
        showPreviousEpisodeAction = isVod && normalizedContentType == "SERIES_EPISODE" && hasPreviousEpisode,
        showNextEpisodeAction = isVod && normalizedContentType == "SERIES_EPISODE" && hasNextEpisode,
        showEpisodesAction = isVod && normalizedContentType == "SERIES_EPISODE" && showEpisodesAction,
        showSubtitleAction = usesOverlay &&
            (subtitleTrackCount > 0 || showStremioSubtitleAction || onlineSubtitleSearchAvailable ||
                localSubtitleLoadingAvailable || (isCatchUp && liveTranslationAvailable)),
        showAudioAction = usesOverlay && audioTrackCount > 0,
        showVideoQualityAction = usesOverlay && videoQualityCount > 0,
        showAudioVideoSyncAction = usesOverlay && audioVideoSyncEnabled && !isCastConnected,
        showExternalPlayerAction = usesOverlay && showExternalPlayerAction,
        showSettingsAction = usesOverlay,
        isCatchUp = isCatchUp,
        showRestartAction = isCatchUp && canRestartReplay,
        showArchiveAction = isCatchUp && canBrowseArchive,
        showRecordingActions = isCatchUp,
        isRecording = isCatchUp && isRecording
    )
}

private val VOD_CONTENT_TYPES = setOf("VOD", "MOVIE", "SERIES_EPISODE")

/** True for a movie or an episode. A replay is not one of those, although it shares their overlay. */
internal fun isVodPlayback(contentType: String, isCatchUpPlayback: Boolean): Boolean =
    !isCatchUpPlayback && contentType.uppercase(Locale.ROOT) in VOD_CONTENT_TYPES

/** True when the video overlay is the one on screen. A replay on a phone keeps the phone's live controls. */
internal fun usesVodOverlay(contentType: String, isCatchUpPlayback: Boolean, phoneLayout: Boolean): Boolean =
    isVodPlayback(contentType, isCatchUpPlayback) || (isCatchUpPlayback && !phoneLayout)
