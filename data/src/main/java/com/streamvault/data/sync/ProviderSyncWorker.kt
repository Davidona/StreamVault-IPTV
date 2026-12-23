package com.streamvault.data.sync

import android.content.Context
import kotlinx.coroutines.asContextElement
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.gson.Gson
import com.streamvault.data.R
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderConfigRevisionDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.dao.XtreamLiveOnboardingDao
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.entity.ProviderConfigRevisionState
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.ProviderConfigRevisionEntity
import com.streamvault.data.local.entity.ProviderWorkflowPhase
import com.streamvault.data.local.entity.ProviderWorkflowReason
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.provider.ProviderConfigRevisionCodec
import com.streamvault.data.provider.toAccountRuntime
import com.streamvault.data.provider.toTypedConfiguration
import com.streamvault.data.provider.guidePolicy
import com.streamvault.data.provider.logoPolicy
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderAccountRuntimeEntity
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.util.PersistedTimestampPolicy
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import com.streamvault.data.provider.syncStatusKeepingAccountState
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal suspend fun reconcileTargetedProviderStatus(
    providerDao: ProviderDao,
    channelDao: ChannelDao,
    categoryDao: CategoryDao,
    syncMetadataRepository: SyncMetadataRepository,
    syncManager: ProviderSyncCommands,
    provider: com.streamvault.data.local.entity.ProviderEntity,
    result: com.streamvault.domain.model.Result<Unit>,
    activateOnSuccess: Boolean = true,
    currentTimeMillis: Long = System.currentTimeMillis(),
    movieDao: MovieDao? = null,
    seriesDao: SeriesDao? = null
) {
    // Only targeted column writes below: `provider` was read before the sync started, so a
    // full-row update would overwrite a rename/URL edit made while a long sync ran.
    when (result) {
        is com.streamvault.domain.model.Result.Success -> {
            val finalStatus = if (syncManager.currentSyncState(provider.id) is SyncState.Partial) {
                ProviderStatus.PARTIAL
            } else {
                ProviderStatus.ACTIVE
            }
            if (!hasUsableLiveCatalogForActivation(
                    provider.id,
                    provider.type,
                    channelDao,
                    categoryDao,
                    syncMetadataRepository
                )) {
                val stored = providerDao.getById(provider.id) ?: provider
                providerDao.updateStatusAndSyncTimeAndDeactivate(
                    provider.id,
                    syncStatusKeepingAccountState(stored.type, stored.status, ProviderStatus.PARTIAL),
                    currentTimeMillis
                )
                return
            }
            val currentProvider = providerDao.getById(provider.id) ?: provider
            providerDao.updateStatusAndSyncTime(
                provider.id,
                syncStatusKeepingAccountState(currentProvider.type, currentProvider.status, finalStatus),
                currentTimeMillis
            )
            // A periodic sync must never change the user's selected provider. The explicit
            // targeted-resume path may activate its provider, while all other successful syncs
            // retain the current persisted selection.
            if (activateOnSuccess && !currentProvider.isActive) {
                providerDao.setActive(provider.id)
            }
        }
        is com.streamvault.domain.model.Result.Error -> {
            val currentProvider = providerDao.getById(provider.id) ?: provider
            val failedStatus = syncStatusKeepingAccountState(
                currentProvider.type, currentProvider.status, ProviderStatus.ERROR
            )
            if (currentProvider.status != ProviderStatus.PARTIAL) {
                if (hasCommittedCatalog(provider, channelDao, categoryDao, syncMetadataRepository, movieDao, seriesDao)) {
                    // The previously committed catalog is intact: a transient failure (DNS, 5xx)
                    // must not deselect the user's provider. Record the error status only.
                    providerDao.updateStatus(provider.id, failedStatus)
                } else {
                    // Never had a usable catalog: nothing to fall back to, so keep it out of the
                    // selectable/active slot.
                    providerDao.updateStatusAndDeactivate(provider.id, failedStatus)
                }
            }
        }
        is com.streamvault.domain.model.Result.Loading -> Unit
    }
}

/** True when the provider already has committed channels or VOD/series content to fall back on. */
internal suspend fun hasCommittedCatalog(
    provider: ProviderEntity,
    channelDao: ChannelDao,
    categoryDao: CategoryDao,
    syncMetadataRepository: SyncMetadataRepository,
    movieDao: MovieDao? = null,
    seriesDao: SeriesDao? = null
): Boolean {
    if (channelDao.getCount(provider.id).first() > 0) return true
    // Jellyfin and VOD-only M3U catalogs have movies/series but may have no channels.
    if (movieDao != null && movieDao.getCount(provider.id).first() > 0) return true
    if (seriesDao != null && seriesDao.getCount(provider.id).first() > 0) return true
    if (provider.type != ProviderType.XTREAM_CODES && provider.type != ProviderType.STALKER_PORTAL) {
        return false
    }
    return hasUsableLiveCatalogForActivation(
        provider.id,
        provider.type,
        channelDao,
        categoryDao,
        syncMetadataRepository
    )
}

internal fun isFreshRunningIndexJob(
    updatedAt: Long,
    now: Long,
    staleAfterMillis: Long
): Boolean = PersistedTimestampPolicy.isFresh(updatedAt, now, staleAfterMillis)

internal fun shouldRunPersistedIndexJob(
    job: XtreamIndexJobEntity?,
    now: Long,
    staleRunningAfterMillis: Long,
    successTtlMillis: Long
): Boolean {
    if (job == null) return true
    if (job.state == "FAILED_PERMANENT") return false
    if (job.state == XTREAM_INDEX_STATE_DISABLED) return false
    if (job.state in setOf("QUEUED", "PARTIAL", "STALE", "FAILED_RETRYABLE")) return true
    if (job.state == "RUNNING") {
        return !isFreshRunningIndexJob(job.updatedAt, now, staleRunningAfterMillis)
    }
    return ContentCachePolicy.shouldRefresh(job.lastSuccessAt, successTtlMillis, now)
}

internal suspend fun shouldTrackInitialLiveOnboarding(
    provider: com.streamvault.data.local.entity.ProviderEntity,
    onboardingDao: XtreamLiveOnboardingDao
): Boolean = provider.type == ProviderType.XTREAM_CODES &&
    onboardingDao.getIncompleteByProvider(provider.id) != null

internal fun isObsoleteProviderConfigRevision(
    revision: ProviderConfigRevisionEntity?,
    providerExists: Boolean
): Boolean = revision == null ||
    !providerExists ||
    revision.state == ProviderConfigRevisionState.COMMITTED ||
    revision.state == ProviderConfigRevisionState.SUPERSEDED

/**
 * A provider edit sync heartbeats its revision at this interval, and background recovery treats a
 * SYNCING revision as abandoned only after [PROVIDER_EDIT_STALE_SYNC_MILLIS] without a heartbeat.
 * The stale window is generous because a large catalog swap holds the SQLite writer and can delay
 * heartbeat writes.
 */
internal const val PROVIDER_EDIT_HEARTBEAT_MILLIS = 30_000L
internal const val PROVIDER_EDIT_STALE_SYNC_MILLIS = 5 * 60 * 1000L

/** True while another sync (foreground edit or another worker) is still heartbeating [revision]. */
internal fun isProviderConfigRevisionSyncInProgress(
    revision: ProviderConfigRevisionEntity?,
    now: Long
): Boolean = revision != null &&
    revision.state == ProviderConfigRevisionState.SYNCING &&
    revision.updatedAt in 1L..now &&
    revision.updatedAt > now - PROVIDER_EDIT_STALE_SYNC_MILLIS

/** Runs [block] while periodically refreshing the SYNCING revision's `updated_at`. */
internal suspend fun <T> withProviderConfigRevisionHeartbeat(
    revisionDao: ProviderConfigRevisionDao,
    providerId: Long,
    revision: Long,
    block: suspend () -> T
): T = coroutineScope {
    val heartbeat = launch {
        while (true) {
            delay(PROVIDER_EDIT_HEARTBEAT_MILLIS)
            try {
                revisionDao.heartbeatSyncing(providerId, revision, System.currentTimeMillis())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Best effort: a missed heartbeat only shortens the time until recovery may take over.
            }
        }
    }
    try {
        block()
    } finally {
        heartbeat.cancel()
    }
}

/**
 * Failures that retrying the same staged provider edit cannot fix: rejected credentials, a
 * client-side request error, unreadable stored credentials, or a malformed configuration.
 */
internal object ProviderEditFailureClassifier {
    fun isDefinitive(error: Throwable?): Boolean {
        var current = error
        var depth = 0
        while (current != null && depth < 16) {
            if (current is ProviderSetupFailure) {
                when (current.kind) {
                    ProviderSetupFailureKind.AUTHENTICATION,
                    ProviderSetupFailureKind.CREDENTIALS_UNREADABLE -> return true
                    ProviderSetupFailureKind.REQUEST -> {
                        val status = current.statusCode
                        if (status != null && status in 400..499 && status != 408 && status != 429) return true
                    }
                    else -> Unit
                }
            }
            if (current is IllegalArgumentException) return true
            if (current.cause === current) break
            current = current.cause
            depth++
        }
        return false
    }
}

class ProviderSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ProviderSyncWorkerEntryPoint {
        fun automaticSyncRunner(): AutomaticSyncRunner
        fun providerDao(): ProviderDao
        fun providerRepository(): com.streamvault.domain.repository.ProviderRepository
        fun channelDao(): ChannelDao
        fun categoryDao(): CategoryDao
        fun movieDao(): MovieDao
        fun seriesDao(): SeriesDao
        fun syncCommands(): ProviderSyncCommands
        fun syncMetadataRepository(): SyncMetadataRepository
        fun providerConfigRevisionDao(): ProviderConfigRevisionDao
        fun credentialCrypto(): CredentialCrypto
        fun providerConfigurationCodec(): ProviderConfigurationCodec
        fun providerSnapshotDao(): ProviderSnapshotDao
        fun gson(): Gson
        fun xtreamIndexJobDao(): XtreamIndexJobDao
        fun xtreamLiveOnboardingDao(): XtreamLiveOnboardingDao
        fun providerWorkflowRunner(): ProviderWorkflowRunner
        fun providerWorkflowCommitFence(): ProviderWorkflowCommitFence
        fun databaseTransactionRunner(): DatabaseTransactionRunner
        fun sectionTransitions(): ProviderSectionTransitions
    }

    override suspend fun doWork(): Result = coroutineScope {
        val promotion = launch {
            promoteToForegroundWhenLongRunning(
                TAG,
                PROVIDER_SYNC_FOREGROUND_NOTIFICATION_ID,
                R.string.sync_notification_catalog_title
            )
        }
        try {
            kotlinx.coroutines.withContext(
                AutomaticSyncExecution.idleSatisfied.asContextElement(inputData.getBoolean("idle_constraint", false))
            ) { runProviderWork() }
        } finally {
            promotion.cancel()
        }
    }

    /** Required for expedited work (and API < 31 expedited fallback). */
    override suspend fun getForegroundInfo(): ForegroundInfo = buildSyncForegroundInfo(
        applicationContext,
        PROVIDER_SYNC_FOREGROUND_NOTIFICATION_ID,
        R.string.sync_notification_catalog_title
    )

    private suspend fun runProviderWork(): Result {
        return try {
            val entryPoint = EntryPointAccessors.fromApplication(
                applicationContext,
                ProviderSyncWorkerEntryPoint::class.java
            )
            val requestedProviderId = inputData.getLong(KEY_PROVIDER_ID, INVALID_PROVIDER_ID)
            val requestedRevision = inputData.getLong(KEY_PROVIDER_CONFIG_REVISION, INVALID_REVISION)
            if (requestedRevision != INVALID_REVISION) {
                return runConfigRevisionWorkflow(
                    entryPoint,
                    requestedProviderId,
                    requestedRevision
                ).toWorkResult()
            }

            var sawRetryableFailure = false
            val recoveryNow = System.currentTimeMillis()
            val staleSyncingBefore = recoveryNow - STALE_CONFIG_SYNC_MILLIS
            val revisionDao = entryPoint.providerConfigRevisionDao()
            // Never run the committed configuration while a newer edit is being recovered.
            // That would turn a recovery attempt into an implicit fallback to the old settings.
            val providerIdsWithPendingEdits = revisionDao.getRecoverable()
                .mapTo(mutableSetOf()) { it.providerId }
            revisionDao
                .getRecoveryCandidates(recoveryNow, staleSyncingBefore)
                .forEach { revision ->
                    when (
                        runConfigRevisionWorkflow(
                            entryPoint,
                            revision.providerId,
                            revision.revision
                        )
                    ) {
                        ProviderWorkflowDisposition.RETRY,
                        ProviderWorkflowDisposition.BUSY -> sawRetryableFailure = true
                        else -> Unit
                    }
                }

            val providers = if (requestedProviderId != INVALID_PROVIDER_ID) {
                entryPoint.providerDao().getById(requestedProviderId)?.let(::listOf).orEmpty()
            } else {
                val automaticProviderId = inputData.getLong("automatic_provider_id", INVALID_PROVIDER_ID)
                if (automaticProviderId > 0L) entryPoint.providerDao().getById(automaticProviderId)?.let(::listOf).orEmpty()
                else entryPoint.providerDao().getAllSync()
            }
            if (providers.isEmpty()) {
                return if (sawRetryableFailure && !inputData.getBoolean("foreground_check", false)) Result.retry() else Result.success()
            }

            var sawPermanentFailure = false
            providers.filterNot { it.id in providerIdsWithPendingEdits }.sortedByDescending { it.isActive }.forEach { provider ->
                val disposition = entryPoint.providerWorkflowRunner().execute(
                    providerId = provider.id,
                    phase = ProviderWorkflowPhase.PRIMARY_CATALOG,
                    reason = if (requestedProviderId == provider.id) {
                        ProviderWorkflowReason.RECOVERY
                    } else {
                        ProviderWorkflowReason.PERIODIC
                    }
                ) {
                    val trackInitialLiveOnboarding = shouldTrackInitialLiveOnboarding(
                        provider = provider,
                        onboardingDao = entryPoint.xtreamLiveOnboardingDao()
                    )
                    val result = if (requestedProviderId == provider.id) {
                        if (inputData.getBoolean(KEY_STALKER_BOOTSTRAP_RESUME, false)) {
                            entryPoint.syncCommands().resumeStalkerBootstrap(provider.id)
                        } else {
                            entryPoint.syncCommands().resumePrimaryCatalog(
                                provider.id,
                                trackInitialLiveOnboarding = trackInitialLiveOnboarding
                            )
                        }
                    } else if (trackInitialLiveOnboarding) {
                        // Interrupted setup is recovery, independent of automatic refresh policy.
                        entryPoint.syncCommands().resumePrimaryCatalog(provider.id, true)
                    } else {
                        try {
                            entryPoint.automaticSyncRunner().check(provider.id)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            // The pipeline cancels/joins its own reader and writer before this
                            // control signal arrives. External worker cancellation stays cancellation.
                            kotlinx.coroutines.currentCoroutineContext().let { context ->
                                if (!context[kotlinx.coroutines.Job]!!.isActive) throw cancelled
                            }
                            if (!cancelled.isXtreamLivePlaybackDeferral()) throw cancelled
                            entryPoint.automaticSyncRunner().reportIndexWaiting(provider.id,
                                com.streamvault.domain.sync.AutomaticSyncOutcome.WAITING_PLAYBACK)
                            Log.i(TAG, "Automatic bulk live catalog yielded before commit")
                            return@execute ProviderWorkflowOutcome.Deferred
                        }
                    }
                    if (requestedProviderId != provider.id && entryPoint.automaticSyncRunner().retryCheck(provider.id)) sawRetryableFailure = true
                    if (requestedProviderId == provider.id || (trackInitialLiveOnboarding && !provider.isActive)) {
                        reconcileTargetedProviderStatusFenced(
                            entryPoint = entryPoint,
                            provider = provider,
                            result = result,
                            activateOnSuccess = requestedProviderId == provider.id
                        )
                    }
                    when (result) {
                        is com.streamvault.domain.model.Result.Success ->
                            ProviderWorkflowOutcome.Success(
                                partial = entryPoint.syncCommands().currentSyncState(provider.id) is SyncState.Partial
                            )
                        is com.streamvault.domain.model.Result.Error -> {
                            Log.w(TAG, "Provider sync worker failed for provider ${provider.id}: ${result.message}")
                            ProviderWorkflowOutcome.Failure(
                                code = "PROVIDER_SYNC",
                                message = result.message,
                                cause = result.exception
                            )
                        }
                        com.streamvault.domain.model.Result.Loading ->
                            ProviderWorkflowOutcome.Failure(
                                code = "PROVIDER_SYNC_LOADING",
                                message = "Provider sync did not reach a terminal state.",
                                retryable = true
                            )
                    }
                }
                when (disposition) {
                    ProviderWorkflowDisposition.RETRY,
                    ProviderWorkflowDisposition.BUSY -> sawRetryableFailure = true
                    ProviderWorkflowDisposition.FAILED -> sawPermanentFailure = true
                    else -> Unit
                }
            }

            providerCheckWorkResult(inputData.getBoolean("foreground_check", false), sawRetryableFailure, sawPermanentFailure)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Provider sync worker failed", e)
            providerCheckWorkResult(inputData.getBoolean("foreground_check", false), shouldRetry(e), !shouldRetry(e))
        }
    }

    private fun shouldRetry(error: Throwable?): Boolean {
        return ProviderWorkFailureClassifier.isRetryable(error)
    }

    private fun ProviderWorkflowDisposition.toWorkResult(): Result = when (this) {
        ProviderWorkflowDisposition.SUCCEEDED,
        ProviderWorkflowDisposition.SUPERSEDED -> Result.success()
        ProviderWorkflowDisposition.RETRY,
        ProviderWorkflowDisposition.BUSY -> Result.retry()
        ProviderWorkflowDisposition.FAILED -> Result.failure()
    }

    private suspend fun runConfigRevisionWorkflow(
        entryPoint: ProviderSyncWorkerEntryPoint,
        providerId: Long,
        revisionNumber: Long
    ): ProviderWorkflowDisposition {
        if (providerId == INVALID_PROVIDER_ID) {
            return ProviderWorkflowDisposition.FAILED
        }
        // WorkManager may deliver an old revision after the provider was deleted or after a
        // newer edit superseded it. Do this check before creating a workflow row: the workflow
        // tables are foreign-keyed to providers, so a deleted provider must be a successful
        // no-op rather than a retrying database error.
        val revision = entryPoint.providerConfigRevisionDao().get(providerId, revisionNumber)
        if (isObsoleteProviderConfigRevision(revision, entryPoint.providerDao().getById(providerId) != null)) {
            // An earlier attempt may have left this recovery unfinished.
            entryPoint.providerWorkflowRunner().closeObsoletePreparation(providerId)
            return ProviderWorkflowDisposition.SUCCEEDED
        }
        // A foreground edit (or another worker) is still syncing this revision. Taking it over
        // would start a duplicate forced sync and fail the generation CAS afterwards.
        if (isProviderConfigRevisionSyncInProgress(revision, System.currentTimeMillis())) {
            return ProviderWorkflowDisposition.BUSY
        }
        return entryPoint.providerWorkflowRunner().execute(
            providerId = providerId,
            phase = ProviderWorkflowPhase.PREPARE,
            reason = ProviderWorkflowReason.CONFIG_CHANGE,
            force = true,
            supersede = true,
            priority = CONFIG_CHANGE_PRIORITY
        ) {
            when (recoverProviderConfigRevision(entryPoint, providerId, revisionNumber)) {
                RevisionRecoveryOutcome.SUCCESS -> ProviderWorkflowOutcome.Success()
                RevisionRecoveryOutcome.RETRY -> ProviderWorkflowOutcome.Failure(
                    code = "CONFIG_REVISION_RETRY",
                    message = "Provider configuration recovery needs retry.",
                    retryable = true
                )
                RevisionRecoveryOutcome.FAILURE -> ProviderWorkflowOutcome.Failure(
                    code = "CONFIG_REVISION_FAILED",
                    message = "Provider configuration recovery failed.",
                    retryable = false
                )
            }
        }
    }

    private suspend fun reconcileTargetedProviderStatusFenced(
        entryPoint: ProviderSyncWorkerEntryPoint,
        provider: ProviderEntity,
        result: com.streamvault.domain.model.Result<Unit>,
        activateOnSuccess: Boolean = true
    ) {
        entryPoint.databaseTransactionRunner().inTransaction {
            entryPoint.providerWorkflowCommitFence().assertCanCommit(provider.id)
            val activeProviderId = entryPoint.providerDao().getAllSync()
                .firstOrNull { it.isActive }
                ?.id
            reconcileTargetedProviderStatus(
                providerDao = entryPoint.providerDao(),
                channelDao = entryPoint.channelDao(),
                categoryDao = entryPoint.categoryDao(),
                syncMetadataRepository = entryPoint.syncMetadataRepository(),
                syncManager = entryPoint.syncCommands(),
                movieDao = entryPoint.movieDao(),
                seriesDao = entryPoint.seriesDao(),
                provider = provider,
                result = result,
                activateOnSuccess = activateOnSuccess &&
                    (activeProviderId == null || activeProviderId == provider.id)
            )
        }
        // The sync may have activated or deactivated the provider: Live TV must not stay on another one.
        entryPoint.providerRepository().reconcileActiveSelection()
    }

    /**
     * Restarts only the durable candidate configuration. It never feeds the committed provider
     * row back into the sync pipeline, so a process restart cannot silently discard an edit.
     */
    private suspend fun recoverProviderConfigRevision(
        entryPoint: ProviderSyncWorkerEntryPoint,
        providerId: Long,
        revisionNumber: Long
    ): RevisionRecoveryOutcome {
        if (providerId == INVALID_PROVIDER_ID) return RevisionRecoveryOutcome.SUCCESS
        val revisionDao = entryPoint.providerConfigRevisionDao()
        val revision = revisionDao.get(providerId, revisionNumber) ?: return RevisionRecoveryOutcome.SUCCESS
        if (revision.state == ProviderConfigRevisionState.COMMITTED ||
            revision.state == ProviderConfigRevisionState.SUPERSEDED
        ) {
            return RevisionRecoveryOutcome.SUCCESS
        }

        val now = System.currentTimeMillis()
        if (revision.state == ProviderConfigRevisionState.SYNCING) {
            revisionDao.releaseForRetry(providerId, revisionNumber, now)
        }
        if (revisionDao.claimForSync(providerId, revisionNumber, now) != 1) {
            return RevisionRecoveryOutcome.SUCCESS
        }

        val decodedRevision = try {
            ProviderConfigRevisionCodec(
                entryPoint.gson(),
                entryPoint.providerConfigurationCodec(),
                entryPoint.credentialCrypto()
            ).decode(revision.configJson)
        } catch (error: Exception) {
            revisionDao.markRejected(providerId, revisionNumber, "Saved provider edit is invalid.", now)
            return RevisionRecoveryOutcome.FAILURE
        }
        val secureCandidate = decodedRevision.secureEntity
        if (secureCandidate.id != providerId) {
            revisionDao.markRejected(providerId, revisionNumber, "Saved provider edit did not match its provider.", now)
            return RevisionRecoveryOutcome.FAILURE
        }

        val candidate = decodedRevision.candidate
        val currentConfigGeneration = entryPoint.providerSnapshotDao()
            .getConfig(providerId)?.configurationGeneration ?: 0L
        val commitGeneration = if (decodedRevision.wasLegacy) {
            currentConfigGeneration + 1L
        } else {
            decodedRevision.configurationGeneration
        }

        // Taken before the commit: the committed configuration is still the one being replaced.
        val previousPolicy = runCatching { entryPoint.sectionTransitions().currentPolicy(providerId) }.getOrNull()

        val result = withProviderConfigRevisionHeartbeat(revisionDao, providerId, revisionNumber) {
            entryPoint.syncCommands().syncWithProviderOverride(
            providerId = providerId,
            // Recovery must revalidate the staged configuration instead of accepting a fresh
            // cache belonging to the previously committed configuration.
            force = true,
            providerOverride = candidate,
            afterCatalogApply = {
                val committedAt = System.currentTimeMillis()
                val configuration = candidate.toTypedConfiguration()
                check(entryPoint.providerSnapshotDao().commitConfiguration(
                    ProviderConfigEntity(
                        providerId = providerId,
                        type = configuration.type,
                        schemaVersion = configuration.schemaVersion,
                        configurationGeneration = commitGeneration,
                        identityKey = entryPoint.providerConfigurationCodec().identityKey(configuration),
                        encryptedConfigJson = entryPoint.providerConfigurationCodec().encode(configuration),
                        guideSourcePolicy = configuration.guidePolicy(),
                        channelLogoSourcePolicy = configuration.logoPolicy(),
                        updatedAt = committedAt
                    )
                )) { "Provider edit configuration was superseded before commit." }
                val runtime = candidate.toAccountRuntime()
                entryPoint.providerSnapshotDao().upsertRuntime(
                    ProviderAccountRuntimeEntity(
                        providerId = providerId,
                        maxConnections = runtime.maxConnections,
                        expirationDate = runtime.expirationDate,
                        apiVersion = runtime.apiVersion,
                        allowedOutputFormatsJson = entryPoint.gson().toJson(runtime.allowedOutputFormats),
                        catalogLayout = runtime.catalogLayout,
                        catalogLayoutDetectionVersion = runtime.catalogLayoutDetectionVersion,
                        observedAt = runtime.observedAt,
                        serverTimezone = runtime.serverTimezone
                    )
                )
                check(revisionDao.markCommitted(providerId, revisionNumber, committedAt) == 1) {
                    "Provider edit was superseded before recovery could commit it."
                }
                entryPoint.providerDao().update(
                    secureCandidate.copy(
                        // Recovering an edit must not switch the source the user is watching.
                        isActive = entryPoint.providerDao().getById(providerId)?.isActive == true,
                        status = ProviderStatus.PARTIAL,
                        lastSyncedAt = committedAt
                    )
                )
            }
        )
        }
        val finalState = revisionDao.getState(providerId, revisionNumber)
        if (finalState == ProviderConfigRevisionState.COMMITTED) {
            // The recovered edit may have turned sections off: delete their data now the gate is closed.
            entryPoint.sectionTransitions().apply(providerId, previousPolicy, candidate.contentPolicy())
        }
        return when (result) {
            is com.streamvault.domain.model.Result.Success -> {
                if (finalState != ProviderConfigRevisionState.COMMITTED) {
                    revisionDao.markFailed(
                        providerId,
                        revisionNumber,
                        "Recovery sync completed without committing catalog content.",
                        System.currentTimeMillis()
                    )
                    RevisionRecoveryOutcome.FAILURE
                } else {
                    entryPoint.providerDao().getById(providerId)?.let { committedProvider ->
                        reconcileTargetedProviderStatusFenced(entryPoint, committedProvider, result)
                    }
                    RevisionRecoveryOutcome.SUCCESS
                }
            }
            is com.streamvault.domain.model.Result.Error -> {
                if (finalState == ProviderConfigRevisionState.COMMITTED) {
                    entryPoint.providerDao().getById(providerId)?.let { committedProvider ->
                        entryPoint.databaseTransactionRunner().inTransaction {
                            entryPoint.providerWorkflowCommitFence().assertCanCommit(providerId)
                            entryPoint.providerDao().update(
                                committedProvider.copy(
                                    status = syncStatusKeepingAccountState(
                                        committedProvider.type, committedProvider.status, ProviderStatus.PARTIAL
                                    )
                                )
                            )
                        }
                    }
                } else if (ProviderEditFailureClassifier.isDefinitive(result.exception)) {
                    // Re-running a rejected edit every hour would repeat failed logins and keep
                    // the committed configuration from refreshing. Retire it instead.
                    revisionDao.markRejected(
                        providerId,
                        revisionNumber,
                        result.message,
                        System.currentTimeMillis()
                    )
                    return RevisionRecoveryOutcome.FAILURE
                } else {
                    revisionDao.markFailed(
                        providerId,
                        revisionNumber,
                        result.message,
                        System.currentTimeMillis()
                    )
                }
                if (shouldRetry(result.exception)) {
                    RevisionRecoveryOutcome.RETRY
                } else {
                    RevisionRecoveryOutcome.FAILURE
                }
            }
            is com.streamvault.domain.model.Result.Loading -> RevisionRecoveryOutcome.RETRY
        }
    }

    private enum class RevisionRecoveryOutcome {
        SUCCESS,
        RETRY,
        FAILURE;

        fun toWorkResult(): Result = when (this) {
            SUCCESS -> Result.success()
            RETRY -> Result.retry()
            FAILURE -> Result.failure()
        }
    }

    companion object {
        private const val TAG = "ProviderSyncWorker"
        private const val STALE_RUNNING_JOB_MILLIS = 15 * 60 * 1000L
        private const val UNIQUE_WORK_NAME = "provider-sync-worker"
        private const val UNIQUE_LAUNCH_STALE_WORK_NAME = "provider-sync-launch-stale-check"
        private const val KEY_PROVIDER_ID = "provider_id"
        private const val KEY_PROVIDER_CONFIG_REVISION = "provider_config_revision"
        private const val KEY_STALKER_BOOTSTRAP_RESUME = "stalker_bootstrap_resume"
        private const val INVALID_PROVIDER_ID = -1L
        private const val INVALID_REVISION = -1L
        private const val STALE_CONFIG_SYNC_MILLIS = PROVIDER_EDIT_STALE_SYNC_MILLIS
        private const val CONFIG_REVISION_RECOVERY_GRACE_MILLIS = 5 * 60 * 1000L
        private const val CONFIG_CHANGE_PRIORITY = 100

        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<ProviderSyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    10,
                    TimeUnit.MINUTES
                )
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun enqueueIdleCatchUp(context: Context) {
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setConstraints(automaticSyncConstraints(com.streamvault.domain.sync.AutomaticSyncSettings()))
                .setInitialDelay(2, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("provider-sync-idle-check", ExistingWorkPolicy.KEEP, request)
        }

        fun enqueueForegroundCheck(context: Context) {
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setInputData(workDataOf("foreground_check" to true))
                .setConstraints(automaticSyncConstraints(com.streamvault.domain.sync.AutomaticSyncSettings()))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                // Keep an in-flight check, but do not lose a policy edit that arrives
                // after that check read its policy. Foreground checks never back off.
                "provider-sync-foreground-check", ExistingWorkPolicy.APPEND_OR_REPLACE, request
            )
        }

        fun enqueueLaunchStaleCheck(context: Context) {
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setInitialDelay(10, TimeUnit.SECONDS)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_LAUNCH_STALE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun enqueueAutomaticCheck(context: Context, providerId: Long, policy: com.streamvault.domain.sync.AutomaticSyncSettings) {
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setInputData(workDataOf("automatic_provider_id" to providerId, "idle_constraint" to policy.deviceIdleOnly))
                .setConstraints(automaticSyncConstraints(policy))
                .apply { if (!policy.deviceIdleOnly) setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES) }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("provider-automatic-check-$providerId", ExistingWorkPolicy.KEEP, request)
        }

        fun enqueueProvider(context: Context, providerId: Long) {
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setInputData(workDataOf(KEY_PROVIDER_ID to providerId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                providerWorkUniqueName(providerId),
                providerWorkExistingPolicy(supersede = false),
                request
            )
        }

        fun enqueueStalkerBootstrapResume(context: Context, providerId: Long) {
            if (providerId <= 0L) return
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROVIDER_ID to providerId,
                        KEY_STALKER_BOOTSTRAP_RESUME to true
                    )
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                providerWorkUniqueName(providerId),
                providerWorkExistingPolicy(supersede = false),
                request
            )
        }

        fun enqueueProviderConfigRevision(
            context: Context,
            providerId: Long,
            revision: Long,
            immediate: Boolean = true
        ) {
            val request = OneTimeWorkRequestBuilder<ProviderSyncWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROVIDER_ID to providerId,
                        KEY_PROVIDER_CONFIG_REVISION to revision
                    )
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setInitialDelay(
                    if (immediate) 0 else CONFIG_REVISION_RECOVERY_GRACE_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .addTag(providerConfigRevisionWorkTag(providerId, revision))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                providerWorkUniqueName(providerId),
                providerWorkExistingPolicy(supersede = true),
                request
            )
        }

        /** Removes only this revision's recovery; other work for the provider keeps running. */
        fun cancelProviderConfigRevision(context: Context, providerId: Long, revision: Long) {
            WorkManager.getInstance(context)
                .cancelAllWorkByTag(providerConfigRevisionWorkTag(providerId, revision))
        }

        private fun providerConfigRevisionWorkTag(providerId: Long, revision: Long): String =
            "provider-config-revision-$providerId-$revision"
    }

    private suspend fun reconcileTargetedProviderStatus(
        entryPoint: ProviderSyncWorkerEntryPoint,
        provider: com.streamvault.data.local.entity.ProviderEntity,
        result: com.streamvault.domain.model.Result<Unit>
    ) {
        reconcileTargetedProviderStatus(
            providerDao = entryPoint.providerDao(),
            channelDao = entryPoint.channelDao(),
            categoryDao = entryPoint.categoryDao(),
            syncMetadataRepository = entryPoint.syncMetadataRepository(),
            syncManager = entryPoint.syncCommands(),
            movieDao = entryPoint.movieDao(),
            seriesDao = entryPoint.seriesDao(),
            provider = provider,
            result = result
        )
    }
}

/** Provider outcomes are durable; a foreground event must not poison its appended successor. */
internal fun providerCheckWorkResult(
    foreground: Boolean,
    retryableFailure: Boolean,
    permanentFailure: Boolean
): androidx.work.ListenableWorker.Result = when {
    foreground -> androidx.work.ListenableWorker.Result.success()
    retryableFailure -> androidx.work.ListenableWorker.Result.retry()
    permanentFailure -> androidx.work.ListenableWorker.Result.failure()
    else -> androidx.work.ListenableWorker.Result.success()
}
