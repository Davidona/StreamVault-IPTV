package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV104To105 {
    /**
     * Creates `playback_history_removals`, the local record of removed movie and episode history rows that
     * watch progress sync passes on to other devices. Nothing is backfilled: removals made before this
     * version were never recorded. `parent_remote_content_id` is NOT NULL (empty string for none) so the
     * unique index also holds for rows without a parent series.
     */
    val MIGRATION_104_105 = object : Migration(104, 105) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `playback_history_removals` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `provider_id` INTEGER NOT NULL, " +
                    "`content_type` TEXT NOT NULL, `remote_content_id` TEXT NOT NULL, " +
                    "`parent_remote_content_id` TEXT NOT NULL, `removed_at` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS " +
                    "`index_playback_history_removals_provider_id_content_type_remote_content_id_parent_remote_content_id` " +
                    "ON `playback_history_removals` (`provider_id`, `content_type`, `remote_content_id`, `parent_remote_content_id`)"
            )
        }
    }
}
