package com.streamvault.data.preferences

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.streamvault.domain.model.AppTextSize
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.PlaybackQualityPreferenceDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.data.local.entity.PlaybackQualityPreferenceEntity
import com.streamvault.domain.settings.DatabaseMaintenanceSnapshot
import com.streamvault.domain.settings.PlayerPreferences
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlaybackQualityProfile
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.SavedPlaybackQualityLimit
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.settings.SubtitleLanguageOrdering
import com.streamvault.domain.model.GroupedChannelLabelMode
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.domain.model.CastOpenBehavior
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.AppLandingDestination
import com.streamvault.domain.model.AppTimeFormat
import com.streamvault.domain.model.AppTheme
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.LiveClockFont
import com.streamvault.domain.model.LiveClockPosition
import com.streamvault.domain.model.LiveClockSize
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.LiveVariantPreferenceMode
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.model.VodVariantObservation
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.model.PlayerSurfaceMode
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.provider.DEFAULT_M3U_CATCH_UP_QUERY_FORMAT
import com.streamvault.domain.settings.VodTrackPreferenceScope
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.sports.provider.SportsEventSourceMode
import com.streamvault.domain.sports.provider.SportsEventSourcePreference
import com.streamvault.domain.sports.provider.SportsEventSourceSettings
import com.streamvault.domain.sports.provider.SportsScoreSourceMode
import com.streamvault.domain.sports.provider.SportsScoreSourcePreference
import com.streamvault.domain.sports.provider.SportsScoreSourceSettings
import com.streamvault.domain.sports.provider.SportsStandingsSourceMode
import com.streamvault.domain.sports.provider.SportsStandingsSourcePreference
import com.streamvault.domain.sports.provider.SportsStandingsSourceSettings
import com.streamvault.domain.sports.provider.SportsMetadataSourceMode
import com.streamvault.domain.sports.provider.SportsMetadataSourcePreference
import com.streamvault.domain.sports.provider.SportsMetadataSourceSettings
import com.streamvault.domain.model.RemoteColorButton
import com.streamvault.domain.model.RemoteShortcutPreferences
import com.streamvault.domain.model.RemoteShortcutProfile
import com.streamvault.domain.model.RemoteShortcutSelection
import com.streamvault.domain.model.SearchHistoryScope
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.manager.ParentalPinVerifier
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import com.streamvault.domain.trakt.TraktFeaturePreferences
import java.security.SecureRandom
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

private const val PREFERENCES_DATASTORE_NAME = "user_preferences"
private const val SPORTS_EVENT_CHANNEL_PICK_PREFIX = "sports_event_channel_pick_"

private fun sportsEventChannelPickKeyName(eventId: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(eventId.toByteArray(Charsets.UTF_8))
    val hexDigits = "0123456789abcdef"
    val suffix = buildString(digest.size * 2) {
        digest.forEach { byte ->
            val value = byte.toInt() and 0xff
            append(hexDigits[value ushr 4])
            append(hexDigits[value and 0x0f])
        }
    }
    return SPORTS_EVENT_CHANNEL_PICK_PREFIX + suffix
}

data class SportsEventChannelPick(
    val providerId: Long,
    val channelId: Long,
    val expiresAtMillis: Long,
)

private fun VodTrackPreferenceScope.storageKey(): String = when (this) {
    is VodTrackPreferenceScope.Movie -> "$providerId|movie|$contentId"
    is VodTrackPreferenceScope.Series -> "$providerId|series|$contentId"
}

@Singleton
class PreferencesCorruptionRecovery @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private companion object {
        const val MAX_SNAPSHOT_BYTES = 4L * 1024L * 1024L
        const val MAX_SNAPSHOTS = 3
        const val NOTICE_MARKER = "notice-pending"
    }

    private val lastRecoveryAt = AtomicLong(0L)
    private val noticeMarker get() = File(File(context.filesDir, "preference-recovery"), NOTICE_MARKER)
    private val pendingNotice by lazy { MutableStateFlow(noticeMarker.isFile) }

    /** True until the user has been told that the settings were reset. */
    val noticePending: StateFlow<Boolean> get() = pendingNotice

    fun dismissNotice() {
        noticeMarker.delete()
        pendingNotice.value = false
    }

    fun recover(
        cause: Throwable,
        dataStoreName: String = PREFERENCES_DATASTORE_NAME
    ): Preferences {
        val recoveredAt = System.currentTimeMillis()
        lastRecoveryAt.set(recoveredAt)
        val directory = File(context.filesDir, "preference-recovery").apply { mkdirs() }
        runCatching {
            val source = context.preferencesDataStoreFile(dataStoreName)
            if (!source.isFile) return@runCatching
            val snapshot = File(directory, "$dataStoreName.corrupt-$recoveredAt")
            source.inputStream().use { input ->
                snapshot.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var remaining = MAX_SNAPSHOT_BYTES
                    while (remaining > 0L) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            }
            directory.listFiles { _, name ->
                name.startsWith("$dataStoreName.corrupt-")
            }?.sortedByDescending(File::lastModified)
                ?.drop(MAX_SNAPSHOTS)
                ?.forEach(File::delete)
        }
        runCatching {
            File(directory, "$dataStoreName.recovery").writeText(
                "timestamp=$recoveredAt\n" +
                    "type=${cause::class.java.name}\n" +
                    "message=${cause.message.orEmpty().take(512)}\n"
            )
        }
        runCatching { noticeMarker.writeText("") }
        pendingNotice.value = true
        Log.e("PreferencesRecovery", "Preferences DataStore was corrupt; defaults restored", cause)
        return emptyPreferences()
    }

    fun lastRecoveryTimestamp(): Long = lastRecoveryAt.get()
}

private fun sanitizePlaybackTimerMinutes(minutes: Int): Int = when (minutes) {
    0, 15, 30, 45, 60, 90, 120 -> minutes
    in Int.MIN_VALUE..7 -> 0
    in 8..22 -> 15
    in 23..37 -> 30
    in 38..52 -> 45
    in 53..75 -> 60
    in 76..105 -> 90
    else -> 120
}

internal fun parsePlaybackBufferModePreference(saved: String?): PlaybackBufferMode =
    parseKnownPlaybackBufferMode(saved) ?: PlaybackBufferMode.AUTO

/** A known mode, or null. The removed SMALL mode played exactly like AUTO, so it maps there. */
internal fun parseKnownPlaybackBufferMode(saved: String?): PlaybackBufferMode? = when (saved) {
    null -> null
    LEGACY_SMALL_PLAYBACK_BUFFER_MODE -> PlaybackBufferMode.AUTO
    else -> PlaybackBufferMode.entries.firstOrNull { it.name == saved }
}

private const val LEGACY_SMALL_PLAYBACK_BUFFER_MODE = "SMALL"

internal fun parseDecoderModePreference(saved: String?, legacySaved: String? = null): DecoderMode =
    saved?.let { value -> DecoderMode.entries.firstOrNull { it.name == value } }
        ?: legacySaved?.let { value -> DecoderMode.entries.firstOrNull { it.name == value } }
        ?: DecoderMode.AUTO

internal fun parseTimeshiftBackendPreference(saved: String?): TimeshiftBackendPreference =
    saved?.let { value -> TimeshiftBackendPreference.entries.firstOrNull { it.name == value } }
        ?: TimeshiftBackendPreference.AUTOMATIC

internal fun parseAppThemePreference(saved: String?): AppTheme = AppTheme.fromStorage(saved)

@Singleton
class PreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val channelPreferenceDao: ChannelPreferenceDao,
    private val playbackQualityPreferenceDao: PlaybackQualityPreferenceDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val corruptionRecovery: PreferencesCorruptionRecovery
) : ParentalControlSessionStore, ParentalPinVerifier, PlayerPreferences, TraktFeaturePreferences,
    WatchProgressSyncSettings, com.streamvault.data.sync.progress.WatchProgressSyncState,
    SportsEventSourceSettings, SportsScoreSourceSettings, SportsStandingsSourceSettings, SportsMetadataSourceSettings {
    private val preferencesDataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { cause ->
                corruptionRecovery.recover(cause)
            },
            produceFile = { context.preferencesDataStoreFile(PREFERENCES_DATASTORE_NAME) }
        )
    }

    override val automaticSyncConfiguration: Flow<com.streamvault.domain.sync.AutomaticSyncConfiguration> = preferencesDataStore.data.map { values ->
        val defaults = readAutomaticSyncSettings(values[stringPreferencesKey("automatic_sync_defaults")])
        val providers = values.asMap().mapNotNull { (key, value) ->
            key.name.removePrefix("automatic_sync_provider_").toLongOrNull()
                ?.takeIf { key.name.startsWith("automatic_sync_provider_") }
                ?.let { it to readAutomaticSyncSettings(value as? String) }
        }.toMap()
        com.streamvault.domain.sync.AutomaticSyncConfiguration(defaults, providers)
    }

    override val automaticSyncStatuses: Flow<Map<Long, com.streamvault.domain.sync.AutomaticSyncStatus>> = preferencesDataStore.data.map { values ->
        values.asMap().mapNotNull { (key, value) ->
            val id = key.name.takeIf { it.startsWith("automatic_sync_status_") }
                ?.removePrefix("automatic_sync_status_")?.toLongOrNull() ?: return@mapNotNull null
            runCatching { id to com.google.gson.Gson().fromJson(value as String, com.streamvault.domain.sync.AutomaticSyncStatus::class.java) }.getOrNull()
        }.toMap()
    }

    fun getExcludedSports(): Flow<Set<String>> = preferencesDataStore.data.map {
        it[stringSetPreferencesKey("sports_excluded_sports")].orEmpty()
    }

    fun getExcludedSportsLeagues(): Flow<Set<String>> = preferencesDataStore.data.map {
        it[stringSetPreferencesKey("sports_excluded_leagues")].orEmpty()
    }

    /** One-time rebuild of the catalog search indexes by daily maintenance (DatabaseMaintenanceManager). */
    suspend fun isSearchIndexCleanupDone(): Boolean =
        preferencesDataStore.data.first()[PreferencesKeys.SEARCH_INDEX_CLEANUP_DONE] ?: false

    suspend fun markSearchIndexCleanupDone() {
        preferencesDataStore.edit { it[PreferencesKeys.SEARCH_INDEX_CLEANUP_DONE] = true }
    }

    /** The adult category names (`AdultContentNameClassifier.VERSION`) the stored library was last checked with. */
    suspend fun adultCategoryCheckVersion(): Int =
        preferencesDataStore.data.first()[PreferencesKeys.ADULT_CATEGORY_CHECK_VERSION] ?: 0

    suspend fun setAdultCategoryCheckVersion(version: Int) {
        preferencesDataStore.edit { it[PreferencesKeys.ADULT_CATEGORY_CHECK_VERSION] = version }
    }

    suspend fun setSportsSportIncluded(sport: String, included: Boolean) {
        preferencesDataStore.edit { values ->
            val key = stringSetPreferencesKey("sports_excluded_sports")
            values[key] = if (included) values[key].orEmpty() - sport else values[key].orEmpty() + sport
        }
    }

    suspend fun setSportsLeagueIncluded(league: String, included: Boolean) {
        preferencesDataStore.edit { values ->
            val key = stringSetPreferencesKey("sports_excluded_leagues")
            values[key] = if (included) values[key].orEmpty() - league else values[key].orEmpty() + league
        }
    }

    /** Replaces both exclusion sets at once; used by backup restore. Empty sets clear the setting. */
    suspend fun replaceSportsExclusions(sports: Set<String>, leagues: Set<String>) {
        preferencesDataStore.edit { values ->
            val sportsKey = stringSetPreferencesKey("sports_excluded_sports")
            val leaguesKey = stringSetPreferencesKey("sports_excluded_leagues")
            if (sports.isEmpty()) values.remove(sportsKey) else values[sportsKey] = sports
            if (leagues.isEmpty()) values.remove(leaguesKey) else values[leaguesKey] = leagues
        }
    }

    suspend fun resetSportsInclusions() {
        preferencesDataStore.edit { values ->
            values.remove(stringSetPreferencesKey("sports_excluded_sports"))
            values.remove(stringSetPreferencesKey("sports_excluded_leagues"))
        }
    }

    override val eventSourcePreference: Flow<SportsEventSourcePreference> = preferencesDataStore.data.map { values ->
        val mode = values[PreferencesKeys.SPORTS_EVENT_SOURCE_MODE]
            ?.let { saved -> SportsEventSourceMode.entries.firstOrNull { it.name == saved } }
            ?: SportsEventSourceMode.AUTOMATIC
        val instanceId = values[PreferencesKeys.SPORTS_EVENT_SOURCE_INSTANCE_ID]
            ?.takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) }
        when {
            mode == SportsEventSourceMode.PROVIDER && instanceId != null ->
                SportsEventSourcePreference.provider(instanceId)
            mode == SportsEventSourceMode.EPG -> SportsEventSourcePreference.EPG
            else -> SportsEventSourcePreference.AUTOMATIC
        }
    }

    override suspend fun setEventSourcePreference(preference: SportsEventSourcePreference) {
        preferencesDataStore.edit { values ->
            values[PreferencesKeys.SPORTS_EVENT_SOURCE_MODE] = preference.mode.name
            if (preference.mode == SportsEventSourceMode.PROVIDER) {
                values[PreferencesKeys.SPORTS_EVENT_SOURCE_INSTANCE_ID] = requireNotNull(preference.providerInstanceId)
            } else {
                values.remove(PreferencesKeys.SPORTS_EVENT_SOURCE_INSTANCE_ID)
            }
        }
    }

    override val scoreSourcePreference: Flow<SportsScoreSourcePreference> = preferencesDataStore.data.map { values ->
        val mode = values[PreferencesKeys.SPORTS_SCORE_SOURCE_MODE]
            ?.let { saved -> SportsScoreSourceMode.entries.firstOrNull { it.name == saved } }
            ?: SportsScoreSourceMode.AUTOMATIC
        val instanceId = values[PreferencesKeys.SPORTS_SCORE_SOURCE_INSTANCE_ID]
            ?.takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) }
        when {
            mode == SportsScoreSourceMode.PROVIDER && instanceId != null ->
                SportsScoreSourcePreference.provider(instanceId)
            mode == SportsScoreSourceMode.OFF -> SportsScoreSourcePreference.OFF
            else -> SportsScoreSourcePreference.AUTOMATIC
        }
    }

    override suspend fun setScoreSourcePreference(preference: SportsScoreSourcePreference) {
        preferencesDataStore.edit { values ->
            values[PreferencesKeys.SPORTS_SCORE_SOURCE_MODE] = preference.mode.name
            if (preference.mode == SportsScoreSourceMode.PROVIDER) {
                values[PreferencesKeys.SPORTS_SCORE_SOURCE_INSTANCE_ID] = requireNotNull(preference.providerInstanceId)
            } else {
                values.remove(PreferencesKeys.SPORTS_SCORE_SOURCE_INSTANCE_ID)
            }
        }
    }

    override val standingsSourcePreference: Flow<SportsStandingsSourcePreference> = preferencesDataStore.data.map { values ->
        val mode = values[PreferencesKeys.SPORTS_STANDINGS_SOURCE_MODE]
            ?.let { saved -> SportsStandingsSourceMode.entries.firstOrNull { it.name == saved } }
            ?: SportsStandingsSourceMode.AUTOMATIC
        val instanceId = values[PreferencesKeys.SPORTS_STANDINGS_SOURCE_INSTANCE_ID]
            ?.takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) }
        when {
            mode == SportsStandingsSourceMode.PROVIDER && instanceId != null ->
                SportsStandingsSourcePreference.provider(instanceId)
            mode == SportsStandingsSourceMode.OFF -> SportsStandingsSourcePreference.OFF
            else -> SportsStandingsSourcePreference.AUTOMATIC
        }
    }

    override suspend fun setStandingsSourcePreference(preference: SportsStandingsSourcePreference) {
        preferencesDataStore.edit { values ->
            values[PreferencesKeys.SPORTS_STANDINGS_SOURCE_MODE] = preference.mode.name
            if (preference.mode == SportsStandingsSourceMode.PROVIDER) {
                values[PreferencesKeys.SPORTS_STANDINGS_SOURCE_INSTANCE_ID] = requireNotNull(preference.providerInstanceId)
            } else {
                values.remove(PreferencesKeys.SPORTS_STANDINGS_SOURCE_INSTANCE_ID)
            }
        }
    }

    override val metadataSourcePreference: Flow<SportsMetadataSourcePreference> = preferencesDataStore.data.map { values ->
        val mode = values[PreferencesKeys.SPORTS_METADATA_SOURCE_MODE]
            ?.let { saved -> SportsMetadataSourceMode.entries.firstOrNull { it.name == saved } }
            ?: SportsMetadataSourceMode.AUTOMATIC
        val instanceId = values[PreferencesKeys.SPORTS_METADATA_SOURCE_INSTANCE_ID]
            ?.takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) }
        when {
            mode == SportsMetadataSourceMode.PROVIDER && instanceId != null ->
                SportsMetadataSourcePreference.provider(instanceId)
            mode == SportsMetadataSourceMode.OFF -> SportsMetadataSourcePreference.OFF
            else -> SportsMetadataSourcePreference.AUTOMATIC
        }
    }

    override suspend fun setMetadataSourcePreference(preference: SportsMetadataSourcePreference) {
        preferencesDataStore.edit { values ->
            values[PreferencesKeys.SPORTS_METADATA_SOURCE_MODE] = preference.mode.name
            if (preference.mode == SportsMetadataSourceMode.PROVIDER) {
                values[PreferencesKeys.SPORTS_METADATA_SOURCE_INSTANCE_ID] = requireNotNull(preference.providerInstanceId)
            } else {
                values.remove(PreferencesKeys.SPORTS_METADATA_SOURCE_INSTANCE_ID)
            }
        }
    }

    private fun readAutomaticSyncSettings(json: String?): com.streamvault.domain.sync.AutomaticSyncSettings =
        runCatching { com.google.gson.Gson().fromJson(json, com.streamvault.domain.sync.AutomaticSyncSettings::class.java)?.normalized() }.getOrNull()
            ?: com.streamvault.domain.sync.AutomaticSyncSettings()

    override suspend fun setAutomaticSyncSettings(providerId: Long?, settings: com.streamvault.domain.sync.AutomaticSyncSettings?) {
        val key = if (providerId == null) stringPreferencesKey("automatic_sync_defaults") else stringPreferencesKey("automatic_sync_provider_$providerId")
        preferencesDataStore.edit { values ->
            if (settings == null) values.remove(key)
            else values[key] = com.google.gson.Gson().toJson(settings.normalized())
        }
        // Update durable work immediately; the worker re-reads policy before each section.
        com.streamvault.data.sync.ProviderSyncWorker.enqueuePeriodic(context)
        com.streamvault.data.sync.ProviderSyncWorker.enqueueForegroundCheck(context)
    }

    /** Runtime-only upgrade catch-up; completion is recorded only after successful sections. */
    suspend fun catalogSyncUpgradeStartedAt(providerId: Long): Long? {
        val applied = intPreferencesKey("catalog_sync_engine_$providerId")
        val started = longPreferencesKey("catalog_sync_upgrade_started_$providerId")
        val values = preferencesDataStore.edit { values ->
            val now = System.currentTimeMillis()
            if ((values[applied] ?: 0) < 1 && ((values[started] ?: 0L) <= 0L || (values[started] ?: 0L) > now)) {
                values[started] = now
            }
        }
        return if ((values[applied] ?: 0) >= 1) null else values[started]
    }

    suspend fun completeCatalogSyncUpgrade(providerId: Long) {
        preferencesDataStore.edit { values ->
            values[intPreferencesKey("catalog_sync_engine_$providerId")] = 1
            values.remove(longPreferencesKey("catalog_sync_upgrade_started_$providerId"))
        }
    }

    suspend fun recordAutomaticSyncStatus(providerId: Long, status: com.streamvault.domain.sync.AutomaticSyncStatus) {
        preferencesDataStore.edit { values ->
            values[stringPreferencesKey("automatic_sync_status_$providerId")] = com.google.gson.Gson().toJson(status)
        }
    }

    private val Context.dataStore: DataStore<Preferences>
        get() = preferencesDataStore
    companion object {
        private const val AUDIO_VIDEO_OFFSET_MIN_MS = -2_000
        private const val AUDIO_VIDEO_OFFSET_MAX_MS = 2_000
        private const val PIN_SALT_BYTES = 16
        private const val PIN_HASH_ITERATIONS = 120_000
        private const val PIN_MAX_ATTEMPTS = 5
        private const val RECOVERY_CODE_LENGTH = 12
        private const val PIN_LOCKOUT_DURATION_MS = 15 * 60 * 1000L
        private val secureRandom = SecureRandom()
    }

    private object PreferencesKeys {
        val LAST_ACTIVE_PROVIDER_ID = longPreferencesKey("last_active_provider_id")
        val ACTIVE_LIVE_SOURCE_TYPE = stringPreferencesKey("active_live_source_type")
        val ACTIVE_LIVE_SOURCE_ID = longPreferencesKey("active_live_source_id")
        val HIDE_STREMIO_ADDONS = booleanPreferencesKey("hide_stremio_addons")
        val TV_HOME_RECOMMENDATIONS = booleanPreferencesKey("tv_home_recommendations")
        val PARENTAL_CONTROL_LEVEL = intPreferencesKey("parental_control_level")
        val PARENTAL_V2_MIGRATED = booleanPreferencesKey("parental_v2_migrated")
        val LEGACY_PARENTAL_PIN = stringPreferencesKey("parental_pin")
        val PARENTAL_PIN_HASH = stringPreferencesKey("parental_pin_hash")
        val PARENTAL_PIN_SALT = stringPreferencesKey("parental_pin_salt")
        val PROTECTED_RECORDING_IDS = stringSetPreferencesKey("protected_recording_ids")
        val PROTECTED_DOWNLOAD_IDS = stringSetPreferencesKey("protected_download_ids")
        val PARENTAL_RECOVERY_CODE_HASH = stringPreferencesKey("parental_recovery_code_hash")
        val PARENTAL_RECOVERY_CODE_SALT = stringPreferencesKey("parental_recovery_code_salt")
        val DEFAULT_CATEGORY_ID = longPreferencesKey("default_category_id")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val APP_LANDING_DESTINATION = stringPreferencesKey("app_landing_destination")
        val DONT_ASK_PROVIDER_SETUP_AGAIN = booleanPreferencesKey("dont_ask_provider_setup_again")
        val APP_TOP_LEVEL_DESTINATIONS = stringPreferencesKey("app_top_level_destinations")
        val APP_HOME_DASHBOARD_SHELVES = stringPreferencesKey("app_home_dashboard_shelves")
        val APP_TIME_FORMAT = stringPreferencesKey("app_time_format")
        val APP_TEXT_SIZE = stringPreferencesKey("app_text_size")
        val APP_THEME = stringPreferencesKey("app_theme")
        val SPORTS_EVENT_SOURCE_MODE = stringPreferencesKey("sports_event_source_mode")
        val SPORTS_EVENT_SOURCE_INSTANCE_ID = stringPreferencesKey("sports_event_source_instance_id")
        val SPORTS_SCORE_SOURCE_MODE = stringPreferencesKey("sports_score_source_mode")
        val SPORTS_SCORE_SOURCE_INSTANCE_ID = stringPreferencesKey("sports_score_source_instance_id")
        val SPORTS_STANDINGS_SOURCE_MODE = stringPreferencesKey("sports_standings_source_mode")
        val SPORTS_STANDINGS_SOURCE_INSTANCE_ID = stringPreferencesKey("sports_standings_source_instance_id")
        val SPORTS_METADATA_SOURCE_MODE = stringPreferencesKey("sports_metadata_source_mode")
        val SPORTS_METADATA_SOURCE_INSTANCE_ID = stringPreferencesKey("sports_metadata_source_instance_id")
        val LIVE_TV_CHANNEL_MODE = stringPreferencesKey("live_tv_channel_mode")
        val LIVE_TV_AUTO_HIDE_CATEGORIES = booleanPreferencesKey("live_tv_auto_hide_categories")
        val SHOW_LIVE_SOURCE_SWITCHER = booleanPreferencesKey("show_live_source_switcher")
        val SHOW_FAVORITES_CATEGORY = booleanPreferencesKey("show_favorites_category")
        val SHOW_ALL_CHANNELS_CATEGORY = booleanPreferencesKey("show_all_channels_category")
        val SHOW_RECENT_CHANNELS_CATEGORY = booleanPreferencesKey("show_recent_channels_category")
        val LIVE_TV_CATEGORY_FILTERS = stringPreferencesKey("live_tv_category_filters")
        val LIVE_TV_QUICK_FILTER_VISIBILITY = stringPreferencesKey("live_tv_quick_filter_visibility")
        val HIDE_DECORATIVE_LIVE_ROWS = booleanPreferencesKey("hide_decorative_live_rows")
        val STREAM_CHECK_COLORS = booleanPreferencesKey("stream_check_colors")
        val LIVE_CHANNEL_NUMBERING_MODE = stringPreferencesKey("live_channel_numbering_mode")
        val LIVE_CHANNEL_GROUPING_MODE = stringPreferencesKey("live_channel_grouping_mode")
        val GROUPED_CHANNEL_LABEL_MODE = stringPreferencesKey("grouped_channel_label_mode")
        val LIVE_VARIANT_PREFERENCE_MODE = stringPreferencesKey("live_variant_preference_mode")
        val LIVE_VARIANT_SELECTIONS = stringPreferencesKey("live_variant_selections")
        val LIVE_VARIANT_OBSERVATIONS = stringPreferencesKey("live_variant_observations")
        val VOD_VIEW_MODE = stringPreferencesKey("vod_view_mode")
        val VOD_TYPE_BADGE_AS_ICON = booleanPreferencesKey("vod_type_badge_as_icon")
        val VOD_INFINITE_SCROLL = booleanPreferencesKey("vod_infinite_scroll")
        val VOD_PORTAL_SEARCH = booleanPreferencesKey("vod_portal_search")
        val SHOW_TRAKT_TRENDING_MOVIES = booleanPreferencesKey("show_trakt_trending_movies")
        val SHOW_TRAKT_POPULAR_MOVIES = booleanPreferencesKey("show_trakt_popular_movies")
        val SHOW_TRAKT_TRENDING_SERIES = booleanPreferencesKey("show_trakt_trending_series")
        val SHOW_TRAKT_POPULAR_SERIES = booleanPreferencesKey("show_trakt_popular_series")
        val TRAKT_SCROBBLING_ENABLED = booleanPreferencesKey("trakt_scrobbling_enabled")
        val TRAKT_HISTORY_SYNC_ENABLED = booleanPreferencesKey("trakt_history_sync_enabled")
        val TRAKT_REMOVE_UNMARKED_ENABLED = booleanPreferencesKey("trakt_remove_unmarked_enabled")
        val LAST_TRAKT_ACCOUNT = stringPreferencesKey("last_trakt_account")
        val HISTORY_CLEARED_AT = longPreferencesKey("history_cleared_at")
        val WATCH_PROGRESS_SYNC_ENABLED = booleanPreferencesKey("watch_progress_sync_enabled")
        val WATCH_PROGRESS_SYNC_LAST_AT = longPreferencesKey("watch_progress_sync_last_at")
        val WATCH_PROGRESS_SYNC_DEVICE_ID = stringPreferencesKey("watch_progress_sync_device_id")
        val WATCH_PROGRESS_SYNC_UPLOAD_HASH = stringPreferencesKey("watch_progress_sync_upload_hash")
        val WATCH_PROGRESS_SYNC_APPLIED_MARKERS = stringPreferencesKey("watch_progress_sync_applied_markers")
        val WATCH_PROGRESS_SYNC_CLOCK_OFFSET = longPreferencesKey("watch_progress_sync_clock_offset_ms")
        val VOD_DUPLICATE_HANDLING_MODE = stringPreferencesKey("vod_duplicate_handling_mode")
        val VOD_VARIANT_PREFERENCE_MODE = stringPreferencesKey("vod_variant_preference_mode")
        val VOD_VARIANT_SELECTIONS = stringPreferencesKey("vod_variant_selections")
        val VOD_VARIANT_OBSERVATIONS = stringPreferencesKey("vod_variant_observations")
        val GUIDE_DENSITY = stringPreferencesKey("guide_density")
        val GUIDE_CHANNEL_MODE = stringPreferencesKey("guide_channel_mode")
        val GUIDE_DEFAULT_CATEGORY_ID = longPreferencesKey("guide_default_category_id")
        val GUIDE_FAVORITES_ONLY = intPreferencesKey("guide_favorites_only")
        val GUIDE_ANCHOR_TIME = longPreferencesKey("guide_anchor_time")
        val EPG_TIME_SHIFT_BY_PROVIDER = stringPreferencesKey("epg_time_shift_by_provider")
        val EPG_TIMEZONE_BY_PROVIDER = stringPreferencesKey("epg_timezone_by_provider")
        val PROMOTED_LIVE_GROUP_IDS = stringPreferencesKey("promoted_live_group_ids")
        val MULTIVIEW_PRESET_1 = stringPreferencesKey("multiview_preset_1")
        val MULTIVIEW_PRESET_2 = stringPreferencesKey("multiview_preset_2")
        val MULTIVIEW_PRESET_3 = stringPreferencesKey("multiview_preset_3")
        val MULTIVIEW_PERFORMANCE_MODE = stringPreferencesKey("multiview_performance_mode")
        val MULTIVIEW_CENTER_TWO_SLOT_LAYOUT = booleanPreferencesKey("multiview_center_two_slot_layout")
        val MULTIVIEW_RESPECT_PROVIDER_CONNECTION_LIMIT =
            booleanPreferencesKey("multiview_respect_provider_connection_limit")
        val IS_INCOGNITO_MODE = booleanPreferencesKey("is_incognito_mode")
        val PLAYER_MUTED = booleanPreferencesKey("player_muted")
        val PLAYER_MEDIA_SESSION_ENABLED = booleanPreferencesKey("player_media_session_enabled")
        val PLAYER_BACK_BUTTON_VISIBILITY = stringPreferencesKey("player_back_button_visibility")
        val PLAYER_CONFIRM_CLOSE_PLAYBACK = booleanPreferencesKey("player_confirm_close_playback")
        val SHOW_CLOSE_BUTTON = booleanPreferencesKey("show_close_button")
        val SEARCH_INCLUDE_GUIDE = booleanPreferencesKey("search_include_guide")
        val SEARCH_GUIDE_UPCOMING = booleanPreferencesKey("search_guide_upcoming")
        val PLAYER_FAST_RETRY_ON_TRANSIENT_FAILURES =
            booleanPreferencesKey("player_fast_retry_on_transient_failures")
        val PLAYER_DECODER_MODE = stringPreferencesKey("player_decoder_mode")
        val PLAYER_AUDIO_DECODER_MODE = stringPreferencesKey("player_audio_decoder_mode")
        val PLAYER_VIDEO_DECODER_MODE = stringPreferencesKey("player_video_decoder_mode")
        val PLAYER_PLAYBACK_BUFFER_MODE = stringPreferencesKey("player_playback_buffer_mode")
        val PLAYER_LIVE_STREAM_FORMAT_MODE = stringPreferencesKey("player_live_stream_format_mode")
        val PLAYER_VOD_HTTP_PROTOCOL_MODE = stringPreferencesKey("player_vod_http_protocol_mode")
        val LEGACY_PLAYER_MOVIE_HTTP_PROTOCOL_MODE = stringPreferencesKey("player_movie_http_protocol_mode")
        val PLAYER_AUDIO_OUTPUT_PREFERENCE = stringPreferencesKey("player_audio_output_preference")
        val CAST_AUDIO_CONVERSION_PREFERENCE = stringPreferencesKey("cast_audio_conversion_preference")
        val CAST_OPEN_BEHAVIOR = stringPreferencesKey("cast_open_behavior")
        val PLAYER_COMPATIBILITY_MEMORY_ENABLED = booleanPreferencesKey("player_compatibility_memory_enabled")
        val PLAYER_FORCE_STEREO_AUDIO = booleanPreferencesKey("player_force_stereo_audio")
        val PLAYER_SURFACE_MODE = stringPreferencesKey("player_surface_mode")
        val PLAYER_PLAYBACK_SPEED = stringPreferencesKey("player_playback_speed")
        val PLAYER_EXTERNAL_PLAYBACK_MODE = stringPreferencesKey("player_external_playback_mode")
        val PLAYER_AUDIO_VIDEO_SYNC_ENABLED = booleanPreferencesKey("player_av_sync_enabled")
        val PLAYER_AUDIO_VIDEO_OFFSET_MS = intPreferencesKey("player_av_offset_ms")
        val PREFERRED_AUDIO_LANGUAGE = stringPreferencesKey("preferred_audio_language")
        val PLAYER_VOD_TRACK_GLOBAL_PREFERENCES = stringPreferencesKey("player_vod_track_global_preferences")
        val PLAYER_VOD_TRACK_PREFERENCES = stringPreferencesKey("player_vod_track_preferences")
        val PLAYER_SUBTITLE_TEXT_SCALE = stringPreferencesKey("player_subtitle_text_scale")
        val PLAYER_SUBTITLE_TEXT_COLOR = intPreferencesKey("player_subtitle_text_color")
        val PLAYER_SUBTITLE_BACKGROUND_COLOR = intPreferencesKey("player_subtitle_background_color")
        val PINNED_SUBTITLE_LANGUAGES = stringPreferencesKey("pinned_subtitle_languages")
        val PLAYER_LIVE_TRANSLATION_ENABLED = booleanPreferencesKey("player_live_translation_enabled")
        val PLAYER_LIVE_TRANSLATION_ENDPOINT = stringPreferencesKey("player_live_translation_endpoint")
        val PLAYER_CONTROLS_TIMEOUT_SECONDS = intPreferencesKey("player_controls_timeout_seconds")
        val PLAYER_LIVE_OVERLAY_TIMEOUT_SECONDS = intPreferencesKey("player_live_overlay_timeout_seconds")
        val PLAYER_LIVE_CLOCK_ENABLED = booleanPreferencesKey("player_live_clock_enabled")
        val PLAYER_MOVIE_CLOCK_ENABLED = booleanPreferencesKey("player_movie_clock_enabled")
        val PLAYER_SERIES_CLOCK_ENABLED = booleanPreferencesKey("player_series_clock_enabled")
        val PLAYER_LIVE_CLOCK_POSITION = stringPreferencesKey("player_live_clock_position")
        val PLAYER_LIVE_CLOCK_SIZE = stringPreferencesKey("player_live_clock_size")
        val PLAYER_LIVE_CLOCK_FONT = stringPreferencesKey("player_live_clock_font")
        val PLAYER_NOTICE_TIMEOUT_SECONDS = intPreferencesKey("player_notice_timeout_seconds")
        val PLAYER_DIAGNOSTICS_TIMEOUT_SECONDS = intPreferencesKey("player_diagnostics_timeout_seconds")
        val PLAYER_WIFI_MAX_VIDEO_HEIGHT = intPreferencesKey("player_wifi_max_video_height")
        val PLAYER_ETHERNET_MAX_VIDEO_HEIGHT = intPreferencesKey("player_ethernet_max_video_height")
        val PLAYER_QUALITY_PROFILE = stringPreferencesKey("player_quality_profile")
        val PLAYER_QUALITY_CUSTOM_USED = booleanPreferencesKey("player_quality_custom_used")
        val PLAYER_QUALITY_CUSTOM_MAX_VIDEO_HEIGHT = intPreferencesKey("player_quality_custom_max_video_height")
        val PLAYER_QUALITY_CUSTOM_MAX_VIDEO_BITRATE_BPS = longPreferencesKey("player_quality_custom_max_video_bitrate_bps")
        val PLAYER_WIFI_MAX_VIDEO_BITRATE_BPS = longPreferencesKey("player_wifi_max_video_bitrate_bps")
        val PLAYER_ETHERNET_MAX_VIDEO_BITRATE_BPS = longPreferencesKey("player_ethernet_max_video_bitrate_bps")
        val PLAYER_TIMESHIFT_ENABLED = booleanPreferencesKey("player_timeshift_enabled")
        val PLAYER_TIMESHIFT_DEPTH_MINUTES = intPreferencesKey("player_timeshift_depth_minutes")
        val PLAYER_TIMESHIFT_BACKEND = stringPreferencesKey("player_timeshift_backend")
        val M3U_CATCH_UP_QUERY_FORMAT = stringPreferencesKey("m3u_catch_up_query_format")
        val DEFAULT_STOP_PLAYBACK_TIMER_MINUTES = intPreferencesKey("default_stop_playback_timer_minutes")
        val DEFAULT_IDLE_STANDBY_TIMER_MINUTES = intPreferencesKey("default_idle_standby_timer_minutes")
        val LAST_SPEED_TEST_MEGABITS = stringPreferencesKey("last_speed_test_megabits")
        val LAST_SPEED_TEST_TIMESTAMP = longPreferencesKey("last_speed_test_timestamp")
        val LAST_SPEED_TEST_TRANSPORT = stringPreferencesKey("last_speed_test_transport")
        val LAST_SPEED_TEST_RECOMMENDED_HEIGHT = intPreferencesKey("last_speed_test_recommended_height")
        val LAST_SPEED_TEST_ESTIMATED = booleanPreferencesKey("last_speed_test_estimated")
        val GUIDE_SCHEDULED_ONLY = intPreferencesKey("guide_scheduled_only")
        val RECENT_SEARCH_QUERIES = stringPreferencesKey("recent_search_queries")
        val XTREAM_TEXT_CLASSIFICATION = booleanPreferencesKey("xtream_text_classification")
        val XTREAM_BASE64_TEXT_COMPATIBILITY = booleanPreferencesKey("xtream_base64_text_compatibility")
        val XTREAM_TEXT_IMPORT_GENERATION = longPreferencesKey("xtream_text_import_generation")
        val ZAP_AUTO_REVERT = booleanPreferencesKey("zap_auto_revert")
        /** Legacy: read only when no live_remote_* key exists; removed by the first layout write. */
        val INVERT_LIVE_ZAP_DIRECTION = booleanPreferencesKey("invert_live_zap_direction")
        val LIVE_REMOTE_ZAP_AXIS = stringPreferencesKey("live_remote_zap_axis")
        val LIVE_REMOTE_SWAP_ZAP = booleanPreferencesKey("live_remote_swap_zap")
        val LIVE_REMOTE_FIRST_KEY_PRESS = stringPreferencesKey("live_remote_first_key_press")
        val LIVE_REMOTE_FIRST_KEY_HOLD = stringPreferencesKey("live_remote_first_key_hold")
        val LIVE_REMOTE_SECOND_KEY_PRESS = stringPreferencesKey("live_remote_second_key_press")
        val LIVE_REMOTE_SECOND_KEY_HOLD = stringPreferencesKey("live_remote_second_key_hold")
        val LIVE_REMOTE_SWAP_CHANNEL_KEYS = booleanPreferencesKey("live_remote_swap_channel_keys")
        val PLAYER_REFRESH_RATE_MATCHING_ENABLED = booleanPreferencesKey("player_refresh_rate_matching_enabled")
        val PREVENT_STANDBY_DURING_PLAYBACK = booleanPreferencesKey("prevent_standby_during_playback")
        val AUTO_PLAY_NEXT_EPISODE = booleanPreferencesKey("auto_play_next_episode")
        val AUTO_CHECK_APP_UPDATES = booleanPreferencesKey("auto_check_app_updates")
        val AUTO_DOWNLOAD_APP_UPDATES = booleanPreferencesKey("auto_download_app_updates")
        val RECORDING_WIFI_ONLY = booleanPreferencesKey("recording_wifi_only")
        val RECORDING_PADDING_BEFORE_MINUTES = intPreferencesKey("recording_padding_before_minutes")
        val RECORDING_PADDING_AFTER_MINUTES = intPreferencesKey("recording_padding_after_minutes")
        val DOWNLOAD_TREE_URI = stringPreferencesKey("download_tree_uri")
        val PAUSE_DOWNLOADS_DURING_PLAYBACK = booleanPreferencesKey("pause_downloads_during_playback")
        val PHONE_ROTATE_ON_PLAYBACK_START = booleanPreferencesKey("phone_rotate_on_playback_start")
        val CONTINUE_PLAYBACK_IN_BACKGROUND = booleanPreferencesKey("continue_playback_in_background")
        val PHONE_PLAYER_LEVEL_GESTURES = booleanPreferencesKey("phone_player_level_gestures")
        val PHONE_DOUBLE_TAP_SEEK_SECONDS = intPreferencesKey("phone_double_tap_seek_seconds")
        val LAST_APP_UPDATE_CHECK_TIMESTAMP = longPreferencesKey("last_app_update_check_timestamp")
        val LAST_APP_UPDATE_ATTEMPT_TIMESTAMP = longPreferencesKey("last_app_update_attempt_timestamp")
        val LAST_APP_UPDATE_FAILURE_TIMESTAMP = longPreferencesKey("last_app_update_failure_timestamp")
        val LAST_APP_UPDATE_OUTCOME = stringPreferencesKey("last_app_update_outcome")
        val APP_UPDATE_DOWNLOAD_ID = longPreferencesKey("app_update_download_id")
        val APP_UPDATE_DOWNLOAD_VERSION_NAME = stringPreferencesKey("app_update_download_version_name")
        val APP_UPDATE_DOWNLOADED_VERSION_NAME = stringPreferencesKey("app_update_downloaded_version_name")
        val APP_UPDATE_LATEST_VERSION_NAME = stringPreferencesKey("app_update_latest_version_name")
        val APP_UPDATE_LATEST_VERSION_CODE = intPreferencesKey("app_update_latest_version_code")
        val APP_UPDATE_RELEASE_URL = stringPreferencesKey("app_update_release_url")
        val APP_UPDATE_DOWNLOAD_URL = stringPreferencesKey("app_update_download_url")
        val APP_UPDATE_DOWNLOAD_SHA256 = stringPreferencesKey("app_update_download_sha256")
        val APP_UPDATE_RELEASE_NOTES = stringPreferencesKey("app_update_release_notes")
        val APP_UPDATE_PUBLISHED_AT = stringPreferencesKey("app_update_published_at")
        val LAST_MAINTENANCE_AT = longPreferencesKey("last_maintenance_at")
        val LAST_MAINTENANCE_DELETED_PROGRAMS = intPreferencesKey("last_maintenance_deleted_programs")
        val LAST_MAINTENANCE_DELETED_EXTERNAL_PROGRAMMES = intPreferencesKey("last_maintenance_deleted_external_programmes")
        val LAST_MAINTENANCE_DELETED_ORPHAN_EPISODES = intPreferencesKey("last_maintenance_deleted_orphan_episodes")
        val LAST_MAINTENANCE_DELETED_STALE_FAVORITES = intPreferencesKey("last_maintenance_deleted_stale_favorites")
        val LAST_MAINTENANCE_VACUUM_RAN = booleanPreferencesKey("last_maintenance_vacuum_ran")
        val SEARCH_INDEX_CLEANUP_DONE = booleanPreferencesKey("search_index_cleanup_done")
        val ADULT_CATEGORY_CHECK_VERSION = intPreferencesKey("adult_category_check_version")
        val LAST_MAINTENANCE_MAIN_DB_BYTES = longPreferencesKey("last_maintenance_main_db_bytes")
        val LAST_MAINTENANCE_WAL_BYTES = longPreferencesKey("last_maintenance_wal_bytes")
        val LAST_MAINTENANCE_RECLAIMABLE_BYTES = longPreferencesKey("last_maintenance_reclaimable_bytes")
        val LAST_MAINTENANCE_CHANNEL_ROWS = longPreferencesKey("last_maintenance_channel_rows")
        val LAST_MAINTENANCE_MOVIE_ROWS = longPreferencesKey("last_maintenance_movie_rows")
        val LAST_MAINTENANCE_SERIES_ROWS = longPreferencesKey("last_maintenance_series_rows")
        val LAST_MAINTENANCE_EPISODE_ROWS = longPreferencesKey("last_maintenance_episode_rows")
        val LAST_MAINTENANCE_PROGRAM_ROWS = longPreferencesKey("last_maintenance_program_rows")
        val LAST_MAINTENANCE_EPG_PROGRAMME_ROWS = longPreferencesKey("last_maintenance_epg_programme_rows")
        val LAST_MAINTENANCE_PLAYBACK_HISTORY_ROWS = longPreferencesKey("last_maintenance_playback_history_rows")
        val LAST_MAINTENANCE_FAVORITE_ROWS = longPreferencesKey("last_maintenance_favorite_rows")

        fun emptyGuideKeys(providerId: Long) =
            stringPreferencesKey("guide_empty_keys_v1_$providerId")
    }

    private object ParentalSessionKeys {
        const val FILE_NAME = "parental_control_session"
        const val UNLOCK_ENTRIES = "unlock_entries"
        const val UNLOCK_TIMEOUT_MS = "unlock_timeout_ms"
        const val PIN_FAILED_ATTEMPTS = "pin_failed_attempts"
        const val PIN_LOCKOUT_UNTIL_MS = "pin_lockout_until_ms"
        const val PIN_LOCKOUT_START_WALL_MS = "pin_lockout_start_wall_ms"
        const val PIN_LOCKOUT_START_ELAPSED_MS = "pin_lockout_start_elapsed_ms"
        const val PIN_LOCKOUT_BOOT_COUNT = "pin_lockout_boot_count"
    }

    private val parentalSessionPreferences: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                ParentalSessionKeys.FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse { e ->
            // Android 9 (API 28) on certain OEM devices (MediaTek, some Samsung/Huawei) has
            // buggy Keystore HAL implementations that throw GeneralSecurityException or
            // KeyStoreException during MasterKey generation. Fall back to unencrypted prefs
            // so the app stays functional. Only PIN lockout timestamps are affected — the PIN
            // hash/salt itself is stored in DataStore and is unaffected by this fallback.
            Log.w(
                "PreferencesRepository",
                "EncryptedSharedPreferences unavailable on API ${Build.VERSION.SDK_INT} " +
                    "(Keystore error). Parental PIN lockout persistence uses unencrypted fallback.",
                e
            )
            context.getSharedPreferences(
                "${ParentalSessionKeys.FILE_NAME}_fallback",
                Context.MODE_PRIVATE
            )
        }
    }

    override val lastActiveProviderId: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_ACTIVE_PROVIDER_ID]
    }.distinctUntilChanged()

    val activeLiveSource: Flow<ActiveLiveSource?> = context.dataStore.data.map { preferences ->
        val sourceId = preferences[PreferencesKeys.ACTIVE_LIVE_SOURCE_ID] ?: return@map null
        when (preferences[PreferencesKeys.ACTIVE_LIVE_SOURCE_TYPE]) {
            "provider" -> ActiveLiveSource.ProviderSource(sourceId)
            "combined_m3u" -> ActiveLiveSource.CombinedM3uSource(sourceId)
            else -> null
        }
    }.distinctUntilChanged()

    suspend fun getEmptyGuideKeys(providerId: Long): Map<String, Long> {
        if (providerId <= 0L) return emptyMap()
        val key = PreferencesKeys.emptyGuideKeys(providerId)
        val now = System.currentTimeMillis()
        val preferences = context.dataStore.data.first()
        val raw = preferences[key]
        val decoded = decodeEmptyGuideKeys(raw, now)
        val normalized = encodeEmptyGuideKeys(decoded)
        if (raw != normalized) {
            context.dataStore.edit { mutablePreferences ->
                if (normalized.isBlank()) {
                    mutablePreferences.remove(key)
                } else {
                    mutablePreferences[key] = normalized
                }
            }
        }
        return decoded
    }

    suspend fun addEmptyGuideKeys(providerId: Long, lookupKeys: Set<String>) {
        if (providerId <= 0L || lookupKeys.isEmpty()) return
        val key = PreferencesKeys.emptyGuideKeys(providerId)
        val now = System.currentTimeMillis()
        context.dataStore.edit { preferences ->
            val merged = decodeEmptyGuideKeys(preferences[key], now).toMutableMap()
            lookupKeys
                .map(String::trim)
                .filter(String::isNotBlank)
                .forEach { lookupKey -> merged[lookupKey] = now }
            val encoded = encodeEmptyGuideKeys(merged)
            if (encoded.isBlank()) {
                preferences.remove(key)
            } else {
                preferences[key] = encoded
            }
        }
    }

    suspend fun removeEmptyGuideKeys(providerId: Long, lookupKeys: Set<String>) {
        if (providerId <= 0L) return
        val key = PreferencesKeys.emptyGuideKeys(providerId)
        val now = System.currentTimeMillis()
        context.dataStore.edit { preferences ->
            val remaining = decodeEmptyGuideKeys(preferences[key], now)
                .filterKeys { it !in lookupKeys }
            val encoded = encodeEmptyGuideKeys(remaining)
            if (encoded.isBlank()) {
                preferences.remove(key)
            } else {
                preferences[key] = encoded
            }
        }
    }

    override val isIncognitoMode: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IS_INCOGNITO_MODE] ?: false
    }.distinctUntilChanged()

    override val useXtreamTextClassification: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.XTREAM_TEXT_CLASSIFICATION] ?: true // default ON
    }.distinctUntilChanged()

    override val xtreamBase64TextCompatibility: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.XTREAM_BASE64_TEXT_COMPATIBILITY] ?: false
    }.distinctUntilChanged()

    val xtreamTextImportGeneration: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.XTREAM_TEXT_IMPORT_GENERATION] ?: 0L
    }.distinctUntilChanged()

    override val playerMuted: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_MUTED] ?: false
    }.distinctUntilChanged()

    override val playerMediaSessionEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_MEDIA_SESSION_ENABLED] ?: true
    }.distinctUntilChanged()

    override val playerBackButtonVisibility: Flow<PlayerBackButtonVisibility> = context.dataStore.data.map { preferences ->
        PlayerBackButtonVisibility.fromStorage(preferences[PreferencesKeys.PLAYER_BACK_BUTTON_VISIBILITY])
    }.distinctUntilChanged()

    override val playerConfirmClosePlayback: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_CONFIRM_CLOSE_PLAYBACK] ?: false
    }.distinctUntilChanged()

    override val showCloseButton: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_CLOSE_BUTTON] ?: false
    }.distinctUntilChanged()

    /** Whether Search also finds channels by the programmes in their TV guide. */
    val searchIncludeGuide: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SEARCH_INCLUDE_GUIDE] ?: false
    }.distinctUntilChanged()

    /** Whether that guide search also covers the next 24 hours, not only what is on now. */
    val searchGuideUpcoming: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SEARCH_GUIDE_UPCOMING] ?: false
    }.distinctUntilChanged()

    override val playerFastRetryOnTransientFailures: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_FAST_RETRY_ON_TRANSIENT_FAILURES] ?: false
    }.distinctUntilChanged()

    override val playerAudioDecoderMode: Flow<DecoderMode> = context.dataStore.data.map { preferences ->
        parseDecoderModePreference(
            saved = preferences[PreferencesKeys.PLAYER_AUDIO_DECODER_MODE],
            legacySaved = preferences[PreferencesKeys.PLAYER_DECODER_MODE]
        )
    }.distinctUntilChanged()

    override val playerVideoDecoderMode: Flow<DecoderMode> = context.dataStore.data.map { preferences ->
        parseDecoderModePreference(
            saved = preferences[PreferencesKeys.PLAYER_VIDEO_DECODER_MODE],
            legacySaved = preferences[PreferencesKeys.PLAYER_DECODER_MODE]
        )
    }.distinctUntilChanged()

    override val playerPlaybackBufferMode: Flow<PlaybackBufferMode> = context.dataStore.data.map { preferences ->
        parsePlaybackBufferModePreference(preferences[PreferencesKeys.PLAYER_PLAYBACK_BUFFER_MODE])
    }.distinctUntilChanged()

    override val playerSurfaceMode: Flow<PlayerSurfaceMode> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_SURFACE_MODE]
            ?.let { saved -> PlayerSurfaceMode.entries.firstOrNull { it.name == saved } }
            ?: PlayerSurfaceMode.AUTO
    }.distinctUntilChanged()

    override val playerLiveStreamFormatMode: Flow<LiveStreamFormatMode> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_LIVE_STREAM_FORMAT_MODE]
            ?.let { saved -> LiveStreamFormatMode.entries.firstOrNull { it.name == saved } }
            ?: LiveStreamFormatMode.AUTO
    }.distinctUntilChanged()

    override val playerVodHttpProtocolMode: Flow<VodHttpProtocolMode> = context.dataStore.data.map { preferences ->
        (
            preferences[PreferencesKeys.PLAYER_VOD_HTTP_PROTOCOL_MODE]
                ?: preferences[PreferencesKeys.LEGACY_PLAYER_MOVIE_HTTP_PROTOCOL_MODE]
            )
            ?.let { saved -> VodHttpProtocolMode.entries.firstOrNull { it.name == saved } }
            ?: VodHttpProtocolMode.COMPATIBILITY_HTTP1
    }.distinctUntilChanged()

    override val playerAudioOutputPreference: Flow<AudioOutputPreference> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_AUDIO_OUTPUT_PREFERENCE]
            ?.let { saved -> AudioOutputPreference.entries.firstOrNull { it.name == saved } }
            ?: AudioOutputPreference.AUTO
    }.distinctUntilChanged()

    override val castAudioConversionPreference: Flow<CastAudioConversionPreference> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CAST_AUDIO_CONVERSION_PREFERENCE]
            ?.let { saved -> CastAudioConversionPreference.entries.firstOrNull { it.name == saved } }
            ?: CastAudioConversionPreference.CONVERT_UNSUPPORTED
    }.distinctUntilChanged()

    override val castOpenBehavior: Flow<CastOpenBehavior> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CAST_OPEN_BEHAVIOR]
            ?.let { saved -> CastOpenBehavior.entries.firstOrNull { it.name == saved } }
            ?: CastOpenBehavior.ASK
    }.distinctUntilChanged()

    override val playerForceStereoAudio: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_FORCE_STEREO_AUDIO] ?: false
    }.distinctUntilChanged()

    override val playerCompatibilityMemoryEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_COMPATIBILITY_MEMORY_ENABLED] ?: true
    }.distinctUntilChanged()

    override val playerPlaybackSpeed: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_PLAYBACK_SPEED]
            ?.toFloatOrNull()
            ?.coerceIn(0.5f, 2f)
            ?: 1f
    }.distinctUntilChanged()

    override val playerExternalPlaybackMode: Flow<com.streamvault.domain.model.ExternalPlaybackMode> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_EXTERNAL_PLAYBACK_MODE]
            ?.let { saved -> com.streamvault.domain.model.ExternalPlaybackMode.fromStorageValue(saved) }
            ?: com.streamvault.domain.model.ExternalPlaybackMode.INTERNAL_PLAYER
    }.distinctUntilChanged()

    override val playerAudioVideoOffsetMs: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.PLAYER_AUDIO_VIDEO_OFFSET_MS] ?: 0)
            .coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS)
    }.distinctUntilChanged()

    override val playerAudioVideoSyncEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_AUDIO_VIDEO_SYNC_ENABLED] ?: false
    }.distinctUntilChanged()

    override val preferredAudioLanguage: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PREFERRED_AUDIO_LANGUAGE]
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "auto"
    }.distinctUntilChanged()

    override val globalVodTrackPreferences: Flow<VodTrackPreferences?> = context.dataStore.data.map { preferences ->
        decodeVodTrackPreferences(preferences[PreferencesKeys.PLAYER_VOD_TRACK_GLOBAL_PREFERENCES])
    }.distinctUntilChanged()

    val vodTrackPreferencesByScope: Flow<Map<VodTrackPreferenceScope, VodTrackPreferences>> =
        context.dataStore.data.map { preferences ->
            decodeVodTrackPreferenceEntries(preferences[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES])
                .mapNotNull { (storageKey, trackPreferences) ->
                    val parts = storageKey.split('|', limit = 3)
                    if (parts.size != 3) return@mapNotNull null
                    val providerId = parts[0].toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
                    val contentId = parts[2].toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
                    val scope = when (parts[1]) {
                        "movie" -> VodTrackPreferenceScope.Movie(providerId, contentId)
                        "series" -> VodTrackPreferenceScope.Series(providerId, contentId)
                        else -> return@mapNotNull null
                    }
                    scope to trackPreferences
                }
                .toMap()
        }.distinctUntilChanged()

    override fun getVodTrackPreferences(scope: VodTrackPreferenceScope): Flow<VodTrackPreferences?> =
        context.dataStore.data.map { preferences ->
            decodeVodTrackPreferenceEntries(preferences[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES])[
                scope.storageKey()
            ]
        }.distinctUntilChanged()

    override val playerSubtitleTextScale: Flow<Float> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_SUBTITLE_TEXT_SCALE]
            ?.toFloatOrNull()
            ?.coerceIn(0.75f, 1.75f)
            ?: 1f
    }.distinctUntilChanged()

    override val playerSubtitleTextColor: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_SUBTITLE_TEXT_COLOR] ?: 0xFFFFFFFF.toInt()
    }.distinctUntilChanged()

    override val playerSubtitleBackgroundColor: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_SUBTITLE_BACKGROUND_COLOR] ?: 0x80000000.toInt()
    }.distinctUntilChanged()

    override val pinnedSubtitleLanguages: Flow<List<String>> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PINNED_SUBTITLE_LANGUAGES]
            ?.split('\n')
            .orEmpty()
            .let(SubtitleLanguageOrdering::normalizePinned)
    }.distinctUntilChanged()

    override val playerLiveTranslationEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_LIVE_TRANSLATION_ENABLED] ?: false
    }.distinctUntilChanged()

    override val playerLiveTranslationEndpoint: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_LIVE_TRANSLATION_ENDPOINT]
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "http://10.0.2.2:8765"
    }.distinctUntilChanged()

    override val playerControlsTimeoutSeconds: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.PLAYER_CONTROLS_TIMEOUT_SECONDS] ?: 5).coerceIn(2, 60)
    }.distinctUntilChanged()

    override val playerLiveOverlayTimeoutSeconds: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.PLAYER_LIVE_OVERLAY_TIMEOUT_SECONDS] ?: 6).coerceIn(2, 60)
    }.distinctUntilChanged()

    override val playerLiveClockEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_ENABLED] ?: false
    }.distinctUntilChanged()

    override val playerMovieClockEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_MOVIE_CLOCK_ENABLED] ?: false
    }.distinctUntilChanged()

    override val playerSeriesClockEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_SERIES_CLOCK_ENABLED] ?: false
    }.distinctUntilChanged()

    override val playerLiveClockPosition: Flow<LiveClockPosition> = context.dataStore.data.map { preferences ->
        LiveClockPosition.fromStorage(preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_POSITION])
    }.distinctUntilChanged()

    override val playerLiveClockSize: Flow<LiveClockSize> = context.dataStore.data.map { preferences ->
        LiveClockSize.fromStorage(preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_SIZE])
    }.distinctUntilChanged()

    override val playerLiveClockFont: Flow<LiveClockFont> = context.dataStore.data.map { preferences ->
        LiveClockFont.fromStorage(preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_FONT])
    }.distinctUntilChanged()

    override val playerNoticeTimeoutSeconds: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.PLAYER_NOTICE_TIMEOUT_SECONDS] ?: 6).coerceIn(2, 60)
    }.distinctUntilChanged()

    override val playerDiagnosticsTimeoutSeconds: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.PLAYER_DIAGNOSTICS_TIMEOUT_SECONDS] ?: 15).coerceIn(2, 60)
    }.distinctUntilChanged()

    override val playerWifiMaxVideoHeight: Flow<Int?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_HEIGHT]?.takeIf { it > 0 }
    }.distinctUntilChanged()

    override val playerEthernetMaxVideoHeight: Flow<Int?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_HEIGHT]?.takeIf { it > 0 }
    }.distinctUntilChanged()

    override val playbackQualityPreferences: Flow<PlaybackQualityPreferences> =
        context.dataStore.data.map { it.readPlaybackQualityPreferences() }.distinctUntilChanged()

    private fun Preferences.readPlaybackQualityPreferences(): PlaybackQualityPreferences {
        val preferences = this
        val profile = preferences[PreferencesKeys.PLAYER_QUALITY_PROFILE]
            ?.let { saved -> PlaybackQualityProfile.entries.firstOrNull { it.name == saved } }
            ?: PlaybackQualityProfile.AUTO
        return PlaybackQualityPreferences(
            profile = profile,
            customLimit = PlaybackQualityLimit(
                maxVideoHeight = preferences[PreferencesKeys.PLAYER_QUALITY_CUSTOM_MAX_VIDEO_HEIGHT],
                maxVideoBitrateBps = preferences[PreferencesKeys.PLAYER_QUALITY_CUSTOM_MAX_VIDEO_BITRATE_BPS]
            ),
            wifiLimit = PlaybackQualityLimit(
                maxVideoHeight = preferences[PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_HEIGHT],
                maxVideoBitrateBps = preferences[PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_BITRATE_BPS]
            ),
            ethernetLimit = PlaybackQualityLimit(
                maxVideoHeight = preferences[PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_HEIGHT],
                maxVideoBitrateBps = preferences[PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_BITRATE_BPS]
            )
        ).normalized()
    }

    override val savedPlaybackQualityLimits: Flow<List<SavedPlaybackQualityLimit>>
        get() = playbackQualityPreferenceDao.observeSavedLimits().map { rows ->
            rows.mapNotNull { row ->
                val type = PlaybackQualityPreferenceScopeType.fromStorage(row.preference.scopeType)
                    ?: return@mapNotNull null
                SavedPlaybackQualityLimit(
                    scope = PlaybackQualityPreferenceScope(
                        providerId = row.preference.providerId,
                        type = type,
                        key = row.preference.scopeKey,
                        identityVersion = row.preference.identityVersion
                    ),
                    preference = row.preference.toDomainPreference(),
                    providerName = row.providerName,
                    contentName = row.contentName
                )
            }
        }.distinctUntilChanged()

    override fun getPlaybackQualityPreference(
        scope: PlaybackQualityPreferenceScope
    ): Flow<ScopedPlaybackQualityPreference?> {
        if (!scope.isValid()) return flowOf(null)
        return playbackQualityPreferenceDao.observe(
            providerId = scope.providerId,
            scopeType = scope.type.storageValue,
            scopeKey = scope.key
        ).map { entity ->
            entity?.takeIf { it.identityVersion == scope.identityVersion }?.toDomainPreference()
        }.distinctUntilChanged()
    }

    override val playerTimeshiftEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_TIMESHIFT_ENABLED] ?: false
    }.distinctUntilChanged()

    override val playerTimeshiftDepthMinutes: Flow<Int> = context.dataStore.data.map { preferences ->
        when (preferences[PreferencesKeys.PLAYER_TIMESHIFT_DEPTH_MINUTES] ?: 30) {
            15, 30, 60 -> preferences[PreferencesKeys.PLAYER_TIMESHIFT_DEPTH_MINUTES] ?: 30
            in Int.MIN_VALUE..22 -> 15
            in 23..45 -> 30
            else -> 60
        }
    }.distinctUntilChanged()

    override val playerTimeshiftBackend: Flow<TimeshiftBackendPreference> = context.dataStore.data.map { preferences ->
        parseTimeshiftBackendPreference(preferences[PreferencesKeys.PLAYER_TIMESHIFT_BACKEND])
    }.distinctUntilChanged()

    override val m3uCatchUpQueryFormat: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.M3U_CATCH_UP_QUERY_FORMAT] ?: DEFAULT_M3U_CATCH_UP_QUERY_FORMAT
    }.distinctUntilChanged()

    override val defaultStopPlaybackTimerMinutes: Flow<Int> = context.dataStore.data.map { preferences ->
        sanitizePlaybackTimerMinutes(preferences[PreferencesKeys.DEFAULT_STOP_PLAYBACK_TIMER_MINUTES] ?: 0)
    }.distinctUntilChanged()

    override val defaultIdleStandbyTimerMinutes: Flow<Int> = context.dataStore.data.map { preferences ->
        sanitizePlaybackTimerMinutes(preferences[PreferencesKeys.DEFAULT_IDLE_STANDBY_TIMER_MINUTES] ?: 0)
    }.distinctUntilChanged()

    override val lastSpeedTestMegabits: Flow<Double?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_SPEED_TEST_MEGABITS]?.toDoubleOrNull()
    }.distinctUntilChanged()

    override val lastSpeedTestTimestamp: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_SPEED_TEST_TIMESTAMP]?.takeIf { it > 0L }
    }.distinctUntilChanged()

    override val lastSpeedTestTransport: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_SPEED_TEST_TRANSPORT]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val lastSpeedTestRecommendedHeight: Flow<Int?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_SPEED_TEST_RECOMMENDED_HEIGHT]?.takeIf { it > 0 }
    }.distinctUntilChanged()

    override val lastSpeedTestEstimated: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_SPEED_TEST_ESTIMATED] ?: false
    }.distinctUntilChanged()

    val recentSearchQueries: Flow<List<String>> = getRecentSearchQueries(SearchHistoryScope.ALL, null)

    override val hideStremioAddons: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.HIDE_STREMIO_ADDONS] ?: false
    }.distinctUntilChanged()

    override suspend fun setHideStremioAddons(hidden: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.HIDE_STREMIO_ADDONS] = hidden
        }
    }

    override val tvHomeRecommendations: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.TV_HOME_RECOMMENDATIONS] ?: false
    }.distinctUntilChanged()

    override suspend fun setTvHomeRecommendations(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.TV_HOME_RECOMMENDATIONS] = enabled
        }
    }

    override val parentalControlLevel: Flow<Int> = context.dataStore.data
        .map { preferences ->
            val stored = preferences[PreferencesKeys.PARENTAL_CONTROL_LEVEL]
            // Migration: users who had the old HIDDEN level (stored as 2) are promoted to the new
            // HIDDEN level (3). The v2-migrated flag prevents re-mapping after the user explicitly
            // sets level 2 (PRIVATE) in the new scheme.
            val migrated = preferences[PreferencesKeys.PARENTAL_V2_MIGRATED] ?: false
            when {
                stored == null -> 1 // Default to 1 = LOCKED
                !migrated && stored == 2 -> 3
                else -> stored
            }
        }.distinctUntilChanged()

    override val hasParentalPin: Flow<Boolean> = context.dataStore.data.map(::hasStoredParentalPin).distinctUntilChanged()

    override val hasParentalRecoveryCode: Flow<Boolean> =
        context.dataStore.data.map(::hasStoredRecoveryCode).distinctUntilChanged()

    override suspend fun setLastActiveProviderId(id: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_ACTIVE_PROVIDER_ID] = id
        }
    }

    suspend fun setActiveLiveSource(source: ActiveLiveSource?) {
        context.dataStore.edit { preferences ->
            if (source == null) {
                preferences.remove(PreferencesKeys.ACTIVE_LIVE_SOURCE_TYPE)
                preferences.remove(PreferencesKeys.ACTIVE_LIVE_SOURCE_ID)
                return@edit
            }
            when (source) {
                is ActiveLiveSource.ProviderSource -> {
                    preferences[PreferencesKeys.ACTIVE_LIVE_SOURCE_TYPE] = "provider"
                    preferences[PreferencesKeys.ACTIVE_LIVE_SOURCE_ID] = source.providerId
                }
                is ActiveLiveSource.CombinedM3uSource -> {
                    preferences[PreferencesKeys.ACTIVE_LIVE_SOURCE_TYPE] = "combined_m3u"
                    preferences[PreferencesKeys.ACTIVE_LIVE_SOURCE_ID] = source.profileId
                }
            }
        }
    }

    override suspend fun setParentalControlLevel(level: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PARENTAL_CONTROL_LEVEL] = level
            preferences[PreferencesKeys.PARENTAL_V2_MIGRATED] = true
        }
    }

    override suspend fun setIncognitoMode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IS_INCOGNITO_MODE] = enabled
        }
    }

    override suspend fun setUseXtreamTextClassification(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.XTREAM_TEXT_CLASSIFICATION] = enabled
        }
    }

    override suspend fun setXtreamBase64TextCompatibility(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.XTREAM_BASE64_TEXT_COMPATIBILITY] = enabled
        }
    }

    override suspend fun bumpXtreamTextImportGeneration(): Long {
        var nextGeneration = 0L
        context.dataStore.edit { preferences ->
            nextGeneration = (preferences[PreferencesKeys.XTREAM_TEXT_IMPORT_GENERATION] ?: 0L) + 1L
            preferences[PreferencesKeys.XTREAM_TEXT_IMPORT_GENERATION] = nextGeneration
        }
        return nextGeneration
    }

    override suspend fun getXtreamTextImportGeneration(): Long {
        return xtreamTextImportGeneration.first()
    }

    override suspend fun getXtreamTextImportAppliedGeneration(providerId: Long): Long {
        val key = longPreferencesKey(xtreamTextImportAppliedGenerationKey(providerId))
        return context.dataStore.data.first()[key] ?: 0L
    }

    override suspend fun markXtreamTextImportApplied(providerId: Long, generation: Long) {
        val key = longPreferencesKey(xtreamTextImportAppliedGenerationKey(providerId))
        context.dataStore.edit { preferences ->
            if (generation <= 0L) {
                preferences.remove(key)
            } else {
                preferences[key] = generation
            }
        }
    }

    override val playerRefreshRateMatchingEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PLAYER_REFRESH_RATE_MATCHING_ENABLED] ?: true
    }.distinctUntilChanged()

    override val preventStandbyDuringPlayback: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PREVENT_STANDBY_DURING_PLAYBACK] ?: true
    }.distinctUntilChanged()

    override val autoPlayNextEpisode: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_PLAY_NEXT_EPISODE] ?: true
    }.distinctUntilChanged()

    override val autoCheckAppUpdates: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_CHECK_APP_UPDATES] ?: true
    }.distinctUntilChanged()

    override val autoDownloadAppUpdates: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_DOWNLOAD_APP_UPDATES] ?: false
    }.distinctUntilChanged()

    override val lastAppUpdateCheckTimestamp: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_APP_UPDATE_CHECK_TIMESTAMP]?.takeIf { it > 0L }
    }.distinctUntilChanged()

    val lastAppUpdateAttemptTimestamp: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_APP_UPDATE_ATTEMPT_TIMESTAMP]?.takeIf { it > 0L }
    }.distinctUntilChanged()

    override val lastAppUpdateFailureTimestamp: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_APP_UPDATE_FAILURE_TIMESTAMP]?.takeIf { it > 0L }
    }.distinctUntilChanged()

    val lastAppUpdateOutcome: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LAST_APP_UPDATE_OUTCOME]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    val appUpdateDownloadId: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_ID]?.takeIf { it > 0L }
    }.distinctUntilChanged()

    val appUpdateDownloadVersionName: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_VERSION_NAME]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    val downloadedAppUpdateVersionName: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_DOWNLOADED_VERSION_NAME]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val cachedAppUpdateVersionName: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_LATEST_VERSION_NAME]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val cachedAppUpdateVersionCode: Flow<Int?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_LATEST_VERSION_CODE]
    }.distinctUntilChanged()

    override val cachedAppUpdateReleaseUrl: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_RELEASE_URL]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val cachedAppUpdateDownloadUrl: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_URL]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val cachedAppUpdateDownloadSha256: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_SHA256]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val cachedAppUpdateReleaseNotes: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_RELEASE_NOTES].orEmpty()
    }.distinctUntilChanged()

    override val cachedAppUpdatePublishedAt: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_UPDATE_PUBLISHED_AT]?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override val lastMaintenanceSnapshot: Flow<DatabaseMaintenanceSnapshot?> = context.dataStore.data.map { preferences ->
        val ranAt = preferences[PreferencesKeys.LAST_MAINTENANCE_AT] ?: return@map null
        DatabaseMaintenanceSnapshot(
            ranAt = ranAt,
            deletedPrograms = preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_PROGRAMS] ?: 0,
            deletedExternalProgrammes = preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_EXTERNAL_PROGRAMMES] ?: 0,
            deletedOrphanEpisodes = preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_ORPHAN_EPISODES] ?: 0,
            deletedStaleFavorites = preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_STALE_FAVORITES] ?: 0,
            vacuumRan = preferences[PreferencesKeys.LAST_MAINTENANCE_VACUUM_RAN] ?: false,
            mainDbBytes = preferences[PreferencesKeys.LAST_MAINTENANCE_MAIN_DB_BYTES] ?: 0L,
            walBytes = preferences[PreferencesKeys.LAST_MAINTENANCE_WAL_BYTES] ?: 0L,
            reclaimableBytes = preferences[PreferencesKeys.LAST_MAINTENANCE_RECLAIMABLE_BYTES] ?: 0L,
            channelRows = preferences[PreferencesKeys.LAST_MAINTENANCE_CHANNEL_ROWS] ?: 0L,
            movieRows = preferences[PreferencesKeys.LAST_MAINTENANCE_MOVIE_ROWS] ?: 0L,
            seriesRows = preferences[PreferencesKeys.LAST_MAINTENANCE_SERIES_ROWS] ?: 0L,
            episodeRows = preferences[PreferencesKeys.LAST_MAINTENANCE_EPISODE_ROWS] ?: 0L,
            programRows = preferences[PreferencesKeys.LAST_MAINTENANCE_PROGRAM_ROWS] ?: 0L,
            epgProgrammeRows = preferences[PreferencesKeys.LAST_MAINTENANCE_EPG_PROGRAMME_ROWS] ?: 0L,
            playbackHistoryRows = preferences[PreferencesKeys.LAST_MAINTENANCE_PLAYBACK_HISTORY_ROWS] ?: 0L,
            favoriteRows = preferences[PreferencesKeys.LAST_MAINTENANCE_FAVORITE_ROWS] ?: 0L
        )
    }.distinctUntilChanged()

    override val zapAutoRevert: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.ZAP_AUTO_REVERT] ?: true
    }.distinctUntilChanged()

    override val liveRemoteLayout: Flow<LiveRemoteLayout> = context.dataStore.data.map { preferences ->
        readLiveRemoteLayout(preferences)
    }.distinctUntilChanged()

    override val recordingWifiOnly: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.RECORDING_WIFI_ONLY] ?: false
    }.distinctUntilChanged()

    override val pauseDownloadsDuringPlayback: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PAUSE_DOWNLOADS_DURING_PLAYBACK] ?: false
    }.distinctUntilChanged()

    override val phoneRotateOnPlaybackStart: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PHONE_ROTATE_ON_PLAYBACK_START] ?: false
    }.distinctUntilChanged()

    override val continuePlaybackInBackground: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CONTINUE_PLAYBACK_IN_BACKGROUND] ?: false
    }.distinctUntilChanged()

    override val phonePlayerLevelGestures: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PHONE_PLAYER_LEVEL_GESTURES] ?: true
    }.distinctUntilChanged()

    override val phoneDoubleTapSeekSeconds: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.PHONE_DOUBLE_TAP_SEEK_SECONDS]
            ?: com.streamvault.domain.settings.PHONE_DOUBLE_TAP_SEEK_SECONDS_DEFAULT)
            .takeIf { it in com.streamvault.domain.settings.PHONE_DOUBLE_TAP_SEEK_SECONDS_OPTIONS }
            ?: com.streamvault.domain.settings.PHONE_DOUBLE_TAP_SEEK_SECONDS_DEFAULT
    }.distinctUntilChanged()

    override val recordingPaddingBeforeMinutes: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.RECORDING_PADDING_BEFORE_MINUTES] ?: 0).coerceIn(0, 30)
    }.distinctUntilChanged()

    override val recordingPaddingAfterMinutes: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.RECORDING_PADDING_AFTER_MINUTES] ?: 0).coerceIn(0, 30)
    }.distinctUntilChanged()

    val downloadTreeUri: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.DOWNLOAD_TREE_URI]
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }.distinctUntilChanged()

    override suspend fun setZapAutoRevert(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.ZAP_AUTO_REVERT] = enabled
        }
    }

    override suspend fun setLiveRemoteLayout(layout: LiveRemoteLayout) {
        context.dataStore.edit { preferences -> writeLiveRemoteLayout(preferences, layout) }
    }

    /**
     * Until a layout has been written, the legacy reverse toggle decides (it reversed the D-pad and
     * the CH keys together). Unknown stored enum names, and a press of "no action", fall back to the default.
     */
    internal fun readLiveRemoteLayout(preferences: Preferences): LiveRemoteLayout {
        val hasLayout = preferences.contains(PreferencesKeys.LIVE_REMOTE_ZAP_AXIS) ||
            preferences.contains(PreferencesKeys.LIVE_REMOTE_SWAP_ZAP) ||
            preferences.contains(PreferencesKeys.LIVE_REMOTE_FIRST_KEY_PRESS) ||
            preferences.contains(PreferencesKeys.LIVE_REMOTE_FIRST_KEY_HOLD) ||
            preferences.contains(PreferencesKeys.LIVE_REMOTE_SECOND_KEY_PRESS) ||
            preferences.contains(PreferencesKeys.LIVE_REMOTE_SECOND_KEY_HOLD) ||
            preferences.contains(PreferencesKeys.LIVE_REMOTE_SWAP_CHANNEL_KEYS)
        if (!hasLayout) {
            return LiveRemoteLayout.fromLegacyInvert(preferences[PreferencesKeys.INVERT_LIVE_ZAP_DIRECTION] ?: false)
        }
        val defaults = LiveRemoteLayout.DEFAULT
        return LiveRemoteLayout(
            zapAxis = preferences[PreferencesKeys.LIVE_REMOTE_ZAP_AXIS]
                ?.let { name -> LiveZapAxis.entries.firstOrNull { it.name == name } } ?: defaults.zapAxis,
            swapZap = preferences[PreferencesKeys.LIVE_REMOTE_SWAP_ZAP] ?: defaults.swapZap,
            firstKeyPress = preferences[PreferencesKeys.LIVE_REMOTE_FIRST_KEY_PRESS].toLiveKeyAction()
                ?.takeIf { it != LiveKeyAction.NONE } ?: defaults.firstKeyPress,
            firstKeyHold = preferences[PreferencesKeys.LIVE_REMOTE_FIRST_KEY_HOLD].toLiveKeyAction()
                ?: defaults.firstKeyHold,
            secondKeyPress = preferences[PreferencesKeys.LIVE_REMOTE_SECOND_KEY_PRESS].toLiveKeyAction()
                ?.takeIf { it != LiveKeyAction.NONE } ?: defaults.secondKeyPress,
            secondKeyHold = preferences[PreferencesKeys.LIVE_REMOTE_SECOND_KEY_HOLD].toLiveKeyAction()
                ?: defaults.secondKeyHold,
            swapChannelKeys = preferences[PreferencesKeys.LIVE_REMOTE_SWAP_CHANNEL_KEYS] ?: defaults.swapChannelKeys
        )
    }

    /** Writes every field, so a stored layout never mixes with defaults, and retires the legacy key. */
    internal fun writeLiveRemoteLayout(preferences: MutablePreferences, layout: LiveRemoteLayout) {
        preferences[PreferencesKeys.LIVE_REMOTE_ZAP_AXIS] = layout.zapAxis.name
        preferences[PreferencesKeys.LIVE_REMOTE_SWAP_ZAP] = layout.swapZap
        preferences[PreferencesKeys.LIVE_REMOTE_FIRST_KEY_PRESS] = layout.firstKeyPress.name
        preferences[PreferencesKeys.LIVE_REMOTE_FIRST_KEY_HOLD] = layout.firstKeyHold.name
        preferences[PreferencesKeys.LIVE_REMOTE_SECOND_KEY_PRESS] = layout.secondKeyPress.name
        preferences[PreferencesKeys.LIVE_REMOTE_SECOND_KEY_HOLD] = layout.secondKeyHold.name
        preferences[PreferencesKeys.LIVE_REMOTE_SWAP_CHANNEL_KEYS] = layout.swapChannelKeys
        preferences.remove(PreferencesKeys.INVERT_LIVE_ZAP_DIRECTION)
    }

    private fun String?.toLiveKeyAction(): LiveKeyAction? =
        this?.let { name -> LiveKeyAction.entries.firstOrNull { it.name == name } }

    override suspend fun setPauseDownloadsDuringPlayback(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PAUSE_DOWNLOADS_DURING_PLAYBACK] = enabled
        }
    }

    override suspend fun setPhoneRotateOnPlaybackStart(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PHONE_ROTATE_ON_PLAYBACK_START] = enabled
        }
    }

    override suspend fun setContinuePlaybackInBackground(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.CONTINUE_PLAYBACK_IN_BACKGROUND] = enabled
        }
    }

    override suspend fun setPhonePlayerLevelGestures(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PHONE_PLAYER_LEVEL_GESTURES] = enabled
        }
    }

    override suspend fun setPhoneDoubleTapSeekSeconds(seconds: Int) {
        if (seconds !in com.streamvault.domain.settings.PHONE_DOUBLE_TAP_SEEK_SECONDS_OPTIONS) return
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PHONE_DOUBLE_TAP_SEEK_SECONDS] = seconds
        }
    }

    override suspend fun setRecordingWifiOnly(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.RECORDING_WIFI_ONLY] = enabled
        }
    }

    override suspend fun setRecordingPaddingBeforeMinutes(minutes: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.RECORDING_PADDING_BEFORE_MINUTES] = minutes.coerceIn(0, 30)
        }
    }

    override suspend fun setRecordingPaddingAfterMinutes(minutes: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.RECORDING_PADDING_AFTER_MINUTES] = minutes.coerceIn(0, 30)
        }
    }

    suspend fun setDownloadTreeUri(uri: String?) {
        context.dataStore.edit { preferences ->
            val normalized = uri?.trim()?.takeIf { it.isNotBlank() }
            if (normalized == null) {
                preferences.remove(PreferencesKeys.DOWNLOAD_TREE_URI)
            } else {
                preferences[PreferencesKeys.DOWNLOAD_TREE_URI] = normalized
            }
        }
    }

    override suspend fun setPlayerRefreshRateMatchingEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_REFRESH_RATE_MATCHING_ENABLED] = enabled
        }
    }

    override suspend fun setPreventStandbyDuringPlayback(prevent: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PREVENT_STANDBY_DURING_PLAYBACK] = prevent
        }
    }

    override suspend fun setAutoPlayNextEpisode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_PLAY_NEXT_EPISODE] = enabled
        }
    }

    override suspend fun setAutoCheckAppUpdates(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_CHECK_APP_UPDATES] = enabled
        }
    }

    override suspend fun setAutoDownloadAppUpdates(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_DOWNLOAD_APP_UPDATES] = enabled
        }
    }

    override suspend fun setLastAppUpdateCheckTimestamp(timestampMs: Long?) {
        context.dataStore.edit { preferences ->
            if (timestampMs == null || timestampMs <= 0L) {
                preferences.remove(PreferencesKeys.LAST_APP_UPDATE_CHECK_TIMESTAMP)
            } else {
                preferences[PreferencesKeys.LAST_APP_UPDATE_CHECK_TIMESTAMP] = timestampMs
            }
        }
    }

    override suspend fun setLastAppUpdateFailureTimestamp(timestampMs: Long?) {
        context.dataStore.edit { preferences ->
            if (timestampMs == null || timestampMs <= 0L) {
                preferences.remove(PreferencesKeys.LAST_APP_UPDATE_FAILURE_TIMESTAMP)
            } else {
                preferences[PreferencesKeys.LAST_APP_UPDATE_FAILURE_TIMESTAMP] = timestampMs
            }
        }
    }

    override suspend fun setLastAppUpdateAttemptTimestamp(timestampMs: Long?) {
        context.dataStore.edit { preferences ->
            if (timestampMs == null || timestampMs <= 0L) {
                preferences.remove(PreferencesKeys.LAST_APP_UPDATE_ATTEMPT_TIMESTAMP)
            } else {
                preferences[PreferencesKeys.LAST_APP_UPDATE_ATTEMPT_TIMESTAMP] = timestampMs
            }
        }
    }

    override suspend fun setLastAppUpdateOutcome(outcome: String?) {
        context.dataStore.edit { preferences ->
            if (outcome.isNullOrBlank()) {
                preferences.remove(PreferencesKeys.LAST_APP_UPDATE_OUTCOME)
            } else {
                preferences[PreferencesKeys.LAST_APP_UPDATE_OUTCOME] = outcome.take(256)
            }
        }
    }

    suspend fun setAppUpdateDownloadId(downloadId: Long?) {
        context.dataStore.edit { preferences ->
            if (downloadId == null || downloadId <= 0L) {
                preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOAD_ID)
            } else {
                preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_ID] = downloadId
            }
        }
    }

    suspend fun setAppUpdateDownloadVersionName(versionName: String?) {
        context.dataStore.edit { preferences ->
            if (versionName.isNullOrBlank()) {
                preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOAD_VERSION_NAME)
            } else {
                preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_VERSION_NAME] = versionName
            }
        }
    }

    suspend fun setDownloadedAppUpdateVersionName(versionName: String?) {
        context.dataStore.edit { preferences ->
            if (versionName.isNullOrBlank()) {
                preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOADED_VERSION_NAME)
            } else {
                preferences[PreferencesKeys.APP_UPDATE_DOWNLOADED_VERSION_NAME] = versionName
            }
        }
    }

    override suspend fun setCachedAppUpdateRelease(
        versionName: String?,
        versionCode: Int?,
        releaseUrl: String?,
        downloadUrl: String?,
        downloadSha256: String?,
        releaseNotes: String?,
        publishedAt: String?
    ) {
        context.dataStore.edit { preferences ->
            if (versionName.isNullOrBlank() || releaseUrl.isNullOrBlank()) {
                preferences.remove(PreferencesKeys.APP_UPDATE_LATEST_VERSION_NAME)
                preferences.remove(PreferencesKeys.APP_UPDATE_LATEST_VERSION_CODE)
                preferences.remove(PreferencesKeys.APP_UPDATE_RELEASE_URL)
                preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOAD_URL)
                preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOAD_SHA256)
                preferences.remove(PreferencesKeys.APP_UPDATE_RELEASE_NOTES)
                preferences.remove(PreferencesKeys.APP_UPDATE_PUBLISHED_AT)
            } else {
                preferences[PreferencesKeys.APP_UPDATE_LATEST_VERSION_NAME] = versionName
                if (versionCode == null) {
                    preferences.remove(PreferencesKeys.APP_UPDATE_LATEST_VERSION_CODE)
                } else {
                    preferences[PreferencesKeys.APP_UPDATE_LATEST_VERSION_CODE] = versionCode
                }
                preferences[PreferencesKeys.APP_UPDATE_RELEASE_URL] = releaseUrl
                if (downloadUrl.isNullOrBlank()) {
                    preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOAD_URL)
                } else {
                    preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_URL] = downloadUrl
                }
                if (downloadSha256.isNullOrBlank()) {
                    preferences.remove(PreferencesKeys.APP_UPDATE_DOWNLOAD_SHA256)
                } else {
                    preferences[PreferencesKeys.APP_UPDATE_DOWNLOAD_SHA256] = downloadSha256
                }
                if (releaseNotes.isNullOrBlank()) {
                    preferences.remove(PreferencesKeys.APP_UPDATE_RELEASE_NOTES)
                } else {
                    preferences[PreferencesKeys.APP_UPDATE_RELEASE_NOTES] = releaseNotes
                }
                if (publishedAt.isNullOrBlank()) {
                    preferences.remove(PreferencesKeys.APP_UPDATE_PUBLISHED_AT)
                } else {
                    preferences[PreferencesKeys.APP_UPDATE_PUBLISHED_AT] = publishedAt
                }
            }
        }
    }

    suspend fun setLastMaintenanceSnapshot(snapshot: DatabaseMaintenanceSnapshot?) {
        context.dataStore.edit { preferences ->
            if (snapshot == null) {
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_AT)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_DELETED_PROGRAMS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_DELETED_EXTERNAL_PROGRAMMES)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_DELETED_ORPHAN_EPISODES)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_DELETED_STALE_FAVORITES)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_VACUUM_RAN)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_MAIN_DB_BYTES)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_WAL_BYTES)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_RECLAIMABLE_BYTES)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_CHANNEL_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_MOVIE_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_SERIES_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_EPISODE_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_PROGRAM_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_EPG_PROGRAMME_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_PLAYBACK_HISTORY_ROWS)
                preferences.remove(PreferencesKeys.LAST_MAINTENANCE_FAVORITE_ROWS)
            } else {
                preferences[PreferencesKeys.LAST_MAINTENANCE_AT] = snapshot.ranAt
                preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_PROGRAMS] = snapshot.deletedPrograms
                preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_EXTERNAL_PROGRAMMES] = snapshot.deletedExternalProgrammes
                preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_ORPHAN_EPISODES] = snapshot.deletedOrphanEpisodes
                preferences[PreferencesKeys.LAST_MAINTENANCE_DELETED_STALE_FAVORITES] = snapshot.deletedStaleFavorites
                preferences[PreferencesKeys.LAST_MAINTENANCE_VACUUM_RAN] = snapshot.vacuumRan
                preferences[PreferencesKeys.LAST_MAINTENANCE_MAIN_DB_BYTES] = snapshot.mainDbBytes
                preferences[PreferencesKeys.LAST_MAINTENANCE_WAL_BYTES] = snapshot.walBytes
                preferences[PreferencesKeys.LAST_MAINTENANCE_RECLAIMABLE_BYTES] = snapshot.reclaimableBytes
                preferences[PreferencesKeys.LAST_MAINTENANCE_CHANNEL_ROWS] = snapshot.channelRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_MOVIE_ROWS] = snapshot.movieRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_SERIES_ROWS] = snapshot.seriesRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_EPISODE_ROWS] = snapshot.episodeRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_PROGRAM_ROWS] = snapshot.programRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_EPG_PROGRAMME_ROWS] = snapshot.epgProgrammeRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_PLAYBACK_HISTORY_ROWS] = snapshot.playbackHistoryRows
                preferences[PreferencesKeys.LAST_MAINTENANCE_FAVORITE_ROWS] = snapshot.favoriteRows
            }
        }
    }

    override suspend fun setPlayerMuted(muted: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_MUTED] = muted
        }
    }

    override suspend fun setPlayerMediaSessionEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_MEDIA_SESSION_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerBackButtonVisibility(visibility: PlayerBackButtonVisibility) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_BACK_BUTTON_VISIBILITY] = visibility.storageValue
        }
    }

    override suspend fun setPlayerConfirmClosePlayback(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_CONFIRM_CLOSE_PLAYBACK] = enabled
        }
    }

    override suspend fun setShowCloseButton(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_CLOSE_BUTTON] = enabled
        }
    }

    suspend fun setSearchIncludeGuide(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SEARCH_INCLUDE_GUIDE] = enabled
        }
    }

    suspend fun setSearchGuideUpcoming(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SEARCH_GUIDE_UPCOMING] = enabled
        }
    }

    override suspend fun setPlayerFastRetryOnTransientFailures(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_FAST_RETRY_ON_TRANSIENT_FAILURES] = enabled
        }
    }

    override suspend fun setPlayerAudioDecoderMode(mode: DecoderMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_AUDIO_DECODER_MODE] = mode.name
        }
    }

    override suspend fun setPlayerVideoDecoderMode(mode: DecoderMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_VIDEO_DECODER_MODE] = mode.name
        }
    }

    override suspend fun setPlayerPlaybackBufferMode(mode: PlaybackBufferMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_PLAYBACK_BUFFER_MODE] = mode.name
        }
    }

    override suspend fun setPlayerAudioOutputPreference(preference: AudioOutputPreference) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_AUDIO_OUTPUT_PREFERENCE] = preference.name
        }
    }

    override suspend fun setCastAudioConversionPreference(preference: CastAudioConversionPreference) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.CAST_AUDIO_CONVERSION_PREFERENCE] = preference.name
        }
    }

    override suspend fun setCastOpenBehavior(behavior: CastOpenBehavior) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.CAST_OPEN_BEHAVIOR] = behavior.name
        }
    }

    override suspend fun setPlayerForceStereoAudio(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_FORCE_STEREO_AUDIO] = enabled
        }
    }

    override suspend fun setPlayerCompatibilityMemoryEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_COMPATIBILITY_MEMORY_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerSurfaceMode(mode: PlayerSurfaceMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_SURFACE_MODE] = mode.name
        }
    }

    override suspend fun setPlayerLiveStreamFormatMode(mode: LiveStreamFormatMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_STREAM_FORMAT_MODE] = mode.name
        }
    }

    override suspend fun setPlayerVodHttpProtocolMode(mode: VodHttpProtocolMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_VOD_HTTP_PROTOCOL_MODE] = mode.name
            preferences.remove(PreferencesKeys.LEGACY_PLAYER_MOVIE_HTTP_PROTOCOL_MODE)
        }
    }

    override suspend fun setPlayerPlaybackSpeed(speed: Float) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2f).toString()
        }
    }

    override suspend fun setPlayerExternalPlaybackMode(mode: com.streamvault.domain.model.ExternalPlaybackMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_EXTERNAL_PLAYBACK_MODE] = mode.storageValue
        }
    }

    override suspend fun setPlayerAudioVideoOffsetMs(offsetMs: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_AUDIO_VIDEO_OFFSET_MS] =
                offsetMs.coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS)
        }
    }

    override suspend fun setPlayerAudioVideoSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_AUDIO_VIDEO_SYNC_ENABLED] = enabled
        }
    }

    override suspend fun setPreferredAudioLanguage(languageTag: String?) {
        context.dataStore.edit { preferences ->
            val normalized = languageTag
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
            if (normalized == null) {
                preferences[PreferencesKeys.PREFERRED_AUDIO_LANGUAGE] = "auto"
            } else {
                preferences[PreferencesKeys.PREFERRED_AUDIO_LANGUAGE] = normalized
            }
        }
    }

    override suspend fun setGlobalVodTrackPreferences(preferences: VodTrackPreferences) {
        context.dataStore.edit { values ->
            val encoded = encodeVodTrackPreferences(preferences)
            if (encoded.isBlank()) {
                values.remove(PreferencesKeys.PLAYER_VOD_TRACK_GLOBAL_PREFERENCES)
            } else {
                values[PreferencesKeys.PLAYER_VOD_TRACK_GLOBAL_PREFERENCES] = encoded
            }
        }
    }

    override suspend fun setVodTrackPreferences(
        scope: VodTrackPreferenceScope,
        preferences: VodTrackPreferences
    ) {
        if (scope.providerId <= 0L || scope.contentId <= 0L) return
        context.dataStore.edit { values ->
            val updated = decodeVodTrackPreferenceEntries(
                values[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES]
            ).toMutableMap()
            updated[scope.storageKey()] = preferences
            values[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES] = encodeVodTrackPreferenceEntries(updated)
        }
    }

    /** Replaces every VOD track preference of [providerId] with [entries] in one DataStore edit. */
    suspend fun replaceVodTrackPreferencesForProvider(
        providerId: Long,
        entries: Map<VodTrackPreferenceScope, VodTrackPreferences>
    ) {
        if (providerId <= 0L) return
        context.dataStore.edit { values ->
            val updated = decodeVodTrackPreferenceEntries(
                values[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES]
            ).filterKeys { key -> key.substringBefore('|').toLongOrNull() != providerId }.toMutableMap()
            entries.forEach { (scope, preferences) ->
                if (scope.providerId == providerId && scope.contentId > 0L) updated[scope.storageKey()] = preferences
            }
            if (updated.isEmpty()) {
                values.remove(PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES)
            } else {
                values[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES] = encodeVodTrackPreferenceEntries(updated)
            }
        }
    }

    suspend fun clearVodTrackPreferencesForProvider(providerId: Long) {
        if (providerId <= 0L) return
        context.dataStore.edit { values ->
            val updated = decodeVodTrackPreferenceEntries(
                values[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES]
            ).filterKeys { key -> key.substringBefore('|').toLongOrNull() != providerId }
            if (updated.isEmpty()) {
                values.remove(PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES)
            } else {
                values[PreferencesKeys.PLAYER_VOD_TRACK_PREFERENCES] = encodeVodTrackPreferenceEntries(updated)
            }
        }
    }

    override suspend fun setPlayerSubtitleTextScale(scale: Float) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_SUBTITLE_TEXT_SCALE] = scale.coerceIn(0.75f, 1.75f).toString()
        }
    }

    override suspend fun setPlayerSubtitleTextColor(colorArgb: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_SUBTITLE_TEXT_COLOR] = colorArgb
        }
    }

    override suspend fun setPlayerSubtitleBackgroundColor(colorArgb: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_SUBTITLE_BACKGROUND_COLOR] = colorArgb
        }
    }

    override suspend fun setPinnedSubtitleLanguages(languages: List<String>) {
        context.dataStore.edit { preferences ->
            val normalized = SubtitleLanguageOrdering.normalizePinned(languages)
            if (normalized.isEmpty()) {
                preferences.remove(PreferencesKeys.PINNED_SUBTITLE_LANGUAGES)
            } else {
                preferences[PreferencesKeys.PINNED_SUBTITLE_LANGUAGES] = normalized.joinToString("\n")
            }
        }
    }

    override suspend fun setPlayerLiveTranslationEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_TRANSLATION_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerLiveTranslationEndpoint(endpoint: String) {
        context.dataStore.edit { preferences ->
            val normalized = endpoint.trim()
            if (normalized.isBlank()) {
                preferences.remove(PreferencesKeys.PLAYER_LIVE_TRANSLATION_ENDPOINT)
            } else {
                preferences[PreferencesKeys.PLAYER_LIVE_TRANSLATION_ENDPOINT] = normalized
            }
        }
    }

    override suspend fun setPlayerControlsTimeoutSeconds(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_CONTROLS_TIMEOUT_SECONDS] = seconds.coerceIn(2, 60)
        }
    }

    override suspend fun setPlayerLiveOverlayTimeoutSeconds(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_OVERLAY_TIMEOUT_SECONDS] = seconds.coerceIn(2, 60)
        }
    }

    override suspend fun setPlayerLiveClockEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerMovieClockEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_MOVIE_CLOCK_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerSeriesClockEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_SERIES_CLOCK_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerLiveClockPosition(position: LiveClockPosition) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_POSITION] = position.storageValue
        }
    }

    override suspend fun setPlayerLiveClockSize(size: LiveClockSize) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_SIZE] = size.storageValue
        }
    }

    override suspend fun setPlayerLiveClockFont(font: LiveClockFont) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_LIVE_CLOCK_FONT] = font.storageValue
        }
    }

    override suspend fun setPlayerNoticeTimeoutSeconds(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_NOTICE_TIMEOUT_SECONDS] = seconds.coerceIn(2, 60)
        }
    }

    override suspend fun setPlayerDiagnosticsTimeoutSeconds(seconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_DIAGNOSTICS_TIMEOUT_SECONDS] = seconds.coerceIn(2, 60)
        }
    }

    override suspend fun setPlaybackQualityPreferences(preferences: PlaybackQualityPreferences) =
        updatePlaybackQualityPreferences { preferences }

    override suspend fun updatePlaybackQualityPreferences(
        transform: (PlaybackQualityPreferences) -> PlaybackQualityPreferences
    ) {
        context.dataStore.edit { values ->
            values.writePlaybackQualityPreferences(transform(values.readPlaybackQualityPreferences()))
        }
    }

    override suspend fun selectPlaybackQualityProfile(profile: PlaybackQualityProfile) {
        context.dataStore.edit { values ->
            val current = values.readPlaybackQualityPreferences()
            val customWasUsed = values[PreferencesKeys.PLAYER_QUALITY_CUSTOM_USED] == true ||
                current.profile == PlaybackQualityProfile.CUSTOM ||
                current.customLimit != PlaybackQualityLimit.NONE
            val customLimit = if (profile == PlaybackQualityProfile.CUSTOM && !customWasUsed) {
                current.profileLimit()
            } else {
                current.customLimit
            }
            if (current.profile == PlaybackQualityProfile.CUSTOM) {
                values[PreferencesKeys.PLAYER_QUALITY_CUSTOM_USED] = true
            }
            values.writePlaybackQualityPreferences(current.copy(profile = profile, customLimit = customLimit))
        }
    }

    private fun MutablePreferences.writePlaybackQualityPreferences(preferences: PlaybackQualityPreferences) {
        val values = this
        val normalized = preferences.normalized()
        fun <T> put(key: Preferences.Key<T>, value: T?) {
            if (value == null) values.remove(key) else values[key] = value
        }
        values[PreferencesKeys.PLAYER_QUALITY_PROFILE] = normalized.profile.name
        if (normalized.profile == PlaybackQualityProfile.CUSTOM) {
            values[PreferencesKeys.PLAYER_QUALITY_CUSTOM_USED] = true
        }
        put(PreferencesKeys.PLAYER_QUALITY_CUSTOM_MAX_VIDEO_HEIGHT, normalized.customLimit.maxVideoHeight)
        put(PreferencesKeys.PLAYER_QUALITY_CUSTOM_MAX_VIDEO_BITRATE_BPS, normalized.customLimit.maxVideoBitrateBps)
        put(PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_HEIGHT, normalized.wifiLimit.maxVideoHeight)
        put(PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_BITRATE_BPS, normalized.wifiLimit.maxVideoBitrateBps)
        put(PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_HEIGHT, normalized.ethernetLimit.maxVideoHeight)
        put(PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_BITRATE_BPS, normalized.ethernetLimit.maxVideoBitrateBps)
    }

    override suspend fun setPlaybackQualityPreference(
        scope: PlaybackQualityPreferenceScope,
        preference: ScopedPlaybackQualityPreference
    ) {
        if (!scope.isValid()) return
        val normalized = preference.normalizedForStorage()
        if (normalized == null) {
            clearPlaybackQualityPreference(scope)
            return
        }
        playbackQualityPreferenceDao.upsert(
            PlaybackQualityPreferenceEntity(
                providerId = scope.providerId,
                scopeType = scope.type.storageValue,
                scopeKey = scope.key,
                identityVersion = scope.identityVersion,
                heightOverride = normalized.heightOverride,
                maxVideoHeight = normalized.maxVideoHeight,
                bitrateOverride = normalized.bitrateOverride,
                maxVideoBitrateBps = normalized.maxVideoBitrateBps
            )
        )
    }

    override suspend fun clearPlaybackQualityPreference(scope: PlaybackQualityPreferenceScope) {
        if (!scope.isValid()) return
        playbackQualityPreferenceDao.delete(
            providerId = scope.providerId,
            scopeType = scope.type.storageValue,
            scopeKey = scope.key
        )
    }

    override suspend fun setPlayerWifiMaxVideoHeight(maxHeight: Int?) {
        context.dataStore.edit { preferences ->
            val normalized = maxHeight?.takeIf { it > 0 }
            if (normalized == null) {
                preferences.remove(PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_HEIGHT)
            } else {
                preferences[PreferencesKeys.PLAYER_WIFI_MAX_VIDEO_HEIGHT] = normalized
            }
        }
    }

    override suspend fun setPlayerEthernetMaxVideoHeight(maxHeight: Int?) {
        context.dataStore.edit { preferences ->
            val normalized = maxHeight?.takeIf { it > 0 }
            if (normalized == null) {
                preferences.remove(PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_HEIGHT)
            } else {
                preferences[PreferencesKeys.PLAYER_ETHERNET_MAX_VIDEO_HEIGHT] = normalized
            }
        }
    }

    override suspend fun setPlayerTimeshiftEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_TIMESHIFT_ENABLED] = enabled
        }
    }

    override suspend fun setPlayerTimeshiftDepthMinutes(minutes: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_TIMESHIFT_DEPTH_MINUTES] = when (minutes) {
                15, 30, 60 -> minutes
                in Int.MIN_VALUE..22 -> 15
                in 23..45 -> 30
                else -> 60
            }
        }
    }

    override suspend fun setPlayerTimeshiftBackend(preference: TimeshiftBackendPreference) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PLAYER_TIMESHIFT_BACKEND] = preference.name
        }
    }

    override suspend fun setM3uCatchUpQueryFormat(format: String) {
        val normalized = format.trim().filterNot { it == '\r' || it == '\n' || it == '\t' }
            .take(8_192)
        // A stored empty value means "off"; a missing key means the default format.
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.M3U_CATCH_UP_QUERY_FORMAT] = normalized
        }
    }

    override suspend fun setDefaultStopPlaybackTimerMinutes(minutes: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_STOP_PLAYBACK_TIMER_MINUTES] = sanitizePlaybackTimerMinutes(minutes)
        }
    }

    override suspend fun setDefaultIdleStandbyTimerMinutes(minutes: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_IDLE_STANDBY_TIMER_MINUTES] = sanitizePlaybackTimerMinutes(minutes)
        }
    }

    override suspend fun setLastSpeedTestResult(
        megabitsPerSecond: Double?,
        measuredAtMs: Long?,
        transport: String?,
        recommendedMaxHeight: Int?,
        estimated: Boolean
    ) {
        context.dataStore.edit { preferences ->
            val normalizedMbps = megabitsPerSecond?.takeIf { it > 0.0 }
            val normalizedTimestamp = measuredAtMs?.takeIf { it > 0L }
            val normalizedTransport = transport?.trim()?.takeIf { it.isNotBlank() }
            val normalizedHeight = recommendedMaxHeight?.takeIf { it > 0 }

            if (normalizedMbps == null || normalizedTimestamp == null || normalizedTransport == null) {
                preferences.remove(PreferencesKeys.LAST_SPEED_TEST_MEGABITS)
                preferences.remove(PreferencesKeys.LAST_SPEED_TEST_TIMESTAMP)
                preferences.remove(PreferencesKeys.LAST_SPEED_TEST_TRANSPORT)
                preferences.remove(PreferencesKeys.LAST_SPEED_TEST_RECOMMENDED_HEIGHT)
                preferences.remove(PreferencesKeys.LAST_SPEED_TEST_ESTIMATED)
            } else {
                preferences[PreferencesKeys.LAST_SPEED_TEST_MEGABITS] = normalizedMbps.toString()
                preferences[PreferencesKeys.LAST_SPEED_TEST_TIMESTAMP] = normalizedTimestamp
                preferences[PreferencesKeys.LAST_SPEED_TEST_TRANSPORT] = normalizedTransport
                if (normalizedHeight == null) {
                    preferences.remove(PreferencesKeys.LAST_SPEED_TEST_RECOMMENDED_HEIGHT)
                } else {
                    preferences[PreferencesKeys.LAST_SPEED_TEST_RECOMMENDED_HEIGHT] = normalizedHeight
                }
                preferences[PreferencesKeys.LAST_SPEED_TEST_ESTIMATED] = estimated
            }
        }
    }

    fun getRecentSearchQueries(
        scope: SearchHistoryScope,
        providerId: Long?,
        limit: Int = 6
    ): Flow<List<String>> {
        return searchHistoryDao.observeRecent(scope.name, searchHistoryProviderKey(providerId), limit)
            .map { rows -> rows.map { it.query } }
    }

    /**
     * Recent queries saved under any of [scopes], most recent first, one entry per query regardless of case.
     * Lets a screen with one history show searches that older versions saved per tab.
     */
    fun getRecentSearchQueriesInScopes(
        scopes: List<SearchHistoryScope>,
        providerId: Long?,
        limit: Int = 6
    ): Flow<List<String>> {
        if (scopes.isEmpty() || limit <= 0) return flowOf(emptyList())
        // Each query can repeat once per scope (and in other letter cases), so over-fetch before collapsing.
        val fetchLimit = limit * scopes.size * 2
        return searchHistoryDao.observeRecentInScopes(scopes.map { it.name }, searchHistoryProviderKey(providerId), fetchLimit)
            .map { rows -> mergeRecentSearchQueries(rows.map { it.query }, limit) }
    }

    suspend fun clearRecentSearchQueries(
        scopes: List<SearchHistoryScope>,
        providerId: Long?
    ) {
        if (scopes.isEmpty()) return
        searchHistoryDao.deleteByScopes(scopes.map { it.name }, searchHistoryProviderKey(providerId))
        clearLegacyRecentSearchQueries()
    }

    suspend fun recordRecentSearchQuery(
        query: String,
        scope: SearchHistoryScope,
        providerId: Long?,
        usedAt: Long = System.currentTimeMillis()
    ) {
        val normalized = query.trim()
        if (normalized.isBlank()) return
        searchHistoryDao.record(
            query = normalized,
            contentScope = scope.name,
            providerId = searchHistoryProviderKey(providerId),
            usedAt = usedAt
        )
        clearLegacyRecentSearchQueries()
    }

    suspend fun clearRecentSearchQueries(
        scope: SearchHistoryScope,
        providerId: Long?
    ) {
        searchHistoryDao.deleteByScope(scope.name, searchHistoryProviderKey(providerId))
        clearLegacyRecentSearchQueries()
    }

    suspend fun setRecentSearchQueries(queries: List<String>) {
        searchHistoryDao.deleteByScope(SearchHistoryScope.ALL.name, searchHistoryProviderKey(null))
        var usedAt = System.currentTimeMillis()
        queries
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .forEach { query ->
                searchHistoryDao.record(
                    query = query,
                    contentScope = SearchHistoryScope.ALL.name,
                    providerId = searchHistoryProviderKey(null),
                    usedAt = usedAt--
                )
            }
        clearLegacyRecentSearchQueries()
    }

    override suspend fun setParentalPin(pin: String) {
        // A new PIN ends the old recovery code; the screen that set it creates the next one.
        writeParentalPin(pin, keepRecoveryCode = false)
    }

    private suspend fun writeParentalPin(pin: String, keepRecoveryCode: Boolean) {
        val (hash, saltBase64) = newSaltedHash(pin)
        context.dataStore.edit { preferences ->
            if (!keepRecoveryCode) removeRecoveryCode(preferences)
            // A first PIN over level Off (which removing the PIN leaves behind) protects as on a new install.
            if (!hasStoredParentalPin(preferences) && preferences[PreferencesKeys.PARENTAL_CONTROL_LEVEL] == 0) {
                preferences[PreferencesKeys.PARENTAL_CONTROL_LEVEL] = 1
            }
            preferences[PreferencesKeys.PARENTAL_PIN_HASH] = hash
            preferences[PreferencesKeys.PARENTAL_PIN_SALT] = saltBase64
            preferences.remove(PreferencesKeys.LEGACY_PARENTAL_PIN)
        }
        // Setting a PIN is only reachable without a PIN or after verifying the current one, so a
        // lockout left over from earlier attempts must not block the PIN the user just chose.
        updatePinAttemptState(valid = true)
    }

    override suspend fun removeParentalPin() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.PARENTAL_PIN_HASH)
            preferences.remove(PreferencesKeys.PARENTAL_PIN_SALT)
            preferences.remove(PreferencesKeys.LEGACY_PARENTAL_PIN)
            removeRecoveryCode(preferences)
            // A protection level without a PIN would lock content with no way to open it.
            preferences[PreferencesKeys.PARENTAL_CONTROL_LEVEL] = 0
            preferences[PreferencesKeys.PARENTAL_V2_MIGRATED] = true
        }
        updatePinAttemptState(valid = true)
    }

    override suspend fun verifyParentalPin(pin: String): Boolean {
        val preferences = context.dataStore.data.first()

        // Without a stored PIN there is nothing to unlock with. Don't count the attempt: a fresh
        // install starts at the LOCKED level, and counting here led to a 15-minute lockout before
        // the user had ever created a PIN.
        if (!hasStoredParentalPin(preferences)) {
            return false
        }

        if (isPinLockedOut()) {
            return false
        }

        val storedHash = preferences[PreferencesKeys.PARENTAL_PIN_HASH]
        val storedSaltBase64 = preferences[PreferencesKeys.PARENTAL_PIN_SALT]

        if (!storedHash.isNullOrBlank() && !storedSaltBase64.isNullOrBlank()) {
            val salt = runCatching { java.util.Base64.getDecoder().decode(storedSaltBase64) }.getOrNull()
                ?: return false
            val valid = hashPin(pin, salt) == storedHash
            updatePinAttemptState(valid)
            return valid
        }

        val legacyPin = preferences[PreferencesKeys.LEGACY_PARENTAL_PIN]
        val valid = !legacyPin.isNullOrBlank() && pin == legacyPin

        if (valid) {
            // One-way migrate legacy PIN storage to hashed PIN storage. The PIN stays the same, so a code stays too.
            writeParentalPin(pin, keepRecoveryCode = true)
        }

        updatePinAttemptState(valid)

        return valid
    }

    override suspend fun createParentalRecoveryCode(): String? = withContext(Dispatchers.Default) {
        val code = newRecoveryCode()
        val (hash, saltBase64) = newSaltedHash(code)
        var stored = false
        context.dataStore.edit { preferences ->
            stored = hasStoredParentalPin(preferences)
            if (stored) {
                preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_HASH] = hash
                preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_SALT] = saltBase64
            }
        }
        code.takeIf { stored }
    }

    override suspend fun verifyParentalRecoveryCode(code: String): Boolean = withContext(Dispatchers.Default) {
        val preferences = context.dataStore.data.first()
        // As for the PIN: nothing stored means nothing to guess, so the attempt does not count.
        if (!hasStoredRecoveryCode(preferences) || isPinLockedOut()) return@withContext false
        val digits = normalizedRecoveryCode(code) ?: return@withContext false
        val salt = runCatching {
            java.util.Base64.getDecoder().decode(preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_SALT].orEmpty())
        }.getOrNull() ?: return@withContext false
        val valid = hashPin(digits, salt) == preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_HASH]
        updatePinAttemptState(valid)
        valid
    }

    override suspend fun resetParentalPin(code: String, newPin: String): String? = withContext(Dispatchers.Default) {
        if (!verifyParentalRecoveryCode(code)) return@withContext null
        val newCode = newRecoveryCode()
        val (pinHash, pinSalt) = newSaltedHash(newPin)
        val (codeHash, codeSalt) = newSaltedHash(newCode)
        // One edit: the new PIN and the code that replaces the used one are stored together or not at all.
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PARENTAL_PIN_HASH] = pinHash
            preferences[PreferencesKeys.PARENTAL_PIN_SALT] = pinSalt
            preferences.remove(PreferencesKeys.LEGACY_PARENTAL_PIN)
            preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_HASH] = codeHash
            preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_SALT] = codeSalt
        }
        newCode
    }

    /** True when any PIN (hashed or legacy) is stored right now. */
    suspend fun hasParentalPinNow(): Boolean? = hasStoredParentalPin(context.dataStore.data.first())

    suspend fun exportParentalPinBackup(): ParentalPinBackupData? {
        val preferences = context.dataStore.data.first()
        val hash = preferences[PreferencesKeys.PARENTAL_PIN_HASH]
        val saltBase64 = preferences[PreferencesKeys.PARENTAL_PIN_SALT]
        if (hash.isNullOrBlank() || saltBase64.isNullOrBlank()) {
            return null
        }
        return ParentalPinBackupData(hash = hash, saltBase64 = saltBase64)
    }

    suspend fun restoreParentalPinBackup(backup: ParentalPinBackupData?) {
        context.dataStore.edit { preferences ->
            // The recovery code belongs to the PIN on this device and is not in backups.
            val samePin = backup != null &&
                backup.hash == preferences[PreferencesKeys.PARENTAL_PIN_HASH] &&
                backup.saltBase64 == preferences[PreferencesKeys.PARENTAL_PIN_SALT]
            if (!samePin) removeRecoveryCode(preferences)
            if (backup == null || backup.hash.isBlank() || backup.saltBase64.isBlank()) {
                preferences.remove(PreferencesKeys.PARENTAL_PIN_HASH)
                preferences.remove(PreferencesKeys.PARENTAL_PIN_SALT)
                preferences.remove(PreferencesKeys.LEGACY_PARENTAL_PIN)
            } else {
                preferences[PreferencesKeys.PARENTAL_PIN_HASH] = backup.hash
                preferences[PreferencesKeys.PARENTAL_PIN_SALT] = backup.saltBase64
                preferences.remove(PreferencesKeys.LEGACY_PARENTAL_PIN)
            }
        }
    }

    override fun readSessionState(): ParentalControlSessionState {
        return ParentalControlSessionState(
            unlockedCategoryIdsByProvider = decodeUnlockEntries(
                parentalSessionPreferences.getString(ParentalSessionKeys.UNLOCK_ENTRIES, null)
            )
        )
    }

    override fun writeSessionState(state: ParentalControlSessionState) {
        parentalSessionPreferences.edit().apply {
            remove(ParentalSessionKeys.UNLOCK_TIMEOUT_MS)
            remove(ParentalSessionKeys.UNLOCK_ENTRIES)
        }.apply()
    }

    val defaultCategoryId: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.DEFAULT_CATEGORY_ID]
    }.distinctUntilChanged()

    suspend fun setDefaultCategory(categoryId: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_CATEGORY_ID] = categoryId
        }
    }

    override fun getLastLiveCategoryId(providerId: Long): Flow<Long?> {
        val key = longPreferencesKey("last_live_category_id_$providerId")
        return context.dataStore.data.map { preferences ->
            preferences[key]
        }.distinctUntilChanged()
    }

    suspend fun setLastLiveCategoryId(providerId: Long, categoryId: Long) {
        val key = longPreferencesKey("last_live_category_id_$providerId")
        context.dataStore.edit { preferences ->
            preferences[key] = categoryId
        }
    }

    fun getLastSplitCatalogType(providerId: Long): Flow<ContentType> {
        val key = stringPreferencesKey("last_split_catalog_type_$providerId")
        return context.dataStore.data.map { preferences ->
            when (preferences[key]) {
                ContentType.SERIES.name -> ContentType.SERIES
                else -> ContentType.MOVIE
            }
        }.distinctUntilChanged()
    }

    suspend fun setLastSplitCatalogType(providerId: Long, type: ContentType) {
        require(type == ContentType.MOVIE || type == ContentType.SERIES)
        val key = stringPreferencesKey("last_split_catalog_type_$providerId")
        context.dataStore.edit { preferences ->
            preferences[key] = type.name
        }
    }

    override val appLanguage: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_LANGUAGE] ?: "system"
    }.distinctUntilChanged()

    override val remoteShortcutPreferences: Flow<RemoteShortcutPreferences> = context.dataStore.data.map { preferences ->
        decodeRemoteShortcutPreferences { profile, button ->
            preferences[stringPreferencesKey(remoteShortcutKey(profile, button))]
        }
    }.distinctUntilChanged()

    override suspend fun setAppLanguage(language: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_LANGUAGE] = language
        }
    }

    override suspend fun setRemoteShortcutSelection(
        profile: RemoteShortcutProfile,
        button: RemoteColorButton,
        selection: RemoteShortcutSelection
    ) {
        val key = stringPreferencesKey(remoteShortcutKey(profile, button))
        context.dataStore.edit { preferences ->
            val encoded = encodeRemoteShortcutSelection(profile, selection)
            if (encoded.isNullOrBlank()) {
                preferences.remove(key)
            } else {
                preferences[key] = encoded
            }
        }
    }

    override val appLandingDestination: Flow<AppLandingDestination> = context.dataStore.data.map { preferences ->
        AppLandingDestination.fromStorage(preferences[PreferencesKeys.APP_LANDING_DESTINATION])
    }.distinctUntilChanged()

    val dontAskProviderSetupAgain: Flow<Boolean> = context.dataStore.data
        .map { preferences -> preferences[PreferencesKeys.DONT_ASK_PROVIDER_SETUP_AGAIN] ?: false }
        .distinctUntilChanged()

    override val appTopLevelDestinations: Flow<List<AppTopLevelDestination>> = context.dataStore.data.map { preferences ->
        decodeAppTopLevelDestinations(preferences[PreferencesKeys.APP_TOP_LEVEL_DESTINATIONS])
    }.distinctUntilChanged()

    override val appHomeDashboardShelves: Flow<List<AppHomeDashboardShelf>> = context.dataStore.data.map { preferences ->
        decodeAppHomeDashboardShelves(preferences[PreferencesKeys.APP_HOME_DASHBOARD_SHELVES])
    }.distinctUntilChanged()

    override suspend fun setAppLandingDestination(destination: AppLandingDestination) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_LANDING_DESTINATION] = destination.storageValue
        }
    }

    suspend fun setDontAskProviderSetupAgain(dontAskAgain: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DONT_ASK_PROVIDER_SETUP_AGAIN] = dontAskAgain
        }
    }

    override suspend fun setAppTopLevelDestinations(destinations: List<AppTopLevelDestination>) {
        val normalized = AppTopLevelDestination.normalizeForStorage(destinations)
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_TOP_LEVEL_DESTINATIONS] = encodeAppTopLevelDestinations(normalized)
        }
    }

    override suspend fun setAppHomeDashboardShelves(shelves: List<AppHomeDashboardShelf>) {
        val normalized = AppHomeDashboardShelf.normalizeForStorage(shelves)
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_HOME_DASHBOARD_SHELVES] = encodeAppHomeDashboardShelves(normalized)
        }
    }

    override val appTimeFormat: Flow<AppTimeFormat> = context.dataStore.data.map { preferences ->
        AppTimeFormat.fromStorage(preferences[PreferencesKeys.APP_TIME_FORMAT])
    }.distinctUntilChanged()

    override suspend fun setAppTimeFormat(format: AppTimeFormat) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_TIME_FORMAT] = format.storageValue
        }
    }

    override val appTextSize: Flow<AppTextSize> = context.dataStore.data.map {
        AppTextSize.fromStorage(it[PreferencesKeys.APP_TEXT_SIZE])
    }.distinctUntilChanged()

    override suspend fun setAppTextSize(value: AppTextSize) {
        context.dataStore.edit { it[PreferencesKeys.APP_TEXT_SIZE] = value.toStorage() }
    }

    override val appTheme: Flow<AppTheme> = context.dataStore.data.map { preferences ->
        parseAppThemePreference(preferences[PreferencesKeys.APP_THEME]?.trim())
    }.distinctUntilChanged()

    override suspend fun setAppTheme(theme: AppTheme) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_THEME] = theme.storageValue
        }
    }

    override val liveTvChannelMode: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LIVE_TV_CHANNEL_MODE]
    }.distinctUntilChanged()

    override suspend fun setLiveTvChannelMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LIVE_TV_CHANNEL_MODE] = mode
        }
    }

    suspend fun clearLiveTvChannelMode() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.LIVE_TV_CHANNEL_MODE)
        }
    }

    override val liveTvAutoHideCategories: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LIVE_TV_AUTO_HIDE_CATEGORIES] ?: false
    }.distinctUntilChanged()

    override suspend fun setLiveTvAutoHideCategories(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LIVE_TV_AUTO_HIDE_CATEGORIES] = enabled
        }
    }

    override val showLiveSourceSwitcher: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_LIVE_SOURCE_SWITCHER] ?: false
    }.distinctUntilChanged()

    override suspend fun setShowLiveSourceSwitcher(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_LIVE_SOURCE_SWITCHER] = enabled
        }
    }

    override val showFavoritesCategory: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_FAVORITES_CATEGORY] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowFavoritesCategory(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_FAVORITES_CATEGORY] = enabled
        }
    }

    override val showAllChannelsCategory: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_ALL_CHANNELS_CATEGORY] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowAllChannelsCategory(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_ALL_CHANNELS_CATEGORY] = enabled
        }
    }

    override val showRecentChannelsCategory: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_RECENT_CHANNELS_CATEGORY] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowRecentChannelsCategory(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_RECENT_CHANNELS_CATEGORY] = enabled
        }
    }

    override val liveTvQuickFilterVisibility: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LIVE_TV_QUICK_FILTER_VISIBILITY]
    }.distinctUntilChanged()

    override suspend fun setLiveTvQuickFilterVisibility(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LIVE_TV_QUICK_FILTER_VISIBILITY] = mode
        }
    }

    override val liveTvCategoryFilters: Flow<List<String>> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LIVE_TV_CATEGORY_FILTERS]
            ?.split('\n')
            .orEmpty()
            .normalizeLiveTvCategoryFilters()
    }.distinctUntilChanged()

    suspend fun setLiveTvCategoryFilters(filters: List<String>) {
        context.dataStore.edit { preferences ->
            val normalized = filters.normalizeLiveTvCategoryFilters()
            if (normalized.isEmpty()) {
                preferences.remove(PreferencesKeys.LIVE_TV_CATEGORY_FILTERS)
            } else {
                preferences[PreferencesKeys.LIVE_TV_CATEGORY_FILTERS] = normalized.joinToString("\n")
            }
        }
    }

    override suspend fun addLiveTvCategoryFilter(filter: String): Boolean {
        val normalized = filter.trim()
        if (normalized.isBlank()) return false
        val current = liveTvCategoryFilters.first()
        if (current.any { it.equals(normalized, ignoreCase = true) }) {
            return false
        }
        setLiveTvCategoryFilters(current + normalized)
        return true
    }

    override suspend fun removeLiveTvCategoryFilter(filter: String): Boolean {
        val current = liveTvCategoryFilters.first()
        val updated = current.filterNot { it.equals(filter, ignoreCase = true) }
        if (updated.size == current.size) {
            return false
        }
        setLiveTvCategoryFilters(updated)
        return true
    }

    override val hideDecorativeLiveRows: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.HIDE_DECORATIVE_LIVE_ROWS] ?: true
    }.distinctUntilChanged()

    override suspend fun setHideDecorativeLiveRows(hide: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.HIDE_DECORATIVE_LIVE_ROWS] = hide
        }
    }

    override val streamCheckColors: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.STREAM_CHECK_COLORS] ?: true
    }.distinctUntilChanged()

    override suspend fun setStreamCheckColors(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.STREAM_CHECK_COLORS] = enabled
        }
    }

    override val liveChannelNumberingMode: Flow<ChannelNumberingMode> = context.dataStore.data.map { preferences ->
        ChannelNumberingMode.fromStorage(preferences[PreferencesKeys.LIVE_CHANNEL_NUMBERING_MODE])
    }.distinctUntilChanged()

    override suspend fun setLiveChannelNumberingMode(mode: ChannelNumberingMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LIVE_CHANNEL_NUMBERING_MODE] = mode.storageValue
        }
    }

    override val liveChannelGroupingMode: Flow<LiveChannelGroupingMode> = context.dataStore.data.map { preferences ->
        LiveChannelGroupingMode.fromStorage(preferences[PreferencesKeys.LIVE_CHANNEL_GROUPING_MODE])
    }.distinctUntilChanged()

    override suspend fun setLiveChannelGroupingMode(mode: LiveChannelGroupingMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LIVE_CHANNEL_GROUPING_MODE] = mode.storageValue
        }
    }

    override val groupedChannelLabelMode: Flow<GroupedChannelLabelMode> = context.dataStore.data.map { preferences ->
        GroupedChannelLabelMode.fromStorage(preferences[PreferencesKeys.GROUPED_CHANNEL_LABEL_MODE])
    }.distinctUntilChanged()

    override suspend fun setGroupedChannelLabelMode(mode: GroupedChannelLabelMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GROUPED_CHANNEL_LABEL_MODE] = mode.storageValue
        }
    }

    override val liveVariantPreferenceMode: Flow<LiveVariantPreferenceMode> = context.dataStore.data.map { preferences ->
        LiveVariantPreferenceMode.fromStorage(preferences[PreferencesKeys.LIVE_VARIANT_PREFERENCE_MODE])
    }.distinctUntilChanged()

    override suspend fun setLiveVariantPreferenceMode(mode: LiveVariantPreferenceMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.LIVE_VARIANT_PREFERENCE_MODE] = mode.storageValue
        }
    }

    val liveVariantSelections: Flow<Map<String, Long>> = context.dataStore.data.map { preferences ->
        decodeLiveVariantSelections(preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS])
    }.distinctUntilChanged()

    suspend fun hasPreferredVariant(providerId: Long, logicalGroupId: String, live: Boolean): Boolean =
        if (live) {
            liveVariantSelectionKey(providerId, logicalGroupId) in liveVariantSelections.first()
        } else {
            vodVariantSelectionKey(providerId, logicalGroupId) in vodVariantSelections.first()
        }

    override suspend fun setPreferredLiveVariant(providerId: Long, logicalGroupId: String, rawChannelId: Long) {
        if (providerId <= 0L || logicalGroupId.isBlank() || rawChannelId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeLiveVariantSelections(preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS]).toMutableMap()
            updated[liveVariantSelectionKey(providerId, logicalGroupId)] = rawChannelId
            preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS] = encodeLiveVariantSelections(updated)
        }
    }

    suspend fun clearPreferredLiveVariant(providerId: Long, logicalGroupId: String) {
        if (providerId <= 0L || logicalGroupId.isBlank()) return
        context.dataStore.edit { preferences ->
            val updated = decodeLiveVariantSelections(preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS]).toMutableMap()
            updated.remove(liveVariantSelectionKey(providerId, logicalGroupId))
            if (updated.isEmpty()) {
                preferences.remove(PreferencesKeys.LIVE_VARIANT_SELECTIONS)
            } else {
                preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS] = encodeLiveVariantSelections(updated)
            }
        }
    }

    suspend fun clearPreferredLiveVariants(providerId: Long) {
        if (providerId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeLiveVariantSelections(preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS])
                .filterKeys { !it.startsWith("$providerId|") }
            if (updated.isEmpty()) preferences.remove(PreferencesKeys.LIVE_VARIANT_SELECTIONS)
            else preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS] = encodeLiveVariantSelections(updated)
        }
    }

    override val liveVariantObservations: Flow<Map<Long, LiveChannelObservedQuality>> = context.dataStore.data.map { preferences ->
        decodeLiveVariantObservations(preferences[PreferencesKeys.LIVE_VARIANT_OBSERVATIONS])
    }.distinctUntilChanged()

    override suspend fun recordLiveVariantObservation(rawChannelId: Long, observedQuality: LiveChannelObservedQuality) {
        if (rawChannelId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeLiveVariantObservations(preferences[PreferencesKeys.LIVE_VARIANT_OBSERVATIONS]).toMutableMap()
            updated[rawChannelId] = observedQuality
            preferences[PreferencesKeys.LIVE_VARIANT_OBSERVATIONS] = encodeLiveVariantObservations(updated)
        }
    }

    override val vodDuplicateHandlingMode: Flow<VodDuplicateHandlingMode> = context.dataStore.data.map { preferences ->
        VodDuplicateHandlingMode.fromStorage(preferences[PreferencesKeys.VOD_DUPLICATE_HANDLING_MODE])
    }.distinctUntilChanged()

    override suspend fun setVodDuplicateHandlingMode(mode: VodDuplicateHandlingMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOD_DUPLICATE_HANDLING_MODE] = mode.storageValue
        }
    }

    override val vodVariantPreferenceMode: Flow<VodVariantPreferenceMode> = context.dataStore.data.map { preferences ->
        VodVariantPreferenceMode.fromStorage(preferences[PreferencesKeys.VOD_VARIANT_PREFERENCE_MODE])
    }.distinctUntilChanged()

    override suspend fun setVodVariantPreferenceMode(mode: VodVariantPreferenceMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOD_VARIANT_PREFERENCE_MODE] = mode.storageValue
        }
    }

    val vodVariantSelections: Flow<Map<String, Long>> = context.dataStore.data.map { preferences ->
        decodeVodVariantSelections(preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS])
    }.distinctUntilChanged()

    suspend fun setPreferredVodVariant(providerId: Long, logicalGroupId: String, rawItemId: Long) {
        if (providerId <= 0L || logicalGroupId.isBlank() || rawItemId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeVodVariantSelections(preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS]).toMutableMap()
            updated[vodVariantSelectionKey(providerId, logicalGroupId)] = rawItemId
            preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS] = encodeVodVariantSelections(updated)
        }
    }

    suspend fun clearPreferredVodVariant(providerId: Long, logicalGroupId: String) {
        if (providerId <= 0L || logicalGroupId.isBlank()) return
        context.dataStore.edit { preferences ->
            val updated = decodeVodVariantSelections(preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS]).toMutableMap()
            updated.remove(vodVariantSelectionKey(providerId, logicalGroupId))
            if (updated.isEmpty()) {
                preferences.remove(PreferencesKeys.VOD_VARIANT_SELECTIONS)
            } else {
                preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS] = encodeVodVariantSelections(updated)
            }
        }
    }

    suspend fun clearPreferredVodVariants(providerId: Long) {
        if (providerId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeVodVariantSelections(preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS])
                .filterKeys { !it.startsWith("$providerId|") }
            if (updated.isEmpty()) preferences.remove(PreferencesKeys.VOD_VARIANT_SELECTIONS)
            else preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS] = encodeVodVariantSelections(updated)
        }
    }

    override val vodVariantObservations: Flow<Map<Long, VodVariantObservation>> = context.dataStore.data.map { preferences ->
        decodeVodVariantObservations(preferences[PreferencesKeys.VOD_VARIANT_OBSERVATIONS])
    }.distinctUntilChanged()

    override suspend fun recordVodVariantObservation(rawItemId: Long, observation: VodVariantObservation) {
        if (rawItemId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeVodVariantObservations(preferences[PreferencesKeys.VOD_VARIANT_OBSERVATIONS]).toMutableMap()
            updated[rawItemId] = observation
            preferences[PreferencesKeys.VOD_VARIANT_OBSERVATIONS] = encodeVodVariantObservations(updated)
        }
    }

    override val movieFeaturedMode: Flow<String?> = context.dataStore.data.map {
        it[androidx.datastore.preferences.core.stringPreferencesKey("movie_featured_mode")]
    }.distinctUntilChanged()
    override val seriesFeaturedMode: Flow<String?> = context.dataStore.data.map {
        it[androidx.datastore.preferences.core.stringPreferencesKey("series_featured_mode")]
    }.distinctUntilChanged()
    override suspend fun setVodFeaturedMode(series: Boolean, mode: String) {
        context.dataStore.edit {
            it[androidx.datastore.preferences.core.stringPreferencesKey(
                if (series) "series_featured_mode" else "movie_featured_mode"
            )] = mode
        }
    }

    suspend fun clearVodFeaturedMode(series: Boolean) {
        context.dataStore.edit {
            it.remove(
                androidx.datastore.preferences.core.stringPreferencesKey(
                    if (series) "series_featured_mode" else "movie_featured_mode"
                )
            )
        }
    }

    override val vodViewMode: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.VOD_VIEW_MODE]
    }.distinctUntilChanged()

    override suspend fun setVodViewMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOD_VIEW_MODE] = mode
        }
    }

    suspend fun clearVodViewMode() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.VOD_VIEW_MODE)
        }
    }

    override val vodTypeBadgeAsIcon: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.VOD_TYPE_BADGE_AS_ICON] ?: false
    }.distinctUntilChanged()

    override suspend fun setVodTypeBadgeAsIcon(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOD_TYPE_BADGE_AS_ICON] = enabled
        }
    }

    override val vodInfiniteScroll: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.VOD_INFINITE_SCROLL] ?: true
    }.distinctUntilChanged()

    override suspend fun setVodInfiniteScroll(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOD_INFINITE_SCROLL] = enabled
        }
    }

    override val vodPortalSearch: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.VOD_PORTAL_SEARCH] ?: true
    }.distinctUntilChanged()

    override suspend fun setVodPortalSearch(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.VOD_PORTAL_SEARCH] = enabled
        }
    }

    override val showTraktTrendingMovies: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_TRAKT_TRENDING_MOVIES] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowTraktTrendingMovies(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_TRAKT_TRENDING_MOVIES] = enabled
        }
    }

    override val showTraktPopularMovies: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_TRAKT_POPULAR_MOVIES] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowTraktPopularMovies(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_TRAKT_POPULAR_MOVIES] = enabled
        }
    }

    override val showTraktTrendingSeries: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_TRAKT_TRENDING_SERIES] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowTraktTrendingSeries(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_TRAKT_TRENDING_SERIES] = enabled
        }
    }

    override val showTraktPopularSeries: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_TRAKT_POPULAR_SERIES] ?: true
    }.distinctUntilChanged()

    override suspend fun setShowTraktPopularSeries(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_TRAKT_POPULAR_SERIES] = enabled
        }
    }

    override val scrobblingEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.TRAKT_SCROBBLING_ENABLED] ?: true
    }.distinctUntilChanged()

    override val scrobblingAllowed: Flow<Boolean>
        get() = combine(scrobblingEnabled, isIncognitoMode) { enabled, incognito -> enabled && !incognito }
            .distinctUntilChanged()

    override suspend fun setScrobblingEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.TRAKT_SCROBBLING_ENABLED] = enabled
        }
    }

    override val historySyncEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.TRAKT_HISTORY_SYNC_ENABLED] ?: true
    }.distinctUntilChanged()

    override suspend fun setHistorySyncEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.TRAKT_HISTORY_SYNC_ENABLED] = enabled
        }
    }

    override val removeUnmarkedEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.TRAKT_REMOVE_UNMARKED_ENABLED] ?: false
    }.distinctUntilChanged()

    override suspend fun setRemoveUnmarkedEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.TRAKT_REMOVE_UNMARKED_ENABLED] = enabled
        }
    }

    /** Name of the account that synced last, for when Trakt cannot be asked who is signed in. */
    suspend fun getLastTraktAccount(): String? = context.dataStore.data.first()[PreferencesKeys.LAST_TRAKT_ACCOUNT]

    suspend fun setLastTraktAccount(account: String) {
        if (getLastTraktAccount() != account) {
            context.dataStore.edit { it[PreferencesKeys.LAST_TRAKT_ACCOUNT] = account }
        }
    }

    /** Titles unmarked by hand whose plays [account] still has on Trakt, as TraktPendingUnmark writes them. */
    suspend fun getTraktPendingUnmarks(account: String): Set<String>? =
        context.dataStore.data.first()[stringSetPreferencesKey("trakt_pending_unmarks_$account")]

    suspend fun updateTraktPendingUnmarks(account: String, add: Set<String>, remove: Set<String>) {
        context.dataStore.edit {
            val key = stringSetPreferencesKey("trakt_pending_unmarks_$account")
            it[key] = it[key].orEmpty() - remove + add
        }
    }

    /** When the user last cleared the watch history; Trakt and Stremio do not bring back what is older. */
    override suspend fun getHistoryClearedAtMs(): Long? =
        context.dataStore.data.first()[PreferencesKeys.HISTORY_CLEARED_AT]

    suspend fun setHistoryClearedAtMs(value: Long) {
        context.dataStore.edit { it[PreferencesKeys.HISTORY_CLEARED_AT] = value }
    }

    /**
     * Completions up to this time have already been compared with [account]'s Trakt history. One that is missing
     * there now was removed on Trakt, so it is not uploaded again.
     */
    suspend fun getTraktUploadMarkMs(account: String): Long? =
        context.dataStore.data.first()[longPreferencesKey("trakt_upload_mark_$account")]

    suspend fun setTraktUploadMarkMs(account: String, value: Long) {
        context.dataStore.edit { it[longPreferencesKey("trakt_upload_mark_$account")] = value }
    }

    /** Titles that Trakt did not know when this account uploaded them. */
    suspend fun getTraktUnknownUploads(account: String): Set<String>? =
        context.dataStore.data.first()[stringSetPreferencesKey("trakt_unknown_uploads_$account")]

    suspend fun setTraktUnknownUploads(account: String, value: Set<String>) {
        context.dataStore.edit { it[stringSetPreferencesKey("trakt_unknown_uploads_$account")] = value }
    }

    /**
     * Completions that could not be told to [account] yet because the title had no TMDB number. They
     * are still uploaded once it has one, although the upload mark has passed them.
     */
    suspend fun getTraktUnresolvedCompletions(account: String): Set<String>? =
        context.dataStore.data.first()[stringSetPreferencesKey("trakt_unresolved_$account")]

    suspend fun setTraktUnresolvedCompletions(account: String, values: Set<String>) {
        context.dataStore.edit { it[stringSetPreferencesKey("trakt_unresolved_$account")] = values }
    }

    override val enabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.WATCH_PROGRESS_SYNC_ENABLED] ?: true
    }.distinctUntilChanged()

    override suspend fun setEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.WATCH_PROGRESS_SYNC_ENABLED] = enabled
        }
    }

    override val lastSyncedAtMs: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.WATCH_PROGRESS_SYNC_LAST_AT]
    }.distinctUntilChanged()

    suspend fun setWatchProgressLastSyncedAtMs(value: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.WATCH_PROGRESS_SYNC_LAST_AT] = value
        }
    }

    override suspend fun setLastSyncedAtMs(value: Long) = setWatchProgressLastSyncedAtMs(value)

    override suspend fun deviceId(): String {
        context.dataStore.data.first()[PreferencesKeys.WATCH_PROGRESS_SYNC_DEVICE_ID]
            ?.takeIf { it.isNotBlank() }?.let { return it }
        var result = ""
        context.dataStore.edit { preferences ->
            result = preferences[PreferencesKeys.WATCH_PROGRESS_SYNC_DEVICE_ID]?.takeIf { it.isNotBlank() }
                ?: java.util.UUID.randomUUID().toString().also {
                    preferences[PreferencesKeys.WATCH_PROGRESS_SYNC_DEVICE_ID] = it
                }
        }
        return result
    }

    override suspend fun lastUploadHash(): String? =
        context.dataStore.data.first()[PreferencesKeys.WATCH_PROGRESS_SYNC_UPLOAD_HASH]

    override suspend fun setLastUploadHash(hash: String) {
        context.dataStore.edit { it[PreferencesKeys.WATCH_PROGRESS_SYNC_UPLOAD_HASH] = hash }
    }

    override suspend fun clockOffsetMs(): Long =
        context.dataStore.data.first()[PreferencesKeys.WATCH_PROGRESS_SYNC_CLOCK_OFFSET] ?: 0L

    override suspend fun setClockOffsetMs(value: Long) {
        context.dataStore.edit { it[PreferencesKeys.WATCH_PROGRESS_SYNC_CLOCK_OFFSET] = value }
    }

    override suspend fun appliedMarkers(): Map<String, String> {
        val raw = context.dataStore.data.first()[PreferencesKeys.WATCH_PROGRESS_SYNC_APPLIED_MARKERS]
            ?: return emptyMap()
        return try {
            kotlinx.serialization.json.Json.decodeFromString(progressMarkerSerializer, raw)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    override suspend fun setAppliedMarkers(markers: Map<String, String>) {
        val raw = kotlinx.serialization.json.Json.encodeToString(progressMarkerSerializer, markers)
        context.dataStore.edit { it[PreferencesKeys.WATCH_PROGRESS_SYNC_APPLIED_MARKERS] = raw }
    }

    private val progressMarkerSerializer = kotlinx.serialization.builtins.MapSerializer(
        kotlinx.serialization.serializer<String>(),
        kotlinx.serialization.serializer<String>()
    )

    val guideDensity: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.GUIDE_DENSITY]
    }.distinctUntilChanged()

    suspend fun setGuideDensity(density: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GUIDE_DENSITY] = density
        }
    }

    suspend fun clearGuideDensity() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.GUIDE_DENSITY)
        }
    }

    val guideChannelMode: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.GUIDE_CHANNEL_MODE]
    }.distinctUntilChanged()

    suspend fun setGuideChannelMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GUIDE_CHANNEL_MODE] = mode
        }
    }

    suspend fun clearGuideChannelMode() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.GUIDE_CHANNEL_MODE)
        }
    }

    override val guideDefaultCategoryId: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.GUIDE_DEFAULT_CATEGORY_ID]
    }.distinctUntilChanged()

    override suspend fun setGuideDefaultCategoryId(categoryId: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GUIDE_DEFAULT_CATEGORY_ID] = categoryId
        }
    }

    suspend fun clearGuideDefaultCategoryId() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.GUIDE_DEFAULT_CATEGORY_ID)
        }
    }

    val guideFavoritesOnly: Flow<Boolean> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.GUIDE_FAVORITES_ONLY] ?: 0) == 1
    }.distinctUntilChanged()

    val guideScheduledOnly: Flow<Boolean> = context.dataStore.data.map { preferences ->
        (preferences[PreferencesKeys.GUIDE_SCHEDULED_ONLY] ?: 0) == 1
    }.distinctUntilChanged()

    suspend fun setGuideFavoritesOnly(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GUIDE_FAVORITES_ONLY] = if (enabled) 1 else 0
        }
    }

    suspend fun setGuideScheduledOnly(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GUIDE_SCHEDULED_ONLY] = if (enabled) 1 else 0
        }
    }

    val guideAnchorTime: Flow<Long?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.GUIDE_ANCHOR_TIME]
    }.distinctUntilChanged()

    suspend fun setGuideAnchorTime(anchorTimeMs: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.GUIDE_ANCHOR_TIME] = anchorTimeMs
        }
    }

    suspend fun clearGuideAnchorTime() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.GUIDE_ANCHOR_TIME)
        }
    }

    private fun decodeEpgTimeShifts(raw: String?): Map<Long, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(",").mapNotNull { token ->
            val parts = token.split(":")
            if (parts.size != 2) return@mapNotNull null
            val id = parts[0].toLongOrNull() ?: return@mapNotNull null
            val minutes = parts[1].toIntOrNull() ?: return@mapNotNull null
            id to minutes
        }.toMap()
    }

    private fun encodeEpgTimeShifts(map: Map<Long, Int>): String =
        map.entries
            .filter { it.value != 0 }
            .joinToString(",") { "${it.key}:${it.value}" }

    override val epgTimeShiftsByProvider: Flow<Map<Long, Int>> = context.dataStore.data.map { prefs ->
        decodeEpgTimeShifts(prefs[PreferencesKeys.EPG_TIME_SHIFT_BY_PROVIDER])
    }.distinctUntilChanged()

    fun epgTimeShiftMinutes(providerId: Long): Flow<Int> =
        epgTimeShiftsByProvider.map { it[providerId] ?: 0 }.distinctUntilChanged()

    suspend fun getEpgTimeShiftMinutes(providerId: Long): Int =
        epgTimeShiftsByProvider.first()[providerId] ?: 0

    override suspend fun setEpgTimeShiftMinutes(providerId: Long, minutes: Int) {
        context.dataStore.edit { prefs ->
            val current = decodeEpgTimeShifts(prefs[PreferencesKeys.EPG_TIME_SHIFT_BY_PROVIDER]).toMutableMap()
            if (minutes == 0) current.remove(providerId) else current[providerId] = minutes
            val encoded = encodeEpgTimeShifts(current)
            if (encoded.isEmpty()) {
                prefs.remove(PreferencesKeys.EPG_TIME_SHIFT_BY_PROVIDER)
            } else {
                prefs[PreferencesKeys.EPG_TIME_SHIFT_BY_PROVIDER] = encoded
            }
        }
    }

    private fun decodeEpgTimezones(raw: String?): Map<Long, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(",").mapNotNull { token ->
            val separator = token.indexOf(':')
            if (separator <= 0) return@mapNotNull null
            val id = token.substring(0, separator).toLongOrNull() ?: return@mapNotNull null
            val zone = token.substring(separator + 1).trim()
            if (zone.isEmpty()) null else id to zone
        }.toMap()
    }

    private fun encodeEpgTimezones(map: Map<Long, String>): String =
        map.entries.joinToString(",") { "${it.key}:${it.value}" }

    override val epgTimezonesByProvider: Flow<Map<Long, String>> = context.dataStore.data.map { prefs ->
        decodeEpgTimezones(prefs[PreferencesKeys.EPG_TIMEZONE_BY_PROVIDER])
    }.distinctUntilChanged()

    fun epgTimezoneId(providerId: Long): Flow<String?> =
        epgTimezonesByProvider.map { it[providerId] }.distinctUntilChanged()

    suspend fun getEpgTimezoneId(providerId: Long): String? =
        epgTimezonesByProvider.first()[providerId]

    override suspend fun setEpgTimezoneId(providerId: Long, zoneId: String?) {
        val normalized = zoneId?.trim()?.takeIf { it.isNotEmpty() && ':' !in it && ',' !in it }
        context.dataStore.edit { prefs ->
            val current = decodeEpgTimezones(prefs[PreferencesKeys.EPG_TIMEZONE_BY_PROVIDER]).toMutableMap()
            if (normalized == null) current.remove(providerId) else current[providerId] = normalized
            val encoded = encodeEpgTimezones(current)
            if (encoded.isEmpty()) {
                prefs.remove(PreferencesKeys.EPG_TIMEZONE_BY_PROVIDER)
            } else {
                prefs[PreferencesKeys.EPG_TIMEZONE_BY_PROVIDER] = encoded
            }
        }
    }

    val promotedLiveGroupIds: Flow<Set<Long>> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PROMOTED_LIVE_GROUP_IDS]
            ?.split(",")
            ?.mapNotNull { token -> token.toLongOrNull() }
            ?.toSet()
            .orEmpty()
    }.distinctUntilChanged()

    suspend fun setPromotedLiveGroupIds(groupIds: Set<Long>) {
        context.dataStore.edit { preferences ->
            if (groupIds.isEmpty()) {
                preferences.remove(PreferencesKeys.PROMOTED_LIVE_GROUP_IDS)
            } else {
                preferences[PreferencesKeys.PROMOTED_LIVE_GROUP_IDS] = groupIds.sorted().joinToString(",")
            }
        }
    }

    override fun getHiddenCategoryIds(providerId: Long, type: ContentType): Flow<Set<Long>> {
        val key = stringPreferencesKey(hiddenCategoriesKey(providerId, type))
        return context.dataStore.data.map { preferences ->
            preferences[key]
                ?.split(',')
                ?.mapNotNull { token -> token.toLongOrNull() }
                ?.toSet()
                .orEmpty()
        }.distinctUntilChanged()
    }

    override suspend fun setCategoryHidden(
        providerId: Long,
        type: ContentType,
        categoryId: Long,
        hidden: Boolean
    ) {
        val key = stringPreferencesKey(hiddenCategoriesKey(providerId, type))
        context.dataStore.edit { preferences ->
            val current = preferences[key]
                ?.split(',')
                ?.mapNotNull { token -> token.toLongOrNull() }
                ?.toMutableSet()
                ?: mutableSetOf()
            if (hidden) {
                current += categoryId
            } else {
                current -= categoryId
            }
            if (current.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = current.sorted().joinToString(",")
            }
        }
    }

    override suspend fun setHiddenCategoryIds(
        providerId: Long,
        type: ContentType,
        categoryIds: Set<Long>
    ) {
        val key = stringPreferencesKey(hiddenCategoriesKey(providerId, type))
        context.dataStore.edit { preferences ->
            if (categoryIds.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = categoryIds.sorted().joinToString(",")
            }
        }
    }

    override val protectedRecordingIds: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PROTECTED_RECORDING_IDS].orEmpty()
    }.distinctUntilChanged()

    override val protectedDownloadIds: Flow<Set<String>> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PROTECTED_DOWNLOAD_IDS].orEmpty()
    }.distinctUntilChanged()

    suspend fun addProtectedRecordingIds(ids: Set<String>) = addToSet(PreferencesKeys.PROTECTED_RECORDING_IDS, ids)

    suspend fun removeProtectedRecordingId(id: String) = removeFromSet(PreferencesKeys.PROTECTED_RECORDING_IDS, id)

    suspend fun addProtectedDownloadIds(ids: Set<String>) = addToSet(PreferencesKeys.PROTECTED_DOWNLOAD_IDS, ids)

    suspend fun removeProtectedDownloadId(id: String) = removeFromSet(PreferencesKeys.PROTECTED_DOWNLOAD_IDS, id)

    private suspend fun addToSet(key: Preferences.Key<Set<String>>, values: Set<String>) {
        if (values.isEmpty()) return
        context.dataStore.edit { preferences -> preferences[key] = preferences[key].orEmpty() + values }
    }

    private suspend fun removeFromSet(key: Preferences.Key<Set<String>>, value: String) {
        context.dataStore.edit { preferences ->
            val current = preferences[key] ?: return@edit
            if (value in current) preferences[key] = current - value
        }
    }

    /** Series categories the user unlocked although the film category of the same name is locked. */
    fun getUnlockedSeriesCategoryIds(providerId: Long): Flow<Set<Long>> {
        val key = stringPreferencesKey(unlockedSeriesCategoriesKey(providerId))
        return context.dataStore.data.map { preferences ->
            preferences[key]?.split(',')?.mapNotNull { it.toLongOrNull() }?.toSet().orEmpty()
        }.distinctUntilChanged()
    }

    suspend fun addUnlockedSeriesCategoryId(providerId: Long, categoryId: Long) {
        addIds(stringPreferencesKey(unlockedSeriesCategoriesKey(providerId)), setOf(categoryId))
    }

    suspend fun removeUnlockedSeriesCategoryIds(providerId: Long, categoryIds: Set<Long>) {
        val key = stringPreferencesKey(unlockedSeriesCategoriesKey(providerId))
        context.dataStore.edit { preferences ->
            val current = preferences[key]?.split(',')?.mapNotNull { it.toLongOrNull() } ?: return@edit
            val left = current.toSet() - categoryIds
            if (left.isEmpty()) preferences.remove(key) else preferences[key] = left.sorted().joinToString(",")
        }
    }

    fun getHiddenChannelIds(providerId: Long): Flow<Set<Long>> {
        val key = stringPreferencesKey(hiddenChannelsKey(providerId))
        return context.dataStore.data.map { preferences ->
            preferences[key]
                ?.split(',')
                ?.mapNotNull { token -> token.toLongOrNull() }
                ?.toSet()
                .orEmpty()
        }.distinctUntilChanged()
    }

    suspend fun setChannelHidden(
        providerId: Long,
        channelId: Long,
        hidden: Boolean
    ) {
        val key = stringPreferencesKey(hiddenChannelsKey(providerId))
        context.dataStore.edit { preferences ->
            val current = preferences[key]
                ?.split(',')
                ?.mapNotNull { token -> token.toLongOrNull() }
                ?.toMutableSet()
                ?: mutableSetOf()
            if (hidden) {
                current += channelId
            } else {
                current -= channelId
            }
            if (current.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = current.sorted().joinToString(",")
            }
        }
    }

    suspend fun setHiddenChannelIds(
        providerId: Long,
        channelIds: Set<Long>
    ) {
        val key = stringPreferencesKey(hiddenChannelsKey(providerId))
        context.dataStore.edit { preferences ->
            if (channelIds.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = channelIds.sorted().joinToString(",")
            }
        }
    }

    /** Adds to the hidden channels in one edit; what is already hidden stays hidden. */
    suspend fun addHiddenChannelIds(providerId: Long, channelIds: Set<Long>) {
        addIds(stringPreferencesKey(hiddenChannelsKey(providerId)), channelIds)
    }

    /** Adds to the hidden categories in one edit; what is already hidden stays hidden. */
    suspend fun addHiddenCategoryIds(providerId: Long, type: ContentType, categoryIds: Set<Long>) {
        addIds(stringPreferencesKey(hiddenCategoriesKey(providerId, type)), categoryIds)
    }

    private suspend fun addIds(key: Preferences.Key<String>, ids: Set<Long>) {
        if (ids.isEmpty()) return
        context.dataStore.edit { preferences ->
            val current = preferences[key]?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()
            preferences[key] = (current.toSet() + ids).sorted().joinToString(",")
        }
    }

    suspend fun getSportsEventChannelPicks(
        eventIds: Set<String>,
        nowMillis: Long = System.currentTimeMillis(),
    ): Map<String, SportsEventChannelPick> {
        if (eventIds.isEmpty()) return emptyMap()
        val eventIdByKeyName = eventIds.associateBy(::sportsEventChannelPickKeyName)
        val values = context.dataStore.data.first()
        val picks = linkedMapOf<String, SportsEventChannelPick>()
        val keysToRemove = mutableSetOf<String>()
        values.asMap().forEach { (key, value) ->
            if (!key.name.startsWith(SPORTS_EVENT_CHANNEL_PICK_PREFIX)) return@forEach
            val encoded = value as? String
            val pick = encoded?.split('|')?.takeIf { it.size == 3 }?.let { parts ->
                val providerId = parts[0].toLongOrNull()
                val channelId = parts[1].toLongOrNull()
                val expiresAtMillis = parts[2].toLongOrNull()
                if (providerId != null && channelId != null && expiresAtMillis != null) {
                    SportsEventChannelPick(providerId, channelId, expiresAtMillis)
                } else {
                    null
                }
            }
            if (pick == null || pick.expiresAtMillis <= nowMillis) {
                keysToRemove += key.name
                return@forEach
            }
            eventIdByKeyName[key.name]?.let { eventId -> picks[eventId] = pick }
        }
        if (keysToRemove.isNotEmpty()) {
            context.dataStore.edit { preferences ->
                keysToRemove.forEach { keyName ->
                    preferences.remove(stringPreferencesKey(keyName))
                }
            }
        }
        return picks
    }

    suspend fun saveSportsEventChannelPick(
        eventId: String,
        providerId: Long,
        channelId: Long,
        expiresAtMillis: Long,
    ) {
        require(eventId.isNotBlank())
        require(providerId > 0L)
        require(channelId > 0L)
        require(expiresAtMillis > 0L)
        context.dataStore.edit { preferences ->
            preferences[stringPreferencesKey(sportsEventChannelPickKeyName(eventId))] =
                "$providerId|$channelId|$expiresAtMillis"
        }
    }

    suspend fun forgetSportsEventChannelPick(eventId: String) {
        if (eventId.isBlank()) return
        context.dataStore.edit { preferences ->
            preferences.remove(stringPreferencesKey(sportsEventChannelPickKeyName(eventId)))
        }
    }

    fun getPinnedCategoryIds(providerId: Long, type: ContentType): Flow<Set<Long>> {
        val key = stringPreferencesKey(pinnedCategoriesKey(providerId, type))
        return context.dataStore.data.map { preferences ->
            preferences[key]
                ?.split(',')
                ?.mapNotNull { token -> token.toLongOrNull() }
                ?.toSet()
                .orEmpty()
        }.distinctUntilChanged()
    }

    suspend fun setCategoryPinned(
        providerId: Long,
        type: ContentType,
        categoryId: Long,
        pinned: Boolean
    ) {
        val key = stringPreferencesKey(pinnedCategoriesKey(providerId, type))
        context.dataStore.edit { preferences ->
            val current = preferences[key]
                ?.split(',')
                ?.mapNotNull { token -> token.toLongOrNull() }
                ?.toMutableSet()
                ?: mutableSetOf()
            if (type == ContentType.LIVE && (categoryId in current) != pinned) LiveCategoryOrderStore.bumpRevision(preferences, providerId)
            if (pinned) {
                current += categoryId
            } else {
                current -= categoryId
            }
            if (current.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = current.sorted().joinToString(",")
            }
        }
    }

    suspend fun replacePreferredVodVariants(
        providerId: Long,
        selections: Map<String, Long>
    ) {
        if (providerId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeVodVariantSelections(preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS])
                .toMutableMap()
            val providerPrefix = "$providerId|"
            updated.keys.removeAll { it.startsWith(providerPrefix) }
            selections.forEach { (logicalGroupId, rawItemId) ->
                if (logicalGroupId.isNotBlank() && rawItemId > 0L) {
                    updated[vodVariantSelectionKey(providerId, logicalGroupId)] = rawItemId
                }
            }
            if (updated.isEmpty()) {
                preferences.remove(PreferencesKeys.VOD_VARIANT_SELECTIONS)
            } else {
                preferences[PreferencesKeys.VOD_VARIANT_SELECTIONS] = encodeVodVariantSelections(updated)
            }
        }
    }

    suspend fun replacePreferredLiveVariants(
        providerId: Long,
        selections: Map<String, Long>
    ) {
        if (providerId <= 0L) return
        context.dataStore.edit { preferences ->
            val updated = decodeLiveVariantSelections(preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS])
                .toMutableMap()
            val providerPrefix = "$providerId|"
            updated.keys.removeAll { it.startsWith(providerPrefix) }
            selections.forEach { (logicalGroupId, rawChannelId) ->
                if (logicalGroupId.isNotBlank() && rawChannelId > 0L) {
                    updated[liveVariantSelectionKey(providerId, logicalGroupId)] = rawChannelId
                }
            }
            if (updated.isEmpty()) {
                preferences.remove(PreferencesKeys.LIVE_VARIANT_SELECTIONS)
            } else {
                preferences[PreferencesKeys.LIVE_VARIANT_SELECTIONS] = encodeLiveVariantSelections(updated)
            }
        }
    }

    suspend fun setPinnedCategoryIds(
        providerId: Long,
        type: ContentType,
        categoryIds: Set<Long>
    ) {
        val key = stringPreferencesKey(pinnedCategoriesKey(providerId, type))
        context.dataStore.edit { preferences ->
            if (type == ContentType.LIVE) LiveCategoryOrderStore.bumpRevision(preferences, providerId)
            if (categoryIds.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = categoryIds.sorted().joinToString(",")
            }
        }
    }

    private val liveCategoryOrderStore by lazy { LiveCategoryOrderStore(preferencesDataStore) }

    internal suspend fun prepareDuplicateCombinedIdentityMigration(oldIdentity: String, profileId: Long): String =
        liveCategoryOrderStore.prepareDuplicateCombinedIdentityMigration(oldIdentity, profileId)

    internal suspend fun prepareCombinedIdentityMigration(oldIdentity: String): String =
        liveCategoryOrderStore.prepareCombinedIdentityMigration(oldIdentity)

    override val defaultLiveChannelOrder: Flow<com.streamvault.domain.model.LiveChannelOrderMode> =
        preferencesDataStore.data.map { values ->
            val mode = runCatching { com.streamvault.domain.model.LiveChannelOrderMode.valueOf(
                values[stringPreferencesKey("default_live_channel_order")] ?: "PROVIDER") }.getOrNull()
            mode?.takeIf { it in com.streamvault.domain.policy.liveChannelPresetModes }
                ?: com.streamvault.domain.model.LiveChannelOrderMode.PROVIDER
        }.distinctUntilChanged()

    override suspend fun setDefaultLiveChannelOrder(mode: com.streamvault.domain.model.LiveChannelOrderMode) {
        require(mode in com.streamvault.domain.policy.liveChannelPresetModes)
        preferencesDataStore.edit { it[stringPreferencesKey("default_live_channel_order")] = mode.name }
    }

    override fun getLiveCategoryOrder(providerId: Long) = liveCategoryOrderStore.observe(providerId)

    override suspend fun saveLiveCategoryOrder(providerId: Long, expectedRevision: Long, order: com.streamvault.domain.model.LiveCategoryOrder) =
        liveCategoryOrderStore.save(providerId, expectedRevision, order)

    override suspend fun saveLiveCategoryOrderWithPins(providerId: Long, expectedRevision: Long, order: com.streamvault.domain.model.LiveCategoryOrder) =
        liveCategoryOrderStore.save(providerId, expectedRevision, order, includePins = true)

    override fun getCombinedLiveCategoryOrder(profileIdentity: String) = liveCategoryOrderStore.observeCombined(profileIdentity)

    override suspend fun saveCombinedLiveCategoryOrder(
        profileIdentity: String,
        expectedRevision: Long,
        order: com.streamvault.domain.model.LiveCategoryOrder
    ) = liveCategoryOrderStore.saveCombined(profileIdentity, expectedRevision, order)

    override fun getCategorySortMode(providerId: Long, type: ContentType): Flow<CategorySortMode> {
        val key = stringPreferencesKey(categorySortModeKey(providerId, type))
        return context.dataStore.data.map { preferences ->
            preferences[key]
                ?.let { saved -> CategorySortMode.entries.firstOrNull { it.name == saved } }
                ?: CategorySortMode.DEFAULT
        }.distinctUntilChanged()
    }

    override suspend fun setCategorySortMode(providerId: Long, type: ContentType, mode: CategorySortMode) {
        val key = stringPreferencesKey(categorySortModeKey(providerId, type))
        context.dataStore.edit { preferences ->
            if (type == ContentType.LIVE && preferences[key] != mode.name) LiveCategoryOrderStore.bumpRevision(preferences, providerId)
            preferences[key] = mode.name
        }
    }

    override fun getMultiViewPreset(presetIndex: Int): Flow<List<Long>> {
        val key = when (presetIndex) {
            0 -> PreferencesKeys.MULTIVIEW_PRESET_1
            1 -> PreferencesKeys.MULTIVIEW_PRESET_2
            else -> PreferencesKeys.MULTIVIEW_PRESET_3
        }
        return context.dataStore.data.map { preferences ->
            preferences[key]
                ?.split(",")
                ?.mapNotNull { token -> token.toLongOrNull() }
                .orEmpty()
        }.distinctUntilChanged()
    }

    /** Replaces all three multi-view presets in one DataStore edit. */
    suspend fun replaceMultiViewPresets(presets: List<List<Long>>) {
        val keys = listOf(
            PreferencesKeys.MULTIVIEW_PRESET_1,
            PreferencesKeys.MULTIVIEW_PRESET_2,
            PreferencesKeys.MULTIVIEW_PRESET_3
        )
        context.dataStore.edit { preferences ->
            keys.forEachIndexed { index, key ->
                val channelIds = presets.getOrNull(index).orEmpty()
                if (channelIds.isEmpty()) preferences.remove(key) else preferences[key] = channelIds.joinToString(",")
            }
        }
    }

    override suspend fun setMultiViewPreset(presetIndex: Int, channelIds: List<Long>) {
        val key = when (presetIndex) {
            0 -> PreferencesKeys.MULTIVIEW_PRESET_1
            1 -> PreferencesKeys.MULTIVIEW_PRESET_2
            else -> PreferencesKeys.MULTIVIEW_PRESET_3
        }
        context.dataStore.edit { preferences ->
            if (channelIds.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = channelIds.joinToString(",")
            }
        }
    }

    override val multiViewPerformanceMode: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.MULTIVIEW_PERFORMANCE_MODE]
    }.distinctUntilChanged()

    override suspend fun setMultiViewPerformanceMode(mode: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MULTIVIEW_PERFORMANCE_MODE] = mode
        }
    }

    suspend fun clearMultiViewPerformanceMode() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.MULTIVIEW_PERFORMANCE_MODE)
        }
    }

    override val multiViewCenterTwoSlotLayout: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.MULTIVIEW_CENTER_TWO_SLOT_LAYOUT] ?: false
    }.distinctUntilChanged()

    override suspend fun setMultiViewCenterTwoSlotLayout(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MULTIVIEW_CENTER_TWO_SLOT_LAYOUT] = enabled
        }
    }

    override val multiViewRespectProviderConnectionLimit: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.MULTIVIEW_RESPECT_PROVIDER_CONNECTION_LIMIT] ?: true
    }.distinctUntilChanged()

    override suspend fun setMultiViewRespectProviderConnectionLimit(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MULTIVIEW_RESPECT_PROVIDER_CONNECTION_LIMIT] = enabled
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getAspectRatioForChannel(channelId: Long): Flow<String?> {
        return channelPreferenceDao.observeAspectRatio(channelId).flatMapLatest { persistedRatio ->
            if (persistedRatio != null) {
                flowOf(persistedRatio)
            } else {
                val legacyKey = stringPreferencesKey("aspect_ratio_$channelId")
                context.dataStore.data.map { preferences ->
                    preferences[legacyKey]
                }.distinctUntilChanged()
            }
        }
    }

    override suspend fun setAspectRatioForChannel(channelId: Long, ratio: String) {
        channelPreferenceDao.setAspectRatio(channelId, ratio)
        val key = stringPreferencesKey("aspect_ratio_$channelId")
        context.dataStore.edit { preferences ->
            preferences.remove(key)
        }
    }

    override fun observeAudioVideoOffsetForChannel(channelId: Long): Flow<Int?> =
        channelPreferenceDao.observeAudioVideoOffset(channelId)
            .map { offset -> offset?.coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS) }

    override suspend fun setAudioVideoOffsetForChannel(channelId: Long, offsetMs: Int) {
        channelPreferenceDao.setAudioVideoOffset(
            channelId = channelId,
            offsetMs = offsetMs.coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS)
        )
    }

    override suspend fun clearAudioVideoOffsetForChannel(channelId: Long) {
        channelPreferenceDao.setAudioVideoOffset(channelId = channelId, offsetMs = null)
    }

    /**
     * The "last visited categories" part of clearing watch history. Channel settings, the default category and
     * recent searches are choices the dialog does not name, so they stay.
     */
    override suspend fun clearAllRecentData() {
        context.dataStore.edit { preferences ->
            val keysToRemove = preferences.asMap().keys.filter { key ->
                key.name.startsWith("last_live_category_id_")
            }
            keysToRemove.forEach { key ->
                preferences.remove(key)
            }
        }
    }

    /** Removes every setting of one provider, for when it is deleted. A new key per provider belongs here. */
    suspend fun clearProviderPreferences(providerId: Long) {
        if (providerId <= 0L) return
        val names = setOf(
            "automatic_sync_provider_$providerId",
            "automatic_sync_status_$providerId",
            "catalog_sync_engine_$providerId",
            "catalog_sync_upgrade_started_$providerId",
            "guide_empty_keys_v1_$providerId",
            "last_live_category_id_$providerId",
            "last_split_catalog_type_$providerId",
            hiddenChannelsKey(providerId),
            unlockedSeriesCategoriesKey(providerId),
            xtreamTextImportAppliedGenerationKey(providerId)
        )
        val prefixes = listOf(
            "hidden_categories_${providerId}_",
            "pinned_categories_${providerId}_",
            "category_sort_${providerId}_",
            "liveCategoryOrder_${providerId}_"
        )
        context.dataStore.edit { preferences ->
            preferences.asMap().entries
                .filter { (key, value) ->
                    key.name in names || prefixes.any(key.name::startsWith) ||
                        // A sports channel pick is stored per event, with the provider in the value.
                        (key.name.startsWith(SPORTS_EVENT_CHANNEL_PICK_PREFIX) &&
                            (value as? String)?.startsWith("$providerId|") == true)
                }
                .map { it.key }
                .forEach { preferences.remove(it) }
        }
        clearVodTrackPreferencesForProvider(providerId)
        clearPreferredLiveVariants(providerId)
        clearPreferredVodVariants(providerId)
        setEpgTimeShiftMinutes(providerId, 0)
        setEpgTimezoneId(providerId, null)
    }

    private fun hashPin(pin: String, salt: ByteArray): String {
        return java.util.Base64.getEncoder().encodeToString(pbkdf2Sha256(pin, salt, PIN_HASH_ITERATIONS))
    }

    private fun newSaltedHash(secret: String): Pair<String, String> {
        val salt = ByteArray(PIN_SALT_BYTES).also { secureRandom.nextBytes(it) }
        return hashPin(secret, salt) to java.util.Base64.getEncoder().encodeToString(salt)
    }

    private fun newRecoveryCode(): String =
        (1..RECOVERY_CODE_LENGTH).joinToString("") { secureRandom.nextInt(10).toString() }

    /** The code as ASCII digits, without the spaces or dashes used to group it; null if it is not a code. */
    private fun normalizedRecoveryCode(input: String): String? {
        val digits = StringBuilder()
        for (char in input) {
            if (char.isWhitespace() || char == '-') continue
            val value = Character.digit(char, 10)
            if (value < 0) return null
            digits.append(value)
        }
        return digits.toString().takeIf { it.length == RECOVERY_CODE_LENGTH }
    }

    private fun hasStoredRecoveryCode(preferences: Preferences): Boolean =
        hasStoredParentalPin(preferences) &&
            !preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_HASH].isNullOrBlank() &&
            !preferences[PreferencesKeys.PARENTAL_RECOVERY_CODE_SALT].isNullOrBlank()

    private fun removeRecoveryCode(preferences: MutablePreferences) {
        preferences.remove(PreferencesKeys.PARENTAL_RECOVERY_CODE_HASH)
        preferences.remove(PreferencesKeys.PARENTAL_RECOVERY_CODE_SALT)
    }

    private fun hiddenCategoriesKey(providerId: Long, type: ContentType): String =
        "hidden_categories_${providerId}_${type.name}"

    private fun unlockedSeriesCategoriesKey(providerId: Long): String =
        "unlocked_series_categories_${providerId}"

    private fun hiddenChannelsKey(providerId: Long): String =
        "hidden_channels_${providerId}"

    private fun pinnedCategoriesKey(providerId: Long, type: ContentType): String =
        "pinned_categories_${providerId}_${type.name}"

    private fun remoteShortcutKey(profile: RemoteShortcutProfile, button: RemoteColorButton): String =
        "remote_shortcut_${profile.storageValue}_${button.storageValue}"

    private fun liveVariantSelectionKey(providerId: Long, logicalGroupId: String): String =
        "${providerId}|${logicalGroupId.trim()}"

    private fun vodVariantSelectionKey(providerId: Long, logicalGroupId: String): String =
        "${providerId}|${logicalGroupId.trim()}"

    private fun encodeLiveVariantSelections(values: Map<String, Long>): String =
        values.entries
            .sortedBy { it.key }
            .joinToString("\n") { (key, rawChannelId) -> "$key=$rawChannelId" }

    private fun encodeAppTopLevelDestinations(destinations: List<AppTopLevelDestination>): String =
        AppTopLevelDestination.normalizeForStorage(destinations)
            .joinToString(",") { it.storageValue }

    private fun decodeAppTopLevelDestinations(encoded: String?): List<AppTopLevelDestination> {
        val decoded = encoded
            .orEmpty()
            .split(',')
            .asSequence()
            .mapNotNull { token -> AppTopLevelDestination.fromStorage(token.trim()) }
            .toList()
        return if (decoded.isEmpty()) {
            AppTopLevelDestination.defaultOrder
        } else {
            AppTopLevelDestination.normalizeForStorage(decoded)
        }
    }

    private fun encodeAppHomeDashboardShelves(shelves: List<AppHomeDashboardShelf>): String =
        AppHomeDashboardShelf.normalizeForStorage(shelves)
            .joinToString(",") { it.storageValue }

    private fun decodeAppHomeDashboardShelves(encoded: String?): List<AppHomeDashboardShelf> {
        if (encoded == null) {
            return AppHomeDashboardShelf.defaultOrder
        }
        if (encoded.isBlank()) {
            return emptyList()
        }
        val decoded = encoded
            .split(',')
            .asSequence()
            .mapNotNull { token -> AppHomeDashboardShelf.fromStorage(token.trim()) }
            .toList()
        return if (decoded.isEmpty()) {
            AppHomeDashboardShelf.defaultOrder
        } else {
            AppHomeDashboardShelf.normalizeForStorage(decoded)
        }
    }

    private fun decodeLiveVariantSelections(encoded: String?): Map<String, Long> =
        encoded
            .orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = line.substring(0, separator).trim()
                val rawChannelId = line.substring(separator + 1).trim().toLongOrNull() ?: return@mapNotNull null
                key.takeIf { it.isNotBlank() }?.let { it to rawChannelId }
            }
            .toMap()

    private fun encodeLiveVariantObservations(values: Map<Long, LiveChannelObservedQuality>): String =
        values.entries
            .sortedByDescending { it.value.lastSuccessfulAt }
            .take(500)
            .joinToString("\n") { (rawChannelId, observation) ->
                listOf(
                    rawChannelId,
                    observation.lastObservedWidth,
                    observation.lastObservedHeight,
                    observation.lastObservedBitrate,
                    observation.lastObservedFrameRate,
                    observation.successCount,
                    observation.lastSuccessfulAt
                ).joinToString("|")
            }

    private fun decodeLiveVariantObservations(encoded: String?): Map<Long, LiveChannelObservedQuality> =
        encoded
            .orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size != 7) return@mapNotNull null
                val rawChannelId = parts[0].toLongOrNull() ?: return@mapNotNull null
                rawChannelId to LiveChannelObservedQuality(
                    lastObservedWidth = parts[1].toIntOrNull() ?: 0,
                    lastObservedHeight = parts[2].toIntOrNull() ?: 0,
                    lastObservedBitrate = parts[3].toIntOrNull() ?: 0,
                    lastObservedFrameRate = parts[4].toFloatOrNull() ?: 0f,
                    successCount = parts[5].toIntOrNull() ?: 0,
                    lastSuccessfulAt = parts[6].toLongOrNull() ?: 0L
                )
            }
            .toMap()

    private fun encodeVodVariantSelections(values: Map<String, Long>): String =
        values.entries
            .sortedBy { it.key }
            .joinToString("\n") { (key, rawItemId) -> "$key=$rawItemId" }

    private fun decodeVodVariantSelections(encoded: String?): Map<String, Long> =
        encoded
            .orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = line.substring(0, separator).trim()
                val rawItemId = line.substring(separator + 1).trim().toLongOrNull() ?: return@mapNotNull null
                key.takeIf { it.isNotBlank() }?.let { it to rawItemId }
            }
            .toMap()

    private fun encodeVodVariantObservations(values: Map<Long, VodVariantObservation>): String =
        values.entries
            .sortedByDescending { maxOf(it.value.lastSuccessfulAt, it.value.lastFailedAt) }
            .take(500)
            .joinToString("\n") { (rawItemId, observation) ->
                listOf(
                    rawItemId,
                    observation.successCount,
                    observation.failureCount,
                    observation.lastSuccessfulAt,
                    observation.lastFailedAt
                ).joinToString("|")
            }

    private fun decodeVodVariantObservations(encoded: String?): Map<Long, VodVariantObservation> =
        encoded
            .orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size != 5) return@mapNotNull null
                val rawItemId = parts[0].toLongOrNull() ?: return@mapNotNull null
                rawItemId to VodVariantObservation(
                    successCount = parts[1].toIntOrNull() ?: 0,
                    failureCount = parts[2].toIntOrNull() ?: 0,
                    lastSuccessfulAt = parts[3].toLongOrNull() ?: 0L,
                    lastFailedAt = parts[4].toLongOrNull() ?: 0L
                )
            }
            .toMap()

    private suspend fun clearLegacyRecentSearchQueries() {
        context.dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.RECENT_SEARCH_QUERIES)
        }
    }

    private fun searchHistoryProviderKey(providerId: Long?): Long = providerId ?: 0L


    private fun List<String>.normalizeLiveTvCategoryFilters(): List<String> {
        val seen = linkedSetOf<String>()
        val normalized = mutableListOf<String>()
        forEach { filter ->
            val trimmed = filter.trim()
            if (trimmed.isBlank()) return@forEach
            if (seen.add(trimmed.lowercase())) {
                normalized += trimmed
            }
        }
        return normalized
    }
    private fun categorySortModeKey(providerId: Long, type: ContentType): String =
        "category_sort_${providerId}_${type.name}"

    override fun parentalPinLockoutRemainingMs(): Long {
        if (!isPinLockedOut()) return 0L
        return readPinLockoutRecord()?.let(::pinLockoutRemaining) ?: 0L
    }

    private fun currentBootCount(): Int = runCatching {
        android.provider.Settings.Global.getInt(
            context.contentResolver,
            "boot_count",
            PinLockoutRecord.UNKNOWN_BOOT_COUNT
        )
    }.getOrDefault(PinLockoutRecord.UNKNOWN_BOOT_COUNT)

    private fun readPinLockoutRecord(): PinLockoutRecord? {
        val startElapsed = parentalSessionPreferences.getLong(ParentalSessionKeys.PIN_LOCKOUT_START_ELAPSED_MS, -1L)
        val startWall = parentalSessionPreferences.getLong(ParentalSessionKeys.PIN_LOCKOUT_START_WALL_MS, 0L)
        if (startElapsed >= 0L && startWall > 0L) {
            return PinLockoutRecord(
                startWallMs = startWall,
                startElapsedMs = startElapsed,
                bootCount = parentalSessionPreferences.getInt(
                    ParentalSessionKeys.PIN_LOCKOUT_BOOT_COUNT,
                    PinLockoutRecord.UNKNOWN_BOOT_COUNT
                ),
                durationMs = PIN_LOCKOUT_DURATION_MS
            )
        }
        // Lockout written by an older version: wall-clock end time only. Treat as another boot.
        val legacyUntil = parentalSessionPreferences.getLong(ParentalSessionKeys.PIN_LOCKOUT_UNTIL_MS, 0L)
        if (legacyUntil <= 0L) return null
        return PinLockoutRecord(
            startWallMs = legacyUntil - PIN_LOCKOUT_DURATION_MS,
            startElapsedMs = Long.MAX_VALUE,
            bootCount = PinLockoutRecord.UNKNOWN_BOOT_COUNT,
            durationMs = PIN_LOCKOUT_DURATION_MS
        )
    }

    private fun pinLockoutRemaining(record: PinLockoutRecord): Long = PinLockoutPolicy.remainingMs(
        record = record,
        nowWallMs = System.currentTimeMillis(),
        nowElapsedMs = android.os.SystemClock.elapsedRealtime(),
        currentBootCount = currentBootCount()
    )

    private fun clearPinLockout(editor: SharedPreferences.Editor) {
        editor.remove(ParentalSessionKeys.PIN_LOCKOUT_UNTIL_MS)
            .remove(ParentalSessionKeys.PIN_LOCKOUT_START_WALL_MS)
            .remove(ParentalSessionKeys.PIN_LOCKOUT_START_ELAPSED_MS)
            .remove(ParentalSessionKeys.PIN_LOCKOUT_BOOT_COUNT)
    }

    private fun isPinLockedOut(): Boolean {
        val record = readPinLockoutRecord() ?: return false
        if (pinLockoutRemaining(record) > 0L) return true
        // Only an expired lockout resets state; clearing the failed-attempt counter here on
        // every check meant the lockout could never be reached.
        val editor = parentalSessionPreferences.edit().remove(ParentalSessionKeys.PIN_FAILED_ATTEMPTS)
        clearPinLockout(editor)
        editor.apply()
        return false
    }

    private fun updatePinAttemptState(valid: Boolean) {
        val editor = parentalSessionPreferences.edit()
        if (valid) {
            editor.remove(ParentalSessionKeys.PIN_FAILED_ATTEMPTS)
            clearPinLockout(editor)
            editor.apply()
            return
        }

        val failedAttempts = parentalSessionPreferences.getInt(ParentalSessionKeys.PIN_FAILED_ATTEMPTS, 0) + 1
        if (failedAttempts >= PIN_MAX_ATTEMPTS) {
            editor.remove(ParentalSessionKeys.PIN_FAILED_ATTEMPTS)
            editor.remove(ParentalSessionKeys.PIN_LOCKOUT_UNTIL_MS)
            editor.putLong(ParentalSessionKeys.PIN_LOCKOUT_START_WALL_MS, System.currentTimeMillis())
            editor.putLong(ParentalSessionKeys.PIN_LOCKOUT_START_ELAPSED_MS, android.os.SystemClock.elapsedRealtime())
            editor.putInt(ParentalSessionKeys.PIN_LOCKOUT_BOOT_COUNT, currentBootCount())
        } else {
            editor.putInt(ParentalSessionKeys.PIN_FAILED_ATTEMPTS, failedAttempts)
        }
        editor.apply()
    }

    private fun decodeUnlockEntries(encoded: String?): Map<Long, Set<Long>> {
        return encoded
            .orEmpty()
            .split(',')
            .asSequence()
            .mapNotNull { token ->
                val parts = token.split(':')
                if (parts.size < 2) return@mapNotNull null
                val providerId = parts[0].toLongOrNull() ?: return@mapNotNull null
                val categoryId = parts[1].toLongOrNull() ?: return@mapNotNull null
                providerId to categoryId
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, categoryIds) -> categoryIds.toSet() }
    }

    private fun hasStoredParentalPin(preferences: Preferences): Boolean {
        val storedHash = preferences[PreferencesKeys.PARENTAL_PIN_HASH]
        val storedSaltBase64 = preferences[PreferencesKeys.PARENTAL_PIN_SALT]
        if (!storedHash.isNullOrBlank() && !storedSaltBase64.isNullOrBlank()) {
            return true
        }

        return !preferences[PreferencesKeys.LEGACY_PARENTAL_PIN].isNullOrBlank()
    }

    private fun xtreamTextImportAppliedGenerationKey(providerId: Long): String =
        "xtream_text_import_applied_generation_$providerId"
}

private data class StoredPlaybackQualityPreference(
    val heightOverride: String,
    val maxVideoHeight: Int?,
    val bitrateOverride: String,
    val maxVideoBitrateBps: Long?
)

private fun ScopedPlaybackQualityPreference.normalizedForStorage(): StoredPlaybackQualityPreference? {
    fun height(value: QualityLimitOverride<Int>): Pair<String, Int?> = when (value) {
        QualityLimitOverride.Inherit -> "INHERIT" to null
        QualityLimitOverride.NoAdditionalLimit -> "NO_ADDITIONAL_LIMIT" to null
        is QualityLimitOverride.Maximum -> value.value.takeIf { it > 0 }
            ?.let { "MAXIMUM" to it }
            ?: ("INHERIT" to null)
    }

    fun bitrate(value: QualityLimitOverride<Long>): Pair<String, Long?> = when (value) {
        QualityLimitOverride.Inherit -> "INHERIT" to null
        QualityLimitOverride.NoAdditionalLimit -> "NO_ADDITIONAL_LIMIT" to null
        is QualityLimitOverride.Maximum -> value.value.takeIf { it > 0L }
            ?.let { "MAXIMUM" to it }
            ?: ("INHERIT" to null)
    }

    val (heightMode, heightValue) = height(maxVideoHeight)
    val (bitrateMode, bitrateValue) = bitrate(maxVideoBitrateBps)
    if (heightMode == "INHERIT" && bitrateMode == "INHERIT") return null
    return StoredPlaybackQualityPreference(heightMode, heightValue, bitrateMode, bitrateValue)
}

internal fun PlaybackQualityPreferenceEntity.toDomainPreference(): ScopedPlaybackQualityPreference {
    val height = when (heightOverride) {
        "NO_ADDITIONAL_LIMIT" -> QualityLimitOverride.NoAdditionalLimit
        "MAXIMUM" -> maxVideoHeight?.takeIf { it > 0 }
            ?.let { QualityLimitOverride.Maximum(it) }
            ?: QualityLimitOverride.Inherit
        else -> QualityLimitOverride.Inherit
    }
    val bitrate = when (bitrateOverride) {
        "NO_ADDITIONAL_LIMIT" -> QualityLimitOverride.NoAdditionalLimit
        "MAXIMUM" -> maxVideoBitrateBps?.takeIf { it > 0L }
            ?.let { QualityLimitOverride.Maximum(it) }
            ?: QualityLimitOverride.Inherit
        else -> QualityLimitOverride.Inherit
    }
    return ScopedPlaybackQualityPreference(height, bitrate)
}

data class ParentalPinBackupData(
    val hash: String,
    val saltBase64: String
)
