package com.streamvault.core.ui.design

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class FocusRestoreRetryTest {
    @Test
    fun retriesUntilTheTargetAttaches() = runBlocking {
        var calls = 0
        val landed = retryUntilFocused(maxAttempts = 10, intervalMs = 1, aborted = { false }) {
            calls++ >= 3
        }
        assertThat(landed).isTrue()
        assertThat(calls).isEqualTo(4)
    }

    @Test
    fun givesUpAfterTheAttemptBudget() = runBlocking {
        var calls = 0
        val landed = retryUntilFocused(maxAttempts = 5, intervalMs = 1, aborted = { false }) {
            calls++
            false
        }
        assertThat(landed).isFalse()
        assertThat(calls).isEqualTo(5)
    }

    @Test
    fun stopsWithoutRequestingOnceTheUserHasMovedFocus() = runBlocking {
        var calls = 0
        var userMoved = false
        val landed = retryUntilFocused(maxAttempts = 10, intervalMs = 1, aborted = { userMoved }) {
            calls++
            if (calls == 2) userMoved = true
            false
        }
        assertThat(landed).isFalse()
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun abortedBeforeTheFirstAttemptNeverRequests() = runBlocking {
        var calls = 0
        val landed = retryUntilFocused(maxAttempts = 10, intervalMs = 1, aborted = { true }) { calls++; true }
        assertThat(landed).isFalse()
        assertThat(calls).isEqualTo(0)
    }

    @Test
    fun committedKeyRoundTripsThroughTheSaver() {
        val memory = FocusMemory(null)
        memory.commit("Top Rated|42")
        val saved = FocusMemory.Saver.run { androidx.compose.runtime.saveable.SaverScope { true }.save(memory) }
        assertThat(saved).isEqualTo("Top Rated|42")
        assertThat(FocusMemory.Saver.restore(saved!!)!!.committedKey).isEqualTo("Top Rated|42")
    }
}
