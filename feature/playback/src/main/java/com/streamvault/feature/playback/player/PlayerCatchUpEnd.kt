package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Program
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.feature.playback.R
import com.streamvault.player.PlaybackState

/** What follows when a replay's stream ends. */
internal sealed interface CatchUpEndStep {
    /** The stream stopped well before what it had to offer. */
    data object CutOff : CatchUpEndStep
    data class Replay(val program: Program) : CatchUpEndStep
    data object GoLive : CatchUpEndStep
}

/** A server's archive can trail the broadcast by a few minutes. */
private const val ON_AIR_ARCHIVE_LAG_MS = 3 * 60_000L
/** Guide entries can overlap slightly; a later start than this is a hole in the guide, not the next programme. */
private const val NEXT_PROGRAMME_OVERLAP_MS = 60_000L
private const val NEXT_PROGRAMME_GAP_MS = 30 * 60_000L

/**
 * Replays carry the LIVE content type and often no duration, so what the stream had to offer is
 * measured against the guide: the whole programme, or for one still on air when the stream was
 * opened ([preparedAtMs]), the part broadcast by then.
 */
internal fun resolveCatchUpEndStep(
    positionMs: Long,
    durationMs: Long,
    program: Program?,
    preparedAtMs: Long,
    timeline: List<Program>,
    canReplay: (Program) -> Boolean
): CatchUpEndStep {
    if (isEndedShortOfDuration(positionMs, durationMs)) return CatchUpEndStep.CutOff
    if (program == null || program.startTime <= 0L || program.endTime <= program.startTime) {
        return CatchUpEndStep.GoLive
    }
    val wasOnAir = preparedAtMs in 1 until program.endTime
    val expectedMs = (if (wasOnAir) preparedAtMs else program.endTime) - program.startTime
    val cutOff = isEndedShortOfDuration(positionMs, expectedMs) &&
        (!wasOnAir || expectedMs - positionMs > ON_AIR_ARCHIVE_LAG_MS)
    if (cutOff) return CatchUpEndStep.CutOff
    // The live point of a programme still on air leads to live, not past it.
    if (wasOnAir) return CatchUpEndStep.GoLive
    val next = timeline
        .filter { it.startTime > program.startTime && it.startTime >= program.endTime - NEXT_PROGRAMME_OVERLAP_MS }
        .minByOrNull { it.startTime }
        ?.takeIf { it.startTime - program.endTime <= NEXT_PROGRAMME_GAP_MS && canReplay(it) }
    return next?.let(CatchUpEndStep::Replay) ?: CatchUpEndStep.GoLive
}

internal fun PlayerViewModel.handleCatchUpEnded() {
    if (playerEngine.playbackState.value != PlaybackState.ENDED) return
    val channel = currentChannelFlow.value ?: return
    val program = playerPlaybackContextCoordinator.selectedCatchUpProgram
    val step = resolveCatchUpEndStep(
        positionMs = playerEngine.currentPosition.value,
        durationMs = playerEngine.duration.value,
        program = program,
        preparedAtMs = catchUpPreparedAtMs,
        timeline = programHistory.value + listOfNotNull(currentProgram.value) + upcomingPrograms.value,
        canReplay = { channel.isArchivePlayable(it) }
    )
    when (step) {
        CatchUpEndStep.CutOff -> showPlaybackFailure(appContext.getString(R.string.player_error_network))
        is CatchUpEndStep.Replay -> playCatchUp(step.program)
        CatchUpEndStep.GoLive -> prepareCurrentItem(
            streamUrl = channel.streamUrl.ifBlank { currentStreamUrl },
            epgChannelId = channel.epgChannelId
        )
    }
}
