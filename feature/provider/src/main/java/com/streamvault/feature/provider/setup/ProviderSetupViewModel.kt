package com.streamvault.feature.provider.setup

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.feature.provider.pairing.ProviderQrPairingManager
import com.streamvault.feature.provider.pairing.ProviderQrPairingState
import com.streamvault.core.ui.platform.driveErrorText
import com.streamvault.domain.provider.ProviderSetupCancelledException
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.domain.manager.DriveAuthState
import com.streamvault.domain.manager.DriveBackupSnapshot
import com.streamvault.domain.manager.DriveBackupSyncManager
import com.streamvault.domain.manager.ProviderCredentials
import com.streamvault.domain.model.Result as DomainResult
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupPreview
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderXtreamLiveSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.isCombinable
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerCatalogMode
import com.streamvault.domain.model.StalkerCatalogLoadOrder
import com.streamvault.domain.model.StalkerCompatibilityProfileIds
import com.streamvault.domain.model.StalkerTransportChallenge
import com.streamvault.domain.model.StalkerTransportChallengeReason
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.ImportBackup
import com.streamvault.domain.usecase.ImportBackupCommand
import com.streamvault.domain.usecase.ImportBackupResult
import com.streamvault.domain.usecase.InspectBackupCommand
import com.streamvault.domain.usecase.InspectBackupResult
import com.streamvault.domain.usecase.JellyfinProviderSetupCommand
import com.streamvault.domain.usecase.JellyfinQuickConnectProviderSetupCommand
import com.streamvault.domain.usecase.M3uProviderSetupCommand
import com.streamvault.domain.usecase.StalkerProviderSetupCommand
import com.streamvault.domain.usecase.ValidateAndAddProvider
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import com.streamvault.domain.usecase.XtreamProviderSetupCommand
import com.streamvault.feature.provider.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ProviderSetupViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val validateAndAddProvider: ValidateAndAddProvider,
    private val importBackup: ImportBackup,
    private val driveBackupSyncManager: DriveBackupSyncManager,
    private val providerQrPairingManager: ProviderQrPairingManager,
    private val settingsPreferences: com.streamvault.domain.settings.SettingsPreferences,
) : ViewModel() {

    enum class OnboardingCompletion {
        NONE,
        READY,
        SAVED_RESUMING
    }

    enum class SetupSourceType {
        XTREAM,
        STALKER,
        M3U,
        JELLYFIN
    }

    private val _uiState = MutableStateFlow(ProviderSetupState())
    val uiState: StateFlow<ProviderSetupState> = _uiState.asStateFlow()
    // null until the saved providers have loaded: cleanup must never run without an
    // authoritative set of files that saved providers still reference.
    private val _knownLocalM3uUrls = MutableStateFlow<Set<String>?>(null)
    val knownLocalM3uUrls: StateFlow<Set<String>?> = _knownLocalM3uUrls.asStateFlow()
    val pairingState: StateFlow<ProviderQrPairingState> = providerQrPairingManager.state
    private var jellyfinQuickConnectJob: kotlinx.coroutines.Job? = null
    private var stalkerSetupJob: kotlinx.coroutines.Job? = null
    // Xtream, M3U and Jellyfin (password) connect/sync job, so the user can cancel it.
    private var providerSetupJob: kotlinx.coroutines.Job? = null
    private var pendingStalkerCommand: StalkerProviderSetupCommand? = null
    // A new provider this screen saved whose first sync failed; the next attempt replaces it.
    private var unsyncedProviderId: Long? = null

    init {
        viewModelScope.launch {
            providerRepository.getActiveProvider().collect { provider ->
                if (provider != null) {
                    _uiState.update { it.copy(hasExistingProvider = true) }
                }
            }
        }
        viewModelScope.launch {
            providerRepository.getProviders().collect { providers ->
                _knownLocalM3uUrls.value = providers
                    .mapNotNull { provider ->
                        provider.m3uUrl.takeIf { it.startsWith("file://") }
                    }
                    .toSet()
            }
        }
        viewModelScope.launch {
            driveBackupSyncManager.authState.collect { state ->
                _uiState.update {
                    it.copy(driveSignedIn = state is DriveAuthState.SignedIn)
                }
            }
        }
    }

    fun beginDriveSignIn(launcher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>) {
        viewModelScope.launch {
            when (val request = driveBackupSyncManager.beginSignIn()) {
                is DomainResult.Success -> {
                    val intent = request.data.intent as? android.content.Intent ?: return@launch
                    runCatching { launcher.launch(intent) }
                }
                is DomainResult.Error -> {
                    _uiState.update {
                        it.copy(error = appContext.getString(R.string.setup_drive_signin_unavailable, appContext.driveErrorText(request.message)))
                    }
                }
                is DomainResult.Loading -> Unit
            }
        }
    }

    fun startPhonePairing() {
        viewModelScope.launch {
            providerQrPairingManager.startPairing()
        }
    }

    fun stopPhonePairing() {
        val phoneStalkerReviewPending = providerQrPairingManager.state.value.pendingStalkerCommand != null
        providerQrPairingManager.clearPendingStalkerPrompt()
        if (phoneStalkerReviewPending) {
            pendingStalkerCommand = null
            _uiState.update {
                it.copy(
                    stalkerTransportChallenge = null,
                    stalkerVerificationInconclusive = null,
                )
            }
        }
        providerQrPairingManager.stopPairing()
    }

    fun presentPhonePairingStalkerPrompt(pairingState: ProviderQrPairingState) {
        val command = pairingState.pendingStalkerCommand ?: return
        pendingStalkerCommand = command
        _uiState.update {
            it.copy(
                isLoading = false,
                loginSuccess = false,
                onboardingCompletion = OnboardingCompletion.NONE,
                selectedTab = 1,
                name = command.name,
                serverUrl = command.portalUrl,
                username = command.username,
                password = command.password,
                stalkerMacAddress = command.macAddress,
                stalkerAuthMode = command.authMode,
                error = null,
                validationError = null,
                syncProgress = null,
                stalkerTransportChallenge = pairingState.stalkerTransportChallenge,
                stalkerVerificationInconclusive = pairingState.stalkerVerificationInconclusive,
            )
        }
    }

    /** The screen is observing pairing again: a submission that outlived the previous screen is re-attached. */
    fun attachPhonePairing() {
        providerQrPairingManager.attachScreen()
    }

    fun completePhonePairing(pairingState: ProviderQrPairingState) {
        // Handle a COMPLETE result once: it must not take over a later setup screen.
        providerQrPairingManager.consumeCompletion()
        if (_uiState.value.isEditing) return
        val providerId = pairingState.createdProviderId ?: return
        pairingState.syncError?.let { reason ->
            if (pairingState.createdNewProvider) unsyncedProviderId = providerId
            _uiState.update {
                it.copy(isLoading = false, error = reason, validationError = null, syncProgress = null)
            }
            return
        }
        viewModelScope.launch {
            val activeCombinedProfileId = if (pairingState.offerCombinedAttach) {
                (combinedM3uRepository.getActiveLiveSource().first()
                    as? ActiveLiveSource.CombinedM3uSource)?.profileId
            } else {
                null
            }
            val activeCombinedProfileName = activeCombinedProfileId?.let { profileId ->
                combinedM3uRepository.getProfile(profileId)?.name
            }
            val warning = pairingState.completionWarning?.takeIf(String::isNotBlank)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    loginSuccess = activeCombinedProfileId == null && warning == null,
                    onboardingCompletion = if (warning == null) {
                        OnboardingCompletion.READY
                    } else {
                        OnboardingCompletion.SAVED_RESUMING
                    },
                    createdProviderId = providerId,
                    createdProviderName = pairingState.createdProviderName,
                    pendingCombinedAttachProfileId = activeCombinedProfileId,
                    pendingCombinedAttachProfileName = activeCombinedProfileName,
                    completionWarning = warning,
                    error = null,
                    validationError = null,
                    syncProgress = null,
                )
            }
        }
    }

    fun completeDriveSignIn(intentData: android.content.Intent?) {
        viewModelScope.launch {
            when (val signIn = driveBackupSyncManager.completeSignIn(intentData)) {
                is DomainResult.Success -> Unit
                is DomainResult.Error -> {
                    _uiState.update {
                        it.copy(error = appContext.getString(R.string.setup_drive_signin_failed, appContext.driveErrorText(signIn.message)))
                    }
                }
                is DomainResult.Loading -> Unit
            }
        }
    }

    fun importBackupFromDrive() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingBackup = true,
                    driveBackupOptions = emptyList(),
                    syncProgress = appContext.getString(R.string.setup_drive_downloading),
                    validationError = null,
                    error = null,
                    pendingDriveCredentials = null
                )
            }
            when (val listResult = driveBackupSyncManager.listBackups()) {
                is DomainResult.Success -> {
                    if (listResult.data.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                isImportingBackup = false,
                                syncProgress = null,
                                pendingDriveCredentials = null,
                                error = appContext.getString(R.string.setup_drive_pull_no_backups),
                            )
                        }
                    } else if (listResult.data.size > 1) {
                        _uiState.update {
                            it.copy(
                                isImportingBackup = false,
                                syncProgress = null,
                                driveBackupOptions = listResult.data,
                            )
                        }
                    } else {
                        downloadBackupFromDrive(listResult.data.single().id)
                    }
                }
                is DomainResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isImportingBackup = false,
                            syncProgress = null,
                            driveBackupOptions = emptyList(),
                            pendingDriveCredentials = null,
                            error = appContext.getString(R.string.setup_drive_pull_failed, appContext.driveErrorText(listResult.message))
                        )
                    }
                }
                is DomainResult.Loading -> Unit
            }
        }
    }

    fun selectDriveBackup(snapshotId: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingBackup = true,
                    driveBackupOptions = emptyList(),
                    syncProgress = appContext.getString(R.string.setup_drive_downloading),
                    validationError = null,
                    error = null,
                    pendingDriveCredentials = null,
                )
            }
            downloadBackupFromDrive(snapshotId)
        }
    }

    fun dismissDriveBackupOptions() {
        _uiState.update { it.copy(driveBackupOptions = emptyList()) }
    }

    private suspend fun downloadBackupFromDrive(snapshotId: String) {
        when (val pullResult = driveBackupSyncManager.pullBackup(snapshotId)) {
            is DomainResult.Success -> {
                    // New bundles carry credentials with the exact backup
                    // snapshot. Legacy standalone backups fall back to the
                    // old companion credentials file.
                    val credentials = pullResult.data.credentials
                        ?: (driveBackupSyncManager.pullCredentials() as? DomainResult.Success)?.data
                    _uiState.update {
                        it.copy(
                            isImportingBackup = false,
                            driveBackupOptions = emptyList(),
                            pendingDriveCredentials = credentials,
                        )
                    }
                    inspectBackup(pullResult.data.localUriString, preserveDriveCredentials = true)
                }
                is DomainResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isImportingBackup = false,
                            syncProgress = null,
                            driveBackupOptions = emptyList(),
                            pendingDriveCredentials = null,
                            error = appContext.getString(R.string.setup_drive_pull_failed, appContext.driveErrorText(pullResult.message))
                        )
                    }
                }
                is DomainResult.Loading -> Unit
            }
    }

    fun loadProvider(id: Long) {
        viewModelScope.launch {
            val provider = providerRepository.getProvider(id)
            if (provider != null) {
                _uiState.update {
                    it.copy(
                        isEditing = true,
                        existingProviderId = id,
                        name = provider.name,
                        serverUrl = provider.serverUrl,
                        username = provider.username,
                        password = "",
                        m3uUrl = provider.m3uUrl,
                        httpUserAgent = provider.httpUserAgent,
                        httpHeaders = provider.httpHeaders,
                        stalkerMacAddress = provider.stalkerMacAddress,
                        stalkerAuthMode = provider.stalkerAuthMode,
                        stalkerDeviceProfile = provider.stalkerDeviceProfile,
                        stalkerDeviceTimezone = provider.stalkerDeviceTimezone,
                        stalkerDeviceLocale = provider.stalkerDeviceLocale,
                        stalkerSerialNumber = provider.stalkerSerialNumber,
                        stalkerDeviceId = provider.stalkerDeviceId,
                        stalkerDeviceId2 = provider.stalkerDeviceId2,
                        stalkerSignature = provider.stalkerSignature,
                        stalkerAdvancedOptionsJson = provider.stalkerAdvancedOptionsJson,
                        stalkerRequestedProfileId = provider.stalkerRequestedProfileId,
                        epgSyncMode = provider.epgSyncMode,
                        stalkerCatalogMode = provider.stalkerCatalogMode,
                        stalkerCatalogLoadOrder = ProviderStalkerAdvancedOptionsCodec.decode(provider.stalkerAdvancedOptionsJson).catalogLoadOrder,
                        xtreamLiveSyncMode = provider.xtreamLiveSyncMode,
                        guideSourcePolicy = provider.guideSourcePolicy,
                        channelLogoSourcePolicy = provider.channelLogoSourcePolicy,
                        hasCustomizedEpgSyncMode = true,
                        m3uVodClassificationEnabled = provider.m3uVodClassificationEnabled,
                        disabledContentSections = provider.disabledContentSections,
                        originalDisabledContentSections = provider.disabledContentSections,
                        originalGuideSourcePolicy = provider.guideSourcePolicy,
                        guidePolicyWhenOn = provider.guideSourcePolicy
                            .takeIf { policy -> policy != GuideSourcePolicy.DISABLED }
                            ?: ProviderSetupDefaults.guideSourcePolicy,
                        catalogLayout = provider.catalogLayout,
                        contentSwitchNotice = null,
                        selectedTab = when (provider.type) {
                            ProviderType.XTREAM_CODES -> 0
                            ProviderType.STALKER_PORTAL -> 1
                            ProviderType.M3U -> 2
                            ProviderType.JELLYFIN -> 3
                        },
                        m3uTab = if (provider.m3uUrl.startsWith("file://")) 1 else 0
                    )
                }
            }
        }
    }

    fun updateM3uTab(tab: Int) {
        _uiState.update { it.copy(m3uTab = tab) }
    }

    fun updateM3uVodClassificationEnabled(enabled: Boolean) {
        _uiState.update { it.copy(m3uVodClassificationEnabled = enabled) }
    }

    fun updateEpgSyncMode(mode: ProviderEpgSyncMode) {
        _uiState.update { it.copy(epgSyncMode = mode, hasCustomizedEpgSyncMode = true) }
    }

    fun updateStalkerCatalogMode(mode: StalkerCatalogMode) {
        _uiState.update { it.copy(stalkerCatalogMode = mode) }
    }

    fun updateStalkerCatalogLoadOrder(order: StalkerCatalogLoadOrder) {
        _uiState.update { it.copy(stalkerCatalogLoadOrder = order) }
    }

    fun updateStalkerRequestedProfile(profileId: String) {
        _uiState.update { it.copy(stalkerRequestedProfileId = profileId) }
    }

    fun updateXtreamLiveSyncMode(mode: ProviderXtreamLiveSyncMode) {
        _uiState.update { it.copy(xtreamLiveSyncMode = mode) }
    }

    fun updateGuideSourcePolicy(policy: GuideSourcePolicy) {
        _uiState.update {
            it.copy(
                guideSourcePolicy = policy,
                guidePolicyWhenOn = if (policy == GuideSourcePolicy.DISABLED) it.guidePolicyWhenOn else policy
            )
        }
    }

    /** Flips one Content switch (Xtream and Stalker). A refused change leaves the state as it was and shows a notice. */
    internal fun setContentSwitch(sourceType: SourceType, switch: ContentSwitch, enabled: Boolean) {
        if (!sourceType.showsContentSwitches()) return
        _uiState.update { state ->
            when (val change = state.changeContentSwitch(sourceType.contentProviderType(), switch, enabled)) {
                is ContentSwitchChange.Applied -> state.copy(
                    disabledContentSections = change.disabledContentSections,
                    guideSourcePolicy = change.guideSourcePolicy,
                    guidePolicyWhenOn = change.guidePolicyWhenOn,
                    contentSwitchNotice = null
                )
                ContentSwitchChange.LastSectionBlocked -> state.copy(contentSwitchNotice = ContentSwitchNotice.LAST_SECTION)
                // The Guide row already says it needs Live TV.
                ContentSwitchChange.GuideNeedsLive -> state.copy(contentSwitchNotice = null)
            }
        }
    }

    fun updateChannelLogoSourcePolicy(policy: ChannelLogoSourcePolicy) {
        _uiState.update { it.copy(channelLogoSourcePolicy = policy) }
    }

    fun applySourceDefaults(sourceType: SetupSourceType) {
        _uiState.update { current ->
            if (current.isEditing || current.hasCustomizedEpgSyncMode) {
                current
            } else {
                current.copy(
                    // Every source type starts with the same EPG mode today.
                    epgSyncMode = ProviderSetupDefaults.epgSyncMode
                )
            }
        }
    }

    fun loginStalker(
        portalUrl: String,
        macAddress: String,
        authMode: StalkerAuthMode,
        username: String,
        password: String,
        name: String,
        httpUserAgent: String,
        httpHeaders: String,
        deviceProfile: String,
        timezone: String,
        locale: String,
        serialNumber: String = "",
        deviceId: String = "",
        deviceId2: String = "",
        signature: String = "",
        stalkerAdvancedOptionsJson: String = "",
        requestedProfileId: String = StalkerCompatibilityProfileIds.AUTO,
        repairConnection: Boolean = false
    ) {
        val current = _uiState.value
        submitStalker(
            StalkerProviderSetupCommand(
                portalUrl = portalUrl,
                macAddress = macAddress,
                authMode = authMode,
                username = username,
                password = password,
                name = name,
                httpUserAgent = httpUserAgent,
                httpHeaders = httpHeaders,
                deviceProfile = deviceProfile,
                timezone = timezone,
                locale = locale,
                serialNumber = serialNumber,
                deviceId = deviceId,
                deviceId2 = deviceId2,
                signature = signature,
                stalkerAdvancedOptionsJson = stalkerAdvancedOptionsJson,
                repairConnection = repairConnection,
                requestedProfileId = requestedProfileId,
                epgSyncMode = current.epgSyncMode,
                catalogMode = current.stalkerCatalogMode,
                guideSourcePolicy = current.guideSourcePolicy,
                channelLogoSourcePolicy = current.channelLogoSourcePolicy,
                disabledContentSections = current.disabledContentSections,
                existingProviderId = current.existingProviderId.takeIf { current.isEditing }
            )
        )
    }

    fun acceptStalkerTransportChallenge() {
        val challenge = _uiState.value.stalkerTransportChallenge ?: return
        val command = pendingStalkerCommand ?: return
        providerQrPairingManager.clearPendingStalkerPrompt()
        if (challenge.reason == StalkerTransportChallengeReason.INVALID_TLS &&
            challenge.proposedSpkiSha256.isNullOrBlank()
        ) {
            _uiState.update {
                it.copy(
                    stalkerTransportChallenge = null,
                    error = appContext.getString(R.string.setup_error_certificate_unreadable)
                )
            }
            pendingStalkerCommand = null
            return
        }
        _uiState.update { it.copy(stalkerTransportChallenge = null) }
        pendingStalkerCommand = null
        submitStalker(command.copy(transportGrant = challenge.acceptedGrant()))
    }

    fun dismissStalkerTransportChallenge() {
        providerQrPairingManager.clearPendingStalkerPrompt()
        pendingStalkerCommand = null
        _uiState.update {
            it.copy(
                stalkerTransportChallenge = null,
                isLoading = false,
                syncProgress = null
            )
        }
    }

    fun saveStalkerWithoutVerification() {
        val command = pendingStalkerCommand ?: return
        providerQrPairingManager.clearPendingStalkerPrompt()
        pendingStalkerCommand = null
        _uiState.update { it.copy(stalkerVerificationInconclusive = null) }
        submitStalker(command.copy(saveWithoutVerification = true))
    }

    fun dismissStalkerVerificationInconclusive() {
        providerQrPairingManager.clearPendingStalkerPrompt()
        pendingStalkerCommand = null
        _uiState.update {
            it.copy(
                stalkerVerificationInconclusive = null,
                isLoading = false,
                syncProgress = null
            )
        }
    }

    fun cancelStalkerSetup() {
        stalkerSetupJob?.cancel(ProviderSetupCancelledException())
        stalkerSetupJob = null
        pendingStalkerCommand = null
        _uiState.update {
            it.copy(
                isLoading = false,
                syncProgress = null,
                stalkerTransportChallenge = null,
                stalkerVerificationInconclusive = null
            )
        }
    }

    /** Another setup is starting: an earlier Quick Connect attempt and its code are over. */
    private fun dropQuickConnect() {
        jellyfinQuickConnectJob?.cancel(ProviderSetupCancelledException())
        jellyfinQuickConnectJob = null
        _uiState.update { it.copy(jellyfinQuickConnectCode = "") }
    }

    private fun submitStalker(command: StalkerProviderSetupCommand) {
        dropQuickConnect()
        _uiState.update {
            it.copy(
                validationError = null,
                error = null,
                completionWarning = null,
                onboardingCompletion = OnboardingCompletion.NONE,
                loginSuccess = false,
                stalkerTransportChallenge = null,
                stalkerVerificationInconclusive = null
            )
        }
        stalkerSetupJob?.cancel()
        stalkerSetupJob = viewModelScope.launch {
            _uiState.update {
                it.copy(isLoading = true, validationError = null, syncProgress = appContext.getString(R.string.setup_connecting))
            }
            val idsBefore = savedProviderIds()

            val setupResult = validateAndAddProvider.loginStalker(
                command,
                onProgress = { progress ->
                    // A late callback from a cancelled or replaced job must not revive the progress dialog.
                    if (isActive) {
                        val text = ProviderSetupProgressMessages.format(appContext, progress)
                        _uiState.update { it.copy(syncProgress = text) }
                    }
                }
            )
            // A user Cancel (or a replaced submit) must not surface as a setup error.
            ensureActive()
            if (showSyncFailure(setupResult, command.existingProviderId, idsBefore)) {
                pendingStalkerCommand = null
                return@launch
            }
            when (val result = setupResult) {
                is ValidateAndAddProviderResult.Success -> {
                    pendingStalkerCommand = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = true,
                            onboardingCompletion = OnboardingCompletion.READY,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.SavedWithWarning -> {
                    pendingStalkerCommand = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = false,
                            onboardingCompletion = OnboardingCompletion.SAVED_RESUMING,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            completionWarning = result.warning,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.ValidationError -> {
                    pendingStalkerCommand = null
                    _uiState.update {
                        it.copy(isLoading = false, validationError = ProviderInputMessages.format(appContext, result), error = null, syncProgress = null)
                    }
                }
                is ValidateAndAddProviderResult.TransportConsentRequired -> {
                    pendingStalkerCommand = command
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            syncProgress = null,
                            error = null,
                            validationError = null,
                            stalkerTransportChallenge = result.challenge
                        )
                    }
                }
                is ValidateAndAddProviderResult.VerificationInconclusive -> {
                    pendingStalkerCommand = command
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            syncProgress = null,
                            error = null,
                            validationError = null,
                            stalkerVerificationInconclusive = result.message
                        )
                    }
                }
                is ValidateAndAddProviderResult.Error -> {
                    pendingStalkerCommand = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ProviderSetupErrorMessages.stalker(appContext, result),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
            }
        }
    }

    fun loginXtream(
        serverUrl: String,
        username: String,
        password: String,
        name: String,
        httpUserAgent: String,
        httpHeaders: String
    ) {
        _uiState.update {
            it.copy(
                validationError = null,
                error = null,
                completionWarning = null,
                onboardingCompletion = OnboardingCompletion.NONE,
                loginSuccess = false
            )
        }

        dropQuickConnect()
        providerSetupJob?.cancel()
        providerSetupJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, validationError = null, syncProgress = appContext.getString(R.string.setup_connecting)) }
            val existingId = if (_uiState.value.isEditing) _uiState.value.existingProviderId else null

            val idsBefore = savedProviderIds()

            val setupResult = validateAndAddProvider.loginXtream(
                XtreamProviderSetupCommand(
                    serverUrl = serverUrl,
                    username = username,
                    password = password,
                    name = name,
                    httpUserAgent = httpUserAgent,
                    httpHeaders = httpHeaders,
                    epgSyncMode = _uiState.value.epgSyncMode,
                    xtreamLiveSyncMode = _uiState.value.xtreamLiveSyncMode,
                    guideSourcePolicy = _uiState.value.guideSourcePolicy,
                    channelLogoSourcePolicy = _uiState.value.channelLogoSourcePolicy,
                    disabledContentSections = _uiState.value.disabledContentSections,
                    existingProviderId = existingId
                ),
                onProgress = { progress ->
                    // A late callback from a cancelled or replaced job must not revive the progress dialog.
                    if (isActive) {
                        val text = ProviderSetupProgressMessages.format(appContext, progress)
                        _uiState.update { it.copy(syncProgress = text) }
                    }
                }
            )
            // A user Cancel (or a replaced submit) must not surface as a setup error.
            ensureActive()
            if (showSyncFailure(setupResult, existingId, idsBefore)) return@launch
            when (val result = setupResult) {
                is ValidateAndAddProviderResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = true,
                            onboardingCompletion = OnboardingCompletion.READY,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.SavedWithWarning -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = false,
                            onboardingCompletion = OnboardingCompletion.SAVED_RESUMING,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            completionWarning = result.warning,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.ValidationError -> {
                    _uiState.update {
                        it.copy(isLoading = false, validationError = ProviderInputMessages.format(appContext, result), error = null, syncProgress = null)
                    }
                }
                is ValidateAndAddProviderResult.TransportConsentRequired,
                is ValidateAndAddProviderResult.VerificationInconclusive -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = appContext.getString(R.string.setup_error_transport_warning_non_stalker),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ProviderSetupErrorMessages.xtream(appContext, result),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
            }
        }
    }

    fun addM3u(url: String, name: String, httpUserAgent: String, httpHeaders: String) {
        _uiState.update {
            it.copy(
                validationError = null,
                error = null,
                completionWarning = null,
                onboardingCompletion = OnboardingCompletion.NONE,
                loginSuccess = false
            )
        }

        if (url.isBlank()) {
            _uiState.update {
                it.copy(validationError = if (_uiState.value.m3uTab == 0) appContext.getString(R.string.setup_error_enter_m3u_url) else appContext.getString(R.string.setup_error_select_file))
            }
            return
        }

        dropQuickConnect()
        providerSetupJob?.cancel()
        providerSetupJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, validationError = null, syncProgress = appContext.getString(R.string.setup_validating)) }
            val existingId = if (_uiState.value.isEditing) _uiState.value.existingProviderId else null

            val idsBefore = savedProviderIds()

            val setupResult = validateAndAddProvider.addM3u(
                M3uProviderSetupCommand(
                    url = url,
                    name = name,
                    httpUserAgent = httpUserAgent,
                    httpHeaders = httpHeaders,
                    epgSyncMode = _uiState.value.epgSyncMode,
                    m3uVodClassificationEnabled = _uiState.value.m3uVodClassificationEnabled,
                    guideSourcePolicy = _uiState.value.guideSourcePolicy,
                    channelLogoSourcePolicy = _uiState.value.channelLogoSourcePolicy,
                    // No Content switches for this type: keep what is stored (nothing for a new provider).
                    disabledContentSections = _uiState.value.originalDisabledContentSections,
                    existingProviderId = existingId
                ),
                onProgress = { progress ->
                    // A late callback from a cancelled or replaced job must not revive the progress dialog.
                    if (isActive) {
                        val text = ProviderSetupProgressMessages.format(appContext, progress)
                        _uiState.update { it.copy(syncProgress = text) }
                    }
                }
            )
            // A user Cancel (or a replaced submit) must not surface as a setup error.
            ensureActive()
            if (showSyncFailure(setupResult, existingId, idsBefore)) return@launch
            when (val result = setupResult) {
                is ValidateAndAddProviderResult.Success -> {
                    // Only prompt to attach to the active combined profile for newly created
                    // providers; edits should never re-trigger the attach dialog because the
                    // decision was already made when the provider was first onboarded.
                    val activeCombinedProfileId = if (existingId == null && result.provider.type.isCombinable) {
                        (combinedM3uRepository.getActiveLiveSource().first()
                            as? ActiveLiveSource.CombinedM3uSource)?.profileId
                    } else {
                        null
                    }
                    val activeCombinedProfileName = activeCombinedProfileId?.let { profileId ->
                        combinedM3uRepository.getProfile(profileId)?.name
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = activeCombinedProfileId == null,
                            onboardingCompletion = OnboardingCompletion.READY,
                            createdProviderId = result.provider.id,
                            createdProviderName = result.provider.name,
                            pendingCombinedAttachProfileId = activeCombinedProfileId,
                            pendingCombinedAttachProfileName = activeCombinedProfileName,
                            error = null,
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.SavedWithWarning -> {
                    // Same combined-attach guard: only for new providers, not edits.
                    val activeCombinedProfileId = if (existingId == null && result.provider.type.isCombinable) {
                        (combinedM3uRepository.getActiveLiveSource().first()
                            as? ActiveLiveSource.CombinedM3uSource)?.profileId
                    } else {
                        null
                    }
                    val activeCombinedProfileName = activeCombinedProfileId?.let { profileId ->
                        combinedM3uRepository.getProfile(profileId)?.name
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = false,
                            onboardingCompletion = OnboardingCompletion.SAVED_RESUMING,
                            createdProviderId = result.provider.id,
                            createdProviderName = result.provider.name,
                            pendingCombinedAttachProfileId = activeCombinedProfileId,
                            pendingCombinedAttachProfileName = activeCombinedProfileName,
                            error = null,
                            validationError = null,
                            completionWarning = result.warning,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.ValidationError -> {
                    _uiState.update {
                        it.copy(isLoading = false, validationError = ProviderInputMessages.format(appContext, result), error = null, syncProgress = null)
                    }
                }
                is ValidateAndAddProviderResult.TransportConsentRequired,
                is ValidateAndAddProviderResult.VerificationInconclusive -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = appContext.getString(R.string.setup_error_transport_warning_non_stalker),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ProviderSetupErrorMessages.m3u(appContext, result),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
            }
        }
    }

    fun loginJellyfin(
        serverUrl: String,
        username: String,
        password: String,
        name: String
    ) {
        _uiState.update {
            it.copy(
                validationError = null,
                error = null,
                completionWarning = null,
                onboardingCompletion = OnboardingCompletion.NONE,
                loginSuccess = false
            )
        }

        dropQuickConnect()
        providerSetupJob?.cancel()
        providerSetupJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, validationError = null, syncProgress = appContext.getString(R.string.setup_connecting)) }
            val existingId = if (_uiState.value.isEditing) _uiState.value.existingProviderId else null

            val idsBefore = savedProviderIds()

            val setupResult = validateAndAddProvider.loginJellyfin(
                JellyfinProviderSetupCommand(
                    serverUrl = serverUrl,
                    username = username,
                    password = password,
                    name = name,
                    // No Content switches for this type: keep what is stored (nothing for a new provider).
                    disabledContentSections = _uiState.value.originalDisabledContentSections,
                    existingProviderId = existingId
                ),
                onProgress = { progress ->
                    // A late callback from a cancelled or replaced job must not revive the progress dialog.
                    if (isActive) {
                        val text = ProviderSetupProgressMessages.format(appContext, progress)
                        _uiState.update { it.copy(syncProgress = text) }
                    }
                }
            )
            // A user Cancel (or a replaced submit) must not surface as a setup error.
            ensureActive()
            if (showSyncFailure(setupResult, existingId, idsBefore)) return@launch
            when (val result = setupResult) {
                is ValidateAndAddProviderResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = true,
                            onboardingCompletion = OnboardingCompletion.READY,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.SavedWithWarning -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = false,
                            onboardingCompletion = OnboardingCompletion.SAVED_RESUMING,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            completionWarning = result.warning,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.ValidationError -> {
                    _uiState.update {
                        it.copy(isLoading = false, validationError = ProviderInputMessages.format(appContext, result), error = null, syncProgress = null)
                    }
                }
                is ValidateAndAddProviderResult.TransportConsentRequired,
                is ValidateAndAddProviderResult.VerificationInconclusive -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = appContext.getString(R.string.setup_error_transport_warning_non_stalker),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ProviderSetupErrorMessages.jellyfin(appContext, result),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
            }
        }
    }

    fun loginJellyfinQuickConnect(
        serverUrl: String,
        name: String
    ) {
        _uiState.update {
            it.copy(
                validationError = null,
                error = null,
                completionWarning = null,
                onboardingCompletion = OnboardingCompletion.NONE,
                loginSuccess = false
            )
        }

        dropQuickConnect()
        jellyfinQuickConnectJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, validationError = null, syncProgress = appContext.getString(R.string.setup_connecting)) }
            val existingId = if (_uiState.value.isEditing) _uiState.value.existingProviderId else null

            val idsBefore = savedProviderIds()

            val setupResult = validateAndAddProvider.loginJellyfinQuickConnect(
                JellyfinQuickConnectProviderSetupCommand(
                    serverUrl = serverUrl,
                    name = name,
                    existingProviderId = existingId
                ),
                onCode = { code ->
                    if (isActive) _uiState.update {
                        it.copy(jellyfinQuickConnectCode = code, syncProgress = appContext.getString(R.string.setup_jellyfin_waiting_approval), isLoading = false)
                    }
                },
                onProgress = { progress ->
                    // A late callback from a cancelled or replaced job must not revive the progress dialog.
                    if (isActive) {
                        val text = ProviderSetupProgressMessages.format(appContext, progress)
                        _uiState.update { it.copy(syncProgress = text) }
                    }
                }
            )
            // A user Cancel (or a replaced submit) must not surface as a setup error.
            ensureActive()
            // Quick Connect is over however it ended: the code must not stay on screen.
            _uiState.update { it.copy(jellyfinQuickConnectCode = "") }
            if (showSyncFailure(setupResult, existingId, idsBefore)) return@launch
            when (val result = setupResult) {
                is ValidateAndAddProviderResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = true,
                            onboardingCompletion = OnboardingCompletion.READY,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.SavedWithWarning -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loginSuccess = false,
                            onboardingCompletion = OnboardingCompletion.SAVED_RESUMING,
                            createdProviderId = result.provider.id,
                            error = null,
                            validationError = null,
                            completionWarning = result.warning,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.ValidationError -> {
                    _uiState.update {
                        it.copy(isLoading = false, validationError = ProviderInputMessages.format(appContext, result), error = null, syncProgress = null)
                    }
                }
                is ValidateAndAddProviderResult.TransportConsentRequired,
                is ValidateAndAddProviderResult.VerificationInconclusive -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = appContext.getString(R.string.setup_error_transport_warning_non_stalker),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
                is ValidateAndAddProviderResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = ProviderSetupErrorMessages.jellyfin(appContext, result),
                            validationError = null,
                            syncProgress = null
                        )
                    }
                }
            }
        }
    }

    /**
     * Cancels whichever connect/sync job is running for the current setup (Xtream, M3U,
     * Jellyfin password, Jellyfin Quick Connect or Stalker) and closes the progress dialog.
     */
    fun cancelProviderSetup() {
        // The explicit cause lets the repository discard a brand-new, never-activated provider row.
        providerSetupJob?.cancel(ProviderSetupCancelledException())
        providerSetupJob = null
        if (jellyfinQuickConnectJob != null || _uiState.value.jellyfinQuickConnectCode.isNotBlank()) {
            cancelJellyfinQuickConnect()
        }
        cancelStalkerSetup()
    }

    fun cancelJellyfinQuickConnect() {
        jellyfinQuickConnectJob?.cancel(ProviderSetupCancelledException())
        jellyfinQuickConnectJob = null
        _uiState.update {
            it.copy(
                syncProgress = null,
                jellyfinQuickConnectCode = "",
                isLoading = false,
                error = null,
                validationError = null
            )
        }
    }

    fun inspectBackup(uriString: String, preserveDriveCredentials: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    syncProgress = appContext.getString(R.string.setup_reading_backup),
                    validationError = null,
                    error = null,
                    pendingDriveCredentials = if (preserveDriveCredentials) {
                        it.pendingDriveCredentials
                    } else {
                        null
                    }
                )
            }
            val result = importBackup.inspect(InspectBackupCommand(uriString))
            _uiState.update { state ->
                when (result) {
                    is InspectBackupResult.Error -> state.copy(
                        syncProgress = null,
                        pendingDriveCredentials = null,
                        error = appContext.getString(R.string.setup_import_failed, BackupImportMessages.issue(appContext, result.issue))
                    )

                    is InspectBackupResult.Success -> state.copy(
                        syncProgress = null,
                        pendingBackupUri = result.uriString,
                        backupPreview = result.preview,
                        backupImportPlan = result.defaultPlan
                    )
                }
            }
        }
    }

    fun dismissBackupPreview() {
        _uiState.update {
            it.copy(
                backupPreview = null,
                pendingBackupUri = null,
                backupImportPlan = BackupImportPlan(),
                pendingDriveCredentials = null,
                backupPinPromptVisible = false,
                backupPinRejected = false,
                backupPinLockoutRemainingMs = 0L
            )
        }
    }

    fun setBackupConflictStrategy(strategy: BackupConflictStrategy) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(conflictStrategy = strategy)) }
    }

    fun setImportPreferences(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importPreferences = enabled)) }
    }

    fun setImportProviders(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importProviders = enabled)) }
    }

    fun setImportSavedLibrary(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importSavedLibrary = enabled)) }
    }

    fun setImportPlaybackHistory(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importPlaybackHistory = enabled)) }
    }

    fun setImportMultiViewPresets(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importMultiViewPresets = enabled)) }
    }

    fun setImportRecordingSchedules(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importRecordingSchedules = enabled)) }
    }

    fun setImportStremioAddons(enabled: Boolean) {
        _uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importStremioAddons = enabled)) }
    }

    /**
     * Confirms the pending import. When the device has a parental PIN and the plan could loosen
     * parental controls (change the PIN or remove locks), the import needs the current PIN:
     * the first call without [pin] opens the PIN prompt, and a wrong or locked-out PIN keeps it
     * open with an error.
     */
    fun confirmBackupImport(pin: String? = null) {
        val state = _uiState.value
        if (state.isImportingBackup || state.pendingBackupUri == null) return
        if (!state.backupImportPlan.canLoosenParentalControls) {
            startBackupImport(parentalVerified = false)
            return
        }
        viewModelScope.launch {
            if (!settingsPreferences.hasParentalPin.first()) {
                startBackupImport(parentalVerified = false)
                return@launch
            }
            if (pin == null) {
                _uiState.update { it.copy(backupPinPromptVisible = true, backupPinRejected = false, backupPinLockoutRemainingMs = 0L) }
                return@launch
            }
            if (settingsPreferences.verifyParentalPin(pin)) {
                _uiState.update { it.copy(backupPinPromptVisible = false, backupPinRejected = false, backupPinLockoutRemainingMs = 0L) }
                startBackupImport(parentalVerified = true)
            } else {
                _uiState.update {
                    it.copy(
                        backupPinPromptVisible = true,
                        backupPinRejected = true,
                        backupPinLockoutRemainingMs = settingsPreferences.parentalPinLockoutRemainingMs()
                    )
                }
            }
        }
    }

    fun dismissBackupPinPrompt() {
        _uiState.update { it.copy(backupPinPromptVisible = false, backupPinRejected = false, backupPinLockoutRemainingMs = 0L) }
    }

    private fun startBackupImport(parentalVerified: Boolean) {
        var capturedUri: String? = null
        var capturedPlan: BackupImportPlan? = null
        _uiState.update { state ->
            if (state.isImportingBackup || state.pendingBackupUri == null) return@update state
            val plan = state.backupImportPlan
            if (!plan.importPreferences && !plan.importProviders && !plan.importSavedLibrary &&
                !plan.importPlaybackHistory && !plan.importMultiViewPresets && !plan.importRecordingSchedules &&
                !plan.importStremioAddons
            ) {
                return@update state.copy(error = appContext.getString(R.string.setup_import_select_section))
            }
            capturedUri = state.pendingBackupUri
            // Drive credentials are applied inside the import whenever the providers were committed,
            // including a PARTIAL outcome.
            capturedPlan = plan.copy(
                parentalVerified = parentalVerified,
                providerCredentials = state.pendingDriveCredentials.orEmpty()
            )
            state.copy(
                isImportingBackup = true,
                syncProgress = null,
                validationError = null,
                error = null
            )
        }
        val uriString = capturedUri ?: return
        val plan = capturedPlan ?: return
        viewModelScope.launch {
            val result = importBackup.confirm(ImportBackupCommand(uriString, plan))
            val outcome = (result as? ImportBackupResult.Success)?.result?.outcome
            // Same predicate as the Settings restore path: WAITING_FOR_SYNC is a committed restore
            // whose references resolve after the provider syncs, so Drive passwords must be applied.
            val completed = outcome == BackupRestoreOutcome.COMPLETE ||
                outcome == BackupRestoreOutcome.WAITING_FOR_SYNC
            val hasProviders = if (completed) {
                providerRepository.getProviders().first().isNotEmpty()
            } else {
                false
            }
            _uiState.update { state ->
                state.copy(
                    isImportingBackup = false,
                    syncProgress = null,
                    backupPreview = if (completed) null else state.backupPreview,
                    pendingBackupUri = if (completed) null else state.pendingBackupUri,
                    backupImportPlan = if (completed) BackupImportPlan() else state.backupImportPlan,
                    // Cleartext passwords are dropped once the restore finished; kept after a partial
                    // outcome only so a retry can apply them again.
                    pendingDriveCredentials = if (completed) null else state.pendingDriveCredentials,
                    backupImportSuccess = hasProviders,
                    error = if (result is ImportBackupResult.Error) {
                        appContext.getString(R.string.setup_import_failed, BackupImportMessages.issue(appContext, result.issue))
                    } else if (!completed) {
                        // PARTIAL / FAILED_BEFORE_COMMIT: stay on this screen with the preview and
                        // pending Drive credentials kept so the user can retry the restore.
                        BackupImportSummaryFormatter.format(appContext, (result as ImportBackupResult.Success).result)
                    } else if (!hasProviders) {
                        appContext.getString(R.string.setup_import_no_providers)
                    } else {
                        null
                    }
                )
            }
        }
    }

    fun attachCreatedProviderToCombined() {
        val profileId = _uiState.value.pendingCombinedAttachProfileId ?: return
        val providerId = _uiState.value.createdProviderId ?: return
        viewModelScope.launch {
            combinedM3uRepository.addProvider(profileId, providerId)
            combinedM3uRepository.setActiveLiveSource(ActiveLiveSource.CombinedM3uSource(profileId))
            _uiState.update {
                it.copy(
                    pendingCombinedAttachProfileId = null,
                    pendingCombinedAttachProfileName = null,
                    loginSuccess = it.onboardingCompletion == OnboardingCompletion.READY
                )
            }
        }
    }

    fun skipCreatedProviderCombinedAttach() {
        _uiState.update {
            it.copy(
                pendingCombinedAttachProfileId = null,
                pendingCombinedAttachProfileName = null,
                loginSuccess = it.onboardingCompletion == OnboardingCompletion.READY
            )
        }
    }

    private suspend fun savedProviderIds(): Set<Long> =
        providerRepository.getProviders().first().mapTo(mutableSetOf()) { it.id }

    /**
     * Keeps setup open with the reason when the sync of the saved provider failed, and drops the
     * provider an earlier failed attempt left behind. Returns false when there is nothing to report.
     */
    private suspend fun showSyncFailure(
        result: ValidateAndAddProviderResult,
        existingId: Long?,
        idsBefore: Set<Long>
    ): Boolean {
        val saved = when (result) {
            is ValidateAndAddProviderResult.Success -> result.provider
            is ValidateAndAddProviderResult.SavedWithWarning -> result.provider
            else -> return false
        }
        val failure = (result as? ValidateAndAddProviderResult.SavedWithWarning)?.syncFailure
        if (existingId == null) {
            val previous = unsyncedProviderId
            // Never a provider that existed before this screen: the address may match one.
            val createdHere = saved.id !in idsBefore || saved.id == previous
            if (previous != null && previous != saved.id) deleteIfNeverSynced(previous)
            unsyncedProviderId = saved.id.takeIf { failure != null && createdHere }
        }
        if (failure == null) return false
        val reason = ProviderSetupErrorMessages.syncFailure(appContext, failure, saved.type)
        _uiState.update {
            it.copy(
                isLoading = false,
                error = if (existingId == null) {
                    reason
                } else {
                    appContext.getString(R.string.setup_error_edit_refresh_failed, reason)
                },
                validationError = null,
                syncProgress = null
            )
        }
        return true
    }

    private suspend fun deleteIfNeverSynced(providerId: Long) {
        val provider = providerRepository.getProvider(providerId) ?: return
        if (!provider.isActive && provider.lastSyncedAt == 0L) providerRepository.deleteProvider(providerId)
    }

    fun dismissCompletionWarning() {
        _uiState.update { it.copy(completionWarning = null) }
    }

}

data class ProviderSetupState(
    val isLoading: Boolean = false,
    val loginSuccess: Boolean = false,
    val onboardingCompletion: ProviderSetupViewModel.OnboardingCompletion = ProviderSetupViewModel.OnboardingCompletion.NONE,
    val backupImportSuccess: Boolean = false,
    val hasExistingProvider: Boolean = false,
    val error: String? = null,
    val validationError: String? = null,
    val completionWarning: String? = null,
    val syncProgress: String? = null,
    val isEditing: Boolean = false,
    val existingProviderId: Long? = null,
    val selectedTab: Int = 0,
    val m3uTab: Int = 0,
    val name: String = "",
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val m3uUrl: String = "",
    val httpUserAgent: String = "",
    val httpHeaders: String = "",
    val stalkerMacAddress: String = "",
    val stalkerAuthMode: StalkerAuthMode = StalkerAuthMode.AUTO,
    val stalkerDeviceProfile: String = "",
    val stalkerDeviceTimezone: String = "",
    val stalkerDeviceLocale: String = "",
    val stalkerSerialNumber: String = "",
    val stalkerDeviceId: String = "",
    val stalkerDeviceId2: String = "",
    val stalkerSignature: String = "",
    val stalkerAdvancedOptionsJson: String = "",
    val stalkerTransportChallenge: StalkerTransportChallenge? = null,
    val stalkerVerificationInconclusive: String? = null,
    val stalkerRequestedProfileId: String = StalkerCompatibilityProfileIds.AUTO,
    val jellyfinQuickConnectCode: String = "",
    val createdProviderId: Long? = null,
    val createdProviderName: String? = null,
    val pendingCombinedAttachProfileId: Long? = null,
    val pendingCombinedAttachProfileName: String? = null,
    val isImportingBackup: Boolean = false,
    val backupPinPromptVisible: Boolean = false,
    val backupPinRejected: Boolean = false,
    val backupPinLockoutRemainingMs: Long = 0L,
    val backupPreview: BackupPreview? = null,
    val pendingBackupUri: String? = null,
    val backupImportPlan: BackupImportPlan = BackupImportPlan(),
    val pendingDriveCredentials: List<ProviderCredentials>? = null,
    val driveSignedIn: Boolean = false,
    val driveBackupOptions: List<DriveBackupSnapshot> = emptyList(),
    val epgSyncMode: ProviderEpgSyncMode = ProviderSetupDefaults.epgSyncMode,
    val stalkerCatalogMode: StalkerCatalogMode = ProviderSetupDefaults.stalkerCatalogMode,
    val stalkerCatalogLoadOrder: StalkerCatalogLoadOrder = ProviderSetupDefaults.stalkerCatalogLoadOrder,
    val xtreamLiveSyncMode: ProviderXtreamLiveSyncMode = ProviderSetupDefaults.xtreamLiveSyncMode,
    val guideSourcePolicy: GuideSourcePolicy = ProviderSetupDefaults.guideSourcePolicy,
    val channelLogoSourcePolicy: ChannelLogoSourcePolicy = ProviderSetupDefaults.channelLogoSourcePolicy,
    val hasCustomizedEpgSyncMode: Boolean = false,
    val m3uVodClassificationEnabled: Boolean = ProviderSetupDefaults.m3uVodClassificationEnabled,
    /** Written by the Content switches (Xtream and Stalker); loaded on edit and sent in every setup command. */
    val disabledContentSections: Set<com.streamvault.domain.model.ProviderContentSection>? = null,
    /** Values when the edit started; Save asks before deleting the data of a section turned off since. */
    val originalDisabledContentSections: Set<com.streamvault.domain.model.ProviderContentSection>? = null,
    val originalGuideSourcePolicy: GuideSourcePolicy = ProviderSetupDefaults.guideSourcePolicy,
    /** The guide source the Guide switch restores when it is turned back on. */
    val guidePolicyWhenOn: GuideSourcePolicy = ProviderSetupDefaults.guideSourcePolicy,
    /** Unknown for a new provider; decides whether Movies and Series share one switch. */
    val catalogLayout: com.streamvault.domain.model.CatalogLayout = com.streamvault.domain.model.CatalogLayout.UNKNOWN,
    /** Shown under the Content switches when a change was refused. */
    val contentSwitchNotice: ContentSwitchNotice? = null
)

enum class ContentSwitchNotice { LAST_SECTION }
