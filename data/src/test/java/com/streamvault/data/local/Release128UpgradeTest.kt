package com.streamvault.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Upgrades from 1.2.8 (schema v97, also shipped by 1.2.7) through the production registry. */
@RunWith(RobolectricTestRunner::class)
class Release128UpgradeTest {
    private val context = RuntimeEnvironment.getApplication()
    private val origin = ExportedSchemas.load(RELEASE_VERSION)

    @Test
    fun `a filled row in every table survives with every value unchanged`() {
        val name = "release-128-every-table.db"
        val tables = origin.tables.values.filterNot { it.isFts }
        lateinit var before: Map<String, List<String?>>
        origin.createDatabaseFile(context, name) { schema ->
            // The value 1 everywhere also satisfies every foreign key, whichever column it points at.
            tables.forEach { table ->
                schema.insert(this, table.name, table.fields.associate { field ->
                    field.columnName to when (field.affinity.uppercase()) {
                        "INTEGER" -> 1L
                        "REAL" -> 1.5
                        else -> "1"
                    }
                })
            }
            before = tables.associate { it.name to row(it) }
        }

        withUpgraded(name) { db ->
            tables.forEach { table ->
                assertWithMessage(table.name).that(db.row(table)).isEqualTo(before.getValue(table.name))
            }
            assertThat(db.foreignKeyViolations()).isEmpty()
        }
    }

    @Test
    fun `user state from 1_2_8 is kept, converted and searchable, and the database reopens`() {
        val name = "release-128-user-state.db"
        origin.createDatabaseFile(context, name) { schema ->
            fun put(table: String, vararg values: Pair<String, Any?>) = check(schema.insert(this, table, values.toMap()))
            listOf(1L to "XTREAM_CODES", 2L to "STALKER_PORTAL", 3L to "M3U").forEach { (id, type) ->
                put("providers", "id" to id, "name" to "P$id", "type" to type)
                put(
                    "provider_configs", "provider_id" to id, "type" to type, "identity_key" to "key-$id",
                    "configuration_generation" to 7L, "guide_source_policy" to "AUTO", "encrypted_config_json" to
                        """{"serverUrl":"https://h/$id","password":"enc:v1:a/b+c==","epgSyncMode":"SKIP","guideSourcePolicy":"AUTO"}"""
                )
            }
            put("movies", "id" to 20L, "stream_id" to 202L, "name" to "Élite Movie", "provider_id" to 1L)
            put("series", "id" to 25L, "series_id" to 250L, "name" to "Some Show", "provider_id" to 1L)
            // 1.2.8 creates these at runtime, so the exported schema does not contain them.
            execSQL(MOVIE_GROUP_TRIGGER_128)
            put("vod_group_index_state", "provider_id" to 1L, "content_type" to "MOVIE", "dirty" to 0L)

            fun history(id: Long, contentId: Long, type: String, watchedAt: Long) = put(
                "playback_history", "id" to id, "provider_id" to 1L, "content_id" to contentId, "content_type" to type,
                "last_watched_at" to watchedAt, "resume_position_ms" to id * 1_000
            )
            history(1, 20, "MOVIE", 100)
            history(2, 26, "SERIES_EPISODE", 100)
            history(3, 26, "EPISODE", 200)
            history(4, 27, "EPISODE", 100)
            history(5, 27, "SERIES_EPISODE", 100)
            // Same id as a movie and a channel: different items, both stay.
            history(6, 20, "LIVE", 300)

            fun download(id: String, seriesId: Long, source: String) = put(
                "downloads", "id" to id, "provider_id" to 1L, "content_type" to "SERIES_EPISODE",
                "source_type" to source, "series_id" to seriesId, "status" to "COMPLETED"
            )
            download("known", 25, "PROVIDER")
            download("gone", 999, "PROVIDER")
            download("addon", 25, "STREMIO")
            put("combined_m3u_profiles", "id" to 5L, "name" to "Combined", "enabled" to 1L)
        }

        withUpgraded(name) { db ->
            listOf(1, 2, 3).forEach { id ->
                val json = JSONObject(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = $id")!!)
                assertThat(json.getString("password")).isEqualTo("enc:v1:a/b+c==")
                assertThat(json.getString("serverUrl")).isEqualTo("https://h/$id")
                assertThat(json.getString("epgSyncMode")).isEqualTo(if (id == 3) "SKIP" else "BACKGROUND")
                assertThat(db.stringQuery("SELECT guide_source_policy FROM provider_configs WHERE provider_id = $id"))
                    .isEqualTo(if (id == 3) "AUTO" else "EXTERNAL_ONLY")
            }
            assertThat(db.longQuery("SELECT COUNT(*) FROM provider_configs WHERE configuration_generation = 7")).isEqualTo(3L)
            assertThat(
                db.stringColumn("SELECT id || ':' || content_type || ':' || resume_position_ms FROM playback_history ORDER BY id")
            ).containsExactly("1:MOVIE:1000", "3:SERIES_EPISODE:3000", "5:SERIES_EPISODE:5000", "6:LIVE:6000").inOrder()
            assertThat(db.stringColumn("SELECT id || ':' || COALESCE(series_name, '-') FROM downloads ORDER BY id"))
                .containsExactly("addon:-", "gone:-", "known:Some Show").inOrder()
            assertThat(
                db.longQuery(
                    "SELECT COUNT(*) FROM combined_m3u_profiles WHERE id = 5 AND merge_live_categories = 1 " +
                        "AND include_movies = 0 AND include_series = 0"
                )
            ).isEqualTo(1L)
            // Filling sort_name must not mark duplicate groups stale, and search must still find the title.
            assertThat(db.longQuery("SELECT dirty FROM vod_group_index_state WHERE provider_id = 1")).isEqualTo(0L)
            db.execSQL("UPDATE movies SET name = 'Renamed Movie' WHERE id = 20")
            assertThat(db.longQuery("SELECT docid FROM movies_fts WHERE movies_fts MATCH 'renamed'")).isEqualTo(20L)
            assertThat(db.longQuery("SELECT dirty FROM vod_group_index_state WHERE provider_id = 1")).isEqualTo(1L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        }
    }

    /** Without the content_id lookup this step compares each row with the provider's whole history. */
    @Test
    fun `history dedupe looks rows up by content id`() {
        val name = "release-128-history-plan.db"
        origin.createDatabaseFile(context, name) {
            val plan = query("EXPLAIN QUERY PLAN ${FeatureMigrationsV98To99.dedupePlaybackHistorySql}").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("detail"))) }
            }
            val lookup = plan.single { "other" in it }
            assertThat(lookup).contains("index_playback_history_content_id_content_type_provider_id (content_id=?")
        }
        context.deleteDatabase(name)
    }

    /** Opens through Room (which validates the schema) twice: the second open must have nothing left to do. */
    private fun withUpgraded(name: String, check: (SupportSQLiteDatabase) -> Unit) {
        try {
            ExportedSchemas.openWithProductionRegistry(context, name).also { it.openHelper.writableDatabase }.close()
            val room = ExportedSchemas.openWithProductionRegistry(context, name)
            try {
                val db = room.openHelper.writableDatabase
                assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
                check(db)
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun SupportSQLiteDatabase.row(table: ExportedTable): List<String?> =
        query("SELECT ${table.columnNames.joinToString { "`$it`" }} FROM `${table.name}`").use { cursor ->
            assertWithMessage("rows in ${table.name}").that(cursor.count).isEqualTo(1)
            cursor.moveToFirst()
            List(cursor.columnCount, cursor::getString)
        }

    private companion object {
        const val RELEASE_VERSION = 97

        /** `vod_group_movies_au_v1` as 1.2.8 creates it. */
        const val MOVIE_GROUP_TRIGGER_128 =
            "CREATE TRIGGER IF NOT EXISTS vod_group_movies_au_v1 " +
                "AFTER UPDATE OF name, tmdb_id, release_date, year, duration_seconds, provider_id ON movies " +
                "WHEN OLD.name IS NOT NEW.name OR OLD.tmdb_id IS NOT NEW.tmdb_id " +
                "OR OLD.release_date IS NOT NEW.release_date OR OLD.year IS NOT NEW.year " +
                "OR OLD.duration_seconds IS NOT NEW.duration_seconds OR OLD.provider_id IS NOT NEW.provider_id BEGIN " +
                "UPDATE vod_group_index_state SET dirty = 1 WHERE provider_id IN (OLD.provider_id, NEW.provider_id) " +
                "AND content_type = 'MOVIE' AND dirty = 0; END"
    }
}
