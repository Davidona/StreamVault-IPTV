package com.streamvault.data.sync

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HiddenVariantKeeperTest {
    private lateinit var db: StreamVaultDatabase
    private val hidden = mutableSetOf<Long>()
    private var grouping = true

    @Before
    fun setUp() = runBlocking<Unit> {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Fixture", type = ProviderType.XTREAM_CODES))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `a new variant of a hidden group is hidden`() = runBlocking<Unit> {
        listOf(false, true).forEach { batched ->
            val store = store(batched)
            store.replaceLiveCatalog(PROVIDER, null, emptyList())
            store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101, "news"), channel(102, "news")))
            hide(101, 102)

            store.replaceLiveCatalog(
                PROVIDER, null,
                listOf(channel(101, "news"), channel(102, "news"), channel(103, "news"), channel(200, "sport"))
            )

            assertThat(hidden).containsAtLeast(id(101), id(102), id(103))
            assertThat(hidden).doesNotContain(id(200))
        }
    }

    @Test
    fun `a variant that replaces the only hidden one in the same sync is hidden`() = runBlocking<Unit> {
        val store = store()
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101, "news")))
        hide(101)

        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(102, "news")))

        assertThat(hidden).contains(id(102))
    }

    @Test
    fun `an upsert of part of the catalog hides the new variant too`() = runBlocking<Unit> {
        val store = store()
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101, "news")))
        hide(101)

        store.upsertLiveCatalog(PROVIDER, null, listOf(channel(102, "news")))

        assertThat(hidden).contains(id(102))
    }

    @Test
    fun `a group with a visible variant stays visible`() = runBlocking<Unit> {
        val store = store()
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101, "news"), channel(102, "news")))
        hide(101)

        store.replaceLiveCatalog(
            PROVIDER, null, listOf(channel(101, "news"), channel(102, "news"), channel(103, "news"))
        )

        assertThat(hidden).containsExactly(id(101))
    }

    @Test
    fun `with raw variants a new row stays visible`() = runBlocking<Unit> {
        grouping = false
        val store = store()
        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101, "news")))
        hide(101)

        store.replaceLiveCatalog(PROVIDER, null, listOf(channel(101, "news"), channel(102, "news")))

        assertThat(hidden).containsExactly(id(101))
    }

    @Test
    fun `with no hidden channel the channel table is not queried`() = runBlocking<Unit> {
        val channelDao = mock<ChannelDao>()
        val keeper = HiddenVariantKeeper(channelDao, { emptySet() }, { true }, { _, _ -> })

        assertThat(keeper.capture(PROVIDER)).isNull()

        verifyNoInteractions(channelDao)
    }

    private fun store(batched: Boolean = true) = SyncCatalogStore(
        db.channelDao(), db.movieDao(), db.seriesDao(), db.categoryDao(),
        db.catalogSyncDao(), db.tmdbIdentityDao(), RoomDatabaseTransactionRunner(db),
        batchedApply = batched,
        hiddenVariants = HiddenVariantKeeper(
            db.channelDao(), { hidden.toSet() }, { grouping }, { _, ids -> hidden += ids }
        )
    )

    private suspend fun hide(vararg streamIds: Long) {
        streamIds.forEach { hidden += id(it) }
    }

    private fun id(streamId: Long): Long = runBlocking {
        requireNotNull(db.channelDao().getByStreamId(PROVIDER, streamId)).id
    }

    private fun channel(streamId: Long, group: String) = ChannelEntity(
        streamId = streamId,
        name = "$group $streamId",
        streamUrl = "http://example.test/$streamId",
        providerId = PROVIDER,
        logicalGroupId = "${PROVIDER}_$group"
    )

    private companion object {
        const val PROVIDER = 1L
    }
}
