package com.streamvault.data.manager

import com.streamvault.data.provider.getMetadataSnapshot
import com.streamvault.domain.model.Provider as StableProvider
import com.streamvault.domain.model.Channel

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.streamvault.data.R
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import com.google.gson.stream.MalformedJsonException
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.BackupRestoreCheckpointDao
import com.streamvault.data.local.dao.BackupRestoreLedgerDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.epg.storedPin
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.M3uClassificationDao
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.CombinedM3uProfileMemberDao
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.PlaybackQualityPreferenceDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderEpgSourceDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.RecordingScheduleDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.data.local.dao.StremioAddonDao
import com.streamvault.data.local.dao.StremioPlaybackHistoryDao
import com.streamvault.data.local.dao.VirtualGroupDao
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ProviderAccountRuntimeEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.BackupRestoreCheckpointEntity
import com.streamvault.data.local.entity.BackupRestoreItemEntity
import com.streamvault.data.local.entity.BackupRestoreJobEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.PlaybackQualityPreferenceEntity
import com.streamvault.data.local.entity.ProviderEpgSourceEntity
import com.streamvault.data.local.entity.M3uClassificationOverrideEntity
import com.streamvault.data.local.entity.M3uCategoryClassificationRuleEntity
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberEntity
import com.streamvault.data.local.entity.RecordingScheduleEntity
import com.streamvault.data.local.entity.StremioAddonEntity
import com.streamvault.data.local.entity.StremioPlaybackHistoryEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.preferences.ParentalPinBackupData
import com.streamvault.data.parser.M3uGroupTitles
import com.streamvault.data.parser.lookupXmltvZone
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.preferences.toDomainPreference
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.provider.toTypedConfiguration
import com.streamvault.data.provider.toLegacyProvider
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.provider.guidePolicy
import com.streamvault.data.provider.logoPolicy
import com.streamvault.data.provider.toAccountRuntime
import com.streamvault.domain.model.StalkerCompatibilityRegistry
import com.streamvault.domain.model.normalizeLegacyEpgSkip
import com.streamvault.domain.manager.BackupData
import com.streamvault.domain.manager.ActiveLiveSourceBackup
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupExportPlan
import com.streamvault.domain.manager.BackupFailureReason
import com.streamvault.domain.manager.BackupImportException
import com.streamvault.domain.manager.BackupImportIssue
import com.streamvault.domain.manager.BackupImportResult
import com.streamvault.domain.manager.BackupSection
import com.streamvault.domain.manager.BackupSections
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.domain.manager.BackupManager
import com.streamvault.domain.manager.BackupPreview
import com.streamvault.domain.manager.BACKUP_SECTION_STREMIO_ADDONS
import com.streamvault.domain.manager.RecordingScheduleImportDisposition
import com.streamvault.domain.manager.RecordingScheduleImportOutcome
import com.streamvault.domain.manager.RecordingScheduleImportSummary
import com.streamvault.domain.manager.RecordingStorageBackup
import com.streamvault.domain.manager.ProviderEpgAssignmentBackup
import com.streamvault.domain.manager.ManualEpgMappingBackup
import com.streamvault.domain.manager.M3uClassificationOverrideBackup
import com.streamvault.domain.manager.M3uClassificationRuleBackup
import com.streamvault.domain.manager.ProgramReminderBackup
import com.streamvault.domain.manager.ProgramReminderManager
import com.streamvault.domain.model.Program
import com.streamvault.domain.manager.ProtectedCategoryBackup
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.manager.ProviderBackupSnapshot
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.VodTrackPreference
import com.streamvault.domain.manager.CombinedM3uProfileBackup
import com.streamvault.domain.manager.CombinedM3uProfileMemberBackup
import com.streamvault.domain.manager.PortableCategoryReference
import com.streamvault.domain.manager.PortableCombinedHiddenCategoriesBackup
import com.streamvault.domain.manager.PortableCategorySortReference
import com.streamvault.domain.manager.PortableLiveChannelOrderBackup
import com.streamvault.domain.manager.PortableLiveChannelIdentity
import com.streamvault.domain.manager.PortableCombinedLiveChannelOrderBackup
import com.streamvault.domain.manager.PortableCombinedCategoryOrderBackup
import com.streamvault.domain.manager.PortableProviderLiveCategoryOrderBackup
import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderMode
import com.streamvault.domain.manager.PortableChannelReference
import com.streamvault.domain.manager.PortableFavoriteBackup
import com.streamvault.domain.manager.PortableCustomGroupBackup
import com.streamvault.domain.manager.PortablePlaybackHistoryBackup
import com.streamvault.domain.manager.PortableProtectedContentBackup
import com.streamvault.domain.manager.PortableHiddenContentBackup
import com.streamvault.domain.manager.PortableContentPreferenceBackup
import com.streamvault.domain.manager.PortableContentReference
import com.streamvault.domain.manager.PortableVodTrackPreferenceBackup
import com.streamvault.domain.manager.PortablePlaybackQualityPreferenceBackup
import com.streamvault.domain.manager.PortableVariantChoiceBackup
import com.streamvault.domain.manager.PortableManualEpgMappingV14Backup
import com.streamvault.domain.manager.PortableMultiViewPresetV14Backup
import com.streamvault.domain.manager.StremioAddonBackup
import com.streamvault.domain.manager.StremioPlaybackHistoryBackup
import com.streamvault.domain.manager.PortableSearchHistoryBackup
import com.streamvault.domain.manager.PortableChannelPreferenceReference
import com.streamvault.domain.manager.PortableEpgTimeShiftReference
import com.streamvault.domain.manager.PortableProviderPreferencesBackup
import com.streamvault.domain.manager.PortableVariantSelectionReference
import com.streamvault.domain.manager.PortableVirtualGroupReference
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.LiveChannelOrderSaveResult
import com.streamvault.domain.policy.liveChannelOrderScope
import com.streamvault.domain.policy.liveFavoritesOrderScope
import com.streamvault.domain.policy.liveCustomGroupOrderScope
import com.streamvault.domain.policy.combinedCategoryMemberOrderKeys
import com.streamvault.domain.policy.liveProviderOrderIdentity
import com.streamvault.domain.policy.liveOrderKeys
import com.streamvault.domain.model.LiveChannelOrderScope
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.ScheduledRecordingBackup
import com.streamvault.domain.manager.ProviderCredentials
import com.streamvault.domain.manager.SportsProviderBackup
import com.streamvault.domain.manager.SportsProviderCredentialsBackup
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedCategoryIdentity
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.ProviderAccountRuntime
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.settings.VodTrackPreferenceScope
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.model.StalkerBootstrapRecipe
import com.streamvault.domain.model.StalkerCatalogMode
import com.streamvault.domain.model.StalkerProfileVerification
import com.streamvault.domain.model.StalkerProtocolFamily
import com.streamvault.domain.model.StalkerProtocolPreference
import com.streamvault.domain.model.StalkerTransportMode
import com.streamvault.domain.sports.provider.SportsEventSourceMode
import com.streamvault.domain.sports.provider.SportsEventSourcePreference
import com.streamvault.domain.sports.provider.SportsScoreSourceMode
import com.streamvault.domain.sports.provider.SportsScoreSourcePreference
import com.streamvault.domain.sports.provider.SportsStandingsSourceMode
import com.streamvault.domain.sports.provider.SportsStandingsSourcePreference
import com.streamvault.domain.sports.provider.SportsMetadataSourceMode
import com.streamvault.domain.sports.provider.SportsMetadataSourcePreference
import com.streamvault.domain.sports.provider.SportsProviderConfig
import com.streamvault.domain.sports.provider.SportsProviderCredentials
import com.streamvault.domain.sports.provider.SportsProviderStore
import com.streamvault.data.remote.stremio.StremioAddonUrl
import com.streamvault.domain.repository.CategoryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.FilterReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Writer
import java.lang.reflect.Type
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import javax.inject.Inject
import javax.inject.Singleton
import androidx.core.net.toUri

@Singleton
class BackupManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: PreferencesRepository,
    private val credentialCrypto: CredentialCrypto,
    private val providerDao: ProviderDao,
    private val favoriteDao: FavoriteDao,
    private val virtualGroupDao: VirtualGroupDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val movieDao: MovieDao,
    private val episodeDao: EpisodeDao,
    private val categoryRepository: CategoryRepository,
    private val recordingScheduleDao: RecordingScheduleDao,
    private val recordingManager: RecordingManager,
    private val transactionRunner: DatabaseTransactionRunner,
    private val gson: Gson,
    private val providerSnapshotRepository: ProviderSnapshotRepository? = null,
    private val providerSnapshotDao: ProviderSnapshotDao? = null,
    private val providerConfigurationCodec: ProviderConfigurationCodec? = null,
    private val backupRestoreCheckpointDao: BackupRestoreCheckpointDao? = null,
    private val backupRestoreLedgerDao: BackupRestoreLedgerDao? = null,
    private val channelDao: ChannelDao,
    private val seriesDao: SeriesDao,
    private val categoryDao: CategoryDao? = null,
    private val epgSourceDao: EpgSourceDao? = null,
    private val combinedM3uProfileDao: CombinedM3uProfileDao? = null,
    private val combinedM3uProfileMemberDao: CombinedM3uProfileMemberDao? = null,
    private val channelPreferenceDao: ChannelPreferenceDao? = null,
    private val providerEpgSourceDao: ProviderEpgSourceDao? = null,
    private val channelEpgMappingDao: ChannelEpgMappingDao? = null,
    private val m3uClassificationDao: M3uClassificationDao? = null,
    private val programReminderManager: ProgramReminderManager? = null,
    private val searchHistoryDao: SearchHistoryDao? = null,
    private val pendingBackupRestoreCoordinator: PendingBackupRestoreCoordinator? = null,
    private val playbackQualityPreferenceDao: PlaybackQualityPreferenceDao? = null,
    private val stremioAddonDao: StremioAddonDao? = null,
    private val stremioPlaybackHistoryDao: StremioPlaybackHistoryDao? = null,
    private val sportsProviderStore: SportsProviderStore? = null,
    private val liveChannelOrderRepository: LiveChannelOrderRepository? = null,
    private val legacyCombinedIdentityMigrator: com.streamvault.data.repository.LegacyCombinedIdentityMigrator? = null,
    // Backup export/import must outlive the screen that started it (SET-11). When absent (unit
    // tests) the work simply runs in the caller's coroutine.
    private val applicationScope: CoroutineScope? = null,
    // A committed password change must drop the learned portal session, as ProviderRepositoryImpl does.
    private val stalkerPortalStateStore: com.streamvault.data.remote.stalker.StalkerPortalStateStore? = null,
    // Secure DNS settings live in the resolver's own store; they travel with Preferences.
    private val privateDnsResolver: com.streamvault.data.network.dns.UniversalPrivateDnsResolver? = null,
    // Defaults to one built from the same DAOs so test construction sites need not pass it.
    portableHistoryResolverOverride: PortableHistoryResolver? = null
) : BackupManager {

    private val portableHistoryResolver: PortableHistoryResolver =
        portableHistoryResolverOverride ?: PortableHistoryResolver(movieDao, seriesDao, episodeDao)

    internal suspend fun automaticSyncPreferenceBackup(providerEntities: List<ProviderEntity>): Map<String, String> {
        val configuration = preferencesRepository.automaticSyncConfiguration?.first() ?: com.streamvault.domain.sync.AutomaticSyncConfiguration()
        return buildMap {
            put("automaticSyncDefaults", gson.toJson(configuration.defaults))
            providerEntities.forEach { provider ->
                val key = provider.toDomain().toBackupProviderReference().stableIdentityKey()
                put("automaticSyncProvider_$key", configuration.providers[provider.id]?.let(gson::toJson).orEmpty())
            }
        }
    }

    private suspend fun buildExportPreferences(providerEntities: List<ProviderEntity>): Map<String, String> {
        val parentalPinBackup = preferencesRepository.exportParentalPinBackup()
        return buildMap<String, String> {
            putAll(automaticSyncPreferenceBackup(providerEntities))
            put("parentalControlLevel", preferencesRepository.parentalControlLevel.first().toString())
            put("parentalPinHash", parentalPinBackup?.hash ?: "")
            put("parentalPinSalt", parentalPinBackup?.saltBase64 ?: "")
            put("appLanguage", preferencesRepository.appLanguage.first())
            put("appTimeFormat", preferencesRepository.appTimeFormat.first().storageValue)
            put("appTheme", preferencesRepository.appTheme.first().storageValue)
            put("appTextSize", preferencesRepository.appTextSize.first().toStorage())
            put("appLandingDestination", preferencesRepository.appLandingDestination.first().storageValue)
            put("dontAskProviderSetupAgain", preferencesRepository.dontAskProviderSetupAgain.first().toString())
            put(
                "appTopLevelDestinations",
                preferencesRepository.appTopLevelDestinations.first().joinToString(",") { it.storageValue }
            )
            putAll(sportsSourcePreferenceBackup())
            privateDnsResolver?.let { putAll(it.backupValues()) }
            put(
                "appHomeDashboardShelves",
                preferencesRepository.appHomeDashboardShelves.first().joinToString(",") { it.storageValue }
            )
            put("remoteShortcutPreferences", gson.toJson(preferencesRepository.remoteShortcutPreferences.first()))
            put("liveTvCategoryFilters", preferencesRepository.liveTvCategoryFilters.first().joinToString("\n"))
            put("liveTvQuickFilterVisibility", preferencesRepository.liveTvQuickFilterVisibility.first() ?: "always")
            put("liveTvChannelMode", preferencesRepository.liveTvChannelMode.first().orEmpty())
            put("liveTvAutoHideCategories", preferencesRepository.liveTvAutoHideCategories.first().toString())
            put("showLiveSourceSwitcher", preferencesRepository.showLiveSourceSwitcher.first().toString())
            put("showFavoritesCategory", preferencesRepository.showFavoritesCategory.first().toString())
            put("showAllChannelsCategory", preferencesRepository.showAllChannelsCategory.first().toString())
            put("showRecentChannelsCategory", preferencesRepository.showRecentChannelsCategory.first().toString())
            put("hideDecorativeLiveRows", preferencesRepository.hideDecorativeLiveRows.first().toString())
            put("streamCheckColors", preferencesRepository.streamCheckColors.first().toString())
            put("defaultLiveChannelOrder", preferencesRepository.defaultLiveChannelOrder.first().name)
            put("liveChannelNumberingMode", preferencesRepository.liveChannelNumberingMode.first().name)
            put("liveChannelGroupingMode", preferencesRepository.liveChannelGroupingMode.first().name)
            put("groupedChannelLabelMode", preferencesRepository.groupedChannelLabelMode.first().name)
            put("liveVariantPreferenceMode", preferencesRepository.liveVariantPreferenceMode.first().name)
            put("vodViewMode", preferencesRepository.vodViewMode.first().orEmpty())
            put("movieFeaturedMode", preferencesRepository.movieFeaturedMode.first().orEmpty())
            put("seriesFeaturedMode", preferencesRepository.seriesFeaturedMode.first().orEmpty())
            put("vodTypeBadgeAsIcon", preferencesRepository.vodTypeBadgeAsIcon.first().toString())
            put("vodInfiniteScroll", preferencesRepository.vodInfiniteScroll.first().toString())
            put("vodPortalSearch", preferencesRepository.vodPortalSearch.first().toString())
            put("showTraktTrendingMovies", preferencesRepository.showTraktTrendingMovies.first().toString())
            put("showTraktPopularMovies", preferencesRepository.showTraktPopularMovies.first().toString())
            put("showTraktTrendingSeries", preferencesRepository.showTraktTrendingSeries.first().toString())
            put("showTraktPopularSeries", preferencesRepository.showTraktPopularSeries.first().toString())
            put("traktScrobblingEnabled", preferencesRepository.scrobblingEnabled.first().toString())
            put("traktHistorySyncEnabled", preferencesRepository.historySyncEnabled.first().toString())
            put("traktRemoveUnmarkedEnabled", preferencesRepository.removeUnmarkedEnabled.first().toString())
            put("vodDuplicateHandlingMode", preferencesRepository.vodDuplicateHandlingMode.first().storageValue)
            put("vodVariantPreferenceMode", preferencesRepository.vodVariantPreferenceMode.first().storageValue)
            put("playerMediaSessionEnabled", preferencesRepository.playerMediaSessionEnabled.first().toString())
            put("playerBackButtonVisibility", preferencesRepository.playerBackButtonVisibility.first().storageValue)
            put("playerConfirmClosePlayback", preferencesRepository.playerConfirmClosePlayback.first().toString())
            put("showCloseButton", preferencesRepository.showCloseButton.first().toString())
            put("searchIncludeGuide", preferencesRepository.searchIncludeGuide.first().toString())
            put("searchGuideUpcoming", preferencesRepository.searchGuideUpcoming.first().toString())
            put("playerFastRetryOnTransientFailures", preferencesRepository.playerFastRetryOnTransientFailures.first().toString())
            put("playerAudioDecoderMode", preferencesRepository.playerAudioDecoderMode.first().name)
            put("playerVideoDecoderMode", preferencesRepository.playerVideoDecoderMode.first().name)
            put("playerPlaybackBufferMode", preferencesRepository.playerPlaybackBufferMode.first().name)
            put("playerAudioOutputPreference", preferencesRepository.playerAudioOutputPreference.first().name)
            put("playerForceStereoAudio", preferencesRepository.playerForceStereoAudio.first().toString())
            put("castAudioConversionPreference", preferencesRepository.castAudioConversionPreference.first().name)
            put("castOpenBehavior", preferencesRepository.castOpenBehavior.first().name)
            put("playerCompatibilityMemoryEnabled", preferencesRepository.playerCompatibilityMemoryEnabled.first().toString())
            put("playerSurfaceMode", preferencesRepository.playerSurfaceMode.first().name)
            put("playerLiveStreamFormatMode", preferencesRepository.playerLiveStreamFormatMode.first().name)
            put("playerVodHttpProtocolMode", preferencesRepository.playerVodHttpProtocolMode.first().name)
            put("playerPlaybackSpeed", preferencesRepository.playerPlaybackSpeed.first().toString())
            put("playerExternalPlaybackMode", preferencesRepository.playerExternalPlaybackMode.first().storageValue)
            put("playerAudioVideoSyncEnabled", preferencesRepository.playerAudioVideoSyncEnabled.first().toString())
            put("playerAudioVideoOffsetMs", preferencesRepository.playerAudioVideoOffsetMs.first().toString())
            put("playerMuted", preferencesRepository.playerMuted.first().toString())
            put("multiViewPerformanceMode", preferencesRepository.multiViewPerformanceMode.first().orEmpty())
            put("multiViewCenterTwoSlotLayout", preferencesRepository.multiViewCenterTwoSlotLayout.first().toString())
            put("multiViewRespectProviderConnectionLimit", preferencesRepository.multiViewRespectProviderConnectionLimit.first().toString())
            put("preferredAudioLanguage", preferencesRepository.preferredAudioLanguage.first() ?: "auto")
            put(
                "playerVodTrackPreferences",
                gson.toJson(
                    (preferencesRepository.globalVodTrackPreferences ?: flowOf(null)).first()
                        ?: VodTrackPreferences()
                )
            )
            put("playerSubtitleTextScale", preferencesRepository.playerSubtitleTextScale.first().toString())
            put("playerSubtitleTextColor", preferencesRepository.playerSubtitleTextColor.first().toString())
            put("playerSubtitleBackgroundColor", preferencesRepository.playerSubtitleBackgroundColor.first().toString())
            put("pinnedSubtitleLanguages", preferencesRepository.pinnedSubtitleLanguages.first().joinToString("\n"))
            put("playerLiveTranslationEnabled", preferencesRepository.playerLiveTranslationEnabled.first().toString())
            put("playerLiveTranslationEndpoint", preferencesRepository.playerLiveTranslationEndpoint.first())
            put("m3uCatchUpQueryFormat", preferencesRepository.m3uCatchUpQueryFormat.first())
            put("playerControlsTimeoutSeconds", preferencesRepository.playerControlsTimeoutSeconds.first().toString())
            put("playerLiveOverlayTimeoutSeconds", preferencesRepository.playerLiveOverlayTimeoutSeconds.first().toString())
            put("playerLiveClockEnabled", preferencesRepository.playerLiveClockEnabled.first().toString())
            put("playerMovieClockEnabled", preferencesRepository.playerMovieClockEnabled.first().toString())
            put("playerSeriesClockEnabled", preferencesRepository.playerSeriesClockEnabled.first().toString())
            put("playerLiveClockPosition", preferencesRepository.playerLiveClockPosition.first().storageValue)
            put("playerLiveClockSize", preferencesRepository.playerLiveClockSize.first().storageValue)
            put("playerLiveClockFont", preferencesRepository.playerLiveClockFont.first().storageValue)
            put("playerNoticeTimeoutSeconds", preferencesRepository.playerNoticeTimeoutSeconds.first().toString())
            put("playerDiagnosticsTimeoutSeconds", preferencesRepository.playerDiagnosticsTimeoutSeconds.first().toString())
            put("playerWifiMaxVideoHeight", (preferencesRepository.playerWifiMaxVideoHeight.first() ?: 0).toString())
            put("playerEthernetMaxVideoHeight", (preferencesRepository.playerEthernetMaxVideoHeight.first() ?: 0).toString())
            put("playbackQualityPreferences", gson.toJson(preferencesRepository.playbackQualityPreferences.first()))
            put("playerTimeshiftEnabled", preferencesRepository.playerTimeshiftEnabled.first().toString())
            put("playerTimeshiftDepthMinutes", preferencesRepository.playerTimeshiftDepthMinutes.first().toString())
            put("playerTimeshiftBackend", preferencesRepository.playerTimeshiftBackend.first().name)
            put("defaultStopPlaybackTimerMinutes", preferencesRepository.defaultStopPlaybackTimerMinutes.first().toString())
            put("defaultIdleStandbyTimerMinutes", preferencesRepository.defaultIdleStandbyTimerMinutes.first().toString())
            put("playerRefreshRateMatchingEnabled", preferencesRepository.playerRefreshRateMatchingEnabled.first().toString())
            put("preventStandbyDuringPlayback", preferencesRepository.preventStandbyDuringPlayback.first().toString())
            put("zapAutoRevert", preferencesRepository.zapAutoRevert.first().toString())
            putAll(LiveRemoteLayoutBackupCodec.encode(preferencesRepository.liveRemoteLayout.first()))
            put("autoPlayNextEpisode", preferencesRepository.autoPlayNextEpisode.first().toString())
            put("autoCheckAppUpdates", preferencesRepository.autoCheckAppUpdates.first().toString())
            put("autoDownloadAppUpdates", preferencesRepository.autoDownloadAppUpdates.first().toString())
            put("recordingWifiOnly", preferencesRepository.recordingWifiOnly.first().toString())
            put("pauseDownloadsDuringPlayback", preferencesRepository.pauseDownloadsDuringPlayback.first().toString())
            put("phoneRotateOnPlaybackStart", preferencesRepository.phoneRotateOnPlaybackStart.first().toString())
            put("continuePlaybackInBackground", preferencesRepository.continuePlaybackInBackground.first().toString())
            put("phonePlayerLevelGestures", preferencesRepository.phonePlayerLevelGestures.first().toString())
            put("phoneDoubleTapSeekSeconds", preferencesRepository.phoneDoubleTapSeekSeconds.first().toString())
            put("recordingPaddingBeforeMinutes", preferencesRepository.recordingPaddingBeforeMinutes.first().toString())
            put("recordingPaddingAfterMinutes", preferencesRepository.recordingPaddingAfterMinutes.first().toString())
            put("isIncognitoMode", preferencesRepository.isIncognitoMode.first().toString())
            put("hideStremioAddons", preferencesRepository.hideStremioAddons.first().toString())
            put("tvHomeRecommendations", preferencesRepository.tvHomeRecommendations.first().toString())
            put("useXtreamTextClassification", preferencesRepository.useXtreamTextClassification.first().toString())
            put("xtreamBase64TextCompatibility", preferencesRepository.xtreamBase64TextCompatibility.first().toString())
            put("guideDensity", preferencesRepository.guideDensity.first() ?: "")
            put("guideChannelMode", preferencesRepository.guideChannelMode.first() ?: "")
            put("guideDefaultCategoryId", (preferencesRepository.guideDefaultCategoryId.first() ?: 0L).toString())
            put("guideFavoritesOnly", preferencesRepository.guideFavoritesOnly.first().toString())
            put("guideScheduledOnly", preferencesRepository.guideScheduledOnly.first().toString())
            put("guideAnchorTime", (preferencesRepository.guideAnchorTime.first() ?: 0L).toString())
            put("lastActiveProviderId", (preferencesRepository.lastActiveProviderId.first() ?: -1L).toString())
            put("promotedLiveGroupIds", preferencesRepository.promotedLiveGroupIds.first().sorted().joinToString(","))
            // Hidden channels and categories are not listed here: they travel in the portable
            // provider preferences, and one joined id list can grow very long.
        }
    }


    suspend fun exportConfig(uriString: String): Result<Unit> = exportConfig(uriString, BackupExportPlan())

    // Serializes export and restore across every caller (Settings, Drive restore, provider setup).
    // kotlinx Mutex is not reentrant: only the public entry points below may take it.
    private val backupOperationMutex = Mutex()

    // A guide source can be gone while rows still point at it (older versions left them behind).
    // There is nothing to restore for those, so they are left out instead of failing the export.
    internal suspend fun buildProviderEpgAssignmentBackups(
        providers: List<Provider>
    ): List<ProviderEpgAssignmentBackup>? {
        val assignmentDao = providerEpgSourceDao ?: return null
        val sourceDao = epgSourceDao ?: return null
        return providers.flatMap { provider ->
            assignmentDao.getForProviderSync(provider.id).mapNotNull { assignment ->
                sourceDao.getById(assignment.epgSourceId)?.let { source ->
                    ProviderEpgAssignmentBackup(
                        provider = provider.toBackupProviderReference(),
                        sourceUrl = source.url,
                        priority = assignment.priority,
                        enabled = assignment.enabled
                    )
                }
            }
        }
    }

    internal suspend fun buildManualEpgMappingBackups(
        providers: List<Provider>,
        onChannelMissing: () -> Unit
    ): List<ManualEpgMappingBackup>? {
        val mappingDao = channelEpgMappingDao ?: return null
        val sourceDao = epgSourceDao ?: return null
        return providers.flatMap { provider ->
            mappingDao.getForProvider(provider.id)
                .mapNotNull { it.storedPin() }
                .mapNotNull { mapping ->
                    val sourceUrl = mapping.epgSourceId?.let { sourceId ->
                        sourceDao.getById(sourceId)?.url ?: return@mapNotNull null
                    }
                    val channel = channelDao.getById(mapping.providerChannelId)
                        ?.takeIf { it.providerId == provider.id }
                    if (channel == null) {
                        onChannelMissing()
                        return@mapNotNull null
                    }
                    ManualEpgMappingBackup(
                        channel = PortableChannelReference(
                            provider = provider.toBackupProviderReference(),
                            streamId = channel.streamId,
                            name = channel.name,
                            streamUrl = channel.streamUrl,
                            remoteCategoryId = channel.categoryId
                        ),
                        sourceUrl = sourceUrl,
                        xmltvChannelId = mapping.xmltvChannelId,
                        sourceType = mapping.sourceType,
                        matchType = mapping.matchType,
                        confidence = mapping.confidence,
                        source = mapping.source
                    )
                }
        }
    }

    override suspend fun exportConfig(uriString: String, plan: BackupExportPlan): Result<Unit> =
        runDetachedFromCaller { backupOperationMutex.withLock { exportConfigLocked(uriString, plan) } }

    /**
     * Runs [block] in the application scope so that leaving the screen (clearing its ViewModel)
     * cannot abort a restore or export halfway through. The mutex is taken inside [block] so a
     * cancelled caller can never release it while the detached work is still running.
     */
    private suspend fun <T> runDetachedFromCaller(block: suspend () -> T): T {
        val scope = applicationScope ?: return block()
        return scope.async { block() }.await()
    }

    private fun deleteBackupTarget(uriString: String) {
        if (uriString.isFileUriString()) {
            runCatching { uriString.toFileUriTarget()?.delete() }
        } else {
            // Best effort: a failed SAF export must not leave a truncated file behind.
            try {
                DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uriString))
            } catch (_: Exception) {
                // Not every provider supports deletion; nothing more can be done.
            }
        }
    }

    private suspend fun exportConfigLocked(uriString: String, plan: BackupExportPlan): Result<Unit> = withContext(Dispatchers.IO) {
        require(plan.hasSections)
        var outputOpened = false
        try {
            legacyCombinedIdentityMigrator?.migrate()
            val needsProviders = plan.exportPreferences || plan.exportProviders || plan.exportSavedLibrary ||
                plan.exportPlaybackHistory || plan.exportMultiViewPresets || plan.exportRecordingSchedules
            val providerEntities = if (needsProviders) providerDao.getAll().first() else emptyList()
            val sportsStore = sportsProviderStore.takeIf { plan.exportProviders }
            val sportsProviderConfigs = sportsStore?.configurations()
            val sportsProviderCredentials = sportsProviderConfigs.orEmpty().mapNotNull { config ->
                sportsStore?.credentials(config.instanceId)?.let { credentials ->
                    SportsProviderCredentialsBackup(
                        instanceId = config.instanceId,
                        secret = credentials.secret,
                        username = credentials.username
                    )
                }
            }

            // 1. Gather Data
            val prefs = if (plan.exportPreferences) buildExportPreferences(providerEntities) else emptyMap()

            val sourceProviders = providerEntities.mapNotNull { entity ->
                providerSnapshotRepository?.getMetadataSnapshot(entity.id)?.toLegacyProvider()
            }
            val providers = sourceProviders.map { provider ->
                provider.copy(
                    password = "",  // Strip credentials from backup export
                    stalkerLastBootstrapRecipe = StalkerBootstrapRecipe.GENERIC_SAFE,
                    stalkerLastPlaybackMode = null,
                    // Transport consent is device-local. A restore must verify or ask again.
                    stalkerTransportMode = StalkerTransportMode.AUTO_STRICT,
                    stalkerTransportOrigin = "",
                    stalkerTlsSpkiSha256 = "",
                    stalkerTransportConsentAt = 0L
                )
            }
            val combinedM3uProfiles = if (plan.exportProviders) buildCombinedM3uProfileBackups(providers) else null
            val activeLiveSource = if (plan.exportProviders) buildActiveLiveSourceBackup(providers) else null
            if (sourceProviders.size != providerEntities.size) {
                return@withContext com.streamvault.domain.model.Result.error(
                    "Cannot export backup because one or more providers have no typed configuration snapshot"
                )
            }
            val providerCredentials = sourceProviders.takeIf { plan.exportProviders }.orEmpty().mapNotNull { it.toBackupCredentials() }
            val localPlaylistExporter = LocalPlaylistBackup.Exporter(runCatching { context.filesDir }.getOrNull())
            val providerSnapshots = providers.takeIf { plan.exportProviders }.orEmpty().map { provider ->
                val configuration = when (val config = provider.toTypedConfiguration()) {
                    is com.streamvault.domain.model.XtreamConfig -> config.copy(password = "")
                    is com.streamvault.domain.model.M3uConfig -> config
                    is com.streamvault.domain.model.StalkerConfig -> config.copy(
                        password = "",
                        transportGrant = null
                    )
                    is com.streamvault.domain.model.JellyfinConfig -> config.copy(credential = "")
                }
                configuration.toBackupSnapshot(
                    StableProvider(
                        id = provider.id,
                        name = provider.name,
                        type = provider.type,
                        isActive = provider.isActive,
                        status = provider.status,
                        lastSyncedAt = provider.lastSyncedAt,
                        createdAt = provider.createdAt
                    ),
                    accountRuntime = provider.toAccountRuntime()
                ).let { snapshot ->
                    // A playlist stored in app storage is lost with the device unless it travels along.
                    val localContent = (configuration as? com.streamvault.domain.model.M3uConfig)
                        ?.let { localPlaylistExporter.read(it.playlistUrl) }
                    if (localContent == null) snapshot else snapshot.copy(localPlaylistContent = localContent)
                }
            }
            val providerIds = providerEntities.map { it.id }
            val providersById = providers.associateBy { it.id }

            // Gather all favorites across all types. The stored key and hints let favorites whose
            // catalog row is gone (grace period) export again.
            val favoriteIdentityHints = mutableMapOf<Long, PortableIdentityHints>()
            val liveFavs = providerIds.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { providerId ->
                favoriteDao.getAllByType(providerId, "LIVE").first().map { entity ->
                    favoriteIdentityHints[entity.id] = entity.toPortableIdentityHints()
                    entity.toDomain()
                }
            }
            val movieFavs = providerIds.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { providerId ->
                favoriteDao.getAllByType(providerId, "MOVIE").first().map { entity ->
                    favoriteIdentityHints[entity.id] = entity.toPortableIdentityHints()
                    entity.toDomain()
                }
            }
            val seriesFavs = providerIds.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { providerId ->
                favoriteDao.getAllByType(providerId, "SERIES").first().map { entity ->
                    favoriteIdentityHints[entity.id] = entity.toPortableIdentityHints()
                    entity.toDomain()
                }
            }
            // Entries whose catalog row is gone export from their stored key (schema v95).
            // Orphans without a stored key (gone before v95) are skipped (and counted) instead
            // of failing the backup.
            val skippedOrphans = linkedMapOf<String, Int>()
            fun countSkipped(section: String, count: Int) {
                if (count > 0) skippedOrphans[section] = (skippedOrphans[section] ?: 0) + count
            }
            val allFavorites = (liveFavs + movieFavs + seriesFavs).map { favorite ->
                favorite.withPortableIdentity(channelDao, movieDao, seriesDao)
            }

            // Gather all custom groups
            val liveGroups = providerIds.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { providerId ->
                virtualGroupDao.getByType(providerId, "LIVE").first().map { it.toDomain() }
            }
            val movieGroups = providerIds.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { providerId ->
                virtualGroupDao.getByType(providerId, "MOVIE").first().map { it.toDomain() }
            }
            val seriesGroups = providerIds.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { providerId ->
                virtualGroupDao.getByType(providerId, "SERIES").first().map { it.toDomain() }
            }
            val allGroups = liveGroups + movieGroups + seriesGroups

            val playbackHistory = (if (plan.exportPlaybackHistory) playbackHistoryDao.getAllSync() else emptyList()).map { it.toDomain() }
                .map { history -> history.withPortableIdentity(channelDao, movieDao, seriesDao, episodeDao) }
            val multiViewPresets = mapOf(
                "preset_1" to if (!plan.exportMultiViewPresets || providers.isEmpty()) emptyList() else preferencesRepository.getMultiViewPreset(0).first(),
                "preset_2" to if (!plan.exportMultiViewPresets || providers.isEmpty()) emptyList() else preferencesRepository.getMultiViewPreset(1).first(),
                "preset_3" to if (!plan.exportMultiViewPresets || providers.isEmpty()) emptyList() else preferencesRepository.getMultiViewPreset(2).first()
            )
            val portableMultiViewPresets = multiViewPresets.mapValues { (_, channelIds) ->
                channelIds.mapNotNull { channelId ->
                    channelDao.getById(channelId)?.let { channel ->
                        providersById[channel.providerId]?.let { provider ->
                            PortableChannelReference(
                                provider = provider.toBackupProviderReference(),
                                streamId = channel.streamId,
                                name = channel.name,
                                streamUrl = channel.streamUrl,
                                remoteCategoryId = channel.categoryId
                            )
                        }
                    }
                }
            }
            val expectedMultiViewEntries = multiViewPresets.values.sumOf { it.size }
            val exportedMultiViewEntries = portableMultiViewPresets.values.sumOf { it.size }
            countSkipped("split-screen preset channels", expectedMultiViewEntries - exportedMultiViewEntries)
            val protectedCategories = providers.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { provider ->
                categoryRepository.getCategories(provider.id).first()
                    .filter { it.isUserProtected }
                    .map { category ->
                        ProtectedCategoryBackup(
                            providerServerUrl = provider.serverUrl,
                            providerUsername = provider.username,
                            providerStalkerMacAddress = provider.stalkerMacAddress.takeIf { it.isNotBlank() },
                            categoryId = category.id,
                            categoryName = category.name,
                            type = category.type,
                            providerType = provider.type
                        )
                    }
            }
            val providerEpgAssignments = if (plan.exportProviders) buildProviderEpgAssignmentBackups(providers) else null
            val manualEpgMappings = if (plan.exportSavedLibrary) {
                buildManualEpgMappingBackups(providers) { countSkipped("manual EPG mappings", 1) }
            } else {
                null
            }
            val m3uClassificationOverrides = if (plan.exportProviders && m3uClassificationDao != null) {
                providers.filter { it.type == ProviderType.M3U }.flatMap { provider ->
                    m3uClassificationDao.getOverrides(provider.id).map { override ->
                        M3uClassificationOverrideBackup(
                            provider = provider.toBackupProviderReference(),
                            sourceKey = override.sourceKey,
                            streamId = override.streamId,
                            targetType = override.targetType,
                            groupKey = override.groupKey,
                            seriesKey = override.seriesKey,
                            seriesName = override.seriesName,
                            seasonNumber = override.seasonNumber,
                            episodeNumber = override.episodeNumber,
                            episodeTitle = override.episodeTitle
                        )
                    }
                }
            } else {
                null
            }
            val m3uClassificationRules = if (plan.exportProviders && m3uClassificationDao != null) {
                providers.filter { it.type == ProviderType.M3U }.flatMap { provider ->
                    m3uClassificationDao.getCategoryRules(provider.id).map { rule ->
                        M3uClassificationRuleBackup(
                            provider = provider.toBackupProviderReference(),
                            groupKey = rule.groupKey,
                            targetType = rule.targetType
                        )
                    }
                }
            } else {
                null
            }
            val programReminders = programReminderManager.takeIf { plan.exportProviders }?.observeUpcomingReminders()?.first()
                ?.filter { it.programStartTime > System.currentTimeMillis() && !it.isDismissed }
                ?.map { reminder ->
                    val provider = providersById[reminder.providerId]
                        ?: return@withContext Result.error(
                            "Cannot export Program Reminders: '${reminder.programTitle}' references missing provider ${reminder.providerId}"
                        )
                    ProgramReminderBackup(
                        provider = provider.toBackupProviderReference(),
                        channelId = reminder.channelId,
                        channelName = reminder.channelName,
                        programTitle = reminder.programTitle,
                        programStartTime = reminder.programStartTime,
                        leadTimeMinutes = reminder.leadTimeMinutes
                    )
                }
            val scheduledRecordings = (if (plan.exportRecordingSchedules) recordingManager.observeRecordingItems().first() else emptyList())
                .filter { it.status == RecordingStatus.SCHEDULED && it.scheduledEndMs > System.currentTimeMillis() }
                .mapNotNull { item ->
                    val provider = providersById[item.providerId]
                        ?: return@withContext Result.error(
                            "Cannot export Recording Schedules: '${item.channelName}' references missing provider ${item.providerId}"
                        )
                    val legacy = item.toScheduledRecordingBackup(
                        provider = provider,
                        schedule = item.scheduleId?.let { scheduleId -> recordingScheduleDao.getById(scheduleId) }
                    )
                    val channel = channelDao.getById(item.channelId)
                    if (channel == null) {
                        countSkipped("recording schedules", 1)
                        return@mapNotNull null
                    }
                    legacy.copy(channel = channel.toPortableContentReference(provider.toBackupProviderReference()))
                }
                .normalizedRecurringBackups()
            val recordingStorage = if (!plan.exportRecordingSchedules) null else recordingManager.observeStorageState().first().let { storage ->
                RecordingStorageBackup(
                    fileNamePattern = storage.fileNamePattern,
                    retentionDays = storage.retentionDays,
                    maxSimultaneousRecordings = storage.maxSimultaneousRecordings
                )
            }
            val builtProviderPreferences = if (plan.exportPreferences) {
                buildPortableProviderPreferences(providers, includeSavedLibrary = plan.exportSavedLibrary)
            } else {
                val unresolved = mutableListOf<String>()
                PortableProviderPreferencesBackup(
                    hiddenChannels = if (plan.exportSavedLibrary) buildPortableHiddenChannels(providers, unresolved) else emptyList(),
                    unresolvedReferences = unresolved
                )
            }
            // Settings can outlive what they point at (a deleted group or provider, a channel the
            // provider dropped). Users cannot clear those leftovers, so they are skipped like
            // orphaned favorites. They also stay out of the file: restore reports anything listed
            // as unresolved there as a partial restore.
            countSkipped("provider settings", builtProviderPreferences.unresolvedReferences.size)
            val portableProviderPreferences = builtProviderPreferences.copy(unresolvedReferences = emptyList())
            val ungroupedFavorites = allFavorites.filter { it.groupId == null }
            val portableFavorites = ungroupedFavorites.mapNotNull { favorite ->
                favorite.toPortableContentReference(providersById, channelDao, movieDao, seriesDao, favoriteIdentityHints[favorite.id])?.let { reference ->
                    PortableFavoriteBackup(
                        content = reference,
                        position = favorite.position,
                        addedAt = favorite.addedAt
                    )
                }
            }
            countSkipped("favorites", ungroupedFavorites.size - portableFavorites.size)
            val portableCustomGroups = allGroups.map { group ->
                val provider = providersById[group.providerId]
                    ?: return@withContext Result.error("Cannot export custom group '${group.name}': provider is missing")
                val members = allFavorites.filter { favorite -> favorite.groupId == group.id }
                    .mapNotNull { favorite ->
                        favorite.toPortableContentReference(providersById, channelDao, movieDao, seriesDao, favoriteIdentityHints[favorite.id])?.let { reference ->
                            PortableFavoriteBackup(reference, favorite.position, favorite.addedAt)
                        }
                    }
                countSkipped("custom group members", allFavorites.count { it.groupId == group.id } - members.size)
                PortableCustomGroupBackup(
                    provider = provider.toBackupProviderReference(),
                    contentType = group.contentType,
                    name = group.name,
                    icon = group.iconEmoji,
                    position = group.position,
                    createdAt = group.createdAt,
                    members = members,
                    identityKey = group.identityKey
                )
            }
            val portablePlaybackHistory = playbackHistory.mapNotNull { history ->
                history.toPortableContentReference(providersById, channelDao, movieDao, seriesDao, episodeDao)?.let { reference ->
                    PortablePlaybackHistoryBackup(
                        content = reference,
                        resumePositionMs = history.resumePositionMs,
                        totalDurationMs = history.totalDurationMs,
                        lastWatchedAt = history.lastWatchedAt,
                        watchCount = history.watchCount,
                        watchedStatus = history.watchedStatus.name,
                        posterUrl = history.posterUrl,
                        seasonNumber = history.seasonNumber,
                        episodeNumber = history.episodeNumber
                    )
                }
            }
            countSkipped("playback history", playbackHistory.size - portablePlaybackHistory.size)
            // Channel preferences whose channel row is gone (schema v95 grace period) export from
            // their stored key and restore through the deferred ledger once the channel is back.
            val orphanContentPreferences = if (!plan.exportPreferences) {
                emptyList()
            } else {
                channelPreferenceDao?.getAllSync().orEmpty().mapNotNull { preference ->
                    val channel = channelDao.getById(preference.channelId)
                    if (channel != null && channel.providerId == preference.providerId) return@mapNotNull null
                    val aspectRatio = preference.aspectRatio?.trim()?.takeIf { it.isNotEmpty() }
                    val audioVideoOffsetMs = preference.audioVideoOffsetMs?.coerceIn(-2_000, 2_000)
                    if (aspectRatio == null && audioVideoOffsetMs == null) return@mapNotNull null
                    val provider = providersById[preference.providerId]
                    val remoteId = preference.remoteContentId
                        ?.takeIf { key -> key.toLongOrNull()?.let { it > 0L } == true }
                    if (provider == null || remoteId == null) {
                        countSkipped("channel preferences", 1)
                        return@mapNotNull null
                    }
                    PortableContentPreferenceBackup(
                        content = com.streamvault.domain.manager.PortableContentReference(
                            provider = provider.toBackupProviderReference(),
                            contentType = ContentType.LIVE,
                            remoteContentId = remoteId,
                            name = preference.matchTitle?.takeIf { it.isNotBlank() }
                        ),
                        aspectRatio = aspectRatio,
                        audioVideoOffsetMs = audioVideoOffsetMs
                    )
                }
            }
            val portableProtectedContent = providers.takeIf { plan.exportSavedLibrary }.orEmpty().flatMap { provider ->
                val reference = provider.toBackupProviderReference()
                // Only protected rows are read: a whole catalog does not fit in a TV box heap.
                val protectedSeries = seriesDao.getProtectedByProviderSync(provider.id)
                val protectedEpisodes = episodeDao.getProtectedByProviderSync(provider.id)
                val seriesByLocalId = protectedEpisodes.map { it.seriesId }.distinct().chunked(400)
                    .flatMap { seriesDao.getByIdsSync(it) }
                    .filter { it.providerId == provider.id }
                    .associateBy { it.id }
                // A sync running during the export can leave an episode without its series.
                val exportableEpisodes = protectedEpisodes.filter { it.seriesId in seriesByLocalId }
                countSkipped("protected episodes", protectedEpisodes.size - exportableEpisodes.size)
                buildList {
                    channelDao.getProtectedByProviderSync(provider.id).forEach { channel ->
                        add(PortableProtectedContentBackup(channel.toPortableContentReference(reference)))
                    }
                    movieDao.getProtectedByProviderSync(provider.id).forEach { movie ->
                        add(PortableProtectedContentBackup(movie.toPortableContentReference(reference)))
                    }
                    protectedSeries.forEach { series ->
                        add(PortableProtectedContentBackup(series.toPortableContentReference(reference)))
                    }
                    exportableEpisodes.forEach { episode ->
                        add(
                            PortableProtectedContentBackup(
                                episode.toPortableContentReference(reference, checkNotNull(seriesByLocalId[episode.seriesId]))
                            )
                        )
                    }
                }
            }
            val portableHiddenContent = portableProviderPreferences.hiddenChannels.map { channel ->
                PortableHiddenContentBackup(
                    com.streamvault.domain.manager.PortableContentReference(
                        provider = channel.provider,
                        contentType = ContentType.LIVE,
                        remoteContentId = channel.streamId.toString(),
                        remoteCategoryId = channel.remoteCategoryId?.toString(),
                        name = channel.name,
                        urlFallback = channel.streamUrl
                    )
                )
            }
            val portableContentPreferences = portableProviderPreferences.channelPreferences.map { preference ->
                PortableContentPreferenceBackup(
                    content = com.streamvault.domain.manager.PortableContentReference(
                        provider = preference.channel.provider,
                        contentType = ContentType.LIVE,
                        remoteContentId = preference.channel.streamId.toString(),
                        remoteCategoryId = preference.channel.remoteCategoryId?.toString(),
                        name = preference.channel.name,
                        urlFallback = preference.channel.streamUrl
                    ),
                    aspectRatio = preference.aspectRatio,
                    audioVideoOffsetMs = preference.audioVideoOffsetMs
                )
            } + orphanContentPreferences
            val portableVariantChoices = buildList {
                portableProviderPreferences.liveVariantSelections.forEach { choice ->
                    choice.remoteItemId?.let { remoteId ->
                        add(
                            PortableVariantChoiceBackup(
                                logicalGroupId = choice.logicalGroupId,
                                selectedContent = com.streamvault.domain.manager.PortableContentReference(
                                    provider = choice.provider,
                                    contentType = ContentType.LIVE,
                                    remoteContentId = remoteId,
                                    remoteCategoryId = choice.remoteCategoryId?.toString()
                                )
                            )
                        )
                    }
                }
                portableProviderPreferences.vodVariantSelections.forEach { choice ->
                    choice.remoteItemId?.let { remoteId ->
                        add(
                            PortableVariantChoiceBackup(
                                logicalGroupId = choice.logicalGroupId,
                                selectedContent = com.streamvault.domain.manager.PortableContentReference(
                                    provider = choice.provider,
                                    contentType = choice.contentType ?: ContentType.MOVIE,
                                    remoteContentId = remoteId,
                                    remoteCategoryId = choice.remoteCategoryId?.toString()
                                )
                            )
                        )
                    }
                }
            }
            val portableManualEpgMappings = manualEpgMappings.orEmpty().map { mapping ->
                PortableManualEpgMappingV14Backup(
                    content = com.streamvault.domain.manager.PortableContentReference(
                        provider = mapping.channel.provider,
                        contentType = ContentType.LIVE,
                        remoteContentId = mapping.channel.streamId.toString(),
                        remoteCategoryId = mapping.channel.remoteCategoryId?.toString(),
                        name = mapping.channel.name,
                        urlFallback = mapping.channel.streamUrl
                    ),
                    sourceUrl = mapping.sourceUrl,
                    xmltvChannelId = mapping.xmltvChannelId,
                    sourceType = mapping.sourceType,
                    matchType = mapping.matchType,
                    confidence = mapping.confidence,
                    source = mapping.source
                )
            }
            val portableMultiViewPresetsV14 = portableMultiViewPresets.map { (name, channels) ->
                PortableMultiViewPresetV14Backup(
                    name = name,
                    channels = channels.map { channel ->
                        com.streamvault.domain.manager.PortableContentReference(
                            provider = channel.provider,
                            contentType = ContentType.LIVE,
                            remoteContentId = channel.streamId.toString(),
                            remoteCategoryId = channel.remoteCategoryId?.toString(),
                            name = channel.name,
                            urlFallback = channel.streamUrl
                        )
                    }
                )
            }
            val portableSearchHistory = searchHistoryDao.takeIf { plan.exportPreferences }?.getAllSync()?.mapNotNull { history ->
                // Provider 0 is a search that belongs to no provider.
                val providerReference = if (history.providerId == 0L) {
                    null
                } else {
                    providersById[history.providerId]?.toBackupProviderReference()
                        ?: run {
                            countSkipped("search history", 1)
                            return@mapNotNull null
                        }
                }
                PortableSearchHistoryBackup(
                    query = history.query,
                    contentScope = history.contentScope,
                    provider = providerReference,
                    usedAt = history.usedAt,
                    useCount = history.useCount
                )
            }

            if (skippedOrphans.isNotEmpty()) {
                android.util.Log.w(
                    "BackupManager",
                    "Backup export skipped entries whose catalog item or provider no longer exists: " +
                        skippedOrphans.entries.joinToString { (section, count) -> "$section=$count" }
                )
            }

            val backupData = BackupData(
                version = CURRENT_BACKUP_VERSION,
                preferences = prefs.takeIf { plan.exportPreferences },
                providers = null,
                providerSnapshots = providerSnapshots.takeIf { plan.exportProviders },
                favorites = null,
                virtualGroups = null,
                playbackHistory = null,
                multiViewPresets = null,
                portableMultiViewPresets = portableMultiViewPresets.takeIf { plan.exportMultiViewPresets },
                protectedCategories = protectedCategories.takeIf { plan.exportSavedLibrary },
                scheduledRecordings = scheduledRecordings.takeIf { plan.exportRecordingSchedules },
                portableProviderPreferences = portableProviderPreferences.takeIf { plan.exportPreferences },
                recordingStorage = recordingStorage,
                providerCredentials = providerCredentials.takeIf { it.isNotEmpty() },
                sportsProviders = sportsProviderConfigs?.map(SportsProviderConfig::toBackup),
                sportsProviderCredentials = sportsProviderCredentials.takeIf { it.isNotEmpty() },
                epgSources = epgSourceDao.takeIf { plan.exportProviders }?.getAllSync()?.map { it.toDomain() },
                providerEpgAssignments = providerEpgAssignments,
                manualEpgMappings = null,
                m3uClassificationOverrides = m3uClassificationOverrides,
                m3uClassificationRules = m3uClassificationRules,
                programReminders = programReminders,
                combinedM3uProfiles = combinedM3uProfiles,
                activeLiveSource = activeLiveSource,
                portableFavorites = portableFavorites.takeIf { plan.exportSavedLibrary },
                portableCustomGroups = portableCustomGroups.takeIf { plan.exportSavedLibrary },
                portablePlaybackHistory = portablePlaybackHistory.takeIf { plan.exportPlaybackHistory },
                portableProtectedContent = portableProtectedContent.takeIf { plan.exportSavedLibrary },
                portableSearchHistory = portableSearchHistory,
                portableHiddenContent = portableHiddenContent.takeIf { plan.exportSavedLibrary },
                portableContentPreferences = portableContentPreferences.takeIf { plan.exportPreferences },
                portableVariantChoices = portableVariantChoices.takeIf { plan.exportPreferences },
                portableManualEpgMappings = portableManualEpgMappings.takeIf { plan.exportSavedLibrary },
                portableMultiViewPresetsV14 = portableMultiViewPresetsV14.takeIf { plan.exportMultiViewPresets },
                stremioAddons = stremioAddonDao.takeIf { plan.exportStremioAddons }?.getAll()?.map(StremioAddonEntity::toBackup),
                stremioPlaybackHistory = stremioPlaybackHistoryDao.takeIf { plan.exportPlaybackHistory }?.getAll()?.map(StremioPlaybackHistoryEntity::toBackup)
            )

            // Compute checksum over the data without checksum field
            val backupWithChecksum = backupData.copy(checksum = buildSha256Checksum(backupData))

            // 2. Serialize and write to URI with the same admission limit used
            // by restore. This prevents the app from producing a backup that
            // its own importer must reject.
            val outputStream = openBackupOutputStream(uriString)
                ?: return@withContext com.streamvault.domain.model.Result.error("Failed to open output stream")
            outputOpened = true
            try {
                BoundedOutputStream(outputStream, MAX_BACKUP_BYTES).use { boundedOutput ->
                    OutputStreamWriter(boundedOutput, Charsets.UTF_8).use { writer ->
                        writeBackupDataJson(writer, backupWithChecksum)
                    }
                }
            } catch (tooLarge: BackupOutputTooLargeException) {
                deleteBackupTarget(uriString)
                return@withContext com.streamvault.domain.model.Result.error(
                    "Backup exceeds the maximum supported size of $MAX_BACKUP_BYTES bytes",
                    tooLarge
                )
            }

            // Read the file back with the importer's own checks: a backup that cannot be
            // restored must be reported now, not on the day it is needed.
            requireRestorable(uriString)

            com.streamvault.domain.model.Result.success(Unit)
        } catch (cancelled: CancellationException) {
            if (outputOpened) withContext(NonCancellable) { deleteBackupTarget(uriString) }
            throw cancelled
        } catch (e: Exception) {
            if (outputOpened) deleteBackupTarget(uriString)
            com.streamvault.domain.model.Result.error("Failed to export backup: ${e.message}", e)
        } catch (oom: OutOfMemoryError) {
            if (outputOpened) deleteBackupTarget(uriString)
            com.streamvault.domain.model.Result.error(
                BackupImportIssue.FAILED.englishMessage,
                BackupImportException(BackupImportIssue.FAILED, cause = oom)
            )
        }
    }

    override suspend fun inspectBackup(uriString: String): Result<BackupPreview> = withContext(Dispatchers.IO) {
        try {
            val parsedBackup = readBackupData(uriString)
                ?: return@withContext Result.error(BackupImportIssue.CANNOT_OPEN.englishMessage, BackupImportException(BackupImportIssue.CANNOT_OPEN))
            val rawBackupData = parsedBackup.data
            if (rawBackupData.version > CURRENT_BACKUP_VERSION) {
                return@withContext Result.error(BackupImportIssue.UNSUPPORTED_VERSION.englishMessage, BackupImportException(BackupImportIssue.UNSUPPORTED_VERSION))
            }
            if (rawBackupData.isStructurallyEmpty()) {
                return@withContext Result.error(BackupImportIssue.NO_IMPORTABLE_DATA.englishMessage, BackupImportException(BackupImportIssue.NO_IMPORTABLE_DATA))
            }
            if (!verifyChecksum(parsedBackup)) {
                return@withContext Result.error(BackupImportIssue.CHECKSUM_MISMATCH.englishMessage, BackupImportException(BackupImportIssue.CHECKSUM_MISMATCH))
            }
            val backupData = rawBackupData.withLegacyProviderProjection()

            val existingProviders = loadStoredProviders()
            val existingProviderIds = existingProviders.map { it.id }
            val existingGroups = buildList {
                existingProviderIds.forEach { providerId ->
                    addAll(virtualGroupDao.getByType(providerId, "LIVE").first())
                    addAll(virtualGroupDao.getByType(providerId, "MOVIE").first())
                    addAll(virtualGroupDao.getByType(providerId, "SERIES").first())
                }
            }
            val existingFavorites = buildList {
                existingProviderIds.forEach { providerId ->
                    addAll(favoriteDao.getAllByType(providerId, "LIVE").first())
                    addAll(favoriteDao.getAllByType(providerId, "MOVIE").first())
                    addAll(favoriteDao.getAllByType(providerId, "SERIES").first())
                }
            }
            val existingHistory = playbackHistoryDao.getAllSync()
            val existingStremioAddonUrls = stremioAddonDao?.getAll()
                ?.mapTo(hashSetOf()) { it.installUrl }
                .orEmpty()
            val existingStremioHistoryKeys = stremioPlaybackHistoryDao?.getAll()
                ?.mapTo(hashSetOf()) { it.contentKey }
                .orEmpty()
            val existingSportsProviderIds = sportsProviderStore?.configurations()
                ?.mapTo(hashSetOf()) { it.instanceId }
                .orEmpty()
            val existingProtectedCategories = existingProviders.flatMap { provider ->
                categoryRepository.getCategories(provider.id).first()
                    .filter { it.isUserProtected }
                    .map { category -> Triple(provider, category.name.lowercase(), category.type) }
            }
            val existingScheduledRecordings = recordingManager.observeRecordingItems().first()
                .filter { it.status == RecordingStatus.SCHEDULED }

            val providersByIdentity = existingProviders.associateBy { it.backupIdentity() }
            val backupProviderIdMap = backupData.providers.orEmpty().mapNotNull { provider ->
                providersByIdentity[provider.backupIdentity()]?.let { stored ->
                    provider.id to stored.id
                }
            }.toMap()
            val groupKeys = existingGroups.mapTo(hashSetOf()) {
                SavedGroupConflictKey(it.providerId, it.name.lowercase(), it.contentType)
            }
            val groupNameById = existingGroups.associate { group ->
                group.id to SavedGroupConflictKey(group.providerId, group.name.lowercase(), group.contentType)
            }
            val favoriteKeys = existingFavorites.map { favorite ->
                val domainFavorite = favorite.toDomain().withPortableIdentity(channelDao, movieDao, seriesDao)
                SavedFavoriteConflictKey(
                    providerId = favorite.providerId,
                    contentType = favorite.contentType,
                    remoteContentId = domainFavorite.remoteContentId ?: "legacy:${favorite.contentId}",
                    group = favorite.groupId?.let { groupNameById[it]?.name }
                )
            }.toHashSet()
            val historyKeys = existingHistory.map { history ->
                val domainHistory = history.toDomain().withPortableIdentity(channelDao, movieDao, seriesDao, episodeDao)
                SavedHistoryConflictKey(
                    providerId = history.providerId,
                    contentType = history.contentType,
                    remoteContentId = domainHistory.remoteContentId ?: "legacy:${history.contentId}",
                    parentRemoteContentId = domainHistory.remoteSeriesId
                )
            }.toHashSet()
            fun hasHistoryConflict(incoming: SavedHistoryConflictKey): Boolean = historyKeys.any { existing ->
                existing.providerId == incoming.providerId &&
                    existing.contentType == incoming.contentType &&
                    existing.remoteContentId == incoming.remoteContentId &&
                    (incoming.parentRemoteContentId == null ||
                        existing.parentRemoteContentId == null ||
                        existing.parentRemoteContentId == incoming.parentRemoteContentId)
            }
            val protectedCategoryKeys = existingProtectedCategories.mapTo(hashSetOf()) { (provider, name, type) ->
                Triple(provider.id, name, type)
            }
            val portableFavoriteItems = buildList<Pair<PortableFavoriteBackup, String?>> {
                backupData.portableFavorites.orEmpty().forEach { favorite ->
                    add(favorite to null)
                }
                backupData.portableCustomGroups.orEmpty().forEach { group ->
                    group.members.forEach { favorite ->
                        add(favorite to group.name.lowercase())
                    }
                }
            }
            val providerConflicts = backupData.providers.orEmpty().count { it.backupIdentity() in providersByIdentity }
            val sportsProviderConflicts = backupData.sportsProviders.orEmpty().count {
                it.instanceId in existingSportsProviderIds
            }
            val groupConflicts = if (backupData.portableCustomGroups != null) {
                backupData.portableCustomGroups.orEmpty().count { group ->
                    val targetProviderId = existingProviders.findUnambiguousPortableProvider(group.provider)?.id
                        ?: return@count false
                    SavedGroupConflictKey(targetProviderId, group.name.lowercase(), group.contentType) in groupKeys
                }
            } else {
                backupData.virtualGroups.orEmpty().count { group ->
                    val targetProviderId = backupProviderIdMap[group.providerId] ?: return@count false
                    SavedGroupConflictKey(targetProviderId, group.name.lowercase(), group.contentType) in groupKeys
                }
            }
            val favoriteConflicts = if (
                backupData.portableFavorites != null || backupData.portableCustomGroups != null
            ) {
                portableFavoriteItems.count { (favorite, groupName) ->
                    val targetProviderId = existingProviders
                        .findUnambiguousPortableProvider(favorite.content.provider)
                        ?.id ?: return@count false
                    SavedFavoriteConflictKey(
                        providerId = targetProviderId,
                        contentType = favorite.content.contentType,
                        remoteContentId = favorite.content.remoteContentId,
                        group = groupName
                    ) in favoriteKeys
                }
            } else {
                backupData.favorites.orEmpty().count {
                    val targetProviderId = backupProviderIdMap[it.providerId] ?: return@count false
                    SavedFavoriteConflictKey(
                        providerId = targetProviderId,
                        contentType = it.contentType,
                        remoteContentId = it.remoteContentId ?: "legacy:${it.contentId}",
                        group = it.groupId?.let { groupId ->
                            backupData.virtualGroups.orEmpty().firstOrNull { group -> group.id == groupId }?.name?.lowercase()
                        }
                    ) in favoriteKeys
                }
            }
            val historyConflicts = if (backupData.portablePlaybackHistory != null) {
                backupData.portablePlaybackHistory.orEmpty().count { history ->
                    val targetProviderId = existingProviders
                        .findUnambiguousPortableProvider(history.content.provider)
                        ?.id ?: return@count false
                    SavedHistoryConflictKey(
                        providerId = targetProviderId,
                        contentType = history.content.contentType,
                        remoteContentId = history.content.remoteContentId,
                        parentRemoteContentId = history.content.parentRemoteContentId
                    ).let(::hasHistoryConflict)
                }
            } else {
                backupData.playbackHistory.orEmpty().count {
                    val targetProviderId = backupProviderIdMap[it.providerId] ?: return@count false
                    SavedHistoryConflictKey(
                        providerId = targetProviderId,
                        contentType = it.contentType,
                        remoteContentId = it.remoteContentId ?: "legacy:${it.contentId}",
                        parentRemoteContentId = it.remoteSeriesId
                    ).let(::hasHistoryConflict)
                }
            }
            val protectedCategoryConflicts = backupData.protectedCategories.orEmpty().count { incoming ->
                val provider = providersByIdentity[incoming.backupIdentity()] ?: return@count false
                Triple(provider.id, incoming.categoryName.lowercase(), incoming.type) in protectedCategoryKeys
            }
            val recordingConflicts = countScheduledRecordingConflicts(
                incoming = backupData.scheduledRecordings.orEmpty().normalizedRecurringBackups(),
                providersByIdentity = providersByIdentity,
                existing = existingScheduledRecordings
            )

            Result.success(
                BackupPreview(
                    version = backupData.version,
                    providerCount = backupData.providers.orEmpty().size + backupData.sportsProviders.orEmpty().size,
                    favoriteCount = if (
                        backupData.portableFavorites != null || backupData.portableCustomGroups != null
                    ) {
                        portableFavoriteItems.size
                    } else {
                        backupData.favorites.orEmpty().size
                    },
                    groupCount = backupData.portableCustomGroups?.size
                        ?: backupData.virtualGroups.orEmpty().size,
                    playbackHistoryCount = (
                        backupData.portablePlaybackHistory?.size
                            ?: backupData.playbackHistory.orEmpty().size
                        ) + backupData.stremioPlaybackHistory.orEmpty().size,
                    multiViewPresetCount = backupData.portableMultiViewPresetsV14?.count { it.channels.isNotEmpty() }
                        ?: backupData.portableMultiViewPresets?.count { it.value.isNotEmpty() }
                        ?: backupData.multiViewPresets.orEmpty().count { it.value.isNotEmpty() },
                    preferenceCount = backupData.preferences.orEmpty().size,
                    availableSections = BackupExportPlan(
                        exportPreferences = backupData.preferences != null || backupData.portableProviderPreferences != null ||
                            backupData.portableSearchHistory != null || backupData.portableContentPreferences != null || backupData.portableVariantChoices != null,
                        exportProviders = backupData.providers != null || backupData.providerSnapshots != null || backupData.sportsProviders != null ||
                            backupData.epgSources != null || backupData.providerEpgAssignments != null || backupData.combinedM3uProfiles != null ||
                            backupData.m3uClassificationOverrides != null || backupData.m3uClassificationRules != null || backupData.programReminders != null,
                        exportSavedLibrary = backupData.favorites != null || backupData.virtualGroups != null ||
                            backupData.portableFavorites != null || backupData.portableCustomGroups != null ||
                            backupData.protectedCategories != null || backupData.portableProtectedContent != null ||
                            backupData.portableHiddenContent != null || backupData.portableManualEpgMappings != null || backupData.manualEpgMappings != null,
                        exportPlaybackHistory = backupData.playbackHistory != null || backupData.portablePlaybackHistory != null || backupData.stremioPlaybackHistory != null,
                        exportMultiViewPresets = backupData.multiViewPresets != null || backupData.portableMultiViewPresets != null || backupData.portableMultiViewPresetsV14 != null,
                        exportRecordingSchedules = backupData.scheduledRecordings != null || backupData.recordingStorage != null,
                        exportStremioAddons = backupData.stremioAddons != null
                    ),
                    protectedCategoryCount = backupData.protectedCategories.orEmpty().size,
                    scheduledRecordingCount = backupData.scheduledRecordings.orEmpty().normalizedRecurringBackups().size,
                    providerConflicts = providerConflicts + sportsProviderConflicts,
                    favoriteConflicts = favoriteConflicts,
                    groupConflicts = groupConflicts,
                    historyConflicts = historyConflicts + backupData.stremioPlaybackHistory.orEmpty().count {
                        it.contentKey in existingStremioHistoryKeys
                    },
                    protectedCategoryConflicts = protectedCategoryConflicts,
                    recordingConflicts = recordingConflicts,
                    stremioAddonCount = backupData.stremioAddons.orEmpty().size,
                    stremioAddonConflicts = backupData.stremioAddons.orEmpty().count {
                        it.installUrl in existingStremioAddonUrls
                    }
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            val typed = e.asImportIssue()
            Result.error("Failed to inspect backup: ${typed.message}", typed)
        } catch (oom: OutOfMemoryError) {
            Result.error(BackupImportIssue.FAILED.englishMessage, BackupImportException(BackupImportIssue.FAILED, cause = oom))
        }
    }

    override suspend fun importConfig(
        uriString: String,
        plan: BackupImportPlan
    ): com.streamvault.domain.model.Result<BackupImportResult> =
        runDetachedFromCaller { backupOperationMutex.withLock { importConfigLocked(uriString, plan) } }

    private suspend fun importConfigLocked(
        uriString: String,
        plan: BackupImportPlan
    ): com.streamvault.domain.model.Result<BackupImportResult> = withContext(Dispatchers.IO) {
        try {
            legacyCombinedIdentityMigrator?.migrate()
            val parsedBackup = readBackupData(uriString)
                ?: return@withContext com.streamvault.domain.model.Result.error(BackupImportIssue.CANNOT_OPEN.englishMessage, BackupImportException(BackupImportIssue.CANNOT_OPEN))
            val rawBackupData = parsedBackup.data

            if (rawBackupData.version > CURRENT_BACKUP_VERSION) {
                return@withContext com.streamvault.domain.model.Result.error(BackupImportIssue.UNSUPPORTED_VERSION.englishMessage, BackupImportException(BackupImportIssue.UNSUPPORTED_VERSION))
            }
            if (rawBackupData.isStructurallyEmpty()) {
                return@withContext com.streamvault.domain.model.Result.error(BackupImportIssue.NO_IMPORTABLE_DATA.englishMessage, BackupImportException(BackupImportIssue.NO_IMPORTABLE_DATA))
            }
            if (!verifyChecksum(parsedBackup)) {
                return@withContext com.streamvault.domain.model.Result.error(BackupImportIssue.CHECKSUM_MISMATCH.englishMessage, BackupImportException(BackupImportIssue.CHECKSUM_MISMATCH))
            }
            val backupData = rawBackupData.withLegacyProviderProjection()
            // Read before any section runs: restoring preferences can install a PIN from the backup.
            val mayRemoveLocks = plan.parentalVerified || preferencesRepository.hasParentalPinNow() != true

            val restoreKey = buildRestoreKey(rawBackupData, plan)
            var checkpoint = loadOrCreateCheckpoint(restoreKey)
            // Every state but RUNNING is an attempt that ran to its end, including one still waiting
            // for a provider sync: an explicit import must redo the Room section instead of skipping
            // it and still reporting it as imported. Only a crashed (RUNNING) attempt resumes.
            val previousAttemptFinished = checkpoint.state == RESTORE_STATE_COMPLETE ||
                checkpoint.state == RESTORE_STATE_PARTIAL ||
                checkpoint.state == RESTORE_STATE_WAITING_FOR_SYNC
            if (previousAttemptFinished) {
                // A completed restore is a durable crash-recovery boundary, not a one-time
                // consumption marker. The user may intentionally import the same backup again
                // after deleting a provider or other restored data. Reopen the checkpoint so the
                // normal conflict strategy can safely skip or replace the current destination.
                // The ledger job shares this key, so its finished items are cleared first; the
                // portable stage below queues them again. Clearing before reopening keeps a crash
                // in between safe: the checkpoint is still finished and the next import repeats this.
                backupRestoreLedgerDao?.resetJobForNewAttempt(restoreKey, System.currentTimeMillis())
                checkpoint = checkpoint.reopenForExplicitReplay()
            }
            // SET-14: the pre-import preference snapshot is only valid while an attempt is still
            // running, i.e. the previous process died mid-way. Once an attempt reached any terminal
            // state its snapshot is stale: restoring it would revert settings the user changed since.
            val priorAttemptCrashed = !previousAttemptFinished && checkpoint.state == RESTORE_STATE_RUNNING
            if (!priorAttemptCrashed && (checkpoint.state != RESTORE_STATE_RUNNING || checkpoint.preferenceSnapshotJson != null)) {
                checkpoint = checkpoint.copy(
                    state = RESTORE_STATE_RUNNING,
                    preferenceSnapshotJson = null,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                ).persist(clearPreferenceSnapshot = true)
            }

            var storedProviders = loadStoredProviders()
            val importedSections = mutableListOf<String>()
            val skippedSections = mutableListOf<String>()
            val failedSections = mutableListOf<String>()
            val unresolvedReferences = mutableListOf<String>()
            var restoreSportsSourceReferences = plan.importProviders

            if (!checkpoint.roomComplete) {
                val roomCheckpoint = checkpoint.copy(
                    roomComplete = false,
                    state = RESTORE_STATE_RUNNING,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
                val roomRestoreResult = try {
                    restoreRoomBackedSections(
                        backupData = backupData,
                        plan = plan,
                        initialStoredProviders = storedProviders,
                        localPlaylistContent = rawBackupData.localPlaylistContentByIdentity(),
                        mayRemoveLocks = mayRemoveLocks
                    )
                } catch (cancelled: CancellationException) {
                    // The Room section is transactional, so nothing was committed; the checkpoint stays RUNNING.
                    throw cancelled
                } catch (error: Exception) {
                    checkpoint = checkpoint.copy(
                        state = RESTORE_STATE_FAILED_BEFORE_COMMIT,
                        lastError = "Room: ${error.message}",
                        updatedAt = System.currentTimeMillis()
                    ).persist()
                    return@withContext com.streamvault.domain.model.Result.success(
                        BackupImportResult(
                            outcome = BackupRestoreOutcome.FAILED_BEFORE_COMMIT,
                            failedSections = listOf(BackupSections.failure(BackupSection.DATABASE, BackupFailureReason.RESTORE_FAILED, error.message))
                        )
                    )
                }
                storedProviders = roomRestoreResult.storedProviders
                importedSections += roomRestoreResult.importedSections
                skippedSections += roomRestoreResult.skippedSections
                unresolvedReferences += roomRestoreResult.unresolvedReferences
                if (roomRestoreResult.failedLocalPlaylists > 0) {
                    // These providers were not restored: pointing them at a missing file would be worse.
                    failedSections += BackupSections.failure(
                        BackupSection.PROVIDERS,
                        BackupFailureReason.FAILED_COUNT,
                        roomRestoreResult.failedLocalPlaylists
                    )
                }
                if (roomRestoreResult.unresolvedReferences.isNotEmpty()) {
                    failedSections += BackupSections.failure(BackupSection.SAVED_LIBRARY_HISTORY, BackupFailureReason.UNRESOLVED, roomRestoreResult.unresolvedReferences.size)
                }
                checkpoint = roomCheckpoint.copy(
                    roomComplete = roomRestoreResult.unresolvedReferences.isEmpty(),
                    updatedAt = System.currentTimeMillis()
                ).persist()
            } else {
                importedSections += importedRoomSections(backupData, plan)
                skippedSections += skippedRoomSections(backupData, plan)
            }

            // SET-15: bundled (Drive) credentials are applied as soon as the providers exist, even if a
            // later section fails and the overall outcome ends up PARTIAL.
            var unmatchedCredentialCount = 0
            if (plan.importProviders && plan.providerCredentials.isNotEmpty()) {
                try {
                    val applied = applyBundledCredentials(plan.providerCredentials)
                    unmatchedCredentialCount = applied.unmatched
                    storedProviders = loadStoredProviders()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    unmatchedCredentialCount = plan.providerCredentials.size
                    failedSections += BackupSections.failure(BackupSection.PROVIDERS, BackupFailureReason.RESTORE_FAILED, error.message)
                }
            }

            if (backupData.sportsProviders != null) {
                if (plan.importProviders) {
                    try {
                        restoreSportsProviders(
                            providers = backupData.sportsProviders.orEmpty(),
                            credentials = backupData.sportsProviderCredentials.orEmpty(),
                            conflictStrategy = plan.conflictStrategy
                        )
                        importedSections += BackupSection.PROVIDERS.english
                        skippedSections.remove(BackupSection.PROVIDERS.english)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        restoreSportsSourceReferences = false
                        failedSections += BackupSection.PROVIDERS.english
                    }
                } else {
                    restoreSportsSourceReferences = false
                    skippedSections += BackupSection.PROVIDERS.english
                }
            }

            if (plan.importPreferences) {
                val preferences = backupData.preferences
                val portablePreferences = backupData.portableProviderPreferences
                when {
                    preferences == null && portablePreferences == null -> skippedSections += BackupSection.PREFERENCES.english
                    checkpoint.preferencesComplete -> importedSections += BackupSection.PREFERENCES.english
                    else -> try {
                        // Only a crashed attempt may have left DataStore half-written; restore its
                        // durable pre-import snapshot first. A finished attempt took no such risk.
                        val snapshotToRestore = checkpoint.preferenceSnapshotJson.takeIf { priorAttemptCrashed }
                        checkpoint = checkpoint.ensurePreferenceSnapshot()
                        snapshotToRestore?.let { snapshotJson ->
                            restoreCheckpointPreferenceSnapshot(
                                gson.fromJson<Map<String, String>>(snapshotJson, MAP_STRING_STRING_TYPE)
                            )
                        }
                        preferences?.let {
                            restorePreferences(
                                it,
                                skipProviderScopedReferences = portablePreferences != null,
                                skipSportsProviderReferences = !restoreSportsSourceReferences,
                                parentalVerified = plan.parentalVerified,
                                keepExistingLists = plan.conflictStrategy == BackupConflictStrategy.KEEP_EXISTING
                            )
                        }
                        val preferenceUnresolved = portablePreferences?.let { portable ->
                            restorePortableProviderPreferences(
                                remapLegacyCombinedOrderReferences(backupData, if (backupData.version >= 14 && (
                                        portable.hiddenCategories.isNotEmpty() ||
                                            backupData.portableHiddenContent != null ||
                                            backupData.portableContentPreferences != null ||
                                            backupData.portableVariantChoices != null
                                        )) {
                                    portable.copy(
                                        hiddenCategories = emptyList(),
                                        hiddenChannels = emptyList(),
                                        channelPreferences = emptyList(),
                                        channelPreferencesSpecified = false,
                                        liveVariantSelections = emptyList(),
                                        liveVariantSelectionsSpecified = false,
                                        vodVariantSelections = emptyList(),
                                        vodVariantSelectionsSpecified = false
                                    )
                                } else portable, storedProviders),
                                storedProviders,
                                // Writing them here would drop what was hidden on this device. From
                                // version 14 the pending restore items add them (and Replace clears first).
                                writeHiddenLists = backupData.version < 14,
                                keepExisting = plan.conflictStrategy == BackupConflictStrategy.KEEP_EXISTING
                            )
                        }.orEmpty()
                        unresolvedReferences += preferenceUnresolved
                        val portableComplete = preferenceUnresolved.isEmpty()
                        if (!portableComplete) {
                            failedSections += BackupSections.failure(BackupSection.PROVIDER_SCOPED_PREFERENCES, BackupFailureReason.UNRESOLVED, preferenceUnresolved.size)
                        }
                        checkpoint = checkpoint.copy(
                            preferencesComplete = portableComplete,
                            preferenceSnapshotJson = checkpoint.preferenceSnapshotJson.takeIf {
                                !portableComplete ||
                                    (plan.importMultiViewPresets &&
                                        (backupData.multiViewPresets != null || backupData.portableMultiViewPresets != null))
                            },
                            updatedAt = System.currentTimeMillis()
                        ).persist(clearPreferenceSnapshot = portableComplete && !(
                            plan.importMultiViewPresets &&
                                (backupData.multiViewPresets != null || backupData.portableMultiViewPresets != null)
                        ))
                        importedSections += BackupSection.PREFERENCES.english
                    } catch (cancelled: CancellationException) {
                        // Never leave half-written preferences behind; the rollback itself is non-cancellable.
                        runCatchingPreferenceRollback(checkpoint)
                        throw cancelled
                    } catch (error: Exception) {
                        val suffix = if (checkpoint.preferenceSnapshotJson == null) {
                            "; no rollback snapshot was available"
                        } else {
                            runCatchingPreferenceRollback(checkpoint)
                                ?.let { "; previous settings could not be restored: ${it.message}" }
                                ?: "; previous settings restored"
                        }
                        failedSections += BackupSections.failure(BackupSection.PREFERENCES, BackupFailureReason.RESTORE_FAILED, "${error.message ?: "restore failed"}$suffix")
                    }
                }
            } else skippedSections += BackupSection.PREFERENCES.english

            if (plan.importMultiViewPresets) {
                val presets = backupData.multiViewPresets
                val portablePresets = backupData.portableMultiViewPresets
                when {
                    presets == null && portablePresets == null -> skippedSections += BackupSection.SPLIT_SCREEN_PRESETS.english
                    checkpoint.presetsComplete -> importedSections += BackupSection.SPLIT_SCREEN_PRESETS.english
                    else -> try {
                        checkpoint = checkpoint.ensurePreferenceSnapshot()
                        val keepExisting = plan.conflictStrategy == BackupConflictStrategy.KEEP_EXISTING
                        val portableUnresolved = portablePresets?.let {
                            if (backupData.version >= 14 && backupData.portableMultiViewPresetsV14 != null) {
                                emptyList()
                            } else {
                                restorePortableMultiViewPresets(it, storedProviders, keepExisting)
                            }
                        }.orEmpty()
                        unresolvedReferences += portableUnresolved
                        if (portablePresets == null) {
                            listOf("preset_1", "preset_2", "preset_3").forEachIndexed { index, presetName ->
                                restoreMultiViewPreset(index, presets?.get(presetName).orEmpty(), keepExisting)
                            }
                        }
                        checkpoint = checkpoint.copy(
                            presetsComplete = portableUnresolved.isEmpty(),
                            preferenceSnapshotJson = checkpoint.preferenceSnapshotJson.takeIf {
                                portableUnresolved.isNotEmpty()
                            },
                            updatedAt = System.currentTimeMillis()
                        ).persist(clearPreferenceSnapshot = portableUnresolved.isEmpty())
                        if (portableUnresolved.isNotEmpty()) {
                            failedSections += BackupSections.failure(BackupSection.SPLIT_SCREEN_PRESETS, BackupFailureReason.UNRESOLVED, portableUnresolved.size)
                        }
                        importedSections += BackupSection.SPLIT_SCREEN_PRESETS.english
                    } catch (cancelled: CancellationException) {
                        runCatchingPresetRollback(checkpoint)
                        throw cancelled
                    } catch (error: Exception) {
                        val suffix = if (checkpoint.preferenceSnapshotJson == null) {
                            "; no rollback snapshot was available"
                        } else {
                            runCatchingPresetRollback(checkpoint)
                                ?.let { "; previous presets could not be restored: ${it.message}" }
                                ?: "; previous presets restored"
                        }
                        failedSections += BackupSections.failure(BackupSection.SPLIT_SCREEN_PRESETS, BackupFailureReason.RESTORE_FAILED, "${error.message ?: "restore failed"}$suffix")
                    }
                }
            } else skippedSections += BackupSection.SPLIT_SCREEN_PRESETS.english

            val recordingScheduleImport = if (
                plan.importRecordingSchedules &&
                !checkpoint.schedulesComplete &&
                !(backupData.version >= 14 && backupData.scheduledRecordings.orEmpty().any { it.channel != null })
            ) {
                backupData.scheduledRecordings?.let { recordings ->
                    try {
                        importScheduledRecordingBackups(
                            recordings = recordings.normalizedRecurringBackups(),
                            storedProviders = storedProviders,
                            existingSchedules = recordingManager.observeRecordingItems().first()
                                .filter { it.status == RecordingStatus.SCHEDULED }
                                .toMutableList(),
                            conflictStrategy = plan.conflictStrategy,
                            recordingManager = recordingManager
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failedSections += BackupSections.failure(BackupSection.RECORDING_SCHEDULES, BackupFailureReason.RESTORE_FAILED, error.message)
                        null
                    }
                }
            } else null

            if (plan.importRecordingSchedules) {
                when {
                    backupData.scheduledRecordings == null -> skippedSections += BackupSection.RECORDING_SCHEDULES.english
                    checkpoint.schedulesComplete -> importedSections += BackupSection.RECORDING_SCHEDULES.english
                    recordingScheduleImport == null -> Unit
                    recordingScheduleImport.failedCount > 0 -> failedSections += BackupSections.failure(BackupSection.RECORDING_SCHEDULES, BackupFailureReason.FAILED_COUNT, recordingScheduleImport.failedCount)
                    else -> {
                        checkpoint = checkpoint.copy(
                            schedulesComplete = true,
                            updatedAt = System.currentTimeMillis()
                        ).persist()
                        if (recordingScheduleImport.importedCount > 0) importedSections += BackupSection.RECORDING_SCHEDULES.english
                        else skippedSections += BackupSection.RECORDING_SCHEDULES.english
                    }
                }
            } else skippedSections += BackupSection.RECORDING_SCHEDULES.english

            backupData.recordingStorage?.takeIf { plan.importRecordingSchedules }?.let { storage ->
                try {
                    val current = recordingManager.observeStorageState().first()
                    when (val result = recordingManager.updateStorageConfig(
                        com.streamvault.domain.model.RecordingStorageConfig(
                            treeUri = current.treeUri,
                            displayName = current.displayName,
                            localDirectory = current.localDirectory,
                            smbUrl = current.smbUrl,
                            smbUsername = current.smbUsername,
                            fileNamePattern = storage.fileNamePattern,
                            retentionDays = storage.retentionDays,
                            maxSimultaneousRecordings = storage.maxSimultaneousRecordings
                        )
                    )) {
                        is Result.Success -> importedSections.add(BackupSection.RECORDING_STORAGE_SETTINGS.english)
                        is Result.Error -> failedSections.add(BackupSections.failure(BackupSection.RECORDING_STORAGE_SETTINGS, BackupFailureReason.RESTORE_FAILED, result.message))
                        Result.Loading -> failedSections.add(BackupSections.failure(BackupSection.RECORDING_STORAGE_SETTINGS, BackupFailureReason.NOT_COMPLETED))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failedSections.add(BackupSections.failure(BackupSection.RECORDING_STORAGE_SETTINGS, BackupFailureReason.RESTORE_FAILED, error.message))
                }
            } ?: skippedSections.add(BackupSection.RECORDING_STORAGE_SETTINGS.english)

            var queuedRestore = queuePortableRestoreItems(
                backupData = backupData,
                plan = plan,
                restoreKey = restoreKey,
                storedProviders = storedProviders,
                mayRemoveLocks = mayRemoveLocks
            )
            if (queuedRestore != null) {
                pendingBackupRestoreCoordinator?.applyGlobal()
                queuedRestore.affectedProviders.forEach { reference ->
                    storedProviders.findUnambiguousPortableProvider(reference)?.id?.let { providerId ->
                        pendingBackupRestoreCoordinator?.applyForProvider(providerId)
                    }
                }
                backupRestoreLedgerDao?.getJob(queuedRestore.jobId)?.let { job ->
                    queuedRestore = queuedRestore.copy(
                        pendingCount = job.pendingCount + job.failedCount,
                        unresolvedCount = job.unresolvedCount
                    )
                }
            }
            val outcome = when {
                failedSections.isNotEmpty() -> BackupRestoreOutcome.PARTIAL
                queuedRestore != null && queuedRestore.pendingCount + queuedRestore.unresolvedCount > 0 ->
                    BackupRestoreOutcome.WAITING_FOR_SYNC
                else -> BackupRestoreOutcome.COMPLETE
            }
            checkpoint = checkpoint.copy(
                state = when (outcome) {
                    BackupRestoreOutcome.COMPLETE -> RESTORE_STATE_COMPLETE
                    BackupRestoreOutcome.WAITING_FOR_SYNC -> RESTORE_STATE_WAITING_FOR_SYNC
                    else -> RESTORE_STATE_PARTIAL
                },
                lastError = failedSections.joinToString { BackupSections.english(it) }.takeIf { it.isNotBlank() },
                updatedAt = System.currentTimeMillis()
            ).persist()
            com.streamvault.domain.model.Result.success(
                BackupImportResult(
                    outcome = outcome,
                    importedSections = importedSections.distinct(),
                    skippedSections = skippedSections.distinct(),
                    failedSections = failedSections.distinct(),
                    unresolvedReferences = unresolvedReferences.distinct(),
                    recordingScheduleImport = recordingScheduleImport,
                    restoreJobId = queuedRestore?.jobId,
                    pendingCount = queuedRestore?.pendingCount ?: 0,
                    unresolvedCount = queuedRestore?.unresolvedCount ?: 0,
                    affectedProviders = queuedRestore?.affectedProviders.orEmpty(),
                    unmatchedCredentialCount = unmatchedCredentialCount
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            android.util.Log.e("BackupManager", "Backup import failed", e)
            val typed = e.asImportIssue()
            com.streamvault.domain.model.Result.error("Failed to import backup: ${typed.message}", typed)
        } catch (oom: OutOfMemoryError) {
            android.util.Log.e("BackupManager", "Backup import ran out of memory")
            com.streamvault.domain.model.Result.error(BackupImportIssue.FAILED.englishMessage, BackupImportException(BackupImportIssue.FAILED, cause = oom))
        }
    }

    private suspend fun loadOrCreateCheckpoint(restoreKey: String): BackupRestoreCheckpointEntity {
        val now = System.currentTimeMillis()
        val fresh = BackupRestoreCheckpointEntity(
            restoreKey = restoreKey,
            state = RESTORE_STATE_RUNNING,
            createdAt = now,
            updatedAt = now
        )
        val dao = backupRestoreCheckpointDao ?: return fresh
        dao.insertIfAbsent(fresh)
        return dao.get(restoreKey) ?: fresh
    }

    private suspend fun BackupRestoreCheckpointEntity.reopenForExplicitReplay(): BackupRestoreCheckpointEntity {
        val reopened = copy(
            roomComplete = false,
            preferencesComplete = false,
            presetsComplete = false,
            schedulesComplete = false,
            state = RESTORE_STATE_RUNNING,
            preferenceSnapshotJson = null,
            lastError = null,
            updatedAt = System.currentTimeMillis()
        )
        val dao = backupRestoreCheckpointDao ?: return reopened
        dao.update(
            restoreKey = restoreKey,
            roomComplete = false,
            preferencesComplete = false,
            presetsComplete = false,
            schedulesComplete = false,
            state = RESTORE_STATE_RUNNING,
            lastError = null,
            updatedAt = reopened.updatedAt
        )
        dao.setPreferenceSnapshot(restoreKey, null, reopened.updatedAt)
        return reopened
    }

    private suspend fun BackupRestoreCheckpointEntity.persist(
        clearPreferenceSnapshot: Boolean = false
    ): BackupRestoreCheckpointEntity {
        val dao = backupRestoreCheckpointDao ?: return this
        dao.update(
            restoreKey = restoreKey,
            roomComplete = roomComplete,
            preferencesComplete = preferencesComplete,
            presetsComplete = presetsComplete,
            schedulesComplete = schedulesComplete,
            state = state,
            lastError = lastError,
            updatedAt = updatedAt
        )
        if (clearPreferenceSnapshot) {
            dao.setPreferenceSnapshot(restoreKey, null, updatedAt)
        }
        return dao.get(restoreKey) ?: this
    }

    private suspend fun BackupRestoreCheckpointEntity.ensurePreferenceSnapshot(): BackupRestoreCheckpointEntity {
        if (preferenceSnapshotJson != null) return this
        val dao = backupRestoreCheckpointDao ?: return this
        val snapshot = gson.toJson(capturePreferenceSnapshot(providerDao.getAllSync()), MAP_STRING_STRING_TYPE)
        dao.setPreferenceSnapshot(restoreKey, snapshot, System.currentTimeMillis())
        return copy(preferenceSnapshotJson = snapshot, updatedAt = System.currentTimeMillis())
    }

    // Rollbacks run non-cancellable: they are most needed exactly when the caller was cancelled.
    private suspend fun runCatchingPreferenceRollback(
        checkpoint: BackupRestoreCheckpointEntity
    ): Exception? = withContext(NonCancellable) {
        try {
            checkpoint.preferenceSnapshotJson?.let { snapshotJson ->
                restoreCheckpointPreferenceSnapshot(
                    gson.fromJson<Map<String, String>>(snapshotJson, MAP_STRING_STRING_TYPE)
                )
            }
            null
        } catch (error: Exception) {
            error
        }
    }

    private suspend fun runCatchingPresetRollback(
        checkpoint: BackupRestoreCheckpointEntity
    ): Exception? = withContext(NonCancellable) {
        try {
            checkpoint.preferenceSnapshotJson?.let { snapshotJson ->
                restoreCheckpointMultiViewPresets(
                    gson.fromJson<Map<String, String>>(snapshotJson, MAP_STRING_STRING_TYPE)
                )
            }
            null
        } catch (error: Exception) {
            error
        }
    }

    private fun buildRestoreKey(backupData: BackupData, plan: BackupImportPlan): String {
        val canonicalBackupChecksum = buildSha256Checksum(backupData.copy(checksum = null))
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(canonicalBackupChecksum.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(gson.toJson(plan).toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString(separator = "") { "%02x".format(it) }
    }

    private fun importedRoomSections(backupData: BackupData, plan: BackupImportPlan): List<String> = buildList {
        if (plan.importProviders && (backupData.providers != null || backupData.sportsProviders != null)) add(BackupSection.PROVIDERS.english)
        if (plan.importProviders && backupData.combinedM3uProfiles != null) add(BackupSection.COMBINED_M3U_PROFILES.english)
        if (plan.importProviders && backupData.epgSources != null && epgSourceDao != null) add(BackupSection.EPG_SOURCES.english)
        if (plan.importSavedLibrary) add(BackupSection.SAVED_LIBRARY.english)
        if (plan.importPlaybackHistory && hasPlaybackHistoryPayload(backupData)) add(BackupSection.PLAYBACK_HISTORY.english)
        if (plan.importStremioAddons && backupData.stremioAddons != null) add(BACKUP_SECTION_STREMIO_ADDONS)
    }

    private fun skippedRoomSections(backupData: BackupData, plan: BackupImportPlan): List<String> = buildList {
        if (!plan.importProviders || (backupData.providers == null && backupData.sportsProviders == null)) add(BackupSection.PROVIDERS.english)
        if (!plan.importProviders || backupData.combinedM3uProfiles == null) add(BackupSection.COMBINED_M3U_PROFILES.english)
        if (!plan.importProviders || backupData.epgSources == null || epgSourceDao == null) add(BackupSection.EPG_SOURCES.english)
        if (!plan.importSavedLibrary) add(BackupSection.SAVED_LIBRARY.english)
        if (!plan.importPlaybackHistory || !hasPlaybackHistoryPayload(backupData)) add(BackupSection.PLAYBACK_HISTORY.english)
        if (!plan.importStremioAddons || backupData.stremioAddons == null) add(BACKUP_SECTION_STREMIO_ADDONS)
    }

    private fun hasPlaybackHistoryPayload(backupData: BackupData): Boolean =
        backupData.playbackHistory != null ||
            backupData.portablePlaybackHistory != null ||
            backupData.stremioPlaybackHistory != null

    private class ParsedBackup(
        val data: BackupData,
        rawJson: ByteArray?,
        val rawLength: Int,
    ) {
        var rawJson: ByteArray? = rawJson
            private set

        /** Drops the (up to 16 MiB) raw buffer as soon as the checksum has been verified. */
        fun releaseRaw() {
            rawJson = null
        }
    }

    private class ExposedByteArrayOutputStream(initialSize: Int) : ByteArrayOutputStream(initialSize) {
        fun buffer(): ByteArray = buf
        fun length(): Int = count
    }

    private fun verifyChecksum(parsedBackup: ParsedBackup): Boolean {
        val backupData = parsedBackup.data
        val storedChecksum = backupData.checksum ?: return true // no checksum = legacy backup, skip verification
        val dataWithoutChecksum = backupData.copy(checksum = null)

        return try {
            if (storedChecksum.startsWith(SHA256_PREFIX)) {
                // Prefer the exact exported bytes. Release builds previously let R8 rename
                // reflected DTO fields, so parsing and serializing the object again could
                // change its wire representation even though the file itself was intact.
                val raw = parsedBackup.rawJson
                val rawMatches = raw != null &&
                    buildRawSha256Checksum(raw, parsedBackup.rawLength) == storedChecksum
                parsedBackup.releaseRaw()
                rawMatches || buildSha256Checksum(dataWithoutChecksum) == storedChecksum
            } else {
                parsedBackup.releaseRaw()
                verifyLegacyCrc32Checksum(dataWithoutChecksum, storedChecksum)
            }
        } finally {
            parsedBackup.releaseRaw()
        }
    }

    private fun buildSha256Checksum(backupData: BackupData): String {
        val digest = MessageDigest.getInstance("SHA-256")
        OutputStreamWriter(MessageDigestOutputStream(digest), Charsets.UTF_8).use { writer ->
            writeBackupDataJson(writer, backupData.copy(checksum = null))
        }
        return SHA256_PREFIX + digest.digest().joinToString(separator = "") { "%02x".format(it) }
    }

    /**
     * Hash of the exported bytes with the top-level checksum field removed, computed without
     * building a second full-size copy of the document: the digest is fed the bytes before and
     * after the field directly. The field is written right after "version", so it is located by
     * scanning only the head of the file as ISO-8859-1 (one char per byte, so char offsets are
     * byte offsets and the ASCII pattern cannot match inside a multi-byte sequence).
     */
    private fun buildRawSha256Checksum(rawJson: ByteArray, length: Int = rawJson.size): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val headLength = minOf(length, RAW_CHECKSUM_HEAD_BYTES)
        val head = String(rawJson, 0, headLength, Charsets.ISO_8859_1)
        val headMatch = RAW_CHECKSUM_FIELD_PATTERN.find(head)
            ?.takeIf { headLength == length || it.range.last < headLength - 2 }
        if (headMatch != null) {
            val start = headMatch.range.first
            val end = headMatch.range.last + 1
            val dropComma = !headMatch.value.endsWith(",") && start > 0 && rawJson[start - 1] == ','.code.toByte()
            digest.update(rawJson, 0, if (dropComma) start - 1 else start)
            digest.update(rawJson, end, length - end)
        } else {
            if (headLength == length) return null
            // The field is not within the head (unusual layout): decode the whole document once.
            val json = String(rawJson, 0, length, Charsets.UTF_8)
            val match = RAW_CHECKSUM_FIELD_PATTERN.find(json) ?: return null
            var prefixEnd = match.range.first
            if (!match.value.endsWith(",") && prefixEnd > 0 && json[prefixEnd - 1] == ',') prefixEnd--
            digest.update(json.substring(0, prefixEnd).toByteArray(Charsets.UTF_8))
            digest.update(json.substring(match.range.last + 1).toByteArray(Charsets.UTF_8))
        }
        return SHA256_PREFIX + digest.digest().joinToString(separator = "") { "%02x".format(it) }
    }

    private fun verifyLegacyCrc32Checksum(backupData: BackupData, checksum: String): Boolean {
        val crc = CRC32()
        OutputStreamWriter(Crc32OutputStream(crc), Charsets.UTF_8).use { writer ->
            writeBackupDataJson(writer, backupData.copy(checksum = null))
        }
        return crc.value.toString(16) == checksum
    }

    private fun writeBackupDataJson(writer: Writer, backupData: BackupData) {
        JsonWriter(writer).use { jsonWriter ->
            jsonWriter.beginObject()
            jsonWriter.name("version").value(backupData.version.toLong())
            backupData.checksum?.let { checksum ->
                jsonWriter.name("checksum").value(checksum)
            }
            writeNamedJsonField(jsonWriter, "preferences", backupData.preferences, MAP_STRING_STRING_TYPE)
            writeNamedJsonField(jsonWriter, "providers", backupData.providers, PROVIDER_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "providerSnapshots", backupData.providerSnapshots, PROVIDER_SNAPSHOT_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "providerCredentials", backupData.providerCredentials, PROVIDER_CREDENTIALS_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "sportsProviders", backupData.sportsProviders, SPORTS_PROVIDER_BACKUP_LIST_TYPE)
            writeNamedJsonField(
                jsonWriter,
                "sportsProviderCredentials",
                backupData.sportsProviderCredentials,
                SPORTS_PROVIDER_CREDENTIALS_BACKUP_LIST_TYPE
            )
            writeNamedJsonField(jsonWriter, "favorites", backupData.favorites, FAVORITE_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "virtualGroups", backupData.virtualGroups, VIRTUAL_GROUP_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "playbackHistory", backupData.playbackHistory, PLAYBACK_HISTORY_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "multiViewPresets", backupData.multiViewPresets, MULTIVIEW_PRESETS_TYPE)
            writeNamedJsonField(
                jsonWriter,
                "portableMultiViewPresets",
                backupData.portableMultiViewPresets,
                PORTABLE_MULTIVIEW_PRESETS_TYPE
            )
            writeNamedJsonField(jsonWriter, "protectedCategories", backupData.protectedCategories, PROTECTED_CATEGORY_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "scheduledRecordings", backupData.scheduledRecordings, SCHEDULED_RECORDING_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "recordingStorage", backupData.recordingStorage, RECORDING_STORAGE_TYPE)
            writeNamedJsonField(
                jsonWriter,
                "portableProviderPreferences",
                backupData.portableProviderPreferences,
                PortableProviderPreferencesBackup::class.java
            )
            writeNamedJsonField(jsonWriter, "epgSources", backupData.epgSources, EPG_SOURCE_LIST_TYPE)
            writeNamedJsonField(
                jsonWriter,
                "providerEpgAssignments",
                backupData.providerEpgAssignments,
                PROVIDER_EPG_ASSIGNMENT_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "manualEpgMappings",
                backupData.manualEpgMappings,
                MANUAL_EPG_MAPPING_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "m3uClassificationOverrides",
                backupData.m3uClassificationOverrides,
                M3U_CLASSIFICATION_OVERRIDE_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "m3uClassificationRules",
                backupData.m3uClassificationRules,
                M3U_CLASSIFICATION_RULE_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "programReminders",
                backupData.programReminders,
                PROGRAM_REMINDER_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "combinedM3uProfiles",
                backupData.combinedM3uProfiles,
                COMBINED_M3U_PROFILE_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "activeLiveSource",
                backupData.activeLiveSource,
                ACTIVE_LIVE_SOURCE_BACKUP_TYPE
            )
            writeNamedJsonField(jsonWriter, "portableFavorites", backupData.portableFavorites, PORTABLE_FAVORITE_LIST_TYPE)
            writeNamedJsonField(
                jsonWriter,
                "portableCustomGroups",
                backupData.portableCustomGroups,
                PORTABLE_CUSTOM_GROUP_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "portablePlaybackHistory",
                backupData.portablePlaybackHistory,
                PORTABLE_PLAYBACK_HISTORY_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "portableProtectedContent",
                backupData.portableProtectedContent,
                PORTABLE_PROTECTED_CONTENT_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "portableSearchHistory",
                backupData.portableSearchHistory,
                PORTABLE_SEARCH_HISTORY_LIST_TYPE
            )
            writeNamedJsonField(
                jsonWriter,
                "portableHiddenContent",
                backupData.portableHiddenContent,
                PORTABLE_HIDDEN_CONTENT_LIST_TYPE
            )
            writeNamedJsonField(jsonWriter, "portableContentPreferences", backupData.portableContentPreferences, PORTABLE_CONTENT_PREFERENCE_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "portableVariantChoices", backupData.portableVariantChoices, PORTABLE_VARIANT_CHOICE_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "portableManualEpgMappings", backupData.portableManualEpgMappings, PORTABLE_MANUAL_EPG_V14_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "portableMultiViewPresetsV14", backupData.portableMultiViewPresetsV14, PORTABLE_MULTIVIEW_V14_LIST_TYPE)
            writeNamedJsonField(jsonWriter, "stremioAddons", backupData.stremioAddons, STREMIO_ADDON_BACKUP_LIST_TYPE)
            writeNamedJsonField(
                jsonWriter,
                "stremioPlaybackHistory",
                backupData.stremioPlaybackHistory,
                STREMIO_PLAYBACK_HISTORY_BACKUP_LIST_TYPE
            )
            jsonWriter.endObject()
        }
    }

    private fun <T> writeNamedJsonField(jsonWriter: JsonWriter, name: String, value: T?, type: Type) {
        if (value == null) return
        jsonWriter.name(name)
        gson.toJson(value, type, jsonWriter)
    }

    private class MessageDigestOutputStream(
        private val digest: MessageDigest
    ) : OutputStream() {
        override fun write(b: Int) {
            digest.update(b.toByte())
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            digest.update(b, off, len)
        }
    }

    private class Crc32OutputStream(
        private val crc32: CRC32
    ) : OutputStream() {
        override fun write(b: Int) {
            crc32.update(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            crc32.update(b, off, len)
        }
    }

    /**
     * Fails when the importer would refuse the written file. A file that only cannot be read right
     * now (some cloud folders need a moment, or memory is short) is kept: that says nothing about
     * its content.
     */
    private fun requireRestorable(uriString: String) {
        try {
            readBackupData(uriString)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: BackupAdmissionException) {
            // Our own writer closed the file without an error, so "malformed" means a partial read.
            if (refused.reason != BackupAdmissionReason.MALFORMED) throw refused
            android.util.Log.w("BackupManager", "The written backup could not be read back in full")
        } catch (refused: IllegalArgumentException) {
            throw refused
        } catch (error: Exception) {
            android.util.Log.w("BackupManager", "The written backup could not be checked: ${error.javaClass.simpleName}")
        } catch (oom: OutOfMemoryError) {
            android.util.Log.w("BackupManager", "Not enough memory to check the written backup")
        }
    }

    private fun readBackupData(uriString: String): ParsedBackup? {
        val rawBuffer = openBackupInputStream(uriString)?.use(::readBoundedBytes) ?: return null
        val rawJson = rawBuffer.buffer()
        val rawLength = rawBuffer.length()
        val data = try {
            AdmissionCheckingReader(
                InputStreamReader(ByteArrayInputStream(rawJson, 0, rawLength), Charsets.UTF_8),
                MAX_JSON_DEPTH,
                MAX_STRING_CHARS
            ).use { admissionReader ->
                JsonReader(admissionReader).use { jsonReader ->
                    readBackupData(jsonReader).also(::validateBackupDataLimits)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (admission: BackupAdmissionException) {
            throw admission
        } catch (error: Exception) {
            // Gson wraps what the reader throws; keep the real reason.
            generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<BackupAdmissionException>().firstOrNull()?.let { throw it }
            if (error is MalformedJsonException ||
                error is EOFException ||
                error is JsonParseException ||
                error is IllegalStateException
            ) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.MALFORMED,
                    "Backup JSON is malformed or truncated"
                ).also { it.initCause(error) }
            }
            throw error
        }
        return ParsedBackup(data = data, rawJson = rawJson, rawLength = rawLength)
    }

    private fun readBoundedBytes(input: java.io.InputStream): ExposedByteArrayOutputStream {
        val output = ExposedByteArrayOutputStream(DEFAULT_BUFFER_SIZE * 4)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_BACKUP_BYTES) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.BYTE_LIMIT,
                    "Backup exceeds the ${MAX_BACKUP_BYTES / (1024 * 1024)} MiB import limit"
                )
            }
            output.write(buffer, 0, read)
        }
        return output
    }

    private fun readBackupData(reader: JsonReader): BackupData {
        var version = 0
        var checksum: String? = null
        var preferences: Map<String, String>? = null
        var providers: List<com.streamvault.domain.model.LegacyProvider>? = null
        var providerSnapshots: List<ProviderBackupSnapshot>? = null
        var providerCredentials: List<ProviderCredentials>? = null
        var sportsProviders: List<SportsProviderBackup>? = null
        var sportsProviderCredentials: List<SportsProviderCredentialsBackup>? = null
        var favorites: List<com.streamvault.domain.model.Favorite>? = null
        var virtualGroups: List<com.streamvault.domain.model.VirtualGroup>? = null
        var playbackHistory: List<com.streamvault.domain.model.PlaybackHistory>? = null
        var multiViewPresets: Map<String, List<Long>>? = null
        var portableMultiViewPresets: Map<String, List<PortableChannelReference>>? = null
        var protectedCategories: List<ProtectedCategoryBackup>? = null
        var scheduledRecordings: List<ScheduledRecordingBackup>? = null
        var recordingStorage: RecordingStorageBackup? = null
        var portableProviderPreferences: PortableProviderPreferencesBackup? = null
        var epgSources: List<com.streamvault.domain.model.EpgSource>? = null
        var providerEpgAssignments: List<ProviderEpgAssignmentBackup>? = null
        var manualEpgMappings: List<ManualEpgMappingBackup>? = null
        var m3uClassificationOverrides: List<M3uClassificationOverrideBackup>? = null
        var m3uClassificationRules: List<M3uClassificationRuleBackup>? = null
        var programReminders: List<ProgramReminderBackup>? = null
        var combinedM3uProfiles: List<CombinedM3uProfileBackup>? = null
        var activeLiveSource: ActiveLiveSourceBackup? = null
        var portableFavorites: List<PortableFavoriteBackup>? = null
        var portableCustomGroups: List<PortableCustomGroupBackup>? = null
        var portablePlaybackHistory: List<PortablePlaybackHistoryBackup>? = null
        var portableProtectedContent: List<PortableProtectedContentBackup>? = null
        var portableSearchHistory: List<PortableSearchHistoryBackup>? = null
        var portableHiddenContent: List<PortableHiddenContentBackup>? = null
        var portableContentPreferences: List<PortableContentPreferenceBackup>? = null
        var portableVariantChoices: List<PortableVariantChoiceBackup>? = null
        var portableManualEpgMappings: List<PortableManualEpgMappingV14Backup>? = null
        var portableMultiViewPresetsV14: List<PortableMultiViewPresetV14Backup>? = null
        var stremioAddons: List<StremioAddonBackup>? = null
        var stremioPlaybackHistory: List<StremioPlaybackHistoryBackup>? = null
        val seenFields = hashSetOf<String>()
        var headerRead = false

        reader.beginObject()
        while (reader.hasNext()) {
            val field = reader.nextName()
            if (!seenFields.add(field)) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.DUPLICATE_FIELD,
                    "Backup contains duplicate field '$field'"
                )
            }
            if (!headerRead && field != "version") {
                throw BackupAdmissionException(
                    BackupAdmissionReason.MALFORMED,
                    "Backup header must begin with version"
                )
            }
            when (field) {
                "version" -> {
                    version = reader.nextInt()
                    headerRead = true
                    if (version > CURRENT_BACKUP_VERSION) {
                        throw BackupAdmissionException(
                            BackupAdmissionReason.UNSUPPORTED_VERSION,
                            "Unsupported backup version $version"
                        )
                    }
                }
                "checksum" -> checksum = reader.nextString()
                "preferences" -> preferences = readStringMap(reader, MAX_PREFERENCES, "preferences")
                "providers" -> providers = readLimitedArray(reader, PROVIDER_TYPE, MAX_PROVIDERS, "providers")
                "providerSnapshots" -> providerSnapshots =
                    readLimitedArray(reader, PROVIDER_SNAPSHOT_TYPE, MAX_PROVIDERS, "provider snapshots")
                "providerCredentials" -> providerCredentials =
                    readLimitedArray(reader, PROVIDER_CREDENTIALS_TYPE, MAX_PROVIDERS, "provider credentials")
                "sportsProviders" -> sportsProviders =
                    readLimitedArray(reader, SPORTS_PROVIDER_BACKUP_TYPE, MAX_PROVIDERS, "providers")
                "sportsProviderCredentials" -> sportsProviderCredentials = readLimitedArray(
                    reader,
                    SPORTS_PROVIDER_CREDENTIALS_BACKUP_TYPE,
                    MAX_PROVIDERS,
                    "provider credentials"
                )
                "favorites" -> favorites = readLimitedArray(reader, FAVORITE_TYPE, MAX_SECTION_ITEMS, "favorites")
                "virtualGroups" -> virtualGroups =
                    readLimitedArray(reader, VIRTUAL_GROUP_TYPE, MAX_SECTION_ITEMS, "groups")
                "playbackHistory" -> playbackHistory =
                    readLimitedArray(reader, PLAYBACK_HISTORY_TYPE, MAX_SECTION_ITEMS, "playback history")
                "multiViewPresets" -> multiViewPresets = readMultiViewPresets(reader)
                "portableMultiViewPresets" -> portableMultiViewPresets = readPortableMultiViewPresets(reader)
                "protectedCategories" -> protectedCategories =
                    readLimitedArray(reader, PROTECTED_CATEGORY_TYPE, MAX_SECTION_ITEMS, "protected categories")
                "scheduledRecordings" -> scheduledRecordings =
                    readLimitedArray(reader, SCHEDULED_RECORDING_TYPE, MAX_SECTION_ITEMS, "recording schedules")
                "recordingStorage" -> recordingStorage =
                    readLegacyAwareValue(reader, RECORDING_STORAGE_TYPE)
                "portableProviderPreferences" -> portableProviderPreferences =
                    readPortableProviderPreferences(reader)
                "epgSources" -> epgSources =
                    readLimitedArray(reader, EPG_SOURCE_TYPE, MAX_EPG_SOURCES, "EPG sources")
                "providerEpgAssignments" -> providerEpgAssignments =
                    readLimitedArray(
                        reader,
                        PROVIDER_EPG_ASSIGNMENT_TYPE,
                        MAX_SECTION_ITEMS,
                        "provider EPG assignments"
                    )
                "manualEpgMappings" -> manualEpgMappings =
                    readLimitedArray(
                        reader,
                        MANUAL_EPG_MAPPING_TYPE,
                        MAX_SECTION_ITEMS,
                        "manual EPG mappings"
                    )
                "m3uClassificationOverrides" -> m3uClassificationOverrides =
                    readLimitedArray(
                        reader,
                        M3U_CLASSIFICATION_OVERRIDE_TYPE,
                        MAX_SECTION_ITEMS,
                        "M3U classification overrides"
                    )
                "m3uClassificationRules" -> m3uClassificationRules =
                    readLimitedArray(
                        reader,
                        M3U_CLASSIFICATION_RULE_TYPE,
                        MAX_SECTION_ITEMS,
                        "M3U classification rules"
                    )
                "programReminders" -> programReminders =
                    readLimitedArray(
                        reader,
                        PROGRAM_REMINDER_TYPE,
                        MAX_SECTION_ITEMS,
                        "program reminders"
                    )
                "combinedM3uProfiles" -> combinedM3uProfiles =
                    readLimitedArray(
                        reader,
                        COMBINED_M3U_PROFILE_TYPE,
                        MAX_SECTION_ITEMS,
                        "combined M3U profiles"
                    )
                "activeLiveSource" -> activeLiveSource =
                    readLegacyAwareValue(reader, ACTIVE_LIVE_SOURCE_BACKUP_TYPE)
                "portableFavorites" -> portableFavorites =
                    readLimitedArray(reader, PORTABLE_FAVORITE_TYPE, MAX_SECTION_ITEMS, "portable favorites")
                "portableCustomGroups" -> portableCustomGroups =
                    readLimitedArray(reader, PORTABLE_CUSTOM_GROUP_TYPE, MAX_SECTION_ITEMS, "portable custom groups")
                "portablePlaybackHistory" -> portablePlaybackHistory =
                    readLimitedArray(reader, PORTABLE_PLAYBACK_HISTORY_TYPE, MAX_SECTION_ITEMS, "portable playback history")
                "portableProtectedContent" -> portableProtectedContent =
                    readLimitedArray(reader, PORTABLE_PROTECTED_CONTENT_TYPE, MAX_SECTION_ITEMS, "portable protected content")
                "portableSearchHistory" -> portableSearchHistory =
                    readLimitedArray(reader, PORTABLE_SEARCH_HISTORY_TYPE, MAX_SECTION_ITEMS, "portable search history")
                "portableHiddenContent" -> portableHiddenContent =
                    readLimitedArray(reader, PORTABLE_HIDDEN_CONTENT_TYPE, MAX_SECTION_ITEMS, "portable hidden content")
                "portableContentPreferences" -> portableContentPreferences =
                    readLimitedArray(reader, PORTABLE_CONTENT_PREFERENCE_TYPE, MAX_SECTION_ITEMS, "portable content preferences")
                "portableVariantChoices" -> portableVariantChoices =
                    readLimitedArray(reader, PORTABLE_VARIANT_CHOICE_TYPE, MAX_SECTION_ITEMS, "portable variant choices")
                "portableManualEpgMappings" -> portableManualEpgMappings =
                    readLimitedArray(reader, PORTABLE_MANUAL_EPG_V14_TYPE, MAX_SECTION_ITEMS, "portable manual EPG mappings")
                "portableMultiViewPresetsV14" -> portableMultiViewPresetsV14 =
                    readLimitedArray(reader, PORTABLE_MULTIVIEW_V14_TYPE, MAX_SECTION_ITEMS, "portable multiview presets")
                "stremioAddons" -> stremioAddons =
                    readLimitedArray(reader, STREMIO_ADDON_BACKUP_TYPE, MAX_SECTION_ITEMS, "Stremio addons")
                "stremioPlaybackHistory" -> stremioPlaybackHistory =
                    readLimitedArray(
                        reader,
                        STREMIO_PLAYBACK_HISTORY_BACKUP_TYPE,
                        MAX_SECTION_ITEMS,
                        "Stremio playback history"
                    )
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (!headerRead) {
            throw BackupAdmissionException(
                BackupAdmissionReason.MALFORMED,
                "Backup header is missing version"
            )
        }
        if (reader.peek() != JsonToken.END_DOCUMENT) {
            throw BackupAdmissionException(
                BackupAdmissionReason.MALFORMED,
                "Backup contains trailing JSON content"
            )
        }

        return BackupData(
            version = version,
            checksum = checksum,
            preferences = preferences,
            providers = providers,
            providerSnapshots = providerSnapshots,
            providerCredentials = providerCredentials,
            sportsProviders = sportsProviders,
            sportsProviderCredentials = sportsProviderCredentials,
            favorites = favorites,
            virtualGroups = virtualGroups,
            playbackHistory = playbackHistory,
            multiViewPresets = multiViewPresets,
            portableMultiViewPresets = portableMultiViewPresets,
            protectedCategories = protectedCategories,
            scheduledRecordings = scheduledRecordings,
            portableProviderPreferences = portableProviderPreferences,
            recordingStorage = recordingStorage,
            epgSources = epgSources,
            providerEpgAssignments = providerEpgAssignments,
            manualEpgMappings = manualEpgMappings,
            m3uClassificationOverrides = m3uClassificationOverrides,
            m3uClassificationRules = m3uClassificationRules,
            programReminders = programReminders,
            combinedM3uProfiles = combinedM3uProfiles,
            activeLiveSource = activeLiveSource,
            portableFavorites = portableFavorites,
            portableCustomGroups = portableCustomGroups,
            portablePlaybackHistory = portablePlaybackHistory,
            portableProtectedContent = portableProtectedContent,
            portableSearchHistory = portableSearchHistory,
            portableHiddenContent = portableHiddenContent,
            portableContentPreferences = portableContentPreferences,
            portableVariantChoices = portableVariantChoices,
            portableManualEpgMappings = portableManualEpgMappings,
            portableMultiViewPresetsV14 = portableMultiViewPresetsV14,
            stremioAddons = stremioAddons,
            stremioPlaybackHistory = stremioPlaybackHistory
        )
    }

    private fun <T : Any> readLimitedArray(
        reader: JsonReader,
        type: Type,
        maxItems: Int,
        label: String
    ): List<T>? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        val result = ArrayList<T>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (result.size >= maxItems) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.SECTION_LIMIT,
                    "Backup has too many $label"
                )
            }
            val element = gson.fromJson<JsonElement>(reader, JsonElement::class.java)
            if (element == null || element.isJsonNull) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.MALFORMED,
                    "Backup contains a null $label entry"
                )
            }
            // Entries naming an enum constant this build no longer knows are skipped, not fatal.
            parseBackupItemOrNull<T>(element, type)?.let { result += it }
        }
        reader.endArray()
        return result
    }

    private fun <T> readLegacyAwareValue(reader: JsonReader, type: Type): T? {
        val element = gson.fromJson<JsonElement>(reader, JsonElement::class.java)
            ?: return null
        if (element.isJsonNull) return null
        return gson.fromJson(normalizeLegacyBackupElement(element, type), type)
    }

    /**
     * Release builds before the backup wire schema was pinned let R8 rename fields in
     * domain.manager DTOs to a, b, c, ... . Accept those files while writing the stable
     * source field names in new builds.
     */
    private fun normalizeLegacyBackupElement(element: JsonElement, type: Type): JsonElement {
        if (!element.isJsonObject) return element
        val fieldNames = when (type) {
            PROVIDER_SNAPSHOT_TYPE -> listOf(
                "provider", "accountRuntime", "xtreamConfig", "m3uConfig", "stalkerConfig", "jellyfinConfig"
            )
            PROVIDER_CREDENTIALS_TYPE -> listOf("serverUrl", "username", "password", "providerType")
            BACKUP_PROVIDER_REFERENCE_TYPE -> listOf("serverUrl", "username", "stalkerMacAddress", "providerType")
            PORTABLE_CATEGORY_REFERENCE_TYPE -> listOf("provider", "name", "type", "remoteCategoryId")
            PORTABLE_CATEGORY_SORT_REFERENCE_TYPE -> listOf("provider", "type", "mode")
            PORTABLE_LIVE_CHANNEL_ORDER_TYPE -> listOf("provider", "category", "mode", "manualChannels")
            PORTABLE_LIVE_CHANNEL_IDENTITY_TYPE -> listOf("provider", "streamId")
            PORTABLE_GROUP_REFERENCE_TYPE -> listOf("provider", "name", "contentType")
            PORTABLE_CHANNEL_REFERENCE_TYPE -> listOf("provider", "streamId", "name", "streamUrl", "remoteCategoryId")
            PORTABLE_CHANNEL_PREFERENCE_REFERENCE_TYPE -> listOf("channel", "aspectRatio", "audioVideoOffsetMs")
            PORTABLE_EPG_TIME_SHIFT_REFERENCE_TYPE -> listOf("provider", "minutes", "timezoneId")
            PORTABLE_VARIANT_SELECTION_REFERENCE_TYPE -> listOf(
                "provider", "logicalGroupId", "rawItemId", "remoteItemId", "contentType", "remoteCategoryId"
            )
            PORTABLE_CONTENT_REFERENCE_TYPE -> listOf(
                "provider", "contentType", "remoteContentId", "parentRemoteContentId",
                "remoteCategoryId", "name", "urlFallback"
            )
            PORTABLE_VOD_TRACK_PREFERENCE_TYPE -> listOf("content", "preferences")
            VOD_TRACK_PREFERENCES_TYPE -> listOf("audio", "subtitle")
            VOD_TRACK_PREFERENCE_TYPE -> listOf("trackId", "language", "label", "disabled")
            PORTABLE_PLAYBACK_QUALITY_PREFERENCE_TYPE -> listOf(
                "provider", "scopeType", "scopeKey", "identityVersion", "heightOverride",
                "maxVideoHeight", "bitrateOverride", "maxVideoBitrateBps"
            )
            PORTABLE_FAVORITE_TYPE -> listOf("content", "position", "addedAt")
            PORTABLE_CUSTOM_GROUP_TYPE -> listOf(
                "provider", "contentType", "name", "icon", "position", "createdAt", "members"
            )
            PORTABLE_PLAYBACK_HISTORY_TYPE -> listOf(
                "content", "resumePositionMs", "totalDurationMs", "lastWatchedAt", "watchCount",
                "watchedStatus", "posterUrl", "seasonNumber", "episodeNumber"
            )
            PORTABLE_PROTECTED_CONTENT_TYPE, PORTABLE_HIDDEN_CONTENT_TYPE -> listOf("content")
            PORTABLE_CONTENT_PREFERENCE_TYPE -> listOf("content", "aspectRatio", "audioVideoOffsetMs")
            PORTABLE_VARIANT_CHOICE_TYPE -> listOf("logicalGroupId", "selectedContent")
            PORTABLE_MANUAL_EPG_V14_TYPE -> listOf(
                "content", "sourceUrl", "xmltvChannelId", "sourceType", "matchType", "confidence", "source"
            )
            PORTABLE_MULTIVIEW_V14_TYPE -> listOf("name", "channels")
            PORTABLE_SEARCH_HISTORY_TYPE -> listOf("query", "contentScope", "provider", "usedAt", "useCount")
            COMBINED_M3U_PROFILE_TYPE -> listOf("name", "enabled", "members", "createdAt", "updatedAt")
            ACTIVE_LIVE_SOURCE_BACKUP_TYPE -> listOf(
                "type", "provider", "combinedProfileName", "combinedProfileProviders"
            )
            SPORTS_PROVIDER_BACKUP_TYPE -> listOf(
                "instanceId", "typeId", "configurationVersion", "enabled", "priority", "baseUrl",
                "eventLeagueIds", "customDefinitionJson"
            )
            SPORTS_PROVIDER_CREDENTIALS_BACKUP_TYPE -> listOf("instanceId", "secret", "username")
            STREMIO_ADDON_BACKUP_TYPE -> listOf(
                "installUrl", "manifestId", "name", "version", "manifestJson", "enabled", "sortOrder",
                "catalogSettingsJson", "createdAt", "updatedAt", "manifestRefreshedAt"
            )
            STREMIO_PLAYBACK_HISTORY_BACKUP_TYPE -> listOf(
                "contentKey", "mediaType", "exactVideoId", "parentSeriesId", "title", "posterUrl",
                "resumePositionMs", "totalDurationMs", "isWatched", "lastWatchedAt", "catalogOriginKey",
                "streamOriginKeyHint", "dismissedAtMs"
            )
            PROTECTED_CATEGORY_TYPE -> listOf(
                "providerServerUrl", "providerUsername", "providerStalkerMacAddress",
                "categoryId", "categoryName", "type", "providerType"
            )
            SCHEDULED_RECORDING_TYPE -> listOf(
                "providerServerUrl", "providerUsername", "providerStalkerMacAddress", "channelId",
                "channelName", "streamUrl", "scheduledStartMs", "scheduledEndMs", "requestedStartMs",
                "requestedEndMs", "paddingBeforeMs", "paddingAfterMs", "programTitle", "recurrence",
                "recurringRuleId", "providerType", "channel"
            )
            RECORDING_STORAGE_TYPE -> listOf("fileNamePattern", "retentionDays", "maxSimultaneousRecordings")
            PROVIDER_EPG_ASSIGNMENT_TYPE -> listOf("provider", "sourceUrl", "priority", "enabled")
            MANUAL_EPG_MAPPING_TYPE -> listOf(
                "channel", "sourceUrl", "xmltvChannelId", "sourceType", "matchType", "confidence", "source"
            )
            M3U_CLASSIFICATION_OVERRIDE_TYPE -> listOf(
                "provider", "sourceKey", "streamId", "targetType", "groupKey", "seriesKey", "seriesName",
                "seasonNumber", "episodeNumber", "episodeTitle"
            )
            M3U_CLASSIFICATION_RULE_TYPE -> listOf("provider", "groupKey", "targetType")
            PROGRAM_REMINDER_TYPE -> listOf(
                "provider", "channelId", "channelName", "programTitle", "programStartTime", "leadTimeMinutes"
            )
            else -> return element
        }
        val objectValue = element.asJsonObject
        fieldNames.forEachIndexed { index, fieldName ->
            val legacyName = ('a'.code + index).toChar().toString()
            if (!objectValue.has(fieldName) && objectValue.has(legacyName)) {
                objectValue.add(fieldName, objectValue.remove(legacyName))
            }
        }
        when (type) {
            PORTABLE_CATEGORY_REFERENCE_TYPE,
            PORTABLE_CATEGORY_SORT_REFERENCE_TYPE,
            PORTABLE_LIVE_CHANNEL_IDENTITY_TYPE,
            PORTABLE_GROUP_REFERENCE_TYPE,
            PORTABLE_CHANNEL_REFERENCE_TYPE,
            PORTABLE_CHANNEL_PREFERENCE_REFERENCE_TYPE,
            PORTABLE_EPG_TIME_SHIFT_REFERENCE_TYPE,
            PORTABLE_VARIANT_SELECTION_REFERENCE_TYPE -> {
                if (type == PORTABLE_CHANNEL_PREFERENCE_REFERENCE_TYPE) {
                    objectValue.get("channel")?.let { channel ->
                        objectValue.add(
                            "channel",
                            normalizeLegacyBackupElement(channel, PORTABLE_CHANNEL_REFERENCE_TYPE)
                        )
                    }
                } else {
                    objectValue.get("provider")?.let { provider ->
                        objectValue.add(
                            "provider",
                            normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                        )
                    }
                }
            }
            PORTABLE_LIVE_CHANNEL_ORDER_TYPE -> {
                objectValue.get("provider")?.let { provider ->
                    objectValue.add("provider", normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE))
                }
                objectValue.get("category")?.takeIf { it.isJsonObject }?.let { category ->
                    objectValue.add("category", normalizeLegacyBackupElement(category, PORTABLE_CATEGORY_REFERENCE_TYPE))
                }
                objectValue.get("manualChannels")?.takeIf { it.isJsonArray }?.let { channelIds ->
                    val normalized = com.google.gson.JsonArray()
                    channelIds.asJsonArray.forEach { channel ->
                        normalized.add(normalizeLegacyBackupElement(channel, PORTABLE_LIVE_CHANNEL_IDENTITY_TYPE))
                    }
                    objectValue.add("manualChannels", normalized)
                }
            }
            PORTABLE_CONTENT_REFERENCE_TYPE -> objectValue.get("provider")?.let { provider ->
                objectValue.add(
                    "provider",
                    normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                )
            }
            PORTABLE_FAVORITE_TYPE,
            PORTABLE_PLAYBACK_HISTORY_TYPE,
            PORTABLE_PROTECTED_CONTENT_TYPE,
            PORTABLE_HIDDEN_CONTENT_TYPE,
            PORTABLE_CONTENT_PREFERENCE_TYPE,
            PORTABLE_MANUAL_EPG_V14_TYPE -> objectValue.get("content")?.let { content ->
                objectValue.add(
                    "content",
                    normalizeLegacyBackupElement(content, PORTABLE_CONTENT_REFERENCE_TYPE)
                )
            }
            PORTABLE_VOD_TRACK_PREFERENCE_TYPE -> {
                objectValue.get("content")?.let { content ->
                    objectValue.add(
                        "content",
                        normalizeLegacyBackupElement(content, PORTABLE_CONTENT_REFERENCE_TYPE)
                    )
                }
                objectValue.get("preferences")?.let { preferences ->
                    objectValue.add(
                        "preferences",
                        normalizeLegacyBackupElement(preferences, VOD_TRACK_PREFERENCES_TYPE)
                    )
                }
            }
            VOD_TRACK_PREFERENCES_TYPE -> listOf("audio", "subtitle").forEach { field ->
                objectValue.get(field)?.let { preference ->
                    objectValue.add(
                        field,
                        normalizeLegacyBackupElement(preference, VOD_TRACK_PREFERENCE_TYPE)
                    )
                }
            }
            SCHEDULED_RECORDING_TYPE -> objectValue.get("channel")?.let { channel ->
                objectValue.add(
                    "channel",
                    normalizeLegacyBackupElement(channel, PORTABLE_CONTENT_REFERENCE_TYPE)
                )
            }
            PORTABLE_CUSTOM_GROUP_TYPE -> {
                objectValue.get("provider")?.let { provider ->
                    objectValue.add(
                        "provider",
                        normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                    )
                }
                objectValue.get("members")?.takeIf { it.isJsonArray }?.let { members ->
                    val normalizedMembers = com.google.gson.JsonArray()
                    members.asJsonArray.forEach { member ->
                        normalizedMembers.add(normalizeLegacyBackupElement(member, PORTABLE_FAVORITE_TYPE))
                    }
                    objectValue.add("members", normalizedMembers)
                }
            }
            PORTABLE_VARIANT_CHOICE_TYPE -> objectValue.get("selectedContent")?.let { content ->
                objectValue.add(
                    "selectedContent",
                    normalizeLegacyBackupElement(content, PORTABLE_CONTENT_REFERENCE_TYPE)
                )
            }
            PORTABLE_MULTIVIEW_V14_TYPE -> objectValue.get("channels")
                ?.takeIf { it.isJsonArray }
                ?.let { channels ->
                    val normalizedChannels = com.google.gson.JsonArray()
                    channels.asJsonArray.forEach { channel ->
                        normalizedChannels.add(
                            normalizeLegacyBackupElement(channel, PORTABLE_CONTENT_REFERENCE_TYPE)
                        )
                    }
                    objectValue.add("channels", normalizedChannels)
                }
            PORTABLE_SEARCH_HISTORY_TYPE,
            PORTABLE_PLAYBACK_QUALITY_PREFERENCE_TYPE -> objectValue.get("provider")?.let { provider ->
                objectValue.add(
                    "provider",
                    normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                )
            }
            PROVIDER_EPG_ASSIGNMENT_TYPE,
            M3U_CLASSIFICATION_OVERRIDE_TYPE,
            M3U_CLASSIFICATION_RULE_TYPE,
            PROGRAM_REMINDER_TYPE -> objectValue.get("provider")?.let { provider ->
                objectValue.add(
                    "provider",
                    normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                )
            }
            MANUAL_EPG_MAPPING_TYPE -> objectValue.get("channel")?.let { channel ->
                objectValue.add(
                    "channel",
                    normalizeLegacyBackupElement(channel, PORTABLE_CHANNEL_REFERENCE_TYPE)
                )
            }
            COMBINED_M3U_PROFILE_TYPE -> {
                objectValue.get("members")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { member ->
                    if (member.isJsonObject) {
                        val memberObject = member.asJsonObject
                        listOf("provider", "priority", "enabled").forEachIndexed { index, fieldName ->
                            val legacyName = ('a'.code + index).toChar().toString()
                            if (!memberObject.has(fieldName) && memberObject.has(legacyName)) {
                                memberObject.add(fieldName, memberObject.remove(legacyName))
                            }
                        }
                        memberObject.get("provider")?.let { provider ->
                            memberObject.add(
                                "provider",
                                normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                            )
                        }
                    }
                }
            }
            ACTIVE_LIVE_SOURCE_BACKUP_TYPE -> {
                objectValue.get("provider")?.let { provider ->
                    objectValue.add(
                        "provider",
                        normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                    )
                }
                objectValue.get("combinedProfileProviders")?.takeIf { it.isJsonArray }?.let { providers ->
                    val normalizedProviders = com.google.gson.JsonArray()
                    providers.asJsonArray.forEach { provider ->
                        normalizedProviders.add(
                            normalizeLegacyBackupElement(provider, BACKUP_PROVIDER_REFERENCE_TYPE)
                        )
                    }
                    objectValue.add("combinedProfileProviders", normalizedProviders)
                }
            }
            else -> Unit
        }
        return objectValue
    }

    private fun readStringMap(
        reader: JsonReader,
        maxItems: Int,
        label: String
    ): Map<String, String>? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        val result = linkedMapOf<String, String>()
        reader.beginObject()
        while (reader.hasNext()) {
            if (result.size >= maxItems) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.SECTION_LIMIT,
                    "Backup has too many $label"
                )
            }
            val key = reader.nextName()
            if (key in result) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.DUPLICATE_FIELD,
                    "Backup contains duplicate $label key '$key'"
                )
            }
            result[key] = reader.nextString()
        }
        reader.endObject()
        return result
    }

    private fun <T> readLimitedJsonArray(
        element: JsonElement?,
        type: Type,
        maxItems: Int,
        label: String
    ): List<T> {
        if (element == null || element.isJsonNull) return emptyList()
        if (!element.isJsonArray) {
            throw BackupAdmissionException(
                BackupAdmissionReason.MALFORMED,
                "Backup field '$label' must be an array"
            )
        }
        if (element.asJsonArray.size() > maxItems) {
            throw BackupAdmissionException(
                BackupAdmissionReason.SECTION_LIMIT,
                "Backup has too many $label"
            )
        }
        val parsed = ArrayList<T>()
        element.asJsonArray.forEach { item ->
            if (item.isJsonNull) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.MALFORMED,
                    "Backup contains a null $label entry"
                )
            }
            parseBackupItemOrNull<T>(item, type)?.let { parsed += it }
        }
        return parsed
    }

    private fun <T> parseBackupItemOrNull(element: JsonElement, type: Type): T? {
        val normalized = normalizeLegacyBackupElement(element, type)
        val item = gson.fromJson<T>(normalized, type) ?: return null
        return if (hasUnknownEnumValue(item as Any, normalized)) null else item
    }


    private fun readMultiViewPresets(reader: JsonReader): Map<String, List<Long>>? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        val result = linkedMapOf<String, List<Long>>()
        var totalEntries = 0
        reader.beginObject()
        while (reader.hasNext()) {
            if (result.size >= MAX_PREFERENCES) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.SECTION_LIMIT,
                    "Backup has too many split-screen presets"
                )
            }
            val name = reader.nextName()
            if (name in result) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.DUPLICATE_FIELD,
                    "Backup contains duplicate split-screen preset '$name'"
                )
            }
            val values = readLimitedArray<Long>(
                reader,
                LONG_TYPE,
                MAX_SECTION_ITEMS - totalEntries,
                "preset entries"
            ).orEmpty()
            totalEntries += values.size
            result[name] = values
        }
        reader.endObject()
        return result
    }

    private fun readPortableMultiViewPresets(
        reader: JsonReader
    ): Map<String, List<PortableChannelReference>>? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        val result = linkedMapOf<String, List<PortableChannelReference>>()
        var totalEntries = 0
        reader.beginObject()
        while (reader.hasNext()) {
            if (result.size >= MAX_PREFERENCES) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.SECTION_LIMIT,
                    "Backup has too many portable split-screen presets"
                )
            }
            val name = reader.nextName()
            if (name in result) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.DUPLICATE_FIELD,
                    "Backup contains duplicate portable split-screen preset '$name'"
                )
            }
            val values = readLimitedArray<PortableChannelReference>(
                reader,
                PORTABLE_CHANNEL_REFERENCE_TYPE,
                MAX_SECTION_ITEMS - totalEntries,
                "portable preset entries"
            ).orEmpty()
            totalEntries += values.size
            result[name] = values
        }
        reader.endObject()
        return result
    }

    private fun readPortableProviderPreferences(reader: JsonReader): PortableProviderPreferencesBackup? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        var providers = emptyList<BackupProviderReference>()
        var activeProvider: BackupProviderReference? = null
        var guideDefaultCategory: PortableCategoryReference? = null
        var guideDefaultVirtualCategoryId: Long? = null
        var guideDefaultVirtualGroup: PortableVirtualGroupReference? = null
        var guideDefaultCombinedCategoryName: String? = null
        var guideDefaultCategorySpecified = false
        var promotedLiveGroups = emptyList<PortableVirtualGroupReference>()
        var hiddenChannels = emptyList<PortableChannelReference>()
        var hiddenCategories = emptyList<PortableCategoryReference>()
        var pinnedCategories = emptyList<PortableCategoryReference>()
        var pinnedCategoriesSpecified = false
        var categorySortModes = emptyList<PortableCategorySortReference>()
        var categorySortModesSpecified = false
        var providerLiveCategoryOrders: List<PortableProviderLiveCategoryOrderBackup>? = null
        var liveChannelOrders = emptyList<PortableLiveChannelOrderBackup>()
        var liveChannelOrdersSpecified = false
        var combinedLiveChannelOrders = emptyList<PortableCombinedLiveChannelOrderBackup>()
        var combinedLiveChannelOrdersSpecified = false
        var combinedLiveCategoryOrders = emptyList<PortableCombinedCategoryOrderBackup>()
        var combinedLiveCategoryOrdersSpecified = false
        var epgTimeShifts = emptyList<PortableEpgTimeShiftReference>()
        var epgTimeShiftsSpecified = false
        var liveVariantSelections = emptyList<PortableVariantSelectionReference>()
        var liveVariantSelectionsSpecified = false
        var vodVariantSelections = emptyList<PortableVariantSelectionReference>()
        var vodVariantSelectionsSpecified = false
        var unresolvedReferences = emptyList<String>()
        var channelPreferences = emptyList<PortableChannelPreferenceReference>()
        var channelPreferencesSpecified = false
        var homeDefaultCategory: PortableCategoryReference? = null
        var homeDefaultVirtualCategoryId: Long? = null
        var homeDefaultVirtualGroup: PortableVirtualGroupReference? = null
        var homeDefaultCategorySpecified = false
        var homeDefaultCombinedCategoryName: String? = null
        var vodTrackPreferences: List<PortableVodTrackPreferenceBackup>? = null
        var playbackQualityPreferences: List<PortablePlaybackQualityPreferenceBackup>? = null
        var combinedHiddenCategories: List<PortableCombinedHiddenCategoriesBackup>? = null
        val seenFields = hashSetOf<String>()

        reader.beginObject()
        while (reader.hasNext()) {
            val field = reader.nextName()
            if (!seenFields.add(field)) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.DUPLICATE_FIELD,
                    "Portable preferences contain duplicate field '$field'"
                )
            }
            when (field) {
                "providers", "a" -> providers =
                    readLimitedArray<BackupProviderReference>(
                        reader,
                        BACKUP_PROVIDER_REFERENCE_TYPE,
                        MAX_PROVIDERS,
                        "portable providers"
                    ).orEmpty()
                "activeProvider", "b" -> activeProvider =
                    readLegacyAwareValue(reader, BACKUP_PROVIDER_REFERENCE_TYPE)
                "guideDefaultCategory", "c" -> guideDefaultCategory =
                    readLegacyAwareValue(reader, PORTABLE_CATEGORY_REFERENCE_TYPE)
                "guideDefaultVirtualCategoryId", "d" -> guideDefaultVirtualCategoryId =
                    reader.nextNullableLong()
                "guideDefaultVirtualGroup" -> guideDefaultVirtualGroup =
                    readLegacyAwareValue(reader, PORTABLE_GROUP_REFERENCE_TYPE)
                "guideDefaultCombinedCategoryName" -> guideDefaultCombinedCategoryName = if (
                    reader.peek() == JsonToken.NULL
                ) {
                    reader.nextNull()
                    null
                } else {
                    reader.nextString()
                }
                "guideDefaultCategorySpecified", "e" -> guideDefaultCategorySpecified =
                    reader.nextBoolean()
                "promotedLiveGroups", "f" -> promotedLiveGroups =
                    readLimitedArray<PortableVirtualGroupReference>(
                        reader,
                        PORTABLE_GROUP_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "promoted groups"
                    ).orEmpty()
                "hiddenChannels", "g" -> hiddenChannels =
                    readLimitedArray<PortableChannelReference>(
                        reader,
                        PORTABLE_CHANNEL_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "hidden channels"
                    ).orEmpty()
                "hiddenCategories", "h" -> hiddenCategories =
                    readLimitedArray<PortableCategoryReference>(
                        reader,
                        PORTABLE_CATEGORY_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "hidden categories"
                    ).orEmpty()
                "pinnedCategories" -> pinnedCategories =
                    readLimitedArray<PortableCategoryReference>(
                        reader,
                        PORTABLE_CATEGORY_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "pinned categories"
                    ).orEmpty()
                "pinnedCategoriesSpecified", "j" -> pinnedCategoriesSpecified = reader.nextBoolean()
                "categorySortModes", "k" -> categorySortModes =
                    readLimitedArray<PortableCategorySortReference>(
                        reader,
                        PORTABLE_CATEGORY_SORT_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "category sort modes"
                    ).orEmpty()
                "categorySortModesSpecified", "l" -> categorySortModesSpecified = reader.nextBoolean()
                "providerLiveCategoryOrders" -> providerLiveCategoryOrders = readLimitedArray<PortableProviderLiveCategoryOrderBackup>(
                    reader, PortableProviderLiveCategoryOrderBackup::class.java, MAX_SECTION_ITEMS, "provider Live category orders"
                )
                "liveChannelOrders" -> liveChannelOrders = readLimitedArray<PortableLiveChannelOrderBackup>(
                    reader,
                    PORTABLE_LIVE_CHANNEL_ORDER_TYPE,
                    MAX_SECTION_ITEMS,
                    "portable Live TV channel orders"
                ).orEmpty()
                "liveChannelOrdersSpecified" -> liveChannelOrdersSpecified = reader.nextBoolean()
                "combinedLiveChannelOrders" -> combinedLiveChannelOrders = readLimitedArray<PortableCombinedLiveChannelOrderBackup>(
                    reader,
                    PORTABLE_COMBINED_LIVE_CHANNEL_ORDER_TYPE,
                    MAX_SECTION_ITEMS,
                    "portable combined Live TV channel orders"
                ).orEmpty()
                "combinedLiveChannelOrdersSpecified" -> combinedLiveChannelOrdersSpecified = reader.nextBoolean()
                "combinedLiveCategoryOrders" -> combinedLiveCategoryOrders = readLimitedArray<PortableCombinedCategoryOrderBackup>(
                    reader,
                    PORTABLE_COMBINED_CATEGORY_ORDER_TYPE,
                    MAX_SECTION_ITEMS,
                    "combined Live TV category orders"
                ).orEmpty()
                "combinedLiveCategoryOrdersSpecified" -> combinedLiveCategoryOrdersSpecified = reader.nextBoolean()
                "epgTimeShifts", "m" -> epgTimeShifts =
                    readLimitedArray<PortableEpgTimeShiftReference>(
                        reader,
                        PORTABLE_EPG_TIME_SHIFT_REFERENCE_TYPE,
                        MAX_PROVIDERS,
                        "EPG time shifts"
                    ).orEmpty()
                "epgTimeShiftsSpecified", "n" -> epgTimeShiftsSpecified = reader.nextBoolean()
                "liveVariantSelections", "o" -> liveVariantSelections =
                    readLimitedArray<PortableVariantSelectionReference>(
                        reader,
                        PORTABLE_VARIANT_SELECTION_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "live variant selections"
                    ).orEmpty()
                "liveVariantSelectionsSpecified", "p" -> liveVariantSelectionsSpecified = reader.nextBoolean()
                "vodVariantSelections", "q" -> vodVariantSelections =
                    readLimitedArray<PortableVariantSelectionReference>(
                        reader,
                        PORTABLE_VARIANT_SELECTION_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "VOD variant selections"
                    ).orEmpty()
                "vodVariantSelectionsSpecified", "r" -> vodVariantSelectionsSpecified = reader.nextBoolean()
                "unresolvedReferences", "s" -> unresolvedReferences =
                    readLimitedArray<String>(
                        reader,
                        STRING_TYPE,
                        MAX_SECTION_ITEMS,
                        "unresolved references"
                    ).orEmpty()
                "channelPreferences", "t" -> channelPreferences =
                    readLimitedArray<PortableChannelPreferenceReference>(
                        reader,
                        PORTABLE_CHANNEL_PREFERENCE_REFERENCE_TYPE,
                        MAX_SECTION_ITEMS,
                        "channel preferences"
                    ).orEmpty()
                "channelPreferencesSpecified", "u" -> channelPreferencesSpecified = reader.nextBoolean()
                "homeDefaultCategory", "v" -> homeDefaultCategory =
                    readLegacyAwareValue(reader, PORTABLE_CATEGORY_REFERENCE_TYPE)
                "homeDefaultVirtualCategoryId", "w" -> homeDefaultVirtualCategoryId = reader.nextNullableLong()
                "homeDefaultVirtualGroup" -> homeDefaultVirtualGroup =
                    readLegacyAwareValue(reader, PORTABLE_GROUP_REFERENCE_TYPE)
                "homeDefaultCategorySpecified", "x" -> homeDefaultCategorySpecified = reader.nextBoolean()
                "homeDefaultCombinedCategoryName" -> homeDefaultCombinedCategoryName = if (
                    reader.peek() == JsonToken.NULL
                ) {
                    reader.nextNull()
                    null
                } else {
                    reader.nextString()
                }
                "vodTrackPreferences" -> vodTrackPreferences = readLimitedArray(
                    reader,
                    PORTABLE_VOD_TRACK_PREFERENCE_TYPE,
                    MAX_SECTION_ITEMS,
                    "VOD track preferences"
                )
                "playbackQualityPreferences" -> playbackQualityPreferences = readLimitedArray(
                    reader,
                    PORTABLE_PLAYBACK_QUALITY_PREFERENCE_TYPE,
                    MAX_SECTION_ITEMS,
                    "playback quality preferences"
                )
                "combinedHiddenCategories" -> combinedHiddenCategories = readLimitedArray(
                    reader,
                    PortableCombinedHiddenCategoriesBackup::class.java,
                    MAX_SECTION_ITEMS,
                    "combined source hidden categories"
                )
                "i" -> {
                    val element = gson.fromJson<JsonElement>(reader, JsonElement::class.java)
                    if (element?.isJsonArray == true && element.asJsonArray.any { it.isJsonObject }) {
                        pinnedCategories = readLimitedJsonArray(
                            element,
                            PORTABLE_CATEGORY_REFERENCE_TYPE,
                            MAX_SECTION_ITEMS,
                            "pinned categories"
                        )
                    } else {
                        unresolvedReferences = readLimitedJsonArray(
                            element,
                            STRING_TYPE,
                            MAX_SECTION_ITEMS,
                            "unresolved references"
                        )
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return PortableProviderPreferencesBackup(
            providers = providers,
            activeProvider = activeProvider,
            guideDefaultCategory = guideDefaultCategory,
            guideDefaultVirtualCategoryId = guideDefaultVirtualCategoryId,
            guideDefaultVirtualGroup = guideDefaultVirtualGroup,
            guideDefaultCombinedCategoryName = guideDefaultCombinedCategoryName,
            guideDefaultCategorySpecified = guideDefaultCategorySpecified,
            promotedLiveGroups = promotedLiveGroups,
            hiddenChannels = hiddenChannels,
            hiddenCategories = hiddenCategories,
            pinnedCategories = pinnedCategories,
            pinnedCategoriesSpecified = pinnedCategoriesSpecified,
            categorySortModes = categorySortModes,
            categorySortModesSpecified = categorySortModesSpecified,
            providerLiveCategoryOrders = providerLiveCategoryOrders,
            liveChannelOrders = liveChannelOrders,
            liveChannelOrdersSpecified = liveChannelOrdersSpecified,
            combinedLiveChannelOrders = combinedLiveChannelOrders,
            combinedLiveChannelOrdersSpecified = combinedLiveChannelOrdersSpecified,
            combinedLiveCategoryOrders = combinedLiveCategoryOrders,
            combinedLiveCategoryOrdersSpecified = combinedLiveCategoryOrdersSpecified,
            epgTimeShifts = epgTimeShifts,
            epgTimeShiftsSpecified = epgTimeShiftsSpecified,
            liveVariantSelections = liveVariantSelections,
            liveVariantSelectionsSpecified = liveVariantSelectionsSpecified,
            vodVariantSelections = vodVariantSelections,
            vodVariantSelectionsSpecified = vodVariantSelectionsSpecified,
            unresolvedReferences = unresolvedReferences,
            channelPreferences = channelPreferences,
            channelPreferencesSpecified = channelPreferencesSpecified,
            homeDefaultCategory = homeDefaultCategory,
            homeDefaultVirtualCategoryId = homeDefaultVirtualCategoryId,
            homeDefaultVirtualGroup = homeDefaultVirtualGroup,
            homeDefaultCategorySpecified = homeDefaultCategorySpecified,
            homeDefaultCombinedCategoryName = homeDefaultCombinedCategoryName,
            vodTrackPreferences = vodTrackPreferences,
            playbackQualityPreferences = playbackQualityPreferences,
            combinedHiddenCategories = combinedHiddenCategories
        )
    }

    private fun JsonReader.nextNullableLong(): Long? =
        if (peek() == JsonToken.NULL) {
            nextNull()
            null
        } else {
            nextLong()
        }

    private fun validateBackupDataLimits(data: BackupData) {
        require(data.preferences.orEmpty().size <= MAX_PREFERENCES) { "Backup has too many preferences" }
        require(data.providers.orEmpty().size <= MAX_PROVIDERS) { "Backup has too many providers" }
        require(data.providerSnapshots.orEmpty().size <= MAX_PROVIDERS) { "Backup has too many provider snapshots" }
        require(data.providerCredentials.orEmpty().size <= MAX_PROVIDERS) { "Backup has too many provider credentials" }
        require(data.sportsProviders.orEmpty().size <= MAX_PROVIDERS) { "Backup has too many providers" }
        require(data.sportsProviderCredentials.orEmpty().size <= MAX_PROVIDERS) {
            "Backup has too many provider credentials"
        }
        val sportsProviderIds = data.sportsProviders.orEmpty().map { backup ->
            backup.toSportsProviderConfig()
            backup.instanceId
        }
        require(sportsProviderIds.distinct().size == sportsProviderIds.size)
        val sportsCredentialIds = data.sportsProviderCredentials.orEmpty().map { it.instanceId }
        require(sportsCredentialIds.distinct().size == sportsCredentialIds.size)
        require(sportsCredentialIds.all { it in sportsProviderIds })
        data.providerSnapshots.orEmpty().forEach { it.configuration() }
        require(data.favorites.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many favorites" }
        require(data.virtualGroups.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many groups" }
        require(data.playbackHistory.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too much playback history" }
        require(data.protectedCategories.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many protected categories" }
        require(data.scheduledRecordings.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many recording schedules" }
        require(data.combinedM3uProfiles.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many combined M3U profiles" }
        require(data.combinedM3uProfiles.orEmpty().sumOf { it.members.size } <= MAX_SECTION_ITEMS) {
            "Backup has too many combined M3U profile members"
        }
        require(data.portableProviderPreferences?.channelPreferences.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many channel preferences"
        }
        require(data.portableProviderPreferences?.vodTrackPreferences.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many VOD track preferences"
        }
        require(data.portableProviderPreferences?.playbackQualityPreferences.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many playback quality preferences"
        }
        require(data.portableProviderPreferences?.liveChannelOrders.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many portable Live TV channel orders"
        }
        require(data.portableProviderPreferences?.liveChannelOrders.orEmpty().sumOf { it.manualChannels.size } <= MAX_SECTION_ITEMS) {
            "Backup has too many portable Live TV channel order entries"
        }
        require(data.portableProviderPreferences?.combinedLiveChannelOrders.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many combined Live TV channel orders"
        }
        require(data.portableProviderPreferences?.combinedLiveChannelOrders.orEmpty().sumOf { it.manualChannels.size } <= MAX_SECTION_ITEMS) {
            "Backup has too many combined Live TV channel order entries"
        }
        require(data.portableProviderPreferences?.combinedLiveCategoryOrders.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many combined Live TV category orders"
        }
        require(data.portableProviderPreferences?.providerLiveCategoryOrders.orEmpty().sumOf {
            it.normalCategoryIds.size.toLong() + it.pinnedOrderCategoryIds.size + it.personalKeys.size
        } <= MAX_SECTION_ITEMS.toLong()) { "Backup has too many provider Live TV category order entries" }
        require(data.portableProviderPreferences?.combinedLiveCategoryOrders.orEmpty().sumOf {
            it.normalCategoryKeys.size + it.pinnedOrderCategoryKeys.size + it.pinnedCategoryKeys.size
        } <= MAX_SECTION_ITEMS) {
            "Backup has too many combined Live TV category order entries"
        }
        require(data.epgSources.orEmpty().size <= MAX_EPG_SOURCES) { "Backup has too many EPG sources" }
        require(data.providerEpgAssignments.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many provider EPG assignments"
        }
        require(data.manualEpgMappings.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many manual EPG mappings"
        }
        require(data.m3uClassificationOverrides.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many M3U classification overrides"
        }
        require(data.m3uClassificationRules.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many M3U classification rules"
        }
        require(data.programReminders.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too many program reminders"
        }
        require(data.portableFavorites.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many portable favorites" }
        require(data.portableCustomGroups.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many portable custom groups" }
        require(data.portableCustomGroups.orEmpty().sumOf { it.members.size } <= MAX_SECTION_ITEMS) {
            "Backup has too many portable custom-group members"
        }
        require(data.portablePlaybackHistory.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too much portable playback history"
        }
        require(data.portableProtectedContent.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too much portable protected content"
        }
        require(data.portableSearchHistory.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too much portable search history"
        }
        require(data.portableHiddenContent.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too much portable hidden content"
        }
        require(data.portableContentPreferences.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many portable content preferences" }
        require(data.portableVariantChoices.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many portable variant choices" }
        require(data.portableManualEpgMappings.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many portable manual EPG mappings" }
        require(data.portableMultiViewPresetsV14.orEmpty().sumOf { it.channels.size } <= MAX_SECTION_ITEMS) { "Backup has too many portable multiview entries" }
        require(data.stremioAddons.orEmpty().size <= MAX_SECTION_ITEMS) { "Backup has too many Stremio addons" }
        require(data.stremioPlaybackHistory.orEmpty().size <= MAX_SECTION_ITEMS) {
            "Backup has too much Stremio playback history"
        }
        require(data.stremioAddons.orEmpty().map { it.installUrl }.distinct().size == data.stremioAddons.orEmpty().size) {
            "Backup contains duplicate Stremio addon URLs"
        }
        require(data.stremioAddons.orEmpty().all { StremioAddonUrl.parse(it.installUrl) != null }) {
            "Backup contains an invalid Stremio addon URL"
        }
        require(data.stremioPlaybackHistory.orEmpty().map { it.contentKey }.distinct().size == data.stremioPlaybackHistory.orEmpty().size) {
            "Backup contains duplicate Stremio playback history keys"
        }
        require(data.stremioPlaybackHistory.orEmpty().all { it.contentKey.isNotBlank() }) {
            "Backup contains an invalid Stremio playback history key"
        }
        require(data.multiViewPresets.orEmpty().values.sumOf { it.size } <= MAX_SECTION_ITEMS) { "Backup has too many preset entries" }
        require(data.portableMultiViewPresets.orEmpty().values.sumOf { it.size } <= MAX_SECTION_ITEMS) {
            "Backup has too many portable preset entries"
        }
        data.epgSources.orEmpty().forEach { source ->
            require(source.name.length <= MAX_STRING_CHARS && source.url.length <= MAX_STRING_CHARS) {
                "Backup contains an overlong EPG source"
            }
            require(source.timezoneId.orEmpty().length <= MAX_STRING_CHARS) {
                "Backup contains an overlong EPG timezone"
            }
            if (source.timezonePolicy == com.streamvault.domain.model.XmltvTimezonePolicy.EXPLICIT_ZONE) {
                requireNotNull(source.timezoneId?.trim()?.takeIf { it.isNotEmpty() }) {
                    "Backup contains an EPG source without its explicit timezone"
                }.also(java.time.ZoneId::of)
            }
        }
        data.preferences.orEmpty().forEach { (key, value) ->
            require(key.length <= MAX_STRING_CHARS && value.length <= MAX_STRING_CHARS) { "Backup contains an overlong preference" }
        }
    }

    private fun openBackupOutputStream(uriString: String): OutputStream? {
        return if (uriString.isFileUriString()) {
            val target = uriString.toFileUriTarget() ?: return null
            target.parentFile?.mkdirs()
            FileOutputStream(target, false)
        } else {
            val uri = Uri.parse(uriString)
            context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri)
        }
    }

    private fun openBackupInputStream(uriString: String) =
        if (uriString.isFileUriString()) {
            uriString.toFileUriTarget()?.takeIf { it.isFile }?.let(::FileInputStream)
        } else {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)
        }

    private fun String.isFileUriString(): Boolean =
        startsWith("$FILE_URI_SCHEME:", ignoreCase = true)

    private fun String.toFileUriTarget(): File? =
        runCatching { File(java.net.URI(this)) }.getOrNull()
            ?: toUri().path?.let(::File)

    internal suspend fun buildCombinedM3uProfileBackups(
        providers: List<Provider>
    ): List<CombinedM3uProfileBackup>? {
        val profileDao = combinedM3uProfileDao ?: return null
        val memberDao = combinedM3uProfileMemberDao ?: return null
        val referencesById = providers.associate { it.id to it.toBackupProviderReference() }
        return profileDao.getAll().first().map { profile ->
            CombinedM3uProfileBackup(
                name = profile.name,
                identityKey = profile.identityKey,
                enabled = profile.enabled,
                members = memberDao.getForProfileSync(profile.id).map { member ->
                    val provider = referencesById[member.providerId]
                        ?: error("Cannot export Combined M3U profile '${profile.name}': provider ${member.providerId} is missing")
                    CombinedM3uProfileMemberBackup(
                        provider = provider,
                        priority = member.priority,
                        enabled = member.enabled
                    )
                },
                createdAt = profile.createdAt,
                updatedAt = profile.updatedAt,
                mergeLiveCategories = profile.mergeLiveCategories,
                includeMovies = profile.includeMovies,
                includeSeries = profile.includeSeries
            )
        }
    }

    internal suspend fun buildCombinedLiveChannelOrderBackups(
        providers: List<Provider>,
        referencesById: Map<Long, BackupProviderReference>,
        unresolved: MutableList<String>
    ): List<PortableCombinedLiveChannelOrderBackup>? {
        val orderRepository = liveChannelOrderRepository ?: return null
        val profileDao = combinedM3uProfileDao ?: return null
        val memberDao = combinedM3uProfileMemberDao ?: return null
        return buildList {
            profileDao.getAll().first().forEach { profileEntity ->
                val members = memberDao.getForProfileSync(profileEntity.id)
                val profileReferencesByIdentity = members.mapNotNull { member ->
                    val provider = providers.singleOrNull { it.id == member.providerId } ?: return@mapNotNull null
                    val reference = referencesById[provider.id] ?: return@mapNotNull null
                    liveProviderOrderIdentity(provider) to reference
                }.toMap()
                val categoryNames = linkedMapOf<String, String>()
                val memberNames = mutableMapOf<Pair<Long, Long>, String>()
                members.forEach { member ->
                    val names = categoryDao?.getByProviderAndTypeSync(member.providerId, ContentType.LIVE.name)
                        ?.map { it.categoryId to it.name }
                        ?: categoryRepository.getCategories(member.providerId).first()
                            .filter { it.type == ContentType.LIVE && !it.isVirtual }
                            .map { it.id to it.name }
                    val memberProviderName = providers.firstOrNull { it.id == member.providerId }?.name.orEmpty()
                    names.forEach { (categoryId, rawName) ->
                        val name = CombinedCategoryIdentity.effectiveName(
                            mergeLiveCategories = profileEntity.mergeLiveCategories,
                            providerName = memberProviderName,
                            categoryName = rawName
                        )
                        val key = CombinedCategoryIdentity.keyForName(name)
                        if (key.isNotBlank()) {
                            categoryNames.putIfAbsent(key, name)
                            if (member.enabled) memberNames[member.providerId to categoryId] = name
                        }
                    }
                }
                val memberKeys = if (profileEntity.mergeLiveCategories) emptyMap() else {
                    combinedCategoryMemberOrderKeys(memberNames, providers
                        .filter { provider -> members.any { it.providerId == provider.id } }
                        .associate { it.id to liveProviderOrderIdentity(it) })
                }
                val source = "combined:${profileEntity.identityKey}"
                orderRepository.settleCategoryScopes(source, memberKeys.mapValues { it.value.values })
                suspend fun read(categoryKey: String) =
                    orderRepository.observe(LiveChannelOrderScope(source, categoryKey)).first()
                fun isDefault(order: LiveChannelOrder) =
                    order.mode == LiveChannelOrderMode.USE_DEFAULT && order.manualKeys.isEmpty()
                fun portable(categoryKey: String, categoryName: String?, order: LiveChannelOrder):
                    PortableCombinedLiveChannelOrderBackup {
                    val manualChannels = order.manualKeys.mapNotNull { key ->
                        val marker = key.lastIndexOf("|stream:")
                        val identity = key.substringBeforeLast("|stream:", missingDelimiterValue = "")
                        val streamId = key.substringAfterLast("|stream:", missingDelimiterValue = "").toLongOrNull()
                        val providerReference = profileReferencesByIdentity[identity]
                        if (marker <= 0 || streamId == null || streamId == 0L || providerReference == null) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                            null
                        } else {
                            PortableLiveChannelIdentity(providerReference, streamId)
                        }
                    }
                    return PortableCombinedLiveChannelOrderBackup(
                        profileIdentityKey = profileEntity.identityKey,
                        categoryKey = categoryKey,
                        categoryName = categoryName,
                        mode = order.mode.name,
                        manualChannels = manualChannels.distinctBy { it.provider to it.streamId }
                    )
                }
                val categoryScopes = buildList {
                    add("live:all" to null)
                    add("live:favorites" to null)
                    categoryNames.forEach { (key, name) -> add("live:category:$key" to name) }
                }
                categoryScopes.forEach { (categoryKey, categoryName) ->
                    val sameNamed = memberKeys[categoryKey].orEmpty()
                    if (sameNamed.size <= 1) {
                        val order = read(categoryKey)
                        if (!isDefault(order)) add(portable(categoryKey, categoryName, order))
                        return@forEach
                    }
                    val orders = sameNamed.mapValues { (_, memberKey) -> read(memberKey) }
                    val chosen = orders.values.firstOrNull { !isDefault(it) } ?: return@forEach
                    val entries = orders.map { (member, order) ->
                        val entry = portable(categoryKey, categoryName, order)
                        referencesById[member.first]?.let {
                            add(entry.copy(categoryProvider = it, categoryRemoteId = member.second))
                        }
                        entry
                    }
                    // Last, for app versions that keep one order per name: it wins there.
                    add(portable(categoryKey, categoryName, LiveChannelOrder(chosen.mode)).copy(
                        manualChannels = entries.flatMap { it.manualChannels }.distinctBy { it.provider to it.streamId }
                    ))
                }
            }
        }
    }

    internal suspend fun buildCombinedCategoryOrderBackups(
        providers: List<Provider>,
        unresolved: MutableList<String>
    ): List<PortableCombinedCategoryOrderBackup>? {
        val profileDao = combinedM3uProfileDao ?: return null
        val memberDao = combinedM3uProfileMemberDao ?: return null
        val providerById = providers.associateBy { it.id }
        val result = mutableListOf<PortableCombinedCategoryOrderBackup>()
        for (profile in profileDao.getAll().first()) {
            val names = linkedMapOf<Pair<Long, Long>, String>()
            for (member in memberDao.getForProfileSync(profile.id).filter { it.enabled }) {
                val provider = providerById[member.providerId]
                if (provider == null) {
                    unresolved += context.getString(R.string.backup_live_order_restore_issue)
                    continue
                }
                val categories = categoryDao?.getByProviderAndTypeSync(provider.id, ContentType.LIVE.name)
                    ?.map { it.categoryId to it.name }
                    ?: categoryRepository.getCategories(provider.id).first()
                        .filter { it.type == ContentType.LIVE && !it.isVirtual }
                        .map { it.id to it.name }
                categories.forEach { (categoryId, rawName) ->
                    names[provider.id to categoryId] = CombinedCategoryIdentity.effectiveName(
                        mergeLiveCategories = profile.mergeLiveCategories,
                        providerName = provider.name,
                        categoryName = rawName
                    )
                }
            }
            // Split profiles give same-named categories their own ids; all of them export the shared key.
            val splitIds = if (profile.mergeLiveCategories) emptyMap() else CombinedCategoryIdentity.splitIds(names)
            val idToKey = names.entries
                .map { (source, name) ->
                    val key = CombinedCategoryIdentity.keyForName(name)
                    (splitIds[source] ?: CombinedCategoryIdentity.idForKey(key)) to key
                }
                .filter { (_, key) -> key.isNotBlank() }
                .groupBy({ it.first }, { it.second })
                .mapNotNull { (id, keys) -> keys.distinct().singleOrNull()?.let { id to it } }
                .toMap()
            val saved = preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey).first()
            fun portableKeys(ids: List<Long>): List<String> = ids.mapNotNull { id ->
                idToKey[id].also { key ->
                    if (key == null) unresolved += context.getString(R.string.backup_live_order_restore_issue)
                }
            }
            val pinnedKeys = saved.pinnedCategoryIds.mapNotNull { id ->
                idToKey[id].also { key ->
                    if (key == null) unresolved += context.getString(R.string.backup_live_order_restore_issue)
                }
            }.distinct()
            result += PortableCombinedCategoryOrderBackup(
                profileIdentityKey = profile.identityKey,
                sortMode = saved.sortMode.name,
                normalCategoryKeys = portableKeys(saved.normalIds).distinct(),
                pinnedOrderCategoryKeys = portableKeys(saved.pinnedIds).distinct(),
                pinnedCategoryKeys = pinnedKeys
            )
        }
        return result
    }

    private suspend fun buildActiveLiveSourceBackup(
        providers: List<Provider>
    ): ActiveLiveSourceBackup? {
        if (providers.isEmpty()) return null
        val source = (preferencesRepository.activeLiveSource ?: flowOf(null)).first() ?: return null
        val referencesById = providers.associate { it.id to it.toBackupProviderReference() }
        return when (source) {
            is ActiveLiveSource.ProviderSource -> ActiveLiveSourceBackup(
                type = "provider",
                provider = referencesById[source.providerId]
                    ?: error("Cannot export Active Live Source: provider ${source.providerId} is missing")
            )
            is ActiveLiveSource.CombinedM3uSource -> {
                val profile = combinedM3uProfileDao?.getById(source.profileId)
                    ?: error("Cannot export Active Live Source: combined profile ${source.profileId} is missing")
                val memberProviders = combinedM3uProfileMemberDao?.getForProfileSync(profile.id)
                    ?.sortedWith(compareBy({ member -> member.priority }, { member -> member.id }))
                    ?.map { member ->
                        referencesById[member.providerId]
                            ?: error("Cannot export Active Live Source: profile '${profile.name}' references missing provider ${member.providerId}")
                    }
                    ?: error("Cannot export Active Live Source: combined profile members are unavailable")
                ActiveLiveSourceBackup(
                    type = "combined_m3u",
                    combinedProfileName = profile.name,
                    combinedProfileIdentityKey = profile.identityKey,
                    combinedProfileProviders = memberProviders
                )
            }
        }
    }

    private suspend fun Map<String, Long>.toPortableVariantSelections(
        referencesById: Map<Long, BackupProviderReference>,
        unresolved: MutableList<String>,
        label: String,
        contentType: ContentType
    ): List<PortableVariantSelectionReference> = mapNotNull { (key, rawItemId) ->
        val separator = key.indexOf('|')
        val providerId = key.substringBefore('|').toLongOrNull()
        val logicalGroupId = key.substringAfter('|', "")
        if (separator <= 0 || providerId == null || logicalGroupId.isBlank() || rawItemId <= 0L) {
            unresolved += "$label variant selection '$key' is malformed"
            return@mapNotNull null
        }
        val provider = referencesById[providerId]
        if (provider == null) {
            unresolved += "$label variant selection provider $providerId was not found during export"
            return@mapNotNull null
        }
        val resolvedVariant = when (contentType) {
            ContentType.LIVE -> channelDao.getById(rawItemId)
                ?.takeIf { it.providerId == providerId }
                ?.takeIf { it.streamId > 0L }
                ?.let { Triple(it.streamId.toString(), ContentType.LIVE, it.categoryId) }
            ContentType.MOVIE -> movieDao.getById(rawItemId)
                ?.takeIf { it.providerId == providerId }
                ?.takeIf { it.streamId > 0L }
                ?.let { Triple(it.streamId.toString(), ContentType.MOVIE, it.categoryId) }
                ?: seriesDao.getById(rawItemId)
                    ?.takeIf { it.providerId == providerId }
                    ?.let { series -> series.remoteKey()?.let { Triple(it, ContentType.SERIES, series.categoryId) } }
            ContentType.SERIES -> seriesDao.getById(rawItemId)
                ?.takeIf { it.providerId == providerId }
                ?.let { series -> series.remoteKey()?.let { Triple(it, ContentType.SERIES, series.categoryId) } }
            ContentType.SERIES_EPISODE,
            ContentType.VOD -> null
        }
        if (resolvedVariant == null) {
            unresolved += "$label variant selection $key could not be resolved during export"
            return@mapNotNull null
        }
        PortableVariantSelectionReference(
            provider = provider,
            logicalGroupId = logicalGroupId,
            rawItemId = rawItemId,
            remoteItemId = resolvedVariant.first,
            contentType = resolvedVariant.second,
            remoteCategoryId = resolvedVariant.third
        )
    }

    private data class QueuedPortableRestore(
        val jobId: String,
        val pendingCount: Int,
        val unresolvedCount: Int,
        val affectedProviders: List<BackupProviderReference>
    )

    private data class ReplaceScopePayload(
        val provider: BackupProviderReference?,
        val targetSection: String,
        val contentType: ContentType? = null
    )

    /** Whether the pre-version-14 file really lists something for this Replace scope. */
    private fun hasQueuedItems(marker: ReplaceScopePayload, contentPayloads: List<Pair<String, Any>>): Boolean {
        // Track preferences only ever exist as a portable list, so an empty one is still a list.
        if (marker.targetSection == RESTORE_SECTION_VOD_TRACK_PREFERENCES) return true
        val providerKey = marker.provider?.stableIdentityKey()
        return contentPayloads.any { (section, item) ->
            val (provider, type) = when (item) {
                is PortableFavoriteBackup -> item.content.provider to item.content.contentType
                is PortableCustomGroupBackup -> item.provider to item.contentType
                is PortablePlaybackHistoryBackup -> item.content.provider to item.content.contentType
                is PortableCategoryReference -> item.provider to item.type
                is PortableProtectedContentBackup -> item.content.provider to item.content.contentType
                is PortableHiddenContentBackup -> item.content.provider to null
                is PortableContentPreferenceBackup -> item.content.provider to null
                is PortableVariantChoiceBackup -> item.selectedContent.provider to null
                is PortableManualEpgMappingV14Backup -> item.content.provider to null
                is PortableSearchHistoryBackup -> item.provider to null
                is ScheduledRecordingBackup -> item.channel?.provider to null
                else -> null to null
            }
            provider?.stableIdentityKey() == providerKey && when (marker.targetSection) {
                // An unmatched history entry queues the provider's whole history, which replaces every type.
                RESTORE_SECTION_PLAYBACK_HISTORY -> section == marker.targetSection
                // Group members are favorites too: either list means the file covers this type's favorites.
                RESTORE_SECTION_FAVORITES -> type == marker.contentType &&
                    (section == RESTORE_SECTION_FAVORITES || section == RESTORE_SECTION_CUSTOM_GROUPS)
                else -> section == marker.targetSection &&
                    (marker.contentType == null || type == null || type == marker.contentType)
            }
        }
    }

    private suspend fun queuePortableRestoreItems(
        backupData: BackupData,
        plan: BackupImportPlan,
        restoreKey: String,
        storedProviders: List<Provider>,
        mayRemoveLocks: Boolean
    ): QueuedPortableRestore? {
        val legacyProviders = backupData.providers.orEmpty().associate { provider ->
            provider.id to provider.toBackupProviderReference()
        }
        val legacyGroupsById = backupData.virtualGroups.orEmpty().associateBy { it.id }
        val allLegacyFavoritePayloads = mutableListOf<Triple<Long?, PortableFavoriteBackup, Boolean>>()
        if (backupData.version < 14 && plan.importSavedLibrary) {
            backupData.favorites.orEmpty().forEach { favorite ->
                val provider = legacyProviders[favorite.providerId] ?: return@forEach
                val reference = PortableContentReference(
                    provider = provider,
                    contentType = favorite.contentType,
                    remoteContentId = favorite.remoteContentId
                        ?: "$LEGACY_LOCAL_ID_PREFIX${favorite.contentId}"
                )
                val localProviderId = storedProviders.findUnambiguousPortableProvider(provider)?.id
                val resolved = localProviderId != null && resolvePortableContentId(
                    localProviderId,
                    favorite.contentType,
                    favorite.remoteContentId,
                    favorite.contentId
                ) != null
                allLegacyFavoritePayloads += Triple(
                    favorite.groupId,
                    PortableFavoriteBackup(reference, favorite.position, favorite.addedAt),
                    resolved
                )
            }
        }
        val unresolvedFavoriteScopes = allLegacyFavoritePayloads.filterNot { it.third }
            .map { (_, backup) -> backup.content.provider.stableIdentityKey() to backup.content.contentType }
            .toSet()
        val legacyFavoritePayloads = allLegacyFavoritePayloads.filter { (_, backup, resolved) ->
            !resolved || (
                plan.conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING &&
                    backup.content.provider.stableIdentityKey() to backup.content.contentType in unresolvedFavoriteScopes
                )
        }.map { (groupId, backup) -> groupId to backup }
        val legacyCustomGroupPayloads = if (backupData.version < 14 && plan.importSavedLibrary) {
            legacyGroupsById.values.mapNotNull { group ->
                val provider = legacyProviders[group.providerId] ?: return@mapNotNull null
                val members = legacyFavoritePayloads.filter { (groupId) -> groupId == group.id }
                    .map { (_, favorite) -> favorite }
                // An empty group has to be queued when "Replace" will clear its scope later,
                // or that clear removes it for good.
                val scopeIsReplaced = plan.conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING &&
                    provider.stableIdentityKey() to group.contentType in unresolvedFavoriteScopes
                if (members.isEmpty() && !scopeIsReplaced) return@mapNotNull null
                PortableCustomGroupBackup(
                    provider = provider,
                    contentType = group.contentType,
                    name = group.name,
                    icon = group.iconEmoji,
                    position = group.position,
                    createdAt = group.createdAt,
                    members = members,
                    identityKey = group.identityKey
                )
            }
        } else emptyList()
        val allLegacyHistoryPayloads = mutableListOf<Pair<PortablePlaybackHistoryBackup, Boolean>>()
        if (backupData.version < 14 && plan.importPlaybackHistory) {
            backupData.playbackHistory.orEmpty().forEach { history ->
                val provider = legacyProviders[history.providerId] ?: return@forEach
                val payload = PortablePlaybackHistoryBackup(
                    content = PortableContentReference(
                        provider = provider,
                        contentType = history.contentType,
                        remoteContentId = history.remoteContentId
                            ?: "$LEGACY_LOCAL_ID_PREFIX${history.contentId}",
                        parentRemoteContentId = history.remoteSeriesId,
                        name = history.title,
                        urlFallback = history.streamUrl
                    ),
                    resumePositionMs = history.resumePositionMs,
                    totalDurationMs = history.totalDurationMs,
                    lastWatchedAt = history.lastWatchedAt,
                    watchCount = history.watchCount,
                    watchedStatus = history.watchedStatus.name,
                    posterUrl = history.posterUrl,
                    seasonNumber = history.seasonNumber,
                    episodeNumber = history.episodeNumber
                )
                val localProviderId = storedProviders.findUnambiguousPortableProvider(provider)?.id
                val resolved = localProviderId != null && resolvePortableHistoryIdentity(
                    localProviderId,
                    history
                ) != null
                allLegacyHistoryPayloads += payload to resolved
            }
        }
        val unresolvedHistoryProviders = allLegacyHistoryPayloads.filterNot { it.second }
            .map { it.first.content.provider.stableIdentityKey() }
            .toSet()
        val legacyHistoryPayloads = allLegacyHistoryPayloads.filter { (backup, resolved) ->
            !resolved || (
                plan.conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING &&
                    backup.content.provider.stableIdentityKey() in unresolvedHistoryProviders
                )
        }.map { it.first }
        val contentPayloads = buildList<Pair<String, Any>> {
            if (plan.importSavedLibrary) {
                backupData.portableFavorites.orEmpty().forEach { add(RESTORE_SECTION_FAVORITES to it) }
                backupData.portableCustomGroups.orEmpty().forEach { add(RESTORE_SECTION_CUSTOM_GROUPS to it) }
                backupData.portableProtectedContent.orEmpty().forEach { add(RESTORE_SECTION_PROTECTED_CONTENT to it) }
                backupData.portableManualEpgMappings.orEmpty().forEach { add(RESTORE_SECTION_MANUAL_EPG to it) }
                legacyFavoritePayloads.filter { (groupId) -> groupId == null }
                    .forEach { (_, favorite) -> add(RESTORE_SECTION_FAVORITES to favorite) }
                legacyCustomGroupPayloads.forEach { add(RESTORE_SECTION_CUSTOM_GROUPS to it) }
            }
            // Hidden channels belong to both choices: either one restores them.
            if (plan.importSavedLibrary || plan.importPreferences) {
                backupData.portableHiddenContent.orEmpty().forEach { add(RESTORE_SECTION_HIDDEN_CONTENT to it) }
            }
            if (plan.importPlaybackHistory) {
                backupData.portablePlaybackHistory.orEmpty().forEach { add(RESTORE_SECTION_PLAYBACK_HISTORY to it) }
                legacyHistoryPayloads.forEach { add(RESTORE_SECTION_PLAYBACK_HISTORY to it) }
            }
            if (plan.importPreferences) {
                backupData.portableProviderPreferences?.hiddenCategories.orEmpty()
                    .forEach { add(RESTORE_SECTION_HIDDEN_CATEGORIES to it) }
                backupData.portableSearchHistory.orEmpty().forEach { add(RESTORE_SECTION_SEARCH_HISTORY to it) }
                backupData.portableContentPreferences.orEmpty().forEach { add(RESTORE_SECTION_CONTENT_PREFERENCES to it) }
                backupData.portableVariantChoices.orEmpty().forEach { add(RESTORE_SECTION_VARIANT_CHOICES to it) }
                backupData.portableProviderPreferences?.vodTrackPreferences.orEmpty()
                    .forEach { add(RESTORE_SECTION_VOD_TRACK_PREFERENCES to it) }
            }
            if (plan.importMultiViewPresets) {
                backupData.portableMultiViewPresetsV14.orEmpty().forEach { add(RESTORE_SECTION_MULTIVIEW to it) }
            }
            if (plan.importRecordingSchedules) {
                backupData.scheduledRecordings.orEmpty().filter { it.channel != null }
                    .forEach { add(RESTORE_SECTION_RECORDING_SCHEDULES to it) }
            }
        }
        val backupProviderReferences = buildSet {
            addAll(backupData.portableProviderPreferences?.providers.orEmpty())
            contentPayloads.forEach { (_, payload) ->
                when (payload) {
                    is PortableCustomGroupBackup -> add(payload.provider)
                    is PortableSearchHistoryBackup -> payload.provider?.let(::add)
                    is PortableFavoriteBackup -> add(payload.content.provider)
                    is PortablePlaybackHistoryBackup -> add(payload.content.provider)
                    is PortableProtectedContentBackup -> add(payload.content.provider)
                    is PortableHiddenContentBackup -> add(payload.content.provider)
                    is PortableContentPreferenceBackup -> add(payload.content.provider)
                    is PortableVariantChoiceBackup -> add(payload.selectedContent.provider)
                    is PortableVodTrackPreferenceBackup -> add(payload.content.provider)
                    is PortableManualEpgMappingV14Backup -> add(payload.content.provider)
                    is PortableMultiViewPresetV14Backup -> addAll(payload.channels.map { it.provider })
                    is PortableCategoryReference -> add(payload.provider)
                    is ScheduledRecordingBackup -> payload.channel?.provider?.let(::add)
                }
            }
        }
        val replacementMarkers = if (plan.conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
            buildList<Pair<String, Any>> {
                val persistedContentTypes = listOf(
                    ContentType.LIVE,
                    ContentType.MOVIE,
                    ContentType.SERIES,
                    ContentType.SERIES_EPISODE
                )
                backupProviderReferences.forEach { provider ->
                    if (plan.importSavedLibrary) {
                        persistedContentTypes.forEach { type ->
                            add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_FAVORITES, type))
                            add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_CUSTOM_GROUPS, type))
                            if (mayRemoveLocks) {
                                add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_PROTECTED_CONTENT, type))
                            }
                        }
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_MANUAL_EPG, ContentType.LIVE))
                    }
                    // Without the saved library, a marker is only safe when the backup lists its hidden channels.
                    if (plan.importSavedLibrary || (plan.importPreferences && backupData.portableHiddenContent != null)) {
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_HIDDEN_CONTENT, ContentType.LIVE))
                    }
                    if (plan.importPlaybackHistory) persistedContentTypes.forEach { type ->
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_PLAYBACK_HISTORY, type))
                    }
                    // Hidden-category targets are only queued under importPreferences, and only when the
                    // backup carries a provider-preferences section; a marker without targets would
                    // resolve immediately and wipe every hidden category.
                    if (plan.importPreferences && backupData.portableProviderPreferences != null) {
                        ContentType.entries.forEach { type ->
                            add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_HIDDEN_CATEGORIES, type))
                        }
                    }
                    if (plan.importPreferences) {
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_SEARCH_HISTORY))
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_CONTENT_PREFERENCES, ContentType.LIVE))
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_VARIANT_CHOICES))
                    }
                    if (plan.importRecordingSchedules) {
                        add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(provider, RESTORE_SECTION_RECORDING_SCHEDULES, ContentType.LIVE))
                    }
                }
                if (plan.importMultiViewPresets) {
                    add(RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(null, RESTORE_SECTION_MULTIVIEW))
                }
                val trackPreferencesBackup = backupData.portableProviderPreferences
                    ?.takeIf { it.vodTrackPreferences != null }
                if (plan.importPreferences && trackPreferencesBackup != null) {
                    val trackProviders = trackPreferencesBackup.providers
                        .plus(trackPreferencesBackup.vodTrackPreferences.orEmpty().map { it.content.provider })
                        .distinct()
                    trackProviders.forEach { trackProvider ->
                        add(
                            RESTORE_SECTION_REPLACE_SCOPE to ReplaceScopePayload(
                                trackProvider,
                                RESTORE_SECTION_VOD_TRACK_PREFERENCES
                            )
                        )
                    }
                }
            }
        } else emptyList()
        // Before version 14 most of the file is restored directly from its legacy lists. A marker with nothing
        // queued for it would later replace its scope with nothing, deleting what was just restored.
        val backedMarkers = if (backupData.version >= 14) replacementMarkers else replacementMarkers.filter { (_, marker) ->
            hasQueuedItems(marker as ReplaceScopePayload, contentPayloads)
        }
        val pendingPayloads = backedMarkers + contentPayloads
        if (pendingPayloads.isEmpty()) return null
        val ledgerDao = backupRestoreLedgerDao ?: if (backupData.version < 14) {
            // Compatibility for callers built against the pre-ledger constructor. Production
            // schema 81 always supplies the DAO; unresolved legacy references remain reported.
            return null
        } else {
            error("Durable backup restore storage is unavailable")
        }
        val now = System.currentTimeMillis()
        val items = pendingPayloads.mapNotNull { (section, payload) ->
            val reference = when (payload) {
                is PortableFavoriteBackup -> payload.content
                is PortableCustomGroupBackup -> null
                is PortablePlaybackHistoryBackup -> payload.content
                is PortableProtectedContentBackup -> payload.content
                is PortableHiddenContentBackup -> payload.content
                is PortableContentPreferenceBackup -> payload.content
                is PortableVariantChoiceBackup -> payload.selectedContent
                is PortableVodTrackPreferenceBackup -> payload.content
                is PortableManualEpgMappingV14Backup -> payload.content
                is PortableMultiViewPresetV14Backup -> null
                is PortableCategoryReference -> payload
                is ScheduledRecordingBackup -> payload.channel
                is PortableSearchHistoryBackup -> null
                is ReplaceScopePayload -> null
                else -> error("Unsupported portable restore payload ${payload::class.java.simpleName}")
            }
            val contentReference = reference as? PortableContentReference
            val providerReference = when (payload) {
                is PortableCustomGroupBackup -> payload.provider
                is PortableSearchHistoryBackup -> payload.provider
                is PortableMultiViewPresetV14Backup -> null
                is PortableCategoryReference -> payload.provider
                is ScheduledRecordingBackup -> payload.channel?.provider
                is ReplaceScopePayload -> payload.provider
                else -> (contentReference ?: return@mapNotNull null).provider
            }
            val providerKey = providerReference?.stableIdentityKey() ?: GLOBAL_RESTORE_PROVIDER_KEY
            val stableKey = when (payload) {
                // Group names are not unique ("Kids" and "kids" can coexist), so prefer the identity.
                is PortableCustomGroupBackup ->
                    "$providerKey|${payload.contentType.name}:group:" + (
                        payload.identityKey?.takeIf(String::isNotBlank)?.let { "id:$it" }
                            ?: payload.name.trim().lowercase(Locale.ROOT)
                        )
                is PortableCategoryReference ->
                    "$providerKey|${payload.type.name}:category:${payload.remoteCategoryId ?: payload.name.trim().lowercase(Locale.ROOT)}"
                is PortableSearchHistoryBackup ->
                    "$providerKey|search:${payload.contentScope}:${payload.query.trim().lowercase(Locale.ROOT)}"
                is PortableMultiViewPresetV14Backup -> "$providerKey|multiview:${payload.name}"
                is ScheduledRecordingBackup -> "$providerKey|recording:${payload.recurringRuleId ?: "${payload.scheduledStartMs}:${payload.channel?.remoteContentId}"}"
                is ReplaceScopePayload -> "$providerKey|scope:${payload.targetSection}:${payload.contentType?.name.orEmpty()}"
                // Episode ids are only unique within their series, so the parent is part of the key.
                else -> {
                    val ref = contentReference ?: return@mapNotNull null
                    "$providerKey|${ref.contentType.name}:${ref.remoteContentId}" +
                        ref.parentRemoteContentId?.takeIf(String::isNotBlank)?.let { "|parent:$it" }.orEmpty()
                }
            }
            BackupRestoreItemEntity(
                jobId = restoreKey,
                providerIdentityKey = providerKey,
                localProviderId = providerReference?.let { portable ->
                    storedProviders.findUnambiguousPortableProvider(portable)?.id
                },
                section = section,
                contentType = contentReference?.contentType?.name
                    ?: (payload as? PortableCustomGroupBackup)?.contentType?.name
                    ?: (payload as? ReplaceScopePayload)?.contentType?.name,
                stableReferenceKey = stableKey,
                referenceJson = gson.toJson(reference ?: providerReference),
                payloadJson = gson.toJson(payload),
                createdAt = now,
                updatedAt = now
            )
        }
        ledgerDao.insertLedger(
            BackupRestoreJobEntity(
                id = restoreKey,
                restoreKey = restoreKey,
                backupVersion = backupData.version,
                conflictStrategy = plan.conflictStrategy.name,
                status = RESTORE_STATE_WAITING_FOR_SYNC,
                createdAt = now,
                updatedAt = now
            ),
            items
        )
        return QueuedPortableRestore(
            jobId = restoreKey,
            pendingCount = items.size,
            unresolvedCount = 0,
            affectedProviders = buildList {
                pendingPayloads.forEach { (_, payload) ->
                when (payload) {
                    is PortableCustomGroupBackup -> add(payload.provider)
                    is PortableSearchHistoryBackup -> payload.provider?.let(::add)
                    is PortableFavoriteBackup -> add(payload.content.provider)
                    is PortablePlaybackHistoryBackup -> add(payload.content.provider)
                    is PortableProtectedContentBackup -> add(payload.content.provider)
                    is PortableHiddenContentBackup -> add(payload.content.provider)
                    is PortableContentPreferenceBackup -> add(payload.content.provider)
                    is PortableVariantChoiceBackup -> add(payload.selectedContent.provider)
                    is PortableVodTrackPreferenceBackup -> add(payload.content.provider)
                    is PortableManualEpgMappingV14Backup -> add(payload.content.provider)
                    is PortableMultiViewPresetV14Backup -> addAll(payload.channels.map { it.provider })
                    is PortableCategoryReference -> add(payload.provider)
                    is ScheduledRecordingBackup -> payload.channel?.provider?.let(::add)
                    is ReplaceScopePayload -> payload.provider?.let(::add)
                }
                }
            }.distinct()
        )
    }

    /** The combined category [categoryId] stands for, looked up in the active combined source first. */
    private suspend fun findCombinedDefaultCategoryName(
        categoryId: Long,
        categoriesByProvider: Map<Long, List<com.streamvault.domain.model.Category>>,
        providers: List<Provider>
    ): String? {
        val source = (preferencesRepository.activeLiveSource ?: flowOf(null)).first()
        val activeProfileId = (source as? ActiveLiveSource.CombinedM3uSource)?.profileId
        val otherProfileIds = (combinedM3uProfileDao?.getAll() ?: flowOf(emptyList())).first().map { it.id }
        return (listOfNotNull(activeProfileId) + otherProfileIds).distinct().firstNotNullOfOrNull { profileId ->
            findCombinedCategoryName(profileId, categoryId, categoriesByProvider, providers)
        }
    }

    private suspend fun findCombinedCategoryName(
        profileId: Long,
        categoryId: Long,
        categoriesByProvider: Map<Long, List<com.streamvault.domain.model.Category>>,
        providers: List<Provider>
    ): String? {
        val members = combinedM3uProfileMemberDao
            ?.getForProfileSync(profileId)
            ?.filter { it.enabled }
            .orEmpty()
        // Mirrors Combined M3U category generation: split profiles name categories "<provider> > <category>".
        val mergeLiveCategories = combinedM3uProfileDao?.getById(profileId)?.mergeLiveCategories ?: true
        val providerNamesById = providers.associate { it.id to it.name }
        val named = members.flatMap { member ->
            categoriesByProvider[member.providerId].orEmpty()
                .asSequence()
                .filter { category ->
                    category.type == ContentType.LIVE &&
                        !category.isVirtual &&
                        category.id != com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID
                }
                .map { category ->
                    val name = CombinedCategoryIdentity.effectiveName(
                        mergeLiveCategories = mergeLiveCategories,
                        providerName = providerNamesById[member.providerId].orEmpty(),
                        categoryName = category.name
                    )
                    (member.providerId to category.id) to name
                }
                .toList()
        }.toMap()
        val splitIds = if (mergeLiveCategories) emptyMap() else CombinedCategoryIdentity.splitIds(named)
        val candidates = named.entries
            .map { (source, name) -> Triple(source, CombinedCategoryIdentity.keyForName(name), name) }
            .filter { (source, key, _) -> (splitIds[source] ?: CombinedCategoryIdentity.idForKey(key)) == categoryId }
            .map { (_, key, name) -> key to name }
        val matchingKeys = candidates.map { it.first }.distinct()
        val matchingKey = matchingKeys.singleOrNull() ?: return null
        return candidates.firstOrNull { it.first == matchingKey }?.second
    }

    private suspend fun buildPortableHiddenChannels(
        providers: List<Provider>,
        unresolved: MutableList<String>
    ): List<PortableChannelReference> {
        return providers.flatMap { provider ->
            preferencesRepository.getHiddenChannelIds(provider.id).first().mapNotNull { channelId ->
                channelDao.getById(channelId)?.takeIf { it.providerId == provider.id }?.let { channel ->
                    provider.toBackupProviderReference().let { reference ->
                        PortableChannelReference(
                            reference,
                            channel.streamId,
                            channel.name,
                            channel.streamUrl,
                            channel.categoryId
                        )
                    }
                } ?: run {
                    unresolved += "Hidden channel id $channelId for provider ${provider.name} was not found during export"
                    null
                }
            }
        }
    }

    internal suspend fun buildPortableProviderPreferences(
        providers: List<Provider>,
        includeSavedLibrary: Boolean = true
    ): PortableProviderPreferencesBackup {
        if (providers.isEmpty()) {
            // Provider deletion can leave DataStore selections after Room cascades remove
            // their targets. Export global settings without reviving those local IDs.
            val guideId = preferencesRepository.guideDefaultCategoryId.first()
                ?.takeIf { it in PORTABLE_VIRTUAL_CATEGORY_IDS }
            val homeId = preferencesRepository.defaultCategoryId.first()
                ?.takeIf { it in PORTABLE_VIRTUAL_CATEGORY_IDS }
            return PortableProviderPreferencesBackup(
                guideDefaultVirtualCategoryId = guideId,
                guideDefaultCategorySpecified = guideId != null,
                homeDefaultVirtualCategoryId = homeId,
                homeDefaultCategorySpecified = homeId != null,
                pinnedCategoriesSpecified = true,
                categorySortModesSpecified = true,
                liveChannelOrdersSpecified = liveChannelOrderRepository != null,
                combinedLiveChannelOrdersSpecified = liveChannelOrderRepository != null && combinedM3uProfileDao != null,
                combinedLiveCategoryOrdersSpecified = combinedM3uProfileDao != null && combinedM3uProfileMemberDao != null,
                epgTimeShiftsSpecified = true,
                liveVariantSelectionsSpecified = true,
                vodVariantSelectionsSpecified = true,
                channelPreferencesSpecified = channelPreferenceDao != null,
                vodTrackPreferences = emptyList(),
                playbackQualityPreferences = emptyList<PortablePlaybackQualityPreferenceBackup>()
                    .takeIf { playbackQualityPreferenceDao != null }
            )
        }
        val channels = channelDao
        val referencesById = providers.associate { it.id to it.toBackupProviderReference() }
        val unresolved = mutableListOf<String>()
        val categoriesByProvider = providers.associate { provider ->
            provider.id to ContentType.entries.flatMap { type ->
                categoryRepository.getCategories(provider.id).first().filter { it.type == type }
            }
        }
        // Older app versions persisted -1 when there was no active provider. It is a
        // sentinel, not a provider reference, and must not make an otherwise valid
        // backup partial on restore.
        val activeProviderId = preferencesRepository.lastActiveProviderId.first()?.takeIf { it > 0L }
        val activeProvider = activeProviderId?.let(referencesById::get).also { reference ->
            if (activeProviderId != null && reference == null) {
                unresolved += "Active provider id $activeProviderId was not found during export"
            }
        }
        // With no categories of this type stored, the catalog is not loaded and the id may still be
        // valid. Keep it by remote id (restore resolves by id first) instead of dropping the choice.
        fun unloadedCategoryReference(providerId: Long, type: ContentType, categoryId: Long): PortableCategoryReference? =
            referencesById[providerId]
                ?.takeIf { categoriesByProvider[providerId].orEmpty().none { it.type == type } }
                ?.let { PortableCategoryReference(it, "", type, categoryId) }
        val guideId = preferencesRepository.guideDefaultCategoryId.first()
        val guideDefaultVirtualCategoryId = guideId?.takeIf { it in PORTABLE_VIRTUAL_CATEGORY_IDS }
        val guideDefaultVirtualGroup = guideId
            ?.takeIf { it < 0L && it !in PORTABLE_VIRTUAL_CATEGORY_IDS }
            ?.let { categoryId ->
                virtualGroupDao.getById(-categoryId)?.takeIf { it.contentType == ContentType.LIVE }
            }
            ?.let { group ->
                referencesById[group.providerId]?.let { provider ->
                    PortableVirtualGroupReference(provider, group.name, group.contentType, group.identityKey)
                }
            }
        val guideDefaultCombinedCategoryName = guideId
            ?.takeIf {
                it != 0L && it !in PORTABLE_VIRTUAL_CATEGORY_IDS && guideDefaultVirtualGroup == null
            }
            ?.let { categoryId -> findCombinedDefaultCategoryName(categoryId, categoriesByProvider, providers) }
        val guideDefaultCategory = guideId
            ?.takeIf {
                it > 0L && guideDefaultVirtualCategoryId == null &&
                    guideDefaultVirtualGroup == null && guideDefaultCombinedCategoryName == null
            }
            ?.let { categoryId ->
                val preferredProvider = activeProviderId?.let(categoriesByProvider::get)
                    ?.filter { it.id == categoryId }
                    ?.singleOrNull()
                val match = preferredProvider ?: categoriesByProvider.entries
                    .mapNotNull { (providerId, categories) ->
                        categories.filter { it.id == categoryId }.singleOrNull()?.let { providerId to it }
                    }
                    .singleOrNull()
                    ?.second
                val providerId = when {
                    preferredProvider != null -> activeProviderId
                    else -> categoriesByProvider.entries.firstOrNull { (_, categories) ->
                        categories.any { it.id == categoryId && it == match }
                    }?.key
                }
                providerId?.let { id ->
                    match?.let { category ->
                        referencesById[id]?.let { provider ->
                            PortableCategoryReference(provider, category.name, category.type, category.id)
                        }
                    }
                } ?: activeProviderId?.let { unloadedCategoryReference(it, ContentType.LIVE, categoryId) }
            }
        // A start-category selection that no longer points at anything (its category or
        // group was deleted, or a refresh removed it) is a stale preference, not data the
        // user would lose. It is left out of the backup rather than failing the export.
        val guideDefaultResolved = guideId == null ||
            guideId == 0L ||
            guideDefaultVirtualCategoryId != null ||
            guideDefaultVirtualGroup != null ||
            guideDefaultCombinedCategoryName != null ||
            guideDefaultCategory != null
        if (!guideDefaultResolved) {
            android.util.Log.w(
                "BackupManager",
                "Guide category id $guideId was not found unambiguously during export; leaving it out"
            )
        }
        val homeDefaultId = preferencesRepository.defaultCategoryId.first()
        val homeDefaultVirtualCategoryId = homeDefaultId?.takeIf { it in PORTABLE_VIRTUAL_CATEGORY_IDS }
        // Custom favorite groups appear on Live TV as category -groupId and can be set
        // as the Home default, so they are exported by group identity like the Guide's.
        val homeDefaultVirtualGroup = homeDefaultId
            ?.takeIf { it < 0L && it !in PORTABLE_VIRTUAL_CATEGORY_IDS }
            ?.let { categoryId ->
                virtualGroupDao.getById(-categoryId)?.takeIf { it.contentType == ContentType.LIVE }
            }
            ?.let { group ->
                referencesById[group.providerId]?.let { provider ->
                    PortableVirtualGroupReference(provider, group.name, group.contentType, group.identityKey)
                }
            }
        val homeDefaultCombinedCategoryName = homeDefaultId
            ?.takeIf { it < 0L && it !in PORTABLE_VIRTUAL_CATEGORY_IDS && homeDefaultVirtualGroup == null }
            ?.let { categoryId -> findCombinedDefaultCategoryName(categoryId, categoriesByProvider, providers) }
        val homeDefaultCategory = homeDefaultId
            ?.takeIf {
                it !in PORTABLE_VIRTUAL_CATEGORY_IDS && homeDefaultVirtualGroup == null &&
                    homeDefaultCombinedCategoryName == null
            }
            ?.let { categoryId ->
                val preferredProvider = activeProviderId?.let(categoriesByProvider::get)
                    ?.filter { it.id == categoryId }
                    ?.singleOrNull()
                val matches = categoriesByProvider.entries.mapNotNull { (providerId, categories) ->
                    categories.firstOrNull { it.id == categoryId }?.let { providerId to it }
                }
                val match = preferredProvider ?: matches.singleOrNull()?.second
                val providerId = if (preferredProvider != null) activeProviderId else matches.singleOrNull()?.first
                providerId?.let { id ->
                    match?.let { category ->
                        referencesById[id]?.let { provider ->
                            PortableCategoryReference(provider, category.name, category.type, category.id)
                        }
                    }
                } ?: activeProviderId?.takeIf { categoryId > 0L }
                    ?.let { unloadedCategoryReference(it, ContentType.LIVE, categoryId) }
            }
        val homeDefaultResolved = homeDefaultId == null ||
            homeDefaultVirtualCategoryId != null ||
            homeDefaultVirtualGroup != null ||
            homeDefaultCombinedCategoryName != null ||
            homeDefaultCategory != null
        if (!homeDefaultResolved) {
            android.util.Log.w(
                "BackupManager",
                "Home default category id $homeDefaultId was not found unambiguously during export; leaving it out"
            )
        }
        val promotedGroups = preferencesRepository.promotedLiveGroupIds.first().mapNotNull { groupId ->
            virtualGroupDao.getById(groupId)?.let { group ->
                referencesById[group.providerId]?.let { provider ->
                    PortableVirtualGroupReference(provider, group.name, group.contentType, group.identityKey)
                }
            } ?: run {
                unresolved += "Promoted group id $groupId was not found during export"
                null
            }
        }
        val hiddenChannels = if (includeSavedLibrary) buildPortableHiddenChannels(providers, unresolved) else emptyList()
        val hiddenCategories = providers.flatMap { provider ->
            val categories = categoriesByProvider[provider.id].orEmpty()
            ContentType.entries.flatMap { type ->
                preferencesRepository.getHiddenCategoryIds(provider.id, type).first().mapNotNull { categoryId ->
                    categories.firstOrNull { it.id == categoryId && it.type == type }?.let { category ->
                        referencesById[provider.id]?.let { reference ->
                            PortableCategoryReference(reference, category.name, type, category.id)
                        }
                    } ?: unloadedCategoryReference(provider.id, type, categoryId) ?: run {
                        unresolved += "Hidden ${type.name} category id $categoryId for provider ${provider.name} was not found during export"
                        null
                    }
                }
            }
        }
        val pinnedCategories = providers.flatMap { provider ->
            val categories = categoriesByProvider[provider.id].orEmpty()
            ContentType.entries.flatMap { type ->
                (preferencesRepository.getPinnedCategoryIds(provider.id, type) ?: flowOf(emptySet())).first().mapNotNull { categoryId ->
                    categories.firstOrNull { it.id == categoryId && it.type == type }?.let { category ->
                        referencesById[provider.id]?.let { reference ->
                            PortableCategoryReference(reference, category.name, type, category.id)
                        }
                    } ?: unloadedCategoryReference(provider.id, type, categoryId) ?: run {
                        unresolved += "Pinned ${type.name} category id $categoryId for provider ${provider.name} was not found during export"
                        null
                    }
                }
            }
        }
        val categorySortModes = providers.flatMap { provider ->
            referencesById[provider.id]?.let { reference ->
                ContentType.entries.map { type ->
                    PortableCategorySortReference(
                        provider = reference,
                        type = type,
                        mode = (preferencesRepository.getCategorySortMode(provider.id, type)
                            ?: flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT)).first().name
                    )
                }
            }.orEmpty()
        }
        val providerLiveCategoryOrders = providers.mapNotNull { provider ->
            val reference = referencesById[provider.id] ?: return@mapNotNull null
            val order = (preferencesRepository.getLiveCategoryOrder(provider.id)
                ?: flowOf(com.streamvault.domain.model.LiveCategoryOrder())).first()
            if (order.normalIds.isEmpty() && order.pinnedIds.isEmpty() && order.personalIds.isEmpty()) return@mapNotNull null
            val builtins = setOf(com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID,
                com.streamvault.domain.model.VirtualCategoryIds.FAVORITES, com.streamvault.domain.model.VirtualCategoryIds.RECENT)
            val groupsById = if (order.personalIds.any { it !in builtins }) {
                virtualGroupDao.getByType(provider.id, ContentType.LIVE.name).first().associateBy { it.id }
            } else emptyMap()
            val personal = order.personalIds.mapNotNull { id ->
                when (id) {
                    com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID -> "all"
                    com.streamvault.domain.model.VirtualCategoryIds.FAVORITES -> "favorites"
                    com.streamvault.domain.model.VirtualCategoryIds.RECENT -> "recent"
                    else -> groupsById[-id]?.identityKey?.takeIf(String::isNotBlank)?.let { "group:$it" }
                        ?: run { unresolved += context.getString(R.string.backup_live_order_restore_issue); null }
                }
            }
            PortableProviderLiveCategoryOrderBackup(reference, order.normalIds, order.pinnedIds, personal)
        }
        val liveChannelOrders = buildList {
            val orderRepository = liveChannelOrderRepository ?: return@buildList
            providers.forEach { provider ->
                val providerReference = referencesById[provider.id] ?: return@forEach
                val rawCategories = categoryDao?.getByProviderAndTypeSync(provider.id, ContentType.LIVE.name).orEmpty()
                val rawChannels = channels.getByProviderSync(provider.id)
                val byRemoteStreamId = rawChannels.filter { it.streamId != 0L }.associateBy { it.streamId }

                suspend fun exportOrder(
                    category: com.streamvault.domain.model.Category,
                    portableCategory: PortableCategoryReference?,
                    scopeOverride: LiveChannelOrderScope? = null,
                    isFavorites: Boolean = false,
                    portableGroup: PortableVirtualGroupReference? = null
                ) {
                    val scope = scopeOverride ?: liveChannelOrderScope(provider, category)
                    val order = orderRepository.observe(scope).first()
                    if (order.mode == com.streamvault.domain.model.LiveChannelOrderMode.USE_DEFAULT && order.manualKeys.isEmpty()) {
                        return
                    }
                    val portableChannels = order.manualKeys.mapNotNull { key ->
                        val streamId = key.removePrefix("stream:").takeIf { it != key }?.toLongOrNull()
                        val row = streamId?.let(byRemoteStreamId::get)
                        if (row == null) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                            null
                        } else {
                            PortableLiveChannelIdentity(providerReference, row.streamId)
                        }
                    }
                    add(
                        PortableLiveChannelOrderBackup(
                            provider = providerReference,
                            category = portableCategory,
                            mode = order.mode.name,
                            manualChannels = portableChannels.distinctBy { it.provider to it.streamId },
                            isFavorites = isFavorites,
                            group = portableGroup
                        )
                    )
                }

                rawCategories.forEach { category ->
                    val domainCategory = category.toDomain()
                    exportOrder(
                        domainCategory,
                        PortableCategoryReference(providerReference, category.name, ContentType.LIVE, category.categoryId)
                    )
                }
                exportOrder(
                    com.streamvault.domain.model.Category(
                        id = com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID,
                        name = "",
                        type = ContentType.LIVE
                    ),
                    portableCategory = null
                )
                exportOrder(
                    category = com.streamvault.domain.model.Category(
                        id = com.streamvault.domain.model.VirtualCategoryIds.FAVORITES,
                        name = "",
                        type = ContentType.LIVE,
                        isVirtual = true
                    ),
                    portableCategory = null,
                    scopeOverride = liveFavoritesOrderScope(liveProviderOrderIdentity(provider)),
                    isFavorites = true
                )
                virtualGroupDao.getByType(provider.id, ContentType.LIVE.name).first().forEach { entity ->
                    val group = entity.toDomain()
                    exportOrder(
                        category = com.streamvault.domain.model.Category(
                            id = -group.id,
                            name = group.name,
                            type = ContentType.LIVE,
                            isVirtual = true
                        ),
                        portableCategory = null,
                        scopeOverride = liveCustomGroupOrderScope(provider, group),
                        portableGroup = PortableVirtualGroupReference(
                            providerReference,
                            group.name,
                            group.contentType,
                            group.identityKey
                        )
                    )
                }
            }
        }
        val combinedLiveChannelOrders = buildCombinedLiveChannelOrderBackups(
            providers = providers,
            referencesById = referencesById,
            unresolved = unresolved
        )
        val combinedLiveCategoryOrders = buildCombinedCategoryOrderBackups(providers, unresolved)
        val exportedTimeShifts = (preferencesRepository.epgTimeShiftsByProvider ?: flowOf(emptyMap())).first()
        val exportedTimezones = (preferencesRepository.epgTimezonesByProvider ?: flowOf(emptyMap())).first()
        val epgTimeShifts = (exportedTimeShifts.keys + exportedTimezones.keys).distinct().mapNotNull { providerId ->
            referencesById[providerId]?.let { reference ->
                PortableEpgTimeShiftReference(
                    reference,
                    exportedTimeShifts[providerId] ?: 0,
                    exportedTimezones[providerId]
                )
            } ?: run {
                unresolved += "EPG time shift provider $providerId was not found during export"
                null
            }
        }
        val liveVariantSelections = (preferencesRepository.liveVariantSelections ?: flowOf(emptyMap()))
            .first()
            .toPortableVariantSelections(referencesById, unresolved, "Live", ContentType.LIVE)
        val vodVariantSelections = (preferencesRepository.vodVariantSelections ?: flowOf(emptyMap()))
            .first()
            .toPortableVariantSelections(referencesById, unresolved, "VOD", ContentType.MOVIE)
        val channelPreferences = channelPreferenceDao?.getAllSync().orEmpty().mapNotNull { preference ->
            val channel = channels.getById(preference.channelId)
                ?.takeIf { it.providerId == preference.providerId }
                // Since schema v95 a preference outlives its channel row for the binder's grace
                // period. Its restore here is all-or-nothing, so orphans are left out and the
                // export writes them to portableContentPreferences from their stored key.
                ?: return@mapNotNull null
            val provider = referencesById[channel.providerId]
            val aspectRatio = preference.aspectRatio?.trim()?.takeIf { it.isNotEmpty() }
            val audioVideoOffsetMs = preference.audioVideoOffsetMs?.coerceIn(-2_000, 2_000)
            if (provider == null) {
                unresolved += "Channel preference for channel ${preference.channelId} was not found during export"
                null
            } else if (aspectRatio == null && audioVideoOffsetMs == null) {
                null
            } else {
                PortableChannelPreferenceReference(
                    channel = PortableChannelReference(
                        provider = provider,
                        streamId = channel.streamId,
                        name = channel.name,
                        streamUrl = channel.streamUrl,
                        remoteCategoryId = channel.categoryId
                    ),
                    aspectRatio = aspectRatio,
                    audioVideoOffsetMs = audioVideoOffsetMs
                )
            }
        }
        val vodTrackPreferences = (preferencesRepository.vodTrackPreferencesByScope ?: flowOf(emptyMap()))
            .first()
            .mapNotNull { (scope, trackPreferences) ->
                val providerReference = referencesById[scope.providerId]
                    ?: return@mapNotNull null
                val contentReference = when (scope) {
                    is VodTrackPreferenceScope.Movie -> movieDao.getById(scope.contentId)
                        ?.takeIf { it.providerId == scope.providerId }
                        ?.toPortableContentReference(providerReference)
                    is VodTrackPreferenceScope.Series -> seriesDao.getById(scope.contentId)
                        ?.takeIf { it.providerId == scope.providerId }
                        ?.toPortableContentReference(providerReference)
                } ?: return@mapNotNull null
                PortableVodTrackPreferenceBackup(contentReference, trackPreferences)
            }
            .distinctBy { it.content.provider to it.content.contentType to it.content.remoteContentId }
        val playbackQualityPreferences = playbackQualityPreferenceDao?.getAllSync().orEmpty().mapNotNull { entity ->
            val providerReference = referencesById[entity.providerId]
                ?: run {
                    unresolved += "Playback quality preference for provider ${entity.providerId} was not found during export"
                    return@mapNotNull null
                }
            val scopeType = PlaybackQualityPreferenceScopeType.fromStorage(entity.scopeType)
                ?: run {
                    unresolved += "Playback quality preference has an unknown scope type"
                    return@mapNotNull null
                }
            val scope = PlaybackQualityPreferenceScope(
                providerId = entity.providerId,
                type = scopeType,
                key = entity.scopeKey,
                identityVersion = entity.identityVersion
            )
            if (!scope.isValid()) {
                unresolved += "Playback quality preference has an invalid stable scope key"
                return@mapNotNull null
            }
            val preference = entity.toDomainPreference()
            PortablePlaybackQualityPreferenceBackup(
                provider = providerReference,
                scopeType = scopeType.storageValue,
                scopeKey = entity.scopeKey,
                identityVersion = entity.identityVersion,
                heightOverride = preference.maxVideoHeight.portableHeightMode(),
                maxVideoHeight = preference.maxVideoHeight.portableHeight(),
                bitrateOverride = preference.maxVideoBitrateBps.portableBitrateMode(),
                maxVideoBitrateBps = preference.maxVideoBitrateBps.portableBitrate()
            )
        }.distinctBy { it.provider to it.scopeType to it.scopeKey to it.identityVersion }
        val combinedHiddenCategories = buildCombinedHiddenCategoryBackups(referencesById, categoriesByProvider)
        return PortableProviderPreferencesBackup(
            providers = referencesById.values.toList(),
            activeProvider = activeProvider,
            guideDefaultCategory = guideDefaultCategory,
            guideDefaultVirtualCategoryId = guideDefaultVirtualCategoryId,
            guideDefaultVirtualGroup = guideDefaultVirtualGroup,
            guideDefaultCombinedCategoryName = guideDefaultCombinedCategoryName,
            guideDefaultCategorySpecified = guideId != null && guideId != 0L && guideDefaultResolved,
            promotedLiveGroups = promotedGroups.distinct(),
            hiddenChannels = hiddenChannels.distinct(),
            hiddenCategories = hiddenCategories.distinct(),
            pinnedCategories = pinnedCategories.distinct(),
            pinnedCategoriesSpecified = true,
            categorySortModes = categorySortModes.distinct(),
            categorySortModesSpecified = true,
            providerLiveCategoryOrders = providerLiveCategoryOrders,
            liveChannelOrders = liveChannelOrders.distinctBy {
                Triple(it.provider to it.category, it.isFavorites, it.group?.identityKey to it.mode)
            },
            liveChannelOrdersSpecified = liveChannelOrderRepository != null,
            combinedLiveChannelOrders = combinedLiveChannelOrders.orEmpty(),
            combinedLiveChannelOrdersSpecified = liveChannelOrderRepository != null && combinedM3uProfileDao != null,
            combinedLiveCategoryOrders = combinedLiveCategoryOrders.orEmpty(),
            combinedLiveCategoryOrdersSpecified = combinedM3uProfileDao != null && combinedM3uProfileMemberDao != null,
            epgTimeShifts = epgTimeShifts.distinct(),
            epgTimeShiftsSpecified = true,
            liveVariantSelections = liveVariantSelections.distinct(),
            liveVariantSelectionsSpecified = true,
            vodVariantSelections = vodVariantSelections.distinct(),
            vodVariantSelectionsSpecified = true,
            unresolvedReferences = unresolved.distinct(),
            channelPreferences = channelPreferences.distinct(),
            channelPreferencesSpecified = channelPreferenceDao != null,
            homeDefaultCategory = homeDefaultCategory,
            homeDefaultVirtualCategoryId = homeDefaultVirtualCategoryId,
            homeDefaultVirtualGroup = homeDefaultVirtualGroup,
            homeDefaultCategorySpecified = homeDefaultId != null && homeDefaultResolved,
            homeDefaultCombinedCategoryName = homeDefaultCombinedCategoryName,
            vodTrackPreferences = vodTrackPreferences,
            playbackQualityPreferences = playbackQualityPreferences.takeIf { playbackQualityPreferenceDao != null },
            combinedHiddenCategories = combinedHiddenCategories
        )
    }

    /** What is hidden on a combined source's screens is stored under its scope id, not under a provider. */
    private suspend fun buildCombinedHiddenCategoryBackups(
        referencesById: Map<Long, BackupProviderReference>,
        categoriesByProvider: Map<Long, List<com.streamvault.domain.model.Category>>
    ): List<PortableCombinedHiddenCategoriesBackup>? {
        val profileDao = combinedM3uProfileDao ?: return null
        val memberDao = combinedM3uProfileMemberDao ?: return null
        return profileDao.getAll().first().filter { it.id > 0L }.map { profile ->
            val members = memberDao.getForProfileSync(profile.id)
            val hidden = COMBINED_VOD_TYPES.flatMap { type ->
                val ids = (preferencesRepository.getHiddenCategoryIds(CombinedVodScope.scopeId(profile.id), type)
                    ?: flowOf(emptySet())).first()
                members.flatMap members@{ member ->
                    val reference = referencesById[member.providerId] ?: return@members emptyList()
                    categoriesByProvider[member.providerId].orEmpty()
                        .filter { it.type == type && CombinedVodScope.categoryId(member.providerId, it.id) in ids }
                        .map { PortableCategoryReference(reference, it.name, type, it.id) }
                }
            }
            PortableCombinedHiddenCategoriesBackup(profile.identityKey, profile.name, hidden)
        }
    }

    private suspend fun restoreCombinedHiddenCategories(
        saved: List<PortableCombinedHiddenCategoriesBackup>,
        resolvedProviders: Map<BackupProviderReference, Provider>,
        categories: Map<Long, List<com.streamvault.domain.model.Category>>,
        keepExisting: Boolean
    ): List<String> {
        val profiles = combinedM3uProfileDao?.getAll()?.first().orEmpty()
        val unresolved = mutableListOf<String>()
        saved.forEach { source ->
            // A "keep existing" restore may have merged into a source of the same name.
            val profile = profiles.singleOrNull { it.identityKey == source.profileIdentityKey }
                ?: profiles.singleOrNull { it.name.equals(source.profileName, ignoreCase = true) }
            if (profile == null) {
                if (source.hiddenCategories.isNotEmpty()) {
                    unresolved += "Combined source '${source.profileName}' was not found; its hidden categories were left out"
                }
                return@forEach
            }
            COMBINED_VOD_TYPES.forEach { type ->
                val requested = source.hiddenCategories.filter { it.type == type }
                val ids = requested.mapNotNull { reference ->
                    val provider = resolvedProviders[reference.provider]
                    val categoryId = provider?.let {
                        categories[it.id].orEmpty().resolvePortableCategoryId(reference, it.type == ProviderType.M3U)
                    }
                    if (categoryId == null) {
                        unresolved += reference.unresolvedLabel("Hidden ${type.name} category")
                        null
                    } else {
                        CombinedVodScope.categoryId(provider.id, categoryId)
                    }
                }.toSet()
                val scopeId = CombinedVodScope.scopeId(profile.id)
                if (keepExisting) {
                    preferencesRepository.addHiddenCategoryIds(scopeId, type, ids)
                } else if (ids.size == requested.size) {
                    preferencesRepository.setHiddenCategoryIds(scopeId, type, ids)
                }
            }
        }
        return unresolved
    }

    /**
     * v11 stores typed snapshots as the authoritative provider section. Keep the legacy
     * projection out of parsing/checksum verification, then materialize it only for the older
     * restore code that still expects the compatibility envelope.
     */
    private fun BackupData.withLegacyProviderProjection(): BackupData {
        val snapshots = providerSnapshots
        // Treat an explicitly empty legacy projection like an omitted one. This keeps v11's
        // typed section authoritative while still honoring non-empty v0-10 provider payloads.
        val projectedProviders = if (!providers.isNullOrEmpty()) {
            providers.orEmpty()
        } else if (snapshots != null) {
            snapshots.map { snapshot ->
                snapshot.configuration().toLegacyProvider(
                    snapshot.provider,
                    snapshot.accountRuntime ?: ProviderAccountRuntime()
                )
            }
        } else {
            return this
        }
        val hydratedProviders = projectedProviders.map { it.normalizeLegacyEpgSkip() }.map { provider ->
            val credentials = providerCredentials.orEmpty().firstOrNull { credential ->
                normalizeProviderServerUrl(credential.serverUrl) == normalizeProviderServerUrl(provider.serverUrl) &&
                    credential.username.trim() == provider.username.trim() &&
                    (credential.providerType == null || credential.providerType == provider.type) &&
                    (credential.stalkerMacAddress.isNullOrBlank() ||
                        credential.stalkerMacAddress.equals(provider.stalkerMacAddress, ignoreCase = true))
            }
            if (credentials == null || provider.password.isNotBlank()) {
                provider
            } else {
                provider.copy(password = credentials.password)
            }
        }
        return copy(providers = hydratedProviders)
    }

    // An explicitly empty section is intentional; an absent section was not exported.
    private fun BackupData.isStructurallyEmpty(): Boolean =
        preferences == null &&
            providers == null &&
            providerSnapshots == null &&
            providerCredentials == null &&
            sportsProviders == null &&
            sportsProviderCredentials == null &&
            favorites == null &&
            virtualGroups == null &&
            playbackHistory == null &&
            multiViewPresets == null &&
            portableMultiViewPresets == null &&
            protectedCategories == null &&
            scheduledRecordings == null &&
            portableProviderPreferences == null &&
            recordingStorage == null &&
            epgSources == null &&
            providerEpgAssignments == null &&
            manualEpgMappings == null &&
            m3uClassificationOverrides == null &&
            m3uClassificationRules == null &&
            programReminders == null &&
            combinedM3uProfiles == null &&
            activeLiveSource == null &&
            portableFavorites == null &&
            portableCustomGroups == null &&
            portablePlaybackHistory == null &&
            portableProtectedContent == null &&
            portableSearchHistory == null &&
            portableHiddenContent == null
            && portableContentPreferences == null
            && portableVariantChoices == null
            && portableManualEpgMappings == null
            && portableMultiViewPresetsV14 == null
            && stremioAddons == null
            && stremioPlaybackHistory == null

    private suspend fun capturePreferenceSnapshot(providerEntities: List<ProviderEntity>): Map<String, String> {
        val parentalPinBackup = preferencesRepository.exportParentalPinBackup()
        return buildMap {
            putAll(automaticSyncPreferenceBackup(providerEntities))
            put("parentalControlLevel", preferencesRepository.parentalControlLevel.first().toString())
            put("parentalPinHash", parentalPinBackup?.hash.orEmpty())
            put("parentalPinSalt", parentalPinBackup?.saltBase64.orEmpty())
            put("appLanguage", preferencesRepository.appLanguage.first())
            put("appTimeFormat", preferencesRepository.appTimeFormat.first().storageValue)
            put("appTheme", preferencesRepository.appTheme.first().storageValue)
            put("appTextSize", preferencesRepository.appTextSize.first().toStorage())
            put("appLandingDestination", preferencesRepository.appLandingDestination.first().storageValue)
            put("dontAskProviderSetupAgain", preferencesRepository.dontAskProviderSetupAgain.first().toString())
            put("appTopLevelDestinations", preferencesRepository.appTopLevelDestinations.first().joinToString(",") { it.storageValue })
            putAll(sportsSourcePreferenceBackup())
            privateDnsResolver?.let { putAll(it.backupValues()) }
            put("appHomeDashboardShelves", preferencesRepository.appHomeDashboardShelves.first().joinToString(",") { it.storageValue })
            put("remoteShortcutPreferences", gson.toJson(preferencesRepository.remoteShortcutPreferences.first()))
            put("liveTvCategoryFilters", preferencesRepository.liveTvCategoryFilters.first().joinToString("\n"))
            put("liveTvQuickFilterVisibility", preferencesRepository.liveTvQuickFilterVisibility.first() ?: "always")
            put("liveTvChannelMode", preferencesRepository.liveTvChannelMode.first().orEmpty())
            put("liveTvAutoHideCategories", preferencesRepository.liveTvAutoHideCategories.first().toString())
            put("showLiveSourceSwitcher", preferencesRepository.showLiveSourceSwitcher.first().toString())
            put("showFavoritesCategory", preferencesRepository.showFavoritesCategory.first().toString())
            put("showAllChannelsCategory", preferencesRepository.showAllChannelsCategory.first().toString())
            put("showRecentChannelsCategory", preferencesRepository.showRecentChannelsCategory.first().toString())
            put("hideDecorativeLiveRows", preferencesRepository.hideDecorativeLiveRows.first().toString())
            put("streamCheckColors", preferencesRepository.streamCheckColors.first().toString())
            put("defaultLiveChannelOrder", preferencesRepository.defaultLiveChannelOrder.first().name)
            put("liveChannelNumberingMode", preferencesRepository.liveChannelNumberingMode.first().name)
            put("liveChannelGroupingMode", preferencesRepository.liveChannelGroupingMode.first().name)
            put("groupedChannelLabelMode", preferencesRepository.groupedChannelLabelMode.first().name)
            put("liveVariantPreferenceMode", preferencesRepository.liveVariantPreferenceMode.first().name)
            put("vodViewMode", preferencesRepository.vodViewMode.first().orEmpty())
            put("movieFeaturedMode", preferencesRepository.movieFeaturedMode.first().orEmpty())
            put("seriesFeaturedMode", preferencesRepository.seriesFeaturedMode.first().orEmpty())
            put("vodTypeBadgeAsIcon", preferencesRepository.vodTypeBadgeAsIcon.first().toString())
            put("vodInfiniteScroll", preferencesRepository.vodInfiniteScroll.first().toString())
            put("vodPortalSearch", preferencesRepository.vodPortalSearch.first().toString())
            put("showTraktTrendingMovies", preferencesRepository.showTraktTrendingMovies.first().toString())
            put("showTraktPopularMovies", preferencesRepository.showTraktPopularMovies.first().toString())
            put("showTraktTrendingSeries", preferencesRepository.showTraktTrendingSeries.first().toString())
            put("showTraktPopularSeries", preferencesRepository.showTraktPopularSeries.first().toString())
            put("traktScrobblingEnabled", preferencesRepository.scrobblingEnabled.first().toString())
            put("traktHistorySyncEnabled", preferencesRepository.historySyncEnabled.first().toString())
            put("traktRemoveUnmarkedEnabled", preferencesRepository.removeUnmarkedEnabled.first().toString())
            put("vodDuplicateHandlingMode", preferencesRepository.vodDuplicateHandlingMode.first().storageValue)
            put("vodVariantPreferenceMode", preferencesRepository.vodVariantPreferenceMode.first().storageValue)
            put("playerMediaSessionEnabled", preferencesRepository.playerMediaSessionEnabled.first().toString())
            put("playerBackButtonVisibility", preferencesRepository.playerBackButtonVisibility.first().storageValue)
            put("playerConfirmClosePlayback", preferencesRepository.playerConfirmClosePlayback.first().toString())
            put("showCloseButton", preferencesRepository.showCloseButton.first().toString())
            put("searchIncludeGuide", preferencesRepository.searchIncludeGuide.first().toString())
            put("searchGuideUpcoming", preferencesRepository.searchGuideUpcoming.first().toString())
            put("playerFastRetryOnTransientFailures", preferencesRepository.playerFastRetryOnTransientFailures.first().toString())
            put("playerAudioDecoderMode", preferencesRepository.playerAudioDecoderMode.first().name)
            put("playerVideoDecoderMode", preferencesRepository.playerVideoDecoderMode.first().name)
            put("playerPlaybackBufferMode", preferencesRepository.playerPlaybackBufferMode.first().name)
            put("playerAudioOutputPreference", preferencesRepository.playerAudioOutputPreference.first().name)
            put("playerForceStereoAudio", preferencesRepository.playerForceStereoAudio.first().toString())
            put("castAudioConversionPreference", preferencesRepository.castAudioConversionPreference.first().name)
            put("castOpenBehavior", preferencesRepository.castOpenBehavior.first().name)
            put("playerCompatibilityMemoryEnabled", preferencesRepository.playerCompatibilityMemoryEnabled.first().toString())
            put("playerSurfaceMode", preferencesRepository.playerSurfaceMode.first().name)
            put("playerLiveStreamFormatMode", preferencesRepository.playerLiveStreamFormatMode.first().name)
            put("playerVodHttpProtocolMode", preferencesRepository.playerVodHttpProtocolMode.first().name)
            put("playerPlaybackSpeed", preferencesRepository.playerPlaybackSpeed.first().toString())
            put("playerExternalPlaybackMode", preferencesRepository.playerExternalPlaybackMode.first().storageValue)
            put("playerAudioVideoSyncEnabled", preferencesRepository.playerAudioVideoSyncEnabled.first().toString())
            put("playerAudioVideoOffsetMs", preferencesRepository.playerAudioVideoOffsetMs.first().toString())
            put("playerMuted", preferencesRepository.playerMuted.first().toString())
            put("multiViewPerformanceMode", preferencesRepository.multiViewPerformanceMode.first().orEmpty())
            put("multiViewCenterTwoSlotLayout", preferencesRepository.multiViewCenterTwoSlotLayout.first().toString())
            put("multiViewRespectProviderConnectionLimit", preferencesRepository.multiViewRespectProviderConnectionLimit.first().toString())
            put("preferredAudioLanguage", preferencesRepository.preferredAudioLanguage.first() ?: "auto")
            put(
                "playerVodTrackPreferences",
                gson.toJson(
                    (preferencesRepository.globalVodTrackPreferences ?: flowOf(null)).first()
                        ?: VodTrackPreferences()
                )
            )
            put("playerSubtitleTextScale", preferencesRepository.playerSubtitleTextScale.first().toString())
            put("playerSubtitleTextColor", preferencesRepository.playerSubtitleTextColor.first().toString())
            put("playerSubtitleBackgroundColor", preferencesRepository.playerSubtitleBackgroundColor.first().toString())
            put("pinnedSubtitleLanguages", preferencesRepository.pinnedSubtitleLanguages.first().joinToString("\n"))
            put("playerLiveTranslationEnabled", preferencesRepository.playerLiveTranslationEnabled.first().toString())
            put("playerLiveTranslationEndpoint", preferencesRepository.playerLiveTranslationEndpoint.first())
            put("m3uCatchUpQueryFormat", preferencesRepository.m3uCatchUpQueryFormat.first())
            put("playerControlsTimeoutSeconds", preferencesRepository.playerControlsTimeoutSeconds.first().toString())
            put("playerLiveOverlayTimeoutSeconds", preferencesRepository.playerLiveOverlayTimeoutSeconds.first().toString())
            put("playerLiveClockEnabled", preferencesRepository.playerLiveClockEnabled.first().toString())
            put("playerMovieClockEnabled", preferencesRepository.playerMovieClockEnabled.first().toString())
            put("playerSeriesClockEnabled", preferencesRepository.playerSeriesClockEnabled.first().toString())
            put("playerLiveClockPosition", preferencesRepository.playerLiveClockPosition.first().storageValue)
            put("playerLiveClockSize", preferencesRepository.playerLiveClockSize.first().storageValue)
            put("playerLiveClockFont", preferencesRepository.playerLiveClockFont.first().storageValue)
            put("playerNoticeTimeoutSeconds", preferencesRepository.playerNoticeTimeoutSeconds.first().toString())
            put("playerDiagnosticsTimeoutSeconds", preferencesRepository.playerDiagnosticsTimeoutSeconds.first().toString())
            put("playerWifiMaxVideoHeight", (preferencesRepository.playerWifiMaxVideoHeight.first() ?: 0).toString())
            put("playerEthernetMaxVideoHeight", (preferencesRepository.playerEthernetMaxVideoHeight.first() ?: 0).toString())
            put("playbackQualityPreferences", gson.toJson(preferencesRepository.playbackQualityPreferences.first()))
            put("playerTimeshiftEnabled", preferencesRepository.playerTimeshiftEnabled.first().toString())
            put("playerTimeshiftDepthMinutes", preferencesRepository.playerTimeshiftDepthMinutes.first().toString())
            put("playerTimeshiftBackend", preferencesRepository.playerTimeshiftBackend.first().name)
            put("defaultStopPlaybackTimerMinutes", preferencesRepository.defaultStopPlaybackTimerMinutes.first().toString())
            put("defaultIdleStandbyTimerMinutes", preferencesRepository.defaultIdleStandbyTimerMinutes.first().toString())
            put("playerRefreshRateMatchingEnabled", preferencesRepository.playerRefreshRateMatchingEnabled.first().toString())
            put("preventStandbyDuringPlayback", preferencesRepository.preventStandbyDuringPlayback.first().toString())
            put("zapAutoRevert", preferencesRepository.zapAutoRevert.first().toString())
            putAll(LiveRemoteLayoutBackupCodec.encode(preferencesRepository.liveRemoteLayout.first()))
            put("autoPlayNextEpisode", preferencesRepository.autoPlayNextEpisode.first().toString())
            put("autoCheckAppUpdates", preferencesRepository.autoCheckAppUpdates.first().toString())
            put("autoDownloadAppUpdates", preferencesRepository.autoDownloadAppUpdates.first().toString())
            put("recordingWifiOnly", preferencesRepository.recordingWifiOnly.first().toString())
            put("pauseDownloadsDuringPlayback", preferencesRepository.pauseDownloadsDuringPlayback.first().toString())
            put("phoneRotateOnPlaybackStart", preferencesRepository.phoneRotateOnPlaybackStart.first().toString())
            put("continuePlaybackInBackground", preferencesRepository.continuePlaybackInBackground.first().toString())
            put("phonePlayerLevelGestures", preferencesRepository.phonePlayerLevelGestures.first().toString())
            put("phoneDoubleTapSeekSeconds", preferencesRepository.phoneDoubleTapSeekSeconds.first().toString())
            put("recordingPaddingBeforeMinutes", preferencesRepository.recordingPaddingBeforeMinutes.first().toString())
            put("recordingPaddingAfterMinutes", preferencesRepository.recordingPaddingAfterMinutes.first().toString())
            put("isIncognitoMode", preferencesRepository.isIncognitoMode.first().toString())
            put("hideStremioAddons", preferencesRepository.hideStremioAddons.first().toString())
            put("tvHomeRecommendations", preferencesRepository.tvHomeRecommendations.first().toString())
            put("useXtreamTextClassification", preferencesRepository.useXtreamTextClassification.first().toString())
            put("xtreamBase64TextCompatibility", preferencesRepository.xtreamBase64TextCompatibility.first().toString())
            put("guideDensity", preferencesRepository.guideDensity.first() ?: "")
            put("guideChannelMode", preferencesRepository.guideChannelMode.first() ?: "")
            put("guideDefaultCategoryId", (preferencesRepository.guideDefaultCategoryId.first() ?: 0L).toString())
            put("guideFavoritesOnly", preferencesRepository.guideFavoritesOnly.first().toString())
            put("guideScheduledOnly", preferencesRepository.guideScheduledOnly.first().toString())
            put("guideAnchorTime", (preferencesRepository.guideAnchorTime.first() ?: 0L).toString())
            put("lastActiveProviderId", (preferencesRepository.lastActiveProviderId.first() ?: -1L).toString())
            put("promotedLiveGroupIds", preferencesRepository.promotedLiveGroupIds.first().sorted().joinToString(","))
            put(RESTORE_SNAPSHOT_PRESET_1, preferencesRepository.getMultiViewPreset(0).first().joinToString(","))
            put(RESTORE_SNAPSHOT_PRESET_2, preferencesRepository.getMultiViewPreset(1).first().joinToString(","))
            put(RESTORE_SNAPSHOT_PRESET_3, preferencesRepository.getMultiViewPreset(2).first().joinToString(","))
            channelPreferenceDao?.getAllSync()?.let { preferences ->
                put(RESTORE_SNAPSHOT_CHANNEL_PREFERENCES, gson.toJson(preferences, CHANNEL_PREFERENCE_ENTITY_LIST_TYPE))
            }
            playbackQualityPreferenceDao?.getAllSync()?.let { preferences ->
                put(
                    RESTORE_SNAPSHOT_PLAYBACK_QUALITY_PREFERENCES,
                    gson.toJson(preferences, PLAYBACK_QUALITY_PREFERENCE_ENTITY_LIST_TYPE)
                )
            }
            combinedM3uProfileDao?.getAll()?.first().orEmpty().filter { it.id > 0L }.forEach { profile ->
                val scopeId = CombinedVodScope.scopeId(profile.id)
                COMBINED_VOD_TYPES.forEach { type ->
                    put(
                        "hiddenCategories_${scopeId}_${type.name}",
                        (preferencesRepository.getHiddenCategoryIds(scopeId, type) ?: flowOf(emptySet()))
                            .first().sorted().joinToString(",")
                    )
                }
            }
            providerEntities.forEach { provider ->
                put(
                    "hiddenChannels_${provider.id}",
                    preferencesRepository.getHiddenChannelIds(provider.id).first().sorted().joinToString(",")
                )
                ContentType.entries.forEach { type ->
                    put(
                        "hiddenCategories_${provider.id}_${type.name}",
                        preferencesRepository.getHiddenCategoryIds(provider.id, type).first().sorted().joinToString(",")
                    )
                    put(
                        "pinnedCategories_${provider.id}_${type.name}",
                        (preferencesRepository.getPinnedCategoryIds(provider.id, type) ?: flowOf(emptySet()))
                            .first().sorted().joinToString(",")
                    )
                    put(
                        "categorySortMode_${provider.id}_${type.name}",
                        (preferencesRepository.getCategorySortMode(provider.id, type)
                            ?: flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT)).first().name
                    )
                }
                put(
                    "epgTimeShift_${provider.id}",
                    preferencesRepository.epgTimeShiftMinutes(provider.id).first().toString()
                )
                preferencesRepository.getEpgTimezoneId(provider.id)?.let { zone ->
                    put("epgTimezone_${provider.id}", zone)
                }
                put(
                    "liveVariantSelections_${provider.id}",
                    (preferencesRepository.liveVariantSelections ?: flowOf(emptyMap()))
                        .first()
                        .filterKeys { it.substringBefore('|').toLongOrNull() == provider.id }
                        .entries
                        .joinToString("\n") { (key, rawItemId) -> "${key.substringAfter('|')}=$rawItemId" }
                )
                put(
                    "vodVariantSelections_${provider.id}",
                    (preferencesRepository.vodVariantSelections ?: flowOf(emptyMap()))
                        .first()
                        .filterKeys { it.substringBefore('|').toLongOrNull() == provider.id }
                        .entries
                        .joinToString("\n") { (key, rawItemId) -> "${key.substringAfter('|')}=$rawItemId" }
                )
            }
        }.also { snapshot ->
            PreferenceBackupRegistry.requirePortableCodecs(
                snapshot.keys.filterNot { it.startsWith("__restore_snapshot_") }.toSet()
            )
        }
    }

    private suspend fun sportsSourcePreferenceBackup(): Map<String, String> {
        val events = preferencesRepository.eventSourcePreference.first()
        val scores = preferencesRepository.scoreSourcePreference.first()
        val standings = preferencesRepository.standingsSourcePreference.first()
        val metadata = preferencesRepository.metadataSourcePreference.first()
        return mapOf(
            "sportsEventSourceMode" to events.mode.name,
            "sportsEventSourceInstanceId" to events.providerInstanceId.orEmpty(),
            "sportsScoreSourceMode" to scores.mode.name,
            "sportsScoreSourceInstanceId" to scores.providerInstanceId.orEmpty(),
            "sportsStandingsSourceMode" to standings.mode.name,
            "sportsStandingsSourceInstanceId" to standings.providerInstanceId.orEmpty(),
            "sportsMetadataSourceMode" to metadata.mode.name,
            "sportsMetadataSourceInstanceId" to metadata.providerInstanceId.orEmpty(),
            "sportsExcludedSports" to gson.toJson(preferencesRepository.getExcludedSports().first().sorted()),
            "sportsExcludedLeagues" to gson.toJson(preferencesRepository.getExcludedSportsLeagues().first().sorted())
        )
    }

    private suspend fun restoreCheckpointPreferenceSnapshot(snapshot: Map<String, String>) {
        // Rolling back to the device's own earlier state is never a weakening by a foreign backup.
        restorePreferences(snapshot, parentalVerified = true)
        clearCheckpointUnsetPreferences(snapshot)
        snapshot[RESTORE_SNAPSHOT_CHANNEL_PREFERENCES]?.let { encoded ->
            restoreChannelPreferenceSnapshot(encoded)
        }
        snapshot[RESTORE_SNAPSHOT_PLAYBACK_QUALITY_PREFERENCES]?.let { encoded ->
            restorePlaybackQualityPreferenceSnapshot(encoded)
        }
        snapshot["lastActiveProviderId"]?.toLongOrNull()?.let {
            preferencesRepository.setLastActiveProviderId(it)
        }
        restoreCheckpointMultiViewPresets(snapshot)
    }

    /**
     * capturePreferenceSnapshot stores these nullable preferences as "" when they were unset.
     * restorePreferences skips blank values (correct for imports), so on rollback the value the
     * failed import wrote would otherwise survive. Return each one to unset here.
     */
    private suspend fun clearCheckpointUnsetPreferences(snapshot: Map<String, String>) {
        fun wasUnset(key: String) = snapshot.containsKey(key) && snapshot[key].isNullOrBlank()
        if (wasUnset("liveTvChannelMode")) preferencesRepository.clearLiveTvChannelMode()
        if (wasUnset("vodViewMode")) preferencesRepository.clearVodViewMode()
        if (wasUnset("movieFeaturedMode")) preferencesRepository.clearVodFeaturedMode(series = false)
        if (wasUnset("seriesFeaturedMode")) preferencesRepository.clearVodFeaturedMode(series = true)
        if (wasUnset("multiViewPerformanceMode")) preferencesRepository.clearMultiViewPerformanceMode()
        if (wasUnset("guideDensity")) preferencesRepository.clearGuideDensity()
        if (wasUnset("guideChannelMode")) preferencesRepository.clearGuideChannelMode()
    }

    private suspend fun restoreChannelPreferenceSnapshot(encoded: String) {
        val dao = channelPreferenceDao ?: return
        val preferences = gson.fromJson<List<ChannelPreferenceEntity>>(
            encoded,
            CHANNEL_PREFERENCE_ENTITY_LIST_TYPE
        ).orEmpty()
        dao.deleteAll()
        preferences.forEach { preference ->
            // Checkpoints captured before schema v95 have no provider_id (Gson leaves it 0).
            val providerId = preference.providerId.takeIf { it > 0L }
                ?: dao.getChannelProviderId(preference.channelId)
                ?: return@forEach
            dao.upsert(preference.copy(providerId = providerId))
        }
    }

    private suspend fun restorePlaybackQualityPreferenceSnapshot(encoded: String) {
        val dao = playbackQualityPreferenceDao ?: return
        val preferences = gson.fromJson<List<PlaybackQualityPreferenceEntity>>(
            encoded,
            PLAYBACK_QUALITY_PREFERENCE_ENTITY_LIST_TYPE
        ).orEmpty()
        dao.deleteAll()
        preferences.forEach { dao.upsert(it) }
    }

    private suspend fun restoreCheckpointMultiViewPresets(snapshot: Map<String, String>) {
        preferencesRepository.setMultiViewPreset(
            0,
            snapshot[RESTORE_SNAPSHOT_PRESET_1].orEmpty().split(",").mapNotNull(String::toLongOrNull)
        )
        preferencesRepository.setMultiViewPreset(
            1,
            snapshot[RESTORE_SNAPSHOT_PRESET_2].orEmpty().split(",").mapNotNull(String::toLongOrNull)
        )
        preferencesRepository.setMultiViewPreset(
            2,
            snapshot[RESTORE_SNAPSHOT_PRESET_3].orEmpty().split(",").mapNotNull(String::toLongOrNull)
        )
    }

    private suspend fun restorePortableMultiViewPresets(
        presets: Map<String, List<PortableChannelReference>>,
        storedProviders: List<Provider>,
        keepExisting: Boolean
    ): List<String> {
        val unresolved = mutableListOf<String>()
        listOf("preset_1", "preset_2", "preset_3").forEachIndexed { index, presetName ->
            val presetUnresolved = mutableListOf<String>()
            val channelIds = presets[presetName].orEmpty().mapNotNull { reference ->
                val provider = storedProviders.findUnambiguousPortableProvider(reference.provider)
                if (provider == null) {
                    presetUnresolved += reference.unresolvedLabel("Split-screen channel provider")
                    return@mapNotNull null
                }
                channelDao.getByProviderSync(provider.id)
                    .resolvePortableChannel(reference)
                    ?.id
                    ?: run {
                        presetUnresolved += reference.unresolvedLabel("Split-screen channel")
                        null
                    }
            }
            if (presetUnresolved.isEmpty()) {
                restoreMultiViewPreset(index, channelIds, keepExisting)
            } else {
                unresolved += presetUnresolved
            }
        }
        return unresolved.distinct()
    }

    /** "Keep existing" only fills a preset this device has not set up. */
    private suspend fun restoreMultiViewPreset(index: Int, channelIds: List<Long>, keepExisting: Boolean) {
        if (keepExisting &&
            (channelIds.isEmpty() || preferencesRepository.getMultiViewPreset(index).first().isNotEmpty())
        ) return
        preferencesRepository.setMultiViewPreset(index, channelIds)
    }

    /** Legacy profile IDs were local row IDs; never resolve them directly on another device. */
    internal suspend fun remapLegacyCombinedOrderReferences(
        backup: BackupData,
        portable: PortableProviderPreferencesBackup,
        storedProviders: List<Provider>
    ): PortableProviderPreferencesBackup {
        val legacy = Regex("legacy-combined-[0-9]+")
        if (portable.combinedLiveChannelOrders.none { it.profileIdentityKey.matches(legacy) } &&
            portable.combinedLiveCategoryOrders.none { it.profileIdentityKey.matches(legacy) }) return portable
        val sourceProfiles = backup.combinedM3uProfiles.orEmpty().filter { it.identityKey?.matches(legacy) == true }
            .groupBy { it.identityKey }
        val localProfiles = combinedM3uProfileDao?.getAll()?.first().orEmpty()
        val localMembers = combinedM3uProfileMemberDao
        val providersById = storedProviders.associateBy { it.id }
        val mapped = mutableMapOf<String, String>()
        if (localMembers != null) for ((key, candidates) in sourceProfiles) {
            val source = candidates.singleOrNull() ?: continue
            val sourceMembers = source.members.sortedBy { it.priority }.map { it.provider }
            if (sourceMembers.isEmpty()) continue
            val matching = mutableListOf<com.streamvault.data.local.entity.CombinedM3uProfileEntity>()
            for (local in localProfiles.filter { it.name.equals(source.name, true) }) {
                val localReferences = localMembers.getForProfileSync(local.id).sortedBy { it.priority }
                    .mapNotNull { providersById[it.providerId]?.toBackupProviderReference() }
                if (localReferences == sourceMembers && !local.identityKey.matches(legacy)) matching += local
            }
            matching.singleOrNull()?.let { mapped[checkNotNull(key)] = it.identityKey }
        }
        fun resolve(key: String): String {
            if (!key.matches(legacy)) return key
            return mapped[key] ?: "unresolved-legacy:$key"
        }
        return portable.copy(
            combinedLiveChannelOrders = portable.combinedLiveChannelOrders.map { it.copy(profileIdentityKey = resolve(it.profileIdentityKey)) },
            combinedLiveCategoryOrders = portable.combinedLiveCategoryOrders.map { it.copy(profileIdentityKey = resolve(it.profileIdentityKey)) }
        )
    }

    private suspend fun restorePortableProviderPreferences(
        portable: PortableProviderPreferencesBackup,
        storedProviders: List<Provider>,
        writeHiddenLists: Boolean,
        keepExisting: Boolean
    ): List<String> {
        // Backups written by older releases may contain this known false-positive warning.
        // It describes a missing active-provider sentinel, not a broken provider reference.
        val unresolved = portable.unresolvedReferences
            .filterNot { it == LEGACY_NO_ACTIVE_PROVIDER_WARNING }
            .toMutableList()
        val channels = channelDao
        fun resolveProvider(reference: BackupProviderReference) =
            storedProviders.findUnambiguousPortableProvider(reference)
        val referencedProviders = buildSet {
            addAll(portable.providers)
            portable.activeProvider?.let(::add)
            portable.guideDefaultCategory?.provider?.let(::add)
            portable.guideDefaultVirtualGroup?.provider?.let(::add)
            portable.homeDefaultCategory?.provider?.let(::add)
            portable.homeDefaultVirtualGroup?.provider?.let(::add)
            portable.promotedLiveGroups.forEach { add(it.provider) }
            portable.hiddenChannels.forEach { add(it.provider) }
            portable.hiddenCategories.forEach { add(it.provider) }
            portable.pinnedCategories.forEach { add(it.provider) }
            portable.categorySortModes.forEach { add(it.provider) }
            portable.providerLiveCategoryOrders.orEmpty().forEach { add(it.provider) }
            portable.liveChannelOrders.forEach { order ->
                add(order.provider)
                order.group?.provider?.let(::add)
                order.manualChannels.forEach { add(it.provider) }
            }
            portable.combinedLiveChannelOrders.forEach { order ->
                order.categoryProvider?.let(::add)
                order.manualChannels.forEach { add(it.provider) }
            }
            portable.epgTimeShifts.forEach { add(it.provider) }
            portable.liveVariantSelections.forEach { add(it.provider) }
            portable.vodVariantSelections.forEach { add(it.provider) }
            portable.channelPreferences.forEach { add(it.channel.provider) }
            portable.playbackQualityPreferences.orEmpty().forEach { add(it.provider) }
            portable.combinedHiddenCategories.orEmpty().forEach { source ->
                source.hiddenCategories.forEach { add(it.provider) }
            }
        }
        val resolvedProviders = referencedProviders.mapNotNull { reference ->
            resolveProvider(reference)?.let { reference to it }
                ?: run { unresolved += reference.unresolvedLabel("Provider"); null }
        }.toMap()
        val categories = resolvedProviders.values.associate { provider ->
            provider.id to categoryRepository.getCategories(provider.id).first()
        }
        if (portable.combinedLiveCategoryOrdersSpecified) {
            val profileDao = combinedM3uProfileDao
            val memberDao = combinedM3uProfileMemberDao
            if (profileDao == null || memberDao == null) {
                unresolved += context.getString(R.string.backup_live_order_restore_issue)
            } else {
                val profilesByIdentity = profileDao.getAll().first().groupBy { it.identityKey }
                val storedProvidersById = storedProviders.associateBy { it.id }
                val seenProfiles = hashSetOf<String>()
                portable.combinedLiveCategoryOrders.forEach { saved ->
                    val keys = saved.normalCategoryKeys + saved.pinnedOrderCategoryKeys + saved.pinnedCategoryKeys
                    val validKeys = keys.all { key ->
                        key.isNotBlank() && CombinedCategoryIdentity.keyForName(key) == key
                    } && saved.normalCategoryKeys.distinct().size == saved.normalCategoryKeys.size &&
                        saved.pinnedOrderCategoryKeys.distinct().size == saved.pinnedOrderCategoryKeys.size &&
                        saved.pinnedCategoryKeys.distinct().size == saved.pinnedCategoryKeys.size
                    val mode = com.streamvault.domain.model.CategorySortMode.entries
                        .firstOrNull { it.name == saved.sortMode }
                    if (saved.profileIdentityKey.isBlank() || !seenProfiles.add(saved.profileIdentityKey) ||
                        !validKeys || mode == null
                    ) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        return@forEach
                    }
                    val profile = profilesByIdentity[saved.profileIdentityKey]?.singleOrNull()
                    if (profile == null) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        return@forEach
                    }
                    val categoryNames = memberDao.getForProfileSync(profile.id)
                        .filter { it.enabled }
                        .flatMap { member ->
                            val provider = storedProvidersById[member.providerId]
                            if (provider == null) emptyList() else categoryRepository.getCategories(provider.id).first()
                                .filter { it.type == ContentType.LIVE && !it.isVirtual }
                                .map { category ->
                                    // Split profiles key categories by "<provider> > <category>"; merged by raw name.
                                    (provider.id to category.id) to CombinedCategoryIdentity.effectiveName(
                                        mergeLiveCategories = profile.mergeLiveCategories,
                                        providerName = provider.name,
                                        categoryName = category.name
                                    )
                                }
                        }
                        .toMap()
                    val splitIds = if (profile.mergeLiveCategories) {
                        emptyMap()
                    } else CombinedCategoryIdentity.splitIds(categoryNames)
                    // A saved key stands for every category of that name, so all of them get its place and pin.
                    val currentIdsByKey = categoryNames.entries
                        .map { (source, name) ->
                            val key = CombinedCategoryIdentity.keyForName(name)
                            key to (splitIds[source] ?: CombinedCategoryIdentity.idForKey(key))
                        }
                        .filter { (key, _) -> key.isNotBlank() }
                        .groupBy({ it.first }, { it.second })
                        .mapValues { it.value.distinct() }
                    val currentCategoryIds = currentIdsByKey.values.flatten()
                    // A key saved by 1.2.8 for a multi-group M3U title ("sports;hd", or "<provider> > sports;hd"
                    // in a split profile) follows the primary group in 1.2.9, unless the exact key still exists.
                    fun resolveSavedKey(key: String): List<Long>? = currentIdsByKey[key]
                        ?: legacyM3uPrimaryGroupName(key)?.let { currentIdsByKey[CombinedCategoryIdentity.keyForName(it)] }
                    if (currentIdsByKey.isNotEmpty() && keys.isNotEmpty() && keys.none { resolveSavedKey(it) != null }) {
                        // Local categories exist but none match the saved keys: they came from the other
                        // category-naming mode (e.g. the local profile kept its own merge setting). Keep the
                        // profile's current order and pins. With no categories yet (fresh device before the
                        // first sync) the sort mode is still saved, as before.
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        return@forEach
                    }
                    fun resolveSavedKeys(saved: List<String>): List<Long> = saved.flatMap { resolveSavedKey(it).orEmpty() }
                    val pins = resolveSavedKeys(saved.pinnedCategoryKeys).toSet()
                    val normalIds = (resolveSavedKeys(saved.normalCategoryKeys) + currentCategoryIds).distinct()
                    val pinnedIds = (resolveSavedKeys(saved.pinnedOrderCategoryKeys) + pins).distinct()
                    val identity = profile.identityKey
                    val current = preferencesRepository.getCombinedLiveCategoryOrder(identity).first()
                    val requested = com.streamvault.domain.model.LiveCategoryOrder(
                        sortMode = mode,
                        normalIds = normalIds,
                        pinnedIds = pinnedIds,
                        personalIds = emptyList(),
                        pinnedCategoryIds = pins
                    )
                    when (preferencesRepository.saveCombinedLiveCategoryOrder(identity, current.revision, requested)) {
                        is com.streamvault.domain.model.SaveLiveCategoryOrderResult.Saved -> Unit
                        is com.streamvault.domain.model.SaveLiveCategoryOrderResult.Conflict ->
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                    }
                }
            }
        }
        if (portable.liveChannelOrdersSpecified) {
            val orderRepository = liveChannelOrderRepository
            if (orderRepository == null) {
                unresolved += context.getString(R.string.backup_live_order_restore_issue)
            } else {
                resolvedProviders.forEach { (providerReference, provider) ->
                    val rawCategories = categoryDao?.getByProviderAndTypeSync(provider.id, ContentType.LIVE.name).orEmpty()
                    val liveCategories = if (categoryDao != null) {
                        rawCategories.map { it.toDomain() }
                    } else {
                        categories[provider.id].orEmpty().filter { it.type == ContentType.LIVE && !it.isVirtual }
                    }
                    val providerChannels = channels.getByProviderSync(provider.id).map { it.toDomain() }
                    // Channels listed under a category as a secondary M3U group belong to its order scope too.
                    val secondaryMembers = channels.getSecondaryMembershipsSync(provider.id)
                        .groupBy({ it.categoryId }, { it.channelId })
                        .mapValues { it.value.toSet() }
                    val sourceOrders = portable.liveChannelOrders.filter {
                        it.provider == providerReference && !it.isFavorites && it.group == null
                    }

                    suspend fun restoreOrder(
                        category: com.streamvault.domain.model.Category,
                        categoryReference: PortableCategoryReference?,
                        scopeOverride: LiveChannelOrderScope? = null,
                        isFavorites: Boolean = false,
                        groupReference: PortableVirtualGroupReference? = null,
                        completeRowsOverride: List<com.streamvault.domain.model.Channel>? = null,
                        candidateOrders: List<PortableLiveChannelOrderBackup> = sourceOrders
                    ) {
                        val scope = scopeOverride ?: liveChannelOrderScope(provider, category)
                        val matching = candidateOrders.filter { saved ->
                            val savedCategory = saved.category
                            when {
                                groupReference != null -> savedCategory == null && saved.group?.let { backupGroup ->
                                    backupGroup.provider == groupReference.provider &&
                                        backupGroup.contentType == groupReference.contentType &&
                                        if (!backupGroup.identityKey.isNullOrBlank() && !groupReference.identityKey.isNullOrBlank()) {
                                            backupGroup.identityKey == groupReference.identityKey
                                        } else backupGroup.name.equals(groupReference.name, ignoreCase = true)
                                } == true
                                isFavorites -> savedCategory == null && saved.isFavorites && saved.group == null
                                categoryReference == null -> savedCategory == null && !saved.isFavorites && saved.group == null
                                savedCategory == null -> false
                                saved.isFavorites || saved.group != null -> false
                                savedCategory.provider != providerReference -> false
                                savedCategory.type != ContentType.LIVE -> false
                                else -> savedCategory.remoteCategoryId == categoryReference.remoteCategoryId
                            }
                        }
                        if (matching.size > 1) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                            return
                        }
                        val saved = matching.singleOrNull()
                        val mode = saved?.mode?.let { name -> LiveChannelOrderMode.entries.firstOrNull { it.name == name } }
                        if (saved != null && mode == null) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        }
                        val restoredMode = mode ?: LiveChannelOrderMode.USE_DEFAULT
                        val identityRows = saved?.manualChannels.orEmpty().mapNotNull { identity ->
                            if (identity.provider != providerReference) {
                                unresolved += context.getString(R.string.backup_live_order_restore_issue)
                                return@mapNotNull null
                            }
                            providerChannels.singleOrNull { it.streamId == identity.streamId }
                                ?: run {
                                    unresolved += context.getString(R.string.backup_live_order_restore_issue)
                                    null
                                }
                        }
                        val proposedKeys = identityRows.map { "stream:${it.streamId}" }
                        if (proposedKeys.distinct().size != proposedKeys.size) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                            return
                        }
                        val completeRows = completeRowsOverride ?: if (categoryReference == null) providerChannels else {
                            providerChannels.filter {
                                it.categoryId == category.id || it.id in secondaryMembers[category.id].orEmpty()
                            }
                        }
                        val completeKeys = completeRows.asSequence()
                            .mapNotNull { it.streamId.takeIf { streamId -> streamId != 0L }?.let { streamId -> "stream:$streamId" } }
                            .distinct()
                            .toList()
                        val baseOrder = if (restoredMode == LiveChannelOrderMode.MANUAL || proposedKeys.isNotEmpty()) {
                            LiveChannelOrder(restoredMode, proposedKeys).reconcile(completeKeys)
                        } else {
                            LiveChannelOrder(restoredMode)
                        }
                        val current = orderRepository.observe(scope).first()
                        val requested = baseOrder.copy(revision = current.revision, catalogRevision = current.catalogRevision)
                        when (orderRepository.save(scope, current.revision, requested)) {
                            is LiveChannelOrderSaveResult.Saved -> Unit
                            is LiveChannelOrderSaveResult.Conflict ->
                                unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        }
                    }

                    liveCategories.forEach { category ->
                        val remoteId = rawCategories.firstOrNull { it.categoryId == category.id }?.categoryId
                            ?: category.id
                        val categoryReferenceFromBackup = PortableCategoryReference(
                            providerReference,
                            category.name,
                            ContentType.LIVE,
                            remoteId
                        )
                        val backupCategory = sourceOrders.mapNotNull { it.category }
                            .firstOrNull { it.provider == providerReference && it.type == ContentType.LIVE && it.remoteCategoryId == remoteId }
                        val portableCategory = backupCategory ?: categoryReferenceFromBackup
                        restoreOrder(category, portableCategory)
                    }
                    restoreOrder(
                        com.streamvault.domain.model.Category(
                            id = com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID,
                            name = "",
                            type = ContentType.LIVE
                        ),
                        categoryReference = null
                    )

                    val favoriteOrders = portable.liveChannelOrders.filter {
                        it.provider == providerReference && it.isFavorites && it.group == null
                    }
                    if (favoriteOrders.size > 1) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                    } else {
                        val favoriteRows = favoriteDao.getAllByType(provider.id, ContentType.LIVE.name).first()
                            .filter { it.groupId == null }
                            .mapNotNull { favorite -> providerChannels.singleOrNull { it.id == favorite.contentId } }
                        restoreOrder(
                            category = com.streamvault.domain.model.Category(
                                id = com.streamvault.domain.model.VirtualCategoryIds.FAVORITES,
                                name = "",
                                type = ContentType.LIVE,
                                isVirtual = true
                            ),
                            categoryReference = null,
                            scopeOverride = liveFavoritesOrderScope(liveProviderOrderIdentity(provider)),
                            isFavorites = true,
                            completeRowsOverride = favoriteRows,
                            candidateOrders = favoriteOrders
                        )
                    }

                    val groupOrders = portable.liveChannelOrders.filter {
                        it.provider == providerReference && it.group != null && !it.isFavorites
                    }
                    val liveGroups = virtualGroupDao.getByType(provider.id, ContentType.LIVE.name).first()
                    liveGroups.forEach { groupEntity ->
                        val group = groupEntity.toDomain()
                        val portableGroup = PortableVirtualGroupReference(
                            providerReference,
                            group.name,
                            group.contentType,
                            group.identityKey
                        )
                        val groupFavorites = favoriteDao.getAllByType(provider.id, ContentType.LIVE.name).first()
                            .filter { it.groupId == group.id }
                        val groupRows = groupFavorites.mapNotNull { favorite ->
                            providerChannels.singleOrNull { it.id == favorite.contentId }
                        }
                        val matches = groupOrders.filter { saved ->
                            saved.group?.let { backupGroup ->
                                backupGroup.provider == providerReference && backupGroup.contentType == group.contentType &&
                                    if (!backupGroup.identityKey.isNullOrBlank()) backupGroup.identityKey == group.identityKey
                                    else backupGroup.name.equals(group.name, ignoreCase = true)
                            } == true
                        }
                        if (matches.size > 1) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        } else {
                            restoreOrder(
                                category = com.streamvault.domain.model.Category(
                                    id = -group.id,
                                    name = group.name,
                                    type = group.contentType,
                                    isVirtual = true
                                ),
                                categoryReference = null,
                                scopeOverride = liveCustomGroupOrderScope(provider, group),
                                groupReference = portableGroup,
                                completeRowsOverride = groupRows,
                                candidateOrders = matches
                            )
                        }
                    }
                }
            }
        }
        if (portable.combinedLiveChannelOrdersSpecified) {
            val orderRepository = liveChannelOrderRepository
            val profileDao = combinedM3uProfileDao
            val memberDao = combinedM3uProfileMemberDao
            if (orderRepository == null || profileDao == null || memberDao == null) {
                unresolved += context.getString(R.string.backup_live_order_restore_issue)
            } else {
                val profilesByIdentity = profileDao.getAll().first().groupBy { it.identityKey }
                portable.combinedLiveChannelOrders.forEach { saved ->
                    val isCategory = saved.categoryKey.startsWith("live:category:")
                    if (saved.profileIdentityKey.isBlank() ||
                        saved.categoryKey != "live:all" && saved.categoryKey != "live:favorites" && !isCategory ||
                        isCategory && CombinedCategoryIdentity.keyForName(saved.categoryName.orEmpty()) != saved.categoryKey.removePrefix("live:category:") ||
                        !isCategory && saved.categoryName != null ||
                        (saved.categoryProvider == null) != (saved.categoryRemoteId == null) ||
                        !isCategory && saved.categoryProvider != null
                    ) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        return@forEach
                    }
                    val profile = profilesByIdentity[saved.profileIdentityKey]?.singleOrNull()
                    if (profile == null) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        return@forEach
                    }
                    val mode = LiveChannelOrderMode.entries.firstOrNull { it.name == saved.mode }
                    if (mode == null) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        return@forEach
                    }
                    val enabledMemberIds = memberDao.getForProfileSync(profile.id)
                        .filter { it.enabled }
                        .map { it.providerId }
                        .distinct()
                    val enabledMemberIdSet = enabledMemberIds.toSet()
                    val providerById = resolvedProviders.values.associateBy { it.id }
                    val memberProviders = enabledMemberIds.mapNotNull { providerId ->
                        providerById[providerId]?.let { provider -> providerId to provider }
                    }.toMap()
                    val localRows = memberProviders.mapValues { (_, provider) ->
                        channels.getByProviderSync(provider.id).map { it.toDomain() }
                    }
                    val favoriteIdsByProvider = if (saved.categoryKey == "live:favorites" && enabledMemberIds.isNotEmpty()) {
                        favoriteDao.getAllByTypeForProviders(enabledMemberIds, ContentType.LIVE.name).first()
                            .filter { it.groupId == null }
                            .groupBy({ it.providerId }, { it.contentId })
                            .mapValues { it.value.toSet() }
                    } else emptyMap()
                    val categoryNames = if (isCategory) {
                        memberProviders.values.flatMap { provider ->
                            val categories = categoryDao?.getByProviderAndTypeSync(provider.id, ContentType.LIVE.name)
                                ?.map { it.categoryId to it.name }
                                ?: categoryRepository.getCategories(provider.id).first()
                                    .filter { it.type == ContentType.LIVE && !it.isVirtual }
                                    .map { it.id to it.name }
                            categories.map { (categoryId, rawName) ->
                                (provider.id to categoryId) to CombinedCategoryIdentity.effectiveName(
                                    mergeLiveCategories = profile.mergeLiveCategories,
                                    providerName = provider.name,
                                    categoryName = rawName
                                )
                            }
                        }.toMap()
                    } else emptyMap()
                    // Split profiles scope orders by "<provider> > <category>", so only the owning provider binds.
                    val sameNamed = categoryNames.filterValues {
                        CombinedCategoryIdentity.keyForName(it) == saved.categoryKey.removePrefix("live:category:")
                    }.keys
                    val memberKeys = if (profile.mergeLiveCategories) emptyMap() else {
                        combinedCategoryMemberOrderKeys(categoryNames,
                            memberProviders.mapValues { liveProviderOrderIdentity(it.value) })
                    }
                    val source = "combined:${profile.identityKey}"
                    orderRepository.settleCategoryScopes(source, memberKeys.mapValues { it.value.values })
                    fun sourceOf(reference: BackupProviderReference?, categoryId: Long?) =
                        reference?.let(resolvedProviders::get)?.let { provider -> categoryId?.let { provider.id to it } }
                    val targets = if (saved.categoryProvider != null) {
                        val target = sourceOf(saved.categoryProvider, saved.categoryRemoteId)
                        if (target == null || target !in sameNamed) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                            return@forEach
                        }
                        setOf(target)
                    } else {
                        val named = portable.combinedLiveChannelOrders
                            .filter { it.profileIdentityKey == saved.profileIdentityKey && it.categoryKey == saved.categoryKey }
                            .mapNotNull { sourceOf(it.categoryProvider, it.categoryRemoteId) }
                            .toSet()
                        (sameNamed - named).also {
                            // Every category of this name has an entry of its own.
                            if (it.isEmpty() && sameNamed.isNotEmpty()) return@forEach
                        }
                    }
                    val ownKeys = memberKeys[saved.categoryKey]?.takeIf { it.size > 1 }.orEmpty()
                    val categoriesByScopeKey: Map<String, List<Pair<Long, Long>>> =
                        if (targets.isEmpty()) mapOf(saved.categoryKey to emptyList())
                        else targets.groupBy { ownKeys[it] ?: saved.categoryKey }
                    val secondaryCategoriesByChannel = if (isCategory) {
                        memberProviders.mapValues { (_, provider) ->
                            channels.getSecondaryMembershipsSync(provider.id)
                                .groupBy({ it.channelId }, { it.categoryId })
                        }
                    } else emptyMap()
                    for ((scopeKey, scopeCategories) in categoriesByScopeKey) {
                        val categoryIdsByProvider = scopeCategories.groupBy({ it.first }, { it.second })
                        fun isInScope(providerId: Long, channel: Channel): Boolean = when (saved.categoryKey) {
                            "live:all" -> true
                            "live:favorites" -> channel.id in favoriteIdsByProvider[providerId].orEmpty()
                            else -> {
                                val categoryIds = categoryIdsByProvider[providerId].orEmpty()
                                channel.categoryId in categoryIds ||
                                    secondaryCategoriesByChannel[providerId]?.get(channel.id).orEmpty().any { it in categoryIds }
                            }
                        }
                        val completeRows = enabledMemberIds.flatMap { providerId ->
                            localRows[providerId].orEmpty().filter { isInScope(providerId, it) }
                        }
                        val completeKeys = completeRows.flatMap { channel ->
                            memberProviders[channel.providerId]?.let { provider ->
                                channel.liveOrderKeys(liveProviderOrderIdentity(provider))
                            }.orEmpty()
                        }.distinct()
                        val manualKeys = saved.manualChannels.mapNotNull { identity ->
                            val provider = resolvedProviders[identity.provider]
                            if (provider == null || identity.streamId == 0L) {
                                unresolved += context.getString(R.string.backup_live_order_restore_issue)
                                null
                            } else if (provider.id !in enabledMemberIdSet) {
                                // A removed or disabled member is pruned; stable provider identity prevents ID reuse.
                                null
                            } else {
                                val channel = localRows[provider.id].orEmpty().singleOrNull { it.streamId == identity.streamId }
                                if (channel == null) {
                                    unresolved += context.getString(R.string.backup_live_order_restore_issue)
                                    null
                                } else if (!isInScope(provider.id, channel)) {
                                    null
                                } else {
                                    "${liveProviderOrderIdentity(provider)}|stream:${identity.streamId}"
                                }
                            }
                        }
                        if (manualKeys.distinct().size != manualKeys.size) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                            return@forEach
                        }
                        val scope = LiveChannelOrderScope(source, scopeKey)
                        val current = orderRepository.observe(scope).first()
                        val base = if (mode == LiveChannelOrderMode.MANUAL || manualKeys.isNotEmpty()) {
                            LiveChannelOrder(mode, manualKeys).reconcile(completeKeys)
                        } else LiveChannelOrder(mode)
                        val requested = base.copy(revision = current.revision, catalogRevision = current.catalogRevision)
                        if (orderRepository.save(scope, current.revision, requested) is LiveChannelOrderSaveResult.Conflict) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        }
                    }
                }
            }
        }
        portable.activeProvider?.let { reference ->
            resolveProvider(reference)?.let { provider ->
                preferencesRepository.setLastActiveProviderId(provider.id)
            } ?: run {
                unresolved += reference.unresolvedLabel("Active provider")
            }
        }
        suspend fun resolveVirtualGroupId(reference: PortableVirtualGroupReference): Long? {
            val provider = resolveProvider(reference.provider) ?: return null
            val groups = virtualGroupDao.getByType(provider.id, reference.contentType.name).first()
            if (!reference.identityKey.isNullOrBlank()) {
                groups.singleOrNull { it.identityKey == reference.identityKey }?.let { return it.id }
            }
            // A "keep existing" restore merges into the device's own group of the same name, which
            // has a different identity key.
            return groups.singleOrNull { it.name.equals(reference.name, ignoreCase = true) }?.id
        }
        val guideVirtualCategoryId = portable.guideDefaultVirtualCategoryId
        val guideVirtualGroup = portable.guideDefaultVirtualGroup
        val guideCombinedCategoryName = portable.guideDefaultCombinedCategoryName
        val guideCategoryReference = portable.guideDefaultCategory
        when {
            guideVirtualCategoryId != null ->
                preferencesRepository.setGuideDefaultCategoryId(guideVirtualCategoryId)
            guideVirtualGroup != null -> {
                val reference = guideVirtualGroup
                resolveVirtualGroupId(reference)?.let { preferencesRepository.setGuideDefaultCategoryId(-it) }
                    ?: run { unresolved += reference.unresolvedLabel("Group") }
            }
            guideCombinedCategoryName != null -> {
                preferencesRepository.setGuideDefaultCategoryId(
                    CombinedCategoryIdentity.idForName(guideCombinedCategoryName)
                )
            }
            guideCategoryReference != null -> {
                val reference = guideCategoryReference
                val provider = resolveProvider(reference.provider)
                categories[provider?.id].orEmpty()
                    .resolvePortableCategoryId(reference, provider?.type == ProviderType.M3U)
                    ?.let { preferencesRepository.setGuideDefaultCategoryId(it) }
                    ?: run { unresolved += reference.unresolvedLabel("Guide category") }
            }
            !portable.guideDefaultCategorySpecified ->
                preferencesRepository.clearGuideDefaultCategoryId()
        }
        when {
            portable.homeDefaultVirtualCategoryId != null -> {
                val virtualCategoryId = portable.homeDefaultVirtualCategoryId
                preferencesRepository.setDefaultCategory(virtualCategoryId!!)
            }
            portable.homeDefaultVirtualGroup != null -> {
                val reference = portable.homeDefaultVirtualGroup!!
                resolveVirtualGroupId(reference)?.let { preferencesRepository.setDefaultCategory(-it) }
                    ?: run { unresolved.add(reference.unresolvedLabel("Home default group")) }
            }
            portable.homeDefaultCombinedCategoryName != null -> {
                preferencesRepository.setDefaultCategory(
                    CombinedCategoryIdentity.idForName(portable.homeDefaultCombinedCategoryName!!)
                )
            }
            portable.homeDefaultCategory != null -> {
                val reference = portable.homeDefaultCategory!!
                val provider = resolveProvider(reference.provider)
                categories[provider?.id].orEmpty()
                    .resolvePortableCategoryId(reference, provider?.type == ProviderType.M3U)
                    ?.let { categoryId -> preferencesRepository.setDefaultCategory(categoryId) }
                    ?: run { unresolved.add(reference.unresolvedLabel("Home default category")) }
            }
        }
        var promotedCanApply = true
        val promoted = portable.promotedLiveGroups.mapNotNull { reference ->
            val provider = resolveProvider(reference.provider)
            if (provider == null) {
                promotedCanApply = false
                unresolved += reference.unresolvedLabel("Group provider")
                return@mapNotNull null
            }
            resolveVirtualGroupId(reference)
                ?: run {
                    promotedCanApply = false
                    unresolved += reference.unresolvedLabel("Group")
                    null
                }
        }.toSet()
        if (promotedCanApply) {
            preferencesRepository.setPromotedLiveGroupIds(promoted)
        }
        resolvedProviders.forEach { (reference, provider) ->
            if (writeHiddenLists) {
                val matchingChannels = portable.hiddenChannels.filter { it.provider == reference }
                val providerChannels = channels.getByProviderSync(provider.id)
                val hiddenChannelUnresolved = mutableListOf<String>()
                val channelIds = matchingChannels.mapNotNull { requested ->
                    providerChannels.resolvePortableChannel(requested)?.id
                        ?: run {
                            hiddenChannelUnresolved += requested.unresolvedLabel("Hidden channel")
                            null
                        }
                }.toSet()
                if (hiddenChannelUnresolved.isEmpty()) {
                    if (keepExisting) {
                        preferencesRepository.addHiddenChannelIds(provider.id, channelIds)
                    } else {
                        preferencesRepository.setHiddenChannelIds(provider.id, channelIds)
                    }
                } else {
                    unresolved += hiddenChannelUnresolved
                }
                ContentType.entries.forEach { type ->
                    val requested = portable.hiddenCategories.filter { it.provider == reference && it.type == type }
                    val categoryUnresolved = mutableListOf<String>()
                    val ids = requested.mapNotNull { categoryReference ->
                        categories[provider.id].orEmpty()
                            .resolvePortableCategoryId(categoryReference, provider.type == ProviderType.M3U)
                            ?: run {
                                categoryUnresolved += categoryReference.unresolvedLabel("Hidden ${type.name} category")
                                null
                            }
                    }.toSet()
                    if (categoryUnresolved.isEmpty()) {
                        if (keepExisting) {
                            preferencesRepository.addHiddenCategoryIds(provider.id, type, ids)
                        } else {
                            preferencesRepository.setHiddenCategoryIds(provider.id, type, ids)
                        }
                    } else {
                        unresolved += categoryUnresolved
                    }
                }
            }
            if (portable.pinnedCategoriesSpecified) {
                ContentType.entries.forEach { type ->
                    val requested = portable.pinnedCategories.filter { it.provider == reference && it.type == type }
                    val categoryUnresolved = mutableListOf<String>()
                    val ids = requested.mapNotNull { categoryReference ->
                        categories[provider.id].orEmpty()
                            .resolvePortableCategoryId(categoryReference, provider.type == ProviderType.M3U)
                            ?: run {
                                categoryUnresolved += categoryReference.unresolvedLabel("Pinned ${type.name} category")
                                null
                            }
                    }.toSet()
                    if (categoryUnresolved.isEmpty()) {
                        preferencesRepository.setPinnedCategoryIds(provider.id, type, ids)
                    } else {
                        unresolved += categoryUnresolved
                    }
                }
            }
            if (portable.categorySortModesSpecified) {
                ContentType.entries.forEach { type ->
                    val savedMode = portable.categorySortModes
                        .firstOrNull { it.provider == reference && it.type == type }
                        ?.mode
                        ?.let { mode -> com.streamvault.domain.model.CategorySortMode.entries.firstOrNull { it.name == mode } }
                        ?: com.streamvault.domain.model.CategorySortMode.DEFAULT
                    preferencesRepository.setCategorySortMode(provider.id, type, savedMode)
                }
            }
            portable.providerLiveCategoryOrders?.let { orders ->
                val matches = orders.filter { it.provider == reference }
                if (matches.size > 1) {
                    unresolved += context.getString(R.string.backup_live_order_restore_issue)
                } else matches.singleOrNull()?.let { saved ->
                    val validCategoryIds = categories[provider.id].orEmpty()
                        .filter { it.type == ContentType.LIVE && !it.isVirtual }.map { it.id }.toSet()
                    val groupsByIdentity = if (saved.personalKeys.any { it.startsWith("group:") }) {
                        virtualGroupDao.getByType(provider.id, ContentType.LIVE.name).first().groupBy { it.identityKey }
                    } else emptyMap()
                    val personal = saved.personalKeys.mapNotNull { key -> when (key) {
                        "all" -> com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID
                        "favorites" -> com.streamvault.domain.model.VirtualCategoryIds.FAVORITES
                        "recent" -> com.streamvault.domain.model.VirtualCategoryIds.RECENT
                        else -> key.removePrefix("group:").takeIf { key.startsWith("group:") }
                            ?.let(groupsByIdentity::get)?.singleOrNull()?.id?.let { -it }
                    } }
                    if (saved.normalCategoryIds.any { it !in validCategoryIds } ||
                        saved.pinnedOrderCategoryIds.any { it !in validCategoryIds } ||
                        personal.size != saved.personalKeys.size ||
                        saved.normalCategoryIds.distinct().size != saved.normalCategoryIds.size ||
                        saved.pinnedOrderCategoryIds.distinct().size != saved.pinnedOrderCategoryIds.size ||
                        personal.distinct().size != personal.size) {
                        unresolved += context.getString(R.string.backup_live_order_restore_issue)
                    } else {
                        val current = preferencesRepository.getLiveCategoryOrder(provider.id).first()
                        val requested = current.copy(normalIds = saved.normalCategoryIds,
                            pinnedIds = saved.pinnedOrderCategoryIds, personalIds = personal)
                        if (preferencesRepository.saveLiveCategoryOrder(provider.id, current.revision, requested)
                            is com.streamvault.domain.model.SaveLiveCategoryOrderResult.Conflict) {
                            unresolved += context.getString(R.string.backup_live_order_restore_issue)
                        }
                    }
                }
            }
        }
        if (portable.epgTimeShiftsSpecified) {
            resolvedProviders.forEach { (reference, provider) ->
                val entry = portable.epgTimeShifts.firstOrNull { it.provider == reference }
                preferencesRepository.setEpgTimeShiftMinutes(provider.id, entry?.minutes ?: 0)
                // Backups from before 1.2.9 never carry a time zone: leave the provider's own zone alone
                // unless the entry actually carries a valid one.
                entry?.timezoneId?.takeIf { lookupXmltvZone(it) != null }?.let { zoneId ->
                    preferencesRepository.setEpgTimezoneId(provider.id, zoneId)
                }
            }
        }
        if (portable.liveVariantSelectionsSpecified) {
            resolvedProviders.forEach { (reference, provider) ->
                val providerSelections = portable.liveVariantSelections.filter { it.provider == reference }
                val unresolvedForProvider = mutableListOf<String>()
                val selections = providerSelections.mapNotNull { selection ->
                    val rawItemId = resolvePortableVariantItemId(selection, ContentType.LIVE, provider.id)
                    rawItemId?.let { selection.logicalGroupId to it } ?: run {
                        unresolvedForProvider += selection.unresolvedLabel("Live variant selection")
                        null
                    }
                }.toMap()
                if (unresolvedForProvider.isEmpty()) {
                    preferencesRepository.replacePreferredLiveVariants(provider.id, selections)
                } else {
                    unresolved += unresolvedForProvider
                }
            }
        }
        if (portable.vodVariantSelectionsSpecified) {
            resolvedProviders.forEach { (reference, provider) ->
                val providerSelections = portable.vodVariantSelections.filter { it.provider == reference }
                val unresolvedForProvider = mutableListOf<String>()
                val selections = providerSelections.mapNotNull { selection ->
                    val rawItemId = resolvePortableVariantItemId(selection, ContentType.MOVIE, provider.id)
                    rawItemId?.let { selection.logicalGroupId to it } ?: run {
                        unresolvedForProvider += selection.unresolvedLabel("VOD variant selection")
                        null
                    }
                }.toMap()
                if (unresolvedForProvider.isEmpty()) {
                    preferencesRepository.replacePreferredVodVariants(provider.id, selections)
                } else {
                    unresolved += unresolvedForProvider
                }
            }
        }
        if (portable.channelPreferencesSpecified) {
            val preferenceDao = channelPreferenceDao
            if (preferenceDao == null) {
                unresolved += "Per-channel playback preference storage is unavailable"
            } else {
                val resolvedPreferences = portable.channelPreferences.mapNotNull { preference ->
                    val reference = preference.channel
                    val provider = resolveProvider(reference.provider)
                    val channel = provider?.let { resolvedProvider ->
                        channels.getByProviderSync(resolvedProvider.id).resolvePortableChannel(reference)
                    }
                    if (channel == null) {
                        unresolved += reference.unresolvedLabel("Channel playback preference")
                        null
                    } else if (preference.aspectRatio.isNullOrBlank() && preference.audioVideoOffsetMs == null) {
                        null
                    } else {
                        ChannelPreferenceEntity(
                            providerId = channel.providerId,
                            channelId = channel.id,
                            aspectRatio = preference.aspectRatio?.trim()?.takeIf { it.isNotEmpty() },
                            audioVideoOffsetMs = preference.audioVideoOffsetMs?.coerceIn(-2_000, 2_000)
                        )
                    }
                }
                if (keepExisting) {
                    resolvedPreferences.forEach { preference ->
                        if (preferenceDao.getByChannelId(preference.channelId) == null) preferenceDao.upsert(preference)
                    }
                } else {
                    val preferenceReferenceCount = portable.channelPreferences.size
                    val unresolvedPreferenceCount = unresolved.count { it.startsWith("Channel playback preference") }
                    if (unresolvedPreferenceCount == 0 && resolvedPreferences.size == preferenceReferenceCount) {
                        // Only the providers the file is about; the others keep their choices.
                        resolvedProviders.values.forEach { preferenceDao.deleteByProvider(it.id) }
                        resolvedPreferences.forEach { preference -> preferenceDao.upsert(preference) }
                    }
                }
            }
        }
        portable.combinedHiddenCategories?.let { saved ->
            unresolved += restoreCombinedHiddenCategories(saved, resolvedProviders, categories, keepExisting)
        }
        portable.playbackQualityPreferences?.let { qualityPreferences ->
            unresolved += restorePortablePlaybackQualityPreferences(
                providerReferences = portable.providers,
                entries = qualityPreferences,
                storedProviders = storedProviders,
                keepExisting = keepExisting
            )
        }
        return unresolved.distinct()
    }

    private suspend fun restorePortablePlaybackQualityPreferences(
        providerReferences: List<BackupProviderReference>,
        entries: List<PortablePlaybackQualityPreferenceBackup>,
        storedProviders: List<Provider>,
        keepExisting: Boolean
    ): List<String> {
        val dao = playbackQualityPreferenceDao
            ?: return listOf("Scoped playback quality preference storage is unavailable")
        val unresolved = mutableListOf<String>()
        val allProviderReferences = (providerReferences + entries.map { it.provider }).distinct()
        val resolvedProviders = allProviderReferences.associateWith { reference ->
            storedProviders.findUnambiguousPortableProvider(reference)
        }
        val invalidProviders = mutableSetOf<BackupProviderReference>()
        resolvedProviders.forEach { (reference, provider) ->
            if (provider == null) {
                unresolved += reference.unresolvedLabel("Playback quality preference provider")
                invalidProviders += reference
            }
        }

        val duplicateEntries = entries.groupBy { entry ->
            listOf(entry.provider, entry.scopeType, entry.scopeKey, entry.identityVersion)
        }.filterValues { it.size > 1 }.values.flatten().toSet()
        duplicateEntries.map { it.provider }.distinct().forEach { provider ->
            invalidProviders += provider
            unresolved += provider.unresolvedLabel("Duplicate playback quality preference scope")
        }

        val validEntries = mutableMapOf<BackupProviderReference, MutableList<Pair<PlaybackQualityPreferenceScope, com.streamvault.domain.settings.ScopedPlaybackQualityPreference>>>()
        entries.forEach { entry ->
            val provider = resolvedProviders[entry.provider]
            if (provider == null) return@forEach
            if (entry in duplicateEntries) {
                return@forEach
            }
            val scopeType = entry.scopeType?.let { value ->
                PlaybackQualityPreferenceScopeType.fromStorage(value)
                    ?: PlaybackQualityPreferenceScopeType.entries.firstOrNull { it.name == value }
            }
            val scopeKey = entry.scopeKey
            if (scopeType == null || scopeKey == null) {
                invalidProviders += entry.provider
                unresolved += entry.provider.unresolvedLabel("Invalid playback quality preference scope")
                return@forEach
            }
            val scope = PlaybackQualityPreferenceScope(
                providerId = provider.id,
                type = scopeType,
                key = scopeKey,
                identityVersion = entry.identityVersion
            )
            if (!scope.isValid()) {
                invalidProviders += entry.provider
                unresolved += entry.provider.unresolvedLabel("Invalid playback quality preference scope")
                return@forEach
            }
            val preference = entry.toDomainPreferenceOrNull()
            if (preference == null) {
                invalidProviders += entry.provider
                unresolved += entry.provider.unresolvedLabel("Invalid playback quality preference values")
                return@forEach
            }
            validEntries.getOrPut(entry.provider) { mutableListOf() } += scope to preference
        }

        allProviderReferences.forEach { reference ->
            val provider = resolvedProviders[reference] ?: return@forEach
            if (reference in invalidProviders) return@forEach
            if (!keepExisting) dao.deleteByProvider(provider.id)
            validEntries[reference].orEmpty().forEach { (scope, preference) ->
                if (keepExisting && preferencesRepository.getPlaybackQualityPreference(scope).first() != null) {
                    return@forEach
                }
                preferencesRepository.setPlaybackQualityPreference(scope, preference)
            }
        }
        return unresolved.distinct()
    }

    private suspend fun resolvePortableVariantItemId(
        selection: PortableVariantSelectionReference,
        defaultType: ContentType,
        providerId: Long
    ): Long? {
        val remoteItemId = selection.remoteItemId ?: return selection.rawItemId.takeIf { it > 0L }
        return when (selection.contentType ?: defaultType) {
            ContentType.LIVE -> remoteItemId.toLongOrNull()
                ?.let { channelDao.getByStreamId(providerId, it)?.id }
            ContentType.MOVIE -> remoteItemId.toLongOrNull()
                ?.let { movieDao.getByStreamId(providerId, it)?.id }
            ContentType.SERIES -> resolveSeries(providerId, remoteItemId)?.id
            ContentType.SERIES_EPISODE,
            ContentType.VOD -> null
        }
    }

    private suspend fun restoreParentalSettings(prefs: Map<String, String>, parentalVerified: Boolean) {
        val hasPinKeys = prefs.containsKey("parentalPinHash") || prefs.containsKey("parentalPinSalt")
        val backupLevel = prefs["parentalControlLevel"]?.toIntOrNull()
        val devicePinPresent = preferencesRepository.hasParentalPinNow() == true
        // The device level only matters when an unverified backup might lower it.
        val deviceLevel = if (devicePinPresent && !parentalVerified && backupLevel != null) {
            preferencesRepository.parentalControlLevel.first()
        } else {
            0
        }
        val decision = decideParentalRestore(
            devicePinPresent = devicePinPresent,
            deviceLevel = deviceLevel,
            backupLevel = backupLevel,
            // Backups from releases before PIN export carry neither key; keep the device PIN then.
            backupPinPresent = hasPinKeys,
            backupPin = ParentalPinBackupData(
                hash = prefs["parentalPinHash"].orEmpty(),
                saltBase64 = prefs["parentalPinSalt"].orEmpty()
            ).takeIf { it.hash.isNotBlank() && it.saltBase64.isNotBlank() },
            verified = parentalVerified
        )
        decision.level?.let { preferencesRepository.setParentalControlLevel(it) }
        when (val pin = decision.pin) {
            ParentalPinRestore.Keep -> Unit
            ParentalPinRestore.Clear -> preferencesRepository.restoreParentalPinBackup(null)
            is ParentalPinRestore.Replace -> preferencesRepository.restoreParentalPinBackup(pin.backup)
        }
    }

    private suspend fun restorePreferences(
        prefs: Map<String, String>,
        skipProviderScopedReferences: Boolean = false,
        skipSportsProviderReferences: Boolean = false,
        parentalVerified: Boolean = false,
        /** True for a "Keep existing" import: hidden lists are added to, not replaced. */
        keepExistingLists: Boolean = false
    ) {
        privateDnsResolver?.restoreFromBackup(prefs)
        prefs["automaticSyncDefaults"]?.let { encoded ->
            val settings = gson.fromJson(encoded, com.streamvault.domain.sync.AutomaticSyncSettings::class.java)
            preferencesRepository.setAutomaticSyncSettings(null, settings.normalized())
        }
        if (prefs.keys.any { it.startsWith("automaticSyncProvider_") }) {
            providerDao.getAllSync().forEach { provider ->
                val key = provider.toDomain().toBackupProviderReference().stableIdentityKey()
                prefs["automaticSyncProvider_$key"]?.let { encoded ->
                    val settings = encoded.takeIf { it.isNotBlank() }?.let {
                        gson.fromJson(it, com.streamvault.domain.sync.AutomaticSyncSettings::class.java).normalized()
                    }
                    preferencesRepository.setAutomaticSyncSettings(provider.id, settings)
                }
            }
        }
        restoreParentalSettings(prefs, parentalVerified)
        prefs["appLanguage"]?.takeIf { it.isNotBlank() }?.let { preferencesRepository.setAppLanguage(it) }
        prefs["appTimeFormat"]?.takeIf { it.isNotBlank() }?.let { savedFormat ->
            preferencesRepository.setAppTimeFormat(
                com.streamvault.domain.model.AppTimeFormat.fromStorage(savedFormat)
            )
        }
        prefs["appTheme"]?.takeIf { it.isNotBlank() }?.let { savedTheme ->
            preferencesRepository.setAppTheme(
                com.streamvault.domain.model.AppTheme.fromStorage(savedTheme)
            )
        }
        prefs["appTextSize"]?.takeIf { it.isNotBlank() }?.let { savedSize ->
            preferencesRepository.setAppTextSize(com.streamvault.domain.model.AppTextSize.fromStorage(savedSize))
        }
        prefs["appLandingDestination"]?.takeIf { it.isNotBlank() }?.let { savedDestination ->
            preferencesRepository.setAppLandingDestination(
                com.streamvault.domain.model.AppLandingDestination.fromStorage(savedDestination)
            )
        }
        prefs["dontAskProviderSetupAgain"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setDontAskProviderSetupAgain(it) }
        prefs["appTopLevelDestinations"]?.let { encoded ->
            val destinations = encoded
                .split(',')
                .mapNotNull { token -> AppTopLevelDestination.fromStorage(token.trim()) }
            if (destinations.isNotEmpty()) {
                preferencesRepository.setAppTopLevelDestinations(destinations)
            }
        }
        if (!skipSportsProviderReferences) restoreSportsSourcePreferences(prefs)
        if (prefs.containsKey("sportsExcludedSports") || prefs.containsKey("sportsExcludedLeagues")) {
            fun parseNames(key: String): Set<String>? = prefs[key]?.let { raw ->
                runCatching { gson.fromJson(raw, Array<String>::class.java) }.getOrNull()
                    ?.asSequence()?.filterNotNull()?.map(String::trim)?.filter(String::isNotEmpty)
                    ?.take(MAX_SPORTS_EXCLUSIONS)?.toSet()
            }
            val sports = parseNames("sportsExcludedSports")
            val leagues = parseNames("sportsExcludedLeagues")
            // A malformed value leaves that set untouched rather than clearing the user's filters.
            if (sports != null || leagues != null) {
                preferencesRepository.replaceSportsExclusions(
                    sports ?: preferencesRepository.getExcludedSports().first(),
                    leagues ?: preferencesRepository.getExcludedSportsLeagues().first()
                )
            }
        }
        if (prefs.containsKey("appHomeDashboardShelves")) {
            val shelves = prefs["appHomeDashboardShelves"]
                .orEmpty()
                .split(',')
                .mapNotNull { token -> AppHomeDashboardShelf.fromStorage(token.trim()) }
            preferencesRepository.setAppHomeDashboardShelves(shelves)
        }
        prefs["remoteShortcutPreferences"]?.let { encoded ->
            restoreRemoteShortcutPreferences(encoded)
        }
        prefs["liveTvCategoryFilters"]?.let { preferencesRepository.setLiveTvCategoryFilters(it.split('\n')) }
        prefs["liveTvQuickFilterVisibility"]?.takeIf { it.isNotBlank() }
            ?.let { preferencesRepository.setLiveTvQuickFilterVisibility(it) }
        prefs["liveTvChannelMode"]?.takeIf { it.isNotBlank() }
            ?.let { preferencesRepository.setLiveTvChannelMode(it) }
        prefs["liveTvAutoHideCategories"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setLiveTvAutoHideCategories(it) }
        prefs["showLiveSourceSwitcher"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowLiveSourceSwitcher(it) }
        prefs["showFavoritesCategory"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowFavoritesCategory(it) }
        prefs["showAllChannelsCategory"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowAllChannelsCategory(it) }
        prefs["showRecentChannelsCategory"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowRecentChannelsCategory(it) }
        prefs["hideDecorativeLiveRows"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setHideDecorativeLiveRows(it) }
        prefs["streamCheckColors"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setStreamCheckColors(it) }
        prefs["defaultLiveChannelOrder"]?.let { savedMode ->
            com.streamvault.domain.policy.liveChannelPresetModes.firstOrNull { it.name == savedMode }
                ?.let { preferencesRepository.setDefaultLiveChannelOrder(it) }
        }
        prefs["liveChannelNumberingMode"]?.let { savedMode ->
            preferencesRepository.setLiveChannelNumberingMode(
                com.streamvault.domain.model.ChannelNumberingMode.fromStorage(savedMode)
            )
        }
        prefs["liveChannelGroupingMode"]?.let { savedMode ->
            com.streamvault.domain.model.LiveChannelGroupingMode.entries
                .firstOrNull { it.name == savedMode }
                ?.let { preferencesRepository.setLiveChannelGroupingMode(it) }
        }
        prefs["groupedChannelLabelMode"]?.let { savedMode ->
            com.streamvault.domain.model.GroupedChannelLabelMode.fromStorage(savedMode)
                .let { preferencesRepository.setGroupedChannelLabelMode(it) }
        }
        prefs["liveVariantPreferenceMode"]?.let { savedMode ->
            com.streamvault.domain.model.LiveVariantPreferenceMode.fromStorage(savedMode)
                .let { preferencesRepository.setLiveVariantPreferenceMode(it) }
        }
        prefs["vodViewMode"]?.takeIf { it.isNotBlank() }
            ?.let { preferencesRepository.setVodViewMode(it) }
        prefs["movieFeaturedMode"]?.takeIf { it.isNotBlank() }
            ?.let { preferencesRepository.setVodFeaturedMode(series = false, mode = it) }
        prefs["seriesFeaturedMode"]?.takeIf { it.isNotBlank() }
            ?.let { preferencesRepository.setVodFeaturedMode(series = true, mode = it) }
        prefs["vodTypeBadgeAsIcon"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setVodTypeBadgeAsIcon(it) }
        prefs["vodInfiniteScroll"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setVodInfiniteScroll(it) }
        prefs["vodPortalSearch"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setVodPortalSearch(it) }
        prefs["showTraktTrendingMovies"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowTraktTrendingMovies(it) }
        prefs["showTraktPopularMovies"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowTraktPopularMovies(it) }
        prefs["showTraktTrendingSeries"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowTraktTrendingSeries(it) }
        prefs["showTraktPopularSeries"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowTraktPopularSeries(it) }
        prefs["traktScrobblingEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setScrobblingEnabled(it) }
        prefs["traktHistorySyncEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setHistorySyncEnabled(it) }
        prefs["traktRemoveUnmarkedEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setRemoveUnmarkedEnabled(it) }
        prefs["vodDuplicateHandlingMode"]?.let { savedMode ->
            preferencesRepository.setVodDuplicateHandlingMode(
                com.streamvault.domain.model.VodDuplicateHandlingMode.fromStorage(savedMode)
            )
        }
        prefs["vodVariantPreferenceMode"]?.let { savedMode ->
            preferencesRepository.setVodVariantPreferenceMode(
                com.streamvault.domain.model.VodVariantPreferenceMode.fromStorage(savedMode)
            )
        }
        prefs["playerMediaSessionEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerMediaSessionEnabled(it) }
        prefs["playerBackButtonVisibility"]
            ?.takeIf { savedVisibility ->
                PlayerBackButtonVisibility.entries.any { visibility ->
                    visibility.storageValue.equals(savedVisibility.trim(), ignoreCase = true)
                }
            }
            ?.let { savedVisibility ->
                preferencesRepository.setPlayerBackButtonVisibility(
                    PlayerBackButtonVisibility.fromStorage(savedVisibility)
                )
            }
        prefs["playerConfirmClosePlayback"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerConfirmClosePlayback(it) }
        prefs["showCloseButton"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setShowCloseButton(it) }
        prefs["searchIncludeGuide"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setSearchIncludeGuide(it) }
        prefs["searchGuideUpcoming"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setSearchGuideUpcoming(it) }
        prefs["playerFastRetryOnTransientFailures"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerFastRetryOnTransientFailures(it) }
        val legacyDecoderMode = prefs["playerDecoderMode"]
            ?.takeIf { it.isNotBlank() }
            ?.let { savedMode ->
                com.streamvault.domain.model.DecoderMode.entries
                    .firstOrNull { entry -> entry.name == savedMode }
            }
        prefs["playerAudioDecoderMode"]
            ?.takeIf { it.isNotBlank() }
            ?.let { savedMode ->
                com.streamvault.domain.model.DecoderMode.entries
                    .firstOrNull { entry -> entry.name == savedMode }
            }
            ?.let { preferencesRepository.setPlayerAudioDecoderMode(it) }
            ?: legacyDecoderMode?.let { preferencesRepository.setPlayerAudioDecoderMode(it) }
        prefs["playerVideoDecoderMode"]
            ?.takeIf { it.isNotBlank() }
            ?.let { savedMode ->
                com.streamvault.domain.model.DecoderMode.entries
                    .firstOrNull { entry -> entry.name == savedMode }
            }
            ?.let { preferencesRepository.setPlayerVideoDecoderMode(it) }
            ?: legacyDecoderMode?.let { preferencesRepository.setPlayerVideoDecoderMode(it) }
        prefs["playerPlaybackBufferMode"]?.let { savedMode ->
            com.streamvault.data.preferences.parseKnownPlaybackBufferMode(savedMode)
                ?.let { preferencesRepository.setPlayerPlaybackBufferMode(it) }
        }
        prefs["playerAudioOutputPreference"]?.takeIf { it.isNotBlank() }?.let { savedPreference ->
            val preference = com.streamvault.domain.model.AudioOutputPreference.entries
                .firstOrNull { entry -> entry.name == savedPreference }
            if (preference != null) {
                preferencesRepository.setPlayerAudioOutputPreference(preference)
            }
        }
        prefs["castAudioConversionPreference"]?.takeIf { it.isNotBlank() }?.let { savedPreference ->
            val preference = com.streamvault.domain.model.CastAudioConversionPreference.entries
                .firstOrNull { entry -> entry.name == savedPreference }
            if (preference != null) {
                preferencesRepository.setCastAudioConversionPreference(preference)
            }
        }
        prefs["castOpenBehavior"]?.takeIf { it.isNotBlank() }?.let { savedBehavior ->
            val behavior = com.streamvault.domain.model.CastOpenBehavior.entries
                .firstOrNull { entry -> entry.name == savedBehavior }
            if (behavior != null) {
                preferencesRepository.setCastOpenBehavior(behavior)
            }
        }
        prefs["playerForceStereoAudio"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerForceStereoAudio(it) }
        prefs["playerCompatibilityMemoryEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerCompatibilityMemoryEnabled(it) }
        prefs["playerSurfaceMode"]?.takeIf { it.isNotBlank() }?.let { savedMode ->
            val surfaceMode = com.streamvault.domain.model.PlayerSurfaceMode.entries
                .firstOrNull { entry -> entry.name == savedMode }
            if (surfaceMode != null) {
                preferencesRepository.setPlayerSurfaceMode(surfaceMode)
            }
        }
        prefs["playerLiveStreamFormatMode"]?.takeIf { it.isNotBlank() }?.let { savedMode ->
            val formatMode = com.streamvault.domain.model.LiveStreamFormatMode.entries
                .firstOrNull { entry -> entry.name == savedMode }
            if (formatMode != null) {
                preferencesRepository.setPlayerLiveStreamFormatMode(formatMode)
            }
        }
        (prefs["playerVodHttpProtocolMode"] ?: prefs["playerMovieHttpProtocolMode"])?.takeIf { it.isNotBlank() }?.let { savedMode ->
            val protocolMode = com.streamvault.domain.model.VodHttpProtocolMode.entries
                .firstOrNull { entry -> entry.name == savedMode }
            if (protocolMode != null) {
                preferencesRepository.setPlayerVodHttpProtocolMode(protocolMode)
            }
        }
        prefs["playerPlaybackSpeed"]?.toFloatOrNull()?.let { preferencesRepository.setPlayerPlaybackSpeed(it) }
        prefs["playerExternalPlaybackMode"]?.let { savedMode ->
            preferencesRepository.setPlayerExternalPlaybackMode(
                com.streamvault.domain.model.ExternalPlaybackMode.fromStorageValue(savedMode)
            )
        }
        prefs["playerAudioVideoSyncEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerAudioVideoSyncEnabled(it) }
        prefs["playerAudioVideoOffsetMs"]?.toIntOrNull()?.let {
            preferencesRepository.setPlayerAudioVideoOffsetMs(it)
        }
        prefs["playerMuted"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerMuted(it) }
        prefs["multiViewPerformanceMode"]?.takeIf { it.isNotBlank() }
            ?.let { preferencesRepository.setMultiViewPerformanceMode(it) }
        prefs["multiViewCenterTwoSlotLayout"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setMultiViewCenterTwoSlotLayout(it) }
        prefs["multiViewRespectProviderConnectionLimit"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setMultiViewRespectProviderConnectionLimit(it) }
        if (prefs.containsKey("preferredAudioLanguage")) {
            preferencesRepository.setPreferredAudioLanguage(prefs["preferredAudioLanguage"])
        }
        prefs["playerVodTrackPreferences"]?.let { encoded ->
            runCatching { gson.fromJson(encoded, VodTrackPreferences::class.java) }
                .getOrNull()
                ?.let { preferencesRepository.setGlobalVodTrackPreferences(it) }
        }
        prefs["playerSubtitleTextScale"]?.toFloatOrNull()?.let { preferencesRepository.setPlayerSubtitleTextScale(it) }
        prefs["playerSubtitleTextColor"]?.toIntOrNull()?.let { preferencesRepository.setPlayerSubtitleTextColor(it) }
        prefs["playerSubtitleBackgroundColor"]?.toIntOrNull()?.let { preferencesRepository.setPlayerSubtitleBackgroundColor(it) }
        prefs["pinnedSubtitleLanguages"]?.let { preferencesRepository.setPinnedSubtitleLanguages(it.split('\n')) }
        prefs["playerLiveTranslationEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerLiveTranslationEnabled(it) }
        prefs["playerLiveTranslationEndpoint"]?.let { preferencesRepository.setPlayerLiveTranslationEndpoint(it) }
        prefs["m3uCatchUpQueryFormat"]?.let { preferencesRepository.setM3uCatchUpQueryFormat(it) }
        prefs["playerControlsTimeoutSeconds"]?.toIntOrNull()
            ?.let { preferencesRepository.setPlayerControlsTimeoutSeconds(it) }
        prefs["playerLiveOverlayTimeoutSeconds"]?.toIntOrNull()
            ?.let { preferencesRepository.setPlayerLiveOverlayTimeoutSeconds(it) }
        prefs["playerLiveClockEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerLiveClockEnabled(it) }
        prefs["playerMovieClockEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerMovieClockEnabled(it) }
        prefs["playerSeriesClockEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerSeriesClockEnabled(it) }
        prefs["playerLiveClockPosition"]?.let { savedPosition ->
            preferencesRepository.setPlayerLiveClockPosition(
                com.streamvault.domain.model.LiveClockPosition.fromStorage(savedPosition)
            )
        }
        prefs["playerLiveClockSize"]?.let { savedSize ->
            preferencesRepository.setPlayerLiveClockSize(
                com.streamvault.domain.model.LiveClockSize.fromStorage(savedSize)
            )
        }
        prefs["playerLiveClockFont"]?.let { savedFont ->
            preferencesRepository.setPlayerLiveClockFont(
                com.streamvault.domain.model.LiveClockFont.fromStorage(savedFont)
            )
        }
        prefs["playerNoticeTimeoutSeconds"]?.toIntOrNull()
            ?.let { preferencesRepository.setPlayerNoticeTimeoutSeconds(it) }
        prefs["playerDiagnosticsTimeoutSeconds"]?.toIntOrNull()
            ?.let { preferencesRepository.setPlayerDiagnosticsTimeoutSeconds(it) }
        prefs["playbackQualityPreferences"]?.let { encoded ->
            runCatching { gson.fromJson(encoded, PlaybackQualityPreferences::class.java)?.normalized() }
                .getOrNull()
                ?.let { preferencesRepository.setPlaybackQualityPreferences(it) }
        }
        prefs["playerWifiMaxVideoHeight"]?.toIntOrNull()?.let { savedHeight ->
            preferencesRepository.setPlayerWifiMaxVideoHeight(savedHeight.takeIf { it > 0 })
        }
        prefs["playerEthernetMaxVideoHeight"]?.toIntOrNull()?.let { savedHeight ->
            preferencesRepository.setPlayerEthernetMaxVideoHeight(savedHeight.takeIf { it > 0 })
        }
        prefs["playerTimeshiftEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerTimeshiftEnabled(it) }
        prefs["playerTimeshiftDepthMinutes"]?.toIntOrNull()
            ?.let { preferencesRepository.setPlayerTimeshiftDepthMinutes(it) }
        prefs["playerTimeshiftBackend"]?.let { savedMode ->
            com.streamvault.domain.model.TimeshiftBackendPreference.entries
                .firstOrNull { it.name == savedMode }
                ?.let { preferencesRepository.setPlayerTimeshiftBackend(it) }
        }
        prefs["defaultStopPlaybackTimerMinutes"]?.toIntOrNull()
            ?.let { preferencesRepository.setDefaultStopPlaybackTimerMinutes(it) }
        prefs["defaultIdleStandbyTimerMinutes"]?.toIntOrNull()
            ?.let { preferencesRepository.setDefaultIdleStandbyTimerMinutes(it) }
        prefs["playerRefreshRateMatchingEnabled"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPlayerRefreshRateMatchingEnabled(it) }
        prefs["preventStandbyDuringPlayback"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPreventStandbyDuringPlayback(it) }
        prefs["zapAutoRevert"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setZapAutoRevert(it) }
        // Also maps a pre-layout backup's legacy reverse toggle.
        LiveRemoteLayoutBackupCodec.decode(prefs)?.let { preferencesRepository.setLiveRemoteLayout(it) }
        prefs["autoPlayNextEpisode"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setAutoPlayNextEpisode(it) }
        prefs["autoCheckAppUpdates"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setAutoCheckAppUpdates(it) }
        prefs["autoDownloadAppUpdates"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setAutoDownloadAppUpdates(it) }
        prefs["recordingWifiOnly"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setRecordingWifiOnly(it) }
        prefs["pauseDownloadsDuringPlayback"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPauseDownloadsDuringPlayback(it) }
        prefs["phoneRotateOnPlaybackStart"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPhoneRotateOnPlaybackStart(it) }
        prefs["continuePlaybackInBackground"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setContinuePlaybackInBackground(it) }
        prefs["phonePlayerLevelGestures"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setPhonePlayerLevelGestures(it) }
        prefs["phoneDoubleTapSeekSeconds"]?.toIntOrNull()
            ?.let { preferencesRepository.setPhoneDoubleTapSeekSeconds(it) }
        prefs["recordingPaddingBeforeMinutes"]?.toIntOrNull()
            ?.let { preferencesRepository.setRecordingPaddingBeforeMinutes(it) }
        prefs["recordingPaddingAfterMinutes"]?.toIntOrNull()
            ?.let { preferencesRepository.setRecordingPaddingAfterMinutes(it) }
        prefs["isIncognitoMode"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setIncognitoMode(it) }
        prefs["hideStremioAddons"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setHideStremioAddons(it) }
        prefs["tvHomeRecommendations"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setTvHomeRecommendations(it) }
        prefs["useXtreamTextClassification"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setUseXtreamTextClassification(it) }
        prefs["xtreamBase64TextCompatibility"]?.toBooleanStrictOrNull()
            ?.let { preferencesRepository.setXtreamBase64TextCompatibility(it) }
        prefs["guideDensity"]?.takeIf { it.isNotBlank() }?.let { preferencesRepository.setGuideDensity(it) }
        prefs["guideChannelMode"]?.takeIf { it.isNotBlank() }?.let { preferencesRepository.setGuideChannelMode(it) }
        prefs["guideDefaultCategoryId"]?.toLongOrNull()?.takeUnless { skipProviderScopedReferences }?.let { categoryId ->
            if (categoryId == 0L) {
                preferencesRepository.clearGuideDefaultCategoryId()
            } else {
                preferencesRepository.setGuideDefaultCategoryId(categoryId)
            }
        }
        prefs["guideFavoritesOnly"]?.toBooleanStrictOrNull()?.let { preferencesRepository.setGuideFavoritesOnly(it) }
        prefs["guideScheduledOnly"]?.toBooleanStrictOrNull()?.let { preferencesRepository.setGuideScheduledOnly(it) }
        prefs["guideAnchorTime"]?.toLongOrNull()?.let { anchorTime ->
            if (anchorTime <= 0L) {
                preferencesRepository.clearGuideAnchorTime()
            } else {
                preferencesRepository.setGuideAnchorTime(anchorTime)
            }
        }
        prefs["promotedLiveGroupIds"]?.takeUnless { skipProviderScopedReferences }?.let { token ->
            preferencesRepository.setPromotedLiveGroupIds(
                token.split(",").mapNotNull { it.toLongOrNull() }.toSet()
            )
        }
        // D13 — restore hidden channels per provider
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("hiddenChannels_") }
            .forEach { (key, value) ->
                val providerId = key.removePrefix("hiddenChannels_").toLongOrNull() ?: return@forEach
                val ids = value.split(",").mapNotNull { it.toLongOrNull() }.toSet()
                if (keepExistingLists) {
                    preferencesRepository.addHiddenChannelIds(providerId, ids)
                } else {
                    preferencesRepository.setHiddenChannelIds(providerId, ids)
                }
            }
        // D13 — restore hidden categories per provider per content type
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("hiddenCategories_") }
            .forEach { (key, value) ->
                val rest = key.removePrefix("hiddenCategories_").split("_")
                if (rest.size < 2) return@forEach
                val providerId = rest[0].toLongOrNull() ?: return@forEach
                val type = ContentType.entries.firstOrNull { it.name == rest[1] } ?: return@forEach
                val ids = value.split(",").mapNotNull { it.toLongOrNull() }.toSet()
                if (keepExistingLists) {
                    preferencesRepository.addHiddenCategoryIds(providerId, type, ids)
                } else {
                    preferencesRepository.setHiddenCategoryIds(providerId, type, ids)
                }
            }
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("pinnedCategories_") }
            .forEach { (key, value) ->
                val rest = key.removePrefix("pinnedCategories_").split("_")
                if (rest.size < 2) return@forEach
                val providerId = rest[0].toLongOrNull() ?: return@forEach
                val type = ContentType.entries.firstOrNull { it.name == rest[1] } ?: return@forEach
                val ids = value.split(",").mapNotNull { it.toLongOrNull() }.toSet()
                preferencesRepository.setPinnedCategoryIds(providerId, type, ids)
            }
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("categorySortMode_") }
            .forEach { (key, value) ->
                val rest = key.removePrefix("categorySortMode_").split("_")
                if (rest.size < 2) return@forEach
                val providerId = rest[0].toLongOrNull() ?: return@forEach
                val type = ContentType.entries.firstOrNull { it.name == rest[1] } ?: return@forEach
                val mode = com.streamvault.domain.model.CategorySortMode.entries
                    .firstOrNull { it.name == value }
                    ?: com.streamvault.domain.model.CategorySortMode.DEFAULT
                preferencesRepository.setCategorySortMode(providerId, type, mode)
            }
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("epgTimeShift_") }
            .forEach { (key, value) ->
                key.removePrefix("epgTimeShift_").toLongOrNull()?.let { providerId ->
                    preferencesRepository.setEpgTimeShiftMinutes(providerId, value.toIntOrNull() ?: 0)
                }
            }
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("epgTimezone_") }
            .forEach { (key, value) ->
                key.removePrefix("epgTimezone_").toLongOrNull()?.let { providerId ->
                    preferencesRepository.setEpgTimezoneId(providerId, value.takeIf { lookupXmltvZone(it) != null })
                }
            }
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("liveVariantSelections_") }
            .forEach { (key, value) ->
                val providerId = key.removePrefix("liveVariantSelections_").toLongOrNull() ?: return@forEach
                val selections = value.lineSequence().mapNotNull { line ->
                    val separator = line.indexOf('=')
                    if (separator <= 0) return@mapNotNull null
                    val logicalGroupId = line.substring(0, separator).trim()
                    val rawChannelId = line.substring(separator + 1).trim().toLongOrNull()
                    if (logicalGroupId.isBlank() || rawChannelId == null) null
                    else logicalGroupId to rawChannelId
                }.toMap()
                preferencesRepository.replacePreferredLiveVariants(providerId, selections)
            }
        prefs.entries.takeUnless { skipProviderScopedReferences }.orEmpty()
            .filter { it.key.startsWith("vodVariantSelections_") }
            .forEach { (key, value) ->
                val providerId = key.removePrefix("vodVariantSelections_").toLongOrNull() ?: return@forEach
                val selections = value.lineSequence().mapNotNull { line ->
                    val separator = line.indexOf('=')
                    if (separator <= 0) return@mapNotNull null
                    val logicalGroupId = line.substring(0, separator).trim()
                    val rawItemId = line.substring(separator + 1).trim().toLongOrNull()
                    if (logicalGroupId.isBlank() || rawItemId == null) null
                    else logicalGroupId to rawItemId
                }.toMap()
                preferencesRepository.replacePreferredVodVariants(providerId, selections)
            }
    }

    private suspend fun restoreSportsSourcePreferences(prefs: Map<String, String>) {
        val validId = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
        val eventMode: SportsEventSourceMode? = prefs["sportsEventSourceMode"]
            ?.let { raw -> SportsEventSourceMode.entries.firstOrNull { it.name == raw } }
        when (eventMode) {
            SportsEventSourceMode.AUTOMATIC ->
                preferencesRepository.setEventSourcePreference(SportsEventSourcePreference.AUTOMATIC)
            SportsEventSourceMode.EPG ->
                preferencesRepository.setEventSourcePreference(SportsEventSourcePreference.EPG)
            SportsEventSourceMode.PROVIDER -> prefs["sportsEventSourceInstanceId"]
                ?.takeIf(validId::matches)
                ?.let { instanceId -> preferencesRepository.setEventSourcePreference(SportsEventSourcePreference.provider(instanceId)) }
            null -> Unit
        }

        val scoreMode: SportsScoreSourceMode? = prefs["sportsScoreSourceMode"]
            ?.let { raw -> SportsScoreSourceMode.entries.firstOrNull { it.name == raw } }
        when (scoreMode) {
            SportsScoreSourceMode.AUTOMATIC ->
                preferencesRepository.setScoreSourcePreference(SportsScoreSourcePreference.AUTOMATIC)
            SportsScoreSourceMode.OFF ->
                preferencesRepository.setScoreSourcePreference(SportsScoreSourcePreference.OFF)
            SportsScoreSourceMode.PROVIDER -> prefs["sportsScoreSourceInstanceId"]
                ?.takeIf(validId::matches)
                ?.let { instanceId -> preferencesRepository.setScoreSourcePreference(SportsScoreSourcePreference.provider(instanceId)) }
            null -> Unit
        }

        val standingsMode: SportsStandingsSourceMode? = prefs["sportsStandingsSourceMode"]
            ?.let { raw -> SportsStandingsSourceMode.entries.firstOrNull { it.name == raw } }
        when (standingsMode) {
            SportsStandingsSourceMode.AUTOMATIC ->
                preferencesRepository.setStandingsSourcePreference(SportsStandingsSourcePreference.AUTOMATIC)
            SportsStandingsSourceMode.OFF ->
                preferencesRepository.setStandingsSourcePreference(SportsStandingsSourcePreference.OFF)
            SportsStandingsSourceMode.PROVIDER -> prefs["sportsStandingsSourceInstanceId"]
                ?.takeIf(validId::matches)
                ?.let { instanceId -> preferencesRepository.setStandingsSourcePreference(SportsStandingsSourcePreference.provider(instanceId)) }
            null -> Unit
        }

        val metadataMode: SportsMetadataSourceMode? = prefs["sportsMetadataSourceMode"]
            ?.let { raw -> SportsMetadataSourceMode.entries.firstOrNull { it.name == raw } }
        when (metadataMode) {
            SportsMetadataSourceMode.AUTOMATIC ->
                preferencesRepository.setMetadataSourcePreference(SportsMetadataSourcePreference.AUTOMATIC)
            SportsMetadataSourceMode.OFF ->
                preferencesRepository.setMetadataSourcePreference(SportsMetadataSourcePreference.OFF)
            SportsMetadataSourceMode.PROVIDER -> prefs["sportsMetadataSourceInstanceId"]
                ?.takeIf(validId::matches)
                ?.let { instanceId -> preferencesRepository.setMetadataSourcePreference(SportsMetadataSourcePreference.provider(instanceId)) }
            null -> Unit
        }
    }

    private suspend fun restoreSportsProviders(
        providers: List<SportsProviderBackup>,
        credentials: List<SportsProviderCredentialsBackup>,
        conflictStrategy: BackupConflictStrategy
    ) {
        val store = checkNotNull(sportsProviderStore)
        val configsById = store.configurations().associateByTo(linkedMapOf()) { it.instanceId }
        val credentialsById = credentials.associateBy { it.instanceId }
        providers.forEach { backup ->
            val imported = backup.toSportsProviderConfig()
            val existing = configsById[imported.instanceId]
            if (existing != null && conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                return@forEach
            }
            val restoredCredentials = credentialsById[imported.instanceId]?.let { saved ->
                SportsProviderCredentials(secret = saved.secret, username = saved.username)
            }
            val existingCredentials = existing?.let { store.credentials(it.instanceId) }
            val credentialsChanged = when {
                existingCredentials == null -> restoredCredentials != null
                restoredCredentials == null -> true
                else -> existingCredentials.secret != restoredCredentials.secret ||
                    existingCredentials.username != restoredCredentials.username
            }
            if (existing != null && (existing.typeId != imported.typeId || restoredCredentials == null)) {
                store.remove(imported.instanceId)
            }
            val cacheRevision = when {
                existing == null -> 0L
                existing.typeId != imported.typeId -> 0L
                existing.toBackup() == backup && !credentialsChanged -> existing.cacheRevision
                else -> Math.addExact(existing.cacheRevision, 1L)
            }
            val config = imported.copy(cacheRevision = cacheRevision)
            store.save(config, restoredCredentials)
            configsById[config.instanceId] = config
        }
    }

    private suspend fun restoreRemoteShortcutPreferences(encoded: String) {
        val restored = runCatching {
            gson.fromJson(
                encoded,
                com.streamvault.domain.model.RemoteShortcutPreferences::class.java
            )
        }.getOrNull() ?: return
        restored.selections.forEach { (profile, buttons) ->
            buttons.forEach { (button, selection) ->
                preferencesRepository.setRemoteShortcutSelection(profile, button, selection)
            }
        }
    }

    private suspend fun restoreRoomBackedSections(
        backupData: BackupData,
        plan: BackupImportPlan,
        initialStoredProviders: List<Provider>,
        localPlaylistContent: Map<String, List<String>> = emptyMap(),
        mayRemoveLocks: Boolean
    ): RoomRestoreResult {
        var failedLocalPlaylists = 0
        // Honour the Providers toggle. Portable library/history items do not need the provider rows
        // here: they are queued in the restore ledger and apply once a matching provider exists.
        val importProviders = plan.importProviders
        val hasStremioAddonPayload = plan.importStremioAddons && backupData.stremioAddons != null
        if (!importProviders && !plan.importSavedLibrary && !plan.importPlaybackHistory && !hasStremioAddonPayload) {
            return RoomRestoreResult(
                storedProviders = initialStoredProviders,
                importedSections = emptyList(),
                skippedSections = buildList {
                    add(BackupSection.PROVIDERS.english)
                    add(BackupSection.COMBINED_M3U_PROFILES.english)
                    add(BackupSection.SAVED_LIBRARY.english)
                    add(BackupSection.PLAYBACK_HISTORY.english)
                    if (!plan.importStremioAddons || backupData.stremioAddons == null) add(BACKUP_SECTION_STREMIO_ADDONS)
                },
                unresolvedReferences = emptyList()
            )
        }

        var storedProviders = initialStoredProviders
        val importedSections = mutableListOf<String>()
        val skippedSections = mutableListOf<String>()
        val unresolvedReferences = mutableListOf<String>()

        var deviceHadActiveProvider = false
        var applyBackupActiveProvider = false
        var restoredActiveProviderId: Long? = null

        transactionRunner.inTransaction {
            if (importProviders) {
                backupData.providers?.let { providers ->
                    // Read inside the transaction so a restore that committed earlier is visible.
                    storedProviders = loadStoredProviders()
                    // SET-30: the backup's active provider only wins when the user imported preferences
                    // and did not ask to keep existing data. A device with no active provider (fresh
                    // install) still adopts it, otherwise the restore would leave nothing selected.
                    deviceHadActiveProvider = storedProviders.any { it.isActive }
                    applyBackupActiveProvider = shouldApplyBackupActiveProvider(
                        importPreferences = plan.importPreferences,
                        conflictStrategy = plan.conflictStrategy,
                        deviceHadActiveProvider = deviceHadActiveProvider
                    )
                    val keepDeviceActiveFlags = deviceHadActiveProvider && !applyBackupActiveProvider
                    providers.forEach { backupProvider ->
                        val existing = storedProviders
                            .filter { it.type == backupProvider.type }
                            .findMatchingProvider(
                                serverUrl = backupProvider.serverUrl,
                                username = backupProvider.username,
                                stalkerMacAddress = backupProvider.stalkerMacAddress
                            )
                        if (existing != null && plan.conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                            return@forEach
                        }
                        val embeddedPlaylist = backupProvider.takeIf { it.type == ProviderType.M3U }
                            ?.let { localPlaylistContent[normalizeProviderServerUrl(it.serverUrl)] }
                        val provider = if (embeddedPlaylist == null) {
                            backupProvider
                        } else {
                            // The backup is untrusted: write into this device's own storage only, and
                            // never restore a provider whose playlist file could not be recreated.
                            restoreLocalPlaylistFile(backupProvider, embeddedPlaylist)
                                ?: run {
                                    failedLocalPlaylists += 1
                                    return@forEach
                                }
                        }
                        val restoredProvider = provider.copy(
                            id = existing?.id ?: 0L,
                            stalkerCatalogMode = if (backupData.version < 9) {
                                StalkerCatalogMode.ON_DEMAND
                            } else {
                                provider.stalkerCatalogMode
                            },
                            stalkerProtocolPreference = if (backupData.version < 10) {
                                StalkerProtocolPreference.AUTO
                            } else provider.stalkerProtocolPreference,
                            stalkerRequestedProfileId = if (backupData.version < 10) {
                                StalkerCompatibilityRegistry.idForLegacyPreset(provider.stalkerMagPreset)
                            } else provider.stalkerRequestedProfileId,
                            stalkerLearnedProfileId = if (backupData.version < 10) {
                                StalkerCompatibilityRegistry.idForLegacyPreset(provider.stalkerMagPreset)
                            } else provider.stalkerLearnedProfileId,
                            stalkerProfileRevision = if (backupData.version < 10) {
                                StalkerCompatibilityRegistry.REVISION
                            } else provider.stalkerProfileRevision,
                            stalkerProfileVerification = if (backupData.version < 10) {
                                StalkerProfileVerification.VERIFIED
                            } else provider.stalkerProfileVerification,
                            stalkerProtocolFamily = if (backupData.version < 10) {
                                StalkerProtocolFamily.CLASSIC_MAG
                            } else provider.stalkerProtocolFamily,
                            stalkerLastBootstrapRecipe = StalkerBootstrapRecipe.GENERIC_SAFE,
                            stalkerLastPlaybackMode = null,
                            stalkerTransportMode = StalkerTransportMode.AUTO_STRICT,
                            stalkerTransportOrigin = "",
                            stalkerTlsSpkiSha256 = "",
                            stalkerTransportConsentAt = 0L,
                            isActive = if (keepDeviceActiveFlags) {
                                // Never let a backup flag flip the device's current active selection.
                                existing?.isActive ?: false
                            } else if (
                                provider.type == ProviderType.STALKER_PORTAL &&
                                provider.serverUrl.startsWith("http://", ignoreCase = true)
                            ) {
                                false
                            } else {
                                provider.isActive
                            },
                            status = if (
                                provider.type == ProviderType.STALKER_PORTAL &&
                                provider.serverUrl.startsWith("http://", ignoreCase = true)
                            ) {
                                ProviderStatus.PARTIAL
                            } else {
                                provider.status
                            }
                        )
                        val restoredEntity = restoredProvider.toSecureEntityForBackup(credentialCrypto)
                        val restoredId = if (existing == null) {
                            providerDao.insert(restoredEntity)
                        } else {
                            providerDao.update(restoredEntity)
                            existing.id
                        }
                        persistRestoredProvider(restoredId, restoredProvider.copy(id = restoredId))
                        if (existing == null) {
                            // Later duplicates in the same backup must match the row just inserted.
                            storedProviders = loadStoredProviders()
                        }
                    }
                    storedProviders = loadStoredProviders()
                    if (applyBackupActiveProvider) {
                        backupData.preferences
                            ?.get("lastActiveProviderId")
                            ?.toLongOrNull()
                            ?.let { backupProviderId ->
                                resolveProviderIdMap(storedProviders, providers)[backupProviderId]
                            }
                            ?.let { resolvedProviderId ->
                                providerDao.setActive(resolvedProviderId)
                                restoredActiveProviderId = resolvedProviderId
                            }
                    }
                    backupData.combinedM3uProfiles?.let { profiles ->
                        unresolvedReferences += restoreCombinedM3uProfiles(
                            profiles = profiles,
                            activeLiveSource = backupData.activeLiveSource.takeIf { applyBackupActiveProvider },
                            storedProviders = storedProviders,
                            conflictStrategy = plan.conflictStrategy
                        )
                    }
                    importedSections += BackupSection.PROVIDERS.english
                    if (backupData.combinedM3uProfiles != null) importedSections += BackupSection.COMBINED_M3U_PROFILES.english
                } ?: run { skippedSections += BackupSection.PROVIDERS.english }
                backupData.epgSources?.let { sources ->
                    val dao = epgSourceDao
                    if (dao == null) {
                        skippedSections += BackupSection.EPG_SOURCES.english
                    } else {
                        sources.forEach { source ->
                            val existing = dao.getByUrl(source.url)
                            if (existing != null && plan.conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                                return@forEach
                            }
                            val entity = source.copy(
                                id = existing?.id ?: 0L,
                                lastRefreshAt = 0L,
                                lastSuccessAt = 0L,
                                lastError = null,
                                etag = null,
                                lastModifiedHeader = null
                            ).toEntity()
                            if (existing == null) dao.insert(entity) else dao.update(entity)
                        }
                        importedSections += BackupSection.EPG_SOURCES.english
                    }
                }
                backupData.providerEpgAssignments?.let { assignments ->
                    unresolvedReferences += restoreProviderEpgAssignments(
                        assignments = assignments,
                        backupProviders = backupData.providers.orEmpty(),
                        storedProviders = storedProviders,
                        conflictStrategy = plan.conflictStrategy
                    )
                    importedSections += BackupSection.PROVIDER_EPG_ASSIGNMENTS.english
                }
                backupData.manualEpgMappings?.let { mappings ->
                    unresolvedReferences += restoreManualEpgMappings(
                        mappings = mappings,
                        backupProviders = backupData.providers.orEmpty(),
                        storedProviders = storedProviders,
                        conflictStrategy = plan.conflictStrategy
                    )
                    importedSections += BackupSection.MANUAL_EPG_MAPPINGS.english
                }
                backupData.m3uClassificationOverrides?.let { overrides ->
                    unresolvedReferences += restoreM3uClassification(
                        overrides = overrides,
                        rules = backupData.m3uClassificationRules.orEmpty(),
                        backupProviders = backupData.providers.orEmpty(),
                        storedProviders = storedProviders,
                        conflictStrategy = plan.conflictStrategy
                    )
                    importedSections += BackupSection.M3U_CLASSIFICATION.english
                } ?: backupData.m3uClassificationRules?.let { rules ->
                    unresolvedReferences += restoreM3uClassification(
                        overrides = emptyList(),
                        rules = rules,
                        backupProviders = backupData.providers.orEmpty(),
                        storedProviders = storedProviders,
                        conflictStrategy = plan.conflictStrategy
                    )
                    importedSections += BackupSection.M3U_CLASSIFICATION.english
                }
                backupData.programReminders?.let { reminders ->
                    unresolvedReferences += restoreProgramReminders(
                        reminders = reminders,
                        storedProviders = storedProviders,
                        conflictStrategy = plan.conflictStrategy
                    )
                    importedSections += BackupSection.PROGRAM_REMINDERS.english
                }
            } else {
                skippedSections += BackupSection.PROVIDERS.english
                if (backupData.combinedM3uProfiles != null) skippedSections += BackupSection.COMBINED_M3U_PROFILES.english
                if (!backupData.epgSources.isNullOrEmpty()) skippedSections += BackupSection.EPG_SOURCES.english
                if (backupData.providerEpgAssignments != null) skippedSections += BackupSection.PROVIDER_EPG_ASSIGNMENTS.english
                if (backupData.manualEpgMappings != null) skippedSections += BackupSection.MANUAL_EPG_MAPPINGS.english
                if (backupData.m3uClassificationOverrides != null || backupData.m3uClassificationRules != null) {
                    skippedSections += BackupSection.M3U_CLASSIFICATION.english
                }
                if (backupData.programReminders != null) skippedSections += BackupSection.PROGRAM_REMINDERS.english
            }

            if (plan.importSavedLibrary) {
                unresolvedReferences += restoreSavedLibrary(
                    backupData = backupData,
                    storedProviders = storedProviders,
                    conflictStrategy = plan.conflictStrategy,
                    mayRemoveLocks = mayRemoveLocks
                )
                importedSections += BackupSection.SAVED_LIBRARY.english
            } else {
                skippedSections += BackupSection.SAVED_LIBRARY.english
            }

            if (plan.importPlaybackHistory) {
                var importedHistory = false
                backupData.playbackHistory?.let { history ->
                    unresolvedReferences += restorePlaybackHistory(
                        history = history,
                        storedProviders = storedProviders,
                        backupProviders = backupData.providers.orEmpty(),
                        conflictStrategy = plan.conflictStrategy
                    )
                    importedHistory = true
                }
                backupData.stremioPlaybackHistory?.let { history ->
                    restoreStremioPlaybackHistory(history, plan.conflictStrategy)
                    importedHistory = true
                }
                if (importedHistory || backupData.portablePlaybackHistory != null) {
                    importedSections += BackupSection.PLAYBACK_HISTORY.english
                } else {
                    skippedSections += BackupSection.PLAYBACK_HISTORY.english
                }
            } else {
                skippedSections += BackupSection.PLAYBACK_HISTORY.english
            }

            if (plan.importStremioAddons) {
                backupData.stremioAddons?.let { addons ->
                    restoreStremioAddons(addons, plan.conflictStrategy)
                    importedSections += BACKUP_SECTION_STREMIO_ADDONS
                } ?: run { skippedSections += BACKUP_SECTION_STREMIO_ADDONS }
            } else {
                skippedSections += BACKUP_SECTION_STREMIO_ADDONS
            }
        }

        // Keep the last-active id and Live TV source in step with the DAO flag, as activateProviderState
        // does elsewhere. DataStore is not transactional, so this runs once the Room commit succeeded.
        restoredActiveProviderId?.let { activeId ->
            preferencesRepository.setLastActiveProviderId(activeId)
            val restoredCombinedSource = backupData.combinedM3uProfiles != null && backupData.activeLiveSource != null
            if (!restoredCombinedSource) {
                preferencesRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(activeId))
            }
        }

        return RoomRestoreResult(
            storedProviders = storedProviders,
            importedSections = importedSections,
            skippedSections = skippedSections,
            unresolvedReferences = unresolvedReferences,
            failedLocalPlaylists = failedLocalPlaylists
        )
    }

    /**
     * Recreates a local playlist file from the backup and returns [provider] pointing at it, or
     * null when the content is invalid or cannot be written.
     */
    private fun restoreLocalPlaylistFile(provider: Provider, chunks: List<String>): Provider? {
        val filesDir = runCatching { context.filesDir }.getOrNull() ?: return null
        val text = LocalPlaylistBackup.assemble(chunks) ?: return null
        val url = LocalPlaylistBackup.restore(filesDir, provider.m3uUrl.ifBlank { provider.serverUrl }, text)
            ?: return null
        return provider.copy(serverUrl = url, m3uUrl = url)
    }

    /** Embedded playlist files keyed by the stable identity of the playlist URL they belong to. */
    private fun BackupData.localPlaylistContentByIdentity(): Map<String, List<String>> =
        providerSnapshots.orEmpty().mapNotNull { snapshot ->
            val content = snapshot.localPlaylistContent ?: return@mapNotNull null
            val url = snapshot.m3uConfig?.playlistUrl ?: return@mapNotNull null
            normalizeProviderServerUrl(url) to content
        }.toMap()

    private suspend fun restoreProviderEpgAssignments(
        assignments: List<ProviderEpgAssignmentBackup>,
        backupProviders: List<Provider>,
        storedProviders: List<Provider>,
        conflictStrategy: BackupConflictStrategy
    ): List<String> {
        val assignmentDao = providerEpgSourceDao
            ?: return listOf("Provider EPG assignment storage is unavailable")
        val sourceDao = epgSourceDao
            ?: return listOf("EPG source storage is unavailable for provider assignments")
        val unresolved = mutableListOf<String>()
        val byProvider = assignments.groupBy { it.provider }
        val providerReferences = (byProvider.keys + backupProviders.map { it.toBackupProviderReference() }).distinct()
        providerReferences.forEach { reference ->
            val provider = storedProviders.findUnambiguousPortableProvider(reference)
            if (provider == null) {
                if (byProvider[reference].orEmpty().isNotEmpty()) {
                    unresolved += reference.unresolvedLabel("Provider EPG assignment provider")
                }
                return@forEach
            }
            val resolved = mutableListOf<ProviderEpgSourceEntity>()
            var providerComplete = true
            byProvider[reference].orEmpty().forEach { assignment ->
                val source = sourceDao.getByUrl(assignment.sourceUrl)
                if (source == null) {
                    providerComplete = false
                    unresolved += "EPG source ${assignment.sourceUrl} was not found for ${reference.serverUrl}"
                } else {
                    resolved += ProviderEpgSourceEntity(
                        providerId = provider.id,
                        epgSourceId = source.id,
                        priority = assignment.priority,
                        enabled = assignment.enabled
                    )
                }
            }
            if (!providerComplete && conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) return@forEach
            if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
                assignmentDao.deleteByProvider(provider.id)
            }
            resolved.forEach { assignmentDao.insert(it) }
        }
        return unresolved
    }

    private suspend fun restoreManualEpgMappings(
        mappings: List<ManualEpgMappingBackup>,
        backupProviders: List<Provider>,
        storedProviders: List<Provider>,
        conflictStrategy: BackupConflictStrategy
    ): List<String> {
        val mappingDao = channelEpgMappingDao
            ?: return listOf("Manual EPG mapping storage is unavailable")
        val sourceDao = epgSourceDao
            ?: return listOf("EPG source storage is unavailable for manual mappings")
        val unresolved = mutableListOf<String>()
        val byProvider = mappings.groupBy { it.channel.provider }
        val providerReferences = (byProvider.keys + backupProviders.map { it.toBackupProviderReference() }).distinct()
        providerReferences.forEach { reference ->
            val provider = storedProviders.findUnambiguousPortableProvider(reference)
            if (provider == null) {
                if (byProvider[reference].orEmpty().isNotEmpty()) {
                    unresolved += reference.unresolvedLabel("Manual EPG mapping provider")
                }
                return@forEach
            }
            val localChannels = channelDao.getByProviderSync(provider.id)
            val resolved = mutableListOf<ChannelEpgMappingEntity>()
            var providerComplete = true
            byProvider[reference].orEmpty().forEach { mapping ->
                val channel = localChannels.resolvePortableChannel(mapping.channel)
                if (channel == null) {
                    providerComplete = false
                    unresolved += mapping.channel.unresolvedLabel("Manual EPG mapping channel")
                    return@forEach
                }
                val sourceId = mapping.sourceUrl?.let { sourceUrl ->
                    sourceDao.getByUrl(sourceUrl)?.id ?: run {
                        providerComplete = false
                        unresolved += "EPG source $sourceUrl was not found for manual mapping"
                        null
                    }
                }
                if (mapping.sourceUrl != null && sourceId == null) return@forEach
                resolved += ChannelEpgMappingEntity(
                    providerChannelId = channel.id,
                    providerId = provider.id,
                    sourceType = mapping.sourceType,
                    epgSourceId = sourceId,
                    xmltvChannelId = mapping.xmltvChannelId,
                    matchType = mapping.matchType,
                    confidence = mapping.confidence,
                    source = mapping.source,
                    isManualOverride = true
                )
            }
            if (providerComplete && conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
                mappingDao.getForProvider(provider.id)
                    .filter { it.storedPin() != null && it.providerChannelId !in resolved.map { item -> item.providerChannelId } }
                    .forEach { mappingDao.deleteForChannel(provider.id, it.providerChannelId) }
            } else if (!providerComplete && conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
                return@forEach
            }
            resolved.forEach { mappingDao.upsert(it) }
        }
        return unresolved
    }

    private suspend fun restoreM3uClassification(
        overrides: List<M3uClassificationOverrideBackup>,
        rules: List<M3uClassificationRuleBackup>,
        backupProviders: List<Provider>,
        storedProviders: List<Provider>,
        conflictStrategy: BackupConflictStrategy
    ): List<String> {
        val classificationDao = m3uClassificationDao
            ?: return listOf("M3U classification storage is unavailable")
        val unresolved = mutableListOf<String>()
        val providerReferences = (
            overrides.map { it.provider } +
                rules.map { it.provider } +
                backupProviders.filter { it.type == ProviderType.M3U }.map { it.toBackupProviderReference() }
            ).distinct()
        val overridesByProvider = overrides.groupBy { it.provider }
        val rulesByProvider = rules.groupBy { it.provider }
        providerReferences.forEach { reference ->
            val provider = storedProviders.findUnambiguousPortableProvider(reference)
            if (provider == null) {
                if (overridesByProvider[reference].orEmpty().isNotEmpty() || rulesByProvider[reference].orEmpty().isNotEmpty()) {
                    unresolved += reference.unresolvedLabel("M3U classification provider")
                }
                return@forEach
            }
            if (provider.type != ProviderType.M3U) {
                unresolved += "${reference.unresolvedLabel("M3U classification provider")} is not an M3U provider"
                return@forEach
            }
            if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
                classificationDao.deleteOverridesByProvider(provider.id)
                classificationDao.deleteCategoryRulesByProvider(provider.id)
            }
            overridesByProvider[reference].orEmpty().forEach { override ->
                classificationDao.upsertOverride(
                    M3uClassificationOverrideEntity(
                        providerId = provider.id,
                        sourceKey = override.sourceKey,
                        streamId = override.streamId,
                        targetType = override.targetType,
                        groupKey = override.groupKey,
                        seriesKey = override.seriesKey,
                        seriesName = override.seriesName,
                        seasonNumber = override.seasonNumber,
                        episodeNumber = override.episodeNumber,
                        episodeTitle = override.episodeTitle
                    )
                )
            }
            rulesByProvider[reference].orEmpty().forEach { rule ->
                classificationDao.upsertCategoryRule(
                    M3uCategoryClassificationRuleEntity(
                        providerId = provider.id,
                        groupKey = rule.groupKey,
                        targetType = rule.targetType
                    )
                )
            }
        }
        return unresolved
    }

    private suspend fun restoreProgramReminders(
        reminders: List<ProgramReminderBackup>,
        storedProviders: List<Provider>,
        conflictStrategy: BackupConflictStrategy
    ): List<String> {
        val reminderManager = programReminderManager
            ?: return listOf("Program reminder storage is unavailable")
        val unresolved = mutableListOf<String>()
        reminders.forEach { reminder ->
            val provider = storedProviders.findUnambiguousPortableProvider(reminder.provider)
            if (provider == null) {
                unresolved += reminder.provider.unresolvedLabel("Program reminder provider")
                return@forEach
            }
            if (reminder.programStartTime <= System.currentTimeMillis()) return@forEach
            if (conflictStrategy == BackupConflictStrategy.KEEP_EXISTING && reminderManager.isReminderScheduled(
                    providerId = provider.id,
                    channelId = reminder.channelId,
                    programTitle = reminder.programTitle,
                    programStartTime = reminder.programStartTime
                )
            ) {
                return@forEach
            }
            when (val result = reminderManager.scheduleReminder(
                providerId = provider.id,
                channelId = reminder.channelId,
                channelName = reminder.channelName,
                program = Program(
                    channelId = reminder.channelId,
                    title = reminder.programTitle,
                    startTime = reminder.programStartTime,
                    endTime = reminder.programStartTime + 60_000L,
                    providerId = provider.id
                ),
                leadTimeMinutes = reminder.leadTimeMinutes
            )) {
                is Result.Success -> Unit
                is Result.Error -> unresolved += "Program reminder '${reminder.programTitle}' could not be restored: ${result.message}"
                Result.Loading -> unresolved += "Program reminder '${reminder.programTitle}' did not finish restoring"
            }
        }
        return unresolved
    }

    internal suspend fun restoreCombinedM3uProfiles(
        profiles: List<CombinedM3uProfileBackup>,
        activeLiveSource: ActiveLiveSourceBackup?,
        storedProviders: List<Provider>,
        conflictStrategy: BackupConflictStrategy
    ): List<String> {
        val profileDao = combinedM3uProfileDao
            ?: return listOf("Combined M3U profile storage is unavailable")
        val memberDao = combinedM3uProfileMemberDao
            ?: return listOf("Combined M3U profile member storage is unavailable")
        val unresolved = mutableListOf<String>()
        val restoredProfileIdsByName = linkedMapOf<String, Long>()
        var existingProfiles = profileDao.getAll().first()

        profiles.forEach { backup ->
            val legacyIdentity = backup.identityKey?.matches(Regex("legacy-combined-[0-9]+")) == true
            val existing = if (legacyIdentity) {
                val sourceMembers = backup.members.sortedBy { it.priority }.map { it.provider }
                if (sourceMembers.isEmpty()) null else {
                    val matches = mutableListOf<CombinedM3uProfileEntity>()
                    for (candidate in existingProfiles.filter { it.name.equals(backup.name, ignoreCase = true) }) {
                        val references = memberDao.getForProfileSync(candidate.id).sortedBy { it.priority }
                            .mapNotNull { member -> storedProviders.firstOrNull { it.id == member.providerId }?.toBackupProviderReference() }
                        if (references == sourceMembers) matches += candidate
                    }
                    matches.singleOrNull()
                }
            } else backup.identityKey?.takeIf { it.isNotBlank() }
                ?.let { identity -> existingProfiles.firstOrNull { it.identityKey == identity } }
                ?: existingProfiles.firstOrNull { it.name.equals(backup.name, ignoreCase = true) }
            if (legacyIdentity && existing?.identityKey?.matches(Regex("legacy-combined-[0-9]+")) == true) {
                unresolved += context.getString(R.string.backup_live_order_restore_issue)
                return@forEach
            }
            val profileId = if (existing != null && conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                existing.id
            } else {
                val now = System.currentTimeMillis()
                val entity = CombinedM3uProfileEntity(
                    id = existing?.id ?: 0L,
                    identityKey = backup.identityKey?.takeIf { it.isNotBlank() && !legacyIdentity }
                        ?: existing?.identityKey
                        ?: java.util.UUID.randomUUID().toString(),
                    name = backup.name,
                    enabled = backup.enabled,
                    createdAt = backup.createdAt.takeIf { it > 0L } ?: existing?.createdAt ?: now,
                    updatedAt = backup.updatedAt.takeIf { it > 0L } ?: now,
                    mergeLiveCategories = backup.mergeLiveCategories ?: true,
                    includeMovies = backup.includeMovies ?: false,
                    includeSeries = backup.includeSeries ?: false
                )
                val id = if (existing == null) profileDao.insert(entity) else {
                    profileDao.update(entity)
                    existing.id
                }
                val members = backup.members.mapNotNull { member ->
                    val provider = storedProviders.findUnambiguousPortableProvider(member.provider)
                    if (provider == null) {
                        unresolved += "Combined M3U profile '${backup.name}' provider ${member.provider.serverUrl}/${member.provider.username} was not found"
                        null
                    } else {
                        CombinedM3uProfileMemberEntity(
                            profileId = id,
                            providerId = provider.id,
                            priority = member.priority,
                            enabled = member.enabled
                        )
                    }
                }
                memberDao.replacePriorities(id, members)
                id
            }
            restoredProfileIdsByName.putIfAbsent(backup.name.lowercase(), profileId)
            existingProfiles = profileDao.getAll().first()
        }

        activeLiveSource?.let { source ->
            when (source.type.lowercase()) {
                "provider" -> {
                    val provider = source.provider?.let { storedProviders.findUnambiguousPortableProvider(it) }
                    if (provider == null) {
                        unresolved += "Active live source provider was not found"
                    } else {
                        preferencesRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(provider.id))
                    }
                }
                "combined_m3u" -> {
                    val allProfiles = profileDao.getAll().first()
                    val legacyIdentity = source.combinedProfileIdentityKey
                        ?.matches(Regex("legacy-combined-[0-9]+")) == true
                    val exactIdentity = source.combinedProfileIdentityKey?.takeUnless { legacyIdentity }?.let { key ->
                        allProfiles.firstOrNull { it.identityKey == key }
                    }
                    val profilesByName = allProfiles
                        .filter { profile -> profile.name.equals(source.combinedProfileName, true) }
                    val profileByMembers = if (source.combinedProfileProviders.isEmpty()) {
                        null
                    } else {
                        profilesByName.filter { profile ->
                            val localProviders = memberDao.getForProfileSync(profile.id)
                                .sortedWith(compareBy({ member -> member.priority }, { member -> member.id }))
                                .mapNotNull { member ->
                                    storedProviders.firstOrNull { provider -> provider.id == member.providerId }
                                        ?.toBackupProviderReference()
                                }
                            localProviders == source.combinedProfileProviders &&
                                (!legacyIdentity || !profile.identityKey.matches(Regex("legacy-combined-[0-9]+")))
                        }.singleOrNull()
                    }
                    val profileId = exactIdentity?.id ?: profileByMembers?.id
                        ?: if (legacyIdentity) null else {
                            source.combinedProfileName?.let { restoredProfileIdsByName[it.lowercase()] }
                                ?: profilesByName.singleOrNull()?.id
                        }
                    if (profileId == null) {
                        unresolved += "Active combined M3U profile '${source.combinedProfileName.orEmpty()}' was not found"
                    } else {
                        preferencesRepository.setActiveLiveSource(ActiveLiveSource.CombinedM3uSource(profileId))
                    }
                }
                else -> unresolved += "Unknown active live source type '${source.type}'"
            }
        }
        return unresolved
    }

    private suspend fun restoreSavedLibrary(
        backupData: BackupData,
        storedProviders: List<Provider>,
        conflictStrategy: BackupConflictStrategy,
        mayRemoveLocks: Boolean
    ): List<String> {
        val unresolvedReferences = mutableListOf<String>()
        val providerIdMap = resolveProviderIdMap(storedProviders, backupData.providers.orEmpty())
        val groupIdMap = mutableMapOf<Long, Long>()
        val blockedReplaceScopes = mutableSetOf<Pair<Long, ContentType>>()
        if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
            backupData.favorites.orEmpty().forEach { favorite ->
                val resolvedProviderId = providerIdMap[favorite.providerId]
                if (resolvedProviderId == null) return@forEach
                val scope = resolvedProviderId to favorite.contentType
                if (favorite.groupId != null && backupData.virtualGroups.orEmpty().none { it.id == favorite.groupId }) {
                    blockedReplaceScopes += scope
                    unresolvedReferences += "Favorite ${favorite.contentType} refers to missing group ${favorite.groupId}"
                } else if (resolvePortableContentId(
                        providerId = resolvedProviderId,
                        contentType = favorite.contentType,
                        remoteContentId = favorite.remoteContentId,
                        legacyContentId = favorite.contentId
                    ) == null
                ) {
                    blockedReplaceScopes += scope
                    unresolvedReferences += "Favorite ${favorite.contentType} ${favorite.remoteContentId} could not be matched"
                }
            }
        }
        if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
            val replaceScopes = buildSet<Pair<Long, ContentType>> {
                backupData.virtualGroups.orEmpty().forEach { group ->
                    providerIdMap[group.providerId]?.let { providerId ->
                        add(providerId to group.contentType)
                    }
                }
                backupData.favorites.orEmpty().forEach { favorite ->
                    providerIdMap[favorite.providerId]?.let { providerId ->
                        add(providerId to favorite.contentType)
                    }
                }
            }
            replaceScopes.filterNot { it in blockedReplaceScopes }.forEach { (providerId, contentType) ->
                favoriteDao.deleteByProviderAndType(providerId, contentType.name)
                if (backupData.virtualGroups != null) {
                    virtualGroupDao.deleteByProviderAndType(providerId, contentType.name)
                }
            }
        }
        backupData.virtualGroups?.let { groups ->
            val existingGroups = buildList {
                if (conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                    providerIdMap.values.distinct().forEach { providerId ->
                        addAll(virtualGroupDao.getByType(providerId, "LIVE").first())
                        addAll(virtualGroupDao.getByType(providerId, "MOVIE").first())
                        addAll(virtualGroupDao.getByType(providerId, "SERIES").first())
                    }
                }
            }
            groups.forEach { group ->
                val resolvedProviderId = providerIdMap[group.providerId]
                if (resolvedProviderId == null) {
                    unresolvedReferences += "Group ${group.name} provider ${group.providerId} could not be matched"
                    return@forEach
                }
                if (resolvedProviderId to group.contentType in blockedReplaceScopes) {
                    return@forEach
                }
                val conflict = existingGroups.firstOrNull {
                    it.providerId == resolvedProviderId &&
                        it.name.equals(group.name, ignoreCase = true) &&
                        it.contentType == group.contentType
                }
                if (conflict != null && conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                    groupIdMap[group.id] = conflict.id
                    return@forEach
                }
                val insertedId = virtualGroupDao.insert(
                    group.copy(
                        id = 0L,
                        providerId = resolvedProviderId,
                        identityKey = group.identityKey.orEmpty().takeIf(String::isNotBlank)
                            ?: java.util.UUID.randomUUID().toString()
                    ).toEntity()
                )
                groupIdMap[group.id] = insertedId
            }
        }

        backupData.favorites?.let { favorites ->
            favorites.forEach { favorite ->
                val resolvedProviderId = providerIdMap[favorite.providerId]
                if (resolvedProviderId == null) {
                    unresolvedReferences += "Favorite provider ${favorite.providerId} could not be matched"
                    return@forEach
                }
                if (resolvedProviderId to favorite.contentType in blockedReplaceScopes) {
                    return@forEach
                }
                val resolvedGroupId = favorite.groupId?.let { groupId ->
                    groupIdMap[groupId] ?: run {
                        unresolvedReferences += "Favorite ${favorite.contentType} refers to missing group $groupId"
                        return@forEach
                    }
                }
                val resolvedContentId = resolvePortableContentId(
                    providerId = resolvedProviderId,
                    contentType = favorite.contentType,
                    remoteContentId = favorite.remoteContentId,
                    legacyContentId = favorite.contentId
                )
                if (resolvedContentId == null) {
                    unresolvedReferences += "Favorite ${favorite.contentType} ${favorite.remoteContentId} could not be matched"
                    return@forEach
                }
                val existing = favoriteDao.get(
                    providerId = resolvedProviderId,
                    contentId = resolvedContentId,
                    contentType = favorite.contentType.name,
                    groupId = resolvedGroupId
                )
                if (existing != null && conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                    return@forEach
                }
                favoriteDao.insert(
                    favorite.copy(
                        id = 0L,
                        providerId = resolvedProviderId,
                        contentId = resolvedContentId,
                        groupId = resolvedGroupId
                    ).toEntity()
                )
            }
        }

        val categoriesByProviderId = mutableMapOf<Long, List<com.streamvault.domain.model.Category>>()
        val protectedByScope = mutableMapOf<Pair<Long, ContentType>, MutableSet<Long>>()
        val blockedProtectionScopes = mutableSetOf<Pair<Long, ContentType>>()
        backupData.protectedCategories?.forEach { protectedCategory ->
            val provider = storedProviders.findMatchingProvider(
                serverUrl = protectedCategory.providerServerUrl,
                username = protectedCategory.providerUsername,
                stalkerMacAddress = protectedCategory.providerStalkerMacAddress,
                providerType = protectedCategory.providerType
            )
            if (provider == null) {
                unresolvedReferences += "Protected category provider ${protectedCategory.providerServerUrl} was not found"
                return@forEach
            }
            val scope = provider.id to protectedCategory.type
            val categories = categoriesByProviderId.getOrPut(provider.id) {
                categoryRepository.getCategories(provider.id).first()
            }
            val resolvedCategory = categories.firstOrNull {
                it.type == protectedCategory.type && it.id == protectedCategory.categoryId
            } ?: categories.firstOrNull {
                it.type == protectedCategory.type &&
                    it.name.equals(protectedCategory.categoryName, ignoreCase = true)
            } ?: legacyM3uPrimaryGroupName(protectedCategory.categoryName)
                ?.takeIf { provider.type == ProviderType.M3U }
                ?.let { primary ->
                    // A 1.2.8 backup locked "Sports;HD"; 1.2.9 lists those channels under "Sports".
                    categories.filter {
                        it.type == protectedCategory.type && it.name.equals(primary, ignoreCase = true)
                    }.singleOrNull()
                }
            if (resolvedCategory == null) {
                val placeholderDao = categoryDao
                if (placeholderDao == null) {
                    blockedProtectionScopes += scope
                    unresolvedReferences += "Protected category '${protectedCategory.categoryName}' was not found for ${provider.serverUrl}"
                    return@forEach
                }
                // Provider rows may have been deleted before import. Create the remote
                // category shell now so the first catalog sync can update it in place and
                // retain the user's protection choice.
                placeholderDao.insertAll(
                    listOf(
                        CategoryEntity(
                            categoryId = protectedCategory.categoryId,
                            name = protectedCategory.categoryName,
                            type = protectedCategory.type,
                            providerId = provider.id,
                            isUserProtected = true
                        )
                    )
                )
            }
            protectedByScope.getOrPut(scope) { linkedSetOf() } +=
                (resolvedCategory?.id ?: protectedCategory.categoryId)
        }
        protectedByScope.forEach { (scope, categoryIds) ->
            if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING && scope in blockedProtectionScopes) {
                return@forEach
            }
            val (providerId, type) = scope
            val categories = categoriesByProviderId[providerId].orEmpty()
            if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING && mayRemoveLocks) {
                categories.filter { it.type == type && it.isUserProtected && it.id !in categoryIds }
                    .forEach { category ->
                        categoryRepository.setCategoryProtection(
                            providerId = providerId,
                            categoryId = category.id,
                            type = type,
                            isProtected = false
                        )
                    }
            }
            categoryIds.forEach { categoryId ->
                val current = categories.firstOrNull { it.id == categoryId && it.type == type }
                if (conflictStrategy != BackupConflictStrategy.KEEP_EXISTING || current?.isUserProtected != true) {
                    categoryRepository.setCategoryProtection(
                        providerId = providerId,
                        categoryId = categoryId,
                        type = type,
                        isProtected = true
                    )
                }
            }
        }
        return unresolvedReferences
    }

    private suspend fun resolvePortableContentId(
        providerId: Long,
        contentType: ContentType,
        remoteContentId: String?,
        legacyContentId: Long
    ): Long? {
        if (remoteContentId == null) {
            // Legacy favorites carry only the source database row id and no name/URL hints, so a
            // row found by that id cannot be verified on this install. Leave it unresolved.
            return null
        }
        return when (contentType) {
            ContentType.LIVE -> remoteContentId.toLongOrNull()?.let { channelDao.getByStreamId(providerId, it)?.id }
            ContentType.MOVIE -> remoteContentId.toLongOrNull()?.let { movieDao.getByStreamId(providerId, it)?.id }
            ContentType.SERIES -> resolveSeries(providerId, remoteContentId)?.id
            ContentType.SERIES_EPISODE,
            ContentType.VOD -> null
        }
    }

    private suspend fun resolveSeries(providerId: Long, remoteSeriesId: String): com.streamvault.data.local.entity.SeriesEntity? =
        portableHistoryResolver.resolveSeries(providerId, remoteSeriesId)

    private fun resolveProviderIdMap(
        storedProviders: List<Provider>,
        backupProviders: List<com.streamvault.domain.model.LegacyProvider>
    ): Map<Long, Long> = backupProviders.mapNotNull { provider ->
        storedProviders.findMatchingProvider(
            serverUrl = provider.serverUrl,
            username = provider.username,
            stalkerMacAddress = provider.stalkerMacAddress,
            providerType = provider.type
        )?.let { stored ->
            provider.id to stored.id
        }
    }.toMap()

    private suspend fun restoreStremioAddons(
        addons: List<StremioAddonBackup>,
        conflictStrategy: BackupConflictStrategy
    ) {
        val dao = stremioAddonDao ?: error("Stremio addon storage is unavailable")
        addons.forEach { backup ->
            val existing = dao.getByInstallUrl(backup.installUrl)
            if (existing != null && conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) return@forEach
            val restored = backup.toEntity(id = existing?.id ?: 0L)
            if (existing == null) dao.insert(restored) else dao.update(restored)
        }
    }

    private suspend fun restoreStremioPlaybackHistory(
        history: List<StremioPlaybackHistoryBackup>,
        conflictStrategy: BackupConflictStrategy
    ) {
        val dao = stremioPlaybackHistoryDao ?: error("Stremio playback history storage is unavailable")
        history.forEach { backup ->
            if (conflictStrategy == BackupConflictStrategy.KEEP_EXISTING && dao.get(backup.contentKey) != null) {
                return@forEach
            }
            dao.upsert(backup.toEntity())
        }
    }

    private suspend fun restorePlaybackHistory(
        history: List<com.streamvault.domain.model.PlaybackHistory>,
        storedProviders: List<Provider>,
        backupProviders: List<com.streamvault.domain.model.LegacyProvider>,
        conflictStrategy: BackupConflictStrategy
    ): List<String> {
        val unresolvedReferences = mutableListOf<String>()
        val providerIdMap = resolveProviderIdMap(storedProviders, backupProviders)

        if (providerIdMap.isEmpty()) {
            return history.map { "History provider ${it.providerId} could not be matched" }
        }

        val resolvedItems = mutableListOf<ResolvedHistoryItem>()
        val blockedProviderIds = mutableSetOf<Long>()
        history.forEach { item ->
            val resolvedProviderId = providerIdMap[item.providerId]
            if (resolvedProviderId == null) {
                unresolvedReferences += "History provider ${item.providerId} could not be matched"
                return@forEach
            }
            val resolvedIdentity = resolvePortableHistoryIdentity(
                providerId = resolvedProviderId,
                item = item
            )
            if (resolvedIdentity == null) {
                unresolvedReferences += "History ${item.contentType} ${item.remoteContentId} could not be matched"
                blockedProviderIds += resolvedProviderId
                return@forEach
            }
            resolvedItems += ResolvedHistoryItem(
                providerId = resolvedProviderId,
                item = item,
                identity = resolvedIdentity
            )
        }

        val providersToResync = when (conflictStrategy) {
            BackupConflictStrategy.REPLACE_EXISTING -> providerIdMap.values
                .filterNot { it in blockedProviderIds }
                .toMutableSet()
            BackupConflictStrategy.KEEP_EXISTING -> linkedSetOf()
        }

        if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING) {
            providersToResync.forEach { providerId ->
                playbackHistoryDao.deleteByProvider(providerId)
            }
        }

        resolvedItems.forEach { resolvedItem ->
            if (conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING &&
                resolvedItem.providerId in blockedProviderIds
            ) {
                return@forEach
            }
            val item = resolvedItem.item
            val resolvedProviderId = resolvedItem.providerId
            val resolvedIdentity = resolvedItem.identity
            if (conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
                val existing = playbackHistoryDao.get(
                    contentId = resolvedIdentity.contentId,
                    contentType = item.contentType.name,
                    providerId = resolvedProviderId
                )
                if (existing != null) return@forEach
            }
            playbackHistoryDao.insertOrUpdate(
                item.copy(
                    providerId = resolvedProviderId,
                    contentId = resolvedIdentity.contentId,
                    seriesId = resolvedIdentity.seriesId
                ).toEntity()
            )
            providersToResync += resolvedProviderId
        }

        providersToResync.forEach { providerId ->
            movieDao.syncWatchProgressFromHistoryByProvider(providerId)
            episodeDao.syncWatchProgressFromHistoryByProvider(providerId)
        }
        return unresolvedReferences
    }

    private data class ResolvedHistoryItem(
        val providerId: Long,
        val item: com.streamvault.domain.model.PlaybackHistory,
        val identity: ResolvedContentIdentity
    )

    private suspend fun resolvePortableHistoryIdentity(
        providerId: Long,
        item: com.streamvault.domain.model.PlaybackHistory
    ): ResolvedContentIdentity? {
        if (item.remoteContentId == null && item.remoteSeriesId == null) {
            // Row ids are only meaningful on the install that exported the backup: trust one only
            // when the row's title/URL also matches the history item.
            fun matches(name: String?, url: String?) =
                legacyRowMatchesHints(item.title, item.streamUrl, name, url)
            return when (item.contentType) {
                ContentType.LIVE -> channelDao.getById(item.contentId)
                    ?.takeIf { it.providerId == providerId && matches(it.name, it.streamUrl) }
                    ?.let { ResolvedContentIdentity(it.id) }
                ContentType.MOVIE, ContentType.VOD -> movieDao.getById(item.contentId)
                    ?.takeIf { it.providerId == providerId && matches(it.name, it.streamUrl) }
                    ?.let { ResolvedContentIdentity(it.id) }
                ContentType.SERIES -> seriesDao.getById(item.contentId)
                    ?.takeIf { it.providerId == providerId && matches(it.name, null) }
                    ?.let { ResolvedContentIdentity(it.id) }
                ContentType.SERIES_EPISODE -> episodeDao.getById(item.contentId)
                    ?.takeIf { it.providerId == providerId && matches(it.title, it.streamUrl) }
                    ?.let { episode ->
                        val parentId = item.seriesId?.takeIf { seriesId ->
                            seriesDao.getById(seriesId)?.providerId == providerId
                        }
                        ResolvedContentIdentity(episode.id, parentId)
                    }
            }
        }

        return when (item.contentType) {
            ContentType.LIVE -> item.remoteContentId
                ?.toLongOrNull()
                ?.let { channelDao.getByStreamId(providerId, it)?.id }
                ?.let { ResolvedContentIdentity(contentId = it) }
            ContentType.SERIES -> item.remoteContentId
                ?.let { resolveSeries(providerId, it)?.id }
                ?.let { ResolvedContentIdentity(contentId = it) }
            ContentType.VOD -> null
            ContentType.MOVIE, ContentType.SERIES_EPISODE -> {
                val remoteContentId = item.remoteContentId ?: return null
                portableHistoryResolver.resolve(
                    providerId = providerId,
                    contentType = item.contentType,
                    remoteContentId = remoteContentId,
                    remoteSeriesId = item.remoteSeriesId
                )?.let { ResolvedContentIdentity(contentId = it.contentId, seriesId = it.seriesId) }
            }
        }
    }

    private data class ResolvedContentIdentity(
        val contentId: Long,
        val seriesId: Long? = null
    )

    private data class RoomRestoreResult(
        val storedProviders: List<Provider>,
        val importedSections: List<String>,
        val skippedSections: List<String>,
        val unresolvedReferences: List<String>,
        /** Providers skipped because their embedded playlist file was invalid or could not be written. */
        val failedLocalPlaylists: Int = 0
    )

    private class BundledCredentialResult(val applied: Int, val unmatched: Int)

    /**
     * Writes bundled passwords into the stored providers. A credential matches on normalized server
     * URL + username and, when present, provider type and Stalker MAC. When the credential carries
     * neither, every provider with the same server and user receives it (same account) instead of
     * an arbitrary first duplicate.
     */
    private suspend fun applyBundledCredentials(credentials: List<ProviderCredentials>): BundledCredentialResult {
        val stored = loadStoredProviders()
        var applied = 0
        var unmatched = 0
        credentials.forEach { credential ->
            if (credential.password.isBlank()) return@forEach
            val targets = stored.filter { provider ->
                provider.type != ProviderType.M3U &&
                    normalizeProviderServerUrl(provider.serverUrl) == normalizeProviderServerUrl(credential.serverUrl) &&
                    provider.username.trim() == credential.username.trim() &&
                    (credential.providerType == null || credential.providerType == provider.type) &&
                    (credential.stalkerMacAddress.isNullOrBlank() ||
                        credential.stalkerMacAddress.equals(provider.stalkerMacAddress, ignoreCase = true))
            }
            var committedAny = false
            targets.forEach { provider ->
                if (persistProviderPassword(provider, credential.password)) {
                    committedAny = true
                    if (provider.type == ProviderType.STALKER_PORTAL) {
                        stalkerPortalStateStore?.invalidate(provider.id)
                    }
                }
            }
            if (committedAny) applied++ else unmatched++
        }
        return BundledCredentialResult(applied, unmatched)
    }

    private suspend fun persistProviderPassword(provider: Provider, password: String): Boolean {
        val snapshotDao = providerSnapshotDao ?: return false
        val configurationCodec = providerConfigurationCodec ?: return false
        val configuration = provider.copy(password = password).toTypedConfiguration()
        val nextGeneration = (snapshotDao.getConfig(provider.id)?.configurationGeneration ?: 0L) + 1L
        return snapshotDao.commitConfiguration(
            ProviderConfigEntity(
                providerId = provider.id,
                type = configuration.type,
                schemaVersion = configuration.schemaVersion,
                configurationGeneration = nextGeneration,
                identityKey = configurationCodec.identityKey(configuration),
                encryptedConfigJson = configurationCodec.encode(configuration),
                guideSourcePolicy = configuration.guidePolicy(),
                channelLogoSourcePolicy = configuration.logoPolicy(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun loadStoredProviders(): List<Provider> = providerDao.getAllSync().mapNotNull { entity ->
        providerSnapshotRepository?.getSnapshot(entity.id)?.toLegacyProvider()
    }

    /** Backup restore deliberately writes configuration/runtime only; learned Stalker state stays absent. */
    private suspend fun persistRestoredProvider(providerId: Long, provider: Provider) {
        val configuration = provider.toTypedConfiguration()
        val snapshotDao = requireNotNull(providerSnapshotDao) { "Typed provider snapshot DAO is required for restore" }
        val configurationCodec = requireNotNull(providerConfigurationCodec) { "Typed provider configuration codec is required for restore" }
        val nextGeneration = (snapshotDao.getConfig(providerId)?.configurationGeneration ?: 0L) + 1L
        check(
            snapshotDao.commitConfiguration(
                ProviderConfigEntity(
                    providerId = providerId,
                    type = configuration.type,
                    schemaVersion = configuration.schemaVersion,
                    configurationGeneration = nextGeneration,
                    identityKey = configurationCodec.identityKey(configuration),
                    encryptedConfigJson = configurationCodec.encode(configuration),
                    guideSourcePolicy = configuration.guidePolicy(),
                    channelLogoSourcePolicy = configuration.logoPolicy(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        ) { "Restored provider configuration was superseded" }
        val runtime = provider.toAccountRuntime()
        snapshotDao.upsertRuntime(
            ProviderAccountRuntimeEntity(
                providerId = providerId,
                maxConnections = runtime.maxConnections,
                expirationDate = runtime.expirationDate,
                apiVersion = runtime.apiVersion,
                allowedOutputFormatsJson = gson.toJson(runtime.allowedOutputFormats),
                catalogLayout = runtime.catalogLayout,
                catalogLayoutDetectionVersion = runtime.catalogLayoutDetectionVersion,
                observedAt = runtime.observedAt,
                // Optional since DB v94; older backups omit it. Re-validate imported zone ids.
                serverTimezone = com.streamvault.data.remote.xtream.normalizeXtreamServerTimezone(
                    runtime.serverTimezone
                )
            )
        )
    }

private data class RecordingChannelConflictKey(
    val providerId: Long,
    val startMs: Long,
    val channelId: Long
)

private data class RecordingUrlConflictKey(
    val providerId: Long,
    val startMs: Long,
    val streamUrl: String
)

internal fun countScheduledRecordingConflicts(
    incoming: List<ScheduledRecordingBackup>,
    providersByIdentity: Map<Triple<String, String, String>, Provider>,
    existing: List<com.streamvault.domain.model.RecordingItem>
): Int {
    val channelKeys = existing.mapTo(hashSetOf()) {
        RecordingChannelConflictKey(it.providerId, it.scheduledStartMs, it.channelId)
    }
    val urlKeys = existing.mapTo(hashSetOf()) {
        RecordingUrlConflictKey(it.providerId, it.scheduledStartMs, it.streamUrl)
    }
    return incoming.count { recording ->
        val provider = providersByIdentity[recording.backupIdentity()]
            ?.takeIf { recording.providerType == null || it.type == recording.providerType }
            ?: return@count false
        RecordingChannelConflictKey(provider.id, recording.scheduledStartMs, recording.channelId) in channelKeys ||
            RecordingUrlConflictKey(provider.id, recording.scheduledStartMs, recording.streamUrl) in urlKeys
    }
}

    private class BoundedInputStream(input: java.io.InputStream, private val maxBytes: Long) : FilterInputStream(input) {
        private var bytesRead = 0L

        override fun read(): Int = super.read().also { if (it >= 0) consume(1) }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            super.read(buffer, offset, length).also { if (it > 0) consume(it.toLong()) }

        private fun consume(count: Long) {
            bytesRead += count
            if (bytesRead > maxBytes) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.BYTE_LIMIT,
                    "Backup exceeds the ${maxBytes / (1024 * 1024)} MiB import limit"
                )
            }
        }
    }

    private class BoundedOutputStream(
        private val delegate: OutputStream,
        private val maxBytes: Long,
    ) : OutputStream() {
        private var bytesWritten = 0L

        override fun write(value: Int) {
            consume(1L)
            delegate.write(value)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            consume(length.toLong())
            delegate.write(buffer, offset, length)
        }

        override fun flush() = delegate.flush()

        override fun close() = delegate.close()

        private fun consume(count: Long) {
            if (count < 0L || bytesWritten > maxBytes - count) {
                throw BackupOutputTooLargeException(
                    "Backup exceeds the ${maxBytes / (1024 * 1024)} MiB export limit"
                )
            }
            bytesWritten += count
        }
    }

    private class BackupOutputTooLargeException(message: String) : IOException(message)

    /**
     * Rejects hostile JSON structure while characters are still being consumed by Gson.
     * This keeps deeply nested or overlong values from becoming a large object graph first.
     */
    private class AdmissionCheckingReader(
        reader: java.io.Reader,
        private val maxDepth: Int,
        private val maxStringChars: Int
    ) : FilterReader(reader) {
        private var depth = 0
        private var inString = false
        private var escaped = false
        private var stringChars = 0

        override fun read(): Int = super.read().also { value ->
            if (value >= 0) inspect(value.toChar())
        }

        override fun read(buffer: CharArray, offset: Int, length: Int): Int =
            super.read(buffer, offset, length).also { count ->
                if (count > 0) {
                    for (index in offset until offset + count) inspect(buffer[index])
                }
            }

        private fun inspect(char: Char) {
            if (inString) {
                when {
                    escaped -> {
                        escaped = false
                        countStringChar()
                    }
                    char == '\\' -> {
                        escaped = true
                        countStringChar()
                    }
                    char == '"' -> {
                        inString = false
                        stringChars = 0
                    }
                    else -> countStringChar()
                }
                return
            }

            when (char) {
                '"' -> {
                    inString = true
                    stringChars = 0
                }
                '{', '[' -> {
                    depth += 1
                    if (depth > maxDepth) {
                        throw BackupAdmissionException(
                            BackupAdmissionReason.DEPTH_LIMIT,
                            "Backup JSON exceeds nesting limit $maxDepth"
                        )
                    }
                }
                '}', ']' -> depth -= 1
            }
        }

        private fun countStringChar() {
            stringChars += 1
            if (stringChars > maxStringChars) {
                throw BackupAdmissionException(
                    BackupAdmissionReason.FIELD_LIMIT,
                    "Backup contains a string longer than $maxStringChars characters"
                )
            }
        }
    }

    private companion object {
        const val MAX_BACKUP_BYTES = 16L * 1024 * 1024
        const val MAX_JSON_DEPTH = 64
        const val MAX_PREFERENCES = 5_000
        const val MAX_SPORTS_EXCLUSIONS = 5_000
        const val MAX_PROVIDERS = 1_000
        const val MAX_EPG_SOURCES = 10_000
        const val MAX_SECTION_ITEMS = 100_000
        // Only guards against absurd input. An add-on manifest or an old comma-joined list of
        // ids is one string of many thousand characters.
        const val MAX_STRING_CHARS = 4 * 1024 * 1024
    }
}

internal enum class BackupAdmissionReason {
    BYTE_LIMIT,
    DEPTH_LIMIT,
    FIELD_LIMIT,
    SECTION_LIMIT,
    DUPLICATE_FIELD,
    UNSUPPORTED_VERSION,
    MALFORMED
}

internal class BackupAdmissionException(
    val reason: BackupAdmissionReason,
    message: String
) : IOException(message)

// The parser stops at a newer version header, so this is the only place that can name the reason.
private fun Exception.asImportIssue(): Exception =
    if ((this as? BackupAdmissionException)?.reason == BackupAdmissionReason.UNSUPPORTED_VERSION) {
        BackupImportException(BackupImportIssue.UNSUPPORTED_VERSION, cause = this)
    } else {
        this
    }

private fun Provider.backupIdentity(): Triple<String, String, String> =
    Triple(normalizeProviderServerUrl(serverUrl), username.trim(), stalkerMacAddress.normalizedIdentity())

private fun Provider.toBackupProviderReference() = BackupProviderReference(
    serverUrl = normalizeProviderServerUrl(serverUrl),
    username = username.trim().takeUnless { type == ProviderType.M3U }.orEmpty(),
    stalkerMacAddress = stalkerMacAddress.takeIf { it.isNotBlank() },
    providerType = type
)

/** Entity-only identity columns of a favorite, used when its catalog row is gone. */
private data class PortableIdentityHints(
    val parentRemoteContentId: String?,
    val matchTitle: String?,
    val matchUrl: String?
)

private fun com.streamvault.data.local.entity.FavoriteEntity.toPortableIdentityHints() =
    PortableIdentityHints(parentRemoteContentId, matchTitle, matchUrl)

private suspend fun com.streamvault.domain.model.Favorite.toPortableContentReference(
    providersById: Map<Long, Provider>,
    channelDao: ChannelDao,
    movieDao: MovieDao,
    seriesDao: SeriesDao,
    storedHints: PortableIdentityHints? = null
): com.streamvault.domain.manager.PortableContentReference? {
    val remoteId = remoteContentId?.takeIf { it.isNotBlank() } ?: return null
    val provider = providersById[providerId] ?: return null
    val providerReference = provider.toBackupProviderReference()
    when (contentType) {
        ContentType.LIVE -> channelDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { return it.toPortableContentReference(providerReference) }
        ContentType.MOVIE, ContentType.VOD -> movieDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { return it.toPortableContentReference(providerReference) }
        ContentType.SERIES -> seriesDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { return it.toPortableContentReference(providerReference) }
        ContentType.SERIES_EPISODE -> Unit
    }
    return com.streamvault.domain.manager.PortableContentReference(
        provider = providerReference,
        contentType = contentType,
        remoteContentId = remoteId,
        parentRemoteContentId = storedHints?.parentRemoteContentId,
        name = storedHints?.matchTitle,
        urlFallback = storedHints?.matchUrl?.takeIf { it.isNotBlank() }
    )
}

private suspend fun com.streamvault.domain.model.PlaybackHistory.toPortableContentReference(
    providersById: Map<Long, Provider>,
    channelDao: ChannelDao,
    movieDao: MovieDao,
    seriesDao: SeriesDao,
    episodeDao: EpisodeDao
): com.streamvault.domain.manager.PortableContentReference? {
    val remoteId = remoteContentId?.takeIf { it.isNotBlank() } ?: return null
    val provider = providersById[providerId] ?: return null
    val providerReference = provider.toBackupProviderReference()
    when (contentType) {
        ContentType.LIVE -> channelDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { return it.toPortableContentReference(providerReference) }
        ContentType.MOVIE, ContentType.VOD -> movieDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { return it.toPortableContentReference(providerReference) }
        ContentType.SERIES -> seriesDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { return it.toPortableContentReference(providerReference) }
        ContentType.SERIES_EPISODE -> episodeDao.getById(contentId)
            ?.takeIf { it.providerId == providerId }
            ?.let { episode ->
                seriesDao.getById(episode.seriesId)
                    ?.takeIf { it.providerId == providerId }
                    ?.let { series -> return episode.toPortableContentReference(providerReference, series) }
            }
    }
    return com.streamvault.domain.manager.PortableContentReference(
        provider = providerReference,
        contentType = contentType,
        remoteContentId = remoteId,
        parentRemoteContentId = remoteSeriesId,
        name = title,
        urlFallback = streamUrl.takeIf { it.isNotBlank() }
    )
}

private fun com.streamvault.data.local.entity.ChannelEntity.toPortableContentReference(
    provider: BackupProviderReference
) = com.streamvault.domain.manager.PortableContentReference(
    provider = provider,
    contentType = ContentType.LIVE,
    remoteContentId = streamId.toString(),
    remoteCategoryId = categoryId?.toString(),
    name = name,
    urlFallback = streamUrl.takeIf { it.isNotBlank() }
)

private fun com.streamvault.data.local.entity.MovieEntity.toPortableContentReference(
    provider: BackupProviderReference
) = com.streamvault.domain.manager.PortableContentReference(
    provider = provider,
    contentType = ContentType.MOVIE,
    remoteContentId = streamId.toString(),
    remoteCategoryId = categoryId?.toString(),
    name = name,
    urlFallback = streamUrl.takeIf { it.isNotBlank() }
)

private fun com.streamvault.data.local.entity.SeriesEntity.toPortableContentReference(
    provider: BackupProviderReference
) = com.streamvault.domain.manager.PortableContentReference(
    provider = provider,
    contentType = ContentType.SERIES,
    remoteContentId = providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesId.toString(),
    remoteCategoryId = categoryId?.toString(),
    name = name
)

private fun com.streamvault.data.local.entity.EpisodeEntity.toPortableContentReference(
    provider: BackupProviderReference,
    series: com.streamvault.data.local.entity.SeriesEntity
) = com.streamvault.domain.manager.PortableContentReference(
    provider = provider,
    contentType = ContentType.SERIES_EPISODE,
    remoteContentId = episodeId.toString(),
    parentRemoteContentId = series.providerSeriesId?.takeIf { it.isNotBlank() } ?: series.seriesId.toString(),
    remoteCategoryId = series.categoryId?.toString(),
    name = title,
    urlFallback = streamUrl.takeIf { it.isNotBlank() }
)

private fun BackupProviderReference.stableIdentityKey(): String =
    providerIdentityKey(serverUrl, username, providerType?.name, stalkerMacAddress)

private fun Iterable<Provider>.findUnambiguousPortableProvider(
    reference: BackupProviderReference
): Provider? {
    val normalizedMac = reference.stalkerMacAddress.normalizedIdentity()
    return filter { provider ->
        normalizeProviderServerUrl(provider.serverUrl) == normalizeProviderServerUrl(reference.serverUrl) &&
            (reference.providerType == null || provider.type == reference.providerType) &&
            provider.username.trim() == reference.username.trim() &&
            provider.stalkerMacAddress.normalizedIdentity() == normalizedMac
    }.singleOrNull()
}

/**
 * Provider URLs are identities, not display strings. The setup flow normally stores a
 * canonical value, but backups can cross releases/devices where harmless differences such as
 * a trailing slash, URL scheme/host case, or an explicit default port are present.
 */
private fun normalizeProviderServerUrl(value: String): String = normalizeProviderIdentityUrl(value)

/**
 * 1.2.9 splits an M3U `group-title` such as "Sports;HD" into the primary group "Sports" and the
 * secondary group "HD". Settings a 1.2.8 backup saved under the combined name follow the primary
 * group. Null when [name] is not a multi-group title.
 */
internal fun legacyM3uPrimaryGroupName(name: String): String? =
    if (';' in name) M3uGroupTitles.split(name).first().takeIf { it != name.trim() } else null

private fun List<com.streamvault.domain.model.Category>.resolvePortableCategory(
    reference: PortableCategoryReference,
    allowM3uGroupFallback: Boolean = false
): com.streamvault.domain.model.Category? {
    val candidates = filter { it.type == reference.type }
    reference.remoteCategoryId?.let { remoteId ->
        candidates.singleOrNull { it.id == remoteId }?.let { return it }
    }
    val normalizedName = reference.name.normalizedIdentity()
    candidates.filter { it.name.normalizedIdentity() == normalizedName }.singleOrNull()?.let { return it }
    if (!allowM3uGroupFallback || candidates.any { it.name.normalizedIdentity() == normalizedName }) return null
    val primary = legacyM3uPrimaryGroupName(reference.name)?.normalizedIdentity() ?: return null
    return candidates.filter { it.name.normalizedIdentity() == primary }.singleOrNull()
}

private fun List<com.streamvault.domain.model.Category>.resolvePortableCategoryId(
    reference: PortableCategoryReference,
    allowM3uGroupFallback: Boolean = false
): Long? {
    if (none { it.type == reference.type }) return reference.remoteCategoryId
    return resolvePortableCategory(reference, allowM3uGroupFallback)?.id
}

private fun List<com.streamvault.data.local.entity.ChannelEntity>.resolvePortableChannel(
    reference: PortableChannelReference
): com.streamvault.data.local.entity.ChannelEntity? {
    filter { it.streamId == reference.streamId }.singleOrNull()?.let { return it }
    val normalizedName = reference.name.normalizedIdentity()
    val normalizedUrl = reference.streamUrl.trim()
    val exactMatches = filter {
        it.streamId == reference.streamId &&
            it.name.normalizedIdentity() == normalizedName &&
            it.streamUrl.trim() == normalizedUrl
    }
    exactMatches.singleOrNull()?.let { return it }
    return filter {
        it.name.normalizedIdentity() == normalizedName &&
            it.streamUrl.trim() == normalizedUrl
    }.singleOrNull()
}

private fun BackupProviderReference.unresolvedLabel(kind: String): String =
    "$kind ${serverUrl} (${username.ifBlank { "anonymous" }})"

private fun PortableCategoryReference.unresolvedLabel(kind: String): String =
    "$kind ${name} [${type.name}] at ${provider.serverUrl}"

private fun PortableVirtualGroupReference.unresolvedLabel(kind: String): String =
    "$kind ${name} [${contentType.name}] at ${provider.serverUrl}"

private fun PortableChannelReference.unresolvedLabel(kind: String): String =
    "$kind ${name} (stream $streamId) at ${provider.serverUrl}"

private fun PortableVariantSelectionReference.unresolvedLabel(kind: String): String =
    "$kind ${logicalGroupId} (item ${remoteItemId ?: rawItemId}) at ${provider.serverUrl}"

private fun String?.normalizedIdentity(): String = orEmpty().trim().lowercase()

private fun ProtectedCategoryBackup.backupIdentity(): Triple<String, String, String> =
    Triple(
        normalizeProviderServerUrl(providerServerUrl),
        providerUsername.trim(),
        providerStalkerMacAddress.normalizedIdentity()
    )

private fun ScheduledRecordingBackup.backupIdentity(): Triple<String, String, String> =
    Triple(
        normalizeProviderServerUrl(providerServerUrl),
        providerUsername.trim(),
        providerStalkerMacAddress.normalizedIdentity()
    )

internal fun com.streamvault.domain.model.RecordingItem.toScheduledRecordingBackup(
    provider: com.streamvault.domain.model.LegacyProvider,
    schedule: RecordingScheduleEntity?,
    nowMs: Long = System.currentTimeMillis()
): ScheduledRecordingBackup {
    val window = recordingBackupWindow(
        requestedStartMs = schedule?.requestedStartMs ?: scheduledStartMs,
        requestedEndMs = schedule?.requestedEndMs ?: scheduledEndMs,
        runStartMs = scheduledStartMs,
        runEndMs = scheduledEndMs,
        recurrence = recurrence,
        nowMs = nowMs
    )
    return ScheduledRecordingBackup(
        providerServerUrl = provider.serverUrl,
        providerUsername = provider.username,
        providerStalkerMacAddress = provider.stalkerMacAddress.takeIf { it.isNotBlank() },
        channelId = channelId,
        channelName = channelName,
        streamUrl = streamUrl,
        scheduledStartMs = scheduledStartMs,
        scheduledEndMs = scheduledEndMs,
        requestedStartMs = window.requestedStartMs,
        requestedEndMs = window.requestedEndMs,
        paddingBeforeMs = window.paddingBeforeMs,
        paddingAfterMs = window.paddingAfterMs,
        programTitle = programTitle,
        recurrence = recurrence,
        recurringRuleId = schedule?.recurringRuleId ?: recurringRuleId,
        providerType = provider.type
    )
}

internal fun ScheduledRecordingBackup.toRecordingRequest(
    providerId: Long,
    nowMs: Long = System.currentTimeMillis()
): RecordingRequest {
    var restoredRequestedStartMs = requestedStartMs ?: scheduledStartMs
    var restoredRequestedEndMs = requestedEndMs ?: scheduledEndMs
    var restoredPaddingBeforeMs = paddingBeforeMs
        ?: requestedStartMs?.let { (it - scheduledStartMs).coerceAtLeast(0L) }
        ?: 0L
    var restoredPaddingAfterMs = paddingAfterMs
        ?: requestedEndMs?.let { (scheduledEndMs - it).coerceAtLeast(0L) }
        ?: 0L
    // Older versions measured the padding of later and retried runs from the first airing, which
    // would record for days.
    if (restoredPaddingBeforeMs > MAX_RECORDING_PADDING_MS || restoredPaddingAfterMs > MAX_RECORDING_PADDING_MS) {
        val window = recordingBackupWindow(
            requestedStartMs = restoredRequestedStartMs,
            requestedEndMs = restoredRequestedEndMs,
            runStartMs = scheduledStartMs,
            runEndMs = scheduledEndMs,
            recurrence = recurrence,
            nowMs = nowMs
        )
        restoredRequestedStartMs = window.requestedStartMs
        restoredRequestedEndMs = window.requestedEndMs
        restoredPaddingBeforeMs = window.paddingBeforeMs
        restoredPaddingAfterMs = window.paddingAfterMs
    }
    return RecordingRequest(
        providerId = providerId,
        channelId = channelId,
        channelName = channelName,
        streamUrl = streamUrl,
        scheduledStartMs = restoredRequestedStartMs,
        scheduledEndMs = restoredRequestedEndMs,
        programTitle = programTitle,
        recurrence = recurrence,
        recurringRuleId = recurringRuleId,
        paddingBeforeMs = restoredPaddingBeforeMs,
        paddingAfterMs = restoredPaddingAfterMs
    )
}

internal fun List<ScheduledRecordingBackup>.normalizedRecurringBackups(): List<ScheduledRecordingBackup> {
    if (isEmpty()) return emptyList()
    val oneShot = filterNot { it.hasStableRecurringIdentity() }
    val recurring = filter { it.hasStableRecurringIdentity() }
        .groupBy { it.recurringRuleId!! }
        .values
        .map { group ->
            group.minWithOrNull(compareBy<ScheduledRecordingBackup> { it.requestedStartMs ?: it.scheduledStartMs }
                .thenBy { it.requestedEndMs ?: it.scheduledEndMs }
                .thenBy { it.scheduledStartMs }) ?: group.first()
        }
    return (oneShot + recurring).sortedBy { it.requestedStartMs ?: it.scheduledStartMs }
}

internal suspend fun importScheduledRecordingBackups(
    recordings: List<ScheduledRecordingBackup>,
    storedProviders: List<Provider>,
    existingSchedules: MutableList<com.streamvault.domain.model.RecordingItem>,
    conflictStrategy: BackupConflictStrategy,
    recordingManager: RecordingManager,
    nowMs: Long = System.currentTimeMillis()
): RecordingScheduleImportSummary {
    val outcomes = mutableListOf<RecordingScheduleImportOutcome>()
    recordings.forEach { scheduled ->
        if (scheduled.scheduledEndMs <= nowMs) {
            outcomes += scheduled.toImportOutcome(
                disposition = RecordingScheduleImportDisposition.SKIPPED_EXPIRED,
                reason = "Recording window has already ended."
            )
            return@forEach
        }

        val provider = storedProviders.findMatchingProvider(
            serverUrl = scheduled.providerServerUrl,
            username = scheduled.providerUsername,
            stalkerMacAddress = scheduled.providerStalkerMacAddress,
            providerType = scheduled.providerType
        )
        if (provider == null) {
            outcomes += scheduled.toImportOutcome(
                disposition = RecordingScheduleImportDisposition.SKIPPED_MISSING_PROVIDER,
                reason = "Matching provider was not found during import."
            )
            return@forEach
        }

        val conflict = existingSchedules.firstOrNull {
            it.providerId == provider.id &&
                it.scheduledStartMs == scheduled.scheduledStartMs &&
                (it.channelId == scheduled.channelId || it.streamUrl == scheduled.streamUrl)
        }
        if (conflict != null && conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) {
            outcomes += scheduled.toImportOutcome(
                disposition = RecordingScheduleImportDisposition.SKIPPED_EXISTING,
                reason = "Keeping existing schedule for the same provider, start time, and channel/stream."
            )
            return@forEach
        }
        when (val result = recordingManager.scheduleRecording(scheduled.toRecordingRequest(provider.id))) {
            is Result.Success -> {
                // The same id means the existing schedule already is this one: keep it.
                if (conflict != null && conflict.id != result.data.id &&
                    conflictStrategy == BackupConflictStrategy.REPLACE_EXISTING
                ) {
                    when (val cancelResult = recordingManager.cancelRecording(conflict.id)) {
                        is Result.Success -> existingSchedules.remove(conflict)
                        is Result.Error -> {
                            // The replacement is already armed; remove it again so a failed
                            // promotion leaves the prior schedule intact.
                            recordingManager.cancelRecording(result.data.id)
                            outcomes += scheduled.toImportOutcome(
                                disposition = RecordingScheduleImportDisposition.FAILED,
                                reason = "Could not replace existing schedule: ${cancelResult.message}"
                            )
                            return@forEach
                        }
                        Result.Loading -> {
                            recordingManager.cancelRecording(result.data.id)
                            outcomes += scheduled.toImportOutcome(
                                disposition = RecordingScheduleImportDisposition.FAILED,
                                reason = "Could not replace existing schedule because cancellation did not complete."
                            )
                            return@forEach
                        }
                    }
                }
                existingSchedules += result.data
                outcomes += scheduled.toImportOutcome(
                    disposition = if (conflict != null) {
                        RecordingScheduleImportDisposition.REPLACED_EXISTING
                    } else {
                        RecordingScheduleImportDisposition.IMPORTED
                    }
                )
            }
            is Result.Error -> {
                outcomes += scheduled.toImportOutcome(
                    disposition = RecordingScheduleImportDisposition.FAILED,
                    reason = result.message
                )
            }
            Result.Loading -> {
                outcomes += scheduled.toImportOutcome(
                    disposition = RecordingScheduleImportDisposition.FAILED,
                    reason = "Scheduling did not complete."
                )
            }
        }
    }
    return RecordingScheduleImportSummary(outcomes = outcomes)
}

private fun ScheduledRecordingBackup.toImportOutcome(
    disposition: RecordingScheduleImportDisposition,
    reason: String? = null
): RecordingScheduleImportOutcome = RecordingScheduleImportOutcome(
    channelName = channelName,
    programTitle = programTitle,
    scheduledStartMs = scheduledStartMs,
    scheduledEndMs = scheduledEndMs,
    recurrence = recurrence,
    disposition = disposition,
    reason = reason
)

private fun ScheduledRecordingBackup.hasStableRecurringIdentity(): Boolean =
    recurrence != RecordingRecurrence.NONE && !recurringRuleId.isNullOrBlank()

private suspend fun com.streamvault.domain.model.Favorite.withPortableIdentity(
    channelDao: ChannelDao,
    movieDao: MovieDao,
    seriesDao: SeriesDao
): com.streamvault.domain.model.Favorite =
    copy(
        // The bound catalog row wins; the stored key (schema v95) covers rows whose item is gone.
        remoteContentId = resolvePortableContentId(
            channelDao = channelDao,
            movieDao = movieDao,
            seriesDao = seriesDao,
            providerId = providerId,
            contentType = contentType,
            localContentId = contentId
        ) ?: remoteContentId
    )

private suspend fun com.streamvault.domain.model.PlaybackHistory.withPortableIdentity(
    channelDao: ChannelDao,
    movieDao: MovieDao,
    seriesDao: SeriesDao,
    episodeDao: EpisodeDao
): com.streamvault.domain.model.PlaybackHistory {
    val episode = if (contentType == ContentType.SERIES_EPISODE) {
        episodeDao.getById(contentId)?.takeIf { it.providerId == providerId }
    } else {
        null
    }
    val series = when {
        episode != null -> seriesDao.getById(episode.seriesId)?.takeIf { it.providerId == providerId }
        else -> seriesId?.let { id -> seriesDao.getById(id)?.takeIf { it.providerId == providerId } }
    }
    // The bound catalog row wins; the stored keys (schema v95) cover rows whose item is gone.
    return copy(
        remoteContentId = when (contentType) {
            ContentType.LIVE -> channelDao.getById(contentId)
                ?.takeIf { it.providerId == providerId }
                ?.streamId
                ?.takeIf { it > 0L }
                ?.toString()
            ContentType.MOVIE -> movieDao.getById(contentId)
                ?.takeIf { it.providerId == providerId }
                ?.streamId
                ?.takeIf { it > 0L }
                ?.toString()
            ContentType.SERIES -> series?.remoteKey()
            ContentType.SERIES_EPISODE -> episode?.episodeId
                ?.takeIf { it > 0L }
                ?.toString()
            ContentType.VOD -> null
        } ?: remoteContentId,
        remoteSeriesId = (if (contentType == ContentType.SERIES_EPISODE) series?.remoteKey() else null)
            ?: remoteSeriesId
    )
}

private suspend fun resolvePortableContentId(
    channelDao: ChannelDao,
    movieDao: MovieDao,
    seriesDao: SeriesDao,
    providerId: Long,
    contentType: ContentType,
    localContentId: Long
): String? = when (contentType) {
    ContentType.LIVE -> channelDao.getById(localContentId)
        ?.takeIf { it.providerId == providerId }
        ?.streamId
        ?.takeIf { it > 0L }
        ?.toString()
    ContentType.MOVIE -> movieDao.getById(localContentId)
        ?.takeIf { it.providerId == providerId }
        ?.streamId
        ?.takeIf { it > 0L }
        ?.toString()
    ContentType.SERIES -> seriesDao.getById(localContentId)
        ?.takeIf { it.providerId == providerId }
        ?.remoteKey()
    ContentType.SERIES_EPISODE,
    ContentType.VOD -> null
}

private fun com.streamvault.data.local.entity.SeriesEntity.remoteKey(): String? =
    providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesId.takeIf { it > 0L }?.toString()

private data class SavedGroupConflictKey(
    val providerId: Long,
    val name: String,
    val contentType: ContentType
)

private data class SavedFavoriteConflictKey(
    val providerId: Long,
    val contentType: ContentType,
    val remoteContentId: String,
    val group: String?
)

private data class SavedHistoryConflictKey(
    val providerId: Long,
    val contentType: ContentType,
    val remoteContentId: String,
    val parentRemoteContentId: String? = null
)

private fun com.streamvault.domain.model.LegacyProvider.toSecureEntityForBackup(
    credentialCrypto: CredentialCrypto
) = copy(password = credentialCrypto.encryptIfNeeded(password)).toEntity()

private fun SportsProviderConfig.toBackup(): SportsProviderBackup = SportsProviderBackup(
    instanceId = instanceId,
    typeId = typeId,
    configurationVersion = configurationVersion,
    enabled = enabled,
    priority = priority,
    baseUrl = baseUrl,
    eventLeagueIds = eventLeagueIds,
    customDefinitionJson = customDefinitionJson
)

private fun SportsProviderBackup.toSportsProviderConfig(): SportsProviderConfig = SportsProviderConfig(
    instanceId = instanceId,
    typeId = typeId,
    configurationVersion = configurationVersion,
    enabled = enabled,
    priority = priority,
    baseUrl = baseUrl,
    eventLeagueIds = eventLeagueIds,
    customDefinitionJson = customDefinitionJson
)

private fun Provider.toBackupCredentials(): ProviderCredentials? {
    if (username.isBlank() || password.isBlank()) return null
    return ProviderCredentials(
        serverUrl = serverUrl,
        username = username,
        password = password,
        providerType = type,
        stalkerMacAddress = stalkerMacAddress.takeIf { it.isNotBlank() },
    )
}

private fun Iterable<Provider>.findMatchingProvider(
    serverUrl: String,
    username: String,
    stalkerMacAddress: String?,
    providerType: ProviderType? = null
): Provider? {
    val candidates = filter {
        normalizeProviderServerUrl(it.serverUrl) == normalizeProviderServerUrl(serverUrl) &&
            (providerType == null || it.type == providerType) &&
            (it.type == ProviderType.M3U || it.username.trim() == username.trim())
    }
    val normalizedMacAddress = stalkerMacAddress
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.uppercase()

    if (normalizedMacAddress != null) {
        return candidates.firstOrNull { it.stalkerMacAddress.equals(normalizedMacAddress, ignoreCase = true) }
    }

    return candidates.singleOrNull { it.stalkerMacAddress.isBlank() }
        ?: candidates.singleOrNull()
}

private const val SHA256_PREFIX = "sha256:"
private const val RAW_CHECKSUM_HEAD_BYTES = 64 * 1024
private val RAW_CHECKSUM_FIELD_PATTERN = Regex("\\\"checksum\\\"\\s*:\\s*\\\"[^\\\"]*\\\"\\s*,?")

    private fun com.streamvault.domain.model.ProviderConfiguration.toBackupSnapshot(
    provider: StableProvider,
    accountRuntime: ProviderAccountRuntime
): ProviderBackupSnapshot = when (this) {
    is com.streamvault.domain.model.XtreamConfig -> ProviderBackupSnapshot(provider, accountRuntime, xtreamConfig = this)
    is com.streamvault.domain.model.M3uConfig -> ProviderBackupSnapshot(provider, accountRuntime, m3uConfig = this)
    is com.streamvault.domain.model.StalkerConfig -> ProviderBackupSnapshot(provider, accountRuntime, stalkerConfig = this)
    is com.streamvault.domain.model.JellyfinConfig -> ProviderBackupSnapshot(provider, accountRuntime, jellyfinConfig = this)
}

private fun QualityLimitOverride<Int>.portableHeightMode(): String = when (this) {
    QualityLimitOverride.Inherit -> "INHERIT"
    QualityLimitOverride.NoAdditionalLimit -> "NO_ADDITIONAL_LIMIT"
    is QualityLimitOverride.Maximum -> "MAXIMUM"
}

private fun QualityLimitOverride<Int>.portableHeight(): Int? =
    (this as? QualityLimitOverride.Maximum)?.value?.takeIf { it > 0 }

private fun QualityLimitOverride<Long>.portableBitrateMode(): String = when (this) {
    QualityLimitOverride.Inherit -> "INHERIT"
    QualityLimitOverride.NoAdditionalLimit -> "NO_ADDITIONAL_LIMIT"
    is QualityLimitOverride.Maximum -> "MAXIMUM"
}

private fun QualityLimitOverride<Long>.portableBitrate(): Long? =
    (this as? QualityLimitOverride.Maximum)?.value?.takeIf { it > 0L }

private fun PortablePlaybackQualityPreferenceBackup.toDomainPreferenceOrNull(): ScopedPlaybackQualityPreference? {
    val height = when (heightOverride) {
        "INHERIT" -> if (maxVideoHeight == null) QualityLimitOverride.Inherit else null
        "NO_ADDITIONAL_LIMIT" -> if (maxVideoHeight == null) QualityLimitOverride.NoAdditionalLimit else null
        "MAXIMUM" -> maxVideoHeight?.takeIf { it > 0 }?.let { QualityLimitOverride.Maximum(it) }
        else -> null
    } ?: return null
    val bitrate = when (bitrateOverride) {
        "INHERIT" -> if (maxVideoBitrateBps == null) QualityLimitOverride.Inherit else null
        "NO_ADDITIONAL_LIMIT" -> if (maxVideoBitrateBps == null) QualityLimitOverride.NoAdditionalLimit else null
        "MAXIMUM" -> maxVideoBitrateBps?.takeIf { it > 0L }?.let { QualityLimitOverride.Maximum(it) }
        else -> null
    } ?: return null
    return ScopedPlaybackQualityPreference(height, bitrate)
}

private const val RESTORE_STATE_RUNNING = "RUNNING"
private const val RESTORE_STATE_COMPLETE = "COMPLETE"
private const val RESTORE_STATE_PARTIAL = "PARTIAL"
private const val RESTORE_STATE_WAITING_FOR_SYNC = "WAITING_FOR_SYNC"
private const val RESTORE_STATE_FAILED_BEFORE_COMMIT = "FAILED_BEFORE_COMMIT"
private const val RESTORE_SNAPSHOT_PRESET_1 = "__restore_snapshot_preset_1"
private const val RESTORE_SNAPSHOT_PRESET_2 = "__restore_snapshot_preset_2"
private const val RESTORE_SNAPSHOT_PRESET_3 = "__restore_snapshot_preset_3"
private const val RESTORE_SNAPSHOT_CHANNEL_PREFERENCES = "__restore_snapshot_channel_preferences"
private const val RESTORE_SNAPSHOT_PLAYBACK_QUALITY_PREFERENCES = "__restore_snapshot_playback_quality_preferences"
private const val CURRENT_BACKUP_VERSION = 19
private val COMBINED_VOD_TYPES = listOf(ContentType.MOVIE, ContentType.SERIES)
private const val RESTORE_SECTION_FAVORITES = "FAVORITES"
private const val RESTORE_SECTION_CUSTOM_GROUPS = "CUSTOM_GROUPS"
private const val RESTORE_SECTION_PLAYBACK_HISTORY = "PLAYBACK_HISTORY"
private const val RESTORE_SECTION_PROTECTED_CONTENT = "PROTECTED_CONTENT"
private const val RESTORE_SECTION_HIDDEN_CONTENT = "HIDDEN_CONTENT"
private const val RESTORE_SECTION_HIDDEN_CATEGORIES = "HIDDEN_CATEGORIES"
private const val RESTORE_SECTION_CONTENT_PREFERENCES = "CONTENT_PREFERENCES"
private const val RESTORE_SECTION_VARIANT_CHOICES = "VARIANT_CHOICES"
private const val RESTORE_SECTION_VOD_TRACK_PREFERENCES = "VOD_TRACK_PREFERENCES"
private const val RESTORE_SECTION_MANUAL_EPG = "MANUAL_EPG"
private const val RESTORE_SECTION_MULTIVIEW = "MULTIVIEW"
private const val RESTORE_SECTION_RECORDING_SCHEDULES = "RECORDING_SCHEDULES"
private const val RESTORE_SECTION_SEARCH_HISTORY = "SEARCH_HISTORY"
private const val RESTORE_SECTION_REPLACE_SCOPE = "REPLACE_SCOPE"
private const val LEGACY_LOCAL_ID_PREFIX = "legacy-local-id:"
private const val GLOBAL_RESTORE_PROVIDER_KEY = "__GLOBAL__"
private const val LEGACY_NO_ACTIVE_PROVIDER_WARNING =
    "Active provider id -1 was not found during export"
private const val FILE_URI_SCHEME = "file"
private val PORTABLE_VIRTUAL_CATEGORY_IDS = setOf(
    -998L,
    -999L,
    com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID
)
private val MAP_STRING_STRING_TYPE: Type = object : TypeToken<Map<String, String>>() {}.type
private val PROVIDER_TYPE: Type = com.streamvault.domain.model.LegacyProvider::class.java
private val PROVIDER_SNAPSHOT_TYPE: Type = ProviderBackupSnapshot::class.java
private val PROVIDER_CREDENTIALS_TYPE: Type = ProviderCredentials::class.java
private val SPORTS_PROVIDER_BACKUP_TYPE: Type = SportsProviderBackup::class.java
private val SPORTS_PROVIDER_CREDENTIALS_BACKUP_TYPE: Type = SportsProviderCredentialsBackup::class.java
private val FAVORITE_TYPE: Type = com.streamvault.domain.model.Favorite::class.java
private val VIRTUAL_GROUP_TYPE: Type = com.streamvault.domain.model.VirtualGroup::class.java
private val PLAYBACK_HISTORY_TYPE: Type = com.streamvault.domain.model.PlaybackHistory::class.java
private val PROTECTED_CATEGORY_TYPE: Type = ProtectedCategoryBackup::class.java
private val SCHEDULED_RECORDING_TYPE: Type = ScheduledRecordingBackup::class.java
private val RECORDING_STORAGE_TYPE: Type = RecordingStorageBackup::class.java
private val BACKUP_PROVIDER_REFERENCE_TYPE: Type = BackupProviderReference::class.java
private val PORTABLE_CATEGORY_REFERENCE_TYPE: Type = PortableCategoryReference::class.java
private val PORTABLE_CATEGORY_SORT_REFERENCE_TYPE: Type = PortableCategorySortReference::class.java
private val PORTABLE_LIVE_CHANNEL_ORDER_TYPE: Type = PortableLiveChannelOrderBackup::class.java
private val PORTABLE_LIVE_CHANNEL_IDENTITY_TYPE: Type = PortableLiveChannelIdentity::class.java
private val PORTABLE_COMBINED_LIVE_CHANNEL_ORDER_TYPE: Type = PortableCombinedLiveChannelOrderBackup::class.java
private val PORTABLE_COMBINED_LIVE_CHANNEL_ORDER_LIST_TYPE: Type =
    object : TypeToken<List<PortableCombinedLiveChannelOrderBackup>>() {}.type
private val PORTABLE_COMBINED_CATEGORY_ORDER_TYPE: Type = PortableCombinedCategoryOrderBackup::class.java
private val PORTABLE_GROUP_REFERENCE_TYPE: Type = PortableVirtualGroupReference::class.java
private val PORTABLE_CHANNEL_REFERENCE_TYPE: Type = PortableChannelReference::class.java
private val PORTABLE_CHANNEL_PREFERENCE_REFERENCE_TYPE: Type = PortableChannelPreferenceReference::class.java
private val PORTABLE_EPG_TIME_SHIFT_REFERENCE_TYPE: Type = PortableEpgTimeShiftReference::class.java
private val PORTABLE_VARIANT_SELECTION_REFERENCE_TYPE: Type = PortableVariantSelectionReference::class.java
private val PORTABLE_CONTENT_REFERENCE_TYPE: Type = PortableContentReference::class.java
private val PORTABLE_VOD_TRACK_PREFERENCE_TYPE: Type = PortableVodTrackPreferenceBackup::class.java
private val VOD_TRACK_PREFERENCES_TYPE: Type = VodTrackPreferences::class.java
private val VOD_TRACK_PREFERENCE_TYPE: Type = VodTrackPreference::class.java
private val PORTABLE_PLAYBACK_QUALITY_PREFERENCE_TYPE: Type = PortablePlaybackQualityPreferenceBackup::class.java
private val COMBINED_M3U_PROFILE_TYPE: Type = CombinedM3uProfileBackup::class.java
private val COMBINED_M3U_PROFILE_LIST_TYPE: Type = object : TypeToken<List<CombinedM3uProfileBackup>>() {}.type
private val ACTIVE_LIVE_SOURCE_BACKUP_TYPE: Type = ActiveLiveSourceBackup::class.java
private val PORTABLE_SEARCH_HISTORY_TYPE: Type = PortableSearchHistoryBackup::class.java
private val LONG_TYPE: Type = java.lang.Long::class.java
private val STRING_TYPE: Type = String::class.java
private val PROVIDER_LIST_TYPE: Type = object : TypeToken<List<com.streamvault.domain.model.LegacyProvider>>() {}.type
private val PROVIDER_SNAPSHOT_LIST_TYPE: Type = object : TypeToken<List<ProviderBackupSnapshot>>() {}.type
private val PROVIDER_CREDENTIALS_LIST_TYPE: Type = object : TypeToken<List<ProviderCredentials>>() {}.type
private val SPORTS_PROVIDER_BACKUP_LIST_TYPE: Type = object : TypeToken<List<SportsProviderBackup>>() {}.type
private val SPORTS_PROVIDER_CREDENTIALS_BACKUP_LIST_TYPE: Type =
    object : TypeToken<List<SportsProviderCredentialsBackup>>() {}.type
private val EPG_SOURCE_TYPE: Type = com.streamvault.domain.model.EpgSource::class.java
private val EPG_SOURCE_LIST_TYPE: Type =
    object : TypeToken<List<com.streamvault.domain.model.EpgSource>>() {}.type
private val PROVIDER_EPG_ASSIGNMENT_TYPE: Type = ProviderEpgAssignmentBackup::class.java
private val PROVIDER_EPG_ASSIGNMENT_LIST_TYPE: Type =
    object : TypeToken<List<ProviderEpgAssignmentBackup>>() {}.type
private val MANUAL_EPG_MAPPING_TYPE: Type = ManualEpgMappingBackup::class.java
private val MANUAL_EPG_MAPPING_LIST_TYPE: Type =
    object : TypeToken<List<ManualEpgMappingBackup>>() {}.type
private val M3U_CLASSIFICATION_OVERRIDE_TYPE: Type = M3uClassificationOverrideBackup::class.java
private val M3U_CLASSIFICATION_OVERRIDE_LIST_TYPE: Type =
    object : TypeToken<List<M3uClassificationOverrideBackup>>() {}.type
private val M3U_CLASSIFICATION_RULE_TYPE: Type = M3uClassificationRuleBackup::class.java
private val M3U_CLASSIFICATION_RULE_LIST_TYPE: Type =
    object : TypeToken<List<M3uClassificationRuleBackup>>() {}.type
private val PROGRAM_REMINDER_TYPE: Type = ProgramReminderBackup::class.java
private val PORTABLE_FAVORITE_TYPE: Type = PortableFavoriteBackup::class.java
private val PORTABLE_CUSTOM_GROUP_TYPE: Type = PortableCustomGroupBackup::class.java
private val PORTABLE_PLAYBACK_HISTORY_TYPE: Type = PortablePlaybackHistoryBackup::class.java
private val PORTABLE_PROTECTED_CONTENT_TYPE: Type = PortableProtectedContentBackup::class.java
private val PORTABLE_HIDDEN_CONTENT_TYPE: Type = PortableHiddenContentBackup::class.java
private val PORTABLE_CONTENT_PREFERENCE_TYPE: Type = PortableContentPreferenceBackup::class.java
private val PORTABLE_VARIANT_CHOICE_TYPE: Type = PortableVariantChoiceBackup::class.java
private val PORTABLE_MANUAL_EPG_V14_TYPE: Type = PortableManualEpgMappingV14Backup::class.java
private val PORTABLE_MULTIVIEW_V14_TYPE: Type = PortableMultiViewPresetV14Backup::class.java
private val PROGRAM_REMINDER_LIST_TYPE: Type =
    object : TypeToken<List<ProgramReminderBackup>>() {}.type
private val PORTABLE_FAVORITE_LIST_TYPE: Type = object : TypeToken<List<PortableFavoriteBackup>>() {}.type
private val PORTABLE_CUSTOM_GROUP_LIST_TYPE: Type = object : TypeToken<List<PortableCustomGroupBackup>>() {}.type
private val PORTABLE_PLAYBACK_HISTORY_LIST_TYPE: Type =
    object : TypeToken<List<PortablePlaybackHistoryBackup>>() {}.type
private val PORTABLE_PROTECTED_CONTENT_LIST_TYPE: Type =
    object : TypeToken<List<PortableProtectedContentBackup>>() {}.type
private val PORTABLE_SEARCH_HISTORY_LIST_TYPE: Type =
    object : TypeToken<List<PortableSearchHistoryBackup>>() {}.type
private val PORTABLE_HIDDEN_CONTENT_LIST_TYPE: Type =
    object : TypeToken<List<PortableHiddenContentBackup>>() {}.type
private val PORTABLE_CONTENT_PREFERENCE_LIST_TYPE: Type = object : TypeToken<List<PortableContentPreferenceBackup>>() {}.type
private val PORTABLE_VARIANT_CHOICE_LIST_TYPE: Type = object : TypeToken<List<PortableVariantChoiceBackup>>() {}.type
private val PORTABLE_MANUAL_EPG_V14_LIST_TYPE: Type = object : TypeToken<List<PortableManualEpgMappingV14Backup>>() {}.type
private val PORTABLE_MULTIVIEW_V14_LIST_TYPE: Type = object : TypeToken<List<PortableMultiViewPresetV14Backup>>() {}.type
private val STREMIO_ADDON_BACKUP_TYPE: Type = StremioAddonBackup::class.java
private val STREMIO_ADDON_BACKUP_LIST_TYPE: Type = object : TypeToken<List<StremioAddonBackup>>() {}.type
private val STREMIO_PLAYBACK_HISTORY_BACKUP_TYPE: Type = StremioPlaybackHistoryBackup::class.java
private val STREMIO_PLAYBACK_HISTORY_BACKUP_LIST_TYPE: Type =
    object : TypeToken<List<StremioPlaybackHistoryBackup>>() {}.type

private fun StremioAddonEntity.toBackup() = StremioAddonBackup(
    installUrl = installUrl,
    manifestId = manifestId,
    name = name,
    version = version,
    manifestJson = manifestJson,
    enabled = enabled,
    sortOrder = sortOrder,
    catalogSettingsJson = catalogSettingsJson,
    createdAt = createdAt,
    updatedAt = updatedAt,
    manifestRefreshedAt = manifestRefreshedAt
)

private fun StremioAddonBackup.toEntity(id: Long) = StremioAddonEntity(
    id = id,
    installUrl = installUrl,
    manifestId = manifestId,
    name = name,
    version = version,
    manifestJson = manifestJson,
    enabled = enabled,
    sortOrder = sortOrder,
    catalogSettingsJson = catalogSettingsJson,
    createdAt = createdAt,
    updatedAt = updatedAt,
    manifestRefreshedAt = manifestRefreshedAt
)

private fun StremioPlaybackHistoryEntity.toBackup() = StremioPlaybackHistoryBackup(
    contentKey = contentKey,
    mediaType = mediaType,
    exactVideoId = exactVideoId,
    parentSeriesId = parentSeriesId,
    title = title,
    posterUrl = posterUrl,
    resumePositionMs = resumePositionMs,
    totalDurationMs = totalDurationMs,
    isWatched = isWatched,
    lastWatchedAt = lastWatchedAt,
    catalogOriginKey = catalogOriginKey,
    streamOriginKeyHint = streamOriginKeyHint,
    dismissedAtMs = dismissedAtMs
)

private fun StremioPlaybackHistoryBackup.toEntity() = StremioPlaybackHistoryEntity(
    contentKey = contentKey,
    mediaType = mediaType,
    exactVideoId = exactVideoId,
    parentSeriesId = parentSeriesId,
    title = title,
    posterUrl = posterUrl,
    resumePositionMs = resumePositionMs,
    totalDurationMs = totalDurationMs,
    isWatched = isWatched,
    lastWatchedAt = lastWatchedAt,
    catalogOriginKey = catalogOriginKey,
    streamOriginKeyHint = streamOriginKeyHint,
    dismissedAtMs = dismissedAtMs
)
private val FAVORITE_LIST_TYPE: Type = object : TypeToken<List<com.streamvault.domain.model.Favorite>>() {}.type
private val VIRTUAL_GROUP_LIST_TYPE: Type = object : TypeToken<List<com.streamvault.domain.model.VirtualGroup>>() {}.type
private val PLAYBACK_HISTORY_LIST_TYPE: Type = object : TypeToken<List<com.streamvault.domain.model.PlaybackHistory>>() {}.type
private val MULTIVIEW_PRESETS_TYPE: Type = object : TypeToken<Map<String, List<Long>>>() {}.type
private val PORTABLE_MULTIVIEW_PRESETS_TYPE: Type = object : TypeToken<Map<String, List<PortableChannelReference>>>() {}.type
private val PROTECTED_CATEGORY_LIST_TYPE: Type = object : TypeToken<List<ProtectedCategoryBackup>>() {}.type
private val SCHEDULED_RECORDING_LIST_TYPE: Type = object : TypeToken<List<ScheduledRecordingBackup>>() {}.type
private val CHANNEL_PREFERENCE_ENTITY_LIST_TYPE: Type = object : TypeToken<List<ChannelPreferenceEntity>>() {}.type
private val PLAYBACK_QUALITY_PREFERENCE_ENTITY_LIST_TYPE: Type =
    object : TypeToken<List<PlaybackQualityPreferenceEntity>>() {}.type

/**
 * Gson stores unknown enum constants as null even in non-null Kotlin fields. Detect an
 * enum field that is null although the JSON carried a value for it.
 */
internal fun hasUnknownEnumValue(item: Any, element: JsonElement): Boolean =
    hasUnknownEnumValue(item, element, 0)

private const val MAX_ENUM_CHECK_DEPTH = 24

// Nested objects and collections are walked too: an unknown constant deep inside (for example a
// new ContentType in a favorite's content reference) is also read as null by Gson (SET-13).
private fun hasUnknownEnumValue(item: Any?, element: JsonElement?, depth: Int): Boolean {
    if (item == null || element == null || element.isJsonNull || depth > MAX_ENUM_CHECK_DEPTH) return false
    when (item) {
        is Collection<*> -> {
            if (!element.isJsonArray) return false
            val array = element.asJsonArray
            val iterator = item.iterator()
            for (index in 0 until array.size()) {
                if (!iterator.hasNext()) break
                val value = iterator.next()
                val child = array[index]
                if (child.isJsonNull) continue
                if (value == null || hasUnknownEnumValue(value, child, depth + 1)) return true
            }
            return false
        }
        is Map<*, *> -> {
            if (!element.isJsonObject) return false
            val json = element.asJsonObject
            for ((key, value) in item) {
                val child = json.get(key?.toString() ?: continue)
                if (child == null || child.isJsonNull) continue
                if (value == null || hasUnknownEnumValue(value, child, depth + 1)) return true
            }
            return false
        }
        is Enum<*>, is CharSequence, is Number, is Boolean -> return false
    }
    if (!element.isJsonObject || !item.javaClass.name.startsWith("com.streamvault.")) return false
    val json = element.asJsonObject
    var cls: Class<*>? = item.javaClass
    while (cls != null && cls != Any::class.java) {
        for (field in cls.declaredFields) {
            val modifiers = field.modifiers
            if (java.lang.reflect.Modifier.isStatic(modifiers) || java.lang.reflect.Modifier.isTransient(modifiers)) continue
            val name = field.getAnnotation(com.google.gson.annotations.SerializedName::class.java)?.value
                ?: field.name
            val raw = json.get(name)
            if (raw == null || raw.isJsonNull) continue
            field.isAccessible = true
            val value = field.get(item)
            if (field.type.isEnum) {
                if (value == null) return true
            } else if (hasUnknownEnumValue(value, raw, depth + 1)) {
                return true
            }
        }
        cls = cls.superclass
    }
    return false
}

/**
 * SET-30: whether a restore may switch the device's active provider to the backup's. Requires the
 * preferences section to be imported and a non-"keep existing" strategy; a device that has no active
 * provider at all (fresh install) always adopts the backup's so it is not left with nothing selected.
 */
internal fun shouldApplyBackupActiveProvider(
    importPreferences: Boolean,
    conflictStrategy: BackupConflictStrategy,
    deviceHadActiveProvider: Boolean
): Boolean = !deviceHadActiveProvider ||
    (importPreferences && conflictStrategy != BackupConflictStrategy.KEEP_EXISTING)
