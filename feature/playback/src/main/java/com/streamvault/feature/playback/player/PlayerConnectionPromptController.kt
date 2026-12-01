package com.streamvault.feature.playback.player

import com.streamvault.domain.manager.ConnectionBlocker
import com.streamvault.domain.manager.ConnectionChange
import com.streamvault.domain.manager.ScheduledRecordingConflict
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.ProviderConnectionInUseException
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.Result
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Seconds a due scheduled recording waits for the viewer before it takes the connection. */
internal const val SCHEDULED_CONFLICT_COUNTDOWN_SECONDS = 20

/**
 * A provider connection-limit decision the viewer has to make. Plain data so the dialog and the
 * tests share one description; channel names are what the dialog prints.
 */
internal sealed interface PlayerConnectionPrompt {
    val playingChannelName: String
    val targetChannelName: String
    val limit: Int

    /** Zapping from [playingChannelName] to [targetChannelName] would drop a running recording. */
    data class ZapBlockedByRecording(
        override val playingChannelName: String,
        override val targetChannelName: String,
        override val limit: Int,
        val recordingChannelNames: List<String>,
        val recordingIds: List<String>
    ) : PlayerConnectionPrompt

    /** Recording [targetChannelName] needs the connection that [playingChannelName] is using. */
    data class RecordNeedsSwitch(
        override val playingChannelName: String,
        override val targetChannelName: String,
        override val limit: Int
    ) : PlayerConnectionPrompt

    /** A scheduled recording of [targetChannelName] is due; [secondsRemaining] until it takes over. */
    data class ScheduledRecordingStarting(
        val recordingId: String,
        override val playingChannelName: String,
        override val targetChannelName: String,
        override val limit: Int,
        val secondsRemaining: Int
    ) : PlayerConnectionPrompt
}

/**
 * Maps the outcome of a manual recording start to the "switch and record" prompt: only a failure
 * carrying [ProviderConnectionInUseException] needs the viewer's decision.
 */
internal fun connectionInUsePromptFor(
    result: Result<RecordingItem>,
    targetChannelName: String,
    playingChannelName: String
): PlayerConnectionPrompt.RecordNeedsSwitch? {
    val failure = (result as? Result.Error)?.exception as? ProviderConnectionInUseException ?: return null
    return PlayerConnectionPrompt.RecordNeedsSwitch(
        playingChannelName = playingChannelName,
        targetChannelName = targetChannelName,
        limit = failure.limit
    )
}

/**
 * Owns the connection-limit dialog state of the player: zap-vs-recording conflicts, "record another
 * channel" and a scheduled recording that is due while something else plays. The view model supplies
 * the actual player actions as callbacks, which keeps this class free of Android and unit-testable.
 */
internal class PlayerConnectionPromptController(
    private val scope: CoroutineScope,
    private val recordings: PlayerRecordingCoordinator,
    private val countdownSeconds: Int = SCHEDULED_CONFLICT_COUNTDOWN_SECONDS,
    private val tick: suspend () -> Unit = { delay(1_000L) }
) {
    private val _prompt = MutableStateFlow<PlayerConnectionPrompt?>(null)
    val prompt: StateFlow<PlayerConnectionPrompt?> = _prompt.asStateFlow()

    private var primaryAction: (() -> Unit)? = null
    private var secondaryAction: (() -> Unit)? = null
    private var countdownJob: Job? = null

    /**
     * Decides whether switching the player from [playingChannelId] to [target] has to ask first.
     * Returns the prompt when running recordings would lose their connection, null when the zap is
     * fine (it fits, the recording shares the target channel, or the provider limit is unknown).
     */
    suspend fun evaluateZap(
        playingProviderId: Long,
        playingChannelId: Long,
        playingChannelName: String,
        target: Channel,
        targetProviderId: Long
    ): PlayerConnectionPrompt.ZapBlockedByRecording? {
        val check = recordings.checkConnections(
            change = ConnectionChange.PlayChannel(targetProviderId, target.id),
            currentPlayback = LivePlaybackIdentity(playingProviderId, playingChannelId)
        )
        val limit = check.limit
        if (check.allowed || limit == null) return null
        if (check.blockedBy != ConnectionBlocker.RECORDINGS || check.connectionHoldingRecordings.isEmpty()) return null
        return PlayerConnectionPrompt.ZapBlockedByRecording(
            playingChannelName = playingChannelName,
            targetChannelName = target.name,
            limit = limit,
            recordingChannelNames = check.connectionHoldingRecordings.map { it.channelName }.distinct(),
            recordingIds = check.connectionHoldingRecordings.map { it.recordingId }
        )
    }

    /** Shows the zap conflict. [commit] performs the zap and runs only after the recordings stopped. */
    fun showZapConflict(
        prompt: PlayerConnectionPrompt.ZapBlockedByRecording,
        onStopFailed: () -> Unit,
        commit: () -> Unit
    ) {
        show(prompt, primary = { dismiss() }) {
            scope.launch {
                val stopped = prompt.recordingIds.map { recordings.stopRecording(it) }.all { it is Result.Success }
                dismiss()
                if (stopped) commit() else onStopFailed()
            }
        }
    }

    /** Shows "switch to the target and record"; [switchAndRecord] tunes the player and restarts the recording. */
    fun showRecordNeedsSwitch(prompt: PlayerConnectionPrompt.RecordNeedsSwitch, switchAndRecord: () -> Unit) {
        show(prompt, primary = {
            dismiss()
            switchAndRecord()
        }, secondary = { dismiss() })
    }

    /**
     * Shows the scheduled-recording prompt and starts its countdown. When it reaches zero the recording
     * wins: the player switches to the recording's channel through [switchToChannel].
     */
    fun showScheduledConflict(
        conflict: ScheduledRecordingConflict,
        playingChannelName: String,
        switchToChannel: suspend (Long) -> Unit
    ) {
        val initial = PlayerConnectionPrompt.ScheduledRecordingStarting(
            recordingId = conflict.recordingId,
            playingChannelName = playingChannelName,
            targetChannelName = conflict.recordingChannelName,
            limit = conflict.limit,
            secondsRemaining = countdownSeconds
        )
        fun decide(switchToRecording: Boolean) {
            if ((_prompt.value as? PlayerConnectionPrompt.ScheduledRecordingStarting)?.recordingId != conflict.recordingId) return
            dismiss()
            scope.launch {
                // Tune first so the player releases its connection before the recording opens its own.
                if (switchToRecording) switchToChannel(conflict.recordingChannelId)
                recordings.resolveScheduledConflict(conflict.recordingId, switchToRecording)
            }
        }
        show(initial, primary = { decide(true) }, secondary = { decide(false) })
        countdownJob = scope.launch {
            var remaining = countdownSeconds
            while (remaining > 0) {
                tick()
                remaining--
                _prompt.value = initial.copy(secondsRemaining = remaining)
            }
            decide(true)
        }
    }

    /** Primary CTA of the visible prompt. */
    fun confirmPrimary() {
        primaryAction?.invoke()
    }

    /** Secondary CTA of the visible prompt. */
    fun confirmSecondary() {
        secondaryAction?.invoke()
    }

    /**
     * Back: zap and record prompts leave everything as it was; the scheduled prompt answers "keep
     * watching" (the secondary), so a hidden countdown never switches the player later.
     */
    fun onBack() {
        when (_prompt.value) {
            null -> Unit
            is PlayerConnectionPrompt.ScheduledRecordingStarting -> confirmSecondary()
            else -> dismiss()
        }
    }

    fun dismiss() {
        countdownJob?.cancel()
        countdownJob = null
        primaryAction = null
        secondaryAction = null
        _prompt.value = null
    }

    private fun show(
        prompt: PlayerConnectionPrompt,
        primary: () -> Unit,
        secondary: () -> Unit = { dismiss() }
    ) {
        countdownJob?.cancel()
        countdownJob = null
        primaryAction = primary
        secondaryAction = secondary
        _prompt.value = prompt
    }
}
