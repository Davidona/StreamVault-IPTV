package com.streamvault.data.repository

import com.streamvault.data.util.rethrowIfCancellation
import com.streamvault.data.local.dao.*
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.sync.categoryNameKey
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.CategoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CategoryRepositoryImpl @Inject constructor(
    private val categoryDao: CategoryDao,
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val preferencesRepository: PreferencesRepository
) : CategoryRepository {

    override fun getCategories(providerId: Long): Flow<List<Category>> =
        combine(
            categoryDao.getByProviderAndType(providerId, ContentType.LIVE.name),
            categoryDao.getByProviderAndType(providerId, ContentType.MOVIE.name),
            categoryDao.getByProviderAndType(providerId, ContentType.SERIES.name),
            categoryDao.getByProviderAndType(providerId, ContentType.VOD.name)
        ) { live, movies, series, vod ->
            (live + movies + series + vod)
                .map { it.toDomain() }
                .sortedWith(compareBy<Category>({ it.type.ordinal }, { it.name.lowercase() }))
        }

    override suspend fun setCategoryProtection(
        providerId: Long,
        categoryId: Long,
        type: ContentType,
        isProtected: Boolean
    ): Result<Unit> = try {
        // Read before the write: only a film category that was open before counts as newly locked.
        val newlyLockedFilms = if (isProtected && (type == ContentType.MOVIE || type == ContentType.VOD)) {
            category(providerId, categoryId, type)?.takeIf { !it.isUserProtected }
        } else {
            null
        }
        transactionRunner.inTransaction {
            categoryDao.updateProtectionStatus(providerId, categoryId, type.name, isProtected)
            when (type) {
                ContentType.LIVE -> channelDao.updateProtectionStatus(providerId, categoryId, isProtected)
                ContentType.MOVIE -> movieDao.updateProtectionStatus(providerId, categoryId, isProtected)
                ContentType.SERIES -> seriesDao.updateProtectionStatus(providerId, categoryId, isProtected)
                ContentType.VOD -> {
                    movieDao.updateProtectionStatus(providerId, categoryId, isProtected)
                    seriesDao.updateProtectionStatus(providerId, categoryId, isProtected)
                }
                ContentType.SERIES_EPISODE -> Unit
            }
        }
        if (type == ContentType.SERIES) rememberSeriesChoice(providerId, categoryId, unlocked = !isProtected)
        newlyLockedFilms?.let { forgetSeriesChoices(providerId, it.name) }
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        Result.error("Failed to update category protection", e)
    }

    private suspend fun category(providerId: Long, categoryId: Long, type: ContentType): CategoryEntity? =
        categoryDao.getByProviderAndTypeSync(providerId, type.name).firstOrNull { it.categoryId == categoryId }

    /**
     * Stalker builds series categories from film categories, and each indexing locks the one whose
     * name matches a locked film category. An unlock of such a series category has to be remembered.
     */
    private suspend fun rememberSeriesChoice(providerId: Long, categoryId: Long, unlocked: Boolean) {
        if (!unlocked) {
            preferencesRepository.removeUnlockedSeriesCategoryIds(providerId, setOf(categoryId))
            return
        }
        val name = category(providerId, categoryId, ContentType.SERIES)?.name?.let(::categoryNameKey) ?: return
        val filmsLocked = categoryDao.getByProviderAndTypeSync(providerId, ContentType.MOVIE.name)
            .any { it.isUserProtected && categoryNameKey(it.name) == name }
        if (filmsLocked) preferencesRepository.addUnlockedSeriesCategoryId(providerId, categoryId)
    }

    /** A new lock on films covers the series of the same name again. */
    private suspend fun forgetSeriesChoices(providerId: Long, filmCategoryName: String) {
        val name = categoryNameKey(filmCategoryName)
        val ids = categoryDao.getByProviderAndTypeSync(providerId, ContentType.SERIES.name)
            .filter { categoryNameKey(it.name) == name }
            .mapTo(mutableSetOf()) { it.categoryId }
        preferencesRepository.removeUnlockedSeriesCategoryIds(providerId, ids)
    }
}
