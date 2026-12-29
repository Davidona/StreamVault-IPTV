package com.streamvault.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal object FeatureMigrationsV98To99 {
    /**
     * Review findings DB-24, DB-26, DB-28.
     *
     * - DB-26: `movies` / `series` gain an index on `tmdb_id` (Trakt import and shared-TMDB history lookups
     *   scanned every row).
     * - DB-28: `movies`, `series` and their import stage tables gain `sort_name TEXT NOT NULL DEFAULT ''`,
     *   a lowercased, diacritic-folded key (see `catalogSortKey`). A-Z browse pages now order by
     *   `(provider_id, [category_id,] sort_name, id)`; the old `(provider_id, name, id)` and
     *   `(provider_id, category_id, name, id)` indexes are replaced by the sort_name equivalents.
     *   Backfill is `lower(name)`: ASCII-only folding, fast, and enough to fix the BINARY-collation
     *   "capitals before lowercase" order. Accented names are folded fully the next time a sync rewrites the
     *   row (the sync update also rewrites rows whose stored sort_name differs from the staged one).
     *   The Room FTS content-sync triggers are dropped around the backfill, otherwise every row would be
     *   deleted from and re-inserted into the FTS index for a column the index does not read.
     * - DB-24: legacy content-type aliases (`EPISODE`, `SHOW`, `CHANNEL`; the read-side converter still
     *   accepts them) are rewritten to the canonical enum name in favorites, playback_history and
     *   virtual_groups, so SQL filters on `content_type` see them. Where a canonical row already exists for the
     *   same unique key the legacy duplicate is deleted; for playback_history the row with the later
     *   `last_watched_at` wins (ties: the canonical row, then the lower id).
     *
     * All statements are idempotent where SQLite allows it. This SQL is frozen.
     */
    val MIGRATION_98_99 = object : Migration(98, 99) {
        override fun migrate(db: SupportSQLiteDatabase) {
            addSortNameAndIndexes(db)
            normalizeLegacyContentTypes(db)
        }
    }

    private fun addSortNameAndIndexes(db: SupportSQLiteDatabase) {
        for (table in listOf("movies", "series", "movie_import_stage", "series_import_stage")) {
            db.execSQL("ALTER TABLE `$table` ADD COLUMN `sort_name` TEXT NOT NULL DEFAULT ''")
        }

        // Backfill without churning the FTS index (the FTS tables only read `name`).
        for (table in listOf("movies", "series")) {
            db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_${table}_fts_BEFORE_UPDATE`")
            db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_${table}_fts_AFTER_UPDATE`")
            db.execSQL("UPDATE `$table` SET `sort_name` = lower(`name`)")
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_${table}_fts_BEFORE_UPDATE` " +
                    "BEFORE UPDATE ON `$table` BEGIN DELETE FROM `${table}_fts` WHERE `docid`=OLD.`rowid`; END"
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_${table}_fts_AFTER_UPDATE` " +
                    "AFTER UPDATE ON `$table` BEGIN INSERT INTO `${table}_fts`(`docid`, `name`) " +
                    "VALUES (NEW.`rowid`, NEW.`name`); END"
            )
        }

        for (table in listOf("movies", "series")) {
            db.execSQL("DROP INDEX IF EXISTS `index_${table}_provider_id_name_id`")
            db.execSQL("DROP INDEX IF EXISTS `index_${table}_provider_id_category_id_name_id`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_${table}_provider_id_sort_name_id` " +
                    "ON `$table` (`provider_id`, `sort_name`, `id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_${table}_provider_id_category_id_sort_name_id` " +
                    "ON `$table` (`provider_id`, `category_id`, `sort_name`, `id`)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_${table}_tmdb_id` ON `$table` (`tmdb_id`)")
        }
    }

    /** Canonical name of a stored content type, or the stored value itself when it is not a known alias. */
    private fun canonical(column: String) =
        "CASE UPPER(TRIM($column)) " +
            "WHEN 'EPISODE' THEN 'SERIES_EPISODE' " +
            "WHEN 'SHOW' THEN 'SERIES' " +
            "WHEN 'CHANNEL' THEN 'LIVE' " +
            "WHEN 'LIVE' THEN 'LIVE' WHEN 'VOD' THEN 'VOD' WHEN 'MOVIE' THEN 'MOVIE' " +
            "WHEN 'SERIES' THEN 'SERIES' WHEN 'SERIES_EPISODE' THEN 'SERIES_EPISODE' " +
            "ELSE $column END"

    /**
     * Only a content id that has a legacy alias row can hold duplicates (the unique index covers the rest), so
     * other rows are skipped. The unary `+` keeps SQLite off the provider_id index, where each row is
     * compared with the provider's whole history (5 s for 10,000 rows on a desktop PC, far longer on a TV box).
     */
    internal val dedupePlaybackHistorySql: String =
        "DELETE FROM playback_history WHERE content_id IN (" +
            "SELECT content_id FROM playback_history WHERE content_type <> (${canonical("content_type")})) " +
            "AND EXISTS (" +
            "SELECT 1 FROM playback_history AS other WHERE other.id <> playback_history.id " +
            "AND +other.provider_id = playback_history.provider_id AND other.content_id = playback_history.content_id " +
            "AND (${canonical("other.content_type")}) = (${canonical("playback_history.content_type")}) " +
            "AND (other.last_watched_at > playback_history.last_watched_at OR (" +
            "other.last_watched_at = playback_history.last_watched_at AND (" +
            "(other.content_type = (${canonical("other.content_type")}) " +
            "AND playback_history.content_type <> (${canonical("playback_history.content_type")})) " +
            "OR ((other.content_type = (${canonical("other.content_type")})) = " +
            "(playback_history.content_type = (${canonical("playback_history.content_type")})) " +
            "AND other.id < playback_history.id)))))"

    private fun normalizeLegacyContentTypes(db: SupportSQLiteDatabase) {
        // favorites: unique (provider_id, content_id, content_type, group_key).
        // A row is dropped when another row with the same key and canonical type is canonical itself or has a lower id.
        db.execSQL(
            "DELETE FROM favorites WHERE content_type <> (${canonical("content_type")}) AND EXISTS (" +
                "SELECT 1 FROM favorites AS other WHERE other.id <> favorites.id " +
                "AND other.provider_id = favorites.provider_id AND other.content_id = favorites.content_id " +
                "AND other.group_key = favorites.group_key " +
                "AND (${canonical("other.content_type")}) = (${canonical("favorites.content_type")}) " +
                "AND (other.content_type = (${canonical("other.content_type")}) OR other.id < favorites.id))"
        )
        db.execSQL("UPDATE favorites SET content_type = ${canonical("content_type")} WHERE content_type <> (${canonical("content_type")})")

        // playback_history: unique (content_id, content_type, provider_id). The row with the later last_watched_at wins.
        db.execSQL(dedupePlaybackHistorySql)
        db.execSQL(
            "UPDATE playback_history SET content_type = ${canonical("content_type")} " +
                "WHERE content_type <> (${canonical("content_type")})"
        )

        // virtual_groups: no unique key on content_type.
        db.execSQL(
            "UPDATE virtual_groups SET content_type = ${canonical("content_type")} " +
                "WHERE content_type <> (${canonical("content_type")})"
        )
    }
}
