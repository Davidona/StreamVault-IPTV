package com.streamvault.app.tvinput

import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.runSuspendCatching
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Plugin and torrent preparation for one tuned channel, with the matching release. Used from the
 * main thread only.
 */
internal class TvPreparedStream(
    private val resolve: suspend (StreamInfo) -> Result<StreamInfo>,
    private val stop: (StreamInfo) -> Unit
) {
    private var held = emptyList<StreamInfo>()

    /** The stream to play, or null when it could not be prepared or the tune is no longer wanted. */
    suspend fun prepare(streamInfo: StreamInfo, isWanted: () -> Boolean): StreamInfo? {
        // Not cancellable: a result dropped on the way back could never be released.
        val prepared = withContext(NonCancellable) {
            runSuspendCatching { resolve(streamInfo).getOrNull() }.getOrNull()
        } ?: return null
        if (!isWanted()) {
            // The same address is still in use, so it is not stopped now. It is remembered, as
            // every preparation of a torrent took its own hold on it.
            if (held.none { it.url == prepared.url }) stop(prepared) else held = held + prepared
            return null
        }
        // An entry with the same address stays: a torrent is held once per preparation, while
        // stopping a plugin session by that address would end the new one.
        val (stale, same) = held.partition { it.url != prepared.url }
        stale.forEach(stop)
        held = same + prepared
        return prepared
    }

    fun release() {
        val releasing = held
        held = emptyList()
        releasing.forEach(stop)
    }
}
