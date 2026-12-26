package com.streamvault.domain.model

/** Which of a set of series are part way through or watched to the end, by the rules of the Movies and Series filters. */
data class SeriesWatchState(
    /** Series with an episode stopped part way. */
    val inProgressIds: Set<Long> = emptySet(),
    /** Series whose known episodes are all finished. A series with no known episodes is not one of them. */
    val fullyWatchedIds: Set<Long> = emptySet()
)
