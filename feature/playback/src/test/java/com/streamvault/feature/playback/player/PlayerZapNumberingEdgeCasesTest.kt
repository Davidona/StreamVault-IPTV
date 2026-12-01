package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.feature.playback.multiview.DevicePerformanceTier
import com.streamvault.feature.playback.multiview.labelRes
import org.junit.Test

/** Number entry, last-channel identity and provider id edge cases for live zapping. */
class PlayerZapNumberingEdgeCasesTest {

    @Test
    fun `provider numbering uses the channel number and falls back to position`() {
        val numbered = Channel(id = 1L, name = "A", number = 7)
        val unnumbered = Channel(id = 2L, name = "B", number = 0)

        assertThat(resolvePlayerChannelNumber(numbered, 4, ChannelNumberingMode.PROVIDER)).isEqualTo(7)
        assertThat(resolvePlayerChannelNumber(unnumbered, 4, ChannelNumberingMode.PROVIDER)).isEqualTo(5)
        assertThat(resolvePlayerChannelNumber(unnumbered, -1, ChannelNumberingMode.PROVIDER)).isEqualTo(0)
    }

    @Test
    fun `group numbering uses list position and falls back to the channel number`() {
        val numbered = Channel(id = 1L, name = "A", number = 40)

        assertThat(resolvePlayerChannelNumber(numbered, 0, ChannelNumberingMode.GROUP)).isEqualTo(1)
        assertThat(resolvePlayerChannelNumber(numbered, -1, ChannelNumberingMode.GROUP)).isEqualTo(40)
        assertThat(resolvePlayerChannelNumber(Channel(id = 2L, name = "B"), -1, ChannelNumberingMode.GROUP))
            .isEqualTo(0)
    }

    @Test
    fun `hidden numbering resolves every channel to zero`() {
        val channel = Channel(id = 1L, name = "A", number = 12)

        assertThat(resolvePlayerChannelNumber(channel, 3, ChannelNumberingMode.HIDDEN)).isEqualTo(0)
    }

    @Test
    fun `hidden numbering never indexes zero so a lone zero press cannot select a channel`() {
        val channels = listOf(Channel(id = 1L, name = "A", number = 0), Channel(id = 2L, name = "B", number = 5))

        val index = buildChannelNumberIndex(channels, ChannelNumberingMode.HIDDEN)

        assertThat(index[0]).isNull()
        assertThat(index).isEmpty()
    }

    @Test
    fun `provider numbering never indexes channel zero`() {
        val channels = listOf(Channel(id = 1L, name = "A"), Channel(id = 2L, name = "B"))

        val index = buildChannelNumberIndex(channels, ChannelNumberingMode.PROVIDER)

        assertThat(index.containsKey(0)).isFalse()
        assertThat(index.keys).containsExactly(1, 2).inOrder()
    }

    @Test
    fun `duplicate number keeps the first channel and later channels stay out of the index`() {
        val first = Channel(id = 1L, name = "News A", number = 101)
        val second = Channel(id = 2L, name = "News B", number = 101)
        val third = Channel(id = 3L, name = "Other", number = 102)

        val index = buildChannelNumberIndex(listOf(first, second, third), ChannelNumberingMode.PROVIDER)

        assertThat(index.values.map { it.id }).containsExactly(1L, 3L).inOrder()
    }

    @Test
    fun `positional fallback can collide with a real provider number and the first channel wins`() {
        val unnumbered = Channel(id = 1L, name = "Unnumbered")
        val numberedTwo = Channel(id = 2L, name = "Two", number = 1)

        val index = buildChannelNumberIndex(listOf(unnumbered, numberedTwo), ChannelNumberingMode.PROVIDER)

        assertThat(index[1]).isEqualTo(unnumbered)
    }

    @Test
    fun `empty list builds an empty index`() {
        assertThat(buildChannelNumberIndex(emptyList(), ChannelNumberingMode.GROUP)).isEmpty()
    }

    @Test
    fun `last channel identity ignores an unknown provider on either side`() {
        val known = Channel(id = 9L, name = "B", providerId = 3L)
        val unknown = Channel(id = 9L, name = "B", providerId = 0L)

        assertThat(isSameChannel(unknown, known)).isTrue()
        assertThat(isSameChannel(known, unknown)).isTrue()
        assertThat(isSameChannel(unknown, unknown)).isTrue()
    }

    @Test
    fun `last channel identity is not fooled by the same id in another provider`() {
        val a = Channel(id = 1L, name = "A", providerId = 1L)
        val b = Channel(id = 1L, name = "A", providerId = 2L)

        assertThat(isSameChannel(a, b)).isFalse()
    }

    @Test
    fun `negative provider id keeps the session provider when zapping`() {
        val channel = Channel(id = 4L, name = "X", providerId = -1L)

        assertThat(zappedChannelProviderId(currentProviderId = 8L, channel = channel)).isEqualTo(8L)
    }

    @Test
    fun `numeric buffer accepts a seventh digit as a fresh start and keeps leading zero`() {
        assertThat(appendNumericChannelDigit("", 0)).isEqualTo("0")
        assertThat(appendNumericChannelDigit("0", 5)).isEqualTo("05")
        assertThat(appendNumericChannelDigit("999999", 0)).isEqualTo("0")
    }

    @Test
    fun `max numeric input length stays at six digits`() {
        assertThat(MAX_NUMERIC_CHANNEL_INPUT_DIGITS).isEqualTo(6)
    }

    @Test
    fun `every performance tier has its own label`() {
        val labels = DevicePerformanceTier.values().map { it.labelRes() }

        assertThat(labels.toSet()).hasSize(DevicePerformanceTier.values().size)
        assertThat(labels).doesNotContain(0)
    }
}
