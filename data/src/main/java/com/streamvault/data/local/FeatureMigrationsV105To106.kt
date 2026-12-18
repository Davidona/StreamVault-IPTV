package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV105To106 {
    /**
     * Adds the stored duplicate groups of combined sources that include Movies or Series:
     * `combined_vod_group_members` (one row per grouped movie or series, per combined source) and
     * `combined_vod_group_state` (build state per combined source and content type).
     *
     * Both tables start empty. Groups are built on the first grouped browse of a combined source. The triggers
     * that mark them stale are created at runtime with IF NOT EXISTS, as for `vod_group_members`. This SQL is frozen.
     */
    val MIGRATION_105_106 = object : Migration(105, 106) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `combined_vod_group_members` (`profile_id` INTEGER NOT NULL, " +
                    "`content_type` TEXT NOT NULL, `content_id` INTEGER NOT NULL, `anchor_id` INTEGER NOT NULL, " +
                    "`confidence` TEXT NOT NULL, PRIMARY KEY(`profile_id`, `content_type`, `content_id`), " +
                    "FOREIGN KEY(`profile_id`) REFERENCES `combined_m3u_profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_combined_vod_group_members_profile_id_content_type_anchor_id` " +
                    "ON `combined_vod_group_members` (`profile_id`, `content_type`, `anchor_id`)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `combined_vod_group_state` (`profile_id` INTEGER NOT NULL, " +
                    "`content_type` TEXT NOT NULL, `members_key` TEXT NOT NULL, `dirty` INTEGER NOT NULL, " +
                    "`built_at` INTEGER NOT NULL, PRIMARY KEY(`profile_id`, `content_type`), " +
                    "FOREIGN KEY(`profile_id`) REFERENCES `combined_m3u_profiles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
        }
    }
}
