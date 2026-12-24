package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.CategoryRepositoryImpl
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SeriesFilmLocksTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var categories: CategoryRepositoryImpl
    private val unlocked = mutableSetOf<Long>()

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.STALKER_PORTAL))
        db.categoryDao().insertAll(
            listOf(category(FILMS, ContentType.MOVIE), category(SERIES, ContentType.SERIES))
        )
        val preferences = mock<PreferencesRepository> {
            onBlocking { addUnlockedSeriesCategoryId(any(), any()) } doSuspendableAnswer {
                unlocked += it.getArgument<Long>(1)
                Unit
            }
            onBlocking { removeUnlockedSeriesCategoryIds(any(), any()) } doSuspendableAnswer {
                unlocked -= it.getArgument<Set<Long>>(1)
                Unit
            }
        }
        categories = CategoryRepositoryImpl(
            db.categoryDao(), db.channelDao(), db.movieDao(), db.seriesDao(),
            RoomDatabaseTransactionRunner(db), preferences
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `an unlock of the series category survives the next indexing`() = runBlocking<Unit> {
        lock(FILMS, ContentType.MOVIE, true)
        assertThat(indexedSeriesIsLocked()).isTrue()

        lock(SERIES, ContentType.SERIES, false)

        assertThat(indexedSeriesIsLocked()).isFalse()
    }

    @Test
    fun `locking the films again locks the series again`() = runBlocking<Unit> {
        lock(FILMS, ContentType.MOVIE, true)
        lock(SERIES, ContentType.SERIES, false)

        // Locking films that are locked already, as a backup restore does, changes nothing.
        lock(FILMS, ContentType.MOVIE, true)
        assertThat(indexedSeriesIsLocked()).isFalse()

        lock(FILMS, ContentType.MOVIE, false)
        lock(FILMS, ContentType.MOVIE, true)

        assertThat(indexedSeriesIsLocked()).isTrue()
    }

    @Test
    fun `an unlock with open films is not remembered`() = runBlocking<Unit> {
        lock(SERIES, ContentType.SERIES, false)

        assertThat(unlocked).isEmpty()
    }

    @Test
    fun `a change of layout does not lock the unlocked series category again`() = runBlocking<Unit> {
        db.categoryDao().insertAll(listOf(category(77, ContentType.VOD).copy(isUserProtected = true)))

        moveCategoryLocksToLayout(
            db.categoryDao(), db.movieDao(), db.seriesDao(), PROVIDER, CatalogLayout.SPLIT, setOf(SERIES)
        )

        assertThat(isLocked(FILMS, ContentType.MOVIE)).isTrue()
        assertThat(isLocked(SERIES, ContentType.SERIES)).isFalse()
    }

    private suspend fun lock(categoryId: Long, type: ContentType, locked: Boolean) {
        categories.setCategoryProtection(PROVIDER, categoryId, type, locked)
    }

    private suspend fun indexedSeriesIsLocked(): Boolean = lockVodDerivedSeries(
        db.categoryDao(), PROVIDER,
        listOf(SeriesEntity(name = "Show", seriesId = 900, categoryId = SERIES, categoryName = NAME, providerId = PROVIDER)),
        lockedSeriesCategoryIds = if (isLocked(SERIES, ContentType.SERIES)) setOf(SERIES) else emptySet(),
        unlockedByUser = unlocked
    ).single().isUserProtected

    private suspend fun isLocked(categoryId: Long, type: ContentType): Boolean =
        db.categoryDao().getByProviderAndTypeSync(PROVIDER, type.name)
            .single { it.categoryId == categoryId }.isUserProtected

    private fun category(id: Long, type: ContentType) =
        CategoryEntity(categoryId = id, name = NAME, type = type, providerId = PROVIDER)

    private companion object {
        const val PROVIDER = 1L
        const val FILMS = 10L
        const val SERIES = 20L
        const val NAME = "Night"
    }
}
