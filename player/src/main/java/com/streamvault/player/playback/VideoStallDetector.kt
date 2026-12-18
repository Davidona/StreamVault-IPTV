package com.streamvault.player.playback

import android.os.SystemClock
import androidx.media3.common.C
import com.streamvault.player.PlaybackState

class VideoStallDetector(
    // Monotonic: an NTP step of the wall clock must not look like minutes without a frame.
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val initialGraceMs: Long = 8_000L,
    private val stallThresholdMs: Long = 5_000L,
    private val bufferingStallThresholdMs: Long = 8_000L,
    private val minPositionAdvanceMs: Long = 1_500L,
    private val inputStarvedBufferMs: Long = INPUT_STARVED_BUFFER_MS
) {
    private var startedAtMs: Long = 0L
    private var lastFrameAtMs: Long = 0L
    private var firstFramePositionMs: Long = 0L
    private var lastPositionMs: Long = 0L
    private var lastPositionCheckMs: Long = 0L
    private var stalled = false
    private var bufferingReserveHighWaterMs: Long? = null
    private var lastBufferingProgressAtMs: Long? = null
    private var lastMediaLoadCompletedAtMs: Long? = null
    /** First video load completed since the last progress mark: when decoder input reappeared. */
    private var firstMediaLoadAfterProgressAtMs: Long? = null
    /** Last frame, refill growth or evaluation resume: anything that restarts the silence window. */
    private var lastProgressMarkAtMs: Long = 0L
    /** Set while the caller had stall evaluation switched off (load retry owns recovery). */
    private var evaluationSuspended = false
    private var evaluationResumedAtMs: Long? = null

    /**
     * True while the last evaluation saw BUFFERING with no media to decode: an (almost) empty
     * buffer and no media load completed during the silence. That is a network/source wait,
     * which the load-error and live-window retry paths own; it is not a decoder stall.
     */
    @get:Synchronized
    var isWaitingForInput: Boolean = false
        private set

    @Synchronized
    fun restartAfterRecoveryAttempt() {
        startedAtMs = nowMs()
        lastPositionCheckMs = startedAtMs
        lastProgressMarkAtMs = startedAtMs
        stalled = false
        clearBufferingProgress()
        // Retain lastFrameAtMs: a seek attempt is not evidence of a rendered frame.
    }

    @Synchronized
    fun reset() {
        val now = nowMs()
        startedAtMs = now
        lastFrameAtMs = 0L
        firstFramePositionMs = 0L
        lastPositionMs = 0L
        lastPositionCheckMs = now
        stalled = false
        isWaitingForInput = false
        lastMediaLoadCompletedAtMs = null
        firstMediaLoadAfterProgressAtMs = null
        lastProgressMarkAtMs = now
        evaluationSuspended = false
        evaluationResumedAtMs = null
        clearBufferingProgress()
    }

    @Synchronized
    fun onVideoFrameRendered(currentPositionMs: Long = 0L) {
        if (lastFrameAtMs <= 0L) {
            firstFramePositionMs = currentPositionMs.coerceAtLeast(0L)
        }
        lastFrameAtMs = nowMs()
        lastProgressMarkAtMs = lastFrameAtMs
        stalled = false
    }

    /** A media chunk for the video (or muxed) track finished loading: input reached the decoder side. */
    @Synchronized
    fun onMediaLoadCompleted() {
        val now = nowMs()
        lastMediaLoadCompletedAtMs = now
        val first = firstMediaLoadAfterProgressAtMs
        if (first == null || first <= lastProgressMarkAtMs) firstMediaLoadAfterProgressAtMs = now
    }

    @Synchronized
    fun lastVideoFrameAgoMs(): Long {
        val frameAt = lastFrameAtMs
        return if (frameAt <= 0L) 0L else (nowMs() - frameAt).coerceAtLeast(0L)
    }

    @Synchronized
    fun shouldReportStall(
        playbackState: PlaybackState,
        isPlaying: Boolean,
        playbackStarted: Boolean,
        currentPositionMs: Long,
        bufferedDurationMs: Long,
        playWhenReady: Boolean = isPlaying,
        recoverBufferingStalls: Boolean = false,
        recoverReadyStalls: Boolean = true,
        recoverPositionAdvancingReadyStalls: Boolean = true,
        recoverFrameSilentReadyStalls: Boolean = false,
        deferReporting: Boolean = false
    ): Boolean {
        val now = nowMs()
        val playbackRequested = isPlaying || playWhenReady
        val canEvaluateReadyStall = recoverReadyStalls && playbackState == PlaybackState.READY
        val canEvaluateBufferingStall = recoverBufferingStalls && playbackState == PlaybackState.BUFFERING
        isWaitingForInput = false
        if ((!canEvaluateReadyStall && !canEvaluateBufferingStall) || !playbackRequested || !playbackStarted) {
            lastPositionMs = currentPositionMs
            lastPositionCheckMs = now
            stalled = false
            clearBufferingProgress()
            evaluationSuspended = true
            return false
        }
        if (evaluationSuspended) {
            // Evaluation was off (typically a load retry after a timeout) and the refill baseline
            // was dropped. Frame silence from before the pause proves nothing about the decoder:
            // give the resumed evaluation a full window, measured from now.
            evaluationSuspended = false
            evaluationResumedAtMs = now
            lastProgressMarkAtMs = now
        }
        if (canEvaluateBufferingStall) {
            val previousReserve = bufferingReserveHighWaterMs
            if (previousReserve == null || bufferedDurationMs > previousReserve) {
                bufferingReserveHighWaterMs = bufferedDurationMs
                // A first observation is only a baseline. Later growth proves active refill;
                // frame silence is expected while load control waits for enough media.
                if (previousReserve != null) {
                    lastBufferingProgressAtMs = now
                    lastProgressMarkAtMs = now
                }
            }
        } else {
            clearBufferingProgress()
        }
        if (deferReporting) {
            // Observe refill throughout startup grace, but do not consume a one-shot stall
            // that the caller cannot handle yet. Keep frame and progress clocks intact.
            stalled = false
            return false
        }
        if (now - startedAtMs < initialGraceMs) return false
        if (canEvaluateBufferingStall) {
            val frameAtMs = if (lastFrameAtMs <= 0L) startedAtMs else lastFrameAtMs
            val lastProgressAtMs = maxOf(
                frameAtMs,
                lastBufferingProgressAtMs ?: frameAtMs,
                evaluationResumedAtMs ?: frameAtMs
            )
            val frameSilent = now - lastProgressAtMs >= bufferingStallThresholdMs
            val firstMediaAtMs = firstMediaLoadAfterProgressAtMs
            val mediaArrivedDuringSilence = firstMediaAtMs != null && firstMediaAtMs > lastProgressAtMs
            if (frameSilent && bufferedDurationMs <= inputStarvedBufferMs) {
                if (!mediaArrivedDuringSilence) {
                    // Nothing is waiting to be decoded, so a silent decoder proves nothing about the
                    // decoder. Re-evaluate once media arrives: buffer growth restarts the window.
                    isWaitingForInput = true
                    stalled = false
                    return false
                }
                if (now - firstMediaAtMs!! < MEDIA_ARRIVAL_SETTLE_MS) {
                    // Media just arrived; the sampled reserve can lag the load by a stats tick.
                    stalled = false
                    return false
                }
            }
            if (frameSilent && !stalled) {
                stalled = true
                return true
            }
            if (!frameSilent) stalled = false
            return false
        }
        if (lastFrameAtMs <= 0L) return false
        val frameSilent = now - lastFrameAtMs >= stallThresholdMs
        val requestedButNotAdvancing = playWhenReady && !isPlaying && frameSilent
        val frameSilentReadyRecovery = recoverFrameSilentReadyStalls && frameSilent
        if (!requestedButNotAdvancing && !frameSilentReadyRecovery && bufferedDurationMs <= 1_000L) {
            lastPositionMs = currentPositionMs
            lastPositionCheckMs = now
            stalled = false
            return false
        }
        if (
            !requestedButNotAdvancing &&
            !frameSilentReadyRecovery &&
            currentPositionMs - firstFramePositionMs < minPositionAdvanceMs
        ) {
            return false
        }

        val positionAdvanced = currentPositionMs - lastPositionMs >= minPositionAdvanceMs
        val checkWindowElapsed = now - lastPositionCheckMs >= minPositionAdvanceMs
        if (checkWindowElapsed) {
            lastPositionMs = currentPositionMs
            lastPositionCheckMs = now
        }

        val nextStalled = (
            frameSilentReadyRecovery ||
                requestedButNotAdvancing ||
                recoverPositionAdvancingReadyStalls && positionAdvanced
            ) && frameSilent
        if (nextStalled && !stalled) {
            stalled = true
            return true
        }
        if (!frameSilent) stalled = false
        return false
    }

    private companion object {
        /** At or below this reserve the decoder has (almost) nothing to work on. */
        const val INPUT_STARVED_BUFFER_MS = 1_000L

        /** How long arrived media may leave the sampled reserve looking empty before it counts. */
        const val MEDIA_ARRIVAL_SETTLE_MS = 2_000L
    }

    private fun clearBufferingProgress() {
        bufferingReserveHighWaterMs = null
        lastBufferingProgressAtMs = null
    }
}

/**
 * Media chunks that feed the video decoder: HLS main (muxed) or video renditions, progressive and
 * DASH/SS video chunks. Playlist, audio-rendition and subtitle loads are not video input.
 */
internal fun isVideoInputLoad(dataType: Int, trackType: Int): Boolean =
    dataType == C.DATA_TYPE_MEDIA &&
        trackType != C.TRACK_TYPE_AUDIO &&
        trackType != C.TRACK_TYPE_TEXT &&
        trackType != C.TRACK_TYPE_METADATA &&
        trackType != C.TRACK_TYPE_IMAGE
