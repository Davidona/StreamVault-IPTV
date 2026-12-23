package com.streamvault.data.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.EpgChannelEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.ProviderEpgSourceEntity
import com.streamvault.data.parser.XmltvChannel
import com.streamvault.data.parser.XmltvParser
import com.streamvault.data.parser.XmltvProgramme
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.epg.EpgResolutionEngine
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import java.io.ByteArrayInputStream
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import com.streamvault.data.epg.storedPin
import com.streamvault.data.epg.withDormantPin
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.domain.model.EpgSourceType

/** Real-database coverage of the chunked external-guide swap and the orphan/staging cleanup (DB-07, DB-09). */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EpgSourceSwapCleanupTest {

    private lateinit var db: StreamVaultDatabase
    private val xmltvParser: XmltvParser = mock()
    private val contentResolver: ContentResolver = mock()
    private val context: Context = mock()
    private lateinit var repository: EpgSourceRepositoryImpl

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        whenever(context.contentResolver).thenReturn(contentResolver)
        val preferences: PreferencesRepository = mock()
        whenever(preferences.getHiddenCategoryIds(any(), eq(ContentType.LIVE))).thenReturn(flowOf(emptySet()))
        val okHttpClient: OkHttpClient = mock()
        repository = EpgSourceRepositoryImpl(
            context = context,
            epgSourceDao = db.epgSourceDao(),
            providerEpgSourceDao = db.providerEpgSourceDao(),
            channelEpgMappingDao = db.channelEpgMappingDao(),
            epgChannelDao = db.epgChannelDao(),
            epgProgrammeDao = db.epgProgrammeDao(),
            xmltvParser = xmltvParser,
            okHttpClient = okHttpClient,
            resolutionEngine = mock<EpgResolutionEngine>(),
            preferencesRepository = preferences,
            transactionRunner = RoomDatabaseTransactionRunner(db),
            channelDao = db.channelDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `chunked swap leaves exactly the new guide under the source id and nothing under staging`() = runTest {
        val source = insertSource(url = "content://epg/swap.xml")
        val id = source.id
        // Old guide: 150 channels (spans several swap chunks), 50 of which the new feed also lists.
        seedGuide(id, (0 until 150).map { "old$it" }, startTime = 1_000L, title = "OLD")
        val newIds = (0 until 50).map { "old$it" } + (0 until 250).map { "new$it" }
        stubFeed(source.url, newIds)

        val result = repository.refreshSource(id)

        assertThat(result is Result.Success).isTrue()
        val channels = db.epgChannelDao().getBySource(id).map { it.xmltvChannelId }
        assertThat(channels).containsExactlyElementsIn(newIds)
        val programmes = db.epgProgrammeDao().getForChannels(id, newIds + (50 until 150).map { "old$it" }, 0, Long.MAX_VALUE)
        assertThat(programmes.map { it.xmltvChannelId }).containsExactlyElementsIn(newIds)
        assertThat(programmes.map { it.title }.toSet()).containsExactly("NEW")
        assertThat(db.epgProgrammeDao().countBySource(-id)).isEqualTo(0)
        assertThat(db.epgChannelDao().getBySource(-id)).isEmpty()
        assertThat(db.epgSourceDao().getById(-id)).isNull()
        assertThat(db.epgSourceDao().getById(id)).isNotNull()
    }

    @Test
    fun `truncated feed keeps the old guide of channels it never reached`() = runTest {
        val source = insertSource(url = "content://epg/partial.xml")
        val id = source.id
        seedGuide(id, (0 until 150).map { "old$it" }, startTime = 1_000L, title = "OLD")
        val newIds = (0 until 50).map { "old$it" } + (0 until 20).map { "new$it" }
        stubFeed(source.url, newIds, rootClosed = false)

        val result = repository.refreshSource(id)

        assertThat(result is Result.Success).isTrue()
        val channels = db.epgChannelDao().getBySource(id).map { it.xmltvChannelId }
        // Everything staged is published, and programmes the cut-off feed did not cover survive.
        assertThat(channels).containsAtLeastElementsIn((0 until 150).map { "old$it" } + (0 until 20).map { "new$it" })
        assertThat(db.epgProgrammeDao().countBySource(id)).isEqualTo(220)
        assertThat(db.epgProgrammeDao().countBySource(-id)).isEqualTo(0)
    }

    @Test
    fun `truncated feed replaces only the time range it covers`() = runTest {
        val source = insertSource(url = "content://epg/half.xml")
        val id = source.id
        seedGuide(id, listOf("a"), startTime = 5_500L, title = "OVERLAPPED")
        db.epgProgrammeDao().insertAll(
            listOf(EpgProgrammeEntity(epgSourceId = id, xmltvChannelId = "a", startTime = 8_000L, endTime = 9_000L, title = "LATER"))
        )
        stubFeed(source.url, listOf("a"), rootClosed = false)

        repository.refreshSource(id)

        val titles = db.epgProgrammeDao().getForChannel(id, "a", 0, Long.MAX_VALUE).map { it.title }
        assertThat(titles).containsExactly("NEW", "LATER").inOrder()
    }

    @Test
    fun `deleteSource also removes the staging rows`() = runTest {
        val source = insertSource(url = "https://example.com/epg.xml")
        seedGuide(source.id, listOf("a", "b"), startTime = 1_000L, title = "LIVE")
        db.epgSourceDao().insert(EpgSourceEntity(id = -source.id, name = "staging", url = "streamvault://epg-source-staging/${source.id}", enabled = false))
        seedGuide(-source.id, listOf("a"), startTime = 1_000L, title = "STAGED")

        repository.deleteSource(source.id)

        assertThat(db.epgSourceDao().getAllIdsIncludingStaging()).isEmpty()
        assertThat(db.epgProgrammeDao().countBySource(source.id)).isEqualTo(0)
        assertThat(db.epgProgrammeDao().countBySource(-source.id)).isEqualTo(0)
        assertThat(db.epgChannelDao().getBySource(source.id)).isEmpty()
        assertThat(db.epgChannelDao().getBySource(-source.id)).isEmpty()
    }

    @Test
    fun `deleteSource drops the pins of that source and keeps the automatic match beside one`() = runTest {
        db.providerDao().insert(ProviderEntity(id = 1, name = "P", type = ProviderType.M3U))
        val source = insertSource(url = "https://example.com/pinned.xml")
        val pin = ChannelEpgMappingEntity(
            providerChannelId = 1,
            providerId = 1,
            sourceType = EpgSourceType.EXTERNAL.name,
            epgSourceId = source.id,
            xmltvChannelId = "a",
            isManualOverride = true
        )
        val automatic = pin.copy(providerChannelId = 2, epgSourceId = source.id + 1, isManualOverride = false)
        db.channelEpgMappingDao().upsert(pin)
        db.channelEpgMappingDao().upsert(automatic.withDormantPin(pin))
        db.channelEpgMappingDao().deleteAutomaticByProvider(1)

        repository.deleteSource(source.id)

        val rows = db.channelEpgMappingDao().getForProvider(1)
        assertThat(rows.map { it.providerChannelId }).containsExactly(2L)
        assertThat(rows.single().storedPin()).isNull()
    }

    @Test
    fun `picking a guide channel with nothing stored fetches its programmes despite the rate limit`() = runTest {
        db.providerDao().insert(ProviderEntity(id = 1, name = "P", type = ProviderType.M3U))
        val source = insertSource(url = "content://epg/pick.xml")
        db.providerEpgSourceDao().insert(ProviderEpgSourceEntity(providerId = 1, epgSourceId = source.id))
        db.epgSourceDao().updateRefreshSuccess(source.id, System.currentTimeMillis())
        db.epgChannelDao().insertAll(listOf(EpgChannelEntity(epgSourceId = source.id, xmltvChannelId = "a", displayName = "a")))
        stubFeed(source.url, listOf("a"))
        val job = Job()
        repository.pinFetchScope = CoroutineScope(job)
        val told = async(UnconfinedTestDispatcher(testScheduler)) { repository.observePinnedProgrammeFetches().first() }

        repository.applyManualOverride(1, channelId = 7, epgSourceId = source.id, xmltvChannelId = "a")
        job.children.forEach { it.join() }

        assertThat(db.epgProgrammeDao().countBySource(source.id)).isEqualTo(1)
        told.await()
    }

    @Test
    fun `a provider assigned to a cut-down source is not held back by the rate limit`() = runTest {
        db.providerDao().insert(ProviderEntity(id = 1, name = "A", type = ProviderType.M3U))
        db.providerDao().insert(ProviderEntity(id = 2, name = "B", type = ProviderType.M3U))
        db.channelDao().insert(ChannelEntity(name = "a", streamId = 1, providerId = 1, epgChannelId = "a"))
        db.channelDao().insert(ChannelEntity(name = "b", streamId = 2, providerId = 2, epgChannelId = "b"))
        val source = insertSource(url = "content://epg/cut.xml")
        db.providerEpgSourceDao().insert(ProviderEpgSourceEntity(providerId = 1, epgSourceId = source.id))
        repository.importUnwantedBudget = 0
        stubFeed(source.url, listOf("a", "b"))
        repository.refreshSource(source.id)
        assertThat(db.epgProgrammeDao().getChannelIdsForSource(source.id)).containsExactly("a")

        db.providerEpgSourceDao().insert(ProviderEpgSourceEntity(providerId = 2, epgSourceId = source.id))
        stubFeed(source.url, listOf("a", "b"))
        repository.refreshSource(source.id)

        assertThat(db.epgProgrammeDao().getChannelIdsForSource(source.id)).containsExactly("a", "b")
    }

    @Test
    fun `cleanup removes unreferenced playlist sources and crashed staging rows only`() = runTest {
        db.providerDao().insert(ProviderEntity(id = 1, name = "P", type = ProviderType.M3U))
        val oldTime = 1L
        val orphan = insertSource("http://orphan/epg.xml", EpgSourceOrigin.PLAYLIST, createdAt = oldTime)
        val assigned = insertSource("http://assigned/epg.xml", EpgSourceOrigin.PLAYLIST, createdAt = oldTime)
        val userSource = insertSource("http://user/epg.xml", EpgSourceOrigin.USER, createdAt = oldTime)
        val fresh = insertSource("http://fresh/epg.xml", EpgSourceOrigin.PLAYLIST, createdAt = System.currentTimeMillis())
        db.providerEpgSourceDao().insert(ProviderEpgSourceEntity(providerId = 1, epgSourceId = assigned.id))
        listOf(orphan, assigned, userSource, fresh).forEach { seedGuide(it.id, listOf("c1", "c2"), 1_000L, "X") }
        // Crashed refresh of a source that is not being refreshed: staging row under a negative id.
        db.epgSourceDao().insert(EpgSourceEntity(id = -userSource.id, name = "staging", url = "streamvault://epg-source-staging/${userSource.id}", enabled = false))
        seedGuide(-userSource.id, listOf("c1"), 1_000L, "STAGED")

        val removed = repository.cleanupOrphanedSources()

        assertThat(removed).isEqualTo(2)
        assertThat(db.epgSourceDao().getAllIdsIncludingStaging())
            .containsExactly(assigned.id, userSource.id, fresh.id)
        assertThat(db.epgProgrammeDao().countBySource(orphan.id)).isEqualTo(0)
        assertThat(db.epgChannelDao().getBySource(orphan.id)).isEmpty()
        assertThat(db.epgProgrammeDao().countBySource(-userSource.id)).isEqualTo(0)
        assertThat(db.epgProgrammeDao().countBySource(assigned.id)).isEqualTo(2)
        assertThat(db.epgProgrammeDao().countBySource(userSource.id)).isEqualTo(2)
    }

    @Test
    fun `cleanup keeps an unassigned playlist source a hand-picked match points at`() = runTest {
        db.providerDao().insert(ProviderEntity(id = 1, name = "P", type = ProviderType.M3U))
        val picked = insertSource("http://picked/epg.xml", EpgSourceOrigin.PLAYLIST, createdAt = 1L)
        val setAside = insertSource("http://set-aside/epg.xml", EpgSourceOrigin.PLAYLIST, createdAt = 1L)
        val first = db.channelDao().insert(ChannelEntity(name = "One", streamId = 1, providerId = 1))
        val second = db.channelDao().insert(ChannelEntity(name = "Two", streamId = 2, providerId = 1))
        db.channelEpgMappingDao().insertAll(
            listOf(
                ChannelEpgMappingEntity(
                    providerChannelId = first, providerId = 1, sourceType = "EXTERNAL",
                    epgSourceId = picked.id, xmltvChannelId = "c1", isManualOverride = true
                ),
                ChannelEpgMappingEntity(
                    providerChannelId = second, providerId = 1, sourceType = "NONE",
                    source = "pin:${setAside.id}:c1"
                )
            )
        )

        repository.cleanupOrphanedSources()

        assertThat(db.epgSourceDao().getAllIdsIncludingStaging()).containsExactly(picked.id, setAside.id)
    }

    @Test
    fun `provider deletion leaves an orphan that cleanup then removes`() = runTest {
        db.providerDao().insert(ProviderEntity(id = 1, name = "P", type = ProviderType.M3U))
        val source = insertSource("http://playlist/epg.xml", EpgSourceOrigin.PLAYLIST, createdAt = 1L)
        db.providerEpgSourceDao().insert(ProviderEpgSourceEntity(providerId = 1, epgSourceId = source.id))
        seedGuide(source.id, listOf("c1"), 1_000L, "X")

        db.providerDao().delete(1)
        assertThat(db.epgSourceDao().getById(source.id)).isNotNull()
        repository.cleanupOrphanedSources()

        assertThat(db.epgSourceDao().getById(source.id)).isNull()
        assertThat(db.epgProgrammeDao().countBySource(source.id)).isEqualTo(0)
    }

    private suspend fun insertSource(
        url: String,
        origin: EpgSourceOrigin = EpgSourceOrigin.USER,
        createdAt: Long = System.currentTimeMillis()
    ): EpgSourceEntity {
        val entity = EpgSourceEntity(name = url, url = url, origin = origin, createdAt = createdAt)
        return entity.copy(id = db.epgSourceDao().insert(entity))
    }

    private suspend fun seedGuide(sourceId: Long, channelIds: List<String>, startTime: Long, title: String) {
        db.epgChannelDao().insertAll(channelIds.map { EpgChannelEntity(epgSourceId = sourceId, xmltvChannelId = it, displayName = it) })
        db.epgProgrammeDao().insertAll(
            channelIds.map {
                EpgProgrammeEntity(epgSourceId = sourceId, xmltvChannelId = it, startTime = startTime, endTime = startTime + 1_000, title = title)
            }
        )
    }

    private fun stubFeed(url: String, channelIds: List<String>, rootClosed: Boolean = true) {
        runBlocking {
            whenever(contentResolver.openInputStream(Uri.parse(url))).thenReturn(ByteArrayInputStream("<tv/>".toByteArray()))
            whenever(xmltvParser.maybeDecompressXmltv(eq(url), any())).thenAnswer { it.arguments[1] }
            doAnswer { invocation ->
                val onChannel = invocation.getArgument<suspend (XmltvChannel) -> Unit>(2)
                val onProgramme = invocation.getArgument<suspend (XmltvProgramme) -> Unit>(3)
                val keep = invocation.getArgument<((String) -> Boolean)?>(5)
                runBlocking {
                    channelIds.forEach { onChannel(XmltvChannel(id = it, displayName = it)) }
                    channelIds.filter { keep?.invoke(it) != false }.forEach {
                        onProgramme(XmltvProgramme(channelId = it, title = "NEW", startTime = 5_000L, endTime = 6_000L))
                    }
                }
                com.streamvault.data.parser.XmltvParseResult(rootClosed = rootClosed)
            }.whenever(xmltvParser).parseStreamingWithChannels(any(), anyOrNull(), any(), any(), any(), anyOrNull())
        }
    }
}
