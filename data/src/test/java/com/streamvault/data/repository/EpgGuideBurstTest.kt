package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.entity.ProgramBrowseEntity
import com.streamvault.data.parser.XmltvParser
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.util.throttleLatest
import com.streamvault.domain.repository.EpgSourceRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class EpgGuideBurstTest {

    private val programDao: ProgramDao = mock()
    private val preferencesRepository: PreferencesRepository = mock()

    @Before
    fun setUp() {
        whenever(preferencesRepository.epgTimeShiftMinutes(any())).thenReturn(flowOf(0))
    }

    private fun repository() = EpgRepositoryImpl(
        programDao = programDao,
        providerDao = mock<ProviderDao>(),
        xmltvParser = mock<XmltvParser>(),
        okHttpClient = OkHttpClient(),
        transactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
        },
        epgSourceRepository = mock<EpgSourceRepository>(),
        preferencesRepository = preferencesRepository
    )

    private fun row(id: Long, title: String) =
        ProgramBrowseEntity(id = id, providerId = 7L, channelId = "c1", title = title, startTime = 10L, endTime = 20L)

    @Test
    fun `throttleLatest emits the first value immediately and collapses a burst to the latest`() = runTest {
        val upstream = MutableSharedFlow<Int>(extraBufferCapacity = 16)
        val seen = mutableListOf<Pair<Long, Int>>()
        val collector = backgroundScope.async {
            upstream.throttleLatest(300L).collect { seen += currentTime to it }
        }
        runCurrent()
        upstream.emit(1)
        runCurrent()
        assertThat(seen).containsExactly(0L to 1)
        upstream.emit(2)
        upstream.emit(3)
        upstream.emit(4)
        runCurrent()
        assertThat(seen.map { it.second }).containsExactly(1)
        advanceTimeBy(301L)
        runCurrent()
        assertThat(seen.map { it.second }).containsExactly(1, 4).inOrder()
        collector.cancel()
    }

    @Test
    fun `getProgramsForChannels emits first guide immediately and collapses invalidation bursts`() = runTest {
        val room = MutableSharedFlow<List<ProgramBrowseEntity>>(extraBufferCapacity = 16)
        whenever(programDao.getForChannels(any(), any(), any(), any())).thenReturn(room as Flow<List<ProgramBrowseEntity>>)
        val emissions = mutableListOf<Int>()
        val collector = backgroundScope.async {
            repository().getProgramsForChannels(7L, listOf("c1"), 0L, 100L)
                .collect { emissions += it.getValue("c1").size }
        }
        runCurrent()
        room.emit(listOf(row(1, "a")))
        runCurrent()
        assertThat(emissions).containsExactly(1)

        // A burst of table invalidations (each re-query returns a growing/identical result).
        room.emit(listOf(row(1, "a"), row(2, "b")))
        room.emit(listOf(row(1, "a"), row(2, "b"), row(3, "c")))
        runCurrent()
        assertThat(emissions).containsExactly(1)
        advanceTimeBy(301L)
        runCurrent()
        assertThat(emissions).containsExactly(1, 3).inOrder()
        collector.cancel()
    }

    @Test
    fun `getProgramsForChannels drops re-emissions with identical content`() = runTest {
        val same = listOf(row(1, "a"))
        val room = flow {
            emit(same)
            emit(same.toList())
            emit(same.toList())
        }
        whenever(programDao.getForChannels(any(), any(), any(), any())).thenReturn(room)

        val result = repository().getProgramsForChannels(7L, listOf("c1"), 0L, 100L).toList()

        assertThat(result).hasSize(1)
    }
}
