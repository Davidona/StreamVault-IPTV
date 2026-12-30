
package com.streamvault.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.streamvault.data.local.dao.*
import com.streamvault.data.local.entity.*
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

internal const val STREAM_VAULT_DATABASE_VERSION = 109

@Database(
    entities = [
        ProviderEntity::class,
        ProviderConfigEntity::class,
        ProviderAccountRuntimeEntity::class,
        ChannelEntity::class,
        ChannelPreferenceEntity::class,
        PlaybackQualityPreferenceEntity::class,
        ChannelFtsEntity::class,
        ChannelSearchFtsEntity::class,
        MovieSearchFtsEntity::class,
        SeriesSearchFtsEntity::class,
        SearchIndexFillEntity::class,
        MovieEntity::class,
        MovieFtsEntity::class,
        SeriesEntity::class,
        SeriesFtsEntity::class,
        EpisodeEntity::class,
        CategoryEntity::class,
        ChannelImportStageEntity::class,
        MovieImportStageEntity::class,
        SeriesImportStageEntity::class,
        CategoryImportStageEntity::class,
        ProgramEntity::class,
        FavoriteEntity::class,
        VirtualGroupEntity::class,
        PlaybackHistoryEntity::class,
        TmdbIdentityEntity::class,
        SearchHistoryEntity::class,
        SyncMetadataEntity::class,
        MovieCategoryHydrationEntity::class,
        SeriesCategoryHydrationEntity::class,
        VodCategoryHydrationEntity::class,
        VodCatalogEntryEntity::class,
        EpgSourceEntity::class,
        ProviderEpgSourceEntity::class,
        EpgChannelEntity::class,
        EpgProgrammeEntity::class,
        ChannelEpgMappingEntity::class,
        CombinedM3uProfileEntity::class,
        CombinedM3uProfileMemberEntity::class,
        RecordingScheduleEntity::class,
        RecordingRunEntity::class,
        ProgramReminderEntity::class,
        RecordingStorageEntity::class,
        PlaybackCompatibilityRecordEntity::class,
        XtreamContentIndexEntity::class,
        XtreamIndexJobEntity::class,
        XtreamLiveOnboardingStateEntity::class,
        StalkerIndexJobEntity::class,
        StalkerLiveCategoryRetryEntity::class,
        StalkerPortalStateEntity::class,
        StalkerRemoteIdentityEntity::class,
        StalkerDiscoveryStageEntity::class,
        DownloadEntity::class,
        ProviderDeletionCleanupEntity::class,
        PluginProviderOwnershipEntity::class,
        ProviderConfigRevisionEntity::class,
        BackupRestoreCheckpointEntity::class,
        BackupRestoreJobEntity::class,
        BackupRestoreItemEntity::class,
        ProviderWorkflowEntity::class,
        ProviderWorkflowPhaseEntity::class,
        M3uClassificationOverrideEntity::class,
        M3uCategoryClassificationRuleEntity::class,
        StremioAddonEntity::class,
        StremioPlaybackHistoryEntity::class,
        VodGroupMemberEntity::class,
        VodGroupIndexStateEntity::class,
        CombinedVodGroupMemberEntity::class,
        CombinedVodGroupStateEntity::class,
        ChannelCategoryMembershipEntity::class,
        ChannelCategoryImportStageEntity::class,
        PlaybackHistoryRemovalEntity::class
    ],
    version = STREAM_VAULT_DATABASE_VERSION,
    exportSchema = true   // ← was false; schema JSON now tracked in version control
)
@TypeConverters(RoomEnumConverters::class)
abstract class StreamVaultDatabase : RoomDatabase() {
    abstract fun providerDao(): ProviderDao
    abstract fun providerSnapshotDao(): ProviderSnapshotDao
    abstract fun channelDao(): ChannelDao
    abstract fun channelPreferenceDao(): ChannelPreferenceDao
    abstract fun playbackQualityPreferenceDao(): PlaybackQualityPreferenceDao
    abstract fun movieDao(): MovieDao
    abstract fun seriesDao(): SeriesDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun categoryDao(): CategoryDao
    abstract fun adultCategoryDao(): AdultCategoryDao
    abstract fun catalogSyncDao(): CatalogSyncDao
    abstract fun programDao(): ProgramDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun userContentBindingDao(): UserContentBindingDao
    abstract fun virtualGroupDao(): VirtualGroupDao
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun tmdbIdentityDao(): TmdbIdentityDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun searchDao(): SearchDao
    abstract fun guideSearchDao(): GuideSearchDao
    abstract fun foldedSearchDao(): FoldedSearchDao
    abstract fun searchIndexFillDao(): SearchIndexFillDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    abstract fun movieCategoryHydrationDao(): MovieCategoryHydrationDao
    abstract fun seriesCategoryHydrationDao(): SeriesCategoryHydrationDao
    abstract fun vodCategoryHydrationDao(): VodCategoryHydrationDao
    abstract fun vodCatalogEntryDao(): VodCatalogEntryDao
    abstract fun epgSourceDao(): EpgSourceDao
    abstract fun providerEpgSourceDao(): ProviderEpgSourceDao
    abstract fun epgChannelDao(): EpgChannelDao
    abstract fun epgProgrammeDao(): EpgProgrammeDao
    abstract fun channelEpgMappingDao(): ChannelEpgMappingDao
    abstract fun combinedM3uProfileDao(): CombinedM3uProfileDao
    abstract fun combinedM3uProfileMemberDao(): CombinedM3uProfileMemberDao
    abstract fun recordingScheduleDao(): RecordingScheduleDao
    abstract fun recordingRunDao(): RecordingRunDao
    abstract fun programReminderDao(): ProgramReminderDao
    abstract fun recordingStorageDao(): RecordingStorageDao
    abstract fun playbackCompatibilityDao(): PlaybackCompatibilityDao
    abstract fun xtreamContentIndexDao(): XtreamContentIndexDao
    abstract fun xtreamIndexJobDao(): XtreamIndexJobDao
    abstract fun xtreamLiveOnboardingDao(): XtreamLiveOnboardingDao
    abstract fun stalkerIndexJobDao(): StalkerIndexJobDao
    abstract fun stalkerLiveCategoryRetryDao(): StalkerLiveCategoryRetryDao
    abstract fun stalkerPortalStateDao(): StalkerPortalStateDao
    abstract fun stalkerRemoteIdentityDao(): StalkerRemoteIdentityDao
    abstract fun stalkerDiscoveryStageDao(): StalkerDiscoveryStageDao
    abstract fun downloadDao(): DownloadDao
    abstract fun providerDeletionCleanupDao(): ProviderDeletionCleanupDao
    abstract fun pluginProviderOwnershipDao(): PluginProviderOwnershipDao
    abstract fun providerConfigRevisionDao(): ProviderConfigRevisionDao
    abstract fun backupRestoreCheckpointDao(): BackupRestoreCheckpointDao
    abstract fun backupRestoreLedgerDao(): BackupRestoreLedgerDao
    abstract fun providerWorkflowDao(): ProviderWorkflowDao
    abstract fun m3uClassificationDao(): M3uClassificationDao
    abstract fun stremioAddonDao(): StremioAddonDao
    abstract fun stremioPlaybackHistoryDao(): StremioPlaybackHistoryDao
    abstract fun vodGroupIndexDao(): VodGroupIndexDao
    abstract fun combinedVodGroupDao(): CombinedVodGroupDao
    abstract fun playbackHistoryRemovalDao(): PlaybackHistoryRemovalDao
}
