package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.CombinedM3uProfileMemberDao
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.LiveWatchUsageRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.settings.SettingsPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** Combined "All channels" opens one channel flow per member and keeps category-major order. */
class CombinedAllChannelsTest {
    private val profileDao: CombinedM3uProfileDao = mock()
    private val memberDao: CombinedM3uProfileMemberDao = mock()
    private val channelRepository: ChannelRepository = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val providerRepository: ProviderRepository = mock()
    private val liveChannelOrders: LiveChannelOrderRepository = mock()
    private val settings: SettingsPreferences = mock()
    private val liveUsage: LiveWatchUsageRepository = mock()

    private val repository = CombinedM3uRepositoryImpl(
        profileDao = profileDao,
        memberDao = memberDao,
        channelRepository = channelRepository,
        preferencesRepository = preferencesRepository,
        providerRepository = providerRepository,
        liveChannelOrders = liveChannelOrders,
        settings = settings,
        liveUsage = liveUsage,
        transactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
        }
    )

    private fun channel(id: Long, providerId: Long, categoryId: Long, number: Int) =
        Channel(id = id, name = "C$id", providerId = providerId, categoryId = categoryId, number = number, streamId = id)

    @Test
    fun allChannels_usesOneFlowPerMember_andKeepsCategoryThenPriorityOrder() = runTest {
        // Provider 1 (Xtream, priority 0): News=10, Sports=11, Hidden=12. Provider 2 (Stalker, priority 1): Sports=20, Movies=21.
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(CombinedM3uProfileEntity(id = 7L, name = "Mix"))))
        whenever(memberDao.getForProfile(7L)).thenReturn(
            flowOf(
                listOf(
                    CombinedM3uProfileMemberWithProvider(1L, 7L, providerId = 1L, priority = 0, enabled = true, providerName = "X"),
                    CombinedM3uProfileMemberWithProvider(2L, 7L, providerId = 2L, priority = 1, enabled = true, providerName = "S")
                )
            )
        )
        whenever(channelRepository.getCategories(1L)).thenReturn(
            flowOf(
                listOf(
                    Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "All Channels"),
                    Category(id = 10L, name = "News"),
                    Category(id = 11L, name = "Sports"),
                    Category(id = 12L, name = "Hidden")
                )
            )
        )
        whenever(channelRepository.getCategories(2L)).thenReturn(
            flowOf(listOf(Category(id = 20L, name = "sports"), Category(id = 21L, name = "Movies")))
        )
        whenever(preferencesRepository.getHiddenCategoryIds(1L, ContentType.LIVE)).thenReturn(flowOf(setOf(12L)))
        whenever(preferencesRepository.getHiddenCategoryIds(2L, ContentType.LIVE)).thenReturn(flowOf(emptySet()))
        whenever(channelRepository.getChannels(1L)).thenReturn(
            flowOf(
                listOf(
                    channel(101, 1L, 11L, 1), // Sports
                    channel(102, 1L, 10L, 2), // News
                    channel(103, 1L, 12L, 3), // hidden category: excluded
                    channel(104, 1L, 11L, 4) // Sports
                )
            )
        )
        whenever(channelRepository.getChannels(2L)).thenReturn(
            flowOf(listOf(channel(201, 2L, 21L, 1), channel(202, 2L, 20L, 2)))
        )
        whenever(providerRepository.getProvider(1L)).thenReturn(
            LegacyProvider(id = 1L, name = "X", type = ProviderType.XTREAM_CODES, serverUrl = "https://x", username = "u")
        )
        whenever(providerRepository.getProvider(2L)).thenReturn(
            LegacyProvider(id = 2L, name = "S", type = ProviderType.STALKER_PORTAL, serverUrl = "https://s")
        )
        whenever(liveChannelOrders.observe(any())).thenReturn(flowOf(LiveChannelOrder(mode = LiveChannelOrderMode.PROVIDER)))
        whenever(settings.defaultLiveChannelOrder).thenReturn(flowOf(LiveChannelOrderMode.PROVIDER))
        whenever(settings.isIncognitoMode).thenReturn(flowOf(false))
        whenever(liveUsage.resetVersion).thenReturn(flowOf(0L))
        whenever(liveUsage.observe(any())).thenReturn(flowOf(emptyMap()))

        val ids = repository.getCombinedAllChannels(7L).first().map { it.id }

        // Category order: News (provider 1 first), Sports (merged with "sports"), Movies.
        assertThat(ids).containsExactly(102L, 101L, 104L, 202L, 201L).inOrder()
        verify(channelRepository, never()).getChannelsByCategory(any(), any())
    }
}
