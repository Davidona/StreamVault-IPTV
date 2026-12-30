package com.streamvault.feature.catalog.presentation.search

import com.streamvault.core.ui.components.streamcheck.StreamCheckBadge
import com.streamvault.core.ui.components.streamcheck.StreamCheckBarState
import com.streamvault.core.ui.components.streamcheck.StreamCheckResult
import com.streamvault.domain.model.Channel
import com.streamvault.domain.streamcheck.ChannelCheckKey
import com.streamvault.domain.streamcheck.ChannelCheckProgress
import com.streamvault.domain.streamcheck.ChannelCheckState
import com.streamvault.domain.streamcheck.StreamQuality
import com.streamvault.domain.streamcheck.rankedByCheck
import com.streamvault.domain.streamcheck.streamCheckKey
import com.streamvault.domain.streamcheck.tally

/** The check's side of the screen: results by channel, the running check, and its two actions. */
internal data class ChannelChecksUi(
    val states: Map<ChannelCheckKey, ChannelCheckState> = emptyMap(),
    val progress: ChannelCheckProgress? = null,
    /** Results of the last finished check, for sorting. Empty while the user sorts by name: that is their own choice. */
    val ranking: Map<ChannelCheckKey, ChannelCheckState.Verdict> = emptyMap(),
    val onStart: (List<Channel>) -> Unit = {},
    val onStop: () -> Unit = {},
) {
    fun badgeFor(channel: Channel): StreamCheckBadge? = when (val state = states[channel.streamCheckKey]) {
        null -> null
        ChannelCheckState.Checking -> StreamCheckBadge(StreamCheckResult.CHECKING)
        ChannelCheckState.Rechecking -> StreamCheckBadge(StreamCheckResult.CHECKING_AGAIN)
        ChannelCheckState.AudioOnly -> StreamCheckBadge(StreamCheckResult.AUDIO_ONLY)
        is ChannelCheckState.Working -> state.quality.badge(StreamCheckResult.WORKING)
        is ChannelCheckState.BlackScreen -> state.quality.badge(StreamCheckResult.BLACK_SCREEN)
        is ChannelCheckState.NotWorking -> StreamCheckBadge(StreamCheckResult.NOT_WORKING)
        is ChannelCheckState.Unknown -> StreamCheckBadge(StreamCheckResult.UNKNOWN)
    }

    fun barStateFor(channels: List<Channel>): StreamCheckBarState {
        val tally = states.tally(channels)
        return StreamCheckBarState(
            running = progress != null,
            checked = progress?.checked ?: 0,
            total = progress?.total ?: 0,
            working = tally.working,
            problems = tally.problems,
            unknown = tally.unknown,
        )
    }

    private fun StreamQuality.badge(result: StreamCheckResult) =
        StreamCheckBadge(result, width, height, bitrateBps, framesPerSecond, efficientCodec)
}

/**
 * The results with the checked channels best first, or as they are when [ranking] is empty. Every group of a guide search
 * is ranked on its own and ends with its channels that have a problem. The later one stays in time order, where the
 * better picture comes first among channels showing a match at the same time.
 */
internal fun SearchUiState.withChannelsRanked(ranking: Map<ChannelCheckKey, ChannelCheckState.Verdict>): SearchUiState {
    if (ranking.isEmpty() || channels.isEmpty()) return this
    val problems = channels.filter { channel ->
        when (ranking[channel.streamCheckKey]) {
            is ChannelCheckState.BlackScreen, is ChannelCheckState.NotWorking -> true
            else -> false
        }
    }
    return copy(channels = channels.rankedByCheck(ranking) { it }, problemChannelIds = problems.mapTo(mutableSetOf()) { it.id })
}
