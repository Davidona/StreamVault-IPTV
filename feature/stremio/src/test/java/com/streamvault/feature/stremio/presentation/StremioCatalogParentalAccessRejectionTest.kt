package com.streamvault.feature.stremio.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.usecase.ParentalPinRejection
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class StremioCatalogParentalAccessRejectionTest {
    private fun manager(hasPin: Boolean, lockoutMs: Long): StremioCatalogParentalAccessManager {
        val providers: ProviderRepository = mock()
        val categories: CategoryRepository = mock()
        val prefs: SettingsPreferences = mock()
        val parental: ParentalControlManager = mock()
        whenever(providers.getActiveProvider()).thenReturn(flowOf(null))
        whenever(prefs.parentalControlLevel).thenReturn(flowOf(0))
        whenever(prefs.hasParentalPin).thenReturn(flowOf(hasPin))
        whenever(prefs.parentalPinLockoutRemainingMs()).thenReturn(lockoutMs)
        return StremioCatalogParentalAccessManager(providers, categories, prefs, parental)
    }

    @Test
    fun `no pin set is explained as not set even during a lockout`() = runTest {
        assertThat(manager(hasPin = false, lockoutMs = 120_000L).explainRejectedPin())
            .isEqualTo(ParentalPinRejection.NotSet)
    }

    @Test
    fun `lockout rounds remaining time up to minutes`() = runTest {
        assertThat(manager(hasPin = true, lockoutMs = 61_000L).explainRejectedPin())
            .isEqualTo(ParentalPinRejection.LockedOut(2))
    }

    @Test
    fun `wrong pin without lockout is incorrect`() = runTest {
        assertThat(manager(hasPin = true, lockoutMs = 0L).explainRejectedPin())
            .isEqualTo(ParentalPinRejection.Incorrect)
    }

    @Test
    fun `noop access explains every rejection as incorrect`() = runTest {
        assertThat(NoopStremioCatalogParentalAccess.explainRejectedPin())
            .isEqualTo(ParentalPinRejection.Incorrect)
    }
}
