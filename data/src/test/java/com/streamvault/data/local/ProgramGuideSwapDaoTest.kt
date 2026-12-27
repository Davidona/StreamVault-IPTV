package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ProgramEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** SQL behind the chunked provider-guide swap in EpgRepositoryImpl. */
@RunWith(RobolectricTestRunner::class)
class ProgramGuideSwapDaoTest {
    private lateinit var database: StreamVaultDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        database.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys = OFF")
    }

    @After
    fun tearDown() = database.close()

    private fun program(providerId: Long, channelId: String, title: String, start: Long = 0L) =
        ProgramEntity(providerId = providerId, channelId = channelId, title = title, startTime = start, endTime = start + 1)

    @Test
    fun `channel moves replace only the live rows of those channels`() = runTest {
        val dao = database.programDao()
        dao.insertAll(listOf(program(7, "a", "old a"), program(7, "b", "old b"), program(7, "gone", "old gone")))
        dao.insertAll(listOf(program(-7, "a", "new a"), program(-7, "b", "new b")))

        assertThat(dao.getChannelIdsForProvider(7L)).containsExactly("a", "b", "gone")

        // First group only: channel b keeps its old guide until its own group is swapped.
        assertThat(dao.deleteForChannels(7L, listOf("a"))).isEqualTo(1)
        assertThat(dao.moveChannelsToProvider(-7L, 7L, listOf("a"))).isEqualTo(1)
        assertThat(titles(7L)).containsExactly("new a", "old b", "old gone")

        dao.deleteForChannels(7L, listOf("b"))
        dao.moveChannelsToProvider(-7L, 7L, listOf("b"))
        dao.deleteForChannels(7L, listOf("gone"))
        assertThat(titles(7L)).containsExactly("new a", "new b")
        assertThat(dao.countByProvider(-7L)).isEqualTo(0)
    }

    @Test
    fun `chunked delete removes at most the limit and leaves other providers alone`() = runTest {
        val dao = database.programDao()
        dao.insertAll((1..5).map { program(-7, "c", "s$it", start = it * 10L) })
        dao.insertAll(listOf(program(7, "c", "live")))

        assertThat(dao.deleteByProviderChunk(-7L, 2)).isEqualTo(2)
        assertThat(dao.deleteByProviderChunk(-7L, 2)).isEqualTo(2)
        assertThat(dao.deleteByProviderChunk(-7L, 2)).isEqualTo(1)
        assertThat(dao.countByProvider(-7L)).isEqualTo(0)
        assertThat(titles(7L)).containsExactly("live")
    }

    @Test
    fun `spans and overlap delete keep the rows outside the staged range`() = runTest {
        val dao = database.programDao()
        dao.insertAll(listOf(program(7, "c", "before", 10L), program(7, "c", "inside", 20L), program(7, "c", "after", 30L)))
        dao.insertAll(listOf(program(-7, "c", "new", 20L), program(-7, "c", "new2", 21L)))

        val span = dao.getChannelSpans(-7L, listOf("c")).single()
        dao.deleteForChannelOverlapping(7L, span.channelId, span.startTime, span.endTime)

        assertThat(titles(7L)).containsExactly("after", "before")
    }

    @Test
    fun `bounded delete removes only the channel's rows ending inside the window`() = runTest {
        val dao = database.programDao()
        dao.insertAll(listOf(
            program(7, "c", "past", start = 10L),
            program(7, "c", "replaced", start = 20L),
            program(7, "c", "inserted", start = 30L),
            program(7, "d", "other", start = 20L)
        ))

        dao.deleteForChannelEndingWithin(7L, "c", after = 11L, upTo = 30L)

        assertThat(titles(7L)).containsExactly("inserted", "other", "past")
    }

    private fun titles(providerId: Long): List<String> =
        database.openHelper.readableDatabase
            .stringColumn("SELECT title FROM programs WHERE provider_id = ? ORDER BY title", providerId)
}
