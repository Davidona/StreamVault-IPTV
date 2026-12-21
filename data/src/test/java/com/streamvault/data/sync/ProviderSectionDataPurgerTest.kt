package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.CategoryImportStageEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.ChannelImportStageEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieCategoryHydrationEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.MovieImportStageEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProgramEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.ProviderEpgSourceEntity
import com.streamvault.data.local.entity.SearchHistoryEntity
import com.streamvault.data.local.entity.SeriesCategoryHydrationEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.SeriesImportStageEntity
import com.streamvault.data.local.entity.StalkerLiveCategoryRetryEntity
import com.streamvault.data.local.entity.SyncMetadataEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
import com.streamvault.data.local.entity.VodCatalogEntryEntity
import com.streamvault.data.local.entity.VodCategoryHydrationEntity
import com.streamvault.data.local.entity.VodGroupIndexStateEntity
import com.streamvault.data.local.entity.VodGroupMemberEntity
import com.streamvault.data.local.entity.XtreamContentIndexEntity
import com.streamvault.data.local.entity.XtreamLiveOnboardingStateEntity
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

/** Purges per section on a seeded database: the section goes, everything else stays. */
@RunWith(RobolectricTestRunner::class)
class ProviderSectionDataPurgerTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var purger: ProviderSectionDataPurger
    private lateinit var store: SyncCatalogStore

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        listOf(PURGED, OTHER, RESYNC).forEach { id ->
            db.providerDao().insert(ProviderEntity(id = id, name = "Provider $id", type = ProviderType.XTREAM_CODES))
        }
        purger = ProviderSectionDataPurger(
            channelDao = db.channelDao(),
            movieDao = db.movieDao(),
            seriesDao = db.seriesDao(),
            categoryDao = db.categoryDao(),
            programDao = db.programDao(),
            channelEpgMappingDao = db.channelEpgMappingDao(),
            catalogSyncDao = db.catalogSyncDao(),
            xtreamContentIndexDao = db.xtreamContentIndexDao(),
            xtreamLiveOnboardingDao = db.xtreamLiveOnboardingDao(),
            stalkerLiveCategoryRetryDao = db.stalkerLiveCategoryRetryDao(),
            movieCategoryHydrationDao = db.movieCategoryHydrationDao(),
            seriesCategoryHydrationDao = db.seriesCategoryHydrationDao(),
            vodCategoryHydrationDao = db.vodCategoryHydrationDao(),
            vodCatalogEntryDao = db.vodCatalogEntryDao(),
            vodGroupIndexDao = db.vodGroupIndexDao(),
            syncMetadataDao = db.syncMetadataDao(),
            transactionRunner = RoomDatabaseTransactionRunner(db)
        )
        store = SyncCatalogStore(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
            db.catalogSyncDao(), db.tmdbIdentityDao(), RoomDatabaseTransactionRunner(db)
        )
        seed(PURGED)
        seed(OTHER)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `purging live deletes channels, live categories, guide data and live receipts only`() = runBlocking<Unit> {
        val otherBefore = snapshot(OTHER)

        purger.purge(PURGED, setOf(PurgedSection.LIVE))

        assertThat(count("channels", PURGED)).isEqualTo(0)
        assertThat(count("channel_category_memberships", PURGED)).isEqualTo(0)
        assertThat(count("categories", PURGED, "type = 'LIVE'")).isEqualTo(0)
        assertThat(count("programs", PURGED)).isEqualTo(0)
        assertThat(count("programs", -PURGED)).isEqualTo(0)
        assertThat(count("channel_epg_mappings", PURGED)).isEqualTo(0)
        assertThat(count("xtream_content_index", PURGED, "content_type = 'LIVE'")).isEqualTo(0)
        assertThat(count("stalker_live_category_retries", PURGED)).isEqualTo(0)
        assertThat(count("xtream_live_onboarding_state", PURGED)).isEqualTo(0)
        assertThat(count("channel_import_stage", PURGED)).isEqualTo(0)
        assertThat(count("channel_category_import_stage", PURGED)).isEqualTo(0)
        assertThat(count("category_import_stage", PURGED, "type = 'LIVE'")).isEqualTo(0)
        val meta = db.syncMetadataDao().getSync(PURGED)!!
        assertThat(meta.lastLiveSync).isEqualTo(0)
        assertThat(meta.lastLiveSuccess).isEqualTo(0)
        assertThat(meta.liveCount).isEqualTo(0)
        assertThat(meta.lastEpgSync).isEqualTo(0)
        assertThat(meta.lastEpgSuccess).isEqualTo(0)
        assertThat(meta.epgCount).isEqualTo(0)

        // Movies and series of the same provider are untouched.
        assertThat(count("movies", PURGED)).isEqualTo(2)
        assertThat(count("series", PURGED)).isEqualTo(1)
        assertThat(count("episodes", PURGED)).isEqualTo(1)
        assertThat(meta.movieCount).isEqualTo(20)
        assertThat(meta.seriesCount).isEqualTo(10)
        assertUserDataKept(PURGED)
        assertThat(snapshot(OTHER)).isEqualTo(otherBefore)
    }

    @Test
    fun `purging movies deletes movies and their index but leaves live and series`() = runBlocking<Unit> {
        val otherBefore = snapshot(OTHER)

        purger.purge(PURGED, setOf(PurgedSection.MOVIES))

        assertThat(count("movies", PURGED)).isEqualTo(0)
        assertThat(count("categories", PURGED, "type = 'MOVIE'")).isEqualTo(0)
        assertThat(count("movie_category_hydration", PURGED)).isEqualTo(0)
        assertThat(count("xtream_content_index", PURGED, "content_type = 'MOVIE'")).isEqualTo(0)
        assertThat(count("vod_group_members", PURGED, "content_type = 'MOVIE'")).isEqualTo(0)
        assertThat(count("vod_group_index_state", PURGED, "content_type = 'MOVIE'")).isEqualTo(0)
        assertThat(count("movie_import_stage", PURGED)).isEqualTo(0)
        assertThat(count("category_import_stage", PURGED, "type = 'MOVIE'")).isEqualTo(0)
        val meta = db.syncMetadataDao().getSync(PURGED)!!
        assertThat(meta.lastMovieSync).isEqualTo(0)
        assertThat(meta.lastMovieAttempt).isEqualTo(0)
        assertThat(meta.lastMovieSuccess).isEqualTo(0)
        assertThat(meta.lastMoviePartial).isEqualTo(0)
        assertThat(meta.movieCount).isEqualTo(0)
        assertThat(meta.movieCatalogStale).isFalse()

        assertThat(count("channels", PURGED)).isEqualTo(2)
        assertThat(count("programs", PURGED)).isEqualTo(2)
        assertThat(count("series", PURGED)).isEqualTo(1)
        assertThat(count("episodes", PURGED)).isEqualTo(1)
        assertThat(count("categories", PURGED, "type = 'SERIES'")).isEqualTo(1)
        assertThat(count("series_category_hydration", PURGED)).isEqualTo(1)
        assertThat(count("xtream_content_index", PURGED, "content_type = 'SERIES'")).isEqualTo(1)
        assertThat(count("vod_group_members", PURGED, "content_type = 'SERIES'")).isEqualTo(1)
        // The split layout keeps the unified-catalogue tables out of this purge.
        assertThat(count("vod_catalog_entries", PURGED)).isEqualTo(1)
        assertThat(count("vod_category_hydration", PURGED)).isEqualTo(1)
        assertThat(meta.liveCount).isEqualTo(30)
        assertThat(meta.seriesCount).isEqualTo(10)
        assertUserDataKept(PURGED)
        assertThat(snapshot(OTHER)).isEqualTo(otherBefore)
    }

    @Test
    fun `purging series deletes series and cascaded episodes but leaves live and movies`() = runBlocking<Unit> {
        val otherBefore = snapshot(OTHER)

        purger.purge(PURGED, setOf(PurgedSection.SERIES))

        assertThat(count("series", PURGED)).isEqualTo(0)
        assertThat(count("episodes", PURGED)).isEqualTo(0)
        assertThat(count("categories", PURGED, "type = 'SERIES'")).isEqualTo(0)
        assertThat(count("series_category_hydration", PURGED)).isEqualTo(0)
        assertThat(count("xtream_content_index", PURGED, "content_type = 'SERIES'")).isEqualTo(0)
        assertThat(count("vod_group_members", PURGED, "content_type = 'SERIES'")).isEqualTo(0)
        assertThat(count("vod_group_index_state", PURGED, "content_type = 'SERIES'")).isEqualTo(0)
        assertThat(count("series_import_stage", PURGED)).isEqualTo(0)
        assertThat(count("category_import_stage", PURGED, "type = 'SERIES'")).isEqualTo(0)
        val meta = db.syncMetadataDao().getSync(PURGED)!!
        assertThat(meta.lastSeriesSync).isEqualTo(0)
        assertThat(meta.lastSeriesSuccess).isEqualTo(0)
        assertThat(meta.seriesCount).isEqualTo(0)

        assertThat(count("channels", PURGED)).isEqualTo(2)
        assertThat(count("movies", PURGED)).isEqualTo(2)
        assertThat(count("categories", PURGED, "type = 'MOVIE'")).isEqualTo(1)
        assertThat(count("movie_category_hydration", PURGED)).isEqualTo(1)
        assertThat(count("vod_group_members", PURGED, "content_type = 'MOVIE'")).isEqualTo(1)
        assertThat(meta.movieCount).isEqualTo(20)
        assertThat(meta.liveCount).isEqualTo(30)
        assertUserDataKept(PURGED)
        assertThat(snapshot(OTHER)).isEqualTo(otherBefore)
    }

    @Test
    fun `purging the unified catalogue deletes movies, series, VOD categories and page receipts`() = runBlocking<Unit> {
        val otherBefore = snapshot(OTHER)

        purger.purge(PURGED, setOf(PurgedSection.UNIFIED_VOD))

        listOf("movies", "series", "episodes", "movie_category_hydration", "series_category_hydration",
            "vod_category_hydration", "vod_catalog_entries", "vod_group_members", "vod_group_index_state",
            "movie_import_stage", "series_import_stage").forEach { table ->
            assertThat(count(table, PURGED)).isEqualTo(0)
        }
        assertThat(count("categories", PURGED, "type IN ('MOVIE','SERIES','VOD')")).isEqualTo(0)
        assertThat(count("xtream_content_index", PURGED, "content_type IN ('MOVIE','SERIES')")).isEqualTo(0)
        val meta = db.syncMetadataDao().getSync(PURGED)!!
        assertThat(meta.movieCount).isEqualTo(0)
        assertThat(meta.seriesCount).isEqualTo(0)

        assertThat(count("channels", PURGED)).isEqualTo(2)
        assertThat(count("categories", PURGED, "type = 'LIVE'")).isEqualTo(1)
        assertThat(meta.liveCount).isEqualTo(30)
        assertUserDataKept(PURGED)
        assertThat(snapshot(OTHER)).isEqualTo(otherBefore)
    }

    @Test
    fun `purging the guide alone keeps channels and hand-set mappings and the EPG source assignments`() = runBlocking<Unit> {
        val otherBefore = snapshot(OTHER)

        purger.purge(PURGED, setOf(PurgedSection.GUIDE))

        assertThat(count("programs", PURGED)).isEqualTo(0)
        assertThat(count("programs", -PURGED)).isEqualTo(0)
        // The automatic mapping goes; the hand-set one is user configuration for a channel that stays.
        assertThat(count("channel_epg_mappings", PURGED)).isEqualTo(1)
        assertThat(count("channel_epg_mappings", PURGED, "is_manual_override = 1")).isEqualTo(1)
        val meta = db.syncMetadataDao().getSync(PURGED)!!
        assertThat(meta.lastEpgSync).isEqualTo(0)
        assertThat(meta.lastEpgSuccess).isEqualTo(0)
        assertThat(meta.epgCount).isEqualTo(0)

        assertThat(count("channels", PURGED)).isEqualTo(2)
        assertThat(count("categories", PURGED, "type = 'LIVE'")).isEqualTo(1)
        assertThat(count("xtream_content_index", PURGED, "content_type = 'LIVE'")).isEqualTo(1)
        assertThat(count("movies", PURGED)).isEqualTo(2)
        assertThat(meta.liveCount).isEqualTo(30)
        assertThat(meta.lastLiveSuccess).isEqualTo(300)
        assertUserDataKept(PURGED)
        assertThat(snapshot(OTHER)).isEqualTo(otherBefore)
    }

    @Test
    fun `purging every section leaves user data and EPG source assignments in place`() = runBlocking<Unit> {
        purger.purge(
            PURGED,
            setOf(PurgedSection.LIVE, PurgedSection.MOVIES, PurgedSection.SERIES, PurgedSection.GUIDE)
        )

        listOf("channels", "movies", "series", "episodes", "programs", "channel_epg_mappings",
            "xtream_content_index", "vod_group_members").forEach { table ->
            assertThat(count(table, PURGED)).isEqualTo(0)
        }
        assertUserDataKept(PURGED)
    }

    @Test
    fun `an empty set and an unknown provider purge nothing`() = runBlocking<Unit> {
        val before = snapshot(PURGED)
        purger.purge(PURGED, emptySet())
        purger.purge(-1L, setOf(PurgedSection.LIVE))
        purger.purge(999L, setOf(PurgedSection.LIVE, PurgedSection.MOVIES, PurgedSection.SERIES))
        assertThat(snapshot(PURGED)).isEqualTo(before)
    }

    @Test
    fun `purging twice is harmless`() = runBlocking<Unit> {
        purger.purge(PURGED, setOf(PurgedSection.MOVIES))
        purger.purge(PURGED, setOf(PurgedSection.MOVIES))
        assertThat(count("movies", PURGED)).isEqualTo(0)
        assertUserDataKept(PURGED)
    }

    @Test
    fun `a section turned off and on again gets its favorites, history and preferences back from the next sync`() =
        runBlocking<Unit> {
            // Live: a favorite and a channel preference are keyed by the channel's stable stream id.
            store.replaceLiveCatalog(RESYNC, null, listOf(channel(RESYNC, 101), channel(RESYNC, 102)))
            val liveId = channelId(RESYNC, 101)
            db.favoriteDao().insert(
                FavoriteEntity(providerId = RESYNC, contentId = liveId, contentType = ContentType.LIVE, position = 4)
            )
            db.channelPreferenceDao().upsertReplacing(
                ChannelPreferenceEntity(providerId = RESYNC, channelId = liveId, aspectRatio = "16:9")
            )
            // The app stamps the stable key on a preference the same way when the user saves one.
            db.channelPreferenceDao().refreshRemoteKeys(liveId)
            // Movies: resume point in the playback history.
            store.replaceMovieCatalog(RESYNC, null, sequenceOf(movie(RESYNC, 500)))
            val movieId = db.movieDao().getByProviderSync(RESYNC).single().id
            db.playbackHistoryDao().insertOrUpdate(
                PlaybackHistoryEntity(
                    contentId = movieId, contentType = ContentType.MOVIE, providerId = RESYNC,
                    title = "Film", resumePositionMs = 777L, lastWatchedAt = 10L
                )
            )
            db.syncMetadataDao().insertOrUpdate(
                SyncMetadataEntity(providerId = RESYNC, lastLiveSuccess = 5, lastMovieSuccess = 5, liveCount = 2, movieCount = 1)
            )

            purger.purge(RESYNC, setOf(PurgedSection.LIVE, PurgedSection.MOVIES))

            assertThat(count("channels", RESYNC)).isEqualTo(0)
            assertThat(count("movies", RESYNC)).isEqualTo(0)
            // Rows survive the purge, still pointing at the removed rows; the receipts that gate the
            // 30-day orphan purge (last_*_success) are zeroed, so they cannot expire while the section is off.
            assertThat(count("favorites", RESYNC)).isEqualTo(1)
            assertThat(count("channel_preferences", RESYNC)).isEqualTo(1)
            assertThat(count("playback_history", RESYNC)).isEqualTo(1)
            val orphanFavorite = db.favoriteDao().getAllByType(RESYNC, ContentType.LIVE.name).first().single()
            assertThat(orphanFavorite.contentId).isEqualTo(liveId)
            assertThat(orphanFavorite.remoteContentId).isEqualTo("101")
            val farFuture = Long.MAX_VALUE / 4
            val purgedByMaintenance = db.userContentBindingDao().purgeExpiredOrphans(farFuture, 1L)
            assertThat(purgedByMaintenance.favorites).isEqualTo(0)
            assertThat(purgedByMaintenance.history).isEqualTo(0)
            assertThat(purgedByMaintenance.channelPreferences).isEqualTo(0)

            // Turned back on: the next sync re-creates the rows and the binder re-attaches the user data.
            store.replaceLiveCatalog(RESYNC, null, listOf(channel(RESYNC, 101), channel(RESYNC, 102)))
            store.replaceMovieCatalog(RESYNC, null, sequenceOf(movie(RESYNC, 500)))

            val newLiveId = channelId(RESYNC, 101)
            val newMovie = db.movieDao().getByProviderSync(RESYNC).single()
            assertThat(newLiveId).isNotEqualTo(liveId)
            val favorite = db.favoriteDao().getAllByType(RESYNC, ContentType.LIVE.name).first().single()
            assertThat(favorite.contentId).isEqualTo(newLiveId)
            assertThat(favorite.position).isEqualTo(4)
            assertThat(favorite.catalogMissingSince).isNull()
            assertThat(db.channelPreferenceDao().getAllSync().single { it.providerId == RESYNC }.channelId).isEqualTo(newLiveId)
            assertThat(db.playbackHistoryDao().getAllSync().single { it.providerId == RESYNC }.contentId).isEqualTo(newMovie.id)
            assertThat(newMovie.watchProgress).isEqualTo(777L)
        }

    // ── fixtures ─────────────────────────────────────────────────────────────────────

    private suspend fun seed(providerId: Long) {
        val db = db
        // Categories, one per type, plus the unified catalogue's VOD category.
        db.categoryDao().insertAll(
            listOf(
                CategoryEntity(categoryId = 10, name = "Live", type = ContentType.LIVE, providerId = providerId),
                CategoryEntity(categoryId = 20, name = "Movies", type = ContentType.MOVIE, providerId = providerId),
                CategoryEntity(categoryId = 30, name = "Series", type = ContentType.SERIES, providerId = providerId),
                CategoryEntity(categoryId = 40, name = "Vod", type = ContentType.VOD, providerId = providerId)
            )
        )
        db.channelDao().insertAll(listOf(channel(providerId, 1), channel(providerId, 2)))
        val channelIds = db.channelDao().getByProviderSync(providerId).map { it.id }
        db.programDao().insertAll(
            listOf(
                ProgramEntity(providerId = providerId, channelId = "1", title = "News"),
                ProgramEntity(providerId = providerId, channelId = "2", title = "Sport"),
                ProgramEntity(providerId = -providerId, channelId = "1", title = "Staged")
            )
        )
        db.channelEpgMappingDao().insertAll(
            listOf(
                ChannelEpgMappingEntity(providerChannelId = channelIds[0], providerId = providerId),
                ChannelEpgMappingEntity(
                    providerChannelId = channelIds[1], providerId = providerId, isManualOverride = true
                )
            )
        )
        db.movieDao().insertAll(listOf(movie(providerId, 1), movie(providerId, 2)))
        val seriesRowId = db.seriesDao().insert(SeriesEntity(name = "Show", seriesId = 1, providerId = providerId))
        db.episodeDao().insertAll(
            listOf(
                EpisodeEntity(
                    episodeId = 1, title = "Pilot", episodeNumber = 1, seasonNumber = 1,
                    seriesId = seriesRowId, providerId = providerId
                )
            )
        )
        // Index, receipts, jobs, staging.
        listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES).forEach {
            db.xtreamContentIndexDao().upsert(
                XtreamContentIndexEntity(providerId = providerId, contentType = it, remoteId = "1", name = "Item")
            )
        }
        db.xtreamLiveOnboardingDao().upsert(XtreamLiveOnboardingStateEntity(providerId = providerId))
        db.stalkerLiveCategoryRetryDao().recordFailure(providerId, 10, "Live", 1L, 1L, "boom")
        db.movieCategoryHydrationDao().upsert(MovieCategoryHydrationEntity(providerId = providerId, categoryId = 20))
        db.seriesCategoryHydrationDao().upsert(SeriesCategoryHydrationEntity(providerId = providerId, categoryId = 30))
        db.vodCategoryHydrationDao().upsert(VodCategoryHydrationEntity(providerId = providerId, categoryId = 40))
        db.vodCatalogEntryDao().insertAll(
            listOf(
                VodCatalogEntryEntity(
                    providerId = providerId, categoryId = 40, rawItemId = "1", itemType = ContentType.MOVIE,
                    targetId = 1, rawPage = 1, rawIndex = 0
                )
            )
        )
        db.vodGroupIndexDao().insertMembers(
            listOf(
                VodGroupMemberEntity(providerId, "MOVIE", providerId * 1000 + 1, providerId * 1000 + 1, "EXACT"),
                VodGroupMemberEntity(providerId, "SERIES", providerId * 1000 + 2, providerId * 1000 + 2, "EXACT")
            )
        )
        db.vodGroupIndexDao().upsertState(VodGroupIndexStateEntity(providerId, "MOVIE", dirty = false, builtAt = 1L))
        db.vodGroupIndexDao().upsertState(VodGroupIndexStateEntity(providerId, "SERIES", dirty = false, builtAt = 1L))
        db.catalogSyncDao().insertChannelStages(listOf(ChannelImportStageEntity(9L, providerId, 77L, "Staged")))
        db.catalogSyncDao().insertMovieStages(listOf(MovieImportStageEntity(9L, providerId, 77L, "Staged")))
        db.catalogSyncDao().insertSeriesStages(listOf(SeriesImportStageEntity(9L, providerId, 77L, name = "Staged")))
        db.catalogSyncDao().insertCategoryStages(
            listOf(
                CategoryImportStageEntity(9L, providerId, 1L, "L", type = ContentType.LIVE),
                CategoryImportStageEntity(9L, providerId, 2L, "M", type = ContentType.MOVIE),
                CategoryImportStageEntity(9L, providerId, 3L, "S", type = ContentType.SERIES),
                CategoryImportStageEntity(9L, providerId, 4L, "V", type = ContentType.VOD)
            )
        )
        db.syncMetadataDao().insertOrUpdate(
            SyncMetadataEntity(
                providerId = providerId,
                lastLiveSync = 300, lastLiveSuccess = 300, liveCount = 30,
                lastMovieSync = 200, lastMovieAttempt = 200, lastMovieSuccess = 200, lastMoviePartial = 200,
                movieCount = 20, movieCatalogStale = true, movieWarningsCount = 2,
                lastSeriesSync = 100, lastSeriesSuccess = 100, seriesCount = 10,
                lastEpgSync = 50, lastEpgSuccess = 50, epgCount = 5
            )
        )
        // User data that must never be touched.
        val groupId = db.virtualGroupDao().insert(
            VirtualGroupEntity(providerId = providerId, name = "Mine", contentType = ContentType.LIVE)
        )
        db.favoriteDao().insert(
            FavoriteEntity(providerId = providerId, contentId = channelIds[0], contentType = ContentType.LIVE, groupId = groupId)
        )
        db.favoriteDao().insert(
            FavoriteEntity(providerId = providerId, contentId = db.movieDao().getByProviderSync(providerId)[0].id, contentType = ContentType.MOVIE)
        )
        db.favoriteDao().insert(
            FavoriteEntity(providerId = providerId, contentId = seriesRowId, contentType = ContentType.SERIES)
        )
        db.playbackHistoryDao().insertOrUpdate(
            PlaybackHistoryEntity(
                contentId = db.movieDao().getByProviderSync(providerId)[0].id, contentType = ContentType.MOVIE,
                providerId = providerId, title = "Film", resumePositionMs = 1234L, lastWatchedAt = 10L
            )
        )
        db.searchHistoryDao().upsert(
            SearchHistoryEntity(query = "news", contentScope = "LIVE", providerId = providerId, usedAt = 1L)
        )
        db.channelPreferenceDao().upsertReplacing(
            ChannelPreferenceEntity(providerId = providerId, channelId = channelIds[0], aspectRatio = "4:3")
        )
        val sourceId = db.epgSourceDao().insert(EpgSourceEntity(name = "Guide $providerId", url = "http://guide.invalid/$providerId.xml"))
        db.providerEpgSourceDao().insert(ProviderEpgSourceEntity(providerId = providerId, epgSourceId = sourceId))
    }

    /** Favorites, virtual groups, history, search history, channel preferences and EPG source assignments. */
    private suspend fun assertUserDataKept(providerId: Long) {
        assertThat(count("favorites", providerId)).isEqualTo(3)
        assertThat(count("virtual_groups", providerId)).isEqualTo(1)
        assertThat(count("playback_history", providerId)).isEqualTo(1)
        assertThat(db.playbackHistoryDao().getAllSync().single { it.providerId == providerId }.resumePositionMs)
            .isEqualTo(1234L)
        assertThat(count("search_history", providerId)).isEqualTo(1)
        assertThat(count("channel_preferences", providerId)).isEqualTo(1)
        assertThat(count("provider_epg_sources", providerId)).isEqualTo(1)
        // Nothing was re-pointed or marked missing by the purge itself.
        assertThat(db.favoriteDao().getAllGlobal(providerId).first().all { it.catalogMissingSince == null }).isTrue()
    }

    private fun count(table: String, providerId: Long, where: String? = null): Int {
        val sql = "SELECT COUNT(*) FROM $table WHERE provider_id = $providerId" + (where?.let { " AND $it" } ?: "")
        return db.openHelper.writableDatabase.query(sql).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
    }

    private fun snapshot(providerId: Long): Map<String, Int> = TABLES.associateWith { table ->
        count(table, providerId)
    }

    private suspend fun channelId(providerId: Long, streamId: Long): Long =
        db.channelDao().getByProviderSync(providerId).single { it.streamId == streamId }.id

    private fun channel(providerId: Long, streamId: Long) = ChannelEntity(
        name = "Channel $streamId", streamId = streamId, streamUrl = "http://fixture.invalid/live/$streamId.ts",
        categoryId = 10, providerId = providerId
    )

    private fun movie(providerId: Long, streamId: Long) = MovieEntity(
        name = "Film $streamId", streamId = streamId, streamUrl = "http://fixture.invalid/movie/$streamId.mp4",
        categoryId = 20, providerId = providerId
    )

    private companion object {
        const val PURGED = 1L
        const val OTHER = 2L
        const val RESYNC = 3L

        val TABLES = listOf(
            "channels", "categories", "programs", "channel_epg_mappings", "movies", "series", "episodes",
            "xtream_content_index", "xtream_live_onboarding_state", "stalker_live_category_retries",
            "movie_category_hydration", "series_category_hydration", "vod_category_hydration", "vod_catalog_entries",
            "vod_group_members", "vod_group_index_state", "channel_import_stage", "movie_import_stage",
            "series_import_stage", "category_import_stage", "sync_metadata", "favorites", "virtual_groups",
            "playback_history", "search_history", "channel_preferences", "provider_epg_sources"
        )
    }
}
