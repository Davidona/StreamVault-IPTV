package com.streamvault.data.preferences

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PreferencesRepositoryParentalPinTest {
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
    fun `verifying without a stored PIN never starts a lockout`() = runBlocking {
        val repository = repository()

        repeat(10) {
            assertThat(repository.verifyParentalPin("1234")).isFalse()
        }

        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        repository.setParentalPin("1234")
        assertThat(repository.verifyParentalPin("1234")).isTrue()
    }

    @Test
    fun `too many wrong PINs report the remaining lockout and reject the correct PIN`() = runBlocking {
        val repository = repository()
        repository.setParentalPin("1234")

        repeat(5) {
            assertThat(repository.verifyParentalPin("0000")).isFalse()
        }

        val remainingMs = repository.parentalPinLockoutRemainingMs()
        assertThat(remainingMs).isGreaterThan(0L)
        assertThat(remainingMs).isAtMost(15 * 60 * 1000L)
        assertThat(repository.verifyParentalPin("1234")).isFalse()
    }

    @Test
    fun `fewer wrong PINs than the limit do not lock out`() = runBlocking {
        val repository = repository()
        repository.setParentalPin("1234")

        repeat(4) {
            assertThat(repository.verifyParentalPin("0000")).isFalse()
        }

        assertThat(repository.parentalPinLockoutRemainingMs()).isEqualTo(0L)
        assertThat(repository.verifyParentalPin("1234")).isTrue()
    }

    private fun repository() = PreferencesRepository(
        context = context,
        channelPreferenceDao = mock<ChannelPreferenceDao>(),
        playbackQualityPreferenceDao = mock(),
        searchHistoryDao = mock<SearchHistoryDao>(),
        corruptionRecovery = mock<PreferencesCorruptionRecovery>()
    )
}
