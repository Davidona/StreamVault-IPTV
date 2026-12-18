package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ZapRepeatDebouncerTest {
    private val committed = mutableListOf<Int>()
    private val previewed = mutableListOf<Int>()

    private fun TestScope.step(debouncer: ZapRepeatDebouncer, base: Int, outgoing: Channel? = null) =
        debouncer.onStep(
            scope = this,
            baseIndex = base,
            nextIndex = { from -> (from + 1) % 10 },
            outgoing = outgoing,
            onPreview = { previewed += it },
            onCommit = { committed += it }
        )

    @Test
    fun `a held key commits exactly one zap to the final channel after the quiet period`() = runTest {
        val debouncer = ZapRepeatDebouncer(debounceMs = 300L)

        repeat(5) {
            step(debouncer, base = 2)
            advanceTimeBy(100L)
        }
        assertThat(committed).isEmpty()
        assertThat(previewed).containsExactly(3, 4, 5, 6, 7).inOrder()

        advanceUntilIdle()

        assertThat(committed).containsExactly(7)
        assertThat(debouncer.hasPending).isFalse()
    }

    @Test
    fun `keeps the channel playing before the hold as the outgoing channel until commit`() = runTest {
        val debouncer = ZapRepeatDebouncer(debounceMs = 300L)
        val first = Channel(id = 1L, name = "First")
        val intermediate = Channel(id = 9L, name = "Intermediate")

        step(debouncer, base = 0, outgoing = first)
        step(debouncer, base = 0, outgoing = intermediate)

        assertThat(debouncer.outgoingChannel).isSameInstanceAs(first)
        advanceUntilIdle()
        assertThat(debouncer.outgoingChannel).isNull()
    }

    @Test
    fun `cancel drops the pending zap`() = runTest {
        val debouncer = ZapRepeatDebouncer(debounceMs = 300L)
        step(debouncer, base = 0)
        debouncer.cancel()
        advanceUntilIdle()

        assertThat(committed).isEmpty()
        assertThat(debouncer.hasPending).isFalse()
    }

    @Test
    fun `a step with no zappable target leaves nothing pending`() = runTest {
        val debouncer = ZapRepeatDebouncer(debounceMs = 300L)
        debouncer.onStep(this, 0, { -1 }, null, { previewed += it }, { committed += it })
        advanceUntilIdle()

        assertThat(committed).isEmpty()
        assertThat(debouncer.hasPending).isFalse()
    }
}
