package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SportsPublishOrderTest {
    /** Mirrors SportsHubRepository.publishEvents: a suspending lookup, then a guarded state write. */
    private suspend fun publish(
        state: MutableList<String>,
        label: String,
        lookupMillis: Long,
        isSuperseded: () -> Boolean = { false },
    ) {
        if (isSuperseded()) return
        delay(lookupMillis)
        if (isSuperseded()) return
        state += label
    }

    @Test
    fun `slow provisional publish cannot overwrite the assembled publish`() = runTest {
        val order = SportsPublishOrder()
        val applied = mutableListOf<String>()

        val provisional = launch {
            publish(applied, "provisional", lookupMillis = 100, isSuperseded = order::isProvisionalSuperseded)
        }
        delay(10)
        order.markAssembledStarted()
        publish(applied, "assembled", lookupMillis = 20)
        provisional.join()

        assertThat(applied).containsExactly("assembled")
    }

    @Test
    fun `provisional publish applies when the assembled publish never starts`() = runTest {
        val order = SportsPublishOrder()
        val applied = mutableListOf<String>()

        publish(applied, "provisional", lookupMillis = 50, isSuperseded = order::isProvisionalSuperseded)

        assertThat(applied).containsExactly("provisional")
    }
}
