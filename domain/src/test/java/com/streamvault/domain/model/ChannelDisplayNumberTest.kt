package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChannelDisplayNumberTest {
    @Test
    fun `visible numbering shows the real number`() {
        assertThat(Channel(id = 1, name = "News", number = 7).displayNumber).isEqualTo(7)
    }

    @Test
    fun `hidden numbering shows nothing but keeps the number`() {
        val channel = Channel(id = 1, name = "News", number = 7, numberVisible = false)

        assertThat(channel.displayNumber).isNull()
        assertThat(channel.number).isEqualTo(7)
    }

    @Test
    fun `a channel without a number shows nothing`() {
        assertThat(Channel(id = 1, name = "News", number = 0).displayNumber).isNull()
    }
}
