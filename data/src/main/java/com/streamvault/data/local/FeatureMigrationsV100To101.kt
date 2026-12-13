package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV100To101 {
    /**
     * `channels` and `channel_import_stage` gain `epg_shift_minutes`, the per-channel guide offset
     * from the M3U `tvg-shift` attribute. Existing rows default to 0 (no shift) until the next sync.
     */
    val MIGRATION_100_101 = object : Migration(100, 101) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `channels` ADD COLUMN `epg_shift_minutes` INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                "ALTER TABLE `channel_import_stage` ADD COLUMN `epg_shift_minutes` INTEGER NOT NULL DEFAULT 0"
            )
        }
    }
}
