package com.streamvault.player.castbridge

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BridgeSourceEndActionTest {

    @Test
    fun `a live source that ends cleanly is reopened until the budget is spent`() {
        assertThat(action(isLive = true, isError = false, retries = 0)).isEqualTo(BridgeSourceEndAction.RECONNECT)
        assertThat(action(isLive = true, isError = false, retries = 4)).isEqualTo(BridgeSourceEndAction.RECONNECT)
        assertThat(action(isLive = true, isError = false, retries = 5)).isEqualTo(BridgeSourceEndAction.FAIL)
    }

    @Test
    fun `a movie that ends is finished and a movie error fails`() {
        assertThat(action(isLive = false, isError = false, retries = 0)).isEqualTo(BridgeSourceEndAction.FINISH)
        assertThat(action(isLive = false, isError = true, retries = 0)).isEqualTo(BridgeSourceEndAction.FAIL)
    }

    private fun action(isLive: Boolean, isError: Boolean, retries: Int) =
        bridgeSourceEndAction(isLive, isError, retries, maxRetries = 5)
}
