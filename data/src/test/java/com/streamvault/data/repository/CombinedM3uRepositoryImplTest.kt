package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.CombinedM3uProfileMemberDao
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class CombinedM3uRepositoryImplTest {
    private val profileDao: CombinedM3uProfileDao = mock()
    private val memberDao: CombinedM3uProfileMemberDao = mock()
    private val providerRepository: ProviderRepository = mock()
    private var transactionsStarted = 0
    private var transactionDepth = 0
    private var insertsOutsideTransaction = 0

    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            transactionsStarted++
            transactionDepth++
            try {
                return block()
            } finally {
                transactionDepth--
            }
        }
    }

    private val repository = CombinedM3uRepositoryImpl(
        profileDao = profileDao,
        memberDao = memberDao,
        channelRepository = mock(),
        preferencesRepository = mock(),
        providerRepository = providerRepository,
        liveChannelOrders = mock(),
        settings = mock(),
        liveUsage = mock(),
        transactionRunner = transactionRunner
    )

    @Test
    fun `createProfile inserts the profile and every member inside one transaction`() = runTest {
        whenever(providerRepository.getProvider(1L)).thenReturn(LegacyProvider(id = 1L, name = "A", type = ProviderType.M3U, serverUrl = "https://a"))
        whenever(providerRepository.getProvider(2L)).thenReturn(LegacyProvider(id = 2L, name = "B", type = ProviderType.M3U, serverUrl = "https://b"))
        whenever(profileDao.insert(any())).thenAnswer {
            if (transactionDepth == 0) insertsOutsideTransaction++
            5L
        }
        whenever(memberDao.insert(any())).thenAnswer {
            if (transactionDepth == 0) insertsOutsideTransaction++
            1L
        }
        whenever(profileDao.getById(5L)).thenReturn(CombinedM3uProfileEntity(id = 5L, name = "Mix"))
        whenever(memberDao.getForProfileSync(5L)).thenReturn(emptyList())

        val result = repository.createProfile("Mix", listOf(1L, 2L))

        assertThat(result is Result.Success).isTrue()
        assertThat(transactionsStarted).isEqualTo(1)
        assertThat(insertsOutsideTransaction).isEqualTo(0)
    }

    @Test
    fun `createProfile failure while inserting members propagates out of the transaction`() = runTest {
        whenever(providerRepository.getProvider(1L)).thenReturn(LegacyProvider(id = 1L, name = "A", type = ProviderType.M3U, serverUrl = "https://a"))
        whenever(profileDao.insert(any())).thenReturn(5L)
        whenever(memberDao.insert(any<CombinedM3uProfileMemberEntity>())).thenThrow(IllegalStateException("boom"))

        val result = repository.createProfile("Mix", listOf(1L))

        // The exception leaves the transaction block, so Room rolls the profile insert back.
        assertThat(result is Result.Error).isTrue()
        assertThat(transactionsStarted).isEqualTo(1)
    }
    @Test
    fun `live source options list every provider type, then combined profiles`() = runTest {
        whenever(providerRepository.getProviders()).thenReturn(
            flowOf(
                listOf(
                    LegacyProvider(id = 1L, name = "Xtream A", type = ProviderType.XTREAM_CODES, serverUrl = "https://a"),
                    LegacyProvider(id = 2L, name = "Playlist B", type = ProviderType.M3U, serverUrl = "https://b"),
                    LegacyProvider(id = 3L, name = "Portal C", type = ProviderType.STALKER_PORTAL, serverUrl = "https://c")
                )
            )
        )
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(CombinedM3uProfileEntity(id = 9L, name = "Mix"))))
        whenever(memberDao.getForProfile(9L)).thenReturn(
            flowOf(listOf(CombinedM3uProfileMemberWithProvider(id = 1L, profileId = 9L, providerId = 2L, priority = 0, enabled = true, providerName = "Playlist B")))
        )

        val options = repository.getActiveLiveSourceOptions().first()

        assertThat(options.map { it.source }).containsExactly(
            ActiveLiveSource.ProviderSource(1L),
            ActiveLiveSource.ProviderSource(2L),
            ActiveLiveSource.ProviderSource(3L),
            ActiveLiveSource.CombinedM3uSource(9L)
        ).inOrder()
        assertThat(options.map { it.providerType }).containsExactly(
            ProviderType.XTREAM_CODES, ProviderType.M3U, ProviderType.STALKER_PORTAL, null
        ).inOrder()
        assertThat(options.all { it.isEnabled }).isTrue()
    }
}
