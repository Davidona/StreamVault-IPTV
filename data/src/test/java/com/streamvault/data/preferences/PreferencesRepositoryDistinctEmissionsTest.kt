package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesRepositoryDistinctEmissionsTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    @After
    fun tearDown() {
        context.preferencesDataStoreFile("user_preferences").delete()
    }

    private fun newRepository() = PreferencesRepository(
        context = context,
        channelPreferenceDao = mock<ChannelPreferenceDao>(),
        playbackQualityPreferenceDao = mock(),
        searchHistoryDao = mock<SearchHistoryDao>(),
        corruptionRecovery = mock<PreferencesCorruptionRecovery>()
    )

    /**
     * Collects [flow] while [unrelatedWrite] and then [relatedWrite] run; [relatedWrite] changes the
     * observed value so it must produce the final emission. Returns every emission seen.
     */
    private suspend fun <T> collectAround(
        flow: Flow<T>,
        expectedEmissions: Int,
        unrelatedWrite: suspend () -> Unit,
        relatedWrite: suspend () -> Unit
    ): List<T> = kotlinx.coroutines.coroutineScope {
        val collected = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15_000) { flow.take(expectedEmissions).toList() }
        }
        unrelatedWrite()
        unrelatedWrite()
        relatedWrite()
        collected.await()
    }

    @Test
    fun `unrelated key write does not re-emit epg time shift`() = runBlocking {
        val repository = newRepository()
        var writes = 0
        val emissions = collectAround(
            flow = repository.epgTimeShiftMinutes(7L),
            expectedEmissions = 2,
            unrelatedWrite = { repository.setPlayerMuted(writes++ % 2 == 0) },
            relatedWrite = { repository.setEpgTimeShiftMinutes(7L, 30) }
        )

        // Without distinctUntilChanged this would be [0, 0, 0, 30] and take(2) would yield [0, 0].
        assertThat(emissions).containsExactly(0, 30).inOrder()
    }

    @Test
    fun `unrelated key write does not re-emit hide decorative live rows`() = runBlocking {
        val repository = newRepository()
        var writes = 0
        val emissions = collectAround(
            flow = repository.hideDecorativeLiveRows,
            expectedEmissions = 2,
            unrelatedWrite = { repository.setPlayerMuted(writes++ % 2 == 0) },
            relatedWrite = { repository.setHideDecorativeLiveRows(false) }
        )

        assertThat(emissions.size).isEqualTo(2)
        assertThat(emissions).containsExactly(true, false).inOrder()
        assertThat(emissions.first()).isNotEqualTo(emissions.last())
    }
}
