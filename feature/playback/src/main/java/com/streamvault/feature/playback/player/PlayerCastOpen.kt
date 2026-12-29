package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.domain.model.CastOpenBehavior
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.stremio.stremioPlaybackContentKey
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.cast.CastReceiverMedia
import com.streamvault.feature.playback.cast.castItemKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The title a player screen was opened with, as far as casting it is concerned. */
internal data class CastOpenTarget(
    val itemKey: String?,
    /** False for what a receiver can never play; it stays on this device without a question. */
    val castable: Boolean,
    /** A title on demand asked to start from the beginning. */
    val restart: Boolean
)

internal fun buildCastOpenTarget(
    streamUrl: String,
    contentType: String,
    internalChannelId: Long,
    seriesId: Long?,
    seasonNumber: Int?,
    episodeNumber: Int?,
    archiveStartMs: Long?,
    archiveEndMs: Long?,
    startMode: PlaybackStartMode,
    stremioPlaybackReference: StremioPlaybackReference?,
    isSingleStream: Boolean,
    hasScopedHeaders: Boolean,
    hasDrm: Boolean
): CastOpenTarget {
    val type = ContentType.entries.firstOrNull { it.name == contentType } ?: ContentType.LIVE
    val scheme = streamUrl.substringBefore("://", "").substringBefore(':').lowercase()
    val isArchive = hasArchivePlaybackIdentity(contentType, archiveStartMs, archiveEndMs)
    return CastOpenTarget(
        itemKey = castItemKey(
            contentType = type,
            contentId = internalChannelId,
            seriesId = seriesId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            stremioContentKey = stremioPlaybackReference?.castContentKey(),
            singleStreamUrl = streamUrl.takeIf { isSingleStream },
            archiveStartMs = archiveStartMs.takeIf { isArchive }
        ),
        castable = !hasScopedHeaders && !hasDrm &&
            scheme !in setOf("magnet", "rtsp", "rtsps", "rtmp", "rtmps") &&
            !streamUrl.startsWith("magnet:", ignoreCase = true),
        restart = startMode == PlaybackStartMode.START_OVER && type != ContentType.LIVE
    )
}

private fun StremioPlaybackReference.castContentKey(): String? = stremioPlaybackContentKey(
    mediaType = mediaType,
    exactVideoId = exactVideoId,
    parentSeriesId = parentSeriesId,
    catalogOriginKey = catalogOriginKey
)

/** The item on screen, named the same way as [buildCastOpenTarget] names the one being opened. */
internal fun PlayerViewModel.currentCastItemKey(): String? = castItemKey(
    contentType = currentContentType,
    contentId = currentContentId,
    seriesId = currentSeriesId,
    seasonNumber = currentSeasonNumber,
    episodeNumber = currentEpisodeNumber,
    stremioContentKey = currentStremioPlaybackReference?.castContentKey(),
    singleStreamUrl = currentStreamUrl.takeIf { isSingleStreamFlow.value },
    archiveStartMs = if (currentContentType == ContentType.LIVE && isCatchUpPlayback()) {
        playerPlaybackContextCoordinator.selectedCatchUpProgram?.startTime
    } else {
        null
    }
)

internal enum class CastOpenDecision {
    /** The TV is not in the way: open as always. */
    AS_USUAL,
    ASK,
    /** Replace what is on the TV. */
    SEND_TO_TV,
    /** Play on this device and leave the TV alone. */
    PLAY_HERE,
    /** It is on the TV already: take its controls. */
    TAKE_OVER
}

/**
 * [receiver] is null when no connected receiver plays anything, and [ownsCast] is true for a player
 * whose switches already go to the TV.
 */
internal fun castOpenDecision(
    behavior: CastOpenBehavior,
    receiver: CastReceiverMedia?,
    target: CastOpenTarget,
    ownsCast: Boolean,
    opensExternally: Boolean
): CastOpenDecision = when {
    receiver == null || ownsCast -> CastOpenDecision.AS_USUAL
    target.itemKey != null && target.itemKey == receiver.itemKey ->
        if (target.restart) CastOpenDecision.SEND_TO_TV else CastOpenDecision.TAKE_OVER
    !target.castable || opensExternally -> CastOpenDecision.PLAY_HERE
    else -> when (behavior) {
        CastOpenBehavior.ASK -> CastOpenDecision.ASK
        CastOpenBehavior.ON_TV -> CastOpenDecision.SEND_TO_TV
        CastOpenBehavior.ON_PHONE -> CastOpenDecision.PLAY_HERE
    }
}

internal fun castControlsConnectionState(
    state: CastConnectionState,
    playsBesideCast: Boolean,
    castingFromThisPlayer: Boolean
): CastConnectionState = if (state == CastConnectionState.CONNECTED && playsBesideCast && !castingFromThisPlayer) {
    CastConnectionState.DISCONNECTED
} else {
    state
}

internal class CastOpenGate(val target: CastOpenTarget, val open: () -> Unit)

internal data class CastOpenPrompt(val receiverName: String?)

/** A player that drives a cast without having loaded it; [open] loads the title here later. */
internal class TakenOverCast(val requestVersion: Long, val open: () -> Unit)

/**
 * Runs [open] once it is settled where the title goes. Until then nothing is prepared: no stream, no
 * provider connection, no history.
 */
internal fun PlayerViewModel.openBesideCast(target: CastOpenTarget, open: () -> Unit) {
    val receiver = playerCastCoordinator.receiverMedia()
    if (receiver == null || receiverHasPlayback) {
        open()
        return
    }
    val gate = CastOpenGate(target, open)
    castOpenGate = gate
    viewModelScope.launch {
        val behavior = playerPreferencesCoordinator.castOpenBehavior.first()
        val opensExternally = playerPreferencesCoordinator.playerExternalPlaybackMode.first()
            .defersPlaybackToExternalPlayer()
        if (castOpenGate !== gate) return@launch
        when (castOpenDecision(behavior, receiver, target, ownsCast = false, opensExternally = opensExternally)) {
            CastOpenDecision.ASK -> {
                // A live preview would go on playing this title behind the question.
                dropPreviewHandoff()
                castOpenPromptFlow.value = CastOpenPrompt(receiver.receiverName)
            }
            CastOpenDecision.SEND_TO_TV -> sendOpenedTitleToTv()
            CastOpenDecision.TAKE_OVER -> takeOverReceiver()
            CastOpenDecision.PLAY_HERE -> playBesideReceiver()
            CastOpenDecision.AS_USUAL -> playOpenedTitleHere()
        }
    }
}

private fun PlayerViewModel.takeCastOpenGate(): CastOpenGate? {
    val gate = castOpenGate ?: return null
    castOpenGate = null
    castOpenPromptFlow.value = null
    return gate
}

private fun PlayerViewModel.dropPreviewHandoff() {
    playerPreviewCoordinator.discardPendingFullscreenHandoff(playerEngine)
    playerEngine.stop()
}

/** "Play on TV": from here this player switches like one that already casts. */
internal fun PlayerViewModel.sendOpenedTitleToTv() {
    val gate = takeCastOpenGate() ?: return
    if (castConnectionState.value == CastConnectionState.CONNECTED) {
        dropPreviewHandoff()
        lastCastConvertedAudio = playerCastCoordinator.isConverting
        castingFromThisPlayer = true
    }
    gate.open()
}

/** "Play on this phone": the TV keeps what it plays, and its progress stays with it. */
internal fun PlayerViewModel.playBesideReceiver() {
    val gate = takeCastOpenGate() ?: return
    playsBesideCast.value = true
    gate.open()
}

private fun PlayerViewModel.takeOverReceiver() {
    val gate = takeCastOpenGate() ?: return
    dropPreviewHandoff()
    lastCastConvertedAudio = playerCastCoordinator.isConverting
    castingFromThisPlayer = true
    // If the cast ends, this device picks the title up.
    castReleasedLocalPlayback = true
    takeOverNextPrepare = gate.open
    gate.open()
}

/** The receiver is gone, or was never in the way. */
internal fun PlayerViewModel.playOpenedTitleHere() {
    takeCastOpenGate()?.open()
}
