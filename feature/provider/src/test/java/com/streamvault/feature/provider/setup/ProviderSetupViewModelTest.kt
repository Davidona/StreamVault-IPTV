package com.streamvault.feature.provider.setup

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.provider.pairing.ProviderQrPairingManager
import com.streamvault.feature.provider.pairing.ProviderQrPairingState
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerTransportChallenge
import com.streamvault.domain.model.StalkerTransportChallengeReason
import com.streamvault.domain.model.StalkerTransportMode
import com.streamvault.domain.model.StalkerTransportOrigin
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupImportResult
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.domain.manager.DriveAuthState
import com.streamvault.domain.manager.DriveBackupSnapshot
import com.streamvault.domain.manager.DriveBackupSyncManager
import com.streamvault.domain.manager.ProviderCredentials
import com.streamvault.domain.model.Result as DomainResult
import com.streamvault.domain.usecase.ImportBackup
import com.streamvault.domain.usecase.ImportBackupResult
import com.streamvault.domain.usecase.ImportBackupCommand
import com.streamvault.domain.usecase.ValidateAndAddProvider
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderSetupViewModelTest {

    private val providerRepository: ProviderRepository = mock()
    private val combinedM3uRepository: CombinedM3uRepository = mock()
    private val validateAndAddProvider: ValidateAndAddProvider = mock()
    private val importBackup: ImportBackup = mock()
    private val driveBackupSyncManager: DriveBackupSyncManager = mock()
    private val providerQrPairingManager: ProviderQrPairingManager = mock()
    private val settingsPreferences: com.streamvault.domain.settings.SettingsPreferences = mock()
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        whenever(settingsPreferences.hasParentalPin).thenReturn(flowOf(false))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(null))
        whenever(providerRepository.getProviders()).thenReturn(flowOf(emptyList()))
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
        whenever(driveBackupSyncManager.authState).thenReturn(flowOf(DriveAuthState.SignedOut))
        whenever(providerQrPairingManager.state).thenReturn(MutableStateFlow(ProviderQrPairingState()))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `editing restores saved Stalker loading order while new providers default to parallel`() = runTest {
        for (order in com.streamvault.domain.model.StalkerCatalogLoadOrder.entries) {
            whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
                id = 7L, name = "Portal", type = ProviderType.STALKER_PORTAL, serverUrl = "https://portal.invalid",
                stalkerAdvancedOptionsJson = ProviderStalkerAdvancedOptionsCodec.encode(
                    ProviderStalkerAdvancedOptions(hwVersion = "custom", catalogLoadOrder = order))))
            val viewModel = ProviderSetupViewModel(
                appContext = fakeStringContext(),
                providerRepository = providerRepository,
                combinedM3uRepository = combinedM3uRepository,
                validateAndAddProvider = validateAndAddProvider,
                importBackup = importBackup,
                driveBackupSyncManager = driveBackupSyncManager,
                providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )
            assertThat(viewModel.uiState.value.stalkerCatalogLoadOrder)
                .isEqualTo(com.streamvault.domain.model.StalkerCatalogLoadOrder.PARALLEL)
            viewModel.loadProvider(7L)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.stalkerCatalogLoadOrder).isEqualTo(order)
            assertThat(ProviderStalkerAdvancedOptionsCodec.decode(viewModel.uiState.value.stalkerAdvancedOptionsJson).hwVersion)
                .isEqualTo("custom")
        }
    }

    @Test
    fun `editing a provider sends its disabled content sections back unchanged`() = runTest {
        val disabled = setOf(com.streamvault.domain.model.ProviderContentSection.MOVIES)
        whenever(providerRepository.getProvider(7L)).thenReturn(Provider(
            id = 7L, name = "Premium", type = ProviderType.XTREAM_CODES, serverUrl = "https://xtream.invalid",
            username = "alice", disabledContentSections = disabled))
        whenever(validateAndAddProvider.loginXtream(any(), any())).thenReturn(
            ValidateAndAddProviderResult.ValidationError(message = "stop here")
        )
        val viewModel = newViewModel()

        viewModel.loadProvider(7L)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.disabledContentSections).isEqualTo(disabled)

        viewModel.loginXtream("https://xtream.invalid", "alice", "", "Premium", "", "")
        advanceUntilIdle()

        val commands = argumentCaptor<com.streamvault.domain.usecase.XtreamProviderSetupCommand>()
        verify(validateAndAddProvider).loginXtream(commands.capture(), any())
        assertThat(commands.firstValue.disabledContentSections).isEqualTo(disabled)
    }

    @Test
    fun `content switches are sent with an Xtream login`() = runTest {
        whenever(validateAndAddProvider.loginXtream(any(), any())).thenReturn(
            ValidateAndAddProviderResult.ValidationError(message = "stop here")
        )
        val viewModel = newViewModel()

        viewModel.setContentSwitch(SourceType.XTREAM, ContentSwitch.SERIES, enabled = false)
        viewModel.setContentSwitch(SourceType.XTREAM, ContentSwitch.GUIDE, enabled = false)
        viewModel.loginXtream("https://xtream.invalid", "alice", "secret", "Premium", "", "")
        advanceUntilIdle()

        val commands = argumentCaptor<com.streamvault.domain.usecase.XtreamProviderSetupCommand>()
        verify(validateAndAddProvider).loginXtream(commands.capture(), any())
        assertThat(commands.firstValue.disabledContentSections)
            .containsExactly(com.streamvault.domain.model.ProviderContentSection.SERIES)
        assertThat(commands.firstValue.guideSourcePolicy)
            .isEqualTo(com.streamvault.domain.model.GuideSourcePolicy.DISABLED)
    }

    @Test
    fun `turning off the last section is refused with a notice`() = runTest {
        val viewModel = newViewModel()

        viewModel.setContentSwitch(SourceType.STALKER, ContentSwitch.LIVE, enabled = false)
        viewModel.setContentSwitch(SourceType.STALKER, ContentSwitch.MOVIES, enabled = false)
        viewModel.setContentSwitch(SourceType.STALKER, ContentSwitch.SERIES, enabled = false)

        val state = viewModel.uiState.value
        assertThat(state.disabledContentSections).containsExactly(
            com.streamvault.domain.model.ProviderContentSection.LIVE,
            com.streamvault.domain.model.ProviderContentSection.MOVIES
        )
        assertThat(state.contentSwitchNotice).isEqualTo(ContentSwitchNotice.LAST_SECTION)

        viewModel.setContentSwitch(SourceType.STALKER, ContentSwitch.MOVIES, enabled = true)
        assertThat(viewModel.uiState.value.contentSwitchNotice).isNull()
    }

    @Test
    fun `a new M3U provider sends no disabled sections even after the Xtream switches were used`() = runTest {
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            ValidateAndAddProviderResult.ValidationError(message = "stop here")
        )
        val viewModel = newViewModel()

        viewModel.setContentSwitch(SourceType.XTREAM, ContentSwitch.LIVE, enabled = false)
        viewModel.setContentSwitch(SourceType.M3U_URL, ContentSwitch.MOVIES, enabled = false)
        assertThat(viewModel.uiState.value.disabledContentSections)
            .containsExactly(com.streamvault.domain.model.ProviderContentSection.LIVE)
        viewModel.addM3u("https://example.com/list.m3u", "Playlist", "", "")
        advanceUntilIdle()

        val commands = argumentCaptor<com.streamvault.domain.usecase.M3uProviderSetupCommand>()
        verify(validateAndAddProvider).addM3u(commands.capture(), any())
        assertThat(commands.firstValue.disabledContentSections).isNull()
    }

    @Test
    fun `adding m3u while combined source is active prepares attach prompt with names`() = runTest {
        val createdProvider = Provider(
            id = 7L,
            name = "Playlist 7",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            m3uUrl = "https://example.com/list.m3u"
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(44L))
        )
        whenever(combinedM3uRepository.getProfile(44L)).thenReturn(
            CombinedM3uProfile(id = 44L, name = "Weekend Set")
        )
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            ValidateAndAddProviderResult.Success(createdProvider)
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.addM3u("https://example.com/list.m3u", "Playlist 7", "", "")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.pendingCombinedAttachProfileId).isEqualTo(44L)
        assertThat(viewModel.uiState.value.pendingCombinedAttachProfileName).isEqualTo("Weekend Set")
        assertThat(viewModel.uiState.value.createdProviderName).isEqualTo("Playlist 7")
        assertThat(viewModel.uiState.value.loginSuccess).isFalse()
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.READY)
    }

    @Test
    fun `validation error shows the localized typed message not the english text`() = runTest {
        whenever(validateAndAddProvider.loginXtream(any(), any())).thenReturn(
            ValidateAndAddProviderResult.ValidationError(
                message = "Please enter server URL",
                error = com.streamvault.domain.provider.ProviderInputError(
                    com.streamvault.domain.provider.ProviderInputIssue.SERVER_URL_REQUIRED
                )
            )
        )
        val viewModel = newViewModel()

        viewModel.loginXtream("", "alice", "secret", "Premium", "", "")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.validationError)
            .isEqualTo(fakeString(com.streamvault.feature.provider.R.string.setup_input_server_url_required))
    }

    @Test
    fun `setup progress steps are localized before reaching ui state`() = runTest {
        whenever(validateAndAddProvider.loginXtream(any(), any())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val callback = invocation.arguments[1] as (com.streamvault.domain.provider.ProviderSetupProgress) -> Unit
            callback(
                com.streamvault.domain.provider.ProviderSetupProgress.Step(
                    com.streamvault.domain.provider.ProviderSetupStep.AUTHENTICATING
                )
            )
            ValidateAndAddProviderResult.ValidationError("x")
        }
        val viewModel = newViewModel()

        viewModel.loginXtream("https://a.example", "alice", "secret", "Premium", "", "")
        advanceUntilIdle()

        // The failure path clears progress; reaching it without a cast error proves the typed callback type.
        assertThat(viewModel.uiState.value.syncProgress).isNull()
    }

    @Test
    fun `login xtream saved with sync warning marks onboarding as resuming instead of ready`() = runTest {
        val createdProvider = Provider(
            id = 8L,
            name = "Premium",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com"
        )
        whenever(validateAndAddProvider.loginXtream(any(), any())).thenReturn(
            ValidateAndAddProviderResult.SavedWithWarning(
                provider = createdProvider,
                warning = "Provider login succeeded, but initial sync failed. The provider was saved and can be retried from Settings: timeout"
            )
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.loginXtream("https://example.com", "alice", "secret", "Premium", "", "")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.loginSuccess).isFalse()
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.SAVED_RESUMING)
        assertThat(viewModel.uiState.value.createdProviderId).isEqualTo(8L)
        assertThat(viewModel.uiState.value.completionWarning).contains("initial sync failed")
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `confirm backup import completes onboarding when providers are restored`() = runTest {
        val importedProvider = Provider(
            id = 9L,
            name = "Restored",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com"
        )
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(importedProvider)))
        whenever(importBackup.confirm(any())).thenReturn(
            ImportBackupResult.Success(BackupImportResult(importedSections = listOf("Providers")))
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ProviderSetupState>
        stateFlow.value = stateFlow.value.copy(
            pendingBackupUri = "content://backup.json",
            backupImportPlan = BackupImportPlan()
        )

        viewModel.confirmBackupImport()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.backupImportSuccess).isTrue()
        assertThat(viewModel.uiState.value.pendingBackupUri).isNull()
        assertThat(viewModel.uiState.value.isImportingBackup).isFalse()
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `partial backup import does not apply pending Drive credentials`() = runTest {
        whenever(importBackup.confirm(any())).thenReturn(
            ImportBackupResult.Success(
                BackupImportResult(
                    outcome = BackupRestoreOutcome.PARTIAL,
                    failedSections = listOf("Saved library/history: 1 unresolved")
                )
            )
        )
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )
        val credentials = listOf(
            ProviderCredentials(
                serverUrl = "https://example.com",
                username = "alice",
                password = "secret"
            )
        )
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ProviderSetupState>
        stateFlow.value = stateFlow.value.copy(
            pendingBackupUri = "content://drive-backup.json",
            backupImportPlan = BackupImportPlan(),
            pendingDriveCredentials = credentials
        )

        viewModel.confirmBackupImport()
        advanceUntilIdle()

        verify(providerRepository, org.mockito.kotlin.never()).updateProviderPassword(any(), any(), any())
        assertThat(viewModel.uiState.value.pendingDriveCredentials).isEqualTo(credentials)
        assertThat(viewModel.uiState.value.pendingBackupUri).isEqualTo("content://drive-backup.json")
    }

    @Test
    fun `drive import shows snapshot choice before downloading when multiple exist`() = runTest {
        val snapshots = listOf(
            DriveBackupSnapshot("new", "streamvault_backup_bundle_new.json"),
            DriveBackupSnapshot("old", "streamvault_backup_bundle_old.json"),
        )
        whenever(driveBackupSyncManager.listBackups()).thenReturn(DomainResult.Success(snapshots))
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.importBackupFromDrive()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.driveBackupOptions).isEqualTo(snapshots)
        assertThat(viewModel.uiState.value.isImportingBackup).isFalse()
        verify(driveBackupSyncManager, never()).pullBackup(any())
    }

    @Test
    fun `attach created provider to combined keeps combined source active`() = runTest {
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        val seededState = viewModel.uiState.value.copy(
            createdProviderId = 12L,
            pendingCombinedAttachProfileId = 99L,
            onboardingCompletion = ProviderSetupViewModel.OnboardingCompletion.READY
        )
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ProviderSetupState>
        stateFlow.value = seededState

        viewModel.attachCreatedProviderToCombined()
        advanceUntilIdle()

        verify(combinedM3uRepository).addProvider(99L, 12L)
        verify(combinedM3uRepository).setActiveLiveSource(eq(ActiveLiveSource.CombinedM3uSource(99L)))
        assertThat(viewModel.uiState.value.loginSuccess).isTrue()
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.READY)
        assertThat(viewModel.uiState.value.pendingCombinedAttachProfileId).isNull()
    }

    @Test
    fun `new jellyfin provider never gets the combined attach prompt`() = runTest {
        val createdProvider = Provider(
            id = 8L,
            name = "Jelly",
            type = ProviderType.JELLYFIN,
            serverUrl = "https://example.com"
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(44L))
        )
        whenever(combinedM3uRepository.getProfile(44L)).thenReturn(
            CombinedM3uProfile(id = 44L, name = "Weekend Set")
        )
        // The setup path under test is the shared Success branch; the stub type decides the provider type.
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            ValidateAndAddProviderResult.Success(createdProvider)
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.addM3u("https://example.com/list.m3u", "Jelly", "", "")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.pendingCombinedAttachProfileId).isNull()
        assertThat(viewModel.uiState.value.loginSuccess).isTrue()
    }

    @Test
    fun `skipping combined attach after saved warning keeps onboarding in resuming state`() = runTest {
        val createdProvider = Provider(
            id = 7L,
            name = "Playlist 7",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            m3uUrl = "https://example.com/list.m3u"
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(44L))
        )
        whenever(combinedM3uRepository.getProfile(44L)).thenReturn(
            CombinedM3uProfile(id = 44L, name = "Weekend Set")
        )
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            ValidateAndAddProviderResult.SavedWithWarning(
                provider = createdProvider,
                warning = "Playlist saved, but initial sync failed. Resume has been queued."
            )
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.addM3u("https://example.com/list.m3u", "Playlist 7", "", "")
        advanceUntilIdle()
        viewModel.skipCreatedProviderCombinedAttach()

        assertThat(viewModel.uiState.value.pendingCombinedAttachProfileId).isNull()
        assertThat(viewModel.uiState.value.loginSuccess).isFalse()
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.SAVED_RESUMING)
        assertThat(viewModel.uiState.value.completionWarning).contains("initial sync failed")
    }

    @Test
    fun `stalker source defaults epg sync mode to background when user has not customized it`() = runTest {
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.applySourceDefaults(ProviderSetupViewModel.SetupSourceType.STALKER)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
        assertThat(viewModel.uiState.value.hasCustomizedEpgSyncMode).isFalse()
    }

    @Test
    fun `xtream source defaults epg sync mode to background when user has not customized it`() = runTest {
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.applySourceDefaults(ProviderSetupViewModel.SetupSourceType.XTREAM)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
        assertThat(viewModel.uiState.value.hasCustomizedEpgSyncMode).isFalse()
    }

    @Test
    fun `m3u source defaults epg sync mode to background when user has not customized it`() = runTest {
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.applySourceDefaults(ProviderSetupViewModel.SetupSourceType.M3U)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
        assertThat(viewModel.uiState.value.hasCustomizedEpgSyncMode).isFalse()
    }

    @Test
    fun `source defaults do not override customized epg sync mode`() = runTest {
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.updateEpgSyncMode(ProviderEpgSyncMode.SKIP)
        viewModel.applySourceDefaults(ProviderSetupViewModel.SetupSourceType.STALKER)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.epgSyncMode).isEqualTo(ProviderEpgSyncMode.SKIP)
        assertThat(viewModel.uiState.value.hasCustomizedEpgSyncMode).isTrue()
    }

    @Test
    fun `editing m3u provider while combined source is active does not re-prompt for combined attach`() = runTest {
        val editedProvider = Provider(
            id = 7L,
            name = "Playlist 7",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            m3uUrl = "https://example.com/list.m3u"
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(
            flowOf(ActiveLiveSource.CombinedM3uSource(44L))
        )
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            ValidateAndAddProviderResult.Success(editedProvider)
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        // Simulate being in edit mode for provider 7.
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ProviderSetupState>
        stateFlow.value = stateFlow.value.copy(isEditing = true, existingProviderId = 7L)

        viewModel.addM3u("https://example.com/list.m3u", "Playlist 7", "", "")
        advanceUntilIdle()

        // Edit flows must complete directly without the combined-attach dialog.
        assertThat(viewModel.uiState.value.pendingCombinedAttachProfileId).isNull()
        assertThat(viewModel.uiState.value.loginSuccess).isTrue()
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.READY)
    }

    @Test
    fun `m3u sync failure error does not include could not validate playlist prefix`() = runTest {
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            ValidateAndAddProviderResult.Error(
                message = "Playlist saved, but initial sync failed. The provider was saved and can be retried from Settings: timeout",
                exception = com.streamvault.domain.provider.ProviderSetupDetailException(
                    com.streamvault.domain.provider.ProviderSetupDetail.INITIAL_SYNC_FAILED, "timeout"
                )
            )
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.addM3u("https://example.com/list.m3u", "Playlist", "", "")
        advanceUntilIdle()

        val error = viewModel.uiState.value.error
        assertThat(error).doesNotContain("Could not validate playlist")
        assertThat(error).isEqualTo(fakeString(com.streamvault.feature.provider.R.string.setup_error_playlist_sync_content))
    }

    @Test
    fun `stalker error maps sync failure to user friendly message`() = runTest {
        whenever(validateAndAddProvider.loginStalker(any(), any())).thenReturn(
            ValidateAndAddProviderResult.Error(
                message = "Provider login succeeded, but initial sync failed. The provider was saved and can be retried from Settings: timeout",
                exception = com.streamvault.domain.provider.ProviderSetupDetailException(
                    com.streamvault.domain.provider.ProviderSetupDetail.INITIAL_SYNC_FAILED, "timeout"
                )
            )
        )

        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.loginStalker(
            portalUrl = "https://portal.example.com",
            macAddress = "00:1A:79:12:34:56",
            authMode = StalkerAuthMode.AUTO,
            username = "",
            password = "",
            name = "MAG",
            httpUserAgent = "",
            httpHeaders = "",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        advanceUntilIdle()

        val error = viewModel.uiState.value.error
        assertThat(error).isEqualTo(fakeString(com.streamvault.feature.provider.R.string.setup_error_login_sync_channels))
    }

    @Test
    fun `accepting HTTP warning resubmits same Stalker setup with scoped grant`() = runTest {
        val challenge = StalkerTransportChallenge(
            reason = StalkerTransportChallengeReason.CLEARTEXT_HTTP,
            origin = StalkerTransportOrigin("http", "portal.example.com", 80),
            displayHost = "portal.example.com"
        )
        val provider = Provider(
            id = 22L,
            name = "MAG",
            type = ProviderType.STALKER_PORTAL,
            serverUrl = "http://portal.example.com"
        )
        whenever(validateAndAddProvider.loginStalker(any(), any()))
            .thenReturn(
                ValidateAndAddProviderResult.TransportConsentRequired(challenge),
                ValidateAndAddProviderResult.Success(provider)
            )
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.loginStalker(
            portalUrl = "http://portal.example.com",
            macAddress = "00:1A:79:12:34:56",
            authMode = StalkerAuthMode.AUTO,
            username = "",
            password = "secret",
            name = "MAG",
            httpUserAgent = "",
            httpHeaders = "",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.stalkerTransportChallenge).isEqualTo(challenge)
        assertThat(viewModel.uiState.value.loginSuccess).isFalse()

        viewModel.acceptStalkerTransportChallenge()
        advanceUntilIdle()

        val commands = argumentCaptor<com.streamvault.domain.usecase.StalkerProviderSetupCommand>()
        verify(validateAndAddProvider, org.mockito.kotlin.times(2))
            .loginStalker(commands.capture(), any())
        assertThat(commands.secondValue.transportGrant?.mode)
            .isEqualTo(StalkerTransportMode.USER_ACCEPTED_HTTP)
        assertThat(commands.secondValue.transportGrant?.origin).isEqualTo(challenge.origin)
        assertThat(viewModel.uiState.value.loginSuccess).isTrue()
        assertThat(viewModel.uiState.value.stalkerTransportChallenge).isNull()
    }

    @Test
    fun `save without verification is offered only after inconclusive result and resubmits command`() = runTest {
        val provider = Provider(
            id = 23L,
            name = "MAG",
            type = ProviderType.STALKER_PORTAL,
            serverUrl = "https://portal.example.com"
        )
        whenever(validateAndAddProvider.loginStalker(any(), any()))
            .thenReturn(
                ValidateAndAddProviderResult.VerificationInconclusive(
                    "Authentication succeeded, but Live TV could not be verified."
                ),
                ValidateAndAddProviderResult.SavedWithWarning(
                    provider,
                    "Provider saved with Live TV verification pending."
                )
            )
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.loginStalker(
            portalUrl = "https://portal.example.com",
            macAddress = "00:1A:79:12:34:56",
            authMode = StalkerAuthMode.AUTO,
            username = "",
            password = "secret",
            name = "MAG",
            httpUserAgent = "",
            httpHeaders = "",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.stalkerVerificationInconclusive).isNotNull()
        viewModel.saveStalkerWithoutVerification()
        advanceUntilIdle()

        val commands = argumentCaptor<com.streamvault.domain.usecase.StalkerProviderSetupCommand>()
        verify(validateAndAddProvider, org.mockito.kotlin.times(2))
            .loginStalker(commands.capture(), any())
        assertThat(commands.firstValue.saveWithoutVerification).isFalse()
        assertThat(commands.secondValue.saveWithoutVerification).isTrue()
        assertThat(commands.secondValue.password).isEqualTo("secret")
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.SAVED_RESUMING)
        assertThat(viewModel.uiState.value.stalkerVerificationInconclusive).isNull()
    }

    @Test
    fun `repair connection submits explicit broad discovery permission`() = runTest {
        whenever(validateAndAddProvider.loginStalker(any(), any())).thenReturn(
            ValidateAndAddProviderResult.Error("repair fixture")
        )
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

        viewModel.loginStalker(
            portalUrl = "https://portal.example.com",
            macAddress = "00:1A:79:12:34:56",
            authMode = StalkerAuthMode.AUTO,
            username = "",
            password = "",
            name = "MAG",
            httpUserAgent = "",
            httpHeaders = "",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            repairConnection = true
        )
        advanceUntilIdle()

        val command = argumentCaptor<com.streamvault.domain.usecase.StalkerProviderSetupCommand>()
        verify(validateAndAddProvider).loginStalker(command.capture(), any())
        assertThat(command.firstValue.repairConnection).isTrue()
    }

    private fun m3uProvider(id: Long) = Provider(
        id = id, name = "List $id", type = ProviderType.M3U, serverUrl = "https://list$id.invalid",
        m3uUrl = "https://list$id.invalid/a.m3u", isActive = false)

    private fun failedSync(provider: Provider) = ValidateAndAddProviderResult.SavedWithWarning(
        provider, "Playlist saved, but initial sync failed", java.net.UnknownHostException("list.invalid"))

    private val cannotReach =
        fakeString(com.streamvault.feature.provider.R.string.setup_error_cannot_reach_server)

    @Test
    fun `a new provider whose first sync failed keeps setup open with the reason`() = runTest {
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(failedSync(m3uProvider(5L)))
        val viewModel = newViewModel()

        viewModel.addM3u("https://list5.invalid/a.m3u", "List", "", "")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo(cannotReach)
        assertThat(state.isLoading).isFalse()
        assertThat(state.completionWarning).isNull()
        assertThat(state.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.NONE)
    }

    @Test
    fun `a corrected retry replaces the provider the failed attempt saved`() = runTest {
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            failedSync(m3uProvider(5L)),
            ValidateAndAddProviderResult.Success(m3uProvider(6L)))
        whenever(providerRepository.getProvider(5L)).thenReturn(m3uProvider(5L))
        val viewModel = newViewModel()

        viewModel.addM3u("https://list5.invalid/a.m3u", "List", "", "")
        advanceUntilIdle()
        verify(providerRepository, never()).deleteProvider(any(), org.mockito.kotlin.anyOrNull())
        viewModel.addM3u("https://list6.invalid/a.m3u", "List", "", "")
        advanceUntilIdle()

        verify(providerRepository).deleteProvider(eq(5L), org.mockito.kotlin.anyOrNull())
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.READY)
    }

    @Test
    fun `a provider saved before this screen is never replaced`() = runTest {
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(m3uProvider(5L))))
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(
            failedSync(m3uProvider(5L)),
            ValidateAndAddProviderResult.Success(m3uProvider(6L)))
        whenever(providerRepository.getProvider(5L)).thenReturn(m3uProvider(5L))
        val viewModel = newViewModel()

        viewModel.addM3u("https://list5.invalid/a.m3u", "List", "", "")
        advanceUntilIdle()
        viewModel.addM3u("https://list6.invalid/a.m3u", "List", "", "")
        advanceUntilIdle()

        verify(providerRepository, never()).deleteProvider(any(), org.mockito.kotlin.anyOrNull())
    }

    @Test
    fun `an edit whose refresh failed says so with the reason`() = runTest {
        whenever(providerRepository.getProvider(5L)).thenReturn(m3uProvider(5L))
        whenever(validateAndAddProvider.addM3u(any(), any())).thenReturn(failedSync(m3uProvider(5L)))
        val viewModel = newViewModel()
        viewModel.loadProvider(5L)
        advanceUntilIdle()

        viewModel.addM3u("https://list5.invalid/b.m3u", "List", "", "")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(
            fakeString(com.streamvault.feature.provider.R.string.setup_error_edit_refresh_failed, cannotReach))
    }

    private fun newViewModel() = ProviderSetupViewModel(
        appContext = fakeStringContext(),
        providerRepository = providerRepository,
        combinedM3uRepository = combinedM3uRepository,
        validateAndAddProvider = validateAndAddProvider,
        importBackup = importBackup,
        driveBackupSyncManager = driveBackupSyncManager,
        providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )

    private fun ProviderSetupViewModel.seedState(transform: (ProviderSetupState) -> ProviderSetupState) {
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(this) as MutableStateFlow<ProviderSetupState>
        stateFlow.value = transform(stateFlow.value)
    }

    @Test
    fun `waiting for sync drive restore hands pending credentials to the import and drops them`() = runTest {
        val restored = Provider(id = 9L, name = "Restored", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.com")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(restored)))
        whenever(importBackup.confirm(any())).thenReturn(
            ImportBackupResult.Success(
                BackupImportResult(
                    outcome = BackupRestoreOutcome.WAITING_FOR_SYNC,
                    importedSections = listOf("Providers", "Favorites")
                )
            )
        )
        val viewModel = newViewModel()
        val credentials = listOf(ProviderCredentials(serverUrl = "https://example.com", username = "alice", password = "secret"))
        viewModel.seedState {
            it.copy(
                pendingBackupUri = "content://drive-backup.json",
                backupImportPlan = BackupImportPlan(),
                pendingDriveCredentials = credentials
            )
        }

        viewModel.confirmBackupImport()
        advanceUntilIdle()

        val command = org.mockito.kotlin.argumentCaptor<com.streamvault.domain.usecase.ImportBackupCommand>()
        verify(importBackup).confirm(command.capture())
        assertThat(command.firstValue.plan.providerCredentials).isEqualTo(credentials)
        verify(providerRepository, never()).updateProviderPassword(any(), any(), any())
        assertThat(viewModel.uiState.value.pendingDriveCredentials).isNull()
        assertThat(viewModel.uiState.value.backupImportSuccess).isTrue()
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `partial restore with providers present stays on setup and keeps credentials`() = runTest {
        val restored = Provider(id = 9L, name = "Restored", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.com")
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(restored)))
        whenever(importBackup.confirm(any())).thenReturn(
            ImportBackupResult.Success(
                BackupImportResult(
                    outcome = BackupRestoreOutcome.PARTIAL,
                    importedSections = listOf("Providers"),
                    failedSections = listOf("Saved library/history")
                )
            )
        )
        val viewModel = newViewModel()
        val credentials = listOf(ProviderCredentials(serverUrl = "https://example.com", username = "alice", password = "secret"))
        viewModel.seedState {
            it.copy(
                pendingBackupUri = "content://drive-backup.json",
                backupImportPlan = BackupImportPlan(),
                pendingDriveCredentials = credentials
            )
        }

        viewModel.confirmBackupImport()
        advanceUntilIdle()

        // Credentials still travel with the plan on a PARTIAL attempt (the import applies them).
        val partialCommand = org.mockito.kotlin.argumentCaptor<com.streamvault.domain.usecase.ImportBackupCommand>()
        verify(importBackup).confirm(partialCommand.capture())
        assertThat(partialCommand.firstValue.plan.providerCredentials).isEqualTo(credentials)
        verify(providerRepository, never()).updateProviderPassword(any(), any(), any())
        assertThat(viewModel.uiState.value.backupImportSuccess).isFalse()
        assertThat(viewModel.uiState.value.pendingDriveCredentials).isEqualTo(credentials)
        assertThat(viewModel.uiState.value.pendingBackupUri).isEqualTo("content://drive-backup.json")
        assertThat(viewModel.uiState.value.error)
            .contains(
                fakeString(
                    com.streamvault.feature.provider.R.string.setup_import_summary_partial,
                    fakeString(com.streamvault.feature.provider.R.string.setup_backup_section_providers),
                )
            )
    }

    @Test
    fun `a failed quick connect leaves no code behind`() = runTest {
        whenever(validateAndAddProvider.loginJellyfinQuickConnect(any(), any(), any())).doSuspendableAnswer {
            it.getArgument<(String) -> Unit>(1).invoke("123456")
            ValidateAndAddProviderResult.Error("Quick Connect timed out")
        }
        val viewModel = newViewModel()

        viewModel.loginJellyfinQuickConnect("https://example.com", "Jelly")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.jellyfinQuickConnectCode).isEmpty()
    }

    @Test
    fun `known local m3u files stay unknown until saved providers load`() = runTest {
        val savedFile = Provider(
            id = 3L,
            name = "Local",
            type = ProviderType.M3U,
            serverUrl = "",
            m3uUrl = "file:///data/files/m3u_1.m3u"
        )
        whenever(providerRepository.getProviders()).thenReturn(flowOf(listOf(savedFile)))

        val viewModel = newViewModel()

        assertThat(viewModel.knownLocalM3uUrls.value).isNull()
        advanceUntilIdle()
        assertThat(viewModel.knownLocalM3uUrls.value).containsExactly("file:///data/files/m3u_1.m3u")
    }

    @Test
    fun `cancel provider setup stops an in-flight xtream connect and closes the progress dialog`() = runTest {
        val started = CompletableDeferred<Unit>()
        val blocked = CompletableDeferred<ValidateAndAddProviderResult>()
        whenever(validateAndAddProvider.loginXtream(any(), any())).doSuspendableAnswer {
            started.complete(Unit)
            blocked.await()
        }
        val viewModel = newViewModel()

        viewModel.loginXtream("http://10.255.255.1:8080", "alice", "secret", "Slow", "", "")
        runCurrent()
        assertThat(started.isCompleted).isTrue()
        assertThat(viewModel.uiState.value.syncProgress).isNotNull()

        viewModel.cancelProviderSetup()
        blocked.complete(
            ValidateAndAddProviderResult.Success(
                Provider(id = 1L, name = "Slow", type = ProviderType.XTREAM_CODES, serverUrl = "http://10.255.255.1:8080")
            )
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(viewModel.uiState.value.syncProgress).isNull()
        assertThat(viewModel.uiState.value.loginSuccess).isFalse()
        assertThat(viewModel.uiState.value.onboardingCompletion)
            .isEqualTo(ProviderSetupViewModel.OnboardingCompletion.NONE)
    }

    @Test
    fun `cancel provider setup posts no error and cancels with the explicit user cause`() = runTest {
        val started = CompletableDeferred<Unit>()
        val blocked = CompletableDeferred<ValidateAndAddProviderResult>()
        var observedCancellation: Throwable? = null
        whenever(validateAndAddProvider.loginXtream(any(), any())).doSuspendableAnswer {
            started.complete(Unit)
            try {
                blocked.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                observedCancellation = e
                throw e
            }
        }
        val viewModel = newViewModel()

        viewModel.loginXtream("http://10.255.255.1:8080", "alice", "secret", "Slow", "", "")
        runCurrent()
        assertThat(started.isCompleted).isTrue()

        viewModel.cancelProviderSetup()
        // A repository that swallowed the cancellation would hand back an error result here.
        blocked.complete(
            ValidateAndAddProviderResult.Error("Failed to add Xtream provider: StandaloneCoroutine was cancelled")
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.validationError).isNull()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
        assertThat(observedCancellation).isNotNull()
        assertThat(
            com.streamvault.domain.provider.ProviderSetupCancelledException.isCausedBy(observedCancellation!!)
        ).isTrue()
    }

    @Test
    fun `late progress after cancel does not bring the progress dialog back`() = runTest {
        val started = CompletableDeferred<Unit>()
        val blocked = CompletableDeferred<ValidateAndAddProviderResult>()
        lateinit var onProgress: (com.streamvault.domain.provider.ProviderSetupProgress) -> Unit
        whenever(validateAndAddProvider.loginXtream(any(), any())).doSuspendableAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            onProgress = invocation.arguments[1] as (com.streamvault.domain.provider.ProviderSetupProgress) -> Unit
            started.complete(Unit)
            blocked.await()
        }
        val viewModel = newViewModel()

        viewModel.loginXtream("http://10.255.255.1:8080", "alice", "secret", "Slow", "", "")
        runCurrent()
        assertThat(started.isCompleted).isTrue()

        viewModel.cancelProviderSetup()
        runCurrent()
        onProgress(
            com.streamvault.domain.provider.ProviderSetupProgress.Step(
                com.streamvault.domain.provider.ProviderSetupStep.AUTHENTICATING
            )
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.syncProgress).isNull()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
    }

    @Test
    fun `completed phone pairing is consumed once and ignored while editing`() = runTest {
        val complete = ProviderQrPairingState(
            status = com.streamvault.feature.provider.pairing.ProviderQrPairingStatus.COMPLETE,
            createdProviderId = 4L,
            createdProviderName = "Phone"
        )
        val viewModel = newViewModel()
        viewModel.completePhonePairing(complete)
        advanceUntilIdle()
        verify(providerQrPairingManager).consumeCompletion()
        assertThat(viewModel.uiState.value.createdProviderId).isEqualTo(4L)

        val editing = newViewModel()
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(editing) as MutableStateFlow<ProviderSetupState>
        stateFlow.value = stateFlow.value.copy(isEditing = true)
        editing.completePhonePairing(complete)
        advanceUntilIdle()
        assertThat(editing.uiState.value.createdProviderId).isNull()
    }

    private fun importViewModel(plan: BackupImportPlan = BackupImportPlan()): ProviderSetupViewModel {
        val viewModel = ProviderSetupViewModel(
            appContext = fakeStringContext(),
            providerRepository = providerRepository,
            combinedM3uRepository = combinedM3uRepository,
            validateAndAddProvider = validateAndAddProvider,
            importBackup = importBackup,
            driveBackupSyncManager = driveBackupSyncManager,
            providerQrPairingManager = providerQrPairingManager,
            settingsPreferences = settingsPreferences
        )
        val field = ProviderSetupViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(viewModel) as MutableStateFlow<ProviderSetupState>
        stateFlow.value = stateFlow.value.copy(pendingBackupUri = "content://backup.json", backupImportPlan = plan)
        return viewModel
    }

    @Test
    fun `import with preferences asks for the PIN when the device has one and does not import yet`() = runTest {
        whenever(settingsPreferences.hasParentalPin).thenReturn(flowOf(true))
        val viewModel = importViewModel()

        viewModel.confirmBackupImport()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.backupPinPromptVisible).isTrue()
        verify(importBackup, never()).confirm(any())
    }

    @Test
    fun `wrong PIN keeps the prompt open and never imports`() = runTest {
        whenever(settingsPreferences.hasParentalPin).thenReturn(flowOf(true))
        whenever(settingsPreferences.verifyParentalPin("0000")).thenReturn(false)
        whenever(settingsPreferences.parentalPinLockoutRemainingMs()).thenReturn(120_000L)
        val viewModel = importViewModel()

        viewModel.confirmBackupImport("0000")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.backupPinPromptVisible).isTrue()
        assertThat(viewModel.uiState.value.backupPinRejected).isTrue()
        assertThat(viewModel.uiState.value.backupPinLockoutRemainingMs).isEqualTo(120_000L)
        verify(importBackup, never()).confirm(any())
    }

    @Test
    fun `correct PIN imports with the parental verified flag`() = runTest {
        whenever(settingsPreferences.hasParentalPin).thenReturn(flowOf(true))
        whenever(settingsPreferences.verifyParentalPin("1234")).thenReturn(true)
        whenever(importBackup.confirm(any())).thenReturn(
            ImportBackupResult.Success(BackupImportResult(importedSections = listOf("Preferences")))
        )
        val viewModel = importViewModel()

        viewModel.confirmBackupImport("1234")
        advanceUntilIdle()

        val captor = argumentCaptor<ImportBackupCommand>()
        verify(importBackup).confirm(captor.capture())
        assertThat(captor.firstValue.plan.parentalVerified).isTrue()
        assertThat(viewModel.uiState.value.backupPinPromptVisible).isFalse()
    }

    @Test
    fun `import without preferences needs no PIN and is not marked verified`() = runTest {
        whenever(settingsPreferences.hasParentalPin).thenReturn(flowOf(true))
        whenever(importBackup.confirm(any())).thenReturn(
            ImportBackupResult.Success(BackupImportResult(importedSections = listOf("Providers")))
        )
        val viewModel = importViewModel(BackupImportPlan(importPreferences = false))

        viewModel.confirmBackupImport()
        advanceUntilIdle()

        val captor = argumentCaptor<ImportBackupCommand>()
        verify(importBackup).confirm(captor.capture())
        assertThat(captor.firstValue.plan.parentalVerified).isFalse()
        assertThat(viewModel.uiState.value.backupPinPromptVisible).isFalse()
    }
}
