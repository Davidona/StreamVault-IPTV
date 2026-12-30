package com.streamvault.data.sync

import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import com.streamvault.data.local.SearchIndexSchema
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.SearchFillRow
import com.streamvault.data.local.entity.SearchIndexFillEntity
import com.streamvault.domain.repository.SearchIndexPauseReason
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.sync.AutomaticSyncActivity
import com.streamvault.domain.util.SearchIndexText
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Fills the folded search indexes with the rows that existed before the upgrade, in the background.
 *
 * Each batch and its saved position commit together, so a killed process resumes where it stopped. Rows written
 * meanwhile are indexed by the triggers of [SearchIndexSchema]. When nothing is left, search switches to the
 * folded indexes (the state row disappears) and the old ones are emptied.
 */
@Singleton
class SearchIndexBuilder internal constructor(
    private val database: StreamVaultDatabase,
    private val playbackActive: StateFlow<Boolean>,
    private val providerWorkActive: StateFlow<Boolean>,
    private val timing: Timing
) : SearchIndexStatus {

    @Inject
    constructor(database: StreamVaultDatabase, providerWorkLocks: ProviderWorkLockRegistry) :
        this(database, AutomaticSyncActivity.playbackActive, providerWorkLocks.workActive, Timing())

    internal data class Timing(
        /** Keeps clear of the first seconds after launch, when the TV is busiest. */
        val startDelayMs: Long = 10_000L,
        val batchRows: Int = 250,
        /** Rest after each batch, as a multiple of the time it took, so other work gets the disk and CPU. */
        val restFactor: Double = 1.0,
        val firstRetirePages: Int = 32,
        val firstRetryMs: Long = 60_000L,
        val maxRetryMs: Long = 30 * 60_000L
    )

    private sealed interface Activity {
        data object Working : Activity
        data class Waiting(val reason: SearchIndexPauseReason) : Activity
        data object Broken : Activity
    }

    private val dao = database.searchIndexFillDao()
    private val activity = MutableStateFlow<Activity>(Activity.Working)
    private val started = AtomicBoolean(false)

    override val progress: Flow<SearchIndexProgress> = combine(dao.observe(), activity) { state, now ->
        when {
            state == null -> SearchIndexProgress.Ready
            now is Activity.Waiting -> SearchIndexProgress.Paused(state.percent, now.reason)
            now is Activity.Broken -> SearchIndexProgress.Failed(state.percent)
            else -> SearchIndexProgress.Running(state.percent)
        }
    }.distinctUntilChanged()

    /** Runs until the index is complete, retrying after failures. Only the first call does anything. */
    suspend fun run() = withContext(Dispatchers.IO) {
        if (!started.compareAndSet(false, true)) return@withContext
        var retryMs = timing.firstRetryMs
        delay(timing.startDelayMs)
        while (true) {
            try {
                activity.value = Activity.Working
                fill()
                retireOldIndexes()
                return@withContext
            } catch (error: Exception) {
                // Only a cancelled job ends here. Anything else would leave the progress at "running" for good.
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Search index fill stopped; retrying in ${retryMs}ms", error)
                activity.value = Activity.Broken
            }
            delay(retryMs)
            retryMs = (retryMs * 2).coerceAtMost(timing.maxRetryMs)
        }
    }

    private suspend fun fill() {
        val startedAt = SystemClock.elapsedRealtime()
        var state = dao.get() ?: return
        var remaining = countRemaining(state)
        var slowestBatchMs = 0L
        Log.i(TAG, "fill starts at ${state.percent}%: rows left=${remaining.sum()}")
        while (state.section < SECTIONS) {
            // A sync or a provider delete ran while waiting, so the row counts are stale.
            if (awaitIdle()) remaining = countRemaining(state)
            val batchStartedAt = SystemClock.elapsedRealtime()
            state = indexNextBatch(state, remaining)
            val batchMs = SystemClock.elapsedRealtime() - batchStartedAt
            slowestBatchMs = maxOf(slowestBatchMs, batchMs)
            delay((batchMs * timing.restFactor).toLong())
        }
        dao.finish()
        Log.i(
            TAG,
            "fill done in ${SystemClock.elapsedRealtime() - startedAt}ms: rows=${state.rowsDone} slowestBatch=${slowestBatchMs}ms"
        )
    }

    /** Indexes one batch and saves the position. Updates [remaining], the rows left per table. */
    private suspend fun indexNextBatch(from: SearchIndexFillEntity, remaining: LongArray): SearchIndexFillEntity =
        database.withTransaction {
            val rows = rowsAfter(from)
            for (row in rows) {
                // Already indexed: written by a sync since the upgrade.
                if (!row.indexed) index(from.section, row)
            }
            val sectionDone = rows.size < timing.batchRows
            remaining[from.section] = if (sectionDone) 0L else (remaining[from.section] - rows.size).coerceAtLeast(1L)
            val done = from.rowsDone + rows.size
            val percent = (done * 100 / (done + remaining.sum()).coerceAtLeast(1L)).toInt()
            val next = from.copy(
                section = if (sectionDone) from.section + 1 else from.section,
                lastId = if (sectionDone) 0L else rows.last().id,
                rowsDone = done,
                percent = percent.coerceIn(from.percent, MAX_UNFINISHED_PERCENT)
            )
            dao.save(next)
            next
        }

    private suspend fun rowsAfter(state: SearchIndexFillEntity): List<SearchFillRow> = when (state.section) {
        0 -> dao.channelRows(state.lastId, state.channelsMaxId, timing.batchRows)
        1 -> dao.movieRows(state.lastId, state.moviesMaxId, timing.batchRows)
        else -> dao.seriesRows(state.lastId, state.seriesMaxId, timing.batchRows)
    }

    private suspend fun index(section: Int, row: SearchFillRow) {
        val key = SearchIndexText.indexKey(row.name)
        when (section) {
            0 -> dao.indexChannel(row.id, key)
            1 -> dao.indexMovie(row.id, key)
            else -> dao.indexSeries(row.id, key)
        }
    }

    private suspend fun countRemaining(state: SearchIndexFillEntity): LongArray {
        fun after(section: Int): Long? = when {
            section < state.section -> null
            section == state.section -> state.lastId
            else -> 0L
        }
        return longArrayOf(
            after(0)?.let { dao.countChannels(it, state.channelsMaxId) } ?: 0L,
            after(1)?.let { dao.countMovies(it, state.moviesMaxId) } ?: 0L,
            after(2)?.let { dao.countSeries(it, state.seriesMaxId) } ?: 0L
        )
    }

    /** Suspends while something is playing or a provider is syncing. Returns true if it had to wait. */
    private suspend fun awaitIdle(): Boolean {
        var waited = false
        while (true) {
            val busy = when {
                playbackActive.value -> SearchIndexPauseReason.PLAYBACK to playbackActive
                providerWorkActive.value -> SearchIndexPauseReason.PROVIDER_SYNC to providerWorkActive
                else -> break
            }
            waited = true
            activity.value = Activity.Waiting(busy.first)
            busy.second.first { !it }
        }
        activity.value = Activity.Working
        return waited
    }

    /**
     * Empties the old indexes in small transactions, so other writers never wait long. Search no longer uses them,
     * so a killed process just continues on the next launch. Also stops the old indexes on a new install.
     */
    private suspend fun retireOldIndexes() {
        val sql = database.openHelper.writableDatabase
        for (table in SearchIndexSchema.CATALOG_TABLES) {
            if (!SearchIndexSchema.hasOldIndex(sql, table)) continue
            val startedAt = SystemClock.elapsedRealtime()
            var steps = 1
            var longestLockMs = retireStep { SearchIndexSchema.detachOldIndex(sql, table) }.second
            for (part in SearchIndexSchema.OLD_INDEX_BULK) {
                var pages = timing.firstRetirePages
                while (true) {
                    val rows = pages * part.rowsPerPage
                    val (deleted, lockMs) = retireStep { SearchIndexSchema.deleteOldIndexRows(sql, table, part, rows) }
                    steps++
                    longestLockMs = maxOf(longestLockMs, lockMs)
                    if (deleted < rows) break
                    pages = nextRetirePages(pages, lockMs)
                }
            }
            Log.i(
                TAG,
                "old search index of $table removed in ${SystemClock.elapsedRealtime() - startedAt}ms: " +
                    "steps=$steps longestLock=${longestLockMs}ms"
            )
        }
    }

    /** Runs [step] in its own transaction, then rests. Returns its result and how long it held the write lock. */
    private suspend fun <T> retireStep(step: () -> T): Pair<T, Long> {
        awaitIdle()
        var lockedAt = 0L
        val result = database.runInTransaction<T> {
            lockedAt = SystemClock.elapsedRealtime()
            step()
        }
        val lockMs = SystemClock.elapsedRealtime() - lockedAt
        delay((lockMs * timing.restFactor).toLong())
        return result to lockMs
    }

    /**
     * Fits the step to the device: a slow disk gets small steps, a fast one does not need hundreds of them. Below the
     * minimum a lock does not get shorter, because then the commit itself takes the time.
     */
    private fun nextRetirePages(pages: Int, lockMs: Long): Int = when {
        lockMs > RETIRE_LOCK_TARGET_MS -> (pages / 2).coerceAtLeast(MIN_RETIRE_PAGES)
        lockMs < RETIRE_LOCK_TARGET_MS / 3 -> (pages * 2).coerceAtMost(MAX_RETIRE_PAGES)
        else -> pages
    }

    private companion object {
        const val TAG = "SearchIndexBuilder"
        const val SECTIONS = 3
        const val MAX_UNFINISHED_PERCENT = 99
        const val RETIRE_LOCK_TARGET_MS = 60L
        const val MIN_RETIRE_PAGES = 8
        const val MAX_RETIRE_PAGES = 256
    }
}
