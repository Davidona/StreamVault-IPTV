package com.streamvault.player.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer
import kotlin.math.abs

enum class AudioEscalationLevel { LEVEL_0_NOMINAL, LEVEL_1_FFMPEG_STEREO, LEVEL_2_SAFE_PCM16_STEREO }
enum class AudioWatchdogVerdict { OK, NO_AUDIO_RENDERER, AUDIO_TRACK_STALL, DIGITAL_PCM_SILENCE, FOCUS_OR_VOLUME_STUCK }
enum class AudioWatchdogAction { NONE, HEAL_FOCUS_AND_VOLUME, ESCALATE_LEVEL_1, ESCALATE_LEVEL_2 }

internal data class AudioWatchdogDecision(
    val action: AudioWatchdogAction,
    val verdict: AudioWatchdogVerdict,
    val nextLevel: AudioEscalationLevel
)

/**
 * Deterministic audio-path watchdog driven by the engine's existing tick loop (no timers/scopes).
 * Escalates monotonically L0 -> L1 -> L2 per mediaId with cooldown and anti-loop guards.
 */
internal class AudioPathWatchdog(
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val detectionWindowMs: Long = 2_800L,
    private val silenceWindowMs: Long = 3_000L,
    private val escalationCooldownMs: Long = 3_000L,
    private val minVideoAdvanceMs: Long = 1_500L,
    private val minSilentPcmBuffers: Int = 10
) {
    @Volatile
    var escalationLevel: AudioEscalationLevel = AudioEscalationLevel.LEVEL_0_NOMINAL
        private set

    @Volatile
    private var nonZeroPcmSeenForTrack: Boolean = false

    private var mediaId: String? = null
    private var windowStartMs: Long = 0L
    private var windowStartPositionMs: Long = 0L
    private var audioEnabled: Boolean = false
    private var positionAdvancingSeen: Boolean = false
    private var pcmBufferCount: Int = 0
    private var pcmFirstBufferAtMs: Long = 0L
    private var focusHealAttempted: Boolean = false
    private var lastEscalationAtMs: Long = Long.MIN_VALUE
    private var exhausted: Boolean = false

    @Synchronized
    fun onMediaPrepared(newMediaId: String?, resetEscalation: Boolean) {
        if (resetEscalation || mediaId != newMediaId) {
            escalationLevel = AudioEscalationLevel.LEVEL_0_NOMINAL
            exhausted = false
            lastEscalationAtMs = Long.MIN_VALUE
            mediaId = newMediaId
        }
        resetObservationWindow()
    }

    @Synchronized fun onAudioEnabled() { audioEnabled = true }
    @Synchronized fun onAudioDisabled() { audioEnabled = false; positionAdvancingSeen = false }
    @Synchronized fun onAudioPositionAdvancing() { positionAdvancingSeen = true }

    @Synchronized
    fun onAudioTrackInitialized() {
        positionAdvancingSeen = false
        pcmBufferCount = 0
        pcmFirstBufferAtMs = 0L
        nonZeroPcmSeenForTrack = false
    }

    @Synchronized
    fun onRouteChanged() {
        pcmBufferCount = 0
        pcmFirstBufferAtMs = 0L
        nonZeroPcmSeenForTrack = false
        windowStartMs = 0L
    }

    /** Fast lock-free check; disarms PCM scanning once audible audio is seen on this track/route. */
    fun needsPcmEnergyProbe(): Boolean = !nonZeroPcmSeenForTrack

    @Synchronized
    fun onPcmBufferObserved(nonZeroSampleFound: Boolean) {
        if (nonZeroSampleFound) {
            nonZeroPcmSeenForTrack = true
            return
        }
        if (pcmFirstBufferAtMs == 0L) pcmFirstBufferAtMs = nowMs()
        pcmBufferCount++
    }

    @Synchronized
    fun forceLevel2() {
        escalationLevel = AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO
        exhausted = true
        lastEscalationAtMs = nowMs()
        resetObservationWindow()
    }

    @Synchronized
    fun resetToNominal() {
        escalationLevel = AudioEscalationLevel.LEVEL_0_NOMINAL
        exhausted = false
        lastEscalationAtMs = Long.MIN_VALUE
        resetObservationWindow()
    }

    @Synchronized fun reset() { mediaId = null; resetToNominal() }

    @Synchronized
    fun evaluate(
        playbackReady: Boolean,
        isPlaying: Boolean,
        playWhenReady: Boolean,
        isMuted: Boolean,
        hasAudioGroupsInMedia: Boolean,
        hasSelectedAudioTrack: Boolean,
        currentPositionMs: Long,
        bypassAudioFocus: Boolean,
        hasAudioFocus: Boolean,
        playerVolume: Float
    ): AudioWatchdogDecision {
        val currentLevel = escalationLevel
        if (!playbackReady || !isPlaying || !playWhenReady || isMuted || !hasAudioGroupsInMedia) {
            windowStartMs = 0L
            return AudioWatchdogDecision(AudioWatchdogAction.NONE, AudioWatchdogVerdict.OK, currentLevel)
        }
        val now = nowMs()
        if (windowStartMs == 0L || currentPositionMs < windowStartPositionMs) {
            windowStartMs = now
            windowStartPositionMs = currentPositionMs
            return AudioWatchdogDecision(AudioWatchdogAction.NONE, AudioWatchdogVerdict.OK, currentLevel)
        }
        if (now - windowStartMs < detectionWindowMs || currentPositionMs - windowStartPositionMs < minVideoAdvanceMs) {
            return AudioWatchdogDecision(AudioWatchdogAction.NONE, AudioWatchdogVerdict.OK, currentLevel)
        }
        if (lastEscalationAtMs != Long.MIN_VALUE && now - lastEscalationAtMs < escalationCooldownMs) {
            return AudioWatchdogDecision(AudioWatchdogAction.NONE, AudioWatchdogVerdict.OK, currentLevel)
        }
        if ((!bypassAudioFocus && !hasAudioFocus) || playerVolume <= 0f) {
            if (!focusHealAttempted) {
                focusHealAttempted = true
                windowStartMs = now
                windowStartPositionMs = currentPositionMs
                return AudioWatchdogDecision(
                    AudioWatchdogAction.HEAL_FOCUS_AND_VOLUME,
                    AudioWatchdogVerdict.FOCUS_OR_VOLUME_STUCK,
                    currentLevel
                )
            }
            return escalate(AudioWatchdogVerdict.FOCUS_OR_VOLUME_STUCK, now)
        }
        if (!hasSelectedAudioTrack || !audioEnabled) {
            return escalate(AudioWatchdogVerdict.NO_AUDIO_RENDERER, now)
        }
        if (!positionAdvancingSeen) {
            return escalate(AudioWatchdogVerdict.AUDIO_TRACK_STALL, now)
        }
        val digitalSilence = !nonZeroPcmSeenForTrack && pcmBufferCount >= minSilentPcmBuffers &&
            pcmFirstBufferAtMs > 0L && (now - pcmFirstBufferAtMs) >= silenceWindowMs
        if (digitalSilence) return escalate(AudioWatchdogVerdict.DIGITAL_PCM_SILENCE, now)
        return AudioWatchdogDecision(AudioWatchdogAction.NONE, AudioWatchdogVerdict.OK, currentLevel)
    }

    private fun escalate(verdict: AudioWatchdogVerdict, now: Long): AudioWatchdogDecision {
        if (exhausted) return AudioWatchdogDecision(AudioWatchdogAction.NONE, verdict, escalationLevel)
        return when (escalationLevel) {
            AudioEscalationLevel.LEVEL_0_NOMINAL -> {
                escalationLevel = AudioEscalationLevel.LEVEL_1_FFMPEG_STEREO
                lastEscalationAtMs = now
                resetObservationWindow()
                AudioWatchdogDecision(AudioWatchdogAction.ESCALATE_LEVEL_1, verdict, escalationLevel)
            }
            AudioEscalationLevel.LEVEL_1_FFMPEG_STEREO -> {
                escalationLevel = AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO
                exhausted = true
                lastEscalationAtMs = now
                resetObservationWindow()
                AudioWatchdogDecision(AudioWatchdogAction.ESCALATE_LEVEL_2, verdict, escalationLevel)
            }
            AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO -> {
                exhausted = true
                AudioWatchdogDecision(AudioWatchdogAction.NONE, verdict, escalationLevel)
            }
        }
    }

    private fun resetObservationWindow() {
        windowStartMs = 0L; windowStartPositionMs = 0L
        audioEnabled = false; positionAdvancingSeen = false
        pcmBufferCount = 0; pcmFirstBufferAtMs = 0L
        nonZeroPcmSeenForTrack = false; focusHealAttempted = false
    }
}

@UnstableApi
internal class AudioPathWatchdogSink(
    private val delegate: AudioSink,
    private val watchdog: AudioPathWatchdog
) : AudioSink by delegate {
    private var isPcmInput: Boolean = false
    private var pcmEncoding: Int = C.ENCODING_INVALID

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        isPcmInput = audioSinkConfig.format.sampleMimeType == MimeTypes.AUDIO_RAW
        pcmEncoding = audioSinkConfig.format.pcmEncoding
        delegate.configure(audioSinkConfig)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val startPos = buffer.position()
        val handled = delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val endPos = buffer.position()
        if (isPcmInput && endPos > startPos && watchdog.needsPcmEnergyProbe()) {
            watchdog.onPcmBufferObserved(hasNonZeroPcmSample(buffer, startPos, endPos, pcmEncoding))
        }
        return handled
    }
}

/** Zero-allocation indexed peak scan; leaves buffer position and limit untouched. */
internal fun hasNonZeroPcmSample(buffer: ByteBuffer, startPos: Int, endPos: Int, pcmEncoding: Int): Boolean {
    if (endPos <= startPos) return false
    var i = startPos
    return when (pcmEncoding) {
        C.ENCODING_PCM_16BIT -> {
            while (i + 1 < endPos) { if (abs(buffer.getShort(i).toInt()) > 1) return true; i += 2 }
            false
        }
        C.ENCODING_PCM_FLOAT -> {
            while (i + 3 < endPos) { val s = buffer.getFloat(i); if (s.isFinite() && abs(s) > 1e-5f) return true; i += 4 }
            false
        }
        else -> {
            while (i < endPos) { if (buffer.get(i).toInt() != 0) return true; i++ }
            false
        }
    }
}
