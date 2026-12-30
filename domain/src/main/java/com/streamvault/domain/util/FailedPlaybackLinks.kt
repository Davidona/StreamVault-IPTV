package com.streamvault.domain.util

/**
 * Stream links that failed to play or were refused. A provider that keeps a resolved link for reuse
 * checks here and asks the server for a new one. Only the failed link is affected: another player or
 * a recording already reading it keeps its connection.
 */
object FailedPlaybackLinks {
    private const val MAX_ENTRIES = 64
    private val links = LinkedHashSet<String>()

    @Synchronized
    fun report(url: String?) {
        if (url.isNullOrBlank()) return
        links.remove(url)
        links.add(url)
        while (links.size > MAX_ENTRIES) links.remove(links.first())
    }

    /** True once for each report of [url]. */
    @Synchronized
    fun consume(url: String): Boolean = links.remove(url)
}
