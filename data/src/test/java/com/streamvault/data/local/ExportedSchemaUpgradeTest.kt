package com.streamvault.data.local

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Upgrade safety for every committed Room schema export below the current version: a database
 * built exactly as N.json describes it (tables, columns, defaults, keys, indices, foreign keys,
 * FTS triggers, setup queries), seeded with one provider and its user data, is opened through the
 * production builder shape (StreamVaultDatabaseMigrationRegistry.all, no destructive fallback).
 * Room runs the chain and validates against the compiled v95 schema; the test then checks that
 * the user data survived, the v95 stable keys were backfilled, foreign keys are clean, no stale
 * table or trigger is left behind, and the catalog FTS triggers still work on real writes.
 *
 * v2 was never exported and therefore is not covered here (see DATABASE_MIGRATION_INVARIANTS.md).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ExportedSchemaUpgradeTest(private val startVersion: Int) {

    @Test
    fun seededDatabaseUpgradesToCurrentAndKeepsUserData() {
        if (startVersion == 88) {
            // 88.json uses `remove_diacritics=2`, which needs SQLite 3.27+ (API 30+ on devices).
            assumeTrue("SQLite ${sqliteVersion()} cannot create schema v88", sqliteAtLeast(3, 27))
        }
        val context = RuntimeEnvironment.getApplication()
        val name = "upgrade-from-v$startVersion.db"
        val origin = ExportedSchemas.load(startVersion)
        val target = ExportedSchemas.load(STREAM_VAULT_DATABASE_VERSION)
        lateinit var seeded: Set<String>
        origin.createDatabaseFile(context, name) { schema ->
            seeded = LegacyUserDataSeed.write(this, schema)
            assertWithMessage("v$startVersion fixture itself violates foreign keys")
                .that(foreignKeyViolations()).isEmpty()
        }

        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = try {
                room.openHelper.writableDatabase
            } catch (error: Throwable) {
                throw AssertionError("Upgrade from exported schema v$startVersion to v$STREAM_VAULT_DATABASE_VERSION failed", error)
            }
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.stringQuery("SELECT identity_hash FROM room_master_table WHERE id = 42"))
                .isEqualTo(target.identityHash)

            assertUserDataSurvived(db, seeded)
            assertWithMessage("foreign_key_check after upgrade from v$startVersion")
                .that(db.foreignKeyViolations()).isEmpty()
            assertNoLeftoverTablesOrTriggers(db, target)
            assertCatalogWritesAndSearchStillWork(db, target)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private fun assertUserDataSurvived(db: SupportSQLiteDatabase, seeded: Set<String>) {
        fun count(sql: String): Long = db.longQuery(sql)
        val label = "upgrade from v$startVersion"

        assertWithMessage("$label: provider row").that(
            count("SELECT COUNT(*) FROM providers WHERE id = ${LegacyUserDataSeed.PROVIDER_ID} AND name = 'Seed Provider' AND type = 'XTREAM_CODES'")
        ).isEqualTo(1L)
        assertWithMessage("$label: provider typed configuration").that(
            count("SELECT COUNT(*) FROM provider_configs WHERE provider_id = ${LegacyUserDataSeed.PROVIDER_ID} AND type = 'XTREAM_CODES'")
        ).isEqualTo(1L)

        // Catalog rows may be renumbered by early rebuilds (v8 -> v9), so join by provider key.
        assertWithMessage("$label: channel").that(count("SELECT COUNT(*) FROM channels WHERE stream_id = 101")).isEqualTo(1L)
        assertWithMessage("$label: movie").that(count("SELECT COUNT(*) FROM movies WHERE stream_id = 202")).isEqualTo(1L)
        assertWithMessage("$label: series").that(count("SELECT COUNT(*) FROM series WHERE series_id = 250")).isEqualTo(1L)
        assertWithMessage("$label: episode").that(count("SELECT COUNT(*) FROM episodes WHERE episode_id = 260")).isEqualTo(1L)
        assertWithMessage("$label: custom group").that(count("SELECT COUNT(*) FROM virtual_groups WHERE name = 'Seed Group'")).isEqualTo(1L)

        assertWithMessage("$label: favorites kept").that(count("SELECT COUNT(*) FROM favorites")).isEqualTo(2L)
        assertWithMessage("$label: movie favorite still points at its movie and got its stable key").that(
            count(
                "SELECT COUNT(*) FROM favorites f JOIN movies m ON m.id = f.content_id " +
                    "WHERE f.content_type = 'MOVIE' AND m.stream_id = 202 AND f.provider_id = ${LegacyUserDataSeed.PROVIDER_ID} " +
                    "AND f.remote_content_id = '202' AND f.catalog_missing_since IS NULL"
            )
        ).isEqualTo(1L)
        assertWithMessage("$label: live favorite still points at its channel and got its stable key").that(
            count(
                "SELECT COUNT(*) FROM favorites f JOIN channels c ON c.id = f.content_id " +
                    "WHERE f.content_type = 'LIVE' AND c.stream_id = 101 AND f.provider_id = ${LegacyUserDataSeed.PROVIDER_ID} " +
                    "AND f.remote_content_id = '101' AND f.catalog_missing_since IS NULL"
            )
        ).isEqualTo(1L)

        if ("playback_history" in seeded) {
            assertWithMessage("$label: playback history").that(
                count(
                    "SELECT COUNT(*) FROM playback_history h JOIN movies m ON m.id = h.content_id " +
                        "WHERE h.content_type = 'MOVIE' AND m.stream_id = 202 AND h.resume_position_ms = 321000 " +
                        "AND h.provider_id = ${LegacyUserDataSeed.PROVIDER_ID} AND h.remote_content_id = '202' " +
                        "AND h.catalog_missing_since IS NULL"
                )
            ).isEqualTo(1L)
        }
        if ("channel_preferences" in seeded) {
            assertWithMessage("$label: channel preference").that(
                count(
                    "SELECT COUNT(*) FROM channel_preferences p JOIN channels c ON c.id = p.channel_id " +
                        "WHERE c.stream_id = 101 AND p.aspect_ratio = '16:9' AND p.provider_id = ${LegacyUserDataSeed.PROVIDER_ID} " +
                        "AND p.remote_content_id = '101' AND p.catalog_missing_since IS NULL"
                )
            ).isEqualTo(1L)
        }
        if ("sync_metadata" in seeded) {
            assertWithMessage("$label: sync metadata").that(
                count("SELECT COUNT(*) FROM sync_metadata WHERE provider_id = ${LegacyUserDataSeed.PROVIDER_ID} AND m3u_identity_version = 1")
            ).isEqualTo(1L)
        }
        if ("search_history" in seeded) {
            assertWithMessage("$label: search history").that(
                count("SELECT COUNT(*) FROM search_history WHERE query = 'seed search'")
            ).isEqualTo(1L)
        }
    }

    private fun assertNoLeftoverTablesOrTriggers(db: SupportSQLiteDatabase, target: ExportedSchema) {
        val ftsTables = target.tables.values.filter { it.isFts }.map { it.name }
        val tables = db.stringColumn("SELECT name FROM sqlite_master WHERE type = 'table'").filterNot { name ->
            name in target.tables || name in INTERNAL_TABLES || name.startsWith("sqlite_") ||
                ftsTables.any { fts -> name.startsWith("${fts}_") }
        }
        assertWithMessage("tables left behind by the upgrade from v$startVersion").that(tables).isEmpty()

        val expectedTriggers = target.tables.values.flatMap { it.contentSyncTriggers }
            .map { sql -> sql.substringAfter("EXISTS ").substringBefore(' ').trim('`') } +
            // Not in Room's export: created by migration 108 to 109.
            SearchIndexSchema.CATALOG_TABLES.flatMap { table -> listOf("ai", "au", "ad").map { "search_index_${table}_${it}_v1" } }
        assertWithMessage("triggers after the upgrade from v$startVersion")
            .that(db.stringColumn("SELECT name FROM sqlite_master WHERE type = 'trigger'"))
            .containsExactlyElementsIn(expectedTriggers)
    }

    /** Stale triggers or FTS indexes would only fail at runtime: insert, rename, search, delete. */
    private fun assertCatalogWritesAndSearchStillWork(db: SupportSQLiteDatabase, target: ExportedSchema) {
        assertWithMessage("migrated channel is searchable after the upgrade from v$startVersion").that(
            db.longQuery(
                "SELECT stream_id FROM channels WHERE id IN (SELECT docid FROM channels_fts WHERE channels_fts MATCH 'seed*')"
            )
        ).isEqualTo(101L)
        assertWithMessage("migrated movie is searchable after the upgrade from v$startVersion").that(
            db.longQuery("SELECT stream_id FROM movies WHERE id IN (SELECT docid FROM movies_fts WHERE movies_fts MATCH 'seed*')")
        ).isEqualTo(202L)
        assertWithMessage("migrated series is searchable after the upgrade from v$startVersion").that(
            db.longQuery("SELECT series_id FROM series WHERE id IN (SELECT docid FROM series_fts WHERE series_fts MATCH 'seed*')")
        ).isEqualTo(250L)

        target.insert(
            db,
            "channels",
            LegacyUserDataSeed.channelValues(id = 9_001, streamId = 9_101, name = "Fresh Arrival")
        )
        db.execSQL("UPDATE channels SET name = 'Fresh Renamed' WHERE id = 9001")
        assertThat(db.longQuery("SELECT docid FROM channels_fts WHERE channels_fts MATCH 'renamed'")).isEqualTo(9_001L)
        db.execSQL("DELETE FROM channels WHERE id = 9001")
        assertThat(db.longQuery("SELECT COUNT(*) FROM channels_fts WHERE channels_fts MATCH 'renamed'")).isEqualTo(0L)
    }

    private fun sqliteVersion(): String = SQLiteDatabase.create(null).use { database ->
        database.rawQuery("SELECT sqlite_version()", null).use { cursor -> cursor.moveToFirst(); cursor.getString(0) }
    }

    private fun sqliteAtLeast(major: Int, minor: Int): Boolean {
        val parts = sqliteVersion().split('.').map { it.toIntOrNull() ?: 0 }
        return parts[0] > major || (parts[0] == major && parts.getOrElse(1) { 0 } >= minor)
    }

    companion object {
        private val INTERNAL_TABLES = setOf("android_metadata", "room_master_table")

        /**
         * Exports 67–71 come from a development branch whose `providers` table lacks the
         * catalog_layout columns that v66 already had; the production migration chain never
         * produces those shapes (66 → 72 keeps the columns), and no release shipped them
         * (releases went from v62 to v76, see ShippedDatabaseVersionsTest). Upgrades that real
         * users can hit — every version ≤ 66 and every shipped version — are still covered here.
         */
        private val UNSHIPPED_DIVERGENT_EXPORTS = setOf(67, 68, 69, 70, 71)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "v{0} -> current")
        fun versions(): List<Array<Any>> = ExportedSchemas.exportedVersions()
            .filter { it < STREAM_VAULT_DATABASE_VERSION && it !in UNSHIPPED_DIVERGENT_EXPORTS }
            .map { arrayOf<Any>(it) }
    }
}

/**
 * One Xtream provider with a category, channel, movie, series, episode, custom group, two
 * favorites, movie playback history, a channel preference, sync metadata and a search, written
 * into whichever of those tables exist at the origin version.
 */
internal object LegacyUserDataSeed {
    const val PROVIDER_ID = 1L

    /** Writes the seed; returns the names of the tables that existed and were written. */
    fun write(db: SupportSQLiteDatabase, schema: ExportedSchema): Set<String> {
        val written = LinkedHashSet<String>()
        fun put(table: String, values: Map<String, Any?>) {
            if (schema.insert(db, table, values)) written += table
        }
        put(
            "providers",
            mapOf(
                "id" to PROVIDER_ID, "name" to "Seed Provider", "type" to "XTREAM_CODES",
                "server_url" to "https://seed.invalid", "username" to "seed-user", "password" to "seed-pass",
                "m3u_url" to "", "epg_url" to "", "is_active" to 1, "max_connections" to 1,
                "allowed_output_formats_json" to "[]", "epg_sync_mode" to "BACKGROUND",
                "guide_source_policy" to "AUTO", "channel_logo_source_policy" to "SUPPLIER_PREFERRED",
                "xtream_live_sync_mode" to "AUTO", "status" to "ACTIVE", "last_synced_at" to 1_234L,
                "created_at" to 5_678L
            )
        )
        put(
            "provider_configs",
            mapOf(
                "provider_id" to PROVIDER_ID, "type" to "XTREAM_CODES", "schema_version" to 1,
                "configuration_generation" to 0, "identity_key" to "seed-identity",
                "encrypted_config_json" to "{\"serverUrl\":\"https://seed.invalid\",\"username\":\"seed-user\",\"password\":\"seed-pass\",\"schemaVersion\":1}",
                "guide_source_policy" to "AUTO", "channel_logo_source_policy" to "SUPPLIER_PREFERRED",
                "updated_at" to 1_234L
            )
        )
        put(
            "provider_account_runtime",
            mapOf(
                "provider_id" to PROVIDER_ID, "max_connections" to 1, "allowed_output_formats_json" to "[]",
                "observed_at" to 1_234L
            )
        )
        put(
            "categories",
            mapOf(
                "id" to 10L, "category_id" to 100L, "name" to "Seed Category", "type" to "LIVE",
                "provider_id" to PROVIDER_ID, "sync_fingerprint" to "seed"
            )
        )
        put("channels", channelValues(id = 11L, streamId = 101L, name = "Seed Channel"))
        put(
            "movies",
            mapOf(
                "id" to 20L, "stream_id" to 202L, "name" to "Seed Movie", "stream_url" to "https://seed.invalid/movie/202.mp4",
                "duration_seconds" to 7_200, "rating" to 8.0, "provider_id" to PROVIDER_ID, "watch_progress" to 321_000L,
                "watch_count" to 2, "last_watched_at" to 999L, "cache_state" to "DETAIL_HYDRATED", "sync_fingerprint" to "seed"
            )
        )
        put(
            "series",
            mapOf(
                "id" to 25L, "series_id" to 250L, "provider_series_id" to "250", "name" to "Seed Series", "rating" to 7.0,
                "last_modified" to 1L, "provider_id" to PROVIDER_ID, "cache_state" to "DETAIL_HYDRATED",
                "catalog_origin" to "NATIVE", "sync_fingerprint" to "seed"
            )
        )
        put(
            "episodes",
            mapOf(
                "id" to 26L, "episode_id" to 260L, "title" to "Seed Episode", "episode_number" to 1, "season_number" to 1,
                "stream_url" to "https://seed.invalid/series/260.mkv", "duration_seconds" to 1_800, "series_id" to 25L,
                "provider_id" to PROVIDER_ID
            )
        )
        put(
            "virtual_groups",
            mapOf(
                "id" to 30L, "provider_id" to PROVIDER_ID, "name" to "Seed Group", "position" to 1,
                "created_at" to 100L, "content_type" to "MOVIE"
            )
        )
        put(
            "favorites",
            mapOf(
                "id" to 31L, "provider_id" to PROVIDER_ID, "content_id" to 20L, "content_type" to "MOVIE",
                "position" to 1, "group_id" to null, "group_key" to 0L, "added_at" to 100L,
                // Stable keys exist from v95 on (a v95 device already has them); older shapes ignore them.
                "remote_content_id" to "202"
            )
        )
        put(
            "favorites",
            mapOf(
                "id" to 32L, "provider_id" to PROVIDER_ID, "content_id" to 11L, "content_type" to "LIVE",
                "position" to 2, "group_id" to null, "group_key" to 0L, "added_at" to 101L,
                "remote_content_id" to "101"
            )
        )
        put(
            "playback_history",
            mapOf(
                "id" to 40L, "content_id" to 20L, "content_type" to "MOVIE", "provider_id" to PROVIDER_ID,
                "title" to "Seed Movie", "stream_url" to "https://seed.invalid/movie/202.mp4",
                "resume_position_ms" to 321_000L, "total_duration_ms" to 7_200_000L, "last_watched_at" to 999L,
                "watch_count" to 2, "watched_status" to "IN_PROGRESS", "remote_content_id" to "202"
            )
        )
        put(
            "channel_preferences",
            // provider_id exists from v95 on (ignored by older shapes); v95 owns the row by provider.
            mapOf(
                "id" to 12L, "provider_id" to PROVIDER_ID, "channel_id" to 11L, "aspect_ratio" to "16:9",
                "audio_video_offset_ms" to 250, "updated_at" to 9_000L, "remote_content_id" to "101"
            )
        )
        put(
            "sync_metadata",
            mapOf(
                "provider_id" to PROVIDER_ID, "last_live_sync" to 11L, "last_live_success" to 12L,
                "last_movie_sync" to 22L, "last_series_sync" to 33L, "last_epg_sync" to 44L,
                "live_count" to 1, "movie_count" to 1, "series_count" to 1, "last_sync_status" to "SUCCESS",
                "movie_sync_mode" to "UNKNOWN"
            )
        )
        put(
            "search_history",
            mapOf(
                "id" to 50L, "query" to "seed search", "content_scope" to "MOVIES", "provider_id" to PROVIDER_ID,
                "used_at" to 5_000L, "use_count" to 3
            )
        )
        return written
    }

    fun channelValues(id: Long, streamId: Long, name: String): Map<String, Any?> = mapOf(
        "id" to id, "stream_id" to streamId, "name" to name, "stream_url" to "https://seed.invalid/live/$streamId.ts",
        "number" to streamId.toInt(), "category_id" to 100L, "provider_id" to PROVIDER_ID, "logical_group_id" to "",
        "sync_fingerprint" to "seed"
    )
}
