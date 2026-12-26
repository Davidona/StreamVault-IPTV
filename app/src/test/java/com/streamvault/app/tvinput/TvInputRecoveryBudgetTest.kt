package com.streamvault.app.tvinput

import androidx.media3.common.PlaybackException
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.playback.LiveMpegTsEndRecovery
import com.streamvault.player.playback.StartupRefreshGate
import org.junit.Test

class TvInputRecoveryBudgetTest {
    private val live = StreamInfo("http://fixture.test/raw.ts", playbackContentKind = PlaybackContentKind.LIVE)
    private val network = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
    private val endRecovery = LiveMpegTsEndRecovery()
    private val budget = TvInputRecoveryBudget(endRecovery, LiveMpegTsEndRecovery())

    @Test fun `a few network retries, only for live streams and network errors`() {
        val vod = live.copy(playbackContentKind = PlaybackContentKind.ON_DEMAND)
        assertThat(budget.networkRetryDelayMs(vod, network)).isNull()
        assertThat(budget.networkRetryDelayMs(live, PlaybackException.ERROR_CODE_DECODING_FAILED)).isNull()
        repeat(3) { assertThat(budget.networkRetryDelayMs(live, network)).isNotNull() }
        assertThat(budget.networkRetryDelayMs(live, network)).isNull()
    }

    @Test fun `sustained healthy playback gives the recoveries out again`() {
        assertThat(endRecovery.onEnded(0L, eligible = true)).isTrue()
        var now = 0L
        while (endRecovery.evaluate(now, canResume = true, hasActiveTransfers = false) !=
            StartupRefreshGate.Action.READY
        ) now += 500L
        repeat(3) { budget.networkRetryDelayMs(live, network) }

        repeat(91) { second -> budget.onTick(now + second * 1_000L, healthy = true) }

        assertThat(endRecovery.onEnded(now + 100_000L, eligible = true)).isTrue()
        assertThat(budget.networkRetryDelayMs(live, network)).isNotNull()
    }
}
