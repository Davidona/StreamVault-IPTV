package com.streamvault.data.sync

import android.util.Log
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CatalogSyncDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.M3uChannelStageCursor
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.StagedNameRow
import com.streamvault.data.local.dao.StagedStreamCategory
import com.streamvault.data.local.dao.TmdbIdentityDao
import com.streamvault.data.local.dao.UserContentBindingFloor
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.CategoryImportStageEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelCategoryImportStageEntity
import com.streamvault.data.local.entity.ChannelImportStageEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.MovieImportStageEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.SeriesImportStageEntity
import com.streamvault.data.local.entity.TmdbIdentityEntity
import com.streamvault.data.parser.M3uPlaybackMetadataCodec
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.data.remote.xtream.XtreamStreamKind
import com.streamvault.data.remote.xtream.XtreamUrlFactory
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.util.SearchIndexText
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.coroutines.coroutineContext
import kotlin.random.Random

private const val STAGED_LOOKUP_CHUNK_SIZE = 500

internal class SyncCatalogStore(
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val categoryDao: CategoryDao,
    private val catalogSyncDao: CatalogSyncDao,
    private val tmdbIdentityDao: TmdbIdentityDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val workflowCommitFence: ProviderWorkflowCommitFence = ProviderWorkflowCommitFence(),
    private val sizeLimits: CatalogSizeLimits = CatalogSizeLimits(),
    /**
     * Runs after every catalog insert/update/delete below, inside the same provider transaction.
     * The catalog DAOs inherit the binder statements, so any of them can serve.
     */
    private val userContentBinder: UserContentBinder = UserContentBinder(movieDao),
    /**
     * Reads the provider's content policy. When set, a catalog write for a section the policy
     * switches off is dropped inside the commit transaction, so a worker that started before the
     * user turned the section off cannot bring rows back after the purge. Null disables the check.
     */
    private val sectionPolicy: (suspend (Long) -> ProviderContentPolicy?)? = null,
    /**
     * When true, the staged catalog is applied in many short transactions of about [applyBatchRows]
     * rows instead of one transaction for the whole catalog (see "Batched apply" below). When false
     * the old single-transaction apply runs unchanged.
     */
    private val batchedApply: Boolean = true,
    private val applyBatchRows: Int = DEFAULT_APPLY_BATCH_ROWS,
    /** Hides new variants of hidden grouped channels after each live write. Null disables it. */
    private val hiddenVariants: HiddenVariantKeeper? = null
) {
    init {
        require(applyBatchRows > 0) { "applyBatchRows must be positive" }
    }

    companion object {
        private const val TAG = "SyncCatalogStore"
        private const val STAGE_BATCH_SIZE = 500
        private const val EMPTY_CATEGORY_REPLIES_TO_ACCEPT = 3
        const val DEFAULT_APPLY_BATCH_ROWS = 2000
        private const val CATEGORY_SCOPE_QUERY_CHUNK_SIZE = 400
        private const val STAGED_CATEGORY_QUERY_CHUNK_SIZE = 900
        private val TEXT_WHITESPACE = Regex("\\s+")
        private const val HEX_DIGITS = "0123456789abcdef"
    }

    data class StagedLiveImportState(
        val sessionId: Long,
        val channelCount: Int,
        val movieCount: Int,
        val seriesCount: Int,
        val categories: List<CategoryEntity>
    )

    /**
     * Result returned from staged-import helpers that track both the accepted count and
     * whether the size limit was hit, so callers can choose between full-replace and
     * upsert-only commit semantics.
     */
    private data class StagingResult(val acceptedCount: Int, val overflowed: Boolean)

    private val sessionIds = AtomicLong(Random.nextLong(1L, Long.MAX_VALUE))
    private val digest = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    fun newSessionId(): Long {
        while (true) {
            val current = sessionIds.get()
            val next = if (current >= Long.MAX_VALUE - 1) {
                Random.nextLong(1L, Long.MAX_VALUE)
            } else {
                current + 1
            }
            if (sessionIds.compareAndSet(current, next)) {
                return next
            }
        }
    }

    suspend fun replaceLiveCatalog(
        providerId: Long,
        categories: List<CategoryEntity>?,
        channels: List<ChannelEntity>,
        afterCatalogApply: (suspend () -> Unit)? = null
    ): Int {
        val sessionId = newSessionId()
        val stagedChannels = buildChannelStages(providerId, sessionId, channels)
        val limitedChannels = limitChannels(providerId, stagedChannels)
        // If the provider exceeded the size limit we applied a subset. Running full stale
        // deletion would then delete every row outside the retained subset, converting a
        // safety cap into destructive data loss. Switch to upsert-only for overflow syncs.
        val overflowed = limitedChannels.size < stagedChannels.size
        try {
            clearProviderStaging(providerId)
            categories?.let { stageCategories(providerId, sessionId, it) }
            insertStageRows(limitedChannels, catalogSyncDao::insertChannelStages)
            keepingHiddenVariants(providerId) {
                commitCatalog(
                    providerId,
                    batched = batchedFor(afterCatalogApply),
                    head = { categories?.let { applyCategories(providerId, sessionId, "LIVE", pruneStale = !overflowed) } },
                    items = { applyChannelItems(providerId, sessionId, deleteStale = !overflowed, batched = batchedFor(afterCatalogApply)) },
                    tail = { afterCatalogApply?.invoke() }
                )
            }
            return limitedChannels.size
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun replaceMovieCatalog(providerId: Long, categories: List<CategoryEntity>?, movies: Sequence<MovieEntity>): Int {
        val sessionId = newSessionId()
        try {
            clearProviderStaging(providerId)
            categories?.let { stageCategories(providerId, sessionId, it) }
            val stagingResult = stageMovieSequence(providerId, sessionId, movies)
            commitCatalog(
                providerId,
                batched = batchedApply,
                head = { categories?.let { applyCategories(providerId, sessionId, "MOVIE", pruneStale = !stagingResult.overflowed) } },
                items = { applyMovieItems(providerId, sessionId, deleteStale = !stagingResult.overflowed, batched = batchedApply) }
            )
            movieDao.restoreWatchProgress(providerId)
            return stagingResult.acceptedCount
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun replaceSeriesCatalog(providerId: Long, categories: List<CategoryEntity>?, series: Sequence<SeriesEntity>): Int {
        val sessionId = newSessionId()
        try {
            clearProviderStaging(providerId)
            categories?.let { stageCategories(providerId, sessionId, it) }
            val stagingResult = stageSeriesSequence(providerId, sessionId, series)
            commitCatalog(
                providerId,
                batched = batchedApply,
                head = { categories?.let { applyCategories(providerId, sessionId, "SERIES", pruneStale = !stagingResult.overflowed) } },
                items = { applySeriesItems(providerId, sessionId, deleteStale = !stagingResult.overflowed, batched = batchedApply) }
            )
            return stagingResult.acceptedCount
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun applyStagedLiveCatalog(
        providerId: Long,
        sessionId: Long,
        categories: List<CategoryEntity>?,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        try {
            keepingHiddenVariants(providerId) {
                commitCatalog(
                    providerId,
                    batched = batchedFor(afterCatalogApply),
                    head = {
                        categories?.let { timed(providerId, "category-staging") { stageCategories(providerId, sessionId, it) } }
                        categories?.let { timed(providerId, "category-commit") { applyCategories(providerId, sessionId, "LIVE") } }
                    },
                    items = {
                        timed(providerId, "channel-insert-update-delete") {
                            applyChannelItems(providerId, sessionId, deleteStale = true, batched = batchedFor(afterCatalogApply))
                        }
                    },
                    // Room's content-sync triggers update search for these changed rows.
                    tail = { afterCatalogApply?.invoke() }
                )
            }
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /** Promotes completed category scopes while retaining channels from failed/unvisited scopes. */
    suspend fun applyStagedLiveCatalogWithCoverage(
        providerId: Long,
        sessionId: Long,
        categories: List<CategoryEntity>?,
        completeCategoryIds: Set<Long>,
        pruneCategories: Boolean,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        try {
            keepingHiddenVariants(providerId) {
                commitCatalog(
                    providerId,
                    batched = batchedFor(afterCatalogApply),
                    head = {
                        categories?.let { stageCategories(providerId, sessionId, it) }
                        categories?.let {
                            applyCategories(providerId, sessionId, ContentType.LIVE.name, pruneStale = pruneCategories)
                        }
                    },
                    items = {
                        fillChannelSearchNames(providerId, sessionId)
                        if (batchedFor(afterCatalogApply)) {
                            // Each category chunk deletes in its own transaction, after all updates and inserts.
                            val deleteOps = completeCategoryIds.chunked(CATEGORY_SCOPE_QUERY_CHUNK_SIZE)
                                .filter { it.isNotEmpty() }
                                .map { ids ->
                                    suspend {
                                        catalogSyncDao.deleteStaleChannelsForStageInCategories(providerId, sessionId, ids)
                                    }
                                }
                            runBatched(
                                providerId, ContentType.LIVE,
                                capture = { userContentBinder.captureLiveFloor(providerId) },
                                ops = channelBatchOps(providerId, sessionId, includeDeletes = false) + deleteOps
                            ) { floor ->
                                inOpenTransaction(providerId, ContentType.LIVE) { userContentBinder.bindLive(providerId, floor) }
                            }
                        } else if (sectionOpen(providerId, ContentType.LIVE)) {
                            val bindingFloor = userContentBinder.captureLiveFloor(providerId)
                            catalogSyncDao.updateChangedChannelsFromStage(providerId, sessionId)
                            updateChannelPositions(providerId, sessionId)
                            catalogSyncDao.insertMissingChannelsFromStage(providerId, sessionId)
                            channelDao.protectItemsInProtectedCategories(providerId)
                            completeCategoryIds.chunked(CATEGORY_SCOPE_QUERY_CHUNK_SIZE).forEach { ids ->
                                if (ids.isNotEmpty()) {
                                    catalogSyncDao.deleteStaleChannelsForStageInCategories(providerId, sessionId, ids)
                                }
                            }
                            userContentBinder.bindLive(providerId, bindingFloor)
                        }
                    },
                    tail = { afterCatalogApply?.invoke() }
                )
            }
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun applyStagedMovieCatalog(
        providerId: Long,
        sessionId: Long,
        categories: List<CategoryEntity>?,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        try {
            commitCatalog(
                providerId,
                batched = batchedFor(afterCatalogApply),
                head = {
                    categories?.let { stageCategories(providerId, sessionId, it) }
                    categories?.let { applyCategories(providerId, sessionId, "MOVIE") }
                },
                items = { applyMovieItems(providerId, sessionId, deleteStale = true, batched = batchedFor(afterCatalogApply)) },
                tail = { afterCatalogApply?.invoke() }
            )
            movieDao.restoreWatchProgress(providerId)
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun applyStagedSeriesCatalog(
        providerId: Long,
        sessionId: Long,
        categories: List<CategoryEntity>?,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        try {
            commitCatalog(
                providerId,
                batched = batchedFor(afterCatalogApply),
                head = {
                    categories?.let { stageCategories(providerId, sessionId, it) }
                    categories?.let { applyCategories(providerId, sessionId, "SERIES") }
                },
                items = { applySeriesItems(providerId, sessionId, deleteStale = true, batched = batchedFor(afterCatalogApply)) },
                tail = { afterCatalogApply?.invoke() }
            )
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    // ── Upsert-only staged apply methods (Issue 1: Partial commit scope) ──────────────

    /**
     * Staged live-catalog commit that updates and inserts without deleting stale rows.
     * Use when the staged session represents a partial (subset) of categories/channels —
     * absent rows must NOT be treated as deletions.
     */
    suspend fun applyStagedLiveCatalogUpsertOnly(
        providerId: Long,
        sessionId: Long,
        categories: List<CategoryEntity>?,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        try {
            keepingHiddenVariants(providerId) {
                commitCatalog(
                    providerId,
                    batched = batchedFor(afterCatalogApply),
                    head = {
                        categories?.let { stageCategories(providerId, sessionId, it) }
                        categories?.let { applyCategories(providerId, sessionId, "LIVE", pruneStale = false) }
                    },
                    items = { applyChannelItems(providerId, sessionId, deleteStale = false, batched = batchedFor(afterCatalogApply)) },
                    // Partial promotion uses the same trigger-maintained search index.
                    tail = { afterCatalogApply?.invoke() }
                )
            }
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /**
     * Staged movie-catalog commit that updates and inserts without deleting stale rows.
     * Use when the staged session represents a partial (subset) of categories/pages.
     */
    suspend fun applyStagedMovieCatalogUpsertOnly(providerId: Long, sessionId: Long, categories: List<CategoryEntity>?) {
        try {
            commitCatalog(
                providerId,
                batched = batchedApply,
                head = {
                    categories?.let { stageCategories(providerId, sessionId, it) }
                    categories?.let { applyCategories(providerId, sessionId, "MOVIE", pruneStale = false) }
                },
                items = { applyMovieItems(providerId, sessionId, deleteStale = false, batched = batchedApply) }
            )
            movieDao.restoreWatchProgress(providerId)
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /**
     * Staged series-catalog commit that updates and inserts without deleting stale rows.
     * Use when the staged session represents a partial (subset) of categories/pages.
     */
    suspend fun applyStagedSeriesCatalogUpsertOnly(providerId: Long, sessionId: Long, categories: List<CategoryEntity>?) {
        try {
            commitCatalog(
                providerId,
                batched = batchedApply,
                head = {
                    categories?.let { stageCategories(providerId, sessionId, it) }
                    categories?.let { applyCategories(providerId, sessionId, "SERIES", pruneStale = false) }
                },
                items = { applySeriesItems(providerId, sessionId, deleteStale = false, batched = batchedApply) }
            )
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /**
     * Non-staged live-catalog upsert: stages the given channels, then updates and inserts
     * without deleting stale rows. Used for partial Xtream category results.
     */
    suspend fun upsertLiveCatalog(
        providerId: Long,
        categories: List<CategoryEntity>?,
        channels: List<ChannelEntity>,
        afterCatalogApply: (suspend () -> Unit)? = null
    ): Int {
        val sessionId = newSessionId()
        val stagedChannels = buildChannelStages(providerId, sessionId, channels)
        try {
            clearProviderStaging(providerId)
            categories?.let { stageCategories(providerId, sessionId, it) }
            insertStageRows(stagedChannels, catalogSyncDao::insertChannelStages)
            keepingHiddenVariants(providerId) {
                commitCatalog(
                    providerId,
                    batched = batchedFor(afterCatalogApply),
                    head = { categories?.let { applyCategories(providerId, sessionId, "LIVE", pruneStale = false) } },
                    items = { applyChannelItems(providerId, sessionId, deleteStale = false, batched = batchedFor(afterCatalogApply)) },
                    tail = { afterCatalogApply?.invoke() }
                )
            }
            return stagedChannels.size
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /**
     * Non-staged movie-catalog upsert: stages the given movies, then updates and inserts
     * without deleting stale rows. Used for partial Xtream category/page results.
     */
    suspend fun upsertMovieCatalog(providerId: Long, categories: List<CategoryEntity>?, movies: Sequence<MovieEntity>): Int {
        val sessionId = newSessionId()
        try {
            clearProviderStaging(providerId)
            categories?.let { stageCategories(providerId, sessionId, it) }
            val stagingResult = stageMovieSequence(providerId, sessionId, movies)
            commitCatalog(
                providerId,
                batched = batchedApply,
                head = { categories?.let { applyCategories(providerId, sessionId, "MOVIE", pruneStale = false) } },
                items = { applyMovieItems(providerId, sessionId, deleteStale = false, batched = batchedApply) }
            )
            movieDao.restoreWatchProgress(providerId)
            return stagingResult.acceptedCount
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /**
     * Non-staged series-catalog upsert: stages the given series, then updates and inserts
     * without deleting stale rows. Used for partial Xtream category/page results.
     */
    suspend fun upsertSeriesCatalog(providerId: Long, categories: List<CategoryEntity>?, series: Sequence<SeriesEntity>): Int {
        val sessionId = newSessionId()
        try {
            clearProviderStaging(providerId)
            categories?.let { stageCategories(providerId, sessionId, it) }
            val stagingResult = stageSeriesSequence(providerId, sessionId, series)
            commitCatalog(
                providerId,
                batched = batchedApply,
                head = { categories?.let { applyCategories(providerId, sessionId, "SERIES", pruneStale = false) } },
                items = { applySeriesItems(providerId, sessionId, deleteStale = false, batched = batchedApply) }
            )
            return stagingResult.acceptedCount
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun upsertCategories(providerId: Long, type: String, categories: List<CategoryEntity>) {
        val sessionId = newSessionId()
        try {
            clearProviderStaging(providerId)
            stageCategories(providerId, sessionId, categories)
            providerTransaction(providerId) {
                applyCategories(providerId, sessionId, type, pruneStale = false)
            }
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    suspend fun replaceCategories(providerId: Long, type: String, categories: List<CategoryEntity>) {
        val sessionId = newSessionId()
        try {
            clearProviderStaging(providerId)
            stageCategories(providerId, sessionId, categories)
            providerTransaction(providerId) {
                applyCategories(providerId, sessionId, type)
            }
        } finally {
            clearSession(providerId, sessionId)
        }
    }

    /** Empty category replies in a row for a provider and type that already has categories. */
    private val emptyCategoryReplies = ConcurrentHashMap<Pair<Long, String>, Int>()

    /**
     * [replaceCategories], except that an empty reply keeps the stored categories:
     * it is more likely a portal problem than a real change. As with the M3U shrink guard, the
     * [EMPTY_CATEGORY_REPLIES_TO_ACCEPT]th empty reply in a row is believed, so a provider that
     * really dropped them is not stuck with them.
     *
     * @return the number of categories that stand after the call.
     */
    suspend fun replaceCategoriesUnlessEmptyReply(
        providerId: Long,
        type: String,
        categories: List<CategoryEntity>
    ): Int {
        val key = providerId to type
        if (categories.isEmpty()) {
            val stored = categoryDao.getByProviderAndTypeSync(providerId, type).size
            if (stored > 0 && emptyCategoryReplies.merge(key, 1, Int::plus)!! < EMPTY_CATEGORY_REPLIES_TO_ACCEPT) {
                Log.w(TAG, "Provider $providerId returned no $type categories; keeping the $stored stored ones")
                return stored
            }
        }
        emptyCategoryReplies.remove(key)
        replaceCategories(providerId, type, categories)
        return categories.size
    }

    suspend fun stageChannelBatch(providerId: Long, sessionId: Long, channels: List<ChannelEntity>) {
        stageChannelBatchInternal(providerId, sessionId, channels, null)
    }

    /** Stages the [channels] whose stream the session does not hold yet, and returns them. */
    suspend fun stageMissingChannels(providerId: Long, sessionId: Long, channels: List<ChannelEntity>): List<ChannelEntity> {
        val stagedIds = channels.map { it.streamId }.chunked(STAGED_LOOKUP_CHUNK_SIZE)
            .flatMap { catalogSyncDao.getStagedChannelCategories(providerId, sessionId, it) }
            .mapTo(HashSet()) { it.streamId }
        val missing = channels.filterNot { it.streamId in stagedIds }
        if (missing.isNotEmpty()) stageChannelBatch(providerId, sessionId, missing)
        return missing
    }

    /** M3U-only staging uses the stage-table key for bounded-memory duplicate detection. */
    suspend fun stageM3uChannelBatch(providerId: Long, sessionId: Long, channels: List<ChannelEntity>): Int =
        stageM3uChannelBatch(providerId, sessionId, channels, emptyMap())

    /**
     * [secondaryCategories] holds, per row (keyed by stream id and primary category id), the further
     * categories of a multi-group `group-title`; they are staged in the same transaction.
     */
    suspend fun stageM3uChannelBatch(
        providerId: Long,
        sessionId: Long,
        channels: List<ChannelEntity>,
        secondaryCategories: Map<Pair<Long, Long?>, List<Long>>
    ): Int =
        timed(providerId, "m3u-channel-staging-batch(${channels.size})") {
            providerTransaction(providerId) {
                val currentCount = catalogSyncDao.countChannelStages(providerId, sessionId)
                val insertedCount = stageM3uRowsKeepingGroupCopies(
                    providerId = providerId,
                    rows = channels,
                    streamIdOf = { it.streamId },
                    categoryIdOf = { it.categoryId },
                    withStreamId = { channel, id -> channel.copy(streamId = id) },
                    toStages = { rows -> buildChannelStages(providerId, sessionId, rows) },
                    insert = catalogSyncDao::insertM3uChannelStagesIgnoringConflicts,
                    stagedCategories = { ids -> catalogSyncDao.getStagedChannelCategories(providerId, sessionId, ids) },
                    onGroupCopy = { copy ->
                        // The stream is now listed in this category by its own row: drop a secondary
                        // membership of the original row for it so the channel is not listed twice.
                        copy.categoryId?.let { categoryId ->
                            catalogSyncDao.deleteChannelCategoryStage(providerId, sessionId, copy.originStreamId, categoryId)
                        }
                    }
                )
                requireStageCapacity(
                    currentCount = currentCount,
                    incomingCount = insertedCount,
                    maximum = sizeLimits.maxChannelsPerProvider,
                    label = "channel"
                )
                if (secondaryCategories.isNotEmpty()) {
                    stageChannelSecondaryCategories(providerId, sessionId, channels, secondaryCategories)
                }
                insertedCount
            }
        }

    /** M3U-only staging counterpart for VOD rows. Other providers retain replace semantics. */
    suspend fun stageM3uMovieBatch(providerId: Long, sessionId: Long, movies: List<MovieEntity>): Int =
        timed(providerId, "m3u-movie-staging-batch(${movies.size})") {
            providerTransaction(providerId) {
                val currentCount = catalogSyncDao.countMovieStages(providerId, sessionId)
                val insertedCount = stageM3uRowsKeepingGroupCopies(
                    providerId = providerId,
                    rows = movies,
                    streamIdOf = { it.streamId },
                    categoryIdOf = { it.categoryId },
                    withStreamId = { movie, id -> movie.copy(streamId = id) },
                    toStages = { rows -> buildMovieStages(providerId, sessionId, rows) },
                    insert = catalogSyncDao::insertM3uMovieStagesIgnoringConflicts,
                    stagedCategories = { ids -> catalogSyncDao.getStagedMovieCategories(providerId, sessionId, ids) }
                )
                requireStageCapacity(
                    currentCount = currentCount,
                    incomingCount = insertedCount,
                    maximum = sizeLimits.maxMoviesPerProvider,
                    label = "movie"
                )
                insertedCount
            }
        }

    suspend fun m3uChannelStagePage(
        providerId: Long,
        sessionId: Long,
        afterRowId: Long?,
        categoryIds: List<Long>?,
        limit: Int
    ): List<M3uChannelStageCursor> = if (categoryIds == null) {
        catalogSyncDao.getM3uChannelStagePage(providerId, sessionId, afterRowId, limit)
    } else {
        require(categoryIds.isNotEmpty())
        catalogSyncDao.getM3uChannelStagePageForCategories(
            providerId,
            sessionId,
            afterRowId,
            categoryIds,
            limit
        )
    }

    /** Only for fresh, isolated attempts whose writer admits each ID once. */
    suspend fun stageAdmittedLiveBatch(providerId: Long, sessionId: Long, channels: List<ChannelEntity>, admittedCount: Int) {
        stageChannelBatchInternal(providerId, sessionId, channels, admittedCount)
    }

    private suspend fun stageChannelBatchInternal(providerId: Long, sessionId: Long, channels: List<ChannelEntity>, admittedCount: Int?) {
        timed(providerId, "channel-staging-batch(${channels.size})") {
            val stages = buildChannelStages(providerId, sessionId, channels)
            providerTransaction(providerId) {
                val previousCount = if (admittedCount == null) {
                    catalogSyncDao.countChannelStages(providerId, sessionId)
                } else {
                    require(admittedCount >= stages.size)
                    if (admittedCount == stages.size) {
                        // Establish the fresh-session invariant once. Recovery and
                        // generic writers still use database accounting.
                        check(catalogSyncDao.countChannelStages(providerId, sessionId) == 0)
                    }
                    admittedCount - stages.size
                }
                requireStageCapacity(
                    currentCount = previousCount,
                    incomingCount = stages.size,
                    maximum = sizeLimits.maxChannelsPerProvider,
                    label = "channel"
                )
                insertStageRows(stages, catalogSyncDao::insertChannelStages)
            }
        }
    }

    private suspend fun <T> timed(providerId: Long, stage: String, block: suspend () -> T): T {
        val startedAt = System.nanoTime()
        return try {
            block()
        } finally {
            Log.i(TAG, "catalog timing provider=$providerId stage=$stage took=${(System.nanoTime() - startedAt) / 1_000_000}ms")
        }
    }

    suspend fun stageMovieBatch(providerId: Long, sessionId: Long, movies: List<MovieEntity>) {
        providerTransaction(providerId) {
            requireStageCapacity(
                currentCount = catalogSyncDao.countMovieStages(providerId, sessionId),
                incomingCount = movies.distinctBy { it.streamId }.size,
                maximum = sizeLimits.maxMoviesPerProvider,
                label = "movie"
            )
            insertStageRows(buildMovieStages(providerId, sessionId, movies), catalogSyncDao::insertMovieStages)
        }
    }

    suspend fun stageSeriesBatch(providerId: Long, sessionId: Long, series: List<SeriesEntity>) {
        insertStageRows(buildSeriesStages(providerId, sessionId, series), catalogSyncDao::insertSeriesStages)
    }

    suspend fun stageCategories(providerId: Long, sessionId: Long, categories: List<CategoryEntity>) {
        val rows = categories
            .distinctBy { it.categoryId to it.type }
            .map { category ->
                CategoryImportStageEntity(
                    sessionId = sessionId,
                    providerId = providerId,
                    categoryId = category.categoryId,
                    name = category.name,
                    parentId = category.parentId,
                    type = category.type,
                    providerOrder = category.providerOrder,
                    isAdult = category.isAdult,
                    syncFingerprint = categoryFingerprint(category)
                )
            }
        providerTransaction(providerId) {
            rows.groupBy { it.type }.forEach { (type, typeRows) ->
                requireStageCapacity(
                    currentCount = catalogSyncDao.countCategoryStages(providerId, sessionId, type.name),
                    incomingCount = typeRows.size,
                    maximum = sizeLimits.maxM3uCategoriesPerType,
                    label = "${type.name.lowercase()} category"
                )
            }
            insertStageRows(rows, catalogSyncDao::insertCategoryStages)
        }
    }

    suspend fun finalizeStagedImport(
        providerId: Long,
        sessionId: Long,
        liveCategories: List<CategoryEntity>?,
        movieCategories: List<CategoryEntity>?,
        includeLive: Boolean,
        includeMovies: Boolean,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        val write: suspend () -> Unit = {
            if (batchedFor(afterCatalogApply)) {
                finalizeStagedImportBatched(
                    providerId, sessionId, liveCategories, movieCategories, includeLive, includeMovies, afterCatalogApply
                )
            } else providerTransaction(providerId) {
                if (includeLive && sectionOpen(providerId, ContentType.LIVE)) {
                    stageCategories(providerId, sessionId, liveCategories.orEmpty())
                    applyCategories(providerId, sessionId, "LIVE")
                    applyChannelItems(providerId, sessionId, deleteStale = true, batched = false)
                    // Membership changes do not change a channel's fingerprint, so always rebuild.
                    catalogSyncDao.clearChannelCategoryMemberships(providerId)
                    catalogSyncDao.insertChannelCategoryMembershipsFromStage(providerId, sessionId)
                    catalogSyncDao.protectChannelsInProtectedSecondaryCategories(providerId)
                }
                if (includeMovies && sectionOpen(providerId, ContentType.MOVIE)) {
                    stageCategories(providerId, sessionId, movieCategories.orEmpty())
                    applyCategories(providerId, sessionId, "MOVIE")
                    applyMovieItems(providerId, sessionId, deleteStale = true, batched = false)
                }
                if (includeLive || includeMovies) {
                    afterCatalogApply?.invoke()
                }
            }
        }
        if (includeLive) keepingHiddenVariants(providerId, write) else write()
        if (includeMovies) {
            movieDao.restoreWatchProgress(providerId)
        }
    }

    /** Promotes one complete Jellyfin Movies+Series snapshot: one Room transaction, or batched when [batchedApply]. */
    suspend fun applyStagedJellyfinCatalog(
        providerId: Long,
        movieSessionId: Long,
        seriesSessionId: Long,
        movieCategories: List<CategoryEntity>,
        seriesCategories: List<CategoryEntity>,
        afterCatalogApply: (suspend () -> Unit)? = null
    ) {
        try {
            if (batchedFor(afterCatalogApply)) {
                providerTransaction(providerId) {
                    stageCategories(providerId, movieSessionId, movieCategories)
                    applyCategories(providerId, movieSessionId, "MOVIE")
                }
                applyMovieItems(providerId, movieSessionId, deleteStale = true, batched = true)
                providerTransaction(providerId) {
                    stageCategories(providerId, seriesSessionId, seriesCategories)
                    applyCategories(providerId, seriesSessionId, "SERIES")
                }
                applySeriesItems(providerId, seriesSessionId, deleteStale = true, batched = true)
                providerTransaction(providerId) {
                    afterCatalogApply?.invoke()
                }
            } else providerTransaction(providerId) {
                stageCategories(providerId, movieSessionId, movieCategories)
                applyCategories(providerId, movieSessionId, "MOVIE")
                applyMovieItems(providerId, movieSessionId, deleteStale = true, batched = false)

                stageCategories(providerId, seriesSessionId, seriesCategories)
                applyCategories(providerId, seriesSessionId, "SERIES")
                applySeriesItems(providerId, seriesSessionId, deleteStale = true, batched = false)
                afterCatalogApply?.invoke()
            }
            movieDao.restoreWatchProgress(providerId)
        } finally {
            withContext(NonCancellable) {
                clearSession(providerId, movieSessionId)
                if (seriesSessionId != movieSessionId) clearSession(providerId, seriesSessionId)
            }
        }
    }

    suspend fun discardStagedImport(providerId: Long, sessionId: Long) {
        clearSession(providerId, sessionId)
    }

    suspend fun <T> withLiveCatalogFence(providerId: Long, block: suspend () -> T): T =
        providerTransaction(providerId, block)

    suspend fun sealCompletedLiveImport(
        providerId: Long,
        sessionId: Long,
        expectedCount: Int,
        categories: List<CategoryEntity>?,
        writeReceipt: suspend () -> Unit
    ) {
        providerTransaction(providerId) {
            check(expectedCount > 0 && catalogSyncDao.countChannelStages(providerId, sessionId) == expectedCount)
            categories?.let { stageCategories(providerId, sessionId, it) }
            writeReceipt()
        }
    }

    suspend fun mergeCompletedLiveCategory(providerId: Long, sourceSessionId: Long, targetSessionId: Long): Int {
        require(sourceSessionId != targetSessionId)
        return providerTransaction(providerId) {
            val moved = catalogSyncDao.moveCompletedChannelStages(providerId, sourceSessionId, targetSessionId)
            requireStageCapacity(
                currentCount = catalogSyncDao.countChannelStages(providerId, targetSessionId),
                incomingCount = 0,
                maximum = sizeLimits.maxChannelsPerProvider,
                label = "channel"
            )
            catalogSyncDao.clearChannelStages(providerId, sourceSessionId)
            moved
        }
    }

    private suspend fun <T> providerTransaction(
        providerId: Long,
        block: suspend () -> T
    ): T = transactionRunner.inTransaction {
        workflowCommitFence.assertCanCommit(providerId)
        block()
    }

    /**
     * False when the user switched [type]'s section off. Called inside the commit transaction, so
     * a switch-off that committed first (and is followed by a purge) is always seen here and the
     * write is dropped. An edit sync judges by its candidate policy until the edit is committed.
     */
    private suspend fun sectionOpen(providerId: Long, type: ContentType): Boolean {
        val candidate = coroutineContext[CandidatePolicyContext]?.takeIf { it.providerId == providerId }
        val policy = candidate?.policy ?: sectionPolicy?.invoke(providerId) ?: return true
        // Only Xtream and Stalker have switches; nothing is ever dropped for other types.
        val open = !policy.sectionsSwitchable || policy.allows(type)
        if (!open) Log.i(TAG, "Dropping ${type.name} catalog write for provider $providerId: section is turned off")
        return open
    }

    private fun requireStageCapacity(currentCount: Int, incomingCount: Int, maximum: Int, label: String) {
        if (incomingCount > maximum - currentCount) {
            throw CatalogAdmissionExceeded("Staged $label limit exceeded")
        }
    }

    suspend fun stagedLiveImportState(providerId: Long, sessionId: Long): StagedLiveImportState {
        val stagedCategories = catalogSyncDao.getCategoryStages(providerId, sessionId, "LIVE")
        val categorySummaries = catalogSyncDao.getChannelStageCategorySummaries(providerId, sessionId)
        return StagedLiveImportState(
            sessionId = sessionId,
            channelCount = catalogSyncDao.countChannelStages(providerId, sessionId),
            movieCount = catalogSyncDao.countMovieStages(providerId, sessionId),
            seriesCount = catalogSyncDao.countSeriesStages(providerId, sessionId),
            categories = if (stagedCategories.isNotEmpty()) {
                stagedCategories.map { stage ->
                    CategoryEntity(
                        categoryId = stage.categoryId,
                        name = stage.name,
                        parentId = stage.parentId,
                        type = ContentType.LIVE,
                        providerId = providerId,
                        providerOrder = stage.providerOrder,
                        isAdult = stage.isAdult
                    )
                }
            } else {
                categorySummaries.map { summary ->
                    CategoryEntity(
                        categoryId = summary.categoryId,
                        name = summary.name,
                        parentId = 0,
                        type = ContentType.LIVE,
                        providerId = providerId,
                        isAdult = summary.isAdult
                    )
                }
            }
        )
    }

    suspend fun clearProviderStaging(providerId: Long) {
        providerTransaction(providerId) {
            catalogSyncDao.clearProviderChannelStages(providerId)
            catalogSyncDao.clearProviderChannelCategoryStages(providerId)
            catalogSyncDao.clearProviderMovieStages(providerId)
            catalogSyncDao.clearProviderSeriesStages(providerId)
            catalogSyncDao.clearProviderCategoryStages(providerId)
        }
    }

    /** Runs one live catalog write; see [HiddenVariantKeeper]. Call outside the write's transaction. */
    private suspend fun <T> keepingHiddenVariants(providerId: Long, write: suspend () -> T): T {
        val keeper = hiddenVariants ?: return write()
        val snapshot = keeper.capture(providerId) ?: return write()
        return try {
            write()
        } finally {
            // A batched write that stops half way has still added rows.
            withContext(NonCancellable) { keeper.hideNewVariants(snapshot) }
        }
    }

    private suspend fun applyCategories(
        providerId: Long,
        sessionId: Long,
        type: String,
        pruneStale: Boolean = true
    ) {
        if (!sectionOpen(providerId, ContentType.valueOf(type))) return
        val stagedByCategoryId = catalogSyncDao.getCategoryStages(providerId, sessionId, type)
            .associateBy { it.categoryId }
        val changed = categoryDao.getByProviderAndTypeSync(providerId, type)
            .mapNotNull { current ->
                val stage = stagedByCategoryId[current.categoryId] ?: return@mapNotNull null
                if (current.syncFingerprint == stage.syncFingerprint) return@mapNotNull null
                // User-set protection is preserved across provider metadata changes (rename,
                // parent, adult-flag), and a locked category that the list leaves out is kept.
                // Only an explicit user action removes a lock.
                current.copy(
                    name = stage.name,
                    parentId = stage.parentId,
                    isAdult = stage.isAdult,
                    providerOrder = stage.providerOrder,
                    isUserProtected = current.isUserProtected,
                    syncFingerprint = stage.syncFingerprint
                )
            }
        if (changed.isNotEmpty()) {
            categoryDao.updateAll(changed)
        }
        catalogSyncDao.insertMissingCategoriesFromStage(providerId, sessionId, type)
        if (pruneStale) {
            catalogSyncDao.deleteStaleCategoriesForStage(providerId, sessionId, type)
        }
    }

    private suspend fun updateChannelPositions(
        providerId: Long,
        sessionId: Long,
        fromKey: Long = Long.MIN_VALUE,
        toKey: Long = Long.MAX_VALUE
    ) = catalogSyncDao.updateChannelPositionsFromStage(providerId, sessionId, fromKey, toKey) { update ->
        transactionRunner.keepingChannelSearchIndex(update)
    }

    private suspend fun fillChannelSearchNames(providerId: Long, sessionId: Long) = fillSearchNames(
        providerId,
        { after, limit -> catalogSyncDao.getChannelStagesWithoutSearchName(providerId, sessionId, after, limit) },
        catalogSyncDao::setChannelStageSearchName
    )

    private suspend fun fillMovieSearchNames(providerId: Long, sessionId: Long) = fillSearchNames(
        providerId,
        { after, limit -> catalogSyncDao.getMovieStagesWithoutSearchName(providerId, sessionId, after, limit) },
        catalogSyncDao::setMovieStageSearchName
    )

    private suspend fun fillSeriesSearchNames(providerId: Long, sessionId: Long) = fillSearchNames(
        providerId,
        { after, limit -> catalogSyncDao.getSeriesStagesWithoutSearchName(providerId, sessionId, after, limit) },
        catalogSyncDao::setSeriesStageSearchName
    )

    /**
     * Must run before the staged rows of a section are copied to the catalog. Rows staged by a version before
     * database 109 have an empty `search_name`; the index triggers skip those, and nothing would add them later.
     * Normally this finds no rows. Advances by row id, because a name without letters keeps an empty key.
     */
    private suspend fun fillSearchNames(
        providerId: Long,
        // Nullable for the same reason as in [batchKeys].
        rowsAfter: suspend (after: Long, limit: Int) -> List<StagedNameRow>?,
        save: suspend (rowId: Long, searchName: String) -> Unit
    ) {
        var after = 0L
        do {
            val rows = rowsAfter(after, applyBatchRows).orEmpty()
            if (rows.isEmpty()) return
            val keys = rows.map { it.rowId to SearchIndexText.indexKey(it.name) }
            providerTransaction(providerId) { keys.forEach { (rowId, key) -> save(rowId, key) } }
            after = rows.last().rowId
        } while (rows.size == applyBatchRows)
    }

    private suspend fun applyChannels(providerId: Long, sessionId: Long) {
        if (!sectionOpen(providerId, ContentType.LIVE)) return
        val bindingFloor = userContentBinder.captureLiveFloor(providerId)
        catalogSyncDao.updateChangedChannelsFromStage(providerId, sessionId)
        updateChannelPositions(providerId, sessionId)
        catalogSyncDao.insertMissingChannelsFromStage(providerId, sessionId)
        channelDao.protectItemsInProtectedCategories(providerId)
        catalogSyncDao.deleteStaleChannelsForStage(providerId, sessionId)
        userContentBinder.bindLive(providerId, bindingFloor)
    }

    /**
     * Upsert-only channel apply: updates and inserts staged rows without deleting any
     * existing rows. Used when a partial result or size-limit overflow makes it unsafe
     * to treat absent staged rows as deletions.
     */
    private suspend fun upsertChannels(providerId: Long, sessionId: Long) {
        if (!sectionOpen(providerId, ContentType.LIVE)) return
        val bindingFloor = userContentBinder.captureLiveFloor(providerId)
        catalogSyncDao.updateChangedChannelsFromStage(providerId, sessionId)
        updateChannelPositions(providerId, sessionId)
        catalogSyncDao.insertMissingChannelsFromStage(providerId, sessionId)
        channelDao.protectItemsInProtectedCategories(providerId)
        // Intentionally no stale deletion — partial or overflow commits must not remove
        // channels that were not part of the successfully fetched subset.
        userContentBinder.bindLive(providerId, bindingFloor)
    }

    private suspend fun applyMovies(providerId: Long, sessionId: Long) {
        if (!sectionOpen(providerId, ContentType.MOVIE)) return
        val bindingFloor = userContentBinder.captureMoviesFloor(providerId)
        catalogSyncDao.updateChangedMoviesFromStage(providerId, sessionId)
        catalogSyncDao.insertMissingMoviesFromStage(providerId, sessionId)
        movieDao.protectItemsInProtectedCategories(providerId)
        catalogSyncDao.deleteStaleMoviesForStage(providerId, sessionId)
        refreshMovieTmdbIdentities(providerId)
        userContentBinder.bindMovies(providerId, bindingFloor)
    }

    /**
     * Upsert-only movie apply: updates and inserts staged rows without deleting any
     * existing rows. Used for partial category/page results and size-limit overflow.
     */
    private suspend fun upsertMovies(providerId: Long, sessionId: Long) {
        if (!sectionOpen(providerId, ContentType.MOVIE)) return
        val bindingFloor = userContentBinder.captureMoviesFloor(providerId)
        catalogSyncDao.updateChangedMoviesFromStage(providerId, sessionId)
        catalogSyncDao.insertMissingMoviesFromStage(providerId, sessionId)
        movieDao.protectItemsInProtectedCategories(providerId)
        // Intentionally no stale deletion.
        refreshMovieTmdbIdentities(providerId)
        userContentBinder.bindMovies(providerId, bindingFloor)
    }

    private suspend fun applySeries(providerId: Long, sessionId: Long) {
        if (!sectionOpen(providerId, ContentType.SERIES)) return
        val bindingFloor = userContentBinder.captureSeriesFloor(providerId)
        catalogSyncDao.updateChangedSeriesFromStage(providerId, sessionId)
        catalogSyncDao.insertMissingSeriesFromStage(providerId, sessionId)
        seriesDao.protectItemsInProtectedCategories(providerId)
        catalogSyncDao.deleteStaleSeriesForStage(providerId, sessionId)
        refreshSeriesTmdbIdentities(providerId)
        userContentBinder.bindSeries(providerId, bindingFloor)
    }

    /**
     * Upsert-only series apply: updates and inserts staged rows without deleting any
     * existing rows. Used for partial category/page results and size-limit overflow.
     */
    private suspend fun upsertSeries(providerId: Long, sessionId: Long) {
        if (!sectionOpen(providerId, ContentType.SERIES)) return
        val bindingFloor = userContentBinder.captureSeriesFloor(providerId)
        catalogSyncDao.updateChangedSeriesFromStage(providerId, sessionId)
        catalogSyncDao.insertMissingSeriesFromStage(providerId, sessionId)
        seriesDao.protectItemsInProtectedCategories(providerId)
        // Intentionally no stale deletion.
        refreshSeriesTmdbIdentities(providerId)
        userContentBinder.bindSeries(providerId, bindingFloor)
    }

    // ── Batched apply ─────────────────────────────────────────────────────────────────
    //
    // The staged catalog is applied in short transactions of about [applyBatchRows] rows so the
    // SQLite write lock is never held for the whole catalog (a 150k-movie refresh held it for
    // minutes and every other write in the app waited). The final result equals the single
    // transaction apply; see BatchedCatalogApplyTest.
    //
    // Order: categories (small, one transaction), capture of the user-content binding floor,
    // all update batches, all insert batches, all delete-stale batches LAST (nothing disappears
    // before its replacement is in), then TMDB identities and the user-content bind, then the
    // caller's tail (afterCatalogApply) in one short transaction.
    //
    // Partial state: if the process dies, or a batch throws, between batches, the live catalog is
    // part applied (some rows updated or inserted, stale rows possibly not yet deleted, favourites
    // not yet re-bound). The staged rows are cleared in the callers' `finally { clearSession }`, so
    // the next refresh re-stages the full catalog and finishes the job. Each batch re-checks the
    // commit fence and the section switch; a section switched off mid-way stops the remaining
    // batches cleanly.

    /** Runs [head], [items], [tail]: one transaction when not batched, else separate ones. */
    /** Batching applies only without a hook: a hook (provider edit promotion) must roll back with the catalog. */
    private fun batchedFor(hook: (suspend () -> Unit)?): Boolean = batchedApply && hook == null

    private suspend fun commitCatalog(
        providerId: Long,
        batched: Boolean,
        head: suspend () -> Unit,
        items: suspend () -> Unit,
        tail: (suspend () -> Unit)? = null
    ) {
        if (!batched) {
            providerTransaction(providerId) {
                head()
                items()
                tail?.invoke()
            }
            return
        }
        providerTransaction(providerId) { head() }
        items()
        if (tail != null) providerTransaction(providerId) { tail() }
    }

    /** Runs [block] in a provider transaction unless the section is off; false when it was off. */
    private suspend fun inOpenTransaction(providerId: Long, type: ContentType, block: suspend () -> Unit): Boolean {
        var open = true
        providerTransaction(providerId) {
            if (sectionOpen(providerId, type)) block() else open = false
        }
        return open
    }

    // Nullable on purpose: mocked DAOs in unit tests return null for suspend calls.
    private suspend fun batchKeys(read: suspend () -> List<Long>?): List<Long> = read().orEmpty()

    /**
     * Splits sorted distinct [keys] into consecutive inclusive ranges of [applyBatchRows] keys that
     * together cover the whole Long space (the first starts at MIN_VALUE, the last ends at MAX_VALUE).
     */
    private fun batchRanges(keys: List<Long>): List<Pair<Long, Long>> {
        if (keys.isEmpty()) return emptyList()
        val starts = keys.indices.step(applyBatchRows).toList()
        return starts.mapIndexed { i, start ->
            val from = if (i == 0) Long.MIN_VALUE else keys[start]
            val to = if (i == starts.lastIndex) Long.MAX_VALUE else keys[starts[i + 1]] - 1
            from to to
        }
    }

    /**
     * Section apply in short transactions. [ops] run in order, each in its own provider transaction
     * (commit fence and section switch re-checked); [finish] then runs outside any transaction and
     * opens its own. Returns false when the section was switched off before the end.
     */
    private suspend fun runBatched(
        providerId: Long,
        type: ContentType,
        capture: suspend () -> UserContentBindingFloor?,
        ops: List<suspend () -> Unit>,
        finish: suspend (UserContentBindingFloor?) -> Unit
    ): Boolean {
        var floor: UserContentBindingFloor? = null
        if (!inOpenTransaction(providerId, type) { floor = capture() }) return false
        for (op in ops) {
            if (!inOpenTransaction(providerId, type, op)) return false
            yield()
        }
        finish(floor)
        return true
    }

    private suspend fun applyChannelItems(providerId: Long, sessionId: Long, deleteStale: Boolean, batched: Boolean) {
        fillChannelSearchNames(providerId, sessionId)
        when {
            batched -> runBatched(
                providerId, ContentType.LIVE,
                capture = { userContentBinder.captureLiveFloor(providerId) },
                ops = channelBatchOps(providerId, sessionId, includeDeletes = deleteStale)
            ) { floor ->
                inOpenTransaction(providerId, ContentType.LIVE) { userContentBinder.bindLive(providerId, floor) }
            }
            deleteStale -> applyChannels(providerId, sessionId)
            else -> upsertChannels(providerId, sessionId)
        }
    }

    private suspend fun channelBatchOps(
        providerId: Long,
        sessionId: Long,
        includeDeletes: Boolean
    ): List<suspend () -> Unit> {
        val ranges = batchRanges(batchKeys { catalogSyncDao.getChannelBatchKeys(providerId, sessionId) })
        return ranges.map { (from, to) ->
            suspend {
                catalogSyncDao.updateChangedChannelsFromStageInRange(providerId, sessionId, from, to)
                updateChannelPositions(providerId, sessionId, from, to)
            }
        } + listOf<suspend () -> Unit>(
            // An updated row can have moved into a locked category.
            { channelDao.protectItemsInProtectedCategories(providerId) }
        ) + ranges.map { (from, to) ->
            suspend { catalogSyncDao.insertMissingChannelsFromStageInRange(providerId, sessionId, from, to) }
        } + if (includeDeletes) {
            ranges.map { (from, to) ->
                suspend { catalogSyncDao.deleteStaleChannelsForStageInRange(providerId, sessionId, from, to) }
            }
        } else {
            emptyList()
        }
    }

    private suspend fun applyMovieItems(providerId: Long, sessionId: Long, deleteStale: Boolean, batched: Boolean) {
        fillMovieSearchNames(providerId, sessionId)
        when {
            batched -> {
                val ranges = batchRanges(batchKeys { catalogSyncDao.getMovieBatchKeys(providerId, sessionId) })
                val ops = ranges.map { (from, to) ->
                    suspend { catalogSyncDao.updateChangedMoviesFromStageInRange(providerId, sessionId, from, to) }
                } + listOf<suspend () -> Unit>(
                    { movieDao.protectItemsInProtectedCategories(providerId) }
                ) + ranges.map { (from, to) ->
                    suspend { catalogSyncDao.insertMissingMoviesFromStageInRange(providerId, sessionId, from, to) }
                } + if (deleteStale) {
                    ranges.map { (from, to) ->
                        suspend { catalogSyncDao.deleteStaleMoviesForStageInRange(providerId, sessionId, from, to) }
                    }
                } else {
                    emptyList()
                }
                runBatched(
                    providerId, ContentType.MOVIE,
                    capture = { userContentBinder.captureMoviesFloor(providerId) },
                    ops = ops
                ) { floor ->
                    if (sectionOpen(providerId, ContentType.MOVIE)) {
                        refreshMovieTmdbIdentities(providerId, chunkRows = applyBatchRows)
                        inOpenTransaction(providerId, ContentType.MOVIE) { userContentBinder.bindMovies(providerId, floor) }
                    }
                }
            }
            deleteStale -> applyMovies(providerId, sessionId)
            else -> upsertMovies(providerId, sessionId)
        }
    }

    private suspend fun applySeriesItems(providerId: Long, sessionId: Long, deleteStale: Boolean, batched: Boolean) {
        fillSeriesSearchNames(providerId, sessionId)
        when {
            batched -> {
                // Series are keyed by a text expression, so ranges are over the live row id
                // (update, delete) and over the stage table's rowid (insert).
                val liveRanges = batchRanges(batchKeys { catalogSyncDao.getSeriesLiveBatchKeys(providerId) })
                val stageRanges = batchRanges(batchKeys { catalogSyncDao.getSeriesStageBatchKeys(providerId, sessionId) })
                val ops = liveRanges.map { (from, to) ->
                    suspend { catalogSyncDao.updateChangedSeriesFromStageInRange(providerId, sessionId, from, to) }
                } + listOf<suspend () -> Unit>(
                    { seriesDao.protectItemsInProtectedCategories(providerId) }
                ) + stageRanges.map { (from, to) ->
                    suspend { catalogSyncDao.insertMissingSeriesFromStageInRange(providerId, sessionId, from, to) }
                } + if (deleteStale) {
                    liveRanges.map { (from, to) ->
                        suspend { catalogSyncDao.deleteStaleSeriesForStageInRange(providerId, sessionId, from, to) }
                    }
                } else {
                    emptyList()
                }
                runBatched(
                    providerId, ContentType.SERIES,
                    capture = { userContentBinder.captureSeriesFloor(providerId) },
                    ops = ops
                ) { floor ->
                    if (sectionOpen(providerId, ContentType.SERIES)) {
                        refreshSeriesTmdbIdentities(providerId, chunkRows = applyBatchRows)
                        inOpenTransaction(providerId, ContentType.SERIES) { userContentBinder.bindSeries(providerId, floor) }
                    }
                }
            }
            deleteStale -> applySeries(providerId, sessionId)
            else -> upsertSeries(providerId, sessionId)
        }
    }

    private suspend fun finalizeStagedImportBatched(
        providerId: Long,
        sessionId: Long,
        liveCategories: List<CategoryEntity>?,
        movieCategories: List<CategoryEntity>?,
        includeLive: Boolean,
        includeMovies: Boolean,
        afterCatalogApply: (suspend () -> Unit)?
    ) {
        if (includeLive) {
            val open = inOpenTransaction(providerId, ContentType.LIVE) {
                stageCategories(providerId, sessionId, liveCategories.orEmpty())
                applyCategories(providerId, sessionId, "LIVE")
            }
            if (open) {
                applyChannelItems(providerId, sessionId, deleteStale = true, batched = true)
                // Membership changes do not change a channel's fingerprint, so always rebuild.
                // One transaction so clear + rebuild is never seen half done. Memberships are a
                // side table (secondary M3U groups only), so this stays short.
                inOpenTransaction(providerId, ContentType.LIVE) {
                    catalogSyncDao.clearChannelCategoryMemberships(providerId)
                    catalogSyncDao.insertChannelCategoryMembershipsFromStage(providerId, sessionId)
                    catalogSyncDao.protectChannelsInProtectedSecondaryCategories(providerId)
                }
            }
        }
        if (includeMovies) {
            val open = inOpenTransaction(providerId, ContentType.MOVIE) {
                stageCategories(providerId, sessionId, movieCategories.orEmpty())
                applyCategories(providerId, sessionId, "MOVIE")
            }
            if (open) applyMovieItems(providerId, sessionId, deleteStale = true, batched = true)
        }
        providerTransaction(providerId) {
            if (includeLive || includeMovies) {
                afterCatalogApply?.invoke()
            }
        }
    }

    private suspend fun refreshMovieTmdbIdentities(providerId: Long, chunkRows: Int? = null) {
        val identities = movieDao.getTmdbIdsByProvider(providerId)
            .distinctBy { it.tmdbId }
            .map { mapping ->
                TmdbIdentityEntity(
                    tmdbId = mapping.tmdbId,
                    contentType = ContentType.MOVIE,
                    canonicalProviderId = providerId,
                    firstSeenAt = System.currentTimeMillis()
                )
            }
        upsertTmdbIdentities(providerId, identities, chunkRows)
        providerTransactionIf(providerId, chunkRows) { tmdbIdentityDao.pruneOrphanedMovieIdentities() }
    }

    private suspend fun refreshSeriesTmdbIdentities(providerId: Long, chunkRows: Int? = null) {
        val identities = seriesDao.getTmdbIdsByProvider(providerId)
            .distinctBy { it.tmdbId }
            .map { mapping ->
                TmdbIdentityEntity(
                    tmdbId = mapping.tmdbId,
                    contentType = ContentType.SERIES,
                    canonicalProviderId = providerId,
                    firstSeenAt = System.currentTimeMillis()
                )
            }
        upsertTmdbIdentities(providerId, identities, chunkRows)
        providerTransactionIf(providerId, chunkRows) { tmdbIdentityDao.pruneOrphanedSeriesIdentities() }
    }

    /** Upserts [identities]; with [chunkRows] (batched apply) in one short transaction per chunk. */
    private suspend fun upsertTmdbIdentities(providerId: Long, identities: List<TmdbIdentityEntity>, chunkRows: Int?) {
        if (identities.isEmpty()) return
        if (chunkRows == null) {
            tmdbIdentityDao.upsertAll(identities)
        } else {
            identities.chunked(chunkRows).forEach { chunk ->
                providerTransaction(providerId) { tmdbIdentityDao.upsertAll(chunk) }
                yield()
            }
        }
    }

    /** Wraps [block] in a provider transaction only in the batched path ([chunkRows] set). */
    private suspend fun providerTransactionIf(providerId: Long, chunkRows: Int?, block: suspend () -> Unit) {
        if (chunkRows == null) block() else providerTransaction(providerId, block)
    }

    private suspend fun clearSession(providerId: Long, sessionId: Long) {
        withContext(NonCancellable) {
            transactionRunner.inTransaction {
                catalogSyncDao.clearChannelStages(providerId, sessionId)
                catalogSyncDao.clearChannelCategoryStages(providerId, sessionId)
                catalogSyncDao.clearMovieStages(providerId, sessionId)
                catalogSyncDao.clearSeriesStages(providerId, sessionId)
                catalogSyncDao.clearCategoryStages(providerId, sessionId)
            }
        }
    }

    private fun buildChannelStages(
        providerId: Long,
        sessionId: Long,
        channels: List<ChannelEntity>
    ): List<ChannelImportStageEntity> {
        return channels
            .distinctBy { it.streamId }
            .map { channel ->
                ChannelImportStageEntity(
                    sessionId = sessionId,
                    providerId = providerId,
                    streamId = channel.streamId,
                    name = channel.name,
                    logoUrl = channel.logoUrl,
                    groupTitle = channel.groupTitle,
                    categoryId = channel.categoryId,
                    categoryName = channel.categoryName,
                    streamUrl = channel.streamUrl,
                    epgChannelId = channel.epgChannelId,
                    number = channel.number,
                    sortOrder = channel.sortOrder,
                    catchUpSupported = channel.catchUpSupported,
                    catchUpDays = channel.catchUpDays,
                    catchUpSource = channel.catchUpSource,
                    catchUpType = channel.catchUpType,
                    catchUpCorrectionSeconds = channel.catchUpCorrectionSeconds,
                    epgShiftMinutes = channel.epgShiftMinutes,
                    isAdult = channel.isAdult,
                    logicalGroupId = channel.logicalGroupId,
                    errorCount = channel.errorCount,
                    playbackMetadataJson = channel.playbackMetadataJson,
                    syncFingerprint = channelFingerprint(channel)
                )
            }
    }

    private fun buildMovieStages(
        providerId: Long,
        sessionId: Long,
        movies: List<MovieEntity>
    ): List<MovieImportStageEntity> {
        return movies
            .distinctBy { it.streamId }
            .map { movie ->
                MovieImportStageEntity(
                    sessionId = sessionId,
                    providerId = providerId,
                    streamId = movie.streamId,
                    name = movie.name,
                    posterUrl = movie.posterUrl,
                    backdropUrl = movie.backdropUrl,
                    categoryId = movie.categoryId,
                    categoryName = movie.categoryName,
                    streamUrl = movie.streamUrl,
                    containerExtension = movie.containerExtension,
                    plot = movie.plot,
                    cast = movie.cast,
                    director = movie.director,
                    genre = movie.genre,
                    releaseDate = movie.releaseDate,
                    duration = movie.duration,
                    durationSeconds = movie.durationSeconds,
                    rating = movie.rating,
                    year = movie.year,
                    tmdbId = movie.tmdbId,
                    youtubeTrailer = movie.youtubeTrailer,
                    isAdult = movie.isAdult,
                    playbackMetadataJson = movie.playbackMetadataJson,
                    syncFingerprint = movieFingerprint(movie),
                    addedAt = movie.addedAt
                )
            }
    }

    private fun buildSeriesStages(
        providerId: Long,
        sessionId: Long,
        series: List<SeriesEntity>
    ): List<SeriesImportStageEntity> {
        return series
            .distinctBy(::seriesRemoteKey)
            .map { item ->
                SeriesImportStageEntity(
                    sessionId = sessionId,
                    providerId = providerId,
                    seriesId = item.seriesId,
                    providerSeriesId = item.providerSeriesId,
                    providerSeriesKey = seriesRemoteKey(item),
                    name = item.name,
                    posterUrl = item.posterUrl,
                    backdropUrl = item.backdropUrl,
                    categoryId = item.categoryId,
                    categoryName = item.categoryName,
                    plot = item.plot,
                    cast = item.cast,
                    director = item.director,
                    genre = item.genre,
                    releaseDate = item.releaseDate,
                    rating = item.rating,
                    tmdbId = item.tmdbId,
                    youtubeTrailer = item.youtubeTrailer,
                    episodeRunTime = item.episodeRunTime,
                    lastModified = item.lastModified,
                    isAdult = item.isAdult,
                    syncFingerprint = seriesFingerprint(item)
                )
            }
    }

    private suspend fun stageMovieSequence(
        providerId: Long,
        sessionId: Long,
        movies: Sequence<MovieEntity>
    ): StagingResult {
        return stageDistinctRows(
            items = movies,
            keySelector = { movie -> movie.streamId },
            limit = sizeLimits.maxMoviesPerProvider,
            bestFirstComparator = compareByDescending<MovieEntity> { it.rating }
                .thenBy { it.name.lowercase() }
                .thenBy { it.streamId },
            logLabel = "movies",
            providerId = providerId,
            stageBuilder = { movie -> movieStageEntity(providerId, sessionId, movie) },
            insert = catalogSyncDao::insertMovieStages
        )
    }

    private suspend fun stageSeriesSequence(
        providerId: Long,
        sessionId: Long,
        series: Sequence<SeriesEntity>
    ): StagingResult {
        return stageDistinctRows(
            items = series,
            keySelector = { item -> item.seriesId },
            limit = sizeLimits.maxSeriesPerProvider,
            bestFirstComparator = compareByDescending<SeriesEntity> { it.rating }
                .thenBy { it.name.lowercase() }
                .thenBy { it.seriesId },
            logLabel = "series",
            providerId = providerId,
            stageBuilder = { item -> seriesStageEntity(providerId, sessionId, item) },
            insert = catalogSyncDao::insertSeriesStages
        )
    }

    private suspend fun <T, K, S> stageDistinctRows(
        items: Sequence<T>,
        keySelector: (T) -> K,
        limit: Int,
        bestFirstComparator: Comparator<T>,
        logLabel: String,
        providerId: Long,
        stageBuilder: (T) -> S,
        insert: suspend (List<S>) -> Unit
    ): StagingResult {
        val seenKeys = HashSet<K>()
        val bestItems = java.util.PriorityQueue<T>(limit.coerceAtLeast(1), bestFirstComparator.reversed())
        val batch = ArrayList<S>(STAGE_BATCH_SIZE)
        var distinctCount = 0

        items.forEach { item ->
            if (!seenKeys.add(keySelector(item))) {
                return@forEach
            }
            distinctCount++
            if (bestItems.size < limit) {
                bestItems += item
            } else if (limit > 0 && bestFirstComparator.compare(item, bestItems.peek()) < 0) {
                bestItems.poll()
                bestItems += item
            }
        }

        val overflowed = distinctCount > limit
        if (overflowed) {
            Log.w(
                TAG,
                "Provider $providerId $logLabel staging exceeded limit $limit; kept ${bestItems.size} highest-priority distinct rows out of $distinctCount."
            )
        }

        bestItems
            .toList()
            .sortedWith(bestFirstComparator)
            .forEach { item ->
                batch.add(stageBuilder(item))
                if (batch.size >= STAGE_BATCH_SIZE) {
                    insert(batch)
                    batch.clear()
                }
            }

        if (batch.isNotEmpty()) {
            insert(batch)
        }

        return StagingResult(acceptedCount = bestItems.size, overflowed = overflowed)
    }

    private suspend fun <T> insertStageRows(
        rows: List<T>,
        insert: suspend (List<T>) -> Unit
    ) {
        rows.chunked(STAGE_BATCH_SIZE).forEach { chunk ->
            if (chunk.isNotEmpty()) {
                insert(chunk)
            }
        }
    }

    private suspend fun <T> insertStageRowsIgnoringConflicts(
        rows: List<T>,
        insert: suspend (List<T>) -> List<Long>
    ): Int {
        var insertedCount = 0
        rows.chunked(STAGE_BATCH_SIZE).forEach { chunk ->
            if (chunk.isNotEmpty()) {
                insertedCount += insert(chunk).count { rowId -> rowId != -1L }
            }
        }
        return insertedCount
    }

    /**
     * Stages the secondary categories of the rows of one M3U channel batch. A secondary is skipped
     * when the same stream is already listed in that category by a staged row (its own id or a
     * group copy), so a channel that the playlist lists in a group both ways is not shown twice.
     */
    private suspend fun stageChannelSecondaryCategories(
        providerId: Long,
        sessionId: Long,
        channels: List<ChannelEntity>,
        secondaryCategories: Map<Pair<Long, Long?>, List<Long>>
    ) {
        val rows = ArrayList<ChannelCategoryImportStageEntity>()
        for (channel in channels.distinctBy { it.streamId to it.categoryId }) {
            val secondaries = secondaryCategories[channel.streamId to channel.categoryId] ?: continue
            // Resolve the id this row was staged under: its own, or the group copy id.
            val copyId = M3uSourceIdentity.groupCopyStreamId(providerId, channel.streamId, channel.categoryId)
            val candidates = listOf(channel.streamId, copyId) +
                secondaries.map { M3uSourceIdentity.groupCopyStreamId(providerId, channel.streamId, it) }
            val staged = catalogSyncDao.getStagedChannelCategories(providerId, sessionId, candidates.distinct())
                .associate { it.streamId to it.categoryId }
            val ownStreamId = when {
                staged[channel.streamId] == channel.categoryId -> channel.streamId
                staged[copyId] == channel.categoryId -> copyId
                else -> continue
            }
            for (categoryId in secondaries) {
                val alreadyListed = staged[channel.streamId] == categoryId ||
                    staged[M3uSourceIdentity.groupCopyStreamId(providerId, channel.streamId, categoryId)] == categoryId
                if (!alreadyListed) rows += ChannelCategoryImportStageEntity(sessionId, providerId, ownStreamId, categoryId)
            }
        }
        rows.chunked(STAGE_BATCH_SIZE).forEach { catalogSyncDao.insertChannelCategoryStages(it) }
    }

    /**
     * Stages M3U rows, dropping true duplicates (same stream id and category) while keeping a
     * stream that the playlist lists again in another category. The first occurrence keeps its
     * id; each later category gets [M3uSourceIdentity.groupCopyStreamId], which is stable
     * across syncs of the same playlist.
     */
    private suspend fun <E, S> stageM3uRowsKeepingGroupCopies(
        providerId: Long,
        rows: List<E>,
        streamIdOf: (E) -> Long,
        categoryIdOf: (E) -> Long?,
        withStreamId: (E, Long) -> E,
        toStages: (List<E>) -> List<S>,
        insert: suspend (List<S>) -> List<Long>,
        stagedCategories: suspend (List<Long>) -> List<StagedStreamCategory>,
        onGroupCopy: suspend (GroupCopy) -> Unit = {}
    ): Int {
        val uniqueRows = rows.distinctBy { streamIdOf(it) to categoryIdOf(it) }
        val seenStreamIds = HashSet<Long>()
        val (firstRows, repeatedRows) = uniqueRows.partition { seenStreamIds.add(streamIdOf(it)) }
        var insertedCount = 0
        val conflictingRows = ArrayList<E>(repeatedRows)
        firstRows.chunked(STAGE_BATCH_SIZE).forEach { chunk ->
            // Stream ids are unique within the chunk, so result ids align with its rows.
            val rowIds = insert(toStages(chunk))
            insertedCount += rowIds.count { rowId -> rowId != -1L }
            chunk.forEachIndexed { index, row ->
                if (rowIds.getOrNull(index) == -1L) conflictingRows += row
            }
        }
        if (conflictingRows.isEmpty()) return insertedCount

        val stagedCategoryByStreamId = HashMap<Long, Long?>()
        conflictingRows.map(streamIdOf).distinct().chunked(STAGED_CATEGORY_QUERY_CHUNK_SIZE).forEach { ids ->
            stagedCategories(ids).forEach { staged -> stagedCategoryByStreamId[staged.streamId] = staged.categoryId }
        }
        val groupCopies = conflictingRows
            .filter { row ->
                val streamId = streamIdOf(row)
                !stagedCategoryByStreamId.containsKey(streamId) ||
                    stagedCategoryByStreamId[streamId] != categoryIdOf(row)
            }
            .map { row ->
                withStreamId(row, M3uSourceIdentity.groupCopyStreamId(providerId, streamIdOf(row), categoryIdOf(row)))
            }
        // A conflict here means this stream was already staged in the same category.
        insertedCount += insertStageRowsIgnoringConflicts(toStages(groupCopies), insert)
        conflictingRows.forEach { row ->
            val streamId = streamIdOf(row)
            if (!stagedCategoryByStreamId.containsKey(streamId) || stagedCategoryByStreamId[streamId] != categoryIdOf(row)) {
                onGroupCopy(GroupCopy(streamId, categoryIdOf(row)))
            }
        }
        return insertedCount
    }

    private data class GroupCopy(val originStreamId: Long, val categoryId: Long?)

    private fun movieStageEntity(
        providerId: Long,
        sessionId: Long,
        movie: MovieEntity
    ): MovieImportStageEntity {
        return MovieImportStageEntity(
            sessionId = sessionId,
            providerId = providerId,
            streamId = movie.streamId,
            name = movie.name,
            posterUrl = movie.posterUrl,
            backdropUrl = movie.backdropUrl,
            categoryId = movie.categoryId,
            categoryName = movie.categoryName,
            streamUrl = movie.streamUrl,
            containerExtension = movie.containerExtension,
            plot = movie.plot,
            cast = movie.cast,
            director = movie.director,
            genre = movie.genre,
            releaseDate = movie.releaseDate,
            duration = movie.duration,
            durationSeconds = movie.durationSeconds,
            rating = movie.rating,
            year = movie.year,
            tmdbId = movie.tmdbId,
            youtubeTrailer = movie.youtubeTrailer,
            isAdult = movie.isAdult,
            playbackMetadataJson = movie.playbackMetadataJson,
            syncFingerprint = movieFingerprint(movie),
            addedAt = movie.addedAt
        )
    }

    private fun seriesStageEntity(
        providerId: Long,
        sessionId: Long,
        item: SeriesEntity
    ): SeriesImportStageEntity {
        return SeriesImportStageEntity(
            sessionId = sessionId,
            providerId = providerId,
            seriesId = item.seriesId,
            providerSeriesId = item.providerSeriesId,
            providerSeriesKey = seriesRemoteKey(item),
            name = item.name,
            posterUrl = item.posterUrl,
            backdropUrl = item.backdropUrl,
            categoryId = item.categoryId,
            categoryName = item.categoryName,
            plot = item.plot,
            cast = item.cast,
            director = item.director,
            genre = item.genre,
            releaseDate = item.releaseDate,
            rating = item.rating,
            tmdbId = item.tmdbId,
            youtubeTrailer = item.youtubeTrailer,
            episodeRunTime = item.episodeRunTime,
            lastModified = item.lastModified,
            isAdult = item.isAdult,
            syncFingerprint = seriesFingerprint(item)
        )
    }

    private fun channelFingerprint(channel: ChannelEntity): String {
        val xtreamLiveToken = XtreamUrlFactory.parseInternalStreamUrl(channel.streamUrl)
            ?.takeIf { token -> token.kind == XtreamStreamKind.LIVE }
        if (xtreamLiveToken != null) {
            return fingerprint(
                channel.streamId.toString(),
                channel.logicalGroupId.toString(),
                normalizeText(channel.name),
                normalizeUrl(channel.logoUrl),
                normalizeText(channel.groupTitle),
                channel.categoryId?.toString().orEmpty(),
                normalizeText(channel.epgChannelId),
                channel.number.toString(),
                channel.catchUpSupported.toString(),
                channel.catchUpDays.toString(),
                channel.catchUpType.orEmpty(),
                channel.catchUpCorrectionSeconds.toString(),
                channel.isAdult.toString(),
                normalizeText(xtreamLiveToken.containerExtension),
                M3uPlaybackMetadataCodec.fingerprint(channel.playbackMetadataJson)
            )
        }
        return fingerprint(
            channel.logicalGroupId.toString(),
            normalizeText(channel.name),
            normalizeUrl(channel.logoUrl),
            normalizeText(channel.groupTitle),
            channel.categoryId?.toString().orEmpty(),
            normalizeText(channel.categoryName),
            rawUrlForFingerprint(channel.streamUrl),
            normalizeText(channel.epgChannelId),
            channel.number.toString(),
            channel.catchUpSupported.toString(),
            channel.catchUpDays.toString(),
            rawUrlForFingerprint(channel.catchUpSource),
            channel.catchUpType.orEmpty(),
            channel.catchUpCorrectionSeconds.toString(),
            channel.epgShiftMinutes.toString(),
            channel.isAdult.toString(),
            M3uPlaybackMetadataCodec.fingerprint(channel.playbackMetadataJson)
        )
    }

    private fun movieFingerprint(movie: MovieEntity): String {
        return fingerprint(
            normalizeText(movie.name),
            normalizeUrl(movie.posterUrl),
            normalizeUrl(movie.backdropUrl),
            movie.categoryId?.toString().orEmpty(),
            normalizeText(movie.categoryName),
            rawUrlForFingerprint(movie.streamUrl),
            normalizeText(movie.containerExtension),
            normalizeText(movie.plot),
            normalizeText(movie.cast),
            normalizeText(movie.director),
            normalizeText(movie.genre),
            normalizeText(movie.releaseDate),
            normalizeText(movie.duration),
            movie.durationSeconds.toString(),
            movie.rating.toString(),
            normalizeText(movie.year),
            movie.tmdbId?.toString().orEmpty(),
            normalizeUrl(movie.youtubeTrailer),
            movie.isAdult.toString(),
            movie.addedAt.toString(),
            M3uPlaybackMetadataCodec.fingerprint(movie.playbackMetadataJson)
        )
    }

    private fun seriesFingerprint(series: SeriesEntity): String {
        return fingerprint(
            seriesRemoteKey(series),
            normalizeText(series.name),
            normalizeUrl(series.posterUrl),
            normalizeUrl(series.backdropUrl),
            series.categoryId?.toString().orEmpty(),
            normalizeText(series.categoryName),
            normalizeText(series.plot),
            normalizeText(series.cast),
            normalizeText(series.director),
            normalizeText(series.genre),
            normalizeText(series.releaseDate),
            series.rating.toString(),
            series.tmdbId?.toString().orEmpty(),
            normalizeUrl(series.youtubeTrailer),
            normalizeText(series.episodeRunTime),
            series.lastModified.toString(),
            series.isAdult.toString()
        )
    }

    private fun seriesRemoteKey(series: SeriesEntity): String {
        return series.providerSeriesId?.takeIf { it.isNotBlank() } ?: series.seriesId.toString()
    }

    private fun categoryFingerprint(category: CategoryEntity): String {
        return fingerprint(
            category.categoryId.toString(),
            normalizeText(category.name),
            category.parentId?.toString().orEmpty(),
            category.type.name,
            category.providerOrder.toString(),
            category.isAdult.toString()
        )
    }

    private fun fingerprint(vararg values: String): String {
        val messageDigest = requireNotNull(digest.get())
        messageDigest.reset()
        values.forEach { value ->
            messageDigest.update(value.toByteArray(Charsets.UTF_8))
            messageDigest.update(0)
        }
        val bytes = messageDigest.digest()
        val hex = CharArray(bytes.size * 2)
        bytes.forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xff
            hex[index * 2] = HEX_DIGITS[value ushr 4]
            hex[index * 2 + 1] = HEX_DIGITS[value and 0xf]
        }
        return String(hex)
    }

    private fun normalizeText(value: String?): String {
        return value
            .orEmpty()
            .trim()
            .replace(TEXT_WHITESPACE, " ")
            .lowercase()
    }

    /**
     * Change-detection input for playback URLs: the full raw value, so a rotated token, password
     * or port (which [normalizeUrl] drops) still marks the row as changed and gets rewritten.
     */
    private fun rawUrlForFingerprint(value: String?): String = value?.trim().orEmpty()

    private fun normalizeUrl(value: String?): String {
        val url = value?.trim().orEmpty()
        if (url.isEmpty()) {
            return ""
        }
        val parsed = runCatching { URI(url) }.getOrNull()
        val scheme = parsed?.scheme?.lowercase().orEmpty()
        val host = parsed?.host?.lowercase().orEmpty() +
            (parsed?.port?.takeIf { it > 0 }?.let { ":$it" }.orEmpty())
        val path = parsed?.path.orEmpty().trimEnd('/')
        val query = parsed?.query
            ?.split('&')
            ?.mapNotNull { pair ->
                val key = pair.substringBefore('=').lowercase()
                val normalizedValue = pair.substringAfter('=', "")
                when (key) {
                    "token", "auth", "password", "username" -> null
                    else -> "$key=$normalizedValue"
                }
            }
            ?.sorted()
            ?.joinToString("&")
            .orEmpty()
        return listOf(scheme, host, path, query)
            .joinToString("|")
            .ifBlank { url.lowercase() }
    }

    private fun limitChannels(
        providerId: Long,
        channels: List<ChannelImportStageEntity>
    ): List<ChannelImportStageEntity> {
        if (channels.size <= sizeLimits.maxChannelsPerProvider) {
            return channels
        }
        val limited = channels
            .sortedWith(
                compareBy<ChannelImportStageEntity>(
                    { if (it.number > 0) it.number else Int.MAX_VALUE },
                    { it.name.lowercase() },
                    { it.streamId }
                )
            )
            .take(sizeLimits.maxChannelsPerProvider)
        Log.w(
            TAG,
            "Provider $providerId channel staging exceeded limit ${sizeLimits.maxChannelsPerProvider}; kept ${limited.size} lowest-numbered distinct rows out of ${channels.size}."
        )
        return limited
    }
}
