package com.streamvault.player.playback

/** Limits audio renderer restarts without resetting the budget on each reprepare. */
internal class AudioRendererRecoveryPolicy(
    private val cooldownMs: Long = 15_000L,
    private val stableIntervalMs: Long = 5 * 60_000L,
    private val maxAttemptsPerMedia: Int = 2
) {
    private var mediaId: String? = null
    private var attempts = 0
    private var lastAttemptAtMs = Long.MIN_VALUE

    fun reset() {
        mediaId = null
        attempts = 0
        lastAttemptAtMs = Long.MIN_VALUE
    }

    fun shouldRecover(currentMediaId: String, nowMs: Long): Boolean {
        if (mediaId != currentMediaId) {
            mediaId = currentMediaId
            attempts = 0
            lastAttemptAtMs = Long.MIN_VALUE
        }
        if (lastAttemptAtMs != Long.MIN_VALUE && nowMs - lastAttemptAtMs >= stableIntervalMs) {
            attempts = 0
        }
        if (attempts >= maxAttemptsPerMedia) return false
        if (lastAttemptAtMs != Long.MIN_VALUE && nowMs - lastAttemptAtMs < cooldownMs) return false
        attempts++
        lastAttemptAtMs = nowMs
        return true
    }
}

internal const val AUDIO_SINK_PROGRESS_CHECK_MS = 4_000L
internal const val AUDIO_SINK_MIN_PROGRESS_MS = 1_000L

/**
 * Further AudioSink errors seen during the check window that mean the sink is still failing.
 * A dead AudioTrack reports an error on every write retry while video keeps advancing on its own clock.
 */
internal const val AUDIO_SINK_PERSISTENT_ERROR_COUNT = 2

/**
 * After an AudioSink error: true when playback demonstrably continued and the sink stopped failing,
 * so no player recreate is needed. Position progress alone is not enough, because video can keep
 * advancing while the audio sink is dead, which would leave silent playback.
 */
internal fun audioSinkPlaybackHealthy(
    playWhenReady: Boolean,
    isReady: Boolean,
    isPlaying: Boolean,
    positionDeltaMs: Long,
    sinkErrorsDuringCheck: Int = 0
): Boolean = !playWhenReady || (
    isReady && isPlaying &&
        positionDeltaMs >= AUDIO_SINK_MIN_PROGRESS_MS &&
        sinkErrorsDuringCheck < AUDIO_SINK_PERSISTENT_ERROR_COUNT
    )
