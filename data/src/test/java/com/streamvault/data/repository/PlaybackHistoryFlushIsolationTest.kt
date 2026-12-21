package com.streamvault.data.repository

import android.database.sqlite.SQLiteConstraintException
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlaybackHistoryFlushIsolationTest {
    private val historyDao: PlaybackHistoryDao = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val movieDao: MovieDao = mock()
    private val episodeDao: EpisodeDao = mock()
    private var transactions = 0
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            transactions++
            return block()
        }
    }

    private fun repository(): PlaybackHistoryRepositoryImpl {
        whenever(preferencesRepository.isIncognitoMode).thenReturn(flowOf(false))
        return PlaybackHistoryRepositoryImpl(
            dao = historyDao,
            preferencesRepository = preferencesRepository,
            movieDao = movieDao,
            episodeDao = episodeDao,
            transactionRunner = transactionRunner
        )
    }

    private fun history(contentId: Long, providerId: Long) = PlaybackHistory(
        contentId = contentId,
        contentType = ContentType.MOVIE,
        providerId = providerId,
        title = "Movie $contentId",
        streamUrl = "https://provider.example.com/$contentId",
        resumePositionMs = 1_000L,
        totalDurationMs = 10_000L,
        watchedStatus = PlaybackWatchedStatus.IN_PROGRESS
    )

    @Test
    fun `one resume item with a missing provider no longer blocks the others`() = runTest {
        val written = mutableListOf<Long>()
        doAnswer {
            val entity = it.getArgument<PlaybackHistoryEntity>(0)
            if (entity.providerId == 99L) throw SQLiteConstraintException("FOREIGN KEY constraint failed")
            written += entity.contentId
            Unit
        }.whenever(historyDao).insertOrUpdate(any())
        val repository = repository()
        repository.updateResumePosition(history(1, providerId = 5))
        repository.updateResumePosition(history(2, providerId = 99))
        repository.updateResumePosition(history(3, providerId = 5))

        assertThat(repository.flushPendingProgress().isSuccess).isTrue()

        assertThat(written).containsExactly(1L, 3L)
        assertThat(transactions).isAtLeast(3)
        // The unsaveable row was dropped: a second flush does not retry it.
        written.clear()
        assertThat(repository.flushPendingProgress().isSuccess).isTrue()
        assertThat(written).isEmpty()
    }

    @Test
    fun `transient failure keeps only the failed item pending`() = runTest {
        val written = mutableListOf<Long>()
        var failTwo = true
        doAnswer {
            val entity = it.getArgument<PlaybackHistoryEntity>(0)
            if (entity.contentId == 2L && failTwo) throw IllegalStateException("disk busy")
            written += entity.contentId
            Unit
        }.whenever(historyDao).insertOrUpdate(any())
        val repository = repository()
        repository.updateResumePosition(history(1, providerId = 5))
        repository.updateResumePosition(history(2, providerId = 5))

        assertThat(repository.flushPendingProgress().isSuccess).isFalse()
        assertThat(written).containsExactly(1L)

        failTwo = false
        assertThat(repository.flushPendingProgress().isSuccess).isTrue()
        assertThat(written).containsExactly(1L, 2L).inOrder()
    }
}
