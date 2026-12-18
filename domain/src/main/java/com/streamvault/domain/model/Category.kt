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
    val primaryCount: Int? = null,
    /**
     * Name to show instead of [name], when [name] is an identity rather than a label. A combined
     * source that lists each provider's categories separately names them "Provider › Category":
     * ids, channel orders and backups are keyed on that, while lists show the category's own name
     * here and [providerLabel] under it. Null means show [name].
     */
    val displayName: String? = null,
    /** Provider a category comes from, shown under its name in a combined source. Null shows no line. */
    val providerLabel: String? = null
) {
    /** Count to use when summing categories into a total of distinct channels. */
    val countForTotals: Int get() = primaryCount ?: count

    init {
        require(count >= 0) { "count must be non-negative" }
    }
}
