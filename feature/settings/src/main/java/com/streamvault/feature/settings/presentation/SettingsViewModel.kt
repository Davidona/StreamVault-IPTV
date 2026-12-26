package com.streamvault.feature.settings.presentation

import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import com.streamvault.domain.settings.SavedPlaybackQualityLimit
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.AppTextSize
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.feature.settings.R
import com.streamvault.feature.settings.api.SettingsAppUpdatePort
import com.streamvault.feature.settings.api.SettingsDiagnosticsPort
import com.streamvault.feature.settings.api.SettingsCrashReport
import com.streamvault.feature.settings.api.SettingsSurfaceRefreshPort
import com.streamvault.domain.model.LiveTvChannelMode
import com.streamvault.domain.model.LiveTvQuickFilterVisibilityMode
import com.streamvault.domain.model.VodViewMode
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.settings.PlaybackQualityProfile
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.SettingsOperations
import com.streamvault.domain.settings.SettingsSyncSection
import com.streamvault.domain.settings.SettingsXtreamIndexJob
import com.streamvault.domain.model.VodCategoryLoadMode
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupManager
import com.streamvault.domain.manager.BackupPreview
import com.streamvault.domain.manager.BackupRestoreStatusStore
import com.streamvault.domain.manager.DriveBackupSyncManager
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.OpenSubtitlesAccountManager
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.AppLandingDestination
import com.streamvault.domain.model.AppTimeFormat
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.ExternalPlaybackMode
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderAvailabilityResult
import com.streamvault.domain.model.ProviderAvailabilityStatus
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingStorageConfig
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.RemoteColorButton
import com.streamvault.domain.model.RemoteShortcutProfile
import com.streamvault.domain.model.RemoteShortcutSelection
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.provider.DEFAULT_M3U_CATCH_UP_QUERY_FORMAT
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.usecase.ExportBackup
import com.streamvault.domain.usecase.ExportBackupCommand
import com.streamvault.domain.usecase.ExportBackupResult
import com.streamvault.domain.usecase.ImportBackup
import com.streamvault.domain.usecase.ImportBackupCommand
import com.streamvault.domain.usecase.ImportBackupResult
import com.streamvault.domain.usecase.InspectBackupCommand
import com.streamvault.domain.usecase.InspectBackupResult
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderAvailabilityRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.usecase.SyncProvider
import com.streamvault.domain.usecase.SyncProviderCommand
import com.streamvault.domain.usecase.SyncProviderResult
import com.streamvault.player.AudioCompatibilityMemoryStore
import com.streamvault.player.playback.AudioDeviceCapabilityProber
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.math.max
import javax.inject.Inject

private const val PROVIDER_AVAILABILITY_STALE_AFTER_MILLIS = 5 * 60 * 1000L

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel @Inject constructor(
    @ApplicationContext application: Context,
    private val providerRepository: ProviderRepository,
    private val providerAvailabilityRepository: ProviderAvailabilityRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val categoryRepository: CategoryRepository,
    private val channelRepository: ChannelRepository,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
    private val settingsOperations: SettingsOperations,
    private val preferencesRepository: SettingsPreferences,
    private val internetSpeedTestRunner: InternetSpeedTestRunner,
    private val backupManager: BackupManager,
    private val backupRestoreStatusStore: BackupRestoreStatusStore,
    private val driveBackupSyncManager: DriveBackupSyncManager,
    private val recordingManager: RecordingManager,
    private val parentalControlManager: ParentalControlManager,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val playbackHistoryRepository: com.streamvault.domain.repository.PlaybackHistoryRepository,
    private val surfaceRefreshPort: SettingsSurfaceRefreshPort,
    private val diagnosticsPort: SettingsDiagnosticsPort,
    private val syncProvider: SyncProvider,
    private val epgSourceRepository: com.streamvault.domain.repository.EpgSourceRepository,
    private val phoneAddSession: com.streamvault.domain.phone.PhoneAddSession,
    private val appUpdatePort: SettingsAppUpdatePort,
    private val getCustomCategories: GetCustomCategories,
    private val audioCompatibilityMemoryStore: AudioCompatibilityMemoryStore,
    private val openSubtitlesAccountManager: OpenSubtitlesAccountManager,
    private val watchProgressSyncSettings: WatchProgressSyncSettings,
) : ViewModel() {
    val phoneAddState = phoneAddSession.state

    fun startEpgPhoneAdd() {
        viewModelScope.launch { phoneAddSession.start(com.streamvault.domain.phone.PhoneAddKind.EPG) }
    }

    fun stopEpgPhoneAdd() = phoneAddSession.stop(com.streamvault.domain.phone.PhoneAddKind.EPG)
    private val appContext = application
    private val audioDeviceCapabilityProber = AudioDeviceCapabilityProber(appContext)
    private val exportBackup = ExportBackup(backupManager)
    private val importBackup = ImportBackup(backupManager)

    val automaticSyncConfiguration = preferencesRepository.automaticSyncConfiguration.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.streamvault.domain.sync.AutomaticSyncConfiguration())
    val automaticSyncStatuses = preferencesRepository.automaticSyncStatuses.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    fun observeAutomaticSyncMetadata(providerId: Long) = syncMetadataRepository.observeMetadata(providerId)
    fun setAutomaticSyncSettings(providerId: Long?, settings: com.streamvault.domain.sync.AutomaticSyncSettings?) {
        viewModelScope.launch {
            try { preferencesRepository.setAutomaticSyncSettings(providerId, settings) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { _uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_auto_sync_save_failed)) } }
        }
    }

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()
    val appTextSize = preferencesRepository.appTextSize.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), AppTextSize()
    )

    fun setAppTextSize(value: AppTextSize) {
        viewModelScope.launch { preferencesRepository.setAppTextSize(value) }
    }

    private val availabilityChecksInFlight = mutableSetOf<Long>()
    val playerLiveStreamFormatMode: StateFlow<LiveStreamFormatMode> =
        preferencesRepository.playerLiveStreamFormatMode.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = LiveStreamFormatMode.AUTO
        )
    val m3uCatchUpQueryFormat: StateFlow<String> = preferencesRepository.m3uCatchUpQueryFormat.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DEFAULT_M3U_CATCH_UP_QUERY_FORMAT
    )
    private val activeProviderIdFlow = providerRepository.getActiveProvider().map { it?.id }
    private val appUpdateActions = SettingsAppUpdateActions(
        appContext = application,
        preferencesRepository = preferencesRepository,
        appUpdatePort = appUpdatePort,
        uiState = _uiState
    )
    private val backupActions = SettingsBackupActions(
        exportBackup = exportBackup,
        importBackup = importBackup,
        uiState = _uiState,
        appContext = appContext,
        stremioAddonSectionLabel = { appContext.getString(R.string.settings_backup_section_stremio_addons) },
        loadRestoreProviders = { providerRepository.getProviders().first() },
        hasParentalPin = { preferencesRepository.hasParentalPin.first() },
        verifyParentalPin = { preferencesRepository.verifyParentalPin(it) }
    )
    private val driveBackupActions = SettingsDriveBackupActions(
        driveManager = driveBackupSyncManager,
        importBackup = importBackup,
        providerRepository = providerRepository,
        uiState = _uiState,
        appContext = appContext
    )
    private val recordingActions = SettingsRecordingActions(
        appContext = application,
        recordingManager = recordingManager,
        uiState = _uiState
    )
    private val providerActions: SettingsProviderActions = SettingsProviderActions(
        appContext = application,
        providerRepository = providerRepository,
        combinedM3uRepository = combinedM3uRepository,
        preferencesRepository = preferencesRepository,
        syncProvider = syncProvider,
        settingsOperations = settingsOperations,
        syncMetadataRepository = syncMetadataRepository,
        surfaceRefreshPort = surfaceRefreshPort,
        uiState = _uiState,
        onSyncRequested = { scope, provider ->
            syncActions.syncProviderNow(scope, provider)
        }
    )
    private val syncActions: SettingsSyncActions = SettingsSyncActions(
        appContext = application,
        settingsOperations = settingsOperations,
        surfaceRefreshPort = surfaceRefreshPort,
        uiState = _uiState,
        prepareRefresh = providerActions::prepareProviderRefresh,
        rebuildIndex = { scope, providerId ->
            providerActions.rebuildProviderIndex(scope, providerId)
        }
    )
    private val epgActions = SettingsEpgActions(
        epgSourceRepository = epgSourceRepository,
        uiState = _uiState,
        appContext = appContext
    )

    init {
        refreshCrashReport()
        audioDeviceCapabilityProber.start()
        viewModelScope.launch {
            audioDeviceCapabilityProber.capabilities.collect { capabilities ->
                _uiState.update { it.copy(audioDeviceCapabilities = capabilities) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.playerAudioStereoDownmixEnabled.collect { enabled ->
                _uiState.update { it.copy(playerAudioStereoDownmixEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            audioCompatibilityMemoryStore.blockedPassthroughMimeTypesFlow.collect { blocked ->
                _uiState.update { it.copy(blockedPassthroughMimeTypes = blocked) }
            }
        }
        viewModelScope.launch {
            openSubtitlesAccountManager.account.collect { account ->
                _uiState.update { it.copy(openSubtitlesAccount = account) }
            }
        }
        viewModelScope.launch {
            watchProgressSyncSettings.enabled.collect { enabled ->
                _uiState.update { it.copy(watchProgressSyncEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            watchProgressSyncSettings.lastSyncedAtMs.collect { lastAt ->
                _uiState.update { it.copy(watchProgressLastSyncedAtMs = lastAt) }
            }
        }
        registerPreferenceObservers()
        registerXtreamIndexJobObserver()
        registerXtreamLiveOnboardingObserver()
        registerSettingsAppUpdateObservers(
            scope = viewModelScope,
            preferencesRepository = preferencesRepository,
            appUpdateActions = appUpdateActions,
            appUpdatePort = appUpdatePort,
            uiState = _uiState
        )
        registerCombinedProfileObservers(
            scope = viewModelScope,
            combinedM3uRepository = combinedM3uRepository,
            uiState = _uiState
        )
        registerDerivedStateObservers(
            scope = viewModelScope,
            providerRepository = providerRepository,
            syncMetadataRepository = syncMetadataRepository,
            movieRepository = movieRepository,
            seriesRepository = seriesRepository,
            settingsOperations = settingsOperations,
            application = appContext,
            preferencesRepository = preferencesRepository,
            activeProviderIdFlow = activeProviderIdFlow,
            categoryRepository = categoryRepository,
            combinedM3uRepository = combinedM3uRepository,
            channelRepository = channelRepository,
            getCustomCategories = getCustomCategories,
            uiState = _uiState
        )
        registerRecordingObservers(
            scope = viewModelScope,
            recordingManager = recordingManager,
            preferencesRepository = preferencesRepository,
            uiState = _uiState
        )
        registerEpgObservers(
            scope = viewModelScope,
            epgSourceRepository = epgSourceRepository,
            preferencesRepository = preferencesRepository,
            uiState = _uiState
        )
        driveBackupActions.observeAuthState(viewModelScope)
        viewModelScope.launch {
            backupRestoreStatusStore.observeRestoreJobs().collect { jobs ->
                _uiState.update { it.copy(backupRestoreJobs = jobs) }
            }
        }
    }

    fun refreshCrashReport() {
        val report = diagnosticsPort.latestReport()
        _uiState.update { state ->
            state.copy(
                crashReport = report?.toUiModel() ?: CrashReportUiModel(),
                viewedCrashReport = state.viewedCrashReport?.let { report?.toUiModel() }
            )
        }
    }

    fun viewCrashReport() {
        refreshCrashReport()
        _uiState.update { state ->
            state.copy(viewedCrashReport = state.crashReport.takeIf { it.hasReport })
        }
    }

    fun dismissCrashReport() {
        _uiState.update { it.copy(viewedCrashReport = null) }
    }

    fun deleteCrashReport() {
        val deleted = diagnosticsPort.deleteLatestReport()
        _uiState.update {
            it.copy(
                crashReport = CrashReportUiModel(),
                viewedCrashReport = null,
                userMessage = if (deleted) {
                    appContext.getString(R.string.settings_crash_report_deleted)
                } else {
                    appContext.getString(R.string.settings_crash_report_delete_failed)
                }
            )
        }
    }

    private fun SettingsCrashReport.toUiModel(): CrashReportUiModel =
        CrashReportUiModel(
            timestamp = timestamp,
            exception = exception,
            fileName = fileName,
            content = content
        )

    private fun registerPreferenceObservers() {
        viewModelScope.launch {
            observeSettingsPreferenceSnapshot(
                providerRepository = providerRepository,
                activeProviderIdFlow = activeProviderIdFlow,
                preferencesRepository = preferencesRepository
            ).collect { snapshot ->
                val previousProviderIds = _uiState.value.providers.map { it.id }.toSet()
                val currentProviderIds = snapshot.providers.map { it.id }.toSet()
                _uiState.update { state ->
                    state.applyPreferenceSnapshot(
                        snapshot = snapshot,
                        isRemoteVersionNewer = appUpdatePort::isRemoteVersionNewer,
                    ).copy(
                        providerAvailabilityById = state.providerAvailabilityById
                            .filterKeys { providerId -> providerId in currentProviderIds }
                    )
                }
                val removedIds = previousProviderIds - currentProviderIds
                if (removedIds.isNotEmpty()) {
                    epgActions.cleanupEpgAssignmentsFor(removedIds)
                }
            }
        }
    }

    private var previousIndexWarnings = emptySet<SettingsSyncWarning>()

    private fun registerXtreamIndexJobObserver() {
        viewModelScope.launch {
            settingsOperations.observeXtreamIndexJobs().collect { jobs ->
                val jobWarningsByProvider = jobs
                    .groupBy { it.providerId }
                    .mapValues { (_, providerJobs) ->
                        providerJobs.mapNotNull { job -> job.toSettingsWarning() }
                    }
                    .filterValues { it.isNotEmpty() }
                val outdatedWarnings = previousIndexWarnings
                previousIndexWarnings = jobWarningsByProvider.values.flatten().toSet()

                _uiState.update { state ->
                    val providerIds = state.providers.map { it.id }.toSet()
                    val completedSectionsByProvider = jobs
                        .filter { it.state in setOf("SUCCESS", "COMPLETE") }
                        .groupBy { it.providerId }
                        .mapValues { (_, providerJobs) -> providerJobs.mapNotNull { job ->
                            when (job.section) {
                                "MOVIE" -> SettingsSyncSection.MOVIES
                                "SERIES" -> SettingsSyncSection.SERIES
                                "EPG" -> SettingsSyncSection.EPG
                                else -> null
                            }
                        } }
                    val preservedWarnings = state.syncWarningsByProvider
                        .filterKeys { it in providerIds }
                        .mapValues { (providerId, warnings) ->
                            warnings.filterNot { warning ->
                                warning in outdatedWarnings ||
                                    warning.section in completedSectionsByProvider[providerId].orEmpty()
                            }
                        }
                        .filterValues { it.isNotEmpty() }
                    state.copy(
                        syncWarningsByProvider = (preservedWarnings.keys + jobWarningsByProvider.keys)
                            .filter { it in providerIds }
                            .associateWith { providerId ->
                                (preservedWarnings[providerId].orEmpty() + jobWarningsByProvider[providerId].orEmpty()).distinct()
                            },
                        xtreamIndexSectionStatusByProvider = jobs
                            .filter { job -> job.providerId in providerIds }
                            .mapNotNull { job ->
                                val section = job.section.toCatalogSectionKey() ?: return@mapNotNull null
                                job.providerId to (section to job.state.toCatalogCountStatus())
                            }
                            .groupBy({ it.first }, { it.second })
                            .mapValues { (_, pairs) -> pairs.toMap() },
                        guideLastErrorByProvider = guideLastErrorsByProvider(jobs, providerIds)
                    )
                }
            }
        }
    }

    private fun String.toCatalogSectionKey(): String? = when (uppercase()) {
        "LIVE" -> "LIVE"
        "MOVIE" -> "MOVIE"
        "SERIES" -> "SERIES"
        "EPG" -> "EPG"
        else -> null
    }

    private fun String.toCatalogCountStatus(): ProviderCatalogCountStatus = when (uppercase()) {
        "QUEUED", "STALE" -> ProviderCatalogCountStatus.QUEUED
        "RETRY_WAIT" -> ProviderCatalogCountStatus.QUEUED
        "RUNNING" -> ProviderCatalogCountStatus.SYNCING
        "PARTIAL", "TRUNCATED" -> ProviderCatalogCountStatus.PARTIAL
        "FAILED", "FAILED_RETRYABLE", "FAILED_PERMANENT" -> ProviderCatalogCountStatus.FAILED
        "SUCCESS", "COMPLETE" -> ProviderCatalogCountStatus.READY
        else -> ProviderCatalogCountStatus.PENDING
    }

    private fun registerXtreamLiveOnboardingObserver() {
        viewModelScope.launch {
            settingsOperations.observeIncompleteXtreamLiveOnboarding().collect { states ->
                _uiState.update { state ->
                    val providerIds = state.providers.map { it.id }.toSet()
                    state.copy(
                        xtreamLiveOnboardingPhaseByProvider = states
                            .filter { onboarding -> onboarding.providerId in providerIds }
                            .associate { onboarding -> onboarding.providerId to onboarding.phase },
                        xtreamLiveOnboardingByProvider = states
                            .filter { onboarding -> onboarding.providerId in providerIds }
                            .associate { onboarding -> onboarding.providerId to onboarding.toUiModel() }
                    )
                }
            }
        }
    }

    private fun SettingsXtreamIndexJob.toSettingsWarning(): SettingsSyncWarning? {
        val warningSection = when (section) {
            "LIVE" -> SettingsSyncSection.LIVE
            "MOVIE" -> SettingsSyncSection.MOVIES
            "SERIES" -> SettingsSyncSection.SERIES
            "EPG" -> SettingsSyncSection.EPG
            else -> return null
        }
        val kind = when (state) {
            "PARTIAL", "TRUNCATED" -> SettingsSyncWarningKind.INCOMPLETE
            "FAILED", "FAILED_RETRYABLE", "FAILED_PERMANENT" -> SettingsSyncWarningKind.FAILED
            else -> return null
        }
        return SettingsSyncWarning(warningSection, kind)
    }

    fun setActiveProvider(providerId: Long) {
        providerActions.setActiveProvider(viewModelScope, providerId)
    }

    fun checkProviderAvailability(providerId: Long) {
        startProviderAvailabilityCheck(providerId, force = true)
    }

    fun checkProviderAvailabilityIfStale(providerIds: List<Long>) {
        providerIds.distinct().forEach { providerId ->
            startProviderAvailabilityCheck(providerId, force = false)
        }
    }

    private fun startProviderAvailabilityCheck(providerId: Long, force: Boolean) {
        val now = System.currentTimeMillis()
        val previous = _uiState.value.providerAvailabilityById[providerId]
            ?: ProviderAvailabilityUiState()
        if (previous.isChecking || providerId in availabilityChecksInFlight) return
        if (
            !force && previous.checkedAt > 0L &&
            now - previous.checkedAt < PROVIDER_AVAILABILITY_STALE_AFTER_MILLIS
        ) return

        availabilityChecksInFlight += providerId
        _uiState.update { state ->
            state.copy(
                providerAvailabilityById = state.providerAvailabilityById +
                    (providerId to previous.copy(isChecking = true))
            )
        }
        viewModelScope.launch {
            try {
                val result = providerAvailabilityRepository.check(providerId)
                publishProviderAvailability(providerId, result, isChecking = false)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                publishProviderAvailability(
                    providerId,
                    ProviderAvailabilityResult(previous.status, previous.checkedAt),
                    isChecking = false
                )
                throw cancelled
            } catch (_: Exception) {
                publishProviderAvailability(
                    providerId,
                    ProviderAvailabilityResult(
                        status = ProviderAvailabilityStatus.UNKNOWN,
                        checkedAt = System.currentTimeMillis()
                    ),
                    isChecking = false
                )
            } finally {
                availabilityChecksInFlight -= providerId
            }
        }
    }

    private fun publishProviderAvailability(
        providerId: Long,
        result: ProviderAvailabilityResult,
        isChecking: Boolean
    ) {
        _uiState.update { state ->
            if (state.providers.none { it.id == providerId }) {
                state
            } else {
                state.copy(
                    providerAvailabilityById = state.providerAvailabilityById +
                        (providerId to ProviderAvailabilityUiState(
                            status = result.status,
                            checkedAt = result.checkedAt,
                            isChecking = isChecking
                        ))
                )
            }
        }
    }

    fun setActiveCombinedProfile(profileId: Long) {
        providerActions.setActiveCombinedProfile(viewModelScope, profileId)
    }

    fun createCombinedProfile(
        name: String,
        providerIds: List<Long>,
        options: com.streamvault.domain.model.CombinedSourceOptions = com.streamvault.domain.model.CombinedSourceOptions(),
        onSuccess: () -> Unit = {},
        onError: () -> Unit = {}
    ) {
        providerActions.createCombinedProfile(viewModelScope, name, providerIds, options, onSuccess, onError)
    }

    fun updateCombinedProfileOptions(
        profileId: Long,
        options: com.streamvault.domain.model.CombinedSourceOptions,
        onSuccess: () -> Unit = {},
        onError: () -> Unit = {}
    ) {
        providerActions.updateCombinedProfileOptions(viewModelScope, profileId, options, onSuccess, onError)
    }

    fun deleteCombinedProfile(profileId: Long) {
        providerActions.deleteCombinedProfile(viewModelScope, profileId)
    }

    fun addProviderToCombinedProfile(profileId: Long, providerId: Long, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        providerActions.addProviderToCombinedProfile(viewModelScope, profileId, providerId, onSuccess, onError)
    }

    fun renameCombinedProfile(profileId: Long, name: String, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        providerActions.renameCombinedProfile(viewModelScope, profileId, name, onSuccess, onError)
    }

    fun removeProviderFromCombinedProfile(profileId: Long, providerId: Long) {
        providerActions.removeProviderFromCombinedProfile(viewModelScope, profileId, providerId)
    }

    fun moveCombinedProvider(profileId: Long, providerId: Long, moveUp: Boolean) {
        providerActions.moveCombinedProvider(viewModelScope, profileId, providerId, moveUp)
    }

    fun setCombinedProviderEnabled(profileId: Long, providerId: Long, enabled: Boolean) {
        providerActions.setCombinedProviderEnabled(viewModelScope, profileId, providerId, enabled)
    }

    fun setM3uVodClassificationEnabled(providerId: Long, enabled: Boolean) {
        providerActions.setM3uVodClassificationEnabled(viewModelScope, providerId, enabled)
    }

    fun setGuideSourcePolicy(providerId: Long, policy: GuideSourcePolicy) {
        providerActions.setGuideSourcePolicy(viewModelScope, providerId, policy)
    }

    fun setChannelLogoSourcePolicy(providerId: Long, policy: ChannelLogoSourcePolicy) {
        providerActions.setChannelLogoSourcePolicy(viewModelScope, providerId, policy)
    }

    fun refreshProviderClassification(providerId: Long) {
        refreshProvider(providerId)
    }

    fun setParentalControlLevel(level: Int) {
        viewModelScope.launch {
            preferencesRepository.setParentalControlLevel(level)
            // A new level must take effect at once, so earlier PIN unlocks no longer apply.
            parentalControlManager.clearUnlockedCategories()
        }
    }

    fun setAppLanguage(language: String) {
        viewModelScope.launch {
            preferencesRepository.setAppLanguage(language)
        }
    }

    fun setAppLandingDestination(destination: AppLandingDestination) {
        viewModelScope.launch {
            preferencesRepository.setAppLandingDestination(
                AppTopLevelDestination.resolveLandingDestination(
                    preferred = destination,
                    destinations = _uiState.value.appTopLevelDestinations
                )
            )
        }
    }

    fun setAppTopLevelDestinations(destinations: List<AppTopLevelDestination>) {
        viewModelScope.launch {
            val normalized = AppTopLevelDestination.normalizeForStorage(destinations)
            val currentLanding = _uiState.value.appLandingDestination
            val resolvedLanding = AppTopLevelDestination.resolveLandingDestination(
                preferred = currentLanding,
                destinations = normalized
            )
            preferencesRepository.setAppTopLevelDestinations(normalized)
            if (resolvedLanding != currentLanding) {
                preferencesRepository.setAppLandingDestination(resolvedLanding)
                _uiState.update {
                    it.copy(
                        userMessage = appContext.getString(
                            R.string.settings_top_navigation_default_updated,
                            appContext.getString(resolvedLanding.labelResId())
                        )
                    )
                }
            }
        }
    }

    fun setAppHomeDashboardShelves(shelves: List<AppHomeDashboardShelf>) {
        viewModelScope.launch {
            preferencesRepository.setAppHomeDashboardShelves(
                AppHomeDashboardShelf.normalizeForStorage(shelves)
            )
        }
    }

    fun resetAppHomeDashboardShelves() {
        viewModelScope.launch {
            preferencesRepository.setAppHomeDashboardShelves(AppHomeDashboardShelf.defaultOrder)
        }
    }

    fun setLiveTvChannelMode(mode: LiveTvChannelMode) {
        viewModelScope.launch {
            preferencesRepository.setLiveTvChannelMode(mode.name)
        }
    }

    fun setLiveTvAutoHideCategories(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setLiveTvAutoHideCategories(enabled)
        }
    }

    fun setShowLiveSourceSwitcher(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowLiveSourceSwitcher(enabled)
        }
    }

    fun setShowAllChannelsCategory(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowAllChannelsCategory(enabled)
        }
    }

    fun setShowFavoritesCategory(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowFavoritesCategory(enabled)
        }
    }

    fun setShowRecentChannelsCategory(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowRecentChannelsCategory(enabled)
        }
    }

    fun setRemoteShortcutSelection(
        profile: RemoteShortcutProfile,
        button: RemoteColorButton,
        selection: RemoteShortcutSelection
    ) {
        viewModelScope.launch {
            preferencesRepository.setRemoteShortcutSelection(profile, button, selection)
        }
    }

    fun setLiveTvQuickFilterVisibilityMode(mode: LiveTvQuickFilterVisibilityMode) {
        viewModelScope.launch {
            preferencesRepository.setLiveTvQuickFilterVisibility(mode.storageValue)
        }
    }

    fun addLiveTvCategoryFilter(filter: String) {
        viewModelScope.launch {
            val normalized = filter.trim()
            when {
                normalized.isBlank() -> {
                    _uiState.update {
                        it.copy(userMessage = appContext.getString(R.string.settings_live_tv_quick_filter_blank))
                    }
                }
                _uiState.value.liveTvCategoryFilters.any { existing ->
                    existing.equals(normalized, ignoreCase = true)
                } -> {
                    _uiState.update {
                        it.copy(userMessage = appContext.getString(R.string.settings_live_tv_quick_filter_duplicate, normalized))
                    }
                }
                preferencesRepository.addLiveTvCategoryFilter(normalized) -> {
                    _uiState.update {
                        it.copy(userMessage = appContext.getString(R.string.settings_live_tv_quick_filter_added, normalized))
                    }
                }
            }
        }
    }

    fun removeLiveTvCategoryFilter(filter: String) {
        viewModelScope.launch {
            if (preferencesRepository.removeLiveTvCategoryFilter(filter)) {
                _uiState.update {
                    it.copy(userMessage = appContext.getString(R.string.settings_live_tv_quick_filter_removed, filter))
                }
            }
        }
    }

    fun setLiveChannelNumberingMode(mode: ChannelNumberingMode) {
        viewModelScope.launch {
            preferencesRepository.setLiveChannelNumberingMode(mode)
        }
    }

    fun setHideDecorativeLiveRows(hide: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setHideDecorativeLiveRows(hide)
        }
    }

    fun setLiveChannelGroupingMode(mode: LiveChannelGroupingMode) {
        viewModelScope.launch {
            preferencesRepository.setLiveChannelGroupingMode(mode)
        }
    }

    fun setGroupedChannelLabelMode(mode: GroupedChannelLabelMode) {
        viewModelScope.launch {
            preferencesRepository.setGroupedChannelLabelMode(mode)
        }
    }

    fun setLiveVariantPreferenceMode(mode: LiveVariantPreferenceMode) {
        viewModelScope.launch {
            preferencesRepository.setLiveVariantPreferenceMode(mode)
        }
    }

    fun setVodFeaturedMode(series: Boolean, mode: com.streamvault.domain.model.VodFeaturedMode) {
        viewModelScope.launch { preferencesRepository.setVodFeaturedMode(series, mode.name) }
    }

    fun setVodViewMode(mode: VodViewMode) {
        viewModelScope.launch {
            preferencesRepository.setVodViewMode(mode.storageValue)
        }
    }

    fun setWatchProgressSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { watchProgressSyncSettings.setEnabled(enabled) }
    }

    fun setShowTraktTrendingMovies(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowTraktTrendingMovies(enabled) }
    }

    fun setShowTraktPopularMovies(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowTraktPopularMovies(enabled) }
    }

    fun setShowTraktTrendingSeries(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowTraktTrendingSeries(enabled) }
    }

    fun setShowTraktPopularSeries(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowTraktPopularSeries(enabled) }
    }

    fun setVodTypeBadgeAsIcon(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setVodTypeBadgeAsIcon(enabled)
        }
    }

    fun setVodInfiniteScroll(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setVodInfiniteScroll(enabled)
        }
    }

    fun setVodPortalSearch(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setVodPortalSearch(enabled)
        }
    }

    fun setVodCompleteOnOpen(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setVodCategoryLoadMode(
                if (enabled) VodCategoryLoadMode.COMPLETE_ON_OPEN else VodCategoryLoadMode.PAGED
            )
        }
    }

    fun setVodDuplicateHandlingMode(mode: VodDuplicateHandlingMode) {
        viewModelScope.launch {
            preferencesRepository.setVodDuplicateHandlingMode(mode)
        }
    }

    fun setVodVariantPreferenceMode(mode: VodVariantPreferenceMode) {
        viewModelScope.launch {
            preferencesRepository.setVodVariantPreferenceMode(mode)
        }
    }

    fun setGuideDefaultCategory(categoryId: Long) {
        viewModelScope.launch {
            preferencesRepository.setGuideDefaultCategoryId(categoryId)
        }
    }

    fun setAppTimeFormat(format: AppTimeFormat) {
        viewModelScope.launch {
            preferencesRepository.setAppTimeFormat(format)
        }
    }

    fun setAppTheme(theme: com.streamvault.domain.model.AppTheme) {
        viewModelScope.launch {
            preferencesRepository.setAppTheme(theme)
        }
    }

    fun setPlayerRefreshRateMatchingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerRefreshRateMatchingEnabled(enabled)
        }
    }

    fun setPreventStandbyDuringPlayback(prevent: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPreventStandbyDuringPlayback(prevent)
        }
    }

    fun setAutoPlayNextEpisode(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoPlayNextEpisode(enabled)
        }
    }

    fun setAutoCheckAppUpdates(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoCheckAppUpdates(enabled)
        }
    }

    fun setAutoDownloadAppUpdates(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoDownloadAppUpdates(enabled)
        }
    }

    fun refreshDownloadState() {
        viewModelScope.launch {
            appUpdatePort.refreshDownloadState()
        }
    }

    fun checkForAppUpdates() {
        appUpdateActions.checkForAppUpdates(
            scope = viewModelScope,
            manual = true,
            isRemoteVersionNewer = appUpdatePort::isRemoteVersionNewer
        )
    }

    fun downloadLatestUpdate() {
        appUpdateActions.downloadLatestUpdate(viewModelScope)
    }

    fun installDownloadedUpdate() {
        appUpdateActions.installDownloadedUpdate(viewModelScope)
    }

    fun setCategorySortMode(type: ContentType, mode: CategorySortMode) {
        val providerId = _uiState.value.activeProviderId ?: return
        viewModelScope.launch {
            preferencesRepository.setCategorySortMode(providerId, type, mode)
        }
    }

    fun unhideCategory(category: Category) {
        val providerId = _uiState.value.activeProviderId ?: return
        viewModelScope.launch {
            preferencesRepository.setCategoryHidden(
                providerId = providerId,
                type = category.type,
                categoryId = category.id,
                hidden = false
            )
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_category_restored, category.name)) }
        }
    }

    fun setDefaultPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            preferencesRepository.setPlayerPlaybackSpeed(speed)
        }
    }

    fun setExternalPlaybackMode(mode: ExternalPlaybackMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerExternalPlaybackMode(mode)
        }
    }

    fun setPlayerAudioVideoOffsetMs(offsetMs: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerAudioVideoOffsetMs(offsetMs)
        }
    }

    fun setPlayerAudioVideoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerAudioVideoSyncEnabled(enabled)
        }
    }

    fun setCenterTwoSlotMultiviewLayout(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setMultiViewCenterTwoSlotLayout(enabled)
        }
    }

    fun setMultiViewRespectProviderConnectionLimit(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setMultiViewRespectProviderConnectionLimit(enabled)
        }
    }

    fun setPlayerMediaSessionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerMediaSessionEnabled(enabled)
        }
    }

    fun setPlayerBackButtonVisibility(visibility: PlayerBackButtonVisibility) {
        viewModelScope.launch {
            preferencesRepository.setPlayerBackButtonVisibility(visibility)
        }
    }

    fun setShowCloseButton(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowCloseButton(enabled)
        }
    }

    fun setPlayerConfirmClosePlayback(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerConfirmClosePlayback(enabled)
        }
    }

    fun setPlayerFastRetryOnTransientFailures(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerFastRetryOnTransientFailures(enabled)
        }
    }

    fun setPlayerTimeshiftEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerTimeshiftEnabled(enabled)
        }
    }

    fun setM3uCatchUpQueryFormat(format: String) {
        viewModelScope.launch {
            preferencesRepository.setM3uCatchUpQueryFormat(format)
        }
    }

    fun setPlayerLiveTranslationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveTranslationEnabled(enabled)
        }
    }

    fun setPlayerLiveTranslationEndpoint(endpoint: String) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveTranslationEndpoint(endpoint)
        }
    }

    fun signInToOpenSubtitles(username: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isOpenSubtitlesBusy = true, openSubtitlesError = null) }
            val result = openSubtitlesAccountManager.signIn(username, password)
            _uiState.update { state ->
                state.copy(
                    isOpenSubtitlesBusy = false,
                    openSubtitlesAccount = result.getOrNull() ?: state.openSubtitlesAccount,
                    openSubtitlesError = result.errorMessageOrNull(),
                )
            }
        }
    }

    fun signOutOfOpenSubtitles() {
        viewModelScope.launch {
            _uiState.update { it.copy(isOpenSubtitlesBusy = true, openSubtitlesError = null) }
            val result = openSubtitlesAccountManager.signOut()
            _uiState.update { state ->
                state.copy(
                    isOpenSubtitlesBusy = false,
                    openSubtitlesAccount = if (result.isSuccess) null else state.openSubtitlesAccount,
                    openSubtitlesError = result.errorMessageOrNull(),
                )
            }
        }
    }

    fun setPlayerTimeshiftDepthMinutes(minutes: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerTimeshiftDepthMinutes(minutes)
        }
    }

    fun setPlayerTimeshiftBackend(preference: TimeshiftBackendPreference) {
        viewModelScope.launch {
            preferencesRepository.setPlayerTimeshiftBackend(preference)
        }
    }

    fun setDefaultStopPlaybackTimerMinutes(minutes: Int) {
        viewModelScope.launch {
            preferencesRepository.setDefaultStopPlaybackTimerMinutes(minutes)
        }
    }

    fun setDefaultIdleStandbyTimerMinutes(minutes: Int) {
        viewModelScope.launch {
            preferencesRepository.setDefaultIdleStandbyTimerMinutes(minutes)
        }
    }

    fun setZapAutoRevert(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setZapAutoRevert(enabled)
        }
    }

    fun setLiveRemoteLayout(layout: LiveRemoteLayout) {
        viewModelScope.launch {
            preferencesRepository.setLiveRemoteLayout(layout)
        }
    }

    /** Applies [change] to the stored layout, so quick successive edits never overwrite each other. */
    fun updateLiveRemoteLayout(change: (LiveRemoteLayout) -> LiveRemoteLayout) {
        viewModelScope.launch {
            preferencesRepository.setLiveRemoteLayout(change(preferencesRepository.liveRemoteLayout.first()))
        }
    }

    fun setPauseDownloadsDuringPlayback(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPauseDownloadsDuringPlayback(enabled)
        }
    }

    fun setPhoneRotateOnPlaybackStart(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPhoneRotateOnPlaybackStart(enabled)
        }
    }

    fun setContinuePlaybackInBackground(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setContinuePlaybackInBackground(enabled)
        }
    }

    fun setPhonePlayerLevelGestures(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPhonePlayerLevelGestures(enabled)
        }
    }

    fun setPhoneDoubleTapSeekSeconds(seconds: Int) {
        viewModelScope.launch {
            preferencesRepository.setPhoneDoubleTapSeekSeconds(seconds)
        }
    }

    fun setRecordingWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setRecordingWifiOnly(enabled)
        }
    }

    fun setRecordingPaddingBeforeMinutes(minutes: Int) {
        viewModelScope.launch {
            preferencesRepository.setRecordingPaddingBeforeMinutes(minutes)
        }
    }

    fun setRecordingPaddingAfterMinutes(minutes: Int) {
        viewModelScope.launch {
            preferencesRepository.setRecordingPaddingAfterMinutes(minutes)
        }
    }

    fun setPlayerAudioDecoderMode(mode: DecoderMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerAudioDecoderMode(mode)
        }
    }

    fun setPlayerVideoDecoderMode(mode: DecoderMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerVideoDecoderMode(mode)
        }
    }

    fun setPlayerPlaybackBufferMode(mode: PlaybackBufferMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerPlaybackBufferMode(mode)
        }
    }

    fun setPlayerAudioOutputPreference(preference: AudioOutputPreference) {
        viewModelScope.launch {
            preferencesRepository.setPlayerAudioOutputPreference(preference)
        }
    }

    fun setPlayerAudioStereoDownmixEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerAudioStereoDownmixEnabled(enabled)
        }
    }

    fun refreshAudioDeviceCapabilities() {
        audioDeviceCapabilityProber.refresh(notifyOnChange = false)
    }

    fun clearBlockedPassthroughCodecs() {
        audioCompatibilityMemoryStore.clearBlockedPassthroughMimeTypes()
        _uiState.update {
            it.copy(
                blockedPassthroughMimeTypes = emptySet(),
                userMessage = appContext.getString(R.string.settings_audio_blocked_passthrough_cleared)
            )
        }
    }

    fun setCastAudioConversionPreference(preference: CastAudioConversionPreference) {
        viewModelScope.launch {
            preferencesRepository.setCastAudioConversionPreference(preference)
        }
    }

    fun setPlayerCompatibilityMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerCompatibilityMemoryEnabled(enabled)
        }
    }

    fun clearLearnedPlaybackCompatibility() {
        audioCompatibilityMemoryStore.clear()
        _uiState.update {
            it.copy(
                blockedPassthroughMimeTypes = emptySet(),
                userMessage = appContext.getString(R.string.settings_ffmpeg_compatibility_cleared)
            )
        }
    }

    fun setPlayerSurfaceMode(mode: com.streamvault.domain.model.PlayerSurfaceMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerSurfaceMode(mode)
        }
    }

    fun setPlayerLiveStreamFormatMode(mode: LiveStreamFormatMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveStreamFormatMode(mode)
        }
    }

    fun setPlayerVodHttpProtocolMode(mode: VodHttpProtocolMode) {
        viewModelScope.launch {
            preferencesRepository.setPlayerVodHttpProtocolMode(mode)
        }
    }

    fun setPlayerControlsTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerControlsTimeoutSeconds(seconds)
        }
    }

    fun setPlayerLiveOverlayTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveOverlayTimeoutSeconds(seconds)
        }
    }

    fun setPlayerLiveClockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveClockEnabled(enabled)
        }
    }

    fun setPlayerMovieClockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerMovieClockEnabled(enabled)
        }
    }

    fun setPlayerSeriesClockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPlayerSeriesClockEnabled(enabled)
        }
    }

    fun setPlayerLiveClockPosition(position: com.streamvault.domain.model.LiveClockPosition) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveClockPosition(position)
        }
    }

    fun setPlayerLiveClockSize(size: com.streamvault.domain.model.LiveClockSize) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveClockSize(size)
        }
    }

    fun setPlayerLiveClockFont(font: com.streamvault.domain.model.LiveClockFont) {
        viewModelScope.launch {
            preferencesRepository.setPlayerLiveClockFont(font)
        }
    }

    fun setPlayerNoticeTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerNoticeTimeoutSeconds(seconds)
        }
    }

    fun setPlayerDiagnosticsTimeoutSeconds(seconds: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerDiagnosticsTimeoutSeconds(seconds)
        }
    }

    fun setPreferredAudioLanguage(languageTag: String?) {
        viewModelScope.launch {
            preferencesRepository.setPreferredAudioLanguage(languageTag)
        }
    }

    fun setPinnedSubtitleLanguages(languages: List<String>) {
        viewModelScope.launch {
            preferencesRepository.setPinnedSubtitleLanguages(languages)
        }
    }

    fun setSubtitleTextScale(scale: Float) {
        viewModelScope.launch {
            preferencesRepository.setPlayerSubtitleTextScale(scale)
        }
    }

    fun setSubtitleTextColor(colorArgb: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerSubtitleTextColor(colorArgb)
        }
    }

    fun setSubtitleBackgroundColor(colorArgb: Int) {
        viewModelScope.launch {
            preferencesRepository.setPlayerSubtitleBackgroundColor(colorArgb)
        }
    }

    fun setWifiQualityCap(maxHeight: Int?) {
        viewModelScope.launch {
            preferencesRepository.setPlayerWifiMaxVideoHeight(maxHeight)
        }
    }

    fun setEthernetQualityCap(maxHeight: Int?) {
        viewModelScope.launch {
            preferencesRepository.setPlayerEthernetMaxVideoHeight(maxHeight)
        }
    }

    fun setPlaybackQualityProfile(profile: PlaybackQualityProfile) {
        viewModelScope.launch { preferencesRepository.selectPlaybackQualityProfile(profile) }
    }

    fun setCustomPlaybackMaxVideoHeight(maxHeight: Int?) {
        updatePlaybackQualityPreferences { current ->
            current.copy(customLimit = current.customLimit.copy(maxVideoHeight = maxHeight?.takeIf { it > 0 }))
        }
    }

    fun setCustomPlaybackMaxVideoBitrate(maxBitrateBps: Long?) {
        updatePlaybackQualityPreferences { current ->
            current.copy(customLimit = current.customLimit.copy(maxVideoBitrateBps = maxBitrateBps?.takeIf { it > 0L }))
        }
    }

    fun setWifiQualityBitrateCap(maxBitrateBps: Long?) {
        updatePlaybackQualityPreferences { current ->
            current.copy(wifiLimit = current.wifiLimit.copy(maxVideoBitrateBps = maxBitrateBps?.takeIf { it > 0L }))
        }
    }

    fun setEthernetQualityBitrateCap(maxBitrateBps: Long?) {
        updatePlaybackQualityPreferences { current ->
            current.copy(ethernetLimit = current.ethernetLimit.copy(maxVideoBitrateBps = maxBitrateBps?.takeIf { it > 0L }))
        }
    }

    val savedPlaybackQualityLimits: StateFlow<List<SavedPlaybackQualityLimit>> =
        preferencesRepository.savedPlaybackQualityLimits
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    fun removeSavedPlaybackQualityLimit(scope: PlaybackQualityPreferenceScope) {
        viewModelScope.launch { preferencesRepository.clearPlaybackQualityPreference(scope) }
    }

    fun playbackQualityPreference(scope: PlaybackQualityPreferenceScope): Flow<ScopedPlaybackQualityPreference?> =
        preferencesRepository.getPlaybackQualityPreference(scope)

    fun setPlaybackQualityPreference(
        scope: PlaybackQualityPreferenceScope,
        preference: ScopedPlaybackQualityPreference
    ) {
        viewModelScope.launch {
            preferencesRepository.setPlaybackQualityPreference(scope, preference)
        }
    }

    private fun updatePlaybackQualityPreferences(
        transform: (com.streamvault.domain.settings.PlaybackQualityPreferences) -> com.streamvault.domain.settings.PlaybackQualityPreferences
    ) {
        viewModelScope.launch {
            preferencesRepository.updatePlaybackQualityPreferences(transform)
        }
    }

    fun runInternetSpeedTest() {
        if (_uiState.value.isRunningInternetSpeedTest) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningInternetSpeedTest = true) }
            when (val result = internetSpeedTestRunner.run()) {
                is InternetSpeedTestResult.Success -> {
                    val snapshot = result.snapshot
                    preferencesRepository.setLastSpeedTestResult(
                        megabitsPerSecond = snapshot.megabitsPerSecond,
                        measuredAtMs = snapshot.measuredAtMs,
                        transport = snapshot.transport.name,
                        recommendedMaxHeight = snapshot.recommendedMaxVideoHeight,
                        estimated = snapshot.isEstimated
                    )
                    _uiState.update {
                        it.copy(
                            isRunningInternetSpeedTest = false,
                            userMessage = if (snapshot.isEstimated) {
                                appContext.getString(R.string.settings_speed_test_estimate_complete)
                            } else {
                                appContext.getString(R.string.settings_speed_test_complete)
                            }
                        )
                    }
                }
                is InternetSpeedTestResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isRunningInternetSpeedTest = false,
                            userMessage = appContext.getString(R.string.settings_speed_test_failed, result.message)
                        )
                    }
                }
            }
        }
    }

    fun applySpeedTestRecommendationToWifi() {
        viewModelScope.launch {
            val recommendation = _uiState.value.lastSpeedTest?.recommendedMaxVideoHeight
            preferencesRepository.setPlayerWifiMaxVideoHeight(recommendation)
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_speed_test_wifi_applied)) }
        }
    }

    fun applySpeedTestRecommendationToEthernet() {
        viewModelScope.launch {
            val recommendation = _uiState.value.lastSpeedTest?.recommendedMaxVideoHeight
            preferencesRepository.setPlayerEthernetMaxVideoHeight(recommendation)
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_speed_test_ethernet_applied)) }
        }
    }

    fun setHideStremioAddons(hidden: Boolean) {
        viewModelScope.launch { preferencesRepository.setHideStremioAddons(hidden) }
    }

    fun toggleIncognitoMode() {
        viewModelScope.launch {
            val current = _uiState.value.isIncognitoMode
            preferencesRepository.setIncognitoMode(!current)
        }
    }

    fun toggleXtreamTextClassification() {
        viewModelScope.launch {
            val current = _uiState.value.useXtreamTextClassification
            preferencesRepository.setUseXtreamTextClassification(!current)
        }
    }

    fun toggleXtreamBase64TextCompatibility() {
        viewModelScope.launch {
            val current = _uiState.value.xtreamBase64TextCompatibility
            preferencesRepository.setXtreamBase64TextCompatibility(!current)
            preferencesRepository.bumpXtreamTextImportGeneration()
            _uiState.update {
                it.copy(userMessage = appContext.getString(R.string.settings_msg_xtream_text_decoding_changed))
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSyncing = true,
                    syncStartedAt = 0L,
                    syncSectionLabel = null,
                    syncCanCancel = false
                )
            }
            when (val result = playbackHistoryRepository.clearAllHistory()) {
                is Result.Success -> {
                    preferencesRepository.clearAllRecentData()
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            syncStartedAt = 0L,
                            syncSectionLabel = null,
                            syncCanCancel = false,
                            userMessage = appContext.getString(R.string.settings_history_cleared)
                        )
                    }
                }
                is Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isSyncing = false,
                            syncStartedAt = 0L,
                            syncSectionLabel = null,
                            syncCanCancel = false,
                            userMessage = appContext.getString(R.string.settings_msg_clear_history_failed, result.message)
                        )
                    }
                }
                Result.Loading -> Unit
            }
        }
    }

    suspend fun verifyPin(pin: String): Boolean {
        return preferencesRepository.verifyParentalPin(pin)
    }

    fun changePin(newPin: String) {
        viewModelScope.launch {
            preferencesRepository.setParentalPin(newPin)
            parentalControlManager.clearUnlockedCategories()
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_pin_changed)) }
        }
    }

    fun clearUserMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun showUserMessage(message: String) {
        _uiState.update { it.copy(userMessage = message) }
    }

    private fun AppLandingDestination.labelResId(): Int = when (this) {
        AppLandingDestination.HOME -> R.string.nav_home
        AppLandingDestination.LIVE_TV -> R.string.nav_live_tv
        AppLandingDestination.SPORTS -> R.string.nav_sports
        AppLandingDestination.FIRST_FAVORITE_LIVE -> R.string.settings_startup_first_favorite_live
        AppLandingDestination.LAST_WATCHED_LIVE -> R.string.settings_startup_last_watched_live
        AppLandingDestination.MOVIES -> R.string.nav_movies
        AppLandingDestination.SERIES -> R.string.nav_series
        AppLandingDestination.GUIDE -> R.string.nav_epg
        AppLandingDestination.DOWNLOADS -> R.string.nav_downloads
        AppLandingDestination.PLUGINS -> R.string.nav_plugins
        AppLandingDestination.ADDONS -> R.string.nav_addons
        AppLandingDestination.SETTINGS -> R.string.nav_settings
    }

    fun refreshProvider(
        providerId: Long,
        syncMode: SettingsProviderSyncMode = SettingsProviderSyncMode.SYNC_NOW
    ) {
        syncActions.syncProviderSection(viewModelScope, providerId, when (syncMode) {
            SettingsProviderSyncMode.SYNC_NOW -> ProviderSyncSelection.SYNC_NOW
            SettingsProviderSyncMode.REBUILD_INDEX -> ProviderSyncSelection.REBUILD_INDEX
        })
    }

    fun syncProviderSection(providerId: Long, selection: ProviderSyncSelection) {
        syncActions.syncProviderSection(viewModelScope, providerId, selection)
    }

    fun syncProviderCustom(providerId: Long, selections: Set<ProviderSyncSelection>) {
        syncActions.syncProviderCustom(viewModelScope, providerId, selections)
    }

    fun retryWarningAction(providerId: Long, action: ProviderWarningAction) {
        syncActions.retryWarningAction(viewModelScope, providerId, action)
    }

    fun cancelSync() {
        syncActions.cancelSync()
    }

    fun deleteProvider(providerId: Long, onSuccess: () -> Unit = {}) {
        providerActions.deleteProvider(viewModelScope, providerId, onSuccess)
    }

    fun userMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun exportConfig(
        uriString: String,
        onSuccess: (() -> Unit)? = null,
        successMessage: String? = null,
        onFinished: ((Boolean) -> Unit)? = null,
        plan: com.streamvault.domain.manager.BackupExportPlan = com.streamvault.domain.manager.BackupExportPlan(),
    ) {
        backupActions.exportConfig(
            scope = viewModelScope,
            uriString = uriString,
            onSuccess = onSuccess,
            successMessage = successMessage,
            onFinished = onFinished,
            plan = plan,
        )
    }

    fun inspectBackup(uriString: String) {
        backupActions.inspectBackup(viewModelScope, uriString)
    }

    fun dismissBackupPreview() {
        backupActions.dismissBackupPreview()
    }

    fun setBackupConflictStrategy(strategy: BackupConflictStrategy) {
        backupActions.setBackupConflictStrategy(strategy)
    }

    fun setImportPreferences(enabled: Boolean) {
        backupActions.setImportPreferences(enabled)
    }

    fun setImportProviders(enabled: Boolean) {
        backupActions.setImportProviders(enabled)
    }

    fun setImportSavedLibrary(enabled: Boolean) {
        backupActions.setImportSavedLibrary(enabled)
    }

    fun setImportPlaybackHistory(enabled: Boolean) {
        backupActions.setImportPlaybackHistory(enabled)
    }

    fun setImportMultiViewPresets(enabled: Boolean) {
        backupActions.setImportMultiViewPresets(enabled)
    }

    fun setImportRecordingSchedules(enabled: Boolean) {
        backupActions.setImportRecordingSchedules(enabled)
    }

    fun setImportStremioAddons(enabled: Boolean) {
        backupActions.setImportStremioAddons(enabled)
    }

    fun backupImportRequiresPin(): Boolean = backupActions.importRequiresPin()

    fun confirmBackupImport(pin: String? = null, onPinRejected: (() -> Unit)? = null) {
        // Drive credentials are applied inside the import itself (BackupImportPlan.providerCredentials).
        backupActions.confirmBackupImport(viewModelScope, pin, onPinRejected)
    }

    fun toggleRestoreSyncProvider(index: Int) = backupActions.toggleRestoreProvider(index)

    fun selectAllRestoreSyncProviders() = backupActions.selectAllRestoreProviders()

    fun restoreSyncLater() = backupActions.dismissRestoreSyncChooser()

    fun retryRestoreProvider(providerId: Long) {
        viewModelScope.launch { backupRestoreStatusStore.retryProviders(setOf(providerId)) }
    }

    fun dismissRestoreItem(itemId: Long) {
        viewModelScope.launch { backupRestoreStatusStore.dismissItem(itemId) }
    }

    fun dismissRestoreProvider(jobId: String, providerIdentityKey: String) {
        viewModelScope.launch { backupRestoreStatusStore.dismissProvider(jobId, providerIdentityKey) }
    }

    fun dismissRestoreJob(jobId: String) {
        viewModelScope.launch { backupRestoreStatusStore.dismissRestore(jobId) }
    }

    fun syncSelectedRestoreProviders() {
        val state = _uiState.value
        val references = state.selectedRestoreProviderIndices.mapNotNull(state.pendingRestoreProviders::getOrNull)
        if (references.isEmpty()) return
        viewModelScope.launch {
            val configuredProviders = providerRepository.getProviders().first()
            val providers = references.mapNotNull { configuredProviders.findRestoreSyncProvider(it) }.distinctBy { it.id }
            if (providers.isEmpty()) {
                backupActions.dismissRestoreSyncChooser()
                return@launch
            }
            _uiState.update { it.copy(isSyncing = true, syncProgress = appContext.getString(R.string.settings_msg_restore_syncing), syncCanCancel = false) }
            val failures = mutableListOf<String>()
            providers.forEach { provider ->
                if (settingsOperations.syncProvider(provider.id, force = true) is Result.Error) {
                    failures += provider.name
                }
            }
            backupActions.dismissRestoreSyncChooser()
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncProgress = null,
                    userMessage = if (failures.isEmpty()) {
                        appContext.getString(R.string.settings_msg_restore_sync_ok)
                    } else {
                        appContext.getString(R.string.settings_msg_restore_sync_partial, failures.joinToString())
                    }
                )
            }
        }
    }

    fun beginDriveSignIn(launcher: ActivityResultLauncher<Intent>) {
        driveBackupActions.beginSignIn(viewModelScope, launcher)
    }

    fun completeDriveSignIn(intentData: Intent?) {
        driveBackupActions.completeSignIn(viewModelScope, intentData)
    }

    fun signOutDrive() {
        driveBackupActions.signOut(viewModelScope)
    }

    fun pushToDrive(plan: com.streamvault.domain.manager.BackupExportPlan = com.streamvault.domain.manager.BackupExportPlan()) {
        driveBackupActions.pushBackup(viewModelScope, plan)
    }

    fun pullFromDrive() {
        driveBackupActions.pullBackup(viewModelScope)
    }

    fun selectDriveBackup(snapshotId: String) {
        driveBackupActions.selectBackup(viewModelScope, snapshotId)
    }

    fun dismissDriveBackupOptions() {
        driveBackupActions.dismissBackupOptions()
    }

    fun manageDriveBackups() {
        driveBackupActions.manageBackups(viewModelScope)
    }

    fun dismissDriveBackupManagement() {
        driveBackupActions.dismissBackupManagement()
    }

    fun deleteDriveBackup(snapshotId: String) {
        driveBackupActions.deleteBackup(viewModelScope, snapshotId)
    }

    fun stopRecording(recordingId: String) {
        recordingActions.stopRecording(viewModelScope, recordingId)
    }

    fun cancelRecording(recordingId: String) {
        recordingActions.cancelRecording(viewModelScope, recordingId)
    }

    fun skipOccurrence(recordingId: String) {
        recordingActions.skipOccurrence(viewModelScope, recordingId)
    }

    fun deleteRecording(recordingId: String) {
        recordingActions.deleteRecording(viewModelScope, recordingId)
    }

    fun retryRecording(recordingId: String) {
        recordingActions.retryRecording(viewModelScope, recordingId)
    }

    fun setRecordingScheduleEnabled(recordingId: String, enabled: Boolean) {
        recordingActions.setRecordingScheduleEnabled(viewModelScope, recordingId, enabled)
    }

    fun reconcileRecordings() {
        recordingActions.reconcileRecordings(viewModelScope)
    }

    fun updateRecordingFolder(treeUri: String?, displayName: String?) {
        recordingActions.updateRecordingFolder(viewModelScope, treeUri, displayName)
    }

    fun updateRecordingSmbStorage(
        url: String,
        username: String,
        password: String?,
        onComplete: (Boolean) -> Unit = {}
    ) {
        recordingActions.updateRecordingSmbStorage(viewModelScope, url, username, password, onComplete)
    }

    fun useUsbRecordingStorage(localDirectory: String) {
        recordingActions.updateRecordingLocalDirectory(viewModelScope, localDirectory)
    }

    fun updateRecordingFileNamePattern(pattern: String) {
        recordingActions.updateRecordingFileNamePattern(viewModelScope, pattern)
    }

    fun updateRecordingRetentionDays(retentionDays: Int?) {
        recordingActions.updateRecordingRetentionDays(viewModelScope, retentionDays)
    }

    fun updateRecordingMaxSimultaneous(maxSimultaneousRecordings: Int) {
        recordingActions.updateRecordingMaxSimultaneous(viewModelScope, maxSimultaneousRecordings)
    }

    // ── EPG Source Management ────────────────────────────────────────

    fun loadEpgAssignments(providerId: Long) {
        epgActions.loadEpgAssignments(viewModelScope, providerId)
    }

    fun addEpgSource(
        name: String,
        url: String,
        timezoneId: String? = null,
        onSuccess: () -> Unit = {},
        onError: () -> Unit = {}
    ) {
        epgActions.addEpgSource(viewModelScope, name, url, timezoneId, onSuccess, onError)
    }

    fun updateEpgSourceTimezone(
        source: com.streamvault.domain.model.EpgSource,
        timezoneId: String?,
        onSuccess: () -> Unit = {},
        onError: () -> Unit = {}
    ) {
        epgActions.updateEpgSourceTimezone(
            viewModelScope,
            source,
            timezoneId,
            onSuccess,
            onError
        )
    }

    fun setPendingDeleteEpgSource(id: Long?) {
        _uiState.update { it.copy(epgPendingDeleteSourceId = id) }
    }

    fun deleteEpgSource(sourceId: Long) {
        epgActions.deleteEpgSource(viewModelScope, sourceId)
    }

    fun toggleEpgSourceEnabled(sourceId: Long, enabled: Boolean) {
        epgActions.toggleEpgSourceEnabled(viewModelScope, sourceId, enabled)
    }

    fun refreshEpgSource(sourceId: Long) {
        epgActions.refreshEpgSource(viewModelScope, sourceId)
    }

    fun adjustEpgTimeShift(providerId: Long, deltaMinutes: Int) {
        viewModelScope.launch {
            val current = _uiState.value.epgTimeShiftMinutesByProvider[providerId] ?: 0
            val next = (current + deltaMinutes).coerceIn(-720, 720)
            preferencesRepository.setEpgTimeShiftMinutes(providerId, next)
        }
    }

    fun resetEpgTimeShift(providerId: Long) {
        viewModelScope.launch {
            preferencesRepository.setEpgTimeShiftMinutes(providerId, 0)
        }
    }

    /**
     * Sets the zone used to read offset-less timestamps in [providerId]'s XMLTV guide. Blank or "UTC"
     * restores the default. Stored guide times were converted at import, so a changed zone queues a
     * guide-only refresh for the provider. Reports false, without saving, for an unknown zone id.
     */
    fun setEpgProviderTimezone(providerId: Long, input: String?, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val zoneId = normalizeProviderEpgTimezone(input)
            if (zoneId is ProviderEpgTimezoneInput.Invalid) {
                onResult(false)
                return@launch
            }
            val normalized = (zoneId as ProviderEpgTimezoneInput.Valid).zoneId
            val previous = _uiState.value.epgTimezoneByProvider[providerId]
            preferencesRepository.setEpgTimezoneId(providerId, normalized)
            onResult(true)
            if (previous != normalized) {
                syncActions.syncProviderSection(viewModelScope, providerId, ProviderSyncSelection.EPG)
            }
        }
    }

    fun assignEpgSourceToProvider(providerId: Long, epgSourceId: Long) {
        epgActions.assignEpgSourceToProvider(viewModelScope, providerId, epgSourceId)
    }

    fun unassignEpgSourceFromProvider(providerId: Long, epgSourceId: Long) {
        epgActions.unassignEpgSourceFromProvider(viewModelScope, providerId, epgSourceId)
    }

    fun moveEpgSourceAssignmentUp(providerId: Long, epgSourceId: Long) {
        epgActions.moveEpgSourceAssignmentUp(viewModelScope, providerId, epgSourceId)
    }

    fun moveEpgSourceAssignmentDown(providerId: Long, epgSourceId: Long) {
        epgActions.moveEpgSourceAssignmentDown(viewModelScope, providerId, epgSourceId)
    }

    override fun onCleared() {
        audioDeviceCapabilityProber.stop()
        super.onCleared()
    }

}
