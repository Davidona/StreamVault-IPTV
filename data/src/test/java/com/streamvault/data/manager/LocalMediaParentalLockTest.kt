package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.usecase.LocalMediaParentalAccess
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** A recording whose provider was deleted has no channel left to read the lock from. */
class LocalMediaParentalLockTest {
    private val preferences = mock<SettingsPreferences> {
        on { parentalControlLevel } doReturn flowOf(1)
        on { protectedRecordingIds } doReturn flowOf(setOf("locked"))
    }
    private val access = LocalMediaParentalAccess(
        preferences = preferences,
        pinVerifier = mock(),
        parentalControlManager = mock(),
        movieRepository = mock(),
        seriesRepository = mock(),
        channelRepository = mock(),
        categoryRepository = mock()
    )

    @Test
    fun `a remembered recording asks for the PIN after its provider is deleted`() = runTest {
        assertThat(access.requiresPin(recording("locked"))).isTrue()
        assertThat(access.requiresPin(recording("open"))).isFalse()
    }

    private fun recording(id: String) = RecordingItem(
        id = id,
        providerId = 0L,
        channelId = 100L,
        channelName = "Films",
        streamUrl = "http://example.test/100",
        scheduledStartMs = 1L,
        scheduledEndMs = 2L
    )
}
