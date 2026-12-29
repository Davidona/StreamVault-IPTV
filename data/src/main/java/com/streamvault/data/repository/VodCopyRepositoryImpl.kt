package com.streamvault.data.repository

import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.data.matching.CatalogContentMatcher
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.combined.CombinedVodGroupIndex
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.VodCopyRepository
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * "Also on": finds the same title in the other enabled members of the active combined source.
 *
 * Matching per member: an exact TMDB id hit wins; then the titles that "All" merged with this one;
 * otherwise the first row with the same normalized title (via the indexed `sort_name`) whose year
 * agrees when both years are known.
 */
@Singleton
class VodCopyRepositoryImpl @Inject constructor(
    private val combinedRepository: CombinedM3uRepository,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val preferencesRepository: PreferencesRepository,
    private val groupIndex: CombinedVodGroupIndex
) : VodCopyRepository {

    override suspend fun otherMovieCopies(movie: Movie): List<VodCopy> {
        val members = otherMembers(movie.providerId) ?: return emptyList()
        if (members.isEmpty()) return emptyList()
        val grouped = groupedIds(members.first().profileId, ContentType.MOVIE, movie.id)
            .takeIf { it.isNotEmpty() }
            ?.let { movieDao.getByIdsSync(it) }
            .orEmpty()
        val titleKey = CatalogContentMatcher.titleKey(movie.name)
        val sourceYear = yearOf(movie.year) ?: yearOf(movie.releaseDate)
        val tmdbId = movie.tmdbId?.takeIf { it > 0L }
        val showProtected = showProtected()
        return members.mapNotNull { member ->
            val providerId = member.providerId
            val hidden = preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE).first()
            fun visible(row: com.streamvault.data.local.entity.MovieEntity) =
                (showProtected || !row.isAdult && !row.isUserProtected) && row.categoryId !in hidden
            val tmdbHit = tmdbId?.let { movieDao.getByProviderTmdbIdsSync(providerId, listOf(it)) }
                .orEmpty()
                .firstOrNull(::visible)
            val groupHit = grouped.firstOrNull { it.providerId == providerId && visible(it) }
            val hit = tmdbHit ?: groupHit ?: titleKey?.let {
                movieDao.getByProviderSortNameSync(providerId, catalogSortKey(movie.name))
                    .firstOrNull { row ->
                        visible(row) &&
                            CatalogContentMatcher.titleKey(row.name) == it &&
                            yearsCompatible(sourceYear, yearOf(row.year) ?: yearOf(row.releaseDate))
                    }
            }
            hit?.let { VodCopy(providerId, member.providerName, it.id) }
        }
    }

    override suspend fun otherSeriesCopies(series: Series): List<VodCopy> {
        val members = otherMembers(series.providerId) ?: return emptyList()
        if (members.isEmpty()) return emptyList()
        val grouped = groupedIds(members.first().profileId, ContentType.SERIES, series.id)
            .takeIf { it.isNotEmpty() }
            ?.let { seriesDao.getByIdsSync(it) }
            .orEmpty()
        val titleKey = CatalogContentMatcher.titleKey(series.name)
        val sourceYear = yearOf(series.releaseDate)
        val tmdbId = series.tmdbId?.takeIf { it > 0L }
        val showProtected = showProtected()
        return members.mapNotNull { member ->
            val providerId = member.providerId
            val hidden = preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES).first()
            fun visible(row: com.streamvault.data.local.entity.SeriesEntity) =
                (showProtected || !row.isAdult && !row.isUserProtected) && row.categoryId !in hidden
            val tmdbHit = tmdbId?.let { seriesDao.getByProviderTmdbIdsSync(providerId, listOf(it)) }
                .orEmpty()
                .firstOrNull(::visible)
            val groupHit = grouped.firstOrNull { it.providerId == providerId && visible(it) }
            val hit = tmdbHit ?: groupHit ?: titleKey?.let {
                seriesDao.getByProviderSortNameSync(providerId, catalogSortKey(series.name))
                    .firstOrNull { row ->
                        visible(row) &&
                            CatalogContentMatcher.titleKey(row.name) == it &&
                            yearsCompatible(sourceYear, yearOf(row.releaseDate))
                    }
            }
            hit?.let { VodCopy(providerId, member.providerName, it.id) }
        }
    }

    /**
     * Enabled members other than [providerId] in priority order, or null when the active source is
     * not a combined profile or [providerId] is not one of its enabled members.
     */
    private suspend fun otherMembers(providerId: Long): List<CombinedM3uProfileMember>? {
        if (providerId <= 0L) return null
        val source = combinedRepository.getActiveLiveSource().first() as? ActiveLiveSource.CombinedM3uSource
            ?: return null
        val profile = combinedRepository.getProfile(source.profileId) ?: return null
        val enabled = profile.members.filter { it.enabled }.sortedBy { it.priority }
        if (enabled.none { it.providerId == providerId }) return null
        return enabled.filter { it.providerId != providerId }
    }

    /** What "All" shows as one tile with this title, so every copy it hid there is listed. */
    private suspend fun groupedIds(profileId: Long, type: ContentType, contentId: Long): List<Long> =
        groupIndex.groupContentIds(
            profileId,
            type,
            contentId,
            includeLikely = preferencesRepository.vodDuplicateHandlingMode.first() == VodDuplicateHandlingMode.GROUPED
        )

    private suspend fun showProtected(): Boolean =
        AdultContentVisibilityPolicy.showInAggregatedSurfaces(preferencesRepository.parentalControlLevel.first())

    private companion object {
        private val YEAR = Regex("(?<!\\d)(19|20)\\d{2}(?!\\d)")

        fun yearOf(value: String?): Int? = value?.let { YEAR.find(it)?.value?.toIntOrNull() }

        fun yearsCompatible(a: Int?, b: Int?): Boolean = a == null || b == null || a == b
    }
}
