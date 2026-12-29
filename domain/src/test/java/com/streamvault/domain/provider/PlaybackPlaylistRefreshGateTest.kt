package com.streamvault.domain.provider

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PlaybackPlaylistRefreshGateTest {
    private var now = 1_000_000L

    private fun gate(cooldownMillis: Long = 60_000L) = PlaybackPlaylistRefreshGate().apply {
        clock = { now }
        this.cooldownMillis = cooldownMillis
    }

    @Test
    fun `successful refresh is debounced within provider cooldown`() = runTest {
        val gate = gate()
        var calls = 0

        val first = gate.refresh(7L) { calls++; true }
        val second = gate.refresh(7L) { calls++; true }

        assertThat(first).isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        assertThat(second).isEqualTo(PlaybackPlaylistRefreshOutcome.DEBOUNCED)
        assertThat(calls).isEqualTo(1)

        now += 60_001L
        val third = gate.refresh(7L) { calls++; true }
        assertThat(third).isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `failed refresh is debounced and does not hammer the provider`() = runTest {
        val gate = gate()
        var calls = 0

        val first = gate.refresh(7L) { calls++; false }
        val second = gate.refresh(7L) { calls++; true }

        assertThat(first).isEqualTo(PlaybackPlaylistRefreshOutcome.FAILED)
        assertThat(second).isEqualTo(PlaybackPlaylistRefreshOutcome.DEBOUNCED)
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `concurrent failures coalesce into one provider download`() = runTest {
        val gate = gate()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0

        val first = async {
            gate.refresh(7L) {
                calls++
                started.complete(Unit)
                release.await()
                true
            }
        }
        started.await()
        val second = async {
            gate.refresh(7L) { calls++; true }
        }
        runCurrent()
        release.complete(Unit)

        val outcomes = listOf(first.await(), second.await())
        assertThat(calls).isEqualTo(1)
        assertThat(outcomes).containsExactly(
            PlaybackPlaylistRefreshOutcome.REFRESHED,
            PlaybackPlaylistRefreshOutcome.COALESCED
        )
    }

    @Test
    fun `providers are debounced independently`() = runTest {
        val gate = gate()
        var calls = 0

        assertThat(gate.refresh(1L) { calls++; true }).isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        assertThat(gate.refresh(2L) { calls++; true }).isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `force bypasses cooldown but joins an in-flight refresh`() = runTest {
        val gate = gate()
        var calls = 0
        assertThat(gate.refresh(7L) { calls++; true }).isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        assertThat(gate.refresh(7L, force = true) { calls++; true })
            .isEqualTo(PlaybackPlaylistRefreshOutcome.REFRESHED)
        assertThat(calls).isEqualTo(2)
    }
}
