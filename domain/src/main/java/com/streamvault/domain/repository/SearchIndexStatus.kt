package com.streamvault.domain.repository

import kotlinx.coroutines.flow.Flow

/** State of the one-time search index upgrade. The percent is 0 to 99 and never goes down. */
sealed interface SearchIndexProgress {
    /** Nothing to do, or finished: search uses the complete index. */
    data object Ready : SearchIndexProgress

    data class Running(val percent: Int) : SearchIndexProgress

    data class Paused(val percent: Int, val reason: SearchIndexPauseReason) : SearchIndexProgress

    /** The last attempt failed. It is retried later in this process and at the next start. */
    data class Failed(val percent: Int) : SearchIndexProgress
}

enum class SearchIndexPauseReason { PLAYBACK, PROVIDER_SYNC }

interface SearchIndexStatus {
    val progress: Flow<SearchIndexProgress>
}
