package com.streamvault.domain.settings

import kotlinx.coroutines.flow.map
import com.streamvault.domain.model.AppTextSize
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.domain.model.CastOpenBehavior
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.AppLandingDestination
import com.streamvault.domain.model.AppTimeFormat
import com.streamvault.domain.model.AppTheme
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.LiveClockFont
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveClockPosition
import com.streamvault.domain.model.LiveClockSize
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.model.PlayerSurfaceMode
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.model.RemoteColorButton
import com.streamvault.domain.model.RemoteShortcutPreferences
import com.streamvault.domain.model.RemoteShortcutProfile
import com.streamvault.domain.model.RemoteShortcutSelection
import com.streamvault.domain.model.TimeshiftBackendPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/** Seconds a double tap on the phone player seeks when nothing was chosen. */
const val PHONE_DOUBLE_TAP_SEEK_SECONDS_DEFAULT = 10

/** The amounts offered for the phone player's double-tap seek, in seconds. */
val PHONE_DOUBLE_TAP_SEEK_SECONDS_OPTIONS: List<Int> = listOf(5, 10, 15, 30)

/** Preference streams and commands consumed by settings; persistence remains in the data layer. */
interface SettingsPreferences {
    val hideStremioAddons: Flow<Boolean>

    suspend fun setHideStremioAddons(hidden: Boolean)

    /** Whether the rows with recommended movies and new series are put on the television's own home screen. */
    val tvHomeRecommendations: Flow<Boolean>

    suspend fun setTvHomeRecommendations(enabled: Boolean)

    val automaticSyncConfiguration: Flow<com.streamvault.domain.sync.AutomaticSyncConfiguration>
        get() = kotlinx.coroutines.flow.flowOf(com.streamvault.domain.sync.AutomaticSyncConfiguration())
    val automaticSyncStatuses: Flow<Map<Long, com.streamvault.domain.sync.AutomaticSyncStatus>>
        get() = kotlinx.coroutines.flow.flowOf(emptyMap())
    suspend fun setAutomaticSyncSettings(providerId: Long?, settings: com.streamvault.domain.sync.AutomaticSyncSettings?) {
        throw UnsupportedOperationException("Automatic sync preferences are unavailable")
    }

    /** App-wide fallback; Manual is always scoped to a category. */
    val defaultLiveChannelOrder: Flow<com.streamvault.domain.model.LiveChannelOrderMode>
        get() = kotlinx.coroutines.flow.flowOf(com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER)

    suspend fun setDefaultLiveChannelOrder(mode: com.streamvault.domain.model.LiveChannelOrderMode) {
        throw UnsupportedOperationException("Live channel sorting is unavailable")
    }

    val isIncognitoMode: Flow<Boolean>

    val useXtreamTextClassification: Flow<Boolean>

    val xtreamBase64TextCompatibility: Flow<Boolean>

    val playerMediaSessionEnabled: Flow<Boolean>

    val playerBackButtonVisibility: Flow<PlayerBackButtonVisibility>

    val playerConfirmClosePlayback: Flow<Boolean>

    /** Shows a close (exit app) button at the end of the top bar and in the Settings header. Off by default. */
    val showCloseButton: Flow<Boolean>

    val playerFastRetryOnTransientFailures: Flow<Boolean>

    val playerAudioDecoderMode: Flow<DecoderMode>

    val playerVideoDecoderMode: Flow<DecoderMode>

    val playerPlaybackBufferMode: Flow<PlaybackBufferMode>

    val playerSurfaceMode: Flow<PlayerSurfaceMode>

    val playerLiveStreamFormatMode: Flow<LiveStreamFormatMode>

    val playerVodHttpProtocolMode: Flow<VodHttpProtocolMode>

    val playerAudioOutputPreference: Flow<AudioOutputPreference>
    val playerForceStereoAudio: Flow<Boolean>

    val castAudioConversionPreference: Flow<CastAudioConversionPreference>

    val castOpenBehavior: Flow<CastOpenBehavior>

    val playerCompatibilityMemoryEnabled: Flow<Boolean>

    val playerPlaybackSpeed: Flow<Float>

    val playerExternalPlaybackMode: Flow<com.streamvault.domain.model.ExternalPlaybackMode>

    val playerAudioVideoOffsetMs: Flow<Int>

    val playerAudioVideoSyncEnabled: Flow<Boolean>

    val preferredAudioLanguage: Flow<String?>

    val playerSubtitleTextScale: Flow<Float>

    val playerSubtitleTextColor: Flow<Int>

    val playerSubtitleBackgroundColor: Flow<Int>

    val pinnedSubtitleLanguages: Flow<List<String>>

    val playerLiveTranslationEnabled: Flow<Boolean>

    val playerLiveTranslationEndpoint: Flow<String>

    val playerControlsTimeoutSeconds: Flow<Int>

    val playerLiveOverlayTimeoutSeconds: Flow<Int>

    val playerLiveClockEnabled: Flow<Boolean>

    val playerMovieClockEnabled: Flow<Boolean>

    val playerSeriesClockEnabled: Flow<Boolean>

    val playerLiveClockPosition: Flow<LiveClockPosition>

    val playerLiveClockSize: Flow<LiveClockSize>

    val playerLiveClockFont: Flow<LiveClockFont>

    val playerNoticeTimeoutSeconds: Flow<Int>

    val playerDiagnosticsTimeoutSeconds: Flow<Int>

    val playbackQualityPreferences: Flow<PlaybackQualityPreferences>

    fun getPlaybackQualityPreference(
        scope: PlaybackQualityPreferenceScope
    ): Flow<ScopedPlaybackQualityPreference?> = flowOf(null)

    suspend fun setPlaybackQualityPreference(
        scope: PlaybackQualityPreferenceScope,
        preference: ScopedPlaybackQualityPreference
    ) {
        throw UnsupportedOperationException("Scoped playback quality preferences are unavailable")
    }

    suspend fun clearPlaybackQualityPreference(scope: PlaybackQualityPreferenceScope) {
        throw UnsupportedOperationException("Scoped playback quality preferences are unavailable")
    }

    /** Every limit saved for a provider, channel, movie or series. */
    val savedPlaybackQualityLimits: Flow<List<SavedPlaybackQualityLimit>>
        get() = flowOf(emptyList())

    val playerWifiMaxVideoHeight: Flow<Int?>

    val playerEthernetMaxVideoHeight: Flow<Int?>

    val playerTimeshiftEnabled: Flow<Boolean>

    val playerTimeshiftDepthMinutes: Flow<Int>

    val playerTimeshiftBackend: Flow<TimeshiftBackendPreference>

    val m3uCatchUpQueryFormat: Flow<String>

    suspend fun setM3uCatchUpQueryFormat(format: String)

    val defaultStopPlaybackTimerMinutes: Flow<Int>

    val defaultIdleStandbyTimerMinutes: Flow<Int>

    val lastSpeedTestMegabits: Flow<Double?>

    val lastSpeedTestTimestamp: Flow<Long?>

    val lastSpeedTestTransport: Flow<String?>

    val lastSpeedTestRecommendedHeight: Flow<Int?>

    val lastSpeedTestEstimated: Flow<Boolean>

    val parentalControlLevel: Flow<Int>

    val hasParentalPin: Flow<Boolean>
    /** Recordings and downloads that stay locked after their provider, and so their catalog item, is gone. */
    val protectedRecordingIds: Flow<Set<String>>
    val protectedDownloadIds: Flow<Set<String>>

    suspend fun setLastActiveProviderId(id: Long)

    suspend fun setParentalControlLevel(level: Int)

    suspend fun setIncognitoMode(enabled: Boolean)

    suspend fun setUseXtreamTextClassification(enabled: Boolean)

    suspend fun setXtreamBase64TextCompatibility(enabled: Boolean)

    suspend fun bumpXtreamTextImportGeneration(): Long

    suspend fun getXtreamTextImportGeneration(): Long

    suspend fun getXtreamTextImportAppliedGeneration(providerId: Long): Long

    suspend fun markXtreamTextImportApplied(providerId: Long, generation: Long)

    val playerRefreshRateMatchingEnabled: Flow<Boolean> get() = kotlinx.coroutines.flow.flowOf(true)

    val preventStandbyDuringPlayback: Flow<Boolean>

    val autoPlayNextEpisode: Flow<Boolean>

    val autoCheckAppUpdates: Flow<Boolean>

    val autoDownloadAppUpdates: Flow<Boolean>

    val lastAppUpdateCheckTimestamp: Flow<Long?>

    val lastAppUpdateFailureTimestamp: Flow<Long?>

    val cachedAppUpdateVersionName: Flow<String?>

    val cachedAppUpdateVersionCode: Flow<Int?>

    val cachedAppUpdateReleaseUrl: Flow<String?>

    val cachedAppUpdateDownloadUrl: Flow<String?>

    val cachedAppUpdateDownloadSha256: Flow<String?>

    val cachedAppUpdateReleaseNotes: Flow<String>

    val cachedAppUpdatePublishedAt: Flow<String?>

    val lastMaintenanceSnapshot: Flow<DatabaseMaintenanceSnapshot?>

    val zapAutoRevert: Flow<Boolean>

    /** How the remote's arrows and CH keys behave on Live TV. */
    val liveRemoteLayout: Flow<LiveRemoteLayout>

    val recordingWifiOnly: Flow<Boolean>

    /** Pause running downloads while the in-app player plays (default off). */
    val pauseDownloadsDuringPlayback: Flow<Boolean>
        get() = kotlinx.coroutines.flow.flowOf(false)

    /** Phone player: turn the screen to landscape when playback starts (default off). */
    val phoneRotateOnPlaybackStart: Flow<Boolean>
        get() = kotlinx.coroutines.flow.flowOf(false)

    /** Phone player: keep playing (audio) when the screen turns off or the app is left (default off). */
    val continuePlaybackInBackground: Flow<Boolean>
        get() = kotlinx.coroutines.flow.flowOf(false)

    /** Phone player: vertical drags over the video change brightness and volume (default on). */
    val phonePlayerLevelGestures: Flow<Boolean>
        get() = kotlinx.coroutines.flow.flowOf(true)

    /** Phone player: seconds a double tap on the video seeks, one of [PHONE_DOUBLE_TAP_SEEK_SECONDS_OPTIONS]. */
    val phoneDoubleTapSeekSeconds: Flow<Int>
        get() = kotlinx.coroutines.flow.flowOf(PHONE_DOUBLE_TAP_SEEK_SECONDS_DEFAULT)

    val recordingPaddingBeforeMinutes: Flow<Int>

    val recordingPaddingAfterMinutes: Flow<Int>

    suspend fun setZapAutoRevert(enabled: Boolean)

    suspend fun setLiveRemoteLayout(layout: LiveRemoteLayout)

    suspend fun setRecordingWifiOnly(enabled: Boolean)

    suspend fun setPauseDownloadsDuringPlayback(enabled: Boolean) = Unit

    suspend fun setPhoneRotateOnPlaybackStart(enabled: Boolean) = Unit

    suspend fun setContinuePlaybackInBackground(enabled: Boolean) = Unit

    suspend fun setPhonePlayerLevelGestures(enabled: Boolean) = Unit

    suspend fun setPhoneDoubleTapSeekSeconds(seconds: Int) = Unit

    suspend fun setRecordingPaddingBeforeMinutes(minutes: Int)

    suspend fun setRecordingPaddingAfterMinutes(minutes: Int)

    suspend fun setPlayerRefreshRateMatchingEnabled(enabled: Boolean) {}

    suspend fun setPreventStandbyDuringPlayback(prevent: Boolean)

    suspend fun setAutoPlayNextEpisode(enabled: Boolean)

    suspend fun setAutoCheckAppUpdates(enabled: Boolean)

    suspend fun setAutoDownloadAppUpdates(enabled: Boolean)

    suspend fun setLastAppUpdateCheckTimestamp(timestampMs: Long?)

    suspend fun setLastAppUpdateFailureTimestamp(timestampMs: Long?)

    suspend fun setLastAppUpdateAttemptTimestamp(timestampMs: Long?)

    suspend fun setLastAppUpdateOutcome(outcome: String?)

    suspend fun setCachedAppUpdateRelease(
        versionName: String?,
        versionCode: Int?,
        releaseUrl: String?,
        downloadUrl: String?,
        downloadSha256: String?,
        releaseNotes: String?,
        publishedAt: String?
    )

    suspend fun setPlayerMediaSessionEnabled(enabled: Boolean)

    suspend fun setPlayerBackButtonVisibility(visibility: PlayerBackButtonVisibility)

    suspend fun setPlayerConfirmClosePlayback(enabled: Boolean)

    suspend fun setShowCloseButton(enabled: Boolean)

    suspend fun setPlayerFastRetryOnTransientFailures(enabled: Boolean)

    suspend fun setPlayerAudioDecoderMode(mode: DecoderMode)

    suspend fun setPlayerVideoDecoderMode(mode: DecoderMode)

    suspend fun setPlayerPlaybackBufferMode(mode: PlaybackBufferMode)

    suspend fun setPlayerAudioOutputPreference(preference: AudioOutputPreference)
    suspend fun setPlayerForceStereoAudio(enabled: Boolean)

    suspend fun setCastAudioConversionPreference(preference: CastAudioConversionPreference)

    suspend fun setCastOpenBehavior(behavior: CastOpenBehavior)

    suspend fun setPlayerCompatibilityMemoryEnabled(enabled: Boolean)

    suspend fun setPlayerSurfaceMode(mode: PlayerSurfaceMode)

    suspend fun setPlayerLiveStreamFormatMode(mode: LiveStreamFormatMode)

    suspend fun setPlayerVodHttpProtocolMode(mode: VodHttpProtocolMode)

    suspend fun setPlayerPlaybackSpeed(speed: Float)

    suspend fun setPlayerExternalPlaybackMode(mode: com.streamvault.domain.model.ExternalPlaybackMode)

    suspend fun setPlayerAudioVideoOffsetMs(offsetMs: Int)

    suspend fun setPlayerAudioVideoSyncEnabled(enabled: Boolean)

    suspend fun setPreferredAudioLanguage(languageTag: String?)

    suspend fun setPlayerSubtitleTextScale(scale: Float)

    suspend fun setPlayerSubtitleTextColor(colorArgb: Int)

    suspend fun setPlayerSubtitleBackgroundColor(colorArgb: Int)

    suspend fun setPinnedSubtitleLanguages(languages: List<String>)

    suspend fun setPlayerLiveTranslationEnabled(enabled: Boolean)

    suspend fun setPlayerLiveTranslationEndpoint(endpoint: String)

    suspend fun setPlayerControlsTimeoutSeconds(seconds: Int)

    suspend fun setPlayerLiveOverlayTimeoutSeconds(seconds: Int)

    suspend fun setPlayerLiveClockEnabled(enabled: Boolean)

    suspend fun setPlayerMovieClockEnabled(enabled: Boolean)

    suspend fun setPlayerSeriesClockEnabled(enabled: Boolean)

    suspend fun setPlayerLiveClockPosition(position: LiveClockPosition)

    suspend fun setPlayerLiveClockSize(size: LiveClockSize)

    suspend fun setPlayerLiveClockFont(font: LiveClockFont)

    suspend fun setPlayerNoticeTimeoutSeconds(seconds: Int)

    suspend fun setPlayerDiagnosticsTimeoutSeconds(seconds: Int)

    suspend fun setPlaybackQualityPreferences(preferences: PlaybackQualityPreferences)

    /** Changes the general quality values in one transaction, so quick changes cannot undo each other. */
    suspend fun updatePlaybackQualityPreferences(
        transform: (PlaybackQualityPreferences) -> PlaybackQualityPreferences
    )

    /** Switches profile. Custom starts from the previous profile's limits only until it has values of its own. */
    suspend fun selectPlaybackQualityProfile(profile: PlaybackQualityProfile)

    suspend fun setPlayerWifiMaxVideoHeight(maxHeight: Int?)

    suspend fun setPlayerEthernetMaxVideoHeight(maxHeight: Int?)

    suspend fun setPlayerTimeshiftEnabled(enabled: Boolean)

    suspend fun setPlayerTimeshiftDepthMinutes(minutes: Int)

    suspend fun setPlayerTimeshiftBackend(preference: TimeshiftBackendPreference)

    suspend fun setDefaultStopPlaybackTimerMinutes(minutes: Int)

    suspend fun setDefaultIdleStandbyTimerMinutes(minutes: Int)

    suspend fun setLastSpeedTestResult(
        megabitsPerSecond: Double?,
        measuredAtMs: Long?,
        transport: String?,
        recommendedMaxHeight: Int?,
        estimated: Boolean
    )

    /** Also ends the recovery code of the previous PIN; see [createParentalRecoveryCode]. */
    suspend fun setParentalPin(pin: String)

    /** True when the stored PIN has a recovery code. */
    val hasParentalRecoveryCode: Flow<Boolean>

    /**
     * Replaces the recovery code and returns the new one (ASCII digits), which is not stored and cannot be read
     * again. Null without a PIN. The caller must have verified the PIN, or just set it.
     */
    suspend fun createParentalRecoveryCode(): String?

    /**
     * Checks a recovery code without using it up. Spaces and dashes are ignored. Wrong codes count towards the same
     * lockout as wrong PINs; nothing counts while no code is stored.
     */
    suspend fun verifyParentalRecoveryCode(code: String): Boolean

    /** Sets [newPin] if [code] is right and returns the recovery code that replaces it; null otherwise. */
    suspend fun resetParentalPin(code: String, newPin: String): String?

    /** Removes the PIN and turns parental control off. The caller must verify the current PIN first. */
    suspend fun removeParentalPin()

    /** Returns false when no PIN is stored; such calls never count toward the lockout. */
    suspend fun verifyParentalPin(pin: String): Boolean

    /** Time left before PIN entry is accepted again after too many wrong PINs; 0 when not locked out. */
    fun parentalPinLockoutRemainingMs(): Long = 0L

    val appLanguage: Flow<String>

    val remoteShortcutPreferences: Flow<RemoteShortcutPreferences>

    suspend fun setAppLanguage(language: String)

    suspend fun setRemoteShortcutSelection(
        profile: RemoteShortcutProfile,
        button: RemoteColorButton,
        selection: RemoteShortcutSelection
    )

    val appLandingDestination: Flow<AppLandingDestination>

    val appTopLevelDestinations: Flow<List<AppTopLevelDestination>>

    val appHomeDashboardShelves: Flow<List<AppHomeDashboardShelf>>

    suspend fun setAppLandingDestination(destination: AppLandingDestination)

    suspend fun setAppTopLevelDestinations(destinations: List<AppTopLevelDestination>)

    suspend fun setAppHomeDashboardShelves(shelves: List<AppHomeDashboardShelf>)

    val appTimeFormat: Flow<AppTimeFormat>

    suspend fun setAppTimeFormat(format: AppTimeFormat)

    val appTextSize: Flow<AppTextSize>
        get() = kotlinx.coroutines.flow.flowOf(AppTextSize())

    suspend fun setAppTextSize(value: AppTextSize) {}

    val appTheme: Flow<AppTheme>

    suspend fun setAppTheme(theme: AppTheme)

    val liveTvChannelMode: Flow<String?>

    suspend fun setLiveTvChannelMode(mode: String)

    val liveTvAutoHideCategories: Flow<Boolean>

    suspend fun setLiveTvAutoHideCategories(enabled: Boolean)

    val showLiveSourceSwitcher: Flow<Boolean>

    suspend fun setShowLiveSourceSwitcher(enabled: Boolean)

    val showFavoritesCategory: Flow<Boolean>

    suspend fun setShowFavoritesCategory(enabled: Boolean)

    val showAllChannelsCategory: Flow<Boolean>

    suspend fun setShowAllChannelsCategory(enabled: Boolean)

    val showRecentChannelsCategory: Flow<Boolean>

    suspend fun setShowRecentChannelsCategory(enabled: Boolean)

    val liveTvQuickFilterVisibility: Flow<String?>

    suspend fun setLiveTvQuickFilterVisibility(mode: String)

    val liveTvCategoryFilters: Flow<List<String>>

    suspend fun addLiveTvCategoryFilter(filter: String): Boolean

    suspend fun removeLiveTvCategoryFilter(filter: String): Boolean

    val hideDecorativeLiveRows: Flow<Boolean>

    suspend fun setHideDecorativeLiveRows(hide: Boolean)

    /** Whether "Check channels" results use green and amber, or only the normal text color. */
    val streamCheckColors: Flow<Boolean>

    suspend fun setStreamCheckColors(enabled: Boolean)

    val liveChannelNumberingMode: Flow<ChannelNumberingMode>

    suspend fun setLiveChannelNumberingMode(mode: ChannelNumberingMode)

    val liveChannelGroupingMode: Flow<LiveChannelGroupingMode>

    suspend fun setLiveChannelGroupingMode(mode: LiveChannelGroupingMode)

    val groupedChannelLabelMode: Flow<GroupedChannelLabelMode>

    suspend fun setGroupedChannelLabelMode(mode: GroupedChannelLabelMode)

    val liveVariantPreferenceMode: Flow<LiveVariantPreferenceMode>

    suspend fun setLiveVariantPreferenceMode(mode: LiveVariantPreferenceMode)

    val vodDuplicateHandlingMode: Flow<VodDuplicateHandlingMode>

    suspend fun setVodDuplicateHandlingMode(mode: VodDuplicateHandlingMode)

    val vodVariantPreferenceMode: Flow<VodVariantPreferenceMode>

    suspend fun setVodVariantPreferenceMode(mode: VodVariantPreferenceMode)

    val movieFeaturedMode: Flow<String?> get() = flowOf(null)
    val seriesFeaturedMode: Flow<String?> get() = flowOf(null)
    suspend fun setVodFeaturedMode(series: Boolean, mode: String) {
        throw UnsupportedOperationException("Featured preferences unavailable")
    }

    val vodViewMode: Flow<String?>

    suspend fun setVodViewMode(mode: String)

    val vodTypeBadgeAsIcon: Flow<Boolean>

    suspend fun setVodTypeBadgeAsIcon(enabled: Boolean)

    val vodInfiniteScroll: Flow<Boolean>

    suspend fun setVodInfiniteScroll(enabled: Boolean)

    val vodPortalSearch: Flow<Boolean>

    suspend fun setVodPortalSearch(enabled: Boolean)

    val showTraktTrendingMovies: Flow<Boolean>

    suspend fun setShowTraktTrendingMovies(enabled: Boolean)

    val showTraktPopularMovies: Flow<Boolean>

    suspend fun setShowTraktPopularMovies(enabled: Boolean)

    val showTraktTrendingSeries: Flow<Boolean>

    suspend fun setShowTraktTrendingSeries(enabled: Boolean)

    val showTraktPopularSeries: Flow<Boolean>

    suspend fun setShowTraktPopularSeries(enabled: Boolean)



    val guideDefaultCategoryId: Flow<Long?>

    suspend fun setGuideDefaultCategoryId(categoryId: Long)

    val epgTimeShiftsByProvider: Flow<Map<Long, Int>>

    suspend fun setEpgTimeShiftMinutes(providerId: Long, minutes: Int)

    /**
     * Per-provider zone id used to read offset-less timestamps in the provider's XMLTV guide.
     * Providers without an entry use the default (UTC).
     */
    val epgTimezonesByProvider: Flow<Map<Long, String>>

    /** Stores [zoneId] for [providerId]; null or blank restores the default. */
    suspend fun setEpgTimezoneId(providerId: Long, zoneId: String?)

    fun getHiddenCategoryIds(providerId: Long, type: ContentType): Flow<Set<Long>>

    suspend fun setCategoryHidden(
        providerId: Long,
        type: ContentType,
        categoryId: Long,
        hidden: Boolean
    )

    suspend fun setHiddenCategoryIds(
        providerId: Long,
        type: ContentType,
        categoryIds: Set<Long>
    )

    fun getCategorySortMode(providerId: Long, type: ContentType): Flow<CategorySortMode>

    suspend fun setCategorySortMode(providerId: Long, type: ContentType, mode: CategorySortMode)

    fun getLiveCategoryOrder(providerId: Long): Flow<com.streamvault.domain.model.LiveCategoryOrder> =
        getCategorySortMode(providerId, ContentType.LIVE).map { com.streamvault.domain.model.LiveCategoryOrder(sortMode = it) }

    suspend fun saveLiveCategoryOrder(
        providerId: Long, expectedRevision: Long, order: com.streamvault.domain.model.LiveCategoryOrder
    ): com.streamvault.domain.model.SaveLiveCategoryOrderResult = throw UnsupportedOperationException()

    /** Atomically saves the category order and pin membership under the same revision. */
    suspend fun saveLiveCategoryOrderWithPins(
        providerId: Long, expectedRevision: Long, order: com.streamvault.domain.model.LiveCategoryOrder
    ): com.streamvault.domain.model.SaveLiveCategoryOrderResult = throw UnsupportedOperationException()

    /** Combined category order is keyed by the profile's portable identity, never its local row id. */
    fun getCombinedLiveCategoryOrder(profileIdentity: String): Flow<com.streamvault.domain.model.LiveCategoryOrder> =
        kotlinx.coroutines.flow.flowOf(com.streamvault.domain.model.LiveCategoryOrder())

    suspend fun saveCombinedLiveCategoryOrder(
        profileIdentity: String,
        expectedRevision: Long,
        order: com.streamvault.domain.model.LiveCategoryOrder
    ): com.streamvault.domain.model.SaveLiveCategoryOrderResult = throw UnsupportedOperationException()

    val multiViewCenterTwoSlotLayout: Flow<Boolean>

    suspend fun setMultiViewCenterTwoSlotLayout(enabled: Boolean)

    val multiViewRespectProviderConnectionLimit: Flow<Boolean>

    suspend fun setMultiViewRespectProviderConnectionLimit(enabled: Boolean)

    suspend fun clearAllRecentData()

    /** When the watch history was last cleared, or null when it never was. */
    suspend fun getHistoryClearedAtMs(): Long? = null
}

/** The limit saved for [scope], else the one at [fallback]: a limit saved earlier for all versions of a channel. */
fun SettingsPreferences.getPlaybackQualityPreference(
    scope: PlaybackQualityPreferenceScope?,
    fallback: PlaybackQualityPreferenceScope?
): Flow<ScopedPlaybackQualityPreference?> {
    val saved = scope?.let(::getPlaybackQualityPreference) ?: flowOf(null)
    if (fallback == null) return saved
    return saved.combine(getPlaybackQualityPreference(fallback)) { own, shared -> own ?: shared }
}

/** The limit that applies to the version of [channel] that plays now. */
fun SettingsPreferences.getLivePlaybackQualityPreference(
    channel: com.streamvault.domain.model.Channel
): Flow<ScopedPlaybackQualityPreference?> = getPlaybackQualityPreference(
    scope = PlaybackQualityPreferenceScope.liveChannel(
        channel.providerId, channel.currentVariant?.streamId?.takeIf { it > 0L } ?: channel.streamId
    ),
    fallback = PlaybackQualityPreferenceScope.liveChannelGroup(channel.providerId, channel.logicalGroupId)
)
