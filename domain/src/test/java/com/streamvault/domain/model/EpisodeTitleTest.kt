package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EpisodeTitleTest {
    @Test
    fun `provider title wins and a blank title falls back to a language-neutral code`() {
        assertThat(Episode(id = 1, title = "Pilot", episodeNumber = 3, seasonNumber = 2).titleOrCode()).isEqualTo("Pilot")
        assertThat(Episode(id = 1, title = "", episodeNumber = 3, seasonNumber = 2).titleOrCode()).isEqualTo("S2E3")
        assertThat(Episode(id = 1, title = "  ", episodeNumber = 3, seasonNumber = 2).titleOrCode()).isEqualTo("S2E3")
    }
}
