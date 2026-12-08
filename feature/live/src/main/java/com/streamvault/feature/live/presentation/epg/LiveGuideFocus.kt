package com.streamvault.feature.live.presentation.epg

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.live.presentation.model.guideLookupKey

data class LiveGuideFocusSelection(
    val channel: Channel?,
    val program: Program?
)

fun resolveLiveGuideFocus(
    channels: List<Channel>,
    programsByChannel: Map<String, List<Program>>,
    focusedChannel: Channel?,
    focusedProgram: Program?,
    now: Long
): LiveGuideFocusSelection {
    if (channels.isEmpty()) {
        return LiveGuideFocusSelection(channel = null, program = null)
    }

    val resolvedChannel = focusedChannel?.let { current ->
        channels.firstOrNull { it.id == current.id }
    } ?: channels.firstOrNull()
    val resolvedPrograms = resolvedChannel?.let { channel ->
        channel.guideLookupKey()?.let { lookupKey ->
            programsByChannel[lookupKey].orEmpty()
        }.orEmpty()
    }.orEmpty()
    val resolvedProgram = focusedProgram?.let { focused ->
        resolvedPrograms.firstOrNull {
            it.startTime == focused.startTime &&
                it.endTime == focused.endTime &&
                it.title == focused.title
        }
    } ?: resolvedPrograms.firstOrNull {
        now in it.startTime until it.endTime
    }

    return LiveGuideFocusSelection(
        channel = resolvedChannel,
        program = resolvedProgram
    )
}

/**
 * Header selection for the in-player guide overlay. Falls back to the playing channel (then the
 * first channel) when nothing is focused or the focused channel left the list, and only keeps
 * [focusedProgram] while the resolved channel is still the channel it was focused on.
 */
fun resolveOverlayHeaderFocus(
    channels: List<Channel>,
    focusedChannel: Channel?,
    focusedProgram: Program?,
    currentPlayerChannelId: Long
): LiveGuideFocusSelection {
    val stillListed = focusedChannel?.let { current -> channels.firstOrNull { it.id == current.id } }
    val channel = stillListed
        ?: channels.firstOrNull { it.id == currentPlayerChannelId }
        ?: channels.firstOrNull()
    val program = focusedProgram.takeIf { stillListed != null }
    return LiveGuideFocusSelection(channel = channel, program = program)
}
