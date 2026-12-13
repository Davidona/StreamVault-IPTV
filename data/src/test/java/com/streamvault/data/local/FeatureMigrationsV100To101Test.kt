package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV100To101Test {

    @Test
    fun `adds epg_shift_minutes to channels and the import stage with a zero default`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-100-101.db"
        ExportedSchemas.load(100).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(
                this, "channels",
                mapOf("id" to 1L, "stream_id" to 7L, "name" to "Eurosport +1", "provider_id" to 1L)
            )
            schema.insert(
                this, "channel_import_stage",
                mapOf("session_id" to 5L, "provider_id" to 1L, "stream_id" to 7L, "name" to "Eurosport +1")
            )
        }

        // Opening through Room validates the migrated schema against the exported v101 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)

            assertThat(db.longQuery("SELECT epg_shift_minutes FROM channels WHERE id = 1")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT epg_shift_minutes FROM channel_import_stage WHERE stream_id = 7"))
                .isEqualTo(0L)
            assertThat(db.stringQuery("SELECT name FROM channels WHERE id = 1")).isEqualTo("Eurosport +1")

            db.execSQL("UPDATE channels SET epg_shift_minutes = -270 WHERE id = 1")
            assertThat(db.longQuery("SELECT epg_shift_minutes FROM channels WHERE id = 1")).isEqualTo(-270L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
