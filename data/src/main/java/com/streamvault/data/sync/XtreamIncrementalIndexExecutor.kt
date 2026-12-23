package com.streamvault.data.sync

import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.data.remote.xtream.XtreamRetryLaterException
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import java.util.concurrent.ConcurrentHashMap
import com.streamvault.domain.sync.SyncMessageCode

/**
 * Owns incremental Xtream movie/series index orchestration.
 *
 * The executor controls cursor progression, priority-category ordering, full-stream fallback,
 * durable state publication, and continuation scheduling. Network, DAO, and metadata details are
 * supplied through one narrow operations port so the coordinator does not regain those seams.
 */
internal interface XtreamIncrementalIndexOperations {
    suspend fun beginSnapshot(providerId: Long, contentType: ContentType)
    suspend fun finishSnapshot(providerId: Long, contentType: ContentType)
    suspend fun keepUnlistedItems(providerId: Long, contentType: ContentType)
    suspend fun countStoredItems(providerId: Long, contentType: ContentType): Int
    suspend fun protectLockedCategoryItems(providerId: Long, contentType: ContentType)

    fun monotonicTimeMillis(): Long = System.nanoTime() / 1_000_000L

    suspend fun getCategories(providerId: Long, contentType: ContentType): List<CategoryEntity>

    suspend fun ensureCategoryShell(
        provider: Provider,
        api: XtreamProvider,
        contentType: ContentType,
        now: Long,
        onProgress: ((String) -> Unit)?
    )

    suspend fun getJob(providerId: Long, contentType: ContentType): XtreamIndexJobEntity?

    fun shouldRunSummary(job: XtreamIndexJobEntity?): Boolean

    suspend fun fetchMovieCategory(
        provider: Provider,
        api: XtreamProvider,
        category: CategoryEntity
    ): TimedCategoryOutcome<Movie>

    suspend fun fetchSeriesCategory(
        provider: Provider,
        api: XtreamProvider,
        category: CategoryEntity
    ): TimedCategoryOutcome<Series>

    suspend fun upsertMovieSummaryBatch(
        providerId: Long,
        movies: List<Movie>,
        indexedAt: Long
    ): Int

    suspend fun upsertSeriesSummaryBatch(
        providerId: Long,
        series: List<Series>,
        indexedAt: Long
    ): Int

    suspend fun streamMovies(
        provider: Provider,
        api: XtreamProvider,
        adultCategoryIds: Set<Long>,
        onSkippedRows: (Int) -> Unit,
        onBatch: suspend (List<Movie>) -> Unit
    ): Result<Int>

    suspend fun streamSeries(
        provider: Provider,
        api: XtreamProvider,
        adultCategoryIds: Set<Long>,
        onSkippedRows: (Int) -> Unit,
        onBatch: suspend (List<Series>) -> Unit
    ): Result<Int>

    suspend fun upsertJob(update: CatalogIndexJobUpdate)

    suspend fun updateSummaryMetadata(
        providerId: Long,
        contentType: ContentType,
        indexedRows: Int,
        state: String,
        now: Long
    )

    fun scheduleIndex(providerId: Long, contentType: ContentType)

    fun progress(providerId: Long, callback: ((String) -> Unit)?, message: String)

    suspend fun restoreMovieWatchProgress(providerId: Long)

    fun sanitize(error: Throwable?): String

    fun log(message: String)
}

/** Some categories could not be indexed; the rest of the section was. */
internal class XtreamIndexPartialException(message: String, cause: Throwable?) : java.io.IOException(message, cause)

internal class XtreamIncrementalIndexExecutor(
    private val operations: XtreamIncrementalIndexOperations
) {
    /** Consecutive transient failures per "provider:section:category" (in-memory, resets on process restart). */
    private val consecutiveCategoryFailures = ConcurrentHashMap<String, Int>()

    /** Fingerprint of the category-id list the current cursor refers to, per "provider:section". */
    private val categoryFingerprints = ConcurrentHashMap<String, Int>()

    suspend fun processSummary(
        provider: Provider,
        api: XtreamProvider,
        contentType: ContentType,
        maxCategories: Int?,
        maxRowsPerSlice: Int? = null,
        maxDurationMillis: Long? = null,
        onProgress: ((String) -> Unit)?
    ) {
        require(contentType == ContentType.MOVIE || contentType == ContentType.SERIES) {
            "Unsupported Xtream summary index section: $contentType"
        }
        val now = System.currentTimeMillis()
        val categories = operations.getCategories(provider.id, contentType)
        if (categories.isEmpty()) {
            operations.ensureCategoryShell(provider, api, contentType, now, onProgress)
        }
        val initialJob = operations.getJob(provider.id, contentType)
        val priorityCategoryId = initialJob?.priorityCategoryId
        val indexedCategories = operations.getCategories(provider.id, contentType)
        // Earlier versions left a finished sweep with a few unreadable rows PARTIAL: no category
        // left to fetch and none failed, so it never ran again. Such a job starts over.
        val stuckOnSkippedRows = initialJob != null &&
            initialJob.state == "PARTIAL" &&
            initialJob.failedCategories == 0 &&
            initialJob.skippedMalformedRows > 0 &&
            initialJob.nextCategoryIndex >= initialJob.totalCategories
        val resumeJob = initialJob?.takeIf {
            !stuckOnSkippedRows && it.state in setOf("QUEUED", "RUNNING", "PARTIAL", "FAILED_RETRYABLE")
        }
        val categoryLimit = maxCategories?.coerceAtLeast(1) ?: Int.MAX_VALUE
        val restartIncompleteFailedSweep = resumeJob?.let { job ->
            job.state == "PARTIAL" &&
                job.failedCategories > 0 &&
                job.nextCategoryIndex >= indexedCategories.size
        } == true
        val sectionKey = "${provider.id}:${contentType.name}"
        val categoryFingerprint = indexedCategories.map { it.categoryId }.hashCode()
        // The durable cursor is positional. If the category list changed since the cursor was written
        // (size differs from the persisted total, or the id list differs from the one this process
        // last indexed against), the index no longer points at the same category, so restart.
        val categorySetChanged = resumeJob != null &&
            resumeJob.nextCategoryIndex > 0 &&
            !restartIncompleteFailedSweep &&
            (
                (resumeJob.totalCategories > 0 && resumeJob.totalCategories != indexedCategories.size) ||
                    categoryFingerprints[sectionKey]?.let { it != categoryFingerprint } == true
                )
        if (categorySetChanged) {
            operations.log(
                "Category set changed for provider ${provider.id} ${contentType.name}; restarting index cursor at 0"
            )
        }
        categoryFingerprints[sectionKey] = categoryFingerprint
        val restartSweep = restartIncompleteFailedSweep || categorySetChanged
        var nextCategoryIndex = if (restartSweep) {
            0
        } else {
            resumeJob?.nextCategoryIndex?.coerceIn(0, indexedCategories.size) ?: 0
        }
        var restoreMovieWatchProgressPending = false
        // Categories skipped earlier in this sweep (persisted as the job's failedCategories). They
        // are carried across slices: a later slice with no failures of its own must not finish
        // (and prune) the snapshot while a skipped category's rows were never refreshed.
        var skippedCategories = if (restartSweep) 0 else resumeJob?.failedCategories ?: 0
        try {
            if (shouldAttemptFullStream(resumeJob, priorityCategoryId)) {
                operations.beginSnapshot(provider.id, contentType)
                when (val streamed = streamFullSummary(
                    provider = provider,
                    api = api,
                    contentType = contentType,
                    categories = indexedCategories,
                    totalCategories = indexedCategories.size,
                    now = now,
                    onProgress = onProgress
                )) {
                    is Result.Success -> return
                    is Result.Error -> {
                        streamed.exception?.let { error ->
                            if (XtreamIndexRecoveryPolicy.isAuthenticationFailure(error)) {
                                throw error
                            }
                        }
                        if (indexedCategories.isEmpty()) {
                            throw streamed.exception ?: java.io.IOException(streamed.message)
                        }
                        // Discard coverage from the incomplete bulk response before fallback.
                        operations.beginSnapshot(provider.id, contentType)
                        operations.log(
                            "Full ${contentType.name} stream index failed for provider ${provider.id}; falling back to category slices: ${streamed.message}"
                        )
                        upsertJob(
                            providerId = provider.id,
                            section = contentType.name,
                            state = "QUEUED",
                            now = System.currentTimeMillis(),
                            totalCategories = indexedCategories.size,
                            completedCategories = 0,
                            nextCategoryIndex = 0,
                            failedCategories = 0,
                            lastAttemptAt = now,
                            lastError = streamed.message
                        )
                        nextCategoryIndex = 0
                        skippedCategories = 0
                    }
                    Result.Loading -> Unit
                }
            }

            upsertJob(
                providerId = provider.id,
                section = contentType.name,
                state = "RUNNING",
                now = now,
                totalCategories = indexedCategories.size,
                completedCategories = if (restartSweep) 0 else resumeJob?.completedCategories ?: 0,
                nextCategoryIndex = nextCategoryIndex,
                failedCategories = skippedCategories,
                indexedRows = if (restartSweep) 0 else resumeJob?.indexedRows ?: 0,
                skippedMalformedRows = if (restartSweep) 0 else resumeJob?.skippedMalformedRows ?: 0,
                lastAttemptAt = now,
                lastError = null
            )

            var completedCategories = if (restartSweep) 0 else resumeJob?.completedCategories ?: 0
            var failedCategories = 0
            var indexedRows = if (restartSweep) 0 else resumeJob?.indexedRows ?: 0
            var skippedMalformedRows = if (restartSweep) 0 else resumeJob?.skippedMalformedRows ?: 0
            var lastError: Throwable? = null
            var priorityHandled = false
            var stopSlice = false

            data class CategoryIndexWork(
                val category: CategoryEntity,
                val advancesCursor: Boolean,
                val cursorAfterSuccess: Int? = null
            )

            val workItems = buildList {
                var selectionCursor = nextCategoryIndex
                val priorityIndex = priorityCategoryId?.let { id ->
                    indexedCategories.indexOfFirst { it.categoryId == id }
                        .takeIf { index -> index >= 0 }
                }
                if (priorityIndex != null && priorityIndex != nextCategoryIndex && size < categoryLimit) {
                    add(CategoryIndexWork(indexedCategories[priorityIndex], advancesCursor = false))
                }
                while (selectionCursor < indexedCategories.size && size < categoryLimit) {
                    val category = indexedCategories[selectionCursor]
                    selectionCursor++
                    if (
                        priorityCategoryId != null &&
                        category.categoryId == priorityCategoryId &&
                        any { it.category.categoryId == priorityCategoryId }
                    ) {
                        continue
                    }
                    add(
                        CategoryIndexWork(
                            category = category,
                            advancesCursor = true,
                            cursorAfterSuccess = selectionCursor
                        )
                    )
                }
            }

            var rowsProcessedThisSlice = 0
            val sliceStartedAt = operations.monotonicTimeMillis()
            workLoop@ for (workItem in workItems) {
                val category = workItem.category
                operations.progress(
                    provider.id,
                    onProgress,
                    syncMessage(
                        SyncMessageCode.PROGRESS_INDEXING_CATEGORY,
                        syncSection(sectionLabel(contentType)),
                        category.name
                    )
                )
                val outcome = when (contentType) {
                    ContentType.MOVIE -> operations.fetchMovieCategory(provider, api, category)
                    ContentType.SERIES -> operations.fetchSeriesCategory(provider, api, category)
                    else -> error("Unsupported section")
                }
                when (val categoryOutcome = outcome.outcome) {
                    is CategoryFetchOutcome.Success -> {
                        rowsProcessedThisSlice += categoryOutcome.rawCount
                        val accepted = when (contentType) {
                            ContentType.MOVIE -> operations.upsertMovieSummaryBatch(
                                providerId = provider.id,
                                movies = categoryOutcome.items.filterIsInstance<Movie>(),
                                indexedAt = System.currentTimeMillis()
                            )
                            ContentType.SERIES -> operations.upsertSeriesSummaryBatch(
                                providerId = provider.id,
                                series = categoryOutcome.items.filterIsInstance<Series>(),
                                indexedAt = System.currentTimeMillis()
                            )
                            else -> 0
                        }
                        consecutiveCategoryFailures.remove("$sectionKey:${category.categoryId}")
                        if (workItem.advancesCursor) {
                            nextCategoryIndex = requireNotNull(workItem.cursorAfterSuccess)
                            indexedRows += accepted
                            skippedMalformedRows +=
                                (categoryOutcome.rawCount - categoryOutcome.items.size).coerceAtLeast(0)
                            completedCategories++
                        }
                        if (contentType == ContentType.MOVIE && accepted > 0) {
                            restoreMovieWatchProgressPending = true
                        }
                        if (category.categoryId == priorityCategoryId) {
                            priorityHandled = true
                            upsertJob(
                                providerId = provider.id,
                                section = contentType.name,
                                state = "RUNNING",
                                now = System.currentTimeMillis(),
                                clearPriority = true
                            )
                        }
                    }
                    is CategoryFetchOutcome.Empty -> {
                        consecutiveCategoryFailures.remove("$sectionKey:${category.categoryId}")
                        if (workItem.advancesCursor) {
                            nextCategoryIndex = requireNotNull(workItem.cursorAfterSuccess)
                            completedCategories++
                        }
                        if (category.categoryId == priorityCategoryId) {
                            priorityHandled = true
                            upsertJob(
                                providerId = provider.id,
                                section = contentType.name,
                                state = "RUNNING",
                                now = System.currentTimeMillis(),
                                clearPriority = true
                            )
                        }
                    }
                    is CategoryFetchOutcome.Failure -> {
                        // The server asked for a pause: no request was sent, so this says nothing
                        // about the category. Stop and resume from the same cursor later.
                        if (categoryOutcome.error is XtreamRetryLaterException) throw categoryOutcome.error
                        if (XtreamIndexRecoveryPolicy.failureState(categoryOutcome.error) == "FAILED_PERMANENT") {
                            throw categoryOutcome.error
                        }
                        failedCategories++
                        lastError = categoryOutcome.error
                        val failureCount = consecutiveCategoryFailures
                            .merge("$sectionKey:${category.categoryId}", 1, Int::plus) ?: 1
                        if (failureCount >= MAX_CONSECUTIVE_CATEGORY_FAILURES) {
                            // A category that keeps failing must not block the rest of the catalog.
                            // Skip past it; failedCategories keeps the job PARTIAL so a later
                            // sweep retries it (and the snapshot is not pruned meanwhile).
                            operations.log(
                                "Skipping ${contentType.name} category ${category.categoryId} for provider ${provider.id} after $failureCount consecutive failures"
                            )
                            skippedCategories++
                            if (workItem.advancesCursor) {
                                nextCategoryIndex = requireNotNull(workItem.cursorAfterSuccess)
                            } else if (category.categoryId == priorityCategoryId) {
                                priorityHandled = true
                                upsertJob(
                                    providerId = provider.id,
                                    section = contentType.name,
                                    state = "RUNNING",
                                    now = System.currentTimeMillis(),
                                    clearPriority = true
                                )
                            }
                        } else {
                            stopSlice = true
                        }
                    }
                }
                upsertJob(
                    providerId = provider.id,
                    section = contentType.name,
                    state = if (failedCategories > 0 || skippedCategories > 0) "PARTIAL" else "RUNNING",
                    now = System.currentTimeMillis(),
                    totalCategories = indexedCategories.size,
                    completedCategories = completedCategories,
                    nextCategoryIndex = nextCategoryIndex,
                    failedCategories = skippedCategories,
                    indexedRows = indexedRows,
                    skippedMalformedRows = skippedMalformedRows,
                    lastAttemptAt = now,
                    lastError = lastError?.let(operations::sanitize)
                )
                if (stopSlice) {
                    break@workLoop
                }
                val rowBudgetReached = maxRowsPerSlice
                    ?.takeIf { it > 0 }
                    ?.let { rowsProcessedThisSlice >= it } == true
                val durationBudgetReached = maxDurationMillis
                    ?.takeIf { it > 0L }
                    ?.let { operations.monotonicTimeMillis() - sliceStartedAt >= it } == true
                if (rowBudgetReached || durationBudgetReached) break@workLoop
            }

            val finishedAt = System.currentTimeMillis()
            val hasMoreCategories = nextCategoryIndex < indexedCategories.size
            val finalState = when {
                failedCategories > 0 || skippedCategories > 0 -> "PARTIAL"
                hasMoreCategories -> "QUEUED"
                else -> "SUCCESS"
            }
            var publishedRows = indexedRows
            if (finalState == "SUCCESS") {
                if (indexedRows == 0 &&
                    (skippedMalformedRows > 0 || operations.countStoredItems(provider.id, contentType) > 0)
                ) {
                    keepStoredCatalog(provider.id, contentType, indexedCategories.size, now)
                    return
                }
                if (skippedMalformedRows > 0) {
                    // A skipped row may be a stored title, so nothing is pruned in this run.
                    publishedRows = keptCount(provider.id, contentType, indexedRows, skippedMalformedRows)
                } else {
                    // Items without a listed category are never returned category by category.
                    operations.keepUnlistedItems(provider.id, contentType)
                    operations.finishSnapshot(provider.id, contentType)
                }
            }
            val priorityWasNotPresent = priorityCategoryId != null &&
                indexedCategories.none { it.categoryId == priorityCategoryId }
            upsertJob(
                providerId = provider.id,
                section = contentType.name,
                state = finalState,
                now = finishedAt,
                totalCategories = indexedCategories.size,
                completedCategories = completedCategories,
                nextCategoryIndex = nextCategoryIndex,
                failedCategories = skippedCategories,
                indexedRows = indexedRows,
                skippedMalformedRows = skippedMalformedRows,
                clearPriority = finalState == "SUCCESS" || priorityWasNotPresent || priorityHandled,
                lastAttemptAt = now,
                lastSuccessAt = finishedAt.takeIf { finalState == "SUCCESS" },
                lastError = lastError?.let(operations::sanitize)
            )
            operations.updateSummaryMetadata(provider.id, contentType, publishedRows, finalState, finishedAt)
            if (hasMoreCategories && failedCategories == 0) {
                operations.scheduleIndex(provider.id, contentType)
            }
            // Earlier skipped categories keep the section PARTIAL; once the cursor reaches the end
            // the worker must see the failure so its backoff re-runs the repair sweep.
            if (failedCategories > 0 || (skippedCategories > 0 && !hasMoreCategories)) {
                // Keep the durable cursor at the failed category and let the owning
                // worker apply its retry backoff instead of reporting success.
                throw XtreamIndexPartialException(
                    "${sectionLabel(contentType)} indexing completed partially.",
                    lastError
                )
            }
        } finally {
            // Also repairs titles that earlier versions stored unlocked in a locked category.
            operations.protectLockedCategoryItems(provider.id, contentType)
            if (contentType == ContentType.MOVIE && restoreMovieWatchProgressPending) {
                operations.restoreMovieWatchProgress(provider.id)
            }
        }
    }

    private companion object {
        const val MAX_CONSECUTIVE_CATEGORY_FAILURES = 3
    }

    private suspend fun streamFullSummary(
        provider: Provider,
        api: XtreamProvider,
        contentType: ContentType,
        categories: List<CategoryEntity>,
        totalCategories: Int,
        now: Long,
        onProgress: ((String) -> Unit)?
    ): Result<Int> {
        operations.progress(provider.id, onProgress, syncMessage(SyncMessageCode.PROGRESS_INDEXING_SECTION, syncSection(sectionLabel(contentType))))
        upsertJob(
            providerId = provider.id,
            section = contentType.name,
            state = "RUNNING",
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

        var indexedRows = 0
        var restoreMovieWatchProgressPending = false
        var skippedRows = 0
        val categoryNamesById = categories.associate { it.categoryId to it.name }
        val adultCategoryIds = categories.filter { it.isAdult }.mapTo(mutableSetOf()) { it.categoryId }
        try {
            val streamResult = when (contentType) {
                ContentType.MOVIE -> operations.streamMovies(provider, api, adultCategoryIds, { skippedRows = it }) { batch ->
                    val namedBatch = batch.withMovieCategoryNames(categoryNamesById)
                    val accepted = operations.upsertMovieSummaryBatch(provider.id, namedBatch, System.currentTimeMillis())
                    indexedRows += accepted
                    if (accepted > 0) restoreMovieWatchProgressPending = true
                    upsertJob(
                        providerId = provider.id,
                        section = contentType.name,
                        state = "RUNNING",
                        now = System.currentTimeMillis(),
                        totalCategories = totalCategories,
                        completedCategories = 0,
                        nextCategoryIndex = 0,
                        indexedRows = indexedRows,
                        lastAttemptAt = now,
                        lastError = null
                    )
                }
                ContentType.SERIES -> operations.streamSeries(provider, api, adultCategoryIds, { skippedRows = it }) { batch ->
                    val namedBatch = batch.withSeriesCategoryNames(categoryNamesById)
                    val accepted = operations.upsertSeriesSummaryBatch(provider.id, namedBatch, System.currentTimeMillis())
                    indexedRows += accepted
                    upsertJob(
                        providerId = provider.id,
                        section = contentType.name,
                        state = "RUNNING",
                        now = System.currentTimeMillis(),
                        totalCategories = totalCategories,
                        completedCategories = 0,
                        nextCategoryIndex = 0,
                        indexedRows = indexedRows,
                        lastAttemptAt = now,
                        lastError = null
                    )
                }
                else -> Result.error("Unsupported Xtream summary stream section: $contentType")
            }

            return when (streamResult) {
                is Result.Success -> {
                    val finishedAt = System.currentTimeMillis()
                    val acceptedCount = indexedRows.coerceAtLeast(streamResult.data)
                    if (acceptedCount == 0 && operations.countStoredItems(provider.id, contentType) > 0) {
                        keepStoredCatalog(provider.id, contentType, totalCategories, now)
                        return Result.success(0)
                    }
                    // A skipped row may be a stored title, so nothing is pruned in this run.
                    val publishedCount = if (skippedRows > 0) {
                        keptCount(provider.id, contentType, acceptedCount, skippedRows)
                    } else {
                        operations.finishSnapshot(provider.id, contentType)
                        acceptedCount
                    }
                    upsertJob(
                        providerId = provider.id,
                        section = contentType.name,
                        state = "SUCCESS",
                        now = finishedAt,
                        totalCategories = totalCategories,
                        completedCategories = totalCategories,
                        nextCategoryIndex = totalCategories,
                        failedCategories = 0,
                        indexedRows = acceptedCount,
                        skippedMalformedRows = skippedRows,
                        clearPriority = true,
                        lastAttemptAt = now,
                        lastSuccessAt = finishedAt,
                        lastError = null
                    )
                    operations.updateSummaryMetadata(provider.id, contentType, publishedCount, "SUCCESS", finishedAt)
                    Result.success(acceptedCount)
                }
                is Result.Error -> streamResult
                Result.Loading -> Result.error("Xtream summary stream did not complete")
            }
        } finally {
            if (contentType == ContentType.MOVIE && restoreMovieWatchProgressPending) {
                operations.restoreMovieWatchProgress(provider.id)
            }
        }
    }

    /** Item count of a run that kept unseen rows because some rows could not be read. */
    private suspend fun keptCount(
        providerId: Long,
        contentType: ContentType,
        indexedRows: Int,
        skippedRows: Int
    ): Int {
        operations.log(
            "Provider $providerId sent $skippedRows unreadable ${contentType.name} items; not removing any stored item"
        )
        return indexedRows.coerceAtLeast(operations.countStoredItems(providerId, contentType))
    }

    /**
     * Panels in maintenance or overloaded answer with an empty list, so an empty catalog never
     * replaces a stored one (Live TV does the same). PARTIAL keeps the section from counting as
     * fresh, and the reset cursor makes the next run ask for the full list again.
     */
    private suspend fun keepStoredCatalog(
        providerId: Long,
        contentType: ContentType,
        totalCategories: Int,
        startedAt: Long
    ) {
        val keptAt = System.currentTimeMillis()
        operations.log("Provider $providerId returned no ${contentType.name} items; keeping the stored ones")
        upsertJob(
            providerId = providerId,
            section = contentType.name,
            state = "PARTIAL",
            now = keptAt,
            totalCategories = totalCategories,
            completedCategories = 0,
            nextCategoryIndex = 0,
            failedCategories = 0,
            indexedRows = 0,
            skippedMalformedRows = 0,
            clearPriority = true,
            lastAttemptAt = startedAt,
            lastError = "Provider returned an empty catalog; the stored library was kept."
        )
        operations.updateSummaryMetadata(providerId, contentType, 0, "PARTIAL", keptAt)
    }

    private fun shouldAttemptFullStream(
        resumeJob: XtreamIndexJobEntity?,
        priorityCategoryId: Long?
    ): Boolean {
        if (priorityCategoryId != null && resumeJob?.nextCategoryIndex != 0) return false
        if (resumeJob == null) return true
        return resumeJob.nextCategoryIndex == 0 &&
            resumeJob.completedCategories == 0 &&
            resumeJob.failedCategories == 0 &&
            resumeJob.indexedRows == 0
    }

    private fun List<Movie>.withMovieCategoryNames(categoryNamesById: Map<Long, String>): List<Movie> = map { movie ->
        val categoryName = movie.categoryId?.let(categoryNamesById::get)
        if (categoryName == null || categoryName == movie.categoryName) movie
        else movie.copy(categoryName = categoryName)
    }

    private fun List<Series>.withSeriesCategoryNames(categoryNamesById: Map<Long, String>): List<Series> = map { series ->
        val categoryName = series.categoryId?.let(categoryNamesById::get)
        if (categoryName == null || categoryName == series.categoryName) series
        else series.copy(categoryName = categoryName)
    }

    private suspend fun upsertJob(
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
        operations.upsertJob(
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

    private fun sectionLabel(contentType: ContentType): String = when (contentType) {
        ContentType.MOVIE -> "Movies"
        ContentType.SERIES -> "Series"
        ContentType.LIVE -> "Live TV"
        ContentType.VOD -> "VOD"
        ContentType.SERIES_EPISODE -> "Episodes"
    }
}
