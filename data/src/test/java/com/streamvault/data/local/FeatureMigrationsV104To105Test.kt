package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV104To105Test {

    @Test
    fun `creates the removal table, keeps history and cascades from providers`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-104-105.db"
        ExportedSchemas.load(104).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(
                this, "playback_history",
                mapOf(
                    "id" to 1L, "content_id" to 7L, "content_type" to "MOVIE", "provider_id" to 1L,
                    "title" to "Heat", "stream_url" to "https://p.example/7", "resume_position_ms" to 5_000L,
                    "total_duration_ms" to 100_000L, "last_watched_at" to 1_000L, "watch_count" to 1L,
                    "watched_status" to "IN_PROGRESS", "remote_content_id" to "m7"
                )
            )
        }

        // Opening through Room validates the migrated schema against the exported v105 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT COUNT(*) FROM playback_history_removals")).isEqualTo(0L)
            assertThat(db.stringQuery("SELECT title FROM playback_history WHERE id = 1")).isEqualTo("Heat")

            db.execSQL(
                "INSERT INTO playback_history_removals (provider_id, content_type, remote_content_id, " +
                    "parent_remote_content_id, removed_at) VALUES (1, 'MOVIE', 'm7', '', 2000)"
            )
            // The same removal again hits the unique index, also with the empty parent.
            val duplicate = runCatching {
                db.execSQL(
                    "INSERT INTO playback_history_removals (provider_id, content_type, remote_content_id, " +
                        "parent_remote_content_id, removed_at) VALUES (1, 'MOVIE', 'm7', '', 3000)"
                )
            }
            assertThat(duplicate.isFailure).isTrue()
            assertThat(db.longQuery("SELECT COUNT(*) FROM playback_history_removals")).isEqualTo(1L)

            db.execSQL("DELETE FROM providers WHERE id = 1")
            assertThat(db.longQuery("SELECT COUNT(*) FROM playback_history_removals")).isEqualTo(0L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
