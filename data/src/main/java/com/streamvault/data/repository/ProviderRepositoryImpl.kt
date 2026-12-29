package com.streamvault.data.repository

import com.streamvault.data.manager.M3uEpisodeMetadataStore
import com.streamvault.data.local.dao.chunkedQuery
import com.streamvault.domain.model.Provider as StableProvider

import android.content.Context
import com.google.gson.Gson
import com.streamvault.data.local.dao.ProviderDeletionCleanupDao
import com.streamvault.data.local.dao.ProviderConfigRevisionDao
import com.streamvault.data.local.entity.ProviderDeletionCleanupEntity
import com.streamvault.data.local.entity.ProviderConfigRevisionEntity
import com.streamvault.data.local.entity.ProviderConfigRevisionState
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.*
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderAccountRuntimeEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.StalkerDiscoveryStageEntity
import com.streamvault.data.local.entity.StalkerPortalStateEntity
import com.streamvault.data.local.entity.StalkerIndexJobEntity
import com.streamvault.data.manager.recording.RecordingAlarmScheduler
import com.streamvault.data.manager.reminder.ProgramReminderAlarmScheduler
import com.streamvault.data.mapper.*
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.syncStatusKeepingAccountState
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.provider.ProviderConfigRevisionCodec
import com.streamvault.data.provider.ProviderCapabilityResolver
import com.streamvault.data.provider.DefaultProviderPublicProjection
import com.streamvault.data.provider.ProviderObservationStreams
import com.streamvault.data.provider.StalkerClientOptions
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.data.provider.toAccountRuntime
import com.streamvault.data.provider.toTypedConfiguration
import com.streamvault.data.provider.toLegacyProvider
import com.streamvault.data.provider.guidePolicy
import com.streamvault.data.provider.logoPolicy
import com.streamvault.data.remote.jellyfin.JellyfinHttpException
import com.streamvault.data.remote.jellyfin.JellyfinProvider
import com.streamvault.data.remote.stalker.StalkerApiService
import com.streamvault.data.remote.stalker.StalkerResolvedCategoryHandoff
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerPortalStateStore
import com.streamvault.domain.model.StalkerCompatibilityRegistry
import com.streamvault.domain.model.StalkerIdentityStrategy
import com.streamvault.data.remote.stalker.StalkerApiError
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.security.CredentialDecryptionException
import com.streamvault.data.provider.metadataSnapshot
import com.streamvault.data.util.ProviderUrlProtocolResolver
import com.streamvault.data.sync.ProviderSyncCommands
import com.streamvault.data.sync.ProviderSectionTransitions
import com.streamvault.data.sync.ProviderEditFailureClassifier
import com.streamvault.data.sync.ProviderSyncWorker
import com.streamvault.data.sync.withProviderConfigRevisionHeartbeat
import com.streamvault.data.sync.ProviderWorkflowDisposition
import com.streamvault.data.sync.ProviderWorkflowOutcome
import com.streamvault.data.sync.ProviderWorkflowRunner
import com.streamvault.data.sync.ProviderWorkflowCommitFence
import com.streamvault.data.sync.hasUsableLiveCatalogForActivation
import com.streamvault.data.local.entity.ProviderWorkflowPhase
import com.streamvault.data.local.entity.ProviderWorkflowReason
import com.streamvault.domain.util.AutomaticProviderName
import com.streamvault.domain.util.ProviderInputSanitizer
import com.streamvault.data.util.UrlSecurityPolicy
import com.streamvault.domain.manager.ProviderCredentials
import com.streamvault.domain.model.*
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.policy.liveChannelOrderScope
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.LiveStreamProgramRequest
import com.streamvault.domain.repository.ProviderDeleteOutcome
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.ProviderSetupCancelledException
import com.streamvault.domain.provider.ProviderSetupProgress
import com.streamvault.domain.provider.ProviderSetupStep
import com.streamvault.domain.repository.ProviderDeleteProgress
import com.streamvault.domain.repository.ProviderDeleteStep
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.provider.CatchUpRequest
import com.streamvault.domain.provider.GuideRequest
import com.streamvault.domain.provider.GuideSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import com.streamvault.data.util.runSuspendCatching
import kotlinx.coroutines.yield
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.logging.Logger
import javax.inject.Inject
import com.streamvault.domain.manager.RecordingManager
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext

@Singleton
class ProviderRepositoryImpl @Inject constructor(
    private val providerDao: ProviderDao,
    private val providerSnapshotDao: ProviderSnapshotDao,
    private val categoryDao: CategoryDao,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val programDao: ProgramDao,
    private val recordingRunDao: RecordingRunDao,
    private val programReminderDao: ProgramReminderDao,
    private val stalkerApiService: StalkerApiService,
    private val credentialCrypto: CredentialCrypto,
    private val providerConfigurationCodec: ProviderConfigurationCodec,
    private val preferencesRepository: PreferencesRepository,
    private val syncManager: ProviderSyncCommands,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val recordingAlarmScheduler: RecordingAlarmScheduler,
    private val programReminderAlarmScheduler: ProgramReminderAlarmScheduler,
    private val jellyfinProvider: JellyfinProvider,
    private val stalkerIndexJobDao: StalkerIndexJobDao,
    private val stalkerPortalStateStore: StalkerPortalStateStore,
    private val movieCategoryHydrationDao: MovieCategoryHydrationDao,
    private val seriesCategoryHydrationDao: SeriesCategoryHydrationDao,
    private val stalkerDiscoveryStageDao: StalkerDiscoveryStageDao? = null,
    private val providerDeletionCleanupDao: ProviderDeletionCleanupDao,
    private val providerDeletionCleanupEnqueuer: ProviderDeletionCleanupEnqueuer,
    private val providerConfigRevisionDao: ProviderConfigRevisionDao,
    private val gson: Gson,
    private val providerWorkflowRunner: ProviderWorkflowRunner,
    private val providerWorkflowCommitFence: ProviderWorkflowCommitFence,
    private val providerCapabilityResolver: ProviderCapabilityResolver,
    private val typedProviderClientFactory: TypedProviderClientFactory,
    private val liveChannelOrderRepository: LiveChannelOrderRepository,
    private val searchHistoryDao: SearchHistoryDao,
    private val combinedProfileDao: CombinedM3uProfileDao? = null,
    private val combinedMemberDao: CombinedM3uProfileMemberDao? = null,
    private val downloadDao: DownloadDao? = null,
    private val sectionTransitions: ProviderSectionTransitions? = null,
    // Lazy: the recording manager sits on top of the provider data.
    private val recordingManager: dagger.Lazy<RecordingManager>,
    @param:ApplicationContext private val appContext: Context
) : ProviderRepository {
    private companion object {
        const val XTREAM_GUIDE_BATCH_CONCURRENCY = 4
        const val EDIT_CANCELLED_REASON = "Edit cancelled by user."
        const val BACKGROUND_EPG_START_DELAY_MS = 15_000L
        // Row-equivalent weights for non-row delete steps so the progress bar still moves
        // meaningfully on providers with tiny (or empty) catalogs.
        const val PROVIDER_DELETE_CHUNK_ROWS = 5_000
        const val ALARM_STEP_WEIGHT = 5
        const val PROVIDER_ROW_STEP_WEIGHT = 200
        const val FINALIZE_STEP_WEIGHT = 200
        const val STALKER_DISCOVERY_STAGE_TTL_MILLIS = 60L * 60L * 1000L
        const val MANUAL_REFRESH_PRIORITY = 50
        val logger: Logger = Logger.getLogger(ProviderRepositoryImpl::class.java.name)
        val STALKER_URL_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    }

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The active flag is in Room and the Live TV source in DataStore: no change may see them half written. */
    private val activeSelectionMutex = Mutex()

    private val observationStreams by lazy {
        ProviderObservationStreams(
            providerDao = providerDao,
            providerSnapshotDao = providerSnapshotDao,
            projection = DefaultProviderPublicProjection(providerConfigurationCodec, gson)
        )
    }

    private data class PendingProviderEdit(
        val revision: Long,
        val candidate: Provider,
        val secureCandidate: ProviderEntity
    ) {
        /** Set by [promoteProviderEdit] inside the catalog transaction; applied after it commits. */
        @Volatile var sectionTransition: SectionTransition? = null
    }

    private data class SectionTransition(
        val old: ProviderContentPolicy?,
        val new: ProviderContentPolicy
    )

    private data class InitialOnboardingTarget(
        val providerData: Provider,
        val providerForSync: Provider,
        val pendingEdit: PendingProviderEdit? = null
    )

    override fun getProviders(): Flow<List<Provider>> = observationStreams.providers

    override fun getActiveProvider(): Flow<Provider?> = observationStreams.activeProvider

    override suspend fun getProvider(id: Long): Provider? {
        if (providerSnapshotDao.getConfig(id) == null) return null
        return observationStreams.providers.first().firstOrNull { it.id == id }
    }

    override suspend fun addProvider(provider: Provider): Result<Long> = try {
        val id = transactionRunner.inTransaction {
            val insertedId = providerDao.insert(provider.toSecureEntity())
            persistTypedSnapshot(insertedId, provider, currentGeneration = null)
            insertedId
        }
        Result.success(id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to add provider: ${e.message}", e)
    }

    /**
     * The live-order source identity is derived from connection fields, so an edit that changes it
     * must carry saved orders to the new identity or they are orphaned. Best effort and idempotent:
     * the old rows are left in place and a failure must not fail the already-committed edit.
     */
    private suspend fun migrateLiveOrderIdentity(previous: Provider?, updated: Provider?) {
        if (previous == null || updated == null) return
        if (previous.name != updated.name) migrateCombinedCategoryOrders(updated.id, previous.name, updated.name)
        val oldIdentity = com.streamvault.domain.policy.liveProviderOrderIdentity(previous)
        val newIdentity = com.streamvault.domain.policy.liveProviderOrderIdentity(updated)
        if (oldIdentity == newIdentity) return
        try {
            liveChannelOrderRepository.migrateSourceIdentity(oldIdentity, newIdentity)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warning("Live order source migration failed for provider ${updated.id}: ${e::class.java.simpleName}")
        }
        try {
            liveChannelOrderRepository.migrateMemberIdentity(oldIdentity, newIdentity)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warning("Live order member migration failed for provider ${updated.id}: ${e::class.java.simpleName}")
        }
    }

    /** Split combined categories are keyed "provider › category", so a renamed provider needs its keys moved. */
    private suspend fun migrateCombinedCategoryOrders(providerId: Long, oldName: String, newName: String) {
        try {
            liveChannelOrderRepository.migrateCombinedProviderName(oldName, newName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warning("Live order rename migration failed for provider $providerId: ${e::class.java.simpleName}")
        }
    }

    /** Name for a provider the user left unnamed, different from every other provider's name. */
    private suspend fun automaticProviderName(url: String, providerId: Long? = null): String =
        AutomaticProviderName.forUrl(url, providerDao.getAllSync().filter { it.id != providerId }.map { it.name })

    override suspend fun replaceOutdatedAutomaticNames() {
        providerDao.getAllSync().map { it.id }.sorted().forEach { id ->
            val provider = loadProviderMetadata(id) ?: return@forEach
            if (!AutomaticProviderName.isOutdated(provider)) return@forEach
            val newName = automaticProviderName(provider.m3uUrl.ifBlank { provider.serverUrl }, id)
            if (newName == provider.name) return@forEach
            providerDao.updateName(id, newName)
            migrateCombinedCategoryOrders(id, provider.name, newName)
            // Combined sources the app named itself ("login@server + login@server") carry the old name too.
            combinedProfileDao?.let { profiles ->
                profiles.getAll().first().filter { provider.name in it.name }.forEach {
                    profiles.rename(it.id, it.name.replaceFirst(provider.name, newName), System.currentTimeMillis())
                }
            }
        }
    }

    override suspend fun updateProvider(provider: Provider): Result<Unit> = try {
        val previousProvider = loadProviderMetadata(provider.id)
        transactionRunner.inTransaction {
            val current = providerSnapshotDao.getConfig(provider.id)
            // Only a blank password needs the saved one; an unreadable one is never overwritten with blank.
            val currentConfiguration = current?.takeIf { provider.password.isBlank() }?.let { stored ->
                providerConfigurationCodec.decode(stored.type, stored.encryptedConfigJson)
            }
            val persistedProvider = provider.withPersistedCredential(currentConfiguration)
            // Edits write only user-editable columns; status, last_synced_at and is_active belong to
            // sync/activation and a stale domain copy must not overwrite them.
            providerDao.updateName(provider.id, persistedProvider.name)
            persistTypedSnapshot(provider.id, persistedProvider, current?.configurationGeneration)
        }
        val updatedProvider = loadProviderMetadata(provider.id)
        migrateLiveOrderIdentity(previousProvider, updatedProvider)
        if (provider.type == ProviderType.STALKER_PORTAL) {
            stalkerPortalStateStore.invalidate(provider.id)
        }
        if (provider.type == ProviderType.STALKER_PORTAL &&
            provider.stalkerCatalogMode == StalkerCatalogMode.ON_DEMAND
        ) {
            stalkerIndexJobDao.disableForProvider(provider.id, System.currentTimeMillis())
            syncManager.cancelStalkerIndexSync(provider.id)
        }
        // The new config is committed, so the section gate is closed: delete what was turned off.
        if (updatedProvider != null) {
            sectionTransitions?.apply(
                provider.id,
                previousProvider?.contentPolicy(),
                updatedProvider.contentPolicy()
            )
        }
        Result.success(Unit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to update provider: ${e.message}", e)
    }

    override suspend fun buildStalkerSearchIndexOnce(providerId: Long): Result<Unit> {
        return try {
            val provider = providerDao.getById(providerId)
                ?: return Result.error("Provider not found")
            if (provider.type != ProviderType.STALKER_PORTAL) {
                return Result.error("Complete search indexing is only available for Stalker providers")
            }
            val now = System.currentTimeMillis()
            val unifiedVod = providerSnapshotDao.getRuntime(providerId)?.catalogLayout == CatalogLayout.UNIFIED_VOD
            val contentPolicy = providerCapabilityResolver.metadataSnapshot(providerId)?.contentPolicy()
            // Only VOD sections the user left on are indexed; with both off there is nothing to queue.
            val sections = (if (unifiedVod) listOf(ContentType.MOVIE) else listOf(ContentType.MOVIE, ContentType.SERIES))
                .filter { contentPolicy?.allows(it) ?: true }
            if (sections.isEmpty()) return Result.success(Unit)
            transactionRunner.inTransaction {
                // A manual rebuild is an explicit retry of every category, including rows
                // previously marked COMPLETE, TRUNCATED, or terminally failed. Keep the
                // current searchable content visible while resetting only crawl progress.
                if (ContentType.MOVIE in sections) movieCategoryHydrationDao.deleteByProvider(providerId)
                if (ContentType.SERIES in sections || unifiedVod) seriesCategoryHydrationDao.deleteByProvider(providerId)
                sections.forEach { section ->
                    stalkerIndexJobDao.upsert(
                        StalkerIndexJobEntity(
                            providerId = providerId,
                            section = section,
                            state = StalkerIndexState.QUEUED,
                            updatedAt = now
                        )
                    )
                }
            }
            syncManager.scheduleStalkerIndexSync(providerId, force = false)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.error("Failed to queue the complete Stalker search index", error)
        }
    }

    override suspend fun getAllProviderCredentials(): List<ProviderCredentials> {
        return providerDao.getAllSync()
            .mapNotNull { entity ->
                try {
                    loadLegacyProvider(entity.id)
                } catch (_: CredentialDecryptionException) {
                    null
                }
            }
            .map { provider ->
                ProviderCredentials(
                    serverUrl = provider.serverUrl,
                    username = provider.username,
                    password = provider.password,
                    providerType = provider.type,
                    stalkerMacAddress = provider.stalkerMacAddress.takeIf { it.isNotBlank() },
                )
            }
            .filter { it.username.isNotBlank() && it.password.isNotBlank() }
    }

    override suspend fun updateProviderPassword(
        serverUrl: String,
        username: String,
        cleartextPassword: String,
    ): Boolean {
        var matchedSnapshot: ProviderSnapshot? = null
        for (identity in providerDao.getAllSync()) {
            val candidate = providerCapabilityResolver.metadataSnapshot(identity.id) ?: continue
            val matches =
                when (val config = candidate.configuration) {
                    is XtreamConfig -> config.serverUrl == serverUrl && config.username == username
                    is StalkerConfig -> config.portalUrl == serverUrl && config.username == username
                    is JellyfinConfig -> config.serverUrl == serverUrl && config.username == username
                    is M3uConfig -> false
                }
            if (matches) {
                matchedSnapshot = candidate
                break
            }
        }
        val snapshot = matchedSnapshot ?: return false
        val updatedConfiguration = when (val config = snapshot.configuration) {
            is XtreamConfig -> config.copy(password = cleartextPassword)
            is StalkerConfig -> config.copy(password = cleartextPassword)
            is JellyfinConfig -> config.copy(credential = cleartextPassword)
            is M3uConfig -> return false
        }
        val committed = providerSnapshotDao.commitConfiguration(
            ProviderConfigEntity(
                providerId = snapshot.provider.id,
                type = updatedConfiguration.type,
                schemaVersion = updatedConfiguration.schemaVersion,
                configurationGeneration = snapshot.configurationGeneration + 1L,
                identityKey = providerConfigurationCodec.identityKey(updatedConfiguration),
                encryptedConfigJson = providerConfigurationCodec.encode(updatedConfiguration),
                guideSourcePolicy = updatedConfiguration.guidePolicy(),
                channelLogoSourcePolicy = updatedConfiguration.logoPolicy(),
                updatedAt = System.currentTimeMillis()
            )
        )
        if (committed && snapshot.provider.type == ProviderType.STALKER_PORTAL) {
            stalkerPortalStateStore.invalidate(snapshot.provider.id)
        }
        return committed
    }

    /** Runs [deleteChunk] in its own short transaction until a chunk comes back smaller than a full chunk. */
    private suspend fun deleteInChunks(deleteChunk: suspend () -> Int, onChunk: (Int) -> Unit) {
        while (true) {
            val deleted = transactionRunner.inTransaction { deleteChunk() }
            if (deleted > 0) onChunk(deleted)
            if (deleted < PROVIDER_DELETE_CHUNK_ROWS) return
            yield()
        }
    }

    override suspend fun deleteProvider(
        id: Long,
        onProgress: ((ProviderDeleteProgress) -> Unit)?
    ): Result<ProviderDeleteOutcome> =
        // The delete is many chunk transactions with the provider row written last, so a cancelled
        // caller (leaving Settings) would leave a half-deleted provider. Run it to completion.
        withContext(NonCancellable) { deleteProviderToCompletion(id, onProgress) }

    /**
     * Recordings and downloads outlive their provider, but their parental lock is read from the
     * catalog. Remembers which of them are locked: adult or locked by the user, themselves or their
     * category, whether or not the category is unlocked for the moment.
     */
    private suspend fun rememberLocksOfKeptFiles(providerId: Long, recordingRunIds: List<String>) {
        val runs = recordingRunIds.mapNotNull { recordingRunDao.getById(it) }
            // These are deleted with the provider.
            .filterNot {
                (it.status == RecordingStatus.FAILED || it.status == RecordingStatus.CANCELLED) && it.bytesWritten <= 0L
            }
        val downloads = downloadDao?.getAll()?.first().orEmpty()
            .filter { it.providerId == providerId && it.sourceType == DownloadSourceType.PROVIDER.name }
        if (runs.isEmpty() && downloads.isEmpty()) return

        val lockedCategories = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES, ContentType.VOD)
            .associateWith { type ->
                categoryDao.getByProviderAndTypeSync(providerId, type.name)
                    .filter { it.isAdult || it.isUserProtected }
                    .mapTo(mutableSetOf()) { it.categoryId }
            }
        fun inLockedCategory(type: ContentType, categoryId: Long?): Boolean = categoryId != null &&
            (categoryId in lockedCategories.getValue(type) || categoryId in lockedCategories.getValue(ContentType.VOD))

        val recordingIds = runs.filter { run ->
            val channel = channelDao.getById(run.channelId)?.takeIf { it.providerId == providerId }
            channel != null && (channel.isAdult || channel.isUserProtected ||
                inLockedCategory(ContentType.LIVE, channel.categoryId))
        }.mapTo(mutableSetOf()) { it.id }
        val downloadIds = downloads.filter { download ->
            when (download.contentType) {
                DownloadContentType.MOVIE -> {
                    val movie = movieDao.getById(download.contentId)?.takeIf { it.providerId == providerId }
                    movie != null && (movie.isAdult || movie.isUserProtected ||
                        inLockedCategory(ContentType.MOVIE, movie.categoryId))
                }
                DownloadContentType.SERIES_EPISODE -> {
                    val series = download.seriesId?.let { seriesDao.getById(it) }
                        ?.takeIf { it.providerId == providerId }
                    series != null && (series.isAdult || series.isUserProtected ||
                        inLockedCategory(ContentType.SERIES, series.categoryId))
                }
            }
        }.mapTo(mutableSetOf()) { it.id }
        preferencesRepository.addProtectedRecordingIds(recordingIds)
        preferencesRepository.addProtectedDownloadIds(downloadIds)
    }

    private suspend fun deleteProviderToCompletion(
        id: Long,
        onProgress: ((ProviderDeleteProgress) -> Unit)?
    ): Result<ProviderDeleteOutcome> = try {
        val estimatedRecordingRunIds = recordingRunDao.getIdsByProvider(id)
        val estimatedReminderIds = programReminderDao.getIdsByProvider(id)

        // Weight progress by the real row counts of the large child tables so the bar
        // advances proportionally to the work being done instead of in two big jumps.
        val programCount = programDao.countByProvider(id)
        val channelCount = channelDao.countByProvider(id)
        val movieCount = movieDao.countByProvider(id)
        val seriesCount = seriesDao.countByProvider(id)

        val totalWeight = (
                programCount + channelCount + movieCount + seriesCount +
                (estimatedRecordingRunIds.size + estimatedReminderIds.size) * ALARM_STEP_WEIGHT +
                PROVIDER_ROW_STEP_WEIGHT + FINALIZE_STEP_WEIGHT
            ).coerceAtLeast(1)
        var completedWeight = 0
        var pendingCleanupActions = 0
        val wasActive = providerDao.getById(id)?.isActive == true

        fun reportProgress(message: String, step: ProviderDeleteStep, count: Int = 0) {
            onProgress?.invoke(
                ProviderDeleteProgress(
                    message = message,
                    fraction = (completedWeight.toFloat() / totalWeight.toFloat()).coerceIn(0f, 1f),
                    step = step,
                    count = count
                )
            )
        }

        reportProgress("Preparing to remove provider...", ProviderDeleteStep.PREPARING)
        // Before anything is deleted, or a crash in between would lose the lock.
        rememberLocksOfKeptFiles(id, estimatedRecordingRunIds)
        // Read while the provider row still exists: saved channel orders are keyed on it.
        val orderIdentity = runSuspendCatching {
            loadProviderMetadata(id)?.let { com.streamvault.domain.policy.liveProviderOrderIdentity(it) }
        }.getOrNull()
        // Before the catalogue goes: a running capture still uses the connection.
        recordingManager.get().releaseProviderRecordings(id)
        // Large child tables go first, in bounded chunks with one short transaction each, so the
        // single Room writer is never held for the whole delete and the progress bar moves. The
        // providers row (and the cleanup tombstones) go last: if the process dies part-way the
        // provider is still listed and running delete again finishes the job.
        // ProgramEntity has no provider FK, so it always needs explicit cleanup.
        if (programCount > 0) reportProgress("Removing $programCount guide entries...", ProviderDeleteStep.REMOVING_GUIDE_ENTRIES, programCount)
        deleteInChunks({ programDao.deleteByProviderChunk(id, PROVIDER_DELETE_CHUNK_ROWS) }) {
            completedWeight += it
            reportProgress("Removing $programCount guide entries...", ProviderDeleteStep.REMOVING_GUIDE_ENTRIES, programCount)
        }
        // Staging rows of an interrupted guide import live under -providerId.
        deleteInChunks({ programDao.deleteByProviderChunk(-id, PROVIDER_DELETE_CHUNK_ROWS) }) {}

        if (channelCount > 0) reportProgress("Removing $channelCount channels...", ProviderDeleteStep.REMOVING_CHANNELS, channelCount)
        deleteInChunks({ channelDao.deleteByProviderChunk(id, PROVIDER_DELETE_CHUNK_ROWS) }) {
            completedWeight += it
            reportProgress("Removing $channelCount channels...", ProviderDeleteStep.REMOVING_CHANNELS, channelCount)
        }

        if (movieCount > 0) reportProgress("Removing $movieCount movies...", ProviderDeleteStep.REMOVING_MOVIES, movieCount)
        deleteInChunks({ movieDao.deleteByProviderChunk(id, PROVIDER_DELETE_CHUNK_ROWS) }) {
            completedWeight += it
            reportProgress("Removing $movieCount movies...", ProviderDeleteStep.REMOVING_MOVIES, movieCount)
        }

        if (seriesCount > 0) reportProgress("Removing $seriesCount series...", ProviderDeleteStep.REMOVING_SERIES, seriesCount)
        deleteInChunks({ seriesDao.deleteByProviderChunk(id, PROVIDER_DELETE_CHUNK_ROWS) }) {
            completedWeight += it
            reportProgress("Removing $seriesCount series...", ProviderDeleteStep.REMOVING_SERIES, seriesCount)
        }

        reportProgress("Removing provider record...", ProviderDeleteStep.REMOVING_PROVIDER_RECORD)
        transactionRunner.inTransaction {
            // Re-read alarm identities under the same Room transaction that removes
            // their rows. This closes the window where a newly committed alarm could
            // be cascade-deleted without receiving a durable cancellation tombstone.
            val recordingRunIds = recordingRunDao.getIdsByProvider(id)
            val reminderIds = programReminderDao.getIdsByProvider(id)
            providerDeletionCleanupDao.insertAll(
                recordingRunIds.map { ProviderDeletionCleanupEntity(id = 0, providerId = id, action = ProviderDeletionCleanupWorker.RECORDING_ALARM, targetId = it) } +
                    reminderIds.map { ProviderDeletionCleanupEntity(id = 0, providerId = id, action = ProviderDeletionCleanupWorker.REMINDER_ALARM, targetId = it.toString()) } +
                    ProviderDeletionCleanupEntity(id = 0, providerId = id, action = ProviderDeletionCleanupWorker.SYNC_RUNTIME) +
                    ProviderDeletionCleanupEntity(id = 0, providerId = id, action = ProviderDeletionCleanupWorker.LIVE_USAGE)
            )
            // search_history has no foreign key to the provider.
            searchHistoryDao.deleteByProvider(id)
            // Neither have recordings: finished ones stay, the rest goes.
            recordingRunDao.deleteUnfinishedByProvider(id)
            recordingRunDao.detachRunsFromProvider(id)
            recordingRunDao.deleteUnusedSchedulesByProvider(id)
            recordingRunDao.detachSchedulesFromProvider(id)
            providerDao.delete(id)
            completedWeight += PROVIDER_ROW_STEP_WEIGHT
            pendingCleanupActions = providerDeletionCleanupDao.countByProvider(id)
        }
        // Headers kept for playlist items moved to Series; they can hold cookies and keys.
        runCatching { M3uEpisodeMetadataStore.deleteProvider(appContext.filesDir, id) }
        try {
            preferencesRepository.clearProviderPreferences(id)
            orderIdentity?.let { liveChannelOrderRepository.removeProvider(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            logger.warning("Settings cleanup after provider delete failed: ${e::class.java.simpleName}")
        }
        try {
            transactionRunner.checkpointWal()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            logger.warning("WAL checkpoint after provider delete failed: ${e::class.java.simpleName}")
        }
        try {
            val wasLiveSource = preferencesRepository.activeLiveSource.first() == ActiveLiveSource.ProviderSource(id)
            if (wasLiveSource) preferencesRepository.setActiveLiveSource(null)
            if (wasActive || wasLiveSource) activateReplacementProvider()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The provider is already deleted. Keep deletion successful; the live-source
            // repository also filters out references to missing providers.
            logger.warning("Could not select another source after deleting provider $id")
        }
        stalkerApiService.invalidateSessionScopes(id)
        reportProgress("Provider library removed.", ProviderDeleteStep.LIBRARY_REMOVED)
        reportProgress("Finalizing provider cleanup...", ProviderDeleteStep.FINALIZING_CLEANUP)
        val reconciliationRequested = runCatching {
            providerDeletionCleanupEnqueuer.enqueue()
            true
        }.getOrElse {
            logger.warning("Provider cleanup is pending but WorkManager enqueue failed: ${it.message}")
            false
        }
        completedWeight = totalWeight
        reportProgress(
            if (reconciliationRequested) {
                "Provider library deleted; final cleanup continues."
            } else {
                "Provider library deleted; cleanup is pending and will retry on startup."
            },
            if (reconciliationRequested) {
                ProviderDeleteStep.DELETED_CLEANUP_CONTINUES
            } else {
                ProviderDeleteStep.DELETED_CLEANUP_PENDING
            }
        )
        Result.success(
            ProviderDeleteOutcome(
                providerId = id,
                pendingCleanupActions = pendingCleanupActions,
                reconciliationRequested = reconciliationRequested
            )
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to delete provider: ${e.message}", e)
    }

    override suspend fun setActiveProvider(id: Long): Result<Unit> {
        return try {
            val provider = providerDao.getById(id)
                ?: return Result.error("Provider not found")
            if (!hasUsableLiveCatalogForActivation(id, provider.type, channelDao, categoryDao, syncMetadataRepository)) {
                syncManager.scheduleProviderSyncResume(id)
                return Result.error("Provider is saved but no content has been committed yet. Sync will resume in background.")
            }
            activateProviderState(id)
            syncManager.scheduleAutomaticSyncCheck()
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to set active provider: ${e.message}", e)
        }
    }

    /**
     * The provider in use was deleted: the first one with content takes its place, the one Live TV
     * is already on before any other. A combined live source stays selected. Surface refreshes stay
     * with the callers, as for a manual switch.
     */
    private suspend fun activateReplacementProvider() {
        val watched = (preferencesRepository.activeLiveSource.first() as? ActiveLiveSource.ProviderSource)?.providerId
        val next = providerDao.getAllSync().sortedByDescending { it.id == watched }.firstOrNull {
            hasUsableLiveCatalogForActivation(it.id, it.type, channelDao, categoryDao, syncMetadataRepository)
        } ?: return
        activeSelectionMutex.withLock { providerDao.setActive(next.id) }
        followAutomaticActivation(next.id)
        syncManager.scheduleAutomaticSyncCheck()
    }

    private suspend fun hasOtherActiveProvider(providerId: Long): Boolean =
        providerDao.getAllSync().any { it.isActive && it.id != providerId }

    /**
     * The user picked this provider: the DAO flag, the last-active id and the Live TV source move
     * together, also away from a combined source. Surface refreshes (Watch Next, recommendations,
     * TV input) stay with the callers that own those ports.
     */
    private suspend fun activateProviderState(id: Long) = activeSelectionMutex.withLock {
        providerDao.setActive(id)
        preferencesRepository.setLastActiveProviderId(id)
        preferencesRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(id))
    }

    /**
     * Nothing else was active, so onboarding or a sync activated this provider by itself. The Live TV
     * source follows, unless the user is on a combined source: only the user leaves one of those.
     */
    private suspend fun followAutomaticActivation(id: Long) = activeSelectionMutex.withLock {
        preferencesRepository.setLastActiveProviderId(id)
        if (!isOnUsableCombinedSource(preferencesRepository.activeLiveSource.first())) {
            preferencesRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(id))
        }
    }

    /** A combined source whose profile is gone or has no enabled provider left shows nothing, so it is not kept. */
    private suspend fun isOnUsableCombinedSource(source: ActiveLiveSource?): Boolean {
        val profileId = (source as? ActiveLiveSource.CombinedM3uSource)?.profileId ?: return false
        val members = combinedMemberDao ?: return true
        return members.getForProfileSync(profileId).any { it.enabled }
    }

    override suspend fun reconcileActiveSelection() = activeSelectionMutex.withLock {
        val source = preferencesRepository.activeLiveSource.first() ?: return@withLock
        if (isOnUsableCombinedSource(source)) return@withLock
        val activeId = providerDao.getAllSync().firstOrNull { it.isActive }?.id
        val chosen = (source as? ActiveLiveSource.ProviderSource)
            ?.let { if (it.providerId == activeId) return@withLock else providerDao.getById(it.providerId) }
        if (chosen != null &&
            hasUsableLiveCatalogForActivation(chosen.id, chosen.type, channelDao, categoryDao, syncMetadataRepository)
        ) {
            providerDao.setActive(chosen.id)
            preferencesRepository.setLastActiveProviderId(chosen.id)
        } else if (activeId != null) {
            preferencesRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(activeId))
        }
    }

    override suspend fun setupProvider(
        request: ProviderSetupRequest,
        onProgress: ((ProviderSetupProgress) -> Unit)?,
        onCode: ((String) -> Unit)?
    ): Result<Provider> = when (request) {
        is ProviderSetupRequest.Configured -> when (val config = request.configuration) {
            is XtreamConfig -> loginXtream(
                serverUrl = config.serverUrl,
                username = config.username,
                password = config.password,
                name = request.name,
                httpUserAgent = config.httpUserAgent,
                httpHeaders = config.httpHeaders,
                epgSyncMode = config.epgSyncMode,
                xtreamLiveSyncMode = config.liveSyncMode,
                guideSourcePolicy = config.guideSourcePolicy,
                channelLogoSourcePolicy = config.channelLogoSourcePolicy,
                preferredLiveStreamFormat = config.preferredLiveStreamFormat,
                disabledContentSections = config.disabledContentSections,
                onProgress = onProgress,
                id = request.existingProviderId,
                serverUrlSchemeAdded = request.serverUrlSchemeAdded
            )
            is M3uConfig -> validateM3u(
                url = config.playlistUrl,
                name = request.name,
                httpUserAgent = config.httpUserAgent,
                httpHeaders = config.httpHeaders,
                epgSyncMode = config.epgSyncMode,
                m3uVodClassificationEnabled = config.vodClassificationEnabled,
                guideSourcePolicy = config.guideSourcePolicy,
                channelLogoSourcePolicy = config.channelLogoSourcePolicy,
                disabledContentSections = config.disabledContentSections,
                onProgress = onProgress,
                id = request.existingProviderId
            )
            is StalkerConfig -> loginStalker(
                portalUrl = config.portalUrl,
                macAddress = config.device.macAddress,
                name = request.name,
                authMode = config.authMode,
                username = config.username,
                password = config.password,
                httpUserAgent = config.httpUserAgent,
                httpHeaders = config.httpHeaders,
                deviceProfile = config.device.deviceProfile,
                timezone = config.device.timezone,
                locale = config.device.locale,
                serialNumber = config.device.serialNumber,
                deviceId = config.device.deviceId,
                deviceId2 = config.device.deviceId2,
                signature = config.device.signature,
                stalkerAdvancedOptionsJson = config.advancedOptionsJson,
                protocolPreference = config.protocolPreference,
                transportGrant = config.transportGrant,
                saveWithoutVerification = request.saveWithoutVerification,
                repairConnection = request.repairConnection,
                requestedProfileId = config.requestedProfileId,
                epgSyncMode = config.epgSyncMode,
                catalogMode = config.catalogMode,
                guideSourcePolicy = config.guideSourcePolicy,
                channelLogoSourcePolicy = config.channelLogoSourcePolicy,
                disabledContentSections = config.disabledContentSections,
                onProgress = onProgress,
                id = request.existingProviderId
            )
            is JellyfinConfig -> loginJellyfin(
                serverUrl = config.serverUrl,
                username = config.username,
                password = config.credential,
                name = request.name,
                disabledContentSections = config.disabledContentSections,
                onProgress = onProgress,
                id = request.existingProviderId
            )
        }
        is ProviderSetupRequest.JellyfinQuickConnect -> loginJellyfinQuickConnect(
            serverUrl = request.serverUrl,
            name = request.name,
            onCode = onCode,
            onProgress = onProgress,
            id = request.existingProviderId
        )
    }

    internal suspend fun loginXtream(
        serverUrl: String,
        username: String,
        password: String,
        name: String,
        httpUserAgent: String = "",
        httpHeaders: String = "",
        epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
        xtreamLiveSyncMode: com.streamvault.domain.model.ProviderXtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
        guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED,
        preferredLiveStreamFormat: LiveStreamFormatMode? = null,
        disabledContentSections: Set<ProviderContentSection>? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null,
        id: Long? = null,
        serverUrlSchemeAdded: Boolean = false
    ): Result<Provider> = try {
        val normalizedServerUrl = ProviderInputSanitizer.normalizeUrl(serverUrl)
        val normalizedUsername = ProviderInputSanitizer.normalizeUsername(username)
        val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
        val resolvedServerUrl = ProviderUrlProtocolResolver.resolve(normalizedServerUrl, httpUserAgent).let {
            if (serverUrlSchemeAdded) ProviderUrlProtocolResolver.resolvePreferringHttp(it, httpUserAgent) else it
        }

        ProviderInputSanitizer.validateUrlIssue(resolvedServerUrl)?.let { issue ->
            return invalidInput(issue)
        }
        UrlSecurityPolicy.xtreamServerUrlIssue(resolvedServerUrl)?.let { issue ->
            return invalidInput(issue)
        }
        onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.AUTHENTICATING))
        val existingProvider = if (id != null) {
            // Edit path: check that the new normalized identity does not collide with a
            // different provider before we commit the update.
            val collision = findProviderByConfigurationIdentity(
                XtreamConfig(resolvedServerUrl, normalizedUsername, "")
            )
            if (collision != null && collision.id != id) {
                return invalidInput(ProviderInputIssue.DUPLICATE_XTREAM_PROVIDER)
            }
            loadProviderMetadata(id)
        } else {
            findProviderByConfigurationIdentity(XtreamConfig(resolvedServerUrl, normalizedUsername, ""))
                ?.let { loadProviderMetadata(it.id) }
        }
        // An add that matches a saved provider updates it: what the form left alone stays as saved.
        val kept = existingProvider?.takeIf { id == null && it.lastSyncedAt > 0L }
        val userAgent = httpUserAgent.ifBlank { kept?.httpUserAgent.orEmpty() }
        val headers = httpHeaders.ifBlank { kept?.httpHeaders.orEmpty() }
        val epgMode = epgSyncMode.orSaved(ProviderEpgSyncMode.BACKGROUND, kept?.epgSyncMode)
        val guidePolicy = guideSourcePolicy.orSaved(GuideSourcePolicy.AUTO, kept?.guideSourcePolicy)
        val logoPolicy = channelLogoSourcePolicy.orSaved(ChannelLogoSourcePolicy.SUPPLIER_PREFERRED, kept?.channelLogoSourcePolicy)
        val disabledSections = disabledContentSections?.takeIf { it.isNotEmpty() } ?: kept?.disabledContentSections
        val liveSyncMode = xtreamLiveSyncMode.orSaved(com.streamvault.domain.model.ProviderXtreamLiveSyncMode.AUTO, kept?.xtreamLiveSyncMode)
        val liveStreamFormat = preferredLiveStreamFormat ?: kept?.preferredLiveStreamFormat
        val effectivePassword = try {
            // Only a password left blank needs the saved one, so a new one replaces an unreadable one.
            password.takeIf { it.isNotBlank() }
                ?: existingProvider?.let { loadLegacyProvider(it.id)?.password }
                ?: ""
        } catch (e: CredentialDecryptionException) {
            return Result.error(e.message ?: CredentialDecryptionException.MESSAGE, e)
        }
        val candidateGeneration = existingProvider
            ?.let { providerCapabilityResolver.metadataSnapshot(it.id)?.configurationGeneration }
            ?.plus(1L)
            ?: 1L
        val provider = when (val resolution = typedProviderClientFactory.xtream(
            ProviderSnapshot(
                provider = StableProvider(
                    id = 0L,
                    name = normalizedName.ifBlank { "Xtream" },
                    type = ProviderType.XTREAM_CODES
                ),
                configuration = XtreamConfig(
                    serverUrl = resolvedServerUrl,
                    username = normalizedUsername,
                    password = effectivePassword,
                    httpUserAgent = userAgent,
                    httpHeaders = headers,
                    epgSyncMode = epgMode,
                    guideSourcePolicy = guidePolicy,
                    channelLogoSourcePolicy = logoPolicy,
                    liveSyncMode = liveSyncMode,
                    preferredLiveStreamFormat = liveStreamFormat,
                    disabledContentSections = ProviderContentPolicy.toStored(disabledSections)
                ),
                configurationGeneration = candidateGeneration
            )
        )) {
            is CapabilityResolution.Available -> resolution.capability
            is CapabilityResolution.ConfigurationError -> return Result.error(resolution.reason)
            is CapabilityResolution.Restricted -> return Result.error(resolution.reason)
            is CapabilityResolution.Unsupported -> return Result.error(resolution.reason)
        }
        val authResult = provider.authenticate()
        // Panels accept the login of a blocked account; say so instead of saving a source with an
        // empty catalog. An unrecognised status stays usable, and a saved provider can still be
        // renamed or adjusted while its account is blocked.
        val keepsLogin = id != null && existingProvider != null &&
            existingProvider.serverUrl == resolvedServerUrl &&
            existingProvider.username == normalizedUsername &&
            existingProvider.password == effectivePassword
        val blockedIssue = when ((authResult as? Result.Success)?.data?.status) {
            ProviderStatus.EXPIRED -> ProviderInputIssue.XTREAM_ACCOUNT_EXPIRED
            ProviderStatus.DISABLED -> ProviderInputIssue.XTREAM_ACCOUNT_DISABLED
            else -> null
        }
        blockedIssue?.takeUnless { keepsLogin }?.let { issue ->
            return invalidInput(issue)
        }
        when (authResult) {
            is Result.Success -> {
                onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.CATALOG_VALIDATED))
                val onboardingTarget = if (existingProvider != null) {
                    onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.UPDATING_EXISTING_PROVIDER))
                    val updated = authResult.data.copy(
                        id = existingProvider.id,
                        name = normalizedName.ifBlank { existingProvider.name },
                        serverUrl = resolvedServerUrl,
                        username = normalizedUsername,
                        password = effectivePassword,
                        httpUserAgent = userAgent,
                        httpHeaders = headers,
                        epgSyncMode = epgMode,
                        xtreamLiveSyncMode = liveSyncMode,
                        guideSourcePolicy = guidePolicy,
                        channelLogoSourcePolicy = logoPolicy,
                        preferredLiveStreamFormat = liveStreamFormat,
                        disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                        isActive = false,
                        status = ProviderStatus.PARTIAL,
                        lastSyncedAt = 0,
                        createdAt = existingProvider.createdAt
                    )
                    InitialOnboardingTarget(
                        providerData = updated.copy(password = ""),
                        providerForSync = updated,
                        pendingEdit = stageProviderEdit(updated)
                    )
                } else {
                    val newData = authResult.data.copy(
                        name = normalizedName.ifBlank { automaticProviderName(resolvedServerUrl) },
                        httpUserAgent = userAgent,
                        httpHeaders = headers,
                        epgSyncMode = epgMode,
                        xtreamLiveSyncMode = liveSyncMode,
                        guideSourcePolicy = guidePolicy,
                        channelLogoSourcePolicy = logoPolicy,
                        preferredLiveStreamFormat = liveStreamFormat,
                        disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                        isActive = false,
                        status = ProviderStatus.PARTIAL
                    )
                    val newId = insertConfiguredProvider(newData)
                    InitialOnboardingTarget(
                        providerData = newData.copy(id = newId, password = ""),
                        providerForSync = newData.copy(id = newId)
                    )
                }

                if (onboardingTarget.providerData.stalkerCatalogMode == StalkerCatalogMode.ON_DEMAND) {
                    stalkerIndexJobDao.disableForProvider(onboardingTarget.providerData.id, System.currentTimeMillis())
                    syncManager.cancelStalkerIndexSync(onboardingTarget.providerData.id)
                }

                handleInitialOnboardingSync(
                    providerData = onboardingTarget.providerData,
                    syncResult = syncInitialOnboarding(
                        onboardingTarget,
                        onProgress,
                        trackInitialLiveOnboarding = true
                    ),
                    syncFailurePrefix = "Provider login succeeded, but initial sync failed. The provider was saved and can be retried from Settings",
                    pendingEdit = onboardingTarget.pendingEdit
                )
            }
            is Result.Error -> Result.error(authResult.message, authResult.exception)
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to add Xtream provider: ${e.message}", e)
    }

    internal suspend fun validateM3u(
        url: String,
        name: String,
        httpUserAgent: String = "",
        httpHeaders: String = "",
        epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
        m3uVodClassificationEnabled: Boolean = false,
        guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED,
        disabledContentSections: Set<ProviderContentSection>? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null,
        id: Long? = null
    ): Result<Provider> = try {
        val normalizedUrl = ProviderUrlProtocolResolver.resolve(
            ProviderInputSanitizer.normalizeUrl(url),
            httpUserAgent
        )
        val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)

        ProviderInputSanitizer.validateUrlIssue(normalizedUrl)?.let { issue ->
            return invalidInput(issue)
        }
        UrlSecurityPolicy.playlistSourceUrlIssue(normalizedUrl)?.let { issue ->
            return invalidInput(issue)
        }
        onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.VALIDATING_PLAYLIST_URL))
        val providerName = normalizedName.ifBlank { automaticProviderName(normalizedUrl) }

        val existingProvider = if (id != null) {
            // Edit path: check that the new normalized URL does not collide with a different
            // provider before we commit the update.
            val collision = findProviderByConfigurationIdentity(M3uConfig(normalizedUrl))
            if (collision != null && collision.id != id) {
                return invalidInput(ProviderInputIssue.DUPLICATE_M3U_PROVIDER)
            }
            loadProviderMetadata(id)
        } else {
            findProviderByConfigurationIdentity(M3uConfig(normalizedUrl))
                ?.let { loadProviderMetadata(it.id) }
        }
        // An add that matches a saved provider updates it: what the form left alone stays as saved.
        val kept = existingProvider?.takeIf { id == null && it.lastSyncedAt > 0L }
        val userAgent = httpUserAgent.ifBlank { kept?.httpUserAgent.orEmpty() }
        val headers = httpHeaders.ifBlank { kept?.httpHeaders.orEmpty() }
        val epgMode = epgSyncMode.orSaved(ProviderEpgSyncMode.BACKGROUND, kept?.epgSyncMode)
        val guidePolicy = guideSourcePolicy.orSaved(GuideSourcePolicy.AUTO, kept?.guideSourcePolicy)
        val logoPolicy = channelLogoSourcePolicy.orSaved(ChannelLogoSourcePolicy.SUPPLIER_PREFERRED, kept?.channelLogoSourcePolicy)
        val disabledSections = disabledContentSections?.takeIf { it.isNotEmpty() } ?: kept?.disabledContentSections
        val vodClassification = m3uVodClassificationEnabled || kept?.m3uVodClassificationEnabled == true

        val onboardingTarget = if (existingProvider != null) {
            val updated = existingProvider.copy(
                name = if (normalizedName.isNotBlank()) normalizedName else existingProvider.name,
                serverUrl = normalizedUrl,
                m3uUrl = normalizedUrl,
                httpUserAgent = userAgent,
                httpHeaders = headers,
                epgSyncMode = epgMode,
                m3uVodClassificationEnabled = vodClassification,
                guideSourcePolicy = guidePolicy,
                channelLogoSourcePolicy = logoPolicy,
                disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                isActive = false,
                status = ProviderStatus.PARTIAL,
                lastSyncedAt = 0
            )
            InitialOnboardingTarget(
                providerData = updated.copy(password = ""),
                providerForSync = updated,
                pendingEdit = stageProviderEdit(updated)
            )
        } else {
            val provider = Provider(
                name = providerName,
                type = ProviderType.M3U,
                serverUrl = normalizedUrl,
                m3uUrl = normalizedUrl,
                httpUserAgent = userAgent,
                httpHeaders = headers,
                epgSyncMode = epgMode,
                m3uVodClassificationEnabled = vodClassification,
                guideSourcePolicy = guidePolicy,
                channelLogoSourcePolicy = logoPolicy,
                disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                isActive = false,
                status = ProviderStatus.PARTIAL
            )
            val newId = insertConfiguredProvider(provider)
            InitialOnboardingTarget(
                providerData = provider.copy(id = newId, password = ""),
                providerForSync = provider.copy(id = newId)
            )
        }

        handleInitialOnboardingSync(
            providerData = onboardingTarget.providerData,
            syncResult = syncInitialOnboarding(onboardingTarget, onProgress),
            syncFailurePrefix = "Playlist saved, but initial sync failed. The provider was saved and can be retried from Settings",
            pendingEdit = onboardingTarget.pendingEdit
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error("Failed to add M3U provider: ${e.message}", e)
    }

    internal suspend fun loginJellyfin(
        serverUrl: String,
        username: String,
        password: String,
        name: String,
        disabledContentSections: Set<ProviderContentSection>? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null,
        id: Long? = null
    ): Result<Provider> {
        return try {
            val normalizedServerUrl = ProviderUrlProtocolResolver.resolve(
                ProviderInputSanitizer.normalizeUrl(serverUrl)
            )
            val normalizedUsername = ProviderInputSanitizer.normalizeUsername(username)
            val normalizedPassword = ProviderInputSanitizer.normalizePassword(password)
            val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
            ProviderInputSanitizer.validateUrlIssue(normalizedServerUrl)?.let { return invalidInput(it) }
            if (normalizedUsername.isBlank()) return invalidInput(ProviderInputIssue.JELLYFIN_USERNAME_REQUIRED)
            val providerName = normalizedName.ifBlank { automaticProviderName(normalizedServerUrl) }
            val existingProviderEntity = if (id != null) {
                val collision = findProviderByConfigurationIdentity(
                    JellyfinConfig(normalizedServerUrl, normalizedUsername, "")
                )
                if (collision != null && collision.id != id) return invalidInput(ProviderInputIssue.DUPLICATE_JELLYFIN_PROVIDER)
                loadProviderMetadata(id)
            } else {
                findProviderByConfigurationIdentity(
                    JellyfinConfig(normalizedServerUrl, normalizedUsername, "")
                )?.let { loadProviderMetadata(it.id) }
            }
            val existingProvider = existingProviderEntity
            // An add that matches a saved provider updates it: what the form left alone stays as saved.
            val kept = existingProvider?.takeIf { id == null && it.lastSyncedAt > 0L }
            val disabledSections = disabledContentSections?.takeIf { it.isNotEmpty() } ?: kept?.disabledContentSections
            // A token belongs to one user on one server.
            val sameAccount = existingProvider != null &&
                existingProvider.serverUrl.trimEnd('/').equals(normalizedServerUrl.trimEnd('/'), ignoreCase = true) &&
                existingProvider.username.equals(normalizedUsername, ignoreCase = true)
            var unreadableToken: CredentialDecryptionException? = null
            val savedToken = if (normalizedPassword.isEmpty() && sameAccount) {
                try {
                    loadLegacyProvider(existingProvider!!.id)?.password.orEmpty()
                } catch (e: CredentialDecryptionException) {
                    // An account without a password can still sign in again below.
                    unreadableToken = e
                    null
                }
            } else {
                null
            }
            val authResult = when {
                // Left empty on a saved account: keep its token. A new account may have no password.
                savedToken != null -> savedToken
                else -> {
                    onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.SIGNING_IN_JELLYFIN))
                    when (val loginResult = jellyfinProvider.authenticate(normalizedServerUrl, normalizedUsername, normalizedPassword)) {
                        is Result.Success -> loginResult.data
                        is Result.Error -> {
                            val refused = (loginResult.exception as? JellyfinHttpException)?.statusCode == 401
                            unreadableToken?.takeIf { refused }?.let {
                                return Result.error(it.message ?: CredentialDecryptionException.MESSAGE, it)
                            }
                            return if (refused && normalizedPassword.isEmpty()) {
                                invalidInput(
                                    if (existingProvider == null) {
                                        ProviderInputIssue.JELLYFIN_PASSWORD_ENTRY_REQUIRED
                                    } else {
                                        ProviderInputIssue.JELLYFIN_ACCOUNT_CHANGED
                                    }
                                )
                            } else {
                                Result.error(loginResult.message, loginResult.exception)
                            }
                        }
                        is Result.Loading -> return Result.error("Unexpected loading state")
                    }
                }
            }
            val onboardingTarget = if (existingProvider != null) {
                val updated = existingProvider.copy(
                    name = if (kept != null && normalizedName.isBlank()) kept.name else providerName.ifBlank { existingProvider.name }, type = ProviderType.JELLYFIN,
                    serverUrl = normalizedServerUrl, username = normalizedUsername, password = authResult,
                    m3uUrl = "", epgUrl = "", httpUserAgent = "", httpHeaders = "",
                    disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                    isActive = false, status = ProviderStatus.PARTIAL, lastSyncedAt = 0
                )
                InitialOnboardingTarget(
                    providerData = updated.copy(password = ""),
                    providerForSync = updated,
                    pendingEdit = stageProviderEdit(updated)
                )
            } else {
                val provider = Provider(name = providerName, type = ProviderType.JELLYFIN,
                    serverUrl = normalizedServerUrl, username = normalizedUsername, password = authResult,
                    disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                    isActive = false, status = ProviderStatus.PARTIAL)
                val newId = insertConfiguredProvider(provider)
                InitialOnboardingTarget(
                    providerData = provider.copy(id = newId, password = ""),
                    providerForSync = provider.copy(id = newId)
                )
            }
            handleInitialOnboardingSync(
                providerData = onboardingTarget.providerData,
                syncResult = syncInitialOnboarding(onboardingTarget, onProgress),
                syncFailurePrefix = "Jellyfin provider saved, but initial sync failed. The provider was saved and can be retried from Settings",
                pendingEdit = onboardingTarget.pendingEdit
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to add Jellyfin provider: ${e.message}", e)
        }
    }

    internal suspend fun loginJellyfinQuickConnect(
        serverUrl: String,
        name: String,
        onCode: ((String) -> Unit)? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null,
        id: Long? = null
    ): Result<Provider> {
        return try {
            val normalizedServerUrl = ProviderUrlProtocolResolver.resolve(
                ProviderInputSanitizer.normalizeUrl(serverUrl)
            )
            val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
            ProviderInputSanitizer.validateUrlIssue(normalizedServerUrl)?.let { return invalidInput(it) }
            val editedProvider = id?.let { loadProviderMetadata(it) }
            onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.REQUESTING_QUICK_CONNECT_CODE))
            val quickConnect = when (val quickConnectResult = jellyfinProvider.authenticateQuickConnect(
                serverUrl = normalizedServerUrl, onCode = onCode, onProgress = onProgress
            )) {
                is Result.Success -> quickConnectResult.data
                is Result.Error -> return Result.error(quickConnectResult.message, quickConnectResult.exception)
                is Result.Loading -> return Result.error("Unexpected loading state")
            }
            // Who signed in is only known after approval: that account's saved provider is updated,
            // as a password login would.
            val approvedUsername = quickConnect.userName.ifBlank { editedProvider?.username.orEmpty() }
            val accountOwner = approvedUsername.takeIf { it.isNotBlank() }?.let {
                findProviderByConfigurationIdentity(JellyfinConfig(normalizedServerUrl, it, ""))
            }
            if (id != null && accountOwner != null && accountOwner.id != id) {
                return invalidInput(ProviderInputIssue.DUPLICATE_JELLYFIN_PROVIDER)
            }
            val existingProvider = editedProvider ?: accountOwner?.let { loadProviderMetadata(it.id) }
            val providerName = normalizedName.ifBlank {
                existingProvider?.name ?: automaticProviderName(normalizedServerUrl)
            }
            val onboardingTarget = saveJellyfinProvider(providerName = providerName,
                serverUrl = normalizedServerUrl, username = approvedUsername.ifBlank { providerName },
                password = quickConnect.accessToken, existingProvider = existingProvider)
            handleInitialOnboardingSync(
                providerData = onboardingTarget.providerData,
                syncResult = syncInitialOnboarding(onboardingTarget, onProgress),
                syncFailurePrefix = "Jellyfin provider saved, but initial sync failed. The provider was saved and can be retried from Settings",
                pendingEdit = onboardingTarget.pendingEdit
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.error("Failed to add Jellyfin provider: ${e.message}", e)
        }
    }

    private suspend fun saveJellyfinProvider(
        providerName: String, serverUrl: String, username: String, password: String, existingProvider: Provider?
    ): InitialOnboardingTarget {
        return if (existingProvider != null) {
            val updated = existingProvider.copy(
                name = providerName.ifBlank { existingProvider.name }, type = ProviderType.JELLYFIN,
                serverUrl = serverUrl, username = username, password = password,
                m3uUrl = "", epgUrl = "", httpUserAgent = "", httpHeaders = "",
                isActive = false, status = ProviderStatus.PARTIAL, lastSyncedAt = 0
            )
            InitialOnboardingTarget(
                providerData = updated.copy(password = ""),
                providerForSync = updated,
                pendingEdit = stageProviderEdit(updated)
            )
        } else {
            val provider = Provider(name = providerName, type = ProviderType.JELLYFIN,
                serverUrl = serverUrl, username = username, password = password,
                isActive = false, status = ProviderStatus.PARTIAL)
            val newId = insertConfiguredProvider(provider)
            InitialOnboardingTarget(
                providerData = provider.copy(id = newId, password = ""),
                providerForSync = provider.copy(id = newId)
            )
        }
    }


    internal suspend fun loginStalker(
        portalUrl: String,
        macAddress: String,
        name: String,
        authMode: StalkerAuthMode = StalkerAuthMode.AUTO,
        username: String = "",
        password: String = "",
        httpUserAgent: String = "",
        httpHeaders: String = "",
        deviceProfile: String = "",
        timezone: String = "",
        locale: String = "",
        serialNumber: String = "",
        deviceId: String = "",
        deviceId2: String = "",
        signature: String = "",
        stalkerAdvancedOptionsJson: String = "",
        protocolPreference: StalkerProtocolPreference = StalkerProtocolPreference.AUTO,
        transportGrant: StalkerTransportGrant? = null,
        saveWithoutVerification: Boolean = false,
        repairConnection: Boolean = false,
        requestedProfileId: String = StalkerCompatibilityProfileIds.AUTO,
        epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
        catalogMode: StalkerCatalogMode = StalkerCatalogMode.BACKGROUND_INDEX,
        guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED,
        disabledContentSections: Set<ProviderContentSection>? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null,
        id: Long? = null
    ): Result<Provider> {
        val normalizedPortalUrl = ProviderInputSanitizer.normalizeUrl(portalUrl)
        val normalizedMacAddress = ProviderInputSanitizer.normalizeMacAddress(macAddress)
        val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
        val normalizedUsername = ProviderInputSanitizer.normalizeUsername(username)
        val inputHasScheme = STALKER_URL_SCHEME_REGEX.containsMatchIn(normalizedPortalUrl)
        val resolvedPortalUrl = when {
            inputHasScheme -> normalizedPortalUrl
            transportGrant?.mode == StalkerTransportMode.USER_ACCEPTED_HTTP ->
                "http://$normalizedPortalUrl"
            else -> "https://$normalizedPortalUrl"
        }
        val normalizedDeviceProfile = ProviderInputSanitizer.normalizeDeviceProfile(deviceProfile)
        val normalizedTimezone = ProviderInputSanitizer.normalizeTimezone(timezone)
        val normalizedLocale = ProviderInputSanitizer.normalizeLocale(locale)
        val normalizedSerialNumber = ProviderInputSanitizer.normalizeStalkerSerial(serialNumber)
        val normalizedDeviceId = ProviderInputSanitizer.normalizeStalkerDeviceId(deviceId)
        val normalizedDeviceId2 = ProviderInputSanitizer.normalizeStalkerDeviceId(deviceId2)
        val normalizedSignature = ProviderInputSanitizer.normalizeStalkerSignature(signature)
        val normalizedAdvancedOptionsJson = stalkerAdvancedOptionsJson.trim()

        if (protocolPreference == StalkerProtocolPreference.MINISTRA_API_V3) {
            return invalidInput(ProviderInputIssue.MINISTRA_API_V3_UNSUPPORTED)
        }
        val requestedCompatibility = StalkerCompatibilityRegistry.find(requestedProfileId)
        if (requestedCompatibility?.identityStrategy ==
            StalkerIdentityStrategy.MANUAL_FIELDS_REQUIRED &&
            normalizedSerialNumber.isBlank() && normalizedDeviceId.isBlank() && normalizedSignature.isBlank()
        ) {
            return invalidInput(
                ProviderInputError(
                    ProviderInputIssue.STALKER_PROFILE_NEEDS_IDENTITY,
                    listOf(requestedCompatibility.displayName)
                )
            )
        }

        ProviderInputSanitizer.validateUrlIssue(resolvedPortalUrl)?.let { issue ->
            return invalidInput(issue)
        }
        UrlSecurityPolicy.stalkerPortalUrlIssue(resolvedPortalUrl)?.let { issue ->
            return invalidInput(issue)
        }
        if (normalizedMacAddress.isNotBlank()) {
            ProviderInputSanitizer.validateMacAddressIssue(normalizedMacAddress)?.let { issue ->
                return invalidInput(issue)
            }
        }

        val requestedProfileLabel = StalkerCompatibilityRegistry.find(requestedProfileId)?.displayName
            ?: "Automatic MAG compatibility"
        onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.TRYING_PROFILE, requestedProfileLabel))
        val existingProvider = if (id != null) {
            // Edit path: check that the new normalized identity does not collide with a
            // different provider before we commit the update.
            val collision = findProviderByConfigurationIdentity(
                StalkerConfig(
                    portalUrl = resolvedPortalUrl,
                    device = StalkerDeviceIdentity(normalizedMacAddress),
                    username = normalizedUsername
                )
            )
            if (collision != null && collision.id != id) {
                return invalidInput(ProviderInputIssue.DUPLICATE_STALKER_PROVIDER)
            }
            loadProviderMetadata(id)
        } else {
            findProviderByConfigurationIdentity(
                StalkerConfig(
                    portalUrl = resolvedPortalUrl,
                    device = StalkerDeviceIdentity(normalizedMacAddress),
                    username = normalizedUsername
                )
            )?.let { loadProviderMetadata(it.id) }
        }
        // An add that matches a saved provider updates it: what the form left alone stays as saved.
        val kept = existingProvider?.takeIf { id == null && it.lastSyncedAt > 0L }
        val userAgent = httpUserAgent.ifBlank { kept?.httpUserAgent.orEmpty() }
        val headers = httpHeaders.ifBlank { kept?.httpHeaders.orEmpty() }
        val epgMode = epgSyncMode.orSaved(ProviderEpgSyncMode.BACKGROUND, kept?.epgSyncMode)
        val guidePolicy = guideSourcePolicy.orSaved(GuideSourcePolicy.AUTO, kept?.guideSourcePolicy)
        val logoPolicy = channelLogoSourcePolicy.orSaved(ChannelLogoSourcePolicy.SUPPLIER_PREFERRED, kept?.channelLogoSourcePolicy)
        val disabledSections = disabledContentSections?.takeIf { it.isNotEmpty() } ?: kept?.disabledContentSections
        val authModeToUse = authMode.orSaved(StalkerAuthMode.AUTO, kept?.stalkerAuthMode)
        val profileId = requestedProfileId.orSaved(StalkerCompatibilityProfileIds.AUTO, kept?.stalkerRequestedProfileId?.ifBlank { null })
        val protocol = protocolPreference.orSaved(StalkerProtocolPreference.AUTO, kept?.stalkerProtocolPreference)
        val catalog = catalogMode.orSaved(StalkerCatalogMode.BACKGROUND_INDEX, kept?.stalkerCatalogMode)
        val profileName = normalizedDeviceProfile.ifBlank { kept?.stalkerDeviceProfile.orEmpty() }
        val timezoneToUse = normalizedTimezone.ifBlank { kept?.stalkerDeviceTimezone.orEmpty() }
        val localeToUse = normalizedLocale.ifBlank { kept?.stalkerDeviceLocale.orEmpty() }
        val serial = normalizedSerialNumber.ifBlank { kept?.stalkerSerialNumber.orEmpty() }
        val device1 = normalizedDeviceId.ifBlank { kept?.stalkerDeviceId.orEmpty() }
        val device2 = normalizedDeviceId2.ifBlank { kept?.stalkerDeviceId2.orEmpty() }
        val signatureToUse = normalizedSignature.ifBlank { kept?.stalkerSignature.orEmpty() }
        val advancedOptions = normalizedAdvancedOptionsJson.ifBlank { kept?.stalkerAdvancedOptionsJson.orEmpty() }
        val effectivePassword = try {
            // Only a password left blank needs the saved one, so a new one replaces an unreadable one.
            password.takeIf { it.isNotBlank() }
                ?: existingProvider?.let { loadLegacyProvider(it.id)?.password }
                ?: ""
        } catch (e: CredentialDecryptionException) {
            return Result.error(e.message ?: CredentialDecryptionException.MESSAGE, e)
        }
        val effectiveTransportGrant = transportGrant
            ?: existingProvider?.toStalkerTransportGrant()
            ?: resolvedPortalUrl.toStalkerOrigin()
                ?.takeIf { it.scheme == "https" }
                ?.let { origin ->
                    StalkerTransportGrant(
                        mode = StalkerTransportMode.VERIFIED_HTTPS,
                        origin = origin,
                        consentedAt = 0L
                    )
                }
        val previousPortalState = existingProvider?.let {
            stalkerPortalStateStore.get(it.id)
        }

        val candidateGeneration = existingProvider
            ?.let { providerCapabilityResolver.metadataSnapshot(it.id)?.configurationGeneration }
            ?.plus(1L)
            ?: 1L
        fun discoveryProvider(requireLiveReadiness: Boolean): StalkerProvider {
            val providerId = if (existingProvider == null || repairConnection) 0L else existingProvider.id
            val snapshot = ProviderSnapshot(
                provider = StableProvider(
                    id = providerId,
                    name = normalizedName.ifBlank { "Stalker" },
                    type = ProviderType.STALKER_PORTAL
                ),
                configuration = StalkerConfig(
                    portalUrl = resolvedPortalUrl,
                    device = StalkerDeviceIdentity(
                        macAddress = normalizedMacAddress,
                        deviceProfile = profileName,
                        timezone = timezoneToUse,
                        locale = localeToUse,
                        serialNumber = serial,
                        deviceId = device1,
                        deviceId2 = device2,
                        signature = signatureToUse
                    ),
                    username = normalizedUsername,
                    password = effectivePassword,
                    httpUserAgent = userAgent,
                    httpHeaders = headers,
                    advancedOptionsJson = advancedOptions,
                    authMode = authModeToUse,
                    requestedProfileId = profileId,
                    protocolPreference = protocol,
                    transportGrant = effectiveTransportGrant,
                    epgSyncMode = epgMode,
                    catalogMode = catalog,
                    guideSourcePolicy = guidePolicy,
                    channelLogoSourcePolicy = logoPolicy,
                    disabledContentSections = ProviderContentPolicy.toStored(disabledSections)
                ),
                configurationGeneration = candidateGeneration,
                accountRuntime = ProviderAccountRuntime(
                    catalogLayout = existingProvider?.catalogLayout ?: CatalogLayout.UNKNOWN
                )
            )
            return when (val resolution = typedProviderClientFactory.stalker(
                snapshot,
                StalkerClientOptions(
                    requireCatalogValidation = requireLiveReadiness,
                    onProgress = onProgress
                )
            )) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError -> throw IllegalArgumentException(resolution.reason)
                is CapabilityResolution.Restricted -> throw IllegalArgumentException(resolution.reason)
                is CapabilityResolution.Unsupported -> throw IllegalArgumentException(resolution.reason)
            }
        }

        var authenticatedProvider = discoveryProvider(requireLiveReadiness = true)
        var authResult = authenticatedProvider.authenticate()
        var acceptedWithoutVerification = false
        val readinessWasInconclusive = (authResult as? Result.Error)?.exception
            ?.let { failure ->
                generateSequence(failure) { it.cause }
                    .filterIsInstance<StalkerApiError.ReadinessInconclusive>()
                    .firstOrNull()
            }
        if (saveWithoutVerification && readinessWasInconclusive != null) {
            onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.AUTHENTICATION_CONFIRMED_VERIFICATION_PENDING))
            // The failed readiness attempt is cached per portal/API identity. Clear that failure
            // before the deliberately weaker authentication retry, otherwise the retry returns
            // the cached inconclusive result without issuing the confirmation request.
            authenticatedProvider.invalidateAuthentication()
            authenticatedProvider = discoveryProvider(requireLiveReadiness = false)
            authResult = authenticatedProvider.authenticate()
            acceptedWithoutVerification = authResult is Result.Success
        }

        return when (val finalAuthResult = authResult) {
            is Result.Success -> {
                val validatedSnapshot = authenticatedProvider.validatedAuthenticationSnapshot()
                val discoverySummary = validatedSnapshot?.toSanitizedDiscoverySummary().orEmpty()
                val capabilitySummary = validatedSnapshot?.second
                    ?.toSanitizedCapabilitySummary()
                    .orEmpty()
                val discoveryId = UUID.randomUUID().toString()
                val stagedAt = System.currentTimeMillis()
                stalkerDiscoveryStageDao?.deleteOlderThan(
                    stagedAt - STALKER_DISCOVERY_STAGE_TTL_MILLIS
                )
                stalkerDiscoveryStageDao?.upsert(
                    StalkerDiscoveryStageEntity(
                        discoveryId = discoveryId,
                        providerId = existingProvider?.id,
                        configurationGeneration = candidateGeneration,
                        sanitizedSummary = discoverySummary,
                        createdAt = stagedAt
                    )
                )
                val onboardingTarget = if (existingProvider != null) {
                    onProgress?.invoke(ProviderSetupProgress.Step(ProviderSetupStep.UPDATING_EXISTING_PROVIDER))
                    val updated = finalAuthResult.data.copy(
                        id = existingProvider.id,
                        name = normalizedName.ifBlank { existingProvider.name },
                        serverUrl = resolvedPortalUrl,
                        username = normalizedUsername,
                        password = effectivePassword,
                        httpUserAgent = userAgent,
                        httpHeaders = headers,
                        stalkerMacAddress = normalizedMacAddress,
                        stalkerDeviceProfile = finalAuthResult.data.stalkerDeviceProfile,
                        stalkerDeviceTimezone = timezoneToUse,
                        stalkerDeviceLocale = localeToUse,
                        stalkerSerialNumber = serial,
                        stalkerDeviceId = device1,
                        stalkerDeviceId2 = device2,
                        stalkerSignature = signatureToUse,
                        stalkerAdvancedOptionsJson = advancedOptions,
                        stalkerProtocolPreference = protocol,
                        stalkerTransportMode = effectiveTransportGrant?.mode
                            ?: StalkerTransportMode.VERIFIED_HTTPS,
                        stalkerTransportOrigin = effectiveTransportGrant?.origin
                            ?.toPersistenceValue()
                            ?: resolvedPortalUrl.toStalkerOrigin()?.toPersistenceValue().orEmpty(),
                        stalkerTlsSpkiSha256 = effectiveTransportGrant?.spkiSha256.orEmpty(),
                        stalkerTransportConsentAt = effectiveTransportGrant?.consentedAt ?: 0L,
                        stalkerConfigurationGeneration = candidateGeneration,
                        stalkerDiscoverySummary = discoverySummary,
                        stalkerCapabilitiesJson = capabilitySummary,
                        stalkerRequestedProfileId = profileId,
                        epgUrl = existingProvider.epgUrl,
                        epgSyncMode = epgMode,
                        stalkerCatalogMode = catalog,
                        guideSourcePolicy = guidePolicy,
                        channelLogoSourcePolicy = logoPolicy,
                        disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                        m3uVodClassificationEnabled = false,
                        isActive = false,
                        status = ProviderStatus.PARTIAL,
                        lastSyncedAt = 0L,
                        createdAt = existingProvider.createdAt
                    )
                    stalkerDiscoveryStageDao?.delete(discoveryId)
                    InitialOnboardingTarget(
                        providerData = updated.copy(password = ""),
                        providerForSync = updated,
                        pendingEdit = stageProviderEdit(updated)
                    )
                } else {
                    val newData = finalAuthResult.data.copy(
                        name = normalizedName.ifBlank { automaticProviderName(resolvedPortalUrl) },
                        serverUrl = resolvedPortalUrl,
                        username = normalizedUsername,
                        password = effectivePassword,
                        httpUserAgent = userAgent,
                        httpHeaders = headers,
                        stalkerMacAddress = normalizedMacAddress,
                        stalkerDeviceProfile = finalAuthResult.data.stalkerDeviceProfile,
                        stalkerDeviceTimezone = timezoneToUse,
                        stalkerDeviceLocale = localeToUse,
                        stalkerSerialNumber = serial,
                        stalkerDeviceId = device1,
                        stalkerDeviceId2 = device2,
                        stalkerSignature = signatureToUse,
                        stalkerAdvancedOptionsJson = advancedOptions,
                        stalkerProtocolPreference = protocol,
                        stalkerTransportMode = effectiveTransportGrant?.mode
                            ?: StalkerTransportMode.VERIFIED_HTTPS,
                        stalkerTransportOrigin = effectiveTransportGrant?.origin
                            ?.toPersistenceValue()
                            ?: resolvedPortalUrl.toStalkerOrigin()?.toPersistenceValue().orEmpty(),
                        stalkerTlsSpkiSha256 = effectiveTransportGrant?.spkiSha256.orEmpty(),
                        stalkerTransportConsentAt = effectiveTransportGrant?.consentedAt ?: 0L,
                        stalkerConfigurationGeneration = 1L,
                        stalkerDiscoverySummary = discoverySummary,
                        stalkerCapabilitiesJson = capabilitySummary,
                        stalkerRequestedProfileId = profileId,
                        epgSyncMode = epgMode,
                        stalkerCatalogMode = catalog,
                        guideSourcePolicy = guidePolicy,
                        channelLogoSourcePolicy = logoPolicy,
                        disabledContentSections = ProviderContentPolicy.toStored(disabledSections),
                        m3uVodClassificationEnabled = false,
                        isActive = false,
                        status = ProviderStatus.PARTIAL
                    )
                    val newId = transactionRunner.inTransaction {
                        val insertedId = insertConfiguredProvider(newData)
                        validatedSnapshot?.let { (session, validatedProfile) ->
                            stalkerPortalStateStore.recordAuthentication(
                                providerId = insertedId,
                                session = session,
                                profile = validatedProfile,
                                configurationGeneration = 1L
                            )
                        }
                        stalkerDiscoveryStageDao?.delete(discoveryId)
                        insertedId
                    }
                    InitialOnboardingTarget(
                        providerData = newData.copy(id = newId, password = ""),
                        providerForSync = newData.copy(id = newId)
                    )
                }

                if (!acceptedWithoutVerification) {
                    val handoffProvider = onboardingTarget.providerForSync
                    authenticatedProvider.handoffResolvedCategories(
                        StalkerResolvedCategoryHandoff.key(
                            handoffProvider.id,
                            handoffProvider.stalkerConfigurationGeneration,
                            handoffProvider.toTypedConfiguration() as StalkerConfig
                        )
                    )
                }
                val onboardingResult = try {
                    if (acceptedWithoutVerification) {
                        syncManager.scheduleProviderSyncResume(
                            onboardingTarget.providerData.id,
                            onboardingTarget.providerData.stalkerConfigurationGeneration
                        )
                        val message =
                            "Provider saved with Live TV verification pending. It needs a successful sync before activation."
                        Result.error(
                            message,
                            ProviderSavedWithSyncErrorException(
                                provider = onboardingTarget.providerData.copy(
                                    status = ProviderStatus.PARTIAL,
                                    isActive = false
                                ),
                                message = message
                            )
                        )
                    } else {
                        handleInitialOnboardingSync(
                            providerData = onboardingTarget.providerData,
                            syncResult = syncInitialOnboarding(onboardingTarget, onProgress),
                            syncFailurePrefix = "Provider login succeeded, but initial sync failed. The provider was saved and can be retried from Settings",
                            pendingEdit = onboardingTarget.pendingEdit
                        )
                    }
                } catch (cancelled: CancellationException) {
                    // Authentication state is provider-scoped. A cancelled edit must not leave
                    // the old active configuration using the replacement session/recipe.
                    if (ProviderSetupCancelledException.isCausedBy(cancelled)) {
                        onboardingTarget.pendingEdit?.let { pending ->
                            rejectProviderEdit(pending.candidate.id, pending.revision, EDIT_CANCELLED_REASON)
                        }
                    }
                    restoreStalkerEditIfStillPending(
                        existingProvider = existingProvider,
                        pendingEdit = onboardingTarget.pendingEdit,
                        previousPortalState = previousPortalState
                    )
                    throw cancelled
                }
                // Existing edits are staged until the first catalog transaction promotes the
                // candidate. Persisting authentication learning before that point would fail the
                // generation CAS (or, without it, attach the new observations to the old config).
                if (existingProvider != null &&
                    !acceptedWithoutVerification &&
                    validatedSnapshot != null &&
                    onboardingTarget.pendingEdit?.let { pending ->
                        providerConfigRevisionDao.getState(existingProvider.id, pending.revision) ==
                            ProviderConfigRevisionState.COMMITTED
                    } == true &&
                    providerSnapshotDao.getConfig(existingProvider.id)?.configurationGeneration == candidateGeneration
                ) {
                    val (session, validatedProfile) = validatedSnapshot
                    stalkerPortalStateStore.recordAuthentication(
                        providerId = existingProvider.id,
                        session = session,
                        profile = validatedProfile,
                        configurationGeneration = candidateGeneration
                    )
                }
                if (existingProvider != null && onboardingResult is Result.Error && !acceptedWithoutVerification) {
                    val restored = restoreStalkerEditIfStillPending(
                            existingProvider = existingProvider,
                            pendingEdit = onboardingTarget.pendingEdit,
                            previousPortalState = previousPortalState
                        )
                    if (restored) {
                        // The message below promises the edit is gone, so it must not be retried.
                        onboardingTarget.pendingEdit?.let { pending ->
                            rejectProviderEdit(
                                pending.candidate.id,
                                pending.revision,
                                "Initial readiness failed."
                            )
                        }
                        Result.error(
                            "The new Stalker settings were not saved because initial readiness failed. The previous provider configuration is still active.",
                            onboardingResult.exception?.cause ?: onboardingResult.exception
                        )
                    } else {
                        // The first catalog transaction already promoted this edit. Keep the
                        // candidate row aligned with the committed replacement catalog even if
                        // a later optional phase reported an error.
                        onboardingResult
                    }
                } else {
                    onboardingResult
                }
            }
            is Result.Error -> {
                val consent = (finalAuthResult.exception as? StalkerApiError.TransportConsentRequired)
                    ?.let { StalkerTransportConsentRequiredException(it.challenge) }
                if (consent != null) {
                    Result.error(consent.message.orEmpty(), consent)
                } else if (finalAuthResult.exception is StalkerApiError.ReadinessInconclusive) {
                    val inconclusive = finalAuthResult.exception as StalkerApiError.ReadinessInconclusive
                    val required = StalkerReadinessInconclusiveException(
                        evidenceCode = inconclusive.evidenceCode,
                        message = "Authentication succeeded, but Live TV could not be verified. You can go back or save this provider with verification pending.",
                        cause = inconclusive
                    )
                    Result.error(required.message.orEmpty(), required)
                } else if (
                    !inputHasScheme &&
                    transportGrant?.mode != StalkerTransportMode.USER_ACCEPTED_HTTP &&
                    finalAuthResult.exception.isNonTlsTransportFailure()
                ) {
                    val httpOrigin = "http://$normalizedPortalUrl".toStalkerOrigin()
                    if (httpOrigin != null) {
                        val challenge = StalkerTransportChallenge(
                            reason = StalkerTransportChallengeReason.CLEARTEXT_HTTP,
                            origin = httpOrigin,
                            displayHost = if (httpOrigin.port == 80) {
                                httpOrigin.host
                            } else {
                                "${httpOrigin.host}:${httpOrigin.port}"
                            },
                            detailCode = "HTTPS_UNAVAILABLE_HTTP_FALLBACK"
                        )
                        val required = StalkerTransportConsentRequiredException(challenge)
                        Result.error(required.message.orEmpty(), required)
                    } else {
                        Result.error(finalAuthResult.message, finalAuthResult.exception)
                    }
                } else {
                    Result.error(finalAuthResult.message, finalAuthResult.exception)
                }

            }
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    /**
     * Records an edit without touching the committed provider row. The password is encrypted
     * before serialization, so recovery state never introduces a new plaintext credential copy.
     */
    private suspend fun stageProviderEdit(candidate: Provider): PendingProviderEdit {
        require(candidate.id != 0L) { "A provider edit requires an existing provider ID." }
        val secureCandidate = candidate.toSecureEntity()
        val now = System.currentTimeMillis()
        var stagedRevision: Long? = null
        val revision = try {
            transactionRunner.inTransaction {
                val nextRevision = providerConfigRevisionDao.latestRevision(candidate.id) + 1L
                val configurationGeneration =
                    (providerSnapshotDao.getConfig(candidate.id)?.configurationGeneration ?: 0L) + 1L
                providerConfigRevisionDao.supersedeOlder(candidate.id, nextRevision, now)
                providerConfigRevisionDao.upsert(
                    ProviderConfigRevisionEntity(
                        providerId = candidate.id,
                        revision = nextRevision,
                        configJson = ProviderConfigRevisionCodec(
                            gson,
                            providerConfigurationCodec,
                            credentialCrypto
                        ).encode(candidate, configurationGeneration),
                        state = ProviderConfigRevisionState.PENDING,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                check(providerConfigRevisionDao.claimForSync(candidate.id, nextRevision, now) == 1) {
                    "Pending provider edit could not be claimed for synchronization."
                }
                stagedRevision = nextRevision
                nextRevision
            }
        } catch (cancelled: CancellationException) {
            // Cancel pressed just as the edit was being staged.
            if (ProviderSetupCancelledException.isCausedBy(cancelled)) {
                stagedRevision?.let { rejectProviderEdit(candidate.id, it, EDIT_CANCELLED_REASON) }
            }
            throw cancelled
        }
        return PendingProviderEdit(revision, candidate, secureCandidate).also { pendingEdit ->
            // If the process dies during the foreground sync, WorkManager retains this delayed
            // hand-off and resumes the staged candidate rather than the committed configuration.
            scheduleProviderEditRecovery(pendingEdit, immediate = false)
        }
    }

    private fun invalidInput(issue: ProviderInputIssue): Result.Error = invalidInput(ProviderInputError(issue))

    private fun invalidInput(error: ProviderInputError): Result.Error =
        Result.Error(error.englishMessage, error.toException())

    /** Runs a candidate configuration without exposing it through the committed provider row. */
    private suspend fun syncInitialOnboarding(
        target: InitialOnboardingTarget,
        onProgress: ((ProviderSetupProgress) -> Unit)?,
        trackInitialLiveOnboarding: Boolean = false
    ): Result<Unit> {
        val syncProgress: ((String) -> Unit)? = onProgress?.let { report ->
            { message: String -> report(ProviderSetupProgress.Sync(message)) }
        }
        return try {
        val pendingEdit = target.pendingEdit
        if (pendingEdit == null) {
            syncManager.sync(
                providerId = target.providerData.id,
                force = false,
                onProgress = syncProgress,
                trackInitialLiveOnboarding = trackInitialLiveOnboarding,
                bootstrap = true
            )
        } else {
            // Heartbeat the revision so background recovery does not mistake a long foreground
            // edit sync for an abandoned one and start a duplicate forced sync.
            try {
                withProviderConfigRevisionHeartbeat(
                    providerConfigRevisionDao,
                    pendingEdit.candidate.id,
                    pendingEdit.revision
                ) {
                    syncManager.syncWithProviderOverride(
                        providerId = target.providerData.id,
                        // A staged edit must validate and publish the replacement catalog even when the
                        // committed provider's cache is still fresh. Otherwise a successful edit can
                        // finish without invoking the promotion callback and remain forever pending.
                        force = true,
                        onProgress = syncProgress,
                        trackInitialLiveOnboarding = trackInitialLiveOnboarding,
                        providerOverride = pendingEdit.candidate,
                        afterCatalogApply = { promoteProviderEdit(pendingEdit) }
                    )
                }
            } finally {
                // Whatever the sync did, a committed edit that turned sections off owes a purge.
                applyCommittedSectionTransition(pendingEdit)
            }
        }
    } catch (error: kotlinx.coroutines.CancellationException) {
        target.pendingEdit?.let { pendingEdit ->
            // The user's Cancel drops the edit. Any other cancellation (screen teardown, a
            // stopped process) leaves it for background recovery.
            if (ProviderSetupCancelledException.isCausedBy(error)) {
                rejectProviderEdit(pendingEdit.candidate.id, pendingEdit.revision, EDIT_CANCELLED_REASON)
            } else {
                withContext(NonCancellable) {
                    providerConfigRevisionDao.releaseForRetry(
                        pendingEdit.candidate.id,
                        pendingEdit.revision,
                        System.currentTimeMillis()
                    )
                }
            }
        }
        // An explicit user Cancel on a brand-new provider discards the half-onboarded row, which
        // never became active. Incidental cancellation (screen teardown) keeps it for a retry,
        // and an edit never reaches here with a null pendingEdit.
        if (target.pendingEdit == null && ProviderSetupCancelledException.isCausedBy(error)) {
            withContext(NonCancellable) {
                try {
                    val row = providerDao.getById(target.providerData.id)
                    if (row != null && !row.isActive) {
                        val outcome = deleteProvider(target.providerData.id)
                        if (!outcome.isSuccess) {
                            logger.warning("Discarding cancelled provider setup did not complete")
                        }
                    }
                } catch (e: Exception) {
                    logger.warning("Discarding cancelled provider setup failed: ${e::class.java.simpleName}")
                }
            }
        }
        throw error
        }
    }

    /**
     * Deletes the data of sections an edit turned off, once the edit's configuration is really
     * committed. Cancels the section's work and marks its index jobs first (see
     * [ProviderSectionTransitions]); a rolled-back or superseded edit purges nothing.
     */
    private suspend fun applyCommittedSectionTransition(pendingEdit: PendingProviderEdit) {
        val transition = pendingEdit.sectionTransition ?: return
        val transitions = sectionTransitions ?: return
        withContext(NonCancellable) {
            try {
                val committed = providerConfigRevisionDao.getState(
                    pendingEdit.candidate.id,
                    pendingEdit.revision
                ) == ProviderConfigRevisionState.COMMITTED
                if (committed) transitions.apply(pendingEdit.candidate.id, transition.old, transition.new)
            } catch (e: Exception) {
                logger.warning("Purging sections turned off by an edit failed: ${e::class.java.simpleName}")
            }
        }
    }

    private suspend fun persistTypedSnapshot(
        providerId: Long,
        provider: Provider,
        currentGeneration: Long?
    ) {
        val configuration = provider.toTypedConfiguration()
        val currentConfiguration = providerSnapshotDao.getConfig(providerId)?.let { stored ->
            runCatching { providerConfigurationCodec.decode(stored.type, stored.encryptedConfigJson) }.getOrNull()
        }
        val generation = when {
            currentGeneration == null -> maxOf(1L, provider.stalkerConfigurationGeneration)
            currentConfiguration == configuration -> currentGeneration
            else -> currentGeneration + 1L
        }
        if (currentGeneration == null || currentConfiguration != configuration) {
            val committed = providerSnapshotDao.commitConfiguration(
                ProviderConfigEntity(
                    providerId = providerId,
                    type = provider.type,
                    schemaVersion = configuration.schemaVersion,
                    configurationGeneration = generation,
                    identityKey = providerConfigurationCodec.identityKey(configuration),
                    encryptedConfigJson = providerConfigurationCodec.encode(configuration),
                    guideSourcePolicy = configuration.guidePolicy(),
                    channelLogoSourcePolicy = configuration.logoPolicy(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            check(committed) { "Provider configuration generation was superseded" }
        }
        val runtime = provider.toAccountRuntime()
        providerSnapshotDao.upsertRuntime(
            ProviderAccountRuntimeEntity(
                providerId = providerId,
                maxConnections = runtime.maxConnections,
                expirationDate = runtime.expirationDate,
                apiVersion = runtime.apiVersion,
                allowedOutputFormatsJson = gson.toJson(runtime.allowedOutputFormats),
                catalogLayout = runtime.catalogLayout,
                catalogLayoutDetectionVersion = runtime.catalogLayoutDetectionVersion,
                observedAt = runtime.observedAt,
                serverTimezone = runtime.serverTimezone
            )
        )
    }

    private suspend fun insertConfiguredProvider(provider: Provider): Long =
        transactionRunner.inTransaction {
            val providerId = providerDao.insert(provider.toEntity())
            persistTypedSnapshot(providerId, provider, currentGeneration = null)
            providerId
        }

    private suspend fun findProviderByConfigurationIdentity(
        configuration: ProviderConfiguration
    ): ProviderEntity? = providerSnapshotDao
        .findProviderIdByIdentityKey(providerConfigurationCodec.identityKey(configuration))
        ?.let { providerDao.getById(it) }

    /** A value the add form left at its [default] keeps the [saved] one. */
    private fun <T : Any> T.orSaved(default: T, saved: T?): T = if (this == default) saved ?: this else this

    private suspend fun loadLegacyProvider(providerId: Long): Provider? =
        providerCapabilityResolver.snapshot(providerId)?.toLegacyProvider()

    /** The saved provider for settings and identity; its password is blank when it is unreadable. */
    private suspend fun loadProviderMetadata(providerId: Long): Provider? =
        providerCapabilityResolver.metadataSnapshot(providerId)?.toLegacyProvider()

    private suspend fun restoreStalkerEditIfStillPending(
        existingProvider: Provider?,
        pendingEdit: PendingProviderEdit?,
        previousPortalState: StalkerPortalStateEntity?
    ): Boolean {
        if (existingProvider == null || pendingEdit == null) return false
        return withContext(NonCancellable) {
            transactionRunner.inTransaction {
                // Read and restore in one Room transaction so a newer edit cannot be
                // overwritten by cleanup from an older cancelled/erroring edit.
                val state = providerConfigRevisionDao.getState(
                    pendingEdit.candidate.id,
                    pendingEdit.revision
                )
                val isCurrentUncommitted = state in setOf(
                    ProviderConfigRevisionState.PENDING,
                    ProviderConfigRevisionState.SYNCING,
                    ProviderConfigRevisionState.FAILED,
                    // Rejected just now (cancelled or definitively refused), not replaced by a
                    // newer edit: that is what the latest-revision check below rules out.
                    ProviderConfigRevisionState.SUPERSEDED
                ) && providerConfigRevisionDao.latestRevision(pendingEdit.candidate.id) == pendingEdit.revision
                if (!isCurrentUncommitted) return@inTransaction false
                providerDao.update(existingProvider.toEntity())
                stalkerPortalStateStore.restore(existingProvider.id, previousPortalState)
                true
            }
        }
    }

    /**
     * Called while the catalog transaction is open. A stale revision is
     * rejected before it can replace the provider row, making a late sync completion harmless.
     */
    private suspend fun promoteProviderEdit(pendingEdit: PendingProviderEdit) {
        val now = System.currentTimeMillis()
        val previousProvider = loadProviderMetadata(pendingEdit.candidate.id)
        check(
            providerConfigRevisionDao.markCommitted(
                pendingEdit.candidate.id,
                pendingEdit.revision,
                now
            ) == 1
        ) { "Provider edit ${pendingEdit.revision} was superseded before catalog commit." }
        persistTypedSnapshot(
            pendingEdit.candidate.id,
            pendingEdit.candidate,
            providerSnapshotDao.getConfig(pendingEdit.candidate.id)?.configurationGeneration
        )
        providerDao.update(
            pendingEdit.secureCandidate.copy(
                // Editing a provider changes its settings, not which source the user is watching.
                isActive = previousProvider?.isActive == true,
                status = ProviderStatus.PARTIAL,
                lastSyncedAt = now
            )
        )
        // Runs before the post-sync live-order reconciliation, so it sees the migrated orders.
        val promotedProvider = loadProviderMetadata(pendingEdit.candidate.id)
        migrateLiveOrderIdentity(previousProvider, promotedProvider)
        // Still inside the catalog transaction: only record what changed. The purge runs after the
        // transaction (and the edit sync) are done, see [syncInitialOnboarding].
        pendingEdit.sectionTransition = promotedProvider?.let {
            SectionTransition(previousProvider?.contentPolicy(), it.contentPolicy())
        }
    }

    private suspend fun handleInitialOnboardingSync(
        providerData: Provider,
        syncResult: Result<Unit>,
        syncFailurePrefix: String,
        pendingEdit: PendingProviderEdit? = null
    ): Result<Provider> {
        return when (syncResult) {
        is Result.Success -> {
            if (
                pendingEdit != null &&
                providerConfigRevisionDao.getState(providerData.id, pendingEdit.revision) != ProviderConfigRevisionState.COMMITTED
            ) {
                providerConfigRevisionDao.markFailed(
                    providerData.id,
                    pendingEdit.revision,
                    "Initial sync completed without committing catalog content.",
                    System.currentTimeMillis()
                )
                scheduleProviderEditRecovery(pendingEdit)
                val message = "$syncFailurePrefix: Sync did not finish with any committed content."
                return Result.error(
                    message,
                    ProviderSavedWithSyncErrorException(
                        provider = providerData.copy(status = ProviderStatus.PARTIAL, isActive = false),
                        message = message
                    )
                )
            }
            val finalStatus = if (syncManager.currentSyncState(providerData.id) is SyncState.Partial) {
                ProviderStatus.PARTIAL
            } else {
                ProviderStatus.ACTIVE
            }
                if (!hasUsableLiveCatalogForActivation(
                    providerData.id,
                    providerData.type,
                    channelDao,
                    categoryDao,
                    syncMetadataRepository
                )) {
                updateProviderSyncStatus(
                    providerData.id,
                    ProviderStatus.PARTIAL,
                    lastSyncedAt = System.currentTimeMillis(),
                    isActive = false
                )
                syncManager.scheduleProviderSyncResume(
                    providerData.id,
                    providerData.stalkerConfigurationGeneration.takeIf {
                        providerData.type == ProviderType.STALKER_PORTAL
                    }
                )
                val message = "$syncFailurePrefix: Sync did not finish with any committed content."
                Result.error(
                    message,
                    ProviderSavedWithSyncErrorException(
                        provider = providerData.copy(status = ProviderStatus.PARTIAL, isActive = false),
                        message = message
                    )
                )
            } else {
                // Policy: an added or edited provider only becomes active when nothing else is. An
                // existing active provider and live source (possibly a combined profile) stay as
                // they are.
                val wasActive = pendingEdit != null && providerDao.getById(providerData.id)?.isActive == true
                val activate = wasActive || !hasOtherActiveProvider(providerData.id)
                if (activate) {
                    providerDao.setActive(providerData.id)
                    if (!wasActive) followAutomaticActivation(providerData.id)
                }
                updateProviderSyncStatus(
                    providerData.id,
                    finalStatus,
                    lastSyncedAt = System.currentTimeMillis()
                )
                maybeScheduleBackgroundEpgSync(providerData.id)
                Result.success(providerData.copy(status = finalStatus, isActive = activate))
            }
        }
        is Result.Error -> {
            if (pendingEdit != null) {
                val state = providerConfigRevisionDao.getState(providerData.id, pendingEdit.revision)
                if (state != ProviderConfigRevisionState.COMMITTED) {
                    if (ProviderEditFailureClassifier.isDefinitive(syncResult.exception)) {
                        // Rejected credentials or a malformed configuration cannot succeed on
                        // retry. Retire the edit so background work neither repeats the failed
                        // login nor keeps blocking refresh of the committed configuration.
                        providerConfigRevisionDao.markRejected(
                            providerData.id,
                            pendingEdit.revision,
                            syncResult.message,
                            System.currentTimeMillis()
                        )
                    } else {
                        providerConfigRevisionDao.markFailed(
                            providerData.id,
                            pendingEdit.revision,
                            syncResult.message,
                            System.currentTimeMillis()
                        )
                        scheduleProviderEditRecovery(pendingEdit)
                    }
                    val message = "$syncFailurePrefix: ${syncResult.message}"
                    return Result.error(
                        message,
                        ProviderSavedWithSyncErrorException(
                            provider = providerData.copy(status = ProviderStatus.PARTIAL, isActive = false),
                            message = message,
                            cause = syncResult.exception ?: Exception(syncResult.message)
                        )
                    )
                }
            }
            // A committed edit keeps its provider as it was: active or not.
            val staysActive = pendingEdit != null && providerDao.getById(providerData.id)?.isActive == true
            updateProviderSyncStatus(
                providerData.id,
                ProviderStatus.PARTIAL,
                isActive = staysActive
            )
            syncManager.scheduleProviderSyncResume(providerData.id)
            val message = "$syncFailurePrefix: ${syncResult.message}"
            Result.error(
                message,
                ProviderSavedWithSyncErrorException(
                    provider = providerData.copy(status = ProviderStatus.PARTIAL, isActive = staysActive),
                    message = message,
                    // A cause marks a failed sync, not one that only continues later.
                    cause = syncResult.exception ?: Exception(syncResult.message)
                )
            )
        }
        is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    /** Retires a staged edit for good and removes the background work that would apply it. */
    private suspend fun rejectProviderEdit(providerId: Long, revision: Long, reason: String) {
        withContext(NonCancellable) {
            providerConfigRevisionDao.markRejected(providerId, revision, reason, System.currentTimeMillis())
            runCatching {
                ProviderSyncWorker.cancelProviderConfigRevision(appContext, providerId, revision)
            }.onFailure { error ->
                logger.warning("Failed to cancel provider edit recovery: ${error.message}")
            }
        }
    }

    private fun scheduleProviderEditRecovery(
        pendingEdit: PendingProviderEdit,
        immediate: Boolean = true
    ) {
        runCatching {
            ProviderSyncWorker.enqueueProviderConfigRevision(
                appContext,
                pendingEdit.candidate.id,
                pendingEdit.revision,
                immediate = immediate
            )
        }.onFailure { error ->
            logger.warning("Failed to schedule pending provider edit recovery: ${error.message}")
        }
    }

    /**
     * Delegates to [SyncManager] — the single source of truth for the full sync pipeline.
     */
    override suspend fun refreshProviderData(
        providerId: Long,
        force: Boolean,
        epgSyncModeOverride: ProviderEpgSyncMode?,
        onProgress: ((String) -> Unit)?
    ): Result<Unit> {
        if (force && providerDao.getById(providerId)?.type == ProviderType.STALKER_PORTAL) {
            stalkerPortalStateStore.invalidateCapabilities(providerId)
            providerSnapshotDao.invalidateCatalogLayoutDetection(providerId)
        }
        syncManager.allowManualRequests(providerId)
        syncManager.requestAccountCheck(providerId)
        var syncResult: Result<Unit>? = null
        val disposition = providerWorkflowRunner.execute(
            providerId = providerId,
            phase = ProviderWorkflowPhase.PRIMARY_CATALOG,
            reason = ProviderWorkflowReason.MANUAL,
            force = force,
            supersede = force,
            priority = MANUAL_REFRESH_PRIORITY
        ) {
            val result = syncManager.sync(
                providerId,
                force = force,
                epgSyncModeOverride = epgSyncModeOverride,
                onProgress = onProgress
            )
            syncResult = result
            when (result) {
                is Result.Success -> {
                    finalizeSuccessfulManualSync(providerId)
                    ProviderWorkflowOutcome.Success(
                        partial = syncManager.currentSyncState(providerId) is SyncState.Partial
                    )
                }
                is Result.Error -> {
                    transactionRunner.inTransaction {
                        providerWorkflowCommitFence.assertCanCommit(providerId)
                        updateProviderSyncStatus(providerId, ProviderStatus.ERROR)
                    }
                    ProviderWorkflowOutcome.Failure(
                        code = "MANUAL_PROVIDER_SYNC",
                        message = result.message,
                        cause = result.exception
                    )
                }
                is Result.Loading -> ProviderWorkflowOutcome.Failure(
                    code = "MANUAL_PROVIDER_SYNC_LOADING",
                    message = "Provider refresh did not reach a terminal state.",
                    retryable = true
                )
            }
        }

        if (disposition == ProviderWorkflowDisposition.BUSY) {
            return Result.error("Provider refresh is already in progress.")
        }
        if (disposition == ProviderWorkflowDisposition.SUPERSEDED) {
            return Result.error("Provider refresh was superseded by a newer request.")
        }
        val terminalResult = syncResult ?: return when (disposition) {
            ProviderWorkflowDisposition.RETRY ->
                Result.error("Provider refresh was interrupted and will need to be retried.")
            ProviderWorkflowDisposition.FAILED ->
                Result.error("Provider refresh failed before synchronization started.")
            else -> Result.error("Provider refresh did not produce a result.")
        }

        return when (terminalResult) {
            is Result.Success -> {
                if (disposition == ProviderWorkflowDisposition.SUCCEEDED &&
                    syncManager.currentSyncState(providerId) !is SyncState.Partial
                ) {
                    runSuspendCatching { reconcileLiveChannelOrders(providerId) }
                        .onFailure { error ->
                            logger.warning("Live ordering refresh reconciliation failed for provider $providerId: ${error::class.java.simpleName}")
                        }
                }
                terminalResult
            }
            is Result.Error -> terminalResult
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    /**
     * Reconcile only after the full sync committed and reported no partial sections. Read the raw
     * Room catalog so categories and channels hidden by parental controls keep their saved slots.
     */
    override suspend fun reconcileLiveOrderingAfterRefresh(providerId: Long) = reconcileLiveChannelOrders(providerId)

    private suspend fun reconcileLiveChannelOrders(providerId: Long) {
        val provider = loadProviderMetadata(providerId) ?: return
        val categories = categoryDao.getByProviderAndTypeSync(providerId, ContentType.LIVE.name)
        val channels = channelDao.getByProviderSync(providerId)
        val secondaryMembers = secondaryMemberIdsByCategory(providerId)
        fun keys(rows: List<ChannelEntity>): List<String> = rows.asSequence()
            .mapNotNull { row -> row.streamId.takeIf { it != 0L }?.let { "stream:$it" } }
            .distinct()
            .toList()

        val allCategory = Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "", type = ContentType.LIVE)
        val sourceKey = liveChannelOrderScope(provider, allCategory).sourceKey
        val completeMembership = linkedMapOf(
            liveChannelOrderScope(provider, allCategory).categoryKey to keys(channels)
        )
        categories.forEach { category ->
            val orderCategory = Category(id = category.categoryId, name = category.name, type = ContentType.LIVE)
            completeMembership[liveChannelOrderScope(provider, orderCategory).categoryKey] =
                keys(channels.filter { it.isMemberOf(category.categoryId, secondaryMembers) })
        }
        liveChannelOrderRepository.reconcileCompleteCatalog(sourceKey, completeMembership)
        reconcileCombinedLiveChannelOrders(providerId)
    }

    /** Channel ids per category for channels listed under it as a secondary M3U group. */
    private suspend fun secondaryMemberIdsByCategory(providerId: Long): Map<Long, Set<Long>> =
        channelDao.getSecondaryMembershipsSync(providerId)
            .groupBy({ it.categoryId }, { it.channelId })
            .mapValues { it.value.toSet() }

    private fun ChannelEntity.isMemberOf(categoryId: Long, secondaryMembers: Map<Long, Set<Long>>): Boolean =
        this.categoryId == categoryId || id in secondaryMembers[categoryId].orEmpty()

    /** Combined scopes are reconciled from raw member catalogs, retaining hidden categories. */
    private suspend fun reconcileCombinedLiveChannelOrders(changedProviderId: Long) {
        val profiles = combinedProfileDao ?: return
        val membersDao = combinedMemberDao ?: return
        profiles.getAll().first().forEach { profile ->
            val members = membersDao.getForProfileSync(profile.id).filter { it.enabled }
            if (members.none { it.providerId == changedProviderId } || members.any { member ->
                    member.providerId != changedProviderId && when (syncManager.currentSyncState(member.providerId)) {
                        is SyncState.Syncing, is SyncState.Partial, is SyncState.Error -> true
                        else -> false
                    }
                }) return@forEach
            val membership = linkedMapOf<String, MutableList<String>>()
            val all = membership.getOrPut("live:all") { mutableListOf() }
            val composedNames = mutableMapOf<Pair<Long, Long>, String>()
            val categoryChannelKeys = mutableMapOf<Pair<Long, Long>, List<String>>()
            val identities = mutableMapOf<Long, String>()
            for (member in members) {
                val provider = loadProviderMetadata(member.providerId) ?: return@forEach
                val identity = com.streamvault.domain.policy.liveProviderOrderIdentity(provider)
                val rows = channelDao.getByProviderSync(member.providerId)
                val secondaryMembers = secondaryMemberIdsByCategory(member.providerId)
                fun keys(channels: List<ChannelEntity>) = channels.mapNotNull { channel ->
                    channel.streamId.takeIf { it != 0L }?.let { "$identity|stream:$it" }
                }
                all += keys(rows)
                identities[member.providerId] = identity
                categoryDao.getByProviderAndTypeSync(member.providerId, ContentType.LIVE.name).forEach { category ->
                    val source = member.providerId to category.categoryId
                    // Same name as the list uses: the raw name would look like a removed category and clear its order.
                    composedNames[source] = CombinedCategoryIdentity.effectiveName(
                        profile.mergeLiveCategories, member.providerName, category.name
                    )
                    categoryChannelKeys[source] = keys(rows.filter { it.isMemberOf(category.categoryId, secondaryMembers) })
                }
            }
            // Same-named categories of a split source each have their own order; merged ones share it.
            val memberKeys = if (profile.mergeLiveCategories) emptyMap() else {
                com.streamvault.domain.policy.combinedCategoryMemberOrderKeys(composedNames, identities)
            }
            // Before the reconcile: it would drop the other categories' channels from the order under the name.
            liveChannelOrderRepository.settleCategoryScopes("combined:${profile.identityKey}",
                memberKeys.mapValues { it.value.values })
            val ownKeys = memberKeys.values.filter { it.size > 1 }.flatMap { it.entries }.associate { it.toPair() }
            categoryChannelKeys.forEach { (source, channelKeys) ->
                val key = ownKeys[source]
                    ?: com.streamvault.domain.policy.combinedCategoryOrderKey(composedNames.getValue(source))
                membership.getOrPut(key) { mutableListOf() } += channelKeys
            }
            liveChannelOrderRepository.reconcileCompleteCatalog("combined:${profile.identityKey}",
                membership.mapValues { it.value.distinct() })
        }
    }

    private suspend fun finalizeSuccessfulManualSync(providerId: Long) {
        var shouldResume = false
        var shouldScheduleEpg = false
        var newlyActivated = false
        transactionRunner.inTransaction {
            providerWorkflowCommitFence.assertCanCommit(providerId)
            val finalStatus = if (syncManager.currentSyncState(providerId) is SyncState.Partial) {
                ProviderStatus.PARTIAL
            } else {
                ProviderStatus.ACTIVE
            }
            val provider = providerDao.getById(providerId)
            if (
                provider != null &&
                !hasUsableLiveCatalogForActivation(
                    providerId,
                    provider.type,
                    channelDao,
                    categoryDao,
                    syncMetadataRepository
                )
            ) {
                updateProviderSyncStatus(
                    providerId,
                    ProviderStatus.PARTIAL,
                    lastSyncedAt = System.currentTimeMillis(),
                    isActive = false
                )
                shouldResume = true
            } else {
                // A manual sync only finishes a provider's setup (inactive PARTIAL providers are
                // resumed this way); it must not steal the active slot from another provider.
                val wasActive = provider?.isActive == true
                val activate = provider != null && !wasActive && !hasOtherActiveProvider(providerId)
                if (activate) {
                    providerDao.setActive(providerId)
                    newlyActivated = true
                }
                updateProviderSyncStatus(
                    providerId,
                    finalStatus,
                    lastSyncedAt = System.currentTimeMillis(),
                    isActive = wasActive || activate
                )
                shouldScheduleEpg = true
            }
        }
        if (newlyActivated) {
            followAutomaticActivation(providerId)
        }
        if (shouldResume) {
            syncManager.scheduleProviderSyncResume(providerId)
        } else if (shouldScheduleEpg) {
            maybeScheduleBackgroundEpgSync(providerId)
        }
    }

    override suspend fun getProgramsForLiveStream(
        providerId: Long,
        streamId: Long,
        epgChannelId: String?,
        limit: Int
    ): Result<List<Program>> {
        val providerEntity = try {
            loadLegacyProvider(providerId)
        } catch (error: CredentialDecryptionException) {
            return Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
        }
            ?: return Result.error("Provider $providerId not found")
        if (!allowsOnDemandGuide(providerEntity)) {
            return Result.error("On-demand guide lookup is disabled for this provider.")
        }
        val guide = try {
            when (val resolution = resolveGuideCapability(providerId)) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError -> return Result.error(resolution.reason)
                is CapabilityResolution.Restricted -> return Result.error(resolution.reason)
                is CapabilityResolution.Unsupported -> return Result.error(resolution.reason)
            }
        } catch (error: CredentialDecryptionException) {
            return Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
        }
        val result = fetchProgramsForLiveStream(
            providerId = providerId,
            streamId = streamId,
            epgChannelId = epgChannelId,
            limit = limit,
            guide = guide,
            shortEpgOnly = providerEntity.type == ProviderType.STALKER_PORTAL
        )
        if (result is Result.Success && result.data.isNotEmpty() && providerEntity.type.cachesOnDemandGuide()) {
            // A few on-demand rows are a stopgap, not a guide import: leave the EPG sync
            // timestamps alone so the scheduled full guide download is not skipped as fresh.
            cacheProgramsForChannel(providerId, result.data)
        }
        return result.withGuideTimeShift(preferencesRepository.getEpgTimeShiftMinutes(providerId))
    }

    override suspend fun getProgramsForLiveStreams(
        providerId: Long,
        requests: List<LiveStreamProgramRequest>,
        limit: Int
    ): Map<LiveStreamProgramRequest, Result<List<Program>>> {
        val normalizedRequests = requests
            .filter { it.streamId > 0L }
            .distinct()
        if (normalizedRequests.isEmpty()) {
            return emptyMap()
        }

        val providerEntity = try {
            loadLegacyProvider(providerId)
        } catch (error: CredentialDecryptionException) {
            return normalizedRequests.associateWith {
                Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
            }
        }
            ?: return normalizedRequests.associateWith { Result.error("Provider $providerId not found") }
        if (!allowsOnDemandGuide(providerEntity)) {
            return normalizedRequests.associateWith {
                Result.error("On-demand guide lookup is disabled for this provider.")
            }
        }

        val guide = try {
            when (val resolution = resolveGuideCapability(providerId)) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError -> return normalizedRequests.associateWith { Result.error(resolution.reason) }
                is CapabilityResolution.Restricted -> return normalizedRequests.associateWith { Result.error(resolution.reason) }
                is CapabilityResolution.Unsupported -> return normalizedRequests.associateWith { Result.error(resolution.reason) }
            }
        } catch (error: CredentialDecryptionException) {
            return normalizedRequests.associateWith {
                Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
            }
        }
        return coroutineScope {
            val requestDispatcher = Dispatchers.IO.limitedParallelism(XTREAM_GUIDE_BATCH_CONCURRENCY)
            normalizedRequests
                .map { request ->
                    async(requestDispatcher) {
                        request to fetchProgramsForLiveStream(
                            providerId = providerId,
                            streamId = request.streamId,
                            epgChannelId = request.epgChannelId,
                            limit = limit,
                            guide = guide,
                            shortEpgOnly = providerEntity.type == ProviderType.STALKER_PORTAL
                        )
                    }
                }
                .awaitAll()
                .also { results ->
                    val cachedPrograms = results
                        .mapNotNull { (_, result) -> (result as? Result.Success)?.data }
                        .flatten()
                    if (cachedPrograms.isNotEmpty() && providerEntity.type.cachesOnDemandGuide()) {
                        // Stopgap rows only; see getProgramsForLiveStream.
                        cacheProgramsForChannels(providerId, cachedPrograms)
                    }
                }
                .let { results ->
                    val shiftMinutes = preferencesRepository.getEpgTimeShiftMinutes(providerId)
                    results.associate { (request, result) -> request to result.withGuideTimeShift(shiftMinutes) }
                }
        }
    }

    override suspend fun buildCatchUpUrl(providerId: Long, streamId: Long, start: Long, end: Long): String? {
        return buildCatchUpUrls(providerId, streamId, start, end).firstOrNull()
    }

    override suspend fun buildCatchUpUrls(providerId: Long, streamId: Long, start: Long, end: Long): List<String> {
        val providerEntity = providerDao.getById(providerId) ?: return emptyList()
        val channel = channelDao.getById(streamId)
        val resolvedStreamId = channel?.streamId?.takeIf { it > 0 } ?: streamId
        val capabilitySet = when (val resolution = providerCapabilityResolver.resolve(providerId)) {
            is CapabilityResolution.Available -> resolution.capability
            else -> return emptyList()
        }
        val catchUp = when (val resolution = capabilitySet.catchUp()) {
            is CapabilityResolution.Available -> resolution.capability
            else -> return emptyList()
        }
        return catchUp.buildCatchUpUrls(
            CatchUpRequest(
                streamId = resolvedStreamId,
                start = start,
                end = end,
                sourceStreamUrl = channel?.streamUrl,
                sourceCatchUpTemplate = channel?.catchUpSource,
                sourceCatchUpType = channel?.catchUpType,
                catchUpCorrectionSeconds = channel?.catchUpCorrectionSeconds ?: 0,
                fallbackCatchUpTemplate = preferencesRepository.m3uCatchUpQueryFormat.first(),
                portalGuideStart = if (providerEntity.type == ProviderType.STALKER_PORTAL) {
                    portalGuideStart(providerId, streamId, start)
                } else {
                    null
                }
            )
        )
    }

    /**
     * Undoes the guide time shift for a programme from the portal's own guide, so that the portal
     * finds it in its archive list. Times from an added guide source are left as shown.
     */
    private suspend fun portalGuideStart(providerId: Long, channelId: Long, start: Long): Long? {
        val shiftMinutes = preferencesRepository.getEpgTimeShiftMinutes(providerId)
        if (shiftMinutes == 0 || channelDao.hasExternalGuide(providerId, channelId)) return null
        return start - shiftMinutes * 60L
    }

    suspend fun createXtreamProvider(
        providerId: Long,
        serverUrl: String,
        username: String,
        password: String,
        allowedOutputFormats: List<String> = emptyList(),
        httpUserAgent: String = "",
        httpHeaders: String = ""
    ): XtreamProvider {
        val snapshot = ProviderSnapshot(
            provider = StableProvider(providerId, "Xtream", ProviderType.XTREAM_CODES),
            configuration = XtreamConfig(
                serverUrl = serverUrl,
                username = username,
                password = password,
                httpUserAgent = httpUserAgent,
                httpHeaders = httpHeaders
            ),
            configurationGeneration = 1L,
            accountRuntime = ProviderAccountRuntime(allowedOutputFormats = allowedOutputFormats)
        )
        return when (val resolution = typedProviderClientFactory.xtream(snapshot)) {
            is CapabilityResolution.Available -> resolution.capability
            is CapabilityResolution.ConfigurationError -> throw IllegalArgumentException(resolution.reason)
            is CapabilityResolution.Restricted -> throw IllegalArgumentException(resolution.reason)
            is CapabilityResolution.Unsupported -> throw IllegalArgumentException(resolution.reason)
        }
    }

    /**
     * Settings edit a redacted public projection. Do not turn those non-secret edits into a
     * credential deletion; explicit setup/password changes still pass a nonblank value through.
     */
    private fun Provider.withPersistedCredential(
        currentConfiguration: ProviderConfiguration?
    ): Provider {
        if (password.isNotBlank()) return this
        val existingPassword = when (currentConfiguration) {
            is XtreamConfig -> currentConfiguration.password
            is StalkerConfig -> currentConfiguration.password
            is JellyfinConfig -> currentConfiguration.credential
            is M3uConfig, null -> ""
        }
        return if (existingPassword.isBlank()) this else copy(password = existingPassword)
    }

    private suspend fun resolveGuideCapability(providerId: Long): CapabilityResolution<GuideSource> =
        when (val providerResolution = providerCapabilityResolver.resolve(providerId)) {
            is CapabilityResolution.Available -> providerResolution.capability.guide()
            is CapabilityResolution.ConfigurationError -> providerResolution
            is CapabilityResolution.Restricted -> providerResolution
            is CapabilityResolution.Unsupported -> providerResolution
        }

    private suspend fun fetchProgramsForLiveStream(
        providerId: Long,
        streamId: Long,
        epgChannelId: String?,
        limit: Int,
        guide: GuideSource,
        shortEpgOnly: Boolean = false
    ): Result<List<Program>> {
        if (providerId <= 0L || streamId <= 0L) {
            return Result.error("Live stream context is unavailable.")
        }
        val request = GuideRequest(
            streamId = streamId,
            epgChannelId = epgChannelId,
            limit = limit.coerceAtLeast(1)
        )
        val shortResult = guide.getShortEpg(request)
        val shortPrograms = (shortResult as? Result.Success)?.data
            ?.sortedBy(Program::startTime)
            .orEmpty()
        if (shortPrograms.isNotEmpty()) {
            return Result.success(
                normalizeXtreamPrograms(providerId, epgChannelId ?: streamId.toString(), shortPrograms)
            )
        }
        if (shortEpgOnly) {
            return when (shortResult) {
                is Result.Success -> Result.success(emptyList())
                is Result.Error -> Result.error(shortResult.message, shortResult.exception)
                is Result.Loading -> Result.error("Unexpected loading state")
            }
        }
        return when (val fullResult = guide.getEpg(request)) {
            is Result.Success -> Result.success(
                normalizeXtreamPrograms(
                    providerId,
                    epgChannelId ?: streamId.toString(),
                    fullResult.data.sortedBy(Program::startTime)
                )
            )
            is Result.Error -> {
                val shortError = shortResult as? Result.Error
                Result.error(
                    listOfNotNull(shortError?.message, fullResult.message)
                        .filter(String::isNotBlank)
                        .distinct()
                        .joinToString(" / ")
                        .ifBlank { "Failed to load on-demand guide" },
                    fullResult.exception ?: shortError?.exception
                )
            }
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    private suspend fun fetchXtreamProgramsForLiveStream(
        providerId: Long,
        streamId: Long,
        epgChannelId: String?,
        limit: Int,
        xtreamProvider: XtreamProvider
    ): Result<List<Program>> {
        if (providerId <= 0L || streamId <= 0L) {
            return Result.error("Live stream context is unavailable.")
        }

        val shortProgramsResult = xtreamProvider.getShortEpg(
            channelId = streamId.toString(),
            limit = limit.coerceAtLeast(1)
        )
        val shortPrograms = (shortProgramsResult as? Result.Success)?.data
            ?.sortedBy { it.startTime }
            .orEmpty()
        if (shortPrograms.isNotEmpty()) {
            return Result.success(
                normalizeXtreamPrograms(
                    providerId = providerId,
                    channelId = epgChannelId ?: streamId.toString(),
                    programs = shortPrograms
                )
            )
        }

        return when (val fullProgramsResult = xtreamProvider.getEpg(streamId.toString())) {
            is Result.Success -> {
                val normalizedPrograms = normalizeXtreamPrograms(
                    providerId = providerId,
                    channelId = epgChannelId ?: streamId.toString(),
                    programs = fullProgramsResult.data.sortedBy { it.startTime }
                )
                Result.success(normalizedPrograms)
            }
            is Result.Error -> {
                val shortError = shortProgramsResult as? Result.Error
                val combinedMessage = listOfNotNull(
                    shortError?.message?.takeIf { it.isNotBlank() },
                    fullProgramsResult.message.takeIf { it.isNotBlank() }
                )
                    .distinct()
                    .joinToString(separator = " / ")
                    .ifBlank { "Failed to load on-demand guide" }
                Result.error(combinedMessage, fullProgramsResult.exception ?: shortError?.exception)
            }
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    private fun Provider.toSecureEntity(): ProviderEntity {
        val encryptedPassword = credentialCrypto.encryptIfNeeded(password)
        return copy(password = encryptedPassword).toEntity()
    }

    private suspend fun updateProviderSyncStatus(
        providerId: Long,
        status: ProviderStatus,
        lastSyncedAt: Long? = null,
        isActive: Boolean? = null
    ) {
        val current = providerDao.getById(providerId) ?: return
        val updated = current.copy(
            status = syncStatusKeepingAccountState(current.type, current.status, status),
            lastSyncedAt = lastSyncedAt ?: current.lastSyncedAt,
            isActive = isActive ?: current.isActive
        )
        providerDao.update(updated)
    }

    private suspend fun maybeScheduleBackgroundEpgSync(providerId: Long) {
        val provider = loadProviderMetadata(providerId) ?: return
        if (provider.epgSyncMode != ProviderEpgSyncMode.BACKGROUND || !provider.contentPolicy().guideEnabled) {
            return
        }
        // The previous implementation launched a coroutine that slept for 15s and then
        // scheduled the worker. That kept a coroutine alive (and held onto its captures)
        // even when the user immediately backed out of the screen. WorkManager's own
        // initialDelay is the right place for that wait — it's persisted, cancellable,
        // and doesn't pin any process state.
        syncManager.scheduleBackgroundEpgSync(providerId)
    }

    private fun normalizeXtreamPrograms(
        providerId: Long,
        channelId: String,
        programs: List<Program>
    ): List<Program> {
        return programs.map { program ->
            program.copy(
                providerId = providerId,
                channelId = channelId
            )
        }
    }

    /** An M3U "on demand" guide is read from the stored programmes, with channel offsets applied. */
    private fun ProviderType.cachesOnDemandGuide(): Boolean = this != ProviderType.M3U

    /**
     * The provider's guide time shift, for rows handed to the caller. Stored rows stay unshifted:
     * every read of them applies the shift itself.
     */
    private fun Result<List<Program>>.withGuideTimeShift(minutes: Int): Result<List<Program>> =
        if (this is Result.Success && minutes != 0) {
            Result.success(data.map { it.shiftedByMinutes(minutes) })
        } else {
            this
        }

    private suspend fun cacheProgramsForChannel(providerId: Long, programs: List<Program>) {
        cacheProgramsForChannels(providerId, programs)
    }

    /**
     * Saves on-demand rows only for channels that still have no current guide. A full guide import
     * can land while an on-demand request is in flight; its rows cover days, while on-demand rows
     * cover a few hours, so they must not replace it. The check and write share one transaction.
     */
    private suspend fun cacheProgramsForChannels(providerId: Long, programs: List<Program>) {
        if (programs.isEmpty()) return
        val programsByChannel = programs.groupBy { it.channelId }
        transactionRunner.inTransaction {
            val covered = chunkedQuery(programsByChannel.keys.toList()) { chunk ->
                programDao.getChannelIdsWithProgramsEndingAfter(providerId, chunk, System.currentTimeMillis())
            }.toHashSet()
            programsByChannel.forEach { (channelId, channelPrograms) ->
                if (channelId in covered) return@forEach
                programDao.deleteForChannel(providerId, channelId)
                programDao.insertAll(channelPrograms.map { it.toEntity().copy(providerId = providerId) })
            }
        }
    }

    private fun allowsOnDemandGuide(provider: Provider): Boolean {
        // guideEnabled is false for a DISABLED policy and whenever Live TV is switched off.
        if (!provider.contentPolicy().guideEnabled) return false
        return when (provider.guideSourcePolicy) {
            GuideSourcePolicy.AUTO,
            GuideSourcePolicy.PROVIDER_ONLY -> true
            GuideSourcePolicy.EXTERNAL_ONLY,
            GuideSourcePolicy.DISABLED -> provider.type != ProviderType.XTREAM_CODES && provider.type != ProviderType.STALKER_PORTAL
        }
    }
}

private fun Provider.toStalkerTransportGrant(): StalkerTransportGrant? {
    if (stalkerTransportMode != StalkerTransportMode.USER_ACCEPTED_HTTP &&
        stalkerTransportMode != StalkerTransportMode.USER_ACCEPTED_UNVERIFIED_HTTPS &&
        stalkerTransportMode != StalkerTransportMode.VERIFIED_HTTPS
    ) {
        return null
    }
    val origin = stalkerTransportOrigin.toStalkerOrigin()
        ?: serverUrl.toStalkerOrigin()
        ?: return null
    val pin = stalkerTlsSpkiSha256.takeIf(String::isNotBlank)
    if (stalkerTransportMode == StalkerTransportMode.USER_ACCEPTED_UNVERIFIED_HTTPS && pin == null) {
        return null
    }
    return StalkerTransportGrant(
        mode = stalkerTransportMode,
        origin = origin,
        spkiSha256 = pin,
        consentedAt = stalkerTransportConsentAt
    )
}

private fun String.toStalkerOrigin(): StalkerTransportOrigin? {
    val uri = runCatching { URI(trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
    val host = uri.host?.lowercase()?.takeIf(String::isNotBlank) ?: return null
    val port = when {
        uri.port != -1 -> uri.port
        scheme == "https" -> 443
        else -> 80
    }
    return StalkerTransportOrigin(scheme, host, port)
}

private fun StalkerTransportOrigin.toPersistenceValue(): String =
    authority

private fun Throwable?.isNonTlsTransportFailure(): Boolean {
    val chain = generateSequence(this) { it.cause }.toList()
    if (chain.any {
            it is StalkerApiError &&
                it !is StalkerApiError.Transport &&
                it !is StalkerApiError.TransportConsentRequired
        }
    ) {
        return false
    }
    if (chain.any { it is StalkerApiError.TransportConsentRequired }) return false
    return chain.any { it is StalkerApiError.Transport || it is IOException }
}

private fun Pair<
    com.streamvault.data.remote.stalker.StalkerSession,
    com.streamvault.data.remote.stalker.StalkerProviderProfile
>.toSanitizedDiscoverySummary(): String {
    val session = first
    val endpoint = when {
        session.loadUrl.endsWith("/portal.php", ignoreCase = true) -> "PORTAL_PHP"
        session.loadUrl.endsWith("/server/load.php", ignoreCase = true) -> "SERVER_LOAD"
        else -> "CUSTOM_RPC"
    }
    val profile = session.compatibilityProfileId
        .uppercase()
        .filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
        .take(64)
        .ifBlank { "UNKNOWN" }
    return "AUTHENTICATED;LIVE=SUPPORTED;ENDPOINT=$endpoint;PROFILE=$profile"
}

private fun com.streamvault.data.remote.stalker.StalkerProviderProfile
    .toSanitizedCapabilitySummary(): String {
    val capabilities = portalCapabilities
    val archive = if (capabilities.archiveAvailable) "SUPPORTED" else "NOT_PROBED"
    val modules = if (capabilities.moduleRestricted) "RESTRICTED" else "SUPPORTED"
    return buildString {
        append('{')
        append("\"LIVE\":\"SUPPORTED\",")
        append("\"VOD\":\"NOT_PROBED\",")
        append("\"SERIES\":\"NOT_PROBED\",")
        append("\"ARCHIVE\":\"").append(archive).append("\",")
        append("\"EPG\":\"NOT_PROBED\",")
        append("\"ACCOUNT_MODULES\":\"").append(modules).append("\"")
        append('}')
    }
}

internal fun buildM3uCatchUpUrls(source: String, start: Long, end: Long): List<String> {
    return buildM3uCatchUpUrls(
        source = source,
        streamUrl = null,
        catchUpType = "default",
        start = start,
        end = end,
        correctionSeconds = 0
    )
}
