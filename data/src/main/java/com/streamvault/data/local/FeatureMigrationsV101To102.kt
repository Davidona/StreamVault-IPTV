package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV101To102 {
    /**
     * Adds `channel_category_memberships` (secondary categories of an M3U channel whose
     * `group-title` lists several groups) and `channel_category_import_stage` (the staged form used
     * while an M3U import is in flight). The first group of a channel stays in
     * `channels.category_id`, so nothing is backfilled: existing channels have no secondary groups
     * until the next sync.
     */
    val MIGRATION_101_102 = object : Migration(101, 102) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `channel_category_memberships` (" +
                    "`channel_id` INTEGER NOT NULL, `provider_id` INTEGER NOT NULL, " +
                    "`category_id` INTEGER NOT NULL, PRIMARY KEY(`channel_id`, `category_id`), " +
                    "FOREIGN KEY(`channel_id`) REFERENCES `channels`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channel_category_memberships_provider_id_category_id_channel_id` " +
                    "ON `channel_category_memberships` (`provider_id`, `category_id`, `channel_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channel_category_memberships_channel_id` " +
                    "ON `channel_category_memberships` (`channel_id`)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `channel_category_import_stage` (" +
                    "`session_id` INTEGER NOT NULL, `provider_id` INTEGER NOT NULL, " +
                    "`stream_id` INTEGER NOT NULL, `category_id` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`session_id`, `provider_id`, `stream_id`, `category_id`), " +
                    "FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channel_category_import_stage_provider_id` " +
                    "ON `channel_category_import_stage` (`provider_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channel_category_import_stage_session_id_provider_id` " +
                    "ON `channel_category_import_stage` (`session_id`, `provider_id`)"
            )
        }
    }
}
