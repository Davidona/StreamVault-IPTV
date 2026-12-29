package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV97To98Test {

    @Test
    fun `drops prefix-duplicate indexes, adds browse and retention indexes, keeps data`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-97-98.db"
        ExportedSchemas.load(97).createDatabaseFile(context, name) { schema ->
            schema.insert(this, "providers", mapOf("id" to 1L, "name" to "Fixture"))
            schema.insert(this, "channels", mapOf("id" to 1L, "name" to "One", "provider_id" to 1L, "stream_id" to 1L, "number" to 5L))
        }

        // Opening through Room validates the migrated indexes against the exported 98 schema.
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            val indexes = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type = 'index'").use {
                while (it.moveToNext()) indexes += it.getString(0)
            }
            assertThat(indexes).containsNoneOf(
                "index_programs_provider_id",
                "index_programs_provider_id_channel_id",
                "index_programs_provider_id_channel_id_start_time",
                "index_epg_programmes_epg_source_id",
                "index_epg_programmes_epg_source_id_xmltv_channel_id_start_time",
                "index_channels_provider_id",
                "index_channels_provider_id_category_id"
            )
            assertThat(indexes).containsAtLeast(
                "index_programs_provider_id_channel_id_start_time_end_time",
                "index_programs_provider_id_end_time_channel_id",
                "index_epg_programmes_epg_source_id_xmltv_channel_id_start_time_end_time",
                "index_epg_programmes_epg_source_id_end_time",
                // Replaced at 107 by the same indexes with sort_order.
                "index_channels_provider_id_number_sort_order_id",
                "index_channels_provider_id_category_id_number_sort_order_id",
                "index_channels_provider_id_stream_id"
            )
            assertThat(db.longQuery("SELECT COUNT(*) FROM channels")).isEqualTo(1L)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
