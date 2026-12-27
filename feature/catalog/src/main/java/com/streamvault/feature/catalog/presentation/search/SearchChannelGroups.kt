package com.streamvault.feature.catalog.presentation.search

import androidx.annotation.StringRes
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.catalog.R

/** Why a channel is in the results of a search that includes the TV guide. */
enum class SearchChannelGroupKind(@get:StringRes val titleRes: Int) {
    ON_NOW(R.string.search_guide_on_now),
    LATER(R.string.search_guide_later),
    BY_NAME(R.string.search_guide_channels)
}

/** Channels under one heading, with the programme that matched for those the guide search found. */
data class SearchChannelGroup(
    val kind: SearchChannelGroupKind,
    val channels: List<Channel>,
    val programs: Map<Long, Program> = emptyMap()
) {
    /** What pressing [channel] opens the guide at; null when the channel plays instead. */
    fun guideTarget(channel: Channel): Program? =
        if (kind == SearchChannelGroupKind.LATER) programs[channel.id] else null

    /** Tells the same channel apart in two groups. */
    fun keyOf(channel: Channel): String = "${kind.name}-${channel.id}"
}

/**
 * Splits the channels into groups, leaving out empty ones. A channel showing a match both now and later is in both groups,
 * because pressing it does something else in each. One found by name is repeated below [SearchChannelGroupKind.LATER],
 * where it can be played, but not below [SearchChannelGroupKind.ON_NOW], which already plays it.
 */
internal fun SearchUiState.groupChannels(): List<SearchChannelGroup> {
    val later = channels.filter { it.id in laterPrograms }
    return listOf(
        SearchChannelGroup(SearchChannelGroupKind.ON_NOW, channels.filter { it.id in onNowPrograms }, onNowPrograms),
        SearchChannelGroup(
            SearchChannelGroupKind.LATER,
            if (channelsSortedByName) later else later.sortedWith(
                compareBy({ it.id in problemChannelIds }, { laterPrograms.getValue(it.id).startTime })
            ),
            laterPrograms
        ),
        SearchChannelGroup(
            SearchChannelGroupKind.BY_NAME,
            channels.filter { it.id in channelIdsByName && it.id !in onNowPrograms }
        )
    ).filter { it.channels.isNotEmpty() }
}

/** Cuts every group to [limit], so a long one cannot push the others out of the results. */
internal fun SearchUiState.withGroupsCappedAt(limit: Int): SearchUiState =
    copy(channels = channelGroups.flatMap { it.channels.take(limit) }.distinctBy { it.id })
