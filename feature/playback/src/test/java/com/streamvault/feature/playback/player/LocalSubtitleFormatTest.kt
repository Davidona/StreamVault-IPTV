package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LocalSubtitleFormatTest {
    @Test
    fun `accepts the text formats the player renders`() {
        assertThat(listOf("a.srt", "a.VTT", "a.ass", "a.b.ssa").map(::localSubtitleExtension))
            .containsExactly("srt", "vtt", "ass", "ssa").inOrder()
    }

    @Test
    fun `rejects other files`() {
        assertThat(listOf("a.sub", "a.zip", "srt").mapNotNull(::localSubtitleExtension)).isEmpty()
    }
}
