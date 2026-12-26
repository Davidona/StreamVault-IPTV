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
    /** Provider or providers ("A + B" when merged) a category comes from, shown under its name in a combined source. */
    val providerLabel: String? = null,
    /**
     * Key of this category's own channel order and sort mode, when a combined source lists another
     * category with the same [name]. Null means the order is keyed on the name.
     */
    val orderKey: String? = null
) {
    /** Count to use when summing categories into a total of distinct channels. */
    val countForTotals: Int get() = primaryCount ?: count

    /**
     * One-line label where there is no second line for [providerLabel], such as a shelf heading: "Action · Provider".
     * The category comes first, because a long line loses its end.
     */
    val oneLineLabel: String
        get() = if (displayName == null || providerLabel.isNullOrBlank()) displayName ?: name else "$displayName · $providerLabel"

    init {
        require(count >= 0) { "count must be non-negative" }
    }
}
