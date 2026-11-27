package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class LiveEpgKeysTest {
    @Test
    fun `channel key is stable across index shifts and guide metadata changes`() {
        val news = Channel(id = 42L, name = "  News  ", epgChannelId = "xmltv.news", streamId = 7L, providerId = 1L)
        val sports = Channel(id = 9L, name = "Sports", streamId = 11L, providerId = 1L)

        val before = liveEpgChannelKeys(listOf(news))
        val after = liveEpgChannelKeys(listOf(sports, news.copy(epgChannelId = "override.news", name = "News HD")))

        assertThat(before).containsExactly("channel:1:42")
        assertThat(after).containsExactly("channel:1:9", "channel:1:42").inOrder()
    }

    @Test
    fun `duplicate channels get unique keys`() {
        val channel = Channel(id = 9L, name = "Sports", streamId = 11L, providerId = 2L)

        assertThat(liveEpgChannelKeys(listOf(channel, channel, channel)))
            .containsExactly("channel:2:9", "channel:2:9:dup1", "channel:2:9:dup2").inOrder()
    }
}
