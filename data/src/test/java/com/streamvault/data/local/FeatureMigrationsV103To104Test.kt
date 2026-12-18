package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.XtreamConfig
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FeatureMigrationsV103To104Test {
    private val gson = Gson()

    private fun xtreamJson(mode: String, policy: String?, extra: String = "") =
        """{"serverUrl":"http://x.test","username":"u","password":"enc:v1:secret","httpUserAgent":"","httpHeaders":"",""" +
            """"epgSyncMode":"$mode",${policy?.let { """"guideSourcePolicy":"$it",""" }.orEmpty()}""" +
            """"channelLogoSourcePolicy":"SUPPLIER_PREFERRED","liveSyncMode":"AUTO","schemaVersion":1,"type":"XTREAM_CODES"$extra}"""

    private fun m3uJson(mode: String, policy: String?) =
        """{"playlistUrl":"http://m.test/l.m3u","epgUrl":"","epgSyncMode":"$mode",""" +
            """${policy?.let { """"guideSourcePolicy":"$it",""" }.orEmpty()}"schemaVersion":1,"type":"M3U"}"""

    private fun stalkerJson(mode: String, policy: String) =
        """{"portalUrl":"http://s.test","device":{"macAddress":"00:11:22:33:44:55"},"password":"enc:v1:p","epgSyncMode":"$mode",""" +
            """"guideSourcePolicy":"$policy","catalogMode":"BACKGROUND_INDEX","schemaVersion":1,"type":"STALKER_PORTAL"}"""

    @Test
    fun `retires SKIP for Xtream and Stalker, keeps the rest of the row, and leaves M3U and other rows alone`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-103-104.db"
        val untouched = xtreamJson("BACKGROUND", "PROVIDER_ONLY")
        val jellyfin = """{"serverUrl":"http://j.test","username":"u","credential":"enc:v1:c","schemaVersion":1,"type":"JELLYFIN"}"""
        val m3uSkipProviderOnly = m3uJson("SKIP", "PROVIDER_ONLY")
        val m3uSkipNoPolicy = m3uJson("SKIP", null)
        val rows = listOf(
            // id, type, json, column policy before
            Row(1, "XTREAM_CODES", xtreamJson("SKIP", "AUTO"), "AUTO"),
            Row(2, "M3U", m3uSkipProviderOnly, "PROVIDER_ONLY"),
            Row(3, "STALKER_PORTAL", stalkerJson("SKIP", "EXTERNAL_ONLY"), "EXTERNAL_ONLY"),
            Row(4, "XTREAM_CODES", xtreamJson("SKIP", "DISABLED"), "DISABLED"),
            Row(5, "XTREAM_CODES", untouched, "PROVIDER_ONLY"),
            Row(6, "M3U", m3uSkipNoPolicy, "AUTO"),
            Row(7, "JELLYFIN", jellyfin, "DISABLED"),
            Row(8, "XTREAM_CODES", xtreamJson("UPFRONT", "AUTO"), "AUTO"),
            Row(9, "STALKER_PORTAL", stalkerJson("SKIP", "PROVIDER_ONLY"), "PROVIDER_ONLY"),
            Row(10, "XTREAM_CODES", xtreamJson("SKIP", null), "AUTO"),
            Row(11, "M3U", m3uJson("SKIP", "DISABLED"), "DISABLED")
        )
        ExportedSchemas.load(103).createDatabaseFile(context, name) { schema ->
            rows.forEach { row ->
                schema.insert(this, "providers", mapOf("id" to row.id, "name" to "P${row.id}"))
                schema.insert(
                    this, "provider_configs",
                    mapOf(
                        "provider_id" to row.id, "type" to row.type, "schema_version" to 1L,
                        "configuration_generation" to 7L, "identity_key" to "key-${row.id}",
                        "encrypted_config_json" to row.json, "guide_source_policy" to row.policy,
                        "channel_logo_source_policy" to "SUPPLIER_PREFERRED", "updated_at" to 1234L
                    )
                )
            }
        }

        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            val db = room.openHelper.writableDatabase
            assertThat(db.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
            fun json(id: Long) = JSONObject(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = ?", id)!!)
            fun policy(id: Long) = db.stringQuery("SELECT guide_source_policy FROM provider_configs WHERE provider_id = ?", id)

            // The four SKIP combinations, for Xtream (1, 4) and Stalker (3, 9).
            assertThat(json(1).getString("epgSyncMode")).isEqualTo("BACKGROUND")
            assertThat(json(1).getString("guideSourcePolicy")).isEqualTo("EXTERNAL_ONLY")
            assertThat(policy(1)).isEqualTo("EXTERNAL_ONLY")
            assertThat(json(9).getString("epgSyncMode")).isEqualTo("BACKGROUND")
            assertThat(json(9).getString("guideSourcePolicy")).isEqualTo("DISABLED")
            assertThat(policy(9)).isEqualTo("DISABLED")
            assertThat(json(3).getString("epgSyncMode")).isEqualTo("BACKGROUND")
            assertThat(json(3).getString("guideSourcePolicy")).isEqualTo("EXTERNAL_ONLY")
            assertThat(policy(3)).isEqualTo("EXTERNAL_ONLY")
            assertThat(json(4).getString("epgSyncMode")).isEqualTo("BACKGROUND")
            assertThat(json(4).getString("guideSourcePolicy")).isEqualTo("DISABLED")
            assertThat(policy(4)).isEqualTo("DISABLED")

            // An Xtream row without the policy key counts as AUTO.
            assertThat(json(10).getString("epgSyncMode")).isEqualTo("BACKGROUND")
            assertThat(json(10).getString("guideSourcePolicy")).isEqualTo("EXTERNAL_ONLY")
            assertThat(policy(10)).isEqualTo("EXTERNAL_ONLY")

            // M3U keeps SKIP: the rows are byte-for-byte unchanged, column included.
            assertThat(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = 2")).isEqualTo(m3uSkipProviderOnly)
            assertThat(policy(2)).isEqualTo("PROVIDER_ONLY")
            assertThat(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = 6")).isEqualTo(m3uSkipNoPolicy)
            assertThat(policy(6)).isEqualTo("AUTO")
            assertThat(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = 11")).isEqualTo(rows[10].json)
            assertThat(policy(11)).isEqualTo("DISABLED")

            // Other rows are byte-for-byte unchanged.
            assertThat(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = 5")).isEqualTo(untouched)
            assertThat(policy(5)).isEqualTo("PROVIDER_ONLY")
            assertThat(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = 7")).isEqualTo(jellyfin)
            assertThat(policy(7)).isEqualTo("DISABLED")
            assertThat(db.stringQuery("SELECT encrypted_config_json FROM provider_configs WHERE provider_id = 8")).isEqualTo(rows[7].json)

            // Credentials, generation and timestamps are untouched: no sync is triggered.
            assertThat(json(1).getString("password")).isEqualTo("enc:v1:secret")
            assertThat(json(1).getString("serverUrl")).isEqualTo("http://x.test")
            assertThat(db.longQuery("SELECT COUNT(*) FROM provider_configs WHERE configuration_generation = 7 AND updated_at = 1234")).isEqualTo(11L)
            // Only the three M3U rows still hold SKIP.
            assertThat(db.longQuery("SELECT COUNT(*) FROM provider_configs WHERE encrypted_config_json LIKE '%SKIP%'")).isEqualTo(3L)

            // The converted JSON decodes to the D4 outcome.
            val xtream = gson.fromJson(json(1).toString(), XtreamConfig::class.java)
            assertThat(xtream.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
            assertThat(xtream.guideSourcePolicy).isEqualTo(GuideSourcePolicy.EXTERNAL_ONLY)
            assertThat(gson.fromJson(json(2).toString(), M3uConfig::class.java).epgSyncMode).isEqualTo(ProviderEpgSyncMode.SKIP)
            assertThat(gson.fromJson(json(3).toString(), StalkerConfig::class.java).guideSourcePolicy).isEqualTo(GuideSourcePolicy.EXTERNAL_ONLY)
            assertThat(gson.fromJson(json(9).toString(), StalkerConfig::class.java).guideSourcePolicy).isEqualTo(GuideSourcePolicy.DISABLED)
            assertThat(db.foreignKeyViolations()).isEmpty()
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `an unparseable or non-object config row is left for the decode safety net`() {
        assertThat(FeatureMigrationsV103To104.convertLegacyEpgSkip("not json SKIP")).isNull()
        assertThat(FeatureMigrationsV103To104.convertLegacyEpgSkip("[\"SKIP\"]")).isNull()
        assertThat(FeatureMigrationsV103To104.convertLegacyEpgSkip("")).isNull()
        assertThat(FeatureMigrationsV103To104.convertLegacyEpgSkip(null)).isNull()
        // SKIP mentioned somewhere other than the mode (for example in a user agent) is not a match.
        assertThat(FeatureMigrationsV103To104.convertLegacyEpgSkip(xtreamJson("BACKGROUND", "AUTO", ""","httpUserAgent":"SKIP""""))).isNull()
    }

    @Test
    fun `a database already at the old version with no provider rows migrates cleanly`() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-103-104-empty.db"
        ExportedSchemas.load(103).createDatabaseFile(context, name)
        val room = ExportedSchemas.openWithProductionRegistry(context, name)
        try {
            assertThat(room.openHelper.writableDatabase.version).isEqualTo(STREAM_VAULT_DATABASE_VERSION)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private data class Row(val id: Long, val type: String, val json: String, val policy: String)
}
