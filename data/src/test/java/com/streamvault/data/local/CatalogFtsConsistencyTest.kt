package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelImportStageEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.MovieImportStageEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.SeriesImportStageEntity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * docs/startup-database-lock-plan.md H4 and H5: the search index must stay correct without the
 * per-refresh `rebuild`, so every write path that changes a name has to fire Room's content-sync
 * triggers. These run against the real FTS4 tables and the real DAO SQL.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CatalogFtsConsistencyTest {

    private lateinit var db: StreamVaultDatabase

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = P, name = "Fixture", type = ProviderType.XTREAM_CODES))
        db.categoryDao().insertAll(
            listOf(
                CategoryEntity(categoryId = CAT, name = "Cat", type = ContentType.LIVE, providerId = P),
                CategoryEntity(categoryId = CAT + 1, name = "Cat2", type = ContentType.LIVE, providerId = P)
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---- H5a: REPLACE-style re-insert of a renamed item ----

    @Test
    fun `movie re-insert, recursive triggers on`() = runBlocking<Unit> { setRecursiveTriggers(true); movieReinsert() }

    @Test
    fun `movie re-insert, recursive triggers off`() = runBlocking<Unit> { setRecursiveTriggers(false); movieReinsert() }

    @Test
    fun `channel re-insert, recursive triggers on`() = runBlocking<Unit> { setRecursiveTriggers(true); channelReinsert() }

    @Test
    fun `channel re-insert, recursive triggers off`() = runBlocking<Unit> { setRecursiveTriggers(false); channelReinsert() }

    @Test
    fun `single insert of existing rows, recursive triggers off`() = runBlocking<Unit> { setRecursiveTriggers(false); singleInsert() }

    @Test
    fun `memberships survive re-insert, recursive triggers off`() = runBlocking<Unit> { setRecursiveTriggers(false); membershipsKept() }

    private suspend fun movieReinsert() {
        db.movieDao().insertAll(listOf(movie(1, "Alpha Movie")))
        db.movieDao().insertAll(listOf(movie(1, "Bravo Movie")))
        val alpha = match("movies_fts", "alpha*")
        val bravo = match("movies_fts", "bravo*")
        val integrity = integrityOk("movies_fts")
        println("H5a movies: alpha*=$alpha bravo*=$bravo integrity=$integrity")
        assertWithMessage("old name still matches").that(alpha).isEmpty()
        assertWithMessage("new name matches").that(bravo).containsExactly(1L)
        assertWithMessage("integrity-check").that(integrity).isTrue()
    }

    private suspend fun channelReinsert() {
        db.channelDao().insertAll(listOf(channel(1, "Alpha News")))
        db.channelDao().insertAll(listOf(channel(1, "Bravo News")))
        val alpha = match("channels_fts", "alpha*")
        val bravo = match("channels_fts", "bravo*")
        val integrity = integrityOk("channels_fts")
        println("H5a channels: alpha*=$alpha bravo*=$bravo integrity=$integrity")
        assertWithMessage("old name still matches").that(alpha).isEmpty()
        assertWithMessage("new name matches").that(bravo).containsExactly(1L)
        assertWithMessage("integrity-check").that(integrity).isTrue()
    }

    @Test
    fun `single insert of existing rows, default settings`() = runBlocking<Unit> { singleInsert() }

    private suspend fun singleInsert() {
        val channelId = db.channelDao().insert(channel(1, "Alpha News"))
        val movieId = db.movieDao().insert(movie(1, "Alpha Movie"))
        val channelAgain = db.channelDao().insert(channel(1, "Bravo News").copy(id = channelId))
        val movieAgain = db.movieDao().insert(movie(1, "Bravo Movie").copy(id = movieId))
        println("H5a insert(): channelId=$channelId again=$channelAgain movieId=$movieId again=$movieAgain " +
            "alpha=${match("channels_fts", "alpha*")}/${match("movies_fts", "alpha*")}")
        assertWithMessage("channel id").that(channelAgain).isEqualTo(channelId)
        assertWithMessage("movie id").that(movieAgain).isEqualTo(movieId)
        assertWithMessage("old channel name").that(match("channels_fts", "alpha*")).isEmpty()
        assertWithMessage("old movie name").that(match("movies_fts", "alpha*")).isEmpty()
        assertWithMessage("channels integrity").that(integrityOk("channels_fts")).isTrue()
        assertWithMessage("movies integrity").that(integrityOk("movies_fts")).isTrue()
    }

    // ---- H5b: children of a re-inserted channel ----

    @Test
    fun `memberships survive re-insert, default settings`() = runBlocking<Unit> { membershipsKept() }

    private suspend fun membershipsKept() {
        db.channelDao().insertAll(listOf(channel(1, "Alpha News")))
        val id = db.channelDao().getByStreamId(P, 1)!!.id
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO channel_category_memberships (channel_id, provider_id, category_id) VALUES ($id, $P, ${CAT + 1})"
        )
        val before = count("channel_category_memberships")
        db.channelDao().insertAll(listOf(channel(1, "Bravo News").copy(id = id)))
        val after = count("channel_category_memberships")
        println("H5b memberships before=$before after=$after")
        assertWithMessage("memberships kept").that(after).isEqualTo(before)
    }

    // ---- H4: the staged apply path ----

    @Test
    fun `staged movie apply keeps the index right without a rebuild`() = runBlocking<Unit> {
        stageMovies(1, listOf(1L to "Alpha Movie", 2L to "Old Movie", 3L to "Gone Movie"))
        applyMovies(1)
        stageMovies(2, listOf(1L to "Bravo Movie", 2L to "Old Movie", 4L to "Fresh Movie"))
        applyMovies(2)
        assertIndex("movies_fts", renamedNew = "bravo*", renamedOld = "alpha*", added = "fresh*", removed = "gone*", kept = "old*")
    }

    @Test
    fun `staged channel apply keeps the index right without a rebuild`() = runBlocking<Unit> {
        stageChannels(1, listOf(1L to "Alpha News", 2L to "Old News", 3L to "Gone News"))
        applyChannels(1)
        stageChannels(2, listOf(1L to "Bravo News", 2L to "Old News", 4L to "Fresh News"))
        applyChannels(2)
        assertIndex("channels_fts", renamedNew = "bravo*", renamedOld = "alpha*", added = "fresh*", removed = "gone*", kept = "old*")
    }

    @Test
    fun `staged series apply keeps the index right without a rebuild`() = runBlocking<Unit> {
        stageSeries(1, listOf(1L to "Alpha Show", 2L to "Old Show", 3L to "Gone Show"))
        applySeries(1)
        stageSeries(2, listOf(1L to "Bravo Show", 2L to "Old Show", 4L to "Fresh Show"))
        applySeries(2)
        assertIndex("series_fts", renamedNew = "bravo*", renamedOld = "alpha*", added = "fresh*", removed = "gone*", kept = "old*")
    }

    // ---- helpers ----

    private fun setRecursiveTriggers(on: Boolean) {
        db.openHelper.writableDatabase.execSQL("PRAGMA recursive_triggers=${if (on) "ON" else "OFF"}")
    }

    private fun assertIndex(table: String, renamedNew: String, renamedOld: String, added: String, removed: String, kept: String) {
        val results = listOf(renamedNew, renamedOld, added, removed, kept).associateWith { match(table, it) }
        val integrity = integrityOk(table)
        println("H4 $table: $results integrity=$integrity")
        assertWithMessage("renamed new").that(results.getValue(renamedNew)).hasSize(1)
        assertWithMessage("renamed old").that(results.getValue(renamedOld)).isEmpty()
        assertWithMessage("added").that(results.getValue(added)).hasSize(1)
        assertWithMessage("removed").that(results.getValue(removed)).isEmpty()
        assertWithMessage("kept").that(results.getValue(kept)).hasSize(1)
        assertWithMessage("integrity-check").that(integrity).isTrue()
    }

    private suspend fun stageMovies(session: Long, rows: List<Pair<Long, String>>) =
        db.catalogSyncDao().insertMovieStages(rows.map { (id, name) ->
            MovieImportStageEntity(sessionId = session, providerId = P, streamId = id, name = name, categoryId = CAT, syncFingerprint = "fp-$name")
        })

    private suspend fun applyMovies(session: Long) = db.catalogSyncDao().run {
        updateChangedMoviesFromStage(P, session)
        insertMissingMoviesFromStage(P, session)
        deleteStaleMoviesForStage(P, session)
    }

    private suspend fun stageChannels(session: Long, rows: List<Pair<Long, String>>) =
        db.catalogSyncDao().insertChannelStages(rows.map { (id, name) ->
            ChannelImportStageEntity(sessionId = session, providerId = P, streamId = id, name = name, categoryId = CAT, syncFingerprint = "fp-$name")
        })

    private suspend fun applyChannels(session: Long) = db.catalogSyncDao().run {
        updateChangedChannelsFromStage(P, session)
        insertMissingChannelsFromStage(P, session)
        deleteStaleChannelsForStage(P, session)
    }

    private suspend fun stageSeries(session: Long, rows: List<Pair<Long, String>>) =
        db.catalogSyncDao().insertSeriesStages(rows.map { (id, name) ->
            SeriesImportStageEntity(sessionId = session, providerId = P, seriesId = id, name = name, categoryId = CAT, syncFingerprint = "fp-$name")
        })

    private suspend fun applySeries(session: Long) = db.catalogSyncDao().run {
        updateChangedSeriesFromStage(P, session)
        insertMissingSeriesFromStage(P, session)
        deleteStaleSeriesForStage(P, session)
    }

    private fun match(table: String, query: String): List<Long> =
        db.openHelper.writableDatabase.query("SELECT rowid FROM $table WHERE $table MATCH '$query'").use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0)) }
        }

    private fun integrityOk(table: String): Boolean = runCatching {
        db.openHelper.writableDatabase.execSQL("INSERT INTO $table($table) VALUES('integrity-check')")
    }.isSuccess

    private fun count(table: String): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private fun movie(id: Long, name: String) =
        MovieEntity(id = id, streamId = id, name = name, providerId = P, categoryId = CAT, streamUrl = "http://x/$id")

    private fun channel(id: Long, name: String) =
        ChannelEntity(id = id, streamId = id, name = name, providerId = P, categoryId = CAT, streamUrl = "http://x/$id")

    private companion object {
        const val P = 1L
        const val CAT = 10L
    }
}
