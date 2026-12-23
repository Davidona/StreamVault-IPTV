package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.util.caseInsensitiveContainsGlob
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/**
 * Guide programme search over external XMLTV guides: programmes are found through the channel's
 * EXTERNAL mapping, not through the provider's own `programs` table.
 */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ExternalGuideProgrammeSearchTest {

    private lateinit var database: StreamVaultDatabase
    private var sourceId = 0L
    private var mappedChannel = 0L
    private var otherChannel = 0L
    private var unmappedChannel = 0L

    @Before
    fun setUp() = runTest {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        database.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Playlist", type = ProviderType.M3U))
        database.providerDao().insert(ProviderEntity(id = OTHER_PROVIDER, name = "Other", type = ProviderType.M3U))
        sourceId = database.epgSourceDao().insert(EpgSourceEntity(name = "Playlist guide", url = "http://guide/epg.xml"))
        mappedChannel = database.channelDao().insert(ChannelEntity(name = "News One", streamId = 1, providerId = PROVIDER))
        otherChannel = database.channelDao().insert(ChannelEntity(name = "Sport Two", streamId = 2, providerId = PROVIDER))
        unmappedChannel = database.channelDao().insert(ChannelEntity(name = "Loose", streamId = 3, providerId = PROVIDER))
        val otherProviderChannel = database.channelDao().insert(ChannelEntity(name = "Elsewhere", streamId = 4, providerId = OTHER_PROVIDER))
        database.channelEpgMappingDao().insertAll(
            listOf(
                mapping(PROVIDER, mappedChannel, "news.one"),
                mapping(PROVIDER, otherChannel, "sport.two"),
                mapping(OTHER_PROVIDER, otherProviderChannel, "news.one")
            )
        )
        database.epgProgrammeDao().insertAll(
            listOf(
                programme("news.one", "Evening News", start = 1_000, end = 2_000),
                programme("news.one", "Late 100% Report", start = 2_000, end = 3_000),
                programme("sport.two", "Match Day", start = 1_000, end = 2_000, description = "Live news from the pitch"),
                programme("sport.two", "Old News", start = 10, end = 500),
                programme("loose", "News Nobody Maps", start = 1_000, end = 2_000)
            )
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `finds external programmes by title or description through the channel mapping`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, caseInsensitiveContainsGlob("news"), WINDOW_START, WINDOW_END, 50)

        assertThat(rows.map { it.providerChannelId to it.programme.title }).containsExactly(
            mappedChannel to "Evening News",
            otherChannel to "Match Day"
        )
    }

    @Test
    fun `excludes programmes outside the window, other providers and unmapped channels`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, caseInsensitiveContainsGlob("news"), WINDOW_START, WINDOW_END, 50)

        assertThat(rows.map { it.programme.title }).containsNoneOf("Old News", "News Nobody Maps")
        assertThat(rows.map { it.providerChannelId }).doesNotContain(unmappedChannel)
    }

    @Test
    fun `channel scoped search only returns the given channels`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammesForChannels(
            PROVIDER, listOf(mappedChannel), caseInsensitiveContainsGlob("news"), WINDOW_START, WINDOW_END, 50
        )

        assertThat(rows.map { it.programme.title }).containsExactly("Evening News")
    }

    @Test
    fun `accents do not matter in either direction`() = runTest {
        listOf("cafe" to "Caf\u00e9 society", "CAF\u00c9" to "cafe society", "\u0435\u043b\u043a\u0430" to "\u0401\u043b\u043a\u0430")
            .forEach { (typed, stored) ->
                val matched = database.query("SELECT ? GLOB ?", arrayOf<Any>(stored, caseInsensitiveContainsGlob(typed)))
                    .use { it.moveToFirst(); it.getInt(0) }
                assertThat(matched).isEqualTo(1)
            }
    }

    @Test
    fun `letter case does not matter in any script`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammes(
            PROVIDER, caseInsensitiveContainsGlob("EVENING"), WINDOW_START, WINDOW_END, 50
        )

        assertThat(rows.map { it.programme.title }).containsExactly("Evening News")
        listOf("\u043d\u043e\u0432\u043e\u0441\u0442\u0438" to "\u041d\u043e\u0432\u043e\u0441\u0442\u0438", "\u00e9t\u00e9" to "\u00c9T\u00c9").forEach { (typed, stored) ->
            val matched = database.query("SELECT ? GLOB ?", arrayOf<Any>(stored, caseInsensitiveContainsGlob(typed)))
                .use { it.moveToFirst(); it.getInt(0) }
            assertThat(matched).isEqualTo(1)
        }
    }

    @Test
    fun `like wildcards in the query are matched literally`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, caseInsensitiveContainsGlob("100%"), WINDOW_START, WINDOW_END, 50)

        assertThat(rows.map { it.programme.title }).containsExactly("Late 100% Report")
    }

    private fun mapping(providerId: Long, channelId: Long, xmltvId: String) = ChannelEpgMappingEntity(
        providerChannelId = channelId,
        providerId = providerId,
        sourceType = "EXTERNAL",
        epgSourceId = sourceId,
        xmltvChannelId = xmltvId
    )

    private fun programme(xmltvId: String, title: String, start: Long, end: Long, description: String = "") =
        EpgProgrammeEntity(
            epgSourceId = sourceId,
            xmltvChannelId = xmltvId,
            startTime = start,
            endTime = end,
            title = title,
            description = description
        )

    private companion object {
        const val PROVIDER = 7L
        const val OTHER_PROVIDER = 8L
        const val WINDOW_START = 900L
        const val WINDOW_END = 5_000L
    }
}
