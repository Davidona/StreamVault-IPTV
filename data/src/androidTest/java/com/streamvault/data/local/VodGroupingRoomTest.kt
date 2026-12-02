package com.streamvault.data.local

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.repository.RoomVodGroupIndex
import com.streamvault.data.repository.VodGroupPageRequest
import com.streamvault.data.util.VodPresentationSettings
import com.streamvault.data.util.buildPresentedMovies
import com.streamvault.data.util.buildPresentedSeries
import com.streamvault.data.util.findMovieGroups
import com.streamvault.data.util.normalizeVodTitle
import com.streamvault.data.util.pageVodGroups
import com.streamvault.data.util.presentMovieGroup
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VodGroupingRoomTest {
    @Test
    fun titleNormalizationFoldsOnlyLatinMarksOnAndroid() {
        val qualityTokens = Regex("4K")

        assertThat(normalizeVodTitle("Cafe", qualityTokens)).isEqualTo("cafe")
        assertThat(normalizeVodTitle("Café", qualityTokens)).isEqualTo("cafe")
        assertThat(normalizeVodTitle("Cafe\u0301", qualityTokens)).isEqualTo("cafe")
        assertThat(normalizeVodTitle("α\u0301", qualityTokens)).isEqualTo("ά")
    }

    @Test
    fun groupsSpanSortedPagesAndFtsProjectsIdentity() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).build()
        try {
            val provider = db.providerDao().insert(ProviderEntity(name = "Fixture", type = ProviderType.XTREAM_CODES))
            val names = listOf("AR-SUBS - Temple Grandin (2010)", "EN - Temple Grandin (2010)", "NF - Temple Grandin")
            val rooms = db.movieDao()
            names.forEachIndexed { index, name ->
                rooms.insert(
                    MovieEntity(name = name, streamId = index + 1L, providerId = provider, tmdbId = 33602L,
                        addedAt = if (index == 0) 100L else 1L, isUserProtected = index == 1)
                )
            }
            rooms.insertAll(List(50) { index ->
                MovieEntity(name = "Catalogue title " + index, streamId = 100L + index, providerId = provider, addedAt = 10L)
            })

            val rowIdsByTitle = rooms.getGroupingRows(provider, null, false, "TITLE").associate { it.name to it.id }
            for (sort in listOf("LIBRARY", "TITLE", "RELEASE")) {
                val sorted = rooms.getGroupingRows(provider, null, false, sort).map { row ->
                    Movie(row.id, row.name, providerId = provider, tmdbId = row.tmdbId, year = row.year,
                        releaseDate = row.releaseDate, durationSeconds = row.durationSeconds)
                }
                val groups = findMovieGroups(sorted, settings.duplicateHandlingMode)
                val (ids, count) = pageVodGroups(sorted, Movie::id, groups, offset = 0, limit = 1)
                val (second, _) = pageVodGroups(sorted, Movie::id, groups, offset = 1, limit = 1)
                assertThat(count).isEqualTo(51)
                assertThat(ids).containsExactlyElementsIn(names.map(rowIdsByTitle::getValue))
                assertThat(second.intersect(ids.toSet())).isEmpty()
            }

            val visible = rooms.getGroupingRows(provider, null, true, "LIBRARY")
            assertThat(visible.map { it.name }).doesNotContain(names[1])
            val movieHits = db.searchDao().searchMovies(provider, "temple* grandin*", "temple grandin", "temple grandin%", 12).first()
            val movies = rooms.getByIds(movieHits.map { it.contentId }).first().map { it.toDomain() }
            assertThat(buildPresentedMovies(movies, settings).single().variants).hasSize(3)

            val seriesDao = db.seriesDao()
            listOf("4K-NF - Gordon (2026) (AR)", "NF - Gordon (2026) (AR)", "AR-SUBS - Gordon").forEachIndexed { index, name ->
                seriesDao.insert(SeriesEntity(name = name, providerId = provider, seriesId = index + 101L,
                    tmdbId = 340280L, releaseDate = "2026-01-01", episodeRunTime = "45"))
            }
            val allHits = db.searchDao().searchAll(provider, "gordon*", "gordon", "gordon%", 1, 12).first()
            val series = seriesDao.getByIds(allHits.filter { it.contentType == "SERIES" }.map { it.contentId })
                .first().map { it.toDomain() }
            assertThat(series).hasSize(3)
            assertThat(series.map { it.episodeRunTime }).containsExactly("45", "45", "45")
            assertThat(buildPresentedSeries(series, settings).single().variants).hasSize(3)
        } finally {
            db.close()
        }
    }

    @Test
    fun measureFirstPageOnFiftyThousandRows() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("vodGroupingBenchmark") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).build()
        try {
            val provider = db.providerDao().insert(ProviderEntity(name = "Benchmark", type = ProviderType.XTREAM_CODES))
            val dao = db.movieDao()
            for (first in 0 until 50_000 step 1_000) {
                dao.insertAll(List(1_000) { offset ->
                    val index = first + offset
                    val title = index % 20_000
                    val prefix = if (index < 20_000) "EN" else if (index < 40_000) "NF" else "AR-SUBS"
                    MovieEntity(
                        name = prefix + " - Fixture " + title + " (2024)",
                        streamId = index + 1L,
                        providerId = provider,
                        tmdbId = (title + 1L).takeIf { title % 4 != 0 },
                        addedAt = 50_000L - index
                    )
                })
            }
            suspend fun measure(label: String, page: suspend () -> List<Movie>) {
                System.gc()
                val beforePss = Debug.getPss()
                val start = SystemClock.elapsedRealtimeNanos()
                val items = page()
                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
                val pssDelta = Debug.getPss() - beforePss
                assertThat(items).hasSize(40)
                Log.i("VodGroupingBenchmark", label + " rows=50000 tiles=40 elapsedMs=" + elapsedMs + " pssDeltaKiB=" + pssDelta)
            }
            val index = RoomVodGroupIndex(db)
            suspend fun storedPage(offset: Int): List<Movie> {
                val page = index.page(
                    ContentType.MOVIE,
                    VodGroupPageRequest(provider, null, false, "LIBRARY", emptySet(), true, offset, 40)
                )!!
                val byId = dao.getByIds(page.slots.flatMap { it.memberIds }).first().associateBy { it.id }
                return page.slots.map { slot ->
                    val members = slot.memberIds.map { byId.getValue(it).toDomain() }
                    if (members.size == 1) members.single() else presentMovieGroup(members, slot.confidence!!, settings)
                }
            }
            measure("stored-groups-first-build") { storedPage(0) }
            repeat(3) {
                measure("stored-groups-page0") { storedPage(0) }
                measure("stored-groups-page100") { storedPage(4_000) }
                measure("legacy-window") {
                    buildPresentedMovies(dao.getFreshCursorPage(provider, 40).map { it.toDomain() }, settings)
                }
                measure("group-before-page") {
                    val rows = dao.getGroupingRows(provider, null, false, "LIBRARY").map { row ->
                        Movie(row.id, row.name, providerId = provider, tmdbId = row.tmdbId, year = row.year,
                            releaseDate = row.releaseDate, durationSeconds = row.durationSeconds)
                    }
                    val (ids, _) = pageVodGroups(rows, Movie::id, findMovieGroups(rows, settings.duplicateHandlingMode), 0, 40)
                    val byId = dao.getByIds(ids).first().associateBy { it.id }
                    buildPresentedMovies(ids.map { byId.getValue(it).toDomain() }, settings)
                }
            }
        } finally {
            db.close()
        }
    }

    private val settings = VodPresentationSettings(VodDuplicateHandlingMode.GROUPED, VodVariantPreferenceMode.BALANCED)
}
