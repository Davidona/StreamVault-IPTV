package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.LiveCategoryCount
import com.streamvault.data.local.entity.ChannelBrowseEntity
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.searchNames
import com.streamvault.domain.repository.ChannelPickerEntry
import com.streamvault.domain.util.SearchableList
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerDeviceIdentity
import com.streamvault.data.local.entity.ChannelPickerRow
import com.streamvault.domain.repository.ChannelRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChannelRepositoryImplTest {

    private val channelDao: ChannelDao = mock()
    private val categoryDao: CategoryDao = mock()
    private val favoriteDao: FavoriteDao = mock()
    private val categoryFlowCache: ChannelCategoryFlowCache = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val parentalControlManager: ParentalControlManager = mock()
    private val xtreamStreamUrlResolver: XtreamStreamUrlResolver = mock()
    private val providerSnapshotDao: ProviderSnapshotDao = mock()
    private val providerConfigurationCodec: ProviderConfigurationCodec = mock()

    @Before
    fun setUpDefaults() {
        whenever(categoryFlowCache.getOrCreate(any(), any())).thenAnswer { invocation ->
            invocation.getArgument<() -> Flow<List<com.streamvault.domain.model.Category>>>(1).invoke()
        }
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(0))
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.PROVIDER))
        whenever(preferencesRepository.liveChannelGroupingMode).thenReturn(flowOf(LiveChannelGroupingMode.GROUPED))
        whenever(preferencesRepository.groupedChannelLabelMode).thenReturn(flowOf(GroupedChannelLabelMode.HYBRID))
        whenever(preferencesRepository.liveVariantPreferenceMode).thenReturn(flowOf(LiveVariantPreferenceMode.BALANCED))
        whenever(preferencesRepository.liveVariantSelections).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.liveVariantObservations).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.m3uCatchUpQueryFormat).thenReturn(flowOf("?utc={utc}"))
        whenever(preferencesRepository.hideDecorativeLiveRows).thenReturn(flowOf(true))
        whenever(preferencesRepository.getHiddenChannelIds(any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(providerSnapshotDao.getConfigSync(any())).thenReturn(null)
    }

    @Test
    fun `All Channels counts a channel listed under several groups once`() = runTest {
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(
            flowOf(listOf(categoryEntity(id = 10L, name = "News"), categoryEntity(id = 20L, name = "HD")))
        )
        whenever(channelDao.getGroupedCategoryCounts(7L)).thenReturn(
            flowOf(
                listOf(
                    LiveCategoryCount(categoryId = 10L, itemCount = 4, primaryCount = 4),
                    // Two of HD's five channels are also listed in a primary category elsewhere.
                    LiveCategoryCount(categoryId = 20L, itemCount = 5, primaryCount = 3)
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val result = createRepository().getCategories(7L).first()

        assertThat(result.map { it.name to it.count }).containsExactly(
            "All Channels" to 7,
            "News" to 4,
            "HD" to 5
        ).inOrder()
    }

    @Test
    fun `getCategories uses grouped counts without loading all channels`() = runTest {
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(
            flowOf(
                listOf(
                    categoryEntity(id = 10L, name = "News"),
                    categoryEntity(id = 20L, name = "Sports")
                )
            )
        )
        whenever(channelDao.getGroupedCategoryCounts(7L)).thenReturn(
            flowOf(
                listOf(
                    LiveCategoryCount(categoryId = 10L, itemCount = 4, primaryCount = 4),
                    LiveCategoryCount(categoryId = 20L, itemCount = 6, primaryCount = 6)
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()

        val result = repository.getCategories(7L).first()

        assertThat(result.map { it.name to it.count }).containsExactly(
            "All Channels" to 10,
            "News" to 4,
            "Sports" to 6
        ).inOrder()
        verify(channelDao).getGroupedCategoryCounts(7L)
        verify(channelDao, never()).getByProvider(any())
    }

    @Test
    fun `getCategories uses raw grouped counts when decorative rows are visible`() = runTest {
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(
            flowOf(listOf(categoryEntity(id = 10L, name = "News")))
        )
        whenever(preferencesRepository.hideDecorativeLiveRows).thenReturn(flowOf(false))
        whenever(channelDao.getRawGroupedCategoryCounts(7L)).thenReturn(
            flowOf(listOf(LiveCategoryCount(categoryId = 10L, itemCount = 5, primaryCount = 5)))
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()

        val result = repository.getCategories(7L).first()

        assertThat(result.map { it.name to it.count }).containsExactly(
            "All Channels" to 5,
            "News" to 5
        ).inOrder()
        verify(channelDao).getRawGroupedCategoryCounts(7L)
        verify(channelDao, never()).getGroupedCategoryCounts(7L)
    }

    @Test
    fun `getCategories keeps unlocked protected category visible at private level`() = runTest {
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(
            flowOf(
                listOf(
                    categoryEntity(id = 10L, name = "Kids"),
                    categoryEntity(id = 20L, name = "Adults", isUserProtected = true)
                )
            )
        )
        whenever(channelDao.getGroupedCategoryCounts(7L)).thenReturn(
            flowOf(
                listOf(
                    LiveCategoryCount(categoryId = 10L, itemCount = 3, primaryCount = 3),
                    LiveCategoryCount(categoryId = 20L, itemCount = 5, primaryCount = 5)
                )
            )
        )
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(2))
        whenever(parentalControlManager.unlockedCategoriesForProvider(eq(7L))).thenReturn(flowOf(setOf(20L)))

        val repository = createRepository()

        val result = repository.getCategories(7L).first()

        assertThat(result.map { it.name to it.count }).containsExactly(
            "All Channels" to 8,
            "Kids" to 3,
            "Adults" to 5
        ).inOrder()
        assertThat(result.first { it.id == 20L }.isUserProtected).isFalse()
    }

    @Test
    fun `getCategories hides unlocked protected category at hidden level`() = runTest {
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(
            flowOf(
                listOf(
                    categoryEntity(id = 10L, name = "Kids"),
                    categoryEntity(id = 20L, name = "Adults", isUserProtected = true)
                )
            )
        )
        whenever(channelDao.getGroupedCategoryCounts(7L)).thenReturn(
            flowOf(
                listOf(
                    LiveCategoryCount(categoryId = 10L, itemCount = 3, primaryCount = 3),
                    LiveCategoryCount(categoryId = 20L, itemCount = 5, primaryCount = 5)
                )
            )
        )
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(3))
        whenever(parentalControlManager.unlockedCategoriesForProvider(eq(7L))).thenReturn(flowOf(setOf(20L)))

        val repository = createRepository()

        val result = repository.getCategories(7L).first()

        assertThat(result.map { it.name to it.count }).containsExactly(
            "All Channels" to 3,
            "Kids" to 3
        ).inOrder()
    }

    @Test
    fun `getCategoriesSnapshot bypasses the category flow cache`() = runTest {
        val categoryEntities = kotlinx.coroutines.flow.MutableStateFlow(
            listOf(categoryEntity(id = 10L, name = "Old"))
        )
        val categoryCounts = kotlinx.coroutines.flow.MutableStateFlow(
            listOf(LiveCategoryCount(categoryId = 10L, itemCount = 1, primaryCount = 1))
        )
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(categoryEntities)
        whenever(channelDao.getGroupedCategoryCounts(7L)).thenReturn(categoryCounts)
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()
        assertThat(repository.getCategories(7L).first().map { it.name }).containsExactly("All Channels", "Old")
        verify(categoryFlowCache, times(1)).getOrCreate(eq(7L), any())

        categoryEntities.value = listOf(categoryEntity(id = 20L, name = "New"))
        categoryCounts.value = listOf(LiveCategoryCount(categoryId = 20L, itemCount = 2, primaryCount = 2))

        assertThat(repository.getCategoriesSnapshot(7L).map { it.name })
            .containsExactly("All Channels", "New")
        verify(categoryFlowCache, times(1)).getOrCreate(eq(7L), any())
    }

    @Test
    fun `category visibility and counts update when parental preference changes`() = runTest {
        val parentalLevel = MutableStateFlow(0)
        whenever(preferencesRepository.parentalControlLevel).thenReturn(parentalLevel)
        whenever(categoryDao.getByProviderAndType(7L, ContentType.LIVE.name)).thenReturn(
            flowOf(
                listOf(
                    categoryEntity(id = 10L, name = "Kids"),
                    categoryEntity(id = 20L, name = "Adults", isUserProtected = true)
                )
            )
        )
        whenever(channelDao.getGroupedCategoryCounts(7L)).thenReturn(
            flowOf(
                listOf(
                    LiveCategoryCount(categoryId = 10L, itemCount = 3, primaryCount = 3),
                    LiveCategoryCount(categoryId = 20L, itemCount = 5, primaryCount = 5)
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()
        assertThat(repository.getCategoriesSnapshot(7L).map { it.name to it.count }).containsExactly(
            "All Channels" to 8,
            "Kids" to 3,
            "Adults" to 5
        ).inOrder()
        parentalLevel.value = 3
        assertThat(repository.getCategoriesSnapshot(7L).map { it.name to it.count }).containsExactly(
            "All Channels" to 3,
            "Kids" to 3
        ).inOrder()
    }

    @Test
    fun `getChannelsByCategory hides the number but keeps the real one`() = runTest {
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 1L,
                        streamId = 101L,
                        name = "News",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream",
                        number = 42,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.HIDDEN))

        val repository = createRepository()

        val result = repository.getChannelsByCategory(7L, 10L).first()

        assertThat(result).hasSize(1)
        assertThat(result.first().number).isEqualTo(42)
        assertThat(result.first().numberVisible).isFalse()
        assertThat(result.first().displayNumber).isNull()
    }

    @Test
    fun `getChannelsWithoutErrors keeps provider number order when numbering is hidden`() = runTest {
        // #410: hidden numbering used to zero every number, so this sort fell back to names.
        whenever(channelDao.getByCategoryWithoutErrors(7L, 10L)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(id = 1L, streamId = 101L, name = "Zulu", categoryId = 10L, streamUrl = "https://stream/1", number = 1, providerId = 7L),
                    ChannelBrowseEntity(id = 2L, streamId = 102L, name = "Mike", categoryId = 10L, streamUrl = "https://stream/2", number = 2, providerId = 7L),
                    ChannelBrowseEntity(id = 3L, streamId = 103L, name = "Alpha", categoryId = 10L, streamUrl = "https://stream/3", number = 3, providerId = 7L)
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.HIDDEN))

        val result = createRepository().getChannelsWithoutErrors(7L, 10L).first()

        assertThat(result.map { it.name }).containsExactly("Zulu", "Mike", "Alpha").inOrder()
        assertThat(result.map { it.displayNumber }).containsExactly(null, null, null)
    }

    @Test
    fun `preferring healthy reads one query and falls back to every channel when all fail`() = runTest {
        fun row(id: Long, name: String, errors: Int) = ChannelBrowseEntity(
            id = id, streamId = 100L + id, name = name, categoryId = 10L, streamUrl = "https://stream/$id",
            number = id.toInt(), providerId = 7L, errorCount = errors
        )
        val rows = MutableStateFlow(listOf(row(1L, "Good", 0), row(2L, "Bad", 3)))
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(rows)
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        val result = createRepository().getChannelsPreferringHealthy(7L, 10L)

        assertThat(result.first().map { it.name }).containsExactly("Good")

        rows.value = listOf(row(2L, "Bad", 3))
        assertThat(result.first().map { it.name }).containsExactly("Bad")
        verify(channelDao, never()).getByCategoryWithoutErrors(any(), any())
    }

    @Test
    fun `unnumbered channels keep their playlist position instead of sorting by name`() = runTest {
        whenever(channelDao.getByCategoryWithoutErrors(7L, 10L)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(id = 2L, streamId = 102L, name = "Zulu", categoryId = 10L, streamUrl = "https://stream/2", sortOrder = 1, providerId = 7L),
                    ChannelBrowseEntity(id = 1L, streamId = 101L, name = "Alpha", categoryId = 10L, streamUrl = "https://stream/1", sortOrder = 2, providerId = 7L)
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val result = createRepository().getChannelsWithoutErrors(7L, 10L).first()

        assertThat(result.map { it.name }).containsExactly("Zulu", "Alpha").inOrder()
    }

    @Test
    fun `the player order is the list order when only some channels have numbers`() = runTest {
        fun row(id: Long, name: String, number: Int) = ChannelBrowseEntity(
            id = id, streamId = 100L + id, name = name, categoryId = 10L, streamUrl = "https://stream/$id",
            number = number, sortOrder = id.toInt(), providerId = 7L
        )
        // As the query returns them: unnumbered first, in playlist order.
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(
            flowOf(listOf(row(1L, "Charlie", 0), row(2L, "Alpha", 0), row(3L, "Bravo", 5)))
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.PROVIDER))
        val repository = createRepository()

        val listed = repository.getChannelsByCategory(7L, 10L).first().map { it.name }

        assertThat(listed).containsExactly("Charlie", "Alpha", "Bravo").inOrder()
        assertThat(repository.getChannelsByNumber(7L, 10L).first().map { it.name })
            .containsExactlyElementsIn(listed).inOrder()
    }

    @Test
    fun `unlocked presentation retains original category protection on variants`() = runTest {

        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(flowOf(listOf(
            ChannelBrowseEntity(id = 1L, streamId = 101L, name = "News", categoryId = 10L,
                streamUrl = "https://stream", providerId = 7L, isAdult = true, isUserProtected = true)
        )))
        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(1))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(setOf(10L)))

        val channel = createRepository().getChannelsByCategory(7L, 10L).first().single()

        assertThat(channel.isAdult).isFalse()
        assertThat(channel.isUserProtected).isFalse()
        assertThat(channel.variants).hasSize(1)
        assertThat(channel.variants.single().categoryId).isEqualTo(10L)
        assertThat(channel.variants.single().isAdult).isTrue()
        assertThat(channel.variants.single().isUserProtected).isTrue()
    }

    @Test
    fun `getChannelsByCategory filters hash wrapped provider headers`() = runTest {
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 1L,
                        streamId = 101L,
                        name = "#### GENERAL HD/4K ####",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/header",
                        number = 1,
                        providerId = 7L
                    ),
                    ChannelBrowseEntity(
                        id = 2L,
                        streamId = 102L,
                        name = "News One HD",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/news-one",
                        number = 2,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()

        val result = repository.getChannelsByCategory(7L, 10L).first()

        assertThat(result.map { it.name }).containsExactly("News One")
    }

    @Test
    fun `getChannelsByCategoryPage reports raw row count before filtering headers and hidden channels`() = runTest {
        whenever(channelDao.getByCategoryBrowsePage(7L, 10L, 3)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 1L,
                        streamId = 101L,
                        name = "#### GENERAL HD/4K ####",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/header",
                        number = 1,
                        providerId = 7L
                    ),
                    ChannelBrowseEntity(
                        id = 2L,
                        streamId = 102L,
                        name = "News One HD",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/news-one",
                        number = 2,
                        providerId = 7L
                    ),
                    ChannelBrowseEntity(
                        id = 3L,
                        streamId = 103L,
                        name = "News Two HD",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/news-two",
                        number = 3,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(flowOf(setOf(3L)))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val page = createRepository().getChannelsByCategoryPage(7L, 10L, 3).first()

        assertThat(page.channels.map { it.name }).containsExactly("News One")
        assertThat(page.rawRowCount).isEqualTo(3)
        assertThat(page.hasMoreAfter(3)).isTrue()
    }

    @Test
    fun `getChannelsByCategory keeps hash wrapped provider headers when setting disabled`() = runTest {
        whenever(preferencesRepository.hideDecorativeLiveRows).thenReturn(flowOf(false))
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 1L,
                        streamId = 101L,
                        name = "#### GENERAL HD/4K ####",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/header",
                        number = 1,
                        providerId = 7L
                    ),
                    ChannelBrowseEntity(
                        id = 2L,
                        streamId = 102L,
                        name = "News One HD",
                        categoryId = 10L,
                        categoryName = "News",
                        streamUrl = "https://stream/news-one",
                        number = 2,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()

        val result = repository.getChannelsByCategory(7L, 10L).first()

        assertThat(result.map { it.name }).containsExactly("#### GENERAL ####", "News One")
    }

    @Test
    fun `getChannelCount uses raw count when decorative rows are visible`() = runTest {
        whenever(preferencesRepository.hideDecorativeLiveRows).thenReturn(flowOf(false))
        whenever(channelDao.getRawCount(7L)).thenReturn(flowOf(12))

        val repository = createRepository()

        val result = repository.getChannelCount(7L).first()

        assertThat(result).isEqualTo(12)
        verify(channelDao).getRawCount(7L)
        verify(channelDao, never()).getCount(7L)
    }

    @Test
    fun `offset pages keep group numbering relative to full list`() = runTest {
        whenever(channelDao.getByProviderWithoutErrorsBrowsePageOffset(7L, 60, 60)).thenReturn(
            listOf(
                ChannelBrowseEntity(
                    id = 61L,
                    streamId = 161L,
                    name = "Sixty One",
                    streamUrl = "https://stream/61",
                    number = 1,
                    providerId = 7L
                ),
                ChannelBrowseEntity(
                    id = 62L,
                    streamId = 162L,
                    name = "Sixty Two",
                    streamUrl = "https://stream/62",
                    number = 2,
                    providerId = 7L
                )
            )
        )
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.GROUP))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        val repository = createRepository()

        val result = repository.getChannelsWithoutErrorsPageOffset(
            providerId = 7L,
            categoryId = com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID,
            limit = 60,
            offset = 60
        )

        assertThat(result.map { it.number }).containsExactly(61, 62).inOrder()
    }

    @Test
    fun `getChannel applies epg only logo policy for raw channel lookup`() = runTest {
        whenever(channelDao.getBrowseById(99L)).thenReturn(
            ChannelBrowseEntity(
                id = 99L,
                streamId = 199L,
                name = "News One",
                logoUrl = "https://supplier.example/logo.png",
                streamUrl = "https://stream/news",
                number = 9,
                providerId = 7L,
                channelLogoSourcePolicy = ChannelLogoSourcePolicy.EPG_ONLY,
                epgIconUrl = "https://epg.example/icon.png"
            )
        )

        val repository = createRepository()

        val result = repository.getChannel(99L)

        assertThat(result?.logoUrl).isEqualTo("https://epg.example/icon.png")
    }

    @Test
    fun `getChannel leaves out the guide icon when the guide setting ignores added sources`() = runTest {
        whenever(channelDao.getBrowseById(99L)).thenReturn(
            ChannelBrowseEntity(
                id = 99L,
                streamId = 199L,
                name = "News One",
                logoUrl = "https://supplier.example/logo.png",
                streamUrl = "https://stream/news",
                providerId = 7L,
                guideSourcePolicy = GuideSourcePolicy.PROVIDER_ONLY,
                channelLogoSourcePolicy = ChannelLogoSourcePolicy.EPG_PREFERRED,
                epgIconUrl = "https://epg.example/icon.png"
            )
        )

        val result = createRepository().getChannel(99L)

        assertThat(result?.logoUrl).isEqualTo("https://supplier.example/logo.png")
    }

    @Test
    fun `catalog presentation reads absent portal config once for many raw channels`() = runTest {
        whenever(preferencesRepository.liveChannelGroupingMode)
            .thenReturn(flowOf(LiveChannelGroupingMode.RAW_VARIANTS))
        assertSinglePortalLookupForCatalog()
    }

    @Test
    fun `catalog presentation reads absent portal config once for many grouped channels`() = runTest {
        assertSinglePortalLookupForCatalog()
    }

    private suspend fun assertSinglePortalLookupForCatalog() {
        whenever(channelDao.getByProvider(7L)).thenReturn(flowOf((1L..100L).map { id ->
            ChannelBrowseEntity(
                id = id,
                streamId = id,
                name = "Channel $id",
                logicalGroupId = "group-$id",
                streamUrl = "https://stream/$id",
                providerId = 7L,
            )
        }))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))

        assertThat(createRepository().getChannels(7L).first()).hasSize(100)

        verify(providerSnapshotDao, times(1)).getConfigSync(7L)
    }

    @Test
    fun `getChannels resolves stored bare stalker logos using current portal config`() = runTest {
        whenever(channelDao.getByProvider(7L)).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 536L,
                        streamId = 536L,
                        name = "News One",
                        logoUrl = "536.png",
                        streamUrl = "https://stream/536",
                        number = 1,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(providerSnapshotDao.getConfigSync(7L)).thenReturn(
            ProviderConfigEntity(
                providerId = 7L,
                type = ProviderType.STALKER_PORTAL,
                schemaVersion = 1,
                configurationGeneration = 1L,
                identityKey = "stalker-7",
                encryptedConfigJson = "{}",
                updatedAt = 1L
            )
        )
        whenever(providerConfigurationCodec.decode(ProviderType.STALKER_PORTAL, "{}"))
            .thenReturn(
                StalkerConfig(
                    portalUrl = "http://portal.example/stalker_portal/server/load.php",
                    device = StalkerDeviceIdentity(macAddress = "00:1A:79:12:34:56")
                )
            )

        val result = createRepository().getChannels(7L).first()

        assertThat(result.single().logoUrl)
            .isEqualTo("http://portal.example/stalker_portal/misc/logos/120/536.png")
    }

    @Test
    fun `getChannelsByIds resolves mixed provider stalker logos against each provider`() = runTest {
        whenever(preferencesRepository.liveChannelGroupingMode)
            .thenReturn(flowOf(LiveChannelGroupingMode.RAW_VARIANTS))
        whenever(channelDao.getByIds(listOf(101L, 202L))).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 101L,
                        streamId = 101L,
                        name = "Provider One Channel",
                        logoUrl = "101.png",
                        streamUrl = "https://stream/101",
                        number = 1,
                        providerId = 1L
                    ),
                    ChannelBrowseEntity(
                        id = 202L,
                        streamId = 202L,
                        name = "Provider Two Channel",
                        logoUrl = "202.png",
                        streamUrl = "https://stream/202",
                        number = 1,
                        providerId = 2L
                    )
                )
            )
        )
        whenever(providerSnapshotDao.getConfigSync(1L)).thenReturn(
            ProviderConfigEntity(
                providerId = 1L,
                type = ProviderType.STALKER_PORTAL,
                schemaVersion = 1,
                configurationGeneration = 1L,
                identityKey = "stalker-1",
                encryptedConfigJson = "one",
                updatedAt = 1L
            )
        )
        whenever(providerSnapshotDao.getConfigSync(2L)).thenReturn(
            ProviderConfigEntity(
                providerId = 2L,
                type = ProviderType.STALKER_PORTAL,
                schemaVersion = 1,
                configurationGeneration = 1L,
                identityKey = "stalker-2",
                encryptedConfigJson = "two",
                updatedAt = 1L
            )
        )
        whenever(providerConfigurationCodec.decode(ProviderType.STALKER_PORTAL, "one"))
            .thenReturn(
                StalkerConfig(
                    portalUrl = "http://one.example/stalker_portal/server/load.php",
                    device = StalkerDeviceIdentity(macAddress = "00:1A:79:12:34:01")
                )
            )
        whenever(providerConfigurationCodec.decode(ProviderType.STALKER_PORTAL, "two"))
            .thenReturn(
                StalkerConfig(
                    portalUrl = "http://two.example/stalker_portal/server/load.php",
                    device = StalkerDeviceIdentity(macAddress = "00:1A:79:12:34:02")
                )
            )

        val result = createRepository().getChannelsByIds(listOf(101L, 202L)).first()

        assertThat(result.map { it.logoUrl }).containsExactly(
            "http://one.example/stalker_portal/misc/logos/120/101.png",
            "http://two.example/stalker_portal/misc/logos/120/202.png"
        ).inOrder()
    }

    @Test
    fun `getChannelsByIds splits more than 999 ids into chunks and keeps requested order`() = runTest {
        whenever(preferencesRepository.liveChannelGroupingMode)
            .thenReturn(flowOf(LiveChannelGroupingMode.RAW_VARIANTS))
        val ids = (1L..2500L).toList()
        val requested = ids.reversed()
        val queriedChunks = mutableListOf<List<Long>>()
        whenever(channelDao.getByIds(org.mockito.kotlin.any())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val chunk = invocation.arguments[0] as List<Long>
            queriedChunks += chunk
            flowOf(
                chunk.map { id ->
                    ChannelBrowseEntity(
                        id = id,
                        streamId = id,
                        name = "Channel $id",
                        streamUrl = "https://stream/$id",
                        number = 1,
                        providerId = 1L
                    )
                }
            )
        }

        val result = createRepository().getChannelsByIds(requested).first()

        assertThat(queriedChunks).isNotEmpty()
        assertThat(queriedChunks.all { it.size <= 999 }).isTrue()
        assertThat(queriedChunks.size).isAtLeast(3)
        assertThat(queriedChunks.flatten()).containsExactlyElementsIn(ids)
        assertThat(result.map { it.id }).containsExactlyElementsIn(requested).inOrder()
    }

    @Test
    fun `getChannelsByIds with 2000 favorites chunks both id and logical group queries to 900 or fewer`() = runTest {
        val ids = (1L..2000L).toList()
        val idChunks = mutableListOf<List<Long>>()
        val groupChunks = mutableListOf<List<String>>()
        fun entity(id: Long) = ChannelBrowseEntity(
            id = id,
            streamId = id,
            name = "Channel $id",
            streamUrl = "https://stream/$id",
            number = id.toInt(),
            providerId = 1L,
            logicalGroupId = "group-$id"
        )
        whenever(channelDao.getByIds(any())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val chunk = invocation.arguments[0] as List<Long>
            idChunks += chunk
            flowOf(chunk.map(::entity))
        }
        whenever(channelDao.getByLogicalGroupIds(any())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val chunk = invocation.arguments[0] as List<String>
            groupChunks += chunk
            flowOf(chunk.map { entity(it.removePrefix("group-").toLong()) })
        }

        val result = createRepository().getChannelsByIds(ids).first()

        assertThat(idChunks.map { it.size }).containsExactly(900, 900, 200).inOrder()
        assertThat(groupChunks.map { it.size }).containsExactly(900, 900, 200).inOrder()
        assertThat(idChunks.flatten()).containsExactlyElementsIn(ids)
        assertThat(result.map { it.id }).containsExactlyElementsIn(ids).inOrder()
    }

    @Test
    fun `getChannelsByIds leaves hidden channels out unless they are asked for`() = runTest {
        whenever(preferencesRepository.liveChannelGroupingMode).thenReturn(
            flowOf(LiveChannelGroupingMode.RAW_VARIANTS)
        )
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(flowOf(setOf(2L)))
        whenever(channelDao.getByIds(listOf(1L, 2L))).thenReturn(
            flowOf(
                listOf(1L, 2L).map { id ->
                    ChannelBrowseEntity(
                        id = id,
                        streamId = id,
                        name = "Channel $id",
                        streamUrl = "https://stream/$id",
                        number = id.toInt(),
                        providerId = 7L
                    )
                }
            )
        )

        val listed = createRepository().getChannelsByIds(listOf(1L, 2L)).first()
        val managed = createRepository().getChannelsByIds(listOf(1L, 2L), includeHidden = true).first()

        assertThat(listed.map { it.id }).containsExactly(1L)
        assertThat(managed.map { it.id }).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `getChannelsByIds with empty ids does not query`() = runTest {
        val result = createRepository().getChannelsByIds(emptyList()).first()

        assertThat(result).isEmpty()
        org.mockito.kotlin.verify(channelDao, org.mockito.kotlin.never()).getByIds(org.mockito.kotlin.any())
    }

    @Test
    fun `presented channels expose whether the catch-up fallback is configured`() = runTest {
        whenever(preferencesRepository.liveChannelGroupingMode).thenReturn(
            flowOf(LiveChannelGroupingMode.RAW_VARIANTS)
        )
        whenever(preferencesRepository.m3uCatchUpQueryFormat).thenReturn(flowOf(""))
        whenever(channelDao.getByIds(listOf(42L))).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 42L,
                        streamId = 42L,
                        name = "Fallback Channel",
                        streamUrl = "https://stream/42.ts",
                        number = 1,
                        catchUpSupported = true,
                        catchUpType = "append",
                        providerId = 7L
                    )
                )
            )
        )

        val result = createRepository().getChannelsByIds(listOf(42L)).first()

        assertThat(result.single().catchUpFallbackAvailable).isFalse()
    }

    @Test
    fun `getChannel reads updated stalker portal config after an edit`() = runTest {
        whenever(channelDao.getBrowseById(536L)).thenReturn(
            ChannelBrowseEntity(
                id = 536L,
                streamId = 536L,
                name = "News One",
                logoUrl = "536.png",
                streamUrl = "https://stream/536",
                number = 1,
                providerId = 7L
            )
        )
        whenever(providerSnapshotDao.getConfigSync(7L))
            .thenReturn(
                ProviderConfigEntity(
                    providerId = 7L,
                    type = ProviderType.STALKER_PORTAL,
                    schemaVersion = 1,
                    configurationGeneration = 1L,
                    identityKey = "stalker-7",
                    encryptedConfigJson = "old",
                    updatedAt = 1L
                ),
                ProviderConfigEntity(
                    providerId = 7L,
                    type = ProviderType.STALKER_PORTAL,
                    schemaVersion = 1,
                    configurationGeneration = 2L,
                    identityKey = "stalker-7",
                    encryptedConfigJson = "new",
                    updatedAt = 2L
                )
            )
        whenever(providerConfigurationCodec.decode(ProviderType.STALKER_PORTAL, "old"))
            .thenReturn(
                StalkerConfig(
                    portalUrl = "http://old.example/stalker_portal/server/load.php",
                    device = StalkerDeviceIdentity(macAddress = "00:1A:79:12:34:56")
                )
            )
        whenever(providerConfigurationCodec.decode(ProviderType.STALKER_PORTAL, "new"))
            .thenReturn(
                StalkerConfig(
                    portalUrl = "http://new.example/stalker_portal/server/load.php",
                    device = StalkerDeviceIdentity(macAddress = "00:1A:79:12:34:56")
                )
            )

        val repository = createRepository()

        assertThat(repository.getChannel(536L)?.logoUrl)
            .isEqualTo("http://old.example/stalker_portal/misc/logos/120/536.png")
        assertThat(repository.getChannel(536L)?.logoUrl)
            .isEqualTo("http://new.example/stalker_portal/misc/logos/120/536.png")
    }

    @Test
    fun `searchChannels falls back to paged browse rows when fts query throws`() = runTest {
        whenever(channelDao.search(eq(7L), any(), any())).thenReturn(
            flow { throw SQLiteException("malformed MATCH expression") }
        )
        whenever(channelDao.getSearchCandidatesByProviderAfter(eq(7L), any(), any())).thenReturn(
            listOf(com.streamvault.data.local.dao.ChannelSearchCandidate(id = 99L, name = "News One"))
        )
        whenever(channelDao.getBrowseByIds(eq(7L), any())).thenReturn(
            listOf(
                ChannelBrowseEntity(
                    id = 99L,
                    streamId = 199L,
                    name = "News One",
                    streamUrl = "https://stream/news",
                    number = 9,
                    providerId = 7L
                )
            )
        )
        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(ChannelNumberingMode.PROVIDER))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(favoriteDao.getAllByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))

        val repository = createRepository()

        val result = repository.searchChannels(7L, "news").first()

        assertThat(result.map { it.name }).containsExactly("News One")
    }

    @Test
    fun `searchChannels matches a name FTS cannot express as written`() = runTest {
        whenever(channelDao.searchByName(eq(7L), anyOrNull(), eq("C+"), eq("C+%"), eq("%C+%"), any())).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 101L,
                        streamId = 201L,
                        name = "C+ Action",
                        streamUrl = "https://stream/c-action",
                        number = 11,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(favoriteDao.getAllByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))

        val result = createRepository().searchChannels(7L, "C+").first()

        assertThat(result.map { it.id }).containsExactly(101L)
        // The list shows "C + Action"; filtering it again by the typed text must keep it.
        assertThat(SearchableList.ofNames(result, Channel::searchNames).filter("C+")).isEqualTo(result)
    }

    @Test
    fun `searchChannels does not run like fallback when fts returns rows`() = runTest {
        whenever(channelDao.search(eq(7L), any(), any())).thenReturn(
            flowOf(
                listOf(
                    ChannelBrowseEntity(
                        id = 100L,
                        streamId = 200L,
                        name = "News Fast",
                        streamUrl = "https://stream/news-fast",
                        number = 10,
                        providerId = 7L
                    )
                )
            )
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(favoriteDao.getAllByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))

        val repository = createRepository()

        val result = repository.searchChannels(7L, "news").first()

        assertThat(result.map { it.name }).containsExactly("News Fast")
        verify(channelDao, never()).searchFallback(eq(7L), any(), any())
    }

    @Test
    fun `observed quality rebuilds a grouped list only when it can change the result`() = runBlocking<Unit> {
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(MutableStateFlow(twoVariantsOfOneChannel()))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        val observations = MutableStateFlow(mapOf(1L to observed(2, 100L), 2L to observed(1, 50L)))
        whenever(preferencesRepository.liveVariantObservations).thenReturn(observations)
        val repository = createRepository()
        val lists = repository.getChannelsByCategory(7L, 10L).produceIn(this)
        val before = withTimeout(5_000) { lists.receive() }
        assertThat(before.single().selectedVariantId).isEqualTo(1L)

        // Only a newer time: nothing to rebuild, and a fresh build agrees with the list held.
        observations.value = mapOf(1L to observed(2, 200L), 2L to observed(1, 50L))
        delay(300)
        assertThat(repository.getChannelsByCategory(7L, 10L).first().map(::withoutObservations))
            .isEqualTo(before.map(::withoutObservations))

        observations.value = mapOf(1L to observed(2, 200L), 2L to observed(5, 300L))
        val after = withTimeout(5_000) { lists.receive() }
        assertThat(after.single().selectedVariantId).isEqualTo(2L)
        lists.cancel()
    }

    @Test
    fun `observed quality never rebuilds an ungrouped list`() = runBlocking<Unit> {
        whenever(preferencesRepository.liveChannelGroupingMode)
            .thenReturn(flowOf(LiveChannelGroupingMode.RAW_VARIANTS))
        whenever(channelDao.getByCategory(7L, 10L)).thenReturn(MutableStateFlow(twoVariantsOfOneChannel()))
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        val observations = MutableStateFlow(emptyMap<Long, LiveChannelObservedQuality>())
        val hidden = MutableStateFlow(emptySet<Long>())
        whenever(preferencesRepository.liveVariantObservations).thenReturn(observations)
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(hidden)
        val lists = createRepository().getChannelsByCategory(7L, 10L).produceIn(this)
        assertThat(withTimeout(5_000) { lists.receive() }).hasSize(2)

        observations.value = mapOf(1L to observed(1, 100L))
        delay(300)
        hidden.value = setOf(2L)

        assertThat(withTimeout(5_000) { lists.receive() }).hasSize(1)
        lists.cancel()
    }

    @Test
    fun `picker entries and picked channels match the full list`() = runTest {
        // A two-variant group, a locked and an adult row, a hidden row, a heading row and a lone row.
        val rows = listOf(
            pickerChannel(1L, "Action HD", group = "7_action"),
            pickerChannel(2L, "Action 4K", group = "7_action"),
            pickerChannel(3L, "Kids [FHD]", categoryId = 11L, isUserProtected = true),
            pickerChannel(4L, "Late Night", isAdult = true),
            pickerChannel(5L, "Hidden"),
            pickerChannel(6L, "##### NEWS #####"),
            pickerChannel(7L, "UK: News HEVC")
        )
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(flowOf(setOf(5L)))
        whenever(channelDao.getByProvider(7L)).thenReturn(flowOf(rows))
        whenever(channelDao.getPickerRows(7L)).thenReturn(rows.map(::pickerRow))
        whenever(channelDao.observePickerRows(7L)).thenReturn(flowOf(rows.map(::pickerRow)))
        whenever(channelDao.getBrowseByIds(eq(7L), any())).thenAnswer { invocation ->
            val ids = invocation.getArgument<List<Long>>(1)
            rows.filter { it.id in ids }.reversed()
        }

        for (level in listOf(1, 3)) {
            for (grouping in LiveChannelGroupingMode.entries) {
                for (label in GroupedChannelLabelMode.entries) {
                    for (numbering in ChannelNumberingMode.entries) {
                        for (unlocked in listOf(emptySet(), setOf(11L))) {
                            whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(level))
                            whenever(preferencesRepository.liveChannelGroupingMode).thenReturn(flowOf(grouping))
                            whenever(preferencesRepository.groupedChannelLabelMode).thenReturn(flowOf(label))
                            whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(numbering))
                            whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(unlocked))
                            val repository = createRepository()

                            val full = repository.getChannels(7L).first()
                            val entries = repository.getChannelPickerEntries(7L, ChannelRepository.ALL_CHANNELS_ID)
                            val picked = entries.map { repository.getPickedChannel(it) }

                            assertThat(picked).containsExactlyElementsIn(full).inOrder()
                            assertThat(repository.observeChannelPickerEntries(7L).first())
                                .containsExactlyElementsIn(entries).inOrder()
                            assertThat(repository.getPickedChannels(entries).values)
                                .containsExactlyElementsIn(full)
                            // Sports matches guide programmes and names on these.
                            assertThat(entries.map { listOf(it.canonicalName, it.groupTitle, it.streamUrl, it.epgChannelId, it.streamId, it.number) })
                                .containsExactlyElementsIn(
                                    full.map { listOf(it.canonicalName, it.groupTitle, it.streamUrl, it.epgChannelId, it.streamId, it.number) }
                                ).inOrder()
                            assertThat(entries.map { listOf(it.id, it.name, it.categoryId, it.isAdult, it.isUserProtected) })
                                .containsExactlyElementsIn(
                                    full.map { listOf(it.id, it.name, it.categoryId, it.isAdult, it.isUserProtected) }
                                ).inOrder()
                            for (query in listOf("action", "4k", "uk:", "kids", "hidden")) {
                                assertThat(SearchableList.ofNames(entries, ChannelPickerEntry::searchNames).filter(query).map { it.id })
                                    .isEqualTo(SearchableList.ofNames(full, Channel::searchNames).filter(query).map { it.id })
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `picker entries follow the table and the hidden channels`() = runBlocking<Unit> {
        val rows = MutableStateFlow(listOf(pickerRow(pickerChannel(1L, "News")), pickerRow(pickerChannel(2L, "Sport"))))
        val hidden = MutableStateFlow(emptySet<Long>())
        whenever(channelDao.observePickerRows(7L)).thenReturn(rows)
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(hidden)
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        val lists = createRepository().observeChannelPickerEntries(7L).produceIn(this)
        assertThat(withTimeout(5_000) { lists.receive() }.map { it.id }).containsExactly(1L, 2L).inOrder()

        rows.value = rows.value + pickerRow(pickerChannel(3L, "Movies"))
        assertThat(withTimeout(5_000) { lists.receive() }.map { it.id }).containsExactly(1L, 2L, 3L).inOrder()

        hidden.value = setOf(2L)
        assertThat(withTimeout(5_000) { lists.receive() }.map { it.id }).containsExactly(1L, 3L).inOrder()
        lists.cancel()
    }

    @Test
    fun `a larger page reuses unchanged rows and matches a fresh build`() = runTest {
        val rows = listOf(
            pickerChannel(1L, "Action HD", group = "7_action"),
            pickerChannel(2L, "News"),
            pickerChannel(3L, "Sport"),
            pickerChannel(4L, "Action 4K", group = "7_action")
        )
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        val repository = createRepository()
        suspend fun page(source: ChannelRepositoryImpl, table: List<ChannelBrowseEntity>, limit: Int): List<Channel> {
            whenever(channelDao.getByProviderBrowsePage(7L, limit)).thenReturn(flowOf(table.take(limit)))
            return source.getChannelsByCategoryPage(7L, ChannelRepository.ALL_CHANNELS_ID, limit).first().channels
        }

        val first = page(repository, rows, 3)
        val second = page(repository, rows, 4)

        assertThat(second).isEqualTo(page(createRepository(), rows, 4))
        assertThat(second[1]).isSameInstanceAs(first[1])
        assertThat(second[2]).isSameInstanceAs(first[2])
        // The group gained a variant from the new page, so its row was built again.
        assertThat(second[0].variants).hasSize(2)

        // A sync renamed and locked one row, removed one and added one at the top.
        val changed = listOf(
            pickerChannel(5L, "New"),
            rows[0],
            rows[1].copy(name = "World News", isUserProtected = true),
            rows[3]
        )
        val third = page(repository, changed, 4)
        assertThat(third).isEqualTo(page(createRepository(), changed, 4))
        assertThat(third.map { it.name }).containsExactly("New", second[0].name, "World News").inOrder()

        // Hiding, then a preferred variant and another label mode.
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(flowOf(setOf(5L)))
        whenever(preferencesRepository.liveVariantSelections).thenReturn(flowOf(mapOf("7|7_action" to 1L)))
        assertThat(page(repository, changed, 4)).isEqualTo(page(createRepository(), changed, 4))
        whenever(preferencesRepository.groupedChannelLabelMode)
            .thenReturn(flowOf(GroupedChannelLabelMode.ORIGINAL_PROVIDER_LABEL))
        val relabelled = page(repository, changed, 4)
        assertThat(relabelled).isEqualTo(page(createRepository(), changed, 4))
        assertThat(relabelled.first().name).isEqualTo("Action HD")
    }

    @Test
    fun `adjacent channel query steps through the same list as the full one`() = runTest {
        // Grouped rows far apart, equal numbers, a locked, an adult, a hidden and a heading row.
        val rows = listOf(
            pickerChannel(1L, "Action HD", group = "7_action"),
            pickerChannel(2L, "News").copy(number = 20),
            pickerChannel(3L, "Kids", categoryId = 11L, isUserProtected = true).copy(number = 20),
            pickerChannel(4L, "Late Night", isAdult = true),
            pickerChannel(5L, "Hidden"),
            pickerChannel(6L, "##### NEWS #####"),
            pickerChannel(7L, "Sport"),
            pickerChannel(8L, "Action 4K", group = "7_action")
        )
        val order = compareBy<ChannelBrowseEntity>({ it.number }, { it.sortOrder }, { it.id })
        fun keyset(arguments: Array<Any?>, after: Boolean): List<ChannelBrowseEntity> {
            val key = pickerChannel(arguments[3] as Long, "").copy(number = arguments[1] as Int, sortOrder = arguments[2] as Int)
            val found = rows.filter { if (after) order.compare(it, key) > 0 else order.compare(it, key) < 0 }
            // A page of two, so that stepping also crosses pages.
            return found.sortedWith(if (after) order else order.reversed()).take(2)
        }
        whenever(channelDao.getByProvider(7L)).thenReturn(flowOf(rows))
        whenever(channelDao.getByProviderBrowseAfter(any(), any(), any(), any(), any()))
            .thenAnswer { keyset(it.arguments, after = true) }
        whenever(channelDao.getByProviderBrowseBefore(any(), any(), any(), any(), any()))
            .thenAnswer { keyset(it.arguments, after = false) }
        whenever(channelDao.getBrowseById(any())).thenAnswer { invocation ->
            rows.firstOrNull { it.id == invocation.getArgument<Long>(0) }
        }
        whenever(channelDao.getByLogicalGroupId(7L, "7_action")).thenReturn(rows.filter { it.logicalGroupId == "7_action" })
        whenever(preferencesRepository.getHiddenChannelIds(7L)).thenReturn(flowOf(setOf(5L)))

        for (level in listOf(1, 3)) {
            for (grouping in LiveChannelGroupingMode.entries) {
                for (numbering in ChannelNumberingMode.entries) {
                    for (unlocked in listOf(emptySet(), setOf(11L))) {
                        whenever(preferencesRepository.parentalControlLevel).thenReturn(flowOf(level))
                        whenever(preferencesRepository.liveChannelGroupingMode).thenReturn(flowOf(grouping))
                        whenever(preferencesRepository.liveChannelNumberingMode).thenReturn(flowOf(numbering))
                        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(unlocked))
                        val repository = createRepository()
                        val full = repository.getChannelsByNumber(7L, ChannelRepository.ALL_CHANNELS_ID).first()
                            .map { if (numbering == ChannelNumberingMode.GROUP) it.copy(number = 0) else it }
                        // What CH+/CH- pass over in the player, and every other channel locked.
                        val skips = listOf<(Channel) -> Boolean>(
                            { false },
                            { it.isAdult || it.isUserProtected },
                            { true }
                        )
                        full.forEachIndexed { index, channel ->
                            for (skip in skips) {
                                for (direction in listOf(1, -1)) {
                                    val expected = (1..full.size)
                                        .map { full[Math.floorMod(index + direction * it, full.size)] }
                                        .firstOrNull { it.id == channel.id || !skip(it) }
                                    assertThat(repository.getAdjacentChannel(7L, channel.id, direction, skip))
                                        .isEqualTo(expected)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun pickerChannel(
        id: Long,
        name: String,
        group: String = "",
        categoryId: Long = 10L,
        isAdult: Boolean = false,
        isUserProtected: Boolean = false
    ) = ChannelBrowseEntity(
        id = id,
        name = name,
        providerId = 7L,
        categoryId = categoryId,
        number = id.toInt() * 10,
        streamUrl = "https://example.test/$id.m3u8",
        logicalGroupId = group,
        isAdult = isAdult,
        isUserProtected = isUserProtected,
        groupTitle = "Group $id",
        epgChannelId = "epg.$id",
        streamId = 100L + id
    )

    private fun pickerRow(channel: ChannelBrowseEntity) = ChannelPickerRow(
        id = channel.id,
        name = channel.name,
        streamUrl = channel.streamUrl,
        categoryId = channel.categoryId,
        number = channel.number,
        sortOrder = channel.sortOrder,
        providerId = channel.providerId,
        isAdult = channel.isAdult,
        isUserProtected = channel.isUserProtected,
        logicalGroupId = channel.logicalGroupId,
        errorCount = channel.errorCount,
        groupTitle = channel.groupTitle,
        epgChannelId = channel.epgChannelId,
        streamId = channel.streamId
    )

    private fun twoVariantsOfOneChannel() = listOf(1L, 2L).map { id ->
        ChannelBrowseEntity(id = id, streamId = 100L + id, name = "News", categoryId = 10L,
            streamUrl = "https://stream/$id", number = id.toInt(), providerId = 7L, logicalGroupId = "7_news")
    }

    private fun observed(successCount: Int, at: Long) =
        LiveChannelObservedQuality(lastObservedHeight = 720, successCount = successCount, lastSuccessfulAt = at)

    private fun withoutObservations(channel: Channel) =
        channel.copy(variants = channel.variants.map { it.copy(observedQuality = LiveChannelObservedQuality()) })

    @Test
    fun `searchChannels reads further only when something is hidden`() = runTest {
        whenever(channelDao.search(eq(7L), any(), any())).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getSearchCandidatesByProviderAfter(eq(7L), any(), any())).thenReturn(emptyList())
        whenever(parentalControlManager.unlockedCategoriesForProvider(7L)).thenReturn(flowOf(emptySet()))
        whenever(favoriteDao.getGlobalByType(7L, ContentType.LIVE.name)).thenReturn(flowOf(emptyList()))

        createRepository().searchChannels(7L, "news").first()
        verify(channelDao).search(eq(7L), any(), eq(500))

        whenever(preferencesRepository.getHiddenCategoryIds(7L, ContentType.LIVE)).thenReturn(flowOf(setOf(10L)))
        createRepository().searchChannels(7L, "news").first()
        verify(channelDao).search(eq(7L), any(), eq(5_000))
    }

    private fun createRepository() = ChannelRepositoryImpl(
        channelDao = channelDao,
        categoryDao = categoryDao,
        favoriteDao = favoriteDao,
        categoryFlowCache = categoryFlowCache,
        preferencesRepository = preferencesRepository,
        parentalControlManager = parentalControlManager,
        xtreamStreamUrlResolver = xtreamStreamUrlResolver,
        providerSnapshotDao = providerSnapshotDao,
        providerConfigurationCodec = providerConfigurationCodec,
        foldedSearch = foldedSearchStillFilling()
    )

    private fun categoryEntity(
        id: Long,
        name: String,
        isUserProtected: Boolean = false
    ) = CategoryEntity(
        categoryId = id,
        name = name,
        type = ContentType.LIVE,
        providerId = 7L,
        isUserProtected = isUserProtected
    )
}
