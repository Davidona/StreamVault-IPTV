package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test

@UnstableApi
class AudioPathWatchdogTest {

    private var clockMs = 1_000L
    private fun newWatchdog() = AudioPathWatchdog(
        nowMs = { clockMs },
        detectionWindowMs = 2_800L,
        silenceWindowMs = 3_000L,
        escalationCooldownMs = 3_000L,
        minVideoAdvanceMs = 1_500L,
        minSilentPcmBuffers = 10
    )

    private fun eval(
        wd: AudioPathWatchdog,
        positionMs: Long,
        hasAudioGroups: Boolean = true,
        hasSelectedTrack: Boolean = true,
        bypassFocus: Boolean = false,
        hasFocus: Boolean = true,
        volume: Float = 1f,
        isMuted: Boolean = false
    ) = wd.evaluate(
        playbackReady = true,
        isPlaying = true,
        playWhenReady = true,
        isMuted = isMuted,
        hasAudioGroupsInMedia = hasAudioGroups,
        hasSelectedAudioTrack = hasSelectedTrack,
        currentPositionMs = positionMs,
        bypassAudioFocus = bypassFocus,
        hasAudioFocus = hasFocus,
        playerVolume = volume
    )

    @Test
    fun `missing audio renderer escalates from L0 to L1`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m1", resetEscalation = true)

        assertThat(eval(wd, positionMs = 0L, hasSelectedTrack = false).action)
            .isEqualTo(AudioWatchdogAction.NONE)

        clockMs += 2_900L
        val decision = eval(wd, positionMs = 2_000L, hasSelectedTrack = false)
        assertThat(decision.action).isEqualTo(AudioWatchdogAction.ESCALATE_LEVEL_1)
        assertThat(decision.verdict).isEqualTo(AudioWatchdogVerdict.NO_AUDIO_RENDERER)
        assertThat(wd.escalationLevel).isEqualTo(AudioEscalationLevel.LEVEL_1_FFMPEG_STEREO)
    }

    @Test
    fun `audio track stall while video advances escalates to L1`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m2", resetEscalation = true)
        wd.onAudioEnabled()
        wd.onAudioTrackInitialized()

        eval(wd, positionMs = 0L)
        clockMs += 3_000L
        val decision = eval(wd, positionMs = 2_500L)
        assertThat(decision.action).isEqualTo(AudioWatchdogAction.ESCALATE_LEVEL_1)
        assertThat(decision.verdict).isEqualTo(AudioWatchdogVerdict.AUDIO_TRACK_STALL)
    }

    @Test
    fun `all zero PCM buffers over silence window trigger DIGITAL_PCM_SILENCE escalation`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m3", resetEscalation = true)
        wd.onAudioEnabled()
        wd.onAudioTrackInitialized()
        wd.onAudioPositionAdvancing()

        val silentPcm16 = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        assertThat(hasNonZeroPcmSample(silentPcm16, 0, 64, C.ENCODING_PCM_16BIT)).isFalse()

        eval(wd, positionMs = 0L)
        repeat(10) {
            wd.onPcmBufferObserved(hasNonZeroPcmSample(silentPcm16, 0, 64, C.ENCODING_PCM_16BIT))
        }
        clockMs += 3_100L
        val decision = eval(wd, positionMs = 2_500L)
        assertThat(decision.action).isEqualTo(AudioWatchdogAction.ESCALATE_LEVEL_1)
        assertThat(decision.verdict).isEqualTo(AudioWatchdogVerdict.DIGITAL_PCM_SILENCE)
    }

    @Test
    fun `non zero PCM sample disarms silence detector to avoid quiet scene false positives`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m4", resetEscalation = true)
        wd.onAudioEnabled()
        wd.onAudioTrackInitialized()
        wd.onAudioPositionAdvancing()

        val loudPcm16 = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        loudPcm16.putShort(8, 1200)
        assertThat(hasNonZeroPcmSample(loudPcm16, 0, 64, C.ENCODING_PCM_16BIT)).isTrue()
        assertThat(loudPcm16.position()).isEqualTo(0)
        assertThat(loudPcm16.limit()).isEqualTo(64)

        wd.onPcmBufferObserved(true)
        assertThat(wd.needsPcmEnergyProbe()).isFalse()

        eval(wd, positionMs = 0L)
        clockMs += 4_000L
        assertThat(eval(wd, positionMs = 3_500L).action).isEqualTo(AudioWatchdogAction.NONE)
    }

    @Test
    fun `stuck volume zero and focus loss heal once then escalate`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m5", resetEscalation = true)
        wd.onAudioEnabled()
        wd.onAudioPositionAdvancing()

        eval(wd, positionMs = 0L, volume = 0f, hasFocus = false)
        clockMs += 3_000L
        val heal = eval(wd, positionMs = 2_000L, volume = 0f, hasFocus = false)
        assertThat(heal.action).isEqualTo(AudioWatchdogAction.HEAL_FOCUS_AND_VOLUME)
        assertThat(heal.verdict).isEqualTo(AudioWatchdogVerdict.FOCUS_OR_VOLUME_STUCK)

        clockMs += 3_000L
        val escalated = eval(wd, positionMs = 4_500L, volume = 0f, hasFocus = false)
        assertThat(escalated.action).isEqualTo(AudioWatchdogAction.ESCALATE_LEVEL_1)
        assertThat(escalated.verdict).isEqualTo(AudioWatchdogVerdict.FOCUS_OR_VOLUME_STUCK)
    }

    @Test
    fun `monotonic escalation L0 to L1 to L2 obeys cooldown and anti-loop exhaustion guard`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m6", resetEscalation = true)

        // L0 -> L1
        eval(wd, positionMs = 0L, hasSelectedTrack = false)
        clockMs += 3_000L
        assertThat(eval(wd, positionMs = 2_000L, hasSelectedTrack = false).action)
            .isEqualTo(AudioWatchdogAction.ESCALATE_LEVEL_1)

        // Cooldown blocks immediate L1 -> L2
        eval(wd, positionMs = 2_000L, hasSelectedTrack = false)
        clockMs += 2_900L
        assertThat(eval(wd, positionMs = 4_000L, hasSelectedTrack = false).action)
            .isEqualTo(AudioWatchdogAction.NONE)

        // Past cooldown: L1 -> L2
        clockMs += 200L
        val l2 = eval(wd, positionMs = 4_500L, hasSelectedTrack = false)
        assertThat(l2.action).isEqualTo(AudioWatchdogAction.ESCALATE_LEVEL_2)
        assertThat(wd.escalationLevel).isEqualTo(AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO)

        // Exhausted: never loops past L2
        eval(wd, positionMs = 4_500L, hasSelectedTrack = false)
        clockMs += 10_000L
        assertThat(eval(wd, positionMs = 10_000L, hasSelectedTrack = false).action)
            .isEqualTo(AudioWatchdogAction.NONE)
    }

    @Test
    fun `forceLevel2 and resetToNominal update escalation state`() {
        val wd = newWatchdog()
        wd.onMediaPrepared("m7", resetEscalation = true)
        wd.forceLevel2()
        assertThat(wd.escalationLevel).isEqualTo(AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO)

        eval(wd, positionMs = 0L, hasSelectedTrack = false)
        clockMs += 5_000L
        assertThat(eval(wd, positionMs = 3_000L, hasSelectedTrack = false).action)
            .isEqualTo(AudioWatchdogAction.NONE)

        wd.resetToNominal()
        assertThat(wd.escalationLevel).isEqualTo(AudioEscalationLevel.LEVEL_0_NOMINAL)
    }

    @Test
    fun `hasNonZeroPcmSample detects PCM float signal and ignores zero and non-finite`() {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.putFloat(0, 0f)
        buf.putFloat(4, Float.NaN)
        assertThat(hasNonZeroPcmSample(buf, 0, 8, C.ENCODING_PCM_FLOAT)).isFalse()

        buf.putFloat(8, 0.25f)
        assertThat(hasNonZeroPcmSample(buf, 0, 16, C.ENCODING_PCM_FLOAT)).isTrue()
        assertThat(buf.position()).isEqualTo(0)
        assertThat(buf.limit()).isEqualTo(16)
    }
}
