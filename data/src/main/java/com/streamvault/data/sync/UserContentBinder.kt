package com.streamvault.data.sync

import android.util.Log
import com.streamvault.data.local.dao.ContentTypeNames
import com.streamvault.data.local.dao.UserContentBindingCounts
import com.streamvault.data.local.dao.UserContentBindingFloor
import com.streamvault.data.local.dao.UserContentBindingQueries

/**
 * Re-points favorites, playback history and channel preferences at the catalog rows carrying
 * their stable key after a catalog write (docs/review/PLAN-stable-content-identity.md, section 3).
 * Must be called inside the provider transaction of that write, right after it.
 */
internal class UserContentBinder(
    private val queries: UserContentBindingQueries,
    private val clock: () -> Long = System::currentTimeMillis
) {
    /**
     * Call right before the catalog write of a section (inside its transaction) and hand the
     * result to the matching bind call: rows that write inserts are the only fallback candidates.
     */
    suspend fun captureLiveFloor(providerId: Long): UserContentBindingFloor? =
        capture(providerId, ContentTypeNames.LIVE_TYPES)

    suspend fun captureMoviesFloor(providerId: Long): UserContentBindingFloor? =
        capture(providerId, ContentTypeNames.MOVIE_TYPES)

    suspend fun captureSeriesFloor(providerId: Long): UserContentBindingFloor? =
        capture(providerId, ContentTypeNames.SERIES_TYPES)

    /** A null [floor] skips the fallback rebind (exact key rebind only). */
    suspend fun bindLive(providerId: Long, floor: UserContentBindingFloor? = null): UserContentBindingCounts =
        bind(providerId, ContentTypeNames.LIVE_TYPES, floor)

    suspend fun bindMovies(providerId: Long, floor: UserContentBindingFloor? = null): UserContentBindingCounts =
        bind(providerId, ContentTypeNames.MOVIE_TYPES, floor)

    suspend fun bindSeries(providerId: Long, floor: UserContentBindingFloor? = null): UserContentBindingCounts =
        bind(providerId, ContentTypeNames.SERIES_TYPES, floor)

    private suspend fun capture(providerId: Long, contentTypes: List<String>): UserContentBindingFloor? {
        // Nullable on purpose: mocked DAOs in unit tests return null for this call.
        val floor: UserContentBindingFloor? = queries.captureUserContentBindingFloor(providerId, contentTypes)
        return floor
    }

    private suspend fun bind(
        providerId: Long,
        contentTypes: List<String>,
        floor: UserContentBindingFloor?
    ): UserContentBindingCounts {
        val startedAt = System.nanoTime()
        // Nullable on purpose: mocked DAOs in unit tests return null for this call.
        val result: UserContentBindingCounts? =
            queries.bindUserContentAfterCatalogWrite(providerId, contentTypes, clock(), floor)
        val counts = result ?: UserContentBindingCounts()
        if (counts != UserContentBindingCounts()) {
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            Log.i(
                TAG,
                "provider=$providerId types=$contentTypes rebound=${counts.rebound} " +
                    "fallback=${counts.fallbackRebound} merged=${counts.merged} " +
                    "dropped=${counts.droppedDuplicates} stamped=${counts.stamped} in ${elapsedMs}ms"
            )
        }
        return counts
    }

    private companion object {
        const val TAG = "UserContentBinder"
    }
}
