package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV98To99Test {

    @Test
    fun `adds sort_name and tmdb indexes, backfills, and canonicalizes legacy content types`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-98-99.db"
        ExportedSchemas.load(98).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            listOf(1L to "Zorro", 2L to "avatar", 3L to "Zoo").forEach { (id, title) ->
                schema.insert(this, "movies", mapOf("id" to id, "name" to title, "provider_id" to 1L, "stream_id" to id))
            }
            schema.insert(this, "series", mapOf("id" to 1L, "name" to "Breaking", "provider_id" to 1L, "series_id" to 1L))

            // favorites: legacy EPISODE collides with a canonical row (keep the canonical one); SHOW has no twin.
            fun favorite(id: Long, contentId: Long, type: String) = schema.insert(
                this, "favorites",
                mapOf("id" to id, "provider_id" to 1L, "content_id" to contentId, "content_type" to type, "group_key" to 0L)
            )
            favorite(10, 5, "EPISODE")
            favorite(11, 5, "SERIES_EPISODE")
            favorite(12, 7, "SHOW")
            favorite(13, 8, "CHANNEL")
            favorite(14, 9, "MOVIE")

            // playback_history: the row with the later last_watched_at survives, whichever spelling it had.
            fun history(id: Long, contentId: Long, type: String, watchedAt: Long) = schema.insert(
                this, "playback_history",
                mapOf(
                    "id" to id, "provider_id" to 1L, "content_id" to contentId,
                    "content_type" to type, "last_watched_at" to watchedAt
                )
            )
            history(20, 3, "CHANNEL", 100L)
            history(21, 3, "LIVE", 200L)
            history(22, 9, "EPISODE", 300L)
            history(23, 9, "SERIES_EPISODE", 100L)
            history(24, 11, "SHOW", 50L)

            schema.insert(this, "virtual_groups", mapOf("id" to 1L, "provider_id" to 1L, "name" to "G", "content_type" to "SHOW"))
        }

        // Opening through Room validates the migrated schema (columns, indexes) against the exported 99 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)

            val indexes = db.stringColumn("SELECT name FROM sqlite_master WHERE type = 'index'").toSet()
            assertThat(indexes).containsAtLeast(
                "index_movies_tmdb_id",
                "index_series_tmdb_id",
                "index_movies_provider_id_sort_name_id",
                "index_movies_provider_id_category_id_sort_name_id",
                "index_series_provider_id_sort_name_id",
                "index_series_provider_id_category_id_sort_name_id"
            )
            assertThat(indexes).containsNoneOf(
                "index_movies_provider_id_name_id",
                "index_movies_provider_id_category_id_name_id",
                "index_series_provider_id_name_id",
                "index_series_provider_id_category_id_name_id"
            )

            assertThat(db.stringColumn("SELECT sort_name FROM movies ORDER BY sort_name, id"))
                .containsExactly("avatar", "zoo", "zorro").inOrder()
            assertThat(db.stringQuery("SELECT sort_name FROM series WHERE id = 1")).isEqualTo("breaking")

            // The FTS content-sync triggers are back after the backfill.
            val triggers = db.stringColumn("SELECT name FROM sqlite_master WHERE type = 'trigger'").toSet()
            assertThat(triggers).containsAtLeast(
                "room_fts_content_sync_movies_fts_BEFORE_UPDATE",
                "room_fts_content_sync_movies_fts_AFTER_UPDATE",
                "room_fts_content_sync_series_fts_BEFORE_UPDATE",
                "room_fts_content_sync_series_fts_AFTER_UPDATE"
            )

            assertThat(db.stringColumn("SELECT id || ':' || content_type FROM favorites ORDER BY id"))
                .containsExactly("11:SERIES_EPISODE", "12:SERIES", "13:LIVE", "14:MOVIE").inOrder()
            assertThat(db.stringColumn("SELECT id || ':' || content_type FROM playback_history ORDER BY id"))
                .containsExactly("21:LIVE", "22:SERIES_EPISODE", "24:SERIES").inOrder()
            assertThat(db.stringQuery("SELECT content_type FROM virtual_groups WHERE id = 1")).isEqualTo("SERIES")
            assertThat(
                db.longQuery(
                    "SELECT COUNT(*) FROM favorites WHERE content_type IN ('EPISODE', 'SHOW', 'CHANNEL')"
                )
            ).isEqualTo(0L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
