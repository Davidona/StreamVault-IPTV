package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.repository.FoldedCatalogSearch
import com.streamvault.data.sync.SyncCatalogStore
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * A sync that moves channels drops and restores the old index's triggers (`keepingChannelSearchIndex`). The retired
 * index must stay retired, and both indexes correct, whichever step of the clean-up the sync meets.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ChannelPositionIndexTest {
    @Test
    fun `moving channels is safe before, during and after the clean-up of the old index`() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries().withSearchIndexTriggers().build()
        try {
            db.providerDao().insert(ProviderEntity(id = P, name = "P", type = ProviderType.XTREAM_CODES))
            val runner = RoomDatabaseTransactionRunner(db)
            val store = SyncCatalogStore(
                db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(), db.catalogSyncDao(), db.tmdbIdentityDao(), runner
            )
            val search = FoldedCatalogSearch(db.foldedSearchDao(), db.searchIndexFillDao())
            val sql = db.openHelper.writableDatabase
            fun triggers() = sql.stringColumn("SELECT name || ' ' || sql FROM sqlite_master WHERE type = 'trigger' ORDER BY name")

            /** Every channel moves, one is renamed; then the same, but failing half way. */
            suspend fun moveAndCheck(phase: String, round: Long, oldIndexActive: Boolean) {
                val before = triggers()
                val session = 100 + round
                store.stageChannelBatch(P, session, (1L..COUNT).map { channel(it, if (it == 1L) "أحمد $round" else "Channel $it", it + round) })
                store.applyStagedLiveCatalog(P, session, null)
                val failure = runCatching {
                    runner.keepingChannelSearchIndex {
                        sql.execSQL("UPDATE channels SET sort_order = 0")
                        error("stop")
                    }
                }
                assertWithMessage(phase).that(failure.isFailure).isTrue()

                assertWithMessage("$phase positions").that(sql.longQuery("SELECT COUNT(*) FROM channels WHERE sort_order = stream_id + $round")).isEqualTo(COUNT)
                assertWithMessage("$phase triggers").that(triggers()).isEqualTo(before)
                assertWithMessage("$phase old index").that(SearchIndexSchema.isOldIndexActive(sql, "channels")).isEqualTo(oldIndexActive)
                val renamed = sql.longQuery("SELECT id FROM channels WHERE stream_id = 1")
                assertWithMessage("$phase new name").that(search.channelIds(P, null, "احمد $round", 10).first()).containsExactly(renamed)
                assertWithMessage("$phase old name").that(search.channelIds(P, null, "احمد ${round - 1}", 10).first()).isEmpty()
                assertWithMessage("$phase others").that(search.channelIds(P, null, "channel", 100).first()).hasSize(COUNT.toInt() - 1)
                if (oldIndexActive) {
                    assertWithMessage("$phase old index rows")
                        .that(sql.longQuery("SELECT COUNT(*) FROM channels_fts WHERE channels_fts MATCH 'channel*'")).isEqualTo(COUNT - 1)
                    sql.execSQL("INSERT INTO channels_fts(channels_fts) VALUES('integrity-check')")
                }
            }

            db.channelDao().insertAll((1L..COUNT).map { channel(it, if (it == 1L) "أحمد 0" else "Channel $it", it) })
            moveAndCheck("before", 1, oldIndexActive = true)

            SearchIndexSchema.detachOldIndex(sql, "channels")
            assertWithMessage("still being emptied").that(SearchIndexSchema.hasOldIndex(sql, "channels")).isTrue()
            moveAndCheck("during", 2, oldIndexActive = false)

            for (part in SearchIndexSchema.OLD_INDEX_BULK) {
                while (SearchIndexSchema.deleteOldIndexRows(sql, "channels", part, 5) > 0) Unit
            }
            assertWithMessage("emptied").that(SearchIndexSchema.hasOldIndex(sql, "channels")).isFalse()
            moveAndCheck("after", 3, oldIndexActive = false)
            assertWithMessage("stays empty").that(SearchIndexSchema.hasOldIndex(sql, "channels")).isFalse()
        } finally {
            db.close()
        }
    }

    private fun channel(streamId: Long, name: String, position: Long) =
        ChannelEntity(streamId = streamId, name = name, providerId = P, sortOrder = position.toInt())

    private companion object {
        const val P = 1L
        const val COUNT = 30L
    }
}
