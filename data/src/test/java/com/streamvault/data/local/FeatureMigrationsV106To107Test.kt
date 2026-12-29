package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV106To107Test {

    @Test
    fun `adds a zero playlist position and replaces the channel browse indexes`() = verifyUpgradeFrom(106)

    @Test
    fun `upgrades a populated database over several versions`() = verifyUpgradeFrom(101)

    private fun verifyUpgradeFrom(version: Int) {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-$version-107.db"
        ExportedSchemas.load(version).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(
                this, "channels",
                mapOf("id" to 1L, "name" to "One", "provider_id" to 1L, "stream_id" to 1L, "number" to 5L)
            )
        }

        // Opening through Room validates the migrated schema against the compiled one.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            assertThat(db.longQuery("SELECT sort_order FROM channels WHERE id = 1")).isEqualTo(0L)
            assertThat(db.longQuery("SELECT number FROM channels WHERE id = 1")).isEqualTo(5L)
            val indexes = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'channels'").use {
                while (it.moveToNext()) indexes += it.getString(0)
            }
            assertThat(indexes).containsAtLeast(
                "index_channels_provider_id_number_sort_order_id",
                "index_channels_provider_id_category_id_number_sort_order_id"
            )
            assertThat(indexes).containsNoneOf(
                "index_channels_provider_id_number_id",
                "index_channels_provider_id_category_id_number_id"
            )
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
