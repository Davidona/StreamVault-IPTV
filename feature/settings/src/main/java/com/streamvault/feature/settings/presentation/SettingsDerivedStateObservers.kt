@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.streamvault.feature.settings.presentation

import com.streamvault.feature.settings.presentation.*

import android.content.Context
import com.streamvault.feature.settings.R
import com.streamvault.domain.settings.SettingsOperations
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.VodSyncMode
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun observeProviderDiagnostics(
    providerRepository: ProviderRepository,
    syncMetadataRepository: SyncMetadataRepository,
    movieRepository: MovieRepository,
    seriesRepository: SeriesRepository,
    settingsOperations: SettingsOperations,
    application: Context
): Flow<Map<Long, ProviderDiagnosticsUiModel>> {
    return providerRepository.getProviders()
        .flatMapLatest { providers ->
            if (providers.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(
                    providers.map { provider ->
                        combine(
                            syncMetadataRepository.observeMetadata(provider.id),
                            movieRepository.getLibraryCount(provider.id),
                            seriesRepository.getLibraryCount(provider.id),
                            settingsOperations.observeProgramCount(provider.id)
                        ) { metadata, movieCount, seriesCount, epgCount ->
                            provider.id to ProviderDiagnosticsUiModel(
                                lastSyncStatus = metadata?.lastSyncStatus ?: "NONE",
                                lastLiveSync = metadata?.lastLiveSync ?: 0L,
                                lastLiveSuccess = metadata?.lastLiveSuccess ?: 0L,
                                lastMovieSync = metadata?.lastMovieSync ?: 0L,
                                lastMovieAttempt = metadata?.lastMovieAttempt ?: 0L,
                                lastMovieSuccess = metadata?.lastMovieSuccess ?: 0L,
                                lastMoviePartial = metadata?.lastMoviePartial ?: 0L,
                                lastSeriesSync = metadata?.lastSeriesSync ?: 0L,
                                lastSeriesSuccess = metadata?.lastSeriesSuccess ?: 0L,
                                lastEpgSync = metadata?.lastEpgSync ?: 0L,
                                lastEpgSuccess = metadata?.lastEpgSuccess ?: 0L,
                                liveCount = metadata?.liveCount ?: 0,
                                movieCount = movieCount,
                                seriesCount = seriesCount,
                                epgCount = epgCount,
                                movieSyncMode = metadata?.movieSyncMode ?: VodSyncMode.UNKNOWN,
                                movieWarningsCount = metadata?.movieWarningsCount ?: 0,
                                movieCatalogStale = metadata?.movieCatalogStale ?: false,
                                liveSequentialFailuresRemembered = metadata?.liveSequentialFailuresRemembered ?: false,
                                liveHealthySyncStreak = metadata?.liveHealthySyncStreak ?: 0,
                                movieParallelFailuresRemembered = metadata?.movieParallelFailuresRemembered ?: false,
                                movieHealthySyncStreak = metadata?.movieHealthySyncStreak ?: 0,
                                seriesSequentialFailuresRemembered = metadata?.seriesSequentialFailuresRemembered ?: false,
                                seriesHealthySyncStreak = metadata?.seriesHealthySyncStreak ?: 0,
                                capabilitySummary = buildCapabilitySummary(application, provider),
                                sourceLabel = provider.sourceLabel(application),
                                expirySummary = provider.expirySummary(application),
                                connectionSummary = application.getString(R.string.settings_provider_max_connections, provider.maxConnections),
                                archiveSummary = provider.archiveSummary(application)
                            )
                        }
                    }
                ) { pairs ->
                    pairs.toMap()
                }
            }
        }
}

internal fun observeCategoryManagement(
    activeProviderIdFlow: Flow<Long?>,
    preferencesRepository: com.streamvault.domain.settings.SettingsPreferences,
    categoryRepository: CategoryRepository
): Flow<CategoryManagementSnapshot> {
    return activeProviderIdFlow.flatMapLatest { providerId ->
        if (providerId == null) {
            flowOf(CategoryManagementSnapshot())
        } else {
            combine(
                observeCategorySortModes(providerId, preferencesRepository),
                categoryRepository.getCategories(providerId),
                observeHiddenCategoryIdsByType(providerId, preferencesRepository)
            ) { sortModes, categories, hiddenByType ->
                CategoryManagementSnapshot(
                    categorySortModes = sortModes,
                    hiddenCategories = categories
                        .filter { category -> category.id in hiddenByType[category.type].orEmpty() }
                        .sortedWith(compareBy<Category>({ it.type.ordinal }, { it.name.lowercase() }))
                )
            }
        }
    }
}

private fun observeCategorySortModes(
    providerId: Long,
    preferencesRepository: com.streamvault.domain.settings.SettingsPreferences
): Flow<Map<ContentType, CategorySortMode>> {
    return combine(
        preferencesRepository.getCategorySortMode(providerId, ContentType.LIVE),
        preferencesRepository.getCategorySortMode(providerId, ContentType.MOVIE),
        preferencesRepository.getCategorySortMode(providerId, ContentType.SERIES)
    ) { liveSort, movieSort, seriesSort ->
        mapOf(
            ContentType.LIVE to liveSort,
            ContentType.MOVIE to movieSort,
            ContentType.SERIES to seriesSort
        )
    }
}

private fun observeHiddenCategoryIdsByType(
    providerId: Long,
    preferencesRepository: com.streamvault.domain.settings.SettingsPreferences
): Flow<Map<ContentType, Set<Long>>> {
    return combine(
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.LIVE),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES)
    ) { hiddenLive, hiddenMovies, hiddenSeries ->
        mapOf(
            ContentType.LIVE to hiddenLive,
            ContentType.MOVIE to hiddenMovies,
            ContentType.SERIES to hiddenSeries
        )
    }
}

private fun buildCapabilitySummary(application: Context, provider: Provider): String {
    return when (provider.type) {
        ProviderType.XTREAM_CODES -> {
            if (provider.epgUrl.isNotBlank()) {
                application.getString(R.string.settings_capability_xtream_with_epg)
            } else {
                application.getString(R.string.settings_capability_xtream_without_epg)
            }
        }
        ProviderType.M3U -> {
            if (provider.epgUrl.isNotBlank()) {
                application.getString(R.string.settings_capability_m3u_with_epg)
            } else {
                application.getString(R.string.settings_capability_m3u_without_epg)
            }
        }
        ProviderType.STALKER_PORTAL -> {
            if (provider.epgUrl.isNotBlank()) {
                application.getString(R.string.settings_capability_stalker_with_epg)
            } else {
                application.getString(R.string.settings_capability_stalker_without_epg)
            }
        }
        ProviderType.JELLYFIN -> {
            if (provider.epgUrl.isNotBlank()) {
                application.getString(R.string.settings_capability_jellyfin_with_epg)
            } else {
                application.getString(R.string.settings_capability_jellyfin_without_epg)
            }
        }
    }
}

private fun Provider.sourceLabel(application: Context): String = application.getString(
    when (type) {
        ProviderType.XTREAM_CODES -> R.string.settings_provider_source_xtream
        ProviderType.M3U -> if (ManagedPlaylists.isManagedPlaylist(this)) {
            R.string.settings_provider_source_playlist
        } else {
            R.string.settings_provider_source_m3u
        }
        ProviderType.STALKER_PORTAL -> R.string.settings_provider_source_stalker
        ProviderType.JELLYFIN -> R.string.settings_provider_source_jellyfin
    }
)

private fun Provider.expirySummary(application: Context): String {
    val expirationDate = expirationDate
    return when {
        expirationDate == null -> application.getString(R.string.settings_provider_expiry_unknown)
        expirationDate == Long.MAX_VALUE -> application.getString(R.string.settings_provider_expiry_none)
        expirationDate < System.currentTimeMillis() -> application.getString(R.string.settings_status_expired)
        else -> {
            val formatter = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
            application.getString(R.string.settings_provider_expiry_active_until, formatter.format(Date(expirationDate)))
        }
    }
}

private fun Provider.archiveSummary(application: Context): String = application.getString(
    when (type) {
        ProviderType.XTREAM_CODES -> R.string.settings_archive_summary_xtream
        ProviderType.M3U -> if (epgUrl.isBlank()) {
            R.string.settings_archive_summary_m3u_no_epg
        } else {
            R.string.settings_archive_summary_m3u_with_epg
        }
        ProviderType.STALKER_PORTAL -> if (epgUrl.isBlank()) {
            R.string.settings_archive_summary_stalker_no_epg
        } else {
            R.string.settings_archive_summary_stalker_with_epg
        }
        ProviderType.JELLYFIN -> if (epgUrl.isBlank()) {
            R.string.settings_archive_summary_jellyfin_no_epg
        } else {
            R.string.settings_archive_summary_jellyfin_with_epg
        }
    }
)
