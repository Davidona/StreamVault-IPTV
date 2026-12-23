package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.sports.provider.ProviderGameState
import com.streamvault.domain.sports.provider.ProviderGameStatus
import com.streamvault.feature.live.R
import org.junit.Test

class SportsStatusLabelsTest {
    @Test
    fun `provider codes are replaced by the label of the state`() {
        val finished = ProviderGameStatus(ProviderGameState.FINAL, period = "REGULAR", detail = "FINISHED")
        val live = ProviderGameStatus(ProviderGameState.LIVE, clock = "67'", period = "REGULAR", detail = "IN_PLAY")
        val scheduled = ProviderGameStatus(ProviderGameState.SCHEDULED, detail = "NS")

        assertThat(sportsStatusLine(finished))
            .isEqualTo(SportsStatusLine(R.string.live_sports_status_finished, emptyList()))
        assertThat(sportsStatusLine(live)).isEqualTo(SportsStatusLine(null, listOf("67'")))
        assertThat(sportsStatusLine(scheduled)).isEqualTo(SportsStatusLine(null, emptyList()))
    }

    @Test
    fun `the provider wording is kept when the state is unknown`() {
        val status = ProviderGameStatus(ProviderGameState.UNKNOWN, detail = "Toss delayed")

        assertThat(sportsStatusLine(status)).isEqualTo(SportsStatusLine(null, listOf("Toss delayed")))
    }
}
