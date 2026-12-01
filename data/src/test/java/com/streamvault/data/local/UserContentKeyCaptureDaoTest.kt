package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.mapper.toEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Stable-key capture on write (docs/review/PLAN-stable-content-identity.md, step 1). */
@RunWith(RobolectricTestRunner::class)
class UserContentKeyCaptureDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            database.providerDao().insert(
                ProviderEntity(id = PROVIDER, name = "Synthetic", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.org")
            )
            database.channelDao().insert(
                ChannelEntity(id = CHANNEL, streamId = 5001, name = "News", streamUrl = "http://h/live/5001.ts", providerId = PROVIDER)
            )
            database.movieDao().insert(
                MovieEntity(id = MOVIE, streamId = 6001, name = "Film", streamUrl = "http://h/movie/6001.mp4", providerId = PROVIDER)
            )
            database.seriesDao().insert(
                SeriesEntity(id = SERIES, seriesId = 71, providerSeriesId = "jf-guid", name = "Show", providerId = PROVIDER)
            )
            database.episodeDao().insert(
                EpisodeEntity(
                    id = EPISODE, episodeId = 9001, title = "Pilot", episodeNumber = 1, seasonNumber = 1,
                    streamUrl = "http://h/ep/9001.mkv", seriesId = SERIES, providerId = PROVIDER
                )
            )
        }
    }

    @After
    fun close() = database.close()

    @Test
    fun favoriteInsertCapturesKeyAndHintsFromTheCatalogRow() = runBlocking {
        val dao = database.favoriteDao()
        dao.insert(FavoriteEntity(providerId = PROVIDER, contentId = CHANNEL, contentType = ContentType.LIVE))
        dao.insert(FavoriteEntity(providerId = PROVIDER, contentId = SERIES, contentType = ContentType.SERIES, position = 1))

        val live = dao.get(PROVIDER, CHANNEL, "LIVE", null)!!
        assertThat(listOf(live.remoteContentId, live.parentRemoteContentId, live.matchTitle, live.matchUrl))
            .containsExactly("5001", null, "News", "http://h/live/5001.ts").inOrder()
        val series = dao.get(PROVIDER, SERIES, "SERIES", null)!!
        assertThat(listOf(series.remoteContentId, series.matchTitle, series.matchUrl))
            .containsExactly("jf-guid", "Show", null).inOrder()
        assertThat(live.toDomain().remoteContentId).isEqualTo("5001")
    }

    @Test
    fun favoriteReorderThroughTheDomainModelKeepsHintsOfAnOrphan() = runBlocking {
        val dao = database.favoriteDao()
        dao.insert(FavoriteEntity(providerId = PROVIDER, contentId = CHANNEL, contentType = ContentType.LIVE))
        database.channelDao().deleteById(CHANNEL)
        val stored = dao.get(PROVIDER, CHANNEL, "LIVE", null)!!

        dao.updateAll(listOf(stored.toDomain().copy(position = 5).toEntity()))

        val updated = dao.get(PROVIDER, CHANNEL, "LIVE", null)!!
        assertThat(updated.position).isEqualTo(5)
        assertThat(listOf(updated.remoteContentId, updated.matchTitle, updated.matchUrl))
            .containsExactly("5001", "News", "http://h/live/5001.ts").inOrder()
    }

    @Test
    fun favoriteMigrateContentRekeysFromTheNewItem() = runBlocking {
        val dao = database.favoriteDao()
        dao.insert(FavoriteEntity(providerId = PROVIDER, contentId = CHANNEL, contentType = ContentType.LIVE))

        dao.migrateContent(PROVIDER, CHANNEL, "LIVE", MOVIE, "MOVIE")

        val moved = dao.get(PROVIDER, MOVIE, "MOVIE", null)!!
        assertThat(listOf(moved.remoteContentId, moved.matchTitle, moved.matchUrl))
            .containsExactly("6001", "Film", "http://h/movie/6001.mp4").inOrder()
    }

    @Test
    fun historyInsertCapturesEpisodeAndParentKeys() = runBlocking {
        val dao = database.playbackHistoryDao()
        dao.insertOrUpdate(history(EPISODE, ContentType.SERIES_EPISODE, seriesId = SERIES))

        val stored = dao.get(EPISODE, "SERIES_EPISODE", PROVIDER)!!
        assertThat(stored.remoteContentId).isEqualTo("9001")
        assertThat(stored.parentRemoteContentId).isEqualTo("jf-guid")
        val domain = stored.toDomain()
        assertThat(domain.remoteContentId).isEqualTo("9001")
        assertThat(domain.remoteSeriesId).isEqualTo("jf-guid")
    }

    @Test
    fun replacingProgressSaveWithoutKeysDoesNotWipeTheStoredKeys() = runBlocking {
        val dao = database.playbackHistoryDao()
        dao.insertOrUpdate(history(EPISODE, ContentType.SERIES_EPISODE, seriesId = SERIES))
        // The item leaves the catalog, so the refresh cannot recompute the key any more.
        database.episodeDao().deleteById(EPISODE)
        database.seriesDao().deleteById(SERIES)

        // A progress save built by the player carries no keys and REPLACEs the row.
        dao.insertOrUpdate(history(EPISODE, ContentType.SERIES_EPISODE, seriesId = SERIES, resumePositionMs = 42_000L))

        val stored = dao.get(EPISODE, "SERIES_EPISODE", PROVIDER)!!
        assertThat(stored.resumePositionMs).isEqualTo(42_000L)
        assertThat(stored.remoteContentId).isEqualTo("9001")
        assertThat(stored.parentRemoteContentId).isEqualTo("jf-guid")
    }

    @Test
    fun historyMigrateContentRekeysFromTheNewItem() = runBlocking {
        val dao = database.playbackHistoryDao()
        dao.insertOrUpdate(history(CHANNEL, ContentType.LIVE))

        dao.migrateContent(CHANNEL, "LIVE", MOVIE, "MOVIE", PROVIDER)

        val moved = dao.get(MOVIE, "MOVIE", PROVIDER)!!
        assertThat(moved.remoteContentId).isEqualTo("6001")
        assertThat(moved.parentRemoteContentId).isNull()
    }

    @Test
    fun channelPreferenceWritesCaptureProviderAndKeyAndSurviveTheChannel() = runBlocking {
        val dao = database.channelPreferenceDao()
        dao.setAspectRatio(CHANNEL, "16:9")
        dao.setAudioVideoOffset(CHANNEL, 120)

        val stored = dao.getByChannelId(CHANNEL)!!
        assertThat(stored.providerId).isEqualTo(PROVIDER)
        assertThat(stored.remoteContentId).isEqualTo("5001")
        assertThat(stored.matchTitle).isEqualTo("News")
        assertThat(stored.aspectRatio).isEqualTo("16:9")
        assertThat(stored.audioVideoOffsetMs).isEqualTo(120)

        database.channelDao().deleteById(CHANNEL)
        // No cascade with the channel row any more; a REPLACE upsert keeps the stored key.
        dao.upsert(ChannelPreferenceEntity(providerId = PROVIDER, channelId = CHANNEL, aspectRatio = "4:3"))
        val orphan = dao.getByChannelId(CHANNEL)!!
        assertThat(orphan.aspectRatio).isEqualTo("4:3")
        assertThat(orphan.remoteContentId).isEqualTo("5001")

        dao.deleteByProvider(PROVIDER)
        assertThat(dao.getByChannelId(CHANNEL)).isNull()
    }

    @Test
    fun channelPreferenceForMissingChannelIsNotStored() = runBlocking {
        val dao = database.channelPreferenceDao()
        dao.setAspectRatio(channelId = 404L, aspectRatio = "16:9")
        assertThat(dao.getAllSync()).isEmpty()
    }

    private fun history(
        contentId: Long,
        type: ContentType,
        seriesId: Long? = null,
        resumePositionMs: Long = 1_000L
    ) = PlaybackHistoryEntity(
        contentId = contentId,
        contentType = type,
        providerId = PROVIDER,
        title = "Item $contentId",
        streamUrl = "http://h/$contentId",
        resumePositionMs = resumePositionMs,
        totalDurationMs = 100_000L,
        lastWatchedAt = 10L,
        seriesId = seriesId
    )

    private companion object {
        const val PROVIDER = 7L
        const val CHANNEL = 100L
        const val MOVIE = 200L
        const val SERIES = 300L
        const val EPISODE = 400L
    }
}
