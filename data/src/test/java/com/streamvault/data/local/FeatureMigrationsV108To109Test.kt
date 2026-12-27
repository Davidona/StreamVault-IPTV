package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.repository.FoldedCatalogSearch
import com.streamvault.data.sync.SearchIndexBuilder
import com.streamvault.data.sync.SyncCatalogStore
import com.streamvault.domain.repository.SearchIndexProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FeatureMigrationsV108To109Test {
    @Test fun `upgrade from 108 leaves rows alone and the fill completes`() = upgradeAndFill(108)

    @Test fun `upgrade from 106 leaves rows alone and the fill completes`() = upgradeAndFill(106)

    /** Hop 98 to 99 recreates the old index triggers. */
    @Test fun `upgrade from 97 leaves rows alone and the fill completes`() = upgradeAndFill(97)

    private fun upgradeAndFill(version: Int) = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val name = "v$version-search.db"
        ExportedSchemas.load(version).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "P", "type" to "M3U"))
            listOf("أحمد", "احمد زكي", "Lupin").forEachIndexed { i, title ->
                val id = i + 1L
                check(schema.insert(this, "channels", mapOf("id" to id, "stream_id" to id, "name" to title, "provider_id" to 1L)))
                check(schema.insert(this, "movies", mapOf("id" to id, "stream_id" to id, "name" to title, "provider_id" to 1L)))
                check(schema.insert(this, "series", mapOf("id" to id, "series_id" to id, "name" to title, "provider_id" to 1L)))
            }
        }
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            val search = FoldedCatalogSearch(room.foldedSearchDao(), room.searchIndexFillDao())
            for (table in SearchIndexSchema.CATALOG_TABLES) {
                assertWithMessage(table).that(db.longQuery("SELECT COUNT(*) FROM $table WHERE search_name <> ''")).isEqualTo(0L)
                assertWithMessage(table).that(db.longQuery("SELECT COUNT(*) FROM ${table}_search_fts")).isEqualTo(0L)
                assertWithMessage(table).that(SearchIndexSchema.isOldIndexActive(db, table)).isTrue()
            }
            assertThat(search.isReady()).isFalse()
            assertThat(room.searchDao().searchAll(1, "lupin*", "lupin", "lupin%", 10).first()).hasSize(3)

            val idle = MutableStateFlow(false)
            val builder = SearchIndexBuilder(room, idle, idle, SearchIndexBuilder.Timing(startDelayMs = 0))
            assertThat(builder.progress.first()).isEqualTo(SearchIndexProgress.Running(0))
            builder.run()

            assertThat(builder.progress.first()).isEqualTo(SearchIndexProgress.Ready)
            assertThat(search.channelIds(1, null, "احمد", 10).first()).containsExactly(1L, 2L)
            assertThat(search.movieIds(1, null, "أحمد", 10).first()).containsExactly(1L, 2L)
            assertThat(search.seriesIds(1, null, "lupin", 10).first()).containsExactly(3L)
            assertThat(SearchIndexSchema.CATALOG_TABLES.any { SearchIndexSchema.isOldIndexActive(db, it) }).isFalse()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    /** An import that an earlier version staged but did not apply: its rows have no search key until they are applied. */
    @Test fun `an import staged in 106 before the upgrade is searchable once applied`() = applyStagedImport(106)

    @Test fun `an import staged in 108 before the upgrade is searchable once applied`() = applyStagedImport(108)

    private fun applyStagedImport(version: Int) = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val name = "v$version-staged.db"
        val liveSession = 77L
        val vodSession = 78L
        ExportedSchemas.load(version).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "P", "type" to "XTREAM_CODES"))
            val live = listOf("Old Name", "أحمد زكي")
            val staged = listOf("مدينة جديدة", "أحمد زكي", "Lupin", "Dune")
            for ((table, key) in listOf("channels" to "stream_id", "movies" to "stream_id", "series" to "series_id")) {
                live.forEachIndexed { i, title ->
                    val id = i + 1L
                    schema.insert(this, table, mapOf("id" to id, key to id, "name" to title, "provider_id" to 1L, "sync_fingerprint" to "old-$title"))
                }
                val stage = if (table == "series") "series_import_stage" else "${table.removeSuffix("s")}_import_stage"
                staged.forEachIndexed { i, title ->
                    val id = i + 1L
                    val row = mapOf(
                        "session_id" to if (table == "channels") liveSession else vodSession, "provider_id" to 1L, key to id, "name" to title, "sync_fingerprint" to "old-$title",
                        "provider_series_key" to "$id"
                    )
                    check(schema.insert(this, stage, row))
                }
            }
            for ((id, type) in listOf(1L to "LIVE", 2L to "MOVIE", 3L to "SERIES")) {
                check(schema.insert(this, "favorites", mapOf("id" to id, "provider_id" to 1L, "content_id" to 1L, "content_type" to type)))
                check(schema.insert(this, "playback_history", mapOf("id" to id, "provider_id" to 1L, "content_id" to 1L, "content_type" to type, "resume_position_ms" to 5_000L)))
            }
        }
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val idle = MutableStateFlow(false)
            SearchIndexBuilder(room, idle, idle, SearchIndexBuilder.Timing(startDelayMs = 0)).run()
            val store = SyncCatalogStore(
                room.channelDao(), room.movieDao(), room.seriesDao(), room.categoryDao(),
                room.catalogSyncDao(), room.tmdbIdentityDao(), RoomDatabaseTransactionRunner(room)
            )
            store.applyStagedLiveCatalog(1, liveSession, null)
            store.applyStagedJellyfinCatalog(1, vodSession, vodSession, emptyList(), emptyList())

            val db = room.openHelper.writableDatabase
            val search = FoldedCatalogSearch(room.foldedSearchDao(), room.searchIndexFillDao())
            assertThat(search.isReady()).isTrue()
            for (table in SearchIndexSchema.CATALOG_TABLES) {
                // The provider's own ids, which are 1 to 4 in the order of the staged titles.
                val key = if (table == "series") "series_id" else "stream_id"
                suspend fun find(query: String) = when (table) {
                    "channels" -> search.channelIds(1, null, query, 10)
                    "movies" -> search.movieIds(1, null, query, 10)
                    else -> search.seriesIds(1, null, query, 10)
                }.first().map { db.longQuery("SELECT $key FROM $table WHERE id = ?", it) }
                assertWithMessage(table).that(find("lupin")).containsExactly(3L)
                assertWithMessage(table).that(find("dune")).containsExactly(4L)
                assertWithMessage(table).that(find("احمد")).containsExactly(2L)
                assertWithMessage("$table renamed").that(find("المدينه")).containsExactly(1L)
                assertWithMessage("$table old name").that(find("old")).isEmpty()
                assertWithMessage("$table row kept").that(db.longQuery("SELECT id FROM $table WHERE $key = 1")).isEqualTo(1L)
                assertWithMessage(table).that(db.longQuery("SELECT COUNT(*) FROM $table")).isEqualTo(4L)
            }
            assertThat(db.longQuery("SELECT COUNT(*) FROM favorites WHERE content_id = 1")).isEqualTo(3L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM playback_history WHERE content_id = 1 AND resume_position_ms = 5000")).isEqualTo(3L)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
