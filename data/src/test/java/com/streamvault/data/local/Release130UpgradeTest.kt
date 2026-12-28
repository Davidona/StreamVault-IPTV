package com.streamvault.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.sync.SearchIndexBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/** Upgrades from 1.3.0 (schema v106) through the production registry, with the triggers a used install has. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Release130UpgradeTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `a filled row in every table survives and the database stays usable`() = runBlocking<Unit> {
        val name = "release-130-every-table.db"
        val origin = ExportedSchemas.load(RELEASE_VERSION)
        val tables = origin.tables.values.filterNot { it.isFts }
        lateinit var before: Map<String, List<String?>>
        origin.createDatabaseFile(context, name) { schema ->
            release130Triggers().forEach(::execSQL)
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

        // Twice: the second open must have nothing left to do.
        ExportedSchemas.openWithProductionRegistry(context, name).also { it.openHelper.writableDatabase }.close()
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            tables.forEach { table ->
                assertWithMessage(table.name).that(db.row(table)).isEqualTo(before.getValue(table.name))
            }
            assertThat(db.foreignKeyViolations()).isEmpty()
            assertThat(db.longQuery("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name GLOB '*vod_group_*_v1'"))
                .isEqualTo(12L)

            val idle = MutableStateFlow(false)
            SearchIndexBuilder(room, idle, idle, SearchIndexBuilder.Timing(startDelayMs = 0)).run()
            assertThat(db.longQuery("SELECT COUNT(*) FROM search_index_fill")).isEqualTo(0L)

            db.execSQL("UPDATE vod_group_index_state SET dirty = 0, content_type = 'MOVIE'")
            db.execSQL("UPDATE movies SET name = 'Renamed', search_name = 'renamed' WHERE id = 1")
            assertThat(db.longQuery("SELECT dirty FROM vod_group_index_state")).isEqualTo(1L)
            assertThat(db.longQuery("SELECT docid FROM movies_search_fts WHERE movies_search_fts MATCH 'renamed'")).isEqualTo(1L)

            db.execSQL("DELETE FROM providers WHERE id = 1")
            assertThat(db.longQuery("SELECT COUNT(*) FROM movies")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM movies_search_fts")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM recording_runs")).isEqualTo(1L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private fun SupportSQLiteDatabase.row(table: ExportedTable): List<String?> =
        query("SELECT ${table.columnNames.joinToString { "`$it`" }} FROM `${table.name}`").use { cursor ->
            assertWithMessage("rows in ${table.name}").that(cursor.count).isEqualTo(1)
            cursor.moveToFirst()
            List(cursor.columnCount, cursor::getString)
        }

    /** The triggers that 1.3.0 creates at runtime, so the exported schema does not contain them. */
    private fun release130Triggers(): List<String> {
        fun dirty(state: String, filter: String, type: String) =
            "UPDATE $state SET dirty = 1 WHERE $filter AND content_type = '$type' AND dirty = 0;"
        fun members(providers: String) =
            "profile_id IN (SELECT profile_id FROM combined_m3u_profile_members WHERE provider_id IN ($providers))"
        return listOf(
            Triple("movies", "MOVIE", listOf("name", "tmdb_id", "release_date", "year", "duration_seconds", "provider_id")),
            Triple("series", "SERIES", listOf("name", "tmdb_id", "release_date", "episode_run_time", "provider_id"))
        ).flatMap { (table, type, columns) ->
            val changed = columns.joinToString(" OR ") { "OLD.$it IS NOT NEW.$it" }
            listOf<Triple<String, String, (String) -> String>>(
                Triple("vod_group", "vod_group_index_state") { "provider_id IN ($it)" },
                Triple("combined_vod_group", "combined_vod_group_state") { members(it) }
            ).flatMap { (prefix, state, filter) ->
                listOf(
                    "CREATE TRIGGER ${prefix}_${table}_ai_v1 AFTER INSERT ON $table BEGIN " +
                        "${dirty(state, filter("NEW.provider_id"), type)} END",
                    "CREATE TRIGGER ${prefix}_${table}_ad_v1 AFTER DELETE ON $table BEGIN " +
                        "${dirty(state, filter("OLD.provider_id"), type)} END",
                    "CREATE TRIGGER ${prefix}_${table}_au_v1 AFTER UPDATE OF ${columns.joinToString()} ON $table " +
                        "WHEN $changed BEGIN ${dirty(state, filter("OLD.provider_id, NEW.provider_id"), type)} END"
                )
            }
        }
    }

    private companion object {
        const val RELEASE_VERSION = 106
    }
}
