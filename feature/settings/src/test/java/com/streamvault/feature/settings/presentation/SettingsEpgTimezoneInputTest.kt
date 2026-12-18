package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.settings.SettingsPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsEpgTimezoneInputTest {
    @Test
    fun `blank and UTC mean the default`() {
        assertThat(normalizeProviderEpgTimezone(null)).isEqualTo(ProviderEpgTimezoneInput.Valid(null))
        assertThat(normalizeProviderEpgTimezone("  ")).isEqualTo(ProviderEpgTimezoneInput.Valid(null))
        assertThat(normalizeProviderEpgTimezone("utc")).isEqualTo(ProviderEpgTimezoneInput.Valid(null))
    }

    @Test
    fun `known IANA zones are accepted and trimmed`() {
        assertThat(normalizeProviderEpgTimezone(" Europe/Paris ")).isEqualTo(ProviderEpgTimezoneInput.Valid("Europe/Paris"))
        assertThat(normalizeProviderEpgTimezone("Asia/Kolkata")).isEqualTo(ProviderEpgTimezoneInput.Valid("Asia/Kolkata"))
    }

    @Test
    fun `unknown zones and storage delimiters are rejected`() {
        assertThat(normalizeProviderEpgTimezone("Mars/Base")).isEqualTo(ProviderEpgTimezoneInput.Invalid)
        assertThat(normalizeProviderEpgTimezone("Europe/Paris,7:UTC")).isEqualTo(ProviderEpgTimezoneInput.Invalid)
    }

    @Test
    fun `epg observers publish the per-provider timezone map to ui state`() = runTest {
        val preferences: SettingsPreferences = mock()
        val sources: EpgSourceRepository = mock()
        whenever(sources.getAllSources()).thenReturn(flowOf(emptyList()))
        whenever(preferences.epgTimeShiftsByProvider).thenReturn(flowOf(emptyMap()))
        whenever(preferences.epgTimezonesByProvider).thenReturn(flowOf(mapOf(7L to "Europe/Paris")))
        val state = MutableStateFlow(SettingsUiState())

        registerEpgObservers(TestScope(UnconfinedTestDispatcher(testScheduler)), sources, preferences, state)

        assertThat(state.value.epgTimezoneByProvider).containsExactly(7L, "Europe/Paris")
    }
}
