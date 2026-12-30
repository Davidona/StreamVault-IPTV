package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.CombinedM3uProfileMemberDao
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedSourceException
import com.streamvault.domain.model.CombinedSourceFailure
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import com.streamvault.domain.model.CombinedSourceOptions
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class CombinedM3uRepositoryImplTest {
    private val profileDao: CombinedM3uProfileDao = mock()
    private val memberDao: CombinedM3uProfileMemberDao = mock()
    private val providerRepository: ProviderRepository = mock()
    private val preferencesRepository: PreferencesRepository = mock()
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
        preferencesRepository = preferencesRepository,
        providerRepository = providerRepository,
        liveChannelOrders = mock(),
        settings = mock(),
        liveUsage = mock(),
        transactionRunner = transactionRunner
    )

    @Test
    fun `deleteProfile removes the categories hidden in that combined source`() = runTest {
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(null))

        val result = repository.deleteProfile(5L)

        assertThat(result is Result.Success).isTrue()
        val scope = CombinedVodScope.scopeId(5L)
        verify(preferencesRepository).setHiddenCategoryIds(scope, ContentType.MOVIE, emptySet())
        verify(preferencesRepository).setHiddenCategoryIds(scope, ContentType.SERIES, emptySet())
    }

    @Test
    fun `deleteProfile removes the pins and sort order of that combined source`() = runTest {
        whenever(preferencesRepository.activeLiveSource).thenReturn(flowOf(null))

        repository.deleteProfile(5L)

        val scope = CombinedVodScope.scopeId(5L)
        listOf(ContentType.MOVIE, ContentType.SERIES).forEach { type ->
            verify(preferencesRepository).setPinnedCategoryIds(scope, type, emptySet())
            verify(preferencesRepository).setCategorySortMode(scope, type, CategorySortMode.DEFAULT)
        }
    }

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

    private fun provider(id: Long, type: ProviderType) =
        LegacyProvider(id = id, name = "P$id", type = type, serverUrl = "https://p$id")

    private fun failureOf(result: Result<*>): CombinedSourceFailure? =
        ((result as? Result.Error)?.exception as? CombinedSourceException)?.failure

    @Test
    fun `createProfile accepts xtream stalker and m3u members`() = runTest {
        whenever(providerRepository.getProvider(1L)).thenReturn(provider(1L, ProviderType.XTREAM_CODES))
        whenever(providerRepository.getProvider(2L)).thenReturn(provider(2L, ProviderType.STALKER_PORTAL))
        whenever(providerRepository.getProvider(3L)).thenReturn(provider(3L, ProviderType.M3U))
        whenever(profileDao.insert(any())).thenReturn(5L)
        whenever(memberDao.insert(any<CombinedM3uProfileMemberEntity>())).thenReturn(1L)
        whenever(profileDao.getById(5L)).thenReturn(CombinedM3uProfileEntity(id = 5L, name = "Mix"))
        whenever(memberDao.getForProfileSync(5L)).thenReturn(emptyList())

        val result = repository.createProfile("Mix", listOf(1L, 2L, 3L))

        assertThat(result is Result.Success).isTrue()
    }

    @Test
    fun `createProfile rejects jellyfin with unsupported provider type`() = runTest {
        whenever(providerRepository.getProvider(1L)).thenReturn(provider(1L, ProviderType.XTREAM_CODES))
        whenever(providerRepository.getProvider(2L)).thenReturn(provider(2L, ProviderType.JELLYFIN))

        val result = repository.createProfile("Mix", listOf(1L, 2L))

        assertThat(failureOf(result)).isEqualTo(CombinedSourceFailure.UNSUPPORTED_PROVIDER_TYPE)
    }

    @Test
    fun `createProfile with blank name fails with name required`() = runTest {
        val result = repository.createProfile("   ", listOf(1L))

        assertThat(failureOf(result)).isEqualTo(CombinedSourceFailure.NAME_REQUIRED)
    }

    @Test
    fun `addProvider accepts xtream and rejects jellyfin`() = runTest {
        whenever(profileDao.getById(5L)).thenReturn(CombinedM3uProfileEntity(id = 5L, name = "Mix"))
        whenever(providerRepository.getProvider(1L)).thenReturn(provider(1L, ProviderType.XTREAM_CODES))
        whenever(providerRepository.getProvider(2L)).thenReturn(provider(2L, ProviderType.JELLYFIN))
        whenever(memberDao.getMember(5L, 1L)).thenReturn(null)
        whenever(memberDao.countForProfile(5L)).thenReturn(0)

        val accepted = repository.addProvider(5L, 1L)
        val rejected = repository.addProvider(5L, 2L)

        assertThat(accepted is Result.Success).isTrue()
        assertThat(failureOf(rejected)).isEqualTo(CombinedSourceFailure.UNSUPPORTED_PROVIDER_TYPE)
    }

    @Test
    fun `getCombinableProviders excludes jellyfin`() = runTest {
        whenever(providerRepository.getProviders()).thenReturn(
            flowOf(
                listOf(
                    provider(1L, ProviderType.M3U),
                    provider(2L, ProviderType.XTREAM_CODES),
                    provider(3L, ProviderType.STALKER_PORTAL),
                    provider(4L, ProviderType.JELLYFIN)
                )
            )
        )

        val ids = repository.getCombinableProviders().first().map { it.id }

        assertThat(ids).containsExactly(1L, 2L, 3L).inOrder()
    }

    @Test
    fun `createProfile stores options and defaults to not merging live categories`() = runTest {
        whenever(providerRepository.getProvider(1L)).thenReturn(provider(1L, ProviderType.M3U))
        whenever(profileDao.insert(any())).thenReturn(5L)
        whenever(memberDao.insert(any<CombinedM3uProfileMemberEntity>())).thenReturn(1L)
        whenever(profileDao.getById(5L)).thenReturn(CombinedM3uProfileEntity(id = 5L, name = "Mix"))
        whenever(memberDao.getForProfileSync(5L)).thenReturn(emptyList())

        repository.createProfile("Mix", listOf(1L))
        repository.createProfile("Mix", listOf(1L), CombinedSourceOptions(mergeLiveCategories = true, includeMovies = true))

        val captor = argumentCaptor<CombinedM3uProfileEntity>()
        verify(profileDao, org.mockito.kotlin.times(2)).insert(captor.capture())
        assertThat(captor.firstValue.mergeLiveCategories).isFalse()
        assertThat(captor.firstValue.includeMovies).isFalse()
        assertThat(captor.firstValue.includeSeries).isFalse()
        assertThat(captor.secondValue.mergeLiveCategories).isTrue()
        assertThat(captor.secondValue.includeMovies).isTrue()
        assertThat(captor.secondValue.includeSeries).isFalse()
    }

    @Test
    fun `updateProfileOptions writes the options through the dao`() = runTest {
        whenever(profileDao.getById(5L)).thenReturn(CombinedM3uProfileEntity(id = 5L, name = "Mix"))

        val result = repository.updateProfileOptions(5L, CombinedSourceOptions(false, true, true))

        assertThat(result is Result.Success).isTrue()
        verify(profileDao).updateOptions(eq(5L), eq(false), eq(true), eq(true), any())
    }

    @Test
    fun `updateProfileOptions reports a missing profile`() = runTest {
        whenever(profileDao.getById(9L)).thenReturn(null)

        val result = repository.updateProfileOptions(9L, CombinedSourceOptions())

        assertThat(failureOf(result)).isEqualTo(CombinedSourceFailure.PROFILE_NOT_FOUND)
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
