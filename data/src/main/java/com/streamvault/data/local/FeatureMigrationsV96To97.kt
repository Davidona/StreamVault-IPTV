package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV96To97 {
    /**
     * Adds the stored VOD duplicate-group index: `vod_group_members` (one row per grouped movie or
     * series) and `vod_group_index_state` (build state per provider and content type).
     *
     * Both tables start empty. The index is built on first grouped browse. The triggers that mark it
     * stale are created at runtime by the index itself, with IF NOT EXISTS, so fresh installs and
     * migrated databases get the same triggers. This SQL is frozen.
     */
    val MIGRATION_96_97 = object : Migration(96, 97) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `vod_group_members` (`provider_id` INTEGER NOT NULL, " +
                    "`content_type` TEXT NOT NULL, `content_id` INTEGER NOT NULL, `anchor_id` INTEGER NOT NULL, " +
                    "`confidence` TEXT NOT NULL, PRIMARY KEY(`content_type`, `content_id`), " +
                    "FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vod_group_members_content_type_anchor_id` " +
                    "ON `vod_group_members` (`content_type`, `anchor_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_vod_group_members_provider_id_content_type` " +
                    "ON `vod_group_members` (`provider_id`, `content_type`)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `vod_group_index_state` (`provider_id` INTEGER NOT NULL, " +
                    "`content_type` TEXT NOT NULL, `dirty` INTEGER NOT NULL, `built_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`provider_id`, `content_type`), " +
                    "FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
        }
    }
}
