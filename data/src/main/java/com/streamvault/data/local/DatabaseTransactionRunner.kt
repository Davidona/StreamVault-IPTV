package com.streamvault.data.local

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

interface DatabaseTransactionRunner {
    suspend fun <T> inTransaction(block: suspend () -> T): T

    /** Truncates the WAL after a bulk delete so it does not stay at its peak size. Best effort. */
    suspend fun checkpointWal() {}
}

@Singleton
class RoomDatabaseTransactionRunner @Inject constructor(
    private val database: StreamVaultDatabase
) : DatabaseTransactionRunner {
    override suspend fun <T> inTransaction(block: suspend () -> T): T {
        return database.withTransaction {
            block()
        }
    }

    override suspend fun checkpointWal() {
        withContext(Dispatchers.IO) {
            database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        }
    }
}
