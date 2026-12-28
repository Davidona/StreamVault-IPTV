package com.streamvault.data.manager

import com.streamvault.data.provider.getMetadataSnapshot
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.matching.CatalogContentMatcher
import com.streamvault.data.local.dao.BackupRestoreLedgerDao
import com.streamvault.data.local.dao.CatalogNameEntry
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.epg.storedPin
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.PlaybackHistoryRemovalDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.VirtualGroupDao
import com.streamvault.data.local.entity.BackupRestoreItemEntity
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.SearchHistoryEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
import com.streamvault.domain.manager.PortableContentReference
import com.streamvault.domain.manager.PortableCategoryReference
import com.streamvault.domain.manager.PortableCustomGroupBackup
import com.streamvault.domain.manager.PortableFavoriteBackup
import com.streamvault.domain.manager.PortablePlaybackHistoryBackup
import com.streamvault.domain.manager.PortableProtectedContentBackup
import com.streamvault.domain.manager.PortableHiddenContentBackup
import com.streamvault.domain.manager.PortableContentPreferenceBackup
import com.streamvault.domain.manager.PortableVariantChoiceBackup
import com.streamvault.domain.manager.PortableVodTrackPreferenceBackup
import com.streamvault.domain.manager.PortableManualEpgMappingV14Backup
import com.streamvault.domain.manager.PortableMultiViewPresetV14Backup
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.ScheduledRecordingBackup
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.Result
import com.streamvault.data.provider.toLegacyProvider
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.PortableSearchHistoryBackup
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.settings.VodTrackPreferenceScope
import com.streamvault.domain.settings.VodTrackPreferences
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RestoreResolutionSummary(
    val appliedCount: Int = 0,
    val unresolvedCount: Int = 0,
    val failedCount: Int = 0,
    /** Items given up on this pass (attempt or age cap, or dropped by a Replace deadline). */
    val abandonedCount: Int = 0
)

/** Applies portable restore intentions after provider catalog transactions commit. */
@Singleton
class PendingBackupRestoreCoordinator @Inject constructor(
    private val ledgerDao: BackupRestoreLedgerDao,
    private val providerDao: ProviderDao,
    private val favoriteDao: FavoriteDao,
    private val virtualGroupDao: VirtualGroupDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val channelPreferenceDao: ChannelPreferenceDao,
    private val channelEpgMappingDao: ChannelEpgMappingDao,
    private val epgSourceDao: EpgSourceDao,
    private val preferencesRepository: PreferencesRepository,
    private val providerSnapshotRepository: ProviderSnapshotRepository,
    private val recordingManager: RecordingManager,
    private val gson: Gson,
    private val categoryDao: CategoryDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
    private val removalDao: PlaybackHistoryRemovalDao? = null
) {
    private data class ReplaceScopePayload(
        val provider: BackupProviderReference?,
        val targetSection: String,
        val contentType: ContentType? = null
    )

    private val providerLocks = ConcurrentHashMap<Long, Mutex>()

    /** Wall clock, replaceable in tests. */
    internal var clock: () -> Long = System::currentTimeMillis

    /**
     * [countAttempt] is true only for a completed full provider sync or a manual retry. Incidental
     * passes (category hydration, Stalker sections, app start, the restore itself) leave the
     * attempt counter alone so [MAX_RESTORE_ATTEMPTS] is not used up by them; those items are
     * still bounded by [MAX_RESTORE_AGE_MS]. Global items never count here: one provider sync
     * must not spend an attempt of a record that spans every provider.
     */
    suspend fun applyForProvider(providerId: Long, countAttempt: Boolean = false): RestoreResolutionSummary {
        val providerSummary = providerLocks.getOrPut(providerId) { Mutex() }.withLock {
            providerDao.getById(providerId) ?: return@withLock RestoreResolutionSummary()
            applyItems(retryableItemsForProvider(providerId), providerId, countAttempt)
        }
        // Global records such as multiview presets can span providers. Retry them after every
        // provider commit so the final required catalog becoming available applies the preset.
        return providerSummary + applyGlobal()
    }

    suspend fun applyGlobal(countAttempt: Boolean = false): RestoreResolutionSummary = providerLocks.getOrPut(0L) { Mutex() }.withLock {
        applyItems(ledgerDao.getRetryableItems(GLOBAL_PROVIDER_KEY).orEmpty(), providerId = 0L, countAttempt = countAttempt)
    }

    suspend fun applyAllAvailable() {
        // Finished jobs keep their row (re-import detection reads its status) but drop item payloads.
        ledgerDao.pruneFinishedJobItems(System.currentTimeMillis() - FINISHED_JOB_RETENTION_MS)
        applyGlobal()
        providerDao.getAllSync().forEach { provider -> applyForProvider(provider.id) }
    }

    /** Hidden categories normally skip item downloads. Pending user state is the one-time exception. */
    suspend fun requiredHiddenCategoryIds(providerId: Long, contentType: ContentType): Set<Long> {
        val hidden = preferencesRepository.getHiddenCategoryIds(providerId, contentType).first()
        if (hidden.isEmpty()) return emptySet()
        val providerItems = retryableItemsForProvider(providerId)
        val globalItems = ledgerDao.getRetryableItems(GLOBAL_PROVIDER_KEY).orEmpty()
            .filterNot { global -> providerItems.any { it.id == global.id } }
        val required = linkedSetOf<Long>()
        (providerItems.map { it to false } + globalItems.map { it to true }).forEach { (item, isGlobal) ->
            portableReferences(item).forEach { reference ->
                if (reference.contentType != contentType) return@forEach
                if (isGlobal && resolveProviderId(reference.provider) != providerId) return@forEach
                reference.remoteCategoryId?.toLongOrNull()?.let(required::add)
            }
        }
        return required.intersect(hidden)
    }

    /** Some restore sections contain several content references inside their payload. */
    private fun portableReferences(item: BackupRestoreItemEntity): List<PortableContentReference> = runCatching {
        when (item.section) {
            SECTION_FAVORITES -> listOf(gson.fromJson(item.payloadJson, PortableFavoriteBackup::class.java).content)
            SECTION_CUSTOM_GROUPS -> gson.fromJson(item.payloadJson, PortableCustomGroupBackup::class.java)
                .members.map { it.content }
            SECTION_PLAYBACK_HISTORY -> listOf(gson.fromJson(item.payloadJson, PortablePlaybackHistoryBackup::class.java).content)
            SECTION_PROTECTED_CONTENT -> listOf(gson.fromJson(item.payloadJson, PortableProtectedContentBackup::class.java).content)
            SECTION_HIDDEN_CONTENT -> listOf(gson.fromJson(item.payloadJson, PortableHiddenContentBackup::class.java).content)
            SECTION_CONTENT_PREFERENCES -> listOf(gson.fromJson(item.payloadJson, PortableContentPreferenceBackup::class.java).content)
            SECTION_VARIANT_CHOICES -> listOf(gson.fromJson(item.payloadJson, PortableVariantChoiceBackup::class.java).selectedContent)
            SECTION_VOD_TRACK_PREFERENCES -> listOf(
                gson.fromJson(item.payloadJson, PortableVodTrackPreferenceBackup::class.java).content
            )
            SECTION_MANUAL_EPG -> listOf(gson.fromJson(item.payloadJson, PortableManualEpgMappingV14Backup::class.java).content)
            SECTION_MULTIVIEW -> gson.fromJson(item.payloadJson, PortableMultiViewPresetV14Backup::class.java).channels
            SECTION_RECORDING_SCHEDULES -> listOfNotNull(
                gson.fromJson(item.payloadJson, ScheduledRecordingBackup::class.java).channel
            )
            else -> emptyList()
        }
    }.getOrDefault(emptyList())

    private suspend fun applyItems(
        items: List<BackupRestoreItemEntity>,
        providerId: Long,
        countAttempt: Boolean
    ): RestoreResolutionSummary = withContext(RestorePassCache()) {
        val attemptIncrement = if (countAttempt) 1 else 0
        var applied = 0
        var unresolved = 0
        var failed = 0
        var abandoned = 0
        val affectedJobs = linkedSetOf<String>()
        val itemsAppliedByScopeMarker = mutableSetOf<Long>()
        val itemsDroppedByScopeMarker = mutableSetOf<Long>()
        items.forEach { item ->
            if (item.id in itemsAppliedByScopeMarker) return@forEach
            affectedJobs += item.jobId
            val now = clock()
            // The last allowed attempt: whatever still cannot be applied is given up on.
            val finalAttempt = isFinalAttempt(item, now, countAttempt)
            try {
                val didApply = applyItem(item, providerId, itemsAppliedByScopeMarker, itemsDroppedByScopeMarker, finalAttempt)
                if (didApply) {
                    applied += 1
                    ledgerDao.updateItemStatus(
                        item.id,
                        BackupRestoreItemEntity.STATUS_APPLIED,
                        providerId.takeIf { it != 0L },
                        attemptIncrement,
                        null,
                        now
                    )
                } else if (finalAttempt) {
                    abandoned += 1
                    ledgerDao.updateItemStatus(
                        item.id,
                        BackupRestoreItemEntity.STATUS_ABANDONED,
                        providerId.takeIf { it != 0L },
                        attemptIncrement,
                        "Abandoned: catalog identity was not found within the retry limit",
                        now
                    )
                } else {
                    unresolved += 1
                    ledgerDao.updateItemStatus(
                        item.id,
                        BackupRestoreItemEntity.STATUS_UNRESOLVED,
                        providerId.takeIf { it != 0L },
                        attemptIncrement,
                        "Catalog identity is not available yet",
                        now
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: error::class.java.simpleName
                if (finalAttempt) {
                    abandoned += 1
                    ledgerDao.updateItemStatus(
                        item.id,
                        BackupRestoreItemEntity.STATUS_ABANDONED,
                        providerId.takeIf { it != 0L },
                        attemptIncrement,
                        "Abandoned after repeated failures: $message",
                        now
                    )
                } else {
                    failed += 1
                    ledgerDao.updateItemStatus(
                        item.id,
                        BackupRestoreItemEntity.STATUS_FAILED_RETRYABLE,
                        providerId.takeIf { it != 0L },
                        attemptIncrement,
                        message,
                        now
                    )
                }
            }
        }
        abandoned += itemsDroppedByScopeMarker.size
        affectedJobs.forEach { ledgerDao.refreshJobCounts(it, clock()) }
        RestoreResolutionSummary(applied, unresolved, failed, abandoned)
    }

    /** True when this attempt is the last one an item gets: attempt cap reached or too old. */
    private fun isFinalAttempt(item: BackupRestoreItemEntity, now: Long, countAttempt: Boolean): Boolean =
        (countAttempt && item.attemptCount + 1 >= MAX_RESTORE_ATTEMPTS) || now - item.createdAt >= MAX_RESTORE_AGE_MS

    private suspend fun applyItem(
        item: BackupRestoreItemEntity,
        providerId: Long,
        itemsAppliedByScopeMarker: MutableSet<Long> = mutableSetOf(),
        itemsDroppedByScopeMarker: MutableSet<Long> = mutableSetOf(),
        finalAttempt: Boolean = false
    ): Boolean = when (item.section) {
        SECTION_REPLACE_SCOPE -> applyReplaceScope(
            item, providerId, itemsAppliedByScopeMarker, itemsDroppedByScopeMarker, finalAttempt
        )
        SECTION_FAVORITES -> applyFavorite(item, providerId)
        SECTION_CUSTOM_GROUPS -> applyCustomGroup(item, providerId)
        SECTION_PLAYBACK_HISTORY -> applyPlaybackHistory(item, providerId)
        SECTION_PROTECTED_CONTENT -> applyProtectedContent(item, providerId)
        SECTION_HIDDEN_CONTENT -> applyHiddenContent(item, providerId)
        SECTION_HIDDEN_CATEGORIES -> applyHiddenCategory(item, providerId)
        SECTION_CONTENT_PREFERENCES -> applyContentPreference(item, providerId)
        SECTION_VARIANT_CHOICES -> applyVariantChoice(item, providerId)
        SECTION_VOD_TRACK_PREFERENCES -> applyVodTrackPreference(item, providerId)
        SECTION_MANUAL_EPG -> applyManualEpg(item, providerId)
        SECTION_MULTIVIEW -> applyMultiView(item)
        SECTION_RECORDING_SCHEDULES -> applyRecordingSchedule(item, providerId)
        SECTION_SEARCH_HISTORY -> applySearchHistory(item, providerId)
        else -> false
    }

    /** A "Keep existing" restore never overwrites what this device already has. */
    private suspend fun keepsExisting(item: BackupRestoreItemEntity): Boolean =
        ledgerDao.getJob(item.jobId)?.conflictStrategy == BackupConflictStrategy.KEEP_EXISTING.name

    private suspend fun applyReplaceScope(
        marker: BackupRestoreItemEntity,
        providerId: Long,
        itemsAppliedByScopeMarker: MutableSet<Long>,
        itemsDroppedByScopeMarker: MutableSet<Long>,
        deadlineReached: Boolean
    ): Boolean {
        val scope = gson.fromJson(marker.payloadJson, ReplaceScopePayload::class.java)
        val allTargets = ledgerDao.getItems(marker.jobId).filter { candidate ->
            candidate.providerIdentityKey == marker.providerIdentityKey &&
                candidate.section == scope.targetSection &&
                candidate.status != BackupRestoreItemEntity.STATUS_DISMISSED &&
                // Already given up on: waiting for it would block the whole scope forever.
                candidate.status != BackupRestoreItemEntity.STATUS_ABANDONED &&
                (scope.contentType == null || candidate.contentType == scope.contentType.name)
        }
        val (targets, dropped) = if (deadlineReached) {
            // Past the deadline the scope applies with what can resolve; the rest is dropped and recorded.
            allTargets.partition { canResolve(it, providerId) }
        } else {
            if (allTargets.any { !canResolve(it, providerId) }) return false
            allTargets to emptyList()
        }
        val now = clock()
        suspend fun applyTargets() = targets.forEach { target ->
            check(applyItem(target, providerId)) { "Resolved restore item could not be applied" }
        }
        suspend fun markTargetsApplied() = targets.forEach { target ->
            ledgerDao.updateItemStatus(
                target.id,
                BackupRestoreItemEntity.STATUS_APPLIED,
                providerId.takeIf { it != 0L },
                1,
                null,
                now
            )
        }
        when (scope.targetSection) {
            // Scheduling can fail after resolution (storage, conflicts, limits): arm the backup's
            // schedules first and cancel the previous ones only once all of them are armed.
            SECTION_RECORDING_SCHEDULES -> {
                replaceRecordingSchedules(providerId, targets) { applyTargets() }
                markTargetsApplied()
            }
            // A failed write rolls the clear back too, so existing user data is never lost.
            in DATABASE_SCOPES -> inTransaction {
                clearScope(providerId, scope)
                applyTargets()
                markTargetsApplied()
            }
            // Preference-backed scopes cannot join a database transaction. The final value set is
            // built first and written in one replace call, so a failed write never leaves cleared data.
            else -> {
                replacePreferenceScope(providerId, scope, targets)
                markTargetsApplied()
            }
        }
        dropped.filter { it.status != BackupRestoreItemEntity.STATUS_APPLIED }.forEach { target ->
            ledgerDao.updateItemStatus(
                target.id,
                BackupRestoreItemEntity.STATUS_ABANDONED,
                providerId.takeIf { it != 0L },
                1,
                "Dropped from Replace: not found in the provider catalog by the retry limit",
                now
            )
            itemsDroppedByScopeMarker += target.id
        }
        itemsAppliedByScopeMarker += targets.map { it.id } + dropped.map { it.id }
        return true
    }

    /**
     * Replaces a preference-backed scope. Everything that can fail while resolving happens before
     * the first write, and each store is then replaced by a single DataStore edit, so old values
     * survive a failure and a retry starts from the same state.
     */
    private suspend fun replacePreferenceScope(
        providerId: Long,
        scope: ReplaceScopePayload,
        targets: List<BackupRestoreItemEntity>
    ) {
        suspend fun resolved(owner: Long, reference: PortableContentReference): ResolvedContent =
            checkNotNull(resolveContent(owner, reference)) { "Resolved restore item could not be applied" }
        when (scope.targetSection) {
            SECTION_HIDDEN_CONTENT -> {
                val ids = targets.map { target ->
                    val backup = gson.fromJson(target.payloadJson, PortableHiddenContentBackup::class.java)
                    check(backup.content.contentType == ContentType.LIVE) { "Resolved restore item could not be applied" }
                    resolved(providerId, backup.content).localId
                }.toSet()
                preferencesRepository.setHiddenChannelIds(providerId, ids)
            }
            SECTION_HIDDEN_CATEGORIES -> {
                val byType = targets.map { target ->
                    val reference = gson.fromJson(target.payloadJson, PortableCategoryReference::class.java)
                    reference.type to checkNotNull(resolveHiddenCategory(providerId, reference)) {
                        "Resolved restore item could not be applied"
                    }.categoryId
                }.groupBy({ it.first }, { it.second })
                val type = scope.contentType
                if (type != null) {
                    preferencesRepository.setHiddenCategoryIds(providerId, type, byType[type].orEmpty().toSet())
                } else {
                    // No type to replace: only add, as before.
                    byType.forEach { (t, ids) -> ids.forEach { preferencesRepository.setCategoryHidden(providerId, t, it, true) } }
                }
            }
            SECTION_VARIANT_CHOICES -> {
                val live = linkedMapOf<String, Long>()
                val vod = linkedMapOf<String, Long>()
                targets.forEach { target ->
                    val backup = gson.fromJson(target.payloadJson, PortableVariantChoiceBackup::class.java)
                    val id = resolved(providerId, backup.selectedContent).localId
                    if (backup.selectedContent.contentType == ContentType.LIVE) live[backup.logicalGroupId] = id
                    else vod[backup.logicalGroupId] = id
                }
                // Each call is one atomic edit that holds the final values, never a cleared state.
                preferencesRepository.replacePreferredLiveVariants(providerId, live)
                preferencesRepository.replacePreferredVodVariants(providerId, vod)
            }
            SECTION_VOD_TRACK_PREFERENCES -> {
                val entries = linkedMapOf<VodTrackPreferenceScope, VodTrackPreferences>()
                targets.forEach { target ->
                    val backup = gson.fromJson(target.payloadJson, PortableVodTrackPreferenceBackup::class.java)
                    val id = resolved(providerId, backup.content).localId
                    val trackScope = when (backup.content.contentType) {
                        ContentType.MOVIE, ContentType.VOD -> VodTrackPreferenceScope.Movie(providerId, id)
                        ContentType.SERIES -> VodTrackPreferenceScope.Series(providerId, id)
                        ContentType.LIVE, ContentType.SERIES_EPISODE -> error("Resolved restore item could not be applied")
                    }
                    entries[trackScope] = backup.preferences
                }
                preferencesRepository.replaceVodTrackPreferencesForProvider(providerId, entries)
            }
            SECTION_MULTIVIEW -> {
                val presets = MutableList(3) { emptyList<Long>() }
                targets.forEach { target ->
                    val backup = gson.fromJson(target.payloadJson, PortableMultiViewPresetV14Backup::class.java)
                    val channelIds = backup.channels.map { reference ->
                        val owner = checkNotNull(resolveProviderId(reference.provider)) { "Resolved restore item could not be applied" }
                        resolved(owner, reference).localId
                    }
                    val index = checkNotNull(backup.name.removePrefix("preset_").toIntOrNull()?.minus(1)?.takeIf { it in 0..2 }) {
                        "Resolved restore item could not be applied"
                    }
                    presets[index] = channelIds
                }
                preferencesRepository.replaceMultiViewPresets(presets)
            }
        }
    }

    private suspend fun <T> inTransaction(block: suspend () -> T): T {
        val runner = transactionRunner ?: return block()
        return runner.inTransaction(block)
    }

    private suspend fun scheduledRecordings(providerId: Long): List<RecordingItem> =
        recordingManager.observeRecordingItems().first()
            .filter { it.providerId == providerId && it.status == RecordingStatus.SCHEDULED }

    private suspend fun replaceRecordingSchedules(
        providerId: Long,
        targets: List<BackupRestoreItemEntity>,
        applyTargets: suspend () -> Unit
    ) {
        val previousIds = scheduledRecordings(providerId).map { it.id }.toSet()
        try {
            applyTargets()
        } catch (error: Exception) {
            if (error !is CancellationException) {
                // Disarm what this attempt added so a retry starts from the previous schedules.
                scheduledRecordings(providerId).filter { it.id !in previousIds }
                    .forEach { recordingManager.cancelRecording(it.id) }
            }
            throw error
        }
        val restoredWindows = targets.mapNotNull { target ->
            val backup = gson.fromJson(target.payloadJson, ScheduledRecordingBackup::class.java)
            val channelId = backup.channel?.let { resolveContent(providerId, it) }?.localId ?: return@mapNotNull null
            Triple(channelId, backup.scheduledStartMs, backup.scheduledEndMs)
        }.toSet()
        scheduledRecordings(providerId)
            .filter { it.id in previousIds && Triple(it.channelId, it.scheduledStartMs, it.scheduledEndMs) !in restoredWindows }
            .forEach { recordingManager.cancelRecording(it.id) }
    }

    private suspend fun canResolve(item: BackupRestoreItemEntity, providerId: Long): Boolean = when (item.section) {
        SECTION_FAVORITES -> resolveContent(providerId, gson.fromJson(item.payloadJson, PortableFavoriteBackup::class.java).content) != null
        SECTION_CUSTOM_GROUPS -> gson.fromJson(item.payloadJson, PortableCustomGroupBackup::class.java)
            .members.all { resolveContent(providerId, it.content) != null }
        SECTION_PLAYBACK_HISTORY -> {
            val backup = gson.fromJson(item.payloadJson, PortablePlaybackHistoryBackup::class.java)
            val resolved = resolveContent(providerId, backup.content)
            val parentRemoteId = backup.content.parentRemoteContentId
            resolved != null &&
                (parentRemoteId == null || (resolved.seriesId ?: resolveParentSeriesId(providerId, parentRemoteId)) != null)
        }
        SECTION_PROTECTED_CONTENT -> resolveContent(providerId, gson.fromJson(item.payloadJson, PortableProtectedContentBackup::class.java).content) != null
        SECTION_HIDDEN_CONTENT -> resolveContent(providerId, gson.fromJson(item.payloadJson, PortableHiddenContentBackup::class.java).content) != null
        SECTION_HIDDEN_CATEGORIES -> resolveHiddenCategory(
            providerId,
            gson.fromJson(item.payloadJson, PortableCategoryReference::class.java)
        ) != null
        SECTION_CONTENT_PREFERENCES -> resolveContent(providerId, gson.fromJson(item.payloadJson, PortableContentPreferenceBackup::class.java).content) != null
        SECTION_VARIANT_CHOICES -> resolveContent(providerId, gson.fromJson(item.payloadJson, PortableVariantChoiceBackup::class.java).selectedContent) != null
        SECTION_VOD_TRACK_PREFERENCES -> {
            val reference = gson.fromJson(item.payloadJson, PortableVodTrackPreferenceBackup::class.java).content
            reference.contentType in setOf(ContentType.MOVIE, ContentType.VOD, ContentType.SERIES) &&
                resolveContent(providerId, reference) != null
        }
        SECTION_MANUAL_EPG -> {
            val backup = gson.fromJson(item.payloadJson, PortableManualEpgMappingV14Backup::class.java)
            val sourceUrl = backup.sourceUrl
            resolveContent(providerId, backup.content) != null &&
                (sourceUrl == null || epgSourceDao.getByUrl(sourceUrl) != null)
        }
        SECTION_MULTIVIEW -> gson.fromJson(item.payloadJson, PortableMultiViewPresetV14Backup::class.java).channels.all { reference ->
            resolveProviderId(reference.provider)?.let { resolveContent(it, reference) } != null
        }
        SECTION_RECORDING_SCHEDULES -> gson.fromJson(item.payloadJson, ScheduledRecordingBackup::class.java).channel
            ?.let { resolveContent(providerId, it) } != null
        SECTION_SEARCH_HISTORY -> true
        else -> false
    }

    private suspend fun clearScope(providerId: Long, scope: ReplaceScopePayload) {
        when (scope.targetSection) {
            SECTION_FAVORITES -> scope.contentType?.let { favoriteDao.deleteGlobalByProviderAndType(providerId, it.name) }
            SECTION_CUSTOM_GROUPS -> scope.contentType?.let {
                // Deleting a group only nulls its members' group_id (group_key stays), which would
                // turn them into extra global favorites. Remove the members explicitly first.
                favoriteDao.deleteGroupedByProviderAndType(providerId, it.name)
                virtualGroupDao.deleteByProviderAndType(providerId, it.name)
            }
            SECTION_PLAYBACK_HISTORY -> scope.contentType?.let {
                playbackHistoryDao.deleteByProviderAndType(providerId, it.name)
                movieDao.syncWatchProgressFromHistoryByProvider(providerId)
                episodeDao.syncWatchProgressFromHistoryByProvider(providerId)
            }
            SECTION_PROTECTED_CONTENT -> when (scope.contentType) {
                ContentType.LIVE -> channelDao.resetProtectionToCategoryState(providerId)
                ContentType.MOVIE, ContentType.VOD -> movieDao.resetProtectionToCategoryState(providerId)
                ContentType.SERIES -> seriesDao.resetProtectionToCategoryState(providerId)
                ContentType.SERIES_EPISODE -> episodeDao.resetProtectionToCategoryState(providerId)
                null -> Unit
            }
            SECTION_CONTENT_PREFERENCES -> channelPreferenceDao.deleteByProvider(providerId)
            SECTION_MANUAL_EPG -> channelEpgMappingDao.deleteByProvider(providerId)
            SECTION_SEARCH_HISTORY -> searchHistoryDao.deleteByProvider(providerId)
            // Recordings are replaced by replaceRecordingSchedules (apply first, cancel afterwards).
            SECTION_RECORDING_SCHEDULES -> Unit
        }
    }

    private suspend fun applyFavorite(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableFavoriteBackup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        if (favoriteDao.get(providerId, resolved.localId, resolved.favoriteType.name, null) == null) {
            favoriteDao.insert(
                FavoriteEntity(
                    providerId = providerId,
                    contentId = resolved.localId,
                    contentType = resolved.favoriteType,
                    position = backup.position,
                    addedAt = backup.addedAt,
                    remoteContentId = backup.content.remoteContentId,
                    parentRemoteContentId = backup.content.parentRemoteContentId,
                    matchTitle = backup.content.name,
                    matchUrl = backup.content.urlFallback
                )
            )
        }
        return true
    }

    private suspend fun applyCustomGroup(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableCustomGroupBackup::class.java)
        val resolvedMembers = backup.members.map { member ->
            member to (resolveContent(providerId, member.content) ?: return false)
        }
        val availableGroups = virtualGroupDao.getByTypeSync(providerId, backup.contentType.name).orEmpty()
        val backupIdentity = backup.identityKey?.takeIf(String::isNotBlank)
        // Names are not unique: never adopt (and re-key) a group that another group of the same
        // backup owns, or "Kids" and "kids" would collapse into one.
        val identitiesOfOtherBackupGroups = if (backupIdentity == null) emptySet() else {
            ledgerDao.getItems(item.jobId).orEmpty()
                .filter { it.section == SECTION_CUSTOM_GROUPS && it.id != item.id }
                .mapNotNull { other ->
                    runCatching { gson.fromJson(other.payloadJson, PortableCustomGroupBackup::class.java).identityKey }
                        .getOrNull()?.takeIf(String::isNotBlank)
                }
                .filter { it != backupIdentity }
                .toSet()
        }
        val matchingGroups = backupIdentity
            ?.let { identity -> availableGroups.filter { it.identityKey == identity } }
            ?.takeIf { it.isNotEmpty() }
            ?: availableGroups.filter {
                it.name.normalized() == backup.name.normalized() && it.identityKey !in identitiesOfOtherBackupGroups
            }
        val groupId = when (matchingGroups.size) {
            0 -> virtualGroupDao.insert(
                VirtualGroupEntity(
                    providerId = providerId,
                    name = backup.name,
                    iconEmoji = backup.icon,
                    position = backup.position,
                    createdAt = backup.createdAt,
                    contentType = backup.contentType,
                    identityKey = backup.identityKey?.takeIf(String::isNotBlank)
                        ?: java.util.UUID.randomUUID().toString()
                )
            )
            1 -> matchingGroups.single().let { group ->
                backup.identityKey?.takeIf(String::isNotBlank)?.let { identity ->
                    if (group.identityKey != identity) virtualGroupDao.updateIdentityKey(group.id, identity)
                }
                group.id
            }
            else -> return false
        }
        resolvedMembers.forEach { (member, resolved) ->
            if (favoriteDao.get(providerId, resolved.localId, resolved.favoriteType.name, groupId) == null) {
                favoriteDao.insert(
                    FavoriteEntity(
                        providerId = providerId,
                        contentId = resolved.localId,
                        contentType = resolved.favoriteType,
                        position = member.position,
                        groupId = groupId,
                        groupKey = groupId,
                        addedAt = member.addedAt,
                        remoteContentId = member.content.remoteContentId,
                        parentRemoteContentId = member.content.parentRemoteContentId,
                        matchTitle = member.content.name,
                        matchUrl = member.content.urlFallback
                    )
                )
            }
        }
        return true
    }

    private suspend fun applyPlaybackHistory(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortablePlaybackHistoryBackup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        val parentSeriesId = resolved.seriesId ?: backup.content.parentRemoteContentId?.let { remoteParent ->
            resolveParentSeriesId(providerId, remoteParent)
        }
        if (keepsExisting(item)) {
            val existing = playbackHistoryDao.get(resolved.localId, backup.content.contentType.name, providerId)
            if (existing != null && existing.lastWatchedAt >= backup.lastWatchedAt) return true
        }
        playbackHistoryDao.insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = resolved.localId,
                contentType = backup.content.contentType,
                providerId = providerId,
                title = backup.content.name.orEmpty(),
                posterUrl = backup.posterUrl,
                streamUrl = backup.content.urlFallback.orEmpty(),
                resumePositionMs = backup.resumePositionMs,
                totalDurationMs = backup.totalDurationMs,
                lastWatchedAt = backup.lastWatchedAt,
                watchCount = backup.watchCount.coerceAtLeast(1),
                watchedStatus = backup.watchedStatus,
                seriesId = parentSeriesId,
                seasonNumber = backup.seasonNumber,
                episodeNumber = backup.episodeNumber,
                remoteContentId = backup.content.remoteContentId,
                parentRemoteContentId = backup.content.parentRemoteContentId
            )
        )
        outdateRemoval(resolved.localId, backup.content.contentType, providerId)
        // Cards and watch filters read the progress copied onto the movie or episode row.
        when (backup.content.contentType) {
            ContentType.MOVIE -> movieDao.syncWatchProgressFromHistory(resolved.localId, providerId)
            ContentType.SERIES_EPISODE -> episodeDao.syncWatchProgressFromHistory(resolved.localId, providerId)
            else -> Unit
        }
        return true
    }

    /**
     * A title cleared from history and then restored must count as watched after the removal, or synced
     * devices keep deleting it. The new times stay in the order of the old ones.
     */
    private suspend fun outdateRemoval(contentId: Long, contentType: ContentType, providerId: Long) {
        val removals = removalDao ?: return
        val row = playbackHistoryDao.get(contentId, contentType.name, providerId) ?: return
        val removedAt = removals.removedAt(
            providerId = providerId,
            contentType = contentType.name,
            remoteContentId = row.remoteContentId?.takeIf { it.isNotBlank() } ?: return,
            parentRemoteContentId = row.parentRemoteContentId.orEmpty()
        ) ?: return
        if (row.lastWatchedAt > removedAt) return
        val sinceRemoval = (clock() - removedAt).coerceAtLeast(0)
        val position = row.lastWatchedAt.toDouble() / removedAt.coerceAtLeast(1)
        playbackHistoryDao.insertOrUpdate(row.copy(lastWatchedAt = removedAt + 1 + (sinceRemoval * position).toLong()))
    }

    private suspend fun applyProtectedContent(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableProtectedContentBackup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        return when (backup.content.contentType) {
            ContentType.LIVE -> channelDao.updateItemProtection(resolved.localId, providerId, true) > 0
            ContentType.VOD, ContentType.MOVIE -> movieDao.updateItemProtection(resolved.localId, providerId, true) > 0
            ContentType.SERIES -> seriesDao.updateItemProtection(resolved.localId, providerId, true) > 0
            ContentType.SERIES_EPISODE -> episodeDao.updateItemProtection(resolved.localId, providerId, true) > 0
        }
    }

    private suspend fun applyHiddenContent(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableHiddenContentBackup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        if (backup.content.contentType != ContentType.LIVE) return false
        preferencesRepository.setChannelHidden(providerId, resolved.localId, true)
        return true
    }

    private suspend fun applyHiddenCategory(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val reference = gson.fromJson(
            item.payloadJson,
            PortableCategoryReference::class.java
        )
        val category = resolveHiddenCategory(providerId, reference) ?: return false
        preferencesRepository.setCategoryHidden(providerId, reference.type, category.categoryId, true)
        return true
    }

    private suspend fun resolveHiddenCategory(
        providerId: Long,
        reference: PortableCategoryReference
    ): CategoryEntity? {
        val candidates = categoryDao?.getByProviderAndTypeSync(providerId, reference.type.name).orEmpty()
        reference.remoteCategoryId?.let { remoteId ->
            candidates.singleOrNull { it.categoryId == remoteId }?.let { return it }
        }
        val normalizedName = reference.name.trim().lowercase(Locale.ROOT)
        return candidates.filter { it.name.trim().lowercase(Locale.ROOT) == normalizedName }.singleOrNull()
    }

    private suspend fun applyContentPreference(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableContentPreferenceBackup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        if (keepsExisting(item) && channelPreferenceDao.getByChannelId(resolved.localId) != null) return true
        channelPreferenceDao.upsert(
            ChannelPreferenceEntity(
                providerId = providerId,
                channelId = resolved.localId,
                remoteContentId = backup.content.remoteContentId,
                matchTitle = backup.content.name,
                aspectRatio = backup.aspectRatio,
                audioVideoOffsetMs = backup.audioVideoOffsetMs
            )
        )
        return true
    }

    private suspend fun applyVariantChoice(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableVariantChoiceBackup::class.java)
        val resolved = resolveContent(providerId, backup.selectedContent) ?: return false
        val live = backup.selectedContent.contentType == ContentType.LIVE
        if (keepsExisting(item) && preferencesRepository.hasPreferredVariant(providerId, backup.logicalGroupId, live)) return true
        when (backup.selectedContent.contentType) {
            ContentType.LIVE -> preferencesRepository.setPreferredLiveVariant(providerId, backup.logicalGroupId, resolved.localId)
            ContentType.VOD, ContentType.MOVIE, ContentType.SERIES, ContentType.SERIES_EPISODE ->
                preferencesRepository.setPreferredVodVariant(providerId, backup.logicalGroupId, resolved.localId)
        }
        return true
    }

    private suspend fun applyVodTrackPreference(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableVodTrackPreferenceBackup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        val scope = when (backup.content.contentType) {
            ContentType.MOVIE, ContentType.VOD -> VodTrackPreferenceScope.Movie(providerId, resolved.localId)
            ContentType.SERIES -> VodTrackPreferenceScope.Series(providerId, resolved.localId)
            ContentType.LIVE, ContentType.SERIES_EPISODE -> return false
        }
        if (keepsExisting(item) && preferencesRepository.getVodTrackPreferences(scope).first() != null) return true
        preferencesRepository.setVodTrackPreferences(scope, backup.preferences)
        return true
    }

    private suspend fun applyManualEpg(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableManualEpgMappingV14Backup::class.java)
        val resolved = resolveContent(providerId, backup.content) ?: return false
        // An automatic match is not a choice of the user, so it does not count as existing.
        if (keepsExisting(item) &&
            channelEpgMappingDao.getForChannel(providerId, resolved.localId)?.storedPin() != null
        ) return true
        val sourceId = backup.sourceUrl?.let { epgSourceDao.getByUrl(it)?.id ?: return false }
        channelEpgMappingDao.upsert(
            ChannelEpgMappingEntity(
                providerChannelId = resolved.localId,
                providerId = providerId,
                sourceType = backup.sourceType,
                epgSourceId = sourceId,
                xmltvChannelId = backup.xmltvChannelId,
                matchType = backup.matchType,
                confidence = backup.confidence,
                source = backup.source,
                isManualOverride = true
            )
        )
        return true
    }

    private suspend fun applyMultiView(item: BackupRestoreItemEntity): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableMultiViewPresetV14Backup::class.java)
        val index = backup.name.removePrefix("preset_").toIntOrNull()?.minus(1)
            ?.takeIf { it in 0..2 } ?: return false
        if (keepsExisting(item) && preferencesRepository.getMultiViewPreset(index).first().isNotEmpty()) return true
        val channelIds = backup.channels.map { reference ->
            val providerId = resolveProviderId(reference.provider) ?: return false
            resolveContent(providerId, reference)?.localId ?: return false
        }
        preferencesRepository.setMultiViewPreset(index, channelIds)
        return true
    }

    private suspend fun applyRecordingSchedule(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, ScheduledRecordingBackup::class.java)
        if (backup.scheduledEndMs <= System.currentTimeMillis() && backup.recurrence.name == "NONE") return true
        val reference = backup.channel ?: return false
        val resolved = resolveContent(providerId, reference) ?: return false
        val restored = backup.copy(channelId = resolved.localId)
        val duplicate = recordingManager.observeRecordingItems().first().any { existing ->
            existing.status == RecordingStatus.SCHEDULED &&
                existing.providerId == providerId &&
                existing.channelId == resolved.localId &&
                existing.scheduledStartMs == restored.scheduledStartMs &&
                existing.scheduledEndMs == restored.scheduledEndMs
        }
        if (duplicate) return true
        return when (recordingManager.scheduleRecording(restored.toRecordingRequest(providerId))) {
            is Result.Success -> true
            is Result.Error, Result.Loading -> false
        }
    }

    private suspend fun knownProviders(): List<LegacyProvider> {
        val cache = currentCoroutineContext()[RestorePassCache]
        cache?.providers?.let { return it }
        return providerDao.getAllSync().mapNotNull { entity ->
            providerSnapshotRepository.getMetadataSnapshot(entity.id)?.toLegacyProvider()
        }.also { cache?.providers = it }
    }

    /**
     * Full catalog scans are only name/URL fallbacks; load each at most once per apply pass, and
     * only the matching columns: whole rows of a large catalog do not fit in a TV box heap.
     */
    private suspend fun cachedCatalog(
        providerId: Long,
        select: (RestorePassCache) -> ConcurrentHashMap<Long, List<CatalogNameEntry>>,
        load: suspend () -> List<CatalogNameEntry>
    ): List<CatalogNameEntry> {
        val cache = currentCoroutineContext()[RestorePassCache]?.let(select) ?: return load().orEmpty()
        cache[providerId]?.let { return it }
        return load().orEmpty().also { cache[providerId] = it }
    }

    /** Per-pass memo of provider snapshots and full catalog reads, carried in the coroutine context. */
    private class RestorePassCache : AbstractCoroutineContextElement(RestorePassCache) {
        companion object Key : CoroutineContext.Key<RestorePassCache>
        val channels = ConcurrentHashMap<Long, List<CatalogNameEntry>>()
        val movies = ConcurrentHashMap<Long, List<CatalogNameEntry>>()
        val series = ConcurrentHashMap<Long, List<CatalogNameEntry>>()
        val episodes = ConcurrentHashMap<Long, List<CatalogNameEntry>>()
        @Volatile var providers: List<LegacyProvider>? = null
    }

    private suspend fun resolveProviderId(reference: BackupProviderReference): Long? {
        val matches = knownProviders().filter { provider ->
            normalizeUrl(provider.serverUrl) == normalizeUrl(reference.serverUrl) &&
                (reference.providerType == null || provider.type == reference.providerType) &&
                provider.username.trim() == reference.username.trim() &&
                provider.stalkerMacAddress.trim().uppercase(Locale.ROOT) ==
                    reference.stalkerMacAddress.orEmpty().trim().uppercase(Locale.ROOT)
        }
        return matches.singleOrNull()?.id
    }

    private suspend fun retryableItemsForProvider(providerId: Long): List<BackupRestoreItemEntity> {
        val byLocalId = ledgerDao.getRetryableItemsByLocalProviderId(providerId).orEmpty()
        val provider = providerSnapshotRepository.getMetadataSnapshot(providerId)?.toLegacyProvider()
            ?: return byLocalId
        val identityKey = BackupProviderReference(
            serverUrl = normalizeUrl(provider.serverUrl),
            username = provider.username.trim().takeUnless { provider.type == ProviderType.M3U }.orEmpty(),
            stalkerMacAddress = provider.stalkerMacAddress.takeIf { it.isNotBlank() },
            providerType = provider.type
        ).stableIdentityKey()
        return (byLocalId + ledgerDao.getRetryableItems(identityKey).orEmpty()).distinctBy { it.id }
    }

    private fun BackupProviderReference.stableIdentityKey(): String =
        providerIdentityKey(serverUrl, username, providerType?.name, stalkerMacAddress)

    private fun normalizeUrl(value: String): String = normalizeProviderIdentityUrl(value)

    private suspend fun applySearchHistory(item: BackupRestoreItemEntity, providerId: Long): Boolean {
        val backup = gson.fromJson(item.payloadJson, PortableSearchHistoryBackup::class.java)
        if (searchHistoryDao.get(backup.query, backup.contentScope, providerId) == null) {
            searchHistoryDao.upsert(
                SearchHistoryEntity(
                    query = backup.query,
                    contentScope = backup.contentScope,
                    providerId = providerId,
                    usedAt = backup.usedAt,
                    useCount = backup.useCount.coerceAtLeast(1)
                )
            )
        }
        return true
    }

    private suspend fun resolveContent(providerId: Long, reference: PortableContentReference): ResolvedContent? {
        // Pre-v14 backups only carry the source database's row id, which is meaningless on another
        // install. Trust it only when the row it points at also matches the item's name/URL hints;
        // otherwise fall through to hint matching (which resolves nothing when there are no hints).
        reference.remoteContentId.removePrefix(LEGACY_LOCAL_ID_PREFIX)
            .takeIf { reference.remoteContentId.startsWith(LEGACY_LOCAL_ID_PREFIX) }
            ?.toLongOrNull()
            ?.let { localId ->
                val trusted: ResolvedContent? = when (reference.contentType) {
                    ContentType.LIVE -> channelDao.getById(localId)
                        ?.takeIf { it.providerId == providerId && legacyRowMatchesHints(reference, it.name, it.streamUrl) }
                        ?.let { ResolvedContent(it.id, ContentType.LIVE) }
                    ContentType.VOD, ContentType.MOVIE -> movieDao.getById(localId)
                        ?.takeIf { it.providerId == providerId && legacyRowMatchesHints(reference, it.name, it.streamUrl) }
                        ?.let { ResolvedContent(it.id, ContentType.MOVIE) }
                    ContentType.SERIES -> seriesDao.getById(localId)
                        ?.takeIf { it.providerId == providerId && legacyRowMatchesHints(reference, it.name, null) }
                        ?.let { ResolvedContent(it.id, ContentType.SERIES) }
                    ContentType.SERIES_EPISODE -> episodeDao.getById(localId)
                        ?.takeIf { it.providerId == providerId && legacyRowMatchesHints(reference, it.title, it.streamUrl) }
                        ?.takeIf { episode ->
                            reference.parentRemoteContentId
                                ?.let { resolveParentSeriesId(providerId, it) == episode.seriesId }
                                ?: true
                        }
                        ?.let { ResolvedContent(it.id, ContentType.SERIES_EPISODE, seriesId = it.seriesId) }
                }
                if (trusted != null) return trusted
            }
        val remoteLong = reference.remoteContentId.toLongOrNull()
        return when (reference.contentType) {
            ContentType.LIVE -> {
                remoteLong?.let { channelDao.getByStreamId(providerId, it) }
                    ?.let { ResolvedContent(it.id, ContentType.LIVE) }
                    ?: cachedCatalog(providerId, { it.channels }) { channelDao.getNameEntriesByProvider(providerId) }
                        .resolveUnique(reference, { it.name }, { it.streamUrl })
                        ?.let { ResolvedContent(it.id, ContentType.LIVE) }
            }
            ContentType.VOD, ContentType.MOVIE -> {
                remoteLong?.let { movieDao.getByStreamId(providerId, it) }
                    ?.let { ResolvedContent(it.id, ContentType.MOVIE) }
                    ?: cachedCatalog(providerId, { it.movies }) { movieDao.getNameEntriesByProvider(providerId) }
                        .resolveUnique(reference, { it.name }, { it.streamUrl })
                        ?.let { ResolvedContent(it.id, ContentType.MOVIE) }
            }
            ContentType.SERIES -> {
                // Indexed lookups first; the full table is only a name fallback.
                (seriesDao.getByProviderSeriesId(providerId, reference.remoteContentId)
                    ?: remoteLong?.let { seriesDao.getBySeriesId(providerId, it) })
                    ?.let { ResolvedContent(it.id, ContentType.SERIES) }
                    ?: cachedCatalog(providerId, { it.series }) { seriesDao.getNameEntriesByProvider(providerId) }
                        .resolveUnique(reference, { it.name }, { null })
                        ?.let { ResolvedContent(it.id, ContentType.SERIES) }
            }
            ContentType.SERIES_EPISODE -> {
                // Episode ids are only unique within a series: with a known parent, never search wider.
                val parentSeriesId = reference.parentRemoteContentId?.let { remoteParent ->
                    resolveParentSeriesId(providerId, remoteParent) ?: return null
                }
                val byRemoteId = remoteLong?.let { remoteEpisodeId ->
                    if (parentSeriesId != null) {
                        episodeDao.getByProviderSeriesAndEpisodeId(providerId, parentSeriesId, remoteEpisodeId)
                    } else {
                        episodeDao.getAllByProviderAndEpisodeId(providerId, remoteEpisodeId).singleOrNull()
                    }
                }
                val episode = byRemoteId?.let { CatalogNameEntry(it.id, it.title, it.streamUrl, it.seriesId) } ?: run {
                    val candidates = if (parentSeriesId != null) {
                        episodeDao.getEntitiesBySeriesSync(parentSeriesId)
                            .map { CatalogNameEntry(it.id, it.title, it.streamUrl, it.seriesId) }
                    } else {
                        cachedCatalog(providerId, { it.episodes }) { episodeDao.getNameEntriesByProvider(providerId) }
                    }
                    candidates.resolveUnique(reference, { it.name }, { it.streamUrl })
                }
                episode?.let { ResolvedContent(it.id, ContentType.SERIES_EPISODE, seriesId = it.seriesId) }
            }
        }
    }

    private fun legacyRowMatchesHints(reference: PortableContentReference, name: String?, url: String?): Boolean =
        legacyRowMatchesHints(reference.name, reference.urlFallback, name, url)

    private suspend fun resolveParentSeriesId(providerId: Long, remoteSeriesId: String): Long? {
        val series = seriesDao.getByProviderSeriesId(providerId, remoteSeriesId)
            ?: remoteSeriesId.toLongOrNull()?.let { seriesDao.getBySeriesId(providerId, it) }
        return series?.id
    }

    private data class ResolvedContent(
        val localId: Long,
        val favoriteType: ContentType,
        val seriesId: Long? = null
    )

    private operator fun RestoreResolutionSummary.plus(other: RestoreResolutionSummary) = RestoreResolutionSummary(
        appliedCount = appliedCount + other.appliedCount,
        unresolvedCount = unresolvedCount + other.unresolvedCount,
        failedCount = failedCount + other.failedCount,
        abandonedCount = abandonedCount + other.abandonedCount
    )

    /** URL keys ignore volatile tokens; titles keep restore's trim + lowercase comparison. */
    private fun <T> List<T>.resolveUnique(
        reference: PortableContentReference,
        name: (T) -> String,
        url: (T) -> String?
    ): T? = CatalogContentMatcher.resolveUnique(
        candidates = this,
        expectedUrl = reference.urlFallback,
        expectedName = reference.name,
        name = name,
        url = url,
        nameKey = CatalogContentMatcher::basicTitleKey
    )

    private fun String.normalized(): String = trim().lowercase(Locale.ROOT)

    private companion object {
        const val GLOBAL_PROVIDER_KEY = "__GLOBAL__"
        const val SECTION_FAVORITES = "FAVORITES"
        const val SECTION_CUSTOM_GROUPS = "CUSTOM_GROUPS"
        const val SECTION_PLAYBACK_HISTORY = "PLAYBACK_HISTORY"
        const val SECTION_PROTECTED_CONTENT = "PROTECTED_CONTENT"
        const val SECTION_HIDDEN_CONTENT = "HIDDEN_CONTENT"
        const val SECTION_HIDDEN_CATEGORIES = "HIDDEN_CATEGORIES"
        const val SECTION_CONTENT_PREFERENCES = "CONTENT_PREFERENCES"
        const val SECTION_VARIANT_CHOICES = "VARIANT_CHOICES"
        const val SECTION_VOD_TRACK_PREFERENCES = "VOD_TRACK_PREFERENCES"
        const val SECTION_MANUAL_EPG = "MANUAL_EPG"
        const val SECTION_MULTIVIEW = "MULTIVIEW"
        const val SECTION_RECORDING_SCHEDULES = "RECORDING_SCHEDULES"
        const val SECTION_SEARCH_HISTORY = "SEARCH_HISTORY"
        const val SECTION_REPLACE_SCOPE = "REPLACE_SCOPE"
        const val LEGACY_LOCAL_ID_PREFIX = "legacy-local-id:"
        const val FINISHED_JOB_RETENTION_MS = 30L * 24 * 60 * 60 * 1000

        /**
         * Retry caps for queued restore items. The 10th attempt (counted once per completed full
         * provider sync or manual retry, not per incidental pass) is the last, and an item older
         * than 14 days gets its last attempt on the next pass. A Replace marker that reaches either cap applies with the targets that resolve.
         */
        const val MAX_RESTORE_ATTEMPTS = 10
        const val MAX_RESTORE_AGE_MS = 14L * 24 * 60 * 60 * 1000

        /** Replace scopes whose clear and apply only touch Room, so they can run in one transaction. */
        val DATABASE_SCOPES = setOf(
            SECTION_FAVORITES,
            SECTION_CUSTOM_GROUPS,
            SECTION_PLAYBACK_HISTORY,
            SECTION_PROTECTED_CONTENT,
            SECTION_CONTENT_PREFERENCES,
            SECTION_MANUAL_EPG,
            SECTION_SEARCH_HISTORY
        )
    }
}
