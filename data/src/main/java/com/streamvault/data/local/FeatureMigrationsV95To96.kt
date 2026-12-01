package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV95To96 {
    /**
     * Adds `epg_sources.origin` (USER / PLAYLIST) so playlist sync can tell the guide sources it
     * added from a playlist header (`url-tvg`) apart from the ones the user added.
     *
     * Before this column, playlist sources were recognised only by their auto-generated name
     * "Playlist EPG N". Rows whose name starts with "Playlist EPG " are backfilled as PLAYLIST; everything else
     * stays USER, so a source the user added is never unassigned by playlist sync. This SQL is
     * frozen; the name prefix is spelled out here on purpose.
     */
    val MIGRATION_95_96 = object : Migration(95, 96) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE epg_sources ADD COLUMN origin TEXT NOT NULL DEFAULT 'USER'")
            // Same rule the sync used before (case-sensitive String.startsWith): GLOB, not LIKE.
            db.execSQL("UPDATE epg_sources SET origin = 'PLAYLIST' WHERE name GLOB 'Playlist EPG *'")
        }
    }
}
