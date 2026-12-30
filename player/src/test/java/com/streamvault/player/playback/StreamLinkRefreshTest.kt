package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamLinkRefreshTest {
    private val failed = StreamInfo(url = "http://portal.test/used")
    private val fresh = StreamInfo(url = "http://portal.test/new")

    @Test
    fun `the new link is returned`() = runTest {
        assertThat(requestFreshStreamLink(failed) { fresh }).isEqualTo(fresh)
    }

    @Test
    fun `no answer and an error keep the old link`() = runTest {
        assertThat(requestFreshStreamLink(failed) { null }).isNull()
        assertThat(requestFreshStreamLink(failed) { error("portal down") }).isNull()
    }

    @Test
    fun `a slow request is given up`() = runTest {
        assertThat(requestFreshStreamLink(failed) { awaitCancellation() }).isNull()
        assertThat(currentTime).isEqualTo(STREAM_LINK_REFRESH_TIMEOUT_MS)
    }

    @Test
    fun `a timeout inside the request does not cancel the retry`() = runTest {
        assertThat(requestFreshStreamLink(failed) { withTimeout(10) { awaitCancellation() } }).isNull()
    }
}
