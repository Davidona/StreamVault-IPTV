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
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.sync.progress.RemoteProgressChange
import com.streamvault.domain.sync.progress.RemoteProgressApplyResult
import com.streamvault.domain.sync.progress.SYNCABLE_PROGRESS_TYPES
import com.streamvault.domain.sync.progress.SyncedProgressEntry
import com.streamvault.domain.sync.progress.SyncedProgressRemoval
import com.streamvault.domain.sync.progress.WatchProgressMergePolicy
import com.streamvault.domain.sync.progress.WatchProgressSync
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Asks for background runs of [WatchProgressSync.push] and [WatchProgressSync.pull]. */
interface WatchProgressSyncScheduler {
    fun requestPush(immediate: Boolean)
    fun requestPull(force: Boolean)

    /** Keeps the background catch-up pull scheduled, or cancels it. */
    fun setPeriodicPull(enabled: Boolean)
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
    /** Loads a series' episode list from its provider into the local catalog; a no-op when the series is unknown. */
    private val loadSeriesEpisodes: suspend (providerId: Long, remoteSeriesId: String) -> Unit,
    private val settings: WatchProgressSyncSettings,
    private val state: WatchProgressSyncState,
    private val deviceName: () -> String,
    private val scheduler: WatchProgressSyncScheduler,
    private val clock: () -> Long,
    private val log: (String) -> Unit,
    private val background: CoroutineScope,
) : WatchProgressSync {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        drive: DriveAppDataAccess,
        history: PlaybackHistoryRepository,
        providers: ProviderRepository,
        resolver: PortableHistoryResolver,
        preferences: PreferencesRepository,
        series: dagger.Lazy<SeriesRepository>,
    ) : this(
        drive = drive,
        history = history,
        localProviders = { providers.getProviders().first() },
        resolve = resolver::resolve,
        loadSeriesEpisodes = { providerId, remoteSeriesId ->
            resolver.resolveSeries(providerId, remoteSeriesId)?.let { series.get().getSeriesDetails(providerId, it.id) }
        },
        settings = preferences,
        state = preferences,
        deviceName = { readDeviceName(context) },
        scheduler = WorkManagerWatchProgressScheduler(context),
        clock = System::currentTimeMillis,
        log = { Log.i(TAG, it) },
        background = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    /** When each series' episode list was last loaded for a pull, so a series that stays unmatched is not loaded on every pull. */
    private val episodeLoadAttempts = ConcurrentHashMap<Pair<Long, String>, Long>()

    private val _remoteChangesApplied = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after a pull wrote or deleted local history rows, so TV surfaces can refresh. */
    val remoteChangesApplied: SharedFlow<Unit> = _remoteChangesApplied

    override fun requestPush(immediate: Boolean) = whenActive { scheduler.requestPush(immediate) }

    override fun requestPull(force: Boolean) = whenActive { scheduler.requestPull(force) }

    /** Keeps the background catch-up pull scheduled only while sync is in use. */
    fun setPeriodicPull(enabled: Boolean) = scheduler.setPeriodicPull(enabled)

    /**
     * Queues nothing on a device that is signed out of Drive or has the switch off: most installs never use
     * Drive, and leaving the app or the player must not start a background job there.
     */
    private fun whenActive(request: () -> Unit) {
        if (!drive.isSignedIn) return
        background.launch {
            try {
                if (settings.enabled.first()) request()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                log("progress-request failed")
            }
        }
    }

    /**
     * The stored correction was measured against the clock as it was before the change, so it is dropped. The
     * empty hash makes the next push write the file again, which measures the new clock.
     */
    suspend fun onDeviceClockChanged() {
        if (state.clockOffsetMs() == 0L) return
        state.setClockOffsetMs(0L)
        state.setLastUploadHash(MEASURE_AGAIN)
        requestPush(immediate = true)
    }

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
        // Kept here much longer than in the file: the record is also what stops a Trakt import
        // from bringing a removed title back.
        history.pruneHistoryRemovals(now - LOCAL_REMOVAL_RETENTION_MS)

        val deviceId = state.deviceId()
        val file = WatchProgressFile(deviceId, deviceName(), writtenAt = 0L, entries, removals)
        val storedOffset = state.clockOffsetMs()
        val lastHash = state.lastUploadHash()
        val ownName = WatchProgressFileCodec.fileName(deviceId)
        val session = drive.withSession { session ->
            val files = session.list(WatchProgressFileCodec.FILE_PREFIX)
            val own = files.firstOrNull { it.name == ownName }
            var offset = storedOffset
            var shared = file.shiftedToSharedTime(offset, now)
            var hash = sha256(WatchProgressFileCodec.encode(shared))
            // An unchanged payload is skipped only if the file is really there: after switching Google accounts,
            // or if the file was deleted, the same payload must be written again.
            val upload = own == null || hash != lastHash
            if (upload) {
                val id = session.upload(ownName, own?.id, shared.encodedAt(now + offset))
                // Drive just stamped the file with Google's clock. If this device's clock turns out to be
                // wrong by a different amount than assumed, the file is written again with the right times.
                val uploadedAt = session.list(WatchProgressFileCodec.FILE_PREFIX)
                    .firstOrNull { it.id == id }?.modifiedAtMs?.takeIf { it > 0L }
                val measured = uploadedAt?.let { WatchProgressMergePolicy.clockOffsetMs(it, clock(), offset) }
                if (measured != null && measured != offset) {
                    offset = measured
                    shared = file.shiftedToSharedTime(offset, now)
                    hash = sha256(WatchProgressFileCodec.encode(shared))
                    session.upload(ownName, id, shared.encodedAt(now + offset))
                }
            }
            // Ages are measured against the newest file in the folder (Google's clock), never this device's
            // clock: a device with a wrong date must not delete the other devices' files.
            val newest = files.mapNotNull { it.modifiedAtMs }.maxOrNull()
            files.filter { it.name != ownName && isStale(it, newest) }.forEach { session.delete(it.id) }
            Pushed(upload, hash, offset)
        }
        return when (session) {
            is Result.Success -> {
                if (session.data.uploaded) state.setLastUploadHash(session.data.hash)
                if (session.data.clockOffsetMs != storedOffset) state.setClockOffsetMs(session.data.clockOffsetMs)
                state.setLastSyncedAtMs(now)
                log("progress-push entries=${entries.size} removals=${removals.size} uploaded=${session.data.uploaded}")
                Result.success(Unit)
            }
            is Result.Error -> {
                log("progress-push failed code=${session.message}")
                Result.Error(session.message, session.exception)
            }
            Result.Loading -> Result.Error("loading")
        }
    }

    private class Pushed(val uploaded: Boolean, val hash: String, val clockOffsetMs: Long)

    private fun WatchProgressFile.shiftedToSharedTime(offsetMs: Long, localNowMs: Long): WatchProgressFile {
        fun shared(time: Long) = WatchProgressMergePolicy.toSharedTime(time, offsetMs, localNowMs)
        return copy(
            entries = entries.map { it.copy(lastWatchedAt = shared(it.lastWatchedAt)) },
            removed = removed.map { it.copy(removedAt = shared(it.removedAt)) },
        )
    }

    private fun WatchProgressFile.encodedAt(writtenAt: Long): ByteArray =
        WatchProgressFileCodec.encode(copy(writtenAt = writtenAt))

    override suspend fun pull(): Result<Int> {
        if (!settings.enabled.first() || !drive.isSignedIn) return Result.success(0)
        // After a clock change, measure before any remote time is moved onto this clock. A failed push does not
        // stop the pull.
        if (state.lastUploadHash() == MEASURE_AGAIN) push()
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
        // The local id is part of it: a provider deleted and added again gets a new id and an empty history, so
        // the other devices' files must be read again even though the set of providers looks the same.
        val fingerprint = sha256(
            providerIdByKey.map { (key, id) -> "$key=$id" }.sorted().joinToString("\n").toByteArray()
        ).take(16)
        val ownName = WatchProgressFileCodec.fileName(state.deviceId())
        val markers = state.appliedMarkers()
        val clockOffset = state.clockOffsetMs()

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
        history.getHistoryRemovals(now - LOCAL_REMOVAL_RETENTION_MS).forEach {
            noteRemoval(RemovalKey(it.providerId, it.contentType, it.remoteContentId, it.remoteSeriesId), it.removedAt)
        }
        val decodedFiles = downloaded.files.associate { file ->
            file.id to downloaded.bytes[file.id]?.let(WatchProgressFileCodec::decode)
                ?.withCorrectedTimes(file.modifiedAtMs, clockOffset)
        }
        decodedFiles.values.filterNotNull().flatMap { it.removed }.forEach { removal ->
            val providerId = providerIdByKey[removal.providerKey] ?: return@forEach
            noteRemoval(RemovalKey(providerId, removal.contentType, removal.remoteContentId, removal.remoteSeriesId), removal.removedAt)
        }

        val changes = ArrayList<RemoteProgressChange>()
        val newMarkers = LinkedHashMap<String, String>()
        val skippedKeys = HashSet<String>()
        val missing = ArrayList<MissingEntry>()
        val readFiles = ArrayList<DriveAppDataFile>()
        for (file in downloaded.files) {
            val data = downloaded.bytes[file.id]
            if (data == null) {
                // Unchanged (keep its marker) or too large to ever read (remember it so it is not listed as new).
                markers[file.id]?.let { newMarkers[file.id] = it }
                if (file.id !in markers) newMarkers[file.id] = marker(file, fingerprint)
                continue
            }
            readFiles += file
            val decoded = decodedFiles[file.id] ?: continue
            for (entry in decoded.entries) {
                val providerId = providerIdByKey[entry.providerKey]
                if (providerId == null) {
                    skippedKeys += entry.providerKey
                    continue
                }
                val removal = removedAt[RemovalKey(providerId, entry.contentType, entry.remoteContentId, entry.remoteSeriesId)]
                if (removal != null && entry.lastWatchedAt <= removal) continue
                when (val change = toUpsert(providerId, entry)) {
                    is Resolution.Found -> changes += change.change
                    Resolution.Missing -> missing += MissingEntry(file.id, providerId, entry)
                    Resolution.Invalid -> Unit
                }
            }
            for (removal in decoded.removed) {
                val providerId = providerIdByKey[removal.providerKey]
                if (providerId == null) {
                    skippedKeys += removal.providerKey
                    continue
                }
                // A title that is not in this device's catalog has no row to delete, but the removal is still
                // kept: an older copy arriving later from a third device must not bring the title back.
                val target = resolve(providerId, removal.contentType, removal.remoteContentId, removal.remoteSeriesId)
                changes += RemoteProgressChange.Remove(
                    providerId = providerId,
                    contentType = removal.contentType,
                    contentId = target?.contentId,
                    removedAt = removal.removedAt,
                    remoteContentId = removal.remoteContentId,
                    remoteSeriesId = removal.remoteSeriesId,
                )
            }
        }

        // Everything that matched is applied first, so it does not wait for the episode lists loaded below.
        val first = when (val result = applyChanges(changes, now)) {
            is Result.Success -> result.data
            is Result.Error -> {
                log("progress-pull failed code=${result.message}")
                return Result.Error(result.message, result.exception)
            }
            Result.Loading -> return Result.Error("loading")
        }
        if (first.applied > 0) _remoteChangesApplied.tryEmit(Unit)

        val lateChanges = ArrayList<RemoteProgressChange>()
        val episodeLoads = EpisodeLoads()
        val stillMissing = resolveAfterLoadingEpisodes(missing, lateChanges, episodeLoads, now)
        val second = when (val result = applyChanges(lateChanges, clock())) {
            is Result.Success -> result.data
            is Result.Error -> {
                log("progress-pull failed code=${result.message}")
                return Result.Error(result.message, result.exception)
            }
            Result.Loading -> return Result.Error("loading")
        }
        if (second.applied > 0) _remoteChangesApplied.tryEmit(Unit)

        val applied = first.applied + second.applied
        val deferred = first.deferred + second.deferred
        // A file with an entry that still matches nothing here is read again next time.
        val unresolvedFiles = stillMissing.mapTo(HashSet()) { it.fileId }
        readFiles.filter { it.id !in unresolvedFiles }.forEach { newMarkers[it.id] = marker(it, fingerprint) }
        // A change held back because its title is playing here must be offered again: keep the files unread.
        if (deferred == 0) state.setAppliedMarkers(newMarkers)
        state.setLastSyncedAtMs(now)
        log(
            "progress-pull files=${downloaded.files.size} downloaded=${downloaded.bytes.size} " +
                "applied=$applied deferred=$deferred unresolved=${stillMissing.size} " +
                "seriesLoaded=${episodeLoads.count} skippedProviders=${skippedKeys.size}"
        )
        return Result.success(applied)
    }

    private suspend fun applyChanges(changes: List<RemoteProgressChange>, now: Long): Result<RemoteProgressApplyResult> =
        if (changes.isEmpty()) Result.success(RemoteProgressApplyResult(applied = 0)) else history.applyRemoteProgress(changes, now)

    private class MissingEntry(val fileId: String, val providerId: Long, val entry: SyncedProgressEntry)

    private class EpisodeLoads { var count = 0 }

    /**
     * A device stores a series' episodes only once the series was opened there, so progress for a series never
     * opened here matches nothing. Loads the episode lists of those series (newest progress first, at most
     * [MAX_SERIES_LOADS_PER_PULL] per pull, each series at most once per [EPISODE_LOAD_RETRY_MS]) and resolves
     * their entries again into [into]. Returns the entries that still match nothing.
     */
    private suspend fun resolveAfterLoadingEpisodes(
        missing: List<MissingEntry>,
        into: MutableList<RemoteProgressChange>,
        loads: EpisodeLoads,
        now: Long,
    ): List<MissingEntry> {
        fun seriesOf(item: MissingEntry): Pair<Long, String>? =
            item.entry.remoteSeriesId
                ?.takeIf { item.entry.contentType == ContentType.SERIES_EPISODE && it.isNotBlank() }
                ?.let { item.providerId to it }

        val loaded = HashSet<Pair<Long, String>>()
        for (item in missing.sortedByDescending { it.entry.lastWatchedAt }) {
            if (loaded.size >= MAX_SERIES_LOADS_PER_PULL) break
            val series = seriesOf(item) ?: continue
            if (series in loaded) continue
            val lastAttempt = episodeLoadAttempts[series]
            if (lastAttempt != null && now - lastAttempt in 0 until EPISODE_LOAD_RETRY_MS) continue
            episodeLoadAttempts[series] = now
            loaded += series
            try {
                withTimeoutOrNull(EPISODE_LOAD_TIMEOUT_MS) { loadSeriesEpisodes(series.first, series.second) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The provider did not answer: the entry stays unmatched and the file is read again later.
            }
        }
        loads.count = loaded.size
        if (loaded.isEmpty()) return missing

        val stillMissing = ArrayList<MissingEntry>()
        for (item in missing) {
            if (seriesOf(item) !in loaded) {
                stillMissing += item
                continue
            }
            when (val change = toUpsert(item.providerId, item.entry)) {
                is Resolution.Found -> into += change.change
                Resolution.Missing -> stillMissing += item
                Resolution.Invalid -> Unit
            }
        }
        return stillMissing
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

    private fun isStale(file: DriveAppDataFile, newestMs: Long?): Boolean =
        newestMs != null && file.modifiedAtMs?.let { newestMs - it > STALE_FILE_MS } == true

    /**
     * The file with every time corrected for the writing device's clock (see
     * [WatchProgressMergePolicy.correctedRemoteTime]) and then put on this device's clock, like the local rows.
     */
    private fun WatchProgressFile.withCorrectedTimes(uploadedAtMs: Long?, clockOffsetMs: Long): WatchProgressFile {
        fun corrected(time: Long) = WatchProgressMergePolicy.toLocalTime(
            WatchProgressMergePolicy.correctedRemoteTime(time, writtenAt, uploadedAtMs), clockOffsetMs
        )
        return copy(
            entries = entries.map { it.copy(lastWatchedAt = corrected(it.lastWatchedAt)) },
            removed = removed.map { it.copy(removedAt = corrected(it.removedAt)) },
        )
    }

    private fun marker(file: DriveAppDataFile, fingerprint: String) = "${file.modifiedAtMs ?: 0}|$fingerprint"

    companion object {
        const val TAG = "DriveSync"
        const val MAX_ENTRIES = 500
        private const val MEASURE_AGAIN = ""
        const val REMOVAL_RETENTION_MS = 90L * 24 * 60 * 60 * 1000
        const val LOCAL_REMOVAL_RETENTION_MS = 5L * 365 * 24 * 60 * 60 * 1000
        const val STALE_FILE_MS = 180L * 24 * 60 * 60 * 1000
        const val MAX_SERIES_LOADS_PER_PULL = 10
        const val EPISODE_LOAD_RETRY_MS = 6L * 60 * 60 * 1000
        const val EPISODE_LOAD_TIMEOUT_MS = 15_000L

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
