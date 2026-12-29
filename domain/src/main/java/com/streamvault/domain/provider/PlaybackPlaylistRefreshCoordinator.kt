package com.streamvault.domain.provider

import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class PlaybackPlaylistRefreshOutcome {
    REFRESHED,
    COALESCED,
    DEBOUNCED,
    FAILED,
    NOT_APPLICABLE
}

/**
 * Provider-scoped debounce and in-flight coalescing for playlist refreshes triggered while a
 * player recovers from an expired stream URL. Concurrent failures for one provider share one
 * download, and repeated failures inside the cooldown do not hit the provider again.
 */
@Singleton
class PlaybackPlaylistRefreshGate @Inject constructor() {
    internal var clock: () -> Long = System::currentTimeMillis
    internal var cooldownMillis: Long = DEFAULT_COOLDOWN_MILLIS

    private val mutex = Mutex()
    private val inFlight = mutableMapOf<Long, CompletableDeferred<Boolean>>()
    private val lastAttemptAt = mutableMapOf<Long, Long>()

    suspend fun refresh(
        providerId: Long,
        force: Boolean = false,
        action: suspend () -> Boolean
    ): PlaybackPlaylistRefreshOutcome {
        var existing: CompletableDeferred<Boolean>? = null
        var leader: CompletableDeferred<Boolean>? = null
        var debounced = false
        mutex.withLock {
            val active = inFlight[providerId]
            if (active != null) {
                existing = active
            } else {
                val now = clock()
                val last = lastAttemptAt[providerId]
                if (!force && last != null && now - last in 0 until cooldownMillis) {
                    debounced = true
                } else {
                    lastAttemptAt[providerId] = now
                    val deferred = CompletableDeferred<Boolean>()
                    inFlight[providerId] = deferred
                    leader = deferred
                }
            }
        }
        if (debounced) return PlaybackPlaylistRefreshOutcome.DEBOUNCED
        existing?.let { active ->
            return if (active.await()) {
                PlaybackPlaylistRefreshOutcome.COALESCED
            } else {
                PlaybackPlaylistRefreshOutcome.FAILED
            }
        }
        val deferred = leader ?: return PlaybackPlaylistRefreshOutcome.FAILED
        val succeeded = try {
            action()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                complete(providerId, deferred, success = false)
            }
            throw cancelled
        } catch (_: Exception) {
            false
        }
        complete(providerId, deferred, succeeded)
        return if (succeeded) {
            PlaybackPlaylistRefreshOutcome.REFRESHED
        } else {
            PlaybackPlaylistRefreshOutcome.FAILED
        }
    }

    private suspend fun complete(providerId: Long, deferred: CompletableDeferred<Boolean>, success: Boolean) {
        mutex.withLock { inFlight.remove(providerId) }
        deferred.complete(success)
    }

    companion object {
        internal const val DEFAULT_COOLDOWN_MILLIS = 60_000L
    }
}

/** Refreshes a tokenized M3U provider's playlist once per failure burst, coalescing callers. */
@Singleton
class PlaybackPlaylistRefreshCoordinator @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val gate: PlaybackPlaylistRefreshGate
) {
    suspend fun refreshM3uPlaylist(
        providerId: Long,
        force: Boolean = false
    ): PlaybackPlaylistRefreshOutcome {
        if (providerId <= 0L) return PlaybackPlaylistRefreshOutcome.NOT_APPLICABLE
        val provider = try {
            providerRepository.getProvider(providerId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return PlaybackPlaylistRefreshOutcome.FAILED
        } ?: return PlaybackPlaylistRefreshOutcome.NOT_APPLICABLE
        if (provider.type != ProviderType.M3U) return PlaybackPlaylistRefreshOutcome.NOT_APPLICABLE
        return gate.refresh(providerId, force) {
            when (providerRepository.refreshPlaylistForPlaybackFailure(providerId)) {
                is Result.Success -> true
                is Result.Error -> false
                Result.Loading -> false
            }
        }
    }
}
