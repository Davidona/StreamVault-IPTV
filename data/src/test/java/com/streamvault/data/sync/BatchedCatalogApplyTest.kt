package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.CatalogSyncDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.ProviderWorkflowPhase
import com.streamvault.data.local.entity.ProviderWorkflowReason
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * docs/startup-database-lock-plan.md H6: the batched apply gives the same final catalog as the
 * single-transaction apply, never holds a transaction longer than one batch, deletes last, and
 * stops cleanly when the section is switched off or the commit fence fails between batches.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BatchedCatalogApplyTest {
    private val envs = mutableListOf<Env>()

    @After
    fun tearDown() {
        envs.forEach { it.db.close() }
    }

    // ---- 1. Equivalence ----

    @Test
    fun `batched apply leaves exactly the tables the single transaction leaves`() = runBlocking<Unit> {
        val single = env(batched = false)
        val batched = env(batched = true, batchRows = 97)
        listOf(single, batched).forEach { runScenario(it) }

        val expected = dumpAll(single)
        val actual = dumpAll(batched)
        // Guard against an empty comparison.
        assertThat(expected.getValue("movies")).isNotEmpty()
        assertThat(expected.getValue("channels")).isNotEmpty()
        assertThat(expected.getValue("series")).isNotEmpty()
        assertThat(expected.getValue("favorites")).isNotEmpty()
        assertThat(expected.getValue("fts movies renamed")).isNotEmpty()
        for ((name, rows) in expected) {
            assertThat(actual.getValue(name)).containsExactlyElementsIn(rows).inOrder()
        }
        // The batched run really did use many transactions.
        assertThat(batched.log.ops.size).isGreaterThan(30)
        assertThat(single.log.ops.map { it.tx }.distinct().size).isAtMost(single.log.ops.size)
    }

    @Test
    fun `staged and coverage and upsert-only paths are equivalent too`() = runBlocking<Unit> {
        val single = env(batched = false)
        val batched = env(batched = true, batchRows = 53)
        listOf(single, batched).forEach { e ->
            e.store.replaceLiveCatalog(P, categories(), channels(1..300))
            e.store.replaceMovieCatalog(P, categories(), movies(1..700).asSequence())

            val live = e.store.newSessionId()
            e.store.stageChannelBatch(P, live, channels(100..400, rename = 3))
            e.store.applyStagedLiveCatalogWithCoverage(P, live, categories(), setOf(LIVE_CAT), pruneCategories = true)

            val live2 = e.store.newSessionId()
            e.store.stageChannelBatch(P, live2, channels(350..450))
            e.store.applyStagedLiveCatalogUpsertOnly(P, live2, categories())

            val movies = e.store.newSessionId()
            e.store.stageMovieBatch(P, movies, movies(300..900, rename = 4))
            e.store.applyStagedMovieCatalog(P, movies, categories())

            val movies2 = e.store.newSessionId()
            e.store.stageMovieBatch(P, movies2, movies(880..950))
            e.store.applyStagedMovieCatalogUpsertOnly(P, movies2, categories())

            val series = e.store.newSessionId()
            e.store.stageSeriesBatch(P, series, series(1..250))
            e.store.applyStagedSeriesCatalog(P, series, categories())
            e.store.upsertSeriesCatalog(P, categories(), series(200..300, rename = 2).asSequence())
        }
        val expected = dumpAll(single)
        val actual = dumpAll(batched)
        for ((name, rows) in expected) {
            assertThat(actual.getValue(name)).containsExactlyElementsIn(rows).inOrder()
        }
        assertThat(expected.getValue("movies")).isNotEmpty()
        assertThat(expected.getValue("channels")).isNotEmpty()
        assertThat(expected.getValue("series")).isNotEmpty()
    }

    // ---- 2. Transaction size and ordering ----

    @Test
    fun `no transaction covers more than one batch of keys and deletes come last`() = runBlocking<Unit> {
        val batchRows = 50
        val e = env(batched = true, batchRows = batchRows)
        e.store.replaceMovieCatalog(P, null, movies(1..900).asSequence())
        e.log.reset()

        val newCatalog = movies(1..900).filter { it.streamId % 6L != 0L }.map { rename(it, 5) } + movies(2000..2099)
        e.store.replaceMovieCatalog(P, null, newCatalog.asSequence())

        val unionKeys = ((1..900L) + (2000..2099L)).toSortedSet()
        val ops = e.log.ops
        val expectedRanges = (unionKeys.size + batchRows - 1) / batchRows
        assertThat(ops).hasSize(expectedRanges * 3)
        for (op in ops) {
            val inside = unionKeys.count { it in op.from..op.to }
            assertThat(inside).isAtMost(batchRows)
        }
        // Every op is its own transaction.
        assertThat(ops.map { it.tx }.distinct()).hasSize(ops.size)
        val lastUpdate = ops.indexOfLast { it.kind == "update" }
        val firstInsert = ops.indexOfFirst { it.kind == "insert" }
        val lastInsert = ops.indexOfLast { it.kind == "insert" }
        val firstDelete = ops.indexOfFirst { it.kind == "delete" }
        assertThat(lastUpdate).isLessThan(firstInsert)
        assertThat(lastInsert).isLessThan(firstDelete)
        // The ranges tile the key space without gaps or overlaps.
        val updateRanges = ops.filter { it.kind == "update" }
        assertThat(updateRanges.first().from).isEqualTo(Long.MIN_VALUE)
        assertThat(updateRanges.last().to).isEqualTo(Long.MAX_VALUE)
        updateRanges.zipWithNext().forEach { (a, b) -> assertThat(b.from).isEqualTo(a.to + 1) }
        assertThat(movieStreamIds(e)).containsExactlyElementsIn(newCatalog.map { it.streamId })
    }

    @Test
    fun `the single transaction path runs each statement once over the full range`() = runBlocking<Unit> {
        val e = env(batched = false)
        e.store.replaceMovieCatalog(P, null, movies(1..300).asSequence())
        e.log.reset()
        e.store.replaceMovieCatalog(P, null, movies(100..400).asSequence())
        // Old behaviour: the three statements run through the unranged names (not recorded), so no
        // ranged op was issued at all.
        assertThat(e.log.ops).isEmpty()
        assertThat(movieStreamIds(e)).containsExactlyElementsIn((100..400L).toList())
    }

    // ---- 3. Section switched off mid-apply ----

    @Test
    fun `a section switched off mid-apply stops the remaining batches`() = runBlocking<Unit> {
        var calls = 0
        var flipAfter = Int.MAX_VALUE
        val e = env(
            batched = true, batchRows = 40,
            sectionPolicy = { _ ->
                calls++
                policy(movies = calls <= flipAfter)
            }
        )
        e.store.replaceMovieCatalog(P, null, movies(1..400).asSequence())
        e.log.reset()
        calls = 0
        flipAfter = 6

        // New catalog drops 1..100 (stale deletes would normally remove them) and adds 1000..1049.
        e.store.replaceMovieCatalog(P, null, (movies(101..400) + movies(1000..1049)).asSequence())

        // 1 capture check + 5 ops ran, then the section was off.
        assertThat(e.log.ops).hasSize(5)
        assertThat(e.log.ops.none { it.kind == "delete" }).isTrue()
        // Nothing was deleted and the staged rows are gone.
        assertThat(movieStreamIds(e)).containsAtLeastElementsIn((1..400L).toList())
        assertThat(count(e, "movie_import_stage")).isEqualTo(0)
    }

    // ---- 4. Failure in a middle batch ----

    @Test
    fun `a failure in a middle batch clears the session and keeps what was committed`() = runBlocking<Unit> {
        val e = env(batched = true, batchRows = 50)
        e.store.replaceMovieCatalog(P, null, movies(1..900).asSequence())
        val before = movieStreamIds(e)
        e.log.reset()
        e.failOnOp = 25 // ops 1..20 update, 21..40 insert, 41..60 delete: dies mid-insert phase

        val catalog = movies(1..900).filter { it.streamId % 6L != 0L }.map { rename(it, 5) } + movies(2000..2099)
        val failure = runCatching { e.store.replaceMovieCatalog(P, null, catalog.asSequence()) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        assertThat(failure).hasMessageThat().contains("injected")
        // Session cleared exactly as in the single transaction path.
        assertThat(count(e, "movie_import_stage")).isEqualTo(0)
        // Documented partial state: all update batches are committed, the insert phase got part way
        // (new rows live in the last ranges, so none yet) and no stale row was deleted.
        assertThat(e.log.ops.count { it.kind == "update" }).isEqualTo(20)
        assertThat(movieStreamIds(e)).containsExactlyElementsIn(before)
        assertThat(movieNames(e).getValue(5L)).startsWith("Renamed")
        assertThat(movieNames(e).getValue(6L)).startsWith("Movie") // 6 is stale and still present

        // The next refresh finishes the job.
        e.failOnOp = null
        e.store.replaceMovieCatalog(P, null, catalog.asSequence())
        assertThat(movieStreamIds(e)).containsExactlyElementsIn(catalog.map { it.streamId })
    }

    // ---- 5. Commit fence ----

    @Test
    fun `a commit fence that fails in a later batch aborts the rest`() = runBlocking<Unit> {
        val e = env(batched = true, batchRows = 50, fence = true)
        val workflowDao = e.db.providerWorkflowDao()
        val ticket = workflowDao.request(P, ProviderWorkflowPhase.PRIMARY_CATALOG, ProviderWorkflowReason.PERIODIC, now = 100L)
        val lease = checkNotNull(workflowDao.claim(ticket, "owner", 101L, 1_000L, staleHeartbeatBefore = 0L))

        withContext(ProviderWorkflowExecutionContext(lease)) {
            e.store.replaceMovieCatalog(P, null, movies(1..900).asSequence())
        }
        e.log.reset()

        var superseded = false
        e.beforeTx = {
            if (!superseded && e.log.ops.size >= 5) {
                superseded = true
                workflowDao.request(
                    P, ProviderWorkflowPhase.PREPARE, ProviderWorkflowReason.CONFIG_CHANGE,
                    now = 200L, supersede = true, force = true
                )
            }
        }
        val failure = runCatching {
            withContext(ProviderWorkflowExecutionContext(lease)) {
                e.store.replaceMovieCatalog(P, null, movies(2..900).asSequence())
            }
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(ProviderWorkflowSupersededException::class.java)
        assertThat(e.log.ops).hasSize(5)
        assertThat(e.log.ops.none { it.kind == "delete" }).isTrue()
        // Stale movie 1 was never deleted, and the staged rows were cleared.
        assertThat(movieStreamIds(e)).contains(1L)
        assertThat(count(e, "movie_import_stage")).isEqualTo(0)
    }

    // ---- 6. A hook keeps the apply atomic ----

    @Test
    fun `a throwing after-commit hook rolls the whole replacement back even with batching on`() = runBlocking<Unit> {
        val e = env(batched = true, batchRows = 50)
        e.store.replaceLiveCatalog(P, null, channels(1..200))
        val before = dumpAll(e)
        e.log.reset()

        val session = e.store.newSessionId()
        e.store.stageChannelBatch(P, session, channels(100..400, rename = 3))
        val failure = runCatching {
            e.store.applyStagedLiveCatalog(P, session, null) { error("promotion failed") }
        }.exceptionOrNull()

        assertThat(failure).hasMessageThat().contains("promotion failed")
        // A hook keeps the single transaction: no ranged statements, nothing changed, stage cleared.
        assertThat(e.log.ops).isEmpty()
        assertThat(dumpAll(e)).isEqualTo(before)
        assertThat(count(e, "channel_import_stage")).isEqualTo(0)

        // Without a hook the same apply is batched.
        val session2 = e.store.newSessionId()
        e.store.stageChannelBatch(P, session2, channels(100..400, rename = 3))
        e.store.applyStagedLiveCatalog(P, session2, null)
        assertThat(e.log.ops).isNotEmpty()
    }

    // ---- scenario and fixtures ----

    private suspend fun runScenario(e: Env) {
        val cats = categories()
        // Initial catalog.
        e.store.replaceLiveCatalog(P, cats, channels(1..400))
        e.store.replaceMovieCatalog(P, cats, movies(1..1500).asSequence())
        e.store.replaceSeriesCatalog(P, cats, series(1..300).asSequence())

        // User state: protection, favourites and history on kept, renamed and soon-removed rows.
        val sql = e.db.openHelper.writableDatabase
        sql.execSQL("UPDATE movies SET is_user_protected = 1 WHERE stream_id % 11 = 0")
        sql.execSQL("UPDATE channels SET is_user_protected = 1 WHERE stream_id % 13 = 0")
        sql.execSQL("UPDATE series SET is_user_protected = 1 WHERE series_id % 17 = 0")
        for (stream in listOf(3L, 7L, 10L, 14L, 21L, 1400L)) {
            val id = e.db.movieDao().getByProviderSync(P).single { it.streamId == stream }.id
            e.db.favoriteDao().insert(
                FavoriteEntity(providerId = P, contentId = id, contentType = ContentType.MOVIE, position = stream.toInt(), addedAt = 5L)
            )
            e.db.playbackHistoryDao().insertOrUpdate(
                PlaybackHistoryEntity(
                    contentId = id, contentType = ContentType.MOVIE, providerId = P,
                    title = "Movie $stream", resumePositionMs = 1000L + stream, lastWatchedAt = 10L
                )
            )
        }
        for (stream in listOf(5L, 7L, 100L)) {
            val id = e.db.channelDao().getByProviderSync(P).single { it.streamId == stream }.id
            e.db.favoriteDao().insert(
                FavoriteEntity(providerId = P, contentId = id, contentType = ContentType.LIVE, position = stream.toInt(), addedAt = 5L)
            )
        }

        // Second refresh: every 7th removed, every 5th renamed, new ones added.
        e.store.replaceLiveCatalog(P, cats, channels(1..400, skipEvery = 7, rename = 5) + channels(5000..5099))
        e.store.replaceMovieCatalog(
            P, cats,
            (movies(1..1500, skipEvery = 7, rename = 5) + movies(5000..5299)).asSequence()
        )
        e.store.replaceSeriesCatalog(
            P, cats,
            (series(1..300, skipEvery = 7, rename = 5) + series(5000..5049)).asSequence()
        )

        // A partial refresh that only upserts.
        e.store.upsertMovieCatalog(P, cats, movies(10..60, rename = 2).asSequence())
        e.store.upsertLiveCatalog(P, cats, channels(10..40, rename = 2))
        e.store.upsertSeriesCatalog(P, cats, series(10..40, rename = 2).asSequence())
    }

    private fun dumpAll(e: Env): Map<String, List<List<String?>>> {
        val sql = e.db.openHelper.writableDatabase
        fun dump(query: String, vararg skip: String): List<List<String?>> =
            sql.query(query).use { c ->
                val keep = (0 until c.columnCount).filter { c.getColumnName(it) !in skip }
                buildList {
                    while (c.moveToNext()) add(keep.map { if (c.isNull(it)) null else c.getString(it) })
                }
            }
        fun fts(table: String, base: String, match: String) = dump(
            "SELECT b.stream_id FROM $table JOIN $base b ON b.id = $table.rowid WHERE $table MATCH '$match' ORDER BY 1"
        )
        val seriesKey = "COALESCE(NULLIF(provider_series_id, ''), CAST(series_id AS TEXT))"
        return linkedMapOf(
            "movies" to dump("SELECT * FROM movies ORDER BY stream_id", "id"),
            "channels" to dump("SELECT * FROM channels ORDER BY stream_id", "id"),
            "series" to dump("SELECT * FROM series ORDER BY $seriesKey", "id"),
            "categories" to dump("SELECT * FROM categories ORDER BY type, category_id", "id"),
            "memberships" to dump("SELECT * FROM channel_category_memberships", "id", "channel_id"),
            "favorites" to dump(
                """
                SELECT f.content_type, f.position, f.remote_content_id, f.catalog_missing_since IS NULL,
                  CASE f.content_type
                    WHEN 'MOVIE' THEN (SELECT stream_id FROM movies WHERE id = f.content_id)
                    WHEN 'LIVE' THEN (SELECT stream_id FROM channels WHERE id = f.content_id)
                  END
                FROM favorites f ORDER BY f.content_type, f.position
                """.trimIndent()
            ),
            "history" to dump(
                """
                SELECT h.content_type, h.resume_position_ms, h.remote_content_id, h.catalog_missing_since IS NULL,
                  (SELECT stream_id FROM movies WHERE id = h.content_id)
                FROM playback_history h ORDER BY h.content_type, h.resume_position_ms
                """.trimIndent()
            ),
            "tmdb identities" to dump("SELECT tmdb_id, content_type FROM tmdb_identity ORDER BY 1, 2"),
            "fts movies renamed" to fts("movies_fts", "movies", "renamed*"),
            "fts movies old" to fts("movies_fts", "movies", "movie*"),
            "fts channels renamed" to fts("channels_fts", "channels", "renamed*"),
            "fts channels old" to fts("channels_fts", "channels", "channel*")
        )
    }

    private fun categories() = listOf(
        CategoryEntity(categoryId = LIVE_CAT, name = "Live", type = ContentType.LIVE, providerId = P),
        CategoryEntity(categoryId = MOVIE_CAT, name = "Movies", type = ContentType.MOVIE, providerId = P),
        CategoryEntity(categoryId = SERIES_CAT, name = "Series", type = ContentType.SERIES, providerId = P)
    )

    private fun title(prefix: String, n: Long, rename: Int) =
        if (rename > 0 && n % rename == 0L) "Renamed $prefix $n" else "$prefix $n"

    private fun channels(range: LongRange, skipEvery: Int = 0, rename: Int = 0) =
        range.filter { skipEvery == 0 || it % skipEvery != 0L }.map {
            ChannelEntity(
                streamId = it, name = title("Channel", it, rename), streamUrl = "http://x/live/$it.ts",
                providerId = P, categoryId = LIVE_CAT, categoryName = "Live", number = it.toInt()
            )
        }

    private fun channels(range: IntRange, skipEvery: Int = 0, rename: Int = 0) =
        channels(range.first.toLong()..range.last.toLong(), skipEvery, rename)

    private fun movies(range: LongRange, skipEvery: Int = 0, rename: Int = 0) =
        range.filter { skipEvery == 0 || it % skipEvery != 0L }.map {
            MovieEntity(
                streamId = it, name = title("Movie", it, rename), streamUrl = "http://x/movie/$it.mp4",
                providerId = P, categoryId = MOVIE_CAT, categoryName = "Movies",
                tmdbId = if (it % 4 == 0L) 90_000 + it % 50 else null, addedAt = 1_000L + it
            )
        }

    private fun movies(range: IntRange, skipEvery: Int = 0, rename: Int = 0) =
        movies(range.first.toLong()..range.last.toLong(), skipEvery, rename)

    private fun rename(movie: MovieEntity, every: Int) =
        movie.copy(name = title("Movie", movie.streamId, every), sortName = catalogSortKey(title("Movie", movie.streamId, every)))

    private fun series(range: IntRange, skipEvery: Int = 0, rename: Int = 0) =
        range.map { it.toLong() }.filter { skipEvery == 0 || it % skipEvery != 0L }.map {
            SeriesEntity(
                seriesId = it, providerSeriesId = if (it % 2 == 0L) "ps$it" else null,
                name = title("Series", it, rename), providerId = P, categoryId = SERIES_CAT,
                categoryName = "Series", tmdbId = if (it % 3 == 0L) 70_000 + it % 40 else null
            )
        }

    private suspend fun movieStreamIds(e: Env): List<Long> =
        e.db.movieDao().getByProviderSync(P).map { it.streamId }.sorted()

    private suspend fun movieNames(e: Env): Map<Long, String> =
        e.db.movieDao().getByProviderSync(P).associate { it.streamId to it.name }

    private fun count(e: Env, table: String): Int =
        e.db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private fun policy(movies: Boolean) = ProviderContentPolicy(
        ProviderType.XTREAM_CODES, CatalogLayout.SPLIT,
        if (movies) emptySet() else setOf(ProviderContentSection.MOVIES),
        GuideSourcePolicy.AUTO
    )

    // ---- harness ----

    private data class Op(val kind: String, val from: Long, val to: Long, val tx: Int)

    private class OpLog {
        val ops = mutableListOf<Op>()
        fun reset() = ops.clear()
    }

    private inner class Env(
        val db: StreamVaultDatabase,
        val log: OpLog,
        val runner: RecordingRunner
    ) {
        lateinit var store: SyncCatalogStore
        var failOnOp: Int? = null
        var beforeTx: (suspend () -> Unit)? = null
    }

    private class RecordingRunner(private val delegate: DatabaseTransactionRunner) : DatabaseTransactionRunner {
        var depth = 0
        var txCount = 0
        var current = 0
        var beforeTx: (suspend () -> Unit)? = null

        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            if (depth == 0) {
                beforeTx?.invoke()
                txCount++
                current = txCount
            }
            depth++
            try {
                return delegate.inTransaction(block)
            } finally {
                depth--
            }
        }
    }

    private fun env(
        batched: Boolean,
        batchRows: Int = 2000,
        sectionPolicy: (suspend (Long) -> ProviderContentPolicy?)? = null,
        fence: Boolean = false
    ): Env {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking { db.providerDao().insert(ProviderEntity(id = P, name = "Fixture", type = ProviderType.XTREAM_CODES)) }
        val log = OpLog()
        val runner = RecordingRunner(RoomDatabaseTransactionRunner(db))
        val env = Env(db, log, runner)
        val recording = RecordingSyncDao(db.catalogSyncDao(), log, runner) { env.failOnOp }
        env.store = SyncCatalogStore(
            db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
            recording, db.tmdbIdentityDao(), runner,
            workflowCommitFence = if (fence) ProviderWorkflowCommitFence(db.providerWorkflowDao()) else ProviderWorkflowCommitFence(),
            sectionPolicy = sectionPolicy,
            batchedApply = batched,
            applyBatchRows = batchRows
        )
        runner.beforeTx = { env.beforeTx?.invoke() }
        envs += env
        return env
    }

    /** Records every ranged statement the store issues, then runs it on the real DAO. */
    private class RecordingSyncDao(
        private val real: CatalogSyncDao,
        private val log: OpLog,
        private val runner: RecordingRunner,
        private val failOnOp: () -> Int?
    ) : CatalogSyncDao by real {
        private fun record(kind: String, from: Long, to: Long) {
            log.ops += Op(kind, from, to, runner.current)
            if (failOnOp() == log.ops.size) error("injected failure in op ${log.ops.size}")
        }

        override suspend fun updateChangedChannelsFromStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("update", fromKey, toKey); real.updateChangedChannelsFromStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun insertMissingChannelsFromStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("insert", fromKey, toKey); real.insertMissingChannelsFromStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun deleteStaleChannelsForStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("delete", fromKey, toKey); real.deleteStaleChannelsForStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun updateChangedMoviesFromStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("update", fromKey, toKey); real.updateChangedMoviesFromStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun insertMissingMoviesFromStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("insert", fromKey, toKey); real.insertMissingMoviesFromStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun deleteStaleMoviesForStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("delete", fromKey, toKey); real.deleteStaleMoviesForStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun updateChangedSeriesFromStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("update", fromKey, toKey); real.updateChangedSeriesFromStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun insertMissingSeriesFromStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("insert", fromKey, toKey); real.insertMissingSeriesFromStageInRange(p, s, fromKey, toKey)
        }

        override suspend fun deleteStaleSeriesForStageInRange(p: Long, s: Long, fromKey: Long, toKey: Long) {
            record("delete", fromKey, toKey); real.deleteStaleSeriesForStageInRange(p, s, fromKey, toKey)
        }
    }

    private companion object {
        const val P = 1L
        const val LIVE_CAT = 10L
        const val MOVIE_CAT = 20L
        const val SERIES_CAT = 30L
    }
}
