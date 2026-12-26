package com.streamvault.domain.streamcheck

import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class ChannelCheckKey(val providerId: Long, val channelId: Long)

val Channel.streamCheckKey: ChannelCheckKey get() = ChannelCheckKey(providerId, id)

sealed interface ChannelCheckState {
    data object Checking : ChannelCheckState

    /** A look found a problem; it is only reported if another look agrees. */
    data object Rechecking : ChannelCheckState

    sealed interface Verdict : ChannelCheckState

    data class Working(val quality: StreamQuality) : Verdict
    data object AudioOnly : Verdict
    data class BlackScreen(val quality: StreamQuality) : Verdict
    data class NotWorking(val failure: StreamFailure) : Verdict

    /** The check could not tell, so the channel is not blamed. */
    data class Unknown(val failure: StreamFailure) : Verdict
}

/** Finished results among a set of channels. Audio-only counts as working, a black screen as a problem. */
data class ChannelCheckTally(val working: Int = 0, val problems: Int = 0, val unknown: Int = 0)

fun Map<ChannelCheckKey, ChannelCheckState>.tally(channels: List<Channel>): ChannelCheckTally =
    channels.fold(ChannelCheckTally()) { tally, channel ->
        when (this[channel.streamCheckKey]) {
            is ChannelCheckState.Working, ChannelCheckState.AudioOnly -> tally.copy(working = tally.working + 1)
            is ChannelCheckState.BlackScreen, is ChannelCheckState.NotWorking -> tally.copy(problems = tally.problems + 1)
            is ChannelCheckState.Unknown -> tally.copy(unknown = tally.unknown + 1)
            ChannelCheckState.Checking, ChannelCheckState.Rechecking, null -> tally
        }
    }

/** [checked] channels of the running check have a final result, out of [total]. */
data class ChannelCheckProgress(val checked: Int, val total: Int)

/**
 * Checks channels one at a time and keeps the results for the app session, so Search and Sports share them.
 *
 * Built to avoid false alarms: a channel is only called broken or black when two separate looks, some time apart,
 * both say so, and answers that may be about the account rather than the channel ([StreamFailure.isInconclusive],
 * [StreamFailure.needsWorkingSibling]) end as [ChannelCheckState.Unknown].
 *
 * One stream at a time, with a pause in between, because most accounts allow a single connection. A check never
 * takes a connection that playback or a recording needs.
 */
@Singleton
class ChannelStreamChecker internal constructor(
    private val source: ChannelStreamSource,
    private val probe: ChannelStreamProbe,
    private val recordingManager: RecordingManager,
    private val playbackSessions: LivePlaybackSessionRegistry,
    private val clockMs: () -> Long
) {
    @Inject
    constructor(
        source: ChannelStreamSource,
        probe: ChannelStreamProbe,
        recordingManager: RecordingManager,
        playbackSessions: LivePlaybackSessionRegistry
    ) : this(source, probe, recordingManager, playbackSessions, { System.nanoTime() / 1_000_000L })

    private class Look(val channel: Channel) {
        val key = channel.streamCheckKey
        val problems = mutableListOf<StreamProbeOutcome>()
        var dueAtMs = 0L
    }

    private val _states = MutableStateFlow<Map<ChannelCheckKey, ChannelCheckState>>(emptyMap())
    val states: StateFlow<Map<ChannelCheckKey, ChannelCheckState>> = _states.asStateFlow()

    private val _ranking = MutableStateFlow<Map<ChannelCheckKey, ChannelCheckState.Verdict>>(emptyMap())

    /**
     * The verdicts as they were when the last check ended, for sorting lists. Unlike [states] it does not change while
     * a check runs, so channels do not move under the user's focus after every result.
     */
    val ranking: StateFlow<Map<ChannelCheckKey, ChannelCheckState.Verdict>> = _ranking.asStateFlow()

    private val _progress = MutableStateFlow<ChannelCheckProgress?>(null)

    /** Null while no check runs. */
    val progress: StateFlow<ChannelCheckProgress?> = _progress.asStateFlow()

    private val checkedAtMs = mutableMapOf<ChannelCheckKey, Long>()
    private val lock = Any()
    private var activeJob: Job? = null

    /** Checks [channels] in order, replacing any check that is still running. */
    fun start(scope: CoroutineScope, channels: List<Channel>) {
        synchronized(lock) {
            val previous = activeJob
            activeJob = scope.launch {
                previous?.cancelAndJoin()
                run(channels.distinctBy { it.streamCheckKey })
            }
        }
    }

    /** Stops the running check and closes its stream. Finished results stay. */
    fun stop() {
        synchronized(lock) { activeJob }?.cancel()
    }

    /** Forgets results too old to trust: a dead or black channel may be back, an event channel may have started. */
    fun dropStaleResults() {
        val now = clockMs()
        val stale = synchronized(lock) {
            checkedAtMs.filterValues { now - it >= RESULT_LIFETIME_MS }.keys.toSet().also(checkedAtMs::minusAssign)
        }
        if (stale.isEmpty()) return
        _states.update { it - stale }
        _ranking.update { it - stale }
    }

    private suspend fun run(channels: List<Channel>) {
        if (channels.isEmpty()) return
        val before = _states.value
        val fresh = ArrayDeque(channels.map(::Look))
        val rechecks = ArrayDeque<Look>()
        var checked = 0
        _progress.value = ChannelCheckProgress(0, channels.size)
        try {
            while (fresh.isNotEmpty() || rechecks.isNotEmpty()) {
                // Every channel gets a first look before any gets a second: results show up sooner, and by then other
                // channels have shown whether the account works and whether this device can read frames.
                val look = fresh.removeFirstOrNull() ?: rechecks.removeFirst()
                val waitMs = look.dueAtMs - clockMs()
                if (waitMs > 0L) delay(waitMs)

                // Checked before every look: a recording can start while the check runs.
                if (!hasFreeConnection(look.channel.providerId)) {
                    setVerdict(look.key, ChannelCheckState.Unknown(StreamFailure.PROVIDER_BUSY))
                    _progress.value = ChannelCheckProgress(++checked, channels.size)
                    continue
                }
                if (look.problems.isEmpty()) setState(look.key, ChannelCheckState.Checking)
                val outcome = lookAt(look.channel)
                val verdict = verdictFor(look, outcome)
                if (verdict == null) {
                    setState(look.key, ChannelCheckState.Rechecking)
                    look.dueAtMs = clockMs() + RECHECK_DELAY_MS
                    rechecks.addLast(look)
                } else {
                    setVerdict(look.key, verdict)
                    _progress.value = ChannelCheckProgress(++checked, channels.size)
                }
                if (fresh.isNotEmpty() || rechecks.isNotEmpty()) delay(pauseAfter(outcome))
            }
        } finally {
            // Channels without a new verdict go back to what was known before this check.
            _states.update { states ->
                states.mapNotNull { (key, state) ->
                    if (state is ChannelCheckState.Verdict) key to state else before[key]?.let { key to it }
                }.toMap()
            }
            _ranking.value = buildMap {
                _states.value.forEach { (key, state) -> if (state is ChannelCheckState.Verdict) put(key, state) }
            }
            _progress.value = null
        }
    }

    private suspend fun lookAt(channel: Channel): StreamProbeOutcome {
        var opened: StreamInfo? = null
        return try {
            val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                source.resolve(channel).also { if (it is Result.Success) opened = it.data }
            }
            when (val stream = resolved) {
                is Result.Success -> probe.probe(stream.data)
                // The portal or plugin gave no link. That can be the account as well as the channel.
                is Result.Error -> StreamProbeOutcome.Failed(StreamFailure.REFUSED)
                Result.Loading, null -> StreamProbeOutcome.Failed(StreamFailure.TIMED_OUT)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            StreamProbeOutcome.Failed(StreamFailure.DEVICE_UNSUPPORTED)
        } finally {
            opened?.let(::release)
        }
    }

    /** Leaves the address the player is on: stopping it would end the player's session too. */
    private fun release(streamInfo: StreamInfo) {
        if (playbackSessions.current.value?.url != streamInfo.url) source.release(streamInfo)
    }

    /**
     * False when playback, split screen and recordings already use every connection the provider
     * reported. A live preview does not stand in the way of a check the user asked for: it stops.
     */
    private suspend fun hasFreeConnection(providerId: Long): Boolean {
        val limit = recordingManager.getProviderConnectionLimit(providerId) ?: return true
        val used = recordingManager.getActiveRecordingConnections(providerId).size +
            playbackSessions.playerConnections(providerId)
        val previews = playbackSessions.previewConnections(providerId)
        if (used - previews >= limit) return false
        if (used >= limit) playbackSessions.yieldPreviews(providerId)
        return true
    }

    /** The final result, or null when the channel needs another look. */
    private fun verdictFor(look: Look, outcome: StreamProbeOutcome): ChannelCheckState.Verdict? {
        when (outcome) {
            StreamProbeOutcome.AudioOnly -> return ChannelCheckState.AudioOnly
            is StreamProbeOutcome.Video ->
                if (outcome.picture == StreamPicture.VISIBLE || outcome.picture == StreamPicture.UNVERIFIED) {
                    return ChannelCheckState.Working(outcome.quality)
                }
            is StreamProbeOutcome.Failed -> Unit
        }
        look.problems += outcome
        val blackLooks = look.problems.count { it is StreamProbeOutcome.Video && it.picture == StreamPicture.BLACK }
        val failures = look.problems.filterIsInstance<StreamProbeOutcome.Failed>().map { it.failure }
        val channelFailures = failures.filterNot { it.isInconclusive }
        return when {
            blackLooks >= LOOKS_TO_CONFIRM ->
                ChannelCheckState.BlackScreen(look.problems.filterIsInstance<StreamProbeOutcome.Video>().last().quality)
            channelFailures.size >= LOOKS_TO_CONFIRM -> failedVerdict(look.key, channelFailures)
            failures.size - channelFailures.size >= LOOKS_TO_CONFIRM ->
                ChannelCheckState.Unknown(failures.last { it.isInconclusive })
            look.problems.size >= MAX_LOOKS && outcome is StreamProbeOutcome.Video && failures.isEmpty() ->
                ChannelCheckState.Working(outcome.quality)
            look.problems.size >= MAX_LOOKS -> ChannelCheckState.Unknown(failures.last())
            else -> null
        }
    }

    private fun failedVerdict(key: ChannelCheckKey, failures: List<StreamFailure>): ChannelCheckState.Verdict {
        val ambiguous = failures.firstOrNull { it.needsWorkingSibling }
        return if (ambiguous == null || providerWorks(key.providerId)) {
            ChannelCheckState.NotWorking(failures.last())
        } else {
            ChannelCheckState.Unknown(ambiguous)
        }
    }

    private fun providerWorks(providerId: Long): Boolean =
        _states.value.any { (key, state) -> key.providerId == providerId && state.provesProvider }

    private val ChannelCheckState.provesProvider: Boolean
        get() = this is ChannelCheckState.Working || this is ChannelCheckState.BlackScreen || this is ChannelCheckState.AudioOnly

    private fun setState(key: ChannelCheckKey, state: ChannelCheckState) = _states.update { it + (key to state) }

    private fun setVerdict(key: ChannelCheckKey, verdict: ChannelCheckState.Verdict) {
        synchronized(lock) { checkedAtMs[key] = clockMs() }
        _states.update { states ->
            val updated = states + (key to verdict)
            if (!verdict.provesProvider) return@update updated
            // The account works after all, so refusals seen before this channel were about those channels.
            updated.mapValues { (other, state) ->
                if (other.providerId == key.providerId && state is ChannelCheckState.Unknown && state.failure.needsWorkingSibling) {
                    ChannelCheckState.NotWorking(state.failure)
                } else {
                    state
                }
            }
        }
    }

    private fun pauseAfter(outcome: StreamProbeOutcome): Long {
        val failure = (outcome as? StreamProbeOutcome.Failed)?.failure
        // The provider may still be counting the stream that was just closed.
        val mayBeConnectionLimit = failure == StreamFailure.PROVIDER_BUSY || failure?.needsWorkingSibling == true
        return if (mayBeConnectionLimit) PAUSE_AFTER_REFUSAL_MS else PAUSE_MS
    }

    internal companion object {
        const val LOOKS_TO_CONFIRM = 2
        const val MAX_LOOKS = 3
        const val RECHECK_DELAY_MS = 15_000L
        const val PAUSE_MS = 750L
        const val PAUSE_AFTER_REFUSAL_MS = 5_000L
        const val RESOLVE_TIMEOUT_MS = 20_000L
        const val RESULT_LIFETIME_MS = 30L * 60L * 1_000L
    }
}
