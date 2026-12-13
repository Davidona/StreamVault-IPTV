package com.streamvault.domain.model

data class Category(
    val id: Long,
    val roomId: Long = id,
    val name: String,
    val parentId: Long? = null,
    val type: ContentType = ContentType.LIVE,
    val isVirtual: Boolean = false,
    val count: Int = 0,
    val providerOrder: Int = 0,
    val isAdult: Boolean = false,
    val isUserProtected: Boolean = false,
    /**
     * Channels whose primary category this is, when that differs from [count] (an M3U channel listed
     * under several groups is counted in each group but belongs to one primary). Totals across
     * categories, such as "All channels", sum this so a channel is counted once. Null means [count].
     */
    val primaryCount: Int? = null
) {
    /** Count to use when summing categories into a total of distinct channels. */
    val countForTotals: Int get() = primaryCount ?: count

    init {
        require(count >= 0) { "count must be non-negative" }
    }
}
