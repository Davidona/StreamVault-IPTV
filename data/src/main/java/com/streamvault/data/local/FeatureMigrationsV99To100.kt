package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV99To100 {
    /**
     * `downloads` gains `series_name`, so the Downloads screen can group episodes by series (#383).
     *
     * Existing provider episodes take the name from the catalog. Add-on episodes (whose `provider_id`
     * is an add-on id) and episodes whose series is no longer in the catalog stay NULL.
     */
    val MIGRATION_99_100 = object : Migration(99, 100) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `downloads` ADD COLUMN `series_name` TEXT")
            db.execSQL(
                "UPDATE downloads SET series_name = (SELECT series.name FROM series " +
                    "WHERE series.id = downloads.series_id AND series.provider_id = downloads.provider_id) " +
                    "WHERE content_type = 'SERIES_EPISODE' AND source_type = 'PROVIDER'"
            )
        }
    }
}
