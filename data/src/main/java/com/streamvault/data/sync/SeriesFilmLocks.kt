package com.streamvault.data.sync

import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import java.util.Locale

/** How a film category and the series category built from it are recognised as the same. */
internal fun categoryNameKey(name: String): String = name.trim().lowercase(Locale.ROOT)

/**
 * Locks the series that sit in a locked series category. With separate film and series lists, the
 * series built from a film category have a category id of their own, so a lock on the films is
 * found by the shared name, unless the user has since unlocked that series category.
 */
internal suspend fun lockVodDerivedSeries(
    categoryDao: CategoryDao,
    providerId: Long,
    series: List<SeriesEntity>,
    lockedSeriesCategoryIds: Set<Long>,
    unlockedByUser: Set<Long>
): List<SeriesEntity> {
    val lockedFilmNames = categoryDao.getByProviderAndTypeSync(providerId, ContentType.MOVIE.name)
        .filter { it.isUserProtected }
        .mapTo(mutableSetOf()) { categoryNameKey(it.name) }
    return series.map {
        val inLockedCategory = it.categoryId in lockedSeriesCategoryIds ||
            (it.categoryId !in unlockedByUser && it.categoryName?.let(::categoryNameKey) in lockedFilmNames)
        if (inLockedCategory) it.copy(isUserProtected = true) else it
    }
}
