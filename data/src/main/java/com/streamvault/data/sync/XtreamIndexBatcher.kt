package com.streamvault.data.sync

import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.XtreamContentIndexDao
import kotlinx.coroutines.yield

/**
 * Short-transaction versions of the large Xtream content index writes (docs/startup-database-lock-plan.md).
 * Every statement of the single-transaction versions touches all rows of a provider and type, which
 * holds SQLite's one write lock for seconds. Here each step covers about [batchRows] rows, runs as
 * its own transaction (re-checking the provider commit fence when [fenced]) and yields in between,
 * so other writers get the lock between batches.
 *
 * None of these may run inside an outer transaction (that would merge the batches back into one).
 */
internal class XtreamIndexBatcher(
    private val dao: XtreamContentIndexDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val commitFence: ProviderWorkflowCommitFence,
    private val batchRows: Int = DEFAULT_BATCH_ROWS
) {
    init {
        require(batchRows > 0) { "batchRows must be positive" }
    }

    private suspend fun batch(providerId: Long, fenced: Boolean, block: suspend () -> Unit) {
        transactionRunner.inTransaction {
            if (fenced) commitFence.assertCanCommit(providerId)
            block()
        }
        yield()
    }

    /**
     * Rebuilds the LIVE index rows of [providerId] from `channels` and returns the final LIVE row count.
     *
     * Phase 1 walks channels in stream_id ranges and upserts each range's index rows (the index key
     * is provider/LIVE/CAST(stream_id)), so rows that are unchanged apart from indexed_at are
     * replaced in place instead of deleted and re-inserted. Phase 2 walks the LIVE index rows in
     * rowid ranges and removes those whose channel is gone. After both phases the LIVE rows equal
     * what the single transaction (delete all, insert all) leaves. A failure between batches leaves
     * a mix of new and old rows that the next full run repairs, because it is just this procedure again.
     */
    suspend fun replaceLiveIndexFromChannels(providerId: Long, indexedAt: Long): Int {
        var after = Long.MIN_VALUE
        while (true) {
            val end = dao.nextChannelStreamIdBoundary(providerId, after, batchRows) ?: break
            val from = after
            batch(providerId, fenced = true) {
                dao.upsertLiveIndexFromChannelsInRange(providerId, indexedAt, from, end)
            }
            after = end
        }
        var afterRow = Long.MIN_VALUE
        while (true) {
            val end = dao.nextIndexRowIdBoundary(providerId, LIVE, afterRow, batchRows) ?: break
            val from = afterRow
            batch(providerId, fenced = true) {
                dao.deleteLiveIndexMissingChannelInRowRange(providerId, from, end)
            }
            afterRow = end
        }
        var count = 0
        batch(providerId, fenced = true) { count = dao.countLiveIndex(providerId) }
        return count
    }

    /**
     * Begins a snapshot: sets indexed_at = 0 for every row of the type, one rowid range at a time.
     *
     * Crash safety: rows with indexed_at = 0 are deleted only by [finishSnapshot], which the executor
     * calls after a complete pass that re-stamps every row it sees. A run that dies half-way through
     * the reset leaves the section job unchanged (the job is only advanced after beginSnapshot
     * returns, and a full pass is only started for a job with no progress), so the next run calls
     * beginSnapshot again and resets the rest. Rows left un-reset keep their old non-zero stamp and
     * are at worst retained one extra snapshot, never deleted. Coverage readers may briefly see a
     * mix of zero and non-zero stamps, which the all-zero old state also was for the pass itself.
     */
    suspend fun beginSnapshot(providerId: Long, contentType: String) {
        var after = Long.MIN_VALUE
        while (true) {
            val end = dao.nextIndexRowIdBoundary(providerId, contentType, after, batchRows) ?: break
            val from = after
            batch(providerId, fenced = true) { dao.beginSnapshotInRowRange(providerId, contentType, from, end) }
            after = end
        }
    }

    /**
     * Finishes a snapshot: for each rowid range of unseen (indexed_at = 0) rows, deletes the
     * content rows and the index rows together in one transaction. Returns the content rows deleted.
     * Failing half-way keeps the remaining unseen rows at 0, so the next completed pass removes them.
     */
    suspend fun finishSnapshot(providerId: Long, contentType: String): Int {
        require(contentType == MOVIE || contentType == SERIES) { "Unsupported snapshot type" }
        var deleted = 0
        var after = Long.MIN_VALUE
        while (true) {
            val end = dao.nextUnseenRowIdBoundary(providerId, contentType, after, batchRows) ?: break
            val from = after
            batch(providerId, fenced = true) {
                deleted += dao.pruneCompletedSnapshotInRowRange(providerId, contentType, from, end)
            }
            after = end
        }
        return deleted
    }

    /**
     * For a snapshot built category by category: that never returns items without a listed
     * category, so their being unseen says nothing. Marks them seen before [finishSnapshot].
     */
    suspend fun keepUnlistedRows(providerId: Long, contentType: String) {
        require(contentType == MOVIE || contentType == SERIES) { "Unsupported snapshot type" }
        val keptAt = System.currentTimeMillis()
        var after = Long.MIN_VALUE
        while (true) {
            val end = dao.nextUnseenRowIdBoundary(providerId, contentType, after, batchRows) ?: break
            val from = after
            batch(providerId, fenced = true) {
                if (contentType == MOVIE) dao.keepUnlistedMoviesInRowRange(providerId, keptAt, from, end)
                else dao.keepUnlistedSeriesInRowRange(providerId, keptAt, from, end)
            }
            after = end
        }
    }

    /**
     * Marks the rows of a type STALE_REMOTE, one rowid range at a time. Never fenced, as before. Returns the number of rows marked.
     */
    suspend fun markRowsStale(providerId: Long, contentType: String): Int {
        var marked = 0
        var after = Long.MIN_VALUE
        while (true) {
            val end = dao.nextIndexRowIdBoundary(providerId, contentType, after, batchRows) ?: break
            val from = after
            batch(providerId, fenced = false) { marked += dao.markStaleInRowRange(providerId, contentType, from, end) }
            after = end
        }
        return marked
    }

    private companion object {
        const val DEFAULT_BATCH_ROWS = 2000
        const val LIVE = "LIVE"
        const val MOVIE = "MOVIE"
        const val SERIES = "SERIES"
    }
}
