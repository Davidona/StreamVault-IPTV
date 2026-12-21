package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONException
import org.json.JSONObject

internal object FeatureMigrationsV103To104 {
    /**
     * Retires the EPG sync mode SKIP for Xtream and Stalker providers (M3U keeps it, so M3U rows
     * are not selected). Each stored configuration with `epgSyncMode = "SKIP"` is
     * rewritten so the provider keeps the same guide behaviour: AUTO and EXTERNAL_ONLY become
     * EXTERNAL_ONLY, PROVIDER_ONLY and DISABLED become DISABLED, and the mode becomes BACKGROUND.
     * A missing policy counts as AUTO.
     *
     * `encrypted_config_json` is plain JSON in which only credential fields are encrypted, so the
     * two keys are edited in place without touching any key material. The denormalised
     * `guide_source_policy` column is updated in the same row. `configuration_generation` and
     * `updated_at` stay as they are: behaviour does not change, so no sync must be triggered.
     */
    val MIGRATION_103_104 = object : Migration(103, 104) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val converted = mutableListOf<Triple<Long, String, String>>()
            db.query(
                "SELECT provider_id, encrypted_config_json FROM provider_configs " +
                    "WHERE type IN ('XTREAM_CODES', 'STALKER_PORTAL') AND encrypted_config_json LIKE '%SKIP%'"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val result = convertLegacyEpgSkip(cursor.getString(1)) ?: continue
                    converted += Triple(cursor.getLong(0), result.first, result.second)
                }
            }
            converted.forEach { (providerId, json, policy) ->
                db.execSQL(
                    "UPDATE provider_configs SET encrypted_config_json = ?, guide_source_policy = ? WHERE provider_id = ?",
                    arrayOf<Any?>(json, policy, providerId)
                )
            }
        }
    }

    /**
     * Returns the rewritten config JSON and the new guide policy name, or null when the JSON is
     * not an object, cannot be parsed, or does not use SKIP. An unparseable row is left alone;
     * the convert-on-read safety net handles it.
     */
    internal fun convertLegacyEpgSkip(configJson: String?): Pair<String, String>? {
        if (configJson.isNullOrBlank()) return null
        val config = try {
            JSONObject(configJson)
        } catch (_: JSONException) {
            return null
        }
        if (config.optString("epgSyncMode") != "SKIP") return null
        val policy = when (config.optString("guideSourcePolicy").ifBlank { "AUTO" }) {
            "PROVIDER_ONLY", "PROVIDER", "DISABLED", "OFF", "NONE" -> "DISABLED"
            else -> "EXTERNAL_ONLY"
        }
        config.put("epgSyncMode", "BACKGROUND")
        config.put("guideSourcePolicy", policy)
        return config.toString() to policy
    }
}
