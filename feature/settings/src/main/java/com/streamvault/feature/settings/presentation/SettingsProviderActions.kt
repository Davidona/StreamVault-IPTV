package com.streamvault.feature.settings.presentation

import com.streamvault.domain.util.runSuspendCatching
import android.content.Context
import com.streamvault.feature.settings.R

import com.streamvault.feature.settings.api.SettingsSurfaceRefreshPort
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.CombinedSourceException
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.model.CombinedSourceFailure
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.sync.ProviderSectionSyncResult
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.usecase.SyncProvider
import com.streamvault.domain.usecase.SyncProviderCommand
import com.streamvault.domain.usecase.SyncProviderResult
import com.streamvault.domain.util.PersistedTimestampPolicy
import com.streamvault.domain.settings.SettingsOperations
import com.streamvault.domain.settings.SettingsPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.hours

internal fun shouldAutoSyncProvider(
    lastSyncedAt: Long,
    now: Long,
    staleAfterMillis: Long
): Boolean = !PersistedTimestampPolicy.isFresh(lastSyncedAt, now, staleAfterMillis)

internal class SettingsProviderActions(
    private val appContext: Context,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val preferencesRepository: SettingsPreferences,
    private val syncProvider: SyncProvider,
    private val settingsOperations: SettingsOperations,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val surfaceRefreshPort: SettingsSurfaceRefreshPort,
    private val uiState: MutableStateFlow<SettingsUiState>,
    private val onSyncRequested: (CoroutineScope, Provider) -> Unit
) {
    private companion object {
        val AUTO_SWITCH_SYNC_STALE_AFTER_MS = 24.hours.inWholeMilliseconds
    }

    private fun combinedFailureMessage(result: Result.Error): String {
        val resId = when ((result.exception as? CombinedSourceException)?.failure) {
            CombinedSourceFailure.NAME_REQUIRED -> R.string.settings_msg_combined_name_required
            CombinedSourceFailure.NO_PROVIDERS_SELECTED -> R.string.settings_msg_combined_select_provider
            CombinedSourceFailure.UNSUPPORTED_PROVIDER_TYPE -> R.string.settings_msg_combined_unsupported_provider
            else -> R.string.settings_msg_combined_update_failed
        }
        return appContext.getString(resId)
    }

    fun setActiveProvider(scope: CoroutineScope, providerId: Long) {
        scope.launch {
            // Validate the provider exists before writing any preferences.
            val provider = providerRepository.getProvider(providerId)
            if (provider == null) {
                uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_activate_provider_not_found)) }
                return@launch
            }
            // Write to the repository first; only persist UI-layer preferences on success.
            when (val result = providerRepository.setActiveProvider(providerId)) {
                is Result.Error -> {
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_activate_provider_failed, result.message)) }
                    return@launch
                }
                else -> Unit
            }
            // Repository write succeeded – now persist the UI-layer preferences and refresh.
            preferencesRepository.setLastActiveProviderId(providerId)
            combinedM3uRepository.setActiveLiveSource(ActiveLiveSource.ProviderSource(providerId))
            surfaceRefreshPort.refreshWatchNext()
            surfaceRefreshPort.refreshRecommendations()
            surfaceRefreshPort.refreshTvInputCatalog()
            settingsOperations.requestAutomaticSyncCheck()
            uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_now_using, provider.name)) }
        }
    }

    fun setActiveCombinedProfile(scope: CoroutineScope, profileId: Long) {
        scope.launch {
            // Validate the profile exists and has at least one enabled member before activating.
            val profile = combinedM3uRepository.getProfile(profileId)
            when {
                profile == null ->
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_profile_not_found)) }
                profile.members.isEmpty() ->
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_add_playlist_first)) }
                profile.members.none { it.enabled } ->
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_enable_playlist_first)) }
                else -> when (combinedM3uRepository.setActiveLiveSource(ActiveLiveSource.CombinedM3uSource(profileId))) {
                    is Result.Success -> {
                        surfaceRefreshPort.refreshRecommendations()
                        uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_now_using, profile.name)) }
                    }
                    is Result.Error -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_activate_failed)) }
                    Result.Loading -> Unit
                }
            }
        }
    }

    fun createCombinedProfile(
        scope: CoroutineScope,
        name: String,
        providerIds: List<Long>,
        options: CombinedSourceOptions = CombinedSourceOptions(),
        onSuccess: () -> Unit = {},
        onError: () -> Unit = {}
    ) {
        scope.launch {
            when (val result = combinedM3uRepository.createProfile(name, providerIds, options)) {
                is Result.Success -> {
                    combinedM3uRepository.setActiveLiveSource(ActiveLiveSource.CombinedM3uSource(result.data.id))
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_now_using, result.data.name)) }
                    onSuccess()
                }
                is Result.Error -> {
                    uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                    onError()
                }
                Result.Loading -> Unit
            }
        }
    }

    fun deleteCombinedProfile(scope: CoroutineScope, profileId: Long) {
        scope.launch {
            when (val result = combinedM3uRepository.deleteProfile(profileId)) {
                is Result.Success -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_deleted)) }
                is Result.Error -> uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                Result.Loading -> Unit
            }
        }
    }

    fun addProviderToCombinedProfile(scope: CoroutineScope, profileId: Long, providerId: Long, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        scope.launch {
            when (val result = combinedM3uRepository.addProvider(profileId, providerId)) {
                is Result.Success -> {
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_playlist_added)) }
                    onSuccess()
                }
                is Result.Error -> {
                    uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                    onError()
                }
                Result.Loading -> Unit
            }
        }
    }

    fun renameCombinedProfile(scope: CoroutineScope, profileId: Long, name: String, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        scope.launch {
            when (val result = combinedM3uRepository.updateProfileName(profileId, name)) {
                is Result.Success -> {
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_renamed)) }
                    onSuccess()
                }
                is Result.Error -> {
                    uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                    onError()
                }
                Result.Loading -> Unit
            }
        }
    }

    fun updateCombinedProfileOptions(scope: CoroutineScope, profileId: Long, options: CombinedSourceOptions, onSuccess: () -> Unit = {}, onError: () -> Unit = {}) {
        scope.launch {
            when (val result = combinedM3uRepository.updateProfileOptions(profileId, options)) {
                is Result.Success -> {
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_options_saved)) }
                    onSuccess()
                }
                is Result.Error -> {
                    uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                    onError()
                }
                Result.Loading -> Unit
            }
        }
    }

    fun removeProviderFromCombinedProfile(scope: CoroutineScope, profileId: Long, providerId: Long) {
        scope.launch {
            val profile = uiState.value.combinedProfiles.firstOrNull { it.id == profileId } ?: return@launch
            val activeSource = uiState.value.activeLiveSource
            if (activeSource is ActiveLiveSource.CombinedM3uSource && activeSource.profileId == profileId) {
                val memberToRemove = profile.members.firstOrNull { it.providerId == providerId }
                val removingEnabledMember = memberToRemove?.enabled == true
                val remainingEnabled = profile.members.count { it.providerId != providerId && it.enabled }
                if (removingEnabledMember && remainingEnabled == 0) {
                    uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_cannot_remove_last)) }
                    return@launch
                }
            }
            when (val result = combinedM3uRepository.removeProvider(profileId, providerId)) {
                is Result.Success -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_playlist_removed)) }
                is Result.Error -> uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                Result.Loading -> Unit
            }
        }
    }

    fun moveCombinedProvider(scope: CoroutineScope, profileId: Long, providerId: Long, moveUp: Boolean) {
        scope.launch {
            val profile = uiState.value.combinedProfiles.firstOrNull { it.id == profileId } ?: return@launch
            val orderedProviderIds = profile.members.sortedBy { it.priority }.map { it.providerId }.toMutableList()
            val currentIndex = orderedProviderIds.indexOf(providerId)
            if (currentIndex == -1) return@launch
            val targetIndex = if (moveUp) currentIndex - 1 else currentIndex + 1
            if (targetIndex !in orderedProviderIds.indices) return@launch
            java.util.Collections.swap(orderedProviderIds, currentIndex, targetIndex)
            when (val result = combinedM3uRepository.reorderMembers(profileId, orderedProviderIds)) {
                is Result.Success -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_order_updated)) }
                is Result.Error -> uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                Result.Loading -> Unit
            }
        }
    }

    fun setCombinedProviderEnabled(scope: CoroutineScope, profileId: Long, providerId: Long, enabled: Boolean) {
        scope.launch {
            if (!enabled) {
                val profile = uiState.value.combinedProfiles.firstOrNull { it.id == profileId }
                val activeSource = uiState.value.activeLiveSource
                if (profile != null &&
                    activeSource is ActiveLiveSource.CombinedM3uSource &&
                    activeSource.profileId == profileId
                ) {
                    val remainingEnabled = profile.members.count { it.providerId != providerId && it.enabled }
                    if (remainingEnabled == 0) {
                        uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_combined_cannot_disable_last)) }
                        return@launch
                    }
                }
            }
            when (val result = combinedM3uRepository.setMemberEnabled(profileId, providerId, enabled)) {
                is Result.Success -> uiState.update {
                    it.copy(userMessage = if (enabled) appContext.getString(R.string.settings_msg_combined_playlist_enabled) else appContext.getString(R.string.settings_msg_combined_playlist_disabled))
                }
                is Result.Error -> uiState.update { it.copy(userMessage = combinedFailureMessage(result)) }
                Result.Loading -> Unit
            }
        }
    }

    fun setM3uVodClassificationEnabled(scope: CoroutineScope, providerId: Long, enabled: Boolean) {
        scope.launch {
            val provider = providerRepository.getProvider(providerId) ?: return@launch
            if (provider.type != ProviderType.M3U) return@launch
            when (val result = providerRepository.updateProvider(provider.copy(m3uVodClassificationEnabled = enabled))) {
                is Result.Error -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_provider_setting_save_failed, result.message)) }
                else -> uiState.update {
                    it.copy(
                        userMessage = if (enabled) {
                            appContext.getString(R.string.settings_msg_m3u_vod_enabled)
                        } else {
                            appContext.getString(R.string.settings_msg_m3u_vod_disabled)
                        }
                    )
                }
            }
        }
    }

    fun setGuideSourcePolicy(scope: CoroutineScope, providerId: Long, policy: GuideSourcePolicy) {
        scope.launch {
            val provider = providerRepository.getProvider(providerId) ?: return@launch
            when (val result = providerRepository.updateProvider(provider.copy(guideSourcePolicy = policy))) {
                is Result.Error -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_guide_source_save_failed, result.message)) }
                else -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_guide_source_updated, provider.name)) }
            }
        }
    }

    fun setChannelLogoSourcePolicy(scope: CoroutineScope, providerId: Long, policy: ChannelLogoSourcePolicy) {
        scope.launch {
            val provider = providerRepository.getProvider(providerId) ?: return@launch
            when (val result = providerRepository.updateProvider(provider.copy(channelLogoSourcePolicy = policy))) {
                is Result.Error -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_logo_source_save_failed, result.message)) }
                else -> uiState.update { it.copy(userMessage = appContext.getString(R.string.settings_msg_logo_source_updated, provider.name)) }
            }
        }
    }

    fun rebuildProviderIndex(
        scope: CoroutineScope,
        providerId: Long
    ): Job {
        return scope.launch(start = CoroutineStart.LAZY) {
            val providerName = providerRepository.getProvider(providerId)?.name
            uiState.update {
                it.copy(
                    isSyncing = true,
                    syncingProviderName = providerName,
                    syncProgress = appContext.getString(R.string.settings_syncing_preparing),
                    syncStartedAt = System.currentTimeMillis(),
                    syncSectionLabel = appContext.getString(R.string.settings_sync_option_rebuild_index),
                    syncCanCancel = true
                )
            }
            try {
                runRebuildIndex(providerId, providerName)
            } catch (e: CancellationException) {
                uiState.update {
                    it.copy(
                        isSyncing = false,
                        syncProgress = null,
                        syncingProviderName = null,
                        syncStartedAt = 0L,
                        syncSectionLabel = null,
                        syncCanCancel = false,
                        userMessage = appContext.getString(R.string.settings_sync_stopped_queued)
                    )
                }
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        isSyncing = false,
                        syncProgress = null,
                        syncingProviderName = null,
                        syncStartedAt = 0L,
                        syncSectionLabel = null,
                        syncCanCancel = false,
                        userMessage = appContext.getString(R.string.settings_sync_failed, appContext.getString(R.string.settings_sync_incomplete))
                    )
                }
            }
        }
    }

    suspend fun prepareProviderRefresh(providerId: Long): Result<ProviderSectionSyncResult> {
        val provider = providerRepository.getProvider(providerId)
            ?: return Result.error(appContext.getString(R.string.settings_sync_provider_missing))
        if (provider.type != ProviderType.XTREAM_CODES) return Result.success(ProviderSectionSyncResult())
        val generation = preferencesRepository.getXtreamTextImportGeneration()
        if (generation <= preferencesRepository.getXtreamTextImportAppliedGeneration(providerId)) {
            return Result.success(ProviderSectionSyncResult())
        }
        val result = settingsOperations.rebuildXtreamIndex(providerId) { message ->
            uiState.update { it.copy(syncProgress = appContext.getString(R.string.settings_syncing_preparing)) }
        }
        if (result is Result.Success && !result.data.partial) {
            preferencesRepository.markXtreamTextImportApplied(providerId, generation)
        }
        return result
    }

    private suspend fun runRebuildIndex(providerId: Long, providerName: String?) {
        val provider = providerRepository.getProvider(providerId)
        val pendingXtreamTextRefreshGeneration = provider
            ?.takeIf { it.type == ProviderType.XTREAM_CODES }
            ?.let { currentProvider ->
                val currentGeneration = preferencesRepository.getXtreamTextImportGeneration()
                val appliedGeneration = preferencesRepository.getXtreamTextImportAppliedGeneration(currentProvider.id)
                currentGeneration.takeIf { it > appliedGeneration }
            }
        val result = if (provider?.type == ProviderType.XTREAM_CODES) {
            settingsOperations.rebuildXtreamIndex(providerId) { message ->
                uiState.update { state ->
                    state.copy(syncProgress = appContext.getString(R.string.settings_syncing_preparing), syncingProviderName = providerName)
                }
            }
        } else {
            val syncResult = syncProvider(
                SyncProviderCommand(
                    providerId = providerId,
                    force = true,
                    epgSyncModeOverride = null
                ),
                onProgress = { message ->
                    uiState.update { state ->
                        state.copy(syncProgress = appContext.getString(R.string.settings_syncing_preparing), syncingProviderName = providerName)
                    }
                }
            )
            when (syncResult) {
                is SyncProviderResult.Success -> Result.success(ProviderSectionSyncResult(
                    partial = syncResult.isPartial, warnings = syncResult.warnings
                ))
                is SyncProviderResult.Error -> Result.error(syncResult.message, syncResult.exception)
            }
        }
        if (result is Result.Success && !result.data.partial) {
            pendingXtreamTextRefreshGeneration?.let { generation ->
                preferencesRepository.markXtreamTextImportApplied(providerId, generation)
            }
        }
        val finalResult = if (provider?.type == ProviderType.XTREAM_CODES && result is Result.Success && result.data.queued) {
            val jobs = awaitSettingsCatalogIndex(settingsOperations, providerId, setOf("MOVIE", "SERIES")) { job ->
                val label = appContext.getString(if (job.section == "MOVIE") R.string.settings_sync_option_movies else R.string.settings_sync_option_series)
                val stage = if (job.state in setOf("QUEUED", "STALE", "RETRY_WAIT")) R.string.settings_sync_section_queued
                    else R.string.settings_syncing_section
                uiState.update { it.copy(syncSectionLabel = label, syncProgress = appContext.getString(
                    R.string.settings_sync_index_progress, appContext.getString(stage, label),
                    java.text.NumberFormat.getIntegerInstance().format(job.indexedRows))) }
            }
            Result.success(ProviderSectionSyncResult(partial = result.data.partial || jobs.size != 2 || jobs.any { it.state !in setOf("SUCCESS", "COMPLETE") }))
        } else result
        uiState.update { state ->
            state.copy(
                isSyncing = false,
                syncProgress = null,
                syncingProviderName = null,
                syncStartedAt = 0L,
                syncSectionLabel = null,
                syncCanCancel = false,
                userMessage = when {
                    finalResult is Result.Error -> appContext.getString(R.string.settings_sync_failed, SettingsSyncNotices.failureText(appContext, finalResult.message))
                    finalResult is Result.Success && finalResult.data.partial -> appContext.getString(R.string.settings_sync_incomplete)
                    finalResult is Result.Success && !finalResult.data.queued -> appContext.getString(R.string.settings_sync_sections_success, appContext.getString(R.string.settings_sync_option_rebuild_index))
                    finalResult is Result.Loading -> appContext.getString(R.string.settings_sync_no_result)
                    else -> appContext.getString(R.string.settings_sync_section_queued, appContext.getString(R.string.settings_sync_option_rebuild_index))
                },
                syncWarningsByProvider = state.syncWarningsByProvider
            )
        }
    }

    fun deleteProvider(scope: CoroutineScope, providerId: Long, onSuccess: () -> Unit = {}) {
        scope.launch {
            uiState.update {
                it.copy(
                    isDeletingProvider = true,
                    deleteProviderProgressMessage = appContext.getString(R.string.settings_msg_delete_preparing),
                    deleteProviderProgressFraction = 0f
                )
            }
            when (val result = providerRepository.deleteProvider(providerId) { progress ->
                uiState.update {
                    it.copy(
                        deleteProviderProgressMessage = deleteProgressText(appContext, progress),
                        deleteProviderProgressFraction = progress.fraction
                    )
                }
            }) {
                is Result.Success -> {
                    val outcome = result.data
                    uiState.update {
                        it.copy(
                            isDeletingProvider = false,
                            deleteProviderProgressMessage = null,
                            deleteProviderProgressFraction = null,
                            userMessage = if (outcome.cleanupPending) {
                                appContext.getString(R.string.settings_msg_provider_library_deleted_cleanup)
                            } else {
                                appContext.getString(R.string.settings_msg_provider_deleted)
                            }
                        )
                    }
                    onSuccess()
                    runSuspendCatching { surfaceRefreshPort.refreshWatchNext() }
                    runSuspendCatching { surfaceRefreshPort.refreshRecommendations() }
                    runSuspendCatching { surfaceRefreshPort.refreshTvInputCatalog() }
                }
                is Result.Error -> uiState.update {
                    it.copy(
                        isDeletingProvider = false,
                        deleteProviderProgressMessage = null,
                        deleteProviderProgressFraction = null,
                        userMessage = appContext.getString(R.string.settings_msg_provider_delete_failed, result.message)
                    )
                }
                Result.Loading -> Unit
            }
        }
    }
}

private fun deleteProgressText(
    ctx: Context,
    progress: com.streamvault.domain.repository.ProviderDeleteProgress
): String {
    return when (progress.step) {
        com.streamvault.domain.repository.ProviderDeleteStep.PREPARING -> ctx.getString(R.string.settings_msg_delete_preparing)
        com.streamvault.domain.repository.ProviderDeleteStep.REMOVING_GUIDE_ENTRIES -> ctx.resources.getQuantityString(R.plurals.settings_msg_delete_removing_guide, progress.count, progress.count)
        com.streamvault.domain.repository.ProviderDeleteStep.REMOVING_CHANNELS -> ctx.resources.getQuantityString(R.plurals.settings_msg_delete_removing_channels, progress.count, progress.count)
        com.streamvault.domain.repository.ProviderDeleteStep.REMOVING_MOVIES -> ctx.resources.getQuantityString(R.plurals.settings_msg_delete_removing_movies, progress.count, progress.count)
        com.streamvault.domain.repository.ProviderDeleteStep.REMOVING_SERIES -> ctx.resources.getQuantityString(R.plurals.settings_msg_delete_removing_series, progress.count, progress.count)
        com.streamvault.domain.repository.ProviderDeleteStep.REMOVING_PROVIDER_RECORD -> ctx.getString(R.string.settings_msg_delete_removing_record)
        com.streamvault.domain.repository.ProviderDeleteStep.LIBRARY_REMOVED -> ctx.getString(R.string.settings_msg_delete_library_removed)
        com.streamvault.domain.repository.ProviderDeleteStep.FINALIZING_CLEANUP -> ctx.getString(R.string.settings_msg_delete_finalizing)
        com.streamvault.domain.repository.ProviderDeleteStep.DELETED_CLEANUP_CONTINUES -> ctx.getString(R.string.settings_msg_provider_library_deleted_cleanup)
        com.streamvault.domain.repository.ProviderDeleteStep.DELETED_CLEANUP_PENDING -> ctx.getString(R.string.settings_msg_delete_cleanup_pending)
        null -> ctx.getString(R.string.settings_msg_delete_preparing)
    }
}

enum class SettingsProviderSyncMode {
    SYNC_NOW,
    REBUILD_INDEX
}
