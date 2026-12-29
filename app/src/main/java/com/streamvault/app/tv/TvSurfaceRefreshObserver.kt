package com.streamvault.app.tv

import android.util.Log
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.ContinueWatchingResult
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.domain.util.runSuspendCatching
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

/**
 * Refreshes Watch Next and the launcher rows when something they show changes inside the app: a title removed
 * from or added to Continue watching, marked watched, history cleared, content locked or hidden, or another
 * provider made active.
 */
@Singleton
class TvSurfaceRefreshObserver @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    playbackHistoryRepository: PlaybackHistoryRepository,
    private val parentalGate: TvSurfaceParentalGate,
    private val watchNextManager: WatchNextManager,
    private val launcherRecommendationsManager: LauncherRecommendationsManager
) {
    private val getContinueWatching = GetContinueWatching(playbackHistoryRepository)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            tvSurfaceChanges(
                providerIds = surfaceProviderIds(),
                shelf = { ids ->
                    getContinueWatching(providerIds = ids, limit = SHELF_LIMIT).map { result ->
                        check(result is ContinueWatchingResult.Items) { "Continue watching unavailable" }
                        result.items
                    }
                },
                visibility = parentalGate::catalogVisibility
            ).collect {
                runSuspendCatching { watchNextManager.refreshWatchNext() }
                    .onFailure { Log.w(TAG, "Watch Next refresh failed", it) }
                runSuspendCatching { launcherRecommendationsManager.refreshRecommendations(force = true) }
                    .onFailure { Log.w(TAG, "Launcher row refresh failed", it) }
            }
        }
    }

    /** The active provider, plus the members of an active combined source. */
    private fun surfaceProviderIds(): Flow<Set<Long>> = combine(
        providerRepository.getActiveProvider().map { it?.id },
        combinedM3uRepository.getActiveLiveSource()
    ) { activeId, source ->
        val members = if (source is ActiveLiveSource.CombinedM3uSource) {
            combinedM3uRepository.getProfile(source.profileId)?.members.orEmpty()
                .filter { it.enabled }
                .map { it.providerId }
        } else {
            emptyList()
        }
        (listOfNotNull(activeId) + members).toSet()
    }

    private companion object {
        const val TAG = "TvSurfaceRefresh"
        const val SHELF_LIMIT = 100
    }
}

/**
 * One emission per real change, never for the state at subscription (the startup refresh covers that). Positions
 * and times are left out on purpose: a playing title saves them every few seconds.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal fun tvSurfaceChanges(
    providerIds: Flow<Set<Long>>,
    shelf: (Set<Long>) -> Flow<List<PlaybackHistory>>,
    visibility: (Long) -> Flow<Any>,
    debounceMillis: Long = 2_000L
): Flow<Any> = providerIds
    .distinctUntilChanged()
    .flatMapLatest { ids ->
        if (ids.isEmpty()) {
            flowOf(Triple(ids, emptySet<String>(), emptyList<Any>()))
        } else {
            combine(
                shelf(ids).map { items -> items.mapTo(mutableSetOf(), ::shelfKey) as Set<String> },
                combine(ids.map(visibility)) { it.toList() }
            ) { entries, rules -> Triple(ids, entries, rules) }
        }
    }
    .retryWhen { _, _ ->
        delay(5_000)
        true
    }
    .distinctUntilChanged()
    .drop(1)
    .debounce(debounceMillis)

private fun shelfKey(history: PlaybackHistory): String =
    "${history.providerId}:${history.contentType.name}:${history.contentId}:" +
        "${history.resumePositionMs > 0L}:${history.totalDurationMs > 0L}"
