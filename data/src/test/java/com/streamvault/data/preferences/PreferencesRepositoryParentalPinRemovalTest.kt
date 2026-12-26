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
class PreferencesRepositoryParentalPinRemovalTest {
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

    @Test
    fun `removing the PIN turns parental control off`() = runBlocking {
        val repository = PreferencesRepository(
            context = context,
            channelPreferenceDao = mock<ChannelPreferenceDao>(),
            playbackQualityPreferenceDao = mock(),
            searchHistoryDao = mock<SearchHistoryDao>(),
            corruptionRecovery = mock<PreferencesCorruptionRecovery>(),
        )
        repository.setParentalPin("1234")
        repository.setParentalControlLevel(2)

        repository.removeParentalPin()

        assertThat(repository.hasParentalPin.first()).isFalse()
        assertThat(repository.parentalControlLevel.first()).isEqualTo(0)
        assertThat(repository.verifyParentalPin("1234")).isFalse()
    }

    @Test
    fun `a first PIN turns protection on again, changing a PIN leaves the level alone`() = runBlocking {
        val repository = PreferencesRepository(
            context = context,
            channelPreferenceDao = mock<ChannelPreferenceDao>(),
            playbackQualityPreferenceDao = mock(),
            searchHistoryDao = mock<SearchHistoryDao>(),
            corruptionRecovery = mock<PreferencesCorruptionRecovery>(),
        )
        repository.setParentalPin("1234")
        repository.removeParentalPin()

        repository.setParentalPin("5678")
        assertThat(repository.parentalControlLevel.first()).isEqualTo(1)

        repository.setParentalControlLevel(0)
        repository.setParentalPin("2468")
        assertThat(repository.parentalControlLevel.first()).isEqualTo(0)

        // A restore writes the PIN on its own path and keeps the restored level.
        repository.removeParentalPin()
        repository.restoreParentalPinBackup(ParentalPinBackupData(hash = "hash", saltBase64 = "c2FsdA=="))
        assertThat(repository.parentalControlLevel.first()).isEqualTo(0)
    }
}
