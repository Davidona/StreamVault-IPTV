package com.streamvault.data.repository

import android.content.Context
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.data.playlist.ManagedPlaylistCodec
import com.streamvault.data.playlist.ManagedPlaylistFileStore
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ManagedPlaylist
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.ProviderSavedWithSyncErrorException
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ManagedPlaylistRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class ManagedPlaylistRepositoryImpl internal constructor(
    private val providerRepository: ProviderRepository,
    private val fileStore: ManagedPlaylistFileStore
) : ManagedPlaylistRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        providerRepository: ProviderRepository
    ) : this(
        providerRepository = providerRepository,
        fileStore = ManagedPlaylistFileStore(File(context.filesDir, ManagedPlaylists.DIRECTORY_NAME))
    )

    private val providerLocks = ConcurrentHashMap<Long, Mutex>()

    /** Serializes creation, so orphan pruning never deletes a file whose provider is being saved. */
    private val createLock = Mutex()

    override fun observePlaylists(): Flow<List<ManagedPlaylist>> =
        providerRepository.getProviders()
            .map { providers ->
                providers.filter(ManagedPlaylists::isManagedPlaylist)
                    .map { ManagedPlaylist(providerId = it.id, name = it.name) }
            }
            .distinctUntilChanged()

    override suspend fun createPlaylist(name: String, firstEntry: ManagedPlaylistEntry): Result<Long> =
        guarded { createLock.withLock {
            val entry = ManagedPlaylistCodec.sanitize(firstEntry)
            val playlistName = name.trim().takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it }
                ?: throw ManagedPlaylistException(ManagedPlaylistIssue.INVALID_INPUT, "Playlist name is required")
            val knownUrls = providerRepository.getProviders().first()
                .map { it.m3uUrl.ifBlank { it.serverUrl } }
            val file = withContext(Dispatchers.IO) {
                runCatching { fileStore.pruneUnreferenced(knownUrls) }
                fileStore.newPlaylistFile().also { fileStore.write(it, listOf(entry)) }
            }
            val result = providerRepository.setupProvider(
                ProviderSetupRequest.Configured(
                    name = playlistName,
                    configuration = M3uConfig(playlistUrl = fileStore.fileUrl(file))
                )
            )
            when (result) {
                is Result.Success -> result.data.id
                is Result.Error -> {
                    // A failed first sync leaves the provider saved. It must not stay behind
                    // without its file, and it keeps the file if it cannot be removed.
                    val saved = (result.exception as? ProviderSavedWithSyncErrorException)?.provider
                    if (saved == null || providerRepository.deleteProvider(saved.id) is Result.Success) {
                        withContext(Dispatchers.IO) { fileStore.delete(file) }
                    }
                    throw ManagedPlaylistException(ManagedPlaylistIssue.STORAGE_FAILED, result.message, result.exception)
                }
                Result.Loading -> {
                    withContext(Dispatchers.IO) { fileStore.delete(file) }
                    throw ManagedPlaylistException(ManagedPlaylistIssue.STORAGE_FAILED, "Unexpected loading state")
                }
            }
        } }

    override suspend fun getEntries(providerId: Long): Result<List<ManagedPlaylistEntry>> = guarded {
        val file = playlistFile(providerId)
        withContext(Dispatchers.IO) { fileStore.read(file) }
    }

    override suspend fun addEntry(providerId: Long, entry: ManagedPlaylistEntry): Result<Unit> =
        edit(providerId) { entries ->
            val clean = ManagedPlaylistCodec.sanitize(entry)
            if (entries.any { ManagedPlaylistCodec.sameStream(it.url, clean.url) }) {
                throw ManagedPlaylistException(ManagedPlaylistIssue.DUPLICATE_URL)
            }
            entries + clean
        }

    override suspend fun updateEntry(providerId: Long, index: Int, entry: ManagedPlaylistEntry): Result<Unit> =
        edit(providerId) { entries ->
            requireIndex(entries, index)
            val clean = ManagedPlaylistCodec.sanitize(entry)
            val duplicate = entries.withIndex().any { (i, existing) ->
                i != index && ManagedPlaylistCodec.sameStream(existing.url, clean.url)
            }
            if (duplicate) throw ManagedPlaylistException(ManagedPlaylistIssue.DUPLICATE_URL)
            entries.toMutableList().also { it[index] = keepingIdentity(entries[index], clean) }
        }

    override suspend fun removeEntry(providerId: Long, index: Int): Result<Unit> =
        edit(providerId) { entries ->
            requireIndex(entries, index)
            // The importer refuses to commit an empty catalog, so an empty playlist would keep its
            // last channel forever. The UI offers "delete playlist" instead.
            if (entries.size == 1) throw ManagedPlaylistException(ManagedPlaylistIssue.LAST_ENTRY)
            entries.toMutableList().also { it.removeAt(index) }
        }

    override suspend fun moveEntry(providerId: Long, fromIndex: Int, toIndex: Int): Result<Unit> =
        edit(providerId) { entries ->
            requireIndex(entries, fromIndex)
            requireIndex(entries, toIndex)
            entries.toMutableList().also { it.add(toIndex, it.removeAt(fromIndex)) }
        }

    override suspend fun renamePlaylist(providerId: Long, name: String): Result<Unit> = guarded {
        val trimmed = name.trim().takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it }
            ?: throw ManagedPlaylistException(ManagedPlaylistIssue.INVALID_INPUT, "Playlist name is required")
        lockFor(providerId).withLock {
            val provider = providerRepository.getProvider(providerId)
                ?.takeIf(ManagedPlaylists::isManagedPlaylist)
                ?: throw ManagedPlaylistException(ManagedPlaylistIssue.NOT_FOUND)
            if (provider.name == trimmed) return@withLock
            when (val result = providerRepository.updateProvider(provider.copy(name = trimmed))) {
                is Result.Success -> Unit
                is Result.Error -> throw ManagedPlaylistException(
                    ManagedPlaylistIssue.STORAGE_FAILED, result.message, result.exception
                )
                Result.Loading -> Unit
            }
        }
    }

    override suspend fun deletePlaylist(providerId: Long): Result<Unit> = guarded {
        lockFor(providerId).withLock {
            val file = playlistFile(providerId)
            when (val result = providerRepository.deleteProvider(providerId)) {
                is Result.Success -> withContext(Dispatchers.IO) { fileStore.delete(file) }
                is Result.Error -> throw ManagedPlaylistException(
                    ManagedPlaylistIssue.STORAGE_FAILED, result.message, result.exception
                )
                Result.Loading -> Unit
            }
        }
        providerLocks.remove(providerId)
        Unit
    }

    /**
     * Applies [transform] to the playlist file and syncs the provider. If the sync fails the old
     * file content is restored, so the file and the visible catalog never disagree.
     */
    private suspend fun edit(
        providerId: Long,
        transform: (List<ManagedPlaylistEntry>) -> List<ManagedPlaylistEntry>
    ): Result<Unit> = guarded {
        lockFor(providerId).withLock {
            val file = playlistFile(providerId)
            val previous = withContext(Dispatchers.IO) { fileStore.read(file) }
            val updated = transform(previous)
            if (updated == previous) return@withLock
            withContext(Dispatchers.IO) { fileStore.write(file, updated) }
            val sync = providerRepository.refreshProviderData(providerId, force = true)
            if (sync !is Result.Success) {
                withContext(Dispatchers.IO) { fileStore.write(file, previous) }
                val message = (sync as? Result.Error)?.message ?: "Sync did not complete"
                throw ManagedPlaylistException(
                    ManagedPlaylistIssue.STORAGE_FAILED,
                    message,
                    (sync as? Result.Error)?.exception
                )
            }
        }
    }

    /**
     * [edited] with the identity name of [old] while the URL still names the same stream, so the
     * next sync updates the channel instead of replacing it.
     */
    private fun keepingIdentity(old: ManagedPlaylistEntry, edited: ManagedPlaylistEntry): ManagedPlaylistEntry {
        val sameChannel = M3uSourceIdentity.urlKey(old.url) == M3uSourceIdentity.urlKey(edited.url)
        val identityName = if (sameChannel) old.identityName.ifEmpty { old.name } else ""
        return edited.copy(identityName = ManagedPlaylistCodec.identityNameFor(identityName, edited.name))
    }

    private suspend fun playlistFile(providerId: Long): File {
        val provider: LegacyProvider = providerRepository.getProvider(providerId)
            ?.takeIf(ManagedPlaylists::isManagedPlaylist)
            ?: throw ManagedPlaylistException(ManagedPlaylistIssue.NOT_FOUND)
        return fileStore.fileFor(provider.m3uUrl.ifBlank { provider.serverUrl })
            ?: throw ManagedPlaylistException(ManagedPlaylistIssue.NOT_FOUND)
    }

    private fun requireIndex(entries: List<ManagedPlaylistEntry>, index: Int) {
        if (index !in entries.indices) throw ManagedPlaylistException(ManagedPlaylistIssue.INVALID_ENTRY)
    }

    private fun lockFor(providerId: Long): Mutex = providerLocks.getOrPut(providerId) { Mutex() }

    private inline fun <T> guarded(block: () -> T): Result<T> = try {
        Result.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: ManagedPlaylistException) {
        Result.Error(e.message ?: e.issue.name, e)
    } catch (e: Exception) {
        Result.Error(
            e.message ?: "Managed playlist storage failed",
            ManagedPlaylistException(ManagedPlaylistIssue.STORAGE_FAILED, e.message ?: "", e)
        )
    }
}
