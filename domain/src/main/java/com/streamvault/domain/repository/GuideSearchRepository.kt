package com.streamvault.domain.repository

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import kotlinx.coroutines.flow.Flow

/** A channel found through its guide, and the programme that matched. */
data class GuideChannelMatch(val channel: Channel, val program: Program)

/** [isComplete] is false while later programmes are still being searched. */
data class GuideSearchResult(
    val matches: List<GuideChannelMatch> = emptyList(),
    val isComplete: Boolean = false
)

interface GuideSearchRepository {
    /**
     * Channels of [providerId] whose guide mentions every word of [query]: those showing it now and, with
     * [includeUpcoming], then also those showing it in the next 24 hours. Each channel appears once, with its best
     * programme, and the order of the first emission is kept by the second.
     */
    fun searchChannels(
        providerId: Long,
        query: String,
        limit: Int,
        includeUpcoming: Boolean
    ): Flow<GuideSearchResult>
}
