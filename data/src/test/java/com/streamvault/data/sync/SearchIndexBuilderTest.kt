package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.SearchIndexSchema
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.MovieImportStageEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SearchIndexFillEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.withSearchIndexTriggers
import com.streamvault.data.repository.FoldedCatalogSearch
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.SearchIndexPauseReason
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.util.SearchIndexText
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SearchIndexBuilderTest {
    private lateinit var db: StreamVaultDatabase
    private val playback = MutableStateFlow(false)
    private val sync = MutableStateFlow(false)
    private val search get() = FoldedCatalogSearch(db.foldedSearchDao(), db.searchIndexFillDao())

    @Before fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().withSearchIndexTriggers().build()
        for (id in 1L..2L) db.providerDao().insert(ProviderEntity(id = id, name = "P$id", type = ProviderType.M3U, serverUrl = "s$id"))
    }

    @After fun tearDown() = db.close()

    private fun builder() = SearchIndexBuilder(
        db, playback, sync, SearchIndexBuilder.Timing(startDelayMs = 0, batchRows = 20, restFactor = 0.0, firstRetryMs = 50, maxRetryMs = 50)
    )

    private fun name(random: Random): String {
        val words = listOf("أحمد", "احمد", "الأسود", "الاسود", "ليلة", "ليله", "مصطفى", "والأهلي", "اهلي", "Lupin", "Café", "Ёлки", "ΟΔΟΣ", "2", "٢", "The-Last", "شاهد")
        return List(random.nextInt(1, 4)) { words.random(random) }.joinToString(listOf(" ", " - ", "|").random(random))
    }

    /** Puts the database in the state migration 108 to 109 leaves: rows without a key, empty indexes. */
    private suspend fun upgradedCatalog(rows: Int) {
        val random = Random(7)
        db.channelDao().insertAll(List(rows) { ChannelEntity(streamId = it + 1L, name = name(random), providerId = 1 + it % 2L) })
        db.movieDao().insertAll(List(rows) { MovieEntity(streamId = it + 1L, name = name(random), providerId = 1 + it % 2L) })
        db.seriesDao().insertAll(List(rows) { SeriesEntity(seriesId = it + 1L, name = name(random), providerId = 1 + it % 2L) })
        val sql = db.openHelper.writableDatabase
        val max = SearchIndexSchema.CATALOG_TABLES.map { table ->
            sql.execSQL("UPDATE $table SET search_name = ''"); sql.execSQL("DELETE FROM ${table}_search_fts")
            sql.query("SELECT MAX(id) FROM $table").use { it.moveToFirst(); it.getLong(0) }
        }
        db.searchIndexFillDao().save(SearchIndexFillEntity(section = 0, lastId = 0, channelsMaxId = max[0], moviesMaxId = max[1], seriesMaxId = max[2], rowsDone = 0, percent = 0))
    }

    /** Every search result equals a folded comparison over every row. */
    private suspend fun assertIndexEqualsBruteForce() {
        val sql = db.openHelper.writableDatabase
        for (table in SearchIndexSchema.CATALOG_TABLES) {
            val rows = sql.query("SELECT id, name, provider_id FROM $table").use { c -> buildList { while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1), c.getLong(2))) } }
            sql.query("SELECT COUNT(*) FROM ${table}_search_fts").use { it.moveToFirst(); assertWithMessage("$table index rows").that(it.getInt(0)).isEqualTo(rows.size) }
            for (query in listOf("احمد", "أحمد", "الأسود", "اسود", "ليله", "الاهلي", "lupin", "cafe", "ёлки", "οδος", "2 احمد", "last", "زززز", "شا")) for (provider in 1L..2L) {
                val got = when (table) {
                    "channels" -> search.channelIds(provider, null, query, 10_000)
                    "movies" -> search.movieIds(provider, null, query, 10_000)
                    else -> search.seriesIds(provider, null, query, 10_000)
                }.first()
                assertWithMessage("$table <$query> provider $provider").that(got)
                    .containsExactlyElementsIn(rows.filter { it.third == provider && SearchIndexText.matches(it.second, query) }.map { it.first })
            }
        }
    }

    @Test fun `fill makes the index equal to a brute force comparison and retires the old one`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(150)
        val builder = builder()
        val seen = async { builder.progress.transformWhile { emit(it); it != SearchIndexProgress.Ready }.toList() }
        builder.run()
        val progress = withTimeout(5_000) { seen.await() }
        assertThat(progress.last()).isEqualTo(SearchIndexProgress.Ready)
        val percents = progress.filterIsInstance<SearchIndexProgress.Running>().map { it.percent }
        assertThat(percents).isInOrder()
        assertThat(percents.all { it in 0..99 }).isTrue()
        assertIndexEqualsBruteForce()
        for (table in SearchIndexSchema.CATALOG_TABLES) {
            assertThat(SearchIndexSchema.hasOldIndex(db.openHelper.writableDatabase, table)).isFalse()
        }
        assertThat(db.searchDao().searchAll(1, "lupin*", "lupin", "lupin%", 10).first()).isEmpty()
        // Writes after the switch still reach the new index and no longer the old one.
        db.movieDao().insert(MovieEntity(streamId = 9_999, name = "أحمد الجديد", providerId = 1))
        assertIndexEqualsBruteForce()
    }

    @Test fun `a killed fill resumes at its saved position without going back`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(200)
        val first = builder()
        val job = launch { first.run() }
        db.searchIndexFillDao().observe().first { it != null && it.rowsDone >= 240 }
        job.cancelAndJoin()
        val saved = db.searchIndexFillDao().get()!!
        assertThat(saved.percent).isAtLeast(40)
        assertThat(search.isReady()).isFalse()
        val second = builder()
        val seen = async { second.progress.transformWhile { emit(it); it != SearchIndexProgress.Ready }.toList() }
        second.run()
        assertThat(withTimeout(5_000) { seen.await() }.filterIsInstance<SearchIndexProgress.Running>().all { it.percent >= saved.percent }).isTrue()
        assertIndexEqualsBruteForce()
    }

    @Test fun `playback and sync pause the fill, and rows changed meanwhile stay correct`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(200)
        val builder = builder()
        val job = launch { builder.run() }
        db.searchIndexFillDao().observe().first { it != null && it.section == 1 && it.rowsDone >= 260 }
        playback.value = true
        withTimeout(5_000) { builder.progress.first { it is SearchIndexProgress.Paused && it.reason == SearchIndexPauseReason.PLAYBACK } }
        val paused = db.searchIndexFillDao().get()!!
        sync.value = true
        playback.value = false
        withTimeout(5_000) { builder.progress.first { it is SearchIndexProgress.Paused && it.reason == SearchIndexPauseReason.PROVIDER_SYNC } }
        assertThat(db.searchIndexFillDao().get()).isEqualTo(paused)

        // A sync renames one row on each side of the position, adds one and removes the rest of provider 1.
        val dao = db.catalogSyncDao()
        val stage = listOf(1L to "كرة القدم", 199L to "ليلة طويلة", 5_000L to "أحمد جديد").map { (stream, title) ->
            MovieImportStageEntity(sessionId = 1, providerId = 1, streamId = stream, name = title, syncFingerprint = "new-$stream")
        }
        dao.insertMovieStages(stage)
        dao.updateChangedMoviesFromStage(1, 1); dao.insertMissingMoviesFromStage(1, 1); dao.deleteStaleMoviesForStage(1, 1)
        // A detail load renames a row through its entity.
        val other = db.movieDao().getByStreamId(2, 200)!!
        db.movieDao().update(other.copy(name = "الأهلي اليوم"))
        sync.value = false
        job.join()
        assertIndexEqualsBruteForce()
        assertThat(search.movieIds(1, null, "كره", 10).first()).hasSize(1)
        assertThat(search.movieIds(2, null, "اهلي اليوم", 10).first()).containsExactly(other.id)
    }

    @Test fun `deleting a provider mid fill leaves no index rows and finishes`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(200)
        val builder = builder()
        val job = launch { builder.run() }
        db.searchIndexFillDao().observe().first { it != null && it.rowsDone >= 100 }
        sync.value = true
        withTimeout(5_000) { builder.progress.first { it is SearchIndexProgress.Paused } }
        val before = db.searchIndexFillDao().get()!!.percent
        db.openHelper.writableDatabase.execSQL("DELETE FROM providers WHERE id = 1")
        sync.value = false
        withTimeout(10_000) { job.join() }
        assertThat(before).isLessThan(100)
        assertThat(builder.progress.first()).isEqualTo(SearchIndexProgress.Ready)
        assertIndexEqualsBruteForce()
    }

    @Test fun `a failure is reported and retried`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(100)
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER broken BEFORE INSERT ON search_index_fill WHEN NEW.rows_done > 60 BEGIN SELECT RAISE(ABORT, 'broken'); END")
        val builder = builder()
        val job = launch { builder.run() }
        withTimeout(5_000) { builder.progress.first { it is SearchIndexProgress.Failed } }
        sql.execSQL("DROP TRIGGER broken")
        withTimeout(10_000) { job.join() }
        assertIndexEqualsBruteForce()
    }

    /** Fails like a bug or a broken read would, not like SQLite. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class FailingOnce(private val real: StateFlow<Boolean>) : StateFlow<Boolean> by real {
        private val failed = AtomicBoolean(false)
        override val value: Boolean
            get() = if (failed.compareAndSet(false, true)) throw IllegalStateException("broken") else real.value
    }

    @Test fun `a failure that is not an sql error is reported and retried`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(30)
        val builder = SearchIndexBuilder(
            db, playback, FailingOnce(sync), SearchIndexBuilder.Timing(startDelayMs = 0, batchRows = 20, restFactor = 0.0, firstRetryMs = 500, maxRetryMs = 500)
        )
        val job = async(SupervisorJob()) { builder.run() }
        withTimeout(5_000) { builder.progress.first { it is SearchIndexProgress.Failed } }
        withTimeout(10_000) { job.await() }
        assertThat(builder.progress.first()).isEqualTo(SearchIndexProgress.Ready)
        assertIndexEqualsBruteForce()
    }

    @Test fun `cancelling stops the fill and is not a failure`() = runBlocking<Unit>(Dispatchers.Default) {
        upgradedCatalog(30)
        playback.value = true
        val builder = builder()
        val job = launch { builder.run() }
        withTimeout(5_000) { builder.progress.first { it is SearchIndexProgress.Paused } }
        withTimeout(5_000) { job.cancelAndJoin() }
        assertThat(job.isCancelled).isTrue()
        assertThat(builder.progress.first()).isInstanceOf(SearchIndexProgress.Paused::class.java)
    }

    /**
     * The expected ids come from how each title was made (which word, which attached letters), not from
     * [SearchIndexText], so a spelling the key misses fails here.
     */
    @Test fun `attached letters, spelling and article are found through the index`() = runBlocking<Unit>(Dispatchers.Default) {
        val spellings = mapOf(
            "اهلي" to listOf("أهلي", "اهلى", "أَهْلِي"), "عربي" to listOf("عربي", "عربى", "عـربي"), "مدينه" to listOf("مدينة", "مدينه"),
            "ليل" to listOf("ليل", "لَيْل"), "لعبه" to listOf("لعبة", "لعبه"), "قمر" to listOf("قمر"), "حرب" to listOf("حرب")
        )
        val articles = listOf("ال", "وال", "بال", "كال", "فال", "وبال", "فبال", "وكال", "فكال", "لل", "ولل", "فلل")
        val random = Random(11)
        val made = List(2_000) { i ->
            val words = spellings.keys.shuffled(random).take(random.nextInt(1, 3))
            val title = words.joinToString(" ") { word ->
                val spelled = spellings.getValue(word).random(random)
                val attached = (articles + "").random(random)
                // "لل" absorbs the first letter of a word that starts with lam.
                if (attached.endsWith("لل") && word.startsWith("ل")) attached.dropLast(1) + spelled else attached + spelled
            }
            Triple(i + 1L, title, words)
        }
        upgradedCatalog(1)
        db.movieDao().insertAll(made.map { (stream, title, _) -> MovieEntity(streamId = 10_000 + stream, name = title, providerId = 1) })
        val streams = db.movieDao().getByProviderSync(1).associate { it.id to it.streamId - 10_000 }
        // One query word, then two in either order.
        for (words in spellings.keys.map { listOf(it) } + spellings.keys.flatMap { a -> (spellings.keys - a).map { listOf(a, it) } }) {
            for (article in listOf("", "ال")) {
                val query = words.joinToString(" ") { article + it }
                val expected = made.filter { (_, _, used) -> used.containsAll(words) }
                    // By design "الليل" does not find a bare "ليل": too little is left without the article.
                    .filterNot { (_, title, used) ->
                        article.isNotEmpty() && words.any { word ->
                            word.length == 3 && title.split(" ")[used.indexOf(word)] in spellings.getValue(word)
                        }
                    }
                val got = search.movieIds(1, null, query, 10_000).first().map { streams.getValue(it) }.filter { it > 0 }
                assertWithMessage("<$query>").that(got).containsExactlyElementsIn(expected.map { it.first })
            }
        }
    }

    @Test fun `category, protection, inner word and group searches`() = runBlocking<Unit> {
        db.movieDao().insertAll(listOf(
            MovieEntity(streamId = 1, name = "أحمد", providerId = 1, categoryId = 5), MovieEntity(streamId = 2, name = "احمد 2", providerId = 1, categoryId = 6, isUserProtected = true)
        ))
        db.channelDao().insertAll(listOf(ChannelEntity(streamId = 1, name = "One", groupTitle = "رياضة", providerId = 1), ChannelEntity(streamId = 2, name = "ONE_100%", providerId = 1)))
        assertThat(search.movieIds(1, 5, "احمد", 10).first()).hasSize(1)
        assertThat(search.movieIds(1, null, "احمد", 10, includeProtected = false).first()).hasSize(1)
        assertThat(search.movieIds(1, null, "احمد", 1, offset = 1).first()).hasSize(1)
        assertThat(search.movieIds(1, null, "حمد", 10).first()).isEmpty()
        assertThat(search.movieFallbackIds(1, null, "حمد", 10)).hasSize(2)
        assertThat(search.channelIdsContaining(1, null, "رياضه", 10)).hasSize(1)
        for (query in listOf("", " ", "ا", "***", "\"", "ـــ", "OR", "a NOT b", "(احمد", "احمد\"*", "%")) search.movieIds(1, null, query, 10).first()
    }

    @Test fun `without a title match, text inside a word wins over genre and category`() = runBlocking<Unit> {
        fun movie(stream: Long, name: String, genre: String? = null, category: String? = null, categoryId: Long = 5, protected: Boolean = false) =
            MovieEntity(streamId = stream, name = name, genre = genre, categoryName = category, categoryId = categoryId, isUserProtected = protected, providerId = 1)
        db.movieDao().insertAll(listOf(
            movie(1, "A one", genre = "كوميديا, أكشن"), movie(2, "B two", category = "أفلام كوميديه", categoryId = 6), movie(3, "C three", genre = "دراما", protected = true),
            movie(4, "ليلة الدراما"), movie(5, "D four", genre = "Comedy", category = "دراما"), movie(6, "شاهد", genre = "ليله")
        ))
        db.seriesDao().insertAll(listOf(
            SeriesEntity(seriesId = 1, name = "A one", genre = "دراما / تاريخي", providerId = 1), SeriesEntity(seriesId = 2, name = "B two", categoryName = "مسلسلات الدراما", providerId = 1),
            SeriesEntity(seriesId = 3, name = "Other provider", genre = "دراما", providerId = 2)
        ))
        suspend fun movies(query: String, categoryId: Long? = null, limit: Int = 10, offset: Int = 0, protected: Boolean = true) =
            search.moviePage(1, categoryId, query, limit, offset, protected).map { db.movieDao().getById(it)!!.streamId }
        suspend fun series(query: String, limit: Int = 10, offset: Int = 0) =
            search.seriesPage(1, null, query, limit, offset, true).map { db.seriesDao().getById(it)!!.seriesId }

        // Title matches stay alone, also on a page after their last one.
        assertThat(movies("دراما")).containsExactly(4L)
        assertThat(movies("ليلة")).containsExactly(4L)
        assertThat(movies("دراما", limit = 1, offset = 1)).isEmpty()
        assertThat(movies("راما")).containsExactly(4L)
        assertThat(movies("راما", limit = 1, offset = 1)).isEmpty()
        // Genre and category, spelled differently from the query, paged and filtered.
        assertThat(movies("كوميدي")).containsExactly(1L, 2L).inOrder()
        assertThat(movies("كوميدي", limit = 1, offset = 1)).containsExactly(2L)
        assertThat(movies("أفلام كوميدية", categoryId = 6)).containsExactly(2L)
        assertThat(movies("أفلام كوميدية", categoryId = 5)).isEmpty()
        assertThat(movies("دراما", categoryId = 5, protected = false)).containsExactly(4L)
        assertThat(series("دراما")).containsExactly(1L, 2L).inOrder()
        assertThat(series("دراما", limit = 1, offset = 1)).containsExactly(2L)
        assertThat(series("كوميدي")).isEmpty()
        // Latin searches of movies and series have never matched a genre.
        assertThat(movies("comedy")).isEmpty()
    }

    private fun oldIndexRows(table: String): Long {
        val sql = db.openHelper.writableDatabase
        return listOf("segdir", "segments", "docsize").sumOf { part -> sql.query("SELECT COUNT(*) FROM ${table}_fts_$part").use { it.moveToFirst(); it.getLong(0) } }
    }

    private suspend fun largeMovieCatalog() {
        db.movieDao().insertAll(List(3_000) { MovieEntity(streamId = it + 1L, name = "أحمد title$it word${it * 7919 % 3_000}", providerId = 1) })
        db.openHelper.writableDatabase.execSQL("INSERT INTO movies_fts(movies_fts) VALUES('optimize')")
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM movies_fts_segments").use { it.moveToFirst(); assertThat(it.getInt(0)).isGreaterThan(10) }
    }

    @Test fun `every step of emptying the old index leaves a database that can be searched and written`() = runBlocking<Unit> {
        largeMovieCatalog()
        val sql = db.openHelper.writableDatabase
        suspend fun check() {
            assertThat(db.searchDao().searchMovies(1, "title12*", "title12", "title12%", 10).first()).isEmpty()
            val id = db.movieDao().insert(MovieEntity(streamId = 90_000, name = "جديد", providerId = 1))
            assertThat(search.movieIds(1, null, "جديد", 10).first()).containsExactly(id)
            db.movieDao().update(db.movieDao().getById(id)!!.copy(name = "قديم"))
            sql.execSQL("DELETE FROM movies WHERE id = $id")
            assertThat(search.movieIds(1, null, "قديم", 10).first()).isEmpty()
        }
        assertThat(SearchIndexSchema.hasOldIndex(sql, "movies")).isTrue()
        SearchIndexSchema.detachOldIndex(sql, "movies")
        check()
        for (part in SearchIndexSchema.OLD_INDEX_BULK) {
            var steps = 0
            assertThat(SearchIndexSchema.hasOldIndex(sql, "movies")).isTrue()
            do {
                val deleted = SearchIndexSchema.deleteOldIndexRows(sql, "movies", part, if (part.name == "segments") 5 else 500)
                if (steps++ % 3 == 0) check()
            } while (deleted > 0)
            assertThat(steps).isGreaterThan(3)
        }
        assertThat(SearchIndexSchema.hasOldIndex(sql, "movies")).isFalse()
        sql.query("PRAGMA integrity_check").use { it.moveToFirst(); assertThat(it.getString(0)).isEqualTo("ok") }
        assertThat(search.movieIds(1, null, "احمد", 10_000).first()).hasSize(3_000)
    }

    @Test fun `emptying the old index continues after a kill`() = runBlocking<Unit>(Dispatchers.Default) {
        largeMovieCatalog()
        val before = oldIndexRows("movies")
        // What a process killed between two steps leaves: each step is one transaction.
        val sql = db.openHelper.writableDatabase
        SearchIndexSchema.detachOldIndex(sql, "movies")
        SearchIndexSchema.deleteOldIndexRows(sql, "movies", SearchIndexSchema.OLD_INDEX_BULK.first(), 3)
        assertThat(oldIndexRows("movies")).isIn(Range.open(0L, before))
        assertThat(SearchIndexSchema.hasOldIndex(sql, "movies")).isTrue()
        assertThat(builder().progress.first()).isEqualTo(SearchIndexProgress.Ready)
        builder().run()
        for (table in SearchIndexSchema.CATALOG_TABLES) assertThat(SearchIndexSchema.hasOldIndex(sql, table)).isFalse()
        assertThat(search.movieIds(1, null, "احمد", 10_000).first()).hasSize(3_000)
    }
}
