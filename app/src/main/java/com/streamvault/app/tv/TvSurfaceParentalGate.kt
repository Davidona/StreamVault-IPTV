package com.streamvault.app.tv

import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.util.AdultContentClassifier
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.util.AdultContentNameClassifier
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Whether the names around an item say it is adult although the provider did not flag it. The TV's home screen is
 * seen by everyone in the room, so this applies there at every parental level and is not used inside the app.
 */
internal fun looksAdult(title: String?, categoryName: String?, genre: String? = null): Boolean =
    AdultContentNameClassifier.isAdultTitle(title) ||
        AdultContentClassifier.isAdultCategoryName(categoryName) ||
        AdultContentNameClassifier.isAdultGenre(genre)

/**
 * Parental filter for the system TV surfaces (Live Channels / TV input, Watch Next and the
 * launcher rows). It mirrors ExternalItemNavigationResolver: it reads raw
 * catalogue protection and never inherits an in-app PIN unlock session.
 */
@Singleton
open class TvSurfaceParentalGate @Inject constructor(
    private val preferences: PreferencesRepository,
    private val categories: CategoryRepository,
    private val channels: com.streamvault.domain.repository.ChannelRepository,
    private val movies: MovieRepository,
    private val series: SeriesRepository
) {
    /**
     * Channels that may be published to the TV input. Adult channels never are, not even with protection off:
     * launchers show published channels and their programmes on the home screen.
     */
    open suspend fun filterChannels(providerId: Long, channels: List<Channel>): List<Channel> {
        if (channels.isEmpty()) return channels
        val rules = loadRules(providerId)
        return channels.filter { rules.publishesChannel(it) }
    }

    /** Movies that may appear on the home screen; the same rules as [filterHistory]. */
    open suspend fun filterMovies(providerId: Long, movies: List<Movie>): List<Movie> {
        if (movies.isEmpty()) return movies
        val rules = loadRules(providerId)
        return movies.filter { rules.allowsMovie(it) }
    }

    /** Series that may appear on the home screen; the same rules as [filterHistory]. */
    open suspend fun filterSeries(providerId: Long, series: List<Series>): List<Series> {
        if (series.isEmpty()) return series
        val rules = loadRules(providerId)
        return series.filter { rules.allowsShow(it) }
    }

    /**
     * Everything that decides whether a live channel may be published to the TV input. Emits
     * only when one of those inputs actually changes, so callers can republish on hide/lock edits.
     */
    open fun channelVisibility(providerId: Long): Flow<ChannelVisibility> = combine(
        preferences.parentalControlLevel,
        preferences.getHiddenChannelIds(providerId),
        preferences.getHiddenCategoryIds(providerId, ContentType.LIVE),
        categories.getCategories(providerId).map { all ->
            all.filter { it.type == ContentType.LIVE && (it.isAdult || it.isUserProtected) }
                .map { it.id }
                .toSet()
        },
        channels.observeProtectedChannelIds(providerId)
    ) { level, hiddenChannels, hiddenCategories, lockedCategories, protectedChannels ->
        ChannelVisibility(level, hiddenChannels, hiddenCategories, lockedCategories, protectedChannels)
    }.distinctUntilChanged()

    /**
     * The same for movies and series: everything besides the history itself that decides which titles may
     * appear in Watch Next and the launcher rows.
     */
    open fun catalogVisibility(providerId: Long): Flow<CatalogVisibility> = combine(
        preferences.parentalControlLevel,
        preferences.getHiddenCategoryIds(providerId, ContentType.MOVIE),
        preferences.getHiddenCategoryIds(providerId, ContentType.SERIES),
        preferences.getHiddenCategoryIds(providerId, ContentType.VOD),
        categories.getCategories(providerId).map { all ->
            all.filter { it.type != ContentType.LIVE && (it.isAdult || it.isUserProtected) }
                .map { it.type to it.id }
                .toSet()
        }
    ) { level, hiddenMovies, hiddenSeries, hiddenVod, lockedCategories ->
        CatalogVisibility(level, hiddenMovies, hiddenSeries, hiddenVod, lockedCategories)
    }.distinctUntilChanged()

    data class CatalogVisibility(
        val parentalLevel: Int,
        val hiddenMovieCategoryIds: Set<Long>,
        val hiddenSeriesCategoryIds: Set<Long>,
        val hiddenVodCategoryIds: Set<Long>,
        val lockedCategories: Set<Pair<ContentType, Long>>
    )

    data class ChannelVisibility(
        val parentalLevel: Int,
        val hiddenChannelIds: Set<Long>,
        val hiddenLiveCategoryIds: Set<Long>,
        val lockedLiveCategoryIds: Set<Long>,
        val protectedChannelIds: Set<Long>
    )

    /** Whether a channel may be played from outside the app, or at startup. */
    open suspend fun allowsChannel(channel: Channel): Boolean =
        loadRules(channel.providerId).allowsChannel(channel)

    /**
     * History rows that may appear on the home screen. Their links open through the external
     * resolver, which always refuses protected items, so protection is enforced at every
     * parental level here. Rows whose catalogue item cannot be found are dropped.
     */
    open suspend fun filterHistory(providerId: Long, history: List<PlaybackHistory>): List<PlaybackHistory> {
        if (history.isEmpty()) return history
        val rules = loadRules(providerId)
        return history.filter { entry -> entry.providerId == providerId && rules.allowsHistory(entry) }
    }

    open suspend fun allowsHistory(history: PlaybackHistory): Boolean =
        filterHistory(history.providerId, listOf(history)).isNotEmpty()

    private suspend fun loadRules(providerId: Long): Rules = Rules(
        providerId = providerId,
        protectionEnabled = preferences.parentalControlLevel.first() > 0,
        hiddenChannelIds = preferences.getHiddenChannelIds(providerId).first(),
        hiddenCategoryIds = HIDDEN_CATEGORY_TYPES.associateWith { type ->
            preferences.getHiddenCategoryIds(providerId, type).first()
        },
        categories = categories.getCategories(providerId).first()
    )

    private inner class Rules(
        val providerId: Long,
        val protectionEnabled: Boolean,
        val hiddenChannelIds: Set<Long>,
        val hiddenCategoryIds: Map<ContentType, Set<Long>>,
        val categories: List<Category>
    ) {
        /** Hidden content is always excluded; locked content only while protection is on. */
        fun allowsChannel(channel: Channel): Boolean {
            if (channel.providerId != providerId) return false
            if (channel.id in hiddenChannelIds) return false
            if (channel.categoryId in hiddenCategoryIds[ContentType.LIVE].orEmpty()) return false
            if (!protectionEnabled) return true
            if (channel.isAdult || channel.isUserProtected) return false
            // Channel rows carry their category's lock; a missing category row is not a lock.
            return categoryAllows(ContentType.LIVE, channel.categoryId, allowMissing = true)
        }

        fun publishesChannel(channel: Channel): Boolean =
            allowsChannel(channel) && !channel.isAdult && !looksAdult(channel.name, channel.categoryName) &&
                categories.none {
                    it.id == channel.categoryId && it.type == ContentType.LIVE && isAdultCategory(it)
                }

        fun allowsMovie(movie: Movie): Boolean =
            movie.providerId == providerId && !movie.isAdult && !movie.isUserProtected &&
                catalogueItemAllows(ContentType.MOVIE, movie.categoryId) &&
                !looksAdult(movie.name, movie.categoryName, movie.genre)

        fun allowsShow(show: Series): Boolean =
            show.providerId == providerId && !show.isAdult && !show.isUserProtected &&
                catalogueItemAllows(ContentType.SERIES, show.categoryId) &&
                !looksAdult(show.name, show.categoryName, show.genre)

        suspend fun allowsHistory(history: PlaybackHistory): Boolean = when (history.contentType) {
            ContentType.MOVIE -> {
                val movie = movies.getMovie(history.contentId)
                movie != null && allowsMovie(movie)
            }
            ContentType.SERIES, ContentType.SERIES_EPISODE -> {
                val seriesId = if (history.contentType == ContentType.SERIES) {
                    history.contentId
                } else {
                    history.seriesId?.takeIf { it > 0L }
                        ?: series.getEpisodeById(history.contentId)?.takeIf { it.providerId == providerId }?.seriesId
                }
                val show = seriesId?.let { series.getSeriesById(it) }
                show != null && allowsShow(show)
            }
            ContentType.LIVE, ContentType.VOD -> false
        }

        private fun catalogueItemAllows(type: ContentType, categoryId: Long?): Boolean {
            if (categoryId in hiddenCategoryIds[type].orEmpty()) return false
            return categoryAllows(type, categoryId) &&
                categories.none { it.id == categoryId && it.type != ContentType.LIVE && isAdultCategory(it) }
        }

        private fun isAdultCategory(category: Category): Boolean =
            category.isAdult || AdultContentClassifier.isAdultCategoryName(category.name)

        private fun categoryAllows(type: ContentType, categoryId: Long?, allowMissing: Boolean = false): Boolean {
            if (categoryId == null) return true
            val stored = categories.filter { it.id == categoryId }
            val category = stored.firstOrNull { it.type == type }
                ?: stored.firstOrNull { type != ContentType.LIVE && it.type == ContentType.VOD }
                ?: return allowMissing
            if (category.type != type && categoryId in hiddenCategoryIds[category.type].orEmpty()) return false
            return !category.isAdult && !category.isUserProtected
        }
    }

    private companion object {
        val HIDDEN_CATEGORY_TYPES = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES, ContentType.VOD)
    }
}
