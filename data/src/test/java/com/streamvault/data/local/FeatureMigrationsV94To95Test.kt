package com.streamvault.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV94To95Test {
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun setUp() {
        helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(94) {
                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.setForeignKeyConstraintsEnabled(true)
                    }

                    override fun onCreate(db: SupportSQLiteDatabase) = createV94Tables(db)

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        db = helper.writableDatabase
    }

    @After
    fun tearDown() = helper.close()

    @Test
    fun `backfills favorites from the catalog and leaves orphans without a key`() {
        seedCatalog()
        db.execSQL("INSERT INTO favorites VALUES (1, 7, 100, 'LIVE', 0, NULL, 0, 1)")
        db.execSQL("INSERT INTO favorites VALUES (2, 7, 200, 'MOVIE', 1, NULL, 0, 1)")
        db.execSQL("INSERT INTO favorites VALUES (3, 7, 300, 'SERIES', 2, NULL, 0, 1)")
        db.execSQL("INSERT INTO favorites VALUES (4, 7, 301, 'SERIES', 3, NULL, 0, 1)")
        db.execSQL("INSERT INTO favorites VALUES (5, 7, 999, 'LIVE', 4, NULL, 0, 1)") // orphan
        db.execSQL("INSERT INTO favorites VALUES (6, 8, 100, 'LIVE', 0, NULL, 0, 1)") // other provider's row id

        migrate()

        assertThat(favoriteKeys()).containsExactly(
            1L, listOf("5001", null, "News", "http://h/live/5001.ts"),
            2L, listOf("6001", null, "Film", "http://h/movie/6001.mp4"),
            3L, listOf("jf-guid", null, "Show", null),
            4L, listOf("71", null, "Numeric Show", null),
            5L, listOf(null, null, null, null),
            6L, listOf(null, null, null, null)
        )
        db.query("SELECT COUNT(*) FROM favorites WHERE catalog_missing_since IS NOT NULL").use { cursor ->
            cursor.moveToFirst()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        assertForeignKeysClean()
    }

    @Test
    fun `backfills history keys, including the parent of an episode whose row is gone`() {
        seedCatalog()
        db.execSQL(
            "INSERT INTO playback_history VALUES (1, 400, 'SERIES_EPISODE', 7, 'Pilot', NULL, 'http://h/ep/9001.mkv', " +
                "10, 100, 5, 1, 'IN_PROGRESS', 300, 1, 1)"
        )
        // Orphan episode history: episode row 401 is gone, series 301 survives.
        db.execSQL(
            "INSERT INTO playback_history VALUES (2, 401, 'SERIES_EPISODE', 7, 'Gone', NULL, 'http://h/ep/gone.mkv', " +
                "10, 100, 6, 1, 'IN_PROGRESS', 301, 1, 2)"
        )
        db.execSQL(
            "INSERT INTO playback_history VALUES (3, 999, 'MOVIE', 7, 'Lost film', NULL, 'http://h/movie/lost.mp4', " +
                "0, 0, 7, 1, 'IN_PROGRESS', NULL, NULL, NULL)"
        )
        db.execSQL(
            "INSERT INTO playback_history VALUES (4, 100, 'LIVE', 7, 'News', NULL, 'http://h/live/5001.ts', " +
                "0, 0, 8, 3, 'IN_PROGRESS', NULL, NULL, NULL)"
        )

        migrate()

        db.query(
            "SELECT id, remote_content_id, parent_remote_content_id, title, stream_url FROM playback_history ORDER BY id"
        ).use { cursor ->
            val rows = buildList {
                while (cursor.moveToNext()) {
                    add(listOf(cursor.getLong(0).toString(), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4)))
                }
            }
            assertThat(rows).containsExactly(
                listOf("1", "9001", "jf-guid", "Pilot", "http://h/ep/9001.mkv"),
                listOf("2", null, "71", "Gone", "http://h/ep/gone.mkv"),
                listOf("3", null, null, "Lost film", "http://h/movie/lost.mp4"),
                listOf("4", "5001", null, "News", "http://h/live/5001.ts")
            ).inOrder()
        }
        assertForeignKeysClean()
    }

    @Test
    fun `rebuilds channel preferences owned by the provider and keeps them when the channel goes`() {
        seedCatalog()
        db.execSQL("INSERT INTO channel_preferences VALUES (11, 100, '16:9', 120, 77)")

        migrate()

        db.query(
            "SELECT id, provider_id, channel_id, remote_content_id, match_title, catalog_missing_since, " +
                "aspect_ratio, audio_video_offset_ms, updated_at FROM channel_preferences"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getLong(0)).isEqualTo(11L)
            assertThat(cursor.getLong(1)).isEqualTo(7L)
            assertThat(cursor.getLong(2)).isEqualTo(100L)
            assertThat(cursor.getString(3)).isEqualTo("5001")
            assertThat(cursor.getString(4)).isEqualTo("News")
            assertThat(cursor.isNull(5)).isTrue()
            assertThat(cursor.getString(6)).isEqualTo("16:9")
            assertThat(cursor.getInt(7)).isEqualTo(120)
            assertThat(cursor.getLong(8)).isEqualTo(77L)
            assertThat(cursor.moveToNext()).isFalse()
        }
        db.query("PRAGMA index_list(channel_preferences)").use { cursor ->
            val indices = buildMap { while (cursor.moveToNext()) put(cursor.getString(1), cursor.getInt(2)) }
            assertThat(indices).containsAtLeast(
                "index_channel_preferences_channel_id", 1,
                "index_channel_preferences_provider_id", 0,
                "index_channel_preferences_provider_id_remote_content_id", 0
            )
        }
        db.query("PRAGMA foreign_key_list(channel_preferences)").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(2)).isEqualTo("providers")
            assertThat(cursor.getString(6)).isEqualTo("CASCADE")
            assertThat(cursor.moveToNext()).isFalse()
        }

        // No longer cascades with the channel row; still cascades with the provider.
        db.execSQL("DELETE FROM channels WHERE id = 100")
        assertThat(count("channel_preferences")).isEqualTo(1)
        db.execSQL("DELETE FROM providers WHERE id = 7")
        assertThat(count("channel_preferences")).isEqualTo(0)
        assertForeignKeysClean()
    }

    @Test
    fun `adds m3u identity version defaulting to the legacy formula`() {
        db.execSQL("INSERT INTO providers (id) VALUES (7)")
        db.execSQL(
            "INSERT INTO sync_metadata VALUES (7, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 'NONE', 'UNKNOWN', " +
                "0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)"
        )

        migrate()

        db.query("PRAGMA table_info(sync_metadata)").use { cursor ->
            val columns = buildMap {
                while (cursor.moveToNext()) put(cursor.getString(1), Triple(cursor.getString(2), cursor.getInt(3), cursor.getString(4)))
            }
            assertThat(columns["m3u_identity_version"]).isEqualTo(Triple("INTEGER", 1, "1"))
        }
        db.query("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = 7").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(1)
        }
    }

    /**
     * What Room's validation compares on open: columns, indices and foreign keys of the migrated
     * tables must equal the exported v95 schema (built here from 95.json).
     */
    @Test
    fun `migrated exported v94 schema matches exported v95 schema`() {
        val migrated = openFromExportedSchema(94)
        val expected = openFromExportedSchema(95)
        try {
            StreamVaultDatabaseMigrationRegistry.v94To95.single().migrate(migrated.writableDatabase)
            listOf("favorites", "playback_history", "channel_preferences", "sync_metadata").forEach { table ->
                assertThat(describe(migrated.writableDatabase, table))
                    .isEqualTo(describe(expected.writableDatabase, table))
            }
        } finally {
            migrated.close()
            expected.close()
        }
    }

    private fun openFromExportedSchema(version: Int): SupportSQLiteOpenHelper {
        val tables = setOf(
            "providers", "channels", "movies", "series", "episodes", "virtual_groups",
            "favorites", "playback_history", "channel_preferences", "sync_metadata"
        )
        val schema = com.google.gson.JsonParser.parseString(
            java.io.File("schemas/com.streamvault.data.local.StreamVaultDatabase/$version.json").readText()
        ).asJsonObject.getAsJsonObject("database")
        val statements = schema.getAsJsonArray("entities").map { it.asJsonObject }
            .filter { it.get("tableName").asString in tables }
            .flatMap { entity ->
                val table = entity.get("tableName").asString
                val indices = entity.getAsJsonArray("indices")?.map { it.asJsonObject.get("createSql").asString }.orEmpty()
                (listOf(entity.get("createSql").asString) + indices).map { sql -> sql.replace("\${TABLE_NAME}", table) }
            }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        statements.forEach { sql -> db.execSQL(sql) }
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase
        return helper
    }

    private fun describe(db: SupportSQLiteDatabase, table: String): List<String> {
        fun rows(sql: String, columns: List<String>): List<String> = db.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(columns.joinToString("|") { name -> cursor.getString(cursor.getColumnIndexOrThrow(name)).orEmpty() })
                }
            }
        }
        val columns = rows("PRAGMA table_info(`$table`)", listOf("name", "type", "notnull", "dflt_value", "pk"))
            .map { "column:$it" }
        val indices = rows("PRAGMA index_list(`$table`)", listOf("name", "unique"))
            .filterNot { it.startsWith("sqlite_autoindex") }
            .map { entry ->
                val name = entry.substringBefore('|')
                "index:$entry:" + rows("PRAGMA index_info(`$name`)", listOf("name")).joinToString(",")
            }
        val foreignKeys = rows(
            "PRAGMA foreign_key_list(`$table`)",
            listOf("table", "from", "to", "on_update", "on_delete")
        ).map { "fk:$it" }
        return (columns + indices + foreignKeys).sorted()
    }

    private fun migrate() = StreamVaultDatabaseMigrationRegistry.v94To95.single().migrate(db)

    private fun seedCatalog() {
        db.execSQL("INSERT INTO providers (id) VALUES (7)")
        db.execSQL("INSERT INTO providers (id) VALUES (8)")
        db.execSQL("INSERT INTO channels (id, stream_id, name, stream_url, provider_id) VALUES (100, 5001, 'News', 'http://h/live/5001.ts', 7)")
        db.execSQL("INSERT INTO movies (id, stream_id, name, stream_url, provider_id) VALUES (200, 6001, 'Film', 'http://h/movie/6001.mp4', 7)")
        db.execSQL("INSERT INTO series (id, series_id, provider_series_id, name, provider_id) VALUES (300, 70, 'jf-guid', 'Show', 7)")
        db.execSQL("INSERT INTO series (id, series_id, provider_series_id, name, provider_id) VALUES (301, 71, '  ', 'Numeric Show', 7)")
        db.execSQL(
            "INSERT INTO episodes (id, episode_id, title, stream_url, series_id, provider_id) " +
                "VALUES (400, 9001, 'Pilot', 'http://h/ep/9001.mkv', 300, 7)"
        )
    }

    private fun favoriteKeys(): Map<Long, List<String?>> =
        db.query("SELECT id, remote_content_id, parent_remote_content_id, match_title, match_url FROM favorites").use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    put(cursor.getLong(0), (1..4).map { if (cursor.isNull(it)) null else cursor.getString(it) })
                }
            }
        }

    private fun count(table: String): Int = db.query("SELECT COUNT(*) FROM $table").use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    private fun assertForeignKeysClean() {
        db.query("PRAGMA foreign_key_check").use { cursor -> assertThat(cursor.moveToFirst()).isFalse() }
    }

    private fun createV94Tables(db: SupportSQLiteDatabase) {
        // Catalog tables reduced to the referenced columns; user tables are the exact v94 DDL
        // from schemas/.../94.json.
        db.execSQL("CREATE TABLE providers (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
        db.execSQL(
            "CREATE TABLE channels (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, stream_id INTEGER NOT NULL, " +
                "name TEXT NOT NULL, stream_url TEXT NOT NULL, provider_id INTEGER NOT NULL, " +
                "FOREIGN KEY(provider_id) REFERENCES providers(id) ON DELETE CASCADE)"
        )
        db.execSQL(
            "CREATE TABLE movies (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, stream_id INTEGER NOT NULL, " +
                "name TEXT NOT NULL, stream_url TEXT NOT NULL, provider_id INTEGER NOT NULL, " +
                "FOREIGN KEY(provider_id) REFERENCES providers(id) ON DELETE CASCADE)"
        )
        db.execSQL(
            "CREATE TABLE series (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, series_id INTEGER NOT NULL, " +
                "provider_series_id TEXT, name TEXT NOT NULL, provider_id INTEGER NOT NULL, " +
                "FOREIGN KEY(provider_id) REFERENCES providers(id) ON DELETE CASCADE)"
        )
        db.execSQL(
            "CREATE TABLE episodes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, episode_id INTEGER NOT NULL, " +
                "title TEXT NOT NULL, stream_url TEXT NOT NULL, series_id INTEGER NOT NULL, provider_id INTEGER NOT NULL, " +
                "FOREIGN KEY(provider_id) REFERENCES providers(id) ON DELETE CASCADE, " +
                "FOREIGN KEY(series_id) REFERENCES series(id) ON DELETE CASCADE)"
        )
        db.execSQL(
            "CREATE TABLE virtual_groups (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, provider_id INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `favorites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `provider_id` INTEGER NOT NULL, " +
                "`content_id` INTEGER NOT NULL, `content_type` TEXT NOT NULL, `position` INTEGER NOT NULL, `group_id` INTEGER, " +
                "`group_key` INTEGER NOT NULL, `added_at` INTEGER NOT NULL, FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`group_id`) REFERENCES `virtual_groups`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE SET NULL )"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorites_provider_id_content_id_content_type_group_key` " +
                "ON `favorites` (`provider_id`, `content_id`, `content_type`, `group_key`)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `playback_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `content_id` INTEGER NOT NULL, " +
                "`content_type` TEXT NOT NULL, `provider_id` INTEGER NOT NULL, `title` TEXT NOT NULL, `poster_url` TEXT, " +
                "`stream_url` TEXT NOT NULL, `resume_position_ms` INTEGER NOT NULL, `total_duration_ms` INTEGER NOT NULL, " +
                "`last_watched_at` INTEGER NOT NULL, `watch_count` INTEGER NOT NULL, `watched_status` TEXT NOT NULL, " +
                "`series_id` INTEGER, `season_number` INTEGER, `episode_number` INTEGER, FOREIGN KEY(`provider_id`) " +
                "REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_playback_history_content_id_content_type_provider_id` " +
                "ON `playback_history` (`content_id`, `content_type`, `provider_id`)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `channel_preferences` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`channel_id` INTEGER NOT NULL, `aspect_ratio` TEXT, `audio_video_offset_ms` INTEGER, `updated_at` INTEGER NOT NULL, " +
                "FOREIGN KEY(`channel_id`) REFERENCES `channels`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_channel_preferences_channel_id` ON `channel_preferences` (`channel_id`)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_metadata` (`provider_id` INTEGER NOT NULL, `last_live_sync` INTEGER NOT NULL, " +
                "`last_live_success` INTEGER NOT NULL, `last_movie_sync` INTEGER NOT NULL, `last_series_sync` INTEGER NOT NULL, " +
                "`last_series_success` INTEGER NOT NULL, `last_epg_sync` INTEGER NOT NULL, `last_epg_success` INTEGER NOT NULL, " +
                "`last_movie_attempt` INTEGER NOT NULL, `last_movie_success` INTEGER NOT NULL, `last_movie_partial` INTEGER NOT NULL, " +
                "`live_count` INTEGER NOT NULL, `movie_count` INTEGER NOT NULL, `series_count` INTEGER NOT NULL, " +
                "`epg_count` INTEGER NOT NULL, `last_sync_status` TEXT NOT NULL, `movie_sync_mode` TEXT NOT NULL, " +
                "`movie_warnings_count` INTEGER NOT NULL, `movie_catalog_stale` INTEGER NOT NULL, " +
                "`live_avoid_full_until` INTEGER NOT NULL, `movie_avoid_full_until` INTEGER NOT NULL, " +
                "`series_avoid_full_until` INTEGER NOT NULL, `live_sequential_failures_remembered` INTEGER NOT NULL, " +
                "`live_healthy_sync_streak` INTEGER NOT NULL, `movie_parallel_failures_remembered` INTEGER NOT NULL, " +
                "`movie_healthy_sync_streak` INTEGER NOT NULL, `series_sequential_failures_remembered` INTEGER NOT NULL, " +
                "`series_healthy_sync_streak` INTEGER NOT NULL, PRIMARY KEY(`provider_id`), FOREIGN KEY(`provider_id`) " +
                "REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
    }
}
