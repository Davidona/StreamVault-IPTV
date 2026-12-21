package com.streamvault.domain.repository

import com.streamvault.domain.model.ManagedPlaylistEntry
import kotlinx.coroutines.flow.Flow

/**
 * Stream URLs recently played from the Single stream dialog, newest first, so a TV user does not
 * have to type a long URL twice. Stored on the device only.
 */
interface SingleStreamHistoryRepository {
    fun observeRecent(): Flow<List<ManagedPlaylistEntry>>

    /** Moves [entry] to the front (matching by URL) and trims the list to its limit. */
    suspend fun record(entry: ManagedPlaylistEntry)

    suspend fun remove(url: String)
}
