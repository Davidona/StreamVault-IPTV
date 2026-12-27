package com.streamvault.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.withSearchIndexTriggers
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/** Channels with several variants (HD, SD, 4K) in search, on the real repositories the real SQL and either search index. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ChannelVariantSearchTest(folded: Boolean) {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
        .allowMainThreadQueries().withSearchIndexTriggers().build()
    private val index =
        if (folded) FoldedCatalogSearch(db.foldedSearchDao(), db.searchIndexFillDao()) else foldedSearchStillFilling()
    private var hiddenCategories = emptySet<Long>()
    private var parentalLevel = 0
    private var grouping = LiveChannelGroupingMode.GROUPED
    private val preferences: PreferencesRepository = mock {
        on { parentalControlLevel }.thenAnswer { flowOf(parentalLevel) }
        on { getHiddenCategoryIds(any(), any()) }.thenAnswer { flowOf(hiddenCategories) }
        on { getHiddenChannelIds(any()) } doReturn flowOf(emptySet())
        on { liveChannelNumberingMode } doReturn flowOf(ChannelNumberingMode.PROVIDER)
        on { liveChannelGroupingMode }.thenAnswer { flowOf(grouping) }
        on { groupedChannelLabelMode } doReturn flowOf(GroupedChannelLabelMode.HYBRID)
        on { liveVariantPreferenceMode } doReturn flowOf(LiveVariantPreferenceMode.BALANCED)
        on { liveVariantSelections } doReturn flowOf(emptyMap())
        on { liveVariantObservations } doReturn flowOf(emptyMap())
        on { m3uCatchUpQueryFormat } doReturn flowOf("?utc={utc}")
        on { hideDecorativeLiveRows } doReturn flowOf(true)
    }
    private val channels = ChannelRepositoryImpl(
        channelDao = db.channelDao(), categoryDao = db.categoryDao(), favoriteDao = db.favoriteDao(),
        categoryFlowCache = mock(), preferencesRepository = preferences,
        parentalControlManager = mock { on { unlockedCategoriesForProvider(any()) } doReturn flowOf(emptySet()) },
        xtreamStreamUrlResolver = mock(), providerSnapshotDao = mock(), providerConfigurationCodec = mock(),
        foldedSearch = index
    )
    private val search = SearchRepositoryImpl(
        searchDao = db.searchDao(), channelRepository = channels, movieRepository = mock(), seriesRepository = mock(),
        providerDao = db.providerDao(), stalkerIndexJobDao = mock(), providerSnapshotDao = mock(), vodRepository = mock(),
        preferencesRepository = preferences, favoriteDao = db.favoriteDao(), foldedSearch = index
    )

    @Before fun addProvider() = runBlocking<Unit> {
        db.providerDao().insert(ProviderEntity(id = P, name = "P", type = ProviderType.M3U, serverUrl = "https://example.org"))
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO provider_configs (provider_id, type, schema_version, configuration_generation, identity_key, " +
                "encrypted_config_json, guide_source_policy, channel_logo_source_policy, updated_at) " +
                "VALUES ($P, 'M3U', 1, 1, 'p', '{}', 'AUTO', 'SUPPLIER_PREFERRED', 1)"
        )
    }

    @After fun close() = db.close()

    @Test fun `a variant in a hidden category does not replace the visible one`() = runBlocking<Unit>(Dispatchers.Default) {
        add(1, "أحمد HD", group = "a"); add(2, "أحمد 4K", group = "a", category = HIDDEN)
        add(3, "Lupin HD", group = "b"); add(4, "Lupin 4K", group = "b", category = HIDDEN)
        add(5, "C+ HD", group = "c"); add(6, "C+ 4K", group = "c", category = HIDDEN)
        assertThat(find("lupin").single().id).isEqualTo(4)

        hiddenCategories = setOf(HIDDEN)

        for ((query, visible) in listOf("احمد" to 1L, "أحمد" to 1L, "lupin" to 3L, "C+" to 5L)) {
            val found = find(query)
            assertWithMessage(query).that(found.map(Channel::id)).containsExactly(visible)
            assertWithMessage(query).that(found.single().allVariantRawIds()).containsExactly(visible)
        }
    }

    @Test fun `a protected variant does not replace the open one`() = runBlocking<Unit>(Dispatchers.Default) {
        add(1, "أحمد HD", group = "a"); add(2, "أحمد 4K", group = "a", locked = true)
        add(3, "Lupin HD", group = "b"); add(4, "Lupin 4K", group = "b", locked = true)
        parentalLevel = 2

        for ((query, visible) in listOf("احمد" to 1L, "أحمد" to 1L, "lupin" to 3L)) {
            assertWithMessage(query).that(find(query).map(Channel::id)).containsExactly(visible)
        }
    }

    @Test fun `variants of one channel take one place of the limit`() = runBlocking<Unit>(Dispatchers.Default) {
        for ((base, word) in listOf(0L to "أحمد", 10L to "Lupin", 20L to "C+")) {
            add(base + 1, "$word 1 HD", group = "$word 1"); add(base + 2, "$word 1 SD", group = "$word 1")
            add(base + 3, "$word 2", group = "$word 2"); add(base + 4, "$word 3", group = "$word 3")
        }

        for ((query, base) in listOf("احمد" to 0L, "أحمد" to 0L, "lupin" to 10L, "C+" to 20L)) {
            assertWithMessage(query).that(find(query, limit = 2)).hasSize(2)
            assertWithMessage(query).that(find(query).flatMap { it.allVariantRawIds() })
                .containsExactly(base + 1, base + 2, base + 3, base + 4)
        }
    }

    @Test fun `ungrouped variants are separate results`() = runBlocking<Unit>(Dispatchers.Default) {
        grouping = LiveChannelGroupingMode.RAW_VARIANTS
        add(1, "أحمد HD", group = "a"); add(2, "أحمد SD", group = "a")

        for (query in listOf("احمد", "أحمد")) {
            assertWithMessage(query).that(find(query, limit = 2).map(Channel::id)).containsExactly(1L, 2L)
        }
    }

    private suspend fun add(id: Long, name: String, group: String, category: Long = VISIBLE, locked: Boolean = false) =
        db.channelDao().insertAll(
            listOf(
                ChannelEntity(
                    id = id, streamId = id, name = name, providerId = P, categoryId = category,
                    isUserProtected = locked, logicalGroupId = group
                )
            )
        )

    private suspend fun find(query: String, limit: Int = 20): List<Channel> = withTimeout(20_000) {
        search.searchContent(P, query, includeLive = true, includeMovies = false, includeSeries = false, maxResultsPerSection = limit)
            .first { !it.isSearching }.channels
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "folded index = {0}")
        fun indexes() = listOf(arrayOf<Any>(false), arrayOf<Any>(true))

        const val P = 1L
        const val VISIBLE = 5L
        const val HIDDEN = 6L
    }
}
