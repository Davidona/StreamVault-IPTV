package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.settings.SettingsOperations
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.sync.ProviderSectionSyncResult
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.usecase.SyncProvider
import com.streamvault.feature.settings.api.SettingsSurfaceRefreshPort
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsProviderActionsTest {

    private val providerRepository: ProviderRepository = mock()
    private val combinedM3uRepository: CombinedM3uRepository = mock()
    private val preferencesRepository: SettingsPreferences = mock()
    private val syncProvider: SyncProvider = mock()
    private val settingsOperations: SettingsOperations = mock()
    private val syncMetadataRepository: SyncMetadataRepository = mock()
    private val surfaceRefreshPort: SettingsSurfaceRefreshPort = mock()
    private val uiState = MutableStateFlow(SettingsUiState())
    private val requestedSyncs = mutableListOf<Long>()

    private val actions = SettingsProviderActions(
        appContext = mock<android.content.Context>(defaultAnswer = org.mockito.stubbing.Answer { call ->
            if (call.method.name == "getString") "res:${call.arguments[0]}" else org.mockito.Answers.RETURNS_DEFAULTS.answer(call)
        }),
        providerRepository = providerRepository,
        combinedM3uRepository = combinedM3uRepository,
        preferencesRepository = preferencesRepository,
        syncProvider = syncProvider,
        settingsOperations = settingsOperations,
        syncMetadataRepository = syncMetadataRepository,
        surfaceRefreshPort = surfaceRefreshPort,
        uiState = uiState,
        onSyncRequested = { _, provider -> requestedSyncs += provider.id }
    )

    @Test fun rebuildRemainsVisibleUntilBothDurableSectionsComplete() = runTest {
        whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
            id = 7L, name = "Xtream", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.test"
        ))
        whenever(preferencesRepository.getXtreamTextImportGeneration()).thenReturn(0L)
        whenever(preferencesRepository.getXtreamTextImportAppliedGeneration(7L)).thenReturn(0L)
        whenever(settingsOperations.rebuildXtreamIndex(eq(7L), any())).thenReturn(
            Result.success(ProviderSectionSyncResult(queued = true))
        )
        val jobs = MutableStateFlow(listOf(
            com.streamvault.domain.settings.SettingsXtreamIndexJob(7L, "MOVIE", "QUEUED", 0, null),
            com.streamvault.domain.settings.SettingsXtreamIndexJob(7L, "SERIES", "QUEUED", 0, null)
        ))
        whenever(settingsOperations.observeXtreamIndexJobs()).thenReturn(jobs)
        actions.rebuildProviderIndex(this, 7L).start()
        runCurrent()
        assertThat(uiState.value.isSyncing).isTrue()
        jobs.value = jobs.value.map { it.copy(state = "SUCCESS", indexedRows = 20) }
        advanceUntilIdle()
        assertThat(uiState.value.isSyncing).isFalse()
    }

    @Test
    fun successfulManualLiveRefreshPreventsRepeatedSyncOnProviderSwitch() = runTest {
        whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
            id = 7L, name = "Portal", type = ProviderType.STALKER_PORTAL, serverUrl = "https://example.com"
        ))
        whenever(syncMetadataRepository.getMetadata(7L)).thenReturn(com.streamvault.domain.model.SyncMetadata(
            providerId = 7L, lastLiveSuccess = System.currentTimeMillis()
        ))
        actions.setActiveProvider(this, 7L)
        advanceUntilIdle()
        assertThat(requestedSyncs).isEmpty()
    }

    @Test
    fun staleProviderActivationRequestsPolicyAwareAutomaticCheck() = runTest {
        whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
            id = 7L, name = "Portal", type = ProviderType.STALKER_PORTAL, serverUrl = "https://example.com"
        ))
        actions.setActiveProvider(this, 7L)
        advanceUntilIdle()
        assertThat(requestedSyncs).isEmpty()
        verify(settingsOperations).requestAutomaticSyncCheck()
    }

    @Test
    fun changedTextDecodingRebuildsXtreamIndexBeforeOrdinaryRefresh() = runTest {
        whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
            id = 7L, name = "Xtream", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.com"
        ))
        whenever(preferencesRepository.getXtreamTextImportGeneration()).thenReturn(2L)
        whenever(preferencesRepository.getXtreamTextImportAppliedGeneration(7L)).thenReturn(1L)
        val receipt = ProviderSectionSyncResult(queued = true)
        whenever(settingsOperations.rebuildXtreamIndex(eq(7L), any())).thenReturn(Result.success(receipt))

        assertThat(actions.prepareProviderRefresh(7L)).isEqualTo(Result.success(receipt))
        verify(preferencesRepository).markXtreamTextImportApplied(7L, 2L)
    }

    @Test
    fun incompleteTextDecodingRebuildRemainsPendingAndPreservesWarnings() = runTest {
        whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
            id = 7L, name = "Xtream", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.com"
        ))
        whenever(preferencesRepository.getXtreamTextImportGeneration()).thenReturn(2L)
        whenever(preferencesRepository.getXtreamTextImportAppliedGeneration(7L)).thenReturn(1L)
        val receipt = ProviderSectionSyncResult(queued = true, partial = true, warnings = listOf("Movies unavailable"))
        whenever(settingsOperations.rebuildXtreamIndex(eq(7L), any())).thenReturn(Result.success(receipt))

        assertThat(actions.prepareProviderRefresh(7L)).isEqualTo(Result.success(receipt))
        verify(preferencesRepository, never()).markXtreamTextImportApplied(any(), any())
    }

    @Test
    fun providerWithFutureSyncTimestampIsStaleAfterBackwardClockJump() {
        assertThat(
            shouldAutoSyncProvider(
                lastSyncedAt = 10_001L,
                now = 10_000L,
                staleAfterMillis = 86_400_000L
            )
        ).isTrue()
    }

    @Test
    fun setActiveProvider_refreshesProviderScopedTvSurfaces() = runTest(StandardTestDispatcher()) {
        val provider = Provider(
            id = 7L,
            name = "Provider Seven",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            lastSyncedAt = System.currentTimeMillis()
        )
        whenever(providerRepository.getProvider(7L)).thenReturn(provider)

        actions.setActiveProvider(this, 7L)
        advanceUntilIdle()

        verify(preferencesRepository).setLastActiveProviderId(7L)
        verify(combinedM3uRepository).setActiveLiveSource(ActiveLiveSource.ProviderSource(7L))
        verify(providerRepository).setActiveProvider(7L)
        verify(surfaceRefreshPort).refreshWatchNext()
        verify(surfaceRefreshPort).refreshRecommendations()
        verify(surfaceRefreshPort).refreshTvInputCatalog()
        verify(syncProvider, never()).invoke(any(), any())
    }

    @Test
    fun deleteProvider_refreshesProviderScopedTvSurfaces() = runTest(StandardTestDispatcher()) {
        whenever(providerRepository.deleteProvider(eq(7L), any())).thenReturn(
            Result.success(
                com.streamvault.domain.repository.ProviderDeleteOutcome(
                    providerId = 7L,
                    pendingCleanupActions = 0,
                    reconciliationRequested = true
                )
            )
        )

        actions.deleteProvider(this, 7L)
        advanceUntilIdle()

        verify(providerRepository).deleteProvider(eq(7L), any())
        verify(surfaceRefreshPort).refreshWatchNext()
        verify(surfaceRefreshPort).refreshRecommendations()
        verify(surfaceRefreshPort).refreshTvInputCatalog()
        assertThat(uiState.value.userMessage).isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_provider_deleted}")
    }

    @Test
    fun deleteProvider_surfacesLibraryDeletedWhileCleanupIsPending() = runTest(StandardTestDispatcher()) {
        whenever(providerRepository.deleteProvider(eq(7L), any())).thenReturn(
            Result.success(
                com.streamvault.domain.repository.ProviderDeleteOutcome(
                    providerId = 7L,
                    pendingCleanupActions = 3,
                    reconciliationRequested = true
                )
            )
        )

        actions.deleteProvider(this, 7L)
        advanceUntilIdle()

        assertThat(uiState.value.userMessage)
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_provider_library_deleted_cleanup}")
    }

    @Test
    fun deleteProvider_stillCompletesSuccessWhenFollowUpRefreshFails() = runTest(StandardTestDispatcher()) {
        whenever(providerRepository.deleteProvider(eq(7L), any())).thenReturn(
            Result.success(
                com.streamvault.domain.repository.ProviderDeleteOutcome(
                    providerId = 7L,
                    pendingCleanupActions = 0,
                    reconciliationRequested = true
                )
            )
        )
        doThrow(IllegalStateException("refresh boom")).whenever(surfaceRefreshPort)
            .refreshRecommendations()
        var onSuccessCalled = false

        actions.deleteProvider(this, 7L, onSuccess = { onSuccessCalled = true })
        advanceUntilIdle()

        verify(providerRepository).deleteProvider(eq(7L), any())
        verify(surfaceRefreshPort).refreshWatchNext()
        verify(surfaceRefreshPort).refreshRecommendations()
        verify(surfaceRefreshPort).refreshTvInputCatalog()
        assertThat(onSuccessCalled).isTrue()
        assertThat(uiState.value.isDeletingProvider).isFalse()
        assertThat(uiState.value.userMessage).isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_provider_deleted}")
    }

    private suspend fun createProfileFailsWith(error: Throwable?): String? {
        whenever(combinedM3uRepository.createProfile(any(), any(), any()))
            .thenReturn(Result.error("raw repository message", error))
        var errorCalled = false
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        actions.createCombinedProfile(scope, "Mix", listOf(1L), onError = { errorCalled = true })
        assertThat(errorCalled).isTrue()
        return uiState.value.userMessage
    }

    @Test
    fun createCombinedProfile_passesOptionsToRepository() = runTest {
        val options = com.streamvault.domain.model.CombinedSourceOptions(mergeLiveCategories = true)
        val profile = com.streamvault.domain.model.CombinedM3uProfile(id = 5L, name = "Mix")
        whenever(combinedM3uRepository.createProfile(any(), any(), any())).thenReturn(Result.success(profile))
        var successCalled = false
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)

        actions.createCombinedProfile(scope, "Mix", listOf(1L, 2L), options, onSuccess = { successCalled = true })

        verify(combinedM3uRepository).createProfile("Mix", listOf(1L, 2L), options)
        assertThat(successCalled).isTrue()
        assertThat(uiState.value.userMessage)
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_created}")
    }

    @Test
    fun updateCombinedProfileOptions_successShowsSavedMessage() = runTest {
        val options = com.streamvault.domain.model.CombinedSourceOptions(mergeLiveCategories = true, includeMovies = true)
        whenever(combinedM3uRepository.updateProfileOptions(eq(5L), any())).thenReturn(Result.success(Unit))
        var successCalled = false
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)

        actions.updateCombinedProfileOptions(scope, 5L, options, onSuccess = { successCalled = true })

        verify(combinedM3uRepository).updateProfileOptions(5L, options)
        assertThat(successCalled).isTrue()
        assertThat(uiState.value.userMessage)
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_options_saved}")
    }

    @Test
    fun updateCombinedProfileOptions_errorMapsToLocalizedMessage() = runTest {
        whenever(combinedM3uRepository.updateProfileOptions(eq(5L), any())).thenReturn(
            Result.error(
                "raw",
                com.streamvault.domain.model.CombinedSourceException(
                    com.streamvault.domain.model.CombinedSourceFailure.STORAGE_FAILURE, "raw"
                )
            )
        )
        var errorCalled = false
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)

        actions.updateCombinedProfileOptions(
            scope, 5L, com.streamvault.domain.model.CombinedSourceOptions(), onError = { errorCalled = true }
        )

        assertThat(errorCalled).isTrue()
        assertThat(uiState.value.userMessage)
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_update_failed}")
    }

    @Test
    fun combinedProfileFailures_mapToLocalizedMessages() = runTest {
        fun failure(f: com.streamvault.domain.model.CombinedSourceFailure) =
            com.streamvault.domain.model.CombinedSourceException(f, "raw")

        assertThat(createProfileFailsWith(failure(com.streamvault.domain.model.CombinedSourceFailure.NAME_REQUIRED)))
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_name_required}")
        assertThat(createProfileFailsWith(failure(com.streamvault.domain.model.CombinedSourceFailure.NO_PROVIDERS_SELECTED)))
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_select_provider}")
        assertThat(createProfileFailsWith(failure(com.streamvault.domain.model.CombinedSourceFailure.UNSUPPORTED_PROVIDER_TYPE)))
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_unsupported_provider}")
        assertThat(createProfileFailsWith(failure(com.streamvault.domain.model.CombinedSourceFailure.STORAGE_FAILURE)))
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_update_failed}")
        assertThat(createProfileFailsWith(IllegalStateException("boom")))
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_update_failed}")
        assertThat(createProfileFailsWith(null))
            .isEqualTo("res:${com.streamvault.feature.settings.R.string.settings_msg_combined_update_failed}")
    }
}
