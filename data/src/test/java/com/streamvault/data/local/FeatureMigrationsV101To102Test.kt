package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV101To102Test {

    @Test
    fun `creates the membership and staging tables and keeps existing channels`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-101-102.db"
        ExportedSchemas.load(101).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(
                this, "channels",
                mapOf("id" to 1L, "stream_id" to 7L, "name" to "Eurosport", "provider_id" to 1L, "category_id" to 3L)
            )
        }

        // Opening through Room validates the migrated schema against the exported v102 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT COUNT(*) FROM channel_category_memberships")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM channel_category_import_stage")).isEqualTo(0L)
            assertThat(db.stringQuery("SELECT name FROM channels WHERE id = 1")).isEqualTo("Eurosport")

            db.execSQL("INSERT INTO channel_category_memberships (channel_id, provider_id, category_id) VALUES (1, 1, 9)")
            assertThat(db.longQuery("SELECT COUNT(*) FROM channel_category_memberships")).isEqualTo(1L)
            db.execSQL("DELETE FROM channels WHERE id = 1")
            assertThat(db.longQuery("SELECT COUNT(*) FROM channel_category_memberships")).isEqualTo(0L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
