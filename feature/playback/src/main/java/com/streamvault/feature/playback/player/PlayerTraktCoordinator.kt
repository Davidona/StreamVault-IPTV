package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Series
import com.streamvault.domain.trakt.*
import com.streamvault.domain.trakt.TraktFeaturePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class TraktPlaybackEligibility { SUPPORTED, LIVE, CATCH_UP, OTHER }

enum class PlayerTraktTrackingStatus {
    HIDDEN,
    NOT_SUPPORTED,
    NO_MATCH,
    STARTING,
    TRACKING,
    PAUSED,
    FAILED,
    SENT,
}

/** Trakt marks a title as watched when a stop reports at least this much. */
private const val TRAKT_WATCHED_PERCENT = 80.0

private const val SHOW_LOOKUP_RETRY_MS = 30_000L
private const val SHOW_LOOKUP_MAX_RETRY_MS = 10 * 60_000L

/** [isLookupPending]: the show is still being looked up, so it is too early to say "no match". */
data class PlayerTraktEpisode(
    val identity: TraktMediaIdentity.EpisodeId?,
    val isLookupPending: Boolean = false,
)

/** One worker, a bounded transition queue, and no queued position ticks. */
class PlayerTraktCoordinator @Inject constructor(
    private val account: TraktAccount,
    private val scrobbler: TraktScrobbler,
    private val featurePreferences: TraktFeaturePreferences,
    private val scope: CoroutineScope,
    private val showLookup: TraktShowLookup,
) {
    constructor(
        account: TraktAccount,
        scrobbler: TraktScrobbler,
        featurePreferences: TraktFeaturePreferences,
        scope: CoroutineScope,
    ) : this(account, scrobbler, featurePreferences, scope, NoShowLookup)

    constructor(account: TraktAccount, scrobbler: TraktScrobbler, scope: CoroutineScope) : this(
        account,
        scrobbler,
        object : TraktFeaturePreferences {
            override val scrobblingEnabled = flowOf(true)
            override suspend fun setScrobblingEnabled(enabled: Boolean) = Unit
            override val historySyncEnabled = flowOf(true)
            override suspend fun setHistorySyncEnabled(enabled: Boolean) = Unit
        },
        scope,
    )

    private object NoShowLookup : TraktShowLookup {
        override suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long? = null
        override suspend fun findShowForTracking(title: String, year: Int): Long? = null
    }

    private class ShowLookup {
        var job: Job? = null
        var answered = false
        var tmdbId: Long? = null
        var failures = 0
        var retryAtMs = 0L
    }

    private data class Observation(val generation: Long, val identity: TraktMediaIdentity?,
        val phase: TraktPlaybackPhase, val position: Long, val duration: Long)
    private val observations = Channel<Observation>(32, BufferOverflow.DROP_OLDEST)
    private var sourceSession = Long.MIN_VALUE
    private var connected = false
    @Volatile private var scrobblingEnabled = true
    private var generation = 0L
    @Volatile private var latest: Observation? = null
    @Volatile private var remoteMedia: TraktMediaIdentity? = null
    private var failedStart: TraktMediaIdentity? = null
    private val mutableStatus = MutableStateFlow(PlayerTraktTrackingStatus.HIDDEN)
    val status: StateFlow<PlayerTraktTrackingStatus> = mutableStatus.asStateFlow()
    private val planner = TraktScrobblePlanner()
    private var terminalStatus: PlayerTraktTrackingStatus? = null
    private val preferenceJob: Job
    /** By series row, for as long as the player lives, so the next episode reuses the answer. */
    private val showLookups = mutableMapOf<Long, ShowLookup>()
    internal var clockMs: () -> Long = { System.nanoTime() / 1_000_000 }

    init {
        preferenceJob = scope.launch {
            featurePreferences.scrobblingAllowed.collect { enabled ->
                val previous = scrobblingEnabled
                scrobblingEnabled = enabled
                if (previous && !enabled) synchronized(this@PlayerTraktCoordinator) {
                    latest?.let { active ->
                        val paused = active.copy(phase = TraktPlaybackPhase.STOPPED)
                        latest = paused
                        observations.trySend(paused)
                        mutableStatus.value = PlayerTraktTrackingStatus.HIDDEN
                    }
                }
            }
        }
        scope.launch {
            try {
                account.load()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
            }
            for (observation in observations) {
                val events = planner.observe(observation.generation, observation.identity,
                    observation.phase, observation.position, observation.duration)
                for (event in events) {
                    if (event.action != TraktScrobbleAction.STOP && latest?.generation != observation.generation) continue
                    // A queued start may still be waiting behind another request when the user
                    // disables scrobbling. Do not begin a new remote session after that choice.
                    // Read the choice itself for a start: the collected copy may not have arrived yet.
                    if (event.action == TraktScrobbleAction.START &&
                        (!scrobblingEnabled || !featurePreferences.scrobblingAllowed.first())
                    ) continue
                    // A skipped/failed start must not later create watched history via stop. A failed
                    // one is tried once more when a viewing ends as watched, so it is not lost.
                    if (event.action != TraktScrobbleAction.START && remoteMedia != event.media) {
                        if (!startAgain(event)) continue
                    }
                    // Turning tracking off ends an active remote session without making a stop
                    // request that could turn a high-progress title into watched history.
                    val outgoing = if (!scrobblingEnabled && event.action == TraktScrobbleAction.STOP) {
                        event.copy(action = TraktScrobbleAction.PAUSE)
                    } else event
                    val outcome = send(outgoing)
                    if (event.action == TraktScrobbleAction.START) {
                        if (outcome == TraktScrobbleOutcome.SENT) remoteMedia = event.media
                        failedStart = event.media.takeIf { outcome == TraktScrobbleOutcome.FAILED }
                    }
                    if (event.action == TraktScrobbleAction.STOP) {
                        remoteMedia = null
                        failedStart = null
                    }
                    publishOutcome(observation.generation, event.action, outcome)
                }
            }
        }
    }

    /**
     * The identity playback may report for [episode]. A series without a TMDb id is looked up on
     * Trakt in the background, by exact title and year only; nothing is sent while Trakt is not
     * connected or tracking is off. Returns at once, so call it again on later ticks.
     */
    @Synchronized
    fun episodeIdentity(series: Series, episode: Episode): PlayerTraktEpisode {
        if ((series.tmdbId ?: 0L) > 0L) {
            return PlayerTraktEpisode(TraktMediaIdentityResolver.episode(series, episode))
        }
        val unmatched = PlayerTraktEpisode(null)
        // Season, number and owner must be usable, or the show id would not help.
        if (TraktMediaIdentityResolver.episode(series.copy(tmdbId = 1L), episode) == null) return unmatched
        if (!account.state.value.connected || !scrobblingEnabled) return unmatched
        val term = traktShowSearchTerm(
            series.name,
            series.releaseDate?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2099 },
        )
        val year = term.year ?: return unmatched
        val lookup = showLookups.getOrPut(series.id) { ShowLookup() }
        if (lookup.answered) {
            return PlayerTraktEpisode(lookup.tmdbId?.let {
                TraktMediaIdentityResolver.episode(series.copy(tmdbId = it), episode)
            })
        }
        if (lookup.job?.isActive != true && clockMs() >= lookup.retryAtMs) {
            lookup.job = scope.launch { lookUpShow(lookup, term.title, year) }
        }
        return PlayerTraktEpisode(null, isLookupPending = true)
    }

    private suspend fun lookUpShow(lookup: ShowLookup, title: String, year: Int) {
        try {
            // The collected copy of the choice may not have arrived yet.
            if (!featurePreferences.scrobblingAllowed.first()) return
            val tmdbId = showLookup.findShowForTracking(title, year)
            synchronized(this) {
                lookup.tmdbId = tmdbId
                lookup.answered = true
            }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            // Not an answer: try again later, waiting longer after each failure.
            synchronized(this) {
                val wait = SHOW_LOOKUP_RETRY_MS shl lookup.failures.coerceAtMost(5)
                lookup.failures++
                lookup.retryAtMs = clockMs() + wait.coerceAtMost(SHOW_LOOKUP_MAX_RETRY_MS)
            }
        }
    }

    private suspend fun send(event: TraktScrobbleEvent): TraktScrobbleOutcome = try {
        scrobbler.send(event)
    } catch (failure: Exception) {
        if (failure is CancellationException) throw failure
        // Optional tracking must never crash playback or retry an ambiguous write.
        TraktScrobbleOutcome.FAILED
    }

    /** True when the start behind [stop] had failed and is now accepted. A repeated start adds no history. */
    private suspend fun startAgain(stop: TraktScrobbleEvent): Boolean {
        if (stop.action != TraktScrobbleAction.STOP || failedStart != stop.media ||
            stop.progress < TRAKT_WATCHED_PERCENT ||
            !scrobblingEnabled || !featurePreferences.scrobblingAllowed.first()
        ) return false
        failedStart = null
        if (send(stop.copy(action = TraktScrobbleAction.START)) != TraktScrobbleOutcome.SENT) return false
        remoteMedia = stop.media
        return true
    }

    @Synchronized
    fun report(session: Long, identity: TraktMediaIdentity?, phase: TraktPlaybackPhase,
        positionMs: Long, durationMs: Long,
        eligibility: TraktPlaybackEligibility = TraktPlaybackEligibility.SUPPORTED,
        isLookupPending: Boolean = false) {
        if (session < sourceSession) return
        val isConnected = account.state.value.connected
        val isTrackingEnabled = scrobblingEnabled
        val previous = latest
        val changedSession = session != sourceSession || connected != isConnected
        if (changedSession) {
            // Preserve the most recent old position before accepting a new item's position.
            previous?.copy(phase = if (previous.phase == TraktPlaybackPhase.ENDED)
                TraktPlaybackPhase.ENDED else TraktPlaybackPhase.STOPPED)?.let { observations.trySend(it) }
            generation++
            terminalStatus = null
        }
        sourceSession = session
        connected = isConnected
        val observation = Observation(
            generation,
            identity.takeIf { isConnected && isTrackingEnabled && eligibility == TraktPlaybackEligibility.SUPPORTED },
            phase,
            positionMs,
            durationMs,
        )
        latest = observation
        updateVisibleStatus(identity, phase, durationMs, isConnected, eligibility, isTrackingEnabled,
            isLookupPending)
        val durationBecameAvailable = (previous?.duration ?: 0L) <= 0L && durationMs > 0L
        if (changedSession || previous?.identity != observation.identity || previous?.phase != phase || durationBecameAvailable) {
            observations.trySend(observation)
        }
    }

    @Synchronized
    private fun updateVisibleStatus(
        identity: TraktMediaIdentity?,
        phase: TraktPlaybackPhase,
        durationMs: Long,
        isConnected: Boolean,
        eligibility: TraktPlaybackEligibility,
        isTrackingEnabled: Boolean,
        isLookupPending: Boolean,
    ) {
        val next = when {
            // Trakt is optional; account setup belongs in settings, never over playback.
            !isTrackingEnabled || !isConnected -> PlayerTraktTrackingStatus.HIDDEN
            eligibility != TraktPlaybackEligibility.SUPPORTED -> PlayerTraktTrackingStatus.NOT_SUPPORTED
            identity == null && isLookupPending -> PlayerTraktTrackingStatus.HIDDEN
            identity == null -> PlayerTraktTrackingStatus.NO_MATCH
            terminalStatus != null -> terminalStatus!!
            phase == TraktPlaybackPhase.STOPPED || phase == TraktPlaybackPhase.ENDED -> mutableStatus.value
            remoteMedia == identity && phase == TraktPlaybackPhase.PAUSED -> PlayerTraktTrackingStatus.PAUSED
            remoteMedia == identity -> PlayerTraktTrackingStatus.TRACKING
            phase == TraktPlaybackPhase.PLAYING && durationMs > 0L -> PlayerTraktTrackingStatus.STARTING
            phase == TraktPlaybackPhase.BUFFERING -> PlayerTraktTrackingStatus.STARTING
            else -> PlayerTraktTrackingStatus.HIDDEN
        }
        mutableStatus.value = next
    }

    @Synchronized
    private fun publishOutcome(
        eventGeneration: Long,
        action: TraktScrobbleAction,
        outcome: TraktScrobbleOutcome,
    ) {
        if (generation != eventGeneration) return
        if (!scrobblingEnabled || !account.state.value.connected) {
            mutableStatus.value = PlayerTraktTrackingStatus.HIDDEN
            return
        }
        val next = when (outcome) {
            TraktScrobbleOutcome.SENT -> when (action) {
                TraktScrobbleAction.START -> PlayerTraktTrackingStatus.TRACKING
                TraktScrobbleAction.PAUSE -> PlayerTraktTrackingStatus.PAUSED
                TraktScrobbleAction.STOP -> PlayerTraktTrackingStatus.SENT
            }
            TraktScrobbleOutcome.DUPLICATE -> PlayerTraktTrackingStatus.SENT
            TraktScrobbleOutcome.DISCONNECTED -> PlayerTraktTrackingStatus.HIDDEN
            TraktScrobbleOutcome.UNMATCHED -> PlayerTraktTrackingStatus.NO_MATCH
            TraktScrobbleOutcome.FAILED -> PlayerTraktTrackingStatus.FAILED
        }
        if (next == PlayerTraktTrackingStatus.FAILED ||
            next == PlayerTraktTrackingStatus.NO_MATCH ||
            next == PlayerTraktTrackingStatus.HIDDEN) {
            terminalStatus = next
        }
        mutableStatus.value = next
    }

    @Synchronized
    fun close() {
        preferenceJob.cancel()
        showLookups.values.forEach { it.job?.cancel() }
        latest?.copy(phase = TraktPlaybackPhase.STOPPED)?.let { observations.trySend(it) }
        observations.close()
    }
}
