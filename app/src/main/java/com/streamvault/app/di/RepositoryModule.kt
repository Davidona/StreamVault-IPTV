package com.streamvault.app.di

import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.RoomDatabaseTransactionRunner
import com.streamvault.data.manager.DownloadManagerImpl
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.security.AndroidKeystoreCredentialCrypto
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.sync.ProviderSyncStateReaderImpl
import com.streamvault.data.sync.CatalogHydrationCommands
import com.streamvault.data.sync.ProviderSyncCommands
import com.streamvault.data.sync.ProviderSyncLifecycle
import com.streamvault.data.sync.ProviderSyncStateSource
import com.streamvault.data.sync.SyncManager
import com.streamvault.data.provider.RoomProviderSnapshotRepository
import com.streamvault.data.provider.DefaultProviderCapabilityRegistry
import com.streamvault.data.provider.JellyfinCapabilityFactory
import com.streamvault.data.provider.M3uCapabilityFactory
import com.streamvault.data.provider.StalkerCapabilityFactory
import com.streamvault.data.provider.XtreamCapabilityFactory
import com.streamvault.data.remote.xtream.PlaybackObservationCoordinator
import com.streamvault.data.remote.xtream.PlaybackObservationSink
import com.streamvault.data.validation.ProviderSetupInputValidatorImpl
import com.streamvault.domain.manager.ParentalPinVerifier
import com.streamvault.domain.manager.OpenSubtitlesAccountManager
import com.streamvault.domain.manager.ProviderSetupInputValidator
import com.streamvault.domain.manager.ProviderSyncStateReader
import com.streamvault.data.repository.*
import com.streamvault.data.repository.combined.CombinedAwareMovieRepository
import com.streamvault.data.repository.combined.CombinedAwareSeriesRepository
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.repository.*
import com.streamvault.domain.manager.BackupRestoreStatusStore
import com.streamvault.data.manager.BackupRestoreStatusStoreImpl
import com.streamvault.domain.provider.ProviderCapabilityRegistry
import com.streamvault.domain.provider.ProviderSourceRegistry
import com.streamvault.domain.provider.PlayerPlaybackResolver
import com.streamvault.domain.settings.PlayerPreferences
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import com.streamvault.domain.trakt.TraktFeaturePreferences
import com.streamvault.domain.sports.provider.SportsEventSourceSettings
import com.streamvault.domain.sports.provider.SportsScoreSourceSettings
import com.streamvault.domain.sports.provider.SportsStandingsSourceSettings
import com.streamvault.domain.sports.provider.SportsMetadataSourceSettings
import com.streamvault.app.playback.AppPlayerPlaybackResolver
import com.streamvault.app.plugins.StreamVaultPluginManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds @Singleton
    abstract fun bindBackupRestoreStatusStore(impl: BackupRestoreStatusStoreImpl): BackupRestoreStatusStore

    @Binds @Singleton
    abstract fun bindProviderRepository(impl: ProviderRepositoryImpl): ProviderRepository

    @Binds @Singleton
    abstract fun bindManagedPlaylistRepository(impl: ManagedPlaylistRepositoryImpl): ManagedPlaylistRepository

    @Binds @Singleton
    abstract fun bindStreamLinkProbe(
        impl: com.streamvault.data.playlist.StreamLinkProbeImpl
    ): StreamLinkProbe

    @Binds @Singleton
    abstract fun bindSingleStreamHistoryRepository(
        impl: com.streamvault.data.playlist.SingleStreamHistoryRepositoryImpl
    ): SingleStreamHistoryRepository

    @Binds @Singleton
    abstract fun bindProviderSnapshotRepository(impl: RoomProviderSnapshotRepository): ProviderSnapshotRepository

    @Binds @Singleton
    abstract fun bindChannelRepository(impl: ChannelRepositoryImpl): ChannelRepository

    @Binds @Singleton
    abstract fun bindCombinedM3uRepository(impl: CombinedM3uRepositoryImpl): CombinedM3uRepository

    @Binds @Singleton
    abstract fun bindVodCopyRepository(impl: VodCopyRepositoryImpl): VodCopyRepository

    @Binds @Singleton
    // Combined sources: the decorator fans a combined scope id out to its members (Phase 5).
    abstract fun bindMovieRepository(impl: CombinedAwareMovieRepository): MovieRepository

    @Binds @Singleton
    abstract fun bindSeriesRepository(impl: CombinedAwareSeriesRepository): SeriesRepository

    @Binds @Singleton
    abstract fun bindVodRepository(impl: VodRepositoryImpl): VodRepository

    @Binds
    @Singleton
    abstract fun bindSearchIndexStatus(
        impl: com.streamvault.data.sync.SearchIndexBuilder
    ): com.streamvault.domain.repository.SearchIndexStatus

    @Binds @Singleton
    abstract fun bindSearchRepository(impl: SearchRepositoryImpl): SearchRepository

    @Binds @Singleton
    abstract fun bindGuideSearchRepository(impl: GuideSearchRepositoryImpl): GuideSearchRepository

    @Binds @Singleton
    abstract fun bindEpgRepository(impl: EpgRepositoryImpl): EpgRepository

    @Binds @Singleton
    abstract fun bindEpgSourceRepository(impl: EpgSourceRepositoryImpl): EpgSourceRepository

    @Binds @Singleton
    abstract fun bindFavoriteRepository(impl: FavoriteRepositoryImpl): FavoriteRepository

    @Binds @Singleton
    abstract fun bindCategoryRepository(impl: CategoryRepositoryImpl): CategoryRepository

    @Binds @Singleton
    abstract fun bindPlaybackHistoryRepository(impl: PlaybackHistoryRepositoryImpl): PlaybackHistoryRepository

    @Binds @Singleton
    abstract fun bindM3uClassificationRepository(impl: M3uClassificationRepositoryImpl): M3uClassificationRepository

    @Binds @Singleton
    abstract fun bindStremioAddonRepository(impl: StremioAddonRepositoryImpl): StremioAddonRepository

    @Binds @Singleton
    abstract fun bindStremioPlaybackHistoryRepository(impl: StremioPlaybackHistoryRepositoryImpl): StremioPlaybackHistoryRepository

    @Binds @Singleton
    abstract fun bindExternalRatingsRepository(impl: ExternalRatingsRepositoryImpl): ExternalRatingsRepository

    @Binds @Singleton
    abstract fun bindExternalSubtitleRepository(impl: OpenSubtitlesRepositoryImpl): ExternalSubtitleRepository

    @Binds @Singleton
    abstract fun bindOpenSubtitlesAccountManager(impl: OpenSubtitlesRepositoryImpl): OpenSubtitlesAccountManager

    @Binds @Singleton
    abstract fun bindSyncMetadataRepository(impl: SyncMetadataRepositoryImpl): SyncMetadataRepository

    @Binds @Singleton
    abstract fun bindPlaybackCompatibilityRepository(impl: PlaybackCompatibilityRepositoryImpl): PlaybackCompatibilityRepository

    @Binds @Singleton
    abstract fun bindDatabaseTransactionRunner(impl: RoomDatabaseTransactionRunner): DatabaseTransactionRunner

    @Binds @Singleton
    abstract fun bindVodGroupIndex(impl: com.streamvault.data.repository.RoomVodGroupIndex): com.streamvault.data.repository.VodGroupIndex

    @Binds @Singleton
    abstract fun bindBackupManager(impl: com.streamvault.data.manager.BackupManagerImpl): com.streamvault.domain.manager.BackupManager

    @Binds @Singleton
    abstract fun bindDriveBackupSyncManager(impl: com.streamvault.data.manager.GoogleDriveBackupSyncManager): com.streamvault.domain.manager.DriveBackupSyncManager

    @Binds @Singleton
    abstract fun bindDriveAppDataAccess(impl: com.streamvault.data.manager.GoogleDriveBackupSyncManager): com.streamvault.data.manager.DriveAppDataAccess

    @Binds @Singleton
    abstract fun bindRecordingManager(impl: com.streamvault.data.manager.RecordingManagerImpl): com.streamvault.domain.manager.RecordingManager

    @Binds @Singleton
    abstract fun bindDownloadManager(impl: DownloadManagerImpl): DownloadManager

    @Binds @Singleton
    abstract fun bindProgramReminderManager(impl: com.streamvault.data.manager.ProgramReminderManagerImpl): com.streamvault.domain.manager.ProgramReminderManager

    @Binds @Singleton
    abstract fun bindParentalControlSessionStore(impl: PreferencesRepository): ParentalControlSessionStore

    @Binds @Singleton
    abstract fun bindParentalPinVerifier(impl: PreferencesRepository): ParentalPinVerifier

    @Binds @Singleton
    abstract fun bindSettingsPreferences(impl: PreferencesRepository): SettingsPreferences

    @Binds @Singleton
    abstract fun bindTraktFeaturePreferences(impl: PreferencesRepository): TraktFeaturePreferences

    @Binds @Singleton
    abstract fun bindWatchProgressSyncSettings(impl: PreferencesRepository): WatchProgressSyncSettings

    @Binds @Singleton
    abstract fun bindWatchProgressSync(impl: com.streamvault.data.sync.progress.DriveWatchProgressSync): com.streamvault.domain.sync.progress.WatchProgressSync

    @Binds @Singleton
    abstract fun bindWatchProgressSyncState(impl: PreferencesRepository): com.streamvault.data.sync.progress.WatchProgressSyncState

    @Binds @Singleton
    abstract fun bindPlayerPreferences(impl: PreferencesRepository): PlayerPreferences

    @Binds @Singleton
    abstract fun bindSportsEventSourceSettings(impl: PreferencesRepository): SportsEventSourceSettings

    @Binds @Singleton
    abstract fun bindSportsScoreSourceSettings(impl: PreferencesRepository): SportsScoreSourceSettings

    @Binds @Singleton
    abstract fun bindSportsStandingsSourceSettings(impl: PreferencesRepository): SportsStandingsSourceSettings

    @Binds @Singleton
    abstract fun bindSportsMetadataSourceSettings(impl: PreferencesRepository): SportsMetadataSourceSettings

    @Binds @Singleton
    abstract fun bindPlayerPlaybackResolver(impl: AppPlayerPlaybackResolver): PlayerPlaybackResolver

    @Binds @Singleton
    abstract fun bindProviderSetupInputValidator(impl: ProviderSetupInputValidatorImpl): ProviderSetupInputValidator

    @Binds @Singleton
    abstract fun bindProviderSyncStateReader(impl: ProviderSyncStateReaderImpl): ProviderSyncStateReader

    @Binds @Singleton
    abstract fun bindProviderSyncCommands(impl: SyncManager): ProviderSyncCommands

    @Binds @Singleton
    abstract fun bindCatalogHydrationCommands(impl: SyncManager): CatalogHydrationCommands

    @Binds @Singleton
    abstract fun bindProviderSyncStateSource(impl: SyncManager): ProviderSyncStateSource

    @Binds @Singleton
    abstract fun bindProviderSyncLifecycle(impl: SyncManager): ProviderSyncLifecycle

    @Binds @Singleton
    abstract fun bindCredentialCrypto(impl: AndroidKeystoreCredentialCrypto): CredentialCrypto

    @Binds @Singleton
    abstract fun bindProviderSourceRegistry(impl: StreamVaultPluginManager): ProviderSourceRegistry

    @Binds @Singleton
    abstract fun bindPlaybackObservationSink(impl: PlaybackObservationCoordinator): PlaybackObservationSink

    companion object {
        @Provides
        @Singleton
        fun provideRepositoryCoroutineScope(): CoroutineScope {
            val exceptionHandler = CoroutineExceptionHandler { _, error ->
                android.util.Log.e("RepositoryScope", "Unhandled background failure (${error.javaClass.simpleName})")
            }
            return CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
        }

        @Provides
        @Singleton
        fun provideM3uParser(): com.streamvault.data.parser.M3uParser {
            return com.streamvault.data.parser.M3uParser()
        }

        @Provides
        @Singleton
        fun provideProviderCapabilityRegistry(
            xtream: XtreamCapabilityFactory,
            stalker: StalkerCapabilityFactory,
            m3u: M3uCapabilityFactory,
            jellyfin: JellyfinCapabilityFactory
        ): ProviderCapabilityRegistry = DefaultProviderCapabilityRegistry(
            listOf(xtream, stalker, m3u, jellyfin)
        )
    }
}
