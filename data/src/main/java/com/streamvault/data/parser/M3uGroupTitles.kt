package com.streamvault.data.parser

/**
 * Splits an M3U `group-title` into its groups. Kodi IPTV Simple allows several groups separated by
 * `;` (`group-title="Entertainment;HD Channels"`): the channel is one entry that is listed under
 * each group. The first group is the channel's primary category; the rest are secondary.
 */
object M3uGroupTitles {
    const val UNCATEGORIZED = "Uncategorized"
    private const val SEPARATOR = ';'

    /**
     * Trimmed, non-blank groups, de-duplicated case-insensitively (the first spelling and order
     * win). Never empty: a blank title yields [UNCATEGORIZED].
     */
    fun split(rawGroupTitle: String?): List<String> {
        val seen = HashSet<String>()
        val groups = ArrayList<String>(2)
        rawGroupTitle.orEmpty().split(SEPARATOR).forEach { part ->
            val name = part.trim()
            if (name.isNotEmpty() && seen.add(name.lowercase())) groups += name
        }
        return groups.ifEmpty { listOf(UNCATEGORIZED) }
    }
}
