package com.streamvault.data.sync

import android.util.Log
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.remote.dto.XtreamLiveStreamRow
import com.streamvault.data.remote.dto.XtreamStream
import com.streamvault.data.remote.xtream.OkHttpXtreamApiService
import com.streamvault.data.remote.xtream.XtreamApiService
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.data.remote.xtream.XtreamParsingException
import com.streamvault.data.remote.xtream.XtreamUrlFactory
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.sync.Section
import com.streamvault.domain.sync.SyncProgress
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.system.measureTimeMillis
import com.streamvault.domain.sync.SyncMessageCode

private const val XTREAM_LIVE_STRATEGY_TAG = "SyncManager"

private enum class XtreamLiveDecodeMode {
    THIN_WITH_LEGACY_FALLBACK,
    LEGACY_ONLY
}

internal class LowMemoryCatalogAbortException(message: String) : IllegalStateException(message)

internal class SyncManagerXtreamLiveStrategy(
    private val xtreamCatalogApiService: XtreamApiService,
    private val xtreamCatalogHttpService: OkHttpXtreamApiService,
    private val xtreamAdaptiveSyncPolicy: XtreamAdaptiveSyncPolicy,
    private val xtreamSupport: SyncManagerXtreamSupport,
    private val xtreamFetcher: SyncManagerXtreamFetcher,
    private val catalogStrategySupport: SyncManagerCatalogStrategySupport,
    private val syncCatalogStore: SyncCatalogStore,
    private val progress: (Long, ((String) -> Unit)?, String) -> Unit,
    private val sanitizeThrowableMessage: (Throwable?) -> String,
    private val fullCatalogFallbackWarning: (String, Throwable?) -> String,
    private val categoryFailureWarning: (String, String, Throwable) -> String,
    private val liveCategorySequentialModeWarning: String,
    private val isCurrentlyLowOnMemory: () -> Boolean = { false },
    private val stageChannelItems: suspend (Long, List<Channel>, MutableSet<Long>, FallbackCategoryCollector, Long?) -> StagedCatalogSnapshot,
    private val emitProgress: (Long, SyncProgress) -> Unit,
    private val beforeBulkLiveBatch: suspend (Long) -> Unit = {}
) {
    suspend fun syncXtreamLiveCatalog(
        provider: Provider,
        api: XtreamProvider,
        existingMetadata: SyncMetadata,
        hiddenLiveCategoryIds: Set<Long>,
        onProgress: ((String) -> Unit)?,
        runtimeProfile: CatalogSyncRuntimeProfile,
        trackInitialLiveOnboarding: Boolean,
        effectiveLiveSyncMethod: EffectiveXtreamLiveSyncMethod = EffectiveXtreamLiveSyncMethod.STREAM_ALL,
        requiredHiddenLiveCategoryIds: Set<Long> = emptySet()
    ): CatalogSyncPayload<Channel> = coroutineScope {
        Log.i(XTREAM_LIVE_STRATEGY_TAG, "Xtream live strategy start for provider ${provider.id}.")
        // Recovery runs before entering this strategy. Any other saved batches
        // are unsealed attempts and cannot be reused by this import.
        syncCatalogStore.clearProviderStaging(provider.id)
        val shouldAttemptFullCatalog = effectiveLiveSyncMethod == EffectiveXtreamLiveSyncMethod.STREAM_ALL &&
            runtimeProfile.shouldAttemptFullLiveCatalog(trackInitialLiveOnboarding)
        // A stressed provider gets one request at a time. Starting metadata first
        // also avoids a one-slot deadlock when the writer needs that context.
        val requestSlots = Semaphore(xtreamAdaptiveSyncPolicy.liveRequestConcurrencyFor(provider.id))
        val categoryContext = async(start = CoroutineStart.UNDISPATCHED) {
            val rawLiveCategories = requestSlots.withPermit {
                when (val attempt = xtreamSupport.attemptNonCancellation {
                    xtreamSupport.retryXtreamCatalogTransient(provider.id) {
                        xtreamSupport.executeXtreamRequest(provider.id, XtreamAdaptiveSyncPolicy.Stage.LIGHTWEIGHT) {
                            xtreamCatalogApiService.getLiveCategories(
                                XtreamUrlFactory.buildPlayerApiUrl(
                                    serverUrl = provider.serverUrl,
                                    username = provider.username,
                                    password = provider.password,
                                    action = "get_live_categories"
                                )
                            )
                        }
                    }
                }) {
                    is Attempt.Success -> attempt.value
                    is Attempt.Failure -> {
                        Log.w(
                            XTREAM_LIVE_STRATEGY_TAG,
                            "Xtream live categories request failed for provider ${provider.id}: ${sanitizeThrowableMessage(attempt.error)}"
                        )
                        null
                    }
                }
            }
            // Cache even a failed (empty) result. Mapping must not retry category
            // metadata implicitly for every batch outside the request policy.
            val resolvedCategories = api.mapCategories(ContentType.LIVE, rawLiveCategories.orEmpty())
                .map { category -> category.toEntity(provider.id) }.takeIf { it.isNotEmpty() }
            rawLiveCategories to resolvedCategories
        }
        var fullPayload = CatalogSyncPayload<Channel>(
            catalogResult = CatalogStrategyResult.EmptyValid("full"), categories = null)
        if (shouldAttemptFullCatalog) {
            progress(provider.id, onProgress, XtreamLiveProgressLabels.LOADING)
            fullPayload = requestSlots.withPermit {
                loadXtreamLiveFull(
                    provider,
                    api,
                    runtimeProfile,
                    beforeMapping = { categoryContext.await() },
                    excludedCategoryIds = hiddenLiveCategoryIds - requiredHiddenLiveCategoryIds,
                    onProgress = onProgress
                )
            }
        }
        val (rawLiveCategories, resolvedCategories) = categoryContext.await()
        val filteredRawLiveCategories = rawLiveCategories.orEmpty().filterNot { category ->
            val id = category.categoryId.toLongOrNull()
            id in hiddenLiveCategoryIds && id !in requiredHiddenLiveCategoryIds
        }
        // Hidden categories still need a catalog shell after a provider is restored. The
        // channel fetch intentionally skips them, but filtering them out of the category
        // snapshot as well means a provider whose old rows were deleted can never recreate
        // the hidden category itself.
        val resolvedCatalogCategories = resolvedCategories?.takeIf { it.isNotEmpty() }

        if (shouldAttemptFullCatalog) {
            when (val fullResult = fullPayload.catalogResult) {
                is CatalogStrategyResult.Success -> return@coroutineScope fullPayload.copy(
                    categories = catalogStrategySupport.mergePreferredAndFallbackCategories(
                        resolvedCatalogCategories,
                        fullPayload.categories ?: catalogStrategySupport.buildFallbackLiveCategories(provider.id, fullResult.items)
                    ),
                    warnings = emptyList(),
                    strategyFeedback = XtreamStrategyFeedback(
                        attemptedFullCatalog = true,
                        fullCatalogUnsafe = false
                    )
                )
                is CatalogStrategyResult.Partial -> return@coroutineScope fullPayload.copy(
                    categories = catalogStrategySupport.mergePreferredAndFallbackCategories(
                        resolvedCatalogCategories,
                        fullPayload.categories ?: catalogStrategySupport.buildFallbackLiveCategories(provider.id, fullResult.items)
                    ),
                    warnings = emptyList(),
                    strategyFeedback = XtreamStrategyFeedback(
                        attemptedFullCatalog = true,
                        fullCatalogUnsafe = false
                    )
                )
                is CatalogStrategyResult.Failure -> {
                    // A different request topology cannot repair rejected credentials.
                    // Keep the original failure so activation/recovery stays terminal.
                    if (XtreamIndexRecoveryPolicy.isAuthenticationFailure(fullResult.error)) {
                        return@coroutineScope fullPayload
                    }
                }
                else -> Unit
            }
        } else {
            Log.i(
                XTREAM_LIVE_STRATEGY_TAG,
                "Xtream live full catalog skipped for provider ${provider.id}: hiddenCategories=${hiddenLiveCategoryIds.size} profile=${runtimeProfile.diagnosticsLabel} initial=$trackInitialLiveOnboarding."
            )
        }

        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY, syncSection("Live TV")))
        val categoryPayload = loadXtreamLiveByCategory(
            provider = provider,
            api = api,
            rawCategories = filteredRawLiveCategories,
            onProgress = onProgress,
            preferSequential = existingMetadata.liveSequentialFailuresRemembered || runtimeProfile.maxCategoryConcurrency <= 1,
            runtimeProfile = runtimeProfile
        )
        CatalogSyncPayload(
            catalogResult = categoryPayload.catalogResult,
            categories = catalogStrategySupport.mergePreferredAndFallbackCategories(
                resolvedCatalogCategories,
                categoryPayload.categories
            ),
            warnings = (categoryPayload.warnings + catalogStrategySupport.strategyWarnings(fullPayload.catalogResult)).distinct(),
            stagedSessionId = categoryPayload.stagedSessionId,
            stagedAcceptedCount = categoryPayload.stagedAcceptedCount,
            strategyFeedback = XtreamStrategyFeedback(
                attemptedFullCatalog = shouldAttemptFullCatalog,
                preferredSegmentedFirst = effectiveLiveSyncMethod == EffectiveXtreamLiveSyncMethod.CATEGORY_BY_CATEGORY || !shouldAttemptFullCatalog,
                fullCatalogUnsafe = (fullPayload.catalogResult as? CatalogStrategyResult.Failure)?.error?.let(catalogStrategySupport::shouldAvoidFullCatalogStrategy) == true,
                segmentedStressDetected = catalogStrategySupport.sawSegmentedStress(
                    warnings = catalogStrategySupport.strategyWarnings(fullPayload.catalogResult),
                    result = categoryPayload.catalogResult,
                    sequentialWarnings = setOf(liveCategorySequentialModeWarning)
                )
            )
        )
    }

    suspend fun loadXtreamLiveFull(
        provider: Provider,
        api: XtreamProvider,
        runtimeProfile: CatalogSyncRuntimeProfile,
        beforeMapping: suspend () -> Unit = {},
        excludedCategoryIds: Set<Long> = emptySet(),
        onProgress: ((String) -> Unit)? = null
    ): CatalogSyncPayload<Channel> = xtreamAdaptiveSyncPolicy.withLivePipelinePermit {
        loadXtreamLiveFullWithPermit(provider, api, runtimeProfile, beforeMapping, excludedCategoryIds, onProgress)
    }

    private suspend fun loadXtreamLiveFullWithPermit(
        provider: Provider,
        api: XtreamProvider,
        runtimeProfile: CatalogSyncRuntimeProfile,
        beforeMapping: suspend () -> Unit,
        excludedCategoryIds: Set<Long>,
        onProgress: ((String) -> Unit)?
    ): CatalogSyncPayload<Channel> {
        val endpoint = XtreamUrlFactory.buildPlayerApiUrl(
            serverUrl = provider.serverUrl,
            username = provider.username,
            password = provider.password,
            action = "get_live_streams"
        )
        val decodeMode = XtreamLiveDecodeMode.THIN_WITH_LEGACY_FALLBACK
        if (decodeMode == XtreamLiveDecodeMode.LEGACY_ONLY) {
            return loadXtreamLiveFullStreaming(
                provider = provider,
                decoderLabel = "legacy",
                failureNextStep = "category-bulk",
                streamItems = { item -> xtreamCatalogHttpService.streamLiveStreams(endpoint, onItem = item) },
                mapRawBatch = { batch -> api.mapLiveStreamsSequence(batch) },
                estimatedBytes = { it.estimatedBufferBytes() },
                beforeMapping = beforeMapping,
                runtimeProfile = runtimeProfile,
                excludedCategoryIds = excludedCategoryIds,
                onProgress = onProgress
            )
        }

        val thinPayload = loadXtreamLiveFullStreaming(
            provider = provider,
            decoderLabel = "thin",
            failureNextStep = "legacy-full",
            streamItems = { item -> xtreamCatalogHttpService.streamLiveStreamRows(endpoint, onItem = item) },
            mapRawBatch = { batch -> api.mapLiveStreamRowsSequence(batch) },
            estimatedBytes = { it.estimatedBufferBytes() },
            beforeMapping = beforeMapping,
            runtimeProfile = runtimeProfile,
            excludedCategoryIds = excludedCategoryIds,
            onProgress = onProgress
        )
        if (!thinPayload.shouldRetryLegacyFullDecode()) {
            return thinPayload
        }

        Log.w(
            XTREAM_LIVE_STRATEGY_TAG,
            "Xtream live thin full-catalog decode did not produce a usable result for provider ${provider.id}; retrying legacy decode."
        )
        return loadXtreamLiveFullStreaming(
            provider = provider,
            decoderLabel = "legacy",
            failureNextStep = "category-bulk",
            streamItems = { item -> xtreamCatalogHttpService.streamLiveStreams(endpoint, onItem = item) },
            mapRawBatch = { batch -> api.mapLiveStreamsSequence(batch) },
            estimatedBytes = { it.estimatedBufferBytes() },
            beforeMapping = beforeMapping,
            runtimeProfile = runtimeProfile,
            excludedCategoryIds = excludedCategoryIds,
            onProgress = onProgress
        )
    }

    private fun CatalogSyncPayload<Channel>.shouldRetryLegacyFullDecode(): Boolean {
        val result = catalogResult
        if ((result as? CatalogStrategyResult.Failure)?.error is LowMemoryCatalogAbortException) return false
        return (result is CatalogStrategyResult.Failure && result.error is XtreamParsingException) ||
            (result is CatalogStrategyResult.EmptyValid && result.warnings.any { warning ->
                warning.contains("raw items but none were usable", ignoreCase = true)
            })
    }

    private suspend fun <RawItem> loadXtreamLiveFullStreaming(
        provider: Provider,
        decoderLabel: String,
        failureNextStep: String,
        streamItems: suspend (suspend (RawItem) -> Unit) -> Int,
        mapRawBatch: suspend (Sequence<RawItem>) -> Sequence<Channel>,
        estimatedBytes: (RawItem) -> Long,
        beforeMapping: suspend () -> Unit,
        runtimeProfile: CatalogSyncRuntimeProfile,
        excludedCategoryIds: Set<Long>,
        onProgress: ((String) -> Unit)?
    ): CatalogSyncPayload<Channel> {
        var fallbackCollector = FallbackCategoryCollector(provider.id, ContentType.LIVE)
        val seenStreamIds = HashSet<Long>()
        var stagedSessionId: Long? = null
        var acceptedCount = 0
        var streamedRawCount = 0
        var filteredHiddenCount = 0
        var fullChannelsFailure: Throwable? = null
        var flushCount = 0
        var mappingElapsedMs = 0L
        var stagingElapsedMs = 0L
        val loadingProgress = XtreamLiveLoadingProgress { message -> progress(provider.id, onProgress, message) }

        suspend fun discardAttempt() {
            stagedSessionId?.let { syncCatalogStore.discardStagedImport(provider.id, it) }
            stagedSessionId = null
            seenStreamIds.clear()
            fallbackCollector = FallbackCategoryCollector(provider.id, ContentType.LIVE)
            acceptedCount = 0
        }

        fun abortIfLowMemory() {
            if (isCurrentlyLowOnMemory()) {
                // D12 — emission finale avant l'avortement low-memory : reflete l'etat
                // au moment de l'echec (section LIVE, mode indetermine, nombre d'items
                // deja acceptes). Le `reset()` du finally cote SyncManager (T3) viendra
                // ensuite ramener le flow a null — c'est volontaire (D7) pour eviter que
                // l'ecran suivant n'herite d'un etat partiel.
                emitProgress(provider.id,
                    SyncProgress(
                        section = Section.LIVE,
                        current = 0,
                        total = 0,
                        currentLabel = "",
                        itemsIndexed = acceptedCount
                    )
                )
                throw LowMemoryCatalogAbortException(
                    "Device entered low-memory state while streaming Live catalog; falling back to category sync."
                )
            }
        }

        suspend fun flushRawBatch(rawBatch: List<RawItem>) {
            if (rawBatch.isEmpty()) return
            beforeBulkLiveBatch(provider.id)
            lateinit var mappedChannels: List<Channel>
            mappingElapsedMs += measureTimeMillis {
                val mapped = mapRawBatch(rawBatch.asSequence()).toList()
                mappedChannels = mapped.filter { channel ->
                    val excluded = channel.categoryId != null && channel.categoryId in excludedCategoryIds
                    if (excluded) filteredHiddenCount++
                    !excluded
                }
            }
            lateinit var staged: StagedCatalogSnapshot
            stagingElapsedMs += measureTimeMillis {
                if (mappedChannels.isNotEmpty() && stagedSessionId == null) {
                    stagedSessionId = syncCatalogStore.newSessionId()
                }
                staged = stageChannelItems(
                    provider.id,
                    mappedChannels,
                    seenStreamIds,
                    fallbackCollector,
                    stagedSessionId
                )
            }
            stagedSessionId = staged.sessionId
            acceptedCount += staged.acceptedCount
            flushCount++
            // Counts represent successful staging writes, not a committed/ready catalog.
            loadingProgress.batchStaged(acceptedCount)
            emitProgress(provider.id,
                SyncProgress(
                    section = Section.LIVE,
                    current = 0,
                    total = 0,
                    currentLabel = XtreamLiveProgressLabels.LOADING,
                    itemsIndexed = acceptedCount
                )
            )
            abortIfLowMemory()
        }

        val fullChannelsElapsedMs = measureTimeMillis {
            when (val attempt = xtreamSupport.attemptNonCancellation {
                xtreamSupport.retryXtreamCatalogTransient(provider.id) {
                    loadingProgress.startAttempt()
                    streamedRawCount = 0
                    flushCount = 0
                    mappingElapsedMs = 0L
                    stagingElapsedMs = 0L
                    try {
                        xtreamSupport.executeXtreamRequest(provider.id, XtreamAdaptiveSyncPolicy.Stage.HEAVY) {
                            val stats = runXtreamLivePipeline(
                                batchRows = runtimeProfile.stageBatchSize,
                                batchBytes = runtimeProfile.liveBatchBytes,
                                queuedBatches = runtimeProfile.liveQueuedBatches,
                                estimatedBytes = estimatedBytes,
                                prepare = beforeMapping,
                                read = { emit -> streamItems { item -> streamedRawCount++; emit(item) } },
                                consume = { batch -> flushRawBatch(batch) }
                            )
                            Log.i("XtreamSyncTiming", "phase=live-pipeline rows=${stats.rows} batches=${stats.batches} reader_ms=${stats.readerMs} drain_ms=${stats.drainMs} send_wait_ms=${stats.sendWaitMs} outstanding_batch_bytes=${stats.outstandingBatchBytes} queue_capacity=${runtimeProfile.liveQueuedBatches} batch_byte_limit=${runtimeProfile.liveBatchBytes}")
                        }
                    } catch (error: Throwable) {
                        discardAttempt()
                        throw error
                    }
                }
            }) {
                is Attempt.Success -> Unit
                is Attempt.Failure -> {
                    fullChannelsFailure = attempt.error
                    stagedSessionId?.let { sessionId ->
                        syncCatalogStore.discardStagedImport(provider.id, sessionId)
                        stagedSessionId = null
                    }
                }
            }
        }

        if (fullChannelsFailure != null) {
            xtreamSupport.logXtreamCatalogFallback(
                provider = provider,
                section = "live",
                stage = "full catalog ($decoderLabel)",
                elapsedMs = fullChannelsElapsedMs,
                itemCount = streamedRawCount,
                error = fullChannelsFailure,
                nextStep = if (decoderLabel == "thin" && fullChannelsFailure !is XtreamParsingException) {
                    "category-bulk"
                } else failureNextStep
            )
            return CatalogSyncPayload(
                catalogResult = CatalogStrategyResult.Failure(
                    strategyName = "full",
                    error = fullChannelsFailure!!,
                    warnings = listOf(fullCatalogFallbackWarning("Live TV", fullChannelsFailure))
                ),
                categories = null
            )
        }

        loadingProgress.readerDrained(acceptedCount)
        if (streamedRawCount > 0 && (acceptedCount > 0 || filteredHiddenCount > 0)) {
            Log.i(
                XTREAM_LIVE_STRATEGY_TAG,
                "Xtream live full catalog succeeded for provider ${provider.id} using $decoderLabel decoder in ${fullChannelsElapsedMs}ms " +
                    "with $acceptedCount accepted items from $streamedRawCount raw items " +
                    "across $flushCount flushes; hidden_filtered=$filteredHiddenCount " +
                    "mapping=${mappingElapsedMs}ms staging=${stagingElapsedMs}ms profile=${runtimeProfile.diagnosticsLabel}."
            )
            if (acceptedCount == 0) {
                return CatalogSyncPayload(
                    catalogResult = CatalogStrategyResult.EmptyValid(
                        strategyName = "full",
                        warnings = listOf("Live full catalog returned raw items but none were usable after mapping.")
                    ),
                    categories = null
                )
            }
            return CatalogSyncPayload(
                catalogResult = CatalogStrategyResult.Success(
                    strategyName = "full",
                    items = emptyList()
                ),
                categories = fallbackCollector.entities().takeIf { it.isNotEmpty() },
                stagedSessionId = stagedSessionId,
                stagedAcceptedCount = acceptedCount
            )
        }
        xtreamSupport.logXtreamCatalogFallback(
            provider = provider,
            section = "live",
            stage = "full catalog ($decoderLabel)",
            elapsedMs = fullChannelsElapsedMs,
            itemCount = streamedRawCount,
            error = null,
            nextStep = "category-bulk"
        )
        return CatalogSyncPayload(
            catalogResult = CatalogStrategyResult.EmptyValid(
                strategyName = "full",
                warnings = listOf("Live full catalog returned an empty valid result.")
            ),
            categories = null
        )
    }

    suspend fun loadXtreamLiveByCategory(
        provider: Provider,
        api: XtreamProvider,
        rawCategories: List<XtreamCategory>,
        onProgress: ((String) -> Unit)?,
        preferSequential: Boolean,
        runtimeProfile: CatalogSyncRuntimeProfile
    ): CatalogSyncPayload<Channel> {
        val categories = rawCategories.filter { it.categoryId.isNotBlank() }
        if (categories.isEmpty()) {
            return CatalogSyncPayload(
                catalogResult = CatalogStrategyResult.Failure(
                    strategyName = "category_bulk",
                    error = IllegalStateException("No live categories available"),
                    warnings = listOf(syncMessage(SyncMessageCode.WARN_LIVE_CATEGORY_BULK_UNAVAILABLE))
                ),
                categories = null
            )
        }

        val fallbackCollector = FallbackCategoryCollector(provider.id, ContentType.LIVE)
        val stageMutex = Mutex()
        var stagedSessionId: Long? = null
        var stagedAcceptedCount = 0

        suspend fun fetchCompletedCategory(category: XtreamCategory): TimedCategoryOutcome<Channel> {
            var attemptSessionId = syncCatalogStore.newSessionId()
            val attemptSeenIds = HashSet<Long>()
            var attemptCategories = FallbackCategoryCollector(provider.id, ContentType.LIVE)
            var attemptHasRows = false

            suspend fun discardAttempt() {
                // Session identity is known before staging, including when the
                // writer throws after accepting a batch.
                syncCatalogStore.discardStagedImport(provider.id, attemptSessionId)
                attemptHasRows = false
            }

            try {
                val result = xtreamFetcher.fetchLiveCategoryOutcome(
                    provider = provider,
                    api = api,
                    category = category,
                    stageBatchSize = runtimeProfile.stageBatchSize,
                    onAttemptReset = {
                        if (attemptHasRows) discardAttempt()
                        attemptSessionId = syncCatalogStore.newSessionId()
                        attemptSeenIds.clear()
                        attemptCategories = FallbackCategoryCollector(provider.id, ContentType.LIVE)
                    },
                    onMappedBatch = { channels ->
                        if (channels.isNotEmpty()) {
                            attemptHasRows = true
                            stageChannelItems(
                                provider.id, channels, attemptSeenIds, attemptCategories, attemptSessionId
                            )
                        }
                    }
                )

                if (result.outcome is CategoryFetchOutcome.Success && attemptHasRows) {
                    stageMutex.withLock {
                        val target = stagedSessionId ?: syncCatalogStore.newSessionId()
                        val moved = syncCatalogStore.mergeCompletedLiveCategory(provider.id, attemptSessionId, target)
                        stagedSessionId = target
                        stagedAcceptedCount += moved
                        attemptCategories.entities().forEach {
                            fallbackCollector.record(it.categoryId, it.name, it.isAdult)
                        }
                    }
                }
                return result
            } finally {
                discardAttempt()
            }
        }

        var retainedSnapshot = false
        try {
            val adaptiveConcurrency = xtreamAdaptiveSyncPolicy.concurrencyFor(
                providerId = provider.id,
                workloadSize = categories.size,
                preferSequential = preferSequential,
                stage = XtreamAdaptiveSyncPolicy.Stage.LIVE_CATEGORY
            )
            val concurrency = adaptiveConcurrency.coerceAtMost(runtimeProfile.maxCategoryConcurrency)
            progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY_COUNT, syncSection("Live TV"), 0, categories.size))

            // D11 — le total de catégories LIVE est fige une seule fois ici : la liste
            // `categories` ne mute plus pendant la recuperation, donc la lambda
            // `onCategoryCompleted` recoit le meme denominateur a chaque fenetre.
            val executionPlan = xtreamSupport.executeCategoryRecoveryPlan(
                provider = provider,
                categories = categories,
                initialConcurrency = concurrency,
                sectionLabel = "Live TV",
                sequentialModeWarning = liveCategorySequentialModeWarning,
                onProgress = onProgress,
                fetch = ::fetchCompletedCategory,
                refillWorkers = true,
                onCategoryCompleted = { completed, total, currentLabel ->
                    // D6 — emission structuree en parallele du callback string deja emis par
                    // `executeCategoryRecoveryPlan` via `progress(...)`. Le compteur cumulatif
                    // `stagedAcceptedCount` est mis a jour de maniere thread-safe sous le
                    // `stageMutex` (cf `fetchCompletedCategory`), la lecture ici est best-effort
                    // (snapshot UX, pas une metrique business).
                    emitProgress(provider.id,
                        SyncProgress(
                            section = Section.LIVE,
                            current = completed,
                            total = total,
                            currentLabel = currentLabel,
                            itemsIndexed = stagedAcceptedCount
                        )
                    )
                }
            )
            var timedOutcomes = executionPlan.outcomes

            val categoryOutcomes = timedOutcomes.map { it.outcome }
            val failureCount = timedOutcomes.count { it.outcome is CategoryFetchOutcome.Failure }
            val fastFailureCount = timedOutcomes.count {
                it.elapsedMs <= 5_000L && it.outcome is CategoryFetchOutcome.Failure
            }
            val downgradeRecommended = catalogStrategySupport.shouldDowngradeCategorySync(
                categories.size,
                failureCount,
                fastFailureCount,
                categoryOutcomes
            )
            var fallbackWarnings = executionPlan.warnings
            if (executionPlan.stopReason == null && concurrency > 1 && catalogStrategySupport.shouldRetryFailedCategories(
                    categories.size,
                    failureCount,
                    downgradeRecommended,
                    categoryOutcomes
                )
            ) {
                val failedRetryTotal = timedOutcomes.count { it.outcome is CategoryFetchOutcome.Failure }
                Log.w(
                    XTREAM_LIVE_STRATEGY_TAG,
                    "Xtream live category sync is continuing in sequential mode for failed categories on provider ${provider.id}."
                )
                progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RETRYING_FAILED_CATEGORIES, 0, failedRetryTotal))
                timedOutcomes = xtreamSupport.continueFailedCategoryOutcomes(
                    provider = provider,
                    timedOutcomes = timedOutcomes,
                    fetchSequentially = ::fetchCompletedCategory,
                    stopReason = executionPlan.stopReason,
                    onCategoryRetried = { completed, total, _ ->
                        progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_RETRYING_FAILED_CATEGORIES, completed, total))
                    }
                )
                fallbackWarnings = (fallbackWarnings + if (downgradeRecommended) listOf(liveCategorySequentialModeWarning) else emptyList()).distinct()
            }

            val finalOutcomes = timedOutcomes.map { it.outcome }
            val warnings = finalOutcomes
                .filterIsInstance<CategoryFetchOutcome.Failure>()
                .map { failure -> categoryFailureWarning("Live TV", failure.categoryName, failure.error) } +
                fallbackWarnings

            val failedCategories = finalOutcomes.count { it is CategoryFetchOutcome.Failure }
            val emptyCategories = finalOutcomes.count { it is CategoryFetchOutcome.Empty }
            val successfulCategories = finalOutcomes.count { it is CategoryFetchOutcome.Success }
            val incompleteCoverage = finalOutcomes.size != categories.size
            Log.i(
                XTREAM_LIVE_STRATEGY_TAG,
                "Xtream live category strategy summary for provider ${provider.id}: successful=$successfulCategories empty=$emptyCategories failed=$failedCategories stagedChannels=$stagedAcceptedCount concurrency=$concurrency"
            )

            val payload: CatalogSyncPayload<Channel> = when {
                stagedAcceptedCount > 0 && failedCategories == 0 && !incompleteCoverage -> CatalogSyncPayload(
                    catalogResult = CatalogStrategyResult.Success("category_bulk", emptyList(), warnings.toList()),
                    categories = fallbackCollector.entities().takeIf { it.isNotEmpty() },
                    stagedSessionId = stagedSessionId,
                    stagedAcceptedCount = stagedAcceptedCount
                )
                stagedAcceptedCount > 0 -> CatalogSyncPayload(
                    catalogResult = CatalogStrategyResult.Partial("category_bulk", emptyList(), warnings.toList()),
                    categories = fallbackCollector.entities().takeIf { it.isNotEmpty() },
                    stagedSessionId = stagedSessionId,
                    stagedAcceptedCount = stagedAcceptedCount
                )
                failedCategories > 0 || incompleteCoverage -> CatalogSyncPayload(
                    catalogResult = CatalogStrategyResult.Failure(
                        strategyName = "category_bulk",
                        error = IllegalStateException("Live category-bulk sync failed for all usable categories"),
                        warnings = warnings.toList()
                    ),
                    categories = null
                )
                else -> CatalogSyncPayload(
                    catalogResult = CatalogStrategyResult.EmptyValid(
                        strategyName = "category_bulk",
                        warnings = listOf("All live categories returned valid empty results.")
                    ),
                    categories = null
                )
            }
            return payload.also { retainedSnapshot = it.stagedSessionId != null }
        } finally {
            if (!retainedSnapshot) {
                stagedSessionId?.let { syncCatalogStore.discardStagedImport(provider.id, it) }
            }
        }
    }
}
