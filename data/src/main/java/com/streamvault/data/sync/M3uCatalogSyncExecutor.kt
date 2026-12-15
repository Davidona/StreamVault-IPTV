package com.streamvault.data.sync

import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.model.VodSyncMode
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.model.XmltvTimezonePolicy
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.domain.model.ProviderEpgSourceAssignment
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages

/**
 * Owns the playlist provider's catalog import policy.
 *
 * The manager still supplies shared guide/job callbacks, but playlist admission,
 * metadata updates, and playlist-provided EPG source assignment live here.
 */
internal class M3uCatalogSyncExecutor(
    private val importer: SyncManagerM3uImporter,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val countPrograms: suspend (Long) -> Int,
    private val shouldSyncEpgUpfront: (Provider) -> Boolean,
    private val updateEpgJobState: suspend (
        Provider,
        String,
        Long,
        Int?,
        Long?,
        Long?,
        String?
    ) -> Unit,
    private val refreshGuide: suspend (
        Provider,
        SyncMetadata,
        Long,
        Boolean,
        ((String) -> Unit)?
    ) -> ProviderGuideSyncResult,
    private val markBackgroundEpgQueued: suspend (Long, Long) -> Unit,
    private val progress: (Long, ((String) -> Unit)?, String) -> Unit,
    private val sanitizeThrowableMessage: (Throwable) -> String
) {
    suspend fun refreshCatalog(provider: Provider, live: Boolean, movies: Boolean, onProgress: ((String) -> Unit)? = null): SyncOutcome {
        require(live || movies)
        val previous = syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)
        val stats = withContext(Dispatchers.IO) {
            importer.importPlaylist(
                provider,
                onProgress,
                includeLive = live,
                includeMovies = movies,
                previousLiveCount = previous.liveCount,
                previousMovieCount = previous.movieCount
            )
        }
        if (stats.liveCount == 0 && stats.movieCount == 0) throw IllegalStateException("Playlist contains no supported entries for the selected sections")
        val now = System.currentTimeMillis()
        val metadata = syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)
        syncMetadataRepository.updateMetadata(metadata.copy(
            lastLiveSync = if (live) now else metadata.lastLiveSync,
            lastLiveSuccess = if (live) now else metadata.lastLiveSuccess,
            liveCount = if (live) stats.liveCount else metadata.liveCount,
            lastMovieSync = if (movies) now else metadata.lastMovieSync,
            lastMovieSuccess = if (movies) now else metadata.lastMovieSuccess,
            movieCount = if (movies) stats.movieCount else metadata.movieCount
        ))
        val warnings = stats.warnings.toMutableList()
        if (provider.epgUrl.isBlank()) assignPlaylistEpgSources(provider, stats, warnings)
        return SyncOutcome(partial = warnings.any { !SyncMessages.isNotice(it) }, warnings = warnings.distinct(),
            activation = SyncActivation.ACTIVATED_CATALOG)
    }

    suspend fun syncFull(
        provider: Provider,
        force: Boolean,
        onProgress: ((String) -> Unit)?,
        afterCatalogApply: suspend () -> Unit = {},
        // True for a deliberate provider edit, whose new playlist may legitimately be smaller.
        allowCatalogShrink: Boolean = false
    ): SyncOutcome {
        val warnings = mutableListOf<String>()
        val continuationWork = mutableListOf<SyncContinuation>()
        var stagedMutations = 0
        var metadata = syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)
        val now = System.currentTimeMillis()
        // Sections the user switched off are not imported; their stored rows are left for the purge.
        val policy = provider.contentPolicy()
        val lastSuccess = if (policy.liveEnabled) metadata.lastLiveSuccess else metadata.lastMovieSuccess

        if (force || ContentCachePolicy.shouldRefresh(lastSuccess, ContentCachePolicy.CATALOG_TTL_MILLIS, now)) {
            val stats = withContext(Dispatchers.IO) {
                importer.importPlaylist(
                    provider,
                    onProgress,
                    includeLive = policy.liveEnabled,
                    includeMovies = policy.moviesEnabled,
                    afterCatalogApply = afterCatalogApply,
                    previousLiveCount = metadata.liveCount,
                    previousMovieCount = metadata.movieCount,
                    allowCatalogShrink = allowCatalogShrink
                )
            }
            if (stats.liveCount == 0 && stats.movieCount == 0) {
                throw IllegalStateException("Playlist is empty or contains no supported entries")
            }
            stagedMutations = stats.liveCount + stats.movieCount
            warnings += stats.warnings
            if (provider.epgUrl.isBlank()) {
                assignPlaylistEpgSources(provider, stats, warnings)
            }
            metadata = metadata.copy(
                lastLiveSync = if (policy.liveEnabled) now else metadata.lastLiveSync,
                lastLiveSuccess = if (policy.liveEnabled) now else metadata.lastLiveSuccess,
                lastMovieSync = if (policy.moviesEnabled) now else metadata.lastMovieSync,
                lastSeriesSync = if (policy.moviesEnabled) now else metadata.lastSeriesSync,
                lastSeriesSuccess = if (policy.moviesEnabled) now else metadata.lastSeriesSuccess,
                lastMovieAttempt = if (policy.moviesEnabled) now else metadata.lastMovieAttempt,
                lastMovieSuccess = if (policy.moviesEnabled) now else metadata.lastMovieSuccess,
                liveCount = if (policy.liveEnabled) stats.liveCount else metadata.liveCount,
                movieCount = if (policy.moviesEnabled) stats.movieCount else metadata.movieCount,
                movieSyncMode = if (policy.moviesEnabled) VodSyncMode.FULL else metadata.movieSyncMode,
                movieWarningsCount = if (policy.moviesEnabled) stats.warnings.size else metadata.movieWarningsCount,
                movieCatalogStale = if (policy.moviesEnabled) false else metadata.movieCatalogStale,
                movieHealthySyncStreak = if (policy.moviesEnabled) 0 else metadata.movieHealthySyncStreak
            )
            syncMetadataRepository.updateMetadata(metadata)
        }

        if (!policy.guideEnabled) {
            // The guide is off (or there is no Live TV to show one for): no fetch, no job, no continuation.
        } else if (shouldSyncEpgUpfront(provider)) {
            updateEpgJobState(provider, "RUNNING", now, null, now, null, null)
            val epgResult = refreshGuide(provider, metadata, now, force, onProgress)
            val finishedAt = System.currentTimeMillis()
            updateEpgJobState(
                provider,
                when {
                    epgResult.warnings.isEmpty() -> "SUCCESS"
                    epgResult.hasRetryableFailure -> "FAILED_RETRYABLE"
                    else -> "PARTIAL"
                },
                finishedAt,
                countPrograms(provider.id),
                now,
                finishedAt.takeIf { epgResult.warnings.isEmpty() },
                epgResult.warnings.takeIf { it.isNotEmpty() }?.joinToString("; ")
            )
            warnings += epgResult.warnings
        } else {
            // SKIP only stops the playlist's own guide; the background pass still refreshes
            // assigned external sources and re-resolves mappings for the updated channel list.
            markBackgroundEpgQueued(provider.id, now)
            continuationWork += SyncContinuation(
                operation = SyncContinuationOperation.REFRESH_GUIDE,
                reason = "playlist guide refresh was handed off to background work",
                force = force
            )
        }

        return SyncOutcome(
            partial = warnings.any { !SyncMessages.isNotice(it) },
            warnings = warnings.distinct(),
            stagedMutations = stagedMutations,
            continuationWork = continuationWork,
            activation = if (stagedMutations > 0) {
                SyncActivation.ACTIVATED_CATALOG
            } else {
                SyncActivation.NO_CATALOG_CHANGE
            }
        )
    }

    suspend fun syncLive(
        provider: Provider,
        onProgress: ((String) -> Unit)?
    ): SyncOutcome {
        val now = System.currentTimeMillis()
        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RETRYING_SECTION, syncSection("Live TV")))
        val previous = syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)
        val stats = withContext(Dispatchers.IO) {
            importer.importPlaylist(
                provider,
                onProgress,
                includeLive = true,
                includeMovies = false,
                previousLiveCount = previous.liveCount
            )
        }
        if (stats.liveCount == 0) {
            throw IllegalStateException("Playlist contains no live TV entries")
        }
        val metadata = (syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id))
            .copy(lastLiveSync = now, lastLiveSuccess = now, liveCount = stats.liveCount)
        syncMetadataRepository.updateMetadata(metadata)
        return SyncOutcome(
            partial = stats.warnings.any { !SyncMessages.isNotice(it) },
            warnings = stats.warnings.distinct(),
            stagedMutations = stats.liveCount,
            activation = SyncActivation.ACTIVATED_CATALOG
        )
    }

    suspend fun syncMovies(
        provider: Provider,
        onProgress: ((String) -> Unit)?
    ): SyncOutcome {
        val now = System.currentTimeMillis()
        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RETRYING_SECTION, syncSection("Movies")))
        val previous = syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id)
        val stats = withContext(Dispatchers.IO) {
            importer.importPlaylist(
                provider,
                onProgress,
                includeLive = false,
                includeMovies = true,
                previousMovieCount = previous.movieCount
            )
        }
        if (stats.movieCount == 0) {
            throw IllegalStateException("Playlist contains no movie entries")
        }
        val metadata = (syncMetadataRepository.getMetadata(provider.id) ?: SyncMetadata(provider.id))
            .copy(
                lastMovieSync = now,
                lastMovieAttempt = now,
                lastMovieSuccess = now,
                movieCount = stats.movieCount,
                movieSyncMode = VodSyncMode.FULL,
                movieWarningsCount = stats.warnings.size,
                movieCatalogStale = false
            )
        syncMetadataRepository.updateMetadata(metadata)
        return SyncOutcome(
            partial = stats.warnings.any { !SyncMessages.isNotice(it) },
            warnings = stats.warnings.distinct(),
            stagedMutations = stats.movieCount,
            activation = SyncActivation.ACTIVATED_CATALOG
        )
    }

    private suspend fun assignPlaylistEpgSources(
        provider: Provider,
        stats: M3uImportStats,
        warnings: MutableList<String>
    ) {
        val existingSourcesByUrl = epgSourceRepository.getAllSources().first().associateBy { it.url }
        val currentAssignments = epgSourceRepository.getAssignmentsForProvider(provider.id).first()
        val assignedSourceIds = currentAssignments.mapTo(mutableSetOf()) { it.epgSourceId }
        // Reconcile: playlist-derived assignments (origin PLAYLIST) whose URL is no longer
        // advertised by the playlist header are removed so stale feeds stop syncing.
        // The playlist header guide is the provider's own guide, so SKIP mode unassigns it and
        // does not add it; sources the user assigned keep refreshing.
        val skipProviderGuide = provider.epgSyncMode == ProviderEpgSyncMode.SKIP
        val headerUrls = if (skipProviderGuide) emptySet() else stats.header.tvgUrls.toSet()
        playlistAssignmentsToRemove(currentAssignments, headerUrls, skipProviderGuide)
            .forEach { stale ->
                try {
                    epgSourceRepository.unassignSourceFromProvider(provider.id, stale.epgSourceId)
                    assignedSourceIds.remove(stale.epgSourceId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warnings += syncMessage(SyncMessageCode.WARN_M3U_EPG_SOURCE_REMOVE_FAILED, sanitizeThrowableMessage(e))
                }
            }
        if (skipProviderGuide) {
            cleanupOrphanedPlaylistSources()
            return
        }
        stats.header.tvgUrls.forEachIndexed { priority, url ->
            try {
                val source = existingSourcesByUrl[url] ?: when (
                    val addResult = epgSourceRepository.addSource(
                        "$PLAYLIST_EPG_SOURCE_NAME_PREFIX${priority + 1}",
                        url,
                        // Playlist feeds are commonly offset-less; the XMLTV convention for that is UTC.
                        timezonePolicy = XmltvTimezonePolicy.UTC,
                        origin = EpgSourceOrigin.PLAYLIST
                    )
                ) {
                    is Result.Success -> addResult.data
                    is Result.Error -> {
                        warnings += syncMessage(SyncMessageCode.WARN_M3U_EPG_SOURCE_ADD_FAILED, priority + 1, addResult.message)
                        null
                    }
                    Result.Loading -> null
                }
                if (source != null && assignedSourceIds.add(source.id)) {
                    when (val assignment = epgSourceRepository.assignSourceToProvider(provider.id, source.id, priority)) {
                        is Result.Error -> warnings += syncMessage(SyncMessageCode.WARN_M3U_EPG_SOURCE_ASSIGN_FAILED, priority + 1, assignment.message)
                        else -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warnings += syncMessage(SyncMessageCode.WARN_M3U_EPG_SOURCE_CONFIGURE_FAILED, priority + 1, sanitizeThrowableMessage(e))
            }
        }
        // Runs only after every header URL has been reused/assigned: the sources were snapshotted
        // by URL above, so cleaning up earlier would delete an orphan this sync is about to reuse.
        cleanupOrphanedPlaylistSources()
    }

    private suspend fun cleanupOrphanedPlaylistSources() {
        // Unassigned PLAYLIST sources that nobody references any more are dead weight (their
        // channels and programmes would otherwise live forever); best-effort, maintenance retries.
        try {
            epgSourceRepository.cleanupOrphanedSources()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("M3uCatalogSync", "Orphaned playlist EPG source cleanup failed", e)
        }
    }

    private companion object {
        const val PLAYLIST_EPG_SOURCE_NAME_PREFIX = "Playlist EPG "
    }
}

internal fun playlistAssignmentsToRemove(
    currentAssignments: List<ProviderEpgSourceAssignment>,
    headerUrls: Set<String>,
    skipProviderGuide: Boolean
): List<ProviderEpgSourceAssignment> {
    // A missing/attribute-less header (or one whose URLs all failed validation) is
    // indistinguishable from "no information"; keep existing assignments rather than
    // emptying the guide until a later sync. SKIP mode still unassigns everything.
    if (!skipProviderGuide && headerUrls.isEmpty()) return emptyList()
    return currentAssignments.filter {
        it.epgSourceOrigin == EpgSourceOrigin.PLAYLIST && it.epgSourceUrl !in headerUrls
    }
}
