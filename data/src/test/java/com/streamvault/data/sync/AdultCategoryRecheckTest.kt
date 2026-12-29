package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.util.AdultContentNameClassifier
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AdultCategoryRecheckTest {
    private lateinit var database: StreamVaultDatabase
    private val preferences = mock<PreferencesRepository>()
    private var checkedVersion = 0

    @Before
    fun setUp() = runBlocking<Unit> {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        whenever(preferences.adultCategoryCheckVersion()).thenAnswer { checkedVersion }
        whenever(preferences.setAdultCategoryCheckVersion(any())).thenAnswer { checkedVersion = it.getArgument(0); Unit }
        whenever(preferences.useXtreamTextClassification).thenReturn(flowOf(true))
        database.providerDao().insert(provider(XTREAM, ProviderType.XTREAM_CODES))
        database.providerDao().insert(provider(PLAYLIST, ProviderType.M3U))
        database.categoryDao().insertAll(
            listOf(
                category(XTREAM, 1L, "Drama", ContentType.MOVIE),
                category(XTREAM, 2L, "Cum Swapping", ContentType.MOVIE),
                // The same number is another category for series.
                category(XTREAM, 2L, "Comedy", ContentType.SERIES),
                category(XTREAM, 3L, "Creampie", ContentType.SERIES),
                category(XTREAM, 4L, "Adult Swim", ContentType.LIVE),
                category(PLAYLIST, 5L, "Blowjobs", ContentType.LIVE),
                category(PLAYLIST, 6L, "News", ContentType.LIVE)
            )
        )
        database.movieDao().insertAll(
            listOf(movie(1L, XTREAM, 1L), movie(2L, XTREAM, 2L), movie(3L, PLAYLIST, 2L))
        )
        database.seriesDao().insertAll(
            listOf(
                SeriesEntity(id = 1L, seriesId = 1L, name = "Series 1", providerId = XTREAM, categoryId = 2L),
                SeriesEntity(id = 2L, seriesId = 2L, name = "Series 2", providerId = XTREAM, categoryId = 3L)
            )
        )
        database.channelDao().insertAll(
            listOf(channel(1L, XTREAM, 4L), channel(2L, PLAYLIST, 5L), channel(3L, PLAYLIST, 6L), channel(4L, PLAYLIST, 6L))
        )
        // Channel 4 is in News first, and in the adult group as well.
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO channel_category_memberships (channel_id, category_id, provider_id) VALUES (4, 5, $PLAYLIST)"
        )
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO xtream_content_index (provider_id, content_type, remote_id, name, category_id, rating, added_at, " +
                "remote_updated_at, is_adult, indexed_at, detail_hydrated_at, stale_state, sync_fingerprint) " +
                "VALUES ($XTREAM, 'MOVIE', '2', 'Movie 2', 2, 0, 0, 0, 0, 0, 0, 'ACTIVE', '')"
        )
    }

    @After
    fun tearDown() = database.close()

    private suspend fun recheck() = AdultCategoryRecheck(database, preferences).runIfNeeded()

    private fun marked(table: String, column: String = "id"): List<Long> =
        database.openHelper.readableDatabase.query("SELECT $column FROM $table WHERE is_adult = 1 ORDER BY $column").use {
            buildList { while (it.moveToNext()) add(it.getLong(0)) }
        }

    @Test
    fun `a missed category is marked with everything in it and nothing else`() = runBlocking<Unit> {
        recheck()

        assertThat(marked("categories", "category_id")).containsExactly(2L, 3L, 5L).inOrder()
        assertThat(marked("movies")).containsExactly(2L)
        assertThat(marked("series")).containsExactly(2L)
        assertThat(marked("channels")).containsExactly(2L, 4L).inOrder()
        assertThat(marked("xtream_content_index", "category_id")).containsExactly(2L)
        assertThat(checkedVersion).isEqualTo(AdultContentNameClassifier.VERSION)
    }

    @Test
    fun `names of an Xtream provider are left alone when the viewer turned that check off`() = runBlocking<Unit> {
        whenever(preferences.useXtreamTextClassification).thenReturn(flowOf(false))

        recheck()

        assertThat(marked("categories", "category_id")).containsExactly(5L)
        assertThat(marked("movies")).isEmpty()
    }

    @Test
    fun `it runs once for every version of the names`() = runBlocking<Unit> {
        checkedVersion = AdultContentNameClassifier.VERSION

        recheck()

        assertThat(marked("categories", "category_id")).isEmpty()
    }

    private fun provider(id: Long, type: ProviderType) =
        ProviderEntity(id = id, name = "Provider $id", type = type, serverUrl = "https://example.org/$id")

    private fun category(providerId: Long, categoryId: Long, name: String, type: ContentType) =
        CategoryEntity(categoryId = categoryId, name = name, type = type, providerId = providerId)

    private fun movie(id: Long, providerId: Long, categoryId: Long) =
        MovieEntity(id = id, streamId = id, name = "Movie $id", providerId = providerId, categoryId = categoryId)

    private fun channel(id: Long, providerId: Long, categoryId: Long) =
        ChannelEntity(id = id, streamId = id, name = "Channel $id", providerId = providerId, categoryId = categoryId)

    private companion object {
        const val XTREAM = 1L
        const val PLAYLIST = 2L
    }
}
