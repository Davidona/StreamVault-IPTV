package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DoubleBackExitGateTest {
    private val gate = DoubleBackExitGate(windowMillis = 2_000L)

    @Test
    fun firstBackDoesNotExit() {
        assertThat(gate.onBack(nowMillis = 10_000L)).isFalse()
    }

    @Test
    fun secondBackInsideWindowExits() {
        gate.onBack(nowMillis = 10_000L)
        assertThat(gate.onBack(nowMillis = 11_500L)).isTrue()
    }

    @Test
    fun secondBackExactlyAtWindowEdgeExits() {
        gate.onBack(nowMillis = 10_000L)
        assertThat(gate.onBack(nowMillis = 12_000L)).isTrue()
    }

    @Test
    fun secondBackAfterWindowOnlyRearms() {
        gate.onBack(nowMillis = 10_000L)
        assertThat(gate.onBack(nowMillis = 12_001L)).isFalse()
        assertThat(gate.onBack(nowMillis = 13_000L)).isTrue()
    }

    @Test
    fun resetDisarmsTheGate() {
        gate.onBack(nowMillis = 10_000L)
        gate.reset()
        assertThat(gate.onBack(nowMillis = 10_500L)).isFalse()
    }

    @Test
    fun gateRearmsAfterConfirmedExit() {
        gate.onBack(nowMillis = 10_000L)
        gate.onBack(nowMillis = 10_500L)
        assertThat(gate.onBack(nowMillis = 11_000L)).isFalse()
    }
}
