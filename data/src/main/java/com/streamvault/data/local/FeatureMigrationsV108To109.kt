package com.streamvault.data.local

import android.os.SystemClock
import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV108To109 {
    /**
     * Adds the spelling-folded search indexes, empty, and the saved position of their background fill
     * (`SearchIndexBuilder`). No row is read or written here beyond MAX(id), so startup does not wait for the
     * catalog size. The old indexes stay in use until the fill is done. This SQL is frozen.
     */
    val MIGRATION_108_109 = object : Migration(108, 109) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val startedAt = SystemClock.elapsedRealtime()
            for (table in SearchIndexSchema.CATALOG_TABLES) {
                val stage = if (table == "series") "series_import_stage" else "${table.removeSuffix("s")}_import_stage"
                db.execSQL("ALTER TABLE `$table` ADD COLUMN `search_name` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `$stage` ADD COLUMN `search_name` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `${table}_search_fts` USING FTS4(`search_name` TEXT NOT NULL, " +
                        "tokenize=unicode61 `remove_diacritics=1`)"
                )
            }
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `search_index_fill` (`id` INTEGER NOT NULL, `section` INTEGER NOT NULL, " +
                    "`last_id` INTEGER NOT NULL, `channels_max_id` INTEGER NOT NULL, `movies_max_id` INTEGER NOT NULL, " +
                    "`series_max_id` INTEGER NOT NULL, `rows_done` INTEGER NOT NULL, `percent` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))"
            )
            db.execSQL(
                "INSERT INTO `search_index_fill` SELECT 1, 0, 0, (SELECT COALESCE(MAX(id), 0) FROM channels), " +
                    "(SELECT COALESCE(MAX(id), 0) FROM movies), (SELECT COALESCE(MAX(id), 0) FROM series), 0, 0"
            )
            SearchIndexSchema.createTriggers(db)
            Log.i("SearchIndexBuilder", "migration 108 to 109 took ${SystemClock.elapsedRealtime() - startedAt}ms")
        }
    }
}
