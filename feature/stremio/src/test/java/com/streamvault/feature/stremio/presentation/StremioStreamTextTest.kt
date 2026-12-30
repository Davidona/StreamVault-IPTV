package com.streamvault.feature.stremio.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.stremio.StremioStream
import org.junit.Test

class StremioStreamTextTest {
    @Test fun `description is shown under the name`() {
        val text = stremioStreamText(StremioStream(name = "Addon 4k", description = "File.mkv 12 GB"), "Direct")

        assertThat(text).isEqualTo(StremioStreamText("Addon 4k", "File.mkv 12 GB"))
    }

    @Test fun `old title field and missing fields still give a title`() {
        assertThat(stremioStreamText(StremioStream(name = "Addon", title = "File.mkv"), "Direct"))
            .isEqualTo(StremioStreamText("Addon", "File.mkv"))
        assertThat(stremioStreamText(StremioStream(title = "File.mkv"), "Direct"))
            .isEqualTo(StremioStreamText("File.mkv", null))
        assertThat(stremioStreamText(StremioStream(), "Direct")).isEqualTo(StremioStreamText("Direct", null))
    }
}
