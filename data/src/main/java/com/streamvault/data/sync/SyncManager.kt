package com.streamvault.data.sync

import com.streamvault.data.provider.getMetadataSnapshot
import com.streamvault.data.local.dao.chunkedQuery
import com.streamvault.data.BuildConfig

import android.content.Context
import android.util.Log
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CatalogSyncDao
import com.streamvault.data.local.dao.ContentTypeNames
import com.streamvault.data.local.dao.UserContentBindingFloor
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieCategoryHydrationDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.M3uClassificationDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderWorkflowDao
import com.streamvault.data.local.dao.SeriesCategoryHydrationDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.StalkerLiveCategoryRetryDao
import com.streamvault.data.local.dao.TmdbIdentityDao
import com.streamvault.data.local.dao.VodCategoryHydrationDao
import com.streamvault.data.local.dao.VodCatalogEntryDao
import com.streamvault.data.local.dao.XtreamContentIndexDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.dao.XtreamLiveOnboardingDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.VodCatalogEntryEntity
import com.streamvault.data.local.entity.VodCategoryHydrationEntity
import com.streamvault.data.local.entity.XtreamContentIndexEntity
import com.streamvault.data.local.entity.XtreamLiveOnboardingStateEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.manager.PendingBackupRestoreCoordinator
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.remote.http.buildAppRequestProfile
import com.streamvault.data.remote.http.toGenericRequestProfile
import com.streamvault.data.remote.stalker.StalkerApiService
import com.streamvault.data.remote.stalker.StalkerApiError
import com.streamvault.data.remote.stalker.StalkerPlaybackMode
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerAdvancedOptionsCodec
import com.streamvault.data.remote.stalker.StalkerVodCatalogItem
import com.streamvault.data.remote.stalker.StalkerRemoteIdentityResolver
import com.streamvault.data.remote.stalker.StalkerRequestCoordinator
import com.streamvault.data.remote.stalker.StalkerRequestDescriptor
import com.streamvault.data.remote.stalker.StalkerResponseMetrics
import com.streamvault.data.remote.stalker.StalkerPortalStateStore
import com.streamvault.data.remote.stalker.StalkerProviderProfile
import com.streamvault.data.remote.jellyfin.JellyfinProvider
import com.streamvault.data.remote.jellyfin.JellyfinCatalogLimitException
import com.streamvault.data.remote.jellyfin.JellyfinItemLimitException
import com.streamvault.data.remote.jellyfin.JellyfinPaginationException
import com.streamvault.data.remote.jellyfin.JellyfinResponseTooLargeException
import com.streamvault.data.remote.stalker.StalkerTrafficCoordinator
import com.streamvault.data.remote.stalker.StalkerTelemetry
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.remote.dto.XtreamSeriesItem
import com.streamvault.data.remote.dto.XtreamStream
import com.streamvault.data.remote.xtream.OkHttpXtreamApiService
import com.streamvault.data.remote.xtream.XtreamAuthenticationException
import com.streamvault.data.remote.xtream.XtreamNetworkException
import com.streamvault.data.remote.xtream.XtreamParsingException
import com.streamvault.data.remote.xtream.XtreamRequestException
import com.streamvault.data.remote.xtream.XtreamResponseTooLargeException
import com.streamvault.data.remote.xtream.XtreamApiService
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.data.remote.xtream.XtreamUrlFactory
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.security.CredentialDecryptionException
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.data.provider.XtreamClientOptions
import com.streamvault.data.provider.syncStatusKeepingAccountState
import com.streamvault.data.provider.toAccountRuntime
import com.streamvault.data.provider.StalkerPlaybackCapabilityCache
import com.streamvault.data.util.AdultContentClassifier
import com.streamvault.data.util.runSuspendCatching
import com.streamvault.data.util.UrlSecurityPolicy
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCatalogItem
import com.streamvault.domain.model.StalkerRequestPriority
import com.streamvault.domain.model.StalkerTransportGrant
import com.streamvault.domain.model.StalkerTransportMode
import com.streamvault.domain.model.StalkerTransportOrigin
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.model.VodSyncMode
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.repository.M3uClassificationRepository
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.sync.Section
import com.streamvault.domain.sync.SyncProgress
import com.streamvault.domain.provider.CapabilityResolution
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import com.streamvault.domain.sync.SyncMessageCode

private const val TAG = "SyncManager"
private const val XTREAM_FALLBACK_STAGE_BATCH_SIZE = 500
private const val STALKER_INDEX_CATEGORY_SLICE_SIZE = 32
private const val ACCOUNT_REFRESH_TIMEOUT_MILLIS = 10_000L
private const val ACCOUNT_REFRESH_MIN_INTERVAL_MILLIS = 5 * 60 * 1000L
private val LIVE_CATEGORY_SEQUENTIAL_MODE_WARNING = syncMessage(SyncMessageCode.WARN_LIVE_SEQUENTIAL_MODE)
private const val XTREAM_AVOID_FULL_CATALOG_COOLDOWN_MILLIS = 6 * 60 * 60 * 1000L
private const val XTREAM_MOVIE_REQUEST_TIMEOUT_MILLIS = 60_000L
private const val XTREAM_SERIES_REQUEST_TIMEOUT_MILLIS = 60_000L
private const val XTREAM_SQLITE_LOOKUP_CHUNK_SIZE = 900
/** Rows per transaction when one index call brings a whole large category. */
private const val SUMMARY_TRANSACTION_ROWS = 1000

internal suspend fun <K, V> chunkedLookupById(
    ids: List<K>,
    chunkSize: Int,
    fetch: suspend (List<K>) -> List<V>,
    keySelector: (V) -> K
): Map<K, V> {
    if (ids.isEmpty()) return emptyMap()
    return ids
        .distinct()
        .chunked(chunkSize)
        .flatMap { chunk -> fetch(chunk) }
        .associateBy(keySelector)
}

/** Ensures a pending provider edit is promoted by only the first durable catalog commit. */
private class CatalogCommitGate(
    private val afterCatalogApply: suspend () -> Unit
) {
    private var applied = false

    val hasApplied: Boolean
        get() = applied

    suspend fun apply() {
        if (applied) return
        afterCatalogApply()
        applied = true
    }
}

enum class SyncRepairSection {
    LIVE,
    EPG,
    MOVIES,
    SERIES
}

@Singleton
class SyncManager @Inject constructor(
    @param:ApplicationContext private val applicationContext: Context,
    private val providerDao: ProviderDao,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val programDao: ProgramDao,
    private val categoryDao: CategoryDao,
    private val movieCategoryHydrationDao: MovieCategoryHydrationDao,
    private val seriesCategoryHydrationDao: SeriesCategoryHydrationDao,
    private val vodCategoryHydrationDao: VodCategoryHydrationDao,
    private val vodCatalogEntryDao: VodCatalogEntryDao,
    private val catalogSyncDao: CatalogSyncDao,
    private val tmdbIdentityDao: TmdbIdentityDao,
    private val xtreamContentIndexDao: XtreamContentIndexDao,
    private val xtreamIndexJobDao: XtreamIndexJobDao,
    private val stalkerLiveCategoryRetryDao: StalkerLiveCategoryRetryDao,
    private val stalkerIndexJobStore: StalkerIndexJobStore,
    private val xtreamLiveOnboardingDao: XtreamLiveOnboardingDao,
    private val episodeDao: EpisodeDao,
    jellyfinProvider: JellyfinProvider,
    private val xtreamJson: Json,
    private val m3uParser: M3uParser,
    private val epgRepository: EpgRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val okHttpClient: OkHttpClient,
    credentialCrypto: CredentialCrypto,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val preferencesRepository: com.streamvault.data.preferences.PreferencesRepository,
    private val syncProgressBus: SyncProgressBus,
    private val stalkerRequestCoordinator: StalkerRequestCoordinator,
    private val stalkerPortalStateStore: StalkerPortalStateStore,
    private val stalkerReadinessTracker: StalkerReadinessTracker,
    private val providerWorkflowCommitFence: ProviderWorkflowCommitFence,
    private val typedProviderClientFactory: TypedProviderClientFactory,
    private val providerSnapshotRepository: ProviderSnapshotRepository? = null,
    providerWorkflowDao: ProviderWorkflowDao? = null,
    private val providerWorkLocks: ProviderWorkLockRegistry,
    private val providerSyncLocks: ProviderSyncLockRegistry,
    private val stalkerPlaybackCapabilityCache: StalkerPlaybackCapabilityCache,
    private val providerSyncWorkScheduler: ProviderSyncWorkScheduler,
    private val m3uClassificationDao: M3uClassificationDao? = null,
    private val m3uClassificationRepository: M3uClassificationRepository? = null,
    private val pendingBackupRestoreCoordinator: PendingBackupRestoreCoordinator? = null,
    private val xtreamRetryDeadlineStore: XtreamRetryDeadlineStore? = null
) : ProviderSyncCommands, CatalogHydrationCommands, ProviderSyncStateSource, ProviderSyncLifecycle {
    private val syncProviderSnapshotAdapter = SyncProviderSnapshotAdapter(providerSnapshotRepository)
    private val providerSectionGate = ProviderSectionGate(providerSnapshotRepository)
    private val syncStatusPublicationCoordinator = SyncStatusPublicationCoordinator(
        syncMetadataRepository = syncMetadataRepository,
        syncProgressBus = syncProgressBus,
        transactionRunner = transactionRunner
    )
    private val syncErrorSanitizer = SyncErrorSanitizer()
    private val xtreamAdaptiveSyncPolicy = XtreamAdaptiveSyncPolicy(xtreamRetryDeadlineStore)
    private val accountCheckedAt = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val syncCatalogStore = SyncCatalogStore(
        channelDao = channelDao,
        movieDao = movieDao,
        seriesDao = seriesDao,
        categoryDao = categoryDao,
        catalogSyncDao = catalogSyncDao,
        tmdbIdentityDao = tmdbIdentityDao,
        transactionRunner = transactionRunner,
        workflowCommitFence = providerWorkflowCommitFence,
        sectionPolicy = providerSectionGate::policy,
        hiddenVariants = HiddenVariantKeeper(
            channelDao = channelDao,
            hiddenIds = { providerId ->
                // Nullable on purpose: mocked preferences in unit tests return null for this call.
                val hidden: Flow<Set<Long>>? = preferencesRepository.getHiddenChannelIds(providerId)
                hidden?.first().orEmpty()
            },
            groupsChannels = {
                preferencesRepository.liveChannelGroupingMode.first() != LiveChannelGroupingMode.RAW_VARIANTS
            },
            hide = preferencesRepository::addHiddenChannelIds
        )
    )
    private val catalogIndexJobStore = CatalogIndexJobStore(
        providerDao = providerDao,
        xtreamIndexJobDao = xtreamIndexJobDao,
        stalkerIndexJobStore = stalkerIndexJobStore
    )
    private val stalkerIndexCheckpointStore = StalkerIndexCheckpointStore(
        movieHydrationDao = movieCategoryHydrationDao,
        seriesHydrationDao = seriesCategoryHydrationDao
    )
    private val stalkerIndexContinuationCoordinator by lazy {
        StalkerIndexContinuationCoordinator(
            stalkerIndexJobStore = stalkerIndexJobStore,
            loadCategories = ::stalkerIndexCategoriesForSection,
            loadHydration = stalkerIndexCheckpointStore::getHydrationSnapshot,
            visibleCategories = { providerId, contentType, categories, api ->
                visibleStalkerIndexCategories(
                    contentType,
                    allVisibleStalkerIndexCategories(providerId, contentType, categories),
                    api
                )
            },
            loadProvider = { providerId ->
                try {
                    loadCompatibilityProvider(providerId)
                } catch (_: CredentialDecryptionException) {
                    null
                }
            },
            loadStalkerProviders = {
                providerDao.getAllSync()
                    .filter { provider -> provider.type == ProviderType.STALKER_PORTAL && !providerSyncWorkScheduler.isAutomaticStalkerIndex(provider.id) }
                    .map { provider -> provider.id }
            },
            deleteLegacyJobs = { providerId -> xtreamIndexJobDao.deleteByProvider(providerId) },
            cancelIndex = ::cancelStalkerIndexSync,
            scheduleIndex = { providerId, initialDelaySeconds, appendSuccessor ->
                providerSyncWorkScheduler.scheduleStalkerIndex(
                    providerId = providerId,
                    force = false,
                    initialDelaySeconds = initialDelaySeconds,
                    appendSuccessor = appendSuccessor
                )
            },
            scheduleBackgroundEpg = providerSyncWorkScheduler::scheduleBackgroundEpg,
            log = { message -> Log.i(TAG, message) },
            guideRowCount = programDao::countByProvider,
            recoverBackgroundEpg = { providerSyncWorkScheduler.scheduleBackgroundEpg(it, force = true) }
        )
    }
    private val stalkerIncrementalIndexExecutor by lazy {
        StalkerIncrementalIndexExecutor(
            operations = CallbackStalkerIncrementalIndexOperations(
                StalkerIncrementalIndexCallbacks(
                    runtimeProfile = { CatalogSyncRuntimeProfile.from(applicationContext) },
                    allVisibleCategories = ::stalkerIndexCategoriesForSection,
                    visibleCategories = { contentType, categories, api ->
                        visibleStalkerIndexCategories(contentType, categories, api)
                    },
                    getJob = { providerId, contentType -> stalkerIndexJobStore.get(providerId, contentType) },
                    getHydration = stalkerIndexCheckpointStore::getHydrationSnapshot,
                    currentIndexedRowCount = ::currentStalkerIndexedRowCount,
                    categoriesWithLocalRows = { providerId, contentType ->
                        val counts = mutableMapOf<Long, Int>()
                        if (contentType == ContentType.MOVIE) {
                            movieDao.getCategoryCounts(providerId).first().forEach { count ->
                                counts[count.categoryId] = (counts[count.categoryId] ?: 0) + count.item_count
                            }
                        } else if (contentType == ContentType.SERIES) {
                            seriesDao.getCategoryCounts(providerId).first().forEach { count ->
                                counts[count.categoryId] = (counts[count.categoryId] ?: 0) + count.item_count
                            }
                        }
                        counts
                    },
                    pruneStaleRows = { providerId, contentType ->
                        inFencedStalkerIndexTransaction(providerId) {
                            xtreamContentIndexDao.pruneStaleLocalContentRows(providerId, contentType.name)
                        }
                    },
                    updateSummaryMetadata = { providerId, contentType, indexedRows, finalState, now ->
                        inFencedStalkerIndexTransaction(providerId) {
                            updateStalkerSummaryMetadata(providerId, contentType, indexedRows, finalState, now)
                        }
                    },
                    fetchSummaryPage = { provider, api, contentType, categoryId, page ->
                        withStalkerFetchPermit(provider, contentType, categoryId, page) {
                            fetchStalkerSummaryPageWithRecovery(
                                provider = provider,
                                api = api,
                                contentType = contentType,
                                categoryId = categoryId,
                                page = page,
                                splitVod = provider.catalogLayout == CatalogLayout.SPLIT
                            )
                        }
                    },
                    fetchWildcardPage = { provider, api, contentType, categoryId, page ->
                        withStalkerFetchPermit(provider, contentType, categoryId, page) {
                            fetchStalkerWildcardSummaryPageWithRecovery(provider, api, contentType, categoryId, page)
                        }
                    },
                    markAttemptStarted = { providerId, contentType, categoryId, hydration, attemptedPage, now ->
                        inFencedStalkerIndexTransaction(providerId) {
                            stalkerIndexCheckpointStore.markAttemptStarted(
                                providerId, contentType, categoryId, hydration, attemptedPage, now
                            )
                        }
                    },
                    markAttemptSucceeded = { providerId, contentType, categoryId, hydration, attemptedPage,
                                             now, itemCount, totalPages, pageSize, advertisedTotalItems,
                                             advertisedTotalPages, pageComplete, truncated,
                                             terminationReason, pageFingerprint ->
                        inFencedStalkerIndexTransaction(providerId) {
                            stalkerIndexCheckpointStore.markAttemptSucceeded(
                                providerId, contentType, categoryId, hydration, attemptedPage, now,
                                itemCount, totalPages, pageSize, advertisedTotalItems,
                                advertisedTotalPages, pageComplete, truncated, terminationReason,
                                pageFingerprint
                            )
                        }
                    },
                    markAttemptFailed = { providerId, contentType, categoryId, hydration, attemptedPage,
                                          now, message, retryable, pageFingerprint, deferredUntilMs ->
                        inFencedStalkerIndexTransaction(providerId) {
                            stalkerIndexCheckpointStore.markAttemptFailed(
                                providerId, contentType, categoryId, hydration, attemptedPage, now,
                                message, retryable, pageFingerprint, deferredUntilMs
                            )
                        }
                    },
                    upsertMovieSummaryBatch = { providerId, movies, indexedAt ->
                        upsertXtreamMovieSummaryBatch(providerId, movies, indexedAt, restoreWatchProgress = false)
                    },
                    upsertSeriesSummaryBatch = { providerId, series, indexedAt ->
                        upsertXtreamSeriesSummaryBatch(providerId, series, indexedAt)
                    },
                    upsertVodDerivedSeriesSummaryBatch = { providerId, series, indexedAt ->
                        this@SyncManager.upsertVodDerivedSeriesSummaryBatch(providerId, series, indexedAt)
                    },
                    recordRequestFailure = { providerId, error ->
                        stalkerRequestCoordinator.recordFailure(providerId, error)
                    },
                    failureState = { error ->
                        StalkerIndexRecoveryPolicy.failureState(error, ::sanitizeThrowableMessage)
                    },
                    progress = ::progress,
                    restoreMovieWatchProgress = { providerId ->
                        inFencedStalkerIndexTransaction(providerId) {
                            movieDao.restoreWatchProgress(providerId)
                        }
                    },
                    upsertJob = { update ->
                        inFencedStalkerIndexTransaction(update.providerId) {
                            catalogIndexJobStore.upsert(update)
                        }
                    },
                    log = { message -> Log.i(TAG, message) },
                    commitCatalogPage = ::commitStalkerCatalogPage,
                    preserveCategoryRows = { providerId, type, categoryId ->
                        inFencedStalkerIndexTransaction(providerId) {
                            xtreamContentIndexDao.markCategoryRowsFresh(providerId, type.name, categoryId)
                        }
                    }
                )
            )
        )
    }
    private val xtreamIndexBatcher by lazy {
        XtreamIndexBatcher(xtreamContentIndexDao, transactionRunner, providerWorkflowCommitFence)
    }
    private val xtreamIncrementalIndexExecutor by lazy {
        XtreamIncrementalIndexExecutor(
            operations = CallbackXtreamIncrementalIndexOperations(
                XtreamIncrementalIndexCallbacks(
                    beginSnapshot = { providerId, type ->
                        xtreamIndexBatcher.beginSnapshot(providerId, type.name)
                    },
                    finishSnapshot = { providerId, type ->
                        xtreamIndexBatcher.finishSnapshot(providerId, type.name)
                    },
                    keepUnlistedItems = { providerId, type ->
                        xtreamIndexBatcher.keepUnlistedRows(providerId, type.name)
                    },
                    countStoredItems = { providerId, type ->
                        if (type == ContentType.MOVIE) movieDao.getCount(providerId).first()
                        else seriesDao.getCount(providerId).first()
                    },
                    protectLockedCategoryItems = { providerId, type ->
                        if (type == ContentType.MOVIE) movieDao.protectItemsInProtectedCategories(providerId)
                        else seriesDao.protectItemsInProtectedCategories(providerId)
                    },
                    getCategories = { providerId, contentType ->
                        categoryDao.getByProviderAndTypeSync(providerId, contentType.name)
                    },
                    ensureCategoryShell = { provider, api, contentType, now, onProgress ->
                        xtreamCatalogSectionExecutor.syncCategoryShell(
                            provider = provider,
                            api = api,
                            contentType = contentType,
                            label = xtreamIndexSectionLabel(contentType),
                            now = now,
                            onProgress = onProgress
                        ).getOrThrow()
                    },
                    getJob = { providerId, contentType ->
                        xtreamIndexJobDao.get(providerId, contentType.name)
                    },
                    shouldRunSummary = catalogIndexJobStore::shouldRunSummary,
                    fetchMovieCategory = { provider, api, category ->
                        fetchMovieCategoryOutcome(provider, api, category.toXtreamCategory())
                    },
                    fetchSeriesCategory = { provider, api, category ->
                        fetchSeriesCategoryOutcome(provider, api, category.toXtreamCategory())
                    },
                    upsertMovieSummaryBatch = { providerId, movies, indexedAt ->
                        upsertXtreamMovieSummaryBatch(
                            providerId = providerId,
                            movies = movies,
                            indexedAt = indexedAt,
                            restoreWatchProgress = false
                        )
                    },
                    upsertSeriesSummaryBatch = ::upsertXtreamSeriesSummaryBatch,
                    streamMovies = { _, api, adultCategoryIds, onSkippedRows, onBatch ->
                        api.streamVodSummaries(
                            adultCategoryIds = adultCategoryIds,
                            onSkippedRows = onSkippedRows,
                            onBatch = onBatch
                        )
                    },
                    streamSeries = { _, api, adultCategoryIds, onSkippedRows, onBatch ->
                        api.streamSeriesSummaries(
                            adultCategoryIds = adultCategoryIds,
                            onSkippedRows = onSkippedRows,
                            onBatch = onBatch
                        )
                    },
                    upsertJob = catalogIndexJobStore::upsert,
                    updateSummaryMetadata = ::updateXtreamSummaryMetadata,
                    scheduleIndex = { providerId, contentType ->
                        scheduleXtreamIndexSync(providerId, contentType, force = false)
                    },
                    progress = ::progress,
                    restoreMovieWatchProgress = { providerId -> movieDao.restoreWatchProgress(providerId) },
                    sanitize = ::sanitizeThrowableMessage,
                    log = { message -> Log.i(TAG, message) }
                )
            )
        )
    }
    private val m3uImporter = SyncManagerM3uImporter(
        m3uParser = m3uParser,
        // Playlists can be tens of MB: download them without the shared HTTP disk cache (NET-07).
        okHttpClient = okHttpClient.newBuilder().cache(null).build(),
        syncCatalogStore = syncCatalogStore,
        retryTransient = { block -> retryTransient(block = block) },
        progress = ::progress,
        emitProgress = ::emitProviderProgress,
        classificationDao = m3uClassificationDao,
        classificationRepository = m3uClassificationRepository,
        identityRekeyer = m3uClassificationDao?.let { dao -> M3uIdentityRekeyer(dao, transactionRunner) }
    )
    private val m3uCatalogExecutor by lazy {
        M3uCatalogSyncExecutor(
            importer = m3uImporter,
            syncMetadataRepository = syncMetadataRepository,
            epgSourceRepository = epgSourceRepository,
            countPrograms = { providerId -> programDao.countByProvider(providerId) },
            shouldSyncEpgUpfront = ::shouldSyncEpgUpfront,
            updateEpgJobState = ::updateXtreamEpgJobState,
            refreshGuide = providerEpgExecutor::syncM3uProviderEpg,
            markBackgroundEpgQueued = { providerId, now ->
                upsertXtreamIndexJob(
                    providerId = providerId,
                    section = "EPG",
                    state = "QUEUED",
                    now = now,
                    totalCategories = 1,
                    completedCategories = 0,
                    nextCategoryIndex = 0,
                    failedCategories = 0,
                    lastAttemptAt = now,
                    lastError = null
                )
            },
            progress = ::progress,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage
        )
    }
    private val jellyfinCatalogExecutor by lazy {
        JellyfinCatalogSyncExecutor(
            jellyfinProvider = jellyfinProvider,
            credentialCrypto = credentialCrypto,
            syncCatalogStore = syncCatalogStore,
            catalogSyncDao = catalogSyncDao,
            providerWorkflowDao = providerWorkflowDao,
            syncMetadataRepository = syncMetadataRepository,
            movieDao = movieDao,
            seriesDao = seriesDao,
            progress = ::progress
        )
    }
    private val xtreamSupport = SyncManagerXtreamSupport(
        adaptiveSyncPolicy = xtreamAdaptiveSyncPolicy,
        shouldRememberSequentialPreference = ::shouldRememberSequentialPreference,
        sanitizeThrowableMessage = ::sanitizeThrowableMessage,
        progress = ::progress,
        movieRequestTimeoutMillis = XTREAM_MOVIE_REQUEST_TIMEOUT_MILLIS,
        seriesRequestTimeoutMillis = XTREAM_SERIES_REQUEST_TIMEOUT_MILLIS
    )
    private val providerEpgExecutor by lazy {
        ProviderEpgSyncExecutor(
            preferencesRepository = preferencesRepository,
            epgRepository = epgRepository,
            epgSourceRepository = epgSourceRepository,
            channelDao = channelDao,
            programDao = programDao,
            transactionRunner = transactionRunner,
            syncMetadataRepository = syncMetadataRepository,
            stalkerPortalStateStore = stalkerPortalStateStore,
            stalkerRequestCoordinator = stalkerRequestCoordinator,
            createStalkerProvider = ::createStalkerSyncProvider,
            xtreamSupport = xtreamSupport,
            progress = ::guideProgress,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage
        )
    }
    private val xtreamCatalogSectionExecutor by lazy {
        XtreamCatalogSectionExecutor(
            preferencesRepository = preferencesRepository,
            syncMetadataRepository = syncMetadataRepository,
            syncCatalogStore = syncCatalogStore,
            createProvider = ::createXtreamSyncProvider,
            markIndexRunning = { providerId, contentType, now ->
                upsertXtreamIndexJob(
                    providerId = providerId,
                    section = contentType.name,
                    state = "RUNNING",
                    now = now,
                    lastAttemptAt = now
                )
            },
            markIndexQueued = { providerId, contentType, now, totalCategories ->
                upsertXtreamIndexJob(
                    providerId = providerId,
                    section = contentType.name,
                    state = "QUEUED",
                    now = now,
                    totalCategories = totalCategories,
                    completedCategories = 0,
                    nextCategoryIndex = 0,
                    failedCategories = 0,
                    indexedRows = 0,
                    skippedMalformedRows = 0,
                    lastAttemptAt = now,
                    lastError = null
                )
            },
            markIndexFailure = { providerId, contentType, now, error ->
                upsertXtreamIndexJob(
                    providerId = providerId,
                    section = contentType.name,
                    state = XtreamIndexRecoveryPolicy.failureState(error),
                    now = now,
                    lastAttemptAt = now,
                    lastError = sanitizeThrowableMessage(error)
                )
            },
            progress = ::progress,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage,
            userMessage = { error, fallback -> syncErrorSanitizer.userMessage(error, fallback) },
            hasPendingIndex = { providerId, section ->
                xtreamIndexJobDao.get(providerId, section.name)?.state in setOf(
                    "QUEUED", "RUNNING", "PARTIAL", "STALE", "FAILED_RETRYABLE"
                )
            }
        )
    }
    private val stalkerCatalogSectionExecutor by lazy {
        StalkerCatalogSectionExecutor(
            movieCategoryHydrationDao = movieCategoryHydrationDao,
            seriesCategoryHydrationDao = seriesCategoryHydrationDao,
            syncCatalogStore = syncCatalogStore,
            movieDao = movieDao,
            seriesDao = seriesDao,
            syncMetadataRepository = syncMetadataRepository,
            markRowsStale = { providerId, type ->
                xtreamIndexBatcher.markRowsStale(providerId, type.name).let { }
            },
            createProvider = ::createStalkerSyncProvider,
            updateIndexJob = { providerId, contentType, totalCategories, now ->
                upsertXtreamIndexJob(
                    providerId = providerId,
                    section = contentType.name,
                    state = "QUEUED",
                    now = now,
                    totalCategories = totalCategories,
                    completedCategories = 0,
                    nextCategoryIndex = 0,
                    failedCategories = 0,
                    indexedRows = 0,
                    skippedMalformedRows = 0,
                    deletedPrunedRows = 0,
                    clearPriority = true,
                    lastAttemptAt = now,
                    lastError = null
                )
            },
            emitSectionProgress = { providerId, section, total, itemsIndexed ->
                emitCatalogSyncProgress(
                    providerId,
                    section = section,
                    total = total,
                    itemsIndexed = itemsIndexed
                )
            },
            progress = ::progress,
            hasPendingIndex = { providerId, section ->
                stalkerIndexJobStore.get(providerId, section)?.state in setOf(
                    com.streamvault.domain.model.StalkerIndexState.QUEUED,
                    com.streamvault.domain.model.StalkerIndexState.RUNNING,
                    com.streamvault.domain.model.StalkerIndexState.RETRY_WAIT
                )
            },
            invalidateUnifiedVod = { providerId -> vodCategoryHydrationDao.deleteByProvider(providerId) }
        )
    }
    private val xtreamCatalogExecutor by lazy {
        XtreamCatalogSyncExecutor(
            applicationContext = applicationContext,
            preferencesRepository = preferencesRepository,
            syncMetadataRepository = syncMetadataRepository,
            channelDao = channelDao,
            categoryDao = categoryDao,
            xtreamLiveOnboardingDao = xtreamLiveOnboardingDao,
            configurationGeneration = { provider ->
                try {
                    syncProviderSnapshotAdapter.getSnapshot(provider.id)
                } catch (_: CredentialDecryptionException) {
                    // An edit is replacing the unreadable password, so the saved settings differ.
                    null
                }
                    ?.takeIf { it.configuration == syncProviderSnapshotAdapter.toSnapshot(provider).configuration }
                    ?.configurationGeneration
            },
            syncCatalogStore = syncCatalogStore,
            sectionExecutor = xtreamCatalogSectionExecutor,
            liveStrategy = xtreamLiveStrategy,
            catalogStrategySupport = catalogStrategySupport,
            createProvider = ::createXtreamSyncProvider,
            updateIndexJob = { update ->
                upsertXtreamIndexJob(
                    providerId = update.providerId,
                    section = update.section,
                    state = update.state,
                    now = update.now,
                    totalCategories = update.totalCategories,
                    completedCategories = update.completedCategories,
                    indexedRows = update.indexedRows,
                    lastAttemptAt = update.lastAttemptAt,
                    lastError = update.lastError
                )
            },
                    indexFailureState = XtreamIndexRecoveryPolicy::failureState,
            shouldRememberSequentialPreference = ::shouldRememberSequentialPreference,
            progress = ::progress,
            emitProgress = ::emitProviderProgress,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage,
            userMessage = { error, fallback -> syncErrorSanitizer.userMessage(error, fallback) },
            requiredHiddenCategoryIds = { providerId, type ->
                pendingBackupRestoreCoordinator?.requiredHiddenCategoryIds(providerId, type).orEmpty()
            }
        )
    }
    private val stalkerSyncExecutor by lazy {
        StalkerCatalogSyncExecutor(
            applicationContext = applicationContext,
            preferencesRepository = preferencesRepository,
            syncMetadataRepository = syncMetadataRepository,
            providerSnapshotRepository = providerSnapshotRepository,
            transactionRunner = transactionRunner,
            categoryDao = categoryDao,
            channelDao = channelDao,
            movieCategoryHydrationDao = movieCategoryHydrationDao,
            seriesCategoryHydrationDao = seriesCategoryHydrationDao,
            vodCategoryHydrationDao = vodCategoryHydrationDao,
            vodCatalogEntryDao = vodCatalogEntryDao,
            movieDao = movieDao,
            seriesDao = seriesDao,
            syncCatalogStore = syncCatalogStore,
            catalogStager = catalogStager,
            catalogStrategySupport = catalogStrategySupport,
            categoryRecoverySupport = xtreamSupport,
            sectionExecutor = stalkerCatalogSectionExecutor,
            readinessTracker = stalkerReadinessTracker,
            stalkerRequestCoordinator = stalkerRequestCoordinator,
            liveCategoryRetryDao = stalkerLiveCategoryRetryDao,
            createProvider = ::createStalkerSyncProvider,
            syncProviderEpg = providerEpgExecutor::syncStalkerProviderEpg,
            progress = ::progress,
            emitCatalogProgress = { providerId, section, total, itemsIndexed ->
                emitCatalogSyncProgress(providerId, section, total ?: 0, itemsIndexed ?: 0)
            },
            categoryFailureWarning = ::categoryFailureWarning,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage,
            requiredHiddenCategoryIds = { providerId, type ->
                pendingBackupRestoreCoordinator?.requiredHiddenCategoryIds(providerId, type).orEmpty()
            },
            prepareVodCatalog = { provider, fresh, sections, onProgress ->
                coroutineScope {
                    sections.map { type -> async {
                        withStalkerIndexSectionLock(provider.id, type) {
                            stalkerIncrementalIndexExecutor.prepareCatalog(
                                provider, createStalkerSyncProvider(provider), type, fresh, onProgress
                            )
                        }
                    } }.awaitAll()
                }
            }
        )
    }
    private val syncCoordinator: SyncCoordinator by lazy {
        SyncCoordinator(
            CatalogSyncPlanAssembler(
                delegate = SyncManagerPlanDelegate(
                    snapshotAdapter = syncProviderSnapshotAdapter,
                    syncMetadataRepository = syncMetadataRepository,
                    xtreamCatalogExecutor = xtreamCatalogExecutor,
                    xtreamCatalogSectionExecutor = xtreamCatalogSectionExecutor,
                    providerEpgExecutor = providerEpgExecutor,
                    m3uCatalogExecutor = m3uCatalogExecutor,
                    stalkerSyncExecutor = stalkerSyncExecutor,
                    stalkerCatalogSectionExecutor = stalkerCatalogSectionExecutor,
                    jellyfinCatalogExecutor = jellyfinCatalogExecutor
                )
            ).create(),
            continuationScheduler = ProviderContinuationScheduler(providerSyncWorkScheduler)
        )
    }

    private suspend fun loadCompatibilityProvider(providerId: Long): Provider? =
        syncProviderSnapshotAdapter.getLegacyProvider(providerId)

    /** An unreadable stored password is a failed sync with a message, never an exception for the caller. */
    private suspend fun <T> reportingUnreadableCredentials(
        providerId: Long,
        block: suspend () -> Result<T>
    ): Result<T> = try {
        block()
    } catch (error: CredentialDecryptionException) {
        Log.w(TAG, "Provider $providerId cannot sync: its stored credentials are unreadable.")
        Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
    }

    /** [withProviderLock] for work that signs in to the provider. */
    private suspend fun <T> withProviderSignInLock(providerId: Long, block: suspend () -> Result<T>): Result<T> =
        reportingUnreadableCredentials(providerId) { withProviderLock(providerId, block) }

    val syncStatesByProvider: StateFlow<Map<Long, SyncState>> =
        syncStatusPublicationCoordinator.syncStatesByProvider

    private val vodCategoryHydrationCoordinator by lazy {
        VodCategoryHydrationCoordinator(
            providerSyncLocks = providerSyncLocks,
            categoryDao = categoryDao,
            movieCategoryHydrationDao = movieCategoryHydrationDao,
            seriesCategoryHydrationDao = seriesCategoryHydrationDao,
            vodCategoryHydrationDao = vodCategoryHydrationDao,
            movieDao = movieDao,
            seriesDao = seriesDao,
            vodCatalogEntryDao = vodCatalogEntryDao,
            transactionRunner = transactionRunner,
            loadProvider = ::loadCompatibilityProvider,
            createProvider = ::createStalkerSyncProvider
        )
    }

    override suspend fun hydrateUnifiedVodCategory(
        providerId: Long,
        categoryId: Long,
        request: com.streamvault.domain.model.VodCategoryHydrationRequest
    ): Result<Unit> {
        // VOD switched off for this provider: skipped, not an error, no request.
        if (providerSectionGate.policy(providerId)?.vodEnabled == false) return Result.success(Unit)
        return reportingUnreadableCredentials(providerId) {
            vodCategoryHydrationCoordinator.hydrateUnifiedVodCategory(providerId, categoryId, request)
        }.alsoApplyPendingRestore(providerId)
    }

    override suspend fun hydrateSplitVodCategory(
        providerId: Long,
        movieCategoryId: Long,
        request: com.streamvault.domain.model.VodCategoryHydrationRequest,
        requestedProjection: ContentType
    ): Result<Unit> {
        if (!providerSectionGate.allows(providerId, requestedProjection)) return Result.success(Unit)
        return reportingUnreadableCredentials(providerId) {
            vodCategoryHydrationCoordinator.hydrateSplitVodCategory(providerId, movieCategoryId, request, requestedProjection)
        }.alsoApplyPendingRestore(providerId)
    }

    override suspend fun hydrateSplitVodSeriesCategory(
        providerId: Long,
        seriesCategoryId: Long,
        request: com.streamvault.domain.model.VodCategoryHydrationRequest
    ): Result<Unit> {
        if (!providerSectionGate.allows(providerId, ContentType.SERIES)) return Result.success(Unit)
        return reportingUnreadableCredentials(providerId) {
            vodCategoryHydrationCoordinator.hydrateSplitVodSeriesCategory(providerId, seriesCategoryId, request)
        }.alsoApplyPendingRestore(providerId)
    }

    private suspend fun Result<Unit>.alsoApplyPendingRestore(providerId: Long): Result<Unit> {
        if (this is Result.Success) {
            val startedAt = System.currentTimeMillis()
            pendingBackupRestoreCoordinator?.applyForProvider(providerId)
            Log.i(TAG, "backup restore resolution provider=$providerId took=${System.currentTimeMillis() - startedAt}ms")
        }
        return this
    }

    private val xtreamCatalogHttpService: OkHttpXtreamApiService by lazy {
        OkHttpXtreamApiService(
            client = okHttpClient,
            json = xtreamJson,
            defaultRequestProfile = buildAppRequestProfile(
                versionName = null,
                ownerTag = "sync/xtream"
            )
        )
    }
    private val xtreamCatalogApiService: XtreamApiService by lazy { xtreamCatalogHttpService }
    private val xtreamFetcher: SyncManagerXtreamFetcher by lazy {
        SyncManagerXtreamFetcher(
            xtreamCatalogApiService = xtreamCatalogApiService,
            xtreamCatalogHttpService = xtreamCatalogHttpService,
            xtreamSupport = xtreamSupport,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage
        )
    }
    private val catalogStrategySupport = SyncManagerCatalogStrategySupport(
        shouldRememberSequentialPreference = ::shouldRememberSequentialPreference,
        avoidFullCatalogCooldownMillis = XTREAM_AVOID_FULL_CATALOG_COOLDOWN_MILLIS
    )
    private val catalogStager = SyncManagerCatalogStager(
        syncCatalogStore = syncCatalogStore,
        fallbackStageBatchSize = XTREAM_FALLBACK_STAGE_BATCH_SIZE
    )
    private val xtreamLiveStrategy: SyncManagerXtreamLiveStrategy by lazy {
        SyncManagerXtreamLiveStrategy(
            xtreamCatalogApiService = xtreamCatalogApiService,
            xtreamCatalogHttpService = xtreamCatalogHttpService,
            xtreamAdaptiveSyncPolicy = xtreamAdaptiveSyncPolicy,
            xtreamSupport = xtreamSupport,
            xtreamFetcher = xtreamFetcher,
            catalogStrategySupport = catalogStrategySupport,
            syncCatalogStore = syncCatalogStore,
            progress = ::progress,
            sanitizeThrowableMessage = ::sanitizeThrowableMessage,
            fullCatalogFallbackWarning = ::fullCatalogFallbackWarning,
            categoryFailureWarning = ::categoryFailureWarning,
            liveCategorySequentialModeWarning = LIVE_CATEGORY_SEQUENTIAL_MODE_WARNING,
            isCurrentlyLowOnMemory = applicationContext::isCurrentlyLowOnMemoryForSync,
            stageChannelItems = { id, items, seen, categories, session ->
                catalogStager.stageChannelItems(id, items, seen, categories, session, useLiveAdmissionCount = true)
            },
            emitProgress = ::emitProviderProgress,
            beforeBulkLiveBatch = { providerId ->
                if (kotlin.coroutines.coroutineContext[ProviderWorkflowExecutionContext]?.lease?.phase ==
                    com.streamvault.data.local.entity.ProviderWorkflowPhase.PRIMARY_CATALOG &&
                    AutomaticSyncExecution.automatic.get() == true &&
                    shouldYieldXtreamLiveBatch(true,
                        preferencesRepository.automaticSyncConfiguration.first().forProvider(providerId).deferWhileBusy,
                        com.streamvault.domain.sync.AutomaticSyncActivity.hasPlayback)) {
                    throw XtreamLivePlaybackDeferredException()
                }
            }
        )
    }

    override fun syncStateForProvider(providerId: Long): Flow<SyncState> =
        syncStatesByProvider.map { states -> states[providerId] ?: SyncState.Idle }

    override fun currentSyncState(providerId: Long): SyncState =
        syncStatusPublicationCoordinator.currentSyncState(providerId)

    /** Returns true if any provider sync mutex is currently held (used by DatabaseMaintenanceManager). */
    fun isAnySyncActive(): Boolean = providerWorkLocks.isAnyWorkActiveOrWaiting()

    private suspend fun <T> withProviderLock(providerId: Long, block: suspend () -> T): T {
        return providerWorkLocks.withProviderLock(providerId, block)
    }

    /** Lock order is provider lock, then Stalker guide lock (same as [onProviderDeleted]). */
    private suspend fun <T> withStalkerGuideLaneIf(enabled: Boolean, providerId: Long, block: suspend () -> T): T =
        if (enabled) providerWorkLocks.withStalkerGuideLock(providerId, block) else block()

    private suspend fun <T> withStalkerIndexSectionLock(
        providerId: Long,
        section: ContentType,
        block: suspend () -> T
    ): T {
        return providerSyncLocks.withStalkerIndexSectionLock(providerId, section, block)
    }

    private suspend fun <T> withStalkerSummaryProviderLock(providerId: Long, block: suspend () -> T): T {
        return providerSyncLocks.withStalkerSummaryLock(providerId, block)
    }

    private suspend fun <T> withStalkerSummaryLock(
        providerId: Long,
        section: ContentType?,
        block: suspend () -> T
    ): T = withProviderLock(providerId) {
        when (section) {
            ContentType.MOVIE,
            ContentType.SERIES -> withStalkerSummaryProviderLock(providerId, block)
            else -> block()
        }
    }

    private suspend fun <T> withStalkerFetchPermit(
        provider: Provider,
        contentType: ContentType,
        categoryId: Long,
        page: Int,
        block: suspend () -> T
    ): T = stalkerRequestCoordinator.execute(
        providerId = provider.id,
        priority = StalkerRequestPriority.BACKGROUND_INDEX,
        descriptor = StalkerRequestDescriptor(
            contentType = contentType.name,
            action = "INDEX_PAGE",
            categoryKey = categoryId.toString(),
            page = page
        )
    ) { block() }

    suspend fun runWhenNoSyncActive(block: suspend () -> Boolean): Boolean =
        providerWorkLocks.runWhenNoWorkActive(block)

    override suspend fun onProviderDeleted(providerId: Long) {
        runCatching { providerSyncWorkScheduler.cancelBackgroundEpg(providerId) }
            .onFailure { error -> Log.w(TAG, "Failed to cancel background EPG work: ${sanitizeThrowableMessage(error)}") }
        runCatching { providerSyncWorkScheduler.cancelStalkerIndex(providerId) }
            .onFailure { error -> Log.w(TAG, "Failed to cancel Stalker index work: ${sanitizeThrowableMessage(error)}") }
        withProviderLock(providerId) {
            providerWorkLocks.withStalkerGuideLock(providerId) {
                resetState(providerId)
                stalkerReadinessTracker.clear(providerId)
                xtreamAdaptiveSyncPolicy.forgetProvider(providerId)
                accountCheckedAt.remove(providerId)
                syncCatalogStore.clearProviderStaging(providerId)
                epgRepository.onProviderDeleted(providerId)
            }
        }
        providerSyncLocks.forgetProvider(providerId)
        providerWorkLocks.forgetProvider(providerId)
        stalkerPlaybackCapabilityCache.invalidate(providerId)
        stalkerRequestCoordinator.forgetProvider(providerId)
        StalkerTrafficCoordinator.forgetProvider(providerId)
        StalkerProvider.clearCachesForProvider(providerId)
    }

    override fun scheduleAutomaticSyncCheck() { ProviderSyncWorker.enqueueForegroundCheck(applicationContext) }

    override fun scheduleManualEpgSync(providerId: Long) {
        providerSyncWorkScheduler.scheduleManualEpg(providerId)
    }

    override fun scheduleBackgroundEpgSync(providerId: Long) {
        runCatching {
            providerSyncWorkScheduler.scheduleBackgroundEpg(providerId)
        }.onFailure { error ->
            Log.w(TAG, "Failed to schedule background EPG sync for provider $providerId: ${sanitizeThrowableMessage(error)}")
        }
    }

    override fun scheduleProviderSyncResume(
        providerId: Long,
        configurationGeneration: Long?
    ) {
        runCatching {
            providerSyncWorkScheduler.scheduleProviderResume(providerId, configurationGeneration)
        }.onFailure { error ->
            Log.w(TAG, "Failed to schedule provider resume work for provider $providerId: ${sanitizeThrowableMessage(error)}")
        }
    }

    override fun scheduleXtreamIndexSync(providerId: Long, section: ContentType?, force: Boolean) {
        runCatching {
            providerSyncWorkScheduler.scheduleXtreamIndex(providerId, section, force)
        }.onFailure { error ->
            Log.w(TAG, "Failed to schedule Xtream index work for provider $providerId (${section?.name ?: "all"}): ${sanitizeThrowableMessage(error)}")
        }
    }

    override fun scheduleStalkerIndexSync(
        providerId: Long,
        section: ContentType?,
        force: Boolean,
        initialDelaySeconds: Long,
        appendSuccessor: Boolean
    ) {
        runCatching {
            providerSyncWorkScheduler.scheduleStalkerIndex(
                providerId = providerId,
                force = force,
                initialDelaySeconds = initialDelaySeconds,
                appendSuccessor = appendSuccessor
            )
        }.onFailure { error ->
            Log.w(TAG, "Failed to schedule Stalker index work for provider $providerId (${section?.name ?: "all"}): ${sanitizeThrowableMessage(error)}")
        }
    }

    fun noteStalkerPlaybackStarted(providerId: Long) {
        StalkerTrafficCoordinator.notePlaybackStarted(providerId)
    }

    suspend fun noteStalkerPlaybackStopped(providerId: Long) {
        StalkerTrafficCoordinator.notePlaybackStopped(providerId)
        // With both VOD sections off there is no index to resume.
        if (providerSectionGate.policy(providerId)?.vodEnabled == false) return
        scheduleStalkerIndexSync(providerId = providerId)
    }

    override suspend fun prioritizeXtreamIndexCategory(
        providerId: Long,
        section: ContentType,
        categoryId: Long
    ) {
        if (section != ContentType.MOVIE && section != ContentType.SERIES) return
        if (!providerSectionGate.allows(providerId, section)) return
        val now = System.currentTimeMillis()
        val updated = xtreamIndexJobDao.requestCategoryPriority(
            providerId = providerId,
            section = section.name,
            categoryId = categoryId,
            requestedAt = now
        )
        if (updated == 0) {
            upsertXtreamIndexJob(
                providerId = providerId,
                section = section.name,
                state = "QUEUED",
                now = now,
                priorityCategoryId = categoryId,
                priorityRequestedAt = now
            )
        }
        scheduleXtreamIndexSync(providerId, section, force = false)
    }

    override suspend fun prioritizeStalkerIndexCategory(
        providerId: Long,
        section: ContentType,
        categoryId: Long
    ) {
        if (providerId <= 0L || categoryId == Long.MIN_VALUE) return
        if (section != ContentType.MOVIE && section != ContentType.SERIES) return
        if (!providerSectionGate.allows(providerId, section)) return
        StalkerCatalogPriority.select(providerId, section, categoryId)
    }

    override suspend fun syncEpg(
        providerId: Long,
        force: Boolean,
        onProgress: ((String) -> Unit)?
    ): com.streamvault.domain.model.Result<Unit> {
        val providerEntity = providerDao.getById(providerId)
            ?: return com.streamvault.domain.model.Result.error("Provider $providerId not found")
        // A switched-off guide (or Live) is skipped: success, no request, no state, no job attempt.
        if (!providerSectionGate.guideEnabled(providerId)) return Result.success(Unit)

        val sync: suspend () -> Result<Unit> = {
            val freshProviderEntity = providerDao.getById(providerId)
            if (freshProviderEntity == null) Result.error("Provider $providerId not found")
            else syncEpgLocked(freshProviderEntity, force, onProgress)
        }
        return reportingUnreadableCredentials(providerId) {
            if (providerEntity.type == ProviderType.STALKER_PORTAL) {
                providerWorkLocks.withStalkerGuideLock(providerId, sync)
            } else {
                withProviderLock(providerId, sync)
            }
        }
    }

    private suspend fun syncEpgLocked(
        providerEntity: com.streamvault.data.local.entity.ProviderEntity,
        force: Boolean,
        onProgress: ((String) -> Unit)?
    ): com.streamvault.domain.model.Result<Unit> {
        val provider = loadCompatibilityProvider(providerEntity.id)
            ?: return Result.error("Provider ${providerEntity.id} has no typed configuration")
        val providerId = provider.id

        val startedAt = System.currentTimeMillis()
        updateXtreamEpgJobState(
            provider = provider,
            state = "RUNNING",
            now = startedAt,
            lastAttemptAt = startedAt,
            lastError = null
        )
        val stateSession = syncStatusPublicationCoordinator.beginStateSession(providerId, SyncStateLane.GUIDE)
        publishSyncState(stateSession, SyncState.Syncing(syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_EPG)))

        return try {
            val snapshot = syncProviderSnapshotAdapter.getSnapshot(providerId)
                ?: syncProviderSnapshotAdapter.toSnapshot(provider)
            val epgResult = when (val result = syncCoordinator.syncGuide(
                ProviderGuideSyncRequest(
                    snapshot = snapshot,
                    force = force,
                    now = startedAt,
                    onProgress = onProgress
                )
            )) {
                is CapabilityResolution.Available -> result.capability
                is CapabilityResolution.ConfigurationError -> return failGuideResolution(provider, stateSession, result.reason)
                is CapabilityResolution.Restricted -> return failGuideResolution(provider, stateSession, result.reason)
                is CapabilityResolution.Unsupported -> return failGuideResolution(provider, stateSession, result.reason)
            }
            val finishedAt = System.currentTimeMillis()
            val epgCount = programDao.countByProvider(providerId)
            updateXtreamEpgJobState(
                provider = provider,
                state = when {
                    epgResult.warnings.isEmpty() -> "SUCCESS"
                    epgResult.hasRetryableFailure -> "FAILED_RETRYABLE"
                    else -> "PARTIAL"
                },
                now = finishedAt,
                indexedRows = epgCount,
                lastSuccessAt = finishedAt.takeIf { epgResult.warnings.isEmpty() },
                lastError = epgResult.warnings.takeIf { it.isNotEmpty() }?.joinToString("; ")
            )
            updateSyncStatusMetadata(
                providerId = providerId,
                status = if (epgResult.warnings.isEmpty()) "SUCCESS" else "PARTIAL"
            )
            publishSyncState(
                stateSession,
                if (epgResult.warnings.isEmpty()) {
                    SyncState.Success()
                } else {
                    SyncState.Partial(
                        message = "EPG sync completed with warnings",
                        warnings = epgResult.warnings,
                        hasRetryableEpgFailure = epgResult.hasRetryableFailure
                    )
                }
            )
            com.streamvault.domain.model.Result.success(Unit)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                updateXtreamEpgJobState(
                    provider = provider,
                    state = "FAILED_RETRYABLE",
                    now = System.currentTimeMillis(),
                    lastAttemptAt = startedAt
                )
            }
            syncStatusPublicationCoordinator.resetRun(stateSession)
            throw e
        } catch (e: Exception) {
            val safeMessage = syncErrorSanitizer.userMessage(e, "EPG sync failed")
            Log.e(TAG, "EPG sync failed for provider $providerId: ${syncErrorSanitizer.throwableMessage(e)}")
            val failedAt = System.currentTimeMillis()
            updateXtreamEpgJobState(
                provider = provider,
                state = if (isRetryableEpgException(e)) "FAILED_RETRYABLE" else "FAILED_PERMANENT",
                now = failedAt,
                indexedRows = programDao.countByProvider(providerId),
                lastError = safeMessage
            )
            updateSyncStatusMetadata(providerId = providerId, status = syncFailureStatus(provider, e))
            publishSyncState(stateSession, SyncState.Error(safeMessage, e))
            com.streamvault.domain.model.Result.error(safeMessage, e)
        } finally {
            finishSyncStateSession(stateSession)
        }
    }

    private suspend fun failGuideResolution(
        provider: Provider,
        stateSession: SyncStateSession,
        reason: String
    ): com.streamvault.domain.model.Result<Unit> {
        val failedAt = System.currentTimeMillis()
        updateXtreamEpgJobState(
            provider = provider,
            state = "FAILED_PERMANENT",
            now = failedAt,
            indexedRows = programDao.countByProvider(provider.id),
            lastError = reason
        )
        updateSyncStatusMetadata(providerId = provider.id, status = "FAILED_PERMANENT")
        publishSyncState(stateSession, SyncState.Error(reason))
        return Result.error(reason)
    }

    private suspend fun <T> failSectionResolution(
        providerId: Long,
        reason: String
    ): com.streamvault.domain.model.Result<T> {
        updateSyncStatusMetadata(providerId = providerId, status = "FAILED_PERMANENT")
        publishSyncState(providerId, SyncState.Error(reason))
        return Result.error(reason)
    }

    private fun shouldSyncEpgUpfront(provider: Provider): Boolean =
        provider.epgSyncMode == ProviderEpgSyncMode.UPFRONT && provider.contentPolicy().guideEnabled

    private suspend fun updateXtreamEpgJobState(
        provider: Provider,
        state: String,
        now: Long,
        indexedRows: Int? = null,
        lastAttemptAt: Long? = null,
        lastSuccessAt: Long? = null,
        lastError: String? = null
    ) {
        // Stalker guides are tracked too, so Settings can show their last guide failure.
        if (provider.type != ProviderType.XTREAM_CODES && provider.type != ProviderType.STALKER_PORTAL) return
        // SKIP still runs a guide pass (external sources + mapping), so its job state is tracked too.
        upsertXtreamIndexJob(
            providerId = provider.id,
            section = "EPG",
            state = state,
            now = now,
            totalCategories = 1,
            completedCategories = if (state == "SUCCESS") 1 else 0,
            nextCategoryIndex = if (state == "SUCCESS") 1 else 0,
            failedCategories = if (state == "FAILED_RETRYABLE" || state == "FAILED_PERMANENT") 1 else 0,
            indexedRows = indexedRows,
            lastAttemptAt = lastAttemptAt,
            lastSuccessAt = lastSuccessAt,
            lastError = lastError
        )
    }

    override suspend fun sync(
        providerId: Long,
        force: Boolean,
        epgSyncModeOverride: ProviderEpgSyncMode?,
        onProgress: ((String) -> Unit)?,
        trackInitialLiveOnboarding: Boolean
    ): com.streamvault.domain.model.Result<Unit> = sync(
        providerId = providerId,
        force = force,
        epgSyncModeOverride = epgSyncModeOverride,
        onProgress = onProgress,
        trackInitialLiveOnboarding = trackInitialLiveOnboarding,
        bootstrap = false
    )

    override suspend fun sync(
        providerId: Long,
        force: Boolean,
        epgSyncModeOverride: ProviderEpgSyncMode?,
        onProgress: ((String) -> Unit)?,
        trackInitialLiveOnboarding: Boolean,
        bootstrap: Boolean
    ): com.streamvault.domain.model.Result<Unit> = syncWithProviderOverride(
        providerId = providerId,
        force = force,
        epgSyncModeOverride = epgSyncModeOverride,
        onProgress = onProgress,
        trackInitialLiveOnboarding = trackInitialLiveOnboarding,
        bootstrap = bootstrap
    )

    /**
     * Runs a not-yet-committed configuration. The callback is invoked within the first catalog
     * transaction that publishes data, so callers can atomically promote the configuration.
     */
    override suspend fun syncWithProviderOverride(
        providerId: Long,
        force: Boolean,
        epgSyncModeOverride: ProviderEpgSyncMode?,
        onProgress: ((String) -> Unit)?,
        trackInitialLiveOnboarding: Boolean,
        providerOverride: Provider?,
        afterCatalogApply: (suspend () -> Unit)?
    ): com.streamvault.domain.model.Result<Unit> = syncWithProviderOverride(
        providerId = providerId,
        force = force,
        epgSyncModeOverride = epgSyncModeOverride,
        onProgress = onProgress,
        trackInitialLiveOnboarding = trackInitialLiveOnboarding,
        providerOverride = providerOverride,
        afterCatalogApply = afterCatalogApply,
        bootstrap = false
    )

    override suspend fun syncWithProviderOverride(
        providerId: Long,
        force: Boolean,
        epgSyncModeOverride: ProviderEpgSyncMode?,
        onProgress: ((String) -> Unit)?,
        trackInitialLiveOnboarding: Boolean,
        providerOverride: Provider?,
        afterCatalogApply: (suspend () -> Unit)?,
        bootstrap: Boolean
    ): com.streamvault.domain.model.Result<Unit> = syncProviderInternal(
        providerId, force, epgSyncModeOverride, onProgress,
        trackInitialLiveOnboarding, providerOverride, afterCatalogApply, bootstrap
    )

    override suspend fun resumePrimaryCatalog(providerId: Long, trackInitialLiveOnboarding: Boolean): Result<Unit> =
        syncProviderInternal(providerId, false, null, null, trackInitialLiveOnboarding, null, null, false, resumeOnly = true)

    override suspend fun resumeStalkerBootstrap(providerId: Long): Result<Unit> {
        val provider = try {
            loadCompatibilityProvider(providerId)
        } catch (error: CredentialDecryptionException) {
            return Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
        }
            ?: return Result.error("Provider $providerId has no typed configuration")
        if (provider.type != ProviderType.STALKER_PORTAL) {
            return Result.error("Provider $providerId is not a Stalker portal")
        }

        val policy = provider.contentPolicy()
        if (policy.liveEnabled && (syncMetadataRepository.getMetadata(providerId)?.lastLiveSuccess ?: 0L) <= 0L) {
            val live = syncSection(
                providerId = providerId,
                section = SyncRepairSection.LIVE
            )
            if (live is Result.Error) return live
            if (live is Result.Loading) return Result.error("Stalker live bootstrap resume did not complete")
            if ((syncMetadataRepository.getMetadata(providerId)?.lastLiveSuccess ?: 0L) <= 0L) {
                return Result.error("Stalker live bootstrap resume did not complete")
            }
        }

        if (policy.vodEnabled) {
            withStalkerSummaryLock(providerId, ContentType.MOVIE) {
                warmStalkerCategoryHeads(provider)
            }

            // Live is complete before the page-one VOD sweep. Start the full VOD walk only after
            // these category heads are committed, so they are immediately usable and Live setup
            // does not compete with the catalog crawl.
            scheduleStalkerIndexSync(providerId, section = null, force = false)
        }

        if (policy.guideEnabled) {
            when (provider.epgSyncMode) {
                ProviderEpgSyncMode.UPFRONT,
                ProviderEpgSyncMode.BACKGROUND,
                // SKIP stops only the portal's own guide (gated in ProviderEpgSyncExecutor); the
                // pass still refreshes assigned external sources and maps the new channels.
                ProviderEpgSyncMode.SKIP -> scheduleBackgroundEpgSync(providerId)
            }
        }
        return Result.success(Unit)
    }

    /** Caller owns the provider lane; sections share wire admission but keep their own cursors. */
    private suspend fun warmStalkerCategoryHeads(provider: Provider, sections: List<ContentType>? = null) {
        val policy = provider.contentPolicy()
        val headSections = (sections ?: if (provider.catalogLayout == CatalogLayout.UNIFIED_VOD) {
            listOf(ContentType.MOVIE)
        } else listOf(ContentType.MOVIE, ContentType.SERIES)).filter { policy.allows(it) }
        coroutineScope {
            headSections.map { contentType -> async {
                withStalkerIndexSectionLock(provider.id, contentType) {
                    runSuspendCatching {
                        stalkerIncrementalIndexExecutor.processCategoryHeads(
                            provider, createStalkerSyncProvider(provider), contentType, null
                        )
                    }.exceptionOrNull()?.let { error ->
                        Log.w(TAG, "Initial Stalker ${contentType.name} category heads failed for provider ${provider.id}: ${sanitizeThrowableMessage(error)}")
                    }
                }
            } }.awaitAll()
        }
    }

    private suspend fun syncProviderInternal(
        providerId: Long,
        force: Boolean,
        epgSyncModeOverride: ProviderEpgSyncMode?,
        onProgress: ((String) -> Unit)?,
        trackInitialLiveOnboarding: Boolean,
        providerOverride: Provider?,
        afterCatalogApply: (suspend () -> Unit)?,
        bootstrap: Boolean,
        resumeOnly: Boolean = false
    ): Result<Unit> = withProviderSignInLock(providerId) lock@{
        var progressSession: SyncProgressSession? = null
        try {
            val providerEntity = providerDao.getById(providerId)
                ?: return@lock com.streamvault.domain.model.Result.error("Provider $providerId not found")

            if (resumeOnly) Log.i(TAG, "Primary resume provider=$providerId active=${providerEntity.isActive} status=${providerEntity.status}")
            if (resumeOnly && providerEntity.type == ProviderType.XTREAM_CODES &&
                providerEntity.status in setOf(com.streamvault.domain.model.ProviderStatus.ACTIVE, com.streamvault.domain.model.ProviderStatus.PARTIAL) &&
                xtreamLiveOnboardingDao.getIncompleteByProvider(providerId) == null
            ) {
                val metadata = syncMetadataRepository.getMetadata(providerId)
                // A launch recovery worker can observe onboarding mid-sync and then wait on
                // this provider lock. If the foreground import completes while it waits, a
                // category fallback may leave the overall sync PARTIAL even though it committed
                // the full live catalog. Treat that completed onboarding as a reason to
                // coalesce the queued resume, provided the durable live snapshot is complete.
                val onboardingCompletedWhileQueued = trackInitialLiveOnboarding
                if (metadata != null &&
                    (metadata.lastSyncStatus == "SUCCESS" || onboardingCompletedWhileQueued) &&
                    !ContentCachePolicy.shouldRefresh(metadata.lastLiveSuccess, ContentCachePolicy.CATALOG_TTL_MILLIS, System.currentTimeMillis()) &&
                    metadata.lastLiveSync <= metadata.lastLiveSuccess &&
                    channelDao.countByProvider(providerId) == metadata.liveCount
                ) {
                    Log.i(
                        TAG,
                        if (onboardingCompletedWhileQueued) {
                            "Xtream primary resume coalesced provider=$providerId; onboarding completed while queued."
                        } else {
                            "Xtream primary resume coalesced provider=$providerId."
                        }
                    )
                    return@lock Result.success(Unit)
                }
            }

            require(providerOverride == null || providerOverride.id == providerId) {
                "Provider override must match the requested provider ID."
            }
            val provider = (providerOverride ?: loadCompatibilityProvider(providerId)
                ?: return@lock Result.error("Provider $providerId has no typed configuration"))
                .let { resolvedProvider ->
                    resolvedProvider.copy(
                        epgSyncMode = epgSyncModeOverride ?: resolvedProvider.epgSyncMode
                    )
                }
            val catalogCommitGate = CatalogCommitGate(afterCatalogApply ?: {})
            progressSession = beginProgressSession(providerId)
            publishSyncState(providerId, SyncState.Syncing(syncMessage(SyncMessageCode.PROGRESS_STARTING)))

            val snapshot = if (providerOverride != null) {
                syncProviderSnapshotAdapter.toSnapshot(provider)
            } else {
                syncProviderSnapshotAdapter.getSnapshot(providerId)
                    ?: syncProviderSnapshotAdapter.toSnapshot(provider)
            }
            try {
                // Setup and edits pass a candidate which has just logged in.
                if (providerOverride == null) refreshXtreamAccount(provider)
                // An edit sync commits its candidate configuration inside the first catalog
                // transaction, so catalog writes must judge sections by the candidate until then.
                val candidatePolicy = providerOverride?.let { CandidatePolicyContext(providerId, it.contentPolicy()) }
                val outcome = withContext(Dispatchers.IO + (candidatePolicy ?: kotlin.coroutines.EmptyCoroutineContext)) {
                    when (val resolution = syncCoordinator.syncFull(
                        FullProviderSyncRequest(
                            snapshot = snapshot,
                            force = force,
                            onProgress = onProgress,
                            trackInitialLiveOnboarding = trackInitialLiveOnboarding,
                            bootstrap = bootstrap,
                            deferProviderStateUntilCatalogCommit = providerOverride != null,
                            afterCatalogApply = if (afterCatalogApply != null) catalogCommitGate::apply else null
                        )
                    )) {
                        is CapabilityResolution.Available -> resolution.capability
                        is CapabilityResolution.ConfigurationError -> throw IllegalStateException(resolution.reason)
                        is CapabilityResolution.Restricted -> throw IllegalStateException(resolution.reason)
                        is CapabilityResolution.Unsupported -> throw IllegalStateException(resolution.reason)
                    }
                }
                transactionRunner.inTransaction {
                    providerWorkflowCommitFence.assertCanCommit(providerId)
                    // A candidate configuration which produced no catalog is not committed. Do
                    // not make the previous provider look freshly synced in that case.
                    if (
                        !outcome.requiresPartialActivation &&
                        (providerOverride == null || catalogCommitGate.hasApplied)
                    ) {
                        providerDao.updateSyncTime(providerId, System.currentTimeMillis())
                    }
                    updateSyncStatusMetadata(
                        providerId = providerId,
                        status = if (outcome.requiresPartialActivation) "PARTIAL" else "SUCCESS"
                    )
                }
                val restoreStartedAt = System.currentTimeMillis()
                progress(providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESTORING_BACKUP))
                pendingBackupRestoreCoordinator?.applyForProvider(providerId, countAttempt = true)
                Log.i(TAG, "backup restore resolution provider=$providerId took=${System.currentTimeMillis() - restoreStartedAt}ms")
                publishSyncState(providerId, if (outcome.requiresPartialActivation) {
                    SyncState.Partial("Sync completed with warnings", outcome.warnings)
                } else {
                    SyncState.Success(notices = outcome.warnings)
                })
                com.streamvault.domain.model.Result.success(Unit)
            } catch (e: CancellationException) {
                progressSession?.let(syncStatusPublicationCoordinator::resetRun)
                throw e
            } catch (e: Exception) {
                val safeMessage = syncErrorSanitizer.userMessage(e, "Sync failed")
                Log.e(TAG, "Sync failed for provider $providerId: ${syncErrorSanitizer.throwableMessage(e)}")
                if (provider.type == ProviderType.XTREAM_CODES && trackInitialLiveOnboarding) {
                    xtreamCatalogExecutor.markInitialOnboardingFailure(provider, e)
                }
                updateSyncStatusMetadata(providerId = providerId, status = syncFailureStatus(provider, e))
                publishSyncState(providerId, SyncState.Error(safeMessage, e))
                com.streamvault.domain.model.Result.error(safeMessage, e)
            }
        } finally {
            progressSession?.let(::finishProgressSession)
        }
    }

    fun resetState(providerId: Long? = null) {
        syncStatusPublicationCoordinator.reset(providerId)
    }

    override fun allowManualRequests(providerId: Long) {
        xtreamAdaptiveSyncPolicy.allowRequestsNow(providerId)
    }

    override fun requestAccountCheck(providerId: Long) {
        accountCheckedAt.remove(providerId)
    }

    override suspend fun rebuildXtreamIndex(
        providerId: Long,
        onProgress: ((String) -> Unit)?
    ): Result<Unit> = rebuildIndex(providerId, onProgress).map { Unit }

    override suspend fun rebuildIndex(
        providerId: Long,
        onProgress: ((String) -> Unit)?
    ): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> = withProviderSignInLock(providerId) lock@{
        val providerEntity = providerDao.getById(providerId)
            ?: return@lock com.streamvault.domain.model.Result.error("Provider $providerId not found")
        if (providerEntity.type != ProviderType.XTREAM_CODES) {
            return@lock com.streamvault.domain.model.Result.error("Index rebuild is only available for Xtream providers")
        }

        val provider = loadCompatibilityProvider(providerId)
            ?: return@lock Result.error("Provider $providerId has no typed configuration")

        // Only enabled VOD sections are rebuilt; with both off there is nothing to do (a skip, not an error).
        val policy = provider.contentPolicy()
        if (!policy.moviesEnabled && !policy.seriesEnabled) {
            return@lock Result.success(com.streamvault.domain.sync.ProviderSectionSyncResult())
        }

        val progressSession = beginProgressSession(providerId)
        publishSyncState(providerId, SyncState.Syncing(syncMessage(SyncMessageCode.PROGRESS_PREPARING_INDEX_REBUILD)))
        val now = System.currentTimeMillis()
        val warnings = mutableListOf<String>()

        try {
            withContext(Dispatchers.IO) {
                progress(providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_MARKING_INDEX_STALE))
                val staleRows = listOfNotNull(
                    ContentType.MOVIE.takeIf { policy.moviesEnabled },
                    ContentType.SERIES.takeIf { policy.seriesEnabled }
                ).sumOf { type -> xtreamIndexBatcher.markRowsStale(providerId, type.name) }
                Log.i(TAG, "Marked $staleRows Xtream VOD/series index rows STALE_REMOTE for provider $providerId rebuild.")

                val useTextClassification = preferencesRepository.useXtreamTextClassification.first()
                val enableBase64TextCompatibility = preferencesRepository.xtreamBase64TextCompatibility.first()
                val api = createXtreamSyncProvider(provider, useTextClassification, enableBase64TextCompatibility)

                if (policy.moviesEnabled) xtreamCatalogSectionExecutor.syncCategoryShell(
                    provider = provider,
                    api = api,
                    contentType = ContentType.MOVIE,
                    label = "Movies",
                    now = now,
                    onProgress = onProgress
                ).getOrElse { error ->
                    warnings += syncMessage(SyncMessageCode.WARN_INDEX_REBUILD_NOT_QUEUED, syncSection("Movies"))
                    upsertXtreamIndexJob(
                        providerId = providerId,
                        section = ContentType.MOVIE.name,
                        state = XtreamIndexRecoveryPolicy.failureState(error),
                        now = now,
                        lastAttemptAt = now,
                        lastError = sanitizeThrowableMessage(error)
                    )
                    0
                }

                if (policy.seriesEnabled) xtreamCatalogSectionExecutor.syncCategoryShell(
                    provider = provider,
                    api = api,
                    contentType = ContentType.SERIES,
                    label = "Series",
                    now = now,
                    onProgress = onProgress
                ).getOrElse { error ->
                    warnings += syncMessage(SyncMessageCode.WARN_INDEX_REBUILD_NOT_QUEUED, syncSection("Series"))
                    upsertXtreamIndexJob(
                        providerId = providerId,
                        section = ContentType.SERIES.name,
                        state = XtreamIndexRecoveryPolicy.failureState(error),
                        now = now,
                        lastAttemptAt = now,
                        lastError = sanitizeThrowableMessage(error)
                    )
                    0
                }
                // Replace the previous chain once. A provider-wide worker handles both
                // rebuilt sections without the Series request cancelling Movies.
                scheduleXtreamIndexSync(providerId, section = null, force = true)

                syncStatusPublicationCoordinator.markMovieIndexRebuildAttempt(providerId, now)
            }
            updateSyncStatusMetadata(
                providerId = providerId,
                status = if (warnings.isEmpty()) "SUCCESS" else "PARTIAL"
            )
            publishSyncState(
                providerId,
                if (warnings.isEmpty()) {
                    SyncState.Success()
                } else {
                    SyncState.Partial("Index rebuild queued with warnings", warnings)
                }
            )
            Result.success(com.streamvault.domain.sync.ProviderSectionSyncResult(
                partial = warnings.isNotEmpty(), warnings = warnings, queued = true
            ))
        } catch (e: CancellationException) {
            syncStatusPublicationCoordinator.resetRun(progressSession)
            throw e
        } catch (e: Exception) {
            val safeMessage = syncErrorSanitizer.userMessage(e, "Index rebuild failed")
            Log.e(TAG, "Xtream index rebuild failed for provider $providerId: ${syncErrorSanitizer.throwableMessage(e)}")
            updateSyncStatusMetadata(providerId = providerId, status = syncFailureStatus(provider, e))
            publishSyncState(providerId, SyncState.Error(safeMessage, e))
            com.streamvault.domain.model.Result.error(safeMessage, e)
        } finally {
            finishProgressSession(progressSession)
        }
    }

    override suspend fun retrySection(
        providerId: Long,
        section: SyncRepairSection,
        syncReason: XtreamLiveSyncReason,
        onProgress: ((String) -> Unit)?
    ): com.streamvault.domain.model.Result<Unit> = when (val result = executeSection(
        providerId, section, syncReason, onProgress, retryFailedCategoriesOnly = true
    )) {
        is Result.Success -> Result.success(Unit)
        is Result.Error -> result
        Result.Loading -> Result.Loading
    }

    override suspend fun syncSection(
        providerId: Long,
        section: SyncRepairSection,
        onProgress: ((String) -> Unit)?
    ): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> = executeSection(
        providerId, section, XtreamLiveSyncReason.MANUAL_SETTINGS, onProgress,
        retryFailedCategoriesOnly = false
    )

    override suspend fun refreshPlaylistCatalog(providerId: Long, onProgress: ((String) -> Unit)?): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> =
        refreshPlaylist(providerId, live = true, movies = true, onProgress = onProgress)

    override suspend fun refreshScheduledPlaylist(providerId: Long, live: Boolean, movies: Boolean): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> =
        refreshPlaylist(providerId, live, movies, null)

    private suspend fun refreshPlaylist(providerId: Long, live: Boolean, movies: Boolean, onProgress: ((String) -> Unit)?): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> = withProviderLock(providerId) {
        val provider = loadCompatibilityProvider(providerId) ?: return@withProviderLock Result.error("Provider configuration is unavailable")
        val progressSession = beginProgressSession(providerId)
        publishSyncState(providerId, SyncState.Syncing(syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_PLAYLIST)))
        try {
            val outcome = m3uCatalogExecutor.refreshCatalog(provider, live, movies, onProgress)
            updateSyncStatusMetadata(
                providerId = providerId,
                status = if (outcome.requiresPartialActivation) "PARTIAL" else "SUCCESS"
            )
            recordRefreshedProviderRow(providerId, outcome.partial)
            // Favorites and history from a restored backup wait for the items to exist.
            progress(providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESTORING_BACKUP))
            pendingBackupRestoreCoordinator?.applyForProvider(providerId, countAttempt = true)
            publishSyncState(
                providerId,
                if (outcome.requiresPartialActivation) {
                    SyncState.Partial("Playlist refresh completed with warnings", outcome.warnings)
                } else {
                    SyncState.Success(notices = outcome.warnings)
                }
            )
            Result.success(com.streamvault.domain.sync.ProviderSectionSyncResult(partial = outcome.partial, warnings = outcome.warnings, catalogChanged = true))
        } catch (cancelled: CancellationException) {
            syncStatusPublicationCoordinator.resetRun(progressSession)
            throw cancelled
        } catch (error: Exception) {
            val safeMessage = syncErrorSanitizer.userMessage(error, "Playlist refresh failed")
            updateSyncStatusMetadata(providerId = providerId, status = syncFailureStatus(provider, error))
            publishSyncState(providerId, SyncState.Error(safeMessage, error))
            Result.error(safeMessage, error)
        } finally {
            finishProgressSession(progressSession)
        }
    }

    override suspend fun refreshScheduledSection(providerId: Long, section: SyncRepairSection): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> = executeSection(
        providerId, section, XtreamLiveSyncReason.BACKGROUND_STALE, null, retryFailedCategoriesOnly = false
    )

    private suspend fun executeSection(
        providerId: Long,
        section: SyncRepairSection,
        syncReason: XtreamLiveSyncReason,
        onProgress: ((String) -> Unit)?,
        retryFailedCategoriesOnly: Boolean
    ): Result<com.streamvault.domain.sync.ProviderSectionSyncResult> = withProviderSignInLock(providerId) lock@{
        val providerEntity = providerDao.getById(providerId)
            ?: return@lock com.streamvault.domain.model.Result.error("Provider $providerId not found")

        val resolvedProvider = loadCompatibilityProvider(providerId)
            ?: return@lock Result.error("Provider $providerId has no typed configuration")
        val provider = resolvedProvider
        // A switched-off section is a no-op, not an error: no request, no progress or state
        // publication, no warnings and no attempt recorded in sync metadata.
        if (provider.contentPolicy().disables(section)) {
            return@lock Result.success(com.streamvault.domain.sync.ProviderSectionSyncResult())
        }

        val progressSession = beginProgressSession(providerId)
        publishSyncState(providerId, SyncState.Syncing(syncMessage(SyncMessageCode.PROGRESS_RETRYING_SECTION, syncSection(section.name))))
        var epgAttemptAt = 0L
        var epgHasRetryableFailure = false

        suspend fun updateEpgJobState(
            state: String,
            now: Long,
            indexedRows: Int? = null,
            lastSuccessAt: Long? = null,
            lastError: String? = null
        ) {
            if (section != SyncRepairSection.EPG) return
            updateXtreamEpgJobState(
                provider = provider,
                state = state,
                now = now,
                indexedRows = indexedRows,
                lastAttemptAt = epgAttemptAt.takeIf { it > 0L },
                lastSuccessAt = lastSuccessAt,
                lastError = lastError
            )
        }

        try {
            if (section != SyncRepairSection.EPG) refreshXtreamAccount(provider)
            val persistedSnapshot = syncProviderSnapshotAdapter.getSnapshot(providerId)
                ?: syncProviderSnapshotAdapter.toSnapshot(provider)
            val snapshot = persistedSnapshot
            // Stalker guide writers (background EPG worker, manual retries) share the guide lane;
            // take it here as well so portal guide imports never interleave for one provider.
            val sectionResult = withStalkerGuideLaneIf(
                enabled = section == SyncRepairSection.EPG && providerEntity.type == ProviderType.STALKER_PORTAL,
                providerId = providerId
            ) { withContext(Dispatchers.IO) {
                if (section == SyncRepairSection.EPG) {
                    epgAttemptAt = System.currentTimeMillis()
                    updateEpgJobState("RUNNING", epgAttemptAt)
                }
                if (section == SyncRepairSection.EPG && !retryFailedCategoriesOnly) {
                    when (val guide = syncCoordinator.syncGuide(ProviderGuideSyncRequest(
                        snapshot = snapshot,
                        force = true,
                        now = epgAttemptAt,
                        onProgress = onProgress
                    ))) {
                        is CapabilityResolution.Available -> {
                            epgHasRetryableFailure = guide.capability.hasRetryableFailure
                            CapabilityResolution.Available(SyncOutcome(
                                partial = guide.capability.hasRetryableFailure || guide.capability.warnings.isNotEmpty(),
                                warnings = guide.capability.warnings
                            ))
                        }
                        is CapabilityResolution.Unsupported -> guide
                        is CapabilityResolution.Restricted -> guide
                        is CapabilityResolution.ConfigurationError -> guide
                    }
                } else syncCoordinator.syncSection(
                    SectionProviderSyncRequest(
                        snapshot = snapshot,
                        section = section,
                        syncReason = syncReason,
                        onProgress = onProgress,
                        retryFailedCategoriesOnly = retryFailedCategoriesOnly
                    )
                )
            } }
            val outcome = when (sectionResult) {
                is CapabilityResolution.Available -> sectionResult.capability
                is CapabilityResolution.Unsupported -> {
                    updateEpgJobState("FAILED_PERMANENT", System.currentTimeMillis(), lastError = sectionResult.reason)
                    return@lock failSectionResolution(providerId, sectionResult.reason)
                }
                is CapabilityResolution.Restricted -> {
                    updateEpgJobState("FAILED_PERMANENT", System.currentTimeMillis(), lastError = sectionResult.reason)
                    return@lock failSectionResolution(providerId, sectionResult.reason)
                }
                is CapabilityResolution.ConfigurationError -> {
                    updateEpgJobState("FAILED_PERMANENT", System.currentTimeMillis(), lastError = sectionResult.reason)
                    return@lock failSectionResolution(providerId, sectionResult.reason)
                }
            }
            if (section == SyncRepairSection.EPG) {
                val finishedAt = System.currentTimeMillis()
                val epgJobState = when {
                    epgHasRetryableFailure -> "FAILED_RETRYABLE"
                    outcome.warnings.isNotEmpty() -> "PARTIAL"
                    else -> "SUCCESS"
                }
                updateEpgJobState(
                    state = epgJobState,
                    now = finishedAt,
                    indexedRows = programDao.countByProvider(providerId),
                    lastSuccessAt = finishedAt.takeIf { epgJobState == "SUCCESS" },
                    lastError = outcome.warnings.takeIf { it.isNotEmpty() }?.joinToString("; ")
                )
            }
            updateSyncStatusMetadata(
                providerId = providerId,
                status = if (outcome.requiresPartialActivation) "PARTIAL" else "SUCCESS"
            )
            // A guide refresh says nothing about the catalog the status badge describes.
            if (section != SyncRepairSection.EPG) {
                // Queued indexing is not a problem, so only a really incomplete refresh is partial.
                recordRefreshedProviderRow(
                    providerId,
                    outcome.partial || outcome.activation == SyncActivation.PRESERVED_ACTIVE_CATALOG
                )
            }
            progress(providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_RESTORING_BACKUP))
            pendingBackupRestoreCoordinator?.applyForProvider(providerId, countAttempt = true)
            publishSyncState(
                providerId,
                if (outcome.requiresPartialActivation) {
                    SyncState.Partial("Section retry completed with warnings", outcome.warnings)
                } else {
                    SyncState.Success(notices = outcome.warnings)
                }
            )
            Result.success(com.streamvault.domain.sync.ProviderSectionSyncResult(
                partial = outcome.partial || outcome.activation == SyncActivation.PRESERVED_ACTIVE_CATALOG,
                warnings = outcome.warnings,
                queued = outcome.activation == SyncActivation.DEFERRED_TO_FOLLOW_UP,
                catalogChanged = outcome.activation == SyncActivation.ACTIVATED_CATALOG
            ))
        } catch (e: CancellationException) {
            if (section == SyncRepairSection.EPG) {
                withContext(NonCancellable) {
                    updateEpgJobState("FAILED_RETRYABLE", System.currentTimeMillis())
                }
            }
            syncStatusPublicationCoordinator.resetRun(progressSession)
            throw e
        } catch (e: Exception) {
            val safeMessage = syncErrorSanitizer.userMessage(e, "Retry failed")
            Log.e(TAG, "Section retry failed for provider $providerId [$section]: ${syncErrorSanitizer.throwableMessage(e)}")
            if (section == SyncRepairSection.EPG) {
                updateEpgJobState(
                    state = if (isRetryableEpgException(e)) "FAILED_RETRYABLE" else "FAILED_PERMANENT",
                    now = System.currentTimeMillis(),
                    indexedRows = programDao.countByProvider(providerId),
                    lastError = safeMessage
                )
            }
            updateSyncStatusMetadata(providerId = providerId, status = syncFailureStatus(provider, e))
            publishSyncState(providerId, SyncState.Error(safeMessage, e))
            com.streamvault.domain.model.Result.error(safeMessage, e)
        } finally {
            finishProgressSession(progressSession)
        }
    }

    override suspend fun processQueuedXtreamIndexJobs(
        providerId: Long,
        section: ContentType?,
        force: Boolean,
        maxCategoriesPerSection: Int?,
        maxRowsPerSection: Int?,
        maxDurationMillis: Long?,
        onProgress: ((String) -> Unit)?
    ): com.streamvault.domain.model.Result<Unit> = withProviderSignInLock(providerId) lock@{
        val providerEntity = providerDao.getById(providerId)
            ?: return@lock com.streamvault.domain.model.Result.error("Provider $providerId not found")
        if (providerEntity.type != ProviderType.XTREAM_CODES) {
            return@lock com.streamvault.domain.model.Result.success(Unit)
        }

        val provider = loadCompatibilityProvider(providerId)
            ?: return@lock Result.error("Provider $providerId has no typed configuration")
        val useTextClassification = preferencesRepository.useXtreamTextClassification.first()
        val enableBase64TextCompatibility = preferencesRepository.xtreamBase64TextCompatibility.first()
        val api = createXtreamSyncProvider(provider, useTextClassification, enableBase64TextCompatibility)
        val sections = when (section) {
            ContentType.MOVIE -> listOf(ContentType.MOVIE)
            ContentType.SERIES -> listOf(ContentType.SERIES)
            ContentType.LIVE -> listOf(ContentType.LIVE)
            ContentType.VOD -> emptyList()
            ContentType.SERIES_EPISODE -> emptyList()
            null -> listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES)
        }

        var sawRetryableFailure = false
        val warnings = mutableListOf<String>()
        val failures = mutableListOf<Throwable>()
        val indexPolicy = provider.contentPolicy()
        sections.forEach { contentType ->
            if (indexPolicy.disables(contentType)) {
                // The user switched this section off: no request, no retry. Mark an existing job
                // DISABLED so nothing re-queues it; re-enabling the section queues it again.
                markXtreamIndexJobDisabled(providerId, contentType)
                return@forEach
            }
            if ((AutomaticSyncExecution.automatic.get() == true)) {
                val policy = preferencesRepository.automaticSyncConfiguration.first().forProvider(providerId)
                if (!policy.enabled || (contentType == ContentType.MOVIE && !policy.movies) || (contentType == ContentType.SERIES && !policy.series) || (contentType == ContentType.LIVE && !policy.live)) return@forEach
            }
            val job = xtreamIndexJobDao.get(providerId, contentType.name)
            if (!force && !catalogIndexJobStore.shouldRunSummary(job)) {
                return@forEach
            }
            val failure = runSuspendCatching {
                when (contentType) {
                    ContentType.LIVE -> processXtreamLiveIndexBackfillSection(providerId, onProgress)
                    ContentType.MOVIE,
                    ContentType.SERIES -> xtreamIncrementalIndexExecutor.processSummary(
                        provider,
                        api,
                        contentType,
                        maxCategoriesPerSection,
                        maxRowsPerSection,
                        maxDurationMillis,
                        onProgress
                    )
                    ContentType.VOD,
                    ContentType.SERIES_EPISODE -> Unit
                }
            }.exceptionOrNull()
            if (failure != null) {
                val state = XtreamIndexRecoveryPolicy.failureState(failure)
                val currentJob = xtreamIndexJobDao.get(providerId, contentType.name)
                if (currentJob?.state != "PARTIAL" || state == "FAILED_PERMANENT") {
                    val failureAt = System.currentTimeMillis()
                    upsertXtreamIndexJob(
                        providerId = providerId,
                        section = contentType.name,
                        state = state,
                        now = failureAt,
                        lastAttemptAt = failureAt,
                        lastError = sanitizeThrowableMessage(failure)
                    )
                }
                failures += failure
                sawRetryableFailure = sawRetryableFailure || state != "FAILED_PERMANENT"
                val label = syncSection(contentType.name.lowercase().replaceFirstChar { it.titlecase() })
                warnings += if (failure is XtreamIndexPartialException) {
                    syncMessage(SyncMessageCode.WARN_INDEXING_PARTIAL, label)
                } else {
                    syncMessage(SyncMessageCode.WARN_INDEXING_FAILED, label, sanitizeThrowableMessage(failure))
                }
            }
        }

        val result = if (warnings.isNotEmpty()) {
            val message = warnings.joinToString("; ")
            val cause = failures.firstOrNull()
            val exception = if (sawRetryableFailure) IOException(message, cause) else IllegalStateException(message, cause)
            com.streamvault.domain.model.Result.error(warnings.first(), exception)
        } else {
            com.streamvault.domain.model.Result.success(Unit)
        }
        result.alsoApplyPendingRestore(providerId)
    }

    private suspend fun markXtreamIndexJobDisabled(providerId: Long, contentType: ContentType) {
        val job = xtreamIndexJobDao.get(providerId, contentType.name) ?: return
        if (job.state == XTREAM_INDEX_STATE_DISABLED) return
        upsertXtreamIndexJob(
            providerId = providerId,
            section = contentType.name,
            state = XTREAM_INDEX_STATE_DISABLED,
            now = System.currentTimeMillis(),
            clearPriority = true
        )
    }

    override fun cancelStalkerIndexSync(providerId: Long) {
        providerSyncWorkScheduler.cancelStalkerIndex(providerId)
    }

    override fun cancelXtreamIndexSync(providerId: Long) {
        providerSyncWorkScheduler.cancelXtreamIndex(providerId)
    }

    override fun cancelBackgroundEpgSync(providerId: Long) {
        runCatching { providerSyncWorkScheduler.cancelBackgroundEpg(providerId) }
            .onFailure { error -> Log.w(TAG, "Failed to cancel background EPG work: ${sanitizeThrowableMessage(error)}") }
    }

    override fun clearPurgedSectionState(providerId: Long, sections: Set<PurgedSection>) {
        // Section-scoped only: auth and URL caches stay, they are not tied to a catalogue section.
        sections.flatMap { it.indexContentTypes() }.forEach { type ->
            StalkerCatalogPriority.clear(providerId, type)
        }
    }

    /** Every index job this process writes is newer than this. */
    private val createdAt = System.currentTimeMillis()

    override suspend fun requeueInterruptedIndexJobs() {
        xtreamIndexJobDao.requeueInterrupted(createdAt)
    }

    override suspend fun reconcileStalkerIndexWorkAtStartup() {
        stalkerIndexContinuationCoordinator.reconcileAtStartup()
    }

    override suspend fun processQueuedStalkerIndexJobs(
        providerId: Long,
        section: ContentType?,
        force: Boolean,
        maxCategoriesPerSection: Int?,
        onProgress: ((String) -> Unit)?,
        maxPagesPerSection: Int?,
        categoryHeadsOnly: Boolean,
        scheduleContinuation: Boolean
    ): com.streamvault.domain.model.Result<Unit> {
        return reportingUnreadableCredentials(providerId) {
        withStalkerSummaryLock(providerId, section) lock@{
        val playbackDelayMillis = if (StalkerTrafficCoordinator.shouldDeferIndexForPlayback(providerId)) 15 * 60_000L else 0L
        if (playbackDelayMillis > 0L) {
            Log.i(TAG, "Deferring Stalker catalog work for provider $providerId because playback is active.")
            scheduleStalkerIndexSync(
                providerId = providerId,
                section = null,
                force = force,
                initialDelaySeconds = ((playbackDelayMillis + 999L) / 1000L).coerceAtLeast(1L),
                appendSuccessor = true
            )
            return@lock com.streamvault.domain.model.Result.success(Unit)
        }

        val providerEntity = providerDao.getById(providerId)
            ?: return@lock com.streamvault.domain.model.Result.error("Provider $providerId not found")
        if (providerEntity.type != ProviderType.STALKER_PORTAL) {
            return@lock com.streamvault.domain.model.Result.success(Unit)
        }

        val provider = loadCompatibilityProvider(providerId)
            ?: return@lock Result.error("Provider $providerId has no typed configuration")
        val automaticPolicy = if ((AutomaticSyncExecution.automatic.get() == true)) preferencesRepository.automaticSyncConfiguration.first().forProvider(providerId) else null
        val effectiveSection = section ?: automaticPolicy?.let {
            when { it.movies && !it.series -> ContentType.MOVIE; it.series && !it.movies -> ContentType.SERIES; else -> null }
        }
        val api = createStalkerSyncProvider(provider)
            val sectionPolicy = provider.contentPolicy()
            val candidates = (effectiveSection?.let { listOf(it) }
                ?: listOf(ContentType.MOVIE, ContentType.SERIES)).filter { type ->
                sectionPolicy.allows(type) &&
                (type != ContentType.SERIES || provider.catalogLayout != CatalogLayout.UNIFIED_VOD) &&
                    (automaticPolicy == null || if (type == ContentType.MOVIE) automaticPolicy.movies else automaticPolicy.series)
            }
            suspend fun process(type: ContentType): Throwable? =
                withStalkerIndexSectionLock(provider.id, type) {
                    val decision = stalkerIndexContinuationCoordinator.chooseNextSection(
                        provider, api, type, force, System.currentTimeMillis())
                    if (decision.contentType != type) return@withStalkerIndexSectionLock null
                    runSuspendCatching {
                        if (categoryHeadsOnly) stalkerIncrementalIndexExecutor.processCategoryHeads(provider, api, type, onProgress)
                        else stalkerIncrementalIndexExecutor.processSummary(provider, api, type, Int.MAX_VALUE,
                            onProgress, maxPages = maxPagesPerSection)
                    }.exceptionOrNull()
                }
            val failures = executeStalkerCatalogSections(
                sections = candidates,
                order = StalkerAdvancedOptionsCodec.decode(provider.stalkerAdvancedOptionsJson).catalogLoadOrder,
                headsOnly = categoryHeadsOnly,
                isPending = { stalkerIndexContinuationCoordinator.isSectionPending(provider, api, it) },
                process = ::process
            )
            if (scheduleContinuation) {
                stalkerIndexContinuationCoordinator.scheduleNextSection(provider, api)
                stalkerIndexContinuationCoordinator.scheduleEpgIfCatalogIdle(provider)
            }
            return@lock (failures.firstOrNull()?.let {
                Result.error(sanitizeThrowableMessage(it), it)
            } ?: Result.success(Unit)).alsoApplyPendingRestore(providerId)
        }
        }
    }

    private suspend fun commitStalkerCatalogPage(
        provider: Provider,
        categoryId: Long,
        page: com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>
    ) {
        if (provider.catalogLayout != CatalogLayout.UNIFIED_VOD) return
        val items = page.items.filterIsInstance<StalkerVodCatalogItem>()
        inFencedStalkerIndexTransaction(provider.id) {
            val current = vodCategoryHydrationDao.get(provider.id, categoryId)
            val entries = items.mapIndexed { index, entry ->
                when (val item = entry.item) {
                    is VodCatalogItem.MovieItem -> VodCatalogEntryEntity(provider.id, categoryId, entry.rawItemId,
                        ContentType.MOVIE, item.movie.streamId, page.page, index)
                    is VodCatalogItem.SeriesItem -> VodCatalogEntryEntity(provider.id, categoryId, entry.rawItemId,
                        ContentType.SERIES, item.series.seriesId, page.page, index)
                }
            }
            vodCatalogEntryDao.replacePage(provider.id, categoryId, page.page, entries)
            // An interactive category request may have advanced while this page was in flight.
            if ((current?.lastSuccessfulPage ?: 0) > page.page) return@inFencedStalkerIndexTransaction
            vodCategoryHydrationDao.upsert(VodCategoryHydrationEntity(
                providerId = provider.id, categoryId = categoryId,
                lastLoadedPage = page.page, lastAttemptedPage = page.page, lastSuccessfulPage = page.page,
                totalPages = page.totalPages, advertisedTotalItems = page.advertisedTotalItems,
                advertisedTotalPages = page.advertisedTotalPages, pageSize = page.pageSize,
                itemCount = vodCatalogEntryDao.countByCategory(provider.id, categoryId),
                isComplete = page.isComplete && !page.isTruncated,
                hasMovies = current?.hasMovies == true || items.any { it.item is VodCatalogItem.MovieItem },
                hasSeries = current?.hasSeries == true || items.any { it.item is VodCatalogItem.SeriesItem },
                lastHydratedAt = System.currentTimeMillis(), lastStatus = if (page.isTruncated) "TRUNCATED" else "SUCCESS"
            ))
        }
    }

    private suspend fun fetchStalkerSummaryPageWithRecovery(
        provider: Provider,
        api: StalkerProvider,
        contentType: ContentType,
        categoryId: Long,
        page: Int,
        splitVod: Boolean = false
    ): Result<com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>> {
        suspend fun fetch(): Result<com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>> {
            if (contentType == ContentType.MOVIE && provider.catalogLayout == CatalogLayout.UNIFIED_VOD) {
                return if (BuildConfig.STALKER_ADAPTIVE_INDEXING) {
                    api.getUnifiedVodPage(categoryId, page, sortBy = StalkerProvider.WILDCARD_INDEX_SORT)
                } else api.getUnifiedVodPage(categoryId, page)
            }
            if (splitVod && contentType == ContentType.MOVIE) {
                return api.getSplitVodPage(categoryId, page, sortBy = StalkerProvider.WILDCARD_INDEX_SORT)
            }
            return fetchStalkerSummaryPage(api, contentType, categoryId, page)
        }
        val initial = fetch()
        val recovered = if (initial is Result.Error && StalkerIndexRecoveryPolicy.isLikelyAuthFailure(initial.message, initial.exception)) {
            Log.w(
                TAG,
                "Retrying Stalker ${contentType.name} page $page after auth refresh for category $categoryId"
            )
            api.invalidateAuthentication()
            fetch()
        } else {
            initial
        }
        if (page != 1 || recovered !is Result.Success || recovered.data.items.isNotEmpty()) {
            return recovered
        }
        // Some portals return an empty first response transiently. Keep the historical
        // second-request recovery, but retry only this page: getVodStreams/getSeriesList
        // use the same ordered-list route and otherwise accumulate the whole category,
        // losing the real page and coverage receipt. getSeriesListPage retains its native
        // series -> VOD is_series compatibility fallback on each bounded attempt.
        val retry = fetch()
        return when (retry) {
            is Result.Success -> {
                if (retry.data.items.isNotEmpty()) {
                    Log.i(
                        TAG,
                        "Recovered empty paged Stalker ${contentType.name} first page with a bounded page retry for category $categoryId"
                    )
                }
                retry
            }
            is Result.Error -> retry
            is Result.Loading -> Result.error("Unexpected loading state from Stalker first-page retry")
        }
    }

    private suspend fun fetchStalkerWildcardSummaryPageWithRecovery(
        provider: Provider,
        api: StalkerProvider,
        contentType: ContentType,
        categoryId: Long,
        page: Int
    ): Result<com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>> {
        suspend fun fetch(): Result<com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>> =
            if (contentType == ContentType.MOVIE && provider.catalogLayout == CatalogLayout.UNIFIED_VOD) {
                api.getUnifiedVodPageUsingItemCategories(categoryId, page)
            } else {
                fetchStalkerWildcardSummaryPage(api, contentType, categoryId, page)
            }
        val initial = fetch()
        if (initial is Result.Error && StalkerIndexRecoveryPolicy.isLikelyAuthFailure(initial.message, initial.exception)) {
            Log.w(
                TAG,
                "Retrying Stalker wildcard ${contentType.name} page $page after auth refresh for category $categoryId"
            )
            api.invalidateAuthentication()
            return fetch()
        }
        return initial
    }

    private fun detectStalkerPageAnomaly(
        hydration: StalkerHydrationSnapshot?,
        requestedPage: Int,
        pagedResult: com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>,
        pageFingerprint: String?
    ): String? = StalkerIndexPolicy.detectPageAnomaly(
        hydration,
        requestedPage,
        pagedResult,
        pageFingerprint
    )

    private fun stalkerPageFingerprint(
        items: List<out Any>,
        contentType: ContentType
    ): String? = StalkerIndexPolicy.pageFingerprint(items, contentType)

    private fun dedupeStalkerPageItems(
        items: List<out Any>,
        contentType: ContentType
    ): List<out Any> = StalkerIndexPolicy.dedupePageItems(items, contentType)

    private fun filterStalkerItemsToCategories(
        items: List<out Any>,
        contentType: ContentType,
        visibleCategoryIds: Set<Long>?
    ): List<out Any> = StalkerIndexPolicy.filterToVisibleCategories(items, contentType, visibleCategoryIds)

    private suspend fun fetchStalkerSummaryPage(
        api: StalkerProvider,
        contentType: ContentType,
        categoryId: Long,
        page: Int
    ): Result<com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>> = when (contentType) {
        ContentType.MOVIE -> if (BuildConfig.STALKER_ADAPTIVE_INDEXING) {
            api.getVodStreamsPage(categoryId, page, sortBy = StalkerProvider.WILDCARD_INDEX_SORT)
        } else api.getVodStreamsPage(categoryId, page)
        ContentType.SERIES -> if (BuildConfig.STALKER_ADAPTIVE_INDEXING) {
            api.getNativeSeriesListPage(categoryId, page, sortBy = StalkerProvider.WILDCARD_INDEX_SORT)
        } else api.getSeriesListPage(categoryId, page)
        else -> Result.error("Unsupported Stalker summary page section: $contentType")
    }

    private suspend fun fetchStalkerWildcardSummaryPage(
        api: StalkerProvider,
        contentType: ContentType,
        categoryId: Long,
        page: Int
    ): Result<com.streamvault.data.remote.stalker.StalkerPagedResult<out Any>> = when (contentType) {
        ContentType.MOVIE -> api.getVodStreamsPageUsingItemCategories(categoryId, page)
        ContentType.SERIES -> api.getNativeSeriesListPageUsingItemCategories(categoryId, page)
        else -> Result.error("Unsupported Stalker wildcard summary page section: $contentType")
    }

    private suspend fun allVisibleStalkerIndexCategories(
        providerId: Long,
        contentType: ContentType,
        categories: List<CategoryEntity>
    ): List<CategoryEntity> {
        val hiddenCategoryIds = preferencesRepository.getHiddenCategoryIds(providerId, contentType).first()
        val requiredHiddenIds = pendingBackupRestoreCoordinator
            ?.requiredHiddenCategoryIds(providerId, contentType)
            .orEmpty()
        return categories.filterNot { category ->
            category.categoryId in hiddenCategoryIds && category.categoryId !in requiredHiddenIds
        }
    }

    private suspend fun stalkerIndexCategoriesForSection(
        providerId: Long,
        section: ContentType
    ): List<CategoryEntity> {
        val catalogLayout = providerSnapshotRepository?.getMetadataSnapshot(providerId)?.accountRuntime?.catalogLayout
            ?: loadCompatibilityProvider(providerId)?.catalogLayout
        val categoryType = if (
            section == ContentType.MOVIE &&
            catalogLayout == CatalogLayout.UNIFIED_VOD
        ) ContentType.VOD else section
        return allVisibleStalkerIndexCategories(
            providerId = providerId,
            contentType = categoryType,
            categories = categoryDao.getByProviderAndTypeSync(providerId, categoryType.name)
        )
    }

    private suspend fun visibleStalkerIndexCategories(
        contentType: ContentType,
        categories: List<CategoryEntity>,
        api: StalkerProvider
    ): List<CategoryEntity> {
        val visible = categories
        if (visible.isEmpty()) return emptyList()
        val normalCategories = visible.filterNot { category -> api.isWildcardCategory(category.type, category.categoryId) }
        return if (normalCategories.isNotEmpty()) normalCategories else visible
    }

    private suspend fun currentStalkerIndexedRowCount(providerId: Long, contentType: ContentType): Int =
        when (contentType) {
            ContentType.MOVIE -> movieDao.getCount(providerId).first()
            ContentType.SERIES -> seriesDao.getCount(providerId).first()
            else -> 0
        }

    private suspend fun currentStalkerCategoryCount(providerId: Long, contentType: ContentType, categoryId: Long): Int =
        when (contentType) {
            ContentType.MOVIE -> movieDao.getCountByCategory(providerId, categoryId).first()
            ContentType.SERIES -> seriesDao.getCountByCategory(providerId, categoryId).first()
            else -> 0
        }

    private suspend fun updateStalkerSummaryMetadata(
        providerId: Long,
        contentType: ContentType,
        indexedRows: Int,
        finalState: String,
        now: Long
    ) {
        syncStatusPublicationCoordinator.updateSummaryMetadata(
            providerId = providerId,
            contentType = contentType,
            indexedRows = indexedRows,
            finalState = finalState,
            now = now,
            movieSyncMode = VodSyncMode.PAGED
        )
    }

    /**
     * Keep Stalker index writes inside the workflow generation that fetched them. The fence and
     * mutation share one Room transaction, so a configuration supersession cannot slip between
     * the ownership check and a checkpoint, prune, or job-state write.
     */
    private suspend fun <T> inFencedStalkerIndexTransaction(
        providerId: Long,
        block: suspend () -> T
    ): T = transactionRunner.inTransaction {
        providerWorkflowCommitFence.assertCanCommit(providerId)
        block()
    }

    private suspend fun upsertXtreamMovieSummaryBatch(
        providerId: Long,
        movies: List<Movie>,
        indexedAt: Long,
        restoreWatchProgress: Boolean = true
    ): Int {
        if (movies.isEmpty()) return 0
        // A whole category can be tens of thousands of movies: write it in short transactions so
        // screens and user writes are not kept waiting (docs/startup-database-lock-plan.md).
        if (movies.size > SUMMARY_TRANSACTION_ROWS) {
            var written = 0
            movies.chunked(SUMMARY_TRANSACTION_ROWS).forEach { chunk ->
                written += upsertXtreamMovieSummaryBatch(providerId, chunk, indexedAt, restoreWatchProgress = false)
                kotlinx.coroutines.yield()
            }
            if (restoreWatchProgress) movieDao.restoreWatchProgress(providerId)
            return written
        }
        val incoming = movies.map { movie ->
            movie.toEntity().copy(
                cacheState = "SUMMARY_ONLY",
                detailHydratedAt = 0L,
                remoteStaleAt = 0L
            ).let { summary -> summary.copy(syncFingerprint = XtreamSummaryFingerprint.movie(summary)) }
        }
        val existingByStreamId = loadMoviesByStreamIds(providerId, incoming.map { it.streamId })
        val merged = incoming.map { summary ->
            val existing = existingByStreamId[summary.streamId]
            mergeMovieSummary(existing, summary)
        }
        val updatedMovies = merged.filter { movie -> existingByStreamId[movie.streamId] != movie }
        val indexRowsBefore = loadXtreamIndexRows(
            providerId,
            ContentType.MOVIE,
            merged.map { it.streamId.toString() }
        )
        val movieIndexChanged = merged.any { movie ->
            val localId = existingByStreamId[movie.streamId]?.id ?: movie.id
            val row = movie.toXtreamIndexRow(providerId, localId, indexedAt)
            val existing = indexRowsBefore[row.remoteId]
            existing == null || existing.indexedAt == 0L || existing.copy(indexedAt = row.indexedAt) != row
        }
        if (updatedMovies.isNotEmpty() || movieIndexChanged) {
            transactionRunner.inTransaction {
                providerWorkflowCommitFence.assertCanCommit(providerId)
                val bindingFloor: UserContentBindingFloor? =
                    movieDao.captureUserContentBindingFloor(providerId, ContentTypeNames.MOVIE_TYPES)
                if (updatedMovies.isNotEmpty()) {
                    // Read inside the transaction: a lock can change while the panel is answering.
                    val locked = lockedCategoryIds(providerId, ContentType.MOVIE)
                    movieDao.insertAll(updatedMovies.map {
                        if (it.categoryId in locked) it.copy(isUserProtected = true) else it
                    })
                }
                val newlyInsertedStreamIds = updatedMovies
                    .filter { existingByStreamId[it.streamId] == null }
                    .map { it.streamId }
                val insertedByStreamId = if (newlyInsertedStreamIds.isEmpty()) {
                    emptyMap()
                } else {
                    loadMoviesByStreamIds(providerId, newlyInsertedStreamIds)
                }
                val indexRows = merged.distinctBy { it.streamId }.mapNotNull { movie ->
                    val localId = existingByStreamId[movie.streamId]?.id?.takeIf { it > 0L }
                        ?: insertedByStreamId[movie.streamId]?.id?.takeIf { it > 0L }
                        ?: movie.id
                    movie.toXtreamIndexRow(providerId, localId, indexedAt)
                }
                val indexUpdates = indexRows.filter { row ->
                    val existing = indexRowsBefore[row.remoteId]
                    existing == null || existing.indexedAt == 0L || existing.copy(indexedAt = row.indexedAt) != row
                }
                if (indexUpdates.isNotEmpty()) xtreamContentIndexDao.upsertAll(indexUpdates)
                if (newlyInsertedStreamIds.isNotEmpty()) {
                    movieDao.bindUserContentAfterCatalogWrite(
                        providerId, ContentTypeNames.MOVIE_TYPES, System.currentTimeMillis(), bindingFloor
                    )
                }
            }
        }
        if (restoreWatchProgress) {
            movieDao.restoreWatchProgress(providerId)
        }
        return incoming.size
    }

    private suspend fun upsertXtreamSeriesSummaryBatch(
        providerId: Long,
        series: List<Series>,
        indexedAt: Long
    ): Int {
        if (series.isEmpty()) return 0
        if (series.size > SUMMARY_TRANSACTION_ROWS) {
            var written = 0
            series.chunked(SUMMARY_TRANSACTION_ROWS).forEach { chunk ->
                written += upsertXtreamSeriesSummaryBatch(providerId, chunk, indexedAt)
                kotlinx.coroutines.yield()
            }
            return written
        }
        val incoming = series.map { item ->
            item.toEntity().copy(
                cacheState = "SUMMARY_ONLY",
                detailHydratedAt = 0L,
                remoteStaleAt = 0L
            ).let { summary -> summary.copy(syncFingerprint = XtreamSummaryFingerprint.series(summary)) }
        }
        val existingBySeriesId = loadSeriesByIds(providerId, incoming.map { it.seriesId })
        val merged = incoming.map { summary ->
            val existing = existingBySeriesId[summary.seriesId]
            mergeSeriesSummary(existing, summary)
        }
        val updatedSeries = merged.filter { item -> existingBySeriesId[item.seriesId] != item }
        val indexRowsBefore = loadXtreamIndexRows(
            providerId,
            ContentType.SERIES,
            merged.map { it.providerSeriesId?.takeIf(String::isNotBlank) ?: it.seriesId.toString() }
        )
        val seriesIndexChanged = merged.any { item ->
            val localId = existingBySeriesId[item.seriesId]?.id ?: item.id
            val row = item.toXtreamIndexRow(providerId, localId, indexedAt)
            val existing = indexRowsBefore[row.remoteId]
            existing == null || existing.indexedAt == 0L || existing.copy(indexedAt = row.indexedAt) != row
        }
        if (updatedSeries.isNotEmpty() || seriesIndexChanged) {
            transactionRunner.inTransaction {
                providerWorkflowCommitFence.assertCanCommit(providerId)
                val bindingFloor: UserContentBindingFloor? =
                    seriesDao.captureUserContentBindingFloor(providerId, ContentTypeNames.SERIES_TYPES)
                if (updatedSeries.isNotEmpty()) {
                    // Read inside the transaction: a lock can change while the panel is answering.
                    val locked = lockedCategoryIds(providerId, ContentType.SERIES)
                    seriesDao.insertAll(updatedSeries.map {
                        if (it.categoryId in locked) it.copy(isUserProtected = true) else it
                    })
                }
                val newlyInsertedSeriesIds = updatedSeries
                    .filter { existingBySeriesId[it.seriesId] == null }
                    .map { it.seriesId }
                val insertedBySeriesId = if (newlyInsertedSeriesIds.isEmpty()) {
                    emptyMap()
                } else {
                    loadSeriesByIds(providerId, newlyInsertedSeriesIds)
                }
                val indexRows = merged.distinctBy { it.seriesId }.mapNotNull { item ->
                    val localId = existingBySeriesId[item.seriesId]?.id?.takeIf { it > 0L }
                        ?: insertedBySeriesId[item.seriesId]?.id?.takeIf { it > 0L }
                        ?: item.id
                    item.toXtreamIndexRow(providerId, localId, indexedAt)
                }
                val indexUpdates = indexRows.filter { row ->
                    val existing = indexRowsBefore[row.remoteId]
                    existing == null || existing.indexedAt == 0L || existing.copy(indexedAt = row.indexedAt) != row
                }
                if (indexUpdates.isNotEmpty()) xtreamContentIndexDao.upsertAll(indexUpdates)
                if (newlyInsertedSeriesIds.isNotEmpty()) {
                    seriesDao.bindUserContentAfterCatalogWrite(
                        providerId, ContentTypeNames.SERIES_TYPES, System.currentTimeMillis(), bindingFloor
                    )
                }
            }
        }
        return incoming.size
    }

    private suspend fun upsertVodDerivedSeriesSummaryBatch(
        providerId: Long,
        series: List<Series>,
        indexedAt: Long
    ): Int {
        if (series.isEmpty()) return 0
        val incoming = series.map { item ->
            item.toEntity().copy(
                catalogOrigin = com.streamvault.domain.model.SeriesCatalogOrigin.VOD_DERIVED,
                cacheState = "SUMMARY_ONLY",
                detailHydratedAt = 0L,
                remoteStaleAt = 0L
            )
        }
        var accepted = emptyList<SeriesEntity>()
        val unlockedByUser = unlockedSeriesCategoryIds(providerId)
        transactionRunner.inTransaction {
            providerWorkflowCommitFence.assertCanCommit(providerId)
            val existing = chunkedQuery(incoming.map { it.seriesId }) { seriesDao.getBySeriesIds(providerId, it) }
                .associateBy { it.seriesId }
            accepted = incoming.mapNotNull { summary ->
                val current = existing[summary.seriesId]
                if (current?.catalogOrigin == com.streamvault.domain.model.SeriesCatalogOrigin.NATIVE) {
                    null
                } else {
                    mergeSeriesSummary(current, summary)
                }
            }
            val existingCategories = categoryDao.getByProviderAndTypeSync(providerId, ContentType.SERIES.name)
                .associateBy { it.categoryId }
            val locked = lockedCategoryIds(providerId, ContentType.SERIES)
            accepted = lockVodDerivedSeries(categoryDao, providerId, accepted, locked, unlockedByUser)
            val projectedCategories = accepted.mapNotNull { item ->
                val categoryId = item.categoryId ?: return@mapNotNull null
                val current = existingCategories[categoryId]
                keepingUserCategoryState(
                    existing = current,
                    derived = CategoryEntity(
                        providerId = providerId,
                        categoryId = categoryId,
                        name = item.categoryName ?: current?.name ?: "Category $categoryId",
                        type = ContentType.SERIES,
                        parentId = current?.parentId,
                        isAdult = item.isAdult || current?.isAdult == true,
                        // An existing row decides its own lock; one locked series must not lock it.
                        isUserProtected = current == null && item.isUserProtected
                    )
                )
            }.distinctBy { it.categoryId }
            if (projectedCategories.isNotEmpty()) categoryDao.insertAll(projectedCategories)
            if (accepted.isNotEmpty()) {
                val bindingFloor: UserContentBindingFloor? =
                    seriesDao.captureUserContentBindingFloor(providerId, ContentTypeNames.SERIES_TYPES)
                seriesDao.insertAll(accepted)
                val persisted = chunkedQuery(accepted.map { it.seriesId }) { seriesDao.getBySeriesIds(providerId, it) }
                    .associateBy { it.seriesId }
                xtreamContentIndexDao.upsertAll(
                    accepted.map { item ->
                        item.toXtreamIndexRow(providerId, persisted[item.seriesId]?.id ?: item.id, indexedAt)
                    }
                )
                seriesDao.bindUserContentAfterCatalogWrite(
                    providerId, ContentTypeNames.SERIES_TYPES, System.currentTimeMillis(), bindingFloor
                )
            }
        }
        return accepted.size
    }

    /** Series categories the user unlocked although the films of the same name are locked. */
    private suspend fun unlockedSeriesCategoryIds(providerId: Long): Set<Long> {
        // Nullable on purpose: mocked preferences in unit tests return null for this call.
        val ids: Flow<Set<Long>>? = preferencesRepository.getUnlockedSeriesCategoryIds(providerId)
        return ids?.first().orEmpty()
    }

    private suspend fun lockedCategoryIds(providerId: Long, section: ContentType): Set<Long> =
        listOf(section, ContentType.VOD)
            .flatMap { type -> categoryDao.getByProviderAndTypeSync(providerId, type.name) }
            .filter { it.isUserProtected }
            .mapTo(mutableSetOf()) { it.categoryId }

    private suspend fun loadMoviesByStreamIds(
        providerId: Long,
        streamIds: List<Long>
    ): Map<Long, MovieEntity> {
        return chunkedLookupById(
            ids = streamIds,
            chunkSize = XTREAM_SQLITE_LOOKUP_CHUNK_SIZE,
            fetch = { chunk -> movieDao.getByStreamIds(providerId, chunk) },
            keySelector = MovieEntity::streamId
        )
    }

    private suspend fun loadSeriesByIds(
        providerId: Long,
        seriesIds: List<Long>
    ): Map<Long, SeriesEntity> {
        return chunkedLookupById(
            ids = seriesIds,
            chunkSize = XTREAM_SQLITE_LOOKUP_CHUNK_SIZE,
            fetch = { chunk -> seriesDao.getBySeriesIds(providerId, chunk) },
            keySelector = SeriesEntity::seriesId
        )
    }

    private suspend fun loadXtreamIndexRows(
        providerId: Long,
        contentType: ContentType,
        remoteIds: List<String>
    ): Map<String, XtreamContentIndexEntity> {
        val distinctIds = remoteIds.distinct()
        if (distinctIds.isEmpty()) return emptyMap()
        return distinctIds.chunked(XTREAM_SQLITE_LOOKUP_CHUNK_SIZE)
            .flatMap { chunk ->
                xtreamContentIndexDao.getByRemoteIds(providerId, contentType.name, chunk)
            }
            .associateBy { it.remoteId }
    }

    private fun mergeMovieSummary(existing: MovieEntity?, summary: MovieEntity): MovieEntity {
        if (existing == null) return summary
        // Another film under the same id: none of the stored details belong to it. The user's
        // progress and lock stay, because a wrong guess could not bring them back.
        if (isReusedRemoteId(existing.name, existing.tmdbId, summary.name, summary.tmdbId)) {
            return summary.copy(
                id = existing.id,
                watchProgress = existing.watchProgress,
                watchCount = existing.watchCount,
                lastWatchedAt = existing.lastWatchedAt,
                isUserProtected = existing.isUserProtected
            )
        }
        val preserveDetails = existing.cacheState == "DETAIL_HYDRATED" && existing.detailHydratedAt > 0L
        return summary.copy(
            id = existing.id,
            posterUrl = summary.posterUrl ?: existing.posterUrl,
            backdropUrl = if (preserveDetails) existing.backdropUrl else summary.backdropUrl,
            plot = if (preserveDetails) existing.plot else summary.plot,
            cast = if (preserveDetails) existing.cast else summary.cast,
            director = if (preserveDetails) existing.director else summary.director,
            genre = summary.genre ?: existing.genre,
            releaseDate = if (preserveDetails) existing.releaseDate else summary.releaseDate,
            duration = if (preserveDetails) existing.duration else summary.duration,
            durationSeconds = if (preserveDetails) existing.durationSeconds else summary.durationSeconds,
            year = if (preserveDetails) existing.year else summary.year,
            tmdbId = summary.tmdbId ?: existing.tmdbId,
            youtubeTrailer = summary.youtubeTrailer ?: existing.youtubeTrailer,
            syncFingerprint = summary.syncFingerprint.ifBlank { existing.syncFingerprint },
            watchProgress = existing.watchProgress,
            watchCount = existing.watchCount,
            lastWatchedAt = existing.lastWatchedAt,
            isUserProtected = existing.isUserProtected,
            cacheState = if (preserveDetails) existing.cacheState else "SUMMARY_ONLY",
            detailHydratedAt = if (preserveDetails) existing.detailHydratedAt else 0L,
            playbackMetadataJson = if (preserveDetails) existing.playbackMetadataJson else summary.playbackMetadataJson,
            remoteStaleAt = 0L
        )
    }

    private fun mergeSeriesSummary(existing: SeriesEntity?, summary: SeriesEntity): SeriesEntity {
        if (existing == null) return summary
        if (isReusedRemoteId(existing.name, existing.tmdbId, summary.name, summary.tmdbId)) {
            return summary.copy(
                id = existing.id,
                providerSeriesId = summary.providerSeriesId ?: existing.providerSeriesId,
                isUserProtected = existing.isUserProtected
            )
        }
        val preserveDetails = existing.cacheState == "DETAIL_HYDRATED" && existing.detailHydratedAt > 0L
        return summary.copy(
            id = existing.id,
            providerSeriesId = summary.providerSeriesId ?: existing.providerSeriesId,
            posterUrl = summary.posterUrl ?: existing.posterUrl,
            backdropUrl = if (preserveDetails) existing.backdropUrl else summary.backdropUrl,
            plot = if (preserveDetails) existing.plot else summary.plot,
            cast = if (preserveDetails) existing.cast else summary.cast,
            director = if (preserveDetails) existing.director else summary.director,
            genre = summary.genre ?: existing.genre,
            releaseDate = if (preserveDetails) existing.releaseDate else summary.releaseDate,
            tmdbId = summary.tmdbId ?: existing.tmdbId,
            youtubeTrailer = summary.youtubeTrailer ?: existing.youtubeTrailer,
            episodeRunTime = if (preserveDetails) existing.episodeRunTime else summary.episodeRunTime,
            syncFingerprint = summary.syncFingerprint.ifBlank { existing.syncFingerprint },
            isUserProtected = existing.isUserProtected,
            cacheState = if (preserveDetails) existing.cacheState else "SUMMARY_ONLY",
            detailHydratedAt = if (preserveDetails) existing.detailHydratedAt else 0L,
            remoteStaleAt = 0L
        )
    }

    private fun MovieEntity.toXtreamIndexRow(
        providerId: Long,
        localContentId: Long,
        indexedAt: Long
    ): XtreamContentIndexEntity = XtreamContentIndexEntity(
        providerId = providerId,
        contentType = ContentType.MOVIE,
        remoteId = streamId.toString(),
        localContentId = localContentId.takeIf { it > 0L },
        name = name,
        categoryId = categoryId,
        categoryName = categoryName,
        imageUrl = posterUrl,
        containerExtension = containerExtension,
        rating = rating,
        addedAt = addedAt,
        isAdult = isAdult,
        indexedAt = indexedAt,
        detailHydratedAt = detailHydratedAt,
        staleState = "ACTIVE",
        errorState = null,
        syncFingerprint = syncFingerprint
    )

    private fun SeriesEntity.toXtreamIndexRow(
        providerId: Long,
        localContentId: Long,
        indexedAt: Long
    ): XtreamContentIndexEntity = XtreamContentIndexEntity(
        providerId = providerId,
        contentType = ContentType.SERIES,
        remoteId = providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesId.toString(),
        localContentId = localContentId.takeIf { it > 0L },
        name = name,
        categoryId = categoryId,
        categoryName = categoryName,
        imageUrl = posterUrl,
        rating = rating,
        remoteUpdatedAt = lastModified,
        isAdult = isAdult,
        indexedAt = indexedAt,
        detailHydratedAt = detailHydratedAt,
        staleState = "ACTIVE",
        errorState = null,
        syncFingerprint = syncFingerprint
    )

    private suspend fun updateXtreamSummaryMetadata(
        providerId: Long,
        contentType: ContentType,
        indexedRows: Int,
        finalState: String,
        now: Long
    ) {
        syncStatusPublicationCoordinator.updateSummaryMetadata(
            providerId = providerId,
            contentType = contentType,
            indexedRows = indexedRows,
            finalState = finalState,
            now = now,
            movieSyncMode = VodSyncMode.UNKNOWN
        )
    }

    private fun CategoryEntity.toXtreamCategory(): XtreamCategory = XtreamCategory(
        categoryId = categoryId.toString(),
        categoryName = name,
        parentId = parentId?.toInt() ?: 0,
        isAdult = isAdult
    )

    private fun xtreamIndexSectionLabel(contentType: ContentType): String = when (contentType) {
        ContentType.MOVIE -> "Movies"
        ContentType.SERIES -> "Series"
        ContentType.LIVE -> "Live TV"
        ContentType.VOD -> "VOD"
        ContentType.SERIES_EPISODE -> "Episodes"
    }

    private suspend fun processXtreamLiveIndexBackfillSection(
        providerId: Long,
        onProgress: ((String) -> Unit)?
    ) {
        val now = System.currentTimeMillis()
        progress(providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_PREPARING_LIVE_INDEX))
        upsertXtreamIndexJob(
            providerId = providerId,
            section = ContentType.LIVE.name,
            state = "RUNNING",
            now = now,
            lastAttemptAt = now,
            lastError = null
        )
        val categoryCount = categoryDao.getByProviderAndTypeSync(providerId, ContentType.LIVE.name).size
        val indexedRows = backfillXtreamLiveIndex(providerId, now)
        upsertXtreamIndexJob(
            providerId = providerId,
            section = ContentType.LIVE.name,
            state = "SUCCESS",
            now = System.currentTimeMillis(),
            totalCategories = categoryCount,
            completedCategories = categoryCount,
            nextCategoryIndex = categoryCount,
            failedCategories = 0,
            indexedRows = indexedRows,
            skippedMalformedRows = 0,
            lastAttemptAt = now,
            lastSuccessAt = System.currentTimeMillis(),
            lastError = null
        )
    }

    private suspend fun backfillXtreamLiveIndex(providerId: Long, indexedAt: Long): Int {
        // Each batch re-checks the same commit fence withLiveCatalogFence applies.
        return xtreamIndexBatcher.replaceLiveIndexFromChannels(providerId, indexedAt)
    }

    private suspend fun upsertXtreamIndexJob(
        providerId: Long,
        section: String,
        state: String,
        now: Long,
        totalCategories: Int? = null,
        completedCategories: Int? = null,
        nextCategoryIndex: Int? = null,
        failedCategories: Int? = null,
        indexedRows: Int? = null,
        skippedMalformedRows: Int? = null,
        deletedPrunedRows: Int? = null,
        priorityCategoryId: Long? = null,
        priorityRequestedAt: Long? = null,
        clearPriority: Boolean = false,
        lastAttemptAt: Long? = null,
        lastSuccessAt: Long? = null,
        lastError: String? = null
    ) {
        catalogIndexJobStore.upsert(
            CatalogIndexJobUpdate(
                providerId = providerId,
                section = section,
                state = state,
                now = now,
                totalCategories = totalCategories,
                completedCategories = completedCategories,
                nextCategoryIndex = nextCategoryIndex,
                failedCategories = failedCategories,
                indexedRows = indexedRows,
                skippedMalformedRows = skippedMalformedRows,
                deletedPrunedRows = deletedPrunedRows,
                priorityCategoryId = priorityCategoryId,
                priorityRequestedAt = priorityRequestedAt,
                clearPriority = clearPriority,
                lastAttemptAt = lastAttemptAt,
                lastSuccessAt = lastSuccessAt,
                lastError = lastError
            )
        )
    }


    /**
     * Returns true for transient network/IO exceptions that are worth retrying via
     * WorkManager backoff — as opposed to permanent failures (bad URL, auth, parse error)
     * that will fail identically on every attempt.
     */
    private fun isRetryableEpgException(e: Exception): Boolean =
        e is java.io.IOException ||
            e is java.net.SocketTimeoutException ||
            e is java.net.ConnectException ||
            e is java.net.UnknownHostException ||
            e.cause?.let {
                it is java.io.IOException ||
                    it is java.net.SocketTimeoutException ||
                    it is java.net.ConnectException ||
                    it is java.net.UnknownHostException
            } == true



    /**
     * Xtream only reports expiry, connection limit and status at login, so ask at a catalog
     * sync, unless it was asked a few minutes ago or the server asked the app to wait. Best
     * effort: the sync itself reports what is wrong with the server.
     */
    private suspend fun refreshXtreamAccount(provider: Provider) {
        if (provider.type != ProviderType.XTREAM_CODES) return
        val snapshots = providerSnapshotRepository ?: return
        if (xtreamAdaptiveSyncPolicy.isPausedByServer(provider.id)) return
        val now = System.currentTimeMillis()
        val checkedAt = accountCheckedAt[provider.id]
        if (checkedAt != null && now - checkedAt in 0L until ACCOUNT_REFRESH_MIN_INTERVAL_MILLIS) return
        accountCheckedAt[provider.id] = now
        try {
            // On IO so the limit is wall-clock time.
            val result = withContext(Dispatchers.IO) {
                withTimeoutOrNull(ACCOUNT_REFRESH_TIMEOUT_MILLIS) {
                    createXtreamSyncProvider(provider).authenticate()
                }
            }
            val account = (result as? com.streamvault.domain.model.Result.Success)?.data ?: return
            snapshots.recordAccountObservation(
                provider.id,
                account.toAccountRuntime().copy(observedAt = System.currentTimeMillis()),
                account.status
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Account refresh failed for provider ${provider.id}: ${syncErrorSanitizer.throwableMessage(error)}")
        }
    }

    /**
     * Brings the provider row's badge and "last synced" time up to date after a refresh that did
     * not run the full sync. Column-only writes, and it never changes which provider is active.
     */
    private suspend fun recordRefreshedProviderRow(providerId: Long, partial: Boolean) {
        transactionRunner.inTransaction {
            providerWorkflowCommitFence.assertCanCommit(providerId)
            val current = providerDao.getById(providerId) ?: return@inTransaction
            val refreshed = if (partial || !hasUsableLiveCatalogForActivation(
                    providerId, current.type, channelDao, categoryDao, syncMetadataRepository
                )
            ) ProviderStatus.PARTIAL else ProviderStatus.ACTIVE
            val status = syncStatusKeepingAccountState(current.type, current.status, refreshed)
            if (partial) {
                providerDao.updateStatus(providerId, status)
            } else {
                providerDao.updateStatusAndSyncTime(providerId, status, System.currentTimeMillis())
            }
        }
    }

    private suspend fun updateSyncStatusMetadata(providerId: Long, status: String) {
        syncStatusPublicationCoordinator.updateStatus(providerId, status)
    }

    private fun syncFailureStatus(provider: Provider, error: Throwable): String {
        if (provider.type != ProviderType.STALKER_PORTAL) return "ERROR"
        val causes = generateSequence(error as Throwable?) { it.cause }.toList()
        return when {
            causes.any { it is StalkerApiError.PartialAuthorization } -> "PARTIAL_AUTHORIZATION"
            causes.any { it is StalkerApiError.AccountBlocked } -> "ACCOUNT_BLOCKED"
            causes.any { it is StalkerApiError.RateLimited } -> "RATE_LIMITED"
            causes.any { it is StalkerApiError.TokenRejected } -> "SESSION_REJECTED"
            causes.any { it is StalkerApiError.InvalidMac } -> "INVALID_MAC"
            causes.any { it is StalkerApiError.ModelRejected } -> "MODEL_REJECTED"
            causes.any { it is StalkerApiError.Authorization } -> "AUTHORIZATION_REJECTED"
            else -> "ERROR"
        }
    }

    private fun shouldRememberSequentialPreference(error: Throwable): Boolean {
        return xtreamAdaptiveSyncPolicy.isProviderStress(error) ||
            error is XtreamAuthenticationException ||
            error is XtreamParsingException ||
            (error is XtreamRequestException && error.statusCode in setOf(403, 429)) ||
            (error is XtreamNetworkException && error.message.orEmpty().contains("reset", ignoreCase = true))
    }

    private fun buildFallbackMovieCategories(providerId: Long, movies: List<Movie>): List<CategoryEntity> =
        catalogStrategySupport.buildFallbackMovieCategories(providerId, movies)

    private fun buildFallbackLiveCategories(providerId: Long, channels: List<Channel>): List<CategoryEntity> =
        catalogStrategySupport.buildFallbackLiveCategories(providerId, channels)

    private fun buildFallbackSeriesCategories(providerId: Long, series: List<Series>): List<CategoryEntity> =
        catalogStrategySupport.buildFallbackSeriesCategories(providerId, series)

    private fun mergePreferredAndFallbackCategories(
        preferred: List<CategoryEntity>?,
        fallback: List<CategoryEntity>?
    ): List<CategoryEntity>? = catalogStrategySupport.mergePreferredAndFallbackCategories(preferred, fallback)


    private fun progress(providerId: Long, callback: ((String) -> Unit)?, message: String) {
        syncStatusPublicationCoordinator.progress(providerId, callback, message)
    }

    private fun guideProgress(providerId: Long, callback: ((String) -> Unit)?, message: String) {
        syncStatusPublicationCoordinator.guideProgress(providerId, callback, message)
    }

    private fun emitCatalogSyncProgress(
        providerId: Long,
        section: Section,
        current: Int = 0,
        total: Int = 0,
        currentLabel: String = "",
        itemsIndexed: Int = 0
    ) {
        emitProviderProgress(providerId,
            SyncProgress(
                section = section,
                current = current,
                total = total,
                currentLabel = currentLabel,
                itemsIndexed = itemsIndexed
            )
        )
    }

    private fun publishSyncState(providerId: Long, state: SyncState) {
        syncStatusPublicationCoordinator.publish(providerId, state)
    }

    private fun publishSyncState(session: SyncStateSession, state: SyncState) {
        syncStatusPublicationCoordinator.publish(session, state)
    }

    private fun finishSyncStateSession(session: SyncStateSession) {
        syncStatusPublicationCoordinator.finishStateSession(session)
    }

    private fun beginProgressSession(providerId: Long): SyncProgressSession {
        return syncStatusPublicationCoordinator.beginProgressSession(providerId)
    }

    private fun finishProgressSession(session: SyncProgressSession) {
        syncStatusPublicationCoordinator.finishProgressSession(session)
    }

    private fun emitProviderProgress(providerId: Long, progress: SyncProgress) {
        syncStatusPublicationCoordinator.emitProgress(providerId, progress)
    }

    private fun redactUrlForLogs(url: String?): String {
        if (url.isNullOrBlank()) return "<empty>"
        return runCatching {
            val parsed = URI(url)
            val scheme = parsed.scheme ?: "http"
            val host = parsed.host ?: return@runCatching "<redacted>"
            val path = parsed.path.orEmpty()
            "$scheme://$host$path"
        }.getOrDefault("<redacted>")
    }

    private fun sanitizeThrowableMessage(error: Throwable?): String {
        return syncErrorSanitizer.throwableMessage(error)
    }

    private fun sanitizeLogMessage(message: String?): String {
        return syncErrorSanitizer.sanitize(message)
    }

    private fun fullCatalogFallbackWarning(sectionLabel: String, error: Throwable?): String {
        return when (error) {
            is XtreamResponseTooLargeException ->
                syncMessage(SyncMessageCode.WARN_FULL_CATALOG_TOO_LARGE, syncSection(sectionLabel))
            else ->
                syncMessage(SyncMessageCode.WARN_FULL_CATALOG_FAILED, syncSection(sectionLabel))
        }
    }

    private fun categoryFailureWarning(sectionLabel: String, categoryName: String, error: Throwable): String {
        val safeCategoryName = sanitizeLogMessage(categoryName).takeIf { it.isNotBlank() } ?: "Unknown"
        return when (error) {
            is XtreamResponseTooLargeException ->
                syncMessage(SyncMessageCode.WARN_CATEGORY_TOO_LARGE, syncSection(sectionLabel), safeCategoryName)
            else ->
                syncMessage(
                    SyncMessageCode.WARN_CATEGORY_FAILED,
                    syncSection(sectionLabel),
                    safeCategoryName,
                    syncErrorSanitizer.userMessage(error, "Provider request failed.")
                )
        }
    }

    private suspend fun <T> executeCategoryRecoveryPlan(
        provider: Provider,
        categories: List<XtreamCategory>,
        initialConcurrency: Int,
        sectionLabel: String,
        sequentialModeWarning: String,
        onProgress: ((String) -> Unit)?,
        fetch: suspend (XtreamCategory) -> TimedCategoryOutcome<T>
    ): CategoryExecutionPlan<T> = xtreamSupport.executeCategoryRecoveryPlan(
        provider = provider,
        categories = categories,
        initialConcurrency = initialConcurrency,
        sectionLabel = sectionLabel,
        sequentialModeWarning = sequentialModeWarning,
        onProgress = onProgress,
        fetch = fetch
    )

    private suspend fun <T> retryTransient(
        maxAttempts: Int = 3,
        initialDelayMs: Long = 700L,
        block: suspend () -> T
    ): T = xtreamSupport.retryTransient(
        maxAttempts = maxAttempts,
        initialDelayMs = initialDelayMs,
        block = block
    )

    private suspend fun <T> attemptNonCancellation(block: suspend () -> T): Attempt<T> =
        xtreamSupport.attemptNonCancellation(block)

    private suspend fun <T> executeXtreamRequest(
        providerId: Long,
        stage: XtreamAdaptiveSyncPolicy.Stage,
        block: suspend () -> T
    ): T = xtreamSupport.executeXtreamRequest(providerId, stage, block)

    private suspend fun <T> withMovieRequestTimeout(
        requestLabel: String,
        block: suspend () -> T
    ): T = xtreamSupport.withMovieRequestTimeout(requestLabel, block)

    private suspend fun <T> withSeriesRequestTimeout(
        requestLabel: String,
        block: suspend () -> T
    ): T = xtreamSupport.withSeriesRequestTimeout(requestLabel, block)

    private suspend fun <T> retryXtreamCatalogTransient(providerId: Long, block: suspend () -> T): T =
        xtreamSupport.retryXtreamCatalogTransient(providerId, block)

    companion object {
        private const val PROGRESS_INTERVAL = 5_000
    }

    private suspend fun createXtreamSyncProvider(
        provider: Provider,
        useTextClassification: Boolean = true,
        enableBase64TextCompatibility: Boolean = false
    ): XtreamProvider {
        return when (val resolution = typedProviderClientFactory.xtream(
            syncProviderSnapshotAdapter.toSnapshot(provider),
            XtreamClientOptions(useTextClassification, enableBase64TextCompatibility)
        )) {
            is CapabilityResolution.Available -> resolution.capability
            is CapabilityResolution.ConfigurationError -> throw IllegalArgumentException(resolution.reason)
            is CapabilityResolution.Restricted -> throw IllegalArgumentException(resolution.reason)
            is CapabilityResolution.Unsupported -> throw IllegalArgumentException(resolution.reason)
        }
    }

    private fun createStalkerSyncProvider(provider: Provider): StalkerProvider {
        return when (val resolution = typedProviderClientFactory.stalker(syncProviderSnapshotAdapter.toSnapshot(provider))) {
            is CapabilityResolution.Available -> resolution.capability
            is CapabilityResolution.ConfigurationError -> throw IllegalArgumentException(resolution.reason)
            is CapabilityResolution.Restricted -> throw IllegalArgumentException(resolution.reason)
            is CapabilityResolution.Unsupported -> throw IllegalArgumentException(resolution.reason)
        }
    }

    /**
     * Rebuilds the persisted transport consent for sync-time re-authentication. Without this,
     * providers on cleartext HTTP (or user-accepted TLS) would fail every background
     * authentication with a consent challenge even though the user already consented when the
     * provider was added.
     */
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
        val uri = runCatching { java.net.URI(trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
        val host = uri.host?.lowercase()?.takeIf(String::isNotBlank) ?: return null
        val port = when {
            uri.port != -1 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        return StalkerTransportOrigin(scheme, host, port)
    }






    private suspend fun loadStalkerMoviesByCategory(
        api: StalkerProvider,
        categories: List<com.streamvault.domain.model.Category>,
        onProgress: ((String) -> Unit)?
    ): List<Movie> {
        if (categories.isEmpty()) {
            return requireResult(api.getVodStreams(null), "Failed to load movies")
        }
        return categories.flatMap { category ->
            progress(api.providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_LOADING_CATEGORY, category.name))
            requireResult(api.getVodStreams(category.id), "Failed to load movies for ${category.name}")
        }.distinctBy { it.streamId }
    }

    private suspend fun loadStalkerSeriesByCategory(
        api: StalkerProvider,
        categories: List<com.streamvault.domain.model.Category>,
        onProgress: ((String) -> Unit)?
    ): List<Series> {
        if (categories.isEmpty()) {
            return requireResult(api.getSeriesList(null), "Failed to load series")
        }
        return categories.flatMap { category ->
            progress(api.providerId, onProgress, syncMessage(SyncMessageCode.PROGRESS_LOADING_CATEGORY, category.name))
            requireResult(api.getSeriesList(category.id), "Failed to load series for ${category.name}")
        }.distinctBy { it.seriesId }
    }

    private fun <T> requireResult(result: com.streamvault.domain.model.Result<T>, fallbackMessage: String): T {
        return when (result) {
            is com.streamvault.domain.model.Result.Success -> result.data
            is com.streamvault.domain.model.Result.Error -> throw IllegalStateException(result.message.ifBlank { fallbackMessage }, result.exception)
            is com.streamvault.domain.model.Result.Loading -> throw IllegalStateException("Unexpected loading state")
        }
    }

    private fun logXtreamCatalogFallback(
        provider: Provider,
        section: String,
        stage: String,
        elapsedMs: Long,
        itemCount: Int?,
        error: Throwable?,
        nextStep: String
    ) = xtreamSupport.logXtreamCatalogFallback(provider, section, stage, elapsedMs, itemCount, error, nextStep)

    private suspend fun fetchLiveCategoryOutcome(
        provider: Provider,
        api: XtreamProvider,
        category: XtreamCategory
    ): TimedCategoryOutcome<Channel> = xtreamFetcher.fetchLiveCategoryOutcome(provider, api, category)


    private suspend fun fetchMovieCategoryOutcome(
        provider: Provider,
        api: XtreamProvider,
        category: XtreamCategory
    ): TimedCategoryOutcome<Movie> = xtreamFetcher.fetchMovieCategoryOutcome(provider, api, category)

    private suspend fun fetchSeriesCategoryOutcome(
        provider: Provider,
        api: XtreamProvider,
        category: XtreamCategory
    ): TimedCategoryOutcome<Series> = xtreamFetcher.fetchSeriesCategoryOutcome(provider, api, category)

    private suspend fun <T> continueFailedCategoryOutcomes(
        provider: Provider,
        timedOutcomes: List<TimedCategoryOutcome<T>>,
        fetchSequentially: suspend (XtreamCategory) -> TimedCategoryOutcome<T>,
        onCategoryRetried: ((completed: Int, total: Int, currentLabel: String) -> Unit)? = null
    ): List<TimedCategoryOutcome<T>> =
        xtreamSupport.continueFailedCategoryOutcomes(provider, timedOutcomes, fetchSequentially, onCategoryRetried)
}
