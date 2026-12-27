package com.streamvault.domain.repository

import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import kotlinx.coroutines.flow.Flow

/**
 * One page of a LIMIT-ed channel query.
 *
 * [channels] are the rows left after visibility filtering (decorative rows, hidden channels,
 * parental control) and grouping. [rawRowCount] is the number of rows the query itself
 * returned before that filtering, so callers can tell whether more rows exist even when
 * some rows of this page were filtered out.
 */
data class ChannelPage(
    val channels: List<Channel>,
    val rawRowCount: Int
) {
    /** True when the query filled [limit], so a larger limit may return more rows. */
    fun hasMoreAfter(limit: Int): Boolean = limit > 0 && rawRowCount >= limit
}

/**
 * A channel as the split screen picker and Sports list it, without logos, qualities or alternative
 * streams. [ChannelRepository.getPickedChannel] builds the full [Channel] of one that is needed.
 */
data class ChannelPickerEntry(
    val id: Long,
    val name: String,
    val providerId: Long,
    val categoryId: Long?,
    val isAdult: Boolean,
    val isUserProtected: Boolean,
    val number: Int,
    /** Raw rows grouped into this entry, and the provider's own name of each. */
    val variantIds: List<Long>,
    val variantNames: List<String>,
    /** As on the full [Channel]; [streamUrl], [epgChannelId] and [streamId] are the shown variant's. */
    val canonicalName: String = name,
    val groupTitle: String? = null,
    val streamUrl: String = "",
    val epgChannelId: String? = null,
    val streamId: Long = 0L
) {
    /** Same rule as [com.streamvault.domain.model.matchesNameSearch] for a full channel. */
    fun matchesNameSearch(query: String): Boolean =
        name.contains(query, ignoreCase = true) || variantNames.any { it.contains(query, ignoreCase = true) }
}

interface ChannelRepository {
    fun getChannels(providerId: Long): Flow<List<Channel>>
    fun getChannelCount(providerId: Long): Flow<Int>
    fun getChannelsByCategory(providerId: Long, categoryId: Long): Flow<List<Channel>>
    fun getChannelsByCategoryPage(providerId: Long, categoryId: Long, limit: Int): Flow<ChannelPage>
    fun getChannelsByNumber(providerId: Long, categoryId: Long = ALL_CHANNELS_ID): Flow<List<Channel>>
    fun getChannelsWithoutErrors(providerId: Long, categoryId: Long = ALL_CHANNELS_ID): Flow<List<Channel>>
    fun getChannelsWithoutErrorsPage(providerId: Long, categoryId: Long = ALL_CHANNELS_ID, limit: Int): Flow<List<Channel>>
    /**
     * [getChannelsWithoutErrors], or the whole [getChannelsByCategory] list when that is empty, read
     * with one query. Use it where the full list would otherwise be loaded only as a fallback.
     */
    fun getChannelsPreferringHealthy(providerId: Long, categoryId: Long = ALL_CHANNELS_ID): Flow<List<Channel>>
    suspend fun getChannelsByCategoryPageOffset(providerId: Long, categoryId: Long, limit: Int, offset: Int): List<Channel>
    suspend fun getChannelsWithoutErrorsPageOffset(providerId: Long, categoryId: Long, limit: Int, offset: Int): List<Channel>

    /**
     * One-shot page of all of a provider's channels in a stable order (number, then row id),
     * for background exporters that must not hold the whole catalogue in memory. The returned
     * [ChannelPage.rawRowCount] tells whether to ask for the next [offset].
     */
    suspend fun getChannelsPageSnapshot(providerId: Long, limit: Int, offset: Int): ChannelPage {
        val channels = getChannelsByCategoryPageOffset(providerId, ALL_CHANNELS_ID, limit, offset)
        return ChannelPage(channels, channels.size)
    }
    /**
     * The entries of [getChannelsByCategory] ([ALL_CHANNELS_ID] for all channels), in the same order
     * and with the same names, filters and grouping, read once and without building full channels.
     */
    suspend fun getChannelPickerEntries(providerId: Long, categoryId: Long): List<ChannelPickerEntry>

    /**
     * The entries of all of [getChannels], following changes like it does.
     */
    fun observeChannelPickerEntries(providerId: Long): Flow<List<ChannelPickerEntry>>

    /** The full channel of [entry], or null when its rows are gone. */
    suspend fun getPickedChannel(entry: ChannelPickerEntry): Channel?

    /** [getPickedChannel] for many entries at once, by entry id. Entries whose rows are gone are left out. */
    suspend fun getPickedChannels(entries: List<ChannelPickerEntry>): Map<Long, Channel>
    /**
     * The channel after ([direction] > 0) or before [channelId] in the provider's whole
     * [getChannelsByNumber] list, wrapping around and passing over the ones [skip] accepts, found
     * without loading that list. Returns [channelId]'s own channel when it is the only one. In
     * Group numbering the number is 0, as only the list knows it. Null when it cannot be told
     * cheaply: the caller then waits for the list.
     */
    suspend fun getAdjacentChannel(
        providerId: Long,
        channelId: Long,
        direction: Int,
        skip: (Channel) -> Boolean
    ): Channel? = null
    fun searchChannelsByCategory(providerId: Long, categoryId: Long, query: String): Flow<List<Channel>>
    fun searchChannelsByCategoryPaged(providerId: Long, categoryId: Long, query: String, limit: Int): Flow<ChannelPage>
    fun getCategories(providerId: Long): Flow<List<Category>>

    /**
     * Ids of the provider's live channels that are adult or individually protected. Emits again
     * when that set may have changed, so TV surfaces can republish after a lock edit.
     */
    fun observeProtectedChannelIds(providerId: Long): Flow<Set<Long>> = kotlinx.coroutines.flow.flowOf(emptySet())
    suspend fun getCategoriesSnapshot(providerId: Long): List<Category>
    fun searchChannels(providerId: Long, query: String): Flow<List<Channel>>
    suspend fun getChannel(channelId: Long): Channel?
    suspend fun getStreamInfo(channel: Channel, preferStableUrl: Boolean = false): Result<StreamInfo>
    /**
     * A replay's [streamInfo] with the headers and DRM the playlist declares for its channel.
     * [getStreamInfo] already includes them for the live address.
     */
    suspend fun withReplayMetadata(channelId: Long, streamInfo: StreamInfo): StreamInfo = streamInfo
    suspend fun refreshChannels(providerId: Long): Result<Unit>
    /**
     * Channels in the order of [ids]. Hidden channels are left out, unless [includeHidden] is set
     * for the screens that manage them (un-hiding, ordering).
     */
    fun getChannelsByIds(ids: List<Long>, includeHidden: Boolean = false): Flow<List<Channel>>
    /**
     * Like [getChannelsByIds], but a channel is built only from its variants outside [hiddenCategoryIds] and, without
     * [includeProtected], from those that are neither adult nor protected.
     */
    fun getVisibleChannelsByIds(
        ids: List<Long>, hiddenCategoryIds: Set<Long>, includeProtected: Boolean
    ): Flow<List<Channel>>
    suspend fun incrementChannelErrorCount(channelId: Long): Result<Unit>
    suspend fun resetChannelErrorCount(channelId: Long): Result<Unit>

    companion object {
        const val ALL_CHANNELS_ID = -1_000_000L
    }
}
