package com.streamvault.core.ui.platform

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExactAlarmGateTest {

    private var granted = false
    private var scheduled = 0
    private val gate = ExactAlarmGate { granted }

    @Test
    fun `scheduling runs at once when exact alarms are allowed`() {
        granted = true

        gate.runScheduleAction { scheduled++ }

        assertThat(scheduled).isEqualTo(1)
        assertThat(gate.pendingAction).isNull()
    }

    @Test
    fun `without exact alarms nothing is scheduled until the user says so`() {
        gate.runScheduleAction { scheduled++ }
        assertThat(scheduled).isEqualTo(0)
        assertThat(gate.pendingAction).isNotNull()

        gate.scheduleAnyway()

        assertThat(scheduled).isEqualTo(1)
        assertThat(gate.pendingAction).isNull()
    }

    @Test
    fun `cancelling drops the request`() {
        gate.runScheduleAction { scheduled++ }

        gate.cancel()
        gate.scheduleAnyway()

        assertThat(scheduled).isEqualTo(0)
    }

    @Test
    fun `returning from settings schedules only when access was granted`() {
        gate.runScheduleAction { scheduled++ }

        gate.onReturnFromSettings()
        assertThat(scheduled).isEqualTo(0)
        assertThat(gate.pendingAction).isNotNull()

        granted = true
        gate.onReturnFromSettings()
        assertThat(scheduled).isEqualTo(1)
        assertThat(gate.pendingAction).isNull()
    }
}
