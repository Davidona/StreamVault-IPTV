package com.streamvault.domain.repository

import com.streamvault.domain.model.ManagedPlaylist
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.Result
import kotlinx.coroutines.flow.Flow

/**
 * Playlists the user builds by hand from single stream URLs.
 *
 * Each playlist is an ordinary M3U provider whose playlist file lives in app storage and is
 * rewritten by these calls; every change is followed by a sync of that provider so channels,
 * favorites and groups keep working through the normal M3U pipeline. Errors carry a
 * [com.streamvault.domain.model.ManagedPlaylistException] whose issue the UI localizes.
 */
interface ManagedPlaylistRepository {
    /** Managed playlists, in provider order. */
    fun observePlaylists(): Flow<List<ManagedPlaylist>>

    /** Creates a playlist holding [firstEntry] and returns its provider id. */
    suspend fun createPlaylist(name: String, firstEntry: ManagedPlaylistEntry): Result<Long>

    suspend fun getEntries(providerId: Long): Result<List<ManagedPlaylistEntry>>

    /** Appends [entry]; fails with DUPLICATE_URL when the URL is already in the playlist. */
    suspend fun addEntry(providerId: Long, entry: ManagedPlaylistEntry): Result<Unit>

    suspend fun updateEntry(providerId: Long, index: Int, entry: ManagedPlaylistEntry): Result<Unit>

    /** Fails with LAST_ENTRY when [index] is the only entry; delete the provider instead. */
    suspend fun removeEntry(providerId: Long, index: Int): Result<Unit>

    suspend fun moveEntry(providerId: Long, fromIndex: Int, toIndex: Int): Result<Unit>

    suspend fun renamePlaylist(providerId: Long, name: String): Result<Unit>

    /** Deletes the provider (channels, favorites, groups) and its playlist file. */
    suspend fun deletePlaylist(providerId: Long): Result<Unit>
}
