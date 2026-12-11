package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV100To101 {
    /**
     * `combined_m3u_profiles` gains per-profile options for combined sources.
     *
     * The defaults are the backfill: existing profiles keep merging Live categories by name and
     * do not include Movies or Series.
     */
    val MIGRATION_100_101 = object : Migration(100, 101) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `combined_m3u_profiles` ADD COLUMN `merge_live_categories` INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE `combined_m3u_profiles` ADD COLUMN `include_movies` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `combined_m3u_profiles` ADD COLUMN `include_series` INTEGER NOT NULL DEFAULT 0")
        }
    }
}
