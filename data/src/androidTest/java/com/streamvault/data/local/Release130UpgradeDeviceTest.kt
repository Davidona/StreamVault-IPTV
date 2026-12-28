package com.streamvault.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.streamvault.data.sync.SearchIndexBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Device counterpart of the JVM test with the same name: the SQLite of each Android version differs. */
@RunWith(AndroidJUnit4::class)
class Release130UpgradeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), StreamVaultDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun everyTableSurvivesAndTheDatabaseStaysUsable() = runBlocking<Unit> {
        val name = "release-130-every-table"
        val before = LinkedHashMap<String, Pair<List<String>, List<String?>>>()
        helper.createDatabase(name, 106).apply {
            release130Triggers().forEach(::execSQL)
            val tables = strings("SELECT name FROM sqlite_master WHERE type = 'table'")
                .filterNot { "_fts" in it || it.startsWith("sqlite_") || it in setOf("room_master_table", "android_metadata") }
            tables.forEach { table ->
                val columns = query("PRAGMA table_info(`$table`)").use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(1) to cursor.getString(2)) }
                }
                // The value 1 everywhere also satisfies every foreign key.
                execSQL(
                    "INSERT INTO `$table` (${columns.joinToString { "`${it.first}`" }}) VALUES " +
                        columns.joinToString(prefix = "(", postfix = ")") { (_, type) -> if (type == "TEXT") "'1'" else "1" }
                )
                before[table] = columns.map { it.first }.let { it to row(table, it) }
            }
            close()
        }
        assertTrue(before.size > 50)

        val room = Room.databaseBuilder(context, StreamVaultDatabase::class.java, name)
            .addMigrations(*StreamVaultDatabaseMigrationRegistry.all.toTypedArray())
            .withSearchIndexTriggers()
            .build()
        try {
            val db = room.openHelper.writableDatabase
            assertEquals(STREAM_VAULT_DATABASE_VERSION, db.version)
            before.forEach { (table, saved) -> assertEquals(table, saved.second, db.row(table, saved.first)) }
            assertEquals(emptyList<String>(), db.strings("PRAGMA foreign_key_check"))

            val idle = MutableStateFlow(false)
            SearchIndexBuilder(room, idle, idle, SearchIndexBuilder.Timing(startDelayMs = 0)).run()
            assertEquals(listOf("0"), db.strings("SELECT COUNT(*) FROM search_index_fill"))
            SearchIndexSchema.CATALOG_TABLES.forEach { assertTrue(it, !SearchIndexSchema.hasOldIndex(db, it)) }

            db.execSQL("UPDATE vod_group_index_state SET dirty = 0, content_type = 'MOVIE'")
            db.execSQL("UPDATE movies SET name = 'Renamed', search_name = 'renamed' WHERE id = 1")
            assertEquals(listOf("1"), db.strings("SELECT dirty FROM vod_group_index_state"))
            assertEquals(listOf("1"), db.strings("SELECT docid FROM movies_search_fts WHERE movies_search_fts MATCH 'renamed'"))

            db.execSQL("DELETE FROM providers WHERE id = 1")
            assertEquals(listOf("0"), db.strings("SELECT COUNT(*) FROM movies"))
            assertEquals(listOf("0"), db.strings("SELECT COUNT(*) FROM movies_search_fts"))
            assertEquals(listOf("1"), db.strings("SELECT COUNT(*) FROM recording_runs"))
            assertEquals(emptyList<String>(), db.strings("PRAGMA foreign_key_check"))
            assertEquals(listOf("ok"), db.strings("PRAGMA integrity_check"))
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> =
        query(sql).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private fun SupportSQLiteDatabase.row(table: String, columns: List<String>): List<String?> =
        query("SELECT ${columns.joinToString { "`$it`" }} FROM `$table`").use { cursor ->
            assertEquals(table, 1, cursor.count)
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
}
