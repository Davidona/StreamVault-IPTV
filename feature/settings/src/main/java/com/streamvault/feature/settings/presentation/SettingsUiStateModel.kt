package com.streamvault.feature.settings.presentation

import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveTvChannelMode
import com.streamvault.domain.model.LiveTvQuickFilterVisibilityMode
import com.streamvault.domain.model.VodViewMode
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupPreview
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.manager.BackupRestoreJobStatus
import com.streamvault.domain.manager.DriveAuthState
import com.streamvault.domain.manager.DriveBackupSnapshot
import com.streamvault.domain.manager.DriveSignInRequest
import com.streamvault.domain.manager.DriveSyncStatus
import com.streamvault.domain.manager.OpenSubtitlesAccount
import com.streamvault.domain.manager.ProviderCredentials
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.VodCategoryLoadMode
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.AppLandingDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.AppTimeFormat
import com.streamvault.domain.model.AppTheme
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.player.playback.AudioDeviceCapabilities
import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.LiveClockFont
import com.streamvault.domain.model.LiveClockPosition
import com.streamvault.domain.model.LiveClockSize
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.model.ExternalPlaybackMode
import com.streamvault.domain.model.PlayerSurfaceMode
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderAvailabilityStatus
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.RemoteShortcutPreferences
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.settings.PlaybackQualityPreferences

data class CrashReportUiModel(
    val timestamp: String = "",
    val exception: String = "",
    val fileName: String = "",
    val content: String = ""
) {
    val hasReport: Boolean
        get() = content.isNotBlank()
}

data class ProviderAvailabilityUiState(
    val status: ProviderAvailabilityStatus = ProviderAvailabilityStatus.UNKNOWN,
    val checkedAt: Long = 0L,
    val isChecking: Boolean = false
)

data class SettingsUiState(
    val providers: List<Provider> = emptyList(),
    /** False until the provider list has emitted once; an empty list before that means "not loaded", not "none". */
    val providersLoaded: Boolean = false,
    val providerAvailabilityById: Map<Long, ProviderAvailabilityUiState> = emptyMap(),
    val combinedProfiles: List<CombinedM3uProfile> = emptyList(),
    val availableM3uProviders: List<Provider> = emptyList(),
    val activeProviderId: Long? = null,
    val activeLiveSource: ActiveLiveSource? = null,
    val isSyncing: Boolean = false,
    val syncProgress: String? = null,
    val syncingProviderName: String? = null,
    val syncStartedAt: Long = 0L,
    val syncSectionLabel: String? = null,
    val syncCanCancel: Boolean = false,
    val userMessage: String? = null,
    val syncWarningsByProvider: Map<Long, List<SettingsSyncWarning>> = emptyMap(),
    val xtreamLiveOnboardingPhaseByProvider: Map<Long, String> = emptyMap(),
    val xtreamLiveOnboardingByProvider: Map<Long, XtreamLiveOnboardingUiModel> = emptyMap(),
    val xtreamIndexSectionStatusByProvider: Map<Long, Map<String, ProviderCatalogCountStatus>> = emptyMap(),
    /** Technical reason of the provider's last failed or partial guide sync. */
    val guideLastErrorByProvider: Map<Long, String> = emptyMap(),
    val diagnosticsByProvider: Map<Long, ProviderDiagnosticsUiModel> = emptyMap(),
    val databaseMaintenance: DatabaseMaintenanceUiModel? = null,
    val parentalControlLevel: Int = 0,
    val hasParentalPin: Boolean = false,
    val appLanguage: String = "system",
    val appLandingDestination: AppLandingDestination = AppLandingDestination.HOME,
    val appTopLevelDestinations: List<AppTopLevelDestination> = AppTopLevelDestination.defaultOrder,
    val appHomeDashboardShelves: List<AppHomeDashboardShelf> = AppHomeDashboardShelf.defaultOrder,
    val appTimeFormat: AppTimeFormat = AppTimeFormat.SYSTEM,
    val appTheme: AppTheme = AppTheme.DEFAULT,
    val preferredAudioLanguage: String = "auto",
    val playerMediaSessionEnabled: Boolean = true,
    val playerBackButtonVisibility: PlayerBackButtonVisibility = PlayerBackButtonVisibility.DEFAULT,
    val playerConfirmClosePlayback: Boolean = false,
    val showCloseButton: Boolean = false,
    val playerFastRetryOnTransientFailures: Boolean = false,
    val playerAudioDecoderMode: DecoderMode = DecoderMode.AUTO,
    val playerVideoDecoderMode: DecoderMode = DecoderMode.AUTO,
    val playerPlaybackBufferMode: PlaybackBufferMode = PlaybackBufferMode.AUTO,
    val playerAudioOutputPreference: AudioOutputPreference = AudioOutputPreference.AUTO,
    val playerAudioStereoDownmixEnabled: Boolean = false,
    val audioDeviceCapabilities: AudioDeviceCapabilities = AudioDeviceCapabilities.UNKNOWN,
    val blockedPassthroughMimeTypes: Set<String> = emptySet(),
    val castAudioConversionPreference: CastAudioConversionPreference = CastAudioConversionPreference.CONVERT_UNSUPPORTED,
    val playerCompatibilityMemoryEnabled: Boolean = true,
    val playerSurfaceMode: PlayerSurfaceMode = PlayerSurfaceMode.AUTO,
    val playerVodHttpProtocolMode: VodHttpProtocolMode = VodHttpProtocolMode.COMPATIBILITY_HTTP1,
    val playerPlaybackSpeed: Float = 1f,
    val playerExternalPlaybackMode: ExternalPlaybackMode = ExternalPlaybackMode.INTERNAL_PLAYER,
    val playerAudioVideoSyncEnabled: Boolean = false,
    val playerAudioVideoOffsetMs: Int = 0,
    val centerTwoSlotMultiviewLayout: Boolean = false,
    val multiViewRespectProviderConnectionLimit: Boolean = true,
    val playerControlsTimeoutSeconds: Int = 5,
    val playerLiveOverlayTimeoutSeconds: Int = 6,
    val playerLiveClockEnabled: Boolean = false,
    val playerMovieClockEnabled: Boolean = false,
    val playerSeriesClockEnabled: Boolean = false,
    val playerLiveClockPosition: LiveClockPosition = LiveClockPosition.TOP_END,
    val playerLiveClockSize: LiveClockSize = LiveClockSize.MEDIUM,
    val playerLiveClockFont: LiveClockFont = LiveClockFont.DIGITAL_MONO,
    val playerNoticeTimeoutSeconds: Int = 6,
    val playerDiagnosticsTimeoutSeconds: Int = 15,
    val subtitleTextScale: Float = 1f,
    val subtitleTextColor: Int = 0xFFFFFFFF.toInt(),
    val subtitleBackgroundColor: Int = 0x80000000.toInt(),
    val pinnedSubtitleLanguages: List<String> = emptyList(),
    val playerLiveTranslationEnabled: Boolean = false,
    val playerLiveTranslationEndpoint: String = "http://10.0.2.2:8765",
    val openSubtitlesAccount: OpenSubtitlesAccount? = null,
    val isOpenSubtitlesBusy: Boolean = false,
    val openSubtitlesError: String? = null,
    val wifiMaxVideoHeight: Int? = null,
    val ethernetMaxVideoHeight: Int? = null,
    val playbackQualityPreferences: PlaybackQualityPreferences = PlaybackQualityPreferences(),
    val playerTimeshiftEnabled: Boolean = false,
    val playerTimeshiftDepthMinutes: Int = 30,
    val playerTimeshiftBackend: TimeshiftBackendPreference = TimeshiftBackendPreference.AUTOMATIC,
    val defaultStopPlaybackTimerMinutes: Int = 0,
    val defaultIdleStandbyTimerMinutes: Int = 0,
    val lastSpeedTest: InternetSpeedTestUiModel? = null,
    val isRunningInternetSpeedTest: Boolean = false,
    val isDeletingProvider: Boolean = false,
    val deleteProviderProgressMessage: String? = null,
    val deleteProviderProgressFraction: Float? = null,
    val isImportingBackup: Boolean = false,
    val backupPreview: BackupPreview? = null,
    val pendingBackupUri: String? = null,
    val backupImportPlan: BackupImportPlan = BackupImportPlan(),
    val pendingRestoreJobId: String? = null,
    val pendingRestoreProviders: List<BackupProviderReference> = emptyList(),
    val selectedRestoreProviderIndices: Set<Int> = emptySet(),
    val backupRestoreJobs: List<BackupRestoreJobStatus> = emptyList(),
    // --- Drive sync (M2) ---
    val driveAuthState: DriveAuthState = DriveAuthState.SignedOut,
    val driveSyncStatus: DriveSyncStatus = DriveSyncStatus(),
    val driveLastPushAt: Long? = null,
    val driveLastPullAt: Long? = null,
    val watchProgressSyncEnabled: Boolean = true,
    val watchProgressLastSyncedAtMs: Long? = null,
    val drivePendingSignIn: DriveSignInRequest? = null,
    val driveIsBusy: Boolean = false,
    /** Drive snapshots waiting for the user to choose one before preview/import. */
    val driveBackupOptions: List<DriveBackupSnapshot> = emptyList(),
    /** Drive snapshots shown in the explicit manage/delete screen. */
    val driveBackupManagementOptions: List<DriveBackupSnapshot> = emptyList(),
    // M3 — credentials downloaded by pullBackup, waiting to be applied
    // to providers once the import confirm completes.
    val pendingDriveCredentials: List<ProviderCredentials>? = null,
    val recordingItems: List<RecordingItem> = emptyList(),
    val recordingStorageState: RecordingStorageState = RecordingStorageState(),
    val wifiOnlyRecording: Boolean = false,
    val pauseDownloadsDuringPlayback: Boolean = false,
    val phoneRotateOnPlaybackStart: Boolean = false,
    val continuePlaybackInBackground: Boolean = false,
    val phonePlayerLevelGestures: Boolean = true,
    val phoneDoubleTapSeekSeconds: Int = com.streamvault.domain.settings.PHONE_DOUBLE_TAP_SEEK_SECONDS_DEFAULT,
    val recordingPaddingBeforeMinutes: Int = 0,
    val recordingPaddingAfterMinutes: Int = 0,
    val hideStremioAddons: Boolean = false,
    val isIncognitoMode: Boolean = false,
    val useXtreamTextClassification: Boolean = true,
    val xtreamBase64TextCompatibility: Boolean = false,
    val liveTvChannelMode: LiveTvChannelMode = LiveTvChannelMode.PRO,
    val liveTvAutoHideCategories: Boolean = false,
    val showLiveSourceSwitcher: Boolean = false,
    val showFavoritesCategory: Boolean = true,
    val showAllChannelsCategory: Boolean = true,
    val showRecentChannelsCategory: Boolean = true,
    val remoteShortcutPreferences: RemoteShortcutPreferences = RemoteShortcutPreferences(),
    val liveTvCategoryFilters: List<String> = emptyList(),
    val liveTvQuickFilterVisibilityMode: LiveTvQuickFilterVisibilityMode = LiveTvQuickFilterVisibilityMode.ALWAYS_VISIBLE,
    val hideDecorativeLiveRows: Boolean = true,
    val liveChannelNumberingMode: ChannelNumberingMode = ChannelNumberingMode.GROUP,
    val liveChannelGroupingMode: LiveChannelGroupingMode = LiveChannelGroupingMode.RAW_VARIANTS,
    val groupedChannelLabelMode: GroupedChannelLabelMode = GroupedChannelLabelMode.HYBRID,
    val liveVariantPreferenceMode: LiveVariantPreferenceMode = LiveVariantPreferenceMode.BALANCED,
    val movieFeaturedMode: String? = null,
    val seriesFeaturedMode: String? = null,
    val vodViewMode: VodViewMode = VodViewMode.MODERN,
    val showTraktTrendingMovies: Boolean = true,
    val showTraktPopularMovies: Boolean = true,
    val showTraktTrendingSeries: Boolean = true,
    val showTraktPopularSeries: Boolean = true,
    val vodTypeBadgeAsIcon: Boolean = false,
    val vodCategoryLoadMode: VodCategoryLoadMode = VodCategoryLoadMode.PAGED,
    val vodInfiniteScroll: Boolean = true,
    val vodPortalSearch: Boolean = true,
    val vodDuplicateHandlingMode: VodDuplicateHandlingMode = VodDuplicateHandlingMode.SHOW_ALL,
    val vodVariantPreferenceMode: VodVariantPreferenceMode = VodVariantPreferenceMode.BALANCED,
    val guideDefaultCategoryId: Long = com.streamvault.domain.model.VirtualCategoryIds.FAVORITES,
    val guideDefaultCategoryOptions: List<Category> = emptyList(),
    val playerRefreshRateMatchingEnabled: Boolean = true,
    val preventStandbyDuringPlayback: Boolean = true,
    val zapAutoRevert: Boolean = true,
    val liveRemoteLayout: LiveRemoteLayout = LiveRemoteLayout.DEFAULT,
    val autoPlayNextEpisode: Boolean = true,
    val categorySortModes: Map<ContentType, CategorySortMode> = emptyMap(),
    val hiddenCategories: List<Category> = emptyList(),
    val epgSources: List<com.streamvault.domain.model.EpgSource> = emptyList(),
    val epgSourceAssignments: Map<Long, List<com.streamvault.domain.model.ProviderEpgSourceAssignment>> = emptyMap(),
    val epgResolutionSummaries: Map<Long, EpgResolutionSummary> = emptyMap(),
    val refreshingEpgSourceIds: Set<Long> = emptySet(),
    val epgPendingDeleteSourceId: Long? = null,
    val epgTimeShiftMinutesByProvider: Map<Long, Int> = emptyMap(),
    val epgTimezoneByProvider: Map<Long, String> = emptyMap(),
    val autoCheckAppUpdates: Boolean = true,
    val autoDownloadAppUpdates: Boolean = false,
    val isCheckingForUpdates: Boolean = false,
    val appUpdate: AppUpdateUiModel = AppUpdateUiModel(),
    val crashReport: CrashReportUiModel = CrashReportUiModel(),
    val viewedCrashReport: CrashReportUiModel? = null
) {
    /** The clock's position, size and font apply once it is on for at least one content type. */
    val anyPlayerClockEnabled: Boolean
        get() = playerLiveClockEnabled || playerMovieClockEnabled || playerSeriesClockEnabled
}
