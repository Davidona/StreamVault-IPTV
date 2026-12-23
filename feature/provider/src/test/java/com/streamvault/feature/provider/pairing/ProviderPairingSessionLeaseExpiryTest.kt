package com.streamvault.feature.provider.pairing

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProviderPairingSessionLeaseExpiryTest {
    private fun lease() = ProviderPairingSessionLease(token = "tok", expiresAtMs = 1_000L)

    @Test
    fun `the countdown rounds up and stops at zero`() {
        val lease = ProviderPairingSessionLease(token = "tok", expiresAtMs = 300_000L)

        assertThat(lease.secondsLeft(0L)).isEqualTo(300L)
        assertThat(lease.secondsLeft(299_001L)).isEqualTo(1L)
        assertThat(lease.secondsLeft(400_000L)).isEqualTo(0L)
        assertThat(lease.isExpired(299_999L)).isFalse()
        assertThat(lease.isExpired(300_000L)).isTrue()
    }

    @Test
    fun `can expire exactly at the expiry instant when idle`() {
        val lease = lease()

        assertThat(lease.canExpire(999L)).isFalse()
        assertThat(lease.canExpire(1_000L)).isTrue()
        assertThat(lease.canExpire(Long.MAX_VALUE)).isTrue()
    }

    @Test
    fun `invalidation alone does not make an unexpired lease expirable`() {
        val lease = lease()
        lease.invalidate()

        assertThat(lease.canExpire(10L)).isFalse()
    }

    @Test
    fun `null candidate is never valid and cannot start a submission`() {
        val lease = lease()

        assertThat(lease.isValid(null, 1L)).isFalse()
        assertThat(lease.tryBeginSubmission(null, 1L)).isFalse()
        assertThat(lease.canExpire(1L)).isFalse()
    }

    @Test
    fun `a failed submission start does not block expiry`() {
        val lease = lease()

        assertThat(lease.tryBeginSubmission("wrong", 5L)).isFalse()
        assertThat(lease.canExpire(1_000L)).isTrue()
    }

    @Test
    fun `submission running across expiry keeps lease from expiring until it ends`() {
        val lease = lease()
        assertThat(lease.tryBeginSubmission("tok", 999L)).isTrue()

        assertThat(lease.canExpire(5_000L)).isFalse()
        assertThat(lease.isValid("tok", 5_000L)).isFalse()

        lease.endSubmission()

        assertThat(lease.canExpire(5_000L)).isTrue()
    }

    @Test
    fun `ending a submission twice is harmless`() {
        val lease = lease()
        lease.tryBeginSubmission("tok", 1L)
        lease.endSubmission()
        lease.endSubmission()

        assertThat(lease.tryBeginSubmission("tok", 2L)).isTrue()
    }
}
