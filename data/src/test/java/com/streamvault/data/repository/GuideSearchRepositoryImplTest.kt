package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.epg.GuideSearchQuery
import com.streamvault.data.epg.GuideSearchTerms
import com.streamvault.data.epg.GuideSearchVisibility
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.ProgramEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.GuideSearchResult
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class GuideSearchRepositoryImplTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var repository: GuideSearchRepositoryImpl
    private val snapshotDao: ProviderSnapshotDao = mock()
    private val channelRepository: ChannelRepository = mock()
    private val preferences: PreferencesRepository = mock()
    private val now = System.currentTimeMillis()
    private var sourceId = 0L

    @Before
    fun setUp() = runTest {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        listOf(PROVIDER, OTHER_PROVIDER).forEach {
            database.providerDao().insert(ProviderEntity(id = it, name = "P$it", type = ProviderType.M3U))
        }
        sourceId = database.epgSourceDao().insert(EpgSourceEntity(name = "Guide", url = "http://guide/epg.xml"))
        whenever(preferences.getEpgTimeShiftMinutes(any())).thenReturn(0)
        whenever(preferences.getHiddenChannelIds(any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(0))
        whenever(channelRepository.getChannelsByIds(any(), any())).thenAnswer { call ->
            flowOf(call.getArgument<List<Long>>(0).map { Channel(id = it, name = "C$it", providerId = PROVIDER) })
        }
        repository = GuideSearchRepositoryImpl(
            database.guideSearchDao(), database.channelDao(), snapshotDao, channelRepository, preferences
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `lists the channels showing the match now apart from those showing it later`() = runTest {
        val hd = channel(1, epgId = "sport")
        val sd = channel(2, epgId = "sport")
        val later = channel(3, epgId = "later")
        channel(4, epgId = "other")
        native("sport", "Arsenal v Chelsea", -30, 60)
        native("later", "Highlights: Chelsea v Arsenal", 120, 180)
        native("other", "Cooking", -30, 60)

        val emissions = search("chelsea arsenal")

        assertThat(emissions.map { it.isComplete }).containsExactly(false, true).inOrder()
        assertThat(emissions.first().ids()).containsExactly(hd, sd).inOrder()
        assertThat(emissions.last().ids()).containsExactly(hd, sd).inOrder()
        assertThat(emissions.last().laterIds()).containsExactly(later)
        assertThat(emissions.last().later.single().program.title).isEqualTo("Highlights: Chelsea v Arsenal")
    }

    @Test
    fun `reads external guides through the channel mapping and lets them replace the provider guide`() = runTest {
        val mapped = channel(1, epgId = "sport")
        map(mapped, "ext.sport")
        native("sport", "Provider says Chelsea", -30, 60)
        external("ext.sport", "Live Football", -30, 60, subtitle = "Atlético v Porto")
        external("unmapped", "Atlético", -30, 60)

        assertThat(search("atletico").last().ids()).containsExactly(mapped)
        assertThat(search("chelsea").last().onNow).isEmpty()
    }

    @Test
    fun `reads the provider guide for a channel whose external match has nothing to show`() = runTest {
        val empty = channel(1, epgId = "sport")
        val ended = channel(2, epgId = "sport")
        map(empty, "ext.empty")
        map(ended, "ext.ended")
        external("ext.ended", "Yesterday", -120, -60)
        native("sport", "Arsenal v Chelsea", -30, 60)

        assertThat(search("arsenal").last().ids()).containsExactly(empty, ended)
    }

    @Test
    fun `hidden and protected channels do not use up the limit`() = runTest {
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(setOf(5L)))
        whenever(preferences.getHiddenChannelIds(any())).thenReturn(flowOf(setOf(2L)))
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(2))
        channel(1, epgId = "hidden.category", category = 5L)
        channel(2, epgId = "sport")
        channel(3, epgId = "adult", adult = true)
        val visible = channel(4, epgId = "sport")
        val shown = channel(5, epgId = null, category = 6L)
        map(channel(6, epgId = null, category = 5L), "ext.hidden")
        map(shown, "ext.shown")
        native("hidden.category", "Chelsea Live", -40, 60)
        native("adult", "Chelsea Live", -40, 60)
        native("sport", "Chelsea Live", -30, 60)
        external("ext.hidden", "Chelsea Live", -40, 60)
        external("ext.shown", "Chelsea Live", -20, 60)

        assertThat(search("chelsea", limit = 2).last().ids()).containsExactly(visible, shown).inOrder()
        val terms = GuideSearchTerms.parse("chelsea")!!
        val visibility = GuideSearchVisibility(hiddenCategoryIds = setOf(5L), includeProtected = false)
        assertThat(
            database.guideSearchDao().findProgrammes(
                GuideSearchQuery.nativeGuide(PROVIDER, terms, now, now + 1, 10, visibility = visibility)
            ).map { it.guideKey }
        ).containsExactly("sport")
        assertThat(
            database.guideSearchDao().findProgrammes(
                GuideSearchQuery.externalGuides(PROVIDER, terms, now, now + 1, 10, visibility = visibility)
            ).map { it.guideKey }
        ).containsExactly("ext.shown")
        assertThat(plan(GuideSearchQuery.nativeGuide(PROVIDER, terms, now, now + 1, 10, visibility = visibility)))
            .contains("index_programs_provider_id_start_time_end_time (provider_id=? AND start_time>? AND start_time<?)")
    }

    @Test
    fun `leaves out finished programmes, those over a day away and other providers`() = runTest {
        channel(1, epgId = "sport")
        channel(2, epgId = "sport", provider = OTHER_PROVIDER)
        native("sport", "Chelsea past", -120, -60)
        native("sport", "Chelsea far", 25 * 60, 26 * 60)
        native("sport", "Chelsea elsewhere", -30, 60, provider = OTHER_PROVIDER)

        assertThat(search("chelsea").last()).isEqualTo(GuideSearchResult(isComplete = true))
    }

    @Test
    fun `lists a channel with both now and later in both, and puts titles before descriptions`() = runTest {
        val description = channel(1, epgId = "a")
        val title = channel(2, epgId = "b")
        native("a", "Football", -30, 60, description = "Chelsea at home")
        native("a", "Chelsea Special", 60, 120)
        native("b", "Chelsea Live", -10, 60)

        val result = search("chelsea").last()

        assertThat(result.ids()).containsExactly(title, description).inOrder()
        assertThat(result.onNow.last().program.title).isEqualTo("Football")
        assertThat(result.laterIds()).containsExactly(description)
        assertThat(result.later.single().program.title).isEqualTo("Chelsea Special")
    }

    @Test
    fun `lists each channel's next showing, soonest first`() = runTest {
        val tonight = channel(1, epgId = "tonight")
        val soon = channel(2, epgId = "soon")
        native("tonight", "Chelsea Live", 300, 400)
        native("tonight", "Chelsea Live repeat", 600, 700)
        native("soon", "Football", 60, 120, description = "Chelsea at home")
        native("soon", "Chelsea Special", 500, 560)

        val result = search("chelsea").last()

        assertThat(result.onNow).isEmpty()
        assertThat(result.laterIds()).containsExactly(soon, tonight).inOrder()
        assertThat(result.later.map { it.program.startTime })
            .containsExactly(now + 60 * MINUTE, now + 300 * MINUTE).inOrder()
    }

    @Test
    fun `applies the channel's own guide offset`() = runTest {
        val base = channel(1, epgId = "sport")
        val plusOne = channel(2, epgId = "sport", shift = 60)
        native("sport", "Chelsea Live", -90, -30)

        val result = search("chelsea").last()

        assertThat(result.ids()).containsExactly(plusOne)
        assertThat(result.ids()).doesNotContain(base)
        assertThat(result.onNow.single().program.startTime).isEqualTo(now - 30 * MINUTE)
    }

    @Test
    fun `finds a guide listed under the stream id and other scripts regardless of case`() = runTest {
        val byStream = channel(77, epgId = null)
        native("77", "СПАРТАК - Зенит", -30, 60)

        assertThat(search("спартак").last().ids()).containsExactly(byStream)
    }

    @Test
    fun `finds Arabic programmes by another spelling and without the article`() = runTest {
        val cup = channel(1, epgId = "cup")
        val league = channel(2, epgId = "league")
        native("cup", "أهلي جدة ٢٠٢٤", -30, 60)
        native("league", "الزمالك والأهلي", -30, 60)

        assertThat(search("الاهلي").last().ids()).containsExactly(cup, league)
        assertThat(search("الاهلي 2024").last().ids()).containsExactly(cup)
    }

    @Test
    fun `looks only at what is on now unless asked for later programmes`() = runTest {
        val live = channel(1, epgId = "sport")
        channel(2, epgId = "later")
        native("sport", "Arsenal v Chelsea", -30, 60)
        native("later", "Arsenal v Chelsea", 5, 65)

        val result = search("chelsea", includeUpcoming = false).single()

        assertThat(result.isComplete).isTrue()
        assertThat(result.ids()).containsExactly(live)
    }

    @Test
    fun `the limit cuts each list on its own`() = runTest {
        repeat(3) { channel(it + 1L, epgId = "sport") }
        native("sport", "Chelsea Live", -30, 60)
        native("sport", "Chelsea Special", 90, 120)

        val result = search("chelsea", limit = 2).last()

        assertThat(result.onNow).hasSize(2)
        assertThat(result.later).hasSize(2)
    }

    @Test
    fun `both scans walk a time bounded index instead of the table`() {
        val terms = GuideSearchTerms.parse("chelsea")!!
        assertThat(plan(GuideSearchQuery.nativeGuide(PROVIDER, terms, now, now + 1, 10, startingInWindow = true)))
            .contains("index_programs_provider_id_start_time_end_time (provider_id=? AND start_time>? AND start_time<?)")
        assertThat(plan(GuideSearchQuery.nativeGuide(PROVIDER, terms, now, now + 1, 10)))
            .contains("index_programs_provider_id_start_time_end_time (provider_id=? AND start_time>? AND start_time<?)")
        assertThat(plan(GuideSearchQuery.externalGuides(PROVIDER, terms, now, now + 1, 10)))
            .contains("(epg_source_id=? AND xmltv_channel_id=? AND start_time>? AND start_time<?)")
    }

    private fun plan(query: androidx.sqlite.db.SupportSQLiteQuery): String {
        val args = arrayOfNulls<Any>(query.argCount).also { bound ->
            query.bindTo(object : androidx.sqlite.db.SupportSQLiteProgram {
                override fun bindNull(index: Int) { bound[index - 1] = null }
                override fun bindLong(index: Int, value: Long) { bound[index - 1] = value }
                override fun bindDouble(index: Int, value: Double) { bound[index - 1] = value }
                override fun bindString(index: Int, value: String) { bound[index - 1] = value }
                override fun bindBlob(index: Int, value: ByteArray) { bound[index - 1] = value }
                override fun clearBindings() = Unit
                override fun close() = Unit
            })
        }
        return database.openHelper.writableDatabase.query("EXPLAIN QUERY PLAN ${query.sql}", args).use { cursor ->
            buildString { while (cursor.moveToNext()) appendLine(cursor.getString(3)) }
        }
    }

    private suspend fun search(
        query: String,
        limit: Int = 50,
        includeUpcoming: Boolean = true
    ): List<GuideSearchResult> = repository.searchChannels(PROVIDER, query, limit, includeUpcoming).toList()

    private fun GuideSearchResult.ids() = onNow.map { it.channel.id }

    private fun GuideSearchResult.laterIds() = later.map { it.channel.id }

    private fun channel(
        streamId: Long,
        epgId: String?,
        provider: Long = PROVIDER,
        shift: Int = 0,
        category: Long? = null,
        adult: Boolean = false
    ): Long = runBlocking {
        database.channelDao().insert(
            ChannelEntity(
                name = "C$streamId", streamId = streamId, providerId = provider, epgChannelId = epgId,
                epgShiftMinutes = shift, categoryId = category, isAdult = adult
            )
        )
    }

    private fun map(channelId: Long, xmltvId: String) = runBlocking {
        database.channelEpgMappingDao().insertAll(
            listOf(
                ChannelEpgMappingEntity(
                    providerChannelId = channelId, providerId = PROVIDER, sourceType = "EXTERNAL",
                    epgSourceId = sourceId, xmltvChannelId = xmltvId
                )
            )
        )
    }

    private fun native(
        key: String, title: String, from: Int, to: Int, description: String = "", provider: Long = PROVIDER
    ) = runBlocking {
        database.programDao().insertAll(
            listOf(
                ProgramEntity(
                    providerId = provider, channelId = key, title = title, description = description,
                    startTime = now + from * MINUTE, endTime = now + to * MINUTE
                )
            )
        )
    }

    private fun external(key: String, title: String, from: Int, to: Int, subtitle: String? = null) = runBlocking {
        database.epgProgrammeDao().insertAll(
            listOf(
                EpgProgrammeEntity(
                    epgSourceId = sourceId, xmltvChannelId = key, title = title, subtitle = subtitle,
                    startTime = now + from * MINUTE, endTime = now + to * MINUTE
                )
            )
        )
    }

    private companion object {
        const val PROVIDER = 7L
        const val OTHER_PROVIDER = 8L
        const val MINUTE = 60_000L
    }
}
