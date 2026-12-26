package com.streamvault.data.local

import androidx.room.Room
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RecentLiveHistoryDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(id = PROVIDER, name = "Synthetic", type = ProviderType.M3U, serverUrl = "https://example.org")
            )
        }
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun newerMoviesDoNotPushChannelsOutOfTheLimit() = runBlocking {
        database.channelDao().insertAll((1L..3L).map { ChannelEntity(id = it, streamId = it, name = "Channel $it", providerId = PROVIDER) })
        database.movieDao().insertAll((1L..5L).map { MovieEntity(id = it, streamId = it, name = "Movie $it", providerId = PROVIDER) })
        (1L..3L).forEach { watch(ContentType.LIVE, it, at = it) }
        (1L..5L).forEach { watch(ContentType.MOVIE, it, at = 100 + it) }

        val recent = database.playbackHistoryDao().getRecentlyWatchedLiveByProvider(PROVIDER, 2).first()

        assertEquals(listOf(3L, 2L), recent.map { it.contentId })
    }

    private suspend fun watch(type: ContentType, contentId: Long, at: Long) {
        database.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(contentId = contentId, contentType = type, providerId = PROVIDER, lastWatchedAt = at)
        )
    }

    private companion object {
        const val PROVIDER = 1L
    }
}
