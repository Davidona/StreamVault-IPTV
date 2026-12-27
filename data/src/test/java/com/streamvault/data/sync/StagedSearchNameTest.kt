package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.longQuery
import com.streamvault.data.local.withSearchIndexTriggers
import com.streamvault.data.repository.FoldedCatalogSearch
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * Rows staged before the upgrade to database 109 have an empty `search_name`. Whichever way a provider applies
 * them, every title must reach the search index.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class StagedSearchNameTest {
    private class Path(val name: String, val apply: suspend SyncCatalogStore.(hook: (suspend () -> Unit)?) -> Unit)

    /** Every public function of [SyncCatalogStore] that applies rows staged by an earlier call. */
    private val paths = listOf(
        Path("live") { applyStagedLiveCatalog(P, S, null, it) },
        Path("live coverage") { applyStagedLiveCatalogWithCoverage(P, S, null, setOf(1L), false, it) },
        Path("live upsert") { applyStagedLiveCatalogUpsertOnly(P, S, null, it) },
        Path("movies") { applyStagedMovieCatalog(P, S, null, it) },
        Path("movies upsert") { applyStagedMovieCatalogUpsertOnly(P, S, null) },
        Path("series") { applyStagedSeriesCatalog(P, S, null, it) },
        Path("series upsert") { applyStagedSeriesCatalogUpsertOnly(P, S, null) },
        Path("m3u") { finalizeStagedImport(P, S, emptyList(), emptyList(), includeLive = true, includeMovies = true, it) },
        Path("jellyfin") { applyStagedJellyfinCatalog(P, S, S, emptyList(), emptyList(), it) }
    )

    @Test fun `every way of applying staged rows indexes the rows staged before the upgrade`() = runBlocking<Unit> {
        for (path in paths) for (batched in listOf(true, false)) for (withHook in listOf(true, false)) {
            val label = "${path.name} batched=$batched hook=$withHook"
            val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
                .allowMainThreadQueries().withSearchIndexTriggers().build()
            try {
                db.providerDao().insert(ProviderEntity(id = P, name = "P", type = ProviderType.XTREAM_CODES))
                val store = SyncCatalogStore(
                    db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(), db.catalogSyncDao(), db.tmdbIdentityDao(),
                    RoomDatabaseTransactionRunner(db), batchedApply = batched, applyBatchRows = 7
                )
                val sql = db.openHelper.writableDatabase
                db.channelDao().insertAll(listOf(ChannelEntity(streamId = 1, name = "Before", providerId = P)))
                db.movieDao().insertAll(listOf(MovieEntity(streamId = 1, name = "Before", providerId = P)))
                db.seriesDao().insertAll(listOf(SeriesEntity(seriesId = 1, name = "Before", providerId = P)))
                // Row 5 has no letters, so its key stays empty however often it is computed.
                stage(store, 1L..40L)
                for (table in STAGES) sql.execSQL("UPDATE $table SET search_name = ''")
                stage(store, 41L..50L)

                path.apply(store, if (withHook) suspend { } else null)

                val applied = TABLES.filter { sql.longQuery("SELECT COUNT(*) FROM $it") > 1L }
                assertWithMessage(label).that(applied).isNotEmpty()
                val search = FoldedCatalogSearch(db.foldedSearchDao(), db.searchIndexFillDao())
                for (table in applied) {
                    suspend fun find(query: String) = when (table) {
                        "channels" -> search.channelIds(P, null, query, 100)
                        "movies" -> search.movieIds(P, null, query, 100)
                        else -> search.seriesIds(P, null, query, 100)
                    }.first()
                    assertWithMessage("$label $table").that(find("العنوان")).hasSize(49)
                    assertWithMessage("$label $table renamed").that(find("before")).isEmpty()
                }
            } finally {
                db.close()
            }
        }
    }

    @Test fun `a title renamed to one without letters is no longer found by the old name`() = runBlocking<Unit> {
        // The upgrade leaves search_name empty in the rows that the background fill indexes.
        for (indexedByFill in listOf(false, true)) {
            val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
                .allowMainThreadQueries().withSearchIndexTriggers().build()
            try {
                db.providerDao().insert(ProviderEntity(id = P, name = "P", type = ProviderType.XTREAM_CODES))
                val store = SyncCatalogStore(
                    db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(), db.catalogSyncDao(), db.tmdbIdentityDao(),
                    RoomDatabaseTransactionRunner(db)
                )
                db.channelDao().insertAll(listOf(ChannelEntity(streamId = 5, name = "Before", providerId = P)))
                db.movieDao().insertAll(listOf(MovieEntity(streamId = 5, name = "Before", providerId = P)))
                db.seriesDao().insertAll(listOf(SeriesEntity(seriesId = 5, name = "Before", providerId = P)))
                val sql = db.openHelper.writableDatabase
                if (indexedByFill) for (table in TABLES) sql.execSQL("UPDATE $table SET search_name = ''")
                val search = FoldedCatalogSearch(db.foldedSearchDao(), db.searchIndexFillDao())
                suspend fun found() = listOf(
                    search.channelIds(P, null, "before", 9), search.movieIds(P, null, "before", 9), search.seriesIds(P, null, "before", 9)
                ).map { it.first().size }
                assertWithMessage("fill=$indexedByFill before").that(found()).containsExactly(1, 1, 1)

                stage(store, 5L..5L)
                store.applyStagedLiveCatalog(P, S, null, null)
                store.applyStagedMovieCatalog(P, S, null, null)
                store.applyStagedSeriesCatalog(P, S, null, null)

                assertWithMessage("fill=$indexedByFill renamed").that(found()).containsExactly(0, 0, 0)
            } finally {
                db.close()
            }
        }
    }

    private suspend fun stage(store: SyncCatalogStore, ids: LongRange) {
        fun title(id: Long) = if (id == 5L) "\u064B" else "بالعنوان $id"
        store.stageChannelBatch(P, S, ids.map { ChannelEntity(streamId = it, name = title(it), providerId = P, categoryId = 1) })
        store.stageMovieBatch(P, S, ids.map { MovieEntity(streamId = it, name = title(it), providerId = P) })
        store.stageSeriesBatch(P, S, ids.map { SeriesEntity(seriesId = it, name = title(it), providerId = P) })
    }

    private companion object {
        const val P = 1L
        const val S = 9L
        val TABLES = listOf("channels", "movies", "series")
        val STAGES = listOf("channel_import_stage", "movie_import_stage", "series_import_stage")
    }
}
