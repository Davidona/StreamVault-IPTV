package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DecoderMode
import org.junit.Test

class PlayerDecoderModeRestoreTest {

    @Test
    fun `preferred modes are reapplied after a software fallback`() {
        val engineCalls = mutableListOf<Pair<DecoderMode, DecoderMode>>()
        val diagnosticsCalls = mutableListOf<Pair<DecoderMode, DecoderMode>>()

        val restored = restorePreferredDecoderModesAfterSoftwareFallback(
            softwareFallbackActive = true,
            preferredAudioMode = DecoderMode.AUTO,
            preferredVideoMode = DecoderMode.HARDWARE,
            setEngineModes = { a, v -> engineCalls += a to v },
            updateDiagnostics = { a, v -> diagnosticsCalls += a to v }
        )

        assertThat(restored).isTrue()
        assertThat(engineCalls).containsExactly(DecoderMode.AUTO to DecoderMode.HARDWARE)
        assertThat(diagnosticsCalls).containsExactly(DecoderMode.AUTO to DecoderMode.HARDWARE)
    }

    @Test
    fun `nothing changes when no software fallback happened`() {
        var calls = 0

        val restored = restorePreferredDecoderModesAfterSoftwareFallback(
            softwareFallbackActive = false,
            preferredAudioMode = DecoderMode.AUTO,
            preferredVideoMode = DecoderMode.AUTO,
            setEngineModes = { _, _ -> calls++ },
            updateDiagnostics = { _, _ -> calls++ }
        )

        assertThat(restored).isFalse()
        assertThat(calls).isEqualTo(0)
    }
}
