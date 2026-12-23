package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The real sync apply paths run the user-content binder inside their provider transaction. */
@RunWith(RobolectricTestRunner::class)
class SyncCatalogStoreUserContentBindingTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var store: SyncCatalogStore

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.XTREAM_CODES))
        store = SyncCatalogStore(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
            db.catalogSyncDao(), db.tmdbIdentityDao(), RoomDatabaseTransactionRunner(db)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `live favorite survives a sync that drops the channel and a later sync that re-adds it`() = runBlocking<Unit> {
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101), channel(102)))
        val firstId = channelId(101)
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = firstId, contentType = ContentType.LIVE, position = 3))

        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(102)))
        val orphan = favorites().single()
        assertThat(orphan.contentId).isEqualTo(firstId)
        assertThat(orphan.catalogMissingSince).isNotNull()

        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101), channel(102)))
        val readdedId = channelId(101)
        assertThat(readdedId).isNotEqualTo(firstId)
        val rebound = favorites().single()
        assertThat(rebound.contentId).isEqualTo(readdedId)
        assertThat(rebound.position).isEqualTo(3)
        assertThat(rebound.catalogMissingSince).isNull()
    }

    @Test
    fun `movie history is rebound by the movie replace path`() = runBlocking<Unit> {
        store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(500)))
        val firstId = db.movieDao().getByProviderSync(PROVIDER).single().id
        db.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = firstId, contentType = ContentType.MOVIE, providerId = PROVIDER,
                title = "Film", resumePositionMs = 777L, lastWatchedAt = 10L
            )
        )

        store.replaceMovieCatalog(PROVIDER, null, emptySequence())
        store.replaceMovieCatalog(PROVIDER, null, sequenceOf(movie(500)))

        val readded = db.movieDao().getByProviderSync(PROVIDER).single()
        assertThat(readded.id).isNotEqualTo(firstId)
        assertThat(db.playbackHistoryDao().getAllSync().single().contentId).isEqualTo(readded.id)
        assertThat(readded.watchProgress).isEqualTo(777L)
    }

    @Test
    fun `a title that moves into a locked category is locked by the next sync`() = runBlocking<Unit> {
        val categories = listOf(
            category(1, ContentType.LIVE), category(2, ContentType.LIVE),
            category(1, ContentType.MOVIE), category(2, ContentType.MOVIE),
            category(1, ContentType.SERIES), category(2, ContentType.SERIES)
        )
        suspend fun sync(categoryId: Long, batched: Boolean) {
            val target = applyStore(batched)
            target.replaceLiveCatalog(
                PROVIDER, categories.filter { it.type == ContentType.LIVE },
                listOf(channel(101).copy(categoryId = categoryId))
            )
            target.replaceMovieCatalog(
                PROVIDER, categories.filter { it.type == ContentType.MOVIE },
                sequenceOf(movie(500).copy(categoryId = categoryId))
            )
            target.replaceSeriesCatalog(
                PROVIDER, categories.filter { it.type == ContentType.SERIES },
                sequenceOf(SeriesEntity(name = "Show", seriesId = 900, categoryId = categoryId, providerId = PROVIDER))
            )
        }

        listOf(false, true).forEach { batched ->
            db.channelDao().clearItemProtectionByProvider(PROVIDER)
            db.movieDao().clearItemProtectionByProvider(PROVIDER)
            db.seriesDao().clearItemProtectionByProvider(PROVIDER)
            sync(categoryId = 1, batched = batched)
            listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES).forEach { type ->
                db.categoryDao().updateProtectionStatus(PROVIDER, 2, type.name, true)
            }

            sync(categoryId = 2, batched = batched)

            assertThat(db.channelDao().getByProviderSync(PROVIDER).single().isUserProtected).isTrue()
            assertThat(db.movieDao().getByProviderSync(PROVIDER).single().isUserProtected).isTrue()
            assertThat(db.seriesDao().getByProviderSync(PROVIDER).single().isUserProtected).isTrue()
        }
    }

    @Test
    fun `a shorter category list keeps the locked categories and drops the others`() = runBlocking<Unit> {
        val all = listOf(1L, 2L, 3L).map { category(it, ContentType.MOVIE) }
        store.replaceCategories(PROVIDER, ContentType.MOVIE.name, all)
        db.categoryDao().updateProtectionStatus(PROVIDER, 2, ContentType.MOVIE.name, true)

        store.replaceCategories(PROVIDER, ContentType.MOVIE.name, all.take(1))
        store.replaceCategories(PROVIDER, ContentType.MOVIE.name, all)

        val stored = db.categoryDao().getByProviderAndTypeSync(PROVIDER, ContentType.MOVIE.name)
        assertThat(stored.filter { it.isUserProtected }.map { it.categoryId }).containsExactly(2L)

        store.replaceCategories(PROVIDER, ContentType.MOVIE.name, all.take(1))

        assertThat(
            db.categoryDao().getByProviderAndTypeSync(PROVIDER, ContentType.MOVIE.name).map { it.categoryId }
        ).containsExactly(1L, 2L)
    }

    private fun applyStore(batched: Boolean) = SyncCatalogStore(
        db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
        db.catalogSyncDao(), db.tmdbIdentityDao(), RoomDatabaseTransactionRunner(db),
        batchedApply = batched
    )

    private fun category(categoryId: Long, type: ContentType) = CategoryEntity(
        categoryId = categoryId,
        name = "Category $categoryId",
        type = type,
        providerId = PROVIDER
    )

    private suspend fun channelId(streamId: Long): Long =
        db.channelDao().getByProviderSync(PROVIDER).single { it.streamId == streamId }.id

    private suspend fun favorites(): List<FavoriteEntity> =
        db.favoriteDao().getAllByType(PROVIDER, ContentType.LIVE.name).first()

    private fun channel(streamId: Long) = ChannelEntity(
        name = "Channel $streamId",
        streamId = streamId,
        streamUrl = "http://fixture.invalid/live/$streamId.ts",
        providerId = PROVIDER
    )

    private fun movie(streamId: Long) = MovieEntity(
        name = "Film $streamId",
        streamId = streamId,
        streamUrl = "http://fixture.invalid/movie/$streamId.mp4",
        providerId = PROVIDER
    )

    private companion object {
        const val PROVIDER = 1L
    }
}
