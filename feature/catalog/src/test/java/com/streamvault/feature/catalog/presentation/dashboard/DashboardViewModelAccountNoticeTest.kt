package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.core.ui.localization.AppliedAppLocale
import android.content.Context
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.FakeTraktCustomLists
import com.streamvault.feature.catalog.presentation.NoopTraktWatchlist
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DashboardViewModelAccountNoticeTest {

    @get:Rule
    val mainDispatcherRule = CatalogMainDispatcherRule()

    @Suppress("UNCHECKED_CAST")
    private val flowDefaults = org.mockito.stubbing.Answer<Any?> { invocation ->
        if (Flow::class.java.isAssignableFrom(invocation.method.returnType)) emptyFlow<Any?>()
        else Mockito.RETURNS_DEFAULTS.answer(invocation)
    } as org.mockito.stubbing.Answer<Any>

    private val provider = LegacyProvider(
        id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.test",
        status = ProviderStatus.ACTIVE
    )

    @Test
    fun `account notice follows a sync without switching the source`() {
        val providers = MutableStateFlow(listOf(provider))
        val providerRepository: ProviderRepository = mock(defaultAnswer = flowDefaults)
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(providerRepository.getProviders()).thenReturn(providers)
        val combinedM3uRepository: CombinedM3uRepository = mock(defaultAnswer = flowDefaults)
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
        val preferences: PreferencesRepository = mock(defaultAnswer = flowDefaults)
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(1))
        val parentalControlManager: ParentalControlManager = mock()
        whenever(parentalControlManager.unlockedCategoriesByProvider).thenReturn(MutableStateFlow(emptyMap()))
        val account: TraktAccount = mock()
        whenever(account.state).thenReturn(MutableStateFlow(TraktAccountState()))
        val context: Context = mock()
        var language = "en"
        whenever(context.getString(any())).thenAnswer { "$language-${it.arguments[0]}" }

        val viewModel = DashboardViewModel(
            appContext = context,
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            favoriteRepository = mock(defaultAnswer = flowDefaults),
            channelRepository = mock(defaultAnswer = flowDefaults),
            playbackHistoryRepository = mock(defaultAnswer = flowDefaults),
            movieRepository = mock(defaultAnswer = flowDefaults),
            seriesRepository = mock(defaultAnswer = flowDefaults),
            preferencesRepository = preferences,
            getContinueWatching = mock(defaultAnswer = flowDefaults),
            removeContinueWatchingItem = mock(),
            markAsWatched = mock(),
            getCustomCategories = mock(defaultAnswer = flowDefaults),
            syncManager = mock(defaultAnswer = flowDefaults),
            appUpdatePort = mock(defaultAnswer = flowDefaults),
            recordingManager = mock(defaultAnswer = flowDefaults),
            traktAccount = account,
            traktWatchlist = NoopTraktWatchlist(),
            traktCustomLists = FakeTraktCustomLists(),
            vodParentalAccess = VodParentalAccess(preferences, mock(), parentalControlManager, mock(), mock())
        )
        val expired = "en-${R.string.dashboard_account_expired}"
        assertThat(viewModel.uiState.value.providerWarnings).isEmpty()

        providers.value = listOf(provider.copy(status = ProviderStatus.EXPIRED))
        assertThat(viewModel.uiState.value.providerWarnings).containsExactly(expired)
        assertThat(viewModel.uiState.value.providerHealth.status).isEqualTo(ProviderStatus.EXPIRED)

        providers.value = listOf(provider.copy(status = ProviderStatus.DISABLED))
        assertThat(viewModel.uiState.value.providerWarnings)
            .containsExactly("en-${R.string.dashboard_account_disabled}")

        language = "fr"
        AppliedAppLocale.publish("fr")
        assertThat(viewModel.uiState.value.providerWarnings)
            .containsExactly("fr-${R.string.dashboard_account_disabled}")

        providers.value = listOf(provider)
        assertThat(viewModel.uiState.value.providerWarnings).isEmpty()

        viewModel.viewModelScope.cancel()
    }
}
