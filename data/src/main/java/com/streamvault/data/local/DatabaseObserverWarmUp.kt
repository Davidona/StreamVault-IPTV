package com.streamvault.data.local

import android.os.SystemClock
import android.util.Log
import androidx.room.InvalidationTracker

/**
 * Sets up Room's change-tracking triggers for the tables screens watch, once, right after the
 * database opens (docs/startup-database-lock-plan.md, fix B).
 *
 * Room installs those triggers the first time a table gets an observer, and doing so needs the
 * database write lock. Without this, a screen opened while a catalog refresh holds the lock gets
 * no data at all until the refresh commits: Welcome waits, Settings shows no providers. Once the
 * triggers exist, screens read through WAL reader connections and never wait for a writer.
 *
 * Staging tables are left out, so bulk staging writes don't pay for triggers nobody reads.
 */
object DatabaseObserverWarmUp {
    private const val TAG = "DbObserverWarmUp"
    private const val MAX_ATTEMPTS = 4

    // Room keeps observers strongly; holding it here as well documents that it lives as long as the process.
    @Volatile
    private var observer: InvalidationTracker.Observer? = null

    fun install(database: StreamVaultDatabase) {
        if (observer != null) return
        val startedAt = SystemClock.elapsedRealtime()
        var tables = watchedTables(database)
        repeat(MAX_ATTEMPTS) {
            val candidate = object : InvalidationTracker.Observer(tables.toTypedArray()) {
                override fun onInvalidated(tables: Set<String>) = Unit
            }
            try {
                database.invalidationTracker.addObserver(candidate)
                observer = candidate
                Log.i(TAG, "observing ${tables.size} tables after ${SystemClock.elapsedRealtime() - startedAt}ms")
                return
            } catch (error: IllegalArgumentException) {
                // A table Room does not know (left behind by an old migration): drop it and retry.
                // Room's message ends with the table name: "There is no table with name <name>".
                val unknown = error.message.orEmpty().substringAfterLast(' ').takeIf { it in tables } ?: run {
                    Log.w(TAG, "warm-up skipped", error)
                    return
                }
                tables = tables - unknown
            }
        }
        Log.w(TAG, "warm-up skipped after $MAX_ATTEMPTS attempts")
    }

    /** Tests only: each test builds its own database, so forget the previous one's observer. */
    @androidx.annotation.VisibleForTesting
    fun resetForTest() {
        observer = null
    }

    internal fun watchedTables(database: StreamVaultDatabase): List<String> =
        database.openHelper.writableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }.filter(::isWatched)

    internal fun isWatched(table: String): Boolean = when {
        table.startsWith("sqlite_") || table.startsWith("room_") || table == "android_metadata" -> false
        // Self-contained index: Room tracks it by its own name, so a search must not be its first observer.
        table.endsWith("_search_fts") -> true
        // FTS virtual tables and their shadow tables; Room tracks FTS through the content tables.
        table.contains("_fts") -> false
        table.endsWith("_import_stage") || table.endsWith("_staging") -> false
        else -> true
    }
}
