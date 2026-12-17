package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.XtreamContentIndexEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * docs/startup-database-lock-plan.md: the Xtream index batcher leaves the same rows as the old
 * single-transaction statements, runs every batch as its own transaction, and a failure between
 * batches is repaired by the next full run.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BatchedXtreamIndexTest {
    private val envs = mutableListOf<Env>()

    @After
    fun tearDown() {
        envs.forEach { it.db.close() }
    }

    // ---- Live index rebuild ----

    @Test
    fun `batched live rebuild leaves exactly the rows the single transaction leaves`() = runBlocking<Unit> {
        val old = env()
        val new = env(batchRows = 37)
        for (e in listOf(old, new)) {
            seedChannels(e, P, 1..400)
            seedChannels(e, OTHER, 1..50)
            // Index rows of a movie and of the other provider must survive untouched.
            rebuild(e, P, 100)
            rebuild(e, OTHER, 100)
            e.db.xtreamContentIndexDao().upsertAll(
                listOf(
                    XtreamContentIndexEntity(P, ContentType.MOVIE, "7", name = "Movie", indexedAt = 5),
                    XtreamContentIndexEntity(OTHER, ContentType.LIVE, "999", name = "Other live", indexedAt = 5)
                )
            )
            // Refresh: drop every 7th channel, rename every 5th, add new ones, and leave stale index rows.
            e.db.openHelper.writableDatabase.execSQL("DELETE FROM channels WHERE provider_id = $P AND stream_id % 7 = 0")
            e.db.openHelper.writableDatabase.execSQL(
                "UPDATE channels SET name = 'Renamed ' || stream_id WHERE provider_id = $P AND stream_id % 5 = 0"
            )
            seedChannels(e, P, 1000..1099)
            e.db.xtreamContentIndexDao().upsertAll(
                listOf(
                    XtreamContentIndexEntity(P, ContentType.LIVE, "zzz", name = "Non numeric", indexedAt = 100),
                    XtreamContentIndexEntity(P, ContentType.LIVE, "05", name = "Padded", indexedAt = 100)
                )
            )
        }
        val expectedCount = rebuild(old, P, 200)
        val actualCount = rebuild(new, P, 200)

        assertThat(actualCount).isEqualTo(expectedCount)
        assertThat(expectedCount).isEqualTo(400 - 400 / 7 + 100)
        val expected = dumpIndex(old)
        assertThat(expected.any { it[0] == "MOVIE" }).isTrue()
        assertThat(expected.any { it[1] == "Other live" }).isTrue()
        assertThat(expected.none { it[2] == "zzz" || it[2] == "05" }).isTrue()
        assertThat(dumpIndex(new)).containsExactlyElementsIn(expected).inOrder()
    }

    @Test
    fun `every live batch is its own transaction and empty channels clear the index`() = runBlocking<Unit> {
        val e = env(batchRows = 50)
        seedChannels(e, P, 1..500)
        rebuild(e, P, 100)
        e.runner.reset()
        rebuild(e, P, 200)
        // 10 upsert batches + 10 orphan-check batches + the final count.
        assertThat(e.runner.txCount).isEqualTo(21)
        assertThat(e.runner.maxDepthSeen).isEqualTo(1)

        e.db.openHelper.writableDatabase.execSQL("DELETE FROM channels WHERE provider_id = $P")
        assertThat(rebuild(e, P, 300)).isEqualTo(0)
        assertThat(dumpIndex(e)).isEmpty()
    }

    @Test
    fun `a failure between live batches is repaired by the next run`() = runBlocking<Unit> {
        val old = env()
        val e = env(batchRows = 40)
        for (env in listOf(old, e)) {
            seedChannels(env, P, 1..300)
            rebuild(env, P, 100)
            env.db.openHelper.writableDatabase.execSQL("DELETE FROM channels WHERE provider_id = $P AND stream_id % 4 = 0")
            seedChannels(env, P, 500..560)
        }
        e.runner.reset()
        e.runner.failAtTx = 5
        val failure = runCatching { rebuild(e, P, 200) }.exceptionOrNull()
        assertThat(failure).hasMessageThat().contains("injected")
        // Partially applied: some new rows exist and the old stale rows are still there.
        assertThat(dumpIndex(e)).isNotEqualTo(dumpIndex(old))

        e.runner.failAtTx = null
        rebuild(old, P, 200)
        rebuild(e, P, 200)
        assertThat(dumpIndex(e)).containsExactlyElementsIn(dumpIndex(old)).inOrder()
    }

    // ---- Snapshot begin / finish and stale marking ----

    @Test
    fun `batched snapshot reset and finish match the single transaction versions`() = runBlocking<Unit> {
        val old = env()
        val new = env(batchRows = 41)
        for (e in listOf(old, new)) {
            seedVod(e, P, 1..300)
            seedVod(e, OTHER, 1..20)
        }
        for (type in listOf("MOVIE", "SERIES")) {
            oldBeginSnapshot(old, type)
            restamp(old, type)
            val oldDeleted = oldPruneCompletedSnapshot(old, type)
            new.batcher.beginSnapshot(P, type)
            // Everything of the type is reset, nothing of the other provider.
            assertThat(countWhere(new, "provider_id = $P AND content_type = '$type' AND indexed_at <> 0")).isEqualTo(0)
            assertThat(countWhere(new, "provider_id = $OTHER AND content_type = '$type' AND indexed_at = 0")).isEqualTo(0)
            restamp(new, type)
            val newDeleted = new.batcher.finishSnapshot(P, type)
            assertThat(newDeleted).isEqualTo(oldDeleted)
            assertThat(oldDeleted).isGreaterThan(0)
        }
        assertThat(dumpIndex(new)).containsExactlyElementsIn(dumpIndex(old)).inOrder()
        assertThat(dumpContent(new)).containsExactlyElementsIn(dumpContent(old)).inOrder()
        assertThat(dumpContent(old).any { it == "movie 1 1" }).isTrue()
        assertThat(dumpContent(old).none { it == "movie 3 1" }).isTrue()
    }

    @Test
    fun `a failed snapshot reset deletes nothing and the next full run finishes correctly`() = runBlocking<Unit> {
        val old = env()
        val e = env(batchRows = 41)
        for (env in listOf(old, e)) seedVod(env, P, 1..300)
        val contentBefore = dumpContent(e)

        e.runner.failAtTx = 4
        val failure = runCatching { e.batcher.beginSnapshot(P, "MOVIE") }.exceptionOrNull()
        assertThat(failure).hasMessageThat().contains("injected")
        // Half reset, and no content or index row was removed.
        val zero = countWhere(e, "content_type = 'MOVIE' AND indexed_at = 0")
        assertThat(zero).isGreaterThan(0)
        assertThat(zero).isLessThan(300)
        assertThat(dumpContent(e)).containsExactlyElementsIn(contentBefore).inOrder()
        assertThat(countWhere(e, "content_type = 'MOVIE'")).isEqualTo(300)

        // The next run starts over: reset everything, restamp what the provider still has, prune.
        e.runner.failAtTx = null
        e.batcher.beginSnapshot(P, "MOVIE")
        restamp(e, "MOVIE")
        e.batcher.finishSnapshot(P, "MOVIE")
        oldBeginSnapshot(old, "MOVIE")
        restamp(old, "MOVIE")
        oldPruneCompletedSnapshot(old, "MOVIE")
        assertThat(dumpIndex(e)).containsExactlyElementsIn(dumpIndex(old)).inOrder()
        assertThat(dumpContent(e)).containsExactlyElementsIn(dumpContent(old)).inOrder()
    }

    @Test
    fun `a failed finish keeps the unseen rows so the next pass removes them`() = runBlocking<Unit> {
        val e = env(batchRows = 30)
        seedVod(e, P, 1..300)
        e.batcher.beginSnapshot(P, "MOVIE")
        restamp(e, "MOVIE")
        val unseen = countWhere(e, "content_type = 'MOVIE' AND indexed_at = 0")
        assertThat(unseen).isGreaterThan(30)
        e.runner.reset()
        e.runner.failAtTx = 2
        assertThat(runCatching { e.batcher.finishSnapshot(P, "MOVIE") }.isFailure).isTrue()
        val remaining = countWhere(e, "content_type = 'MOVIE' AND indexed_at = 0")
        assertThat(remaining).isEqualTo(unseen - 30)
        // Content and index rows stayed in step: no movie exists without its index row or vice versa.
        assertThat(countWhere(e, "content_type = 'MOVIE'")).isEqualTo(300 - 30)
        assertThat(movieCount(e)).isEqualTo(300 - 30)

        e.runner.failAtTx = null
        e.batcher.finishSnapshot(P, "MOVIE")
        assertThat(countWhere(e, "content_type = 'MOVIE' AND indexed_at = 0")).isEqualTo(0)
        assertThat(countWhere(e, "content_type = 'MOVIE'")).isEqualTo(300 - unseen)
        assertThat(movieCount(e)).isEqualTo(300 - unseen)
    }

    @Test
    fun `batched stale marking matches the single statement and uses short transactions`() = runBlocking<Unit> {
        val old = env()
        val new = env(batchRows = 50)
        for (e in listOf(old, new)) {
            seedVod(e, P, 1..300)
            seedVod(e, OTHER, 1..20)
        }
        val oldMarked = oldMarkRowsStale(old, "MOVIE")
        new.runner.reset()
        val newMarked = new.batcher.markRowsStale(P, "MOVIE")

        assertThat(newMarked).isEqualTo(oldMarked)
        assertThat(new.runner.txCount).isEqualTo(6)
        assertThat(dumpIndex(new)).containsExactlyElementsIn(dumpIndex(old)).inOrder()
        assertThat(countWhere(new, "stale_state = 'STALE_REMOTE' AND provider_id = $OTHER")).isEqualTo(0)
    }

    // ---- fixtures ----

    private suspend fun rebuild(e: Env, providerId: Long, indexedAt: Long): Int =
        if (e.batched) e.batcher.replaceLiveIndexFromChannels(providerId, indexedAt)
        else oldReplaceLiveIndexFromChannels(e, providerId, indexedAt)

    // ---- Reference: the former single-transaction statements, as plain SQL ----

    private fun exec(e: Env, sql: String) = e.db.openHelper.writableDatabase.execSQL(sql)

    private fun scalar(e: Env, sql: String): Int =
        e.db.openHelper.writableDatabase.query(sql).use { it.moveToFirst(); it.getInt(0) }

    private fun oldReplaceLiveIndexFromChannels(e: Env, providerId: Long, indexedAt: Long): Int {
        val db = e.db.openHelper.writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM xtream_content_index WHERE provider_id = $providerId AND content_type = 'LIVE'")
            db.execSQL(
                """
                INSERT INTO xtream_content_index (
                    provider_id, content_type, remote_id, local_content_id, name,
                    category_id, category_name, image_url, container_extension, rating,
                    added_at, remote_updated_at, is_adult, indexed_at, detail_hydrated_at,
                    stale_state, error_state, sync_fingerprint
                )
                SELECT provider_id, 'LIVE', CAST(stream_id AS TEXT),
                    CASE WHEN id > 0 THEN id ELSE NULL END, name,
                    category_id, COALESCE(category_name, group_title), logo_url, NULL, 0,
                    0, 0, is_adult, $indexedAt, $indexedAt, 'ACTIVE', NULL, sync_fingerprint
                FROM channels WHERE provider_id = $providerId
                """.trimIndent()
            )
            val count = db.query("SELECT COUNT(*) FROM xtream_content_index WHERE provider_id = $providerId AND content_type = 'LIVE'")
                .use { it.moveToFirst(); it.getInt(0) }
            db.setTransactionSuccessful()
            return count
        } finally {
            db.endTransaction()
        }
    }

    private fun oldBeginSnapshot(e: Env, type: String) =
        exec(e, "UPDATE xtream_content_index SET indexed_at = 0 WHERE provider_id = $P AND content_type = '$type'")

    /** Deletes the unseen content rows, then the unseen index rows; returns the content rows deleted. */
    private fun oldPruneCompletedSnapshot(e: Env, type: String): Int {
        val db = e.db.openHelper.writableDatabase
        db.beginTransaction()
        try {
            val before = scalar(e, "SELECT COUNT(*) FROM ${if (type == "MOVIE") "movies" else "series"} WHERE provider_id = $P")
            if (type == "MOVIE") {
                db.execSQL(
                    "DELETE FROM movies WHERE provider_id = $P AND CAST(stream_id AS TEXT) IN " +
                        "(SELECT remote_id FROM xtream_content_index WHERE provider_id = $P AND content_type = 'MOVIE' AND indexed_at = 0)"
                )
            } else {
                db.execSQL(
                    "DELETE FROM series WHERE provider_id = $P AND COALESCE(NULLIF(provider_series_id, ''), CAST(series_id AS TEXT)) IN " +
                        "(SELECT remote_id FROM xtream_content_index WHERE provider_id = $P AND content_type = 'SERIES' AND indexed_at = 0)"
                )
            }
            val after = scalar(e, "SELECT COUNT(*) FROM ${if (type == "MOVIE") "movies" else "series"} WHERE provider_id = $P")
            db.execSQL("DELETE FROM xtream_content_index WHERE provider_id = $P AND content_type = '$type' AND indexed_at = 0")
            db.setTransactionSuccessful()
            return before - after
        } finally {
            db.endTransaction()
        }
    }

    private fun oldMarkRowsStale(e: Env, type: String): Int {
        val matching = countWhere(e, "provider_id = $P AND content_type = '$type'")
        exec(
            e,
            "UPDATE xtream_content_index SET stale_state = 'STALE_REMOTE', error_state = NULL " +
                "WHERE provider_id = $P AND content_type = '$type'"
        )
        return matching
    }

    private suspend fun seedChannels(e: Env, providerId: Long, range: IntRange) {
        e.db.channelDao().insertAll(
            range.map {
                ChannelEntity(
                    streamId = it.toLong(), name = "Channel $it", streamUrl = "http://x/$it.ts",
                    providerId = providerId, categoryId = 10L, categoryName = "Live", number = it
                )
            }
        )
    }

    /** Movies and series 1..n, each with an index row; every third row is "still on the provider". */
    private suspend fun seedVod(e: Env, providerId: Long, range: IntRange) {
        e.db.movieDao().insertAll(range.map { MovieEntity(providerId = providerId, streamId = it.toLong(), name = "movie $it") })
        e.db.seriesDao().insertAll(range.map { SeriesEntity(providerId = providerId, seriesId = it.toLong(), name = "series $it") })
        for (type in listOf(ContentType.MOVIE, ContentType.SERIES)) {
            e.db.xtreamContentIndexDao().upsertAll(
                range.map { XtreamContentIndexEntity(providerId, type, it.toString(), name = "${type.name} $it", indexedAt = 50) }
            )
        }
    }

    /** What a full pass does: rows the provider still lists (every third) get a fresh stamp. */
    private fun restamp(e: Env, type: String) {
        e.db.openHelper.writableDatabase.execSQL(
            "UPDATE xtream_content_index SET indexed_at = 900 " +
                "WHERE provider_id = $P AND content_type = '$type' AND CAST(remote_id AS INTEGER) % 3 = 1"
        )
    }

    private fun countWhere(e: Env, where: String): Int =
        e.db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM xtream_content_index WHERE $where")
            .use { it.moveToFirst(); it.getInt(0) }

    private fun movieCount(e: Env): Int =
        e.db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM movies WHERE provider_id = $P")
            .use { it.moveToFirst(); it.getInt(0) }

    private fun dumpIndex(e: Env): List<List<String?>> =
        e.db.openHelper.writableDatabase.query(
            "SELECT content_type, name, remote_id, provider_id, local_content_id, category_id, category_name, " +
                "image_url, is_adult, indexed_at, detail_hydrated_at, stale_state, error_state, sync_fingerprint " +
                "FROM xtream_content_index ORDER BY provider_id, content_type, remote_id"
        ).use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).map { if (c.isNull(it)) null else c.getString(it) })
            }
        }

    private fun dumpContent(e: Env): List<String> =
        e.db.openHelper.writableDatabase.query(
            "SELECT 'movie ' || stream_id || ' ' || provider_id FROM movies UNION ALL " +
                "SELECT 'series ' || series_id || ' ' || provider_id FROM series ORDER BY 1"
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    // ---- harness ----

    private class CountingRunner(private val delegate: DatabaseTransactionRunner) : DatabaseTransactionRunner {
        var depth = 0
        var txCount = 0
        var maxDepthSeen = 0
        var failAtTx: Int? = null

        fun reset() {
            txCount = 0
            maxDepthSeen = 0
        }

        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            if (depth == 0) {
                txCount++
                if (failAtTx == txCount) error("injected failure in tx $txCount")
            }
            depth++
            maxDepthSeen = maxOf(maxDepthSeen, depth)
            try {
                return delegate.inTransaction(block)
            } finally {
                depth--
            }
        }
    }

    private inner class Env(
        val db: StreamVaultDatabase,
        val runner: CountingRunner,
        val batcher: XtreamIndexBatcher,
        val batched: Boolean
    )

    /** [batchRows] null builds the old-path env (single-transaction reference SQL). */
    private fun env(batchRows: Int? = null): Env {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            for (id in listOf(P, OTHER)) {
                db.providerDao().insert(ProviderEntity(id = id, name = "Fixture $id", type = ProviderType.XTREAM_CODES))
            }
        }
        val runner = CountingRunner(RoomDatabaseTransactionRunner(db))
        val batcher = XtreamIndexBatcher(db.xtreamContentIndexDao(), runner, ProviderWorkflowCommitFence(), batchRows ?: 2000)
        return Env(db, runner, batcher, batched = batchRows != null).also { envs += it }
    }

    private companion object {
        const val P = 1L
        const val OTHER = 2L
    }
}
