package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV94To95 {
    /**
     * Stores the stable provider key next to the local row id in the user tables
     * (docs/review/PLAN-stable-content-identity.md, section 2):
     * - favorites / playback_history gain `remote_content_id`, `parent_remote_content_id`,
     *   `catalog_missing_since` (favorites also `match_title` / `match_url`), backfilled from the
     *   catalog row they point at. Rows whose catalog row is already gone keep NULL keys; history
     *   still keeps its title/URL, and episode history whose series survives gets the parent key.
     * - channel_preferences is rebuilt: owned by the provider (CASCADE) instead of the channel row,
     *   with the key and the channel name as a hint. `channel_id` stays unique.
     * - sync_metadata gains `m3u_identity_version` (1 = legacy M3U stream-id formula).
 * - series gains an index on `(provider_id, provider_series_id)` for the user-content binder.
     *
     * Keys follow BackupManagerImpl's portable identity: `stream_id` / `episode_id` only when > 0,
     * series `provider_series_id` when not blank, else `series_id` when > 0. This SQL is frozen;
     * runtime writes use UserContentKeySql.
     */
    val MIGRATION_94_95 = object : Migration(94, 95) {
        override fun migrate(db: SupportSQLiteDatabase) {
            migrateFavorites(db)
            migratePlaybackHistory(db)
            rebuildChannelPreferences(db)
            // Binder lookups of a series by its text key (UserContentBindingSql).
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_series_provider_id_provider_series_id` " +
                    "ON `series` (`provider_id`, `provider_series_id`)"
            )
            db.execSQL("ALTER TABLE sync_metadata ADD COLUMN m3u_identity_version INTEGER NOT NULL DEFAULT 1")
        }
    }

    private const val SERIES_KEY =
        "CASE WHEN TRIM(COALESCE(s.provider_series_id, '')) <> '' THEN s.provider_series_id " +
            "WHEN s.series_id > 0 THEN CAST(s.series_id AS TEXT) END"

    /** Legacy aliases accepted by RoomEnumConverters are matched too. */
    private const val LIVE_TYPES = "('LIVE', 'CHANNEL')"
    private const val MOVIE_TYPES = "('MOVIE', 'VOD')"
    private const val SERIES_TYPES = "('SERIES', 'SHOW')"
    private const val EPISODE_TYPES = "('SERIES_EPISODE', 'EPISODE')"

    private fun migrateFavorites(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE favorites ADD COLUMN remote_content_id TEXT")
        db.execSQL("ALTER TABLE favorites ADD COLUMN parent_remote_content_id TEXT")
        db.execSQL("ALTER TABLE favorites ADD COLUMN match_title TEXT")
        db.execSQL("ALTER TABLE favorites ADD COLUMN match_url TEXT")
        db.execSQL("ALTER TABLE favorites ADD COLUMN catalog_missing_since INTEGER")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_favorites_provider_id_content_type_remote_content_id` " +
                "ON `favorites` (`provider_id`, `content_type`, `remote_content_id`)"
        )
        backfillUserTable(db, table = "favorites", withHints = true)
    }

    private fun migratePlaybackHistory(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE playback_history ADD COLUMN remote_content_id TEXT")
        db.execSQL("ALTER TABLE playback_history ADD COLUMN parent_remote_content_id TEXT")
        db.execSQL("ALTER TABLE playback_history ADD COLUMN catalog_missing_since INTEGER")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_playback_history_provider_id_content_type_remote_content_id` " +
                "ON `playback_history` (`provider_id`, `content_type`, `remote_content_id`)"
        )
        backfillUserTable(db, table = "playback_history", withHints = false)
        // Episode rows already gone: the parent key still comes from playback_history.series_id.
        db.execSQL(
            "UPDATE playback_history SET parent_remote_content_id = " +
                "(SELECT $SERIES_KEY FROM series s WHERE s.id = playback_history.series_id " +
                "AND s.provider_id = playback_history.provider_id) " +
                "WHERE content_type IN $EPISODE_TYPES AND parent_remote_content_id IS NULL AND series_id IS NOT NULL"
        )
    }

    private fun backfillUserTable(db: SupportSQLiteDatabase, table: String, withHints: Boolean) {
        fun bound(alias: String) = "$alias.id = $table.content_id AND $alias.provider_id = $table.provider_id"
        val hints = { title: String, url: String? ->
            if (withHints) {
                ", match_title = $title, match_url = ${url ?: "NULL"}"
            } else {
                ""
            }
        }
        db.execSQL(
            "UPDATE $table SET remote_content_id = " +
                "(SELECT CASE WHEN c.stream_id > 0 THEN CAST(c.stream_id AS TEXT) END FROM channels c WHERE ${bound("c")})" +
                hints(
                    "(SELECT c.name FROM channels c WHERE ${bound("c")})",
                    "(SELECT NULLIF(c.stream_url, '') FROM channels c WHERE ${bound("c")})"
                ) +
                " WHERE content_type IN $LIVE_TYPES"
        )
        db.execSQL(
            "UPDATE $table SET remote_content_id = " +
                "(SELECT CASE WHEN m.stream_id > 0 THEN CAST(m.stream_id AS TEXT) END FROM movies m WHERE ${bound("m")})" +
                hints(
                    "(SELECT m.name FROM movies m WHERE ${bound("m")})",
                    "(SELECT NULLIF(m.stream_url, '') FROM movies m WHERE ${bound("m")})"
                ) +
                " WHERE content_type IN $MOVIE_TYPES"
        )
        db.execSQL(
            "UPDATE $table SET remote_content_id = " +
                "(SELECT $SERIES_KEY FROM series s WHERE ${bound("s")})" +
                hints("(SELECT s.name FROM series s WHERE ${bound("s")})", null) +
                " WHERE content_type IN $SERIES_TYPES"
        )
        db.execSQL(
            "UPDATE $table SET remote_content_id = " +
                "(SELECT CASE WHEN e.episode_id > 0 THEN CAST(e.episode_id AS TEXT) END FROM episodes e WHERE ${bound("e")}), " +
                "parent_remote_content_id = (SELECT $SERIES_KEY FROM episodes e JOIN series s ON s.id = e.series_id " +
                "WHERE ${bound("e")} AND s.provider_id = $table.provider_id)" +
                hints(
                    "(SELECT e.title FROM episodes e WHERE ${bound("e")})",
                    "(SELECT NULLIF(e.stream_url, '') FROM episodes e WHERE ${bound("e")})"
                ) +
                " WHERE content_type IN $EPISODE_TYPES"
        )
    }

    private fun rebuildChannelPreferences(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `channel_preferences_new` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `provider_id` INTEGER NOT NULL, " +
                "`channel_id` INTEGER NOT NULL, `remote_content_id` TEXT, `match_title` TEXT, " +
                "`catalog_missing_since` INTEGER, `aspect_ratio` TEXT, `audio_video_offset_ms` INTEGER, " +
                "`updated_at` INTEGER NOT NULL, FOREIGN KEY(`provider_id`) REFERENCES `providers`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        // The old channel FK cascaded, so every row has its channel; the JOIN only guards databases
        // that ran with foreign keys disabled.
        db.execSQL(
            "INSERT INTO channel_preferences_new (id, provider_id, channel_id, remote_content_id, match_title, " +
                "aspect_ratio, audio_video_offset_ms, updated_at) " +
                "SELECT p.id, c.provider_id, p.channel_id, " +
                "CASE WHEN c.stream_id > 0 THEN CAST(c.stream_id AS TEXT) END, c.name, " +
                "p.aspect_ratio, p.audio_video_offset_ms, p.updated_at " +
                "FROM channel_preferences p JOIN channels c ON c.id = p.channel_id"
        )
        db.execSQL("DROP TABLE channel_preferences")
        db.execSQL("ALTER TABLE channel_preferences_new RENAME TO channel_preferences")
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_channel_preferences_channel_id` " +
                "ON `channel_preferences` (`channel_id`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_channel_preferences_provider_id` " +
                "ON `channel_preferences` (`provider_id`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_channel_preferences_provider_id_remote_content_id` " +
                "ON `channel_preferences` (`provider_id`, `remote_content_id`)"
        )
    }
}
