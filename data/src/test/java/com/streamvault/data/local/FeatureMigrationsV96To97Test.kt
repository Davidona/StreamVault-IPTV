package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV96To97Test {

    @Test
    fun `adds empty VOD group index tables that match the Room schema`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-96-97.db"
        ExportedSchemas.load(96).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(this, "movies", mapOf("id" to 1L, "name" to "EN - Leo (2023)", "provider_id" to 1L, "stream_id" to 1L))
        }

        // Opening through Room validates the migrated tables against the exported 97 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT COUNT(*) FROM vod_group_members")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM vod_group_index_state")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM movies")).isEqualTo(1L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
