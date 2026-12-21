package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV105To106Test {

    @Test
    fun `creates the combined group tables empty and cascades from combined sources`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-105-106.db"
        ExportedSchemas.load(105).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "combined_m3u_profiles", mapOf("id" to 3L, "name" to "Mix"))
        }

        // Opening through Room validates the migrated schema against the exported v106 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT COUNT(*) FROM combined_vod_group_members")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM combined_vod_group_state")).isEqualTo(0L)
            assertThat(db.stringQuery("SELECT name FROM combined_m3u_profiles WHERE id = 3")).isEqualTo("Mix")

            db.execSQL(
                "INSERT INTO combined_vod_group_members (profile_id, content_type, content_id, anchor_id, confidence) " +
                    "VALUES (3, 'MOVIE', 10, 10, 'EXACT')"
            )
            db.execSQL(
                "INSERT INTO combined_vod_group_state (profile_id, content_type, members_key, dirty, built_at) " +
                    "VALUES (3, 'MOVIE', '1,2', 0, 1000)"
            )
            db.execSQL("DELETE FROM combined_m3u_profiles WHERE id = 3")
            assertThat(db.longQuery("SELECT COUNT(*) FROM combined_vod_group_members")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM combined_vod_group_state")).isEqualTo(0L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
