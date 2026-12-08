package com.streamvault.data.sync

import android.util.Log
import androidx.annotation.WorkerThread
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.EpgProgrammeDao
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProgramReminderDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.data.local.dao.UserContentBindingDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.domain.repository.EpgSourceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.yield
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000L

// Keep enough history for the maximum supported +/-12-hour EPG correction.
private const val PROGRAM_MIN_RETENTION_MILLIS = 12L * 60 * 60 * 1000L

internal fun calculateProgramRetentionMillis(catchUpDays: Int): Long =
    maxOf(PROGRAM_MIN_RETENTION_MILLIS, catchUpDays.coerceAtLeast(0) * MILLIS_PER_DAY)

@Singleton
class DatabaseMaintenanceManager @Inject constructor(
    private val database: StreamVaultDatabase,
    private val channelDao: ChannelDao,
    private val programDao: ProgramDao,
    private val epgProgrammeDao: EpgProgrammeDao,
    private val episodeDao: EpisodeDao,
    private val userContentBindingDao: UserContentBindingDao,
    private val programReminderDao: ProgramReminderDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val epgSourceDao: EpgSourceDao,
    private val epgSourceRepository: EpgSourceRepository,
    private val providerWorkLocks: ProviderWorkLockRegistry
) {

    suspend fun runDailyMaintenance(now: Long = System.currentTimeMillis()): MaintenanceRunResult {
        var completedReport: MaintenanceReport? = null
        providerWorkLocks.runWhenNoWorkActive {
            completedReport = runDailyMaintenanceWhenAdmitted(now)
            true
        }
        return completedReport
            ?.let(MaintenanceRunResult::Completed)
            ?: MaintenanceRunResult.DeferredForActiveSync
    }

    private suspend fun runDailyMaintenanceWhenAdmitted(now: Long): MaintenanceReport = withContext(Dispatchers.IO) {
        val oldProgramThreshold = now - programRetentionMillis()
        searchHistoryDao.pruneOlderThan(now - SEARCH_HISTORY_RETENTION_MILLIS)
        val deletedExpiredReminders = programReminderDao.deleteExpired(now - PROGRAM_REMINDER_RETENTION_MILLIS)
        // Provider deletion cascades away provider_epg_sources rows, which can orphan playlist
        // guides; crashed refreshes leave staging rows. Both are reclaimed here.
        try {
            epgSourceRepository.cleanupOrphanedSources()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Orphaned EPG source cleanup failed", e)
        }
        val deletedPrograms = deleteExpiredPrograms(oldProgramThreshold)
        val deletedExternalProgrammes = deleteExpiredExternalProgrammes(oldProgramThreshold)
        val deletedOrphanEpisodes = episodeDao.deleteOrphans()
        // Orphaned user rows get a grace period instead of a next-day purge: a later sync may
        // re-add the item and the binder re-points them (docs/review/PLAN-stable-content-identity.md §4).
        val purgedOrphans = userContentBindingDao.purgeExpiredOrphans(now, ORPHAN_GRACE_MILLIS)

        val statsBeforeVacuum = collectStorageStats()
        val vacuumNeeded = shouldVacuum(statsBeforeVacuum)
        val vacuumRan = if (vacuumNeeded && providerWorkLocks.isProviderWorkWaitingForMaintenance()) {
            Log.i(TAG, "Provider work is waiting; VACUUM deferred to the next maintenance cycle")
            false
        } else if (vacuumNeeded) {
            runVacuum()
        } else {
            false
        }
        val statsAfterVacuum = collectStorageStats()
        val tableStats = collectTableStats()

        MaintenanceReport(
            deletedExpiredReminders = deletedExpiredReminders,
            deletedPrograms = deletedPrograms,
            deletedExternalProgrammes = deletedExternalProgrammes,
            deletedOrphanEpisodes = deletedOrphanEpisodes,
            deletedStaleFavorites = purgedOrphans.favorites,
            deletedOrphanHistory = purgedOrphans.history,
            deletedOrphanChannelPreferences = purgedOrphans.channelPreferences,
            vacuumRan = vacuumRan,
            statsBeforeVacuum = statsBeforeVacuum,
            statsAfterVacuum = statsAfterVacuum,
            tableStats = tableStats
        )
    }

    /** Per-provider chunked retention delete: each statement is bounded and uses (provider_id, end_time, ...). */
    private suspend fun deleteExpiredPrograms(beforeTime: Long): Int {
        var total = 0
        for (providerId in programDao.getAllProviderIds()) {
            while (true) {
                val deleted = programDao.deleteOldForProviderChunk(providerId, beforeTime, RETENTION_DELETE_CHUNK_ROWS)
                total += deleted
                if (deleted < RETENTION_DELETE_CHUNK_ROWS) break
                yield()
            }
        }
        return total
    }

    /** Per-source chunked retention delete over epg_programmes (epg_source_id, end_time). */
    private suspend fun deleteExpiredExternalProgrammes(beforeTime: Long): Int {
        var total = 0
        for (sourceId in epgSourceDao.getAllIdsIncludingStaging()) {
            while (true) {
                val deleted = epgProgrammeDao.deleteOldForSourceChunk(sourceId, beforeTime, RETENTION_DELETE_CHUNK_ROWS)
                total += deleted
                if (deleted < RETENTION_DELETE_CHUNK_ROWS) break
                yield()
            }
        }
        return total
    }

    sealed interface MaintenanceRunResult {
        data class Completed(val report: MaintenanceReport) : MaintenanceRunResult
        data object DeferredForActiveSync : MaintenanceRunResult
    }

    @WorkerThread
    private fun collectStorageStats(): DatabaseStorageStats {
        val sqliteDb = database.openHelper.writableDatabase
        val pageSize = sqliteDb.longPragma("page_size")
        val pageCount = sqliteDb.longPragma("page_count")
        val freelistCount = sqliteDb.longPragma("freelist_count")
        val databasePath = sqliteDb.path ?: return DatabaseStorageStats(
            pageSizeBytes = pageSize,
            pageCount = pageCount,
            freelistCount = freelistCount,
            mainDbBytes = 0L,
            walBytes = 0L
        )
        val databaseFile = File(databasePath)
        val walFile = File("$databasePath-wal")
        return DatabaseStorageStats(
            pageSizeBytes = pageSize,
            pageCount = pageCount,
            freelistCount = freelistCount,
            mainDbBytes = databaseFile.length(),
            walBytes = walFile.takeIf(File::exists)?.length() ?: 0L
        )
    }

    /** Returns true if VACUUM ran, false if skipped due to busy readers. */
    private suspend fun runVacuum(): Boolean = withContext(Dispatchers.IO) {
        val sqliteDb = database.openHelper.writableDatabase

        // PASSIVE is a non-blocking inspection step: it checkpoints what it can without forcing
        // writers/readers to wait, and lets us see if pages remain in WAL.
        val remainingWalPages = sqliteDb.walCheckpointRemainingPages("PASSIVE")

        if (remainingWalPages > 0) {
            Log.w(TAG, "wal_checkpoint(PASSIVE) still has $remainingWalPages WAL pages; VACUUM skipped this cycle")
            return@withContext false
        }

        // Clear WAL before VACUUM once we know a non-blocking inspection found no remaining pages.
        val fullCheckpointRemainingPages = sqliteDb.walCheckpointRemainingPages("FULL")
        if (fullCheckpointRemainingPages > 0) {
            Log.w(TAG, "wal_checkpoint(FULL) still has $fullCheckpointRemainingPages WAL pages; VACUUM skipped this cycle")
            return@withContext false
        }

        try {
            val durationMs = kotlin.system.measureTimeMillis {
                sqliteDb.execSQL("VACUUM")
            }
            Log.i(TAG, "Database VACUUM completed in ${durationMs}ms")
            true
        } catch (e: android.database.sqlite.SQLiteFullException) {
            // VACUUM needs free space roughly equal to the database size; retrying cannot help.
            Log.w(TAG, "VACUUM skipped: not enough disk space", e)
            false
        } catch (e: android.database.sqlite.SQLiteException) {
            if (e.message.orEmpty().contains("disk is full", ignoreCase = true)) {
                Log.w(TAG, "VACUUM skipped: not enough disk space", e)
                false
            } else {
                throw e
            }
        }
    }

    private fun shouldVacuum(stats: DatabaseStorageStats): Boolean {
        if (stats.reclaimableBytes < MIN_RECLAIMABLE_BYTES) return false
        if (stats.mainDbBytes < MIN_DATABASE_BYTES) return false
        return stats.reclaimableBytes * 100 >= stats.mainDbBytes * RECLAIMABLE_PERCENT_THRESHOLD
    }

    private suspend fun programRetentionMillis(): Long {
        val catchUpDays = channelDao.getMaxCatchUpDaysAcrossAllProviders()
        return calculateProgramRetentionMillis(catchUpDays)
    }

    @WorkerThread
    private fun androidx.sqlite.db.SupportSQLiteDatabase.longPragma(pragma: String): Long {
        query("PRAGMA $pragma").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    @WorkerThread
    private fun androidx.sqlite.db.SupportSQLiteDatabase.walCheckpointRemainingPages(mode: String): Int {
        query("PRAGMA wal_checkpoint($mode)").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(1) else 0
        }
    }

    @WorkerThread
    private fun collectTableStats(): TableRowStats {
        val sqliteDb = database.openHelper.writableDatabase
        return TableRowStats(
            channels = sqliteDb.tableCount("channels"),
            movies = sqliteDb.tableCount("movies"),
            series = sqliteDb.tableCount("series"),
            episodes = sqliteDb.tableCount("episodes"),
            programs = sqliteDb.tableCount("programs"),
            epgProgrammes = sqliteDb.tableCount("epg_programmes"),
            playbackHistory = sqliteDb.tableCount("playback_history"),
            favorites = sqliteDb.tableCount("favorites"),
            programReminders = sqliteDb.tableCount("program_reminders")
        )
    }

    @WorkerThread
    private fun androidx.sqlite.db.SupportSQLiteDatabase.tableCount(tableName: String): Long {
        query("SELECT COUNT(*) FROM $tableName").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
    }

    data class MaintenanceReport(
        val deletedExpiredReminders: Int = 0,
        val deletedPrograms: Int,
        val deletedExternalProgrammes: Int = 0,
        val deletedOrphanEpisodes: Int,
        /** Favorites purged after the orphan grace period. */
        val deletedStaleFavorites: Int,
        val deletedOrphanHistory: Int = 0,
        val deletedOrphanChannelPreferences: Int = 0,
        val vacuumRan: Boolean,
        val statsBeforeVacuum: DatabaseStorageStats,
        val statsAfterVacuum: DatabaseStorageStats,
        val tableStats: TableRowStats
    )

    data class DatabaseStorageStats(
        val pageSizeBytes: Long,
        val pageCount: Long,
        val freelistCount: Long,
        val mainDbBytes: Long,
        val walBytes: Long
    ) {
        val reclaimableBytes: Long get() = pageSizeBytes * freelistCount
        val logicalDbBytes: Long get() = pageSizeBytes * pageCount
    }

    data class TableRowStats(
        val channels: Long,
        val movies: Long,
        val series: Long,
        val episodes: Long,
        val programs: Long,
        val epgProgrammes: Long,
        val playbackHistory: Long,
        val favorites: Long,
        val programReminders: Long
    )

    companion object {
        private const val TAG = "DbMaintenance"
        internal const val RETENTION_DELETE_CHUNK_ROWS = 5_000
        private const val PROGRAM_REMINDER_RETENTION_MILLIS = MILLIS_PER_DAY
        private const val SEARCH_HISTORY_RETENTION_MILLIS = 90L * MILLIS_PER_DAY
        private const val MIN_RECLAIMABLE_BYTES = 32L * 1024 * 1024
        private const val MIN_DATABASE_BYTES = 128L * 1024 * 1024
        private const val RECLAIMABLE_PERCENT_THRESHOLD = 20L
        /** Orphans are purged after this long, and only after a later successful sync of their section. */
        internal const val ORPHAN_GRACE_MILLIS = 30L * MILLIS_PER_DAY
    }
}
