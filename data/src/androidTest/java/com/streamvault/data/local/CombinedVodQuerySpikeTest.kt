package com.streamvault.data.local

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.util.findMovieGroups
import com.streamvault.data.util.findSeriesGroups
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodDuplicateHandlingMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spike 0c of the combined-sources plan (docs/combined-sources-plan.md): can Movies and Series lists span the members of a
 * combined source quickly enough? Seeds 3 providers x 60k movies and 3 x 15k series in a file database, then times the
 * browse queries over several providers, warm, with the shapes Phase 5 could use:
 *
 * - "IN": one query with `provider_id IN (...)`. The indexes lead with provider_id, so SQLite cannot read them in
 *   sort order across providers and sorts every matching row.
 * - "merge": one index-ordered LIMIT per provider, joined with UNION ALL and sorted again: k x page rows.
 * - "IN + new index": the IN query after adding an index on the sort columns without provider_id.
 *
 * Measurement only: it asserts nothing. It runs only when asked for:
 * `-Pandroid.testInstrumentationRunnerArguments.spike=0c`. Results go to logcat, tag `Spike0c`.
 */
@RunWith(AndroidJUnit4::class)
class CombinedVodQuerySpikeTest {
    private lateinit var db: StreamVaultDatabase
    private lateinit var sql: SupportSQLiteDatabase
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val providers = listOf(1L, 2L, 3L)

    @Before
    fun setUp() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("spike") == "0c")
        context.deleteDatabase(DB_NAME)
        db = Room.databaseBuilder(context, StreamVaultDatabase::class.java, DB_NAME).build()
        sql = db.openHelper.writableDatabase
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) {
            db.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    @Test
    fun movies() = runBlocking {
        seed(movies = 60_000, series = 0)
        val ids = providers.joinToString(",")
        val cols = "*"
        // A cursor two thirds of the way through the A-Z list, as after scrolling far.
        val (midName, midId) = midCursor("movies", "sort_name")

        report("movies count IN", "SELECT COUNT(*) FROM movies WHERE provider_id IN ($ids)")
        report("movies A-Z first IN", "SELECT $cols FROM movies WHERE provider_id IN ($ids) ORDER BY sort_name, id LIMIT $PAGE")
        report(
            "movies A-Z next IN",
            "SELECT $cols FROM movies WHERE provider_id IN ($ids) AND (sort_name > ? OR (sort_name = ? AND id > ?)) " +
                "ORDER BY sort_name, id LIMIT $PAGE",
            arrayOf(midName, midName, midId)
        )
        report("movies A-Z first merge", merge("movies", "sort_name, id", "1"))
        report(
            "movies A-Z next merge",
            merge("movies", "sort_name, id", "(sort_name > ? OR (sort_name = ? AND id > ?))"),
            Array(providers.size * 3) { listOf<Any>(midName, midName, midId)[it % 3] }
        )
        report(
            "movies recent first IN",
            "SELECT $cols FROM movies WHERE provider_id IN ($ids) ORDER BY added_at DESC, name, id LIMIT $PAGE"
        )
        report("movies recent first merge", merge("movies", "added_at DESC, name, id", "1"))
        report(
            "movies rating first IN",
            "SELECT $cols FROM movies WHERE provider_id IN ($ids) AND rating > 0 ORDER BY rating DESC, name, id LIMIT $PAGE"
        )
        report("movies rating first merge", merge("movies", "rating DESC, name, id", "rating > 0"))

        timeOnce("movies create (sort_name, id) index") {
            sql.execSQL("CREATE INDEX spike_movies_sort_name_id ON movies(sort_name, id)")
        }
        report("movies A-Z first IN + new index", "SELECT $cols FROM movies WHERE provider_id IN ($ids) ORDER BY sort_name, id LIMIT $PAGE")
        report(
            "movies A-Z next IN + new index",
            "SELECT $cols FROM movies WHERE provider_id IN ($ids) AND (sort_name > ? OR (sort_name = ? AND id > ?)) " +
                "ORDER BY sort_name, id LIMIT $PAGE",
            arrayOf(midName, midName, midId)
        )
        // Two of three members: the new index has to skip the third member's rows.
        report(
            "movies A-Z first IN(1,2) + new index",
            "SELECT $cols FROM movies WHERE provider_id IN (1,2) ORDER BY sort_name, id LIMIT $PAGE"
        )

        repeat(2) { round ->
            timeOnce("movies grouping read+group all members (round $round)") {
                val rows = providers.flatMap { providerId ->
                    db.movieDao().getGroupingRows(providerId, null, false, "TITLE").map {
                        Movie(
                            id = it.id, name = it.name, providerId = providerId, tmdbId = it.tmdbId,
                            releaseDate = it.releaseDate, year = it.year, durationSeconds = it.durationSeconds
                        )
                    }
                }
                val groups = findMovieGroups(rows, VodDuplicateHandlingMode.GROUPED)
                log("movies grouping rows=${rows.size} groups=${groups.size} multiProviderGroups=" +
                    groups.count { group -> group.members.map(Movie::providerId).distinct().size > 1 })
            }
        }
    }

    @Test
    fun series() = runBlocking {
        seed(movies = 0, series = 15_000)
        val ids = providers.joinToString(",")
        val (midName, midId) = midCursor("series", "sort_name")

        report("series count IN", "SELECT COUNT(*) FROM series WHERE provider_id IN ($ids)")
        report("series A-Z first IN", "SELECT * FROM series WHERE provider_id IN ($ids) ORDER BY sort_name, id LIMIT $PAGE")
        report(
            "series A-Z next IN",
            "SELECT * FROM series WHERE provider_id IN ($ids) AND (sort_name > ? OR (sort_name = ? AND id > ?)) " +
                "ORDER BY sort_name, id LIMIT $PAGE",
            arrayOf(midName, midName, midId)
        )
        report("series A-Z first merge", merge("series", "sort_name, id", "1"))
        report(
            "series A-Z next merge",
            merge("series", "sort_name, id", "(sort_name > ? OR (sort_name = ? AND id > ?))"),
            Array(providers.size * 3) { listOf<Any>(midName, midName, midId)[it % 3] }
        )
        report(
            "series updated first IN",
            "SELECT * FROM series WHERE provider_id IN ($ids) ORDER BY last_modified DESC, name, id LIMIT $PAGE"
        )
        report("series updated first merge", merge("series", "last_modified DESC, name, id", "1"))

        repeat(2) { round ->
            timeOnce("series grouping read+group all members (round $round)") {
                val rows = providers.flatMap { providerId ->
                    db.seriesDao().getGroupingRows(providerId, null, false, "TITLE").map {
                        Series(
                            id = it.id, name = it.name, providerId = providerId, tmdbId = it.tmdbId,
                            releaseDate = it.releaseDate, episodeRunTime = it.episodeRunTime
                        )
                    }
                }
                val groups = findSeriesGroups(rows, VodDuplicateHandlingMode.GROUPED)
                log("series grouping rows=${rows.size} groups=${groups.size} multiProviderGroups=" +
                    groups.count { group -> group.members.map(Series::providerId).distinct().size > 1 })
            }
        }
    }

    /** One index-ordered page per provider, then the best [PAGE] of those. Each `?` in [where] is bound per provider. */
    private fun merge(table: String, order: String, where: String): String =
        "SELECT * FROM (" + providers.joinToString(" UNION ALL ") { providerId ->
            "SELECT * FROM (SELECT * FROM $table WHERE provider_id = $providerId AND $where ORDER BY $order LIMIT $PAGE)"
        } + ") ORDER BY $order LIMIT $PAGE"

    private fun midCursor(table: String, column: String): Pair<String, Long> {
        val total = sql.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getLong(0) }
        return sql.query("SELECT $column, id FROM $table ORDER BY $column, id LIMIT 1 OFFSET ${total * 2 / 3}").use {
            it.moveToFirst()
            it.getString(0) to it.getLong(1)
        }
    }

    /** Two warm-up runs, then the median of [RUNS]; reads every column of every row, as Room does. */
    private fun report(label: String, query: String, args: Array<Any> = emptyArray()) {
        val plan = sql.query("EXPLAIN QUERY PLAN $query", args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.columnCount - 1)) }
        }
        repeat(2) { run(query, args) }
        val samples = List(RUNS) {
            val start = System.nanoTime()
            val rows = run(query, args)
            ((System.nanoTime() - start) / 1_000) to rows
        }
        val median = samples.map { it.first }.sorted()[RUNS / 2]
        log("$label | median=%.1fms rows=%d | plan=%s".format(median / 1000.0, samples.first().second, plan.joinToString(" ; ")))
    }

    private fun run(query: String, args: Array<Any>): Int = sql.query(query, args).use { cursor ->
        var rows = 0
        while (cursor.moveToNext()) {
            for (column in 0 until cursor.columnCount) {
                if (cursor.getType(column) == android.database.Cursor.FIELD_TYPE_STRING) cursor.getString(column)
            }
            rows++
        }
        rows
    }

    private inline fun timeOnce(label: String, block: () -> Unit) {
        val start = System.nanoTime()
        block()
        log("$label | %.1fms".format((System.nanoTime() - start) / 1_000_000.0))
    }

    private fun log(message: String) {
        Log.i(TAG, message)
        println("$TAG $message")
    }

    /**
     * Titles overlap across providers as they do between real IPTV providers: provider p's item i is title (i + p * shift)
     * modulo a pool a bit larger than one provider, so about two thirds of each provider's titles also exist elsewhere.
     * Every second item carries a TMDB id.
     */
    private suspend fun seed(movies: Int, series: Int) {
        providers.forEach { db.providerDao().insert(ProviderEntity(id = it, name = "Provider $it", type = ProviderType.XTREAM_CODES)) }
        val start = System.nanoTime()
        providers.forEach { providerId ->
            val pool = (movies.coerceAtLeast(series) * 3) / 2
            val shift = pool / 3
            if (movies > 0) {
                (0 until movies).chunked(INSERT_CHUNK).forEach { chunk ->
                    db.movieDao().insertAll(chunk.map { i ->
                        val title = (i + providerId.toInt() * shift) % pool
                        MovieEntity(
                            streamId = providerId * 1_000_000 + i,
                            name = "${WORDS[title % WORDS.size]} Movie $title",
                            categoryId = providerId * 1_000 + i % 50,
                            streamUrl = "https://p$providerId.example.com/movie/$i.mp4",
                            providerId = providerId,
                            rating = (i % 10).toFloat(),
                            year = (1980 + title % 45).toString(),
                            tmdbId = if (i % 2 == 0) 500_000L + title else null,
                            addedAt = 1_700_000_000_000L + (i * 7_919L) % 10_000_000L
                        )
                    })
                }
            }
            if (series > 0) {
                (0 until series).chunked(INSERT_CHUNK).forEach { chunk ->
                    db.seriesDao().insertAll(chunk.map { i ->
                        val title = (i + providerId.toInt() * shift) % pool
                        SeriesEntity(
                            seriesId = providerId * 1_000_000 + i,
                            name = "${WORDS[title % WORDS.size]} Series $title",
                            categoryId = providerId * 1_000 + i % 50,
                            providerId = providerId,
                            rating = (i % 10).toFloat(),
                            tmdbId = if (i % 2 == 0) 900_000L + title else null,
                            lastModified = 1_700_000_000_000L + (i * 7_919L) % 10_000_000L
                        )
                    })
                }
            }
        }
        sql.execSQL("ANALYZE")
        log("seeded movies=${movies * providers.size} series=${series * providers.size} in %.0fms"
            .format((System.nanoTime() - start) / 1_000_000.0))
    }

    private companion object {
        const val TAG = "Spike0c"
        const val DB_NAME = "spike-0c.db"
        const val PAGE = 40
        const val RUNS = 7
        const val INSERT_CHUNK = 2_000
        val WORDS = listOf("The", "Last", "Night", "Red", "Blue", "Dark", "Lost", "City", "Star", "River", "King", "Ghost")
    }
}
