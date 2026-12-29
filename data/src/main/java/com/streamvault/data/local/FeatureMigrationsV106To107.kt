package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV106To107 {
    /**
     * `channels` and `channel_import_stage` gain `sort_order`, the position of the channel in its M3U
     * playlist. Existing rows stay 0 until the next refresh. The two channel browse indexes are
     * replaced so that `ORDER BY number, sort_order, id` still needs no sort. This SQL is frozen.
     */
    val MIGRATION_106_107 = object : Migration(106, 107) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `channels` ADD COLUMN `sort_order` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `channel_import_stage` ADD COLUMN `sort_order` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("DROP INDEX IF EXISTS `index_channels_provider_id_number_id`")
            db.execSQL("DROP INDEX IF EXISTS `index_channels_provider_id_category_id_number_id`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channels_provider_id_number_sort_order_id` " +
                    "ON `channels` (`provider_id`, `number`, `sort_order`, `id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_channels_provider_id_category_id_number_sort_order_id` " +
                    "ON `channels` (`provider_id`, `category_id`, `number`, `sort_order`, `id`)"
            )
        }
    }
}
