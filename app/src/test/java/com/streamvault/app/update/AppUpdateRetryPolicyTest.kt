package com.streamvault.app.update

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppUpdateRetryPolicyTest {
    @Test
    fun `worker retries until the attempt cap then finishes`() {
        val max = AppUpdateCheckWorker.MAX_RETRY_ATTEMPTS
        for (attempt in 0 until max - 1) {
            assertThat(AppUpdateCheckWorker.shouldRetryUpdateCheck(attempt)).isTrue()
        }
        assertThat(AppUpdateCheckWorker.shouldRetryUpdateCheck(max - 1)).isFalse()
        assertThat(AppUpdateCheckWorker.shouldRetryUpdateCheck(max + 5)).isFalse()
    }

    @Test
    fun `download poll is fast in foreground and slow in background`() {
        assertThat(downloadPollIntervalMs(true)).isEqualTo(1_500L)
        assertThat(downloadPollIntervalMs(false)).isAtLeast(30_000L)
    }
}
