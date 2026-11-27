package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import org.junit.Test

class PlayerZapActionsTest {

    @Test
    fun `zapping in a combined profile follows the channel's provider`() {
        val memberBChannel = Channel(id = 20L, name = "B1", providerId = 7L)

        assertThat(zappedChannelProviderId(currentProviderId = 3L, channel = memberBChannel)).isEqualTo(7L)
    }

    @Test
    fun `a channel without a provider keeps the session provider`() {
        val orphan = Channel(id = 21L, name = "Orphan", providerId = 0L)

        assertThat(zappedChannelProviderId(currentProviderId = 3L, channel = orphan)).isEqualTo(3L)
    }

    @Test
    fun `overlay category browse matches only its own category`() {
        val browse = PlayerOverlayCategoryBrowse(categoryId = 5L, isVirtual = false)

        assertThat(browse.isFor(5L, isVirtual = false)).isTrue()
        assertThat(browse.isFor(5L, isVirtual = true)).isFalse()
        assertThat(browse.isFor(6L, isVirtual = false)).isFalse()
    }

    @Test
    fun `appendNumericChannelDigit keeps up to six digits`() {
        var buffer = ""

        (1..6).forEach { digit ->
            buffer = appendNumericChannelDigit(buffer, digit)
        }

        assertThat(buffer).isEqualTo("123456")
    }

    @Test
    fun `appendNumericChannelDigit restarts after sixth digit`() {
        var buffer = ""

        (1..6).forEach { digit ->
            buffer = appendNumericChannelDigit(buffer, digit)
        }
        buffer = appendNumericChannelDigit(buffer, 7)

        assertThat(buffer).isEqualTo("7")
    }

    @Test
    fun `releaseOutgoingLiveZapPlayback closes active fetchers before clearing preload`() {
        val calls = mutableListOf<String>()

        releaseOutgoingLiveZapPlayback(
            stopPlayback = { calls += "stopPlayback" },
            stopLiveTimeshift = { calls += "stopLiveTimeshift" },
            clearPreload = { calls += "clearPreload" }
        )

        assertThat(calls).containsExactly("stopPlayback", "stopLiveTimeshift", "clearPreload").inOrder()
    }

    @Test
    fun `duplicate channel numbers resolve to the first channel shown`() {
        val first = Channel(id = 1L, name = "News A", number = 101)
        val duplicate = Channel(id = 2L, name = "News B", number = 101)

        val index = buildChannelNumberIndex(listOf(first, duplicate), ChannelNumberingMode.PROVIDER)

        assertThat(index[101]).isEqualTo(first)
    }

    @Test
    fun `hidden numbering indexes no channel`() {
        val channels = listOf(Channel(id = 1L, name = "A"), Channel(id = 2L, name = "B"))

        assertThat(buildChannelNumberIndex(channels, ChannelNumberingMode.HIDDEN)).isEmpty()
    }

    @Test
    fun `group numbering follows list position`() {
        val channels = listOf(Channel(id = 5L, name = "A", number = 40), Channel(id = 6L, name = "B", number = 41))

        val index = buildChannelNumberIndex(channels, ChannelNumberingMode.GROUP)

        assertThat(index.keys).containsExactly(1, 2).inOrder()
        assertThat(index[2]?.id).isEqualTo(6L)
    }

    @Test
    fun `last channel identity matches by id and provider, not list position`() {
        val previous = Channel(id = 9L, name = "B", providerId = 3L)

        assertThat(isSameChannel(Channel(id = 9L, name = "B", providerId = 3L), previous)).isTrue()
        assertThat(isSameChannel(Channel(id = 9L, name = "B", providerId = 4L), previous)).isFalse()
        assertThat(isSameChannel(Channel(id = 8L, name = "C", providerId = 3L), previous)).isFalse()
    }
}
