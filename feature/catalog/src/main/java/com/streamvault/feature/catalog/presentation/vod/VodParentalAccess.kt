package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.usecase.ContinueWatchingResult
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The parental rules for movies, series and Continue Watching. A title is protected when it is adult or user-locked, or sits in an
 * adult or locked category.
 */
class VodParentalAccess @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val categoryRepository: CategoryRepository,
    private val parentalControlManager: ParentalControlManager,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository
) {
    /** True when opening or playing [movie] must first be unlocked with the parental PIN. */
    suspend fun requiresPin(movie: Movie): Boolean =
        requiresPin(movie.providerId, movie.categoryId, movie.isAdult || movie.isUserProtected, ContentType.MOVIE)

    /** True when opening [series] must first be unlocked with the parental PIN. */
    suspend fun requiresPin(series: Series): Boolean =
        requiresPin(series.providerId, series.categoryId, series.isAdult || series.isUserProtected, ContentType.SERIES)

    /** True when opening [category] of [providerId] must first be unlocked with the parental PIN. */
    suspend fun requiresPin(providerId: Long, category: Category): Boolean =
        requiresPin(providerId, category.id, category.isAdult || category.isUserProtected, category.type)

    /** As [requiresPin], with the stored row's category and lock, for a link that only carries the id. */
    suspend fun requiresPinForMovie(movieId: Long): Boolean =
        movieRepository.getMovie(movieId)?.let { requiresPin(it) } ?: false

    suspend fun requiresPinForSeries(seriesId: Long): Boolean =
        seriesRepository.getSeriesById(seriesId)?.let { requiresPin(it) } ?: false

    /** [movies] as a row of suggestions may list them: protected titles are left out from level 2. */
    suspend fun listable(movies: List<Movie>): List<Movie> {
        if (movies.isEmpty() ||
            AdultContentVisibilityPolicy.showInAggregatedSurfaces(preferencesRepository.parentalControlLevel.first())
        ) return movies
        val categories = movies.map { it.providerId }.distinct()
            .associateWith { categoryRepository.getCategories(it).first() }
        return movies.filterNot {
            it.isAdult || it.isUserProtected ||
                categories.getValue(it.providerId).isLockedCategory(it.categoryId, ContentType.MOVIE)
        }
    }

    /** True when resuming or opening a Continue Watching entry must first be unlocked with the parental PIN. */
    suspend fun requiresPin(history: PlaybackHistory): Boolean {
        val title = titleOf(history) ?: return false
        return requiresPin(history.providerId, title.categoryId, title.isProtected, title.type)
    }

    /**
     * [content] with what a screen needs to show its protected cards as locked. Emits again when the parental level
     * changes or a category is unlocked. A lookup that has started is finished before the next one, so content that
     * keeps changing during a sync still gets through.
     */
    fun <T> withCardLocks(
        content: Flow<T>,
        history: (T) -> List<PlaybackHistory>
    ): Flow<Pair<T, CardLocks>> = combine(
        content,
        preferencesRepository.parentalControlLevel,
        parentalControlManager.unlockedCategoriesByProvider
    ) { shown, level, unlocked ->
        val pinRequired = AdultContentVisibilityPolicy.requiresPin(level)
        val locks = CardLocks(pinRequired = pinRequired, unlockedCategoryIdsByProvider = unlocked)
        shown to if (pinRequired) locks.copy(historyIds = lockedHistoryIds(history(shown), unlocked)) else locks
    }

    private suspend fun lockedHistoryIds(
        history: List<PlaybackHistory>,
        unlocked: Map<Long, Set<Long>>
    ): Set<Long> {
        val categories = HashMap<Long, List<Category>>()
        return history.distinctBy { it.id }.filter { item ->
            try {
                val title = titleOf(item) ?: return@filter false
                val categoryId = title.categoryId
                if (categoryId != null && abs(categoryId) in unlocked[item.providerId].orEmpty()) return@filter false
                title.isProtected || categories
                    .getOrPut(item.providerId) { categoryRepository.getCategories(item.providerId).first() }
                    .isLockedCategory(categoryId, title.type)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A busy or full database must not take the screen down, and an unchecked title stays covered.
                true
            }
        }.mapTo(HashSet()) { it.id }
    }

    /**
     * Continue Watching as it may be listed: titles in hidden categories are always left out, and protected titles
     * from level 2. [scopeId] is the combined source whose hidden categories also apply, when there is one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun filterContinueWatching(
        results: Flow<ContinueWatchingResult>,
        scopeId: Long? = null
    ): Flow<ContinueWatchingResult> = results.flatMapLatest { result ->
        if (result !is ContinueWatchingResult.Items || result.items.isEmpty()) {
            flowOf(result)
        } else {
            listable(result.items, scopeId).map { ContinueWatchingResult.Items(it) }
        }
    }

    private fun listable(history: List<PlaybackHistory>, scopeId: Long?): Flow<List<PlaybackHistory>> {
        val providerRules = history.map { it.providerId }.distinct().map { providerId ->
            combine(
                hiddenCategories(providerId),
                categoryRepository.getCategories(providerId)
            ) { hidden, categories -> providerId to ProviderRules(hidden, categories) }
        }
        val scopeHidden = scopeId?.takeIf(CombinedVodScope::isScope)?.let(::hiddenCategories)
            ?: flowOf(HiddenCategories())
        return combine(
            preferencesRepository.parentalControlLevel,
            combine(providerRules) { it.toMap() },
            scopeHidden
        ) { level, rules, combined ->
            history.filter { item ->
                // A title that is no longer in the catalogue cannot be checked and stays.
                val title = titleOf(item) ?: return@filter true
                val categoryId = title.categoryId
                val providerRule = rules.getValue(item.providerId)
                val hidden = categoryId != null && (
                    categoryId in providerRule.hidden.of(title.type) ||
                        CombinedVodScope.categoryId(item.providerId, categoryId) in combined.of(title.type)
                    )
                !hidden && (
                    AdultContentVisibilityPolicy.showInAggregatedSurfaces(level) ||
                        !(title.isProtected || providerRule.categories.isLockedCategory(categoryId, title.type))
                    )
            }
        }
    }

    private fun hiddenCategories(providerId: Long): Flow<HiddenCategories> = combine(
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES)
    ) { movies, series -> HiddenCategories(movies, series) }

    /** The movie, or the series an episode belongs to, behind a history entry. */
    private suspend fun titleOf(history: PlaybackHistory): Title? = when (history.contentType) {
        ContentType.MOVIE, ContentType.VOD -> movieRepository.getMovie(history.contentId)?.let {
            Title(it.categoryId, it.isAdult || it.isUserProtected, ContentType.MOVIE)
        }
        ContentType.SERIES, ContentType.SERIES_EPISODE -> {
            // An episode's own id says nothing about its series.
            val seriesId = history.seriesId
                ?: history.contentId.takeIf { history.contentType == ContentType.SERIES }
            seriesId?.let { seriesRepository.getSeriesById(it) }?.let {
                Title(it.categoryId, it.isAdult || it.isUserProtected, ContentType.SERIES)
            }
        }
        ContentType.LIVE -> null
    }

    private data class Title(val categoryId: Long?, val isProtected: Boolean, val type: ContentType)

    private data class HiddenCategories(val movies: Set<Long> = emptySet(), val series: Set<Long> = emptySet()) {
        fun of(type: ContentType): Set<Long> = if (type == ContentType.MOVIE) movies else series
    }

    private data class ProviderRules(val hidden: HiddenCategories, val categories: List<Category>)

    private suspend fun requiresPin(
        providerId: Long,
        categoryId: Long?,
        isProtected: Boolean,
        type: ContentType
    ): Boolean {
        if (!AdultContentVisibilityPolicy.requiresPin(preferencesRepository.parentalControlLevel.first())) return false
        if (categoryId != null && parentalControlManager.isCategoryUnlocked(providerId, abs(categoryId))) return false
        return isProtected ||
            categoryRepository.getCategories(providerId).first().isLockedCategory(categoryId, type)
    }
}

/** Which cards are shown as "Locked", without their poster: the ones that ask for the parental PIN when opened. */
data class CardLocks(
    val pinRequired: Boolean = true,
    val unlockedCategoryIdsByProvider: Map<Long, Set<Long>> = emptyMap(),
    /** Continue Watching rows, which do not carry the flags of their title. */
    val historyIds: Set<Long> = emptySet()
) {
    fun isLocked(movie: Movie): Boolean =
        isLocked(movie.providerId, movie.categoryId, movie.isAdult || movie.isUserProtected)

    fun isLocked(series: Series): Boolean =
        isLocked(series.providerId, series.categoryId, series.isAdult || series.isUserProtected)

    /** Channels on Home ask for the PIN every time, also when their category was unlocked in Live TV. */
    fun isLocked(channel: Channel): Boolean = pinRequired && (channel.isAdult || channel.isUserProtected)

    fun isLocked(history: PlaybackHistory): Boolean = pinRequired && history.id in historyIds

    private fun isLocked(providerId: Long, categoryId: Long?, isProtected: Boolean): Boolean =
        pinRequired && isProtected &&
            (categoryId == null || abs(categoryId) !in unlockedCategoryIdsByProvider[providerId].orEmpty())
}

internal fun List<Category>.isLockedCategory(categoryId: Long?, type: ContentType): Boolean =
    categoryId != null && any { category ->
        category.id == categoryId &&
            (category.type == type || category.type == ContentType.VOD) &&
            (category.isAdult || category.isUserProtected)
    }
