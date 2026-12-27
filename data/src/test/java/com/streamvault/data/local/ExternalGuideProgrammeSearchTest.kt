package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.util.GuideTextPatterns
import com.streamvault.data.util.caseInsensitiveContainsGlob
import com.streamvault.data.util.guideTextPatterns
import com.streamvault.data.local.entity.EpgChannelEntity
import com.streamvault.data.local.entity.ProgramEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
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
        val rows = database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, caseInsensitiveContainsGlob("news"), null, WINDOW_START, WINDOW_END, 50)

        assertThat(rows.map { it.providerChannelId to it.programme.title }).containsExactly(
            mappedChannel to "Evening News",
            otherChannel to "Match Day"
        )
    }

    @Test
    fun `excludes programmes outside the window, other providers and unmapped channels`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, caseInsensitiveContainsGlob("news"), null, WINDOW_START, WINDOW_END, 50)

        assertThat(rows.map { it.programme.title }).containsNoneOf("Old News", "News Nobody Maps")
        assertThat(rows.map { it.providerChannelId }).doesNotContain(unmappedChannel)
    }

    @Test
    fun `channel scoped search only returns the given channels`() = runTest {
        val rows = database.epgProgrammeDao().searchMappedProgrammesForChannels(
            PROVIDER, listOf(mappedChannel), caseInsensitiveContainsGlob("news"), null, WINDOW_START, WINDOW_END, 50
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
            PROVIDER, caseInsensitiveContainsGlob("EVENING"), null, WINDOW_START, WINDOW_END, 50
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
        val rows = database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, caseInsensitiveContainsGlob("100%"), null, WINDOW_START, WINDOW_END, 50)

        assertThat(rows.map { it.programme.title }).containsExactly("Late 100% Report")
    }

    @Test
    fun `spelling variants of the search are found, look-alikes are not`() = runTest {
        store(
            "أحمد حلمي", "محمد رمضان", "الأهلي والزمالك", "أهلي جدة", "مدرسة المشاغبين", "مباراة ٢", "beIN الرياضية",
            "Ёлки", "волки", "ΟΔΌΣ", "100% [عربي]", "ایران کتاب"
        )

        assertThat(found("احمد")).containsExactly("أحمد حلمي")
        assertThat(found("الاهلي")).containsExactly("الأهلي والزمالك", "أهلي جدة")
        assertThat(found("مدرسه")).containsExactly("مدرسة المشاغبين")
        assertThat(found("مباراه 2")).containsExactly("مباراة ٢")
        assertThat(found("BEIN الرياضيه")).containsExactly("beIN الرياضية")
        assertThat(found("ايران كتاب")).containsExactly("ایران کتاب")
        assertThat(found("елки")).containsExactly("Ёлки")
        assertThat(found("οδος")).containsExactly("ΟΔΌΣ")
        assertThat(found("[عرب")).containsExactly("100% [عربي]")
        assertThat(found("news")).containsExactly("Evening News", "Match Day")
    }

    @Test
    fun `a text is always found by itself, also with characters that folding drops or rewrites`() = runTest {
        val titles = listOf(
            "مُحَمَّد", "العـــربية", "می\u200Cخواهم", "Серия №5", "\u1F00γάπη", "Новости… утро", "الأهلي (مباشر)",
            "\u0438\u0306од", "ﷺ محمد", "קול ישראל"
        )
        store(*titles.toTypedArray())

        titles.forEach { title -> assertWithMessage(title).that(found(title)).contains(title) }
    }

    @Test
    fun `harakat, tatweel and joiners in the search do not hide a plain text`() = runTest {
        store("محمد رمضان", "العربية", "میخواهم")

        assertThat(found("مُحَمَّد")).containsExactly("محمد رمضان")
        assertThat(found("العـــربيه")).containsExactly("العربية")
        assertThat(found("می\u200Cخواهم")).containsExactly("میخواهم")
    }

    @Test
    fun `the channel scoped search finds spelling variants too`() = runTest {
        store("محمد رمضان")

        val rows = guideTextPatterns("مُحمد").let {
            database.epgProgrammeDao().searchMappedProgrammesForChannels(
                PROVIDER, listOf(mappedChannel), it.pattern, it.foldedPattern, WINDOW_START, WINDOW_END, 50
            )
        }
        assertThat(rows.map { it.programme.title }).containsExactly("محمد رمضان")
    }

    @Test
    fun `the provider guide search finds spelling variants in titles and descriptions`() = runTest {
        database.programDao().insertAll(
            listOf(
                ProgramEntity(providerId = PROVIDER, channelId = "a", title = "محمد رمضان", startTime = 1_000, endTime = 2_000),
                ProgramEntity(providerId = PROVIDER, channelId = "b", title = "Film", description = "بطولة محمد", startTime = 1_000, endTime = 2_000),
                ProgramEntity(providerId = PROVIDER, channelId = "c", title = "أحمد", startTime = 1_000, endTime = 2_000)
            )
        )
        suspend fun found(query: String) = guideTextPatterns(query).let {
            database.programDao().searchPrograms(PROVIDER, it.pattern, it.foldedPattern, WINDOW_START, WINDOW_END, null, 50).first()
        }.map { it.channelId }

        assertThat(found("مُحمد")).containsExactly("a", "b")
        assertThat(found("احمد")).containsExactly("c")
    }

    @Test
    fun `guide channels are found by spelling variants of their id, name or normalized name`() = runTest {
        database.epgChannelDao().insertAll(
            listOf(
                EpgChannelEntity(epgSourceId = sourceId, xmltvChannelId = "محمد.tv", displayName = "One"),
                EpgChannelEntity(epgSourceId = sourceId, xmltvChannelId = "two", displayName = "قناة محمد"),
                EpgChannelEntity(epgSourceId = sourceId, xmltvChannelId = "three", displayName = "Three", normalizedName = "محمد"),
                EpgChannelEntity(epgSourceId = sourceId, xmltvChannelId = "four", displayName = "أحمد")
            )
        )
        suspend fun found(query: String) = guideTextPatterns(query).let {
            database.epgChannelDao().searchBySource(sourceId, it.pattern, it.foldedPattern, 50)
        }.map { it.displayName }

        assertThat(found("مُحمد")).containsExactly("One", "قناة محمد", "Three")
        assertThat(found("محمد")).containsExactly("One", "قناة محمد", "Three")
        assertThat(found("احمد")).containsExactly("أحمد")
    }

    @Test
    fun `a second pattern is only used when folding changes more than letters`() {
        listOf("news", "Café 2", "احمد", "الاهلي", "елки", "\u0640\u0640", "\u064E\u0651", "*؟").forEach {
            assertWithMessage(it).that(guideTextPatterns(it).foldedPattern).isNull()
        }
        assertThat(guideTextPatterns("مُحمد").foldedPattern).isNotNull()
        // A Latin search costs what it did before: accents, and digits as typed.
        assertThat(guideTextPatterns("e 24")).isEqualTo(GuideTextPatterns(caseInsensitiveContainsGlob("e 24"), null))
        assertThat(guideTextPatterns("24").pattern).isEqualTo("*24*")
    }

    private suspend fun store(vararg titles: String) = database.epgProgrammeDao().insertAll(
        titles.mapIndexed { index, title -> programme("news.one", title, start = 3_000L + index, end = 3_001L + index) }
    )

    private suspend fun found(query: String): List<String> = guideTextPatterns(query).let {
        database.epgProgrammeDao().searchMappedProgrammes(PROVIDER, it.pattern, it.foldedPattern, WINDOW_START, WINDOW_END, 50)
    }.map { it.programme.title }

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
