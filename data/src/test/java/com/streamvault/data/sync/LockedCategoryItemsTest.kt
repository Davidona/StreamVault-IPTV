package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LockedCategoryItemsTest {
    @Test
    fun `lock repair locks titles of locked categories and never unlocks`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            db.providerDao().insert(ProviderEntity(id = 1L, name = "Fixture", type = ProviderType.XTREAM_CODES))
            db.categoryDao().insertAll(
                listOf(
                    CategoryEntity(categoryId = 42L, name = "Locked", type = ContentType.MOVIE, providerId = 1L, isUserProtected = true),
                    CategoryEntity(categoryId = 52L, name = "Locked", type = ContentType.SERIES, providerId = 1L, isUserProtected = true)
                )
            )
            db.movieDao().insertAll(
                listOf(
                    MovieEntity(streamId = 1L, name = "In locked", categoryId = 42L, providerId = 1L),
                    MovieEntity(streamId = 2L, name = "Open", categoryId = 43L, providerId = 1L),
                    MovieEntity(streamId = 3L, name = "Locked alone", categoryId = 43L, providerId = 1L, isUserProtected = true)
                )
            )
            db.seriesDao().insertAll(
                listOf(
                    SeriesEntity(seriesId = 1L, name = "In locked", categoryId = 52L, providerId = 1L),
                    SeriesEntity(seriesId = 2L, name = "Open", categoryId = 53L, providerId = 1L),
                    SeriesEntity(seriesId = 3L, name = "Locked alone", categoryId = 53L, providerId = 1L, isUserProtected = true)
                )
            )

            db.movieDao().protectItemsInProtectedCategories(1L)
            db.seriesDao().protectItemsInProtectedCategories(1L)

            assertThat(db.movieDao().getByProviderSync(1L).filter { it.isUserProtected }.map { it.streamId })
                .containsExactly(1L, 3L)
            assertThat(db.seriesDao().getByProviderSync(1L).filter { it.isUserProtected }.map { it.seriesId })
                .containsExactly(1L, 3L)
        } finally {
            db.close()
        }
    }

    @Test
    fun `locks follow the category names into the unified layout`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            db.providerDao().insert(ProviderEntity(id = 1L, name = "Fixture", type = ProviderType.STALKER_PORTAL))
            db.categoryDao().insertAll(
                listOf(
                    CategoryEntity(categoryId = 42L, name = "Adult", type = ContentType.MOVIE, providerId = 1L, isUserProtected = true),
                    CategoryEntity(categoryId = 43L, name = "Kids", type = ContentType.MOVIE, providerId = 1L),
                    CategoryEntity(categoryId = 52L, name = "Late night", type = ContentType.SERIES, providerId = 1L, isUserProtected = true)
                )
            )

            db.categoryDao().deleteUnlockedByProviderAndType(1L, ContentType.MOVIE.name)
            db.categoryDao().insertAll(
                listOf(CategoryEntity(categoryId = 7L, name = "ADULT ", type = ContentType.VOD, providerId = 1L))
            )
            db.movieDao().insertAll(listOf(MovieEntity(streamId = 1L, name = "Film", categoryId = 7L, providerId = 1L)))
            moveCategoryLocksToLayout(db.categoryDao(), db.movieDao(), db.seriesDao(), 1L, CatalogLayout.UNIFIED_VOD)

            assertThat(db.categoryDao().getByProviderAndTypeSync(1L, ContentType.VOD.name).single().isUserProtected).isTrue()
            assertThat(db.movieDao().getByProviderSync(1L).single().isUserProtected).isTrue()
            assertThat(db.categoryDao().getByProviderAndTypeSync(1L, ContentType.MOVIE.name)).isEmpty()
            // No category of that name yet: the lock is kept for later.
            assertThat(db.categoryDao().getByProviderAndTypeSync(1L, ContentType.SERIES.name).single().isUserProtected).isTrue()
        } finally {
            db.close()
        }
    }

    @Test
    fun `loading a category page keeps locks and locks new titles of a locked category`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            db.providerDao().insert(ProviderEntity(id = 1L, name = "Fixture", type = ProviderType.STALKER_PORTAL))
            db.categoryDao().insertAll(
                listOf(
                    CategoryEntity(categoryId = 42L, name = "Locked", type = ContentType.MOVIE, providerId = 1L, isUserProtected = true),
                    CategoryEntity(categoryId = 52L, name = "Locked", type = ContentType.SERIES, providerId = 1L, isUserProtected = true)
                )
            )
            val lockedAlone = MovieEntity(streamId = 3L, name = "Locked alone", categoryId = 43L, providerId = 1L)
            db.movieDao().insertAll(listOf(lockedAlone.copy(isUserProtected = true)))

            // A page straight from the portal never carries a lock.
            db.movieDao().upsertCategoryPage(
                1L,
                listOf(
                    MovieEntity(streamId = 1L, name = "In locked", categoryId = 42L, providerId = 1L),
                    MovieEntity(streamId = 2L, name = "Open", categoryId = 43L, providerId = 1L),
                    lockedAlone
                )
            )
            db.seriesDao().upsertCategoryPage(
                1L,
                listOf(
                    SeriesEntity(seriesId = 1L, name = "In locked", categoryId = 52L, providerId = 1L),
                    SeriesEntity(seriesId = 2L, name = "Open", categoryId = 53L, providerId = 1L)
                )
            )

            assertThat(db.movieDao().getByProviderSync(1L).filter { it.isUserProtected }.map { it.streamId })
                .containsExactly(1L, 3L)
            assertThat(db.seriesDao().getByProviderSync(1L).filter { it.isUserProtected }.map { it.seriesId })
                .containsExactly(1L)
        } finally {
            db.close()
        }
    }
}
