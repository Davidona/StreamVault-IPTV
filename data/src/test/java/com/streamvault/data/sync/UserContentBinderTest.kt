package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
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

@RunWith(RobolectricTestRunner::class)
class UserContentBinderTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var binder: UserContentBinder
    private var now = 1_000_000L

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.XTREAM_CODES))
        binder = UserContentBinder(db.userContentBindingDao()) { now }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `channel deleted and re-added with a new row id keeps favorites with group and position`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 101, name = "News")
        val groupId = db.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = PROVIDER, name = "Mine", contentType = ContentType.LIVE)
        )
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE, position = 4))
        db.favoriteDao().insert(
            FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE, position = 2, groupId = groupId)
        )

        db.channelDao().deleteById(oldId)
        binder.bindLive(PROVIDER)
        assertThat(liveFavorites().map { it.catalogMissingSince }).containsExactly(now, now)

        now += 60_000L
        val newId = insertChannel(streamId = 101, name = "News HD")
        assertThat(newId).isNotEqualTo(oldId)
        val counts = binder.bindLive(PROVIDER)

        assertThat(counts.rebound).isEqualTo(2)
        val favorites = liveFavorites().sortedBy { it.position }
        assertThat(favorites.map { it.contentId }).containsExactly(newId, newId)
        assertThat(favorites.map { it.groupId }).containsExactly(groupId, null).inOrder()
        assertThat(favorites.map { it.position }).containsExactly(2, 4).inOrder()
        assertThat(favorites.map { it.catalogMissingSince }).containsExactly(null, null)
        assertThat(favorites.map { it.matchTitle }).containsExactly("News HD", "News HD")
    }

    @Test
    fun `orphan favorite is dropped when the item was favorited again after re-add`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 7)
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE, position = 1))
        db.channelDao().deleteById(oldId)
        val newId = insertChannel(streamId = 7)
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = newId, contentType = ContentType.LIVE, position = 9))

        val counts = binder.bindLive(PROVIDER)

        assertThat(counts.droppedDuplicates).isEqualTo(1)
        val favorites = liveFavorites()
        assertThat(favorites.map { it.contentId to it.position }).containsExactly(newId to 9)
    }

    @Test
    fun `movie history is rebound and denormalised progress restored`() = runBlocking<Unit> {
        val oldId = db.movieDao().insert(MovieEntity(name = "Film", streamId = 500, providerId = PROVIDER))
        db.playbackHistoryDao().insertOrUpdate(
            history(oldId, ContentType.MOVIE, resume = 1_234L, lastWatched = 50L, watchCount = 2)
        )
        db.movieDao().deleteById(oldId)
        val newId = db.movieDao().insert(MovieEntity(name = "Film", streamId = 500, providerId = PROVIDER))

        binder.bindMovies(PROVIDER)

        val row = db.playbackHistoryDao().getAllSync().single()
        assertThat(row.contentId).isEqualTo(newId)
        assertThat(row.remoteContentId).isEqualTo("500")
        assertThat(row.catalogMissingSince).isNull()
        val movie = requireNotNull(db.movieDao().getById(newId))
        assertThat(movie.watchProgress).isEqualTo(1_234L)
        assertThat(movie.watchCount).isEqualTo(2)
        assertThat(movie.lastWatchedAt).isEqualTo(50L)
    }

    @Test
    fun `colliding history rows merge into the bound row`() = runBlocking<Unit> {
        val oldId = db.movieDao().insert(MovieEntity(name = "Film", streamId = 600, providerId = PROVIDER))
        db.playbackHistoryDao().insertOrUpdate(
            history(oldId, ContentType.MOVIE, resume = 5_000L, lastWatched = 2_000L, watchCount = 3, total = 9_000L)
        )
        db.movieDao().deleteById(oldId)
        val newId = db.movieDao().insert(MovieEntity(name = "Film", streamId = 600, providerId = PROVIDER))
        // Watched once more after the re-add, but earlier in wall time than the orphan's last watch.
        db.playbackHistoryDao().insertOrUpdate(
            history(newId, ContentType.MOVIE, resume = 100L, lastWatched = 1_000L, watchCount = 1, total = 9_000L)
        )

        val counts = binder.bindMovies(PROVIDER)

        assertThat(counts.merged).isEqualTo(1)
        val row = db.playbackHistoryDao().getAllSync().single()
        assertThat(row.contentId).isEqualTo(newId)
        assertThat(row.lastWatchedAt).isEqualTo(2_000L)
        assertThat(row.watchCount).isEqualTo(3)
        assertThat(row.resumePositionMs).isEqualTo(5_000L)
        assertThat(requireNotNull(db.movieDao().getById(newId)).watchProgress).isEqualTo(5_000L)
    }

    @Test
    fun `newer bound history keeps its own resume position on merge`() = runBlocking<Unit> {
        val oldId = db.movieDao().insert(MovieEntity(name = "Film", streamId = 601, providerId = PROVIDER))
        db.playbackHistoryDao().insertOrUpdate(history(oldId, ContentType.MOVIE, resume = 5_000L, lastWatched = 1_000L, watchCount = 4))
        db.movieDao().deleteById(oldId)
        val newId = db.movieDao().insert(MovieEntity(name = "Film", streamId = 601, providerId = PROVIDER))
        db.playbackHistoryDao().insertOrUpdate(history(newId, ContentType.MOVIE, resume = 70L, lastWatched = 3_000L, watchCount = 1))

        binder.bindMovies(PROVIDER)

        val row = db.playbackHistoryDao().getAllSync().single()
        assertThat(row.resumePositionMs).isEqualTo(70L)
        assertThat(row.lastWatchedAt).isEqualTo(3_000L)
        assertThat(row.watchCount).isEqualTo(4)
    }

    @Test
    fun `episode history follows series delete and re-add, then binds after replaceAll`() = runBlocking<Unit> {
        val oldSeriesId = db.seriesDao().insert(SeriesEntity(name = "Show", seriesId = 77, providerId = PROVIDER))
        val oldEpisodeId = db.episodeDao().insert(episode(oldSeriesId, episodeId = 9_001))
        db.playbackHistoryDao().insertOrUpdate(
            history(oldEpisodeId, ContentType.SERIES_EPISODE, resume = 42_000L, lastWatched = 10L, seriesId = oldSeriesId)
        )
        assertThat(db.playbackHistoryDao().getAllSync().single().parentRemoteContentId).isEqualTo("77")

        db.seriesDao().deleteById(oldSeriesId) // cascades to the episodes
        val newSeriesId = db.seriesDao().insert(SeriesEntity(name = "Show", seriesId = 77, providerId = PROVIDER))
        binder.bindSeries(PROVIDER)

        val pending = db.playbackHistoryDao().getAllSync().single()
        assertThat(pending.seriesId).isEqualTo(newSeriesId)
        assertThat(pending.contentId).isEqualTo(oldEpisodeId)
        assertThat(pending.catalogMissingSince).isEqualTo(now)

        db.episodeDao().replaceAll(newSeriesId, PROVIDER, listOf(episode(newSeriesId, episodeId = 9_001)))

        val bound = db.playbackHistoryDao().getAllSync().single()
        val newEpisode = db.episodeDao().getBySeriesSync(newSeriesId).single()
        assertThat(bound.contentId).isEqualTo(newEpisode.id)
        assertThat(bound.seriesId).isEqualTo(newSeriesId)
        assertThat(bound.catalogMissingSince).isNull()
        assertThat(newEpisode.watchProgress).isEqualTo(42_000L)
    }

    @Test
    fun `series favorite keyed by provider series id rebinds`() = runBlocking<Unit> {
        val oldId = db.seriesDao().insert(
            SeriesEntity(name = "Guid show", seriesId = 111, providerSeriesId = "guid-abc", providerId = PROVIDER)
        )
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.SERIES))
        db.seriesDao().deleteById(oldId)
        val newId = db.seriesDao().insert(
            SeriesEntity(name = "Guid show", seriesId = 222, providerSeriesId = "guid-abc", providerId = PROVIDER)
        )

        binder.bindSeries(PROVIDER)

        val favorite = db.favoriteDao().getAllByType(PROVIDER, ContentType.SERIES.name).first().single()
        assertThat(favorite.contentId).isEqualTo(newId)
        assertThat(favorite.remoteContentId).isEqualTo("guid-abc")
    }

    @Test
    fun `channel preference survives delete and re-add`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 300)
        db.channelPreferenceDao().setAspectRatio(oldId, "16:9")
        db.channelDao().deleteById(oldId)
        binder.bindLive(PROVIDER)
        assertThat(db.channelPreferenceDao().getAllSync().single().catalogMissingSince).isEqualTo(now)

        val newId = insertChannel(streamId = 300)
        binder.bindLive(PROVIDER)

        val preference = db.channelPreferenceDao().getAllSync().single()
        assertThat(preference.channelId).isEqualTo(newId)
        assertThat(preference.aspectRatio).isEqualTo("16:9")
        assertThat(preference.catalogMissingSince).isNull()
    }

    @Test
    fun `channel preference collision keeps the newer row`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 301)
        db.channelPreferenceDao().upsert(pref(oldId, aspect = "4:3", updatedAt = 100L))
        val otherOldId = insertChannel(streamId = 302)
        db.channelPreferenceDao().upsert(pref(otherOldId, aspect = "orphan-newer", updatedAt = 900L))
        db.channelDao().deleteById(oldId)
        db.channelDao().deleteById(otherOldId)
        val newId = insertChannel(streamId = 301)
        val otherNewId = insertChannel(streamId = 302)
        db.channelPreferenceDao().upsert(pref(newId, aspect = "bound-newer", updatedAt = 500L))
        db.channelPreferenceDao().upsert(pref(otherNewId, aspect = "bound-older", updatedAt = 200L))

        binder.bindLive(PROVIDER)

        val byChannel = db.channelPreferenceDao().getAllSync().associate { it.channelId to it.aspectRatio }
        assertThat(byChannel).containsExactly(newId, "bound-newer", otherNewId, "orphan-newer")
    }

    @Test
    fun `still missing rows keep their first stamp and recent lists hide them`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 900)
        db.playbackHistoryDao().insertOrUpdate(history(oldId, ContentType.LIVE, lastWatched = 5L))
        db.channelDao().deleteById(oldId)
        binder.bindLive(PROVIDER)
        val firstStamp = now
        now += 1_000L
        binder.bindLive(PROVIDER)

        val row = db.playbackHistoryDao().getAllSync().single()
        assertThat(row.catalogMissingSince).isEqualTo(firstStamp)
        assertThat(db.playbackHistoryDao().getRecentlyWatchedByProvider(PROVIDER).first()).isEmpty()
        assertThat(db.playbackHistoryDao().getRecentlyWatched().first()).isEmpty()
    }

    // ── Fallback rebind (renumbered items) ──────────────────────────────────────────

    @Test
    fun `renumbered channel with the same name rebinds by title`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 101, name = "Sky  Néws")
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE, position = 3))
        db.channelPreferenceDao().setAspectRatio(oldId, "21:9")

        val floor = binder.captureLiveFloor(PROVIDER)
        db.channelDao().deleteById(oldId)
        val newId = insertChannel(streamId = 5_101, name = "sky news")
        val counts = binder.bindLive(PROVIDER, floor)

        assertThat(counts.fallbackRebound).isEqualTo(2)
        val favorite = liveFavorites().single()
        assertThat(favorite.contentId).isEqualTo(newId)
        assertThat(favorite.position).isEqualTo(3)
        assertThat(favorite.remoteContentId).isEqualTo("5101")
        assertThat(favorite.catalogMissingSince).isNull()
        val preference = db.channelPreferenceDao().getAllSync().single()
        assertThat(preference.channelId).isEqualTo(newId)
        assertThat(preference.remoteContentId).isEqualTo("5101")
    }

    @Test
    fun `same URL with a new token rebinds by URL key`() = runBlocking<Unit> {
        val oldId = insertChannel(
            streamId = 201, name = "Old name", url = "http://cdn.test/live/a.m3u8?token=aaa&q=1"
        )
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE))

        val floor = binder.captureLiveFloor(PROVIDER)
        db.channelDao().deleteById(oldId)
        val newId = insertChannel(streamId = 202, name = "Renamed", url = "HTTP://CDN.test:80/live/a.m3u8?q=1&token=bbb")
        insertChannel(streamId = 203, name = "Renamed", url = "http://cdn.test/live/b.m3u8?token=bbb")
        binder.bindLive(PROVIDER, floor)

        val favorite = liveFavorites().single()
        assertThat(favorite.contentId).isEqualTo(newId)
        assertThat(favorite.matchUrl).isEqualTo("HTTP://CDN.test:80/live/a.m3u8?q=1&token=bbb")
    }

    @Test
    fun `renumbered movie rebinds by TMDB id and restores progress`() = runBlocking<Unit> {
        val oldId = db.movieDao().insert(MovieEntity(name = "Film (2020)", streamId = 500, tmdbId = 42L, providerId = PROVIDER))
        db.playbackHistoryDao().insertOrUpdate(history(oldId, ContentType.MOVIE, resume = 7_000L, lastWatched = 9L, watchCount = 2))

        val floor = binder.captureMoviesFloor(PROVIDER)
        db.movieDao().deleteById(oldId)
        db.movieDao().insert(MovieEntity(name = "Other", streamId = 901, tmdbId = 43L, providerId = PROVIDER))
        val newId = db.movieDao().insert(MovieEntity(name = "Film [4K]", streamId = 900, tmdbId = 42L, providerId = PROVIDER))
        val counts = binder.bindMovies(PROVIDER, floor)

        assertThat(counts.fallbackRebound).isEqualTo(1)
        val row = db.playbackHistoryDao().getAllSync().single()
        assertThat(row.contentId).isEqualTo(newId)
        assertThat(row.remoteContentId).isEqualTo("900")
        assertThat(row.catalogMissingSince).isNull()
        assertThat(requireNotNull(db.movieDao().getById(newId)).watchProgress).isEqualTo(7_000L)
    }

    @Test
    fun `episode history follows a renumbered series and rebinds by season and episode`() = runBlocking<Unit> {
        val oldSeriesId = db.seriesDao().insert(SeriesEntity(name = "Show", seriesId = 77, providerId = PROVIDER))
        val oldEpisodeId = db.episodeDao().insert(episode(oldSeriesId, episodeId = 9_001))
        db.playbackHistoryDao().insertOrUpdate(
            history(oldEpisodeId, ContentType.SERIES_EPISODE, resume = 42_000L, lastWatched = 10L, seriesId = oldSeriesId)
                .copy(seasonNumber = 1, episodeNumber = 1)
        )

        val floor = binder.captureSeriesFloor(PROVIDER)
        db.seriesDao().deleteById(oldSeriesId) // cascades to the episodes
        val newSeriesId = db.seriesDao().insert(SeriesEntity(name = "Show", seriesId = 88, providerId = PROVIDER))
        binder.bindSeries(PROVIDER, floor)

        val pending = db.playbackHistoryDao().getAllSync().single()
        assertThat(pending.seriesId).isEqualTo(newSeriesId)
        assertThat(pending.parentRemoteContentId).isEqualTo("88")

        // Episode ids were renumbered too; replaceAll captures its own floor.
        db.episodeDao().replaceAll(
            newSeriesId,
            PROVIDER,
            listOf(episode(newSeriesId, episodeId = 9_555), episode(newSeriesId, episodeId = 9_556, number = 2))
        )

        val bound = db.playbackHistoryDao().getAllSync().single()
        val newEpisode = db.episodeDao().getBySeriesSync(newSeriesId).single { it.episodeId == 9_555L }
        assertThat(bound.contentId).isEqualTo(newEpisode.id)
        assertThat(bound.remoteContentId).isEqualTo("9555")
        assertThat(bound.catalogMissingSince).isNull()
        assertThat(newEpisode.watchProgress).isEqualTo(42_000L)
    }

    @Test
    fun `two new candidates with the same title leave the row orphaned`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 300, name = "News")
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE))

        val floor = binder.captureLiveFloor(PROVIDER)
        db.channelDao().deleteById(oldId)
        insertChannel(streamId = 301, name = "News")
        insertChannel(streamId = 302, name = "NEWS")
        val counts = binder.bindLive(PROVIDER, floor)

        assertThat(counts.fallbackRebound).isEqualTo(0)
        val favorite = liveFavorites().single()
        assertThat(favorite.contentId).isEqualTo(oldId)
        assertThat(favorite.catalogMissingSince).isEqualTo(now)
    }

    @Test
    fun `a candidate below the floor is never used`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 400, name = "Sports")
        insertChannel(streamId = 401, name = "Sports") // already there before the write
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE))

        val floor = binder.captureLiveFloor(PROVIDER)
        db.channelDao().deleteById(oldId)
        binder.bindLive(PROVIDER, floor)

        val favorite = liveFavorites().single()
        assertThat(favorite.contentId).isEqualTo(oldId)
        assertThat(favorite.catalogMissingSince).isEqualTo(now)
    }

    @Test
    fun `a candidate already claimed in the same partition is not reused`() = runBlocking<Unit> {
        val oldId = insertChannel(streamId = 500, name = "Movies 24")
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = oldId, contentType = ContentType.LIVE, position = 1))

        val floor = binder.captureLiveFloor(PROVIDER)
        db.channelDao().deleteById(oldId)
        val newId = insertChannel(streamId = 501, name = "Movies 24")
        db.favoriteDao().insert(FavoriteEntity(providerId = PROVIDER, contentId = newId, contentType = ContentType.LIVE, position = 7))
        binder.bindLive(PROVIDER, floor)

        val byPosition = liveFavorites().associateBy { it.position }
        assertThat(byPosition.getValue(1).contentId).isEqualTo(oldId)
        assertThat(byPosition.getValue(1).catalogMissingSince).isEqualTo(now)
        assertThat(byPosition.getValue(7).contentId).isEqualTo(newId)
    }

    private suspend fun insertChannel(streamId: Long, name: String = "Channel $streamId", url: String = ""): Long =
        db.channelDao().insert(ChannelEntity(name = name, streamId = streamId, providerId = PROVIDER, streamUrl = url))

    private suspend fun liveFavorites(): List<FavoriteEntity> =
        db.favoriteDao().getAllByType(PROVIDER, ContentType.LIVE.name).first()

    private fun episode(seriesId: Long, episodeId: Long, number: Int = 1) = EpisodeEntity(
        title = "Episode",
        episodeId = episodeId,
        episodeNumber = number,
        seasonNumber = 1,
        seriesId = seriesId,
        providerId = PROVIDER
    )

    private fun pref(channelId: Long, aspect: String, updatedAt: Long) = ChannelPreferenceEntity(
        providerId = PROVIDER,
        channelId = channelId,
        aspectRatio = aspect,
        updatedAt = updatedAt
    )

    private fun history(
        contentId: Long,
        type: ContentType,
        resume: Long = 0L,
        lastWatched: Long,
        watchCount: Int = 1,
        total: Long = 0L,
        seriesId: Long? = null
    ) = PlaybackHistoryEntity(
        contentId = contentId,
        contentType = type,
        providerId = PROVIDER,
        title = "Item",
        streamUrl = "http://fixture.invalid/$contentId",
        resumePositionMs = resume,
        totalDurationMs = total,
        lastWatchedAt = lastWatched,
        watchCount = watchCount,
        seriesId = seriesId
    )

    private companion object {
        const val PROVIDER = 1L
    }
}
