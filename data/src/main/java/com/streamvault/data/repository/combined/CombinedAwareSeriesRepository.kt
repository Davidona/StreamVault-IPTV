package com.streamvault.data.repository.combined

import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.SeriesRepositoryImpl
import com.streamvault.data.util.presentSeriesGroup
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.util.releaseOrder
import kotlinx.coroutines.flow.onStart
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SeriesDetailPresentationHint
import com.streamvault.domain.model.VodCategoryHydration
import com.streamvault.domain.model.VodCategoryHydrationRequest
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * [SeriesRepository] that also understands a combined source's [CombinedVodScope] id. Provider ids pass straight to
 * [base]; a scope id fans out to the source's members (see [CombinedVodFanOut]). Episodes are never merged: they are
 * read by id from the series' own provider.
 */
@Singleton
class CombinedAwareSeriesRepository @Inject constructor(
    private val base: SeriesRepositoryImpl,
    combinedM3uRepository: Provider<CombinedM3uRepository>,
    providerRepository: Provider<ProviderRepository>,
    groupIndex: CombinedVodGroupIndex,
    private val preferences: PreferencesRepository,
    favoriteDao: FavoriteDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
) : SeriesRepository by base {

    private val fanOut = CombinedVodFanOut(
        profiles = { combinedM3uRepository.get().getProfiles() },
        providers = { providerRepository.get().getProviders() },
        fields = SERIES_FIELDS,
    )

    private val grouped = CombinedGroupedBrowse(
        type = ContentType.SERIES,
        index = groupIndex,
        preferences = preferences,
        favoriteDao = favoriteDao,
        fanOut = fanOut,
        loadByIds = { ids -> base.getSeriesByIds(ids).first() },
        providerOf = Series::providerId,
        idOf = Series::id,
        asFavorite = { it.copy(isFavorite = true) },
        present = ::presentSeriesGroup,
        listCategories = { scopeId -> fanOut.categories(scopeId, base::getCategories).first() },
    )

    /** Starts building the cross-provider groups in the background when duplicates are grouped. */
    private suspend fun warmGroups(scopeId: Long) {
        if (preferences.vodDuplicateHandlingMode.first() == VodDuplicateHandlingMode.SHOW_ALL) return
        grouped.warmUp(scopeId, fanOut.members(scopeId).first().map { it.providerId })
    }

    private fun isScope(providerId: Long) = CombinedVodScope.isScope(providerId)

    override fun getSeries(providerId: Long): Flow<List<Series>> =
        if (isScope(providerId)) fanOut.concat(providerId, base::getSeries) else base.getSeries(providerId)

    override suspend fun getSeriesByTmdbIds(providerId: Long, tmdbIds: List<Long>): List<Series> =
        if (isScope(providerId)) {
            fanOut.members(providerId).first().flatMap { base.getSeriesByTmdbIds(it.providerId, tmdbIds) }
        } else base.getSeriesByTmdbIds(providerId, tmdbIds)

    override fun getSeriesByCategory(providerId: Long, categoryId: Long): Flow<List<Series>> =
        inMemberCategory(providerId, categoryId, flowOf(emptyList())) { p, c -> base.getSeriesByCategory(p, c) }

    override fun getSeriesByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<Series>> =
        inMemberCategory(providerId, categoryId, flowOf(emptyList())) { p, c -> base.getSeriesByCategoryPage(p, c, limit, offset) }

    override fun getSeriesByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<Series>> =
        inMemberCategory(providerId, categoryId, flowOf(emptyList())) { p, c -> base.getSeriesByCategoryPreview(p, c, limit) }

    override fun getCategoryPreviewRows(
        providerId: Long,
        categoryIds: List<Long>,
        limitPerCategory: Int
    ): Flow<Map<Long?, List<Series>>> =
        if (isScope(providerId)) {
            fanOut.previewRows(providerId, categoryIds, base::getCategories) { p, ids ->
                base.getCategoryPreviewRows(p, ids, limitPerCategory)
            }
        } else base.getCategoryPreviewRows(providerId, categoryIds, limitPerCategory)

    override fun getTopRatedPreview(providerId: Long, limit: Int): Flow<List<Series>> =
        if (isScope(providerId)) {
            fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.RATING)) { base.getTopRatedPreview(it, limit) }
        } else base.getTopRatedPreview(providerId, limit)

    override fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Series>> =
        if (isScope(providerId)) {
            withBindings(providerId) {
                fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.RATING)) { member ->
                    base.getTopRatedPreviewExcludingHiddenCategories(
                        member, fanOut.hiddenFor(providerId, hiddenCategoryIds, member), limit
                    )
                }
            }
        } else base.getTopRatedPreviewExcludingHiddenCategories(providerId, hiddenCategoryIds, limit)

    override fun getFreshPreview(providerId: Long, limit: Int): Flow<List<Series>> =
        if (isScope(providerId)) {
            fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.UPDATED)) { base.getFreshPreview(it, limit) }
        } else base.getFreshPreview(providerId, limit)

    override fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Series>> =
        if (isScope(providerId)) {
            withBindings(providerId) {
                fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.UPDATED)) { member ->
                    base.getFreshPreviewExcludingHiddenCategories(
                        member, fanOut.hiddenFor(providerId, hiddenCategoryIds, member), limit
                    )
                }
            }
        } else base.getFreshPreviewExcludingHiddenCategories(providerId, hiddenCategoryIds, limit)

    override fun getCategories(providerId: Long): Flow<List<Category>> =
        if (isScope(providerId)) {
            fanOut.categories(providerId, base::getCategories).onStart { warmGroups(providerId) }
        } else base.getCategories(providerId)

    override fun getCategoryItemCounts(providerId: Long): Flow<Map<Long, Int>> =
        if (isScope(providerId)) fanOut.categoryCounts(providerId, base::getCategoryItemCounts)
        else base.getCategoryItemCounts(providerId)

    override fun getLibraryCount(providerId: Long): Flow<Int> =
        if (isScope(providerId)) fanOut.sum(providerId, base::getLibraryCount) else base.getLibraryCount(providerId)

    override fun browseSeries(query: LibraryBrowseQuery): Flow<PagedResult<Series>> =
        if (isScope(query.providerId)) flow {
            val memberIds = fanOut.members(query.providerId).first().map { it.providerId }
            emit(grouped.page(query, memberIds) ?: run {
                val watched = if (query.sortBy == LibrarySortBy.WATCH_COUNT) lastWatchedAt(memberIds) else emptyMap()
                fanOut.browse(
                    query, base::getCategories, base::browseSeries,
                    preferences.getHiddenCategoryIds(query.providerId, ContentType.SERIES).first(),
                    lastWatchedAt = { watched[it.id] ?: 0L }
                )
            })
        }
        else base.browseSeries(query)

    override fun observeCategoryHydration(providerId: Long, categoryId: Long): Flow<VodCategoryHydration?> =
        inMemberCategory(providerId, categoryId, flowOf(null)) { p, c -> base.observeCategoryHydration(p, c) }

    override suspend fun requestCategoryHydration(
        providerId: Long,
        categoryId: Long,
        request: VodCategoryHydrationRequest
    ): Result<Unit> {
        if (!isScope(providerId)) return base.requestCategoryHydration(providerId, categoryId, request)
        val (member, memberCategory) = fanOut.resolveCategory(providerId, categoryId, base::getCategories)
            ?: return Result.success(Unit)
        return base.requestCategoryHydration(member, memberCategory, request)
    }

    override fun searchSeries(providerId: Long, query: String): Flow<List<Series>> =
        if (isScope(providerId)) {
            preferences.getHiddenCategoryIds(providerId, ContentType.SERIES).flatMapLatest { hidden ->
                fanOut.concat(providerId) { base.searchSeriesExcludingCombined(it, query, hidden) }
            }
        } else base.searchSeries(providerId, query)

    override suspend fun refreshSeries(providerId: Long): Result<Unit> {
        if (!isScope(providerId)) return base.refreshSeries(providerId)
        val failures = fanOut.members(providerId).first().map { base.refreshSeries(it.providerId) }
            .filterIsInstance<Result.Error>()
        return failures.firstOrNull() ?: Result.success(Unit)
    }

    override suspend fun getSeriesDetails(
        providerId: Long,
        seriesId: Long,
        knownPresentation: SeriesDetailPresentationHint?
    ): Result<Series> {
        // Details and episodes always come from the series' own provider.
        val owner = if (isScope(providerId)) base.getSeriesById(seriesId)?.providerId ?: providerId else providerId
        return base.getSeriesDetails(owner, seriesId, knownPresentation)
    }

    /** Series rows carry no watch time, so "Recent activity" takes it from the members' history. */
    private suspend fun lastWatchedAt(memberIds: List<Long>): Map<Long, Long> =
        memberIds.flatMap { playbackHistoryDao.getByProvider(it).first() }
            .filter { it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE }
            .groupBy { it.seriesId ?: it.contentId }
            .mapValues { (_, entries) -> entries.maxOf { it.lastWatchedAt } }

    private fun <R> inMemberCategory(
        providerId: Long,
        categoryId: Long,
        missing: Flow<R>,
        block: (Long, Long) -> Flow<R>
    ): Flow<R> {
        if (!isScope(providerId)) return block(providerId, categoryId)
        return flow { emit(fanOut.resolveCategory(providerId, categoryId, base::getCategories)) }
            .flatMapLatest { resolved -> resolved?.let { (p, c) -> block(p, c) } ?: missing }
    }

    /** Lists the scope's categories once first, so hidden combined ids can be mapped back to member ids. */
    private fun <R> withBindings(providerId: Long, block: () -> Flow<R>): Flow<R> =
        flow { emit(fanOut.categories(providerId, base::getCategories).first()) }.flatMapLatest { block() }

    internal companion object {
        val SERIES_FIELDS = VodItemFields<Series>(
            id = Series::id,
            name = Series::name,
            rating = Series::rating,
            freshness = { it.lastModified.coerceAtLeast(0L) },
            releaseOrder = releaseOrder(Series::releaseDate, { null }, Series::lastModified),
            // Not on the row: browseSeries supplies it from the history.
            lastWatchedAt = { 0L },
            categoryId = Series::categoryId,
        )
    }
}
