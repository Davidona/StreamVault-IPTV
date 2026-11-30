package com.streamvault.feature.live.epg

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EpgGuideAnchorRestoreTest {
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60 * 1000L

    @Test
    fun `no saved anchor opens on now`() {
        assertThat(EpgViewModel.restorableGuideAnchor(null, now)).isNull()
    }

    @Test
    fun `zero or negative anchors are ignored`() {
        assertThat(EpgViewModel.restorableGuideAnchor(0L, now)).isNull()
        assertThat(EpgViewModel.restorableGuideAnchor(-5L, now)).isNull()
    }

    @Test
    fun `an anchor close to now is restored`() {
        assertThat(EpgViewModel.restorableGuideAnchor(now, now)).isEqualTo(now)
        assertThat(EpgViewModel.restorableGuideAnchor(now - 2 * hour, now)).isEqualTo(now - 2 * hour)
        assertThat(EpgViewModel.restorableGuideAnchor(now + 30 * 60 * 1000L, now)).isEqualTo(now + 30 * 60 * 1000L)
    }

    @Test
    fun `an anchor exactly on the window edges is still restored`() {
        val oldest = now - EpgViewModel.LOOKAHEAD_MS
        val newest = now + EpgViewModel.LOOKBACK_MS

        assertThat(EpgViewModel.restorableGuideAnchor(oldest, now)).isEqualTo(oldest)
        assertThat(EpgViewModel.restorableGuideAnchor(newest, now)).isEqualTo(newest)
    }

    @Test
    fun `an anchor one millisecond outside the window is dropped`() {
        assertThat(EpgViewModel.restorableGuideAnchor(now - EpgViewModel.LOOKAHEAD_MS - 1, now)).isNull()
        assertThat(EpgViewModel.restorableGuideAnchor(now + EpgViewModel.LOOKBACK_MS + 1, now)).isNull()
    }

    @Test
    fun `tomorrow chosen days ago no longer applies`() {
        val savedTomorrow = now - 3 * 24 * hour + 24 * hour

        assertThat(EpgViewModel.restorableGuideAnchor(savedTomorrow, now)).isNull()
    }

    @Test
    fun `tomorrow chosen today is dropped because it would not show the current time`() {
        assertThat(EpgViewModel.restorableGuideAnchor(now + 24 * hour, now)).isNull()
    }
}
