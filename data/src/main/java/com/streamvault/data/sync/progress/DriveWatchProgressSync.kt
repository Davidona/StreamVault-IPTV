package com.streamvault.data.sync.progress

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.streamvault.data.manager.DriveAppDataAccess
import com.streamvault.data.manager.DriveAppDataFile
import com.streamvault.data.manager.PortableHistoryResolver
import com.streamvault.data.manager.ResolvedHistoryTarget
import com.streamvault.data.manager.providerSyncKey
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.sync.progress.RemoteProgressChange
import com.streamvault.domain.sync.progress.RemoteProgressApplyResult
import com.streamvault.domain.sync.progress.SYNCABLE_PROGRESS_TYPES
import com.streamvault.domain.sync.progress.SyncedProgressEntry
import com.streamvault.domain.sync.progress.SyncedProgressRemoval
import com.streamvault.domain.sync.progress.WatchProgressSync
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first

/** Asks for background runs of [WatchProgressSync.push] and [WatchProgressSync.pull]. */
interface WatchProgressSyncScheduler {
    fun requestPush(immediate: Boolean)
    fun requestPull(force: Boolean)
}

/**
 * Shares watch progress between devices through the Google Drive app folder: one file per device, merged
 * locally on the reading device (see docs/drive-progress-sync-plan.md).
 */
@Singleton
class DriveWatchProgressSync internal constructor(
    private val drive: DriveAppDataAccess,
    private val history: PlaybackHistoryRepository,
    private val localProviders: suspend () -> List<LegacyProvider>,
    private val resolve: suspend (providerId: Long, type: ContentType, remoteId: String, remoteSeriesId: String?) -> ResolvedHistoryTarget?,
    private val settings: WatchProgressSyncSettings,
    private val state: WatchProgressSyncState,
    private val deviceName: () -> String,
    private val scheduler: WatchProgressSyncScheduler,
    private val clock: () -> Long,
    private val log: (String) -> Unit,
) : WatchProgressSync {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        drive: DriveAppDataAccess,
        history: PlaybackHistoryRepository,
        providers: ProviderRepository,
        resolver: PortableHistoryResolver,
        preferences: PreferencesRepository,
    ) : this(
        drive = drive,
        history = history,
        localProviders = { providers.getProviders().first() },
        resolve = resolver::resolve,
        settings = preferences,
        state = preferences,
        deviceName = { readDeviceName(context) },
        scheduler = WorkManagerWatchProgressScheduler(context),
        clock = System::currentTimeMillis,
        log = { Log.i(TAG, it) },
    )

    private val _remoteChangesApplied = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after a pull wrote or deleted local history rows, so TV surfaces can refresh. */
    val remoteChangesApplied: SharedFlow<Unit> = _remoteChangesApplied

    override fun requestPush(immediate: Boolean) = scheduler.requestPush(immediate)

    override fun requestPull(force: Boolean) = scheduler.requestPull(force)

    override suspend fun push(): Result<Unit> {
        if (!settings.enabled.first() || !drive.isSignedIn || history.isIncognitoModeEnabled()) {
            return Result.success(Unit)
        }
        return try {
            doPush()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("progress-push failed")
            Result.Error(error.javaClass.simpleName, error)
        }
    }

    private suspend fun doPush(): Result<Unit> {
        val now = clock()
        val keyByProvider = localProviders().associate { it.id to providerSyncKey(it) }
        val removalCutoff = now - REMOVAL_RETENTION_MS
        val entries = history.getSyncableHistory(MAX_ENTRIES).mapNotNull { it.toEntry(keyByProvider) }
        val removals = history.getHistoryRemovals(removalCutoff).mapNotNull { removal ->
            val key = keyByProvider[removal.providerId] ?: return@mapNotNull null
            if (removal.contentType !in SYNCABLE_PROGRESS_TYPES) return@mapNotNull null
            SyncedProgressRemoval(key, removal.contentType, removal.remoteContentId, removal.remoteSeriesId, removal.removedAt)
        }
        history.pruneHistoryRemovals(removalCutoff)

        val deviceId = state.deviceId()
        val file = WatchProgressFile(deviceId, deviceName(), writtenAt = 0L, entries, removals)
        val hash = sha256(WatchProgressFileCodec.encode(file))
        val unchanged = hash == state.lastUploadHash()
        val bytes = WatchProgressFileCodec.encode(file.copy(writtenAt = now))
        val ownName = WatchProgressFileCodec.fileName(deviceId)
        val session = drive.withSession { session ->
            val files = session.list(WatchProgressFileCodec.FILE_PREFIX)
            val own = files.firstOrNull { it.name == ownName }
            // An unchanged payload is skipped only if the file is really there: after switching Google accounts,
            // or if the file was deleted, the same payload must be written again.
            val upload = own == null || !unchanged
            if (upload) session.upload(ownName, own?.id, bytes)
            files.filter { it.name != ownName && isStale(it, now) }.forEach { session.delete(it.id) }
            upload
        }
        return when (session) {
            is Result.Success -> {
                if (session.data) state.setLastUploadHash(hash)
                state.setLastSyncedAtMs(now)
                log("progress-push entries=${entries.size} removals=${removals.size} uploaded=${session.data}")
                Result.success(Unit)
            }
            is Result.Error -> {
                log("progress-push failed code=${session.message}")
                Result.Error(session.message, session.exception)
            }
            Result.Loading -> Result.Error("loading")
        }
    }

    override suspend fun pull(): Result<Int> {
        if (!settings.enabled.first() || !drive.isSignedIn) return Result.success(0)
        return try {
            doPull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log("progress-pull failed")
            Result.Error(error.javaClass.simpleName, error)
        }
    }

    private class Downloaded(val files: List<DriveAppDataFile>, val bytes: Map<String, ByteArray>)

    private data class RemovalKey(
        val providerId: Long,
        val contentType: ContentType,
        val remoteContentId: String,
        val remoteSeriesId: String?,
    )

    private suspend fun doPull(): Result<Int> {
        val now = clock()
        val providers = localProviders()
        val providerIdByKey = providers.associate { providerSyncKey(it) to it.id }
        val fingerprint = sha256(providerIdByKey.keys.sorted().joinToString("\n").toByteArray()).take(16)
        val ownName = WatchProgressFileCodec.fileName(state.deviceId())
        val markers = state.appliedMarkers()

        val session = drive.withSession { session ->
            val files = session.list(WatchProgressFileCodec.FILE_PREFIX).filter { it.name != ownName }
            val bytes = HashMap<String, ByteArray>()
            for (file in files) {
                if (markers[file.id] == marker(file, fingerprint)) continue
                if (file.sizeBytes > WatchProgressFileCodec.MAX_FILE_BYTES) continue
                bytes[file.id] = session.download(file.id, WatchProgressFileCodec.MAX_FILE_BYTES)
            }
            Downloaded(files, bytes)
        }
        val downloaded = when (session) {
            is Result.Success -> session.data
            is Result.Error -> {
                log("progress-pull failed code=${session.message}")
                return Result.Error(session.message, session.exception)
            }
            Result.Loading -> return Result.Error("loading")
        }

        // Latest known removal per title: this device's own and those received earlier (both kept as local
        // records), plus those in the files read now. An entry not watched since its removal is dropped, so an
        // older copy from another device cannot bring a removed title back.
        val removedAt = HashMap<RemovalKey, Long>()
        fun noteRemoval(key: RemovalKey, at: Long) { removedAt[key] = maxOf(removedAt[key] ?: Long.MIN_VALUE, at) }
        history.getHistoryRemovals(now - REMOVAL_RETENTION_MS).forEach {
            noteRemoval(RemovalKey(it.providerId, it.contentType, it.remoteContentId, it.remoteSeriesId), it.removedAt)
        }
        val decodedFiles = downloaded.files.associate { file ->
            file.id to downloaded.bytes[file.id]?.let(WatchProgressFileCodec::decode)
        }
        decodedFiles.values.filterNotNull().flatMap { it.removed }.forEach { removal ->
            val providerId = providerIdByKey[removal.providerKey] ?: return@forEach
            noteRemoval(RemovalKey(providerId, removal.contentType, removal.remoteContentId, removal.remoteSeriesId), removal.removedAt)
        }

        val changes = ArrayList<RemoteProgressChange>()
        val newMarkers = LinkedHashMap<String, String>()
        val skippedKeys = HashSet<String>()
        var unresolved = 0
        for (file in downloaded.files) {
            val data = downloaded.bytes[file.id]
            if (data == null) {
                // Unchanged (keep its marker) or too large to ever read (remember it so it is not listed as new).
                markers[file.id]?.let { newMarkers[file.id] = it }
                if (file.id !in markers) newMarkers[file.id] = marker(file, fingerprint)
                continue
            }
            val decoded = decodedFiles[file.id]
            var fileUnresolved = 0
            if (decoded != null) {
                for (entry in decoded.entries) {
                    val providerId = providerIdByKey[entry.providerKey]
                    if (providerId == null) {
                        skippedKeys += entry.providerKey
                        continue
                    }
                    val removal = removedAt[RemovalKey(providerId, entry.contentType, entry.remoteContentId, entry.remoteSeriesId)]
                    if (removal != null && entry.lastWatchedAt <= removal) continue
                    val change = toUpsert(providerId, entry)
                    when (change) {
                        is Resolution.Found -> changes += change.change
                        Resolution.Missing -> fileUnresolved++
                        Resolution.Invalid -> Unit
                    }
                }
                for (removal in decoded.removed) {
                    val providerId = providerIdByKey[removal.providerKey]
                    if (providerId == null) {
                        skippedKeys += removal.providerKey
                        continue
                    }
                    val target = resolve(providerId, removal.contentType, removal.remoteContentId, removal.remoteSeriesId)
                        ?: continue
                    changes += RemoteProgressChange.Remove(
                        providerId = providerId,
                        contentType = removal.contentType,
                        contentId = target.contentId,
                        removedAt = removal.removedAt,
                        remoteContentId = removal.remoteContentId,
                        remoteSeriesId = removal.remoteSeriesId,
                    )
                }
            }
            unresolved += fileUnresolved
            if (fileUnresolved == 0) newMarkers[file.id] = marker(file, fingerprint)
        }

        val outcome = if (changes.isEmpty()) {
            RemoteProgressApplyResult(applied = 0)
        } else {
            when (val result = history.applyRemoteProgress(changes, now)) {
                is Result.Success -> result.data
                is Result.Error -> {
                    log("progress-pull failed code=${result.message}")
                    return Result.Error(result.message, result.exception)
                }
                Result.Loading -> return Result.Error("loading")
            }
        }
        val applied = outcome.applied
        // A change held back because its title is playing here must be offered again: keep the files unread.
        if (outcome.deferred == 0) state.setAppliedMarkers(newMarkers)
        state.setLastSyncedAtMs(now)
        if (applied > 0) _remoteChangesApplied.tryEmit(Unit)
        log(
            "progress-pull files=${downloaded.files.size} downloaded=${downloaded.bytes.size} " +
                "applied=$applied deferred=${outcome.deferred} unresolved=$unresolved skippedProviders=${skippedKeys.size}"
        )
        return Result.success(applied)
    }

    private sealed interface Resolution {
        data class Found(val change: RemoteProgressChange.Upsert) : Resolution
        data object Missing : Resolution
        data object Invalid : Resolution
    }

    private suspend fun toUpsert(providerId: Long, entry: SyncedProgressEntry): Resolution {
        val target = resolve(providerId, entry.contentType, entry.remoteContentId, entry.remoteSeriesId)
            ?: return Resolution.Missing
        return try {
            Resolution.Found(
                RemoteProgressChange.Upsert(
                    PlaybackHistory(
                        contentId = target.contentId,
                        contentType = entry.contentType,
                        providerId = providerId,
                        remoteContentId = entry.remoteContentId,
                        remoteSeriesId = entry.remoteSeriesId,
                        title = target.title.ifBlank { entry.title.ifBlank { "-" } },
                        posterUrl = target.posterUrl ?: WatchProgressFileCodec.safePosterUrl(entry.posterUrl),
                        streamUrl = target.streamUrl,
                        resumePositionMs = entry.resumePositionMs,
                        totalDurationMs = entry.totalDurationMs,
                        lastWatchedAt = entry.lastWatchedAt,
                        watchCount = entry.watchCount,
                        watchedStatus = entry.watchedStatus,
                        seriesId = target.seriesId,
                        seasonNumber = entry.seasonNumber,
                        episodeNumber = entry.episodeNumber,
                    )
                )
            )
        } catch (_: IllegalArgumentException) {
            Resolution.Invalid
        }
    }

    private fun PlaybackHistory.toEntry(keyByProvider: Map<Long, String>): SyncedProgressEntry? {
        if (contentType !in SYNCABLE_PROGRESS_TYPES) return null
        val key = keyByProvider[providerId] ?: return null
        val remoteId = remoteContentId?.takeIf { it.isNotBlank() } ?: return null
        return SyncedProgressEntry(
            providerKey = key,
            contentType = contentType,
            remoteContentId = remoteId,
            remoteSeriesId = remoteSeriesId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            resumePositionMs = resumePositionMs,
            totalDurationMs = totalDurationMs,
            watchedStatus = watchedStatus,
            watchCount = watchCount,
            lastWatchedAt = lastWatchedAt,
            title = title,
            posterUrl = posterUrl,
        )
    }

    private fun isStale(file: DriveAppDataFile, now: Long): Boolean =
        file.modifiedAtMs?.let { now - it > STALE_FILE_MS } == true

    private fun marker(file: DriveAppDataFile, fingerprint: String) = "${file.modifiedAtMs ?: 0}|$fingerprint"

    companion object {
        const val TAG = "DriveSync"
        const val MAX_ENTRIES = 500
        const val REMOVAL_RETENTION_MS = 90L * 24 * 60 * 60 * 1000
        const val STALE_FILE_MS = 180L * 24 * 60 * 60 * 1000

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private fun readDeviceName(context: Context): String {
            val configured = try {
                Settings.Global.getString(context.contentResolver, "device_name")
            } catch (_: Exception) {
                null
            }
            return configured?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty()
        }
    }
}
