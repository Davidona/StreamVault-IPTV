package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ResumeChoiceGateTest {

    private val gate = ResumeChoiceGate()

    @Test
    fun `choice stays open until it is settled`() {
        gate.open(requestVersion = 3L)

        assertThat(gate.isOpen(prepareRequestVersion = 3L, promptShown = false)).isTrue()

        gate.settle(requestVersion = 3L)

        assertThat(gate.isOpen(prepareRequestVersion = 3L, promptShown = false)).isFalse()
    }

    @Test
    fun `a shown prompt is open even after another session started`() {
        gate.open(requestVersion = 3L)

        assertThat(gate.isOpen(prepareRequestVersion = 4L, promptShown = true)).isTrue()
    }

    @Test
    fun `an unanswered choice does not carry over to the next item`() {
        gate.open(requestVersion = 3L)

        assertThat(gate.isOpen(prepareRequestVersion = 4L, promptShown = false)).isFalse()
    }

    @Test
    fun `a late result of an older preparation does not close the current choice`() {
        gate.open(requestVersion = 4L)

        gate.settle(requestVersion = 3L)

        assertThat(gate.isOpen(prepareRequestVersion = 4L, promptShown = false)).isTrue()
    }

    @Test
    fun `nothing is open before a choice is asked`() {
        assertThat(gate.isOpen(prepareRequestVersion = 1L, promptShown = false)).isFalse()
    }
}
