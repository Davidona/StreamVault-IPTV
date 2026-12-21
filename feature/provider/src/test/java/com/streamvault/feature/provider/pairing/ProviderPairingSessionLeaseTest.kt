package com.streamvault.feature.provider.pairing

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProviderPairingSessionLeaseTest {
    @Test
    fun `accepts only its token before expiry`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)

        assertThat(lease.isValid("one-time-token", nowMs = 499L)).isTrue()
        assertThat(lease.isValid("wrong-token", nowMs = 499L)).isFalse()
        assertThat(lease.isValid("one-time-token", nowMs = 500L)).isFalse()
    }

    @Test
    fun `allows only one concurrent submission and can retry after failure`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)

        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 100L)).isTrue()
        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 100L)).isFalse()

        lease.endSubmission()

        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 100L)).isTrue()
    }

    @Test
    fun `invalidation prevents future validation and submissions`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)
        lease.invalidate()

        assertThat(lease.isValid("one-time-token", nowMs = 100L)).isFalse()
        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 100L)).isFalse()
    }

    @Test
    fun `does not expire while a submission started before expiry is still running`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)

        assertThat(lease.canExpire(nowMs = 499L)).isFalse()
        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 490L)).isTrue()
        assertThat(lease.canExpire(nowMs = 600L)).isFalse()

        lease.endSubmission()

        assertThat(lease.canExpire(nowMs = 600L)).isTrue()
        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 600L)).isFalse()
    }

    @Test
    fun `stop request tears down an idle session immediately`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)

        assertThat(lease.requestStop()).isTrue()
        assertThat(lease.isDetached()).isFalse()
    }

    @Test
    fun `stop request during a submission detaches instead of stopping`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)
        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 100L)).isTrue()

        assertThat(lease.requestStop()).isFalse()
        assertThat(lease.isDetached()).isTrue()

        lease.endSubmission()
        // Once the add has finished the session may be torn down.
        assertThat(lease.requestStop()).isTrue()
    }

    @Test
    fun `starting pairing again reattaches a detached submission`() {
        val lease = ProviderPairingSessionLease(token = "one-time-token", expiresAtMs = 500L)
        assertThat(lease.reattachIfSubmitting()).isFalse()
        assertThat(lease.tryBeginSubmission("one-time-token", nowMs = 100L)).isTrue()
        lease.requestStop()

        assertThat(lease.reattachIfSubmitting()).isTrue()
        assertThat(lease.isDetached()).isFalse()
    }
}
