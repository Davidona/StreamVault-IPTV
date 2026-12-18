package com.streamvault.data.sync.progress

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.DriveSyncError
import org.junit.Test

class WatchProgressSyncWorkerTest {
    @Test
    fun `only network errors are retried`() {
        assertThat(WatchProgressSyncWorker.shouldRetry(DriveSyncError.NETWORK)).isTrue()
        assertThat(WatchProgressSyncWorker.shouldRetry(DriveSyncError.AUTH_FAILED)).isFalse()
        assertThat(WatchProgressSyncWorker.shouldRetry(DriveSyncError.NOT_SIGNED_IN)).isFalse()
        assertThat(WatchProgressSyncWorker.shouldRetry(null)).isFalse()
    }

    @Test
    fun `pull requests are throttled to one per minute`() {
        assertThat(WorkManagerWatchProgressScheduler.pullAllowed(0L, 1_000L)).isTrue()
        assertThat(WorkManagerWatchProgressScheduler.pullAllowed(1_000L, 30_000L)).isFalse()
        assertThat(WorkManagerWatchProgressScheduler.pullAllowed(1_000L, 61_000L)).isTrue()
    }
}
