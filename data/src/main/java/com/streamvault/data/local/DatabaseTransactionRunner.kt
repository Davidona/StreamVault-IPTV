package com.streamvault.data.local

import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

interface DatabaseTransactionRunner {
    suspend fun <T> inTransaction(block: suspend () -> T): T

    /** Truncates the WAL after a bulk delete so it does not stay at its peak size. Best effort. */
    suspend fun checkpointWal() {}

    /**
     * Runs [block], an update of `channels` that leaves `name` alone, without Room's search index
     * triggers, which would otherwise re-index every updated row. Runs in a transaction.
     */
    suspend fun keepingChannelSearchIndex(block: suspend () -> Unit) = block()
}

@Singleton
class RoomDatabaseTransactionRunner @Inject constructor(
    private val database: StreamVaultDatabase
) : DatabaseTransactionRunner {
    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        // Callers are only on the stack before the first suspension, so name them up front (debug only).
        val caller = if (com.streamvault.data.BuildConfig.DEBUG) callerLabel() else null
        var lockedAt = 0L
        val result = database.withTransaction {
            lockedAt = SystemClock.elapsedRealtime()
            block()
        }
        logIfSlow(SystemClock.elapsedRealtime() - lockedAt, caller)
        return result
    }

    override suspend fun keepingChannelSearchIndex(block: suspend () -> Unit) {
        // In one transaction, so a failure also restores the triggers.
        database.withTransaction {
            val db = database.openHelper.writableDatabase
            val triggers = db.query(
                "SELECT name, sql FROM sqlite_master WHERE type = 'trigger' " +
                    "AND name GLOB 'room_fts_content_sync_channels_fts_*_UPDATE'"
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) }
            }
            triggers.forEach { (name, _) -> db.execSQL("DROP TRIGGER `$name`") }
            block()
            triggers.forEach { (_, sql) -> db.execSQL(sql) }
        }
    }

    override suspend fun checkpointWal() {
        withContext(Dispatchers.IO) {
            database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        }
    }

    /**
     * Every screen waits while the write lock is held (docs/startup-database-lock-plan.md), so a
     * transaction that holds it for long is worth naming in the log.
     */
    private fun logIfSlow(heldMs: Long, caller: String?) {
        if (heldMs < SLOW_TRANSACTION_MS) return
        Log.w(TAG, "write transaction held the lock for ${heldMs}ms caller=${caller ?: "unknown"}")
    }

    private fun callerLabel(): String? = Throwable().stackTrace
        .asSequence()
        .filter { frame ->
            frame.className.startsWith("com.streamvault") &&
                !frame.className.startsWith(RoomDatabaseTransactionRunner::class.java.name)
        }
        .take(2)
        .joinToString(" < ") { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName}" }
        .ifEmpty { null }

    private companion object {
        const val TAG = "DbTransaction"
        const val SLOW_TRANSACTION_MS = 500L
    }
}
