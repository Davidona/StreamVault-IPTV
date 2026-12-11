package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV100To101Test {

    @Test
    fun `adds combined source options, existing profiles keep merging and VOD stays off`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-100-101.db"
        ExportedSchemas.load(100).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(
                this, "combined_m3u_profiles",
                mapOf("id" to 1L, "identity_key" to "profile-1", "name" to "Mix", "enabled" to 1L, "created_at" to 1L, "updated_at" to 1L)
            )
            schema.insert(
                this, "combined_m3u_profile_members",
                mapOf("id" to 1L, "profile_id" to 1L, "provider_id" to 1L, "priority" to 0L, "enabled" to 1L)
            )
        }

        // Opening through Room validates the migrated schema against the exported 101 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT merge_live_categories FROM combined_m3u_profiles WHERE id = 1")).isEqualTo(1L)
            assertThat(db.longQuery("SELECT include_movies FROM combined_m3u_profiles WHERE id = 1")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT include_series FROM combined_m3u_profiles WHERE id = 1")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM combined_m3u_profile_members WHERE profile_id = 1")).isEqualTo(1L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
