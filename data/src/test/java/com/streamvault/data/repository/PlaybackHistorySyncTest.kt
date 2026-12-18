package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.PlaybackHistoryRemovalDao
import com.streamvault.data.local.entity.PlaybackHistoryRemovalEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.sync.progress.RemoteProgressChange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackHistorySyncTest {
    private val historyDao: PlaybackHistoryDao = mock()
    private val removalDao: PlaybackHistoryRemovalDao = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val movieDao: MovieDao = mock()
    private val episodeDao: EpisodeDao = mock()
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }
    private val farFuture = System.currentTimeMillis() + 3_600_000L

    private fun repository(incognito: Boolean = false): PlaybackHistoryRepositoryImpl {
        whenever(preferencesRepository.isIncognitoMode).thenReturn(flowOf(incognito))
        return PlaybackHistoryRepositoryImpl(
            dao = historyDao,
            preferencesRepository = preferencesRepository,
            movieDao = movieDao,
            episodeDao = episodeDao,
            transactionRunner = transactionRunner,
            removalDao = removalDao
        )
    }

    private fun history(
        contentId: Long = 10L,
        type: ContentType = ContentType.MOVIE,
        remoteId: String? = "m10",
        parent: String? = null,
        lastWatchedAt: Long = 1_000L,
        resumePositionMs: Long = 1_000L,
    ) = PlaybackHistory(
        contentId = contentId,
        contentType = type,
        providerId = 5L,
        remoteContentId = remoteId,
        remoteSeriesId = parent,
        title = "Title",
        streamUrl = "https://provider.example.com/stream",
        resumePositionMs = resumePositionMs,
        totalDurationMs = 100_000L,
        lastWatchedAt = lastWatchedAt,
        watchedStatus = PlaybackWatchedStatus.IN_PROGRESS
    )

    @Test fun `removing a movie records a removal with the provider key`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history().toEntity())
        assertThat(repository().removeFromHistory(10, ContentType.MOVIE, 5).isSuccess).isTrue()
        val captor = argumentCaptor<PlaybackHistoryRemovalEntity>()
        verify(removalDao).upsert(captor.capture())
        assertThat(captor.firstValue.providerId).isEqualTo(5)
        assertThat(captor.firstValue.contentType).isEqualTo(ContentType.MOVIE)
        assertThat(captor.firstValue.remoteContentId).isEqualTo("m10")
        assertThat(captor.firstValue.parentRemoteContentId).isEqualTo("")
        verify(historyDao).delete(10, "MOVIE", 5)
    }

    @Test fun `removing an episode records its parent series key`() = runTest {
        val episode = history(contentId = 20, type = ContentType.SERIES_EPISODE, remoteId = "e20", parent = "s3")
        whenever(historyDao.get(20, "SERIES_EPISODE", 5)).thenReturn(episode.toEntity())
        repository().removeFromHistory(20, ContentType.SERIES_EPISODE, 5)
        val captor = argumentCaptor<PlaybackHistoryRemovalEntity>()
        verify(removalDao).upsert(captor.capture())
        assertThat(captor.firstValue.parentRemoteContentId).isEqualTo("s3")
    }

    @Test fun `a row without a provider key records no removal`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(remoteId = " ").toEntity())
        repository().removeFromHistory(10, ContentType.MOVIE, 5)
        verify(removalDao, never()).upsert(any())
        verify(historyDao).delete(10, "MOVIE", 5)
    }

    @Test fun `removing live history records no removal`() = runTest {
        repository().removeFromHistory(1, ContentType.LIVE, 5)
        verify(removalDao, never()).upsert(any())
    }

    @Test fun `incognito removal still deletes but records nothing`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history().toEntity())
        repository(incognito = true).removeFromHistory(10, ContentType.MOVIE, 5)
        verify(removalDao, never()).upsert(any())
        verify(historyDao).delete(10, "MOVIE", 5)
    }

    @Test fun `clearing all history records one removal per movie and episode`() = runTest {
        whenever(historyDao.getAllSync()).thenReturn(
            listOf(
                history(10).toEntity(),
                history(20, ContentType.SERIES_EPISODE, "e20", "s3").toEntity(),
                history(30, ContentType.LIVE, "l30").toEntity(),
                history(40, remoteId = null).toEntity()
            )
        )
        assertThat(repository().clearAllHistory().isSuccess).isTrue()
        val captor = argumentCaptor<PlaybackHistoryRemovalEntity>()
        verify(removalDao, times(2)).upsert(captor.capture())
        assertThat(captor.allValues.map { it.remoteContentId }).containsExactly("m10", "e20")
        verify(historyDao).deleteAll()
    }

    @Test fun `clearing all history in incognito records nothing`() = runTest {
        repository(incognito = true).clearAllHistory()
        verify(removalDao, never()).upsert(any())
        verify(historyDao).deleteAll()
    }

    @Test fun `provider clears record no removals`() = runTest {
        val repository = repository()
        repository.clearHistoryForProvider(5)
        repository.clearLiveHistoryForProvider(5)
        verify(removalDao, never()).upsert(any())
        verify(removalDao, never()).upsertAll(any())
    }

    @Test fun `removals are listed with an empty parent mapped to null`() = runTest {
        whenever(removalDao.getSince(100)).thenReturn(
            listOf(
                PlaybackHistoryRemovalEntity(1, 5, ContentType.MOVIE, "m10", "", 500),
                PlaybackHistoryRemovalEntity(2, 5, ContentType.SERIES_EPISODE, "e20", "s3", 400)
            )
        )
        val removals = repository().getHistoryRemovals(100)
        assertThat(removals.map { it.remoteSeriesId }).containsExactly(null, "s3").inOrder()
        assertThat(removals.map { it.removedAt }).containsExactly(500L, 400L).inOrder()
        assertThat(repository().pruneHistoryRemovals(50).isSuccess).isTrue()
        verify(removalDao).pruneBefore(50)
    }

    @Test fun `local writes of movies emit a change but live and remote writes do not`() = runTest {
        val repository = repository()
        var emissions = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.syncableHistoryChanges.collect { emissions++ }
        }
        repository.recordPlayback(history(type = ContentType.LIVE, remoteId = null))
        assertThat(emissions).isEqualTo(0)

        repository.recordPlayback(history())
        assertThat(emissions).isEqualTo(1)

        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(lastWatchedAt = 1_000).toEntity())
        repository.applyRemoteProgress(
            listOf(RemoteProgressChange.Upsert(history(lastWatchedAt = 2_000, resumePositionMs = 9_000))),
            farFuture
        )
        repository.applyRemoteProgress(listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, farFuture)), farFuture)
        assertThat(emissions).isEqualTo(1)
    }

    @Test fun `applyRemoteProgress writes newer remote progress`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(lastWatchedAt = 1_000).toEntity())
        val result = repository().applyRemoteProgress(
            listOf(RemoteProgressChange.Upsert(history(lastWatchedAt = 2_000, resumePositionMs = 9_000))),
            farFuture
        )
        assertThat(result.getOrNull()?.applied).isEqualTo(1)
        val captor = argumentCaptor<com.streamvault.data.local.entity.PlaybackHistoryEntity>()
        verify(historyDao).insertOrUpdate(captor.capture())
        assertThat(captor.firstValue.lastWatchedAt).isEqualTo(2_000)
        assertThat(captor.firstValue.resumePositionMs).isEqualTo(9_000)
        verify(movieDao).syncWatchProgressFromHistory(10, 5)
    }

    @Test fun `applyRemoteProgress holds back a newer change for a title played here moments ago`() = runTest {
        val now = 10_000_000L
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(lastWatchedAt = now - 30_000).toEntity())
        val result = repository().applyRemoteProgress(
            listOf(
                RemoteProgressChange.Upsert(history(lastWatchedAt = now - 10_000, resumePositionMs = 9_000)),
                RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, removedAt = now - 5_000)
            ),
            now
        )
        assertThat(result.getOrNull()).isEqualTo(
            com.streamvault.domain.sync.progress.RemoteProgressApplyResult(applied = 0, deferred = 2)
        )
        verify(historyDao, never()).insertOrUpdate(any())
        verify(historyDao, never()).delete(any(), any(), any())
    }

    @Test fun `applyRemoteProgress keeps a newer pending in memory update`() = runTest {
        val repository = repository()
        repository.updateResumePosition(history(resumePositionMs = 6_000))
        val result = repository.applyRemoteProgress(
            listOf(RemoteProgressChange.Upsert(history(lastWatchedAt = 2_000, resumePositionMs = 9_000))),
            farFuture
        )
        assertThat(result.getOrNull()?.applied).isEqualTo(0)
        verify(historyDao, never()).insertOrUpdate(any())
        assertThat(repository.getPlaybackHistory(10, ContentType.MOVIE, 5)?.resumePositionMs).isEqualTo(6_000)
    }

    @Test fun `applyRemoteProgress removes a row not watched since the removal`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(lastWatchedAt = 1_000).toEntity())
        val result = repository().applyRemoteProgress(
            listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, removedAt = 2_000)),
            farFuture
        )
        assertThat(result.getOrNull()?.applied).isEqualTo(1)
        verify(historyDao).delete(10, "MOVIE", 5)
        verify(removalDao, never()).upsert(any())
    }

    @Test fun `applyRemoteProgress keeps a received removal as a local record without emitting`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(lastWatchedAt = 1_000).toEntity())
        val repository = repository()
        val emitted = mutableListOf<Unit>()
        val job = launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            repository.syncableHistoryChanges.collect { emitted += it }
        }
        repository.applyRemoteProgress(
            listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, removedAt = 2_000, remoteContentId = "m10")),
            farFuture
        )
        val captor = argumentCaptor<PlaybackHistoryRemovalEntity>()
        verify(removalDao).upsert(captor.capture())
        assertThat(captor.firstValue.remoteContentId).isEqualTo("m10")
        assertThat(captor.firstValue.parentRemoteContentId).isEqualTo("")
        assertThat(captor.firstValue.removedAt).isEqualTo(2_000)
        assertThat(emitted).isEmpty()
        job.cancel()
    }

    @Test fun `applyRemoteProgress does not replace a newer removal record with an older one`() = runTest {
        whenever(removalDao.removedAt(5, "MOVIE", "m10", "")).thenReturn(5_000L)
        repository().applyRemoteProgress(
            listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, removedAt = 2_000, remoteContentId = "m10")),
            farFuture
        )
        verify(removalDao, never()).upsert(any())
    }

    @Test fun `applyRemoteProgress replaces an older removal record with a newer one`() = runTest {
        whenever(removalDao.removedAt(5, "MOVIE", "m10", "")).thenReturn(1_000L)
        repository().applyRemoteProgress(
            listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, removedAt = 2_000, remoteContentId = "m10")),
            farFuture
        )
        val captor = argumentCaptor<PlaybackHistoryRemovalEntity>()
        verify(removalDao).upsert(captor.capture())
        assertThat(captor.firstValue.removedAt).isEqualTo(2_000)
    }

    @Test fun `applyRemoteProgress keeps the record of a removal whose title is not in the catalog`() = runTest {
        val result = repository().applyRemoteProgress(
            listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, null, removedAt = 2_000, remoteContentId = "m10")),
            farFuture
        )
        val captor = argumentCaptor<PlaybackHistoryRemovalEntity>()
        verify(removalDao).upsert(captor.capture())
        assertThat(captor.firstValue.remoteContentId).isEqualTo("m10")
        assertThat(result.getOrNull()?.applied).isEqualTo(0)
        verify(historyDao, never()).delete(any(), any(), any())
    }

    @Test fun `applyRemoteProgress keeps a row watched after the removal`() = runTest {
        whenever(historyDao.get(10, "MOVIE", 5)).thenReturn(history(lastWatchedAt = 3_000).toEntity())
        val result = repository().applyRemoteProgress(
            listOf(RemoteProgressChange.Remove(5, ContentType.MOVIE, 10, removedAt = 2_000)),
            farFuture
        )
        assertThat(result.getOrNull()?.applied).isEqualTo(0)
        verify(historyDao, never()).delete(any(), any(), any())
    }

    @Test fun `applyRemoteProgress does nothing in incognito`() = runTest {
        val result = repository(incognito = true).applyRemoteProgress(
            listOf(RemoteProgressChange.Upsert(history(lastWatchedAt = 2_000))),
            farFuture
        )
        assertThat(result.getOrNull()?.applied).isEqualTo(0)
        verify(historyDao, never()).insertOrUpdate(any())
    }

    @Test fun `getSyncableHistory overlays pending progress and fills the provider key`() = runTest {
        whenever(historyDao.getSyncable(10)).thenReturn(
            listOf(history(lastWatchedAt = 1_000, resumePositionMs = 1_000).toEntity())
        )
        val repository = repository()
        repository.updateResumePosition(history(remoteId = null, resumePositionMs = 6_000))
        val rows = repository.getSyncableHistory(10)
        assertThat(rows).hasSize(1)
        assertThat(rows.single().resumePositionMs).isEqualTo(6_000)
        assertThat(rows.single().remoteContentId).isEqualTo("m10")
    }

    @Test fun `getSyncableHistory leaves out pending rows without a provider key and live rows`() = runTest {
        whenever(historyDao.getSyncable(10)).thenReturn(emptyList())
        val repository = repository()
        repository.updateResumePosition(history(contentId = 11, remoteId = null))
        repository.updateResumePosition(history(contentId = 12, type = ContentType.LIVE, remoteId = "l12"))
        assertThat(repository.getSyncableHistory(10)).isEmpty()
    }
}
