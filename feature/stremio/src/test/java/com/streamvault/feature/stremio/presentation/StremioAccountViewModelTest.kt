package com.streamvault.feature.stremio.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.stremio.StremioAccount
import com.streamvault.domain.model.stremio.StremioAccountState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StremioAccountViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `poll delay doubles per failure and is capped`() {
        assertThat(linkPollDelayMs(0)).isEqualTo(5_000L)
        assertThat(linkPollDelayMs(1)).isEqualTo(10_000L)
        assertThat(linkPollDelayMs(2)).isEqualTo(20_000L)
        assertThat(linkPollDelayMs(4)).isEqualTo(60_000L)
        assertThat(linkPollDelayMs(50)).isEqualTo(60_000L)
    }

    @Test
    fun `polling backs off on errors and stops after repeated failures`() = runTest(dispatcher) {
        val account = FakeAccount(pollResult = false)
        account.state.value = StremioAccountState(ready = true, linkCode = "code")
        StremioAccountViewModel(account)
        runCurrent()

        // Delays 5s, 10s, 20s, 40s, 60s: the fifth consecutive failure ends the loop.
        advanceTimeBy(5_000L); runCurrent()
        assertThat(account.polls).isEqualTo(1)
        advanceTimeBy(9_999L); runCurrent()
        assertThat(account.polls).isEqualTo(1)
        advanceTimeBy(1L); runCurrent()
        assertThat(account.polls).isEqualTo(2)
        advanceTimeBy(20_000L + 40_000L + 60_000L); runCurrent()
        assertThat(account.polls).isEqualTo(LINK_POLL_MAX_FAILURES)
        advanceTimeBy(10 * 60_000L); runCurrent()
        assertThat(account.polls).isEqualTo(LINK_POLL_MAX_FAILURES)
    }

    @Test
    fun `successful polls keep the base interval and stop when the link code clears`() = runTest(dispatcher) {
        val account = FakeAccount(pollResult = true)
        account.state.value = StremioAccountState(ready = true, linkCode = "code")
        StremioAccountViewModel(account)
        runCurrent()

        advanceTimeBy(15_000L); runCurrent()
        assertThat(account.polls).isEqualTo(3)

        account.state.value = StremioAccountState(ready = true, linkCode = null)
        runCurrent()
        advanceTimeBy(60_000L); runCurrent()
        assertThat(account.polls).isEqualTo(3)
    }
}

private class FakeAccount(private val pollResult: Boolean) : StremioAccount {
    override val state = MutableStateFlow(StremioAccountState())
    var polls = 0
    override fun start() = Unit
    override suspend fun load() = Unit
    override suspend fun beginLink() = Unit
    override suspend fun pollLink(): Boolean { polls++; return pollResult }
    override suspend fun cancelLink() = Unit
    override suspend fun disconnect() = Unit
    override suspend fun sync(): Boolean = true
}
