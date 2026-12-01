package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.M3uClassificationDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.M3uClassificationOverrideEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.PlaybackQualityPreferenceEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SyncMetadataEntity
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.data.repository.SyncMetadataRepositoryImpl
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SyncMetadata
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** One-time in-place M3U identity v1 -> v2 re-key (docs/review/PLAN-stable-content-identity.md 5). */
@RunWith(RobolectricTestRunner::class)
class M3uIdentityRekeyTest {
    private lateinit var db: StreamVaultDatabase

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = P, name = "Playlist", type = ProviderType.M3U))
        db.syncMetadataDao().insertOrUpdate(SyncMetadataEntity(providerId = P, liveCount = 9))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `v1 rows move to v2 in place and every stored key follows`() = runBlocking<Unit> {
        val newsUrl = "http://cdn.example.com/live/news.ts?token=abc&expires=1767225600"
        val news = insertChannel("News", newsUrl)
        val newsV1 = v1(null, newsUrl, "News")
        val newsV2 = M3uSourceIdentity.stableLongIdOf(P, null, newsUrl)
        assertThat(news.streamId).isEqualTo(newsV1)
        assertThat(newsV2).isNotEqualTo(newsV1)
        db.favoriteDao().insert(FavoriteEntity(providerId = P, contentId = news.id, contentType = ContentType.LIVE, remoteContentId = "$newsV1"))
        db.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(contentId = news.id, contentType = ContentType.LIVE, providerId = P, title = "News", remoteContentId = "$newsV1")
        )
        db.channelPreferenceDao().upsert(ChannelPreferenceEntity(providerId = P, channelId = news.id, aspectRatio = "16:9"))
        quality("live_remote_channel", "$newsV1")

        val tvgUrl = "https://cdn.example.com:443/live/bbc.m3u8?exp=1767225600&b=2&a=1"
        val tvg = insertChannel("BBC One", tvgUrl, epg = "bbc.uk")

        val filmUrl = "http://cdn.example.com/vod/film.mp4?st=x1&e=1767225600"
        val film = insertMovie("Film", filmUrl, v1(null, filmUrl, "Film"))
        db.favoriteDao().insert(FavoriteEntity(providerId = P, contentId = film.id, contentType = ContentType.MOVIE, remoteContentId = "${film.streamId}"))
        quality("movie", "${film.streamId}")

        val result = rekeyer().rekeyIfNeeded(P)!!

        assertThat(result.channelsRekeyed).isEqualTo(2)
        assertThat(result.moviesRekeyed).isEqualTo(1)
        assertThat(channelRow(news.id).streamId).isEqualTo(newsV2)
        assertThat(channelRow(tvg.id).streamId).isEqualTo(M3uSourceIdentity.stableLongIdOf(P, "bbc.uk", tvgUrl))
        assertThat(movieRow(film.id).streamId).isEqualTo(M3uSourceIdentity.stableLongIdOf(P, null, filmUrl))
        assertThat(scalar("SELECT remote_content_id FROM favorites WHERE content_type = 'LIVE'")).isEqualTo("$newsV2")
        assertThat(scalar("SELECT remote_content_id FROM playback_history")).isEqualTo("$newsV2")
        assertThat(scalar("SELECT remote_content_id FROM channel_preferences")).isEqualTo("$newsV2")
        assertThat(scalar("SELECT remote_content_id FROM favorites WHERE content_type = 'MOVIE'"))
            .isEqualTo("${movieRow(film.id).streamId}")
        assertThat(db.playbackQualityPreferenceDao().getAllSync().map { it.scopeType to it.scopeKey }).containsExactly(
            "live_remote_channel" to "$newsV2",
            "movie" to "${movieRow(film.id).streamId}"
        )
        assertThat(db.syncMetadataDao().getSync(P)!!.m3uIdentityVersion).isEqualTo(2)
        assertThat(db.syncMetadataDao().getSync(P)!!.liveCount).isEqualTo(9)
        // Done once: the next import does not re-key again.
        assertThat(rekeyer().rekeyIfNeeded(P)).isNull()
    }

    @Test
    fun `pinned rows keep their id, their override gets the v2 source key, group copies follow the base`() = runBlocking<Unit> {
        val pinnedUrl = "http://cdn.example.com/live/pinned.ts"
        val pinned = insertChannel("Pinned", pinnedUrl)
        val legacyKey = M3uSourceIdentity.legacySourceKey(P, null, pinnedUrl, "Pinned")
        db.m3uClassificationDao().upsertOverride(
            M3uClassificationOverrideEntity(providerId = P, sourceKey = legacyKey, streamId = pinned.streamId, targetType = "LIVE")
        )
        val pinnedCopy = insertChannel("Pinned", pinnedUrl, categoryId = 2L,
            streamId = M3uSourceIdentity.groupCopyStreamId(P, pinned.streamId, 2L))

        val baseUrl = "http://cdn.example.com/live/sport.ts?token=1"
        val base = insertChannel("Sport", baseUrl, categoryId = 1L)
        val copy = insertChannel("Sport", baseUrl, categoryId = 2L,
            streamId = M3uSourceIdentity.groupCopyStreamId(P, base.streamId, 2L))

        val tvgMovieUrl = "http://cdn.example.com/vod/tvg.mp4"
        val tvgMovie = insertMovie("Tvg film", tvgMovieUrl, v1("tvg-film", tvgMovieUrl, "Tvg film"))

        val result = rekeyer().rekeyIfNeeded(P)!!

        assertThat(channelRow(pinned.id).streamId).isEqualTo(pinned.streamId)
        assertThat(channelRow(pinnedCopy.id).streamId).isEqualTo(pinnedCopy.streamId)
        val override = db.m3uClassificationDao().getOverrides(P).single()
        assertThat(override.sourceKey).isEqualTo(M3uSourceIdentity.sourceKeyOf(P, null, pinnedUrl))
        assertThat(override.streamId).isEqualTo(pinned.streamId)

        val baseV2 = M3uSourceIdentity.stableLongIdOf(P, null, baseUrl)
        assertThat(channelRow(base.id).streamId).isEqualTo(baseV2)
        assertThat(channelRow(copy.id).streamId).isEqualTo(M3uSourceIdentity.groupCopyStreamId(P, baseV2, 2L))
        // A movie that had a tvg-id cannot recompute its v1 id: left for the binder's URL fallback.
        assertThat(movieRow(tvgMovie.id).streamId).isEqualTo(tvgMovie.streamId)
        assertThat(result.skippedPinned).isEqualTo(2)
        assertThat(result.skippedUnrecognised).isEqualTo(1)
        assertThat(result.overridesRewritten).isEqualTo(1)
    }

    @Test
    fun `a v2 collision leaves the second row on its v1 id`() = runBlocking<Unit> {
        val url = "http://cdn.example.com/live/same.ts"
        val first = insertChannel("Same A", url)
        val second = insertChannel("Same B", url)

        val result = rekeyer().rekeyIfNeeded(P)!!

        val v2 = M3uSourceIdentity.stableLongIdOf(P, null, url)
        assertThat(channelRow(first.id).streamId).isEqualTo(v2)
        assertThat(channelRow(second.id).streamId).isEqualTo(second.streamId)
        assertThat(result.collisions).isEqualTo(1)
        assertThat(db.syncMetadataDao().getSync(P)!!.m3uIdentityVersion).isEqualTo(2)
    }

    @Test
    fun `a failure rolls everything back and keeps version 1`() = runBlocking<Unit> {
        val url = "http://cdn.example.com/live/news.ts?token=abc"
        val news = insertChannel("News", url)
        db.favoriteDao().insert(FavoriteEntity(providerId = P, contentId = news.id, contentType = ContentType.LIVE, remoteContentId = "${news.streamId}"))
        insertMovie("Film", "http://cdn.example.com/vod/film.mp4", v1(null, "http://cdn.example.com/vod/film.mp4", "Film"))
        val real = db.m3uClassificationDao()
        val failing = object : M3uClassificationDao by real {
            override suspend fun rekeyMovieStreamId(rowId: Long, streamId: Long): Int = error("disk full")
        }

        val failure = runCatching {
            M3uIdentityRekeyer(failing, RoomDatabaseTransactionRunner(db)).rekeyIfNeeded(P)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IllegalStateException::class.java)

        assertThat(channelRow(news.id).streamId).isEqualTo(news.streamId)
        assertThat(scalar("SELECT remote_content_id FROM favorites")).isEqualTo("${news.streamId}")
        assertThat(db.syncMetadataDao().getSync(P)!!.m3uIdentityVersion).isEqualTo(1)
    }

    @Test
    fun `a provider without sync metadata gets a version 2 row`() = runBlocking<Unit> {
        db.syncMetadataDao().delete(P)

        rekeyer().rekeyIfNeeded(P)

        assertThat(db.syncMetadataDao().getSync(P)!!.m3uIdentityVersion).isEqualTo(2)
    }

    @Test
    fun `metadata writes keep the stored identity version`() = runBlocking<Unit> {
        rekeyer().rekeyIfNeeded(P)
        val repository = SyncMetadataRepositoryImpl(db.syncMetadataDao())

        repository.updateMetadata(SyncMetadata(providerId = P, liveCount = 3))
        val reread = repository.getMetadata(P)!!
        repository.updateMetadata(reread.copy(movieCount = 4))
        db.syncMetadataDao().insertOrUpdate(SyncMetadataEntity(providerId = P))

        val stored = db.syncMetadataDao().getSync(P)!!
        assertThat(stored.m3uIdentityVersion).isEqualTo(2)
        assertThat(rekeyer().rekeyIfNeeded(P)).isNull()
    }

    private fun rekeyer() = M3uIdentityRekeyer(db.m3uClassificationDao(), RoomDatabaseTransactionRunner(db), pageSize = 2)

    private fun v1(externalId: String?, url: String, name: String): Long =
        M3uSourceIdentity.legacyStableLongId(P, externalId, url, name)

    private suspend fun insertChannel(
        name: String,
        url: String,
        epg: String? = null,
        categoryId: Long? = null,
        streamId: Long = v1(epg, url, name)
    ): ChannelEntity {
        val entity = ChannelEntity(
            streamId = streamId, name = name, streamUrl = url, epgChannelId = epg,
            categoryId = categoryId, providerId = P
        )
        return entity.copy(id = db.channelDao().insert(entity))
    }

    private suspend fun insertMovie(name: String, url: String, streamId: Long): MovieEntity {
        val entity = MovieEntity(streamId = streamId, name = name, streamUrl = url, providerId = P)
        return entity.copy(id = db.movieDao().insert(entity))
    }

    private suspend fun quality(type: String, key: String) = db.playbackQualityPreferenceDao().upsert(
        PlaybackQualityPreferenceEntity(
            providerId = P, scopeType = type, scopeKey = key, heightOverride = "CAP",
            maxVideoHeight = 720, bitrateOverride = "AUTO", maxVideoBitrateBps = null
        )
    )

    private suspend fun channelRow(id: Long): ChannelEntity = db.channelDao().getByProviderSync(P).single { it.id == id }

    private suspend fun movieRow(id: Long): MovieEntity = db.movieDao().getByProviderSync(P).single { it.id == id }

    private fun scalar(sql: String): String? = db.openHelper.readableDatabase.query(sql).use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

    private companion object {
        const val P = 7L
    }
}
