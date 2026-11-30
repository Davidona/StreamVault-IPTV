package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV95To96Test {

    @Test
    fun `backfills playlist origin from the legacy name prefix and keeps user sources`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-95-96.db"
        ExportedSchemas.load(95).createDatabaseFile(context, name) { schema ->
            fun source(id: Long, sourceName: String) = schema.insert(
                this,
                "epg_sources",
                mapOf("id" to id, "name" to sourceName, "url" to "http://epg/$id.xml", "timezone_policy" to "UTC")
            )
            source(1, "Playlist EPG 1")
            source(2, "Playlist EPG 12")
            source(3, "My guide")
            source(4, "playlist epg 3") // the old rule was case-sensitive
            source(5, "Playlist EPGs") // no space after the prefix
        }

        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.stringColumn("SELECT origin FROM epg_sources ORDER BY id"))
                .containsExactly("PLAYLIST", "PLAYLIST", "USER", "USER", "USER").inOrder()

            // New rows written without an origin (e.g. raw SQL) default to USER.
            db.execSQL("INSERT INTO epg_sources (name, url, enabled, last_refresh_at, last_success_at, priority, created_at, updated_at, timezone_policy) VALUES ('x', 'http://epg/x.xml', 1, 0, 0, 0, 0, 0, 'UTC')")
            assertThat(db.stringQuery("SELECT origin FROM epg_sources WHERE url = 'http://epg/x.xml'"))
                .isEqualTo("USER")
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
