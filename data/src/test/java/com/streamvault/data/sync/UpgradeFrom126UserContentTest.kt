package com.streamvault.data.sync

import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.ExportedSchema
import com.streamvault.data.local.ExportedSchemas
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.foreignKeyViolations
import com.streamvault.data.local.longQuery
import com.streamvault.data.local.stringQuery
import com.streamvault.data.parser.M3uSourceIdentity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * What a 1.2.6 user (schema v93) sees on the first launch and first sync of this release, beyond
 * the SQL of the migration: the one-time M3U identity re-key, the user-content binder on the first
 * catalog writes, and the grace purge of the daily maintenance.
 *
 * The database is built from the committed v93 export with rows shaped the way 1.2.6 wrote them
 * (M3U stream ids from the v1 formula, no stable keys on user rows), then opened through the
 * production migration registry.
 */
@RunWith(RobolectricTestRunner::class)
class UpgradeFrom126UserContentTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var room: StreamVaultDatabase
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var store: SyncCatalogStore

    @Before
    fun setUp() {
        ExportedSchemas.load(93).createDatabaseFile(context, DB_NAME) { schema -> seed126(this, schema) }
        room = ExportedSchemas.openWithProductionRegistry(context, DB_NAME)
        db = room.openHelper.writableDatabase
        store = SyncCatalogStore(
            room.channelDao(), room.movieDao(), room.seriesDao(), room.categoryDao(),
            room.catalogSyncDao(), room.tmdbIdentityDao(), RoomDatabaseTransactionRunner(room)
        )
    }

    @After
    fun tearDown() {
        room.close()
        context.deleteDatabase(DB_NAME)
    }

    // ── (a) M3U identity re-key ─────────────────────────────────────────────────────

    @Test
    fun `migration leaves the M3U provider on identity v1 with keys equal to the 1_2_6 stream ids`() {
        assertThat(db.longQuery("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = $M3U")).isEqualTo(1L)
        assertThat(db.longQuery("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = $XTREAM")).isEqualTo(1L)
        assertThat(key("favorites", M3U, "LIVE")).isEqualTo("$NEWS_V1")
        assertThat(key("favorites", M3U, "MOVIE", contentId = FILM_ROW)).isEqualTo("$FILM_V1")
        assertThat(key("playback_history", M3U, "MOVIE", contentId = FILM_ROW)).isEqualTo("$FILM_V1")
        assertThat(db.stringQuery("SELECT remote_content_id FROM channel_preferences WHERE provider_id = $M3U"))
            .isEqualTo("$NEWS_V1")
        assertThat(db.foreignKeyViolations()).isEmpty()
    }

    @Test
    fun `first M3U import after upgrade re-keys once, the flag sticks and no user row is lost`() = runBlocking<Unit> {
        val rekeyer = M3uIdentityRekeyer(room.m3uClassificationDao(), RoomDatabaseTransactionRunner(room))

        val result = rekeyer.rekeyIfNeeded(M3U)!!

        assertThat(result.channelsRekeyed).isEqualTo(1)
        assertThat(result.moviesRekeyed).isEqualTo(1)
        // 1.2.6 hashed `tvgId ?: tvgName` into movie ids but movies never stored it: not recomputable.
        assertThat(result.skippedUnrecognised).isEqualTo(1)
        assertThat(db.longQuery("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = $M3U")).isEqualTo(2L)
        assertThat(db.longQuery("SELECT stream_id FROM channels WHERE id = $NEWS_ROW")).isEqualTo(NEWS_V2)
        assertThat(key("favorites", M3U, "LIVE")).isEqualTo("$NEWS_V2")
        assertThat(key("playback_history", M3U, "LIVE")).isEqualTo("$NEWS_V2")
        assertThat(db.stringQuery("SELECT remote_content_id FROM channel_preferences WHERE provider_id = $M3U")).isEqualTo("$NEWS_V2")
        assertThat(key("favorites", M3U, "MOVIE", contentId = FILM_ROW)).isEqualTo("$FILM_V2")
        // Other metadata a later sync writes does not reset the flag.
        room.syncMetadataDao().insertOrUpdate(room.syncMetadataDao().getSync(M3U)!!.copy(liveCount = 42))
        assertThat(room.syncMetadataDao().getSync(M3U)!!.m3uIdentityVersion).isEqualTo(2)
        assertThat(rekeyer.rekeyIfNeeded(M3U)).isNull()
        // The Xtream provider is never touched by the M3U re-key.
        assertThat(db.longQuery("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = $XTREAM")).isEqualTo(1L)

        // The first import then writes the v2 catalog (the tagged movie gets a new row).
        store.replaceLiveCatalog(M3U, null, listOf(m3uChannel(NEWS_V2, "News", NEWS_URL)))
        store.replaceMovieCatalog(
            M3U,
            null,
            sequenceOf(m3uMovie(FILM_V2, "Film", FILM_URL), m3uMovie(TAGGED_V2, "Tagged Film", TAGGED_URL))
        )

        assertThat(db.longQuery("SELECT id FROM channels WHERE provider_id = $M3U AND stream_id = $NEWS_V2")).isEqualTo(NEWS_ROW)
        assertThat(db.longQuery("SELECT id FROM movies WHERE provider_id = $M3U AND stream_id = $FILM_V2")).isEqualTo(FILM_ROW)
        val taggedRow = db.longQuery("SELECT id FROM movies WHERE provider_id = $M3U AND stream_id = $TAGGED_V2")
        assertThat(taggedRow).isNotEqualTo(TAGGED_ROW)

        assertWithMessage("M3U favorites after the first import").that(
            db.longQuery("SELECT COUNT(*) FROM favorites WHERE provider_id = $M3U AND catalog_missing_since IS NULL")
        ).isEqualTo(3L)
        assertWithMessage("M3U history after the first import").that(
            db.longQuery("SELECT COUNT(*) FROM playback_history WHERE provider_id = $M3U AND catalog_missing_since IS NULL")
        ).isEqualTo(3L)
        // The tagged movie's favorite and progress follow it through the URL fallback.
        assertThat(db.longQuery("SELECT COUNT(*) FROM favorites WHERE provider_id = $M3U AND content_id = $taggedRow")).isEqualTo(1L)
        assertThat(
            db.longQuery("SELECT resume_position_ms FROM playback_history WHERE provider_id = $M3U AND content_id = $taggedRow")
        ).isEqualTo(222_000L)
        assertThat(key("favorites", M3U, "MOVIE", contentId = taggedRow)).isEqualTo("$TAGGED_V2")
        assertThat(db.longQuery("SELECT channel_id FROM channel_preferences WHERE provider_id = $M3U")).isEqualTo(NEWS_ROW)
        assertThat(db.foreignKeyViolations()).isEmpty()
    }

    // ── (b) Binder on the first Xtream sync ─────────────────────────────────────────

    @Test
    fun `first Xtream sync after upgrade keeps every favorite, history row and preference`() = runBlocking<Unit> {
        store.replaceLiveCatalog(
            XTREAM,
            null,
            listOf(xtreamChannel(501, "Sport HD"), xtreamChannel(502, "New Channel"))
        )
        store.replaceMovieCatalog(XTREAM, null, sequenceOf(xtreamMovie(601, "Xtream Film")))

        // Four Xtream favorites were seeded (71, 72, 73, 74); none may be lost.
        assertThat(db.longQuery("SELECT COUNT(*) FROM favorites WHERE provider_id = $XTREAM")).isEqualTo(4L)
        assertThat(db.longQuery("SELECT COUNT(*) FROM playback_history WHERE provider_id = $XTREAM")).isEqualTo(2L)
        assertThat(db.longQuery("SELECT COUNT(*) FROM channel_preferences WHERE provider_id = $XTREAM")).isEqualTo(1L)
        // Bound rows stay where they were, with their group/position, and are never stamped.
        assertThat(
            db.longQuery(
                "SELECT COUNT(*) FROM favorites WHERE provider_id = $XTREAM AND content_id IN ($SPORT_ROW, $XFILM_ROW) " +
                    "AND catalog_missing_since IS NULL"
            )
        ).isEqualTo(3L) // 71 and 72 (Sport HD, global + group) and 74 (Xtream Film)
        assertThat(db.longQuery("SELECT group_id FROM favorites WHERE id = 72")).isEqualTo(GROUP_ID)
        assertThat(db.longQuery("SELECT position FROM favorites WHERE id = 72")).isEqualTo(5L)
        assertThat(db.stringQuery("SELECT match_title FROM favorites WHERE id = 71")).isEqualTo("Sport HD")
        assertThat(db.longQuery("SELECT resume_position_ms FROM playback_history WHERE id = 81")).isEqualTo(333_000L)
        assertThat(db.stringQuery("SELECT aspect_ratio FROM channel_preferences WHERE provider_id = $XTREAM")).isEqualTo("4:3")
        // The favorite whose item was already gone in 1.2.6 is only stamped, not deleted.
        assertThat(db.longQuery("SELECT COUNT(*) FROM favorites WHERE id = 73 AND catalog_missing_since IS NOT NULL")).isEqualTo(1L)
        assertThat(db.foreignKeyViolations()).isEmpty()
    }

    // ── (c) Grace purge right after the upgrade ─────────────────────────────────────

    @Test
    fun `grace purge never deletes rows the binder has not stamped and confirmed`() = runBlocking<Unit> {
        val dao = room.userContentBindingDao()
        val grace = DatabaseMaintenanceManager.ORPHAN_GRACE_MILLIS
        val farFuture = System.currentTimeMillis() + 10 * grace

        // Daily maintenance before any sync: legacy orphans have catalog_missing_since NULL.
        val beforeSync = dao.purgeExpiredOrphans(farFuture, grace)
        assertThat(beforeSync.favorites + beforeSync.history + beforeSync.channelPreferences).isEqualTo(0)
        assertThat(db.longQuery("SELECT COUNT(*) FROM favorites")).isEqualTo(FAVORITES_SEEDED)

        // The first sync stamps the 1.2.6 orphan (favorite 73, item 999 is gone).
        store.replaceLiveCatalog(XTREAM, null, listOf(xtreamChannel(501, "Sport HD")))
        val stamp = db.longQuery("SELECT catalog_missing_since FROM favorites WHERE id = 73")
        assertThat(stamp).isGreaterThan(0L)

        // Grace expired, but the only successful live sync is the 1.2.6 one (older than the stamp).
        assertThat(dao.purgeExpiredOrphans(stamp + grace + DAY, grace).favorites).isEqualTo(0)
        // The sync that stamped the row does not confirm it either.
        db.execSQL("UPDATE sync_metadata SET last_live_success = $stamp WHERE provider_id = $XTREAM")
        assertThat(dao.purgeExpiredOrphans(stamp + grace + DAY, grace).favorites).isEqualTo(0)
        // Before the grace period ends nothing goes, even with a later successful sync.
        db.execSQL("UPDATE sync_metadata SET last_live_success = ${stamp + DAY} WHERE provider_id = $XTREAM")
        assertThat(dao.purgeExpiredOrphans(stamp + DAY, grace).favorites).isEqualTo(0)
        // Only a successful sync after stamp + grace confirms it; bound rows are untouched.
        db.execSQL("UPDATE sync_metadata SET last_live_success = ${stamp + grace + DAY} WHERE provider_id = $XTREAM")
        assertThat(dao.purgeExpiredOrphans(stamp + grace + 2 * DAY, grace).favorites).isEqualTo(1)
        assertThat(db.longQuery("SELECT COUNT(*) FROM favorites WHERE id = 73")).isEqualTo(0L)
        assertThat(db.longQuery("SELECT COUNT(*) FROM favorites")).isEqualTo(FAVORITES_SEEDED - 1)
    }

    // ── fixture ─────────────────────────────────────────────────────────────────────

    private fun key(table: String, provider: Long, type: String, contentId: Long? = null): String? = db.stringQuery(
        "SELECT remote_content_id FROM $table WHERE provider_id = $provider AND content_type = '$type'" +
            (contentId?.let { " AND content_id = $it" } ?: "") + " ORDER BY id LIMIT 1"
    )

    private fun m3uChannel(streamId: Long, name: String, url: String) =
        ChannelEntity(streamId = streamId, name = name, streamUrl = url, providerId = M3U)

    private fun m3uMovie(streamId: Long, name: String, url: String) =
        MovieEntity(streamId = streamId, name = name, streamUrl = url, providerId = M3U)

    private fun xtreamChannel(streamId: Long, name: String) = ChannelEntity(
        streamId = streamId, name = name, streamUrl = "http://xtream.invalid/live/$streamId.ts", providerId = XTREAM
    )

    private fun xtreamMovie(streamId: Long, name: String) = MovieEntity(
        streamId = streamId, name = name, streamUrl = "http://xtream.invalid/movie/$streamId.mp4", providerId = XTREAM
    )

    private fun seed126(db: SupportSQLiteDatabase, schema: ExportedSchema) {
        fun put(table: String, values: Map<String, Any?>) {
            check(schema.insert(db, table, values)) { "v93 has no table $table" }
        }
        put("providers", mapOf("id" to M3U, "name" to "Playlist", "type" to "M3U", "is_active" to 1, "status" to "ACTIVE", "last_synced_at" to 12L, "created_at" to 1L))
        put("providers", mapOf("id" to XTREAM, "name" to "Xtream", "type" to "XTREAM_CODES", "is_active" to 0, "status" to "ACTIVE", "last_synced_at" to 12L, "created_at" to 1L))
        listOf(M3U, XTREAM).forEach { provider ->
            put(
                "sync_metadata",
                mapOf(
                    "provider_id" to provider, "last_live_sync" to 12L, "last_live_success" to 12L,
                    "last_movie_sync" to 12L, "last_movie_success" to 12L, "last_sync_status" to "SUCCESS",
                    "movie_sync_mode" to "UNKNOWN"
                )
            )
        }
        put("virtual_groups", mapOf("id" to GROUP_ID, "provider_id" to XTREAM, "name" to "Mine", "position" to 0, "created_at" to 1L, "content_type" to "LIVE", "identity_key" to "group-mine"))

        // M3U catalog as 1.2.6 imported it (v1 ids).
        put("channels", channel(NEWS_ROW, M3U, NEWS_V1, "News", NEWS_URL))
        put("movies", movie(FILM_ROW, M3U, FILM_V1, "Film", FILM_URL))
        put("movies", movie(TAGGED_ROW, M3U, TAGGED_V1, "Tagged Film", TAGGED_URL))
        put("favorites", favorite(61, M3U, NEWS_ROW, "LIVE", position = 0))
        put("favorites", favorite(62, M3U, FILM_ROW, "MOVIE", position = 1))
        put("favorites", favorite(63, M3U, TAGGED_ROW, "MOVIE", position = 2))
        put("playback_history", history(64, M3U, NEWS_ROW, "LIVE", "News", NEWS_URL, 0L))
        put("playback_history", history(65, M3U, FILM_ROW, "MOVIE", "Film", FILM_URL, 111_000L))
        put("playback_history", history(66, M3U, TAGGED_ROW, "MOVIE", "Tagged Film", TAGGED_URL, 222_000L))
        put("channel_preferences", mapOf("id" to 67L, "channel_id" to NEWS_ROW, "aspect_ratio" to "16:9", "updated_at" to 5L))

        // Xtream catalog, plus a favorite whose item had already disappeared in 1.2.6.
        put("channels", channel(SPORT_ROW, XTREAM, 501, "Sport", "http://xtream.invalid/live/501.ts"))
        put("movies", movie(XFILM_ROW, XTREAM, 601, "Xtream Film", "http://xtream.invalid/movie/601.mp4"))
        put("favorites", favorite(71, XTREAM, SPORT_ROW, "LIVE", position = 0))
        put("favorites", favorite(72, XTREAM, SPORT_ROW, "LIVE", position = 5, groupId = GROUP_ID))
        put("favorites", favorite(73, XTREAM, 999, "LIVE", position = 1))
        put("favorites", favorite(74, XTREAM, XFILM_ROW, "MOVIE", position = 0))
        put("playback_history", history(81, XTREAM, XFILM_ROW, "MOVIE", "Xtream Film", "http://xtream.invalid/movie/601.mp4", 333_000L))
        put("playback_history", history(82, XTREAM, SPORT_ROW, "LIVE", "Sport", "http://xtream.invalid/live/501.ts", 0L))
        put("channel_preferences", mapOf("id" to 83L, "channel_id" to SPORT_ROW, "aspect_ratio" to "4:3", "updated_at" to 5L))
    }

    private fun channel(id: Long, provider: Long, streamId: Long, name: String, url: String) = mapOf(
        "id" to id, "stream_id" to streamId, "name" to name, "stream_url" to url, "provider_id" to provider,
        "epg_channel_id" to null, "logical_group_id" to "", "sync_fingerprint" to ""
    )

    private fun movie(id: Long, provider: Long, streamId: Long, name: String, url: String) = mapOf(
        "id" to id, "stream_id" to streamId, "name" to name, "stream_url" to url, "provider_id" to provider,
        "cache_state" to "DETAIL_HYDRATED", "sync_fingerprint" to ""
    )

    private fun favorite(id: Long, provider: Long, contentId: Long, type: String, position: Int, groupId: Long? = null) = mapOf(
        "id" to id, "provider_id" to provider, "content_id" to contentId, "content_type" to type,
        "position" to position, "group_id" to groupId, "group_key" to (groupId ?: 0L), "added_at" to id
    )

    private fun history(id: Long, provider: Long, contentId: Long, type: String, title: String, url: String, resume: Long) = mapOf(
        "id" to id, "content_id" to contentId, "content_type" to type, "provider_id" to provider, "title" to title,
        "stream_url" to url, "resume_position_ms" to resume, "total_duration_ms" to 7_200_000L,
        "last_watched_at" to id, "watch_count" to 1, "watched_status" to "IN_PROGRESS"
    )

    private companion object {
        const val DB_NAME = "upgrade-from-1_2_6.db"
        const val DAY = 24L * 60 * 60 * 1000
        const val M3U = 7L
        const val XTREAM = 8L
        const val GROUP_ID = 90L
        const val NEWS_ROW = 11L
        const val FILM_ROW = 20L
        const val TAGGED_ROW = 21L
        const val SPORT_ROW = 31L
        const val XFILM_ROW = 41L
        const val FAVORITES_SEEDED = 7L

        const val NEWS_URL = "http://cdn.example.com/live/news.ts?token=abc&expires=1767225600"
        const val FILM_URL = "http://cdn.example.com/vod/film.mp4?st=x1&e=1767225600"
        const val TAGGED_URL = "http://cdn.example.com/vod/tagged.mp4"

        // 1.2.6 (v1): channels and untagged movies hash `url + title`; a movie with tvg-name hashed that too.
        val NEWS_V1 = M3uSourceIdentity.legacyStableLongId(M3U, null, NEWS_URL, "News")
        val FILM_V1 = M3uSourceIdentity.legacyStableLongId(M3U, null, FILM_URL, "Film")
        val TAGGED_V1 = M3uSourceIdentity.legacyStableLongId(M3U, "Tagged Film", TAGGED_URL, "Tagged Film")
        val NEWS_V2 = M3uSourceIdentity.stableLongIdOf(M3U, null, NEWS_URL)
        val FILM_V2 = M3uSourceIdentity.stableLongIdOf(M3U, null, FILM_URL)
        val TAGGED_V2 = M3uSourceIdentity.stableLongIdOf(M3U, null, TAGGED_URL)
    }
}
