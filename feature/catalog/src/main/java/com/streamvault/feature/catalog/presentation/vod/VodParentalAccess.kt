package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/**
 * The parental rules for one movie or series. A title is protected when it is adult or user-locked, or sits in an
 * adult or locked category.
 */
class VodParentalAccess @Inject constructor(
    private val preferencesRepository: PreferencesRepository,
    private val categoryRepository: CategoryRepository,
    private val parentalControlManager: ParentalControlManager
) {
    /** True when opening or playing [movie] must first be unlocked with the parental PIN. */
    suspend fun requiresPin(movie: Movie): Boolean =
        requiresPin(movie.providerId, movie.categoryId, movie.isAdult || movie.isUserProtected, ContentType.MOVIE)

    /** True when opening [series] must first be unlocked with the parental PIN. */
    suspend fun requiresPin(series: Series): Boolean =
        requiresPin(series.providerId, series.categoryId, series.isAdult || series.isUserProtected, ContentType.SERIES)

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

internal fun List<Category>.isLockedCategory(categoryId: Long?, type: ContentType): Boolean =
    categoryId != null && any { category ->
        category.id == categoryId &&
            (category.type == type || category.type == ContentType.VOD) &&
            (category.isAdult || category.isUserProtected)
    }
