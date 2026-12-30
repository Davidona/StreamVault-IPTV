package com.streamvault.data.repository.combined

import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.MovieRepositoryImpl
import com.streamvault.data.util.presentMovieGroup
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.util.releaseOrder
import kotlinx.coroutines.flow.onStart
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodCategoryHydration
import com.streamvault.domain.model.VodCategoryHydrationRequest
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * [MovieRepository] that also understands a combined source's [CombinedVodScope] id. Provider ids pass straight to
 * [base]; a scope id fans out to the source's members (see [CombinedVodFanOut]).
 */
@Singleton
class CombinedAwareMovieRepository @Inject constructor(
    private val base: MovieRepositoryImpl,
    combinedM3uRepository: Provider<CombinedM3uRepository>,
    providerRepository: Provider<ProviderRepository>,
    groupIndex: CombinedVodGroupIndex,
    private val preferences: PreferencesRepository,
    favoriteDao: FavoriteDao,
) : MovieRepository by base {

    private val fanOut = CombinedVodFanOut(
        profiles = { combinedM3uRepository.get().getProfiles() },
        providers = { providerRepository.get().getProviders() },
        fields = MOVIE_FIELDS,
    )

    private val grouped = CombinedGroupedBrowse(
        type = ContentType.MOVIE,
        index = groupIndex,
        preferences = preferences,
        favoriteDao = favoriteDao,
        fanOut = fanOut,
        loadByIds = { ids -> base.getMoviesByIds(ids).first() },
        providerOf = Movie::providerId,
        idOf = Movie::id,
        asFavorite = { it.copy(isFavorite = true) },
        present = ::presentMovieGroup,
        listCategories = { scopeId -> fanOut.categories(scopeId, base::getCategories).first() },
    )

    /** Starts building the cross-provider groups in the background when duplicates are grouped. */
    private suspend fun warmGroups(scopeId: Long) {
        if (preferences.vodDuplicateHandlingMode.first() == VodDuplicateHandlingMode.SHOW_ALL) return
        grouped.warmUp(scopeId, fanOut.members(scopeId).first().map { it.providerId })
    }

    private fun isScope(providerId: Long) = CombinedVodScope.isScope(providerId)

    override fun getMovies(providerId: Long): Flow<List<Movie>> =
        if (isScope(providerId)) fanOut.concat(providerId, base::getMovies) else base.getMovies(providerId)

    override suspend fun getMoviesByTmdbIds(providerId: Long, tmdbIds: List<Long>): List<Movie> =
        if (isScope(providerId)) {
            fanOut.members(providerId).first().flatMap { base.getMoviesByTmdbIds(it.providerId, tmdbIds) }
        } else base.getMoviesByTmdbIds(providerId, tmdbIds)

    override fun getMoviesByCategory(providerId: Long, categoryId: Long): Flow<List<Movie>> =
        inMemberCategory(providerId, categoryId, flowOf(emptyList())) { p, c -> base.getMoviesByCategory(p, c) }

    override fun getMoviesByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<Movie>> =
        inMemberCategory(providerId, categoryId, flowOf(emptyList())) { p, c -> base.getMoviesByCategoryPage(p, c, limit, offset) }

    override fun getMoviesByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<Movie>> =
        inMemberCategory(providerId, categoryId, flowOf(emptyList())) { p, c -> base.getMoviesByCategoryPreview(p, c, limit) }

    override fun getCategoryPreviewRows(
        providerId: Long,
        categoryIds: List<Long>,
        limitPerCategory: Int
    ): Flow<Map<Long?, List<Movie>>> =
        if (isScope(providerId)) {
            fanOut.previewRows(providerId, categoryIds, base::getCategories) { p, ids ->
                base.getCategoryPreviewRows(p, ids, limitPerCategory)
            }
        } else base.getCategoryPreviewRows(providerId, categoryIds, limitPerCategory)

    override fun getTopRatedPreview(providerId: Long, limit: Int): Flow<List<Movie>> =
        if (isScope(providerId)) {
            fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.RATING)) { base.getTopRatedPreview(it, limit) }
        } else base.getTopRatedPreview(providerId, limit)

    override fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Movie>> =
        if (isScope(providerId)) {
            withBindings(providerId) {
                fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.RATING)) { member ->
                    base.getTopRatedPreviewExcludingHiddenCategories(
                        member, fanOut.hiddenFor(providerId, hiddenCategoryIds, member), limit
                    )
                }
            }
        } else base.getTopRatedPreviewExcludingHiddenCategories(providerId, hiddenCategoryIds, limit)

    override fun getFreshPreview(providerId: Long, limit: Int): Flow<List<Movie>> =
        if (isScope(providerId)) {
            fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.UPDATED)) { base.getFreshPreview(it, limit) }
        } else base.getFreshPreview(providerId, limit)

    override fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Movie>> =
        if (isScope(providerId)) {
            withBindings(providerId) {
                fanOut.top(providerId, limit, fanOut.comparatorFor(LibrarySortBy.UPDATED)) { member ->
                    base.getFreshPreviewExcludingHiddenCategories(
                        member, fanOut.hiddenFor(providerId, hiddenCategoryIds, member), limit
                    )
                }
            }
        } else base.getFreshPreviewExcludingHiddenCategories(providerId, hiddenCategoryIds, limit)

    override fun getRecommendations(providerId: Long, limit: Int): Flow<List<Movie>> =
        if (isScope(providerId)) {
            fanOut.roundRobin(providerId, limit) { base.getRecommendations(it, limit) }
        } else base.getRecommendations(providerId, limit)

    override fun getRelatedContent(providerId: Long, movieId: Long, limit: Int): Flow<List<Movie>> =
        if (isScope(providerId)) {
            // Related titles come from the provider the movie belongs to.
            flow { emit(base.getMovie(movieId)?.providerId) }.flatMapLatest { owner ->
                if (owner == null) flowOf(emptyList()) else base.getRelatedContent(owner, movieId, limit)
            }
        } else base.getRelatedContent(providerId, movieId, limit)

    override fun getCategories(providerId: Long): Flow<List<Category>> =
        if (isScope(providerId)) {
            fanOut.categories(providerId, base::getCategories).onStart { warmGroups(providerId) }
        } else base.getCategories(providerId)

    override fun getCategoryItemCounts(providerId: Long): Flow<Map<Long, Int>> =
        if (isScope(providerId)) fanOut.categoryCounts(providerId, base::getCategoryItemCounts)
        else base.getCategoryItemCounts(providerId)

    override fun getLibraryCount(providerId: Long): Flow<Int> =
        if (isScope(providerId)) fanOut.sum(providerId, base::getLibraryCount) else base.getLibraryCount(providerId)

    override fun browseMovies(query: LibraryBrowseQuery): Flow<PagedResult<Movie>> =
        if (isScope(query.providerId)) flow {
            val memberIds = fanOut.members(query.providerId).first().map { it.providerId }
            emit(grouped.page(query, memberIds) ?: fanOut.browse(
                query, base::getCategories, base::browseMovies,
                preferences.getHiddenCategoryIds(query.providerId, ContentType.MOVIE).first()
            ))
        }
        else base.browseMovies(query)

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

    override fun searchMovies(providerId: Long, query: String): Flow<List<Movie>> =
        if (isScope(providerId)) {
            preferences.getHiddenCategoryIds(providerId, ContentType.MOVIE).flatMapLatest { hidden ->
                fanOut.concat(providerId) { base.searchMoviesExcludingCombined(it, query, hidden) }
            }
        } else base.searchMovies(providerId, query)

    override suspend fun refreshMovies(providerId: Long): Result<Unit> {
        if (!isScope(providerId)) return base.refreshMovies(providerId)
        val failures = fanOut.members(providerId).first().map { base.refreshMovies(it.providerId) }
            .filterIsInstance<Result.Error>()
        return failures.firstOrNull() ?: Result.success(Unit)
    }

    override suspend fun getMovieDetails(
        providerId: Long,
        movieId: Long,
        knownPresentation: com.streamvault.domain.model.MovieDetailPresentationHint?
    ): Result<Movie> {
        // Details always come from the movie's own provider.
        val owner = if (isScope(providerId)) base.getMovie(movieId)?.providerId ?: providerId else providerId
        return base.getMovieDetails(owner, movieId, knownPresentation)
    }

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
        val MOVIE_FIELDS = VodItemFields<Movie>(
            id = Movie::id,
            name = Movie::name,
            rating = Movie::rating,
            freshness = Movie::addedAt,
            releaseOrder = releaseOrder(Movie::releaseDate, Movie::year, Movie::addedAt),
            lastWatchedAt = Movie::lastWatchedAt,
            categoryId = Movie::categoryId,
        )
    }
}
