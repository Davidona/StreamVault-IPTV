package com.streamvault.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** Triggers that keep the folded search indexes current, and the removal of the indexes they replace. */
internal object SearchIndexSchema {
    val CATALOG_TABLES = listOf("channels", "movies", "series")

    /** Installs the triggers on a new database; upgraded databases get them from migration 108 to 109. */
    val callback = object : RoomDatabase.Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) = createTriggers(db)
    }

    /**
     * Copies `search_name` into the index on every write that changes it. DELETE before INSERT because a row id
     * can already be indexed (reused id, or a row the fill reached first).
     */
    fun createTriggers(db: SupportSQLiteDatabase) {
        for (table in CATALOG_TABLES) {
            val remove = "DELETE FROM `${table}_search_fts` WHERE `docid` = "
            val add = "INSERT INTO `${table}_search_fts`(`docid`, `search_name`) VALUES (NEW.`id`, NEW.`search_name`);"
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS `search_index_${table}_ai_v1` AFTER INSERT ON `$table` " +
                    "WHEN NEW.`search_name` <> '' BEGIN ${remove}NEW.`id`; $add END"
            )
            // A new name without searchable text only removes the old entry. That case compares the name, because a row
            // that the fill indexed has an empty key before the change too.
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS `search_index_${table}_au_v1` AFTER UPDATE OF `name`, `search_name` ON `$table` " +
                    "WHEN (NEW.`search_name` <> OLD.`search_name` AND NEW.`search_name` <> '') " +
                    "OR (NEW.`name` <> OLD.`name` AND NEW.`search_name` = '') BEGIN ${remove}NEW.`id`; " +
                    "INSERT INTO `${table}_search_fts`(`docid`, `search_name`) " +
                    "SELECT NEW.`id`, NEW.`search_name` WHERE NEW.`search_name` <> ''; END"
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS `search_index_${table}_ad_v1` AFTER DELETE ON `$table` " +
                    "BEGIN ${remove}OLD.`id`; END"
            )
        }
    }

    fun isOldIndexActive(db: SupportSQLiteDatabase, table: String): Boolean = db.query(
        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_${table}_fts_%'"
    ).use { it.moveToFirst() && it.getInt(0) > 0 }

    /** True until the old exact-spelling index of [table] is no longer maintained and holds nothing. */
    fun hasOldIndex(db: SupportSQLiteDatabase, table: String): Boolean = isOldIndexActive(db, table) ||
        (listOf("segdir") + OLD_INDEX_BULK.map { it.name }).any { part ->
            db.query("SELECT EXISTS(SELECT 1 FROM `${table}_fts_$part`)").use { it.moveToFirst() && it.getInt(0) == 1 }
        }

    /**
     * Stops maintaining the old index of [table] and makes it a valid empty one. The few `segdir` rows are the only
     * way into the bulky rows, so they go first and together with the triggers: at no point can a search or a write
     * follow a reference to a row that [deleteOldIndexRows] has removed.
     *
     * The table is not dropped, because that frees every page in one transaction, which this database (full
     * auto-vacuum) then has to move, and because Room still declares it and checks for it on the next upgrade.
     */
    fun detachOldIndex(db: SupportSQLiteDatabase, table: String) {
        for (event in listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT")) {
            db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_${table}_fts_$event`")
        }
        db.execSQL("DELETE FROM `${table}_fts_segdir`")
        db.execSQL("DELETE FROM `${table}_fts_stat`")
    }

    /** Deletes up to [limit] rows of [part], one of [OLD_INDEX_BULK], after [detachOldIndex]. Returns how many. */
    fun deleteOldIndexRows(db: SupportSQLiteDatabase, table: String, part: OldIndexPart, limit: Int): Int {
        val key = part.key
        val rows = "`${table}_fts_${part.name}`"
        return db.compileStatement("DELETE FROM $rows WHERE `$key` IN (SELECT `$key` FROM $rows ORDER BY `$key` LIMIT $limit)")
            .use { it.executeUpdateDelete() }
    }

    /** An internal table of an FTS4 index, its key, and about how many of its rows share a database page. */
    data class OldIndexPart(val name: String, val key: String, val rowsPerPage: Int)

    /** The large ones: index blocks of about a page each, and one tiny row per title. */
    val OLD_INDEX_BULK = listOf(OldIndexPart("segments", "blockid", 1), OldIndexPart("docsize", "docid", 200))
}

/** Every production and test database that is searched must be built with this. */
fun RoomDatabase.Builder<StreamVaultDatabase>.withSearchIndexTriggers(): RoomDatabase.Builder<StreamVaultDatabase> =
    addCallback(SearchIndexSchema.callback)
