package com.streamvault.feature.live.epg

import com.streamvault.domain.model.Channel

/**
 * Number of consecutive base pages that may be auto-loaded for an active filter
 * ("Scheduled only", "Anchored", "Archive ready") without adding a visible row before
 * automatic paging stops. Prevents a sparse filter from paging a whole category.
 */
internal const val MAX_EMPTY_FILTER_PAGE_ADVANCES = 3

/**
 * Whether the guide should offer more pages to the grid.
 *
 * - While a search is active the result set is computed over the whole category and is capped, so
 *   paging the base list never adds rows; it would only re-run the search for every page.
 * - While a filter is active, automatic paging stops once [MAX_EMPTY_FILTER_PAGE_ADVANCES]
 *   consecutive pages added no visible row.
 */
internal fun resolveGuideHasMoreChannels(
    baseHasMore: Boolean,
    searchActive: Boolean,
    filterActive: Boolean,
    consecutiveEmptyPages: Int
): Boolean = baseHasMore &&
    !searchActive &&
    !(filterActive && consecutiveEmptyPages >= MAX_EMPTY_FILTER_PAGE_ADVANCES)

/** Tracks how many consecutive loaded pages added no displayed row while a filter is active. */
internal fun nextEmptyFilterPageStreak(
    previous: Int,
    filterActive: Boolean,
    filterKeyChanged: Boolean,
    loadedGrew: Boolean,
    displayedGrew: Boolean
): Int = when {
    !filterActive || filterKeyChanged || displayedGrew -> 0
    loadedGrew -> previous + 1
    else -> previous
}

/** A single-step extension of the loaded channel range so that it covers a target channel. */
internal data class GuideChannelJumpPlan(
    /** Exclusive end of the new loaded range (a page boundary, or the list size). */
    val newVisibleEnd: Int,
    /** First channel index whose programmes are loaded by the jump. */
    val programsFrom: Int
)

/**
 * Resolves, from the in-memory channel list, how to load the page containing [targetChannelId]
 * in one request. Returns null when no paging is needed or possible: the channel is unknown to
 * this category (the caller should focus the first row) or is already loaded.
 */
internal fun planGuideChannelJump(
    allChannels: List<Channel>,
    visibleCount: Int,
    targetChannelId: Long,
    pageSize: Int
): GuideChannelJumpPlan? {
    if (pageSize <= 0) return null
    val index = allChannels.indexOfFirst { it.id == targetChannelId }
    if (index < 0 || index < visibleCount) return null
    val pageStart = (index / pageSize) * pageSize
    return GuideChannelJumpPlan(
        newVisibleEnd = minOf(allChannels.size, pageStart + pageSize),
        programsFrom = maxOf(visibleCount, pageStart)
    )
}
