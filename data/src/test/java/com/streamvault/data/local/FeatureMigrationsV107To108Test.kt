package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV107To108Test {

    @Test
    fun `recordings are kept and no longer die with their provider`() = verifyUpgradeFrom(107)

    @Test
    fun `upgrades recordings over several versions`() = verifyUpgradeFrom(101)

    private fun verifyUpgradeFrom(version: Int) {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-$version-108.db"
        ExportedSchemas.load(version).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(
                this, "recording_schedules",
                mapOf("id" to 4L, "provider_id" to 1L, "channel_name" to "One", "recurrence" to "NONE")
            )
            schema.insert(
                this, "recording_runs",
                mapOf(
                    "id" to "run", "schedule_id" to 4L, "provider_id" to 1L, "bytes_written" to 99L,
                    "status" to "COMPLETED", "recurrence" to "NONE", "source_type" to "TS",
                    "failure_category" to "NONE", "network_profile_json" to "{}"
                )
            )
        }

        // Opening through Room validates the migrated schema against the compiled one.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT bytes_written FROM recording_runs WHERE id = 'run'")).isEqualTo(99L)

            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM providers WHERE id = 1")

            assertThat(db.longQuery("SELECT COUNT(*) FROM recording_runs")).isEqualTo(1L)
            assertThat(db.longQuery("SELECT COUNT(*) FROM recording_schedules")).isEqualTo(1L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
