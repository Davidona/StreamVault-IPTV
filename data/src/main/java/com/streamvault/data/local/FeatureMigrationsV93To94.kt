package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV93To94 {
    /**
     * Persists the Xtream panel's `server_info.timezone` so catch-up URLs can be formatted in the
     * server's local time. Nullable with no backfill: existing rows keep the UTC fallback until the
     * provider authenticates again.
     */
    val MIGRATION_93_94 = object : Migration(93, 94) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE provider_account_runtime ADD COLUMN server_timezone TEXT")
        }
    }
}
