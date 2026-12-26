package com.streamvault.core.ui.platform

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingConfirmGateTest {

    private val done = mutableListOf<String>()
    private val gate = RecordingConfirmGate()

    private fun request(action: RecordingAction, repeats: Boolean = false) = gate.request(
        action = action,
        name = "Match",
        repeats = repeats,
        onConfirm = { done += "all" },
        onThisTimeOnly = { done += "one" }
    )

    @Test
    fun `deleting and stopping wait for the answer`() {
        listOf(RecordingAction.DELETE, RecordingAction.STOP).forEach { action ->
            request(action, repeats = true)

            assertThat(done).isEmpty()
            assertThat(gate.pending?.onThisTimeOnly).isNull()

            gate.dismiss()
            gate.confirm()
            assertThat(done).isEmpty()
        }
    }

    @Test
    fun `confirming acts once`() {
        request(RecordingAction.DELETE)

        gate.confirm()
        gate.confirm()

        assertThat(done).containsExactly("all")
        assertThat(gate.pending).isNull()
    }

    @Test
    fun `cancelling a recording that does not repeat runs at once`() {
        request(RecordingAction.CANCEL_SCHEDULE)

        assertThat(done).containsExactly("all")
        assertThat(gate.pending).isNull()
    }

    @Test
    fun `cancelling a repeating recording offers this time only`() {
        request(RecordingAction.CANCEL_SCHEDULE, repeats = true)
        assertThat(done).isEmpty()

        gate.confirmThisTimeOnly()

        assertThat(done).containsExactly("one")
        assertThat(gate.pending).isNull()
    }
}
