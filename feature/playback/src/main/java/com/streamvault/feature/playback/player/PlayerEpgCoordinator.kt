package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val EPG_REFRESH_INTERVAL_MS = 30_000L
private const val REMOTE_EMPTY_BACKOFF_BASE_MS = 10 * 60_000L
private const val REMOTE_EMPTY_BACKOFF_MAX_MS = 60 * 60_000L
private const val REMOTE_REFRESH_LEAD_MS = 60_000L
private const val REMOTE_CACHE_MAX_ENTRIES = 64
private const val MILLIS_PER_DAY = 24 * 60 * 60 * 1000L
private const val EPG_MIN_HISTORY_DAYS = 1
private const val EPG_MAX_HISTORY_DAYS = 14

/** History window for the guide: at least 1 day, up to the channel catch-up days, capped at 14. */
internal fun epgHistoryDays(catchUpDays: Int): Int =
    catchUpDays.coerceIn(EPG_MIN_HISTORY_DAYS, EPG_MAX_HISTORY_DAYS)

/** Owns the refresh and fallback lifecycle for the player guide timeline. */
class PlayerEpgCoordinator internal constructor(
    private val epgRepository: EpgRepository,
    private val providerRepository: ProviderRepository,
    private val clock: () -> Long
) {
    @Inject
    constructor(
        epgRepository: EpgRepository,
        providerRepository: ProviderRepository
    ) : this(epgRepository, providerRepository, System::currentTimeMillis)

    /** Provider-native result cache; empty [programs] is a negative cache entry. */
    private class RemoteEntry(
        val programs: List<Program>,
        val nextFetchAt: Long,
        val consecutiveEmpty: Int
    )

    private val remoteCache = mutableMapOf<EpgRequestKey, RemoteEntry>()

    private data class RequestIdentity(
        val sessionId: Long,
        val requestKey: EpgRequestKey
    )

    private var activeRequest: RequestIdentity? = null
    private var refreshJob: Job? = null

    internal fun request(
        scope: CoroutineScope?,
        sessionId: Long,
        requestKey: EpgRequestKey,
        onPrograms: (List<Program>, Long) -> Unit,
        onClear: () -> Unit
    ) {
        val requestIdentity = RequestIdentity(sessionId = sessionId, requestKey = requestKey)
        if (requestIdentity == activeRequest && refreshJob?.isActive == true) return
        refreshJob?.cancel()
        activeRequest = requestIdentity
        refreshJob = scope?.launch {
            while (true) {
                val now = clock()
                val programs = resolvePrograms(requestKey, now)
                if (activeRequest != requestIdentity) return@launch
                if (programs.isEmpty()) {
                    onClear()
                } else {
                    onPrograms(programs, now)
                }
                delay(EPG_REFRESH_INTERVAL_MS)
            }
        }
    }

    internal fun clear(onClear: () -> Unit) {
        refreshJob?.cancel()
        refreshJob = null
        activeRequest = null
        onClear()
    }

    internal fun cancel() {
        refreshJob?.cancel()
        refreshJob = null
        activeRequest = null
    }

    private suspend fun resolvePrograms(requestKey: EpgRequestKey, now: Long): List<Program> {
        val localPrograms = epgRepository.getResolvedProgramsForPlaybackChannel(
            providerId = requestKey.providerId,
            internalChannelId = requestKey.internalChannelId,
            epgChannelId = requestKey.epgChannelId,
            streamId = requestKey.streamId,
            startTime = now - (epgHistoryDays(requestKey.catchUpDays) * MILLIS_PER_DAY),
            endTime = now + (6 * 60 * 60 * 1000L)
        )
        if (localPrograms.isNotEmpty()) return localPrograms
        if (requestKey.streamId <= 0L) return emptyList()

        val cached = remoteCache[requestKey]
        if (cached != null && now < cached.nextFetchAt) return cached.programs

        val previousEmpty = cached?.consecutiveEmpty ?: 0
        val fetched = when (
            val result = providerRepository.getProgramsForLiveStream(
                providerId = requestKey.providerId,
                streamId = requestKey.streamId,
                epgChannelId = requestKey.epgChannelId,
                limit = 12
            )
        ) {
            is Result.Success -> result.data.sortedBy { it.startTime }
            else -> emptyList()
        }
        if (remoteCache.size >= REMOTE_CACHE_MAX_ENTRIES && requestKey !in remoteCache) remoteCache.clear()
        remoteCache[requestKey] = if (fetched.isEmpty()) {
            val empties = previousEmpty + 1
            val backoff = (REMOTE_EMPTY_BACKOFF_BASE_MS shl (empties - 1).coerceAtMost(10))
                .coerceAtMost(REMOTE_EMPTY_BACKOFF_MAX_MS)
            RemoteEntry(emptyList(), now + backoff, empties)
        } else {
            RemoteEntry(fetched, nextRemoteRefreshAt(fetched, now), 0)
        }
        return fetched
    }

    /** Refresh remotely only near the end of the current programme (or when the next one starts). */
    private fun nextRemoteRefreshAt(programs: List<Program>, now: Long): Long {
        val current = programs.firstOrNull { it.startTime <= now && now < it.endTime }
        val target = current?.endTime?.minus(REMOTE_REFRESH_LEAD_MS)
            ?: programs.firstOrNull { it.startTime > now }?.startTime
            ?: (now + REMOTE_EMPTY_BACKOFF_BASE_MS)
        return target.coerceAtLeast(now + EPG_REFRESH_INTERVAL_MS)
    }
}
