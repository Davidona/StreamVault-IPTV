package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesRepositoryEpgTimezoneTest {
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

    private fun repository() = PreferencesRepository(
        context = context,
        channelPreferenceDao = mock<ChannelPreferenceDao>(),
        playbackQualityPreferenceDao = mock(),
        searchHistoryDao = mock<SearchHistoryDao>(),
        corruptionRecovery = mock<PreferencesCorruptionRecovery>()
    )

    @Test
    fun `provider EPG timezone defaults to none and round trips per provider`() = runBlocking {
        val repository = repository()
        assertThat(repository.getEpgTimezoneId(7L)).isNull()

        repository.setEpgTimezoneId(7L, "Europe/Paris")
        repository.setEpgTimezoneId(8L, " America/New_York ")

        assertThat(repository.epgTimezonesByProvider.first())
            .containsExactly(7L, "Europe/Paris", 8L, "America/New_York")
        assertThat(repository.getEpgTimezoneId(7L)).isEqualTo("Europe/Paris")
        // Independent of the minute shift.
        repository.setEpgTimeShiftMinutes(7L, 30)
        assertThat(repository.getEpgTimezoneId(7L)).isEqualTo("Europe/Paris")
        assertThat(repository.getEpgTimeShiftMinutes(7L)).isEqualTo(30)
    }

    @Test
    fun `clearing the timezone or storing an unusable value removes the entry`() = runBlocking {
        val repository = repository()
        repository.setEpgTimezoneId(7L, "Europe/Paris")

        repository.setEpgTimezoneId(7L, null)
        assertThat(repository.epgTimezonesByProvider.first()).isEmpty()

        repository.setEpgTimezoneId(7L, "Europe/Paris")
        repository.setEpgTimezoneId(7L, "bad,value:x")
        assertThat(repository.getEpgTimezoneId(7L)).isNull()
    }
}
