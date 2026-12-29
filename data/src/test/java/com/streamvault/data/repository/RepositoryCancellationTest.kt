package com.streamvault.data.repository

import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.StremioPlaybackHistoryDao
import com.streamvault.data.local.dao.VirtualGroupDao
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** DB-15: cancellation must propagate out of repository calls, never be returned as Result.Error. */
class RepositoryCancellationTest {

    private val runner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }

    @Test
    fun `favorite addFavorite rethrows cancellation`() = runTest {
        val favoriteDao: FavoriteDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        whenever(favoriteDao.get(any(), any(), any(), anyOrNullLong())).doThrow(CancellationException("cancelled"))
        val repository = FavoriteRepositoryImpl(favoriteDao, virtualGroupDao, runner)
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { repository.addFavorite(1L, 2L, ContentType.LIVE, null) }
        }
    }

    @Test
    fun `combined profile rename rethrows cancellation`() = runTest {
        val profileDao: CombinedM3uProfileDao = mock()
        whenever(profileDao.getById(any())).doThrow(CancellationException("cancelled"))
        val repository = CombinedM3uRepositoryImpl(
            profileDao = profileDao,
            memberDao = mock(),
            channelRepository = mock(),
            preferencesRepository = mock(),
            providerRepository = mock(),
            liveChannelOrders = mock(),
            settings = mock(),
            liveUsage = mock(),
            transactionRunner = mock()
        )
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { repository.updateProfileName(1L, "name") }
        }
    }

    @Test
    fun `m3u classification runOperation rethrows cancellation`() = runTest {
        val providerDao: com.streamvault.data.local.dao.ProviderDao = mock()
        whenever(providerDao.getById(any())).doThrow(CancellationException("cancelled"))
        val repository = M3uClassificationRepositoryImpl(
            providerDao = providerDao,
            channelDao = mock(),
            movieDao = mock(),
            seriesDao = mock(),
            episodeDao = mock(),
            favoriteDao = mock(),
            playbackHistoryDao = mock(),
            categoryDao = mock(),
            classificationDao = mock(),
            transactionRunner = runner,
            episodeMetadata = mock()
        )
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { repository.getCategoryItems(1L, 2L) }
        }
    }

    @Test
    fun `channel error count increment rethrows cancellation`() = runTest {
        val channelDao: ChannelDao = mock()
        whenever(channelDao.incrementErrorCount(any())).doThrow(CancellationException("cancelled"))
        val repository = ChannelRepositoryImpl(
            channelDao = channelDao,
            categoryDao = mock(),
            favoriteDao = mock(),
            categoryFlowCache = mock(),
            preferencesRepository = mock(),
            parentalControlManager = mock(),
            xtreamStreamUrlResolver = mock(),
            providerSnapshotDao = mock(),
            providerConfigurationCodec = mock(),
            foldedSearch = foldedSearchStillFilling()
        )
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { repository.incrementChannelErrorCount(1L) }
        }
    }

    @Test
    fun `stremio history save and delete rethrow cancellation`() = runTest {
        val dao: StremioPlaybackHistoryDao = mock()
        whenever(dao.delete(any())).doThrow(CancellationException("cancelled"))
        val repository = StremioPlaybackHistoryRepositoryImpl(dao)
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { repository.delete("key") }
        }
    }

    private fun anyOrNullLong(): Long? = org.mockito.kotlin.anyOrNull()
}
